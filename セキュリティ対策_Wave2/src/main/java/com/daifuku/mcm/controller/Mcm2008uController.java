package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm2008uConstants;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm2008uForm;
import com.daifuku.mcm.form.Mcm2008uForm.MitsumoriRowForm;
import com.daifuku.mcm.service.Mcm2008uService;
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
 * 【変換元】Mcm2008uScreen.vb
 * MCM2008U 審査・承認（店舗見積）コントローラ
 *
 * 元イベント対応:
 *   Mcm2008uScreen_Load + MCM_UM_MITSUMORITimer_Tick → open (GET /mcm2008u/open。メニューの入口)
 *   SearchButton_Click     → search (POST /mcm2008u/search)
 *   SYONINButton_Click     → approve (POST /mcm2008u/approve)
 *   SASHIMODOSHIButton_Click → reject (POST /mcm2008u/reject)
 *
 * 【VB準拠 通番413・2017】旧はウィンドウごとに画面（条件・一覧）を持ち、メニューから開くたびに新しい画面になる。
 *   新はブラウザのタブごと（tabId）に、検索の条件と一覧をセッションに持つ（MCM1003U と同じ方式）。
 *   ・メニューからは /mcm2008u/open で開き、新しい tabId で初期表示にする（前の一覧を出さない）。
 *   ・検索・承認・差戻し・添付・MCM2003U へのリンクは、そのタブの tabId の一覧を使う
 *     （別のタブで検索しても、先のタブの一覧は入れ替わらない）。
 *   ・tabId はタブの sessionStorage（mcm2008u.tabId）にも残し、ほかの画面（MCM0013U・MCM1004U）から
 *     「/mcm2008u」へ戻ったときに、画面のスクリプトが「/mcm2008u?tabId=…」へ移して、そのタブの一覧を出す
 *     （VB の ReturnToPreviousScreen は画面を作り直さない）。
 */
@Controller
@RequestMapping("/mcm2008u")
public class Mcm2008uController extends BaseController {

    @Autowired
    private Mcm2008uService service;

    /** タブごとの状態（tabId → 状態）。名前に画面IDを含むため、旧のメニューのリンク（?menu=1）では全タブ分を消す */
    private static final String SESSION_TAB_STATES = "MCM2008U_TAB_STATES";
    /** タブごとの検索条件はこの数まで持つ（古いタブから捨てる。MCM1003U と同じ） */
    private static final int MAX_TAB_STATES = 100;
    /** 一覧（検索結果）は、新しく検索・表示したタブからこの数まで持つ（MCM1003U と同じ）。捨てたタブは保存した条件で検索し直す */
    private static final int MAX_TAB_RESULTS = 5;

    /** タブの状態。form の mitsumoriRows が一覧。rowsKept=false は一覧を捨てた（次に使うときに検索し直す） */
    private static final class TabState implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        Mcm2008uForm form;
        boolean rowsKept;
        long resultSeq;
    }

    private static long resultCounter = 0;

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() 相当。
     *   「店舗見積関連」（機能ID=MCM2008U）権限が「作成」でなければ承認・差戻しを許可しない。
     */
    private boolean canUpdate() {
        return hasUpdateAuthority() && service.canUpdate(getLoginUserId());
    }

    // ===================================================================
    // タブごとの状態
    // ===================================================================

    @SuppressWarnings("unchecked")
    private static Map<String, TabState> tabStateMap(HttpSession session) {
        Object existing = session.getAttribute(SESSION_TAB_STATES);
        if (existing instanceof Map<?, ?> m) return (Map<String, TabState>) m;
        Map<String, TabState> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_TAB_STATES, map);
        return map;
    }

    /** タブの状態を返す（無ければ null）。 */
    private static TabState findState(HttpSession session, String tabId) {
        if (isBlank(tabId)) return null;
        synchronized (session) {
            return tabStateMap(session).get(tabId);
        }
    }

    /** タブの状態を入れる。古いタブの状態・一覧を数の上限で捨てる。 */
    private static void putState(HttpSession session, String tabId, Mcm2008uForm form) {
        synchronized (session) {
            Map<String, TabState> map = tabStateMap(session);
            TabState state = map.remove(tabId);   // 入れ直して「新しい」タブにする
            if (state == null) state = new TabState();
            while (map.size() >= MAX_TAB_STATES) map.remove(map.keySet().iterator().next());
            state.form = form;
            state.rowsKept = true;
            synchronized (Mcm2008uController.class) { state.resultSeq = ++resultCounter; }
            map.put(tabId, state);
            map.values().stream()
                .filter(s -> s.rowsKept)
                .sorted((x, y) -> Long.compare(y.resultSeq, x.resultSeq))
                .skip(MAX_TAB_RESULTS)
                .forEach(s -> { s.rowsKept = false; s.form.setMitsumoriRows(new java.util.ArrayList<>()); });
            session.setAttribute(SESSION_TAB_STATES, map);
        }
    }

    /**
     * タブの状態の一覧を返す。一覧を捨てたタブは、保存した条件で検索し直す。タブの状態が無ければ null。
     */
    private Mcm2008uForm formOf(HttpSession session, String tabId) {
        TabState state = findState(session, tabId);
        if (state == null || state.form == null) return null;
        if (!state.rowsKept) {
            List<MitsumoriRowForm> rows = service.search(state.form);
            service.applySelectable(rows, getLoginUserInfo(session));
            state.form.setMitsumoriRows(rows);
            putState(session, tabId, state.form);
        }
        return state.form;
    }

    private static String newTabId() {
        return java.util.UUID.randomUUID().toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** そのタブの画面へのリダイレクト先 */
    private static String tabPath(String tabId) {
        return isBlank(tabId) ? "redirect:/mcm2008u"
            : "redirect:/mcm2008u?tabId=" + java.net.URLEncoder.encode(tabId, java.nio.charset.StandardCharsets.UTF_8);
    }

    // ===================================================================
    // 開く（メニューの入口）
    // 【変換元】Mcm2008uScreen_Load・MCM_UM_MITSUMORITimer_Tick
    //   【VB準拠 通番2014】審査のフラグがあれば「審査中」、承認のフラグがあれば「承認中」をチェックし、
    //   どちらかがあれば検索する（遅延タイマーで1回だけ）。フラグが無ければチェックなしで検索もしない。
    //   検索の結果が0件でも知らせは出さない（VB の Search() は0件のメッセージを出さない）。
    // ===================================================================

    @GetMapping("/open")
    public String open(HttpSession session, RedirectAttributes ra) {
        String tabId = newTabId();
        UserInfo userInfo = getLoginUserInfo(session);
        Mcm2008uForm form = new Mcm2008uForm();
        boolean shinsa = userInfo != null && userInfo.isShinsa();
        boolean shonin = userInfo != null && userInfo.isShonin();
        form.setShinsachu(shinsa);
        form.setShoninchu(shonin);
        form.setShoninzumi(false);
        form.setSashimodoshi(false);
        if (shinsa || shonin) {
            try {
                List<MitsumoriRowForm> rows = service.search(form);
                service.applySelectable(rows, userInfo);
                form.setMitsumoriRows(rows);
            } catch (Exception e) {
                logger.error("MCM2008U 初期検索中にエラーが発生しました", e);
                ra.addFlashAttribute("error", "検索中にエラーが発生しました。");
            }
        }
        putState(session, tabId, form);
        return tabPath(tabId);
    }

    // ===================================================================
    // 初期表示・再表示
    //   tabId なし：ほかの画面から「/mcm2008u」へ戻ったとき。画面のスクリプトがタブの tabId で開き直す
    //               （tabId の無いタブは /mcm2008u/open へ移る）。
    //   tabId あり：そのタブの条件と一覧を出す。状態が無い（捨てた・セッションが変わった）タブは開き直す。
    // ===================================================================

    @GetMapping
    public String index(@RequestParam(required = false) String tabId, Model model, HttpSession session) {
        if (isBlank(tabId)) {
            model.addAttribute("resolveTabId", true);
            model.addAttribute("tabId", "");
            model.addAttribute("form", new Mcm2008uForm());
            model.addAttribute("rowsJson", "[]");
            model.addAttribute("canUpdate", false);
            setCommonAttributes(model, session);
            addKingakuLimits(model, session);
            return "mcm2008u/index";
        }
        Mcm2008uForm form = formOf(session, tabId);
        if (form == null) {
            return "redirect:/mcm2008u/open";
        }
        // セッションに保持済みの検索結果に対しても、最新のログインユーザー限度額で
        // 選択可否を再確定する（PRG後の再表示や、古いセッションデータの防御のため）。
        service.applySelectable(form.getMitsumoriRows(), getLoginUserInfo(session));
        addKingakuLimits(model, session);
        // 見出し帯の「担当者名（ログインID）」（共通仕様1.1章）。初期表示・検索・承認・差戻し後の再表示（PRG）はすべてこの経路を通る
        setCommonAttributes(model, session);
        model.addAttribute("resolveTabId", false);
        model.addAttribute("tabId", tabId);
        model.addAttribute("form", form);
        model.addAttribute("rowsJson", rowsJson(form.getMitsumoriRows()));
        // 【移植】元VB: SYONINButton/SASHIMODOSHIButton.AuthorityIsThrough=False
        model.addAttribute("canUpdate", canUpdate());
        return "mcm2008u/index";
    }

    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /*
     * 【性能改善 A-01】一覧（約 1.8 万行）と、行ごとの添付（約 5.2 万行）・取引先見積関連（約 4.7 万行）を
     *   全件 HTML に出力せず（従来は一覧を 3 回ループして出力）、JSON で渡して mcm2008u.js が見えている行・選択した行の分だけ作る。
     *   1 行＝配列。並びは mcm2008u.js の F（列番号の定義）と一致させること。
     *   値は従来のテンプレートと同じもの（ID は th:value・URL と同じ toString()、承認状態・状態は前後の空白を除いたコードと元の値、
     *   金額の表示は #numbers.formatInteger(kingaku, 1, 'COMMA') と同じく整数・3 桁区切り）。
     */
    private String rowsJson(List<MitsumoriRowForm> rows) {
        var out = new java.util.ArrayList<Object[]>(rows == null ? 0 : rows.size());
        var fmt = new java.text.DecimalFormat("#,##0", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.ROOT));
        if (rows != null) {
            for (MitsumoriRowForm r : rows) {
                var tenpu = new java.util.ArrayList<Object[]>();
                if (r.getTenpuList() != null) {
                    for (var t : r.getTenpuList()) tenpu.add(new Object[] { str(t.getUmTenpuId()), t.getTenpufileNk() });
                }
                var tva = new java.util.ArrayList<Object[]>();
                if (r.getTvaList() != null) {
                    for (var t : r.getTvaList()) {
                        tva.add(new Object[] { trim(t.getJotai()), t.getJotai(), t.getTmIraiNo(), str(t.getTmKeiyakujikanId()),
                            t.getMitsumoriDt(), t.getKeiyakujikantai(), t.getTorihikisakiNk() });
                    }
                }
                out.add(new Object[] {
                    str(r.getUmKihonMitsumoriId()), trim(r.getSyouninJotai()), r.getSyouninJotai(), r.getShoruiNo(),
                    r.getKaisiDt(), r.getKeiyakujikantai(), r.getNonyusakiNk(), r.getSupportId(), r.getPlantNk(),
                    // 金額（表示）は MCM1011U（Mcm1011uController の「¥」+ 3桁区切り）と同じく先頭に「¥」を付ける。並び替え・限度額判定は数値（KIN）を使う
                    str(r.getKingaku()), r.getKingaku() == null ? "" : "¥" + fmt.format(r.getKingaku()),
                    r.getIraitantoNk(), trim(r.getJotai()), r.getJotai(), str(r.getPlantId()),
                    r.getShinsaDt(), r.getShinsaBy(), r.getSyouninDt(), r.getSyouninBy(), r.isSelectable(),
                    tenpu, tva });
            }
        }
        try {
            // <script type="application/json"> に埋め込むため < をエスケープする
            return objectMapper.writeValueAsString(out).replace("<", "\\u003c");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("MCM2008U 一覧データの作成に失敗しました", e);
        }
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static String trim(String v) { return v == null ? "" : v.trim(); }

    // ===================================================================
    // 検索
    // 【変換元】SearchButton_Click → Search()
    // ===================================================================

    @PostMapping("/search")
    public String search(@ModelAttribute Mcm2008uForm form,
                         @RequestParam(required = false) String tabId,
                         HttpSession session, RedirectAttributes ra) {
        String id = isBlank(tabId) ? newTabId() : tabId;
        try {
            List<MitsumoriRowForm> rows = service.search(form);
            // 【移植】VB Search(): 審査/承認限度額に基づく行ごとの選択可否をサーバー側で確定する。
            service.applySelectable(rows, getLoginUserInfo(session));
            form.setMitsumoriRows(rows);
            putState(session, id, form);
            if (rows.isEmpty()) {
                ra.addFlashAttribute("message", "条件に一致する申請はありません。");
            }
        } catch (Exception e) {
            logger.error("MCM2008U 検索中にエラーが発生しました", e);
            ra.addFlashAttribute("error", "検索中にエラーが発生しました。");
            putState(session, id, form);
        }
        return tabPath(id);
    }

    // ===================================================================
    // 承認処理
    // 【変換元】SYONINButton_Click
    //   審査中(1)→承認中(2)、承認中(2)→承認済(3)
    // ===================================================================

    @PostMapping("/approve")
    public String approve(
            @RequestParam(value = "checkedIds", required = false) List<BigDecimal> checkedIds,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {

        // 【移植】元VB: SYONINButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }

        // 【変換元】VB SYONINButton_Click: 承認可能な申請が0件の場合 MSG_0088G を表示する。
        //   【VB準拠 通番413】対象は、そのタブが出していた一覧（tabId）の行。
        Mcm2008uForm savedForm = formOf(session, tabId);
        if (savedForm == null || checkedIds == null || checkedIds.isEmpty()) {
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return tabPath(tabId);
        }

        List<MitsumoriRowForm> checkedRows = savedForm.getMitsumoriRows().stream()
            .filter(r -> checkedIds.stream()
                .anyMatch(id -> id.compareTo(r.getUmKihonMitsumoriId()) == 0))
            .collect(Collectors.toList());

        if (checkedRows.isEmpty()) {
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return tabPath(tabId);
        }

        // 【VB準拠】SYONINButton_Click 冒頭：破棄・解約のチェックを外し、残りに一覧の承認状態が審査中・承認中の行が無ければ
        //   MSG_0088G を出して止める（確認・処理の前の判定。画面の mcm2008u.js でも同じ判定をする）。
        boolean approvable = checkedRows.stream().anyMatch(r -> {
            String jotai = r.getJotai() == null ? null : r.getJotai().trim();
            String sj = r.getSyouninJotai() == null ? null : r.getSyouninJotai().trim();
            return !com.daifuku.mcm.common.McmConstants.JOTAI_HAKI.equals(jotai)
                && !com.daifuku.mcm.common.McmConstants.JOTAI_KAIYAKU.equals(jotai)
                && (com.daifuku.mcm.common.McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(sj)
                    || com.daifuku.mcm.common.McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(sj));
        });
        if (!approvable) {
            ra.addFlashAttribute("error", "審査・承認可能な申請が選定されていません。");
            return tabPath(tabId);
        }

        try {
            UserInfo userInfo = getLoginUserInfo(session);
            // 【不具合修正 通番3】審査者・承認者・更新者には担当者名（VB: GetUpdateUser）を登録する。
            int processed = service.approve(checkedRows, userInfo, getLoginUserNameForUpdate());
            // 【VB準拠 通番068】旧は処理の後に必ず Search() で一覧を出し直し、完了の知らせ（MSG_0090G）は処理した数が
            //   1件以上のときだけ出す。押した時点で読み直した状態が審査中・承認中でなかった（ほかの人が先に処理した）ため
            //   1件も処理しなかったときは、メッセージを出さずに一覧を出し直す（従来は MSG_0088G を出し、一覧も古いままだった）。
            List<MitsumoriRowForm> updated = service.search(savedForm);
            service.applySelectable(updated, userInfo);
            savedForm.setMitsumoriRows(updated);
            putState(session, tabId, savedForm);
            if (processed > 0) {
                // 【変換元】VB SYONINButton_Click: MSG_0090G
                ra.addFlashAttribute("message", "審査・承認を完了しました。");
            }
        } catch (McmBusinessException | ExclusiveControlException e) {
            ra.addFlashAttribute("error", e.getMessage());
        } catch (Exception e) {
            logger.error("MCM2008U 承認処理中にエラーが発生しました", e);
            ra.addFlashAttribute("error", "承認処理中にエラーが発生しました。");
        }
        return tabPath(tabId);
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】SASHIMODOSHIButton_Click
    // ===================================================================

    @PostMapping("/reject")
    public String reject(
            @RequestParam(value = "checkedIds", required = false) List<BigDecimal> checkedIds,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {

        // 【移植】元VB: SASHIMODOSHIButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return tabPath(tabId);
        }

        // 【変換元】VB SASHIMODOSHIButton_Click: 差戻し可能な申請が0件の場合 MSG_0126E を表示する。
        //   【VB準拠 通番413】対象は、そのタブが出していた一覧（tabId）の行。
        Mcm2008uForm savedForm = formOf(session, tabId);
        if (savedForm == null || checkedIds == null || checkedIds.isEmpty()) {
            ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            return tabPath(tabId);
        }

        List<MitsumoriRowForm> checkedRows = savedForm.getMitsumoriRows().stream()
            .filter(r -> checkedIds.stream()
                .anyMatch(id -> id.compareTo(r.getUmKihonMitsumoriId()) == 0))
            .collect(Collectors.toList());

        if (checkedRows.isEmpty()
                || checkedRows.stream().noneMatch(r -> Mcm2008uService.isPending(r.getSyouninJotai()))) {
            ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            return tabPath(tabId);
        }

        try {
            UserInfo userInfo = getLoginUserInfo(session);
            // 【不具合修正 通番3】更新者（LASTUPDATE_BY）には担当者名（VB: GetUpdateUser）を登録する。
            int processed = service.reject(checkedRows, userInfo, getLoginUserNameForUpdate());
            List<MitsumoriRowForm> updated = service.search(savedForm);
            service.applySelectable(updated, userInfo);
            savedForm.setMitsumoriRows(updated);
            putState(session, tabId, savedForm);
            if (processed > 0) {
                // 【変換元】VB SASHIMODOSHIButton_Click: MSG_0096G
                ra.addFlashAttribute("message", "差戻しを完了しました。");
            } else {
                // 【変換元】VB SASHIMODOSHIButton_Click: MSG_0126E（0件更新時は完了表示しない）
                ra.addFlashAttribute("error", "差戻し可能な申請が選択されていません。");
            }
        } catch (McmBusinessException | ExclusiveControlException e) {
            ra.addFlashAttribute("error", e.getMessage());
        } catch (Exception e) {
            logger.error("MCM2008U 差戻し処理中にエラーが発生しました", e);
            ra.addFlashAttribute("error", "差戻し処理中にエラーが発生しました。");
        }
        return tabPath(tabId);
    }

    // ===================================================================
    // MCM2003U 参照リンク（書類NO）
    // 【変換元】VB版: SeniMotoKbn=4 を設定して MCM2003U を参照モードで開く
    // MCM2003U はセッション経由で umKihonMitsumoriId を受け取るため中継が必要。
    // 【VB準拠 通番2037】旧は一覧の行のリンクからだけ開く。新もそのタブの一覧（tabId）にある見積だけを開く
    //   （添付のダウンロードと同じ確かめ方）。一覧にない見積は開かずに一覧へ戻す。
    // ===================================================================

    @GetMapping("/link/mcm2003u")
    public String linkToMcm2003u(
            @RequestParam("umKihonMitsumoriId") BigDecimal umKihonMitsumoriId,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {
        if (!inList(formOf(session, tabId), umKihonMitsumoriId)) {
            ra.addFlashAttribute("error", "該当の申請が一覧にありません。再検索してください。");
            return tabPath(tabId);
        }
        // 【差分一覧 通番360】MCM2003U を開くたびにタブのキー（wk）を発行し、キーごとに見積ID・遷移元区分を持つ
        return "redirect:/mcm2003u?wk=" + Mcm2003uWorks.open(session, java.util.Map.of(
                Mcm2003uWorks.ID, umKihonMitsumoriId,
                Mcm2003uWorks.SENIMOTO_KBN, Mcm2008uConstants.SENIMOTO_KBN_SHONIN));
    }

    // ===================================================================
    // 添付ファイルダウンロード
    // 【移植】MCM2003U の添付資料ダウンロードと同一挙動（同一保管場所のファイルを開く）。
    //   審査・承認画面は参照のみのため、更新権限に関わらずダウンロード可能。
    //   ただし検索結果に含まれる（＝そのタブの一覧にある）行の添付のみ許可し、
    //   任意IDでの取得を防止する。
    // ===================================================================

    @GetMapping("/attachment")
    public Object attachment(
            @RequestParam("umKihonMitsumoriId") BigDecimal umKihonMitsumoriId,
            @RequestParam("attachmentId") BigDecimal attachmentId,
            @RequestParam(required = false) String tabId,
            HttpSession session, RedirectAttributes ra) {

        // そのタブの検索結果に含まれる店舗見積IDのみ許可（改ざん防止）
        if (!inList(formOf(session, tabId), umKihonMitsumoriId)) {
            ra.addFlashAttribute("error", "該当ファイルがありません。");
            return tabPath(tabId);
        }

        try {
            com.daifuku.mcm.form.Mcm2008uForm.TenpuRowForm row =
                service.findAttachmentRow(umKihonMitsumoriId, attachmentId);
            java.nio.file.Path file = service.resolveAttachment(umKihonMitsumoriId, attachmentId);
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
            return tabPath(tabId);
        }
    }

    // ===================================================================
    // private
    // ===================================================================

    /** 一覧に、その店舗基本見積IDの行があるか */
    private static boolean inList(Mcm2008uForm form, BigDecimal umKihonMitsumoriId) {
        return form != null && form.getMitsumoriRows() != null && umKihonMitsumoriId != null
            && form.getMitsumoriRows().stream()
                .anyMatch(r -> r.getUmKihonMitsumoriId() != null
                    && r.getUmKihonMitsumoriId().compareTo(umKihonMitsumoriId) == 0);
    }

    private void addKingakuLimits(Model model, HttpSession session) {
        UserInfo userInfo = getLoginUserInfo(session);
        model.addAttribute("mitsumoriShinsaKin",
            (userInfo != null) ? userInfo.getMitsumoriShinsaKin() : null);
        model.addAttribute("mitsumoriShoninKin",
            (userInfo != null) ? userInfo.getMitsumoriShoninKin() : null);
    }

    @Override
    protected String getScreenTitle() { return "審査・承認（店舗見積）"; }

    @Override
    protected String getFunctionId() { return "MCM2008U"; }
}
