package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.form.Mcm1011uForm;
import com.daifuku.mcm.form.Mcm1011uForm.KeiyakuRowForm;
import com.daifuku.mcm.service.Mcm1011uService;
import com.daifuku.mcm.service.Mcm2004uService;

/**
 * 【変換元】Mcm1011uScreen.vb
 * MCM1011U 審査・承認（取引先契約）コントローラ
 *
 * 元イベント対応:
 *   KensakuButton_Click    → search (POST /mcm1011u/search)
 *   ShoninButton_Click     → approve (POST /mcm1011u/approve)
 *   SashimodoshiButton_Click → reject (POST /mcm1011u/reject)
 */
@Controller
@RequestMapping("/mcm1011u")
public class Mcm1011uController extends BaseController {

    @Autowired
    private Mcm1011uService service;

    @Autowired
    private Mcm2004uService authorityService;

    private static final String SESSION_FORM = "MCM1011U_FORM";
    private static final String SESSION_OWNER = "MCM1011U_OWNER";
    private static final String SESSION_LIST_VERSION = "MCM1011U_LIST_VERSION";
    /**
     * 【性能改善 A-02／A-05】POST（検索・承認・差戻し）で検索した直後のリダイレクト先（GET）では、同じ検索をやり直さない。
     *   値は検索した時刻（ミリ秒）。GET で1回だけ使い、FRESH_MILLIS を過ぎたものは使わない（F5・他画面からの戻りは従来どおり再検索）。
     */
    private static final String SESSION_FRESH = "MCM1011U_FRESH_SEARCH";
    private static final long FRESH_MILLIS = 30_000L;
    /**
     * 【VB準拠 通番1599】承認・差戻しをサーバーで断ったときに選んでいた行（行の版の文字。fingerprint）。
     *   自画面を出し直して検索し直した後、版が同じでチェックできる行だけチェックを戻す。
     *   版が変わった行は戻さない（検索し直すとサーバーが比べる基準も新しい一覧になるため、戻すと
     *   ほかの人が進めた申請を、利用者が気づかないまま 1 段進めることになる）。
     *   別のタブで一覧が更新されたとき・選んだ値が不正なときは戻さない（基準の一覧が画面と違うため）。
     */
    private static final String FLASH_RESTORE_CHECKS = "mcm1011uRestoreChecks";

    /**
     * 行の版の文字を作る。Mcm1011uService#validateCurrent が「検索したときと同じか」を比べる値と同じ項目を並べる。
     *
     * @param r 一覧の行
     * @return 版の文字
     */
    static String fingerprint(KeiyakuRowForm r) {
        var b = new StringBuilder(r.getRowKey());
        java.util.function.Consumer<Object> add = v -> b.append('\u0001').append(v == null ? "" : v.toString());
        add.accept(r.getShoninjotai());
        add.accept(r.getContractState());
        add.accept(r.getJotai());
        add.accept(r.getLastupdateDt());
        add.accept(r.getPeriodVersion());
        add.accept(r.getKingaku() == null ? null : r.getKingaku().stripTrailingZeros().toPlainString());
        if (r.getPendingAttachments() != null) for (var t : r.getPendingAttachments()) {
            add.accept(t.getTkTenpuId() == null ? null : t.getTkTenpuId().stripTrailingZeros().toPlainString());
            add.accept(t.getShoninjotai());
            add.accept(t.getLastupdateDt());
            add.accept(t.getDirectory());
            add.accept(t.getTenpufileNk());
        }
        return b.toString();
    }

    private static java.util.ArrayList<String> fingerprints(List<KeiyakuRowForm> rows) {
        return rows.stream().map(Mcm1011uController::fingerprint).collect(Collectors.toCollection(java.util.ArrayList::new));
    }

    /** POST で検索した直後であることを記録する */
    private static void markFresh(HttpSession session) {
        session.setAttribute(SESSION_FRESH, System.currentTimeMillis());
    }

    /** POST で検索した直後のリダイレクト先なら true を返す（印は1回で消す） */
    private static boolean consumeFresh(HttpSession session) {
        Object at = session.getAttribute(SESSION_FRESH);
        session.removeAttribute(SESSION_FRESH);
        return at instanceof Long t && System.currentTimeMillis() - t <= FRESH_MILLIS;
    }

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() 相当。
     *   「取引先契約関連」（機能ID=MCM1011U）権限が「作成」でなければ承認・差戻しを許可しない（fail-closed）。
     */
    private boolean canUpdate() {
        return hasUpdateAuthority() && service.canUpdate(getLoginUserId());
    }

    /**
     * 参照系エンドポイント（画面表示・検索・添付DL・契約リンク）の機能ID単位権限チェック（fail-closed）。
     *   全体ロール（hasInspectionAuthority）に加え、MCM1011U の機能ID単位権限が
     *   「参照(1)」または「作成(2)」である場合のみ許可する。
     */
    private boolean canInspect() {
        String userId = getLoginUserId();
        if (userId == null || !hasInspectionAuthority()) {
            return false;
        }
        String division = authorityService.getAuthority(userId, getFunctionId());
        return AppConstants.AUTHORITY_DIVISION_UPDATE.equals(division)
            || AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(division);
    }

    @Override
    @InitBinder
    public void initBinder(org.springframework.web.bind.WebDataBinder binder) {
        super.initBinder(binder);
        // Search results and approval amounts must never be bound from browser input.
        binder.setAllowedFields("nonyusakiCd", "nonyusakiNk", "supportId", "plantNk", "shinsachu", "shoninchu", "shoninzumi", "sashimodoshi");
    }

    @GetMapping("/link/mcm1005u")
    public String openContract(@RequestParam BigDecimal tkKeiyakuId, HttpSession session) {
        if (!canInspect() || !service.canOpenContract(getLoginUserId())) throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
        Mcm1011uForm displayed = (Mcm1011uForm) session.getAttribute(SESSION_FORM);
        UserInfo viewer = getLoginUserInfo(session);
        if (tkKeiyakuId == null || displayed == null || viewer == null
                || !java.util.Objects.equals(session.getAttribute(SESSION_OWNER), getLoginUserId())
                || displayed.getKeiyakuRows() == null
                || displayed.getKeiyakuRows().stream().noneMatch(row -> hasContractLink(row, tkKeiyakuId))
                || service.search(displayed, viewer).stream().noneMatch(row -> hasContractLink(row, tkKeiyakuId)))
            throw new com.daifuku.mcm.exception.AuthorityException("参照できない契約です。再検索してください。");
        String dk = Mcm1005uController.registerDelivery(
                session,
                tkKeiyakuId,
                5,
                "/mcm1011u",
                null,
                null);
        session.setAttribute("MCM1005U_RETURN_" + tkKeiyakuId, "/mcm1011u");
        return "redirect:/mcm1005u?dk=" + dk;
    }

    /**
     * 添付のファイル名のリンク（VB: MCM_UM_TENPUDataGridView_CellContentClick）。
     * 一覧に出している添付で、検索し直しても出るものだけを返す。
     * 【VB準拠 通番1604】旧はこの画面を開ける担当者なら MCM1005U の権限を見ずに開けるため、
     *   MCM1005U の権限は確かめず、MCM1005U のダウンロードにも渡さない（渡すと MCM1005U の権限で断られる）。
     *   ファイルがない・保存先の外は InputCheckException（共通の例外処理で自画面に戻して知らせる）。
     *
     * @param tkKeiyakuId 取引先契約ID
     * @param tkTenpuId 取引先契約添付ID
     * @param session セッション
     * @return 添付のファイル
     * @throws java.io.IOException ファイルを読めないとき
     */
    @GetMapping("/attachment/download")
    public org.springframework.http.ResponseEntity<?> downloadAttachment(@RequestParam BigDecimal tkKeiyakuId,
                                     @RequestParam BigDecimal tkTenpuId, HttpSession session) throws java.io.IOException {
        if (!canInspect() || getLoginUserInfo(session) == null)
            throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
        Mcm1011uForm saved = (Mcm1011uForm) session.getAttribute(SESSION_FORM);
        if (saved == null || saved.getKeiyakuRows() == null
                || !java.util.Objects.equals(session.getAttribute(SESSION_OWNER), getLoginUserId())
                || tkKeiyakuId == null || tkTenpuId == null || tkKeiyakuId.signum() <= 0 || tkTenpuId.signum() <= 0)
            throw new com.daifuku.mcm.exception.AuthorityException("参照できない添付ファイルです。");
        boolean displayed = saved.getKeiyakuRows().stream().anyMatch(row ->
                row.getTkKeiyakuId() != null && row.getTkKeiyakuId().compareTo(tkKeiyakuId) == 0
                && row.getTenpuList() != null && row.getTenpuList().stream().anyMatch(file ->
                        file.getTkTenpuId() != null && file.getTkTenpuId().compareTo(tkTenpuId) == 0));
        // 保存先は検索し直した値（今の DB の値）を使う
        Mcm1011uForm.TenpuRowForm current = !displayed ? null : service.search(saved, getLoginUserInfo(session)).stream()
                .filter(row -> row.getTkKeiyakuId() != null && row.getTkKeiyakuId().compareTo(tkKeiyakuId) == 0
                        && row.getTenpuList() != null)
                .flatMap(row -> row.getTenpuList().stream())
                .filter(file -> file.getTkTenpuId() != null && file.getTkTenpuId().compareTo(tkTenpuId) == 0)
                .findFirst().orElse(null);
        if (current == null) throw new com.daifuku.mcm.exception.AuthorityException("参照できない添付ファイルです。");
        java.nio.file.Path file = service.attachmentFile(current);
        // 返し方は MCM1005U のダウンロード（Mcm1005uController#downloadAttachment）と同じ
        return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.attachment()
                                .filename(current.getTenpufileNk(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .contentLength(java.nio.file.Files.size(file)).body(new org.springframework.core.io.FileSystemResource(file));
    }

    // ===================================================================
    // 初期表示
    // ===================================================================

    @GetMapping
    public String index(Model model, HttpSession session) {
        if (getLoginUserInfo(session) == null)
            throw new com.daifuku.mcm.exception.AuthorityException("ログインし直してください。");
        if (!canInspect())
            throw new com.daifuku.mcm.exception.AuthorityException("権限がないため遷移できません。");
        if (!java.util.Objects.equals(session.getAttribute(SESSION_OWNER), getLoginUserId())) {
            session.removeAttribute(SESSION_FORM);
            session.removeAttribute(SESSION_OWNER);
            session.removeAttribute(SESSION_LIST_VERSION);
            session.removeAttribute(SESSION_FRESH);
        }
        boolean fresh = consumeFresh(session);
        Mcm1011uForm form = (Mcm1011uForm) session.getAttribute(SESSION_FORM);
        model.addAttribute("resetGridState", form == null);
        if (form == null) {
            form = new Mcm1011uForm();
            UserInfo user = getLoginUserInfo(session);
            form.setShinsachu(user != null && user.isShinsa());
            form.setShoninchu(user != null && user.isShonin());
            if (form.isShinsachu() || form.isShoninchu()) {
                try { form.setKeiyakuRows(service.search(form, user)); }
                catch (Exception ex) { model.addAttribute("error", "検索に失敗しました。検索ボタンで再実行してください。"); }
            }
            session.setAttribute(SESSION_FORM, form);
            session.setAttribute(SESSION_OWNER, getLoginUserId());
        } else if (!fresh) {
            // 権限・担当区分が変更された後も古い検索結果を表示しない。
            // 【性能改善 A-02／A-05】POST で検索した直後（fresh）は、その結果をそのまま表示する。
            try { form.setKeiyakuRows(service.search(form, getLoginUserInfo(session))); }
            catch (Exception ex) {
                form.setKeiyakuRows(java.util.List.of());
                model.addAttribute("error", "検索に失敗しました。検索ボタンで再実行してください。");
            }
        }
        // Every freshly rendered list has a distinct snapshot token.
        session.setAttribute(SESSION_LIST_VERSION, java.util.UUID.randomUUID().toString());
        model.addAttribute("listVersion", session.getAttribute(SESSION_LIST_VERSION));
        addKingakuLimits(model, session);
        setCommonAttributes(model, session);
        model.addAttribute("form", form);
        UserInfo viewer = getLoginUserInfo(session);
        model.addAttribute("viewerShinsa", viewer != null && viewer.isShinsa());
        model.addAttribute("viewerShonin", viewer != null && viewer.isShonin());
        // 【通番1604】MCM1005U の権限は契約NO のリンクだけに使う（添付のファイル名はいつもリンクにする）
        model.addAttribute("canOpenContract", service.canOpenContract(getLoginUserId()));
        // 【移植】元VB: SYONINButton/SASHIMODOSHIButton.AuthorityIsThrough=False
        boolean canUpdate = canUpdate();
        model.addAttribute("canUpdate", canUpdate);
        // 【通番1599】承認・差戻しを断った直後なら、そのとき選んでいた行の版（flash）。検索し直した後の行と比べる
        java.util.Set<String> restore = new java.util.HashSet<>();
        if (model.getAttribute(FLASH_RESTORE_CHECKS) instanceof java.util.Collection<?> c)
            c.forEach(v -> restore.add(String.valueOf(v)));
        model.addAttribute("rowsJson", toRowsJson(form.getKeiyakuRows(), canUpdate,
                viewer != null && viewer.isShinsa(), viewer != null && viewer.isShonin(),
                viewer != null ? viewer.getKeiyakuShinsaKin() : null,
                viewer != null ? viewer.getKeiyakuShoninKin() : null, restore));

        return "mcm1011u/index";
    }

    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /**
     * 【性能改善 A-02】申請一覧は全件の tr（2.2 万行）と行ごとの添付一覧（2.2 万表）を HTML に出力せず、
     *   表示・リンク・チェック可否に使う項目だけを JSON（1 行＝配列）で渡す。画面側（mcm-virtual-table.js）で
     *   見えている範囲の行だけを描画し、添付一覧は選択した行の分だけ作る。
     *   配列の並びは mcm1011u.js の F（列番号の定義）と一致させること。
     *   チェックボックスの非活性（19）は、従来のテンプレートの th:disabled と同じ条件で求める。
     */
    private String toRowsJson(List<KeiyakuRowForm> rows, boolean canUpdate, boolean viewerShinsa, boolean viewerShonin,
                              Object shinsaKin, Object shoninKin, java.util.Set<String> restoreChecks) {
        if (rows == null || rows.isEmpty()) return "[]";
        BigDecimal shinsaLimit = toDecimal(shinsaKin), shoninLimit = toDecimal(shoninKin);
        var out = new java.util.ArrayList<Object[]>(rows.size());
        for (KeiyakuRowForm r : rows) {
            String s = r.getShoninjotai();
            BigDecimal kin = r.getKingaku();
            boolean disabled = !canUpdate
                    || (!"1".equals(s) && !"2".equals(s))
                    || ("1".equals(s) && !viewerShinsa)
                    || ("2".equals(s) && !viewerShonin)
                    || kin == null
                    || ("1".equals(s) && (shinsaLimit == null || kin.compareTo(shinsaLimit) > 0))
                    || ("2".equals(s) && (shoninLimit == null || kin.compareTo(shoninLimit) > 0));
            var files = new java.util.ArrayList<Object[]>();
            if (r.getTenpuList() != null) {
                for (var t : r.getTenpuList()) {
                    files.add(new Object[] { t.getTkTenpuId() != null ? t.getTkTenpuId().toString() : null, t.getTenpufileNk() });
                }
            }
            out.add(new Object[] {
                    r.getRowKey(),                                              // 0
                    s,                                                          // 1 承認状態コード
                    r.getKeiyakuNo(),                                           // 2
                    r.getTkKeiyakuId() != null ? r.getTkKeiyakuId().toString() : null, // 3
                    r.getKaisiDt(),                                             // 4
                    r.getHoursDisplay(),                                        // 5
                    r.getTorihikisakiNk(),                                      // 6
                    r.getNonyusakiNk(),                                         // 7
                    r.getOldNonyusakiNk(),                                      // 8
                    r.getNonyusakiKojoNk(),                                     // 9
                    r.getSupportId(),                                           // 10
                    r.getPlantNk(),                                             // 11
                    formatKingaku(kin),                                         // 12 金額（表示）
                    r.getIraitantosya(),                                        // 13
                    r.getJotaiName(),                                           // 14
                    r.getShinsaDt(),                                            // 15
                    r.getShinsaBy(),                                            // 16
                    r.getShoninDt(),                                            // 17
                    r.getShoninBy(),                                            // 18
                    disabled ? 1 : 0,                                           // 19 チェック不可
                    r.getJotai(),                                               // 20 状態コード
                    files,                                                      // 21 添付 [[添付ID, ファイル名], ...]
                    r.getShinsaDtSortKey(),                                     // 22 審査日の並べ替え用の値（通番1587）
                    r.getShoninDtSortKey(),                                     // 23 承認日の並べ替え用の値（通番1587）
                    // 24 チェックを戻すか（通番1599）：断る前と版が同じで、今もチェックできる行
                    !disabled && !restoreChecks.isEmpty() && restoreChecks.contains(fingerprint(r)) ? 1 : 0
            });
        }
        try {
            // <script type="application/json"> に埋め込むため、「</script>」等にならないよう < をエスケープする
            return objectMapper.writeValueAsString(out).replace("<", "\\u003c");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            logger.error("MCM1011U 一覧データの作成に失敗", e);
            return "[]";
        }
    }

    /**
     * 一覧の金額を表示する文字列にする。
     * 【VB準拠 通番1580】Mcm1011uScreen.designer.vb の金額の列は書式 C0（日本語の既定）。
     *   小数は 0 から遠い方へ丸め（1,234.5 は「¥1,235」）、負の値は「-¥1,000」の形にする。
     *   限度額との比較は丸める前の値で行う（toRowsJson・Mcm1011uService#validateCurrent）ため、表示だけが変わる。
     *
     * @param kin 金額（null 可）
     * @return 表示する文字列（null のときは空文字）
     */
    static String formatKingaku(BigDecimal kin) {
        if (kin == null) return "";
        java.text.DecimalFormat yen = new java.text.DecimalFormat("\u00A5#,##0;-\u00A5#,##0");
        yen.setRoundingMode(java.math.RoundingMode.HALF_UP);
        return yen.format(kin);
    }

    private static BigDecimal toDecimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b;
        try { return new BigDecimal(v.toString()); } catch (NumberFormatException e) { return null; }
    }

    // ===================================================================
    // 検索
    // 【変換元】KensakuButton_Click → Search()
    // ===================================================================

    @PostMapping("/search")
    public String search(@ModelAttribute Mcm1011uForm form,
                         HttpSession session, RedirectAttributes ra) {
        if (getLoginUserInfo(session) == null)
            throw new com.daifuku.mcm.exception.AuthorityException("ログインし直してください。");
        if (!canInspect())
            throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
        // A new search invalidates an action form rendered in another tab.
        session.setAttribute(SESSION_LIST_VERSION, java.util.UUID.randomUUID().toString());
        try {
            List<KeiyakuRowForm> rows = service.search(form, getLoginUserInfo(session));
            form.setKeiyakuRows(rows);
            session.setAttribute(SESSION_FORM, form);
            session.setAttribute(SESSION_OWNER, getLoginUserId());
            markFresh(session);
            // VB契約版のMSG_0002E呼出しはコメントアウト。0件時は空一覧のみ表示。
        } catch (Exception e) {
            form.setKeiyakuRows(java.util.List.of());
            ra.addFlashAttribute("error", "検索中にエラーが発生しました。");
            session.setAttribute(SESSION_FORM, form);
            session.setAttribute(SESSION_OWNER, getLoginUserId());
        }
        return "redirect:/mcm1011u";
    }

    // ===================================================================
    // 承認処理
    // 【変換元】ShoninButton_Click
    //   チェックされた行の承認状態を1段階進める
    //   審査中(1)→承認中(2)、承認中(2)→承認済(3)
    // ===================================================================

    @PostMapping("/approve")
    public String approve(
            @RequestParam(value = "checkedIds", required = false) List<String> checkedIds,
            @RequestParam(value = "listVersion", required = false) String listVersion,
            HttpSession session, RedirectAttributes ra) {

        // 【移植】元VB: SYONINButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return "redirect:/mcm1011u";
        }

        if (listVersion == null || !listVersion.equals(session.getAttribute(SESSION_LIST_VERSION))) {
            ra.addFlashAttribute("error", "別のタブで一覧が更新されました。再検索してから操作してください。");
            return "redirect:/mcm1011u";
        }
        Mcm1011uForm savedForm = (Mcm1011uForm) session.getAttribute(SESSION_FORM);
        if (savedForm == null || !java.util.Objects.equals(session.getAttribute(SESSION_OWNER), getLoginUserId())
                || checkedIds == null || checkedIds.isEmpty()) {
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return "redirect:/mcm1011u";
        }

        if (checkedIds.stream().anyMatch(java.util.Objects::isNull)
                || checkedIds.stream().distinct().count() != checkedIds.size()
                || savedForm.getKeiyakuRows() == null) {
            ra.addFlashAttribute("error", "選択した申請が無効です。再検索してください。");
            return "redirect:/mcm1011u";
        }
        List<KeiyakuRowForm> checkedRows = savedForm.getKeiyakuRows().stream()
            .filter(r -> checkedIds.contains(r.getRowKey()))
            .collect(Collectors.toList());
        if (checkedRows.size() != checkedIds.size()) {
            ra.addFlashAttribute("error", "選択した申請が更新されたか、一覧外です。再検索してください。");
            return "redirect:/mcm1011u";
        }

        // 【移植】元VB SYONINButton_Click: 状態が破棄(3)・解約(4)のチェック行を承認対象から外し、
        //   さらに承認状態が審査中(1)・承認中(2)の行のみを対象とする。0件ならMSG_0088Gを表示して中止する。
        //   クライアント側(mcm1011u.js)の除外に依存せず、サーバー側でも同じ除外を行う。
        checkedRows = checkedRows.stream()
            .filter(r -> !"3".equals(r.getJotai()) && !"4".equals(r.getJotai()))
            .filter(r -> "1".equals(r.getShoninjotai()) || "2".equals(r.getShoninjotai()))
            .collect(Collectors.toList());
        if (checkedRows.isEmpty()) {
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return "redirect:/mcm1011u";
        }

        Mcm1011uService.ApproveResult result;
        try {
            UserInfo userInfo = getLoginUserInfo(session);
            result = service.approve(checkedRows, userInfo, getLoginUserId());
        } catch (Exception e) {
            ra.addFlashAttribute("error", e instanceof com.daifuku.mcm.exception.McmBusinessException
                    ? e.getMessage() : "処理に失敗しました。再検索して状態を確認してください。");
            // 【VB準拠 通番1599】旧は断った後もチェックが残る。検索し直した後、変わっていない行のチェックを戻す
            ra.addFlashAttribute(FLASH_RESTORE_CHECKS, fingerprints(checkedRows));
            return "redirect:/mcm1011u";
        }
        List<String> warnings = result.warnings();
        if (!warnings.isEmpty()) ra.addFlashAttribute("infoMessage", String.join("\n", warnings));
        session.setAttribute(SESSION_LIST_VERSION, java.util.UUID.randomUUID().toString());
        // コミット後の再検索障害を承認失敗と表示しない（二重承認を防ぐ）。
        try {
            savedForm.setKeiyakuRows(service.search(savedForm, getLoginUserInfo(session)));
            session.setAttribute(SESSION_FORM, savedForm);
            markFresh(session);
            // 【VB準拠 通番1602】旧は契約を進めた行がなければ（添付だけ進めたときも）完了の知らせ（MSG_0090）を出さない
            if (result.processed() > 0) ra.addFlashAttribute("message", "審査・承認を完了しました。");
        } catch (Exception e) {
            savedForm.setKeiyakuRows(java.util.List.of());
            session.setAttribute(SESSION_FORM, savedForm);
            ra.addFlashAttribute("message", "承認は完了しましたが、一覧を再取得できません。再検索してください。");
        }
        return "redirect:/mcm1011u";
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】SashimodoshiButton_Click
    // ===================================================================

    @PostMapping("/reject")
    public String reject(
            @RequestParam(value = "checkedIds", required = false) List<String> checkedIds,
            @RequestParam(value = "listVersion", required = false) String listVersion,
            HttpSession session, RedirectAttributes ra) {

        // 【移植】元VB: SASHIMODOSHIButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return "redirect:/mcm1011u";
        }

        if (listVersion == null || !listVersion.equals(session.getAttribute(SESSION_LIST_VERSION))) {
            ra.addFlashAttribute("error", "別のタブで一覧が更新されました。再検索してから操作してください。");
            return "redirect:/mcm1011u";
        }
        Mcm1011uForm savedForm = (Mcm1011uForm) session.getAttribute(SESSION_FORM);
        if (savedForm == null || !java.util.Objects.equals(session.getAttribute(SESSION_OWNER), getLoginUserId())
                || checkedIds == null || checkedIds.isEmpty()) {
            ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            return "redirect:/mcm1011u";
        }

        if (checkedIds.stream().anyMatch(java.util.Objects::isNull)
                || checkedIds.stream().distinct().count() != checkedIds.size()
                || savedForm.getKeiyakuRows() == null) {
            ra.addFlashAttribute("error", "選択した申請が無効です。再検索してください。");
            return "redirect:/mcm1011u";
        }
        List<KeiyakuRowForm> checkedRows = savedForm.getKeiyakuRows().stream()
            .filter(r -> checkedIds.contains(r.getRowKey()))
            .collect(Collectors.toList());
        if (checkedRows.size() != checkedIds.size()) {
            ra.addFlashAttribute("error", "選択した申請が更新されたか、一覧外です。再検索してください。");
            return "redirect:/mcm1011u";
        }

        if (checkedRows.isEmpty()) {
            ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            return "redirect:/mcm1011u";
        }

        try {
            service.reject(checkedRows, getLoginUserInfo(session), getLoginUserId());
        } catch (Exception e) {
            ra.addFlashAttribute("error", e instanceof com.daifuku.mcm.exception.McmBusinessException
                    ? e.getMessage() : "処理に失敗しました。再検索して状態を確認してください。");
            // 【VB準拠 通番1599】旧は断った後もチェックが残る。検索し直した後、変わっていない行のチェックを戻す
            ra.addFlashAttribute(FLASH_RESTORE_CHECKS, fingerprints(checkedRows));
            return "redirect:/mcm1011u";
        }
        session.setAttribute(SESSION_LIST_VERSION, java.util.UUID.randomUUID().toString());
        try {
            savedForm.setKeiyakuRows(service.search(savedForm, getLoginUserInfo(session)));
            session.setAttribute(SESSION_FORM, savedForm);
            markFresh(session);
            ra.addFlashAttribute("message", "差戻しを完了しました。");
        } catch (Exception e) {
            savedForm.setKeiyakuRows(java.util.List.of());
            session.setAttribute(SESSION_FORM, savedForm);
            ra.addFlashAttribute("message", "差戻しは完了しましたが、一覧を再取得できません。再検索してください。");
        }
        return "redirect:/mcm1011u";
    }

    // ===================================================================
    // private
    // ===================================================================

    private void addKingakuLimits(Model model, HttpSession session) {
        UserInfo userInfo = getLoginUserInfo(session);
        model.addAttribute("keiyakuShinsaKin",
            (userInfo != null) ? userInfo.getKeiyakuShinsaKin() : null);
        model.addAttribute("keiyakuShoninKin",
            (userInfo != null) ? userInfo.getKeiyakuShoninKin() : null);
    }

    /** Validate the formal VB main-contract reference link. */
    private boolean hasContractLink(KeiyakuRowForm row, BigDecimal contractId) {
        return row != null && row.getTkKeiyakuId() != null && row.getTkKeiyakuId().compareTo(contractId) == 0;
    }

    @Override
    protected String getScreenTitle() { return "審査・承認（取引先契約）"; }

    @Override
    protected String getFunctionId() { return "MCM1011U"; }
}