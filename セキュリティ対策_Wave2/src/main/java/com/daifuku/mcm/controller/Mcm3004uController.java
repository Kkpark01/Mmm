package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.config.McmUserDetailsService;
import com.daifuku.mcm.constants.Mcm3004uConstants;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.form.Mcm3004uForm;
import com.daifuku.mcm.service.Mcm3004pExcelService;
import com.daifuku.mcm.service.Mcm3004uService;

/**
 * 【変換元】Mcm3004uScreen.vb
 * MCM3004U 作業予定検索コントローラ（9タブ）
 *
 * <p>元イベント対応</p>
 * <table>
 *   <tr><th>VB</th><th>Web</th></tr>
 *   <tr><td>Mcm3004uScreen_Load</td><td>{@code GET  /mcm3004u}</td></tr>
 *   <tr><td>SearchButton1〜9_Click</td><td>{@code POST /mcm3004u/search}（activeTabで分岐）</td></tr>
 *   <tr><td>ExcelOutputButton1〜9_Click</td><td>{@code POST /mcm3004u/excel}（activeTabで分岐）</td></tr>
 *   <tr><td>MCM_MO_SAGYOYOTEIDataGridView_CellContentClick</td>
 *       <td>{@code GET  /mcm3004u/link/mcm3005u?torokuId=…}</td></tr>
 *   <tr><td>tab_SelectedIndexChanged</td>
 *       <td>タブ切替はクライアント側で完結（各タブの検索結果はセッション保持）</td></tr>
 * </table>
 *
 * <p>VB版はタブを切り替えても各タブの DataGridView の内容が保持されるため、
 * Web版もタブごとの検索結果をすべてセッションに保持し、画面上は9つのグリッドを
 * 出力して JavaScript で表示切替する（タブ切替のためのサーバ通信を行わない）。</p>
 *
 * <p>【差分一覧 通番 427】VB版は、画面ごとに別のウィンドウで、それぞれの検索結果を持つ。
 * Web版も、画面（ブラウザタブ）ごとの目印（fk）で、検索条件・検索結果（Mcm3004uForm）を別々に持つ
 * （最大 {@value #MAX_FORMS} 件。古いものから捨てる。MCM3005U の編集トークンと同じ方式）。
 * 目印のない {@code /mcm3004u} は「新しく開く」扱い（VB: 画面を開くたびに、初期値から始める）。</p>
 */
@Controller
@RequestMapping("/mcm3004u")
public class Mcm3004uController extends BaseController {

    @Autowired
    private Mcm3004uService service;

    @Autowired
    private Mcm3004pExcelService excelService;

    /** 利用権限区分3（取引先契約関連）の取得用 */
    @Autowired
    private McmUserDetailsService userDetailsService;

    /** 画面（ブラウザタブ）ごとの検索条件・検索結果（目印 → Mcm3004uForm）。セッションに 1 つ。 */
    private static final String SESSION_FORMS = "MCM3004U_FORMS";
    /** 画面（ブラウザタブ）ごとの情報は、この数まで持つ（古いものから捨てる。MCM3005U の編集トークンと同じ 10） */
    static final int MAX_FORMS = 10;
    /** 目印として使える文字（英数字とハイフン。64 文字まで） */
    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    /** 目印が古い（上限を超えて捨てた、セッションが変わった）とき。MCM3005U と同じ文言 */
    private static final String MSG_STALE = "画面の情報が更新されています。開き直してください。";

    /** 画面から受け取るのは検索条件とアクティブタブのみに限定する。 */
    @InitBinder
    public void bindConditions(WebDataBinder binder) {
        binder.setAllowedFields(
                "activeTab",
                "kijunZuki1", "taishoPeriod1",
                "kijunZuki2", "taishoPeriod2", "jokenKbn2",
                "kijunZuki3", "taishoPeriod3",
                "kijunZuki4", "taishoPeriod4",
                "kijunZuki5", "taishoPeriod5", "fusokuKbn5",
                "kijunZuki6", "taishoPeriod6",
                "kijunZuki7", "taishoPeriod7", "kanryo7",
                "kijunZuki8", "taishoPeriod8",
                "kaisiDt9", "torihikisakiCd9", "torihikisakimei9");
    }

    // =====================================================================
    // 初期表示
    // 【変換元】Mcm3004uScreen_Load
    //   各タブの基準月＝システム日付(yyyy/MM)、対象期間＝4（タブ6のみ13）、
    //   タブ9の日付＝システム日付(yyyy/MM/dd)、取引先コード／取引先名は空。
    //   → Mcm3004uForm のフィールド初期値と initDefaults（DB サーバーの日付。通番 2140）で表現している。
    //   利用権限区分3が0以下の場合はタブ9の金額4列を非表示にする。
    // =====================================================================

    @GetMapping
    public String index(@RequestParam(name = "fk", required = false) String fk,
                        Model model, HttpSession session, RedirectAttributes ra) {
        String key = validKey(fk);
        Mcm3004uForm form = key == null ? null : findForm(session, key);
        if (form == null) {
            // 目印がない = 新しく開く（メニュー・URL の直接入力）。目印が古い = 上限を超えて捨てた、またはセッションが変わった。
            if (fk != null && !fk.isBlank()) {
                ra.addFlashAttribute("error", MSG_STALE);
            }
            return "redirect:/mcm3004u?fk=" + newForm(session);
        }
        form.setTab9KingakuVisible(isKingakuVisible(session));
        saveForms(session);
        setCommonAttributes(model, session);
        model.addAttribute("form", form);
        model.addAttribute("fk", key);
        model.addAttribute("tabNames", Mcm3004uConstants.TAB_NAMES);
        return "mcm3004u/index";
    }

    /** メニューからの新規起動は、目印なしの URL へ（新しく開く）。 */
    @GetMapping("/open")
    public String open() {
        return "redirect:/mcm3004u";
    }

    @GetMapping("/close")
    public String close(@RequestParam(name = "fk", required = false) String fk, HttpSession session) {
        removeForm(session, fk);
        return "redirect:/menu";
    }

    /**
     * メニューの副作用を実行せず、検索画面自身の状態だけを破棄する。
     * 目印つきなら、その画面の分だけ。目印なしなら、このユーザーの MCM3004U の画面の状態を、すべて。
     */
    @GetMapping("/reset")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<Void> reset(
            @RequestParam(name = "fk", required = false) String fk, HttpSession session) {
        if (validKey(fk) == null) {
            synchronized (session) {
                session.removeAttribute(SESSION_FORMS);
            }
        } else {
            removeForm(session, fk);
        }
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    // =====================================================================
    // 検索
    // 【変換元】SearchButton1_Click 〜 SearchButton9_Click
    //   0件時は MSG_0002 を表示し、該当タブの DataSet を Clear する。
    // =====================================================================

    @PostMapping("/search")
    public String search(@ModelAttribute Mcm3004uForm form,
                         @RequestParam(name = "fk", required = false) String fk,
                         HttpSession session, RedirectAttributes ra) {
        String key = validKey(fk);
        Mcm3004uForm saved = key == null ? null : findForm(session, key);
        if (saved == null) {
            // 目印が古い。新しい画面を作って、そこへ移り、メッセージを出す（目印なしの URL を経由すると、メッセージが消えるため）
            ra.addFlashAttribute("error", MSG_STALE);
            return "redirect:/mcm3004u?fk=" + newForm(session);
        }
        Mcm3004uForm merged = merge(form, saved, session);
        try {
            service.search(merged);
            if (merged.getActiveRowCount() == 0) {
                // VB: MyBase.DisplayMessage(MSG_0002) → DataSet.Clear()
                merged.clearActiveRows();
                ra.addFlashAttribute("error", Mcm3004uConstants.MSG_NO_DATA);
            }
        } catch (IllegalArgumentException e) {
            // VB: HissoError / HissuError2 内の DisplayMessage 相当（入力エラー）
            //   エラーを表示するだけで、前回の検索結果はそのまま残す（VB版も入力エラー時は DataSet を Clear しない）。
            //   入力チェック（hissuError／hissuError2）は検索結果を入れ替える前に行うため、前回の結果は変わっていない。
            ra.addFlashAttribute("error", e.getMessage());
        } catch (Exception e) {
            logger.error("MCM3004U 検索に失敗しました（tab={}）", merged.getActiveTab(), e);
            merged.clearActiveRows();
            ra.addFlashAttribute("error", "検索処理でエラーが発生しました。");
        }
        saveForms(session);
        return "redirect:/mcm3004u?fk=" + key;
    }

    // =====================================================================
    // Excel出力
    // 【変換元】ExcelOutputButton1_Click 〜 ExcelOutputButton9_Click
    //   グリッドが0件なら MSG_0002 を表示して Return（帳票は起動しない）。
    //   VB版は「現在表示されているグリッドの内容」をそのまま MCM3004P へ渡すため、
    //   Web版も再検索せずセッション上の検索結果を出力する。
    //   【差分一覧 通番 2171】画面で並べ替えた順は、画面が送る行番号の並び（rowOrder）で受け取り、その順に出力する。
    // =====================================================================

    @PostMapping("/excel")
    public String excel(@ModelAttribute Mcm3004uForm form,
                        @RequestParam(name = "fk", required = false) String fk,
                        @RequestParam(name = "rowOrder", required = false) String rowOrder,
                        HttpSession session, RedirectAttributes ra, HttpServletResponse response) {
        String key = validKey(fk);
        Mcm3004uForm saved = key == null ? null : findForm(session, key);
        if (saved == null) {
            ra.addFlashAttribute("error", MSG_STALE);
            return "redirect:/mcm3004u?fk=" + newForm(session);
        }
        // 出力対象タブは画面のアクティブタブに合わせる（検索条件はセッションの値を維持）
        saved.setActiveTab(normalizeTab(form.getActiveTab()));
        saved.setTab9KingakuVisible(isKingakuVisible(session));
        saveForms(session);

        if (saved.getActiveRowCount() == 0) {
            ra.addFlashAttribute("error", Mcm3004uConstants.MSG_NO_DATA);
            return "redirect:/mcm3004u?fk=" + key;
        }

        try {
            Mcm3004uForm output = saved.copyWithActiveRowOrder(parseRowOrder(rowOrder));
            byte[] data = excelService.generate(output);
            String filename = excelService.fileName(saved.getActiveTab());
            response.setContentType(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(filename, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setContentLength(data.length);
            response.getOutputStream().write(data);
            response.getOutputStream().flush();
            return null;
        } catch (Exception e) {
            logger.error("MCM3004U Excel出力に失敗しました（tab={}）", saved.getActiveTab(), e);
            if (response.isCommitted()) {
                return null;
            }
            response.reset();
            ra.addFlashAttribute("error", "Excelを出力できませんでした。");
            return "redirect:/mcm3004u?fk=" + key;
        }
    }

    // =====================================================================
    // MCM3005U（作業予定登録）への遷移
    // 【変換元】MCM_MO_SAGYOYOTEIDataGridView_CellContentClick
    //   選択行の TOROKU_ID を Mcm3005uDelivery に格納し ForwardScreen(MCM3005U)
    //   【差分一覧 通番 427】MCM3005U の「戻る」で、同じ画面（目印）へ戻れるよう、目印も渡す。
    // =====================================================================

    /** MCM3005U への受け渡しマップ（タブ競合防止のため識別子 dk ごとに保持） */
    private static final String SESSION_MCM3005U_DELIVERIES = "MCM3005U_DELIVERIES";
    private static final int MAX_MCM3005U_DELIVERIES = 20;
    private static final java.security.SecureRandom DELIVERY_RANDOM = new java.security.SecureRandom();

    @GetMapping("/link/mcm3005u")
    public String linkMcm3005u(@RequestParam(required = false) BigDecimal torokuId,
                               @RequestParam(name = "fk", required = false) String fk,
                               HttpSession session) {
        BigDecimal id = torokuId != null ? torokuId : BigDecimal.ZERO;
        Map<String, Object> delivery = new HashMap<>();
        delivery.put("torokuId", id);
        String key = validKey(fk);
        if (key != null) {
            delivery.put("callerKey", key);
        }
        // 【MCM3005U #1】単一スロット衝突を防ぐため、トークン（dk）付きマップへ synchronized(session) 下で格納する。
        byte[] bytes = new byte[8];
        DELIVERY_RANDOM.nextBytes(bytes);
        String dk = java.util.HexFormat.of().formatHex(bytes);
        synchronized (session) {
            Object raw = session.getAttribute(SESSION_MCM3005U_DELIVERIES);
            @SuppressWarnings("unchecked")
            LinkedHashMap<String, Map<String, Object>> map = raw instanceof LinkedHashMap<?, ?> m
                    ? (LinkedHashMap<String, Map<String, Object>>) m : new LinkedHashMap<>();
            map.put(dk, delivery);
            while (map.size() > MAX_MCM3005U_DELIVERIES) {
                map.remove(map.keySet().iterator().next());
            }
            session.setAttribute(SESSION_MCM3005U_DELIVERIES, map);
        }
        // torokuId も付与し、ScreenAuthorityInterceptor の参照権限判定（?torokuId=）との互換を維持する。
        // 実際の遷移先 ID・callerKey は Mcm3005uController 側で dk のセッション値を正として消費する。
        return "redirect:/mcm3005u?dk=" + dk + "&torokuId=" + id.toPlainString();
    }

    // =====================================================================
    // 内部処理
    // =====================================================================

    /** 目印として使える文字だけを返す。使えない・無い場合は null。 */
    private static String validKey(String fk) {
        return fk != null && KEY_PATTERN.matcher(fk).matches() ? fk : null;
    }

    /** セッションの、画面（ブラウザタブ）ごとの情報。無ければ作る。 */
    private static Map<String, Mcm3004uForm> forms(HttpSession session) {
        if (session.getAttribute(SESSION_FORMS) instanceof LinkedHashMap<?, ?> stored) {
            @SuppressWarnings("unchecked")
            Map<String, Mcm3004uForm> forms = (Map<String, Mcm3004uForm>) stored;
            return forms;
        }
        Map<String, Mcm3004uForm> forms = new LinkedHashMap<>();
        session.setAttribute(SESSION_FORMS, forms);
        return forms;
    }

    /** セッションを保存し直す（セッションを外に保存する構成でも、変更が残るように）。 */
    private static void saveForms(HttpSession session) {
        synchronized (session) {
            session.setAttribute(SESSION_FORMS, forms(session));
        }
    }

    /** 目印の画面の情報を探す。使ったものは、いちばん新しい扱いにする（捨てるのは、使っていないものから）。 */
    private static Mcm3004uForm findForm(HttpSession session, String key) {
        synchronized (session) {
            Map<String, Mcm3004uForm> forms = forms(session);
            Mcm3004uForm form = forms.remove(key);
            if (form != null) {
                forms.put(key, form);
            }
            return form;
        }
    }

    /** 新しく開く。DB サーバーの日付から初期値を作り、新しい目印で持つ。数が上限を超えたら、古いものから捨てる。 */
    private String newForm(HttpSession session) {
        Mcm3004uForm form = new Mcm3004uForm();
        form.initDefaults(service.databaseToday());
        String key = UUID.randomUUID().toString();
        synchronized (session) {
            Map<String, Mcm3004uForm> forms = forms(session);
            forms.put(key, form);
            while (forms.size() > MAX_FORMS) {
                var oldest = forms.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            session.setAttribute(SESSION_FORMS, forms);
        }
        return key;
    }

    private static void removeForm(HttpSession session, String fk) {
        String key = validKey(fk);
        if (key == null) {
            return;
        }
        synchronized (session) {
            forms(session).remove(key);
            session.setAttribute(SESSION_FORMS, forms(session));
        }
    }

    /** 画面が送る、行番号（0 始まり）の並び（「3,0,1,2」の形）。読めないときは null（並べ替えない）。 */
    private static List<Integer> parseRowOrder(String rowOrder) {
        if (rowOrder == null || rowOrder.isBlank()) {
            return null;
        }
        List<Integer> order = new ArrayList<>();
        try {
            for (String s : rowOrder.split(",")) {
                order.add(Integer.parseInt(s.trim()));
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return order;
    }

    /**
     * 画面から送信された検索条件を、その画面（目印）のフォームへ反映する。
     * 検索結果（他タブ分を含む）はセッション側を正とし、POSTで上書きさせない。
     */
    private Mcm3004uForm merge(Mcm3004uForm posted, Mcm3004uForm saved, HttpSession session) {
        saved.setActiveTab(normalizeTab(posted.getActiveTab()));

        saved.setKijunZuki1(posted.getKijunZuki1());
        saved.setTaishoPeriod1(posted.getTaishoPeriod1());

        saved.setKijunZuki2(posted.getKijunZuki2());
        saved.setTaishoPeriod2(posted.getTaishoPeriod2());
        saved.setJokenKbn2(posted.getJokenKbn2());

        saved.setKijunZuki3(posted.getKijunZuki3());
        saved.setTaishoPeriod3(posted.getTaishoPeriod3());

        saved.setKijunZuki4(posted.getKijunZuki4());
        saved.setTaishoPeriod4(posted.getTaishoPeriod4());

        saved.setKijunZuki5(posted.getKijunZuki5());
        saved.setTaishoPeriod5(posted.getTaishoPeriod5());
        saved.setFusokuKbn5(posted.getFusokuKbn5());

        saved.setKijunZuki6(posted.getKijunZuki6());
        saved.setTaishoPeriod6(posted.getTaishoPeriod6());

        saved.setKijunZuki7(posted.getKijunZuki7());
        saved.setTaishoPeriod7(posted.getTaishoPeriod7());
        saved.setKanryo7(posted.isKanryo7());

        saved.setKijunZuki8(posted.getKijunZuki8());
        saved.setTaishoPeriod8(posted.getTaishoPeriod8());

        saved.setKaisiDt9(posted.getKaisiDt9());
        saved.setTorihikisakiCd9(posted.getTorihikisakiCd9());
        saved.setTorihikisakimei9(posted.getTorihikisakimei9());

        saved.setTab9KingakuVisible(isKingakuVisible(session));
        return saved;
    }

    private int normalizeTab(int tabNo) {
        if (tabNo < Mcm3004uConstants.TAB_MIN || tabNo > Mcm3004uConstants.TAB_MAX) {
            return Mcm3004uConstants.TAB_MIN;
        }
        return tabNo;
    }

    /**
     * タブ9の金額4列を表示できるか判定する。
     * 【変換元】Mcm3004uScreen_Load
     *   If CPSettingInfo.GetUserInfo.RiyoKengen3 &lt;= 0 Then 金額4列 Visible = False
     */
    private boolean isKingakuVisible(HttpSession session) {
        UserInfo userInfo = getLoginUserInfo(session);
        if (userInfo == null) {
            logger.warn("[MCM3004U] ログインユーザー情報が取得できないため金額4列を非表示にします");
            return false;
        }
        // 【不具合修正】セッション上の UserInfo.riyoKengen3 はログイン時にしか設定されず、
        //   修正前にログインしたセッション（DevTools のセッション永続化で再起動後も残る）では
        //   null のままとなり、権限「作成」でも金額4列が画面・Excel出力から欠落していた。
        //   VB版 RiyoKengen3（McmLogin_UserInfo.xml: MCM_MO_TANTOKENGEN.KENGENBUNRUI_ID = 3）と
        //   同じ値を DB から都度取得して判定する。
        String kengen = userDetailsService.getRiyokengenKbn(userInfo.getUserId(), KENGENBUNRUI_ID_TORIHIKISAKI_KEIYAKU);
        userInfo.setRiyoKengen3(kengen);
        boolean visible;
        try {
            visible = kengen != null && Integer.parseInt(kengen.trim()) > 0;
        } catch (NumberFormatException e) {
            visible = false;
        }
        logger.debug("[MCM3004U] userId={}, RiyoKengen3={}, 金額4列表示={}", userInfo.getUserId(), kengen, visible);
        return visible;
    }

    /** 権限分類ID：取引先契約関連（VB: RiyoKengen3） */
    private static final int KENGENBUNRUI_ID_TORIHIKISAKI_KEIYAKU = 3;

    @Override
    protected String getScreenTitle() { return "作業予定検索"; }

    @Override
    protected String getFunctionId() { return "MCM3004U"; }
}
