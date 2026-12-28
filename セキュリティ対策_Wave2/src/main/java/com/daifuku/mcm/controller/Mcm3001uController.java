package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm2008uConstants;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm3001uForm;
import com.daifuku.mcm.form.Mcm3001uForm.RowForm;
import com.daifuku.mcm.service.Mcm2004uService;
import com.daifuku.mcm.service.Mcm3001uService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 【変換元】Mcm3001uScreen.vb
 * MCM3001U 承認申請一覧コントローラ
 *
 * 元イベント対応:
 *   KensakuButton_Click      → search (POST /mcm3001u/search)
 *   SYONINButton_Click       → approve (POST /mcm3001u/approve)
 *   SASHIMODOSHIButton_Click → reject (POST /mcm3001u/reject)
 *   書類NOリンク（UM）        → link/mcm2003u (GET /mcm3001u/link/mcm2003u)
 *
 * 【VB準拠 通番415】旧はウィンドウごとに画面（条件・一覧・申請内容）を持ち、別のウィンドウで開き直しても先の画面は変わらない。
 *   新はブラウザのタブごと（tabId）に、検索の条件・申請内容（取引先契約・店舗見積）・一覧をセッションに持つ（MCM2008U の通番413 と同じ方式）。
 *   ・tabId の無い入口（メニューの /mcm3001u?menu=1 → /mcm3001u）では、新しい tabId で開いた直後の状態にする。
 *   ・検索・承認・差戻し・添付の取得は、そのタブの tabId の一覧と申請内容を使う（別のタブで検索しても、先のタブの一覧は入れ替わらない）。
 *   ・セッションの名前に画面ID（MCM3001U）を含めない。メニューから開いたときの共通処理（MenuEntryResetInterceptor）は
 *     名前に画面IDを含む値を消すため、含めると別のタブでメニューから開き直しただけで、先のタブの一覧が消える（旧と違う）。
 *   ・MCM3001U へ戻ってくる画面は無い（MCM1005U の戻り先はメニュー、MCM2003U は別のウィンドウ）ため、
 *     MCM2008U の sessionStorage による tabId の引継ぎは入れない。
 */
@Controller
@RequestMapping("/mcm3001u")
public class Mcm3001uController extends BaseController {

    @Autowired
    private Mcm3001uService service;

    /**
     * 【移植】元VB: CPSettingInfo.GetUserInfo.GetAuthorityDivision("機能ID") 相当。
     *   機能ID単位の実効権限区分を取得するため、既存の共通取得手段
     *   （MCM2008U と同一の Mcm2004uService#getAuthority）を再利用する。
     */
    @Autowired
    private Mcm2004uService authorityService;

    /**
     * 【VB準拠 通番415】タブごとの状態（tabId → 状態）。
     *   名前に画面ID（mcm3001u）を含めない：MenuEntryResetInterceptor がメニューから開いたときに消すのは
     *   名前に画面IDを含む値のため、含めると別のタブの一覧まで消える（旧はウィンドウごとに独立）。
     */
    private static final String SESSION_TAB_STATES = "MCM_3001U_TAB_STATES";
    /** タブごとの検索条件はこの数まで持つ（古いタブから捨てる。MCM2008U と同じ） */
    private static final int MAX_TAB_STATES = 100;
    /** 一覧（検索結果）は、新しく検索・表示したタブからこの数まで持つ（MCM2008U と同じ）。捨てたタブは保存した条件で検索し直す */
    private static final int MAX_TAB_RESULTS = 5;

    /** タブの状態。form の rows が一覧。rowsKept=false は一覧を捨てた（次に使うときに検索し直す） */
    private static final class TabState implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        Mcm3001uForm form;
        boolean rowsKept;
        long resultSeq;
    }

    /** 申請内容ラジオボタンの基準機能ID（取引先契約=MCM1005U / 店舗見積=MCM2003U） */
    private static final String FUNCTION_ID_TK = "MCM1005U";
    private static final String FUNCTION_ID_UM = "MCM2003U";

    /** 申請内容ラジオボタン値（TK=取引先契約 / UM=店舗見積） */
    private static final int KENSAKU_KBN_TK = 1;
    private static final int KENSAKU_KBN_UM = 2;

    /**
     * 検索条件のみバインドを許可し、rows[*] 等の検索結果・金額・承認状態の偽造バインド（Mass Assignment）を遮断する。
     */
    @Override
    @InitBinder
    public void initBinder(org.springframework.web.bind.WebDataBinder binder) {
        super.initBinder(binder);
        binder.setAllowedFields(
            "kensakuKbn",
            "nonyusakiCd", "nonyusakiNk", "supportId", "plantNk",
            "shinsachu", "shoninchu", "shoninzumi", "sashimodoshi",
            "jotaiMitsumori", "jotaiKeiyaku", "jotaiHaki", "jotaiKaiyaku");
    }

    // ===================================================================
    // 初期表示
    // ===================================================================

    // 【VB準拠 通番415】tabId なし（メニューから開いた等）：新しい tabId で開いた直後の状態を作り、そのタブの URL へ移す。
    //   tabId あり：そのタブの条件と一覧を出す。状態が無い（捨てた・セッションが変わった）タブは開き直す。
    // 【VB準拠 通番2053】開いた直後だけ、フォーカスを状態の「破棄」に当てる（フラッシュ属性 initialFocus）。
    //   旧 CPBaseForm.InitializeFocus：画面の初期フォーカスの指定が無いため、最初に追加した部品
    //   （Mcm3001uScreen.Designer.vb 777行 JOTAI_HAKICheckBox）にフォーカスを当てる。検索・承認・差戻しの後の再表示では当てない。
    @GetMapping
    public String index(@RequestParam(required = false) String tabId,
                        Model model, HttpSession session, RedirectAttributes ra) {
        // 【移植】元VB: Mcm3001uScreen_Load() の申請内容ラジオボタン権限制御。
        //   MCM1005U（取引先契約）/ MCM2003U（店舗見積）の実効権限区分により
        //   TK / UM ラジオの活性・初期選択を決定する。
        //   ・区分が「作成(2)」または「参照(1)」→ 当該ラジオを活性
        //   ・TKが「作成」「参照」以外 → TKを非活性とし、UMを初期選択する
        boolean canSelectTk = hasReferableAuthority(FUNCTION_ID_TK);
        boolean canSelectUm = hasReferableAuthority(FUNCTION_ID_UM);

        Mcm3001uForm form = formOf(session, tabId);
        if (form == null) {
            form = new Mcm3001uForm();
            // 【移植】元VB: TK権限が「作成」「参照」以外の場合は店舗見積(UM)を初期選択する。
            //   両ラジオとも無効な場合は未選択(0)とし、TK/UM へのフォールバックを防ぐ。
            //   タブに既存Formがある場合（検索後の再表示など）は選択済みの
            //   kensakuKbn を維持し、初期化で上書きしない。
            if (canSelectTk) {
                form.setKensakuKbn(KENSAKU_KBN_TK);
            } else if (canSelectUm) {
                form.setKensakuKbn(KENSAKU_KBN_UM);
            } else {
                form.setKensakuKbn(0);
            }
            String id = newTabId();
            putState(session, id, form);
            ra.addFlashAttribute("initialFocus", true);
            // 状態の無いタブで承認・差戻しをしたときのメッセージ（フラッシュ属性）は、開き直した画面へ引き継ぐ
            for (String key : new String[] { "message", "error" }) {
                Object v = model.getAttribute(key);
                if (v != null) ra.addFlashAttribute(key, v);
            }
            return tabPath(id);
        }
        model.addAttribute("tabId", tabId);
        model.addAttribute("initialFocus", Boolean.TRUE.equals(model.getAttribute("initialFocus")));
        addKingakuLimits(model, session);
        // 見出し帯の「担当者名（ログインID）」（共通仕様1.1章）。初期表示・検索・承認・差戻し後の再表示（PRG）はすべてこの経路を通る
        setCommonAttributes(model, session);
        // 承認・差戻しボタンの活性制御
        // 【移植】元VB: SASHIMODOSHIButton/SYONINButton.AuthorityIsThrough=False
        //   更新権限がなければ参照権限とみなし、承認・差戻しを不可（非表示）とする。
        //   検索系コントロールは AuthorityIsThrough=True のため制御対象外。
        // 【差分一覧 通番79】この画面の機能の権限で判定する（承認・差戻しの要求と同じ）
        model.addAttribute("canApprove", hasScreenUpdateAuthority());
        // 申請内容ラジオボタンの活性制御フラグ（テンプレートで th:disabled に使用）
        model.addAttribute("canSelectTk", canSelectTk);
        model.addAttribute("canSelectUm", canSelectUm);
        model.addAttribute("form", form);
        // 【VB準拠 通番2071】MCM_UM_MITSUMORIDataGridView.AuthorityIsThrough=False：参照の権限では一覧が読み取り専用になり、
        //   チェックを付けられない。更新の権限が無い場合は全行のチェックを選択不可にする（従来は参照の権限でも選べた）。
        model.addAttribute("rowsJson", rowsJson(form.getRows(), hasScreenUpdateAuthority()));
        return "mcm3001u/index";
    }

    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /*
     * 【性能改善 A-06／A-08】一覧（約 2 万行）と行ごとの添付を全件 HTML に出力せず、JSON で渡して
     *   mcm3001u.js が見えている行・選択した行の分だけ作る。1 行＝配列。並びは mcm3001u.js の F（列番号の定義）と一致させること。
     *   値は従来のテンプレートと同じもの（ID は th:value・URL と同じ toString()、承認状態・状態は元の値（従来の th:switch も
     *   前後の空白を除かない）、金額の表示は #numbers.formatInteger(kingaku, 1, 'COMMA') と同じく整数・3 桁区切り）。
     */
    private String rowsJson(List<RowForm> rows, boolean canCheck) {
        var out = new java.util.ArrayList<Object[]>(rows == null ? 0 : rows.size());
        var fmt = new java.text.DecimalFormat("#,##0", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.ROOT));
        if (rows != null) {
            for (RowForm r : rows) {
                var tenpu = new java.util.ArrayList<Object[]>();
                if (r.getTenpuList() != null) {
                    for (var t : r.getTenpuList()) tenpu.add(new Object[] { str(t.getTenpuId()), t.getTenpufileNk(), t.getDirectory() });
                }
                out.add(new Object[] {
                    str(r.getRelationId()), str(r.getTkKeiyakuId()), r.getSyouninJotai(), r.getShoruiNo(),
                    r.getKaisiDt(), r.getKeiyakujikantai(), r.getTorihikisakiNk(), r.getNonyusakiNk(),
                    // 【VB準拠】Mcm3001uScreen.Designer.vb KINGAKU_MITSUMORI_TextBox：Format = "C0"（通貨＝「¥」+3桁区切り）。MCM1011U・MCM2008U と同じ「¥」を付ける
                    r.getSupportId(), r.getPlantNk(), r.getKingaku() == null ? "" : "¥" + fmt.format(r.getKingaku()),
                    r.getIraitantoNk(), r.getJotai(), r.isCheckDisabled() || !canCheck, tenpu });
            }
        }
        try {
            // <script type="application/json"> に埋め込むため < をエスケープする
            return objectMapper.writeValueAsString(out).replace("<", "\\u003c");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("MCM3001U 一覧データの作成に失敗しました", e);
        }
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }

    /**
     * 【移植】元VB: Mcm3001uScreen_Load() の権限判定条件
     *   keiyakuMenuAuthorityDivision.Equals(AUTHORITY_DIVISION_UPDATE) Or
     *   keiyakuMenuAuthorityDivision.Equals(AUTHORITY_DIVISION_INSPECTION)
     *
     * 指定機能IDの実効権限区分が「作成(2)」または「参照(1)」の場合に true を返す。
     * 権限行が無い場合は null が返り得るため null 安全に判定する。
     *
     * @param functionId 判定対象の機能ID（MCM1005U / MCM2003U）
     * @return 「作成」または「参照」権限を持つ場合 true
     */
    private boolean hasReferableAuthority(String functionId) {
        String division = authorityService.getAuthority(getLoginUserId(), functionId);
        return AppConstants.AUTHORITY_DIVISION_UPDATE.equals(division)
            || AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(division);
    }

    /**
     * 選択された申請内容区分（1=取引先契約:MCM1005U / 2=店舗見積:MCM2003U）が有効かつ参照可能権限を持つか検証する。
     * 両ラジオ無効時や不正値（1/2以外）のフォールバックを防止する。
     */
    private boolean isAllowedKensakuKbn(int kensakuKbn) {
        if (kensakuKbn == KENSAKU_KBN_TK) {
            return hasReferableAuthority(FUNCTION_ID_TK);
        }
        if (kensakuKbn == KENSAKU_KBN_UM) {
            return hasReferableAuthority(FUNCTION_ID_UM);
        }
        return false;
    }

    // ===================================================================
    // 検索
    // 【変換元】KensakuButton_Click → Search()
    //   kensakuKbn ラジオボタンにより TK / UM を切り替えて検索
    // ===================================================================

    @PostMapping("/search")
    public String search(@ModelAttribute Mcm3001uForm form,
                         @RequestParam(required = false) String tabId,
                         HttpSession session, RedirectAttributes ra) {
        // 【VB準拠 通番415】検索の結果は、このタブ（tabId）の一覧として持つ
        String id = isBlank(tabId) ? newTabId() : tabId;
        if (!isAllowedKensakuKbn(form.getKensakuKbn())) {
            logger.warn("MCM3001U 検索権限なし: kensakuKbn={}, userId={}", form.getKensakuKbn(), getLoginUserId());
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }
        try {
            // 金額チェック（チェックボックス選択不可判定）に限度額が必要なため UserInfo を渡す。
            List<RowForm> rows = service.search(form, getLoginUserInfo(session));
            form.setRows(rows);
            putState(session, id, form);
            if (rows.isEmpty()) {
                // 【VB準拠 通番2055】MSG_0002E（見出し「検索エラー」）
                ra.addFlashAttribute("message", "検索結果が1件も存在しません。");
            }
        } catch (Exception e) {
            logger.error("MCM3001U 検索中にエラーが発生しました", e);
            form.setRows(java.util.List.of());
            ra.addFlashAttribute("error", "検索中にエラーが発生しました。");
            putState(session, id, form);
        }
        return tabPath(id);
    }

    // ===================================================================
    // 承認処理
    // 【変換元】SYONINButton_Click
    //   審査中(1)→承認中(2)、承認中(2)→承認済(3)
    //   TK: approveTkShinsachu / approveTkShoninchu
    //   UM: approveUmShinsachu / approveUmShoninchu
    // ===================================================================

    @PostMapping("/approve")
    public String approve(
            @RequestParam(value = "checkedIds", required = false) List<BigDecimal> checkedIds,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        requireUpdateAuthority();

        // 【VB準拠 通番415】対象は、このタブ（tabId）が出していた一覧の行。申請内容（取引先契約・店舗見積）もこのタブのもの
        Mcm3001uForm savedForm = formOf(session, tabId);
        if (savedForm == null || checkedIds == null || checkedIds.isEmpty()) {
            // 【VB準拠 通番2055】MSG_0088G（見出し「入力エラー」）
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return tabPath(tabId);
        }
        if (!isAllowedKensakuKbn(savedForm.getKensakuKbn())) {
            logger.warn("MCM3001U 承認権限なし: kensakuKbn={}, userId={}", savedForm.getKensakuKbn(), getLoginUserId());
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }

        List<RowForm> checkedRows = savedForm.getRows().stream()
            .filter(r -> checkedIds.stream()
                .anyMatch(id -> id.compareTo(r.getRelationId()) == 0))
            .collect(Collectors.toList());

        if (checkedRows.isEmpty()) {
            // 【VB準拠 通番2055】MSG_0088G（見出し「入力エラー」）
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return tabPath(tabId);
        }

        // 【VB準拠 通番123】元VB SYONINButton_Click 冒頭:
        //   ① チェックした行のうち状態（JOTAI）が破棄・解約の行のチェックを外す
        //   ② 残りのチェック行に承認状態が審査中・承認中の行が無ければ MSG_0088G を表示して中止する
        checkedRows = Mcm3001uService.excludeHakiKaiyaku(checkedRows);
        if (checkedRows.stream().noneMatch(r -> Mcm3001uService.isPending(r.getSyouninJotai()))) {
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return tabPath(tabId);
        }

        UserInfo userInfo = getLoginUserInfo(session);
        int processed;
        try {
            // 【不具合修正 通番3】審査者・承認者・更新者には担当者名（VB: GetUpdateUser）を登録する。
            processed = service.approve(checkedRows, savedForm.getKensakuKbn(), userInfo, getLoginUserNameForUpdate());
        } catch (McmBusinessException | ExclusiveControlException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return tabPath(tabId);
        } catch (Exception e) {
            logger.error("MCM3001U 承認処理中にエラーが発生しました", e);
            ra.addFlashAttribute("error", "承認処理中にエラーが発生しました。");
            return tabPath(tabId);
        }
        try {
            List<RowForm> updated = service.search(savedForm, userInfo);
            savedForm.setRows(updated);
            putState(session, tabId, savedForm);
            // 【変換元】VB SYONINButton_Click: MSG_0090G（MCM2008U と同一文言）
            // 【VB準拠】取引先契約で契約を1件も進めていなければ、完了の知らせを出さない（shoriCount = 0）
            if (processed != 0) ra.addFlashAttribute("message", "審査・承認を完了しました。");
        } catch (Exception e) {
            logger.error("MCM3001U 承認後の再検索中にエラーが発生しました", e);
            savedForm.setRows(java.util.List.of());
            putState(session, tabId, savedForm);
            ra.addFlashAttribute("message", processed != 0
                ? "承認は完了しましたが、一覧を再取得できません。再検索してください。"
                : "一覧を再取得できません。再検索してください。");
        }
        return tabPath(tabId);
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】SASHIMODOSHIButton_Click
    //   審査中(1) / 承認中(2) のみ差戻し可
    // ===================================================================

    @PostMapping("/reject")
    public String reject(
            @RequestParam(value = "checkedIds", required = false) List<BigDecimal> checkedIds,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        requireUpdateAuthority();

        // 【VB準拠 通番415】対象は、このタブ（tabId）が出していた一覧の行。申請内容（取引先契約・店舗見積）もこのタブのもの
        Mcm3001uForm savedForm = formOf(session, tabId);
        if (savedForm == null || checkedIds == null || checkedIds.isEmpty()) {
            // 【VB準拠 通番2055】MSG_0126E（見出し「入力エラー」）
            ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            return tabPath(tabId);
        }
        if (!isAllowedKensakuKbn(savedForm.getKensakuKbn())) {
            logger.warn("MCM3001U 差戻し権限なし: kensakuKbn={}, userId={}", savedForm.getKensakuKbn(), getLoginUserId());
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }

        List<RowForm> checkedRows = savedForm.getRows().stream()
            .filter(r -> checkedIds.stream()
                .anyMatch(id -> id.compareTo(r.getRelationId()) == 0))
            .collect(Collectors.toList());

        if (checkedRows.isEmpty()
                || checkedRows.stream().noneMatch(r -> Mcm3001uService.isPending(r.getSyouninJotai()))) {
            // 【VB準拠 通番2055】MSG_0126E（見出し「入力エラー」）
            ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            return tabPath(tabId);
        }

        int processed;
        try {
            // 【不具合修正 通番3】更新者（LASTUPDATE_BY）には担当者名（VB: GetUpdateUser）を登録する。
            processed = service.reject(checkedRows, savedForm.getKensakuKbn(), getLoginUserNameForUpdate());
        } catch (McmBusinessException | ExclusiveControlException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return tabPath(tabId);
        } catch (Exception e) {
            logger.error("MCM3001U 差戻し処理中にエラーが発生しました", e);
            ra.addFlashAttribute("error", "差戻し処理中にエラーが発生しました。");
            return tabPath(tabId);
        }
        try {
            List<RowForm> updated = service.search(savedForm, getLoginUserInfo(session));
            savedForm.setRows(updated);
            putState(session, tabId, savedForm);
            if (processed > 0) {
                // 【変換元】VB SASHIMODOSHIButton_Click: MSG_0096G
                ra.addFlashAttribute("message", "差戻しを完了しました。");
            } else {
                // 【VB準拠 通番2055】MSG_0126E（0件更新時は完了表示しない）
                ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            }
        } catch (Exception e) {
            logger.error("MCM3001U 差戻し後の再検索中にエラーが発生しました", e);
            savedForm.setRows(java.util.List.of());
            putState(session, tabId, savedForm);
            if (processed > 0) {
                ra.addFlashAttribute("message", "差戻しは完了しましたが、一覧を再取得できません。再検索してください。");
            } else {
                ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            }
        }
        return tabPath(tabId);
    }

    // ===================================================================
    // MCM2003U 参照リンク（UM書類NO）
    // 【変換元】VB版: 書類NOクリック → seniMotoKbn=4 で MCM2003U を参照モードで開く
    // MCM2003U はセッション経由で umKihonMitsumoriId を受け取るため中継が必要。
    // ===================================================================

    // 【VB準拠 通番2072】旧は一覧の行のリンクからだけ開く（MCM_UM_MITSUMORIDataGridView_CellContentClick）。
    //   新もそのタブの一覧（tabId）にある申請だけを開く（MCM2008U の通番2037 と同じ）。一覧に無い申請は開かずに一覧へ戻す。
    @GetMapping("/link/mcm1005u")
    public String linkToMcm1005u(
            @RequestParam("tkKeiyakuId") BigDecimal tkKeiyakuId,
            @RequestParam(value = "torihikisakiNk", required = false) String torihikisakiNk,
            @RequestParam(value = "nonyusakiNk", required = false) String nonyusakiNk,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        Mcm3001uForm tabForm = formOf(session, tabId);
        if (!hasReferableAuthority(FUNCTION_ID_TK)) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }
        if (!inList(tabForm, KENSAKU_KBN_TK, r -> r.getTkKeiyakuId(), tkKeiyakuId)) {
            ra.addFlashAttribute("error", NOT_IN_LIST);
            return tabPath(tabId);
        }
        session.setAttribute("mcm1005u.keiyakuId", tkKeiyakuId);
        session.setAttribute("mcm1005u.seniMotoKbn", 5);
        session.setAttribute("mcm1005u.returnTo", "/menu");
        if (torihikisakiNk != null) session.setAttribute("mcm1005u.torihikisakiNk", torihikisakiNk);
        else session.removeAttribute("mcm1005u.torihikisakiNk");
        if (nonyusakiNk != null) session.setAttribute("mcm1005u.nonyusakiNk", nonyusakiNk);
        else session.removeAttribute("mcm1005u.nonyusakiNk");
        return "redirect:/mcm1005u";
    }

    @GetMapping("/link/mcm2003u")
    public String linkToMcm2003u(
            @RequestParam("umKihonMitsumoriId") BigDecimal umKihonMitsumoriId,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        // 【VB準拠 通番2072】そのタブの一覧（店舗見積）にある見積だけを開く
        Mcm3001uForm tabForm = formOf(session, tabId);
        if (!hasReferableAuthority(FUNCTION_ID_UM)) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }
        if (!inList(tabForm, KENSAKU_KBN_UM, r -> r.getRelationId(), umKihonMitsumoriId)) {
            ra.addFlashAttribute("error", NOT_IN_LIST);
            return tabPath(tabId);
        }
        // 【差分一覧 通番360】MCM2003U を開くたびにタブのキー（wk）を発行し、キーごとに見積ID・遷移元区分を持つ
        return "redirect:/mcm2003u?wk=" + Mcm2003uWorks.open(session, java.util.Map.of(
                Mcm2003uWorks.ID, umKihonMitsumoriId,
                Mcm2003uWorks.SENIMOTO_KBN, Mcm2008uConstants.SENIMOTO_KBN_SHONIN));
    }

    // ===================================================================
    // 添付ファイルダウンロード
    // 【移植】MCM2008U と同一。ファイル名リンク押下でファイルを開く。
    //   セッションの検索結果に含まれる relationId の添付のみ許可し、任意IDでの取得を防止する。
    //   ファイル実体が無い場合は一覧へ戻し「該当ファイルが存在しません。」を表示する（【VB準拠 通番2055】MSG_0109E）。
    // ===================================================================

    @GetMapping("/attachment")
    public Object attachment(
            @RequestParam("relationId") BigDecimal relationId,
            @RequestParam("tenpuId") BigDecimal tenpuId,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {

        // セッションの検索結果に含まれる relationId かつ tenpuId の添付のみ許可（改ざん防止）
        // 【VB準拠 通番415】このタブ（tabId）の一覧と申請内容を使う
        Mcm3001uForm savedForm = formOf(session, tabId);
        boolean allowed = savedForm != null && savedForm.getRows() != null
            && relationId != null && tenpuId != null
            && isAllowedKensakuKbn(savedForm.getKensakuKbn())
            && savedForm.getRows().stream()
                .filter(r -> r.getRelationId() != null
                    && r.getRelationId().compareTo(relationId) == 0)
                .anyMatch(r -> r.getTenpuList() != null
                    && r.getTenpuList().stream()
                        .anyMatch(t -> t.getTenpuId() != null
                            && t.getTenpuId().compareTo(tenpuId) == 0));
        if (!allowed) {
            ra.addFlashAttribute("error", "該当ファイルが存在しません。");
            return tabPath(tabId);
        }

        int kensakuKbn = savedForm.getKensakuKbn();
        try {
            Mcm3001uForm.TenpuRowForm row =
                service.findAttachmentRow(kensakuKbn, relationId, tenpuId);
            java.nio.file.Path file = service.resolveAttachment(kensakuKbn, relationId, tenpuId);
            org.springframework.core.io.Resource resource =
                new org.springframework.core.io.FileSystemResource(file);

            return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .header("Content-Disposition",
                    org.springframework.http.ContentDisposition.attachment()
                        .filename(row.getTenpufileNk(), java.nio.charset.StandardCharsets.UTF_8)
                        .build().toString())
                .body(resource);
        } catch (Exception e) {
            // ファイル実体が存在しない／保存先不正などの場合は一覧へ戻し、メッセージを表示する。
            ra.addFlashAttribute("error", "該当ファイルが存在しません。");
            return tabPath(tabId);
        }
    }

    // ===================================================================
    // private
    // ===================================================================

    // ----- 【VB準拠 通番415】タブごとの状態（MCM2008U の通番413 と同じ方式） -----

    @SuppressWarnings("unchecked")
    private static Map<String, TabState> tabStateMap(HttpSession session) {
        Object existing = session.getAttribute(SESSION_TAB_STATES);
        if (existing instanceof Map<?, ?> m) return (Map<String, TabState>) m;
        Map<String, TabState> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_TAB_STATES, map);
        return map;
    }

    /** タブの状態を返す（無ければ null） */
    private static TabState findState(HttpSession session, String tabId) {
        if (isBlank(tabId)) return null;
        synchronized (session) {
            return tabStateMap(session).get(tabId);
        }
    }

    /** タブの状態を入れる。古いタブの状態・一覧は数の上限で捨てる */
    private static void putState(HttpSession session, String tabId, Mcm3001uForm form) {
        synchronized (session) {
            Map<String, TabState> map = tabStateMap(session);
            // 新しさの番号は、このセッションの中の最大＋1。アプリの外の数（static）にすると、セッションを残したまま
            //   アプリを起動し直したとき（開発時の devtools など）に番号が戻り、新しく検索したタブの一覧を古いと見て捨ててしまう。
            long nextSeq = map.values().stream().mapToLong(s -> s.resultSeq).max().orElse(0L) + 1;
            TabState state = map.remove(tabId);   // 入れ直して「新しい」タブにする
            if (state == null) state = new TabState();
            while (map.size() >= MAX_TAB_STATES) map.remove(map.keySet().iterator().next());
            state.form = form;
            state.rowsKept = true;
            state.resultSeq = nextSeq;
            map.put(tabId, state);
            map.values().stream()
                .filter(s -> s.rowsKept)
                .sorted((x, y) -> Long.compare(y.resultSeq, x.resultSeq))
                .skip(MAX_TAB_RESULTS)
                .forEach(s -> { s.rowsKept = false; s.form.setRows(new java.util.ArrayList<>()); });
            session.setAttribute(SESSION_TAB_STATES, map);
        }
    }

    /** タブの条件と一覧を返す。一覧を捨てたタブは保存した条件で検索し直す。タブの状態が無ければ null */
    private Mcm3001uForm formOf(HttpSession session, String tabId) {
        TabState state = findState(session, tabId);
        if (state == null || state.form == null) return null;
        if (!state.rowsKept) {
            if (isAllowedKensakuKbn(state.form.getKensakuKbn())) {
                List<RowForm> rows = service.search(state.form, getLoginUserInfo(session));
                state.form.setRows(rows);
            } else {
                state.form.setRows(java.util.List.of());
            }
            putState(session, tabId, state.form);
        }
        return state.form;
    }

    /** 【VB準拠 通番2072】一覧に無い申請のリンクを開こうとしたときの知らせ（MCM2008U の通番2037 と同じ文言） */
    private static final String NOT_IN_LIST = "該当の申請が一覧にありません。再検索してください。";

    /** タブの一覧が指定の申請内容で、その ID の行があるか */
    private static boolean inList(Mcm3001uForm form, int kensakuKbn,
                                  java.util.function.Function<RowForm, BigDecimal> idOf, BigDecimal id) {
        return form != null && id != null && form.getKensakuKbn() == kensakuKbn && form.getRows() != null
            && form.getRows().stream().anyMatch(r -> idOf.apply(r) != null && idOf.apply(r).compareTo(id) == 0);
    }

    private static String newTabId() {
        return java.util.UUID.randomUUID().toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** そのタブの画面へのリダイレクト先（tabId が無ければ入口。入口で新しい tabId を作る） */
    private static String tabPath(String tabId) {
        return isBlank(tabId) ? "redirect:/mcm3001u"
            : "redirect:/mcm3001u?tabId=" + java.net.URLEncoder.encode(tabId, java.nio.charset.StandardCharsets.UTF_8);
    }

    private void addKingakuLimits(Model model, HttpSession session) {
        UserInfo userInfo = getLoginUserInfo(session);
        model.addAttribute("keiyakuShinsaKin",
            (userInfo != null) ? userInfo.getKeiyakuShinsaKin() : null);
        model.addAttribute("keiyakuShoninKin",
            (userInfo != null) ? userInfo.getKeiyakuShoninKin() : null);
        model.addAttribute("mitsumoriShinsaKin",
            (userInfo != null) ? userInfo.getMitsumoriShinsaKin() : null);
        model.addAttribute("mitsumoriShoninKin",
            (userInfo != null) ? userInfo.getMitsumoriShoninKin() : null);
    }

    @Override
    protected String getScreenTitle() { return "承認申請一覧"; }

    @Override
    protected String getFunctionId() { return "MCM3001U"; }
}
