package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm1006uConstants;
import com.daifuku.mcm.form.Mcm1006uForm;
import com.daifuku.mcm.service.Mcm1006uService;

/**
 * 【変換元】Mcm1006u1Screen.vb / Mcm1006u2Screen.vb
 * MCM1006U 取引先契約機器選定 Controller
 *
 * 画面フロー:
 *   呼出元 → GET /mcm1006u/step1   (1画面目初期表示。作業の識別子 fid を作る)
 *           POST /mcm1006u/step1/next (次へ: バリデーション + step2へ)
 *           GET  /mcm1006u/step2?fid  (2画面目初期表示)
 *           POST /mcm1006u/step2/back (前へ: step1に戻る)
 *           POST /mcm1006u/step2/complete (摘要へ: MCM1005Uに結果返却)
 *
 * 【VB準拠 通番61】旧はウィンドウ（フォーム）ごとに画面と受け渡しデータを持つ（CPBaseForm.AddFormDisplay・DisplayScreen）。
 *   新は作業中の内容・戻り先を、画面を開くたびに作る識別子（fid）ごとにセッションへ持つ（"MCM1006U_FLOWS"）。
 *   画面の送信・リンクはすべて fid を持ち、別のタブで開いた作業の内容と混ざらない。
 *   呼出元が渡す MCM1006U_DELIVERY・MCM1006U_RETURN_URL・MCM1006U_RETURN_ID は、1画面目を開いたときに
 *   その作業へ移してセッションから消す（受け渡し専用）。
 */
@Controller
@RequestMapping("/mcm1006u")
public class Mcm1006uController extends BaseController {
    @InitBinder
    public void protectSelectionVersion(org.springframework.web.bind.WebDataBinder binder) {
        binder.setDisallowedFields("selectionVersion", "restorePendingSelection", "warningMsg");
    }

    @Autowired
    private Mcm1006uService service;

    /** 作業（タブ）ごとの状態。 */
    public static class Flow implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        /** 作業中の内容（旧 MCM1006U_FORM） */
        Mcm1006uForm form;
        /** 「戻る」「摘要」で使う呼出元（旧 MCM1006U_RETURN_URL） */
        String returnUrl;
        /** 呼出元の契約ID（旧 MCM1006U_RETURN_ID） */
        BigDecimal returnId;
        /** MCM1005U（新規契約）の「戻る」で再表示する摘要前の内容（旧 MCM1006U_RESUME_FORM） */
        Mcm1006uForm resumeForm;
        /** 1画面目の見積期間・機器構成明細の一覧。【VB準拠 通番1477】旧は画面を作り直さないため、最初に読んだ値を使う */
        List<Map<String, Object>> kikanRows;
        List<Map<String, Object>> tankaRows;
        /**
         * 【VB準拠 通番325】1画面目を開いたときの受け渡し（MCM1005U の選定。契約作成では空）。
         * 旧は「次へ」のたびに新しい2画面目を作り、受け渡しからチェックを作る（2画面目で付け外ししたチェックは残らない）。
         */
        Mcm1006uForm initial;
    }

    /** 【VB準拠 通番325】2画面目のチェックの元を、1画面目を開いたときの受け渡しに戻す */
    private static void resetStep2Source(Flow flow) {
        if (flow.initial == null) return;
        Mcm1006uForm src = com.daifuku.mcm.common.CustomerScreenSupport.copy(flow.initial);
        flow.form.setKoseiRows(src.getKoseiRows());
        flow.form.setMeisaiRows(src.getMeisaiRows());
        flow.form.setKotaiRows(src.getKotaiRows());
        flow.form.setTankaRows(src.getTankaRows());
        flow.form.setTankaDelRows(src.getTankaDelRows());
    }

    private static final String SESSION_FLOWS = "MCM1006U_FLOWS";
    private static final String SESSION_DELIVERIES = "MCM1006U_DELIVERIES";
    private static final int MAX_DELIVERIES = 20;
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    /** 起動時の受け渡し（タブ競合防止のため識別子 dk ごとに保持）。 */
    public record PendingDelivery(Mcm1006uForm delivery, String returnUrl, BigDecimal returnId) implements java.io.Serializable {}

    /** 呼出元からの受け渡しを識別子 dk で登録して返す（複数タブ同時起動時の上書き競合を防止）。 */
    @SuppressWarnings("unchecked")
    public static String registerDelivery(HttpSession session, Mcm1006uForm delivery, String returnUrl, BigDecimal returnId) {
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        String dk = java.util.HexFormat.of().formatHex(bytes);
        synchronized (session) {
            Object raw = session.getAttribute(SESSION_DELIVERIES);
            LinkedHashMap<String, PendingDelivery> map = raw instanceof LinkedHashMap<?, ?> m
                    ? (LinkedHashMap<String, PendingDelivery>) m : new LinkedHashMap<>();
            map.put(dk, new PendingDelivery(delivery, returnUrl, returnId));
            while (map.size() > MAX_DELIVERIES) {
                map.remove(map.keySet().iterator().next());
            }
            session.setAttribute(SESSION_DELIVERIES, map);
        }
        return dk;
    }

    @SuppressWarnings("unchecked")
    private static PendingDelivery takeDelivery(HttpSession session, String dk) {
        if (dk == null || !dk.matches("[0-9a-f]{16}")) return null;
        synchronized (session) {
            Object raw = session.getAttribute(SESSION_DELIVERIES);
            if (!(raw instanceof LinkedHashMap<?, ?> map)) return null;
            PendingDelivery pd = ((LinkedHashMap<String, PendingDelivery>) map).remove(dk);
            session.setAttribute(SESSION_DELIVERIES, map);
            return pd;
        }
    }
    private static final String MSG_EXPIRED = "画面の有効期限が切れました。取引先契約内容から開き直してください。";
    private static final java.util.Set<String> CALLER_URLS =
            java.util.Set.of("/mcm1003u", "/mcm1009u", "/mcm1009u/re-search", "/mcm1010u", "/mcm1010u/re-search", "/mcm3007u");

    @SuppressWarnings("unchecked")
    private static LinkedHashMap<String, Flow> flows(HttpSession session) {
        Object raw = session.getAttribute(SESSION_FLOWS);
        if (raw instanceof LinkedHashMap<?, ?> map) return (LinkedHashMap<String, Flow>) map;
        LinkedHashMap<String, Flow> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_FLOWS, map);
        return map;
    }

    private static String putFlow(HttpSession session, Flow flow) {
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        String fid = java.util.HexFormat.of().formatHex(bytes);
        synchronized (session) {
            var map = flows(session);
            // 【VB準拠 通番1514】旧はウィンドウごとに作業を持ち、開いた数の上限はない。作業の数で古いものを消さない
            //   （作業は「閉じる」「戻る」「摘要」で消え、残りはセッションの期限切れで消える）
            map.put(fid, flow);
            session.setAttribute(SESSION_FLOWS, map);
        }
        return fid;
    }

    private static Flow getFlow(HttpSession session, String fid) {
        if (fid == null || !fid.matches("[0-9a-f]{16}")) return null;
        synchronized (session) {
            return flows(session).get(fid);
        }
    }

    private static void removeFlow(HttpSession session, String fid) {
        if (fid == null) return;
        synchronized (session) {
            var map = flows(session);
            map.remove(fid);
            session.setAttribute(SESSION_FLOWS, map);
        }
    }

    /** セッションの状態を書き直したことを通知する（セッションの複製を使う環境向け） */
    private static void touch(HttpSession session) {
        synchronized (session) {
            session.setAttribute(SESSION_FLOWS, flows(session));
        }
    }

    private static String enc(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId 等を設定する（共通仕様1.1章）。全リクエストの画面表示で実行される。 */
    @ModelAttribute
    public void commonAttributes(Model model, HttpSession session) {
        setCommonAttributes(model, session);
    }

    /**
     * 「次へ」の入力チェックエラーで、エラー背景色（共通仕様5.9：--color-error-bg）を付ける期間入力欄の id を返す。
     * 必須エラー＝未入力の欄、書式エラー＝その欄、期間の大小・1年超過＝開始日と終了日の両方。
     */
    private static List<String> dateErrorFields(String message, List<String> messages, Mcm1006uForm form) {
        List<String> all = new ArrayList<>();
        if (messages != null) all.addAll(messages);
        if (message != null) all.add(message);
        List<String> fields = new ArrayList<>();
        for (String m : all) {
            if (Mcm1006uConstants.MSG_ERR_KIKAN_REQUIRED.equals(m)) {
                if (form.getKaisiDt() == null || form.getKaisiDt().isBlank()) fields.add("kaisiDt");
                if (form.getSyuryoDt() == null || form.getSyuryoDt().isBlank()) fields.add("syuryoDt");
            } else if (Mcm1006uConstants.MSG_ERR_KAISI_DT_FORMAT.equals(m)) {
                fields.add("kaisiDt");
            } else if (Mcm1006uConstants.MSG_ERR_SYURYO_DT_FORMAT.equals(m)) {
                fields.add("syuryoDt");
            } else if (Mcm1006uConstants.MSG_ERR_KIKAN_RELATION.equals(m) || Mcm1006uConstants.MSG_ERR_KIKAN_1YEAR.equals(m)) {
                fields.add("kaisiDt");
                fields.add("syuryoDt");
            }
        }
        return fields.stream().distinct().toList();
    }

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() 相当。
     * 【VB準拠 通番324】画面ID（MCM1006U1／MCM1006U2）の先頭8文字＝機能ID MCM1006U の権限で判定する。
     */
    private boolean canUpdate() {
        return hasUpdateAuthority() && service.canUpdate(getLoginUserId());
    }

    // =========================================================================
    // 1画面目: 初期表示
    // 【変換元】Mcm1006u1Screen_Load()
    // =========================================================================

    /**
     * 1画面目 初期表示
     * GET /mcm1006u/step1?seniMotoKbn=1&nonyusakiId=...
     *
     * 呼出元から受け取るパラメータ（すべてオプション。MCM3007U が使う）:
     *   seniMotoKbn, nonyusakiId, nonyusakiCd, nonyusakiNk,
     *   plantId, supportId, plantNk, kaisiDt, syuryoDt,
     *   torihikisakiId, torihikisakiCd, torihikisakiNk,
     *   keiyakuNo, tkKeiyakuId, tkKikanId, tabFlg,
     *   tmKeiyakujikanIdsStr (comma-separated)
     */
    @GetMapping("/step1")
    public String step1(
            @RequestParam(required = false, defaultValue = "1") int seniMotoKbn,
            @RequestParam(required = false) BigDecimal nonyusakiId,
            @RequestParam(required = false) String nonyusakiCd,
            @RequestParam(required = false) String nonyusakiNk,
            @RequestParam(required = false) BigDecimal plantId,
            @RequestParam(required = false) String supportId,
            @RequestParam(required = false) String plantNk,
            @RequestParam(required = false) String kaisiDt,
            @RequestParam(required = false) String syuryoDt,
            @RequestParam(required = false) BigDecimal torihikisakiId,
            @RequestParam(required = false) String torihikisakiCd,
            @RequestParam(required = false) String torihikisakiNk,
            @RequestParam(required = false) String keiyakuNo,
            @RequestParam(required = false) BigDecimal tkKeiyakuId,
            @RequestParam(required = false) BigDecimal tkKikanId,
            @RequestParam(required = false, defaultValue = "0") int tabFlg,
            @RequestParam(required = false) String tmKeiyakujikanIdsStr,
            @RequestParam(required = false) String dk,
            Model model,
            HttpSession session) {

        // 呼出元からの受け渡し（受け渡し専用。dk があればタブ別マップから取得し、なければ旧単一キーへフォールバック）
        Mcm1006uForm delivery = null;
        Object returnUrl = null;
        Object returnId = null;
        synchronized (session) {
            PendingDelivery pd = takeDelivery(session, dk);
            if (pd != null) {
                delivery = pd.delivery();
                returnUrl = pd.returnUrl();
                returnId = pd.returnId();
            } else {
                delivery = (Mcm1006uForm) session.getAttribute("MCM1006U_DELIVERY");
                returnUrl = session.getAttribute("MCM1006U_RETURN_URL");
                returnId = session.getAttribute("MCM1006U_RETURN_ID");
                session.removeAttribute("MCM1006U_DELIVERY");
                session.removeAttribute("MCM1006U_RETURN_URL");
                session.removeAttribute("MCM1006U_RETURN_ID");
            }
        }
        Mcm1006uForm form;
        if (delivery != null) {
            form = delivery;
            seniMotoKbn   = delivery.getSeniMotoKbn();
            plantId       = delivery.getPlantId();
            torihikisakiId = delivery.getTorihikisakiId();
        } else {
            // URL パラメータからフォームを構築
            form = new Mcm1006uForm();
            form.setSeniMotoKbn(seniMotoKbn);
            form.setNonyusakiId(nonyusakiId);
            form.setNonyusakiCd(nonyusakiCd);
            form.setNonyusakiNk(nonyusakiNk);
            form.setPlantId(plantId);
            form.setSupportId(supportId);
            form.setPlantNk(plantNk);
            form.setKaisiDt(kaisiDt);
            form.setSyuryoDt(syuryoDt);
            form.setTorihikisakiId(torihikisakiId);
            form.setTorihikisakiCd(torihikisakiCd);
            form.setTorihikisakiNk(torihikisakiNk);
            form.setKeiyakuNo(keiyakuNo);
            form.setTkKeiyakuId(tkKeiyakuId);
            form.setTkKikanId(tkKikanId);
            form.setTabFlg(tabFlg);
        }

        // TAB_HENKO時は既存のtmKeiyakujikanIdsを復元してcheckを立てる
        List<BigDecimal> selectedIds = delivery != null
                ? form.getTmKeiyakujikanIds()
                : parseIds(tmKeiyakujikanIdsStr);

        // 見積データロード
        if (plantId != null && torihikisakiId != null) {
            form.setMitsumoriRows(service.loadMitsumori(plantId, torihikisakiId, selectedIds));
        }

        Flow flow = new Flow();
        flow.form = form;
        flow.returnUrl = returnUrl instanceof String u ? u : null;
        flow.returnId = returnId instanceof BigDecimal id ? id : null;
        flow.kikanRows = service.loadStep1Kikan(form.getPlantId(), form.getTorihikisakiId());
        flow.tankaRows = service.loadStep1Tanka(form.getPlantId(), form.getTorihikisakiId());
        flow.initial = com.daifuku.mcm.common.CustomerScreenSupport.copy(form);
        String fid = putFlow(session, flow);
        return renderStep1(model, fid, flow);
    }

    private String renderStep1(Model model, String fid, Flow flow) {
        Mcm1006uForm form = flow.form;
        model.addAttribute("fid", fid);
        model.addAttribute("form", form);
        // 【変換元】Mcm1006u1Screen 見積期間・見積単価グリッド（参照専用）
        model.addAttribute("step1KikanRows", flow.kikanRows);
        model.addAttribute("step1TankaRows", flow.tankaRows);
        model.addAttribute("step1Labels", service.estimateLabels(form.getMitsumoriRows()));
        // TAB_HENKO時は開始日をreadonly
        model.addAttribute("kaisiReadonly", form.getSeniMotoKbn() == Mcm1006uConstants.SENIMOTO_TAB_HENKO);
        // VB: AddFormDisplay で開いた別フォームの最初の画面は履歴がないため「戻る」を表示しない（CPBaseForm.DisplayScreen）
        model.addAttribute("childWindow", form.isChildWindow());
        // 「戻る」の戻り先があるか（ない場合は画面側でブラウザの履歴の前の画面へ戻す）
        model.addAttribute("hasReturn", flow.returnUrl != null || form.getTkKeiyakuId() != null);
        // 【移植】元VB: nextButton.AuthorityIsThrough=False
        model.addAttribute("canUpdate", canUpdate());
        return "mcm1006u/step1/index";
    }

    /**
     * 1画面目 再表示（「次へ」の誤り、2画面目の「前へ」「戻る」）
     * 作業中の内容から表示する。
     */
    @GetMapping("/step1/back")
    public String step1Back(@RequestParam(required = false) String fid, Model model, HttpSession session) {
        Flow flow = getFlow(session, fid);
        if (flow == null || flow.form == null) return "redirect:/mcm1006u/step1";
        if (flow.kikanRows == null) flow.kikanRows = service.loadStep1Kikan(flow.form.getPlantId(), flow.form.getTorihikisakiId());
        if (flow.tankaRows == null) flow.tankaRows = service.loadStep1Tanka(flow.form.getPlantId(), flow.form.getTorihikisakiId());
        return renderStep1(model, fid, flow);
    }

    // =========================================================================
    // 1画面目: 「次へ」ボタン
    // 【変換元】Mcm1006u1Screen.vb nextButton_Click()
    // =========================================================================

    /**
     * 「次へ」ボタン
     * POST /mcm1006u/step1/next
     * フォームのチェック状態を受け取り、バリデーション後にstep2へ遷移。
     */
    @PostMapping("/step1/next")
    public String step1Next(@ModelAttribute Mcm1006uForm submittedForm,
                            @RequestParam(required = false) String fid,
                            RedirectAttributes ra,
                            HttpSession session) {

        Flow flow = getFlow(session, fid);
        if (flow == null || flow.form == null) {
            ra.addFlashAttribute("errorMsg", MSG_EXPIRED);
            return "redirect:/mcm1006u/step1";
        }
        String back = "redirect:/mcm1006u/step1/back?fid=" + fid;

        // 【移植】元VB: nextButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate()) {
            ra.addFlashAttribute("errorMsg", "権限がないため実行できません。");
            ra.addFlashAttribute("step1Error", true);
            return back;
        }

        Mcm1006uForm form = flow.form;
        // 送信前の値（VB: CPTextBox.BackupValue 相当）
        String prevKaisiDt = form.getKaisiDt();
        String prevSyuryoDt = form.getSyuryoDt();
        // 入力値（期間と見積チェック状態）を反映
        if (form.getSeniMotoKbn() != Mcm1006uConstants.SENIMOTO_TAB_HENKO) {
            form.setKaisiDt(submittedForm.getKaisiDt());
        }
        form.setSyuryoDt(submittedForm.getSyuryoDt());
        mergeMitsumoriCheckState(form, submittedForm);

        // 【VB準拠修正】期間テキストボックスの書式チェック（VB: CPTextBox_Leave → FWM_0006）。
        //   nextButton_Click の期間必須チェックより先に行い、エラー項目は直前の値へ戻して遷移しない。
        List<String> formatErrors = service.validateStep1DateFormat(form, prevKaisiDt, prevSyuryoDt);
        if (!formatErrors.isEmpty()) {
            ra.addFlashAttribute("errors", formatErrors);
            ra.addFlashAttribute("errorFields", dateErrorFields(null, formatErrors, form));
            ra.addFlashAttribute("step1Error", true);
            touch(session);
            return back;
        }

        // バリデーション
        String errorMsg = service.validateStep1(form);
        if (errorMsg != null) {
            ra.addFlashAttribute("errorMsg", errorMsg);
            ra.addFlashAttribute("errorFields", dateErrorFields(errorMsg, null, form));
            ra.addFlashAttribute("step1Error", true);
            touch(session);
            return back;
        }

        // バリデーション通過: 2画面目データをロード（【VB準拠 通番325】チェックは受け渡しから作り直す）
        resetStep2Source(flow);
        service.loadStep2Data(form);
        touch(session);

        return "redirect:/mcm1006u/step2?fid=" + fid;
    }

    // =========================================================================
    // 2画面目: 初期表示
    // 【変換元】Mcm1006u2Screen_Load()
    // =========================================================================

    /**
     * 2画面目 初期表示
     * GET /mcm1006u/step2?fid
     */
    @GetMapping("/step2")
    public String step2(@RequestParam(required = false) String fid, Model model, HttpSession session) {
        Flow flow = getFlow(session, fid);
        if (flow == null || flow.form == null) return "redirect:/mcm1006u/step1";
        model.addAttribute("fid", fid);
        model.addAttribute("form", flow.form);
        // 別ウィンドウ（MCM1005U の「変更」から開いたタブ）か。【VB準拠 通番1507】呼出元のタブを閉じたらこのタブも閉じる
        model.addAttribute("childWindow", flow.form.isChildWindow());
        // 【移植】元VB: tekiyoButton.AuthorityIsThrough=False
        model.addAttribute("canUpdate", canUpdate());
        return "mcm1006u/step2/index";
    }

    // =========================================================================
    // 2画面目: 「前へ」ボタン
    // 【変換元】Mcm1006u2Screen.vb — ReDrawScreen(MCM1006U1)
    // =========================================================================

    /**
     * 「前へ」ボタン
     * POST /mcm1006u/step2/back
     * チェック状態を作業中の内容に保存してstep1に戻る。
     */
    @PostMapping("/step2/back")
    public String step2Back(@ModelAttribute Mcm1006uForm submittedForm,
                            @RequestParam(required = false) String fid,
                            HttpSession session) {
        Flow flow = getFlow(session, fid);
        if (flow == null || flow.form == null) return "redirect:/mcm1006u/step1";
        if (!canUpdate()) return "redirect:/mcm1006u/step2?fid=" + fid;
        mergeStep2CheckState(flow.form, submittedForm);
        touch(session);
        return "redirect:/mcm1006u/step1/back?fid=" + fid;
    }

    // =========================================================================
    // 2画面目: 「摘要へ」ボタン
    // 【変換元】Mcm1006u2Screen.vb tekiyoButton_Click()
    // =========================================================================

    /**
     * 「摘要へ」ボタン
     * POST /mcm1006u/step2/complete
     * 月割り計算・数量補正を行い、MCM1005Uへリダイレクト。
     */
    @PostMapping("/step2/complete")
    public String step2Complete(@ModelAttribute Mcm1006uForm submittedForm,
                                @RequestParam(required = false) String fid,
                                RedirectAttributes ra,
                                HttpSession session) {

        Flow flow = getFlow(session, fid);
        if (flow == null || flow.form == null) {
            ra.addFlashAttribute("errorMsg", MSG_EXPIRED);
            return "redirect:/mcm1006u/step1";
        }
        // 【移植】元VB: tekiyoButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate()) {
            ra.addFlashAttribute("errorMsg", "権限がないため実行できません。");
            return "redirect:/mcm1006u/step2?fid=" + fid;
        }

        Mcm1006uForm form = flow.form;
        mergeStep2CheckState(form, submittedForm);
        // MCM1005U の「戻る」で本画面を再表示するため、摘要処理（単価の月割り等）前の状態を控える
        Mcm1006uForm beforeComplete = com.daifuku.mcm.common.CustomerScreenSupport.copy(form);

        String errorMsg = service.processComplete(form);
        if (errorMsg != null) {
            ra.addFlashAttribute("errorMsg", errorMsg);
            // 【VB準拠 通番1491】旧は画面をそのまま残す。画面側が一覧の見え方とフォーカス（摘要）を戻す
            ra.addFlashAttribute("step2Error", true);
            touch(session);
            return "redirect:/mcm1006u/step2?fid=" + fid;
        }

        // 結果をセッションに格納してMCM1005Uへ返す（複数タブ競合防止のため新規契約時もタブ別キーを使用）
        String parentTabId = form.getParentTabId();
        String resultTabId = (parentTabId != null && !parentTabId.isBlank())
                ? parentTabId
                : java.util.UUID.randomUUID().toString();
        session.setAttribute("MCM1006U_RESULT_" + resultTabId, form);
        // 新規契約を摘要した後も、1005の閉じるで元の検索画面へ戻る。
        String caller = flow.returnUrl;
        boolean fromList = form.getTkKeiyakuId() == null && caller != null && CALLER_URLS.contains(caller);
        if (fromList) session.setAttribute("MCM1005U_RETURN_" + resultTabId, caller);
        // 【VB準拠】新規契約は ForwardScreen(MCM1005U) のため遷移履歴は 呼出元→MCM1006U1→MCM1006U2→MCM1005U となり、
        //   MCM1005U の「戻る」は MCM1006U2 を入力状態のまま再表示する（CPBaseForm.ReturnToPreviousScreen）。
        //   別ウィンドウ（CloseAndSendDataToBaseForm）の場合は呼出元フォームの履歴のままなので対象外。
        if (fromList && !form.isChildWindow()) {
            flow.form = null;
            flow.resumeForm = beforeComplete;
            flow.returnId = null;
            touch(session);
            session.setAttribute("MCM1005U_BACK_" + resultTabId, "/mcm1006u/step2/resume?fid=" + fid);
        } else {
            // 摘要時は選定した期間タブへMCM1005U側で移動するため、閉じる用の戻り先は破棄する
            removeFlow(session, fid);
        }

        // MCM1005Uに戻る（tkKeiyakuIdをパラメータで渡す）
        String mcm1005uUrl = form.getTkKeiyakuId() != null
                ? "/mcm1005u?tkKeiyakuId=" + form.getTkKeiyakuId() + "&mcm1006uCompleted=true"
                : "/mcm1005u?mcm1006uCompleted=true";
        mcm1005uUrl += "&tabId=" + enc(resultTabId);
        if (form.isChildWindow()) {
            // 【VB準拠】MyBase.CloseAndSendDataToBaseForm(mcm1005uDelivery)：
            //   別ウィンドウ（本タブ）を閉じ、呼出元の MCM1005U に選定結果を渡して期間タブを追加させる。
            ra.addFlashAttribute("mcm1005uUrl", mcm1005uUrl);
            return "redirect:/mcm1006u/child-complete";
        }
        return "redirect:" + mcm1005uUrl;
    }

    /**
     * MCM1005U（新規契約）の「戻る」で、摘要前の2画面目を再表示する。
     * 【変換元】CPBaseForm.ReturnToPreviousScreen → DisplayScreen(MCM1006U2, isRedraw=True)
     */
    @GetMapping("/step2/resume")
    public String step2Resume(@RequestParam(required = false) String fid, RedirectAttributes ra, HttpSession session) {
        Flow flow = getFlow(session, fid);
        if (flow == null || flow.resumeForm == null) {
            String url = flow != null ? flow.returnUrl : null;
            if (flow != null) removeFlow(session, fid);
            return "redirect:" + (url != null ? url : "/menu");
        }
        flow.form = flow.resumeForm;
        flow.resumeForm = null;
        touch(session);
        // 【VB準拠 通番1491】旧は隠していた2画面目を作り直さずに出す（一覧の見え方が残る）
        ra.addFlashAttribute("step2Resume", true);
        return "redirect:/mcm1006u/step2?fid=" + fid;
    }

    /**
     * 別ウィンドウで開いた MCM1006U の「摘要」完了画面。
     * 呼出元タブ（MCM1005U）へ結果反映URLを渡して自タブを閉じる。
     * 呼出元タブが無い（閉じられた等）場合は、本タブで MCM1005U を表示する。
     */
    @GetMapping("/child-complete")
    public String childComplete(Model model) {
        Object url = model.getAttribute("mcm1005uUrl");
        if (!(url instanceof String target) || !target.startsWith("/mcm1005u?")) return "redirect:/menu";
        return "mcm1006u/child-complete";
    }

    // =========================================================================
    // 見出し帯の「戻る」「閉じる」（1画面目・2画面目共通）
    // =========================================================================

    /**
     * MCM1006U1ヘッダー左の「戻る」ボタン（VB CPBaseForm.BackButton 準拠：呼出元画面へ戻る）
     * GET /mcm1006u/back?fid
     * 選定途中の状態を破棄し、結果（MCM1006U_RESULT）は設定せずに呼出元へ戻る。
     * 【VB準拠 通番1476】戻り先はこの作業が持つ呼出元（別のタブの作業の影響を受けない）。
     *   戻り先のない作業（1画面目を読み直したとき）は、画面側がブラウザの履歴の前の画面へ戻す（このURLを呼ばない）。
     */
    @GetMapping("/back")
    public String back(@RequestParam(required = false) String fid, HttpSession session) {
        Flow flow = getFlow(session, fid);
        removeFlow(session, fid);
        Mcm1006uForm form = flow != null ? flow.form : null;
        Object returnId = flow != null ? flow.returnId : null;
        String returnUrl = flow != null ? flow.returnUrl : null;
        if (form != null && form.getTkKeiyakuId() != null) {
            // 【VB準拠】「変更」を押した期間タブ（selectedKikanIndex）へ戻す。
            //   同一契約の戻り先が保持されている場合のみ使用し、別契約の古い値は使わない。
            if (returnId instanceof BigDecimal id && id.compareTo(form.getTkKeiyakuId()) == 0
                    && returnUrl != null && returnUrl.startsWith("/mcm1005u?")) {
                return "redirect:" + returnUrl;
            }
            // returnToは付けない（付けるとMCM1005U側で編集中の下書きが破棄されるため）
            String backTarget = "/mcm1005u?tkKeiyakuId=" + form.getTkKeiyakuId();
            if (form.getParentTabId() != null && !form.getParentTabId().isBlank()) {
                backTarget += "&tabId=" + enc(form.getParentTabId());
            }
            return "redirect:" + backTarget;
        }
        if (returnUrl != null && CALLER_URLS.contains(returnUrl)) {
            return "redirect:" + returnUrl;
        }
        // 作業の状態がない（セッションの期限切れなど）。画面からは呼ばれない。
        return "redirect:/menu";
    }

    /**
     * ヘッダー右の「閉じる」ボタン（MCM1006U1/U2共通）
     * GET /mcm1006u/close?fid
     * 選定途中の状態を破棄してメニューへ戻る。別のタブで開いた画面では、
     * 画面側がこのURLを呼んで状態を破棄した後にタブを閉じる。
     */
    @GetMapping("/close")
    public String close(@RequestParam(required = false) String fid, HttpSession session) {
        removeFlow(session, fid);
        return "redirect:/menu";
    }

    // =========================================================================
    // ユーティリティ
    // =========================================================================

    /**
     * submitされたフォームの見積チェック状態を作業中の内容に反映する。
     * フォームの mitsumoriRows はインデックス順で対応する（同じ作業の画面から送られる）。
     */
    private void mergeMitsumoriCheckState(Mcm1006uForm sessionForm, Mcm1006uForm submitted) {
        if (submitted.getMitsumoriRows() == null) return;
        List<Mcm1006uForm.MitsumoriRowForm> sessionRows = sessionForm.getMitsumoriRows();
        List<Mcm1006uForm.MitsumoriRowForm> subRows     = submitted.getMitsumoriRows();
        for (int i = 0; i < sessionRows.size() && i < subRows.size(); i++) {
            sessionRows.get(i).setCheckFlg(subRows.get(i).getCheckFlg());
        }
    }

    /**
     * submitされたフォームの2画面目チェック状態を作業中の内容に反映する。
     */
    private void mergeStep2CheckState(Mcm1006uForm sessionForm, Mcm1006uForm submitted) {
        mergeCheckList(sessionForm.getKoseiRows(), submitted.getKoseiRows(),
                (s, sub) -> s.setCheckFlg(allowedCheck(s.getTmIraiNo(), sub.getCheckFlg())));
        mergeCheckList(sessionForm.getMeisaiRows(), submitted.getMeisaiRows(),
                (s, sub) -> s.setCheckFlg(allowedCheck(s.getTmIraiNo(), sub.getCheckFlg())));
        mergeCheckList(sessionForm.getKotaiRows(), submitted.getKotaiRows(),
                (s, sub) -> s.setCheckFlg(allowedCheck(s.getTmIraiNo(), sub.getCheckFlg())));
        // hidden単価フラグは信用せず、見積対象の選定済み明細から導出する。
        for (var detail : sessionForm.getMeisaiRows()) {
            boolean parentOn = sessionForm.getKoseiRows().stream().anyMatch(r -> r.getCheckFlg() == 1
                    && sameId(r.getKikikoseiId(), detail.getKikikoseiId()));
            if (!parentOn) detail.setCheckFlg(0);
        }
        for (var item : sessionForm.getKotaiRows()) {
            boolean parentOn = sessionForm.getMeisaiRows().stream().anyMatch(r -> r.getCheckFlg() == 1
                    && sameId(r.getKikikoseiId(), item.getKikikoseiId())
                    && sameId(r.getKikimeisaiId(), item.getKikimeisaiId()));
            if (!parentOn) item.setCheckFlg(0);
        }
        for (var price : sessionForm.getTankaRows()) {
            boolean selected = price.getTmTankaId() != null && price.getTmKikanId() != null
                    && sessionForm.getMeisaiRows().stream().anyMatch(r -> r.getCheckFlg() == 1
                    && sameId(r.getKikikoseiId(), price.getKikikoseiId())
                    && sameId(r.getKikimeisaiId(), price.getKikimeisaiId()));
            price.setCheckFlg(selected ? 1 : 0);
        }
    }

    private static int allowedCheck(String requestNo, int flag) {
        return requestNo != null && !requestNo.isBlank() && flag == 1 ? 1 : 0;
    }

    private static boolean sameId(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    @FunctionalInterface
    private interface RowMerger<T> {
        void merge(T sessionRow, T submittedRow);
    }

    private <T> void mergeCheckList(List<T> sessionRows, List<T> subRows, RowMerger<T> merger) {
        if (subRows == null || sessionRows == null) return;
        for (int i = 0; i < sessionRows.size() && i < subRows.size(); i++) {
            merger.merge(sessionRows.get(i), subRows.get(i));
        }
    }

    private List<BigDecimal> parseIds(String idsStr) {
        List<BigDecimal> list = new ArrayList<>();
        if (idsStr == null || idsStr.isBlank()) return list;
        for (String s : idsStr.split(",")) {
            try { list.add(new BigDecimal(s.trim())); } catch (Exception ignore) {}
        }
        return list;
    }

    @Override
    protected String getScreenTitle() { return Mcm1006uConstants.SCREEN_NAME; }

    @Override
    protected String getFunctionId() { return Mcm1006uConstants.SCREEN_ID; }
}
