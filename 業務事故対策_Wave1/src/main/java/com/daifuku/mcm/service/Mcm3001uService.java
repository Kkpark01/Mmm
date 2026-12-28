package com.daifuku.mcm.service;

import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm3001uForm;
import com.daifuku.mcm.form.Mcm3001uForm.RowForm;
import com.daifuku.mcm.form.Mcm3001uForm.TenpuRowForm;
import com.daifuku.mcm.repository.Mcm3001uRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 【変換元】Mcm3001uScreen.vb
 * MCM3001U 承認申請一覧サービス
 *
 * 取引先契約（TK: kensakuKbn=1）と店舗見積（UM: kensakuKbn=2）を
 * ラジオボタン切り替えで検索・承認・差戻しする。
 *
 * 承認時の添付Excel捺印:
 *   - 取引先契約（TK）: Mcm1011uNatsuinService で捺印する（MCM1011Uと同一仕様）
 *   - 店舗見積（UM）: .xlsx は Mcm2008uNatsuinService（MCM2008Uと同一処理）、
 *                     .xls / .xlsm は Mcm3001uTenpoNatsuinService で捺印する
 *
 * Web版省略:
 *   - メール送信
 */
@Service
public class Mcm3001uService {

    @Autowired
    private Mcm3001uRepository repository;

    /** 【VB準拠】排他エラーメッセージ（FWM_0009E）の取得に使用 */
    @Autowired
    private MessageService messageService;

    /**
     * 【移植】元VB: Mcm3001uExcel.UpdateExcelReport()（KENSAKU_KBN_TORIHIKISAKI）
     *   取引先契約の捺印はMCM1011Uと同じ仕様（対象シート「契約手続依頼書①」、
     *   図形 shinsa_* / shonin_*、見本 stp_*）のため、MCM1011Uの捺印サービスを再利用する。
     *   捺印対象の添付（MCM_TK_TENPU）の取得もMCM1011Uのリポジトリを読み取りのみで利用する。
     */
    @Autowired
    private Mcm1011uNatsuinService tkNatsuinService;

    @Autowired
    private com.daifuku.mcm.repository.Mcm1011uRepository tkTenpuRepository;

    /**
     * 【移植】元VB: Mcm3001uExcel.UpdateExcelReport()（KENSAKU_KBN_TENPO）
     *   店舗見積の捺印はMCM2008Uと同じ仕様（対象シート「見積総括表」「保守見積総括表(原価）」、
     *   図形 shinsa_* / shonin_*、見本 stp_*）のため、MCM2008Uの捺印サービスを再利用する。
     */
    @Autowired
    private Mcm2008uNatsuinService natsuinService;

    /**
     * 店舗見積の .xls / .xlsm への捺印（MCM1011U と同じく .xls / .xlsx / .xlsm を対象にするため）。
     *   .xlsx は上記 natsuinService（MCM2008U と同一処理）、.xls / .xlsm は本サービスで捺印する。
     */
    @Autowired
    private Mcm3001uTenpoNatsuinService tenpoNatsuinService;

    private static final int KENSAKU_KBN_TK = 1;

    /** 【性能改善 A-06／A-08】検索の SQL を同時に実行するためのスレッド（画面の検索 1 回につき 2 本使う） */
    private static final java.util.concurrent.ExecutorService SEARCH_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "mcm3001u-search");
                t.setDaemon(true);
                return t;
            });

    /** 添付ファイルの保存ルート。MCM2003U/MCM2008U と同一の保管場所を参照する。 */
    @org.springframework.beans.factory.annotation.Value("${mcm.file.upload-path:/opt/mcm/upload}")
    private String uploadPath;

    // ===================================================================
    // 検索
    // 【変換元】Mcm3001uScreen.vb KensakuButton_Click → Search()
    //   kensakuKbn=1: MCM_TK_KEIYAKU / MCM_TK_KIKAN
    //   kensakuKbn=2: MCM_UM_KIHON_MITSUMORI
    //   各行に添付ファイル一覧をセット（N+1: VB版と同様の単一IDクエリ）
    // ===================================================================

    @Transactional(readOnly = true)
    public List<RowForm> search(Mcm3001uForm form, UserInfo userInfo) {
        List<String> syouninJotaiList = buildSyouninJotaiList(form);
        List<String> jotaiList = buildJotaiList(form);

        int kensakuKbn = form.getKensakuKbn();
        String cd = form.getNonyusakiCd(), nk = form.getNonyusakiNk(), sid = form.getSupportId(), pnk = form.getPlantNk();
        boolean tk = kensakuKbn == KENSAKU_KBN_TK;
        // 【性能改善 A-06／A-08】従来は一覧の 1 行ごとに添付の SQL を実行していた（約 2 万行で約 2 万回）。
        //   一覧と同じ条件で添付を 1 回でまとめて取得し、relationId（TK=TK_KIKAN_ID／UM=UM_KIHON_MITSUMORI_ID）で
        //   各行へ振り分ける（行ごとの内容・並び順は従来と同じ）。一覧と添付の 2 本の SQL は同時に実行する。
        var rowsTask = java.util.concurrent.CompletableFuture.supplyAsync(() -> tk
            ? repository.searchTorihikisaki(cd, nk, sid, pnk, syouninJotaiList, jotaiList)
            : repository.searchTenpo(cd, nk, sid, pnk, syouninJotaiList, jotaiList), SEARCH_POOL);
        var tenpuTask = java.util.concurrent.CompletableFuture.supplyAsync(() -> tk
            ? repository.findTkTenpuBySearch(cd, nk, sid, pnk, syouninJotaiList, jotaiList)
            : repository.findUmTenpuBySearch(cd, nk, sid, pnk, syouninJotaiList, jotaiList), SEARCH_POOL);
        List<RowForm> rows;
        java.util.Map<String, List<TenpuRowForm>> tenpu;
        try {
            rows = rowsTask.join();
            tenpu = tenpuTask.join();
        } catch (java.util.concurrent.CompletionException e) {
            rowsTask.cancel(true); tenpuTask.cancel(true);
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw e;
        }
        for (RowForm row : rows) {
            if (row.getRelationId() != null) {
                // 【VB準拠 通番2066】取引先契約は「期間ID＋行の区切り」で振り分ける（同じ期間の承認済の行と審査中の行で添付を分ける）
                String key = tk ? Mcm3001uRepository.tkTenpuKey(row.getRelationId(), row.getHistoryKey())
                                : Mcm3001uRepository.idKey(row.getRelationId());
                // 従来の 1 行ごとの SQL と同じく、該当がなければ空の一覧（行ごとに別のリスト）
                row.setTenpuList(new ArrayList<>(tenpu.getOrDefault(key, List.of())));
            }
        }

        // 【移植】元VB Mcm3001uScreen 検索後のグリッド制御（金額チェック）。
        //   各行の承認状態・金額・限度額から CHECK_FLG の ReadOnly 相当を決定する。
        for (RowForm row : rows) {
            row.setCheckDisabled(isCheckDisabled(row, kensakuKbn, userInfo));
        }
        return rows;
    }

    /**
     * チェックボックスを選択不可（VB版 CHECK_FLG.ReadOnly=True 相当）とすべきか判定する。
     * 【移植】元VB Mcm3001uScreen 検索後グリッド制御:
     *   ・審査中(1): 金額 > 審査限度額（TK=KeiyakuShinsaKin / UM=MitsumoriShinsaKin）→ 不可
     *   ・承認中(2): 金額 > 承認限度額（TK=KeiyakuShoninKin / UM=MitsumoriShoninKin）→ 不可
     *   ・上記以外（承認済(3)/差戻中(4)等）: 無条件で不可
     * 限度額判定は承認処理（approve）と同一条件を用い、判定ロジックの重複を避ける。
     *
     * @param row        対象行
     * @param kensakuKbn 申請内容区分（1=TK, 2=UM）
     * @param userInfo   ログインユーザー情報（限度額の取得元。null時は限度額判定なし）
     * @return 選択不可とする場合 true
     */
    private boolean isCheckDisabled(RowForm row, int kensakuKbn, UserInfo userInfo) {
        String syouninJotai = row.getSyouninJotai() == null ? null : row.getSyouninJotai().trim();
        BigDecimal kingaku = row.getKingaku();

        if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
            // 審査中: 金額がNULLまたは審査限度額を超過している場合は選択不可（fail-closed）
            BigDecimal shinsaKin = (userInfo == null) ? null
                : (kensakuKbn == KENSAKU_KBN_TK
                    ? userInfo.getKeiyakuShinsaKinBigDecimal() : userInfo.getMitsumoriShinsaKinBigDecimal());
            return isOverLimit(kingaku, shinsaKin);
        }
        if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
            // 承認中: 金額がNULLまたは承認限度額を超過している場合は選択不可（fail-closed）
            BigDecimal shoninKin = (userInfo == null) ? null
                : (kensakuKbn == KENSAKU_KBN_TK
                    ? userInfo.getKeiyakuShoninKinBigDecimal() : userInfo.getMitsumoriShoninKinBigDecimal());
            return isOverLimit(kingaku, shoninKin);
        }
        // 審査中/承認中以外（承認済・差戻中など）は選択不可
        return true;
    }

    /** 金額が限度額を超過しているか（限度額指定ありで金額NULLの場合も超過扱い）。 */
    private boolean isOverLimit(BigDecimal kingaku, BigDecimal limit) {
        if (limit == null) {
            return false;
        }
        return kingaku == null || kingaku.compareTo(limit) > 0;
    }

    /** DB最新金額・BigDecimal限度額で限度額チェックを行う（限度額指定ありで金額NULLの場合も拒否）。 */
    private static void checkAmountLimit(String shoruiNo, String syouninJotai, BigDecimal kingaku,
                                         BigDecimal shinsaKin, BigDecimal shoninKin) {
        String label;
        BigDecimal limit;
        if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
            label = "審査限度額";
            limit = shinsaKin;
        } else if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
            label = "承認限度額";
            limit = shoninKin;
        } else {
            return;
        }
        if (limit == null) {
            return;
        }
        if (kingaku == null) {
            throw new McmBusinessException(
                "書類NO[" + shoruiNo + "]の金額が取得できないため、" + label + "（"
                + limit.toPlainString() + "円）の確認ができません。");
        }
        if (kingaku.compareTo(limit) > 0) {
            throw new McmBusinessException(
                "書類NO[" + shoruiNo + "]の金額（"
                + kingaku.toPlainString() + "円）が" + label + "（"
                + limit.toPlainString() + "円）を超えています。");
        }
    }

    // ===================================================================
    // 承認処理
    // 【変換元】Mcm3001uScreen.vb SYONINButton_Click
    //   TK: 審査中(1)→承認中(2)  approveShinsachu(tkKeiyakuId, tkKikanId)
    //       承認中(2)→承認済(3)  approveShoninchu(tkKeiyakuId, tkKikanId)
    //   UM: 審査中(1)→承認中(2)  approveShinsachu(umKihonMitsumoriId)
    //       承認中(2)→承認済(3)  approveShoninchu(umKihonMitsumoriId)
    //
    //   金額チェック（超過時は McmBusinessException）:
    //     TK審査中: kingaku > keiyakuShinsaKin
    //     TK承認中: kingaku > keiyakuShoninKin
    //     UM審査中: kingaku > mitsumoriShinsaKin
    //     UM承認中: kingaku > mitsumoriShoninKin
    // ===================================================================

    /**
     * 審査・承認処理。
     *
     * @param checkedRows 選択行
     * @param kensakuKbn  検索区分（取引先契約／見積）
     * @param userInfo    ログインユーザー情報（金額上限・捺印氏名に使用）
     * @param updateUser  審査者・承認者・更新者に登録する担当者名
     * @return 取引先契約で、契約の承認状態が審査中・承認中だった行の数（VB の shoriCount。店舗見積は -1）
     */
    @Transactional(rollbackFor = Exception.class)
    public int approve(List<RowForm> checkedRows, int kensakuKbn, UserInfo userInfo, String updateUser) {
        int processed = 0;
        // 【VB準拠 通番123】破棄・解約の申請は承認の対象にしない（呼び出し元でも除外済み。不正なリクエストに備えてここでも除く）
        checkedRows = excludeHakiKaiyaku(checkedRows);
        if (kensakuKbn == KENSAKU_KBN_TK) {
            BigDecimal shinsaKin = (userInfo != null) ? userInfo.getKeiyakuShinsaKinBigDecimal() : null;
            BigDecimal shoninKin = (userInfo != null) ? userInfo.getKeiyakuShoninKinBigDecimal() : null;
            // 捺印の名前欄に使う氏名（MCM_MO_TANTO.TANTO_NK）。姓の抽出は捺印サービス側で行う。
            String tkUserName = (userInfo != null) ? userInfo.getUserName() : null;
            // 【不具合修正】審査者・承認者（SHINSA_BY／SHONIN_BY）は担当者名（VB版 GetUpdateUser・MCM1011U と同じ）。
            String tkApprover = approverName(tkUserName, updateUser);
            // 契約ID → このクリックで最初に取り直した契約の承認状態。
            //   同じ契約の期間を複数選択した場合、2行目以降は契約を再度進めず、1行目と同じ遷移で期間・添付を更新する
            //   （VB は行ごとに GetData し直すため同一トランザクション内で更新後の状態を読み、契約が2段階進み得た）。
            java.util.Map<String, String> tkFirstState = new java.util.HashMap<>();
            for (RowForm row : checkedRows) {
                // 【VB準拠】処理対象は一覧表示時点の承認状態が審査中・承認中の行
                if (!isPending(row.getSyouninJotai())) {
                    continue;
                }
                // 【VB準拠】VB は押下時に MCM_TK_KEIYAKUTableAdapter.GetData(TK_KEIYAKU_ID) で契約を取り直し、
                //   取り直した契約の承認状態（SHONINJOTAI）で分岐・捺印・更新していた。
                //   Web版は UPDLOCK,HOLDLOCK 付きでDB最新値（承認状態・状態・金額）を取り直す（期間・添付もロック）。
                java.util.Optional<Mcm3001uRepository.LockedRow> currentOpt =
                    repository.lockTkCurrent(row.getTkKeiyakuId(), row.getRelationId());
                if (currentOpt.isEmpty()) {
                    continue;
                }
                Mcm3001uRepository.LockedRow current = currentOpt.get();
                // 検索後に破棄・解約へ変更された契約はDB最新値で除外する
                if (McmConstants.JOTAI_HAKI.equals(current.jotai())
                        || McmConstants.JOTAI_KAIYAKU.equals(current.jotai())) {
                    continue;
                }
                String key = Mcm3001uRepository.idKey(row.getTkKeiyakuId());
                boolean keiyakuDone = tkFirstState.containsKey(key);
                if (!keiyakuDone) {
                    tkFirstState.put(key, current.syouninJotai());
                }
                String syouninJotai = tkFirstState.get(key);
                // 契約の UPDATE の WHERE 句に使う承認状態（同じクリックで更新済みの契約は null＝契約を更新しない）
                String originalJotai = keiyakuDone ? null : syouninJotai;
                BigDecimal kingaku = current.kingaku();
                if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
                    checkAmountLimit(current.shoruiNo(), syouninJotai, kingaku, shinsaKin, shoninKin);
                    // 【変換元】SYONINButton_Click(KENSAKU_KBN_TORIHIKISAKI): 捺印押下（審査印）→ 成功後に承認状態を更新
                    // relationId = TK_KIKAN_ID, tkKeiyakuId = TK_KEIYAKU_ID
                    //   捺印は承認処理がロールバックされると捺印前の内容に戻る（Mcm1011uNatsuinService）。
                    stampTk(row, syouninJotai, tkUserName);
                    // 【VB準拠】更新0件 → DBConcurrencyException → FWM_0009E（クリック全体をロールバック）
                    if (repository.approveTkShinsachu(row.getTkKeiyakuId(), row.getRelationId(), originalJotai,
                            tkApprover, updateUser) != 1) {
                        throw exclusiveError();
                    }
                    processed++;
                } else if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
                    checkAmountLimit(current.shoruiNo(), syouninJotai, kingaku, shinsaKin, shoninKin);
                    // 【変換元】SYONINButton_Click(KENSAKU_KBN_TORIHIKISAKI): 捺印押下（承認印）→ 成功後に承認状態を更新
                    stampTk(row, syouninJotai, tkUserName);
                    // 【VB準拠】更新0件 → FWM_0009E
                    if (repository.approveTkShoninchu(row.getTkKeiyakuId(), row.getRelationId(), originalJotai,
                            tkApprover, updateUser) != 1) {
                        throw exclusiveError();
                    }
                    processed++;
                } else {
                    // 【VB準拠】契約が審査中・承認中でなくても、VB は期間の添付の承認状態を1段進める
                    //   （SYONINButton_Click の添付の更新は契約の状態を見ない）。契約・期間は変えず、捺印もせず、処理件数に入れない。
                    repository.advanceTkTenpu(row.getRelationId(), tkApprover, updateUser);
                }
            }
        } else {
            BigDecimal shinsaKin = (userInfo != null) ? userInfo.getMitsumoriShinsaKinBigDecimal() : null;
            BigDecimal shoninKin = (userInfo != null) ? userInfo.getMitsumoriShoninKinBigDecimal() : null;
            // 捺印の名前欄に使う氏名（MCM_MO_TANTO.TANTO_NK）。姓の抽出は捺印サービス側で行う。
            String userName = (userInfo != null) ? userInfo.getUserName() : null;
            // 【不具合修正】審査者・承認者（SHINSA_BY／SYOUNIN_BY）は担当者名（VB版・MCM2008U と同じ）。
            String umApprover = approverName(userName, updateUser);
            for (RowForm row : checkedRows) {
                // 【VB準拠】処理対象は一覧表示時点の承認状態が審査中・承認中の行
                if (!isPending(row.getSyouninJotai())) {
                    continue;
                }
                // 【VB準拠】VB は押下時に MCM_UM_KIHON_MITSUMORITableAdapter.GetData で行を取り直し、
                //   取り直した承認状態で分岐・捺印・更新していた。Web版は UPDLOCK,HOLDLOCK 付きでDB最新値（承認状態・状態・金額）を取り直す。
                //   行が無い場合は何もしない。
                java.util.Optional<Mcm3001uRepository.LockedRow> currentOpt =
                    repository.lockUmCurrent(row.getRelationId());
                if (currentOpt.isEmpty()) {
                    continue;
                }
                Mcm3001uRepository.LockedRow current = currentOpt.get();
                // 検索後に破棄・解約へ変更された見積はDB最新値で除外する
                if (McmConstants.JOTAI_HAKI.equals(current.jotai())
                        || McmConstants.JOTAI_KAIYAKU.equals(current.jotai())) {
                    continue;
                }
                String syouninJotai = current.syouninJotai();
                BigDecimal kingaku = current.kingaku();
                if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
                    checkAmountLimit(current.shoruiNo(), syouninJotai, kingaku, shinsaKin, shoninKin);
                    // 【変換元】SYONINButton_Click(KENSAKU_KBN_TENPO): 捺印押下（審査印）→ 成功後に承認状態を更新
                    //   relationId = UM_KIHON_MITSUMORI_ID
                    natsuinService.stamp(row.getRelationId(), syouninJotai, userName);      // .xlsx
                    tenpoNatsuinService.stamp(row.getRelationId(), syouninJotai, userName); // .xls / .xlsm
                    // 【VB準拠】更新0件 → FWM_0009E（捺印はロールバック時に捺印前へ戻る）
                    if (repository.approveUmShinsachu(row.getRelationId(), syouninJotai, umApprover, updateUser) != 1) {
                        throw exclusiveError();
                    }
                } else if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
                    checkAmountLimit(current.shoruiNo(), syouninJotai, kingaku, shinsaKin, shoninKin);
                    // 【変換元】SYONINButton_Click(KENSAKU_KBN_TENPO): 捺印押下（承認印）→ 成功後に承認状態を更新
                    natsuinService.stamp(row.getRelationId(), syouninJotai, userName);      // .xlsx
                    tenpoNatsuinService.stamp(row.getRelationId(), syouninJotai, userName); // .xls / .xlsm
                    // 【VB準拠】更新0件 → FWM_0009E
                    if (repository.approveUmShoninchu(row.getRelationId(), syouninJotai, umApprover, updateUser) != 1) {
                        throw exclusiveError();
                    }
                }
            }
        }
        return kensakuKbn == KENSAKU_KBN_TK ? processed : -1;
    }

    /**
     * 審査者・承認者として保存する名前を返す。
     * 【不具合修正】従来はログインIDを保存しており、同じ列に担当者名を保存する MCM1011U／MCM2008U と
     *   値が食い違っていた。担当者名（MCM_MO_TANTO.TANTO_NK）を優先し、未設定の場合だけ
     *   操作者を特定できるようログインIDを保存する。
     * 【不具合修正 通番3】呼び出し元（Mcm3001uController）は updateUser に共通処理 LoginUserNames の担当者名を渡すため、
     *   代替値も担当者名（TANTO_NK が空の担当者のみログインID）となり、LASTUPDATE_BY と同じ値になる。
     *
     * @param userName   UserInfo の担当者名（MCM_MO_TANTO.TANTO_NK）
     * @param updateUser 更新者（LASTUPDATE_BY）に登録する担当者名（userName が空のときの代替値）
     * @return 審査者・承認者として保存する名前
     */
    static String approverName(String userName, String updateUser) {
        return (userName != null && !userName.isBlank()) ? userName.trim() : updateUser;
    }

    /**
     * 取引先契約の添付Excel（契約手続依頼書①）へ審査印・承認印を押す。
     * 【変換元】Mcm3001uScreen.vb SYONINButton_Click(KENSAKU_KBN_TORIHIKISAKI) / Mcm3001uExcel
     *   VB版は契約の承認状態（審査中→審査印 / 承認中→承認印）で、承認状態を更新する添付に捺印する。
     *   捺印処理は MCM1011U の Mcm1011uNatsuinService をそのまま使う（ロールバック時の原本復元も同サービスが行う）。
     *   【VB準拠 通番419】対象添付は直後の承認更新（Mcm3001uRepository#advanceTkTenpu）で承認状態を進める添付
     *     （承認状態が審査中(1)・承認中(2)のもの）とする。作成中・承認済・差戻中の添付には押さない。
     *     従来は契約が承認中の場合に承認済以外（作成中・差戻中を含む）のすべてに押していた。
     *
     * @param row          承認対象行（relationId = TK_KIKAN_ID）
     * @param syouninJotai 更新前の契約の承認状態（1=審査中 / 2=承認中）
     * @param userName     ログインユーザーの氏名
     */
    private void stampTk(RowForm row, String syouninJotai, String userName) {
        List<com.daifuku.mcm.form.Mcm1011uForm.TenpuRowForm> targets = new ArrayList<>();
        for (var tenpu : tkTenpuRepository.findTenpuByKikanId(row.getRelationId())) {
            String state = tenpu.getShoninjotai();
            boolean target = McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(state)
                || McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(state);
            if (!target) continue;
            // VB版どおり契約の承認状態で審査印／承認印を決める。
            tenpu.setShoninjotai(syouninJotai);
            targets.add(tenpu);
        }
        if (targets.isEmpty()) return;

        var stampRow = new com.daifuku.mcm.form.Mcm1011uForm.KeiyakuRowForm();
        stampRow.setTkKeiyakuId(row.getTkKeiyakuId());
        stampRow.setTkKikanId(row.getRelationId());
        stampRow.setPendingAttachments(targets);
        tkNatsuinService.stamp(List.of(stampRow), userName);
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】Mcm3001uScreen.vb SASHIMODOSHIButton_Click
    //   審査中(1) / 承認中(2) のみ差戻し可
    // ===================================================================

    /**
     * 差戻し処理。
     *
     * @param checkedRows 選択行
     * @param kensakuKbn  検索区分（取引先契約／見積）
     * @param updateUser  更新者（LASTUPDATE_BY）に登録する担当者名
     * @return 実際に差戻し更新を行った件数
     */
    @Transactional(rollbackFor = Exception.class)
    public int reject(List<RowForm> checkedRows, int kensakuKbn, String updateUser) {
        // 【VB準拠】VB は押下時に GetData で行を取り直し、取り直した値を Original_* として WHERE 句に含めて
        //   UPDATE していた（取り直した承認状態に関わらず差戻しにする）。Web版は UPDLOCK,HOLDLOCK 付きで取り直し、
        //   WHERE 句に取り直した承認状態を含める。更新0件 → DBConcurrencyException → FWM_0009E。
        //   行が無い場合は VB と同じく何もしない。
        int processed = 0;
        if (kensakuKbn == KENSAKU_KBN_TK) {
            for (RowForm row : checkedRows) {
                if (isPending(row.getSyouninJotai())) {
                    java.util.Optional<String> current = repository.lockTk(row.getTkKeiyakuId(), row.getRelationId());
                    if (current.isEmpty()) {
                        continue;
                    }
                    if (repository.rejectTk(row.getTkKeiyakuId(), row.getRelationId(), current.get(), updateUser) != 1) {
                        throw exclusiveError();
                    }
                    processed++;
                }
            }
        } else {
            for (RowForm row : checkedRows) {
                if (isPending(row.getSyouninJotai())) {
                    java.util.Optional<String> current = repository.lockUm(row.getRelationId());
                    if (current.isEmpty()) {
                        continue;
                    }
                    if (repository.rejectUm(row.getRelationId(), current.get(), updateUser) != 1) {
                        throw exclusiveError();
                    }
                    processed++;
                }
            }
        }
        return processed;
    }

    /** 一覧表示時点の承認状態が審査中・承認中か（前後空白トリム比較。VB: shoninRow.SYOUNIN_JOTAI = 審査中 Or 承認中） */
    public static boolean isPending(String syouninJotai) {
        String s = syouninJotai == null ? null : syouninJotai.trim();
        return McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(s)
            || McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(s);
    }

    /**
     * 【VB準拠 通番123】状態（JOTAI）が破棄・解約の行を除いた一覧を返す。
     *   元VB SYONINButton_Click 冒頭「状態が破棄・解約のチェックをはずす」相当（取引先契約・店舗見積とも）。
     *   JOTAI の前後空白は除いて判定する（MCM2008U と同じ）。差戻しは VB でも状態を見ないため対象外。
     */
    public static List<RowForm> excludeHakiKaiyaku(List<RowForm> rows) {
        List<RowForm> result = new ArrayList<>();
        for (RowForm row : rows) {
            String jotai = (row.getJotai() != null) ? row.getJotai().trim() : null;
            if (McmConstants.JOTAI_HAKI.equals(jotai) || McmConstants.JOTAI_KAIYAKU.equals(jotai)) {
                continue;
            }
            result.add(row);
        }
        return result;
    }

    /**
     * 【VB準拠】排他エラー（CPComponentUtility.HandleException: DBConcurrencyException → FWM_0009E）を生成する。
     *   コントローラは他のエラーと同じくメッセージを flash の error に設定して一覧へ戻る。
     */
    private ExclusiveControlException exclusiveError() {
        return new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
    }

    // ===================================================================
    // 添付ファイルダウンロード
    // 【移植】MCM2008U(Mcm2008uService)の添付資料ダウンロードと同一の
    //   保管場所・検証ロジックを使用する。TK/UM で添付検索元テーブルが異なる。
    //     kensakuKbn=1(TK): MCM_TK_TENPU（relationId = TK_KIKAN_ID）
    //     kensakuKbn=2(UM): MCM_UM_TENPU（relationId = UM_KIHON_MITSUMORI_ID）
    // ===================================================================

    /**
     * 添付ファイル行を取得する（ダウンロード時のファイル名決定用）。
     *
     * @param kensakuKbn 申請内容区分（1=TK, 2=UM）
     * @param relationId TK時=TK_KIKAN_ID / UM時=UM_KIHON_MITSUMORI_ID
     * @param tenpuId    添付ID（MCM_TK_TENPU.TK_TENPU_ID / MCM_UM_TENPU.UM_TENPU_ID）
     * @return 添付ファイル行
     */
    @Transactional(readOnly = true)
    public TenpuRowForm findAttachmentRow(int kensakuKbn, BigDecimal relationId, BigDecimal tenpuId) {
        return findTenpuList(kensakuKbn, relationId).stream()
            .filter(t -> t.getTenpuId() != null && t.getTenpuId().compareTo(tenpuId) == 0)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("添付資料が見つかりません。"));
    }

    /**
     * 添付ファイルの物理パスを解決する。
     * 保存ルート配下の通常ファイルであることを検証し、ディレクトリトラバーサルを防止する。
     *
     * @param kensakuKbn 申請内容区分（1=TK, 2=UM）
     * @param relationId TK時=TK_KIKAN_ID / UM時=UM_KIHON_MITSUMORI_ID
     * @param tenpuId    添付ID
     * @return 添付ファイルの物理パス
     * @throws java.io.IOException 保存先が不正な場合、またはファイルが存在しない場合
     */
    @Transactional(readOnly = true)
    public java.nio.file.Path resolveAttachment(int kensakuKbn, BigDecimal relationId, BigDecimal tenpuId)
            throws java.io.IOException {
        TenpuRowForm target = findAttachmentRow(kensakuKbn, relationId, tenpuId);

        java.nio.file.Path root =
            java.nio.file.Paths.get(uploadPath).toAbsolutePath().normalize().toRealPath();
        java.nio.file.Path file =
            // VB移行データ・MCM1005U（DIRECTORY=フルパス）とWeb版MCM2003U（DIRECTORY=フォルダ）の両形式に対応
            com.daifuku.mcm.common.McmTenpuPaths.resolve(target.getDirectory(), target.getTenpufileNk())
                .toAbsolutePath().normalize();
        if (!file.startsWith(root)
                || !java.nio.file.Files.isRegularFile(file)
                || !file.toRealPath().startsWith(root)) {
            throw new IllegalStateException("添付資料の保存先を確認してください。");
        }
        return file;
    }

    private List<TenpuRowForm> findTenpuList(int kensakuKbn, BigDecimal relationId) {
        if (kensakuKbn == KENSAKU_KBN_TK) {
            return repository.findTenpuByKikanId(relationId);
        }
        return repository.findTenpuByKihonMitsumoriId(relationId);
    }

    // ===================================================================
    // private
    // ===================================================================

    private List<String> buildSyouninJotaiList(Mcm3001uForm form) {
        List<String> list = new ArrayList<>();
        if (form.isShinsachu())    list.add(McmConstants.SHONINJOTAI_SHINSACHU_CD);
        if (form.isShoninchu())    list.add(McmConstants.SHONINJOTAI_SHONINCHU_CD);
        if (form.isShoninzumi())   list.add(McmConstants.SHONINJOTAI_SHONINZUMI_CD);
        if (form.isSashimodoshi()) list.add(McmConstants.SHONINJOTAI_SASHIMODOSHI_CD);
        return list;
    }

    private List<String> buildJotaiList(Mcm3001uForm form) {
        List<String> list = new ArrayList<>();
        if (form.isJotaiMitsumori()) list.add(McmConstants.JOTAI_MITSUMORI);
        if (form.isJotaiKeiyaku())   list.add(McmConstants.JOTAI_KEIYAKU);
        if (form.isJotaiHaki())      list.add(McmConstants.JOTAI_HAKI);
        if (form.isJotaiKaiyaku())   list.add(McmConstants.JOTAI_KAIYAKU);
        return list;
    }
}
