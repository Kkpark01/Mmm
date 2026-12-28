package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm1010uConstants;
import com.daifuku.mcm.dto.Mcm1010uRowDto;
import com.daifuku.mcm.exception.AuthorityException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm1010uForm;
import com.daifuku.mcm.service.Mcm1010uService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.Serializable;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 【変換元】Mcm1010uScreen.vb
 *   MCM1010U 店舗直契約・解約 Controller
 *
 * 【権限制御について】
 *   旧VB版 Mcm1010uScreen_Load() は
 *     GetAuthorityDivision("MCM1005U") = AUTHORITY_DIVISION_UPDATE
 *   の場合のみ「契約作成」「契約破棄」列を表示していた。
 *   Web版も MCM0010U/0012U/0021U と同じ方式で、機能ID "MCM1005U" に対する
 *   利用権限区分をDB（MCM_MO_TANTO〜MCM_MO_KINO）から取得して判定する。
 *   表示制御だけで終わらせず、契約作成遷移・契約破棄の実行時もサーバー側で検証する。
 */
@Controller
@RequestMapping("/mcm1010u")
public class Mcm1010uController extends BaseController {

    /** 複数タブ間で検索条件・一覧キャッシュを分離するためのセッションキー（通番1568・1556） */
    private static final String SESSION_KEY_TAB_STATES = "MCM1010U_TAB_STATES";
    /** タブごとの検索条件はこの数まで持つ（古いタブから捨てる） */
    private static final int MAX_TAB_STATES = 100;
    /**
     * 一覧の結果は、新しく検索・表示したタブからこの数まで持つ（MCM1009U・MCM0020U 通番958 と同じ。作成者決定）。
     *   結果を捨てたタブから戻ったときは、残してある検索条件で検索し直す。
     */
    private static final int MAX_TAB_RESULTS = 5;

    /** タブ単位の検索状態（VB版ウィンドウ単位の画面保持に相当） */
    private static final class TabState implements Serializable {
        private static final long serialVersionUID = 1L;
        Mcm1010uForm searchForm;
        List<Mcm1010uRowDto> lastRows;
        boolean reuseOnReturn;
        /** 結果を入れた順の番号（大きいほど新しい） */
        long resultSeq;
    }

    private static long resultCounter = 0;

    /** 結果を入れ、新しい順に MAX_TAB_RESULTS を超えたタブの結果を捨てる（呼び出し側で session を synchronized にする） */
    private static void keepRows(Map<String, TabState> map, TabState state, List<Mcm1010uRowDto> rows) {
        state.lastRows = rows;
        synchronized (Mcm1010uController.class) { state.resultSeq = ++resultCounter; }
        if (rows == null) return;
        map.values().stream()
                .filter(s -> s.lastRows != null)
                .sorted((x, y) -> Long.compare(y.resultSeq, x.resultSeq))
                .skip(MAX_TAB_RESULTS)
                .forEach(s -> s.lastRows = null);
    }

    @Autowired
    private Mcm1010uService service;

    @Override
    protected String getScreenTitle() { return Mcm1010uConstants.SCREEN_TITLE; }

    @Override
    protected String getFunctionId() { return Mcm1010uConstants.SCREEN_ID; }

    /** 初期表示 【変換元】Mcm1010uScreen_Load() */
    @GetMapping
    public String index(@RequestParam(required = false) String tabId, Model model, HttpSession session) {
        String tid = resolveTabId(tabId);
        model.addAttribute("form", new Mcm1010uForm());
        model.addAttribute("rows", Collections.emptyList());
        model.addAttribute("tabId", tid);
        model.addAttribute("isReturn", false);
        model.addAttribute("resolveTabId", false);
        setCommonAttributes(model, session);
        model.addAttribute("hasUpdateAuth", hasKeiyakuUpdateAuthority());
        return "mcm1010u/index";
    }

    /** 検索処理 【変換元】SEARCHButton_Click() */
    @PostMapping("/search")
    public String search(@ModelAttribute("form") Mcm1010uForm form,
                         @RequestParam(required = false) String tabId,
                         Model model, HttpSession session) {
        String tid = resolveTabId(tabId);
        Mcm1010uService.SearchResult result = service.search(form);
        saveTabState(session, tid, copyForm(form), new ArrayList<>(result.getRows()), false);
        return render(form, result.getRows(), result.hasErrors() ? result.getErrors() : null, tid, false, model, session);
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
        requireKeiyakuUpdateAuthority();

        String tid = sanitizeTabId(tabId);
        if (tid != null) {
            setReuseOnReturn(session, tid, false);
        }

        try {
            String errorMsg = service.cancelContract(tkKeiyakuId, tmKeiyakujikanId,
                    tkLastupdateDt, tmLastupdateDt, getLoginUserId());
            if (errorMsg != null) {
                // 業務エラー（支払発生済み等）
                ra.addFlashAttribute("errors", Collections.singletonList(errorMsg));
            }
            // [VB準拠] 旧版は破棄成功時に完了メッセージを出さず再検索のみ行うため、Web版も表示しない
        } catch (McmBusinessException e) {
            // 業務エラー（対象なし／二重破棄／改ざん）。SQLやスタックトレースは画面に出さない。
            logger.warn("MCM1010U 契約破棄 業務エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", Collections.singletonList(e.getMessage()));
        } catch (com.daifuku.mcm.exception.ExclusiveControlException e) {
            // 【VB準拠】DBConcurrencyException → FWM_0009E（更新は全てロールバック済み）
            logger.warn("MCM1010U 契約破棄 排他エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", e.getErrors());
        } catch (org.springframework.dao.ConcurrencyFailureException e) {
            // 同時に破棄した場合のロック競合も、契約破棄共通の文言で中止する（MCM1003U/1009U/3007Uと統一）
            logger.warn("MCM1010U 契約破棄 同時実行による競合", e);
            ra.addFlashAttribute("errors", Collections.singletonList(Mcm1010uConstants.MSG_TARGET_CHANGED));
        } catch (org.springframework.dao.DataAccessException e) {
            // システムエラー
            logger.error("MCM1010U 契約破棄 DBエラー", e);
            ra.addFlashAttribute("errors", Collections.singletonList(
                    "処理を完了できませんでした。再検索してから、もう一度操作してください。"));
        }
        if (tid != null) {
            ra.addAttribute("tabId", tid);
        }
        return "redirect:/mcm1010u/re-search";
    }

    /**
     * 再表示・再検索（PRGパターンおよび遷移先からの戻り先）。
     * 【VB準拠・通番1556】他画面（MCM1004U/1005U/1006U1）から戻った場合は DB を再検索せず
     * 遷移直前の一覧キャッシュを再表示する。契約破棄後のリダイレクト時のみ再検索を行う。
     */
    @GetMapping("/re-search")
    public String reSearch(@RequestParam(required = false) String tabId, Model model, HttpSession session) {
        String tid = sanitizeTabId(tabId);
        if (tid == null) {
            // 【VB準拠・通番1556/1568】MCM1004U等から tabId なしで /mcm1010u/re-search に戻った場合、
            // 自タブの sessionStorage から tabId を解決して再遷移する（Mcm1004uController の完全一致ホワイトリスト対応）。
            model.addAttribute("form", new Mcm1010uForm());
            model.addAttribute("rows", Collections.emptyList());
            model.addAttribute("tabId", "");
            model.addAttribute("isReturn", false);
            model.addAttribute("resolveTabId", true);
            setCommonAttributes(model, session);
            model.addAttribute("hasUpdateAuth", hasKeiyakuUpdateAuthority());
            return "mcm1010u/index";
        }
        TabState state = getTabState(session, tid);
        if (state == null || state.searchForm == null) {
            return "redirect:/mcm1010u?tabId=" + URLEncoder.encode(tid, StandardCharsets.UTF_8);
        }
        if (state.reuseOnReturn && state.lastRows != null && !model.containsAttribute("errors")) {
            List<Mcm1010uRowDto> saved = state.lastRows;
            synchronized (session) {
                state.reuseOnReturn = false;
                keepRows(getTabStates(session), state, saved);   // 表示したタブを「新しい」にする
            }
            return render(copyForm(state.searchForm), saved, null, tid, true, model, session);
        }
        // 結果を捨てたタブ・破棄の後は、残してある検索条件で検索し直す
        Mcm1010uForm form = copyForm(state.searchForm);
        Mcm1010uService.SearchResult result = service.search(form);
        saveTabState(session, tid, copyForm(form), new ArrayList<>(result.getRows()), false);
        return render(form, result.getRows(), result.hasErrors() ? result.getErrors() : null, tid, false, model, session);
    }

    /** 一覧表示の共通処理（検索条件・権限・メッセージを常に同じ形で設定する） */
    private String render(Mcm1010uForm form, List<Mcm1010uRowDto> rows, List<String> errors,
                          String tabId, boolean isReturn, Model model, HttpSession session) {
        model.addAttribute("form", form);
        model.addAttribute("rows", rows != null ? rows : Collections.emptyList());
        model.addAttribute("tabId", tabId);
        model.addAttribute("isReturn", isReturn);
        model.addAttribute("resolveTabId", false);
        setCommonAttributes(model, session);
        model.addAttribute("hasUpdateAuth", hasKeiyakuUpdateAuthority());
        if (errors != null && !errors.isEmpty() && !model.containsAttribute("errors")) {
            model.addAttribute("errors", errors);
        }
        return "mcm1010u/index";
    }

    /** MCM1004U遷移 【変換元】Case TM_IRAI_NO（参照遷移のため権限は参照権限で足りる） */
    @GetMapping("/forward/mcm1004u")
    public String forwardMcm1004u(@RequestParam BigDecimal tmKeiyakujikanId,
                                  @RequestParam(required = false) String tabId,
                                  HttpSession session, RedirectAttributes ra) {
        String tid = sanitizeTabId(tabId);
        if (tid != null) {
            setReuseOnReturn(session, tid, true);
        }
        // 1004UはURLパラメータで受け取る（セッション属性 mcm1004u.* は1004U側で参照されないため使用しない）。
        ra.addAttribute("tmKeiyakujikanId", tmKeiyakujikanId);
        ra.addAttribute("seniMotoKbn", 1); // VB Mcm1004uConstant.SENIMOTO_MITSUMORI_LINK
        // 遷移元(MCM1010U)を戻り先として引き継ぐ（VB CPBaseForm.ReturnToPreviousScreen 準拠）。
        // Mcm1004uController の RETURN_TARGETS はクエリなしの完全一致ホワイトリストのため、
        // クエリなしで渡し、戻り先側（re-search の resolveTabId）でタブの sessionStorage から tabId を復元する。
        ra.addAttribute("returnTo", "/mcm1010u/re-search");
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
        String tid = sanitizeTabId(tabId);
        if (tid != null) {
            setReuseOnReturn(session, tid, true);
        }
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
        session.setAttribute("mcm1005u.seniMotoKbn", Mcm1010uConstants.SENIMOTO_KEIYAKU_LINK);
        // MCM1005U は戻り先を「?」の無い完全一致で許可する（Mcm1005uController の許可リスト）。tabId は戻った後に
        // このタブの sessionStorage から解決する（re-search の resolveTabId。MCM1009U と同じ）
        session.setAttribute("mcm1005u.returnTo", "/mcm1010u/re-search");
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
        requireKeiyakuUpdateAuthority();

        String tid = sanitizeTabId(tabId);
        if (tid != null) {
            setReuseOnReturn(session, tid, true);
        }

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
        // 前の契約作成の途中・結果が残っていると MCM1006U1／MCM1005U が古い値を使うため、渡す前に消す（MCM1003U・MCM1009U と同じ）
        String dk = Mcm1006uController.registerDelivery(session, delivery, "/mcm1010u/re-search", null);
        return "redirect:/mcm1006u/step1?dk=" + dk;
    }

    /**
     * 「契約作成」「契約破棄」の表示・実行可否。
     * 【変換元】GetAuthorityDivision("MCM1005U") = AUTHORITY_DIVISION_UPDATE
     */
    private boolean hasKeiyakuUpdateAuthority() {
        return service.hasKeiyakuUpdateAuthority(getLoginUserId());
    }

    /** MCM1005U の更新権限がない場合は例外とする（URL直接アクセス・POST改ざん対策）。 */
    private void requireKeiyakuUpdateAuthority() {
        if (!hasKeiyakuUpdateAuthority()) {
            throw new AuthorityException("更新権限がありません。");
        }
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

    private static String resolveTabId(String tabId) {
        String clean = sanitizeTabId(tabId);
        return clean != null ? clean : UUID.randomUUID().toString();
    }

    private static String sanitizeTabId(String tabId) {
        if (tabId == null) return null;
        String trimmed = tabId.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_')) {
                return null;
            }
        }
        return trimmed;
    }

    private static Mcm1010uForm copyForm(Mcm1010uForm src) {
        Mcm1010uForm dst = new Mcm1010uForm();
        if (src == null) return dst;
        dst.setTorihikisakiCd(src.getTorihikisakiCd());
        dst.setTorihikisakiNk(src.getTorihikisakiNk());
        dst.setNonyusakiCd(src.getNonyusakiCd());
        dst.setNonyusakiNk(src.getNonyusakiNk());
        dst.setSupportId(src.getSupportId());
        dst.setPlantNk(src.getPlantNk());
        dst.setJotaiMitsumori(src.isJotaiMitsumori());
        dst.setJotaiKeiyaku(src.isJotaiKeiyaku());
        dst.setJotaiKaiyaku(src.isJotaiKaiyaku());
        dst.setJotaiHaki(src.isJotaiHaki());
        return dst;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, TabState> getTabStates(HttpSession session) {
        Object obj = session.getAttribute(SESSION_KEY_TAB_STATES);
        if (obj instanceof Map<?, ?>) {
            return (Map<String, TabState>) obj;
        }
        Map<String, TabState> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_KEY_TAB_STATES, map);
        return map;
    }

    private static void saveTabState(HttpSession session, String tabId,
                                     Mcm1010uForm form, List<Mcm1010uRowDto> rows, boolean reuseOnReturn) {
        synchronized (session) {
            Map<String, TabState> map = getTabStates(session);
            TabState st = new TabState();
            st.searchForm = form;
            st.reuseOnReturn = reuseOnReturn;
            map.remove(tabId);
            map.put(tabId, st);
            keepRows(map, st, rows);
            while (map.size() > MAX_TAB_STATES) {
                Iterator<String> it = map.keySet().iterator();
                if (!it.hasNext()) break;
                it.next();
                it.remove();
            }
            session.setAttribute(SESSION_KEY_TAB_STATES, map);
        }
    }

    private static TabState getTabState(HttpSession session, String tabId) {
        synchronized (session) {
            Map<String, TabState> map = getTabStates(session);
            return map.get(tabId);
        }
    }

    private static void setReuseOnReturn(HttpSession session, String tabId, boolean reuseOnReturn) {
        synchronized (session) {
            Map<String, TabState> map = getTabStates(session);
            TabState st = map.get(tabId);
            if (st != null) {
                st.reuseOnReturn = reuseOnReturn;
            }
        }
    }
}
