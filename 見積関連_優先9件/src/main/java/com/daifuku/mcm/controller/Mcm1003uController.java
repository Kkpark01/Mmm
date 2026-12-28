package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.Mcm1002uConstants;
import com.daifuku.mcm.constants.Mcm1006uConstants;
import com.daifuku.mcm.dto.Mcm1003uRowDto;
import com.daifuku.mcm.exception.AuthorityException;
import com.daifuku.mcm.form.Mcm1002uDeliveryDto;
import com.daifuku.mcm.form.Mcm1003uForm;
import com.daifuku.mcm.form.Mcm1006uForm;
import com.daifuku.mcm.service.Mcm1003uService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCM1003U 取引先見積・契約一覧。VBの機能別権限・検索結果保持・Delivery・破棄/行削除に対応する。
 *
 * 【VB準拠 通番1216】旧はウィンドウごとに画面（条件・一覧）を持つ。新はブラウザのタブごと（tabId）に、
 *   検索の条件と結果をセッションに持つ（MCM1009U・1010U と同じ。結果は新しい5タブまで、条件は100タブまで）。
 *   tabId はタブの sessionStorage（mcm1003u.tabId）にも残し、ほかの画面から「/mcm1003u」へ戻ったときに、
 *   画面のスクリプトが「/mcm1003u/re-search?tabId=…」へ移して、そのタブの状態を出す。
 * 【VB準拠 通番1201】ほかの画面から戻ったときは、DB を読み直さずに前の結果を出す（reuseOnReturn）。
 */
@Controller
@RequestMapping("/mcm1003u")
public class Mcm1003uController extends com.daifuku.mcm.common.BaseController {
    @Override protected String getScreenTitle() { return "取引先見積・契約一覧"; }
    @Override protected String getFunctionId() { return "MCM1003U"; }
    private static final Logger log = LoggerFactory.getLogger(Mcm1003uController.class);
    private static final String SESSION_TAB_STATES = "MCM1003U_TAB_STATES";
    /** タブごとの検索条件はこの数まで持つ（古いタブから捨てる） */
    private static final int MAX_TAB_STATES = 100;
    /** 検索結果は、新しく検索・表示したタブからこの数まで持つ（MCM1009U・1010U と同じ。作成者決定） */
    private static final int MAX_TAB_RESULTS = 5;
    private static final String SESSION_MCM1002P_DATA = "mcm1002pDataList";
    /** MCM1002P（依頼一覧出力）で誤りのときの戻り先。Mcm1002pController が読む */
    public static final String SESSION_MCM1002P_RETURN = "mcm1002p.returnPath";

    /** 画面の表示の種類（画面のスクリプトが受ける）。fresh：開いた直後、search：検索の結果、keep：入力の誤り（一覧はそのまま）、return：戻った */
    private static final String VIEW_FRESH = "fresh", VIEW_SEARCH = "search", VIEW_KEEP = "keep", VIEW_RETURN = "return";

    /** 一覧の依頼日の表示形式（VB版準拠：時刻まで表示。テンプレートの従来の書式と同じ） */
    private static final java.time.format.DateTimeFormatter IRAI_DT_FORMAT =
            java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");
    private final Mcm1003uService service;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    public Mcm1003uController(Mcm1003uService service, com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    // =========================================================================
    // タブごとの状態
    // =========================================================================

    private static final class TabState {
        Mcm1003uForm form;
        /** 検索の結果。null＝持っていない（捨てた、または検索していない） */
        List<Mcm1003uRowDto> rows;
        /** 次の re-search で、DB を読み直さずに rows を出すか（ほかの画面へ移る・操作の誤りのとき true） */
        boolean reuseOnReturn;
        /** 一度でも検索したか（開いた直後は false） */
        boolean searched;
        long resultSeq;
    }

    private static long resultCounter = 0;

    @SuppressWarnings("unchecked")
    private static Map<String, TabState> tabStateMap(HttpSession session) {
        Object existing = session.getAttribute(SESSION_TAB_STATES);
        if (existing instanceof Map<?, ?> m) return (Map<String, TabState>) m;
        Map<String, TabState> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_TAB_STATES, map);
        return map;
    }

    /** タブの状態を返す（無ければ作る）。呼出し側で session を synchronized にする */
    private static TabState stateOf(HttpSession session, String tabId) {
        Map<String, TabState> map = tabStateMap(session);
        TabState state = map.get(tabId);
        if (state == null) {
            while (map.size() >= MAX_TAB_STATES) map.remove(map.keySet().iterator().next());
            state = new TabState();
            map.put(tabId, state);
        }
        return state;
    }

    private static TabState findState(HttpSession session, String tabId) {
        if (isBlank(tabId)) return null;
        synchronized (session) {
            return tabStateMap(session).get(tabId);
        }
    }

    /** 結果を入れ、新しい順に MAX_TAB_RESULTS を超えたタブの結果を捨てる（呼出し側で session を synchronized にする） */
    private static void keepRows(Map<String, TabState> map, TabState state, List<Mcm1003uRowDto> rows) {
        state.rows = rows;
        synchronized (Mcm1003uController.class) { state.resultSeq = ++resultCounter; }
        map.values().stream()
                .filter(s -> s.rows != null)
                .sorted((x, y) -> Long.compare(y.resultSeq, x.resultSeq))
                .skip(MAX_TAB_RESULTS)
                .forEach(s -> s.rows = null);
    }

    private static void setReuse(HttpSession session, String tabId, boolean reuse) {
        if (isBlank(tabId)) return;
        synchronized (session) {
            TabState state = tabStateMap(session).get(tabId);
            if (state != null) state.reuseOnReturn = reuse;
        }
    }

    private static String newTabId() {
        return java.util.UUID.randomUUID().toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String reSearchPath(String tabId) {
        return isBlank(tabId) ? "/mcm1003u"
                : "/mcm1003u/re-search?tabId=" + java.net.URLEncoder.encode(tabId, java.nio.charset.StandardCharsets.UTF_8);
    }

    // =========================================================================
    // 画面の共通の値
    // =========================================================================

    @ModelAttribute
    public void commonModel(Model model, HttpSession session) {
        // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId を設定する（共通仕様1.1章）
        setCommonAttributes(model, session);
        String loginId = loginId(session);
        model.addAttribute("iraisyaList", List.of());
        model.addAttribute("canEditMitsumori", false);
        model.addAttribute("canEditKeiyaku", false);
        model.addAttribute("isMaintenance", false);
        model.addAttribute("canDelete", false);
        model.addAttribute("canOutputList", false);
        try {
            model.addAttribute("iraisyaList", service.getIraitantosyaList());
            model.addAttribute("canEditMitsumori", service.canUpdate(loginId, "MCM1002U"));
            model.addAttribute("canEditKeiyaku", service.canUpdate(loginId, "MCM1005U"));
            // 【VB準拠 通番292】行削除はメンテナンスの利用者だけに出し、この画面の権限が参照なら使えない（Enabled=False）
            model.addAttribute("isMaintenance", service.isMaintenance(loginId));
            model.addAttribute("canDelete", service.canDelete(loginId));
            // 【VB準拠 通番293】依頼一覧出力は、この画面の権限が参照なら使えない（AuthorityIsThrough=False）
            model.addAttribute("canOutputList", service.canOutputList(loginId));
        } catch (DataAccessException error) {
            // DB障害時も同じURLへのリダイレクトを繰り返さず、画面で通知する。
            log.warn("MCM1003U 初期データ取得を中断", error);
            model.addAttribute("errors", List.of(Mcm1003uService.MSG_PROCESS_ERROR));
        }
    }

    // =========================================================================
    // 表示
    // =========================================================================

    /**
     * ほかの画面（MCM1001U・1002U・1004U・1005U・1006U・1008U・1002P）からの戻り先。
     *   tabId が無いので、画面のスクリプトがタブの sessionStorage から tabId を取り、re-search へ移す（resolveTabId）。
     */
    @GetMapping
    public String index(@RequestParam(required = false) String tabId, Model model, HttpSession session) {
        if (!isBlank(tabId)) return reSearch(tabId, model, session);
        model.addAttribute("resolveTabId", true);
        return render(new Mcm1003uForm(), List.of(), "", VIEW_FRESH, model);
    }

    /**
     * メニュー・MCM1002U2 の「取引先見積・契約検索画面へ」からの起動。
     *   旧は画面を作り直すため、条件は既定、一覧は空になる。ほかのタブの状態は消さない。
     */
    @GetMapping("/open")
    public String open(Model model, HttpSession session) {
        String tabId = newTabId();
        synchronized (session) { stateOf(session, tabId).form = new Mcm1003uForm(); }
        return render(new Mcm1003uForm(), List.of(), tabId, VIEW_FRESH, model);
    }

    @GetMapping("/re-search")
    public String reSearch(@RequestParam(required = false) String tabId, Model model, HttpSession session) {
        if (isBlank(tabId)) return "redirect:/mcm1003u";
        TabState state;
        boolean reuse;
        List<Mcm1003uRowDto> saved;
        Mcm1003uForm form;
        synchronized (session) {
            state = stateOf(session, tabId);
            reuse = state.reuseOnReturn;
            state.reuseOnReturn = false;
            saved = state.rows;
            form = state.form;
            if (reuse && saved != null) keepRows(tabStateMap(session), state, saved); // 表示したタブを「新しい」にする
        }
        if (form == null) {
            // 状態を捨てたタブ（100タブより古い）：開いた直後と同じにする
            synchronized (session) { state.form = new Mcm1003uForm(); }
            return render(new Mcm1003uForm(), List.of(), tabId, VIEW_FRESH, model);
        }
        if (reuse && saved != null) {
            // 【VB準拠 通番1201】戻ったときは DB を読み直さず、前の結果を出す
            return render(form, saved, tabId, VIEW_RETURN, model);
        }
        if (reuse && !state.searched) {
            // 検索していないタブから戻った（開いた直後に新規・リンクへ）：一覧は空のまま。検索せずに変えた条件は画面が戻す
            return render(form, List.of(), tabId, VIEW_RETURN, model);
        }
        // 結果を捨てたタブから戻った・破棄の後：残してある条件で検索し直す（選択・スクロール・検索の後に変えた条件は戻らない）
        return runSearch(form, tabId, model, session, VIEW_SEARCH);
    }

    @PostMapping("/search")
    public String search(@ModelAttribute("form") Mcm1003uForm form, @RequestParam(required = false) String tabId,
                         Model model, HttpSession session) {
        String id = isBlank(tabId) ? newTabId() : tabId;
        return runSearch(form, id, model, session, VIEW_SEARCH);
    }

    /**
     * 検索して画面を出す。
     * 【VB準拠】入力チェックの誤り（MSG_0001E・FWM_0006E）は一覧を消す前に止まるため、一覧・選択・スクロールは前のまま（VIEW_KEEP）。
     */
    private String runSearch(Mcm1003uForm form, String tabId, Model model, HttpSession session, String viewMode) {
        Mcm1003uService.SearchResult result;
        try {
            result = service.search(form);
        } catch (DataAccessException error) {
            log.warn("MCM1003U 検索を中断", error);
            result = new Mcm1003uService.SearchResult(List.of(), List.of(Mcm1003uService.MSG_PROCESS_ERROR));
        }
        List<Mcm1003uRowDto> rows;
        String mode = viewMode;
        synchronized (session) {
            TabState state = stateOf(session, tabId);
            state.form = form;
            state.reuseOnReturn = false;
            if (result.isInputError()) {
                rows = state.rows != null ? state.rows : List.of();
                mode = VIEW_KEEP;
            } else {
                rows = result.getRows();
                state.searched = true;
                keepRows(tabStateMap(session), state, rows);
            }
        }
        session.removeAttribute(SESSION_MCM1002P_DATA);
        if (result.hasErrors()) model.addAttribute("errors", result.getErrors());
        return render(form, rows, tabId, mode, model);
    }

    private String render(Mcm1003uForm form, List<Mcm1003uRowDto> rows, String tabId, String viewMode, Model model) {
        if (!model.containsAttribute("resolveTabId")) model.addAttribute("resolveTabId", false);
        model.addAttribute("form", form);
        model.addAttribute("tabId", tabId);
        model.addAttribute("viewMode", viewMode);
        addList(model, rows);
        return "mcm1003u/index";
    }

    // =========================================================================
    // 閉じる
    // =========================================================================

    @GetMapping("/close")
    public String close(@RequestParam(required = false) String tabId, HttpSession session) {
        removeState(session, tabId);
        return "redirect:/menu";
    }

    /** タブを閉じる前の状態破棄。メニューへ遷移せず、他画面の作業状態を消さない。 */
    @GetMapping("/reset")
    @ResponseBody
    public org.springframework.http.ResponseEntity<Void> reset(@RequestParam(required = false) String tabId, HttpSession session) {
        removeState(session, tabId);
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    private static void removeState(HttpSession session, String tabId) {
        session.removeAttribute(SESSION_MCM1002P_DATA);
        if (isBlank(tabId)) return;
        synchronized (session) { tabStateMap(session).remove(tabId); }
    }

    // =========================================================================
    // 破棄・行削除
    // =========================================================================

    /**
     * 見積破棄。
     * 【VB準拠】破棄の後の再検索（SearchButton_Click(Nothing, Nothing)）は、画面に今出ている条件で検索する。
     *   画面の今の条件（searchForm）を一緒に受け、その条件で検索し直す。
     */
    @PostMapping("/discard-mitsumori")
    public String discardMitsumori(@RequestParam BigDecimal tmKeiyakujikanId,
            @RequestParam(required = false) BigDecimal tkKeiyakuId,
            // 【VB準拠】排他キー：検索時の LASTUPDATE_DT（一覧の行から hidden で送信）
            @RequestParam(required = false) String tmLastupdateDt,
            @RequestParam(required = false) String tabId,
            @ModelAttribute("searchForm") Mcm1003uForm searchForm,
            HttpSession session) {
        service.discardMitsumori(tmKeiyakujikanId, tkKeiyakuId, tmLastupdateDt, loginId(session));
        afterDiscard(session, tabId, searchForm);
        return "redirect:" + reSearchPath(tabId);
    }

    @PostMapping("/discard-keiyaku")
    public String discardKeiyaku(@RequestParam BigDecimal tkKeiyakuId,
            @RequestParam BigDecimal tmKeiyakujikanId,
            // 【VB準拠】排他キー：検索時の LASTUPDATE_DT（一覧の行から hidden で送信）
            @RequestParam(required = false) String tkLastupdateDt,
            @RequestParam(required = false) String tmLastupdateDt,
            @RequestParam(required = false) String tabId,
            @ModelAttribute("searchForm") Mcm1003uForm searchForm,
            HttpSession session) {
        try {
            service.discardKeiyaku(tkKeiyakuId, tmKeiyakujikanId, tkLastupdateDt, tmLastupdateDt, loginId(session));
        } catch (org.springframework.dao.ConcurrencyFailureException e) {
            // 同時に破棄した場合のロック競合（SERIALIZABLEのデッドロック等）も、
            // 他の実施者による変更として契約破棄共通の文言で中止する（MCM1009U/1010U/3007Uと統一）。
            log.warn("MCM1003U 契約破棄 同時実行による競合", e);
            throw new IllegalStateException(com.daifuku.mcm.common.McmConstants.MSG_CONTRACT_CHANGED, e);
        }
        afterDiscard(session, tabId, searchForm);
        return "redirect:" + reSearchPath(tabId);
    }

    /** 破棄の後：画面の今の条件を残し、次の re-search で検索し直す */
    private static void afterDiscard(HttpSession session, String tabId, Mcm1003uForm searchForm) {
        session.removeAttribute(SESSION_MCM1002P_DATA);
        if (isBlank(tabId)) return;
        synchronized (session) {
            TabState state = stateOf(session, tabId);
            state.form = searchForm;
            state.reuseOnReturn = false;
        }
    }

    /**
     * 行削除。
     * 【VB準拠】RowDeleteButton_Click は再検索せず、削除した行を一覧から除く（UVADataGridView.Rows.Remove）。
     */
    @PostMapping("/delete-row")
    public String deleteRow(@RequestParam BigDecimal tmIraiId, @RequestParam(required = false) String tabId,
                            HttpSession session) {
        service.deleteRow(tmIraiId, loginId(session));
        session.removeAttribute(SESSION_MCM1002P_DATA);
        if (!isBlank(tabId)) {
            synchronized (session) {
                TabState state = stateOf(session, tabId);
                if (state.rows != null) {
                    List<Mcm1003uRowDto> rest = new ArrayList<>(state.rows.size());
                    for (Mcm1003uRowDto r : state.rows) {
                        if (!sameId(r.getTmIraiId(), tmIraiId)) rest.add(r);
                    }
                    state.rows = rest;
                }
                state.reuseOnReturn = true;
            }
        }
        return "redirect:" + reSearchPath(tabId);
    }

    // =========================================================================
    // 一覧のデータ
    // =========================================================================

    /**
     * 一覧の表示データを画面へ渡す。
     * 【性能改善 A-10】一覧は全件の tr を HTML に出力せず、表示・リンクに使う項目だけを JSON（1行＝配列）で渡し、
     *   画面側（mcm-virtual-table.js）で見えている範囲の行だけを描画する。
     *   配列の並びは index.html の F（列番号の定義）と一致させること。
     *   ID は従来のテンプレート（th:attr・リンクのパラメーター）と同じく BigDecimal#toString の文字列にする。
     */
    private void addList(Model model, List<Mcm1003uRowDto> rows) {
        model.addAttribute("list", rows);
        model.addAttribute("resultCount", rows.size());
        model.addAttribute("rowsJson", toRowsJson(rows));
    }

    private String toRowsJson(List<Mcm1003uRowDto> rows) {
        var out = new ArrayList<Object[]>(rows.size());
        for (Mcm1003uRowDto r : rows) {
            out.add(new Object[] {
                    idText(r.getTmIraiId()),          // 0
                    r.getJotai(),                     // 1
                    r.getTmIraiNo(),                  // 2
                    idText(r.getTmKeiyakujikanId()),  // 3
                    r.getMitsumoriDt() != null ? IRAI_DT_FORMAT.format(r.getMitsumoriDt()) : "", // 4
                    r.getKeiyakujikantai(),           // 5
                    r.getShoninjotai(),               // 6
                    r.getKeiyakuNo(),                 // 7
                    idText(r.getTkKeiyakuId()),       // 8
                    idText(r.getTorihikisakiId()),    // 9
                    r.getTorihikisakiCd(),            // 10
                    r.getTorihikisakiNk(),            // 11
                    r.getNonyusakiCd(),               // 12
                    r.getNonyusakiNk(),               // 13
                    r.getKyunonyusakiNk(),            // 14
                    r.getNonyusakikojoNk(),           // 15
                    r.getSupportId(),                 // 16
                    r.getPlantNk(),                   // 17
                    idText(r.getPlantId()),           // 18
                    r.getFusei(),                     // 19
                    r.getMitsumoriIrai(),             // 20
                    r.getMitsumoriCopy(),             // 21
                    r.getMitsumoriDel(),              // 22
                    r.getKeiyakuKeiyaku(),            // 23
                    r.getKeiyakuDel(),                // 24
                    // 【VB準拠】排他キー（検索時の LASTUPDATE_DT。見積破棄・契約破棄で送信する）
                    com.daifuku.mcm.common.ExclusiveLockKey.format(r.getTkLastupdateDt()), // 25
                    com.daifuku.mcm.common.ExclusiveLockKey.format(r.getTmLastupdateDt())  // 26
            });
        }
        try {
            // <script type="application/json"> に埋め込むため、「</script>」等にならないよう < をエスケープする
            return objectMapper.writeValueAsString(out).replace("<", "\\u003c");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            // 例外にすると actionError → 一覧の再表示 → 再度失敗、と繰り返すため、空の一覧にして記録だけ残す
            log.error("MCM1003U 一覧データの作成に失敗", e);
            return "[]";
        }
    }

    private static String idText(BigDecimal value) {
        return value != null ? value.toString() : null;
    }

    // =========================================================================
    // 依頼一覧出力
    // =========================================================================

    /**
     * 【VB準拠 通番293】依頼一覧出力。この画面の権限が参照のみなら使えない（ボタンは非活性。サーバーでも拒否する）。
     *   出力するのは、このタブの検索の結果（VB: Mcm1003uDataSet.UVA）。
     */
    @GetMapping("/excel-download")
    public String excelDownload(@RequestParam(required = false) String tabId, HttpSession session, RedirectAttributes ra) {
        if (!service.canOutputList(loginId(session))) throw new AuthorityException("権限がないため遷移できません。");
        TabState state = findState(session, tabId);
        List<Mcm1003uRowDto> rows = state != null && state.rows != null ? state.rows : List.of();
        session.removeAttribute(SESSION_MCM1002P_DATA);
        // 出力の後・誤りのときも、画面は前のまま（DB を読み直さない）
        setReuse(session, tabId, true);
        if (rows.isEmpty()) {
            ra.addFlashAttribute("errors", List.of("検索結果が1件も存在しません。"));
            return "redirect:" + reSearchPath(tabId);
        }
        session.setAttribute(SESSION_MCM1002P_DATA, service.buildExcelDataList(rows));
        session.setAttribute(SESSION_MCM1002P_RETURN, reSearchPath(tabId));
        return "redirect:/mcm1002p/download";
    }

    // =========================================================================
    // 新規・リンク（ほかの画面へ移る。戻ったときは前の結果を出す）
    // =========================================================================

    @GetMapping("/new")
    public String newMitsumori(@RequestParam(required = false) String tabId, HttpSession session) {
        service.requireUpdate(loginId(session), "MCM1002U");
        setReuse(session, tabId, true);
        return "redirect:/mcm1001u?fresh=true";
    }

    @GetMapping("/link/irai-no")
    public String linkIraiNo(@RequestParam BigDecimal tmKeiyakujikanId, @RequestParam(required = false) String tabId,
                             HttpSession session, RedirectAttributes ra) {
        service.findRows(tmKeiyakujikanId);
        setReuse(session, tabId, true);
        ra.addAttribute("tmKeiyakujikanId", tmKeiyakujikanId);
        ra.addAttribute("seniMotoKbn", 1); // VB SENIMOTO_MITSUMORI_LINK
        ra.addAttribute("returnTo", "/mcm1003u");
        return "redirect:/mcm1004u";
    }

    @GetMapping("/link/keiyaku-no")
    public String linkKeiyakuNo(@RequestParam BigDecimal tkKeiyakuId,
            @RequestParam BigDecimal tmKeiyakujikanId, @RequestParam(required = false) BigDecimal plantId,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        Mcm1003uRowDto row = findRow(tmKeiyakujikanId, plantId, tkKeiyakuId);
        setReuse(session, tabId, true);
        ra.addAttribute("tkKeiyakuId", row.getTkKeiyakuId());
        ra.addAttribute("torihikisakiNk", row.getTorihikisakiNk());
        ra.addAttribute("nonyusakiNk", row.getNonyusakiNk());
        ra.addAttribute("returnTo", "/mcm1003u");
        return "redirect:/mcm1005u";
    }

    @GetMapping("/link/mitsumori-irai")
    public String linkMitsumoriIrai(@RequestParam BigDecimal tmKeiyakujikanId,
            @RequestParam(required = false) BigDecimal plantId,
            @RequestParam(required = false) String tabId,
            HttpSession session,
            RedirectAttributes ra) {
        var row = findRow(tmKeiyakujikanId, plantId, null);
        Mcm1002uDeliveryDto delivery =
                delivery(row, row.getPlantId(), Mcm1002uConstants.SYUSEI, false);
        setReuse(session, tabId, true);

        String nav = java.util.UUID.randomUUID().toString();
        ra.addAttribute("nav", nav);
        ra.addFlashAttribute("mcm1002u.nav", nav);
        ra.addFlashAttribute("mcm1002u.navDelivery", delivery);

        return "redirect:/mcm1002u";
    }

    /**
     * 【#471】見積複製リンク押下前に、プラント件数を返す。
     *   元VB: MSG_0144（期間情報を複写しますか？）はプラント件数=1件の分岐内でのみ表示し、
     *   2件以上（MCM1008U経由）ではダイアログを出さずCopyFlg=False（既定値）で遷移する。
     *   画面側はこの件数でダイアログ表示有無を判定する。
     *   取得に失敗した場合は -1 を返し、画面側は従来どおりダイアログを表示する
     *   （遷移可否の最終判定はPOST側で再度行う）。
     */
    @GetMapping("/link/mitsumori-copy/plant-count")
    @ResponseBody
    public Map<String, Integer> mitsumoriCopyPlantCount(
            @RequestParam BigDecimal tmKeiyakujikanId, HttpSession session) {
        try {
            service.requireUpdate(loginId(session), "MCM1002U");
            return Map.of("count", service.findPlantIds(tmKeiyakujikanId).size());
        } catch (AuthorityException | DataAccessException | IllegalStateException error) {
            log.warn("MCM1003U 見積複製 プラント件数取得を中断", error);
            return Map.of("count", -1);
        }
    }

    /**
     * 見積複製リンク。
     * 【変換元】Mcm1003uScreen.vb - UVADataGridView_CellContentClick() MITSUMORI_COPY case
     *   プラント件数が1件の場合のみ、確認ダイアログ（MSG_0144「期間情報を複写しますか？」）
     *   の結果でCopyFlgを決定する。「いいえ」を選んでも遷移自体は中止しない（VB仕様）。
     *   プラント件数が2件以上の場合はダイアログを表示せずMCM1008Uへ遷移する。
     */
    @PostMapping("/link/mitsumori-copy")
    public String linkMitsumoriCopy(@RequestParam BigDecimal tmKeiyakujikanId,
            @RequestParam(required = false) BigDecimal plantId,
            @RequestParam(required = false, defaultValue = "false") boolean copyFlg,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        service.requireUpdate(loginId(session), "MCM1002U");
        var row = findRow(tmKeiyakujikanId, plantId, null);
        List<BigDecimal> plantIds = service.findPlantIds(tmKeiyakujikanId);
        if (plantIds.isEmpty()) throw new IllegalStateException("プラント情報にデータが存在しません。");
        setReuse(session, tabId, true);
        if (plantIds.size() == 1) {
            /*
             * 【VB準拠 通番290】VB: delivery1002.PlantId = currentRow.Cells(PLANT_ID).Value
             *   機器から読んだプラントID（plantIds）は件数の判定にだけ使い、渡すのは押した行のプラントID
             *   （見積を作ったときのプラント。プラント名・納入先・サポートIDと同じ行の値）。
             */
            Mcm1002uDeliveryDto delivery =
                    delivery(row, row.getPlantId(), Mcm1002uConstants.FUKUSEI, copyFlg);

            String nav = java.util.UUID.randomUUID().toString();
            ra.addAttribute("nav", nav);
            ra.addFlashAttribute("mcm1002u.nav", nav);
            ra.addFlashAttribute("mcm1002u.navDelivery", delivery);

            return "redirect:/mcm1002u";
        }
        // 【差分一覧 通番58・VB版準拠】VB版はウィンドウごとに Mcm1008uDelivery（プラントIDの一覧・契約時間ID）を渡す
        //   （Mcm1003uScreen.vb 467〜473行）。従来はセッションに1組だけ持っていたため、別のタブの見積複製で置き換わっていた。
        //   MCM1008U を開くたびにキー（wk）を発行し、キーごとに受け渡しの値を持つ。選択後に MCM1008U が Delivery を作成する。
        String wk = Mcm1008uWorks.open(session, plantIds, tmKeiyakujikanId.longValueExact(), row.getJotai());
        // 従来の1組だけの値は使わなくなったため、残っていれば消す
        session.removeAttribute("mcm1008u.plantIds");
        session.removeAttribute("mcm1002u.tmKeiyakujikanId");
        session.removeAttribute("mcm1002u.jotai");
        ra.addAttribute("wk", wk);
        return "redirect:/mcm1008u";
    }

    @GetMapping("/link/keiyaku-create")
    public String linkKeiyakuCreate(@RequestParam BigDecimal tmKeiyakujikanId,
            @RequestParam(required = false) BigDecimal plantId,
            @RequestParam(required = false) String tabId, HttpSession session) {
        service.requireUpdate(loginId(session), "MCM1005U");
        var row = findRow(tmKeiyakujikanId, plantId, null);
        if (row.getPlantId() == null || row.getTorihikisakiId() == null
                || row.getKeiyakuKeiyaku() == null || row.getKeiyakuKeiyaku().isBlank()) {
            throw new IllegalStateException("取引先見積情報が存在しません。");
        }
        setReuse(session, tabId, true);
        var delivery = new Mcm1006uForm();
        delivery.setSeniMotoKbn(Mcm1006uConstants.SENIMOTO_INSERT);
        delivery.setTmKeiyakujikanIds(List.of(tmKeiyakujikanId));
        delivery.setNonyusakiId(row.getNonyusakiId());
        delivery.setNonyusakiCd(row.getNonyusakiCd());
        delivery.setNonyusakiNk(row.getNonyusakiNk());
        delivery.setPlantId(row.getPlantId());
        delivery.setSupportId(row.getSupportId());
        delivery.setPlantNk(row.getPlantNk());
        delivery.setTorihikisakiId(row.getTorihikisakiId());
        delivery.setTorihikisakiCd(row.getTorihikisakiCd());
        delivery.setTorihikisakiNk(row.getTorihikisakiNk());
        String dk = Mcm1006uController.registerDelivery(session, delivery, "/mcm1003u", null);
        return "redirect:/mcm1006u/step1?dk=" + dk;
    }

    private Mcm1003uRowDto findRow(BigDecimal tmId, BigDecimal plantId, BigDecimal contractId) {
        // 同じ見積時間でも複数プラント/契約の行があり得る。別行へ暗黙に差し替えない。
        return service.findRows(tmId).stream()
                .filter(row -> plantId == null || sameId(plantId, row.getPlantId()))
                .filter(row -> contractId == null || sameId(contractId, row.getTkKeiyakuId()))
                .findFirst().orElseThrow(() -> new IllegalStateException("取引先見積情報が存在しません。"));
    }

    private Mcm1002uDeliveryDto delivery(Mcm1003uRowDto row, BigDecimal plantId, int mode, boolean copy) {
        var delivery = new Mcm1002uDeliveryDto();
        delivery.setMitsumoriFlg(mode);
        delivery.setPlantId(plantId);
        delivery.setPlantNk(row.getPlantNk());
        delivery.setNonyusakiCd(row.getNonyusakiCd());
        delivery.setNonyusakiNk(row.getNonyusakiNk());
        delivery.setSupportId(row.getSupportId());
        delivery.setTmKeiyakujikanId(row.getTmKeiyakujikanId().longValueExact());
        delivery.setJotai(row.getJotai());
        delivery.setCopyFlg(copy);
        delivery.setReturnUrl("/mcm1003u");
        return delivery;
    }

    /**
     * 操作の誤り（業務エラー・権限・排他・DB）。
     * 【VB準拠】旧はメッセージを出して処理を止め、画面（一覧・選択・スクロール）はそのまま。
     *   新は、そのタブの前の結果を DB を読み直さずに出し直す（reuseOnReturn）。
     */
    @ExceptionHandler({IllegalStateException.class, AuthorityException.class, DataAccessException.class,
            com.daifuku.mcm.exception.ExclusiveControlException.class})
    public String actionError(Exception error, HttpServletRequest request, RedirectAttributes ra) {
        log.warn("MCM1003U 操作を中断", error);
        String message = error instanceof DataAccessException ? Mcm1003uService.MSG_PROCESS_ERROR : error.getMessage();
        ra.addFlashAttribute("errors", List.of(message));
        String tabId = request.getParameter("tabId");
        HttpSession session = request.getSession(false);
        if (session != null) setReuse(session, tabId, true);
        return "redirect:" + reSearchPath(tabId);
    }

    private String loginId(HttpSession session) {
        Object loginId = session.getAttribute(AppConstants.SESSION_USER_ID);
        return loginId instanceof String ? (String) loginId : null;
    }

    private static boolean sameId(BigDecimal left, BigDecimal right) {
        return left != null && right != null && left.compareTo(right) == 0;
    }
}
