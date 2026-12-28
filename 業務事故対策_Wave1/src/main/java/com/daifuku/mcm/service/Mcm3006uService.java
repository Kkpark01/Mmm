/**
 * 【変換元】Mcm3006uScreen.vb
 * 【説明】担当者マスタ（MCM3006U）サービスクラス
 *
 * 元イベント対応:
 *   Mcm3006uScreen_Load / Search()  → loadData()
 *   RowInsertButton_Click            → prepareNewRow() ※画面側処理のため実際の行追加はJS
 *   UpdateButton_Click               → save()
 *
 * 【不具合修正 #119】
 *   NG①: 登録日時/登録者がデータ更新時に更新されていた
 *         → 権限テーブルを「全削除→全INSERT」していたため CREATED_DT/CREATED_BY が上書きされていた。
 *            既存レコードがあれば UPDATE（CREATED_DT/BY は変更しない SQL）、なければ INSERT に変更。
 *   NG②: 更新対象外のログインIDの権限まで全件更新されていた
 *         → フォームから全担当者の権限が送信されるため updateTantoIds = 全担当者ID となり、
 *            全員分が削除→再INSERT されていた。
 *            DBの業務項目と比較し、担当者情報・権限それぞれの変更行だけを更新する。
 *   NG③: 登録者・更新者にログインIDが設定されていた
 *         → loginUser は Controller から担当者名（TANTO_NK）を受け取るよう変更。
 *            Controller 側で UserInfo.getUserName() を渡す。
 */
package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.CommonUtils;
import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.entity.TantoKengenEntity;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.repository.KengenBunruiRepository;
import com.daifuku.mcm.repository.Mcm3006uRepository;

@Service
public class Mcm3006uService {

    @Autowired
    private Mcm3006uRepository repository;

    @Autowired
    private KengenBunruiRepository kengenBunruiRepository;

    /** 【不具合修正 INT09-028】排他エラーメッセージの外部化に使用 */
    @Autowired
    private MessageService messageService;

    /**
     * 画面初期表示データ取得
     * 元VB: Mcm3006uScreen_Load → Search()
     *   MCM_MO_TANTOTableAdapter.Fill()
     *   MCM_MO_TANTOKENGENTableAdapter.Fill()
     *
     * @return 担当者一覧
     */
    @Transactional(readOnly = true)
    public List<TantoEntity> loadTantoList() {
        return repository.findAll();
    }

    /**
     * 担当者権限一覧取得
     * 元VB: MCM_MO_TANTOKENGENTableAdapter.Fill()
     *
     * @return 担当者権限一覧
     */
    @Transactional(readOnly = true)
    public List<TantoKengenEntity> loadTantoKengenList() {
        // 【修正】findAllKengen() は MCM_MO_TANTOKENGEN の実データ行しか返さないため、
        //         権限が1件も登録されていない担当者を選択すると利用権限グリッドが空になっていた。
        //         元VB の DataGridView は権限分類マスタ全件（納入機器関連ほか）を表示するため、
        //         担当者×権限分類マスタ全件を返す findAllKengenCross() に切り替える。
        //         findAllKengen() は削除せず Repository に残してある。
        return repository.findAllKengenCross();
    }

    /**
     * 登録・更新・削除処理
     * 元VB: UpdateButton_Click
     *   1. ログインID重複チェック → MSG_0033
     *   2. 上位者ID存在チェック   → MSG_0039
     *   3. UpdateAll(MCM_MO_TANTO, MCM_MO_TANTOKENGEN, "TANTO_ID")
     *
     * 【不具合修正 #119】
     *   loginUser は担当者名（TANTO_NK）を受け取ること。
     *   Controller で UserInfo.getUserName() を渡すよう変更済み。
     *
     * 【不具合修正 INT09-028】楽観的排他制御を追加。
     *   移行元VB（TableAdapter の楽観的同時実行制御）にあった排他判定が
     *   Java移行時に欠落しており、同一レコードの同時更新で後勝ち上書きが
     *   発生していた。判定は次の2段構えとする。
     *
     *   (1) 画面が保持していた LASTUPDATE_DT と DB の現在値を Java 側で比較する。
     *       LASTUPDATE_DT の型精度（Oracle DATE=秒精度 / SQL Server DATETIME=約3.33ms丸め）に
     *       影響されず確実に競合を検知できる。
     *   (2) UPDATE / DELETE の更新件数0件を競合とする。
     *
     *   【不具合修正 通番127】(1) の DB の現在値は、更新・削除する行ごとに
     *       Repository#findTantoByIdForUpdate / findKengenForUpdate（WITH (UPDLOCK, ROWLOCK)）で
     *       読み直して行を押さえたものを使う。このトランザクション（@Transactional）が終わるまで
     *       他から変えられないため、比べてから更新するまでの間に割り込まれない。
     *       UPDATE / DELETE の WHERE は主キーだけにした（以前は LASTUPDATE_DT を Timestamp の引数で
     *       比べていたが、列が datetime だと .003・.007 で終わる値が一致せず 0 件になるおそれがあった）。
     *
     *   競合は1件でも発生すれば例外をスローし、@Transactional により
     *   競合しなかった行の更新も含めて全てロールバックする（VB の UpdateAll と同じ挙動）。
     *
     *   なお、この画面は全担当者の全行を毎回送信するため、判定対象は
     *   「実際に UPDATE / DELETE する行」に限定する。未変更行まで判定すると
     *   他ユーザーが別の担当者を更新しただけで登録全体が失敗してしまう。
     *
     * @param updateList            画面から送信された担当者リスト（未変更行を含む）。
     *                              各行の lastupdateDt に画面表示時点の LASTUPDATE_DT を設定して渡すこと。
     * @param deleteIds             削除対象の担当者IDリスト
     * @param deleteLastupdateDtMap 削除対象の排他キー（担当者ID → 画面表示時点の LASTUPDATE_DT）。
     *                              削除行は画面から消えるため updateList に含まれないため別途受け取る。
     * @param kengenList            更新対象の担当者権限リスト（全担当者分が渡される）。
     *                              各行の lastupdateDt に画面表示時点の LASTUPDATE_DT を設定して渡すこと。
     * @param loginUser             ログインユーザーの担当者名（TANTO_NK）
     */
    @Transactional(rollbackFor = Exception.class)
    public void save(
            List<TantoEntity> updateList,
            List<BigDecimal> deleteIds,
            Map<BigDecimal, LocalDateTime> deleteLastupdateDtMap,
            List<TantoKengenEntity> kengenList,
            String loginUser) {

        // 【不具合修正 #XXX（グランドファーザリング対応）】
        //   後段の「DB値と比較し、変更した行だけを更新」処理で使っていた existingTanto の取得を
        //   ここに移動し、検証ループでもDB保存済みの値を参照できるようにする。DB問い合わせも
        //   1回にまとめる。
        //   ※【不具合修正 通番2240】検証ループは全行を確かめるよう戻したため、
        //     existingTanto は後段の更新の判定だけで使う。
        // IDの桁数表現（1 / 1.0）で別レコードと誤判定しない。
        Map<BigDecimal, TantoEntity> existingTanto = new HashMap<>();
        for (TantoEntity e : repository.findAll()) {
            existingTanto.put(idKey(e.getTantoId()), e);
        }

        // #184: ブラウザーの検証を経由しない送信も、DB更新前に拒否する。
        // 【不具合修正 #281,#282】メールアドレスの半角チェック・事業所名の桁数チェックを追加。
        //   従来はクライアント側(maxlength等)に依存し、サーバー側チェックが存在しなかった。
        // 【不具合修正 通番2240】VB版は登録の前に全行（変えていない既存の行も）を確かめる
        //   （Mcm3006uScreen.vb UpdateButton_Click → ValidateAuto）。以前の「変わった行だけ確かめる」
        //   条件（#XXX グランドファーザリング対応）を外し、全行を確かめる。
        // 【不具合修正 通番436・2244】エラーの行番号（送られた配列の添字）と項目名を例外に持たせ、
        //   Ajax の登録で画面が該当のセルを選べるようにする。
        for (int i = 0; i < updateList.size(); i++) {
            TantoEntity tanto = updateList.get(i);
            if (deleteIds.stream().anyMatch(id -> id.compareTo(tanto.getTantoId()) == 0)) continue;
            // 【不具合修正 通番438・445】桁数は VB と同じく Shift_JIS のバイト数（全角 2、半角 1）で数える。
            //   VB: CPValidateUtilty.IsErrorCell → CPCommonUtility.IsCheckMaxByte（shift-jis の GetByteCount）。
            //   長さは CPValidate.xml（LOGIN_ID 20・TANTO_NK 100・JIGYOSYO_NK 200・MAILADDRESS 200・
            //   OYALOGIN_ID 20・BIKO 4000）。超えると FWM_0002E「{見出し}は{長さ}桁以下で入力してください。」。
            //   確かめる順は一覧の列の順（ログインID → 担当者名 → 事業所名 → メールアドレス → 上位者ID → 備考）。
            //   以前は文字数（全角も 1）で数え、ログインID・メールアドレス・上位者ID・備考はサーバーで確かめていなかった。
            // 【不具合修正 通番2242】必須（Designer の Required=True：ログインID・担当者名・事業所名）も
            //   サーバーで確かめる。VB の CPValidateUtilty.IsErrorCell は セルごとに 必須 → 桁数 の順で、
            //   空と見るのは CPCommonUtility.IsNull（全角の空白も除いて空）。文言は FWM_0001E。
            //   ※ パスワード（隠し列。Required=True）は確かめない（通番2234。作成者の決定：該当0人のため変更なし）。
            checkRequired(tanto.getLoginId(), "ログインID", i, FIELD_LOGIN_ID);
            checkMaxBytes(tanto.getLoginId(), MAX_BYTES_LOGIN_ID, "ログインID", i, FIELD_LOGIN_ID);

            // 【不具合修正 通番2235】項目名は VB の一覧の見出し（HeaderText="担当者名"）に合わせる。
            checkRequired(tanto.getTantoNk(), "担当者名", i, FIELD_TANTO_NK);
            checkMaxBytes(tanto.getTantoNk(), MAX_BYTES_TANTO_NK, "担当者名", i, FIELD_TANTO_NK);

            // 【不具合修正 #282】事業所名は DB定義(JIGYOSYO_NK VARCHAR2(200)) に合わせて200桁チェック。
            //   maxlength回避（開発者ツール等）による不正な超過入力をサーバー側でも拒否する。
            checkRequired(tanto.getJigyosyoNk(), "事業所名", i, FIELD_JIGYOSYO_NK);
            checkMaxBytes(tanto.getJigyosyoNk(), MAX_BYTES_JIGYOSYO_NK, "事業所名", i, FIELD_JIGYOSYO_NK);

            // 【VB準拠】メールアドレスは 桁数 → 半角 の順に確かめる（CPValidateUtilty.IsErrorCell の順）。
            String mailaddress = tanto.getMailaddress();
            checkMaxBytes(mailaddress, MAX_BYTES_MAILADDRESS, "メールアドレス", i, FIELD_MAILADDRESS);

            // 【不具合修正 #281】メールアドレスは全角混在を許可しない。
            //   全角文字を含む値（例: ｔｅｓｔ＠ｔｅｓｔ．ｃｏｍ）はサーバー側で拒否する。
            if (mailaddress != null && !mailaddress.isEmpty() && !CommonUtils.isHalfWidth(mailaddress)) {
                throw new InputErrorException("メールアドレスは半角で入力してください。",
                        ICON_INFO, i, FIELD_MAILADDRESS);
            }

            checkMaxBytes(tanto.getOyaloginId(), MAX_BYTES_OYALOGIN_ID, "上位者ID", i, FIELD_OYALOGIN_ID);
            checkMaxBytes(tanto.getBiko(), MAX_BYTES_BIKO, "備考", i, FIELD_BIKO);

            // 【不具合修正 通番2242・2254】フラグ（審査・承認・システム利用・メンテナンス）は選択肢の値（0・1）だけ。
            //   VB は選択肢の一覧（コンボボックス）でしか選べないため、それ以外の値は改ざんした送信だけで起きる。
            //   DB に制約が無いため、サーバーで拒否する。空（DB が NULL の行）は通す（通番440）。
            //   DB の値と同じ（変えていない既存の行）は、選択肢にない値でもそのまま通す（通番440：保存する値を変えない）。
            TantoEntity dbTanto = existingTanto.get(idKey(tanto.getTantoId()));
            boolean flagsOk =
                    (dbTanto != null && sameFlag(dbTanto.getShinsaFlg(), tanto.getShinsaFlg())
                            || isAllowedFlag(tanto.getShinsaFlg()))
                    && (dbTanto != null && sameFlag(dbTanto.getShoninFlg(), tanto.getShoninFlg())
                            || isAllowedFlag(tanto.getShoninFlg()))
                    && (dbTanto != null && sameFlag(dbTanto.getSystemriyoFlg(), tanto.getSystemriyoFlg())
                            || isAllowedCode(tanto.getSystemriyoFlg(), FLAG_CODES))
                    && (dbTanto != null && sameFlag(dbTanto.getMaintenanceFlg(), tanto.getMaintenanceFlg())
                            || isAllowedCode(tanto.getMaintenanceFlg(), FLAG_CODES));
            if (!flagsOk) {
                // VB に該当の文言は無い（起きないため）。改ざんした送信の既存の文言（mcm3006u.msg.invalidLockInfo）を使う。
                throw new InputErrorException(messageService.getMessage("mcm3006u.msg.invalidLockInfo"),
                        ICON_INFO, null, null);
            }
        }

        // 【不具合修正 通番438・445】利用権限の一覧の備考も、VB と同じく Shift_JIS のバイト数で確かめる
        //   （VB の利用権限の一覧の備考列は DataPropertyName="BIKO"・HeaderText="備考" で、
        //    CPValidate.xml の BIKO 4000 が当たる）。削除する担当者の行は確かめない。
        //   行番号は送られた利用権限の配列の添字、項目名は kengenBikos（画面はこの組で利用権限のセルを選ぶ）。
        for (int i = 0; i < kengenList.size(); i++) {
            TantoKengenEntity kengen = kengenList.get(i);
            BigDecimal kTantoId = kengen.getTantoId();
            if (kTantoId != null && deleteIds.stream().anyMatch(id -> id.compareTo(kTantoId) == 0)) continue;
            checkMaxBytes(kengen.getBiko(), MAX_BYTES_BIKO, "備考", i, FIELD_KENGEN_BIKO);
        }

        // ── 1. ログインID重複チェック ──
        // 元VB: FOR i=0 TO rowCount-2, FOR j=i+1 TO rowCount-1
        //       If loginId.Equals(...) Then DisplayMessage(MSG_0033)
        for (int i = 0; i < updateList.size(); i++) {
            String loginId = updateList.get(i).getLoginId();
            if (loginId == null || loginId.trim().isEmpty()) {
                continue;
            }
            for (int j = i + 1; j < updateList.size(); j++) {
                if (loginId.equals(updateList.get(j).getLoginId())) {
                    // 【VB準拠】CPMessage.xml MSG_0033E の文言（画面側の登録前チェックと同じ）
                    // 【不具合修正 通番2244】VB は後ろの行（j）のログインIDのセルを選ぶ。
                    //   見出し・アイコンは CPMessage.xml MSG_0033E（caption="入力エラー" icon="48"）。
                    throw new InputErrorException("重複したログインIDが存在します。",
                            ICON_WARN, j, FIELD_LOGIN_ID);
                }
            }
        }

        // ── 2. 上位者ID存在チェック ──
        // 元VB: 上位者IDが設定されている場合、担当者一覧内に存在するか確認
        //       存在しない場合 DisplayMessage(MSG_0039)
        for (int i = 0; i < updateList.size(); i++) {
            String oyaLoginId = updateList.get(i).getOyaloginId();
            if (oyaLoginId != null && !oyaLoginId.trim().isEmpty()) {
                // 【VB準拠】VB版は自分以外の行（i <> j）のログインIDと比較する
                final int self = i;
                boolean exists = java.util.stream.IntStream.range(0, updateList.size())
                        .anyMatch(j -> j != self && oyaLoginId.equals(updateList.get(j).getLoginId()));
                if (!exists) {
                    // 【VB準拠】CPMessage.xml MSG_0039E の文言（画面側の登録前チェックと同じ）
                    // 【不具合修正 通番2244】VB はセルを選ばないため、行番号・項目名は持たせない。
                    //   見出し・アイコンは CPMessage.xml MSG_0039E（caption="入力エラー" icon="48"）。
                    throw new InputErrorException("上位者IDに対応する上位者のログインIDが存在しません。",
                            ICON_WARN, null, null);
                }
            }
        }

        // ── 3. DB値と比較し、変更した行だけを更新 ──
        // 【不具合修正 #XXX（グランドファーザリング対応）】existingTanto は検証ループの直前で
        //   取得済みのものをそのまま使う（DB問い合わせを1回にまとめるため、ここでは再取得しない）。
        Set<BigDecimal> deletedIds = deleteIds.stream()
                .map(Mcm3006uService::idKey).collect(Collectors.toSet());

        // 【不具合修正 INT09-028】排他競合メッセージの集約用（MCM0022U D-07 と同方式）。
        //   行ごとに検知して最後にまとめて通知する。1件目で即中断すると
        //   利用者が競合の全体像を把握できないため。
        List<String> conflictErrors = new ArrayList<>();

        // 【不具合修正 INT09-028】削除行の排他キーもIDの桁数表現に依存しないよう正規化する。
        Map<BigDecimal, LocalDateTime> deleteLockKeys = new HashMap<>();
        if (deleteLastupdateDtMap != null) {
            for (Map.Entry<BigDecimal, LocalDateTime> en : deleteLastupdateDtMap.entrySet()) {
                deleteLockKeys.put(idKey(en.getKey()), en.getValue());
            }
        }

        // 削除する担当者は、送信データに残っていても再登録しない。
        for (BigDecimal id : deletedIds) {
            TantoEntity old = existingTanto.get(id);

            // 【不具合修正 INT09-028】既にDBから消えている（他ユーザーが削除済み）場合も競合とする。
            // 【不具合修正 通番125】ただし排他キー（更新日時）が送られていない行は、画面で行追加した
            //   だけの行（DB未登録）を登録前に行削除したもの。VB版（DataTable の Added 行は行削除で
            //   消えるだけで DB へ何も送らない）と同じく、競合とせずに飛ばす。
            //   排他キーがあるのに DB にない行は、表示後に他のユーザが削除した行なので従来どおり競合とする。
            if (old == null) {
                if (deleteLockKeys.get(id) == null) {
                    continue;
                }
                conflictErrors.add(exclusiveMessage());
                continue;
            }

            // 【不具合修正 通番127】(1) 行を押さえて読み直し（WITH (UPDLOCK, ROWLOCK)）、
            //   画面が保持していた LASTUPDATE_DT と Java で比べる。行がない・値が違うときは競合。
            //   押さえた行はこのトランザクションが終わるまで他から変えられないため、
            //   比べてから削除するまでの間に割り込まれることはない。
            TantoEntity locked = repository.findTantoByIdForUpdate(old.getTantoId());
            if (locked == null || !sameLastupdateDt(locked.getLastupdateDt(), deleteLockKeys.get(id))) {
                conflictErrors.add(exclusiveMessage());
                continue;
            }

            // (2) DELETE は主キーだけで行う。0件なら行がない（競合）として扱う（念のため残す）。
            //     権限行は担当者行を削除できた場合にのみ削除する（親が消せないなら子も残す）。
            int delCnt = repository.deleteTanto(id);
            if (delCnt == 0) {
                conflictErrors.add(exclusiveMessage());
                continue;
            }
            repository.deleteTantoKengenByTantoId(id);
        }

        // 【MCM3006U #3】同一トランザクション内で既存行のLOGIN_IDを他値へ変更する場合（入替等）は、
        //   全行更新後にDB重複チェックを遅延評価する。
        Set<String> relinquishedLoginIds = new java.util.HashSet<>();
        for (TantoEntity tanto : updateList) {
            BigDecimal id = idKey(tanto.getTantoId());
            if (deletedIds.contains(id)) continue;
            TantoEntity old = existingTanto.get(id);
            if (old != null && old.getLoginId() != null && !sameText(old.getLoginId(), tanto.getLoginId())) {
                relinquishedLoginIds.add(old.getLoginId());
            }
        }
        record DeferredLoginIdCheck(String loginId, BigDecimal tantoId, int row) {}
        List<DeferredLoginIdCheck> deferredLoginChecks = new ArrayList<>();

        Map<BigDecimal, BigDecimal> remappedNewIdKeys = new HashMap<>();
        Map<BigDecimal, BigDecimal> remappedNewIds = new HashMap<>();
        Set<BigDecimal> newlyInsertedIds = new java.util.HashSet<>();
        Set<BigDecimal> submittedIds = new java.util.HashSet<>();
        for (int i = 0; i < updateList.size(); i++) {
            TantoEntity tanto = updateList.get(i);
            BigDecimal origId = idKey(tanto.getTantoId());
            if (deletedIds.contains(origId)) continue;
            TantoEntity old = existingTanto.get(origId);
            if (old == null) {
                // 【不具合修正 INT09-028】画面が排他キーを持っている行は、画面表示時点では
                //   DBに存在していた行。それがDBから消えているのは他ユーザーが削除したため。
                //   そのままINSERTすると削除済みレコードを復活させてしまうので競合とする。
                if (tanto.getLastupdateDt() != null) {
                    submittedIds.add(origId);
                    conflictErrors.add(exclusiveMessage());
                    continue;
                }
                // 【MCM3006U #3】画面表示時の仮番に依存せず、トランザクション内で
                //   WITH (UPDLOCK, HOLDLOCK) により MAX(TANTO_ID)+1 を再採番して同時採番衝突を防ぐ。
                BigDecimal assignedId = repository.getMaxTantoId().add(BigDecimal.ONE);
                BigDecimal assignedIdKey = idKey(assignedId);
                // 【MCM3006U #3】登録前に DB 上の LOGIN_ID 重複チェック（countByLoginId）を実施する。
                String newLoginId = emptyToNull(tanto.getLoginId());
                if (newLoginId != null) {
                    if (relinquishedLoginIds.contains(newLoginId)) {
                        deferredLoginChecks.add(new DeferredLoginIdCheck(newLoginId, assignedId, i));
                    } else if (repository.countByLoginId(newLoginId, assignedId) > 0) {
                        throw new InputErrorException("重複したログインIDが存在します。",
                                ICON_WARN, i, FIELD_LOGIN_ID);
                    }
                }
                tanto.setTantoId(assignedId);
                if (origId != null) {
                    remappedNewIdKeys.put(origId, assignedIdKey);
                    remappedNewIds.put(origId, assignedId);
                }
                submittedIds.add(assignedIdKey);
                newlyInsertedIds.add(assignedIdKey);
                applyVbNull(tanto);
                repository.insertTanto(tanto, loginUser);
            } else {
                submittedIds.add(origId);
                // この画面にパスワード編集欄はない。hiddenの既定値や古い値で
                // パスワード変更・初期化画面の結果を上書きしない。
                tanto.setPassword(old.getPassword());
                if (!sameTanto(old, tanto)) {
                    // 【不具合修正 INT09-028】変更がある行だけ排他判定する。
                    // 【不具合修正 通番127】(1) 行を押さえて読み直し（WITH (UPDLOCK, ROWLOCK)）、
                    //   画面保持値と Java で比べる。行がない・値が違うときは競合。
                    TantoEntity locked = repository.findTantoByIdForUpdate(old.getTantoId());
                    if (locked == null || !sameLastupdateDt(locked.getLastupdateDt(), tanto.getLastupdateDt())) {
                        conflictErrors.add(exclusiveMessage());
                        continue;
                    }
                    // 【MCM3006U #3】LOGIN_ID 変更時は更新前に DB 重複チェック（countByLoginId）を実施する。
                    if (!sameText(old.getLoginId(), tanto.getLoginId())) {
                        String newLoginId = emptyToNull(tanto.getLoginId());
                        if (newLoginId != null) {
                            if (relinquishedLoginIds.contains(newLoginId)) {
                                deferredLoginChecks.add(new DeferredLoginIdCheck(newLoginId, old.getTantoId(), i));
                            } else if (repository.countByLoginId(newLoginId, old.getTantoId()) > 0) {
                                throw new InputErrorException("重複したログインIDが存在します。",
                                        ICON_WARN, i, FIELD_LOGIN_ID);
                            }
                        }
                    }
                    // パスワードは押さえた行の値を使う（この画面では変えない）。
                    tanto.setPassword(locked.getPassword());
                    applyVbNull(tanto);
                    //   (2) UPDATE は主キーだけで行う。更新件数0件は競合として扱う（念のため残す）。
                    int cnt = repository.updateTanto(tanto, loginUser);
                    if (cnt == 0) {
                        conflictErrors.add(exclusiveMessage());
                        continue;
                    }
                }
            }
        }

        // 【不具合修正 INT09-028】担当者行で競合が出た時点で中断する。
        //   競合行の権限を更新しても意味がなく、エラーメッセージが重複して
        //   分かりにくくなるため、権限の処理へは進めない。
        if (!conflictErrors.isEmpty()) {
            throw new ExclusiveControlException(conflictErrors);
        }

        // 【MCM3006U #3】LOGIN_ID 入替等により遅延した DB 重複チェックをコミット前に検証する。
        for (DeferredLoginIdCheck check : deferredLoginChecks) {
            if (repository.countByLoginId(check.loginId(), check.tantoId()) > 0) {
                throw new InputErrorException("重複したログインIDが存在します。",
                        ICON_WARN, check.row(), FIELD_LOGIN_ID);
            }
        }

        // 担当者情報を変更せず権限だけ変更した場合も、独立して判定する。
        Map<BigDecimal, Map<BigDecimal, TantoKengenEntity>> existingKengen = new HashMap<>();
        for (BigDecimal id : submittedIds) {
            Map<BigDecimal, TantoKengenEntity> byBunrui = new HashMap<>();
            if (!newlyInsertedIds.contains(id) && existingTanto.containsKey(id)) {
                for (TantoKengenEntity e : repository.findKengenByTantoId(id)) {
                    byBunrui.put(idKey(e.getKengenbunruiId()), e);
                }
            }
            existingKengen.put(id, byBunrui);
        }
        for (TantoKengenEntity kengen : kengenList) {
            BigDecimal origId = idKey(kengen.getTantoId());
            BigDecimal id = remappedNewIdKeys.getOrDefault(origId, origId);
            if (!submittedIds.contains(id)) continue;
            if (remappedNewIds.containsKey(origId)) {
                kengen.setTantoId(remappedNewIds.get(origId));
            }
            Map<BigDecimal, TantoKengenEntity> byBunrui = existingKengen.get(id);
            BigDecimal bunruiId = idKey(kengen.getKengenbunruiId());
            TantoKengenEntity old = byBunrui.get(bunruiId);
            // 【不具合修正 通番2242・2254】利用権限区分は選択肢の値（0 なし・1 参照・2 作成）だけ。
            //   DB の値と同じ（変えていない行）は通す。違う値は改ざんした送信のため拒否する
            //   （例外で @Transactional がここまでの更新を取り消す）。
            if (!(old != null && sameFlag(old.getRiyokengenKbn(), kengen.getRiyokengenKbn()))
                    && !isAllowedCode(kengen.getRiyokengenKbn(), RIYOKENGEN_CODES)) {
                throw new InputErrorException(messageService.getMessage("mcm3006u.msg.invalidLockInfo"),
                        ICON_INFO, null, null);
            }
            // 【不具合修正 通番2249】VB と同じく、空の備考は NULL で保存する。
            kengen.setBiko(emptyToNull(kengen.getBiko()));
            if (old != null) {
                if (!sameKengen(old, kengen)) {
                    // UPDATE SQLは登録日時・登録者を変更しない。
                    // 【不具合修正 INT09-028】権限行も担当者行と同じ2段構えで排他判定する。
                    // 【不具合修正 通番127】行を押さえて読み直し（WITH (UPDLOCK, ROWLOCK)）、画面保持値と Java で比べる。
                    TantoKengenEntity locked = repository.findKengenForUpdate(old.getTantoId(), old.getKengenbunruiId());
                    if (locked == null || !sameLastupdateDt(locked.getLastupdateDt(), kengen.getLastupdateDt())) {
                        conflictErrors.add(exclusiveMessage());
                        continue;
                    }
                    int cnt = repository.updateTantoKengen(kengen, loginUser);
                    if (cnt == 0) {
                        conflictErrors.add(exclusiveMessage());
                        continue;
                    }
                }
            } else if (newlyInsertedIds.contains(id) || !existingTanto.containsKey(id) || !isDefaultKengen(kengen)) {
                // CROSS JOINが表示用に補完した「なし・備考空」の行は
                // 既存担当者では未変更として扱う。新規担当者の初期権限は登録する。
                repository.insertTantoKengen(kengen, loginUser);
            }
            byBunrui.put(bunruiId, kengen);
        }

        // 【不具合修正 INT09-028】権限行で競合が出た場合も処理全体を中断する。
        //   @Transactional(rollbackFor = Exception.class) により、
        //   競合しなかった行の更新も含めて全てロールバックされる。
        if (!conflictErrors.isEmpty()) {
            throw new ExclusiveControlException(conflictErrors);
        }
    }

    /**
     * 【不具合修正 INT09-028】排他競合メッセージを返す。
     *
     * 文言は移行元VBの FWM_0009 と同一の
     * 「他のユーザがデータを変更した可能性があります。処理をやり直してください。」。
     *
     * 競合した担当者を特定する情報（ログインID等）は含めない。旧システムと同じ
     * 文言で通知する方針のため。複数行が同時に競合した場合も同一文言になるので、
     * {@link ExclusiveControlException} 側で重複を除去し1件だけ表示する。
     *
     * @return 利用者向けメッセージ
     */
    private String exclusiveMessage() {
        return messageService.getMessage("mcm3006u.msg.exclusive");
    }

    /**
     * 【不具合修正 INT09-028】排他キー（LASTUPDATE_DT）が一致するか判定する。
     *
     * 画面が hidden で往復させた値と、DB から読み取った現在値を比較する。
     * どちらも DB 由来の値を LocalDateTime へ変換したものなので、
     * DB の型精度に関係なく等価比較できる。
     *
     * 双方 null（移行データ等で LASTUPDATE_DT が未設定のレコード）の場合は
     * 一致として扱う。この場合は排他判定が実質的に効かないが、
     * 既存の他画面（MCM0022U）と同じ挙動に揃える。
     *
     * @param dbValue     DB の現在値
     * @param screenValue 画面が保持していた値
     * @return 一致する場合 true（＝競合していない）
     */
    private static boolean sameLastupdateDt(LocalDateTime dbValue, LocalDateTime screenValue) {
        if (dbValue == null) {
            return screenValue == null;
        }
        return dbValue.equals(screenValue);
    }

    private static BigDecimal idKey(BigDecimal id) {
        return id == null ? null : id.stripTrailingZeros();
    }

    // HTML入力欄ではDBのNULLも空文字で戻るため、空欄同士は未変更とする。
    private static String text(String value) {
        return value == null ? "" : value;
    }

    /**
     * 【不具合修正 通番444】画面が空欄にして送る「NULL の表記」の文字。
     *   画面（index.html normalizeNullDisplay・sameValue）と同じ一覧にする。
     */
    private static final List<String> NULL_TEXTS =
            List.of("<<NULL>>", "＜＜NULL＞＞", "« NULL »", "«NULL»", "null");

    /**
     * 【不具合修正 通番444】文字の欄の変更の判定。
     *   DB の値が文字の「null」（など NULL の表記）で、画面から空で送られたときは、
     *   画面が表示のときに空欄へ置き換えたものなので同じとみなす（保存する値は変えない）。
     *
     * @param dbValue     DB の値
     * @param screenValue 画面から送られた値
     * @return 同じとみなす場合 true
     */
    private static boolean sameText(String dbValue, String screenValue) {
        if (text(dbValue).equals(text(screenValue))) {
            return true;
        }
        return dbValue != null && NULL_TEXTS.contains(dbValue.trim()) && text(screenValue).isEmpty();
    }

    /**
     * 【不具合修正 通番440】フラグ・利用権限（文字）を比べるための形にそろえる。
     *   空文字・空白だけは null とする（null を "0" とはみなさない）。
     *   数値として読める値は「1.0」と「1」が同じになるよう整数の表記にそろえる。
     *   選択肢にない値（例: 2）もそのまま残すため、DB と画面が同じ値なら変更なしになる。
     */
    private static String flag(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String t = value.trim();
        try {
            return new BigDecimal(t).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException ex) {
            return t;
        }
    }

    /** 【不具合修正 通番440】フラグ（数値）の比較。null と null は同じ、null と 0 は違う。 */
    private static boolean sameFlag(Integer a, Integer b) {
        return Objects.equals(a, b);
    }

    /** 【不具合修正 通番440】フラグ・利用権限（文字）の比較。null と null は同じ、null と "0" は違う。 */
    private static boolean sameFlag(String a, String b) {
        return Objects.equals(flag(a), flag(b));
    }

    // 【不具合修正 通番437・444】金額は null と null を同じ、null と 0 を違うとする（0 とみなさない）。
    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static boolean sameTanto(TantoEntity a, TantoEntity b) {
        return sameText(a.getLoginId(), b.getLoginId())
                && sameText(a.getTantoNk(), b.getTantoNk())
                && sameText(a.getJigyosyoNk(), b.getJigyosyoNk())
                && sameText(a.getMailaddress(), b.getMailaddress())
                && sameText(a.getOyaloginId(), b.getOyaloginId())
                && sameFlag(a.getShinsaFlg(), b.getShinsaFlg())
                && sameNumber(a.getMitsumoriKin(), b.getMitsumoriKin())
                && sameNumber(a.getKeiyakuKin(), b.getKeiyakuKin())
                && sameFlag(a.getShoninFlg(), b.getShoninFlg())
                && sameNumber(a.getMitsumorishoninKin(), b.getMitsumorishoninKin())
                && sameNumber(a.getKeiyakushoninKin(), b.getKeiyakushoninKin())
                && sameFlag(a.getSystemriyoFlg(), b.getSystemriyoFlg())
                && sameFlag(a.getMaintenanceFlg(), b.getMaintenanceFlg())
                && sameText(a.getBiko(), b.getBiko());
    }

    private static boolean sameKengen(TantoKengenEntity a, TantoKengenEntity b) {
        return sameFlag(a.getRiyokengenKbn(), b.getRiyokengenKbn())
                && sameText(a.getBiko(), b.getBiko());
    }

    /**
     * CROSS JOIN が表示用に補完した「なし・備考空」の行か。
     * 【不具合修正 通番440】DB に行がない分類は画面が「なし(0)」で出すため、
     *   空（null）で送られた場合も「なし」と同じく補完行とみなす（行を作らない）。
     */
    private static boolean isDefaultKengen(TantoKengenEntity e) {
        String kbn = flag(e.getRiyokengenKbn());
        return (kbn == null || McmConstants.RIYOKENGEN_KBN_NASI_CD.equals(kbn))
                && text(e.getBiko()).isEmpty();
    }

    // ===== 【不具合修正 通番436・2244】入力エラーの見出し・アイコン・位置 =====

    /** 見出し：VB の CPMessage.xml の caption（FWM_*E・MSG_0033E・MSG_0039E・FWM_0009E は「入力エラー」） */
    public static final String TITLE_INPUT_ERROR = "入力エラー";
    /** アイコン：CPMessage.xml の icon="64"（情報） */
    public static final String ICON_INFO = "info";
    /** アイコン：CPMessage.xml の icon="48"（警告） */
    public static final String ICON_WARN = "warn";

    /** フォームの項目名（画面の name 属性） */
    public static final String FIELD_LOGIN_ID = "loginIds";
    public static final String FIELD_TANTO_NK = "tantoNks";
    public static final String FIELD_JIGYOSYO_NK = "jigyosyoNks";
    public static final String FIELD_MAILADDRESS = "mailaddresses";
    public static final String FIELD_OYALOGIN_ID = "oyaloginIds";
    public static final String FIELD_BIKO = "bikos";
    /** 利用権限の一覧の備考（row は送られた利用権限の配列の添字） */
    public static final String FIELD_KENGEN_BIKO = "kengenBikos";

    // ===== 【不具合修正 通番438・445】桁数（Shift_JIS のバイト数） =====

    /** 桁数を数える文字コード（VB の shift-jis の GetByteCount に当たる。全角 2、半角の英数字・記号・半角カナ 1） */
    private static final Charset SJIS = Charset.forName("Windows-31J");

    /** CPValidate.xml の length（LOGIN_ID） */
    static final int MAX_BYTES_LOGIN_ID = 20;
    /** CPValidate.xml の length（TANTO_NK） */
    static final int MAX_BYTES_TANTO_NK = 100;
    /** CPValidate.xml の length（JIGYOSYO_NK） */
    static final int MAX_BYTES_JIGYOSYO_NK = 200;
    /** CPValidate.xml の length（MAILADDRESS） */
    static final int MAX_BYTES_MAILADDRESS = 200;
    /** CPValidate.xml の length（OYALOGIN_ID） */
    static final int MAX_BYTES_OYALOGIN_ID = 20;
    /** CPValidate.xml の length（BIKO。担当者・利用権限の両方） */
    static final int MAX_BYTES_BIKO = 4000;

    /**
     * 【不具合修正 通番438・445】Shift_JIS（Windows-31J）で表したときのバイト数を返す。null は 0。
     *   Windows-31J で表せない文字は「?」（1バイト）として数えられる。
     */
    static int sjisByteLength(String value) {
        return value == null ? 0 : value.getBytes(SJIS).length;
    }

    /**
     * 【不具合修正 通番438・445】バイト数が上限を超えていれば FWM_0002E の入力エラーにする。
     *
     * @param value 値
     * @param max   上限のバイト数（CPValidate.xml の length）
     * @param label 文言の項目名（VB の一覧の見出し）
     * @param row   行番号（送られた配列の添字、0始まり）
     * @param field フォームの項目名
     * @throws InputErrorException 上限を超えている場合
     */
    private static void checkMaxBytes(String value, int max, String label, int row, String field) {
        if (sjisByteLength(value) > max) {
            throw new InputErrorException(label + "は" + max + "桁以下で入力してください。",
                    ICON_INFO, row, field);
        }
    }

    /**
     * 【不具合修正 通番2242】必須の項目が空なら FWM_0001E の入力エラーにする。
     *   空の判定は VB の CPCommonUtility.IsNull と同じ（Mcm0015uService.isVbNull。全角の空白も除いて空）。
     */
    private static void checkRequired(String value, String label, int row, String field) {
        if (Mcm0015uService.isVbNull(value)) {
            throw new InputErrorException(label + "は必ず入力してください。", ICON_INFO, row, field);
        }
    }

    /** 【不具合修正 通番2242・2254】フラグ（システム利用・メンテナンス）の選択肢の値（McmSystemRiyoDataTable 等の KEY） */
    private static final Set<String> FLAG_CODES = Set.of("0", "1");
    /** 【不具合修正 通番2242・2254】利用権限区分の選択肢の値（McmRiyoKengenDataTable の KEY：なし・参照・作成） */
    private static final Set<String> RIYOKENGEN_CODES = Set.of(
            McmConstants.RIYOKENGEN_KBN_NASI_CD, McmConstants.RIYOKENGEN_KBN_SANSYO_CD,
            McmConstants.RIYOKENGEN_KBN_SAKUSEI_CD);

    /** 【不具合修正 通番2242・2254】フラグ（数値：審査・承認）が空か 0・1 か */
    private static boolean isAllowedFlag(Integer value) {
        return value == null || value == 0 || value == 1;
    }

    /** 【不具合修正 通番2242・2254】区分（文字）が空か、選択肢の値か（「1.0」は「1」とみなす） */
    private static boolean isAllowedCode(String value, Set<String> codes) {
        String f = flag(value);
        return f == null || codes.contains(f);
    }

    /**
     * 【不具合修正 通番2249】空の文字（""）を NULL にする。
     *   VB は一覧のセルを空にすると DBNull（DataGridViewCellStyle.NullValue="" → DataSourceNullValue）になり、
     *   Oracle にも NULL で保存する。空白だけの値（" "）はそのまま（Oracle も空白を保存する）。
     */
    private static String emptyToNull(String value) {
        return (value == null || value.isEmpty()) ? null : value;
    }

    /** 【不具合修正 通番2249】担当者の文字の列の空を NULL にする（保存の直前に呼ぶ）。 */
    private static void applyVbNull(TantoEntity t) {
        t.setLoginId(emptyToNull(t.getLoginId()));
        t.setTantoNk(emptyToNull(t.getTantoNk()));
        t.setJigyosyoNk(emptyToNull(t.getJigyosyoNk()));
        t.setMailaddress(emptyToNull(t.getMailaddress()));
        t.setOyaloginId(emptyToNull(t.getOyaloginId()));
        t.setBiko(emptyToNull(t.getBiko()));
    }

    /**
     * 【不具合修正 通番436・2244】入力エラー（行番号・項目名・見出し・アイコン付き）。
     *
     * McmBusinessException を継承するため、従来のリダイレクト版の登録（catch McmBusinessException）は
     * そのまま文言だけを使える。Ajax 版の登録はこの例外の情報で画面に誤りのセルを示す。
     */
    public static class InputErrorException extends McmBusinessException {
        private static final long serialVersionUID = 1L;
        private final String title;
        private final String icon;
        private final Integer row;
        private final String field;

        /**
         * @param message 文言
         * @param icon    アイコン（info / warn）
         * @param row     担当者の一覧の行番号（送られた配列の添字、0始まり）。分からなければ null
         * @param field   フォームの項目名。分からなければ null
         */
        public InputErrorException(String message, String icon, Integer row, String field) {
            super(message);
            this.title = TITLE_INPUT_ERROR;
            this.icon = icon;
            this.row = row;
            this.field = field;
        }

        public String getTitle() { return title; }
        public String getIcon() { return icon; }
        public Integer getRow() { return row; }
        public String getField() { return field; }
    }

    /**
     * 【不具合修正 通番437・2232・2238・2206】金額の欄（文字）を VB と同じ読み方で数値にする。
     *
     * VB の一覧の Decimal 列は Decimal.Parse(s, NumberStyles.Any, ja-JP) で値に変える。
     * 同じ判定を持つ Mcm0015uService.parseVbDecimal・isVbNull をそのまま使う（元の画面の動きは変えない）。
     *   ・空・空白だけ → null（VB はセルが DBNull になり NULL のまま登録する。0 にしない）
     *   ・読めない値 → FWM_0003E「{見出し}は数値で入力してください。」
     *   ・Decimal の範囲を超える値 → FWM_0002E「{見出し}は28桁以下で入力してください。」
     *   ・小数は丸めずにそのまま返す（Decimal と同じく小数部は28桁まで）
     *
     * @param value 画面から送られた値
     * @param row   行番号（送られた配列の添字、0始まり）
     * @param field フォームの項目名（例: mitsumoriKins）
     * @param label 文言に使う項目名（VB の一覧の見出し。例: 見積審査上限）
     * @return 金額（空・空白だけは null）
     * @throws InputErrorException 数値でない、または桁あふれの場合
     */
    public static BigDecimal parseKingaku(String value, int row, String field, String label) {
        if (Mcm0015uService.isVbNull(value)) {
            return null;
        }
        Mcm0015uService.VbDecimal d = Mcm0015uService.parseVbDecimal(value);
        if (d == null) {
            throw new InputErrorException(label + "は数値で入力してください。", ICON_INFO, row, field);
        }
        if (d.overflow) {
            throw new InputErrorException(label + "は28桁以下で入力してください。", ICON_INFO, row, field);
        }
        return d.value();
    }

    /**
     * 新規行の担当者IDを採番する
     * 元VB: tantoMax = tantoMax - 1（新規行は負数で仮IDとして管理）
     * Java版では正数で採番する（MAX+1）
     *
     * @return 新規担当者ID
     */
    @Transactional(readOnly = true)
    public BigDecimal getNextTantoId() {
        return repository.getMaxTantoId().add(BigDecimal.ONE);
    }

    /**
     * 権限分類マスタに基づく初期権限行を生成する
     * 元VB: RowInsertButton_Click内 — 権限分類テーブル全件に対して担当者権限行を追加
     *
     * @param tantoId 新規担当者ID
     * @return 初期担当者権限リスト
     */
    @Transactional(readOnly = true)
    public List<TantoKengenEntity> buildInitialKengenRows(BigDecimal tantoId) {
        List<com.daifuku.mcm.entity.KengenBunruiEntity> kengenBunruiList =
                repository.findAllKengenBunrui();

        List<TantoKengenEntity> list = new ArrayList<>();
        for (com.daifuku.mcm.entity.KengenBunruiEntity bunrui : kengenBunruiList) {
            TantoKengenEntity kengen = new TantoKengenEntity();
            kengen.setTantoId(tantoId);
            kengen.setKengenbunruiId(bunrui.getKengenbunruiId());
            kengen.setKengenbunruiNk(bunrui.getKengenbunruiNk());
            // 元VB: RIYOKENGEN_KBN = McmConstant.RIYOKENGEN_KBN_NASI_CD
            kengen.setRiyokengenKbn(McmConstants.RIYOKENGEN_KBN_NASI_CD);
            list.add(kengen);
        }
        return list;
    }

    /**
     * 権限分類マスタ一覧取得（利用権限グリッドの補完表示用）
     * 元VB: McmKengenBunruiDataSet TableAdapter.Fill()
     * ※ 既存メソッドは一切削除せず、Repository の findAllKengenBunrui() を利用する。
     */
    @Transactional(readOnly = true)
    public List<com.daifuku.mcm.entity.KengenBunruiEntity> loadKengenBunruiList() {
        return repository.findAllKengenBunrui();
    }
}
