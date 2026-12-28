package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.form.Mcm3008uForm;
import com.daifuku.mcm.form.Mcm3008uForm.ConfirmKey;
import com.daifuku.mcm.repository.Mcm3008uRepository;
import com.daifuku.mcm.service.Mcm3008uService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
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
 * 【変換元】Mcm3008uScreen.vb
 * MCM3008U 製番確認コントローラ
 *
 * 元イベント対応:
 *   Mcm3008uScreen_Load   → index (GET /mcm3008u)
 *   SEARCHButton_Click    → search (POST /mcm3008u/search)
 *   KAKUNINButton_Click   → confirm (POST /mcm3008u/confirm)
 *
 * Web版省略:
 *   なし（全機能実装）
 *
 * 【VB準拠 通番128・450・2292】旧はウィンドウごとに画面（条件・一覧）を持ち、メニューから開くたびに
 *   新しい画面になって Load で条件なしの検索をする。従来はセッションに状態を1つだけ（MCM3008U_FORM）持ち、
 *   ・2回目以降に開くと前回の条件と一覧をそのまま出した（通番128）
 *   ・別のタブで検索すると一覧が入れ替わり、先のタブで確認すると、チェックした行の一部が黙って外れた（通番450）
 *   ・確認の後は、画面の条件の欄ではなく最後に検索した条件で検索し直した（通番2292）
 *   新はブラウザのタブごと（tabId。URL の引数で持つ）に状態を持つ（MCM2008U・3001U・3007U と同じ考え方）。
 *   ・tabId の無い表示（メニューの /mcm3008u?menu=1 → /mcm3008u）は、新しい tabId を作って条件なしで検索する（旧の Load と同じ）。
 *   ・検索・確認は、そのタブの状態だけを使う・入れ替える。
 *   ・条件は 100 タブまで、一覧は新しく検索・表示したタブから 5 タブまで持つ（作成者決定。MCM0020U 通番958 と同じ）。
 *   ・【作成者決定：案B】一覧を捨てたタブでも、確認に使う行の値（表示した時点の確認区分・依頼者・更新日時）は残す。
 *     旧と同じく、何時間前に開いた画面からでも、表示した時点の値で本人判定・排他の比べをして確認する。
 *   ・条件まで捨てた（100 タブより古い）タブで確認したときも、旧と同じく止めずに、画面が表示した行の値
 *     （確認区分・更新日時）で確認する（確認依頼者は DB から読む）。
 */
@Controller
@RequestMapping("/mcm3008u")
public class Mcm3008uController extends BaseController {

    @Autowired
    private Mcm3008uService service;

    @Autowired
    private Mcm3008uRepository repository;

    /** 従来の1つだけの状態（今は使わない。残っていれば消す） */
    private static final String LEGACY_SESSION_FORM = "MCM3008U_FORM";

    /**
     * タブごとの状態（tabId → 状態）。
     *   名前に画面ID（mcm3008u）を含めない：メニューから開いたときの共通処理（MenuEntryResetInterceptor。メニューのリンク
     *   /mcm3008u?menu=1）は名前に画面IDを含む値を消すため、含めると別のタブでメニューから開き直しただけで、
     *   先のタブの状態まで消える（旧はウィンドウごとに独立）。MCM3001U（MCM_3001U_TAB_STATES）と同じ。
     */
    private static final String SESSION_TAB_STATES = "MCM_3008U_TAB_STATES";

    /** タブごとの条件はこの数まで持つ（古いタブから捨てる。MCM2008U・3001U・3007U と同じ） */
    private static final int MAX_TAB_STATES = 100;

    /** 一覧は、新しく検索・表示したタブからこの数まで持つ（作成者決定。MCM0020U 通番958 と同じ） */
    private static final int MAX_TAB_RESULTS = 5;

    private static final java.util.regex.Pattern TAB_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{8,64}");

    /** 【VB準拠 通番2292】確認が止まったときに、条件の欄へ戻す値（フラッシュ属性） */
    private static final String FLASH_INPUT = "mcm3008uInput";

    /** 【VB準拠 通番2294】確認の後のフォーカス（フラッシュ属性。画面が読む） */
    private static final String FLASH_FOCUS = "mcm3008uFocus";

    /** 【変換元】CPMessage.xml MSG_0146G caption="入力エラー" */
    private static final String TITLE_INPUT_ERROR = "入力エラー";

    /** VB版に対応するメッセージ定義が無いシステムエラー用のキャプション */
    private static final String TITLE_SYSTEM_ERROR = "エラー";

    /** 表示・検索した順の番号。アプリを起動し直しても小さくならないよう時刻と比べて大きい方を使う */
    private static final java.util.concurrent.atomic.AtomicLong SEQ = new java.util.concurrent.atomic.AtomicLong();

    /** タブ1つ分の状態 */
    static final class TabState implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        /** 一覧を出した検索の条件と一覧（一覧を捨てたときは rows を空にする） */
        Mcm3008uForm form;
        /** 一覧を持っているか（false＝捨てた。次に表示するときに残した条件で検索し直す） */
        boolean rowsKept;
        /** 【案B】確認に使う行の値（表示した時点の値。一覧を捨てても残す） */
        ArrayList<ConfirmKey> keys = new ArrayList<>();
        /** 検索・表示した順（大きいほど新しい） */
        long seq;
    }

    // ===================================================================
    // 初期表示・再表示
    // 【変換元】Mcm3008uScreen_Load → Search()
    //   tabId なし：メニューから開いたとき。新しいタブとして条件なしで検索する（旧の Load と同じ）。
    //   tabId あり：そのタブの条件と一覧を出す。
    // ===================================================================

    @GetMapping
    public String index(@RequestParam(required = false) String tabId,
                        Model model, HttpSession session, RedirectAttributes ra) {
        if (!validTab(tabId)) {
            // 【VB準拠 通番128】画面を開くたびに条件なしで検索する。0件時のメッセージは表示しない（VB版 Load 時もなし）。
            String newId = java.util.UUID.randomUUID().toString();
            Mcm3008uForm form = new Mcm3008uForm();
            try {
                service.search(form);
            } catch (Exception e) {
                logger.error("MCM3008U 初期表示検索に失敗", e);
                form.setRows(new ArrayList<>());
                ra.addFlashAttribute("error", "検索中にエラーが発生しました。");
                ra.addFlashAttribute("errorTitle", TITLE_SYSTEM_ERROR);
            }
            putState(session, newId, form);
            return self(newId);
        }

        Mcm3008uForm redo = null;
        boolean exists;
        synchronized (session) {
            TabState t = tabs(session).get(tabId);
            exists = t != null;
            if (t != null && !t.rowsKept) {
                redo = conditionsOf(t.form);
            }
        }
        if (!exists) {
            // 状態を捨てた（100 タブより古い）・セッションが変わったタブ：開いた直後と同じ（条件なしで検索）
            redo = new Mcm3008uForm();
        }
        if (redo != null) {
            // 一覧を捨てたタブ：残してある条件で検索し直す（表示する一覧と確認に使う値をそろえる）
            try {
                service.search(redo);
            } catch (Exception e) {
                logger.error("MCM3008U 検索し直しに失敗", e);
                redo.setRows(new ArrayList<>());
                model.addAttribute("error", "検索中にエラーが発生しました。");
                model.addAttribute("errorTitle", TITLE_SYSTEM_ERROR);
            }
            putState(session, tabId, redo);
        } else {
            touch(session, tabId);
        }

        Mcm3008uForm shown;
        synchronized (session) {
            TabState t = tabs(session).get(tabId);
            Mcm3008uForm src = t != null ? t.form : (redo != null ? redo : new Mcm3008uForm());
            shown = conditionsOf(src);
            shown.setRows(new ArrayList<>(src.getRows()));
        }
        // 【VB準拠 通番2292】確認が止まったときは、条件の欄に画面で入力した値を出す（一覧はそのまま）
        if (model.asMap().get(FLASH_INPUT) instanceof Mcm3008uForm input) {
            copyConditions(input, shown);
        }

        setCommonAttributes(model, session);
        model.addAttribute("form", shown);
        model.addAttribute("tabId", tabId);
        model.addAttribute("iraitenpoOptions", repository.findIraitenpoOptions());
        // 【MCM3008U No.5】MSG_0147 確認前の本人依頼除外判定に使用する担当者名（service.confirm と同一解決処理）
        model.addAttribute("confirmUserName", resolveLoginUserName(session));
        // 【移植】元VB: KAKUNINButton.AuthorityIsThrough=False / MCM_UM_MITSUMORIDataGridView.AuthorityIsThrough=False
        //   CPCoreUserControl.AuthorityControll：自画面（MCM3008U）の権限区分が参照の場合、
        //   確認ボタンを非活性、一覧（チェック欄）を ReadOnly にする。検索系コントロールは対象外。
        // 【MCM3008U No.10】共通の hasScreenUpdateAuthority() に統一する。
        model.addAttribute("isUpdateAuthority", hasScreenUpdateAuthority());
        return "mcm3008u/index";
    }

    // ===================================================================
    // 検索（PRGパターン）
    // 【変換元】SEARCHButton_Click → Search()
    //   【VB準拠 通番450】そのタブの状態だけを入れ替える。
    // ===================================================================

    @PostMapping("/search")
    public String search(@ModelAttribute Mcm3008uForm form,
                         @RequestParam(required = false) String tabId,
                         HttpSession session, RedirectAttributes ra) {
        String id = validTab(tabId) ? tabId : java.util.UUID.randomUUID().toString();
        try {
            service.search(form);
            // 【移植】VB版 Mcm3008uScreen.Search() は0件時にメッセージを表示しない。
            //   （MCM3001U/3003U/3004U/3007U 等の MSG_0002 表示は MCM3008U には存在しない）
            //   グリッドには何も表示しない（空き領域のみ）。
        } catch (Exception e) {
            logger.error("MCM3008U 検索処理に失敗", e);
            form.setRows(new ArrayList<>());
            ra.addFlashAttribute("error", "検索中にエラーが発生しました。");
            ra.addFlashAttribute("errorTitle", TITLE_SYSTEM_ERROR);
        }
        putState(session, id, form);
        return self(id);
    }

    // ===================================================================
    // 確認処理（PRGパターン）
    // 【変換元】KAKUNINButton_Click
    //   checkedIds: グリッドでチェックされた UK_SEIBAN_ID のリスト
    //   確認ダイアログ（MSG_0147）はJS側で実施（送信前）
    //   【VB準拠 通番450】対象は、そのタブが表示した一覧の行（表示した時点の値で確認する）。
    //   【VB準拠 通番2292】旧は確認の後の Search() で、そのときの条件の欄の値（検索の後に変えたものを含む）で検索する。
    //     画面は確認の送信に条件の欄の値（と condSent）を付ける。condSent があれば、その条件で検索し直す
    //     （無ければ、そのタブで最後に検索した条件）。確認が止まったとき（選定なし・排他など）は、旧と同じく
    //     検索し直さず一覧はそのまま。条件の欄は画面が入力した値に戻す（MCM1009U 通番1526・MCM3007U 通番2258 と同じ）。
    // ===================================================================

    @PostMapping("/confirm")
    public String confirm(@RequestParam(required = false) List<BigDecimal> checkedIds,
                          @RequestParam(required = false) String tabId,
                          @RequestParam(required = false) String condSent,
                          @RequestParam(required = false) String iraitenpoId,
                          @RequestParam(required = false) String nonyusakiCd,
                          @RequestParam(required = false) String nonyusakiNk,
                          @RequestParam(required = false) String supportId,
                          @RequestParam(required = false) String plantNk,
                          @RequestParam(required = false) List<String> orgKey,
                          HttpSession session, RedirectAttributes ra) {
        // 画面のボタン非活性だけに依存せず、機能ID（MCM3008U）単位の作成権限をサーバー側でも検証する
        if (!hasScreenUpdateAuthority()) {
            throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
        }
        // 【VB準拠 通番2294】旧は確認ボタンを押した後も、フォーカスが確認ボタンに残る（完了・エラーとも）
        ra.addFlashAttribute(FLASH_FOCUS, "confirm");
        Mcm3008uForm input = null;
        if ("1".equals(condSent)) {
            input = new Mcm3008uForm();
            input.setIraitenpoId(iraitenpoId);
            input.setNonyusakiCd(nonyusakiCd);
            input.setNonyusakiNk(nonyusakiNk);
            input.setSupportId(supportId);
            input.setPlantNk(plantNk);
        }
        if (!validTab(tabId)) {
            tabId = java.util.UUID.randomUUID().toString();
        }

        List<ConfirmKey> keys;
        Mcm3008uForm lastConditions;
        synchronized (session) {
            TabState t = tabs(session).get(tabId);
            keys = t == null ? null : new ArrayList<>(t.keys);
            lastConditions = t == null ? null : conditionsOf(t.form);
        }
        // 【VB準拠 通番450】条件まで捨てた（100 タブより古い）・セッションが変わったタブ：
        //   旧は何時間前に開いた画面からでも、その画面で読み込んだ値で確認する（止めない）。
        //   画面が表示した行の値（orgKey：製番ID・確認区分・更新日時）で確認する。確認依頼者は DB から読む
        //   （表示した後に変わっていれば更新日時も変わっているため、排他の比べで止まる）。
        boolean fromPage = keys == null;
        if (fromPage) {
            keys = keysFromPage(orgKey);
            lastConditions = new Mcm3008uForm();
        }

        int count;
        try {
            // 【移植】VB版 CPSettingInfo.GetUserInfo.UserName（担当者名）を使用する。
            //   KAKUNINIRAI_BY / KAKUNIN_BY は担当者名で格納されるため、
            //   ログインIDで比較すると「依頼者が本人」の除外判定が常に不成立となる。
            String loginUser = resolveLoginUserName(session);
            count = service.confirm(checkedIds, keys, loginUser);
        } catch (IllegalArgumentException | IllegalStateException e) {
            // 【変換元】MSG_0146G caption="入力エラー" icon="64"
            return stopped(session, tabId, input, fromPage, ra, e.getMessage(), TITLE_INPUT_ERROR);
        } catch (com.daifuku.mcm.exception.ExclusiveControlException e) {
            // 【変換元】CPComponentUtility.vb DBConcurrencyException → FWM_0009E（caption="入力エラー"）
            //   VB版は例外で処理を抜けるため再検索・完了メッセージは行わない。更新はロールバック済み。
            logger.warn("MCM3008U 確認 排他エラー: {}", e.getMessage());
            return stopped(session, tabId, input, fromPage, ra, e.getMessage(), TITLE_INPUT_ERROR);
        } catch (Exception e) {
            logger.error("MCM3008U 確認処理に失敗", e);
            return stopped(session, tabId, input, fromPage, ra,
                    "確認処理中にエラーが発生しました。", TITLE_SYSTEM_ERROR);
        }

        // 確認処理後に再検索（VB版 Search() 相当。条件は確認を押したときの条件の欄の値）
        // 【MCM3008U No.3】再検索例外時は MSG_0148（完了）とエラーの同時表示を避ける。
        Mcm3008uForm next = input != null ? input : lastConditions;
        boolean searchOk = true;
        try {
            service.search(next);
        } catch (Exception e) {
            searchOk = false;
            logger.error("MCM3008U 確認後の検索に失敗", e);
            next.setRows(new ArrayList<>());
            String errMsg = count > 0
                    ? "確認を完了しましたが、一覧の再検索に失敗しました。"
                    : "検索中にエラーが発生しました。";
            ra.addFlashAttribute("error", errMsg);
            ra.addFlashAttribute("errorTitle", TITLE_SYSTEM_ERROR);
        }
        putState(session, tabId, next);
        if (searchOk && count > 0) {
            ra.addFlashAttribute("message", "確認を完了しました。");
        }
        return self(tabId);
    }

    /**
     * 確認が止まったとき。旧と同じく検索し直さず、一覧はそのまま。条件の欄は画面で入力した値に戻す。
     * 状態を捨てたタブ（fromPage）は残す一覧が無いため、画面の条件の欄の値で検索した一覧をそのタブの状態にする。
     */
    private String stopped(HttpSession session, String tabId, Mcm3008uForm input, boolean fromPage,
                           RedirectAttributes ra, String message, String title) {
        ra.addFlashAttribute("error", message);
        ra.addFlashAttribute("errorTitle", title);
        if (input != null) ra.addFlashAttribute(FLASH_INPUT, input);
        if (fromPage) {
            Mcm3008uForm f = input != null ? conditionsOf(input) : new Mcm3008uForm();
            try {
                service.search(f);
            } catch (Exception e) {
                logger.error("MCM3008U 確認が止まった後の検索に失敗", e);
                f.setRows(new ArrayList<>());
            }
            putState(session, tabId, f);
        }
        return self(tabId);
    }

    /**
     * 【VB準拠 通番450】画面が表示した行の値（orgKey＝「製番ID|確認区分|更新日時」）から、確認に使う値を作る。
     *   確認依頼者（本人判定）は画面から受けず DB から読む。形式の合わない値は使わない（その行は確認しない）。
     */
    private List<ConfirmKey> keysFromPage(List<String> orgKey) {
        List<String[]> parsed = new ArrayList<>();
        List<BigDecimal> ids = new ArrayList<>();
        if (orgKey != null) {
            for (String s : orgKey) {
                String[] f = s == null ? new String[0] : s.split("\\|", -1);
                if (f.length != 3) continue;
                try {
                    BigDecimal id = new BigDecimal(f[0]);
                    if (!f[2].isEmpty()) java.time.LocalDateTime.parse(f[2]);
                    if (f[1].length() > 1) continue;
                    ids.add(id);
                    parsed.add(f);
                } catch (RuntimeException e) {
                    // 形式の合わない値は使わない
                }
            }
        }
        Map<BigDecimal, String> requesters = repository.findKakuniniraiBy(ids);
        List<ConfirmKey> keys = new ArrayList<>();
        for (int i = 0; i < parsed.size(); i++) {
            String[] f = parsed.get(i);
            BigDecimal id = ids.get(i);
            keys.add(new ConfirmKey(id, f[1].isEmpty() ? null : f[1], requesters.get(id),
                    f[2].isEmpty() ? null : java.time.LocalDateTime.parse(f[2])));
        }
        return keys;
    }

    // ===================================================================
    // タブごとの状態
    // ===================================================================

    private static boolean validTab(String tabId) {
        return tabId != null && TAB_ID.matcher(tabId).matches();
    }

    private static String self(String tabId) {
        return "redirect:/mcm3008u?tabId=" + tabId;
    }

    private static long nextSeq() {
        return SEQ.updateAndGet(prev -> Math.max(prev + 1, System.currentTimeMillis()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, TabState> tabs(HttpSession session) {
        Object existing = session.getAttribute(SESSION_TAB_STATES);
        if (existing instanceof LinkedHashMap<?, ?> m) {
            return (Map<String, TabState>) m;
        }
        Map<String, TabState> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_TAB_STATES, map);
        // 従来の1つだけの状態・前の名前のタブの状態は使わない
        session.removeAttribute(LEGACY_SESSION_FORM);
        session.removeAttribute("MCM3008U_TAB_STATES");
        return map;
    }

    /** タブの状態（条件・一覧・確認に使う値）を入れ、一番新しいタブにする。古いタブの状態・一覧は上限で捨てる */
    private static void putState(HttpSession session, String tabId, Mcm3008uForm form) {
        ArrayList<ConfirmKey> keys = new ArrayList<>();
        for (Mcm3008uForm.RowForm r : form.getRows()) {
            keys.add(ConfirmKey.of(r));
        }
        synchronized (session) {
            Map<String, TabState> map = tabs(session);
            TabState state = map.remove(tabId);   // 入れ直して「新しい」タブにする
            if (state == null) state = new TabState();
            while (map.size() >= MAX_TAB_STATES) map.remove(map.keySet().iterator().next());
            state.form = form;
            state.rowsKept = true;
            state.keys = keys;
            state.seq = nextSeq();
            map.put(tabId, state);
            dropOldResults(map);
            session.setAttribute(SESSION_TAB_STATES, map);
        }
    }

    /** 表示したタブを一番新しいタブにする（ほかのタブの一覧から先に捨てる） */
    private static void touch(HttpSession session, String tabId) {
        synchronized (session) {
            Map<String, TabState> map = tabs(session);
            TabState state = map.remove(tabId);
            if (state == null) return;
            state.seq = nextSeq();
            map.put(tabId, state);
            dropOldResults(map);
            session.setAttribute(SESSION_TAB_STATES, map);
        }
    }

    /** 一覧を持つタブを新しい順に MAX_TAB_RESULTS までにする。【案B】確認に使う値（keys）は捨てない */
    private static void dropOldResults(Map<String, TabState> map) {
        map.values().stream()
            .filter(s -> s.rowsKept)
            .sorted((x, y) -> Long.compare(y.seq, x.seq))
            .skip(MAX_TAB_RESULTS)
            .forEach(s -> { s.rowsKept = false; s.form.setRows(new ArrayList<>()); });
    }

    /** 検索の条件だけを写したフォーム（一覧は空） */
    private static Mcm3008uForm conditionsOf(Mcm3008uForm from) {
        Mcm3008uForm to = new Mcm3008uForm();
        copyConditions(from, to);
        return to;
    }

    private static void copyConditions(Mcm3008uForm from, Mcm3008uForm to) {
        to.setIraitenpoId(from.getIraitenpoId());
        to.setNonyusakiCd(from.getNonyusakiCd());
        to.setNonyusakiNk(from.getNonyusakiNk());
        to.setSupportId(from.getSupportId());
        to.setPlantNk(from.getPlantNk());
    }

    // ===================================================================
    // ログイン担当者名の解決
    // 【変換元】CPSettingInfo.GetUserInfo.UserName
    //   1. セッションの UserInfo.getUserName()（担当者名 = TANTO_NK）
    //   2. フォールバック: getLoginUserId()（セッション切れ等の保険）
    // ===================================================================

    private String resolveLoginUserName(HttpSession session) {
        // 【不具合修正 通番3】共通処理（LoginUserNames）に統一する。取得順（担当者名 → ログインID）は従来と同じ。
        return com.daifuku.mcm.common.LoginUserNames.of(session);
    }

    @Override
    protected String getScreenTitle() { return "製番確認"; }

    @Override
    protected String getFunctionId() { return "MCM3008U"; }
}
