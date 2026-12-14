package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm1009uConstants;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm1009uForm;
import com.daifuku.mcm.service.Mcm1009uService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.Collections;

/**
 * 【変換元】Mcm1009uScreen.vb
 *   MCM1009U パック契約・解約 Controller
 *
 * 【権限制御について】
 *   旧VB版 Mcm1009uScreen_Load() は
 *     GetAuthorityDivision("MCM1005U") = AUTHORITY_DIVISION_UPDATE
 *   の場合のみ「契約作成」「契約破棄」列を表示していた。
 *   Web版フレームワークの UserInfo は画面単位の権限区分マップを保持していないため、
 *   現時点では共通の更新権限（BaseController#hasUpdateAuthority / ROLE_UPDATE）を
 *   等価物として使用する。画面単位権限（MCM1005U基準）の完全再現は未確認事項。
 *   いずれの場合も「表示制御だけで終わらせず」サーバー側でも必ず検証する。
 */
@Controller
@RequestMapping("/mcm1009u")
public class Mcm1009uController extends BaseController {

    @Autowired
    private Mcm1009uService service;

    @Override
    protected String getScreenTitle() { return Mcm1009uConstants.SCREEN_TITLE; }

    @Override
    protected String getFunctionId() { return Mcm1009uConstants.SCREEN_ID; }

    /** 初期表示 【変換元】Mcm1009uScreen_Load() */
    @GetMapping
    public String index(Model model, HttpSession session) {
        String tabId = java.util.UUID.randomUUID().toString();
        model.addAttribute("form", new Mcm1009uForm());
        model.addAttribute("rows", Collections.emptyList());
        model.addAttribute("rowsJson", "[]");
        model.addAttribute("tabId", tabId);
        model.addAttribute("isReturn", false);
        model.addAttribute("resolveTabId", false);
        setCommonAttributes(model, session);
        model.addAttribute("hasUpdateAuth", hasUpdateAuthority());
        return "mcm1009u/index";
    }

    /**
     * 【VB準拠 通番1541】タブごとの検索条件・結果・戻り時キャッシュ利用フラグを分離保持する。
     */
    private static final String SESSION_TAB_STATES = "MCM1009U_TAB_STATES";
    private static final int MAX_TAB_STATES = 20;

    private static final class TabState {
        Mcm1009uForm searchForm;
        Mcm1009uService.SearchResult searchResult;
        boolean reuseOnReturn;
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, TabState> tabStateMap(HttpSession session, boolean create) {
        Object existing = session.getAttribute(SESSION_TAB_STATES);
        if (existing instanceof java.util.Map<?, ?> m) {
            return (java.util.Map<String, TabState>) m;
        }
        if (!create) return null;
        java.util.Map<String, TabState> map = new java.util.LinkedHashMap<>();
        session.setAttribute(SESSION_TAB_STATES, map);
        return map;
    }

    private static String putTabState(HttpSession session, String tabId,
                                      Mcm1009uForm form, Mcm1009uService.SearchResult result, boolean reuseOnReturn) {
        synchronized (session) {
            java.util.Map<String, TabState> map = tabStateMap(session, true);
            String key = (tabId != null && !tabId.isBlank()) ? tabId : java.util.UUID.randomUUID().toString();
            TabState state = map.get(key);
            if (state == null) {
                while (map.size() >= MAX_TAB_STATES) {
                    map.remove(map.keySet().iterator().next());
                }
                state = new TabState();
                map.put(key, state);
            }
            state.searchForm = form;
            state.searchResult = result;
            state.reuseOnReturn = reuseOnReturn;
            return key;
        }
    }

    private static TabState getTabState(HttpSession session, String tabId) {
        if (tabId == null || tabId.isBlank()) return null;
        synchronized (session) {
            java.util.Map<String, TabState> map = tabStateMap(session, false);
            return map != null ? map.get(tabId) : null;
        }
    }

    private static void setReuseOnReturn(HttpSession session, String tabId, boolean reuse) {
        if (tabId == null || tabId.isBlank()) return;
        synchronized (session) {
            java.util.Map<String, TabState> map = tabStateMap(session, false);
            TabState state = map != null ? map.get(tabId) : null;
            if (state != null) {
                state.reuseOnReturn = reuse;
            }
        }
    }

    private static String withTabId(String path, String tabId) {
        if (tabId == null || tabId.isBlank()) return path;
        String sep = path.contains("?") ? "&" : "?";
        return path + sep + "tabId=" + java.net.URLEncoder.encode(tabId, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 検索処理 【変換元】SEARCHButton_Click() */
    @PostMapping("/search")
    public String search(@ModelAttribute("form") Mcm1009uForm form,
                         @RequestParam(required = false) String tabId,
                         Model model, HttpSession session) {
        Mcm1009uService.SearchResult result = service.search(form);
        String assignedTabId = putTabState(session, tabId, form, result, false);
        return render(form, result, assignedTabId, false, model, session);
    }

    /**
     * 契約破棄 【変換元】CellContentClick - Case KEIYAKU_HAKI
     *   POST + CSRF（Spring Security 既定で有効）。処理後は同一検索条件で再検索する。
     */
    @PostMapping("/cancel-contract")
    public String cancelContract(@RequestParam BigDecimal tkKeiyakuId,
                                 @RequestParam BigDecimal tmKeiyakujikanId,
                                 // 【VB準拠】排他キー：検索時の LASTUPDATE_DT（一覧の行から hidden で送信）
                                 @RequestParam(required = false) String tkLastupdateDt,
                                 @RequestParam(required = false) String tmLastupdateDt,
                                 @RequestParam(required = false) String tabId,
                                 HttpSession session, RedirectAttributes ra) {
        // 画面のリンク非表示だけに依存せず、サーバー側で更新権限を必ず検証する
        requireUpdateAuthority();
        // 破棄後の再表示は必ず再検索する（直前の検索結果を使わない）
        setReuseOnReturn(session, tabId, false);

        try {
            String errorMsg = service.cancelContract(tkKeiyakuId, tmKeiyakujikanId,
                    tkLastupdateDt, tmLastupdateDt, getLoginUserId());
            if (errorMsg != null) {
                // 業務エラー（支払発生済み等）
                ra.addFlashAttribute("errors", Collections.singletonList(errorMsg));
            } else {
                ra.addFlashAttribute("message", Mcm1009uConstants.MSG_CANCEL_COMPLETE);
            }
        } catch (McmBusinessException e) {
            // 業務エラー（対象なし／二重破棄／改ざん）。SQLやスタックトレースは画面に出さない。
            logger.warn("MCM1009U 契約破棄 業務エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", Collections.singletonList(e.getMessage()));
        } catch (com.daifuku.mcm.exception.ExclusiveControlException e) {
            // 【VB準拠】DBConcurrencyException → FWM_0009E（更新は全てロールバック済み）
            logger.warn("MCM1009U 契約破棄 排他エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", e.getErrors());
        } catch (org.springframework.dao.ConcurrencyFailureException e) {
            // 同時に破棄した場合のロック競合も、契約破棄共通の文言で中止する（MCM1003U/1010U/3007Uと統一）
            logger.warn("MCM1009U 契約破棄 同時実行による競合", e);
            ra.addFlashAttribute("errors", Collections.singletonList(Mcm1009uConstants.MSG_TARGET_CHANGED));
        } catch (org.springframework.dao.DataAccessException e) {
            // システムエラー
            logger.error("MCM1009U 契約破棄 DBエラー", e);
            ra.addFlashAttribute("errors", Collections.singletonList(
                    "処理を完了できませんでした。再検索してから、もう一度操作してください。"));
        }
        return "redirect:" + withTabId("/mcm1009u/re-search", tabId);
    }

    /** 再検索（PRGパターン）。完了・エラーメッセージはリダイレクト後に表示される。 */
    @GetMapping("/re-search")
    public String reSearch(@RequestParam(required = false) String tabId,
                           Model model, HttpSession session) {
        if (tabId == null || tabId.isBlank()) {
            // 他画面（MCM1004U/1005U/1006U1）から tabId なしで戻った場合はタブ側の sessionStorage で tabId を解決する
            model.addAttribute("resolveTabId", true);
            model.addAttribute("form", new Mcm1009uForm());
            model.addAttribute("rows", Collections.emptyList());
            model.addAttribute("rowsJson", "[]");
            model.addAttribute("tabId", "");
            model.addAttribute("isReturn", false);
            setCommonAttributes(model, session);
            model.addAttribute("hasUpdateAuth", hasUpdateAuthority());
            return "mcm1009u/index";
        }
        TabState state = getTabState(session, tabId);
        if (state == null || state.searchForm == null) return "redirect:/mcm1009u";
        // 【VB準拠 通番1527】MCM1004U / MCM1005U / MCM1006U1 の「戻る」は直前の検索結果をそのまま再表示する（Fill しない）
        boolean reuse = state.reuseOnReturn;
        state.reuseOnReturn = false;
        if (reuse && state.searchResult != null) {
            return render(state.searchForm, state.searchResult, tabId, true, model, session);
        }
        Mcm1009uService.SearchResult result = service.search(state.searchForm);
        state.searchResult = result;
        return render(state.searchForm, result, tabId, false, model, session);
    }

    /** 一覧表示の共通処理（検索条件・権限・メッセージを常に同じ形で設定する） */
    private String render(Mcm1009uForm form, Mcm1009uService.SearchResult result,
                          String tabId, boolean isReturn,
                          Model model, HttpSession session) {
        model.addAttribute("form", form);
        model.addAttribute("rows", result.getRows());
        model.addAttribute("rowsJson", toRowsJson(result.getRows()));
        model.addAttribute("tabId", tabId);
        model.addAttribute("isReturn", isReturn);
        model.addAttribute("resolveTabId", false);
        setCommonAttributes(model, session);
        model.addAttribute("hasUpdateAuth", hasUpdateAuthority());
        if (result.hasErrors() && !model.containsAttribute("errors")) {
            model.addAttribute("errors", result.getErrors());
        }
        return "mcm1009u/index";
    }

    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private static final java.time.format.DateTimeFormatter YMD =
            java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd");

    /**
     * 【性能改善 A-12／A-13／A-14】一覧は全件の tr（1 万行）を HTML に出力せず、表示・リンクに使う項目だけを
     *   JSON（1 行＝配列）で渡し、画面側（mcm-virtual-table.js）で見えている範囲の行だけを描画する。
     *   配列の並びは mcm1009u.js の F（列番号の定義）と一致させること。
     *   ID は従来のテンプレート（リンクのパラメーター・hidden）と同じく BigDecimal#toString の文字列にする。
     */
    private String toRowsJson(java.util.List<com.daifuku.mcm.dto.Mcm1009uRowDto> rows) {
        if (rows == null || rows.isEmpty()) return "[]";
        var out = new java.util.ArrayList<Object[]>(rows.size());
        for (var r : rows) {
            out.add(new Object[] {
                    r.getJotai(),                                   // 0
                    r.getTmIraiNo(),                                // 1
                    idText(r.getTmKeiyakujikanId()),                // 2
                    r.getKeiyakujikantai(),                         // 3
                    r.getShoninjotai(),                             // 4
                    r.getKeiyakuNo(),                               // 5
                    idText(r.getTkKeiyakuId()),                     // 6
                    idText(r.getTorihikisakiId()),                  // 7
                    r.getTorihikisakiCd(),                          // 8
                    r.getTorihikisakiNk(),                          // 9
                    r.getNonyusakiCd(),                             // 10
                    r.getNonyusakiNk(),                             // 11
                    r.getSupportId(),                               // 12
                    r.getPlantNk(),                                 // 13
                    idText(r.getPlantId()),                         // 14
                    r.getFusei(),                                   // 15
                    r.getKeiyakuDt() != null ? YMD.format(r.getKeiyakuDt()) : "",   // 16
                    r.getKaiyakuDt() != null ? YMD.format(r.getKaiyakuDt()) : "",   // 17
                    r.getKyunonyusakiNk(),                          // 18
                    r.getNonyusakikojoNk(),                         // 19
                    r.getKeiyakuKeiyaku(),                          // 20
                    r.getKeiyakuDel(),                              // 21
                    // 【VB準拠】排他キー（検索時の LASTUPDATE_DT。契約破棄で送信する）
                    r.getTkLockKey(),                               // 22
                    r.getTmLockKey()                                // 23
            });
        }
        try {
            // <script type="application/json"> に埋め込むため、「</script>」等にならないよう < をエスケープする
            return objectMapper.writeValueAsString(out).replace("<", "\\u003c");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            logger.error("MCM1009U 一覧データの作成に失敗", e);
            return "[]";
        }
    }

    private static String idText(BigDecimal value) {
        return value != null ? value.toString() : null;
    }

    /** MCM1004U遷移 【変換元】Case TM_IRAI_NO（参照遷移のため権限は参照権限で足りる） */
    @GetMapping("/forward/mcm1004u")
    public String forwardMcm1004u(@RequestParam BigDecimal tmKeiyakujikanId,
                                  @RequestParam(required = false) String tabId,
                                  RedirectAttributes ra, HttpSession session) {
        // 【VB準拠 通番1527】戻り時に直前の検索結果をそのまま表示する
        setReuseOnReturn(session, tabId, true);
        // 1004UはURLパラメータで受け取る。VB Delivery.TmKeiyakujikanIDと遷移区分1を引き継ぐ。
        ra.addAttribute("tmKeiyakujikanId", tmKeiyakujikanId);
        ra.addAttribute("seniMotoKbn", 1); // VB Mcm1004uConstant.SENIMOTO_MITSUMORI_LINK
        // 遷移元(MCM1009U)を戻り先として引き継ぐ（VB CPBaseForm.ReturnToPreviousScreen 準拠）。
        ra.addAttribute("returnTo", "/mcm1009u/re-search");
        return "redirect:/mcm1004u";
    }

    /** MCM1005U遷移 【変換元】Case KEIYAKU_NO */
    @GetMapping("/forward/mcm1005u")
    public String forwardMcm1005u(@RequestParam BigDecimal tkKeiyakuId,
                                  @RequestParam BigDecimal tmKeiyakujikanId,
                                  @RequestParam BigDecimal torihikisakiId,
                                  @RequestParam String torihikisakiCd,
                                  @RequestParam String torihikisakiNk,
                                  @RequestParam String nonyusakiCd,
                                  @RequestParam String nonyusakiNk,
                                  @RequestParam String supportId,
                                  @RequestParam String plantNk,
                                  @RequestParam BigDecimal plantId,
                                  @RequestParam(required = false) String tabId,
                                  HttpSession session) {
        // 【VB準拠 通番1527】戻り時に直前の検索結果をそのまま表示する
        setReuseOnReturn(session, tabId, true);
        clearForwardAttributes(session, "mcm1005u.");
        session.setAttribute("mcm1005u.keiyakuId", tkKeiyakuId.intValue());
        session.setAttribute("mcm1005u.tmKeiyakujikanId", new String[]{tmKeiyakujikanId.toString()});
        session.setAttribute("mcm1005u.torihikisakiId", torihikisakiId);
        session.setAttribute("mcm1005u.torihikisakiCd", torihikisakiCd);
        session.setAttribute("mcm1005u.torihikisakiNk", torihikisakiNk);
        session.setAttribute("mcm1005u.nonyusakiCd", nonyusakiCd);
        session.setAttribute("mcm1005u.nonyusakiNk", nonyusakiNk);
        session.setAttribute("mcm1005u.supportId", supportId);
        session.setAttribute("mcm1005u.plantNk", plantNk);
        session.setAttribute("mcm1005u.plantId", plantId.intValue());
        session.setAttribute("mcm1005u.seniMotoKbn", Mcm1009uConstants.SENIMOTO_KEIYAKU_LINK);
        session.setAttribute("mcm1005u.returnTo", "/mcm1009u/re-search");
        return "redirect:/mcm1005u";
    }

    /**
     * MCM1006U1遷移 【変換元】Case KEIYAKU_KEIYAKU
     *   旧版では更新権限がある場合のみ「契約作成」列を表示していたため、
     *   Web版でもサーバー側で更新権限を検証する（URL直接アクセス対策）。
     */
    @GetMapping("/forward/mcm1006u1")
    public String forwardMcm1006u1(@RequestParam BigDecimal tmKeiyakujikanId,
                                   @RequestParam BigDecimal torihikisakiId,
                                   @RequestParam String torihikisakiCd,
                                   @RequestParam String torihikisakiNk,
                                   @RequestParam String nonyusakiCd,
                                   @RequestParam String nonyusakiNk,
                                   @RequestParam String supportId,
                                   @RequestParam String plantNk,
                                   @RequestParam BigDecimal plantId,
                                   @RequestParam(required = false) String tabId,
                                   HttpSession session) {
        requireUpdateAuthority();
        // 【VB準拠 通番1527】戻り時に直前の検索結果をそのまま表示する
        setReuseOnReturn(session, tabId, true);

        var delivery = new com.daifuku.mcm.form.Mcm1006uForm();
        delivery.setSeniMotoKbn(1);
        delivery.setTmKeiyakujikanIds(java.util.List.of(tmKeiyakujikanId));
        delivery.setTorihikisakiId(torihikisakiId);
        delivery.setTorihikisakiCd(torihikisakiCd);
        delivery.setTorihikisakiNk(torihikisakiNk);
        delivery.setNonyusakiCd(nonyusakiCd);
        delivery.setNonyusakiNk(nonyusakiNk);
        delivery.setSupportId(supportId);
        delivery.setPlantNk(plantNk);
        delivery.setPlantId(plantId);
        // VB版は戻った際に検索結果が残るため、保存済みの検索条件で再検索する re-search を戻り先とする
        // ※MCM1009U単独適用時のコンパイル互換性を保つため、セッション属性渡しとする（MCM1006U側も互換フォールバックあり）
        session.removeAttribute("MCM1006U_RETURN_ID");
        session.setAttribute("MCM1006U_DELIVERY", delivery);
        session.setAttribute("MCM1006U_RETURN_URL", "/mcm1009u/re-search");
        return "redirect:/mcm1006u/step1";
    }

    /**
     * 遷移先の引き継ぎ属性を一旦全削除する。
     * 前回操作した契約ID・契約時間IDがセッションに残り、
     * 別契約を開いた際に誤って使用されることを防ぐ。
     */
    private void clearForwardAttributes(HttpSession session, String prefix) {
        for (String name : java.util.Collections.list(session.getAttributeNames())) {
            if (name.startsWith(prefix)) {
                session.removeAttribute(name);
            }
        }
    }
}
