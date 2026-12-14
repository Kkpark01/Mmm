package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm2008uConstants;
import com.daifuku.mcm.dto.UserInfo;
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
import java.util.List;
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

    private static final String SESSION_FORM = "MCM3001U_FORM";

    /** 申請内容ラジオボタンの基準機能ID（取引先契約=MCM1005U / 店舗見積=MCM2003U） */
    private static final String FUNCTION_ID_TK = "MCM1005U";
    private static final String FUNCTION_ID_UM = "MCM2003U";

    /** 申請内容ラジオボタン値（TK=取引先契約 / UM=店舗見積） */
    private static final int KENSAKU_KBN_TK = 1;
    private static final int KENSAKU_KBN_UM = 2;

    // ===================================================================
    // 初期表示
    // ===================================================================

    @GetMapping
    public String index(Model model, HttpSession session) {
        // 【移植】元VB: Mcm3001uScreen_Load() の申請内容ラジオボタン権限制御。
        //   MCM1005U（取引先契約）/ MCM2003U（店舗見積）の実効権限区分により
        //   TK / UM ラジオの活性・初期選択を決定する。
        //   ・区分が「作成(2)」または「参照(1)」→ 当該ラジオを活性
        //   ・TKが「作成」「参照」以外 → TKを非活性とし、UMを初期選択する
        boolean canSelectTk = hasReferableAuthority(FUNCTION_ID_TK);
        boolean canSelectUm = hasReferableAuthority(FUNCTION_ID_UM);

        Mcm3001uForm form = (Mcm3001uForm) session.getAttribute(SESSION_FORM);
        if (form == null) {
            form = new Mcm3001uForm();
            // 【移植】元VB: TK権限が「作成」「参照」以外の場合は店舗見積(UM)を初期選択する。
            //   セッションに既存Formがある場合（検索後の再表示など）は選択済みの
            //   kensakuKbn を維持し、初期化で上書きしない。
            form.setKensakuKbn(canSelectTk ? KENSAKU_KBN_TK : KENSAKU_KBN_UM);
            session.setAttribute(SESSION_FORM, form);
        }
        addKingakuLimits(model, session);
        // 見出し帯の「担当者名（ログインID）」（共通仕様1.1章）。初期表示・検索・承認・差戻し後の再表示（PRG）はすべてこの経路を通る
        setCommonAttributes(model, session);
        // 承認・差戻しボタンの活性制御
        // 【移植】元VB: SASHIMODOSHIButton/SYONINButton.AuthorityIsThrough=False
        //   更新権限がなければ参照権限とみなし、承認・差戻しを不可（非表示）とする。
        //   検索系コントロールは AuthorityIsThrough=True のため制御対象外。
        model.addAttribute("canApprove", hasUpdateAuthority());
        // 申請内容ラジオボタンの活性制御フラグ（テンプレートで th:disabled に使用）
        model.addAttribute("canSelectTk", canSelectTk);
        model.addAttribute("canSelectUm", canSelectUm);
        model.addAttribute("form", form);
        model.addAttribute("rowsJson", rowsJson(form.getRows()));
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
    private String rowsJson(List<RowForm> rows) {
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
                    r.getIraitantoNk(), r.getJotai(), r.isCheckDisabled(), tenpu });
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

    // ===================================================================
    // 検索
    // 【変換元】KensakuButton_Click → Search()
    //   kensakuKbn ラジオボタンにより TK / UM を切り替えて検索
    // ===================================================================

    @PostMapping("/search")
    public String search(@ModelAttribute Mcm3001uForm form,
                         HttpSession session, RedirectAttributes ra) {
        try {
            // 金額チェック（チェックボックス選択不可判定）に限度額が必要なため UserInfo を渡す。
            List<RowForm> rows = service.search(form, getLoginUserInfo(session));
            form.setRows(rows);
            session.setAttribute(SESSION_FORM, form);
            if (rows.isEmpty()) {
                ra.addFlashAttribute("message", "条件に一致する申請はありません。");
            }
        } catch (Exception e) {
            ra.addFlashAttribute("error", "検索中にエラーが発生しました: " + e.getMessage());
            session.setAttribute(SESSION_FORM, form);
        }
        return "redirect:/mcm3001u";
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
            HttpSession session, RedirectAttributes ra) {
        requireUpdateAuthority();

        Mcm3001uForm savedForm = (Mcm3001uForm) session.getAttribute(SESSION_FORM);
        if (savedForm == null || checkedIds == null || checkedIds.isEmpty()) {
            ra.addFlashAttribute("error", "承認する申請を選択してください。");
            return "redirect:/mcm3001u";
        }

        List<RowForm> checkedRows = savedForm.getRows().stream()
            .filter(r -> checkedIds.stream()
                .anyMatch(id -> id.compareTo(r.getRelationId()) == 0))
            .collect(Collectors.toList());

        if (checkedRows.isEmpty()) {
            ra.addFlashAttribute("error", "承認する申請を選択してください。");
            return "redirect:/mcm3001u";
        }

        try {
            UserInfo userInfo = getLoginUserInfo(session);
            // 【不具合修正 通番3】審査者・承認者・更新者には担当者名（VB: GetUpdateUser）を登録する。
            service.approve(checkedRows, savedForm.getKensakuKbn(), userInfo, getLoginUserNameForUpdate());
            List<RowForm> updated = service.search(savedForm, userInfo);
            savedForm.setRows(updated);
            session.setAttribute(SESSION_FORM, savedForm);
            // 【変換元】VB SYONINButton_Click: MSG_0090G（MCM2008U と同一文言）
            ra.addFlashAttribute("message", "審査・承認を完了しました。");
        } catch (Exception e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/mcm3001u";
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】SASHIMODOSHIButton_Click
    //   審査中(1) / 承認中(2) のみ差戻し可
    // ===================================================================

    @PostMapping("/reject")
    public String reject(
            @RequestParam(value = "checkedIds", required = false) List<BigDecimal> checkedIds,
            HttpSession session, RedirectAttributes ra) {
        requireUpdateAuthority();

        Mcm3001uForm savedForm = (Mcm3001uForm) session.getAttribute(SESSION_FORM);
        if (savedForm == null || checkedIds == null || checkedIds.isEmpty()) {
            ra.addFlashAttribute("error", "差戻しする申請を選択してください。");
            return "redirect:/mcm3001u";
        }

        List<RowForm> checkedRows = savedForm.getRows().stream()
            .filter(r -> checkedIds.stream()
                .anyMatch(id -> id.compareTo(r.getRelationId()) == 0))
            .collect(Collectors.toList());

        if (checkedRows.isEmpty()) {
            ra.addFlashAttribute("error", "差戻しする申請を選択してください。");
            return "redirect:/mcm3001u";
        }

        try {
            // 【不具合修正 通番3】更新者（LASTUPDATE_BY）には担当者名（VB: GetUpdateUser）を登録する。
            service.reject(checkedRows, savedForm.getKensakuKbn(), getLoginUserNameForUpdate());
            List<RowForm> updated = service.search(savedForm, getLoginUserInfo(session));
            savedForm.setRows(updated);
            session.setAttribute(SESSION_FORM, savedForm);
            // 【変換元】VB SASHIMODOSHIButton_Click: MSG_0096G
            ra.addFlashAttribute("message", "差戻しを完了しました。");
        } catch (Exception e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/mcm3001u";
    }

    // ===================================================================
    // MCM2003U 参照リンク（UM書類NO）
    // 【変換元】VB版: 書類NOクリック → seniMotoKbn=4 で MCM2003U を参照モードで開く
    // MCM2003U はセッション経由で umKihonMitsumoriId を受け取るため中継が必要。
    // ===================================================================

    @GetMapping("/link/mcm1005u")
    public String linkToMcm1005u(
            @RequestParam("tkKeiyakuId") BigDecimal tkKeiyakuId,
            @RequestParam(value = "torihikisakiNk", required = false) String torihikisakiNk,
            @RequestParam(value = "nonyusakiNk", required = false) String nonyusakiNk,
            HttpSession session) {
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
            HttpSession session) {
        session.setAttribute("mcm2003u.umKihonMitsumoriId", umKihonMitsumoriId);
        session.setAttribute("mcm2003u.seniMotoKbn", Mcm2008uConstants.SENIMOTO_KBN_SHONIN);
        return "redirect:/mcm2003u";
    }

    // ===================================================================
    // 添付ファイルダウンロード
    // 【移植】MCM2008U と同一。ファイル名リンク押下でファイルを開く。
    //   セッションの検索結果に含まれる relationId の添付のみ許可し、任意IDでの取得を防止する。
    //   ファイル実体が無い場合は一覧へ戻し「該当ファイルがありません。」を表示する。
    // ===================================================================

    @GetMapping("/attachment")
    public Object attachment(
            @RequestParam("relationId") BigDecimal relationId,
            @RequestParam("tenpuId") BigDecimal tenpuId,
            HttpSession session, RedirectAttributes ra) {

        // セッションの検索結果に含まれる relationId のみ許可（改ざん防止）
        Mcm3001uForm savedForm = (Mcm3001uForm) session.getAttribute(SESSION_FORM);
        boolean allowed = savedForm != null && savedForm.getRows() != null
            && savedForm.getRows().stream()
                .anyMatch(r -> r.getRelationId() != null
                    && r.getRelationId().compareTo(relationId) == 0);
        if (!allowed) {
            ra.addFlashAttribute("error", "該当ファイルがありません。");
            return "redirect:/mcm3001u";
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
            ra.addFlashAttribute("error", "該当ファイルがありません。");
            return "redirect:/mcm3001u";
        }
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
