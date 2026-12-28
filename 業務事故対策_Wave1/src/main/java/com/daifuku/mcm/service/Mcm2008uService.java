package com.daifuku.mcm.service;

import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm2008uForm;
import com.daifuku.mcm.form.Mcm2008uForm.MitsumoriRowForm;
import com.daifuku.mcm.repository.Mcm2008uRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 【変換元】Mcm2008uScreen.vb
 * MCM2008U 審査・承認（店舗見積）サービス
 *
 * 承認時の添付Excel捺印（UpdateExcelReport）は Mcm2008uNatsuinService で行う。
 *
 * Web版省略:
 *   - メール送信（CPSendMailClass）
 */
@Service
public class Mcm2008uService {

    @Autowired
    private Mcm2008uRepository repository;

    @Autowired
    private Mcm2008uNatsuinService natsuinService;

    @Autowired
    private Mcm2004uService permissions;

    /** 【VB準拠】排他エラーメッセージ（FWM_0009E）の取得に使用 */
    @Autowired
    private MessageService messageService;

    /** 添付ファイルの保存ルート。MCM2003U と同一の保管場所を参照する。 */
    @org.springframework.beans.factory.annotation.Value("${mcm.file.upload-path:/opt/mcm/upload}")
    private String uploadPath;

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() および
     * Mcm2008uScreen.SYONINButton/SASHIMODOSHIButton.AuthorityIsThrough=False 相当。
     * 「店舗見積関連」（機能ID=MCM2008U）の実効権限が作成（"2"）の場合のみ、
     * 承認・差戻しを許可する。参照専用ユーザーは画面上のボタン非活性に加え、
     * サーバー側でも必ず検証する。
     */
    public boolean canUpdate(String user) {
        return "2".equals(permissions.getAuthority(user, "MCM2008U"));
    }

    /**
     * 添付ファイルの物理パスを解決する。
     * 【移植】MCM2003U の添付資料ダウンロードと同一の保管場所・同一の検証ロジックを使用する。
     *   保存ルート配下のファイルであること、通常ファイルであることを検証し、
     *   ディレクトリトラバーサルを防止する。
     *
     * @param umKihonMitsumoriId 店舗基本見積ID（対象行の特定に使用）
     * @param attachmentId       添付ID（MCM_UM_TENPU.UM_TENPU_ID）
     * @return 添付ファイルの物理パス
     * @throws java.io.IOException 保存先が不正な場合、またはファイルが存在しない場合
     */
    @Transactional(readOnly = true)
    public java.nio.file.Path resolveAttachment(BigDecimal umKihonMitsumoriId, BigDecimal attachmentId)
            throws java.io.IOException {
        Mcm2008uForm.TenpuRowForm target = repository.findTenpuByKihonMitsumoriId(umKihonMitsumoriId).stream()
            .filter(r -> r.getUmTenpuId() != null && r.getUmTenpuId().compareTo(attachmentId) == 0)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("添付資料が見つかりません。"));

        java.nio.file.Path root =
            java.nio.file.Paths.get(uploadPath).toAbsolutePath().normalize().toRealPath();
        java.nio.file.Path file =
            // VB移行データ（DIRECTORY=フルパス）とWeb版（DIRECTORY=フォルダ）の両形式に対応
            com.daifuku.mcm.common.McmTenpuPaths.resolve(target.getDirectory(), target.getTenpufileNk())
                .toAbsolutePath().normalize();
        if (!file.startsWith(root)
                || !java.nio.file.Files.isRegularFile(file)
                || !file.toRealPath().startsWith(root)) {
            throw new IllegalStateException("添付資料の保存先を確認してください。");
        }
        return file;
    }

    /**
     * 添付ファイル行を取得する（ダウンロード時のファイル名決定用）。
     *
     * @param umKihonMitsumoriId 店舗基本見積ID
     * @param attachmentId       添付ID
     * @return 添付ファイル行
     */
    @Transactional(readOnly = true)
    public Mcm2008uForm.TenpuRowForm findAttachmentRow(BigDecimal umKihonMitsumoriId, BigDecimal attachmentId) {
        return repository.findTenpuByKihonMitsumoriId(umKihonMitsumoriId).stream()
            .filter(r -> r.getUmTenpuId() != null && r.getUmTenpuId().compareTo(attachmentId) == 0)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("添付資料が見つかりません。"));
    }

    // ===================================================================
    // 申請一覧検索
    // 【変換元】Mcm2008uScreen.vb SearchButton_Click → Search()
    // ===================================================================

    @Transactional(readOnly = true)
    public List<MitsumoriRowForm> search(Mcm2008uForm form) {
        List<String> syouninJotaiList = buildSyouninJotaiList(form);
        String cd = form.getNonyusakiCd(), nk = form.getNonyusakiNk(), sid = form.getSupportId(), pnk = form.getPlantNk();
        // 【性能改善 A-01】従来は一覧の 1 行ごとに添付ファイル・取引先見積関連の SQL を実行していた（1.8 万行で約 3.6 万回、タイムアウト）。
        //   一覧と同じ条件で両方を 1 回ずつまとめて取得し、店舗基本見積IDで各行へ振り分ける（行ごとの内容・並び順は従来と同じ）。
        //   3 本の SQL は互いに依存しないため同時に実行する（SSMS 実測：一覧 1.0 秒、添付 3.9 秒、取引先見積関連 2.1 秒）。
        var rowsTask = java.util.concurrent.CompletableFuture.supplyAsync(
            () -> repository.search(cd, nk, sid, pnk, syouninJotaiList), SEARCH_POOL);
        var tenpuTask = java.util.concurrent.CompletableFuture.supplyAsync(
            () -> repository.findTenpuBySearch(cd, nk, sid, pnk, syouninJotaiList), SEARCH_POOL);
        var tvaTask = java.util.concurrent.CompletableFuture.supplyAsync(
            () -> repository.findTvaBySearch(cd, nk, sid, pnk, syouninJotaiList), SEARCH_POOL);
        List<MitsumoriRowForm> rows;
        java.util.Map<String, List<Mcm2008uForm.TenpuRowForm>> tenpu;
        java.util.Map<String, List<Mcm2008uForm.TvaRowForm>> tva;
        try {
            rows = rowsTask.join();
            tenpu = tenpuTask.join();
            tva = tvaTask.join();
        } catch (java.util.concurrent.CompletionException e) {
            rowsTask.cancel(true); tenpuTask.cancel(true); tvaTask.cancel(true);
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw e;
        }

        for (MitsumoriRowForm row : rows) {
            if (row.getUmKihonMitsumoriId() != null) {
                String key = Mcm2008uRepository.idKey(row.getUmKihonMitsumoriId());
                // 従来の 1 行ごとの SQL と同じく、該当がなければ空の一覧（行ごとに別のリスト）
                row.setTenpuList(new ArrayList<>(tenpu.getOrDefault(key, List.of())));
                row.setTvaList(new ArrayList<>(tva.getOrDefault(key, List.of())));
            }
        }
        return rows;
    }

    /**
     * 行ごとのチェックボックス選択可否を算出して設定する。
     * 【変換元】Mcm2008uScreen.vb Search() の CHECK_FLG_MITSUMORI_TextBox.ReadOnly 制御。
     *   ・審査中(1): 金額 &gt; 審査限度額（MitsumoriShinsaKin） → 選択不可
     *   ・承認中(2): 金額 &gt; 承認限度額（MitsumoriShoninKin） → 選択不可
     *   ・上記以外（承認済(3)/差戻し中(4)/審査中・承認中で限度額内） → VB版どおり
     *     ※承認済・差戻し中はそもそも承認/差戻し対象外のため選択不可とする。
     * サーバー側で確定した結果を Form に保持し、画面の disabled 制御に用いる。
     *
     * @param rows     検索結果行
     * @param userInfo ログインユーザー情報（限度額の取得元）。null の場合は限度額チェックを行わない。
     */
    public void applySelectable(List<MitsumoriRowForm> rows, UserInfo userInfo) {
        if (rows == null) {
            return;
        }
        BigDecimal shinsaKin = (userInfo != null) ? userInfo.getMitsumoriShinsaKinBigDecimal() : null;
        BigDecimal shoninKin = (userInfo != null) ? userInfo.getMitsumoriShoninKinBigDecimal() : null;

        for (MitsumoriRowForm row : rows) {
            String syouninJotai = trim(row.getSyouninJotai());
            BigDecimal kingaku = row.getKingaku();

            boolean selectable;
            if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
                // 審査中: 金額がNULLまたは審査限度額を超える場合は選択不可（fail-closed）
                selectable = !isOverLimit(kingaku, shinsaKin);
            } else if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
                // 承認中: 金額がNULLまたは承認限度額を超える場合は選択不可（fail-closed）
                selectable = !isOverLimit(kingaku, shoninKin);
            } else {
                // 承認済(3)/差戻し中(4) など、審査中・承認中以外は選択不可
                selectable = false;
            }
            row.setSelectable(selectable);
        }
    }

    /** 承認状態が審査中または承認中か（前後空白トリム比較）。 */
    public static boolean isPending(String syouninJotai) {
        String s = trim(syouninJotai);
        return McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(s)
            || McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(s);
    }

    /** 金額が限度額を超過しているか（限度額指定ありで金額NULLの場合も超過扱い）。 */
    private static boolean isOverLimit(BigDecimal kingaku, BigDecimal limit) {
        if (limit == null) {
            return false;
        }
        return kingaku == null || kingaku.compareTo(limit) > 0;
    }

    /** 審査・承認・差戻し共通の金額限度額チェック（DB最新金額・BigDecimal限度額で判定）。 */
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

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    // ===================================================================
    // 承認処理
    // 【変換元】Mcm2008uScreen.vb SYONINButton_Click
    //   審査中(1) → 承認中(2)
    //   承認中(2) → 承認済(3)
    //
    //   金額チェック:
    //   - 審査中行: KINGAKU > mitsumoriShinsaKin → エラー
    //   - 承認中行: KINGAKU > mitsumoriShoninKin → エラー
    // ===================================================================

    @Transactional(rollbackFor = Exception.class)
    public int approve(List<MitsumoriRowForm> checkedRows, UserInfo userInfo, String updateUser) {
        // 【不具合修正 通番3】updateUser は呼び出し元で取得した担当者名（LoginUserNames。VB: GetUpdateUser）。
        //   SHINSA_BY / SYOUNIN_BY / LASTUPDATE_BY はすべてこの値で登録する（従来 LASTUPDATE_BY はログインID、
        //   SHINSA_BY / SYOUNIN_BY は UserInfo.getUserName() で null の場合があった）。
        BigDecimal shinsaKin = (userInfo != null) ? userInfo.getMitsumoriShinsaKinBigDecimal() : null;
        BigDecimal shoninKin = (userInfo != null) ? userInfo.getMitsumoriShoninKinBigDecimal() : null;
        // 捺印の名前欄に使う氏名（MCM_MO_TANTO.TANTO_NK）。姓の抽出は捺印サービス側で行う。
        String userName = (userInfo != null) ? userInfo.getUserName() : null;

        // 実際に承認処理を行った件数。
        //   破棄・解約の除外後、審査中／承認中の有効な行が0件なら呼び出し元で MSG_0088G を表示する
        //   （VB版 SYONINButton_Click: 破棄・解約のチェックを外した後の件数チェック相当）。
        int processed = 0;

        for (MitsumoriRowForm row : checkedRows) {
            // 破棄・解約は承認対象外（VB版 SYONINButton_Click 冒頭「破棄・解約のチェックをはずす」相当）。
            //   破棄・解約の行はチェック可能だが、承認実行時に処理対象から除外する。
            //   不正リクエストでチェックが付いていてもサーバー側で確実に除外する。
            //   JOTAI の前後空白はトリムして判定する（表示側は #strings.trim で吸収済みのため揃える）。
            String jotai = (row.getJotai() != null) ? row.getJotai().trim() : null;
            if (McmConstants.JOTAI_HAKI.equals(jotai) || McmConstants.JOTAI_KAIYAKU.equals(jotai)) {
                continue;
            }

            // 【VB準拠】処理対象は一覧表示時点の承認状態が審査中・承認中の行（前後空白トリム比較）
            //   （VB: shoninRow.SYOUNIN_JOTAI = 審査中 Or 承認中）。
            if (!isPending(row.getSyouninJotai())) {
                continue;
            }
            // 【VB準拠】VB は押下時に GetData で行を取り直し、取り直した状態・金額で分岐・捺印・更新していた。
            //   Web版は UPDLOCK,HOLDLOCK 付きでDB最新値（承認状態・状態・金額）を取り直し、更新完了まで直列化する。
            //   行が無い場合は VB と同じく何もしない。
            java.util.Optional<Mcm2008uRepository.LockedMitsumori> currentOpt =
                repository.lockCurrent(row.getUmKihonMitsumoriId());
            if (currentOpt.isEmpty()) {
                continue;
            }
            Mcm2008uRepository.LockedMitsumori current = currentOpt.get();
            // 検索後に破棄・解約へ変更された行はDB最新値で除外する
            if (McmConstants.JOTAI_HAKI.equals(current.jotai())
                    || McmConstants.JOTAI_KAIYAKU.equals(current.jotai())) {
                continue;
            }
            String syouninJotai = current.syouninJotai();
            BigDecimal kingaku = current.kingaku();

            if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
                checkAmountLimit(current.shoruiNo(), syouninJotai, kingaku, shinsaKin, shoninKin);
                // 【変換元】SYONINButton_Click: 捺印押下（審査印）→ 成功後に承認状態を更新
                //   【不具合修正 通番3】SHINSA_BY・LASTUPDATE_BY とも VB版どおり担当者名（updateUser）
                //   捺印は承認処理がロールバックされると捺印前の内容に戻る（Mcm2008uNatsuinService.registerRestore）。
                natsuinService.stamp(row.getUmKihonMitsumoriId(), syouninJotai, userName);
                // 【VB準拠】更新0件 → DBConcurrencyException → FWM_0009E（例外でクリック全体をロールバック）
                if (repository.approveShinsachu(row.getUmKihonMitsumoriId(), syouninJotai, updateUser, updateUser) != 1) {
                    throw exclusiveError();
                }
                processed++;

            } else if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
                checkAmountLimit(current.shoruiNo(), syouninJotai, kingaku, shinsaKin, shoninKin);
                // 【変換元】SYONINButton_Click: 捺印押下（承認印）→ 成功後に承認状態を更新
                //   【不具合修正 通番3】SYOUNIN_BY・LASTUPDATE_BY とも VB版どおり担当者名（updateUser）
                natsuinService.stamp(row.getUmKihonMitsumoriId(), syouninJotai, userName);
                // 【VB準拠】更新0件 → FWM_0009E
                if (repository.approveShoninchu(row.getUmKihonMitsumoriId(), syouninJotai, updateUser, updateUser) != 1) {
                    throw exclusiveError();
                }
                processed++;
            }
        }
        return processed;
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】Mcm2008uScreen.vb SASHIMODOSHIButton_Click
    //   審査中(1) / 承認中(2) のみ差戻し可
    // ===================================================================

    @Transactional(rollbackFor = Exception.class)
    public int reject(List<MitsumoriRowForm> checkedRows, UserInfo userInfo, String loginUser) {
        BigDecimal shinsaKin = (userInfo != null) ? userInfo.getMitsumoriShinsaKinBigDecimal() : null;
        BigDecimal shoninKin = (userInfo != null) ? userInfo.getMitsumoriShoninKinBigDecimal() : null;
        int processed = 0;

        for (MitsumoriRowForm row : checkedRows) {
            if (!isPending(row.getSyouninJotai())) {
                continue;
            }
            // 【VB準拠】VB は押下時に GetData で行を取り直し、取り直した値を Original_* として
            //   WHERE 句に含めて UPDATE していた（取り直した承認状態に関わらず差戻しにする）。
            //   Web版は UPDLOCK,HOLDLOCK 付きで取り直し、DB最新金額で限度額を検証する（approve と共通化）。
            //   行が無い場合は VB と同じく何もしない。
            java.util.Optional<Mcm2008uRepository.LockedMitsumori> currentOpt =
                repository.lockCurrent(row.getUmKihonMitsumoriId());
            if (currentOpt.isEmpty()) {
                continue;
            }
            Mcm2008uRepository.LockedMitsumori current = currentOpt.get();
            checkAmountLimit(current.shoruiNo(), current.syouninJotai(), current.kingaku(), shinsaKin, shoninKin);
            // 【VB準拠】更新0件 → DBConcurrencyException → FWM_0009E（クリック全体をロールバック）
            if (repository.sashimodoshi(row.getUmKihonMitsumoriId(), current.syouninJotai(), loginUser) != 1) {
                throw exclusiveError();
            }
            processed++;
        }
        return processed;
    }

    /**
     * 【VB準拠】排他エラー（CPComponentUtility.HandleException: DBConcurrencyException → FWM_0009E）を生成する。
     *   コントローラは他のエラーと同じくメッセージを flash の error に設定して一覧へ戻る。
     */
    private ExclusiveControlException exclusiveError() {
        return new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
    }

    // ===================================================================
    // private
    // ===================================================================

    /** 【性能改善 A-01】検索の SQL を同時に実行するためのスレッド（画面の検索 1 回につき 3 本使う） */
    private static final java.util.concurrent.ExecutorService SEARCH_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(6, r -> {
                Thread t = new Thread(r, "mcm2008u-search");
                t.setDaemon(true);
                return t;
            });

    private List<String> buildSyouninJotaiList(Mcm2008uForm form) {
        List<String> list = new ArrayList<>();
        if (form.isShinsachu())    list.add(McmConstants.SHONINJOTAI_SHINSACHU_CD);
        if (form.isShoninchu())    list.add(McmConstants.SHONINJOTAI_SHONINCHU_CD);
        if (form.isShoninzumi())   list.add(McmConstants.SHONINJOTAI_SHONINZUMI_CD);
        if (form.isSashimodoshi()) list.add(McmConstants.SHONINJOTAI_SASHIMODOSHI_CD);
        return list;
    }
}
