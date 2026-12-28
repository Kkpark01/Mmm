package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.CustomerScreenSupport;
import com.daifuku.mcm.form.Mcm2006uForm;
import com.daifuku.mcm.form.Mcm2007uForm;
import com.daifuku.mcm.service.Mcm2006uService;
import com.daifuku.mcm.service.Mcm2007uService;
import static com.daifuku.mcm.common.CustomerScreenSupport.*;

/** VB版の見積・ブランド選択→機器選択→契約内容への受け渡し。DB更新は契約の登録時に行う。 */
@Controller
@RequestMapping("/mcm2007u")
public class Mcm2007uController extends BaseController {
    @Autowired private Mcm2007uService service;
    @Autowired private com.daifuku.mcm.service.Mcm2004uService permissions;
    @Autowired private Mcm2006uService mcm2006uService;
    private static final String SCREEN = "mcm2007u";
    private static final String FORM = "MCM2007U_FORM";
    /** 他画面（MCM3007U 等）からの起動ハンドオフ格納マップ（dk トークン単位・1回消費・MenuEntryResetInterceptor 除外対象）。 */
    static final String DELIVERIES_ATTR = "MCM_2007U_DELIVERIES";
    private static final int MAX_DELIVERIES = 20;
    private static final java.util.regex.Pattern DELIVERY_KEY_PATTERN = java.util.regex.Pattern.compile("[0-9a-f]{16}");
    private static final java.security.SecureRandom DELIVERY_RANDOM = new java.security.SecureRandom();

    /** MCM2007U 起動ハンドオフ内容。 */
    static record Delivery(
            Mcm2006uForm parent,
            BigDecimal umKihonMitsumoriId,
            boolean from2004Cancel,
            String cancelTo,
            String returnTo) implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
    }

    /** MCM2007U 起動ハンドオフをトークン(dk)で登録する（上限20・synchronized(session)）。 */
    public static String registerDelivery(
            HttpSession session,
            Mcm2006uForm parent,
            BigDecimal umKihonMitsumoriId,
            boolean from2004Cancel,
            String cancelTo,
            String returnTo) {
        synchronized (session) {
            java.util.LinkedHashMap<String, Delivery> map = getDeliveries(session, true);
            while (map.size() >= MAX_DELIVERIES) {
                map.remove(map.keySet().iterator().next());
            }
            byte[] buf = new byte[8];
            DELIVERY_RANDOM.nextBytes(buf);
            String dk = java.util.HexFormat.of().formatHex(buf);
            map.put(dk, new Delivery(parent, umKihonMitsumoriId, from2004Cancel, cancelTo, returnTo));
            session.setAttribute(DELIVERIES_ATTR, map);
            return dk;
        }
    }

    /** dk トークンのハンドオフを1回だけ消費して返す（形式不正・未登録・使用済みは null）。 */
    static Delivery consumeDelivery(HttpSession session, String dk) {
        if (dk == null || !DELIVERY_KEY_PATTERN.matcher(dk).matches()) {
            return null;
        }
        synchronized (session) {
            java.util.LinkedHashMap<String, Delivery> map = getDeliveries(session, false);
            if (map == null) {
                return null;
            }
            Delivery delivery = map.remove(dk);
            if (delivery != null) {
                session.setAttribute(DELIVERIES_ATTR, map);
            }
            return delivery;
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.LinkedHashMap<String, Delivery> getDeliveries(HttpSession session, boolean create) {
        Object existing = session.getAttribute(DELIVERIES_ATTR);
        if (existing instanceof java.util.LinkedHashMap<?, ?> m) {
            return (java.util.LinkedHashMap<String, Delivery>) m;
        }
        if (!create) {
            return null;
        }
        var created = new java.util.LinkedHashMap<String, Delivery>();
        session.setAttribute(DELIVERIES_ATTR, created);
        return created;
    }
    /** MCM2006U の変更ボタンから別タブで開いた（VB AddFormDisplay）。 */
    private static final String CHILD_WINDOW = "mcm2007u.childWindow";
    private static boolean childWindow(HttpSession s) { return Boolean.TRUE.equals(s.getAttribute(CHILD_WINDOW)); }

    /**
     * 呼出元の MCM2006U の画面。編集できない状態（編集制限中・確定済み）の契約からは開かない（VB は変更ボタン・契約リンクを使えない）。
     * 【差分一覧 通番408・VB準拠】権限の判定は MCM2006U ではなく自画面の機能ID（MCM2007U）で行い、参照の権限でも画面は開く（viewOnly）。
     */
    private Mcm2006uForm parent(HttpSession session) {
        // 【差分一覧 通番407】1画面目・2画面目の表示は、このタブを開いた時の MCM2006U の画面（mcm2007u.parent）で行う
        //   （別のタブで別の契約を開いて MCM2006U_FORM が替わっても、このタブの表示・次へは止めない。適用は apply で親の世代を確かめる）。
        Object own = session.getAttribute(SCREEN + ".parent");
        if (!((own instanceof Mcm2006uForm ? own : session.getAttribute("MCM2006U_FORM")) instanceof Mcm2006uForm parent)
                || parent.getPlantId() == null) throw new IllegalStateException(EXPIRED);
        // 【差分一覧 通番395・VB準拠】破棄・解約の契約でも、過去日タブ（OLD）からの変更は開ける（Mcm2006uTabControl.vb View()）。
        if (!mcm2006uService.isUnlocked(parent,session)&&mcm2006uService.isReadOnly(parent.getJotai(), parent.getSeniMotoKbn())
                && !(parent.getSelectedTab() != null && mcm2006uService.canChangeTab(parent, parent.getSelectedTab(), false)))
            throw new IllegalStateException(DENIED);
        return parent;
    }
    /**
     * 【差分一覧 通番408・VB準拠】CPCoreUserControl.AuthorityControllComponent：自画面（MCM2007U）の権限区分が参照のとき、
     *   AuthorityIsThrough=False の部品（3つの一覧・開始日・終了日・次へ、2画面目の一覧・適用）を使えなくする。画面は開いて見られる。
     */
    private boolean viewOnly(HttpSession session) {
        return !update(session,"MCM2007U",hasUpdateAuthority(),()->permissions.getAuthority(getLoginUserId(),"MCM2007U"));
    }
    /** 2007U の中の画面へ戻すときの URL（タブのキー wk を付ける） */
    private static String self(String path, String wk) {
        return "redirect:/mcm2007u" + path + (Works.validKey(wk) ? "?wk=" + wk : "");
    }

    @GetMapping
    public String step1(@RequestParam(required = false) Integer seniMotoKbn,
                        @RequestParam(required = false) String child,
                        @RequestParam(required = false) String wk,
                        @RequestParam(required = false) String dk, Model model,
                        HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            // 【差分一覧 通番407】キーがあればそのタブの状態で表示する。キーが無いのは入口（契約リンク・変更ボタン）から開いた時
            boolean known = wk != null && Works.enter(session, wk);
            if (wk != null && !known) { ra.addFlashAttribute("error", EXPIRED); return "redirect:/mcm2004u"; }
            Delivery dkDelivery = null;
            if (!known && dk != null) {
                dkDelivery = consumeDelivery(session, dk);
                if (dkDelivery == null || dkDelivery.parent() == null || dkDelivery.parent().getPlantId() == null) {
                    ra.addFlashAttribute("error", EXPIRED);
                    return "redirect:/mcm2004u";
                }
                session.removeAttribute(FORM);
                session.removeAttribute("MCM2007U_STEP1_FORM");
                session.removeAttribute(CHILD_WINDOW);
                session.removeAttribute(SCREEN + ".changeStart");
                session.removeAttribute(SCREEN + ".parentBefore");
                session.setAttribute("MCM2006U_FORM", dkDelivery.parent());
                if (dkDelivery.returnTo() != null) session.setAttribute("mcm2006u.returnTo", dkDelivery.returnTo());
                else session.removeAttribute("mcm2006u.returnTo");
                if (dkDelivery.umKihonMitsumoriId() != null) session.setAttribute(SCREEN + ".from2004", dkDelivery.umKihonMitsumoriId());
                else session.removeAttribute(SCREEN + ".from2004");
                session.setAttribute(SCREEN + ".from2004Cancel", dkDelivery.from2004Cancel());
                if (dkDelivery.cancelTo() != null) session.setAttribute(SCREEN + ".cancelTo", dkDelivery.cancelTo());
                else session.removeAttribute(SCREEN + ".cancelTo");
                session.setAttribute(SCREEN + ".parent", dkDelivery.parent());
            } else if (!known && session.getAttribute(FORM) == null) {
                // 入口から新しく開くときは、前に開いた画面の MCM2006U の写し（mcm2007u.parent）を使わない
                session.removeAttribute(SCREEN + ".parent");
            }
            try {
                var parent = parent(session);
                // MCM2006U の変更ボタンから別タブで開いた（VB AddFormDisplay）。URL の child=1 で確実に判定する。
                if ("1".equals(child)) session.setAttribute(CHILD_WINDOW, Boolean.TRUE);
                var form = (Mcm2007uForm) session.getAttribute(FORM);
                if (form == null) {
                    // 別タブ表示は MCM2006U の変更ボタンからのみ。契約作成（2004U 等）からは同じタブで表示する。
                    if (session.getAttribute("mcm2007u.from2004") != null) session.removeAttribute(CHILD_WINDOW);
                    // 新しく開いた画面には、前に開いた画面の2画面目の印を持ち込まない（通番407：タブのキーへ写す前に消す）
                    session.removeAttribute("MCM2007U_STEP1_FORM");
                    form = new Mcm2007uForm();
                    BeanUtils.copyProperties(parent, form, "seniMotoKbn");
                    form.setSeniMotoKbn(parent.getUkKeiyakuId() == null ? 1 : 2);
                    service.loadStep1(form);
                    if (session.getAttribute("mcm2007u.from2004") instanceof BigDecimal id) {
                        service.selectInitialEstimate(form, id);
                    } else if (parent.getSelectedTab() != null) {
                        service.selectExisting(form, parent.getSelectedTab());
                        Object start = session.getAttribute("mcm2007u.changeStart");
                        form.setKaisiDt(start == null ? parent.getSelectedTab().getKaisiDt() : start.toString());
                        // VB Mcm2006uTabControl.vb: 連携値は KaisiDt(変更摘要開始日)のみ設定し、SyuryoDt は設定しない。終了日は未入力で表示する。
                        form.setSyuryoDt(null);
                    }
                    session.setAttribute("mcm2007u.parentToken", token(session, "mcm2006u"));
                    rotate(session, SCREEN);
                    session.setAttribute(FORM, form);
                    session.setAttribute(SCREEN + ".parent", parent);
                }
                if (!known) wk = Works.open(session);
                return display(form, session, model, false, wk);
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/mcm2004u"; }
            finally { Works.leave(session, wk); }
        }
    }
    @PostMapping("/step2")
    public String step2(HttpServletRequest request, HttpSession session, Model model, RedirectAttributes ra) {
        long started = System.nanoTime();
        String wk = request.getParameter("wk");
        synchronized (session) {
            long entered = System.nanoTime();
            long copyMs = 0, validationMs = 0, candidatesMs = 0, restoreMs = 0;
            boolean reloaded = false;
            // 【差分一覧 通番407】このタブの状態で処理する（キーが無い・見つからない場合は、別のタブの状態を使わずに止める）
            if (!Works.enter(session, wk)) { ra.addFlashAttribute("error", EXPIRED); return "redirect:/mcm2004u"; }
            try {
                parent(session); check(session, SCREEN, request);
                // 【差分一覧 通番408】参照の権限では「次へ」を使えない（VB は AuthorityIsThrough=False で次へが無効）
                if (viewOnly(session)) throw new IllegalStateException(DENIED);
                var form = stored(session);
                long phase = System.nanoTime();
                var input = copy(form);
                copyMs = elapsedMs(phase);
                // VB Mcm2007uScreen.vb Load: 開始日が編集可なのは2004U(契約作成)からの遷移のみ。2006U(変更ボタン)からは ReadOnly
                if (startEditable(session)) bind(request, input, "kaisiDt", "syuryoDt");
                else bind(request, input, "syuryoDt");
                if(request.getParameter("selectedEstimateIndex")!=null){
                    int index;
                    try{index=Integer.parseInt(request.getParameter("selectedEstimateIndex"));}catch(NumberFormatException ex){throw new IllegalStateException(EXPIRED);}
                    if(index < -1 || index >= input.getMitsumoriRows().size())throw new IllegalStateException(EXPIRED);
                    input.setSelectedEstimateIndex(index);
                }
                var brands = input.getMitsumoriRows().stream().flatMap(m -> m.getBrandRows().stream()).toList();
                var selected = selections(request, "brandSelection", brands.size());
                for (int i = 0; i < brands.size(); i++) brands.get(i).setCheckFlg(selected.contains(i));
                phase = System.nanoTime();
                var errors = new ArrayList<>(service.validateStep1(input));
                // 【VB準拠・作成者の決定 2026/12/17】VB nextButton_Click：重複した個体があれば MSG_0038 を出すが、Exit Sub せずに2画面目へ進む。
                //   新は2画面目の上のメッセージ領域に出す（止めない）。
                boolean duplicate = errors.isEmpty() && service.hasDuplicateCandidates(input);
                validationMs = elapsedMs(phase);
                session.setAttribute(FORM, input);
                if (!errors.isEmpty()) { model.addAttribute("errors", errors); model.addAttribute("errorFields", periodErrorFields(errors)); return display(input, session, model, false, wk); }
                // 【差分一覧 通番1988・VB準拠】VB は1画面目へ戻ると2画面目を破棄し、「次へ」のたびに Load で DB を読み直す
                //   （チェックは見積の状態、変更では契約の状態に戻る）。1画面目の選択が前と同じでも読み直す。
                phase = System.nanoTime();
                service.loadStep2(input);
                candidatesMs = elapsedMs(phase);
                reloaded = true;
                phase = System.nanoTime();
                if (input.getUkKeiyakuId() != null) service.selectExistingEquipment(input, parent(session).getSelectedTab());
                restoreMs = elapsedMs(phase);
                session.setAttribute("MCM2007U_STEP1_FORM", Boolean.TRUE);
                rotate(session, SCREEN);
                if (duplicate) ra.addFlashAttribute("error", "選択した見積内に重複した機器が存在します。");
                return self("/step2", wk);
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); return self("", wk); }
            finally {
                Works.leave(session, wk);
                logger.info("MCM2007U step2Post totalMs={} lockWaitMs={} copyMs={} validationMs={} candidatesMs={} restoreMs={} reloaded={}",
                    elapsedMs(started),(entered-started)/1_000_000,copyMs,validationMs,candidatesMs,restoreMs,reloaded);
            }
        }
    }

    private static long elapsedMs(long started) { return (System.nanoTime()-started)/1_000_000; }

    /** 期間の入力チェックエラー時に、エラー背景色（共通仕様5.9：--color-error-bg）を付ける入力欄の id を返す。 */
    private static List<String> periodErrorFields(List<String> errors) {
        List<String> fields = new ArrayList<>();
        for (String m : errors) {
            if (m.startsWith("開始日は必ず入力") || m.startsWith("開始日はYYYY/MM/DD")) fields.add("kaisiDt");
            else if (m.startsWith("期間：終了日は")) fields.add("syuryoDt");
            else if (m.startsWith("開始日は終了日よりも前") || m.startsWith("期間は1年以内")) { fields.add("kaisiDt"); fields.add("syuryoDt"); }
        }
        return fields.stream().distinct().toList();
    }

    @GetMapping("/step2")
    public String step2Get(@RequestParam(required = false) String wk, HttpSession session, Model model, RedirectAttributes ra) {
        synchronized(session){
            // 【差分一覧 通番407】キーが無いのは MCM2006U の「戻る」（契約作成の 2007U2 の再表示）。その時のセッションの状態で新しいタブのキーを作る
            boolean known = wk != null && Works.enter(session, wk);
            if (wk != null && !known) { ra.addFlashAttribute("error", EXPIRED); return "redirect:/mcm2004u"; }
            // MCM2006U の「戻る」（契約作成の 2007U2 の再表示）：今の MCM2006U（適用前に戻したもの）をこのタブの親にする
            if (!known && session.getAttribute("MCM2006U_FORM") instanceof Mcm2006uForm current) session.setAttribute(SCREEN + ".parent", current);
            try{
                parent(session);
                if (!(session.getAttribute(FORM) instanceof Mcm2007uForm form)
                        || session.getAttribute("MCM2007U_STEP1_FORM") == null) return self("", wk);
                // 【差分一覧 通番407】表示はこのタブの状態で行う。MCM2006U の世代（mcm2007u.parentToken）は「適用」で確かめる
                //   （従来はここで確かめ、別のタブで MCM2006U を開き直すと、このタブの2画面目が出なかった）。
                if (!known) wk = Works.open(session);
                return display(form, session, model, true, wk);
            }catch(IllegalStateException ex){ra.addFlashAttribute("error",ex.getMessage());return "redirect:/mcm2006u";}
            finally { Works.leave(session, wk); }
        }
    }

    @PostMapping({"/apply", "/previous"})
    public String apply(HttpServletRequest request, HttpSession session, RedirectAttributes ra) {
        String wk = request.getParameter("wk");
        synchronized (session) {
            if (!Works.enter(session, wk)) { ra.addFlashAttribute("error", EXPIRED); return "redirect:/mcm2004u"; }
            try {
                parent(session); check(session, SCREEN, request);
                if (!token(session, "mcm2006u").equals(session.getAttribute("mcm2007u.parentToken"))
                        || session.getAttribute("MCM2007U_STEP1_FORM") == null) throw new IllegalStateException(EXPIRED);
                var form = copy(stored(session));
                var k = selections(request, "koseiSelection", form.getKoseiRows().size());
                var m = selections(request, "meisaiSelection", form.getMeisaiRows().size());
                var t = selections(request, "kotaiSelection", form.getKotaiRows().size());
                for (int i=0;i<form.getKoseiRows().size();i++) form.getKoseiRows().get(i).setCheckFlg(k.contains(i));
                for (int i=0;i<form.getMeisaiRows().size();i++) form.getMeisaiRows().get(i).setCheckFlg(m.contains(i));
                for (int i=0;i<form.getKotaiRows().size();i++) form.getKotaiRows().get(i).setCheckFlg(t.contains(i));
                bindDisplayIndex(request,"selectedBrandIndex",form.getStep2Brands().size(),form::setSelectedBrandIndex);
                bindDisplayIndex(request,"selectedKoseiIndex",form.getKoseiRows().size(),form::setSelectedKoseiIndex);
                session.setAttribute(FORM, form);
                if (request.getRequestURI().endsWith("/previous")) return self("", wk);
                // 【差分一覧 通番408】参照の権限では「適用」を使えない
                if (viewOnly(session)) throw new IllegalStateException(DENIED);
                var errors = service.validateStep2(form);
                if (!errors.isEmpty()) { ra.addFlashAttribute("errors", errors); return self("/step2", wk); }
                // 結果は今の MCM2006U の画面へ渡す（上で、このタブを開いた時から MCM2006U の世代が替わっていないことを確かめた）
                if (!(session.getAttribute("MCM2006U_FORM") instanceof Mcm2006uForm before) || before.getPlantId() == null) throw new IllegalStateException(EXPIRED);
                var parent = copy(before);
                service.prepareDeliveryQuantities(form);
                var pending = mcm2006uService.buildKikanFromDelivery(form);
                mcm2006uService.applyPendingKikan(parent, pending);
                mcm2006uService.validatePeriods(parent);
                session.setAttribute("MCM2006U_FORM", parent);
                rotate(session, "mcm2006u");
                boolean child = childWindow(session);
                if (!child && startEditable(session)) {
                    // VB Mcm2007u2Screen（契約作成：SENIMOTO_INSERT）：ForwardScreen(MCM2006U) で同じフォームに遷移するため、
                    // 履歴は [2004U(3007U), 2007U, 2007U2] となり、MCM2006U の「戻る」で MCM2007U2 を再表示（Redraw）する。
                    // 2007U/2007U2 の状態と、適用前の MCM2006U（2007U の呼出元情報）を残しておく。
                    session.setAttribute(SCREEN + ".parentBefore", before);
                    session.setAttribute("mcm2006u.backTo2007u2", Boolean.TRUE);
                    // VB ForwardScreen → CPBaseForm.DisplayScreen 302行 InitChangeStatus：表示直後の MCM2006U は変更フラグ OFF。
                    //   CalledFromForwardScreen（SetChangedStatus）は別フォームを閉じたときだけ発生するため、この遷移では呼ばれない。
                    session.removeAttribute(Mcm2006uController.CHANGE_STATUS);
                    return "redirect:/mcm2006u";
                }
                // VB CloseAndSendDataToBaseForm → 呼出元フォームの FormClosing → CalledFromAddForm →
                //   Mcm2006uScreen.vb CalledFromForwardScreen 200行 MyBase.SetChangedStatus()：変更内容を反映した MCM2006U は変更フラグ ON。
                session.setAttribute(Mcm2006uController.CHANGE_STATUS, Boolean.TRUE);
                clear(session);
                // VB Mcm2007u2Screen: CloseAndSendDataToBaseForm で別フォームを閉じ、呼出元の MCM2006U へ結果を渡す。
                if (child) return "redirect:/mcm2007u/child-complete";
                return "redirect:/mcm2006u";
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); return self("/step2", wk); }
            finally { Works.leave(session, wk); }
        }
    }

    @GetMapping("/back")
    public String back(@RequestParam(required = false) String wk, HttpSession session) {
        synchronized (session) {
            // 【差分一覧 通番407】このタブの状態を戻してから閉じる（キーが無い・見つからない場合は今のセッションの状態で閉じる）
            Works.enter(session, wk);
            try { return backNow(session); } finally { Works.leave(session, wk); }
        }
    }
    private String backNow(HttpSession session) {
        String cancelTo="/mcm3007u".equals(session.getAttribute("mcm2007u.cancelTo"))?"/mcm3007u":"/mcm2004u";
        boolean fromSearch = Boolean.TRUE.equals(session.getAttribute("mcm2007u.from2004Cancel"));
        boolean child = childWindow(session);
        clear(session);
        // 別タブ（変更ボタン）の 2007U を閉じても、呼出元 MCM2006U の履歴（契約作成の 2007U2）はそのまま残す。
        if (!child && fromSearch) session.removeAttribute("mcm2006u.backTo2007u2");
        // VB CPBaseForm.CloseButton_Click：別フォームの「閉じる」はそのフォームだけを閉じる（MCM2006U は残す）。
        if (child) return "redirect:/mcm2007u/child-closed";
        if (fromSearch) { session.removeAttribute("MCM2006U_FORM"); return "redirect:"+cancelTo; }
        return "redirect:/mcm2006u";
    }
    /**
     * ヘッダー右の「閉じる」。
     * 【変換元】CPBaseForm.vb CloseButton_Click → Me.Close()（FormClosing で CheckChangeStatus）：
     *   画面を遷移せずフォーム（ウィンドウ）ごと閉じる。同じフォームの 2004U/3007U・2006U も一緒に破棄される。
     *   Web 版は 2007U と 2006U の画面状態を破棄してメニューへ戻る（メニューから開いたタブは JS がタブを閉じる）。
     *   変更ボタンから別タブで開いた場合は、そのタブだけを閉じる（呼出元の MCM2006U は残す）。
     */
    @GetMapping("/close")
    public String close(@RequestParam(required = false) String wk, HttpSession session) {
        synchronized (session) {
            Works.enter(session, wk);
            try { return closeNow(session); } finally { Works.leave(session, wk); }
        }
    }
    private String closeNow(HttpSession session) {
        boolean child = childWindow(session);
        clear(session);
        if (child) return "redirect:/mcm2007u/child-closed";
        mcm2006uService.clearUnlock(session);
        for (String key : List.of("MCM2006U_FORM", "mcm2006u.backTo2007u2", "mcm2006u.history2007u",
                "mcm2006u.returnTo", "mcm2006u.ukKeiyakuId", "mcm2006u.pendingKikan",
                Mcm2006uController.CHANGE_STATUS)) session.removeAttribute(key);
        return "redirect:/menu";
    }
    /** 別タブの MCM2007U2「適用」後：呼出元タブの MCM2006U を再表示させ、本タブを閉じる。 */
    @GetMapping("/child-complete")
    public String childComplete() { return "mcm2007u/child-complete"; }
    /** 別タブの MCM2007U「閉じる」後：本タブを閉じる。 */
    @GetMapping("/child-closed")
    public String childClosed() { return "mcm2007u/child-closed"; }
    private Mcm2007uForm stored(HttpSession s) {
        if (s.getAttribute(FORM) instanceof Mcm2007uForm form) return form;
        throw new IllegalStateException(EXPIRED);
    }
    /** 開始日を入力できるのは、2004U(契約作成リンク)から遷移した場合のみ。 */
    private boolean startEditable(HttpSession session) {
        return session.getAttribute(SCREEN + ".from2004") instanceof BigDecimal;
    }
    private String display(Mcm2007uForm form, HttpSession session, Model model, boolean second, String wk) {
        setCommonAttributes(model, session);
        // 【差分一覧 通番1948・VB準拠】VB の契約NO の欄は delivery.KeiyakuNo を出すが、呼出元（MCM2004U・MCM3007U の契約リンク、
        //   MCM2006U の変更ボタン）のどれも設定しないため、いつも空（1画面目・2画面目とも）。
        model.addAttribute("contractNo","");
        model.addAttribute("wk", wk);
        model.addAttribute("viewOnly", viewOnly(session));
        if(!second){
            var supportHours=new java.util.LinkedHashMap<String,String>();
            for(var row:mcm2006uService.hours())supportHours.put(new BigDecimal(row.get("TORIHOSYUJIKAN_ID").toString()).stripTrailingZeros().toPlainString(),row.get("label").toString());
            model.addAttribute("supportHours",supportHours);
        }
        model.addAttribute("form", form);
        model.addAttribute("startEditable", startEditable(session));
        model.addAttribute("childWindow", childWindow(session));
        model.addAttribute("workflowToken", token(session, SCREEN));
        model.addAttribute("brands", form.getMitsumoriRows().stream().flatMap(m -> m.getBrandRows().stream()).toList());
        return second ? "mcm2007u/step2" : "mcm2007u/index";
    }
    private void bindDisplayIndex(HttpServletRequest request,String name,int size,java.util.function.IntConsumer setter){
        if(request.getParameter(name)==null)return;
        try{int index=Integer.parseInt(request.getParameter(name));if(index < -1 || index >= size)throw new IllegalStateException(EXPIRED);setter.accept(index);}catch(NumberFormatException ex){throw new IllegalStateException(EXPIRED);}
    }
    private void clear(HttpSession s) {
        s.removeAttribute(FORM); s.removeAttribute("MCM2007U_STEP1_FORM");
        for (String key : List.of("from2004", "from2004Cancel", "parentToken", "changeStart", "cancelTo", "childWindow", "parentBefore", "parent")) s.removeAttribute(SCREEN + "." + key);
        rotate(s, SCREEN);
    }
    @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public String failure(Exception e, RedirectAttributes ra) {
        logger.error("MCM2007U 読み込み失敗", e);
        ra.addFlashAttribute("error", "画面の情報を取得できませんでした。もう一度操作してください。");
        return "redirect:/mcm2006u";
    }
    @Override protected String getScreenTitle() { return "ユーザ契約内容変更"; }
    @Override protected String getFunctionId() { return "MCM2007U"; }

    /**
     * 【差分一覧 通番407・VB版準拠】MCM2007U（1画面目・2画面目）の作業中データ（MCM2007U を開くたびに発行するキー wk ごと）。
     *   VB版は MCM2007U・MCM2007U2 をウィンドウ（フォーム）ごとに作り、画面の状態（チェック・期間）と受け渡しの値を
     *   それぞれのウィンドウが持つため、2つ開いても互いに影響しない（CPBaseForm.vb DisplayScreen 208〜214行）。
     *   画面の状態は従来どおりセッションの属性（KEYS）で扱う（MCM2006U・MCM2004U・MCM3007U がこの属性を読み書きするため、属性名は変えない）。
     *   要求を受けるたびにキーの作業中データをセッションの属性へ書き戻し（enter）、処理の後にセッションの属性をキーの作業中データへ写す（leave）。
     *   親の MCM2006U の画面（MCM2006U_FORM）はセッションに1つのまま。タブごとに開いた時の写し（mcm2007u.parent）を持つ。
     *   セッションの属性名 mcm2007uWorks は「mcm2007u.」で始めない（MCM2004U の契約リンクが「mcm2007u.」で始まる属性を消すため）。
     */
    static final class Works implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        static final String ATTR = "mcm2007uWorks";
        /** 1つのセッションで持つ作業中データ（タブ）の数の上限（MCM1002U と同じ）。超えたら古いものから捨てる */
        static final int MAX_WORKS = 10;
        /** タブごとに持つ MCM2007U の画面の状態（セッションの属性名） */
        static final List<String> KEYS = List.of(
            "MCM2007U_FORM", "MCM2007U_STEP1_FORM", "mcm2007u.workflowToken", "mcm2007u.parentToken",
            "mcm2007u.from2004", "mcm2007u.from2004Cancel", "mcm2007u.cancelTo", "mcm2007u.changeStart",
            "mcm2007u.childWindow", "mcm2007u.parentBefore", "mcm2007u.parent",
            // 【差分一覧 通番397】呼出元の MCM2006U のタブのキー（Mcm2006uController.WorksFilter が使う）
            "mcm2007u.parentWk");
        private final java.util.LinkedHashMap<String, java.util.HashMap<String, Object>> entries = new java.util.LinkedHashMap<>();
        private Works() { }

        /** キーの形式（UUID）か。画面から受け取った値はこの形式の時だけ使う */
        static boolean validKey(String key) { return key != null && key.matches("[0-9A-Za-z-]{1,64}"); }
        /** 【差分一覧 通番397】キーの作業中データに記録した呼出元 MCM2006U のタブのキー（無ければ null） */
        static String parentKey(HttpSession s, String key) {
            if (!validKey(key) || !(s.getAttribute(ATTR) instanceof Works w)) return null;
            var values = w.entries.get(key);
            return values != null && values.get("mcm2007u.parentWk") instanceof String parent ? parent : null;
        }

        private static Works get(HttpSession s, boolean create) {
            if (s.getAttribute(ATTR) instanceof Works w) return w;
            if (!create) return null;
            var w = new Works();
            s.setAttribute(ATTR, w);
            return w;
        }
        /** 今のセッションの属性から新しいタブの作業中データを作り、そのキーを返す */
        static String open(HttpSession s) {
            synchronized (org.springframework.web.util.WebUtils.getSessionMutex(s)) {
                var w = get(s, true);
                String key = java.util.UUID.randomUUID().toString();
                var values = new java.util.HashMap<String, Object>();
                for (String name : KEYS) { Object v = s.getAttribute(name); if (v != null) values.put(name, v); }
                w.entries.put(key, values);
                while (w.entries.size() > MAX_WORKS) w.entries.remove(w.entries.keySet().iterator().next());
                s.setAttribute(ATTR, w);
                return key;
            }
        }
        /** キーの作業中データをセッションの属性へ書き戻す。キーが無い・形式が違う・見つからない場合は false（セッションは変えない） */
        static boolean enter(HttpSession s, String key) {
            if (!validKey(key)) return false;
            synchronized (org.springframework.web.util.WebUtils.getSessionMutex(s)) {
                var w = get(s, false);
                var values = w == null ? null : w.entries.get(key);
                if (values == null) return false;
                for (String name : KEYS) { Object v = values.get(name); if (v == null) s.removeAttribute(name); else s.setAttribute(name, v); }
                return true;
            }
        }
        /** 処理の後のセッションの属性をキーの作業中データへ写す。画面の状態が無くなった（閉じた・適用した）場合は作業中データを捨てる */
        static void leave(HttpSession s, String key) {
            if (!validKey(key)) return;
            synchronized (org.springframework.web.util.WebUtils.getSessionMutex(s)) {
                var w = get(s, false);
                var values = w == null ? null : w.entries.get(key);
                if (values == null) return;
                if (s.getAttribute("MCM2007U_FORM") == null) { w.entries.remove(key); s.setAttribute(ATTR, w); return; }
                values.clear();
                for (String name : KEYS) { Object v = s.getAttribute(name); if (v != null) values.put(name, v); }
                s.setAttribute(ATTR, w);
            }
        }
    }
}
