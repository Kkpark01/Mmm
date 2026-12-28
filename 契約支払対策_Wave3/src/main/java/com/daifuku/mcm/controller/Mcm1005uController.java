/**
 * 【変換元】Mcm1005uScreen.vb / Mcm1005uTabControl.vb
 * 【説明】取引先契約内容（MCM1005U）コントローラ
 *
 * 元イベント対応:
 *   Mcm1005uScreen_Load             → index (GET)
 *   UpdateButton_Click               → save (POST)
 *   SinseiButton_Click               → sinsei (POST)
 *   FileUpButton_Click / FileDelButton_Click → tenpuUpload / tenpuDelete (POST)
 *   KikanTabControl SelectedIndexChanged → loadKikan (GET, AJAX)
 */
package com.daifuku.mcm.controller;

import java.io.Serializable;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.entity.McmTkKeiyakuEntity;
import com.daifuku.mcm.entity.McmTkKikanEntity;
import com.daifuku.mcm.entity.McmTkSiharaiEntity;
import com.daifuku.mcm.entity.McmTkTenkenEntity;
import com.daifuku.mcm.entity.McmTkTenpuEntity;
import com.daifuku.mcm.exception.InputCheckException;
import com.daifuku.mcm.form.Mcm1006uForm;
import com.daifuku.mcm.service.Mcm1005uService;

@Controller
@RequestMapping("/mcm1005u")
public class Mcm1005uController extends BaseController {
    private Mcm1005uService.SelectionDraft draft(HttpSession session, String tabId, BigDecimal id) {
        var state = service.getTabState(session, tabId, false);
        Mcm1005uService.SelectionDraft d = state == null ? null : state.draft;
        if (d == null || !d.user().equals(getLoginUserId())) return null;
        BigDecimal draftId = d.selection().getTkKeiyakuId();
        if (id == null || id.signum() == 0) {
            return draftId == null ? d : null;
        }
        return draftId != null && draftId.compareTo(id) == 0 ? d : null;
    }

    @PostMapping("/releaseLock")
    public String releaseLock(@RequestParam BigDecimal tkKeiyakuId,
                              @RequestParam(value = "tabId", required = false) String tabId,
                              @RequestParam(value = "torihikisakiNk", required = false) String torihikisakiNk,
                              @RequestParam(value = "nonyusakiNk", required = false) String nonyusakiNk,
                              @RequestParam(value = "selectedKikanIndex", defaultValue = "0") int selectedKikanIndex,
                              HttpSession session, HttpServletRequest request, RedirectAttributes ra) {
        service.bindTabId(request, tabId);
        if (!canUpdate()) throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
        var state = service.getTabState(session, tabId, false);
        if (state != null) {
            state.draft = null;
            state.selectionChanged = null;
            if ((torihikisakiNk == null || torihikisakiNk.isEmpty()) && state.torihikisakiNk != null) torihikisakiNk = state.torihikisakiNk;
            if ((nonyusakiNk == null || nonyusakiNk.isEmpty()) && state.nonyusakiNk != null) nonyusakiNk = state.nonyusakiNk;
        }
        service.releaseLock(tkKeiyakuId, getLoginUserId(), session, tabId);
        ra.addFlashAttribute("message", "管理者用ロックを解除しました。最新の登録内容を表示します。");
        return backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
    }

    @GetMapping("/close")
    public String close(@RequestParam BigDecimal tkKeiyakuId,
                        @RequestParam(value = "tabId", required = false) String tabId,
                        @RequestParam(defaultValue = "false") boolean back,
                        HttpSession session, HttpServletRequest request,
                        RedirectAttributes ra) {
        service.bindTabId(request, tabId);
        var state = service.getTabState(session, tabId, false);
        String target = state != null ? state.returnUrl : null;
        String previous = state != null ? state.backUrl : null;
        service.removeTabState(session, tabId);
        // 【VB準拠】新規契約（MCM1006U2 から ForwardScreen）の「戻る」は直前の MCM1006U2 へ戻る（CPBaseForm.ReturnToPreviousScreen）。
        if (back && previous != null) return "redirect:" + previous;
        // 【通番1614・VB版準拠】MCM2001U への「戻る」（CPBaseForm.ReturnToPreviousScreen）は、離れた時の画面を出させる印を付ける。
        //   「閉じる」（VB版は CloseButton_Click でフォームごと閉じる）は印を付けず、MCM2001U は新しく開いた画面になる。
        if (back && "/mcm2001u".equals(target))
            ra.addFlashAttribute(com.daifuku.mcm.constants.Mcm2001uConstants.FLASH_RETURNED, Boolean.TRUE);
        return "redirect:" + (target == null ? "/menu" : target);
    }
    @GetMapping("/report")
    public org.springframework.http.ResponseEntity<?> contractReport(@RequestParam BigDecimal tkKeiyakuId,
            @RequestParam BigDecimal tkKikanId, HttpSession session) {
        try {
            if (!hasUpdateAuthority()) throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
            var user = getLoginUserInfo(session);
            byte[] bytes = service.contractReport(tkKeiyakuId, tkKikanId, getLoginUserId(), user == null ? "" : user.getUserLastName());
            return org.springframework.http.ResponseEntity.ok()
                    .header("Cache-Control", "no-store")
                    .header("Content-Disposition", org.springframework.http.ContentDisposition.attachment().filename("契約手続依頼書.xls", java.nio.charset.StandardCharsets.UTF_8).build().toString())
                    .contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.ms-excel")).body(bytes);
        } catch (com.daifuku.mcm.exception.McmBusinessException | com.daifuku.mcm.exception.InputCheckException ex) {
            return org.springframework.http.ResponseEntity.badRequest().body(java.util.Map.of("message", ex.getMessage()));
        } catch (Exception ex) {
            logger.error("MCM1003P 帳票出力失敗", ex);
            return org.springframework.http.ResponseEntity.internalServerError().body(java.util.Map.of("message", "契約手続依頼書を出力できませんでした。管理者に確認してください。"));
        }
    }

    @Autowired
    private Mcm1005uService service;

    @Autowired
    private com.daifuku.mcm.service.Mcm1005uAttachmentService attachments;

    @GetMapping("/attachment/download")
    public org.springframework.http.ResponseEntity<?> downloadAttachment(
            @RequestParam BigDecimal tkKeiyakuId, @RequestParam BigDecimal tkTenpuId) throws java.io.IOException {
        if (!hasInspectionAuthority()) throw new com.daifuku.mcm.exception.AuthorityException("権限がないため実行できません。");
        java.nio.file.Path file;
        McmTkTenpuEntity row;
        try {
            row = attachments.find(tkKeiyakuId, tkTenpuId, getLoginUserId());
            file = attachments.file(row);
        } catch (com.daifuku.mcm.exception.McmBusinessException | InputCheckException ex) {
            // 【VB準拠 通番1425】旧はファイルがなければ MSG_0109E を出し、画面はそのまま（入力した値も残る）。
            //   画面を開き直さないよう、誤りは JSON で返し、画面（openAttachment）が知らせる。
            //   InputCheckException の getMessage() は件数の文（「入力チェックエラー: 1 件」）のため、文言は getErrors() から取る。
            String message = ex instanceof InputCheckException ice && !ice.getErrors().isEmpty()
                    ? String.join("\n", ice.getErrors()) : ex.getMessage();
            return org.springframework.http.ResponseEntity.badRequest()
                    .header("Cache-Control", "no-store").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(java.util.Map.of("message", message));
        }
        return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.attachment().filename(row.getTenpufileNk(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .contentLength(java.nio.file.Files.size(file)).body(new org.springframework.core.io.FileSystemResource(file));
    }

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("uuuu/MM/dd").withResolverStyle(java.time.format.ResolverStyle.STRICT);

    /** 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId 等を設定する（共通仕様1.1章）。全リクエストの画面表示で実行される。 */
    @ModelAttribute
    public void commonAttributes(Model model, HttpSession session, HttpServletRequest request) {
        service.bindTabId(request, request.getParameter("tabId"));
        setCommonAttributes(model, session);
    }

    /** Preserve raw inputs even if Spring cannot bind a numeric/date parameter. */
    @ModelAttribute
    public void prepareRecovery(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) return;
        String rawId = request.getParameter("tkKeiyakuId");
        if (rawId == null || !rawId.matches("[0-9]+")) return;
        int index = 0;
        try { index = Math.max(0, Integer.parseInt(request.getParameter("selectedKikanIndex"))); }
        catch (NumberFormatException ignored) { }
        String tabId = request.getParameter("tabId");
        request.setAttribute("mcmRecoveryUrl", backUrl(new BigDecimal(rawId), request.getParameter("torihikisakiNk"),
                request.getParameter("nonyusakiNk"), index, tabId).substring(9));
        request.setAttribute("mcmSubmittedValues", request.getParameterMap());
    }

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() 相当。
     *   「取引先契約関連」権限が「作成」でなければ登録・申請・破棄・機器選定起動を許可しない。
     */
    private boolean canUpdate() {
        return hasUpdateAuthority() && service.canUpdate(getLoginUserId());
    }

    // ===================================================================
    // 初期表示
    // 元VB: Mcm1005uScreen_Load
    //   遷移元からDeliveryで tkKeiyakuId / torihikisakiNk / nonyusakiNk を受取
    // ===================================================================

    private static final String SESSION_MCM1005U_DELIVERIES = "MCM1005U_DELIVERIES";
    private static final int MAX_MCM1005U_DELIVERIES = 20;
    private static final SecureRandom DELIVERY_RANDOM = new SecureRandom();

    /** 遷移元画面（MCM1009U/1010U/1011U 等）からの1回消費ハンドオフ情報 */
    public record ForwardDelivery(BigDecimal tkKeiyakuId, Integer seniMotoKbn, String returnTo,
                                  String torihikisakiNk, String nonyusakiNk) implements Serializable {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ForwardDelivery> deliveryMap(HttpSession session, boolean create) {
        Object raw = session.getAttribute(SESSION_MCM1005U_DELIVERIES);
        if (raw instanceof Map<?, ?> m) {
            return (Map<String, ForwardDelivery>) m;
        }
        if (!create) return null;
        Map<String, ForwardDelivery> map = new LinkedHashMap<>();
        session.setAttribute(SESSION_MCM1005U_DELIVERIES, map);
        return map;
    }

    /** 複数タブ間で競合しないハンドオフトークン（dk）を登録して返す。 */
    public static String registerDelivery(HttpSession session, BigDecimal tkKeiyakuId,
                                          Integer seniMotoKbn, String returnTo,
                                          String torihikisakiNk, String nonyusakiNk) {
        byte[] bytes = new byte[8];
        DELIVERY_RANDOM.nextBytes(bytes);
        String dk = HexFormat.of().formatHex(bytes);
        ForwardDelivery delivery = new ForwardDelivery(tkKeiyakuId, seniMotoKbn, returnTo, torihikisakiNk, nonyusakiNk);
        synchronized (session) {
            Map<String, ForwardDelivery> map = deliveryMap(session, true);
            while (map.size() >= MAX_MCM1005U_DELIVERIES) {
                Iterator<String> it = map.keySet().iterator();
                if (!it.hasNext()) break;
                it.next();
                it.remove();
            }
            map.put(dk, delivery);
            session.setAttribute(SESSION_MCM1005U_DELIVERIES, map);
        }
        return dk;
    }

    /** ハンドオフトークン（dk）を1回だけ消費して取得する。 */
    static ForwardDelivery takeDelivery(HttpSession session, String dk) {
        if (dk == null || !dk.matches("[0-9a-f]{16}")) {
            return null;
        }
        synchronized (session) {
            Map<String, ForwardDelivery> map = deliveryMap(session, false);
            if (map == null) return null;
            ForwardDelivery removed = map.remove(dk);
            if (removed != null) {
                session.setAttribute(SESSION_MCM1005U_DELIVERIES, map);
            }
            return removed;
        }
    }

    @GetMapping
    public String index(@RequestParam(value = "tkKeiyakuId", required = false) BigDecimal tkKeiyakuId,
                        @RequestParam(value = "torihikisakiNk", required = false) String torihikisakiNk,
                        @RequestParam(value = "nonyusakiNk", required = false) String nonyusakiNk,
                        @RequestParam(value = "selectedKikanIndex", defaultValue = "-1") int selectedKikanIndex,
                        @RequestParam(value = "mcm1006uCompleted", defaultValue = "false") boolean mcm1006uCompleted,
                        @RequestParam(value = "tabId", required = false) String tabId,
                        @RequestParam(value = "dk", required = false) String dk,
                        @RequestParam(required = false) String returnTo, Model model, HttpSession session,
                        HttpServletRequest request) {

        if (tabId == null || tabId.isBlank()) {
            tabId = java.util.UUID.randomUUID().toString();
        }
        service.bindTabId(request, tabId);
        var tabState = service.getTabState(session, tabId, true);

        if (dk != null) {
            ForwardDelivery delivery = takeDelivery(session, dk);
            if (delivery != null && tkKeiyakuId == null && delivery.tkKeiyakuId() != null) {
                tkKeiyakuId = delivery.tkKeiyakuId();
                returnTo = delivery.returnTo() != null ? delivery.returnTo() : "/mcm1009u";
                if (torihikisakiNk == null && delivery.torihikisakiNk() != null) torihikisakiNk = delivery.torihikisakiNk();
                if (nonyusakiNk == null && delivery.nonyusakiNk() != null) nonyusakiNk = delivery.nonyusakiNk();
                int mode = delivery.seniMotoKbn() != null ? delivery.seniMotoKbn() : 4;
                service.setEntryMode(session, tabId, tkKeiyakuId, getLoginUserId(), mode);
            }
        } else if (tkKeiyakuId == null) {
            synchronized (session) {
                if (session.getAttribute("mcm1005u.keiyakuId") != null) {
                    tkKeiyakuId = new BigDecimal(session.getAttribute("mcm1005u.keiyakuId").toString());
                    returnTo = session.getAttribute("mcm1005u.returnTo") instanceof String target ? target : "/mcm1009u";
                    if (torihikisakiNk == null && session.getAttribute("mcm1005u.torihikisakiNk") instanceof String s) torihikisakiNk = s;
                    if (nonyusakiNk == null && session.getAttribute("mcm1005u.nonyusakiNk") instanceof String s) nonyusakiNk = s;
                    Object mode = session.getAttribute("mcm1005u.seniMotoKbn");
                    service.setEntryMode(session, tabId, tkKeiyakuId, getLoginUserId(), mode instanceof Number n ? n.intValue() : "SHONIN".equals(mode) ? 5 : "TENPO".equals(mode) ? 6 : 4);
                    for (String name : java.util.Collections.list(session.getAttributeNames()))
                        if (name.startsWith("mcm1005u.")) session.removeAttribute(name);
                }
            }
        }
        if (tkKeiyakuId == null && !mcm1006uCompleted
                && tabState.activeContractId != null && tabState.activeContractId.signum() > 0) {
            tkKeiyakuId = tabState.activeContractId;
        }
        if (returnTo != null && !mcm1006uCompleted) {
            tabState.draft = null;
            tabState.selectionChanged = null;
            if (torihikisakiNk == null) tabState.torihikisakiNk = null;
            if (nonyusakiNk == null) tabState.nonyusakiNk = null;
        }
        if (session.getAttribute("MCM1005U_TENPO_ID") instanceof BigDecimal id && tkKeiyakuId != null && id.compareTo(tkKeiyakuId) == 0) {
            service.setEntryMode(session, tabId, tkKeiyakuId, getLoginUserId(), 6);
            tabState.draft = null;
            tabState.selectionChanged = null;
            session.removeAttribute("MCM1005U_TENPO_ID"); returnTo = "/mcm2001u";
        } else if ("/mcm1003u".equals(returnTo) || "/mcm3007u".equals(returnTo)) {
            service.setEntryMode(session, tabId, tkKeiyakuId, getLoginUserId(), 4);
        }
        if (mcm1006uCompleted) {
            String tabResultKey = "MCM1006U_RESULT_" + tabId;
            Object value = session.getAttribute(tabResultKey);
            if (value != null) session.removeAttribute(tabResultKey);
            else {
                value = session.getAttribute("MCM1006U_RESULT");
                session.removeAttribute("MCM1006U_RESULT");
            }
            if (value instanceof Mcm1006uForm result && canUpdate()
                    && ((tkKeiyakuId == null && result.getTkKeiyakuId() == null)
                        || (tkKeiyakuId != null && result.getTkKeiyakuId() != null && tkKeiyakuId.compareTo(result.getTkKeiyakuId()) == 0))) {
                // 反映に失敗した場合、例外ハンドラは Referer（再変更時はこの画面と同じURL）へリダイレクトする。
                //   選定結果を先に外しておかないと同じ反映を繰り返してリダイレクトが無限に続くため、先に削除する。
                var pending = service.previewSelection(result, getLoginUserId(), draft(session, tabId, tkKeiyakuId));
                tabState.draft = pending;
                // 【VB準拠】変更ステータス（閉じる／戻るの FWM_0016 確認対象）にするかを選定結果の戻り方で決める。
                //   別フォーム（CloseAndSendDataToBaseForm）から戻った場合：Mcm1005uScreen_CalledFromForwardScreen が SetChangedStatus。
                //   新規契約の ForwardScreen(MCM1005U) の場合：CPBaseForm.DisplayScreen が InitChangeStatus するため変更なし。
                tabState.selectionChanged = result.isChildWindow();
                // 【VB準拠】Mcm1005uScreen_CalledFromForwardScreen は選定結果をタブへ反映するのみでメッセージを表示しない。
            }
        }
        var pending = tkKeiyakuId == null && !mcm1006uCompleted ? null : draft(session, tabId, tkKeiyakuId);
        model.addAttribute("selectionChanged", pending != null
                && !Boolean.FALSE.equals(tabState.selectionChanged));
        if (tkKeiyakuId == null && pending != null) tkKeiyakuId = BigDecimal.ZERO;
        BigDecimal activeContract = tabState.activeContractId;
        if (returnTo != null || tkKeiyakuId == null || (activeContract != null && activeContract.compareTo(tkKeiyakuId) != 0))
            service.clearUnlock(session, tabId);
        tabState.activeContractId = tkKeiyakuId;
        String tabReturnKey = "MCM1005U_RETURN_" + tabId;
        Object tabReturn = session.getAttribute(tabReturnKey);
        if (tabReturn instanceof String tr) {
            session.removeAttribute(tabReturnKey);
            if (tabState.returnUrl == null) tabState.returnUrl = tr;
        } else {
            String legacyReturnKey = "MCM1005U_RETURN_" + tkKeiyakuId;
            Object legacyReturn = session.getAttribute(legacyReturnKey);
            if (legacyReturn instanceof String lr) {
                session.removeAttribute(legacyReturnKey);
                if (tabState.returnUrl == null) tabState.returnUrl = lr;
            }
        }
        String tabBackKey = "MCM1005U_BACK_" + tabId;
        Object tabBack = session.getAttribute(tabBackKey);
        if (tabBack instanceof String tb) {
            session.removeAttribute(tabBackKey);
            tabState.backUrl = tb;
        } else {
            String legacyBackKey = "MCM1005U_BACK_" + tkKeiyakuId;
            Object legacyBack = session.getAttribute(legacyBackKey);
            if (legacyBack instanceof String lb) {
                session.removeAttribute(legacyBackKey);
                tabState.backUrl = lb;
            }
        }
        if (java.util.Set.of("/mcm1003u", "/mcm1009u", "/mcm1009u/re-search", "/mcm3007u", "/mcm2001u", "/mcm1010u", "/mcm1010u/re-search", "/mcm1011u").contains(returnTo == null ? "" : returnTo))
            tabState.returnUrl = returnTo;
        String returnUrl = tabState.returnUrl == null ? "/menu" : tabState.returnUrl;
        model.addAttribute("returnUrl", returnUrl);
        model.addAttribute("tabId", tabId);
        // 【VB準拠】MCM1011Uの契約NOリンクはAddFormDisplay（別フォーム起動・遷移履歴なし）で開くため戻るボタンは表示しない。
        //   メニュー直接起動時も戻り先がないため非表示。
        model.addAttribute("showBackButton", !"/menu".equals(returnUrl) && !"/mcm1011u".equals(returnUrl));
        McmTkKeiyakuEntity keiyaku;
        List<McmTkKikanEntity> kikanList;

        if (tkKeiyakuId != null && tkKeiyakuId.signum() > 0) {
            // 更新モード: SearchUpdate()
            keiyaku = service.loadKeiyaku(tkKeiyakuId);
            if (keiyaku == null) throw new InputCheckException("対象の契約が見つかりません。検索画面から開き直してください。");
            kikanList = service.loadKikanList(tkKeiyakuId);
        } else {
            // 新規モード: SearchInsert()
            if (pending == null) throw new InputCheckException("検索画面から契約対象の機器を選定してください。");
            keiyaku = buildNewKeiyaku();
            keiyaku.setKeiyakuDt(pending.periods().get(0).getKaisiDt());
            keiyaku.setShokaiKeiyakuDt(pending.periods().get(0).getKaisiDt());
            var user = getLoginUserInfo(session);
            if (user != null) { keiyaku.setIraitantosya(user.getUserName()); keiyaku.setIraijigyosyoNk(user.getJigyosyoName()); }
            kikanList = pending.periods();
            tkKeiyakuId = keiyaku.getTkKeiyakuId();
        }

        if (pending != null) {
            kikanList = pending.periods();
            if (mcm1006uCompleted) for (int i=0; i<kikanList.size(); i++)
                if (kikanList.get(i).getTkKikanId().compareTo(pending.periodId()) == 0) selectedKikanIndex = i;
        }
        model.addAttribute("draftToken", pending == null ? "" : pending.token());
        model.addAttribute("selectionPending", pending != null);

        // 選択中の期間タブに紐づくサブタブデータ
        McmTkKikanEntity selectedKikan = null;
        List<McmTkTenkenEntity> tenkenList = Collections.emptyList();
        McmTkSiharaiEntity siharai = null;
        List<McmTkTenpuEntity> tenpuList = Collections.emptyList();

        if (selectedKikanIndex < 0) selectedKikanIndex = service.initialPeriodIndex(kikanList);
        selectedKikanIndex = Math.max(0, Math.min(selectedKikanIndex, kikanList.size() - 1));
        List<Map<String, Object>> periodData = new ArrayList<>();
        if (pending != null) for (var data : pending.data()) periodData.add(new java.util.HashMap<>(data));
        else for (McmTkKikanEntity period : kikanList) {
            Map<String, Object> data = new java.util.HashMap<>();
            data.put("tenken", service.loadTenkenList(period.getTkKikanId()));
            data.put("siharai", service.loadSiharai(period.getTkKikanId()));
            data.put("tenpu", service.loadTenpuList(period.getTkKikanId()));
            data.put("kiki", service.loadKikiList(period.getTkKikanId()));
            periodData.add(data);
        }
        if (!kikanList.isEmpty()) {
            selectedKikan = kikanList.get(selectedKikanIndex);
            tenkenList = (List<McmTkTenkenEntity>) periodData.get(selectedKikanIndex).get("tenken");
            siharai = (McmTkSiharaiEntity) periodData.get(selectedKikanIndex).get("siharai");
            tenpuList = (List<McmTkTenpuEntity>) periodData.get(selectedKikanIndex).get("tenpu");
        }
        Map<String, String> timeLabels = periodData.stream().anyMatch(data -> !((List<?>) data.get("kiki")).isEmpty())
                ? service.maintenanceTimeLabels() : Collections.emptyMap();
        for (int i=0; i<kikanList.size(); i++) {
            periodData.get(i).put("kiki", service.equipmentDisplay(
                    (List<Map<String, Object>>) periodData.get(i).get("kiki"), timeLabels));
            boolean dropUnapplied = pending != null
                    && pending.periodId() != null && pending.periodId().signum() < 0
                    && pending.selection().getTkKikanId() != null
                    && kikanList.get(i).getTkKikanId().compareTo(pending.selection().getTkKikanId()) == 0;
            periodData.get(i).put("tabLabel", service.periodLabel(
                    kikanList.get(i), (List<McmTkTenpuEntity>) periodData.get(i).get("tenpu"), dropUnapplied));
            periodData.get(i).put("changeStart", kikanList.get(i).getSyuryoDt() == null || kikanList.get(i).getSyuryoDt().getYear() >= 9999 ? "" : DATE_FMT.format(kikanList.get(i).getSyuryoDt().plusDays(1)));
            periodData.get(i).put("companies", service.maintenanceCompanies(kikanList.get(i).getTkKikanId(), pending));
            periodData.get(i).put("canEditCosts", canUpdate() && service.canEditPeriodCosts(keiyaku, kikanList.get(i)));
            periodData.get(i).put("canChangePeriod", canUpdate() && service.canChangePeriod(keiyaku, kikanList.get(i), kikanList));
            periodData.get(i).put("canEditPeriod", canUpdate() && service.canEditPeriodDetails(keiyaku, kikanList.get(i), kikanList));
        }
        List<McmTkTenkenEntity> auditRows = new ArrayList<>();
        for (var data : periodData) auditRows.addAll((List<McmTkTenkenEntity>) data.get("tenken"));
        model.addAttribute("audit", service.auditDisplay(keiyaku, auditRows));
        model.addAttribute("periodAudit", service.periodAuditDisplay(kikanList));
        model.addAttribute("periodData", periodData);
        if (torihikisakiNk != null && !torihikisakiNk.isEmpty()) tabState.torihikisakiNk = torihikisakiNk;
        else if (tabState.torihikisakiNk != null) torihikisakiNk = tabState.torihikisakiNk;
        if (nonyusakiNk != null && !nonyusakiNk.isEmpty()) tabState.nonyusakiNk = nonyusakiNk;
        else if (tabState.nonyusakiNk != null) nonyusakiNk = tabState.nonyusakiNk;
        if (!kikanList.isEmpty()) {
            if (torihikisakiNk == null || torihikisakiNk.isEmpty()) {
                torihikisakiNk = kikanList.get(0).getTorihikisakiNk();
                tabState.torihikisakiNk = torihikisakiNk;
            }
            if (nonyusakiNk == null || nonyusakiNk.isEmpty()) {
                nonyusakiNk = kikanList.get(0).getNonyusakiNk();
                tabState.nonyusakiNk = nonyusakiNk;
            }
        }
        model.addAttribute("keiyaku", keiyaku);
        model.addAttribute("kikanList", kikanList);
        model.addAttribute("selectedKikanIndex", selectedKikanIndex);
        model.addAttribute("selectedKikan", selectedKikan);
        model.addAttribute("tenkenList", tenkenList);
        model.addAttribute("siharai", siharai);
        model.addAttribute("tenpuList", tenpuList);
        model.addAttribute("torihikisakiNk", torihikisakiNk);
        model.addAttribute("nonyusakiNk", nonyusakiNk);
        model.addAttribute("shoninjotaiOptions", buildShoninjotaiOptions());
        // 【移植】元VB: UpdateButton/SinseiButton/KeiyakuHakoButton等.AuthorityIsThrough=False
        //   「取引先契約関連」権限が参照専用の場合、登録・申請・破棄・変更系ボタンを非活性にする。
        model.addAttribute("canUpdate", canUpdate() && service.canSave(keiyaku));
        model.addAttribute("canEditDetails", canUpdate() && service.canEditWithUnlock(keiyaku));
        // 添付削除は権限で活性化し、承認状態は押下時に案内する。
        model.addAttribute("canDeleteAttachment", canUpdate());
        model.addAttribute("canApply", canUpdate() && service.canEditDetails(keiyaku));
        model.addAttribute("canReleaseLock", canUpdate() && service.canReleaseLock(getLoginUserId()));
        model.addAttribute("lockReleased", service.isUnlocked(tkKeiyakuId));
        model.addAttribute("jotaiLabel", Map.of("0","依頼","1","見積","2","契約","3","破棄","4","解約","9","作成中").getOrDefault(keiyaku.getJotai(), ""));
        model.addAttribute("approvalLabel", Map.of("0","作成中","1","審査中","2","承認中","3","承認済","4","差戻中").getOrDefault(keiyaku.getShoninjotai(), ""));

        return "mcm1005u/index";
    }

    // ===================================================================
    // MCM1006U 起動（変更ボタン）
    // 元VB: Mcm1005uTabControl.vb HenkoButton_Click → RaiseEvent TabHenkoButtonClick
    // ===================================================================

    /** MSG_0119E */
    private static final String MSG_0119E = "出精値引きがある場合は、期間の変更は出来ません。";

    /** 出精値引き≠0 かつ 変更摘要日＝期間の終了日（VB: Mcm1005uTabControl.HenkoButton_Click）。 */
    private static boolean isDiscountChangeBlocked(McmTkKikanEntity period, String kaisiDt) {
        if (period == null || period.getSyuryoDt() == null || period.getSyusseinebikiKin() == null) return false;
        if (period.getSyusseinebikiKin().signum() == 0) return false;
        return LocalDate.parse(kaisiDt, DATE_FMT).equals(period.getSyuryoDt().toLocalDate());
    }

    @PostMapping("/launchMcm1006u")
    public String launchMcm1006u(
            @RequestParam BigDecimal tkKeiyakuId,
            @RequestParam(required = false) BigDecimal tkKikanId,
            @RequestParam(required = false) String tekiyobi,
            @RequestParam(required = false) String torihikisakiNk,
            @RequestParam(required = false) String nonyusakiNk,
            @RequestParam(defaultValue = "0") int selectedKikanIndex,
            @RequestParam(value = "tabId", required = false) String tabId,
            @RequestParam(value = "keiyakuNo", required = false) String keiyakuNo,
            RedirectAttributes ra, HttpSession session, HttpServletRequest request) {

        service.bindTabId(request, tabId);
        String backUrl = backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        LaunchError error = prepareMcm1006u(tkKeiyakuId, tkKikanId, tekiyobi, backUrl, false, false, tabId, torihikisakiNk, keiyakuNo, session);
        if (error != null) {
            ra.addFlashAttribute(error.changeStart() ? "changeStartError" : "error", error.message());
            if (error.changeStart()) ra.addFlashAttribute("changeStartValue", tekiyobi == null ? "" : tekiyobi);
            return backUrl;
        }
        Object dk = request.getAttribute("mcm1006uDk");
        return "redirect:/mcm1006u/step1" + (dk instanceof String s && !s.isBlank() ? "?dk=" + s : "");
    }

    /**
     * 「変更」ボタン（別ウィンドウ起動用）。
     * 【変換元】Mcm1005uScreen.vb TabHenkoButtonClick → MyBase.AddFormDisplay(MCM1006U1, delivery)
     *   VBは MCM1006U を別フォーム（別ウィンドウ）で開き、MCM1005U は表示したまま残る。
     *   Web版は画面側でブラウザの新規タブを開き、本APIで検証・受け渡し準備ができた場合のみ
     *   そのタブを MCM1006U1 へ遷移させる。エラー時は新規タブを閉じ、MCM1005U 上で通知する。
     */
    @PostMapping("/launchMcm1006u/window")
    @ResponseBody
    public Map<String, Object> launchMcm1006uWindow(
            @RequestParam BigDecimal tkKeiyakuId,
            @RequestParam(required = false) BigDecimal tkKikanId,
            @RequestParam(required = false) String tekiyobi,
            @RequestParam(required = false) String torihikisakiNk,
            @RequestParam(required = false) String nonyusakiNk,
            @RequestParam(defaultValue = "0") int selectedKikanIndex,
            @RequestParam(value = "tabId", required = false) String tabId,
            @RequestParam(value = "keiyakuNo", required = false) String keiyakuNo,
            HttpSession session, HttpServletRequest request) {
        service.bindTabId(request, tabId);
        String backUrl = backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        LaunchError error;
        try {
            error = prepareMcm1006u(tkKeiyakuId, tkKikanId, tekiyobi, backUrl, true, false, tabId, torihikisakiNk, keiyakuNo, session);
        } catch (InputCheckException e) {
            String message = e.getErrors() == null || e.getErrors().isEmpty() ? e.getMessage() : e.getErrors().get(0);
            error = new LaunchError(false, java.util.Objects.toString(message, "変更できません。"));
        }
        if (error != null) return Map.of("ok", false, "changeStart", error.changeStart(), "message", error.message());
        Object dk = request.getAttribute("mcm1006uDk");
        return Map.of("ok", true, "url", "/mcm1006u/step1" + (dk instanceof String s && !s.isBlank() ? "?dk=" + s : ""));
    }

    /**
     * 「変更」ボタンの入力チェックのみ行う（受け渡し準備はしない）。
     * 【変換元】Mcm1005uTabControl.vb HenkoButton_Click：出精値引き（MSG_0119E）・変更摘要開始日の範囲（MSG_0076E）の
     *   エラーは、過去日確認（MSG_0117G）より先に表示する。画面側は本APIでエラーがないことを確認してから過去日確認を出す。
     */
    @PostMapping("/launchMcm1006u/check")
    @ResponseBody
    public Map<String, Object> checkLaunchMcm1006u(
            @RequestParam BigDecimal tkKeiyakuId,
            @RequestParam(required = false) BigDecimal tkKikanId,
            @RequestParam(required = false) String tekiyobi,
            @RequestParam(required = false) String torihikisakiNk,
            @RequestParam(required = false) String nonyusakiNk,
            @RequestParam(defaultValue = "0") int selectedKikanIndex,
            @RequestParam(value = "tabId", required = false) String tabId,
            HttpSession session, HttpServletRequest request) {
        service.bindTabId(request, tabId);
        String backUrl = backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        LaunchError error;
        try {
            error = prepareMcm1006u(tkKeiyakuId, tkKikanId, tekiyobi, backUrl, true, true, tabId, null, null, session);
        } catch (InputCheckException e) {
            String message = e.getErrors() == null || e.getErrors().isEmpty() ? e.getMessage() : e.getErrors().get(0);
            error = new LaunchError(false, java.util.Objects.toString(message, "変更できません。"));
        }
        if (error != null) return Map.of("ok", false, "changeStart", error.changeStart(), "message", error.message());
        return Map.of("ok", true);
    }

    /** 変更ボタン押下時のエラー。changeStart=true は変更摘要開始日欄へフォーカスして通知するもの。 */
    private record LaunchError(boolean changeStart, String message) {}

    /**
     * 変更ボタン押下時の検証と MCM1006U への受け渡し準備（VB: HenkoButton_Click → TabHenkoButtonClick）。
     * @return エラー時はその内容、正常時は null（セッションに MCM1006U_DELIVERY を設定済み）
     */
    private LaunchError prepareMcm1006u(BigDecimal tkKeiyakuId, BigDecimal tkKikanId, String tekiyobi,
            String backUrl, boolean childWindow, boolean checkOnly, String tabId,
            String torihikisakiNk, String keiyakuNo, HttpSession session) {

        // 【移植】元VB: Mcm1005uTabControl.HenkoButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate()) {
            return new LaunchError(false, "権限がないため実行できません。");
        }

        // 変更摘要日バリデーション
        if (tekiyobi == null || tekiyobi.isBlank()) {
            // VB: FWM_0001 {"変更摘要開始日"}
            return new LaunchError(true, "変更摘要開始日は必ず入力してください。");
        }
        String kaisiDt;
        String syuryoDt;
        try {
            if (!tekiyobi.trim().matches("[0-9]{4}/[0-9]{2}/[0-9]{2}")) throw new java.time.DateTimeException("date format");
            LocalDate kaisi = LocalDate.parse(tekiyobi.trim(), DATE_FMT);
            if (kaisi.getYear() < 1) throw new java.time.DateTimeException("date year");
            kaisiDt = DATE_FMT.format(kaisi);
            syuryoDt = DATE_FMT.format(kaisi.plusYears(1).minusDays(1));
        } catch (java.time.DateTimeException e) {
            // VB: FWM_0006 {"変更摘要開始日", CPConstant.FORMAT_YYYYMMDD.ToUpper}
            return new LaunchError(true, "変更摘要開始日はYYYY/MM/DDの書式で入力してください。");
        }

        var pending = draft(session, tabId, tkKeiyakuId);
        if (pending != null) {
            if (tkKikanId == null || tkKikanId.compareTo(pending.periodId()) != 0) throw new InputCheckException("最新の期間から変更してください。");
            // 【VB準拠 通番1392①】MSG_0119E（出精値引き）は確かめない。下の登録済みの期間の分岐の注記を参照。
            // 【VB準拠】HenkoButton_Click：新規作成以外は変更摘要開始日の範囲チェック（MSG_0076E）を変更押下時に行う。
            //   未登録タブの KaisiDtBack/SyuryoDtBack は変更元タブの値を引き継ぐ（Mcm1005uScreen_CalledFromForwardScreen）ため、
            //   変更元の登録済み期間で判定する。従来はここで判定せず、摘要後の反映（previewSelection）でエラーになっていた。
            if (pending.selection().getTkKeiyakuId() != null && pending.selection().getTkKikanId() != null) {
                List<McmTkKikanEntity> kikanList = service.loadKikanList(tkKeiyakuId);
                var original = kikanList.stream()
                        .filter(k -> k.getTkKikanId() != null && k.getTkKikanId().compareTo(pending.selection().getTkKikanId()) == 0)
                        .findFirst().orElse(null);
                if (original != null) {
                    try {
                        service.validateChangeStart(original, kikanList, LocalDate.parse(kaisiDt, DATE_FMT));
                    } catch (InputCheckException e) {
                        return new LaunchError(true, e.getErrors().get(0));
                    }
                }
            }
            if (checkOnly) return null;
            // SerializationUtils.clone は復元時に spring-core 側のクラスローダでクラスを解決するため、
            // DevTools の再起動用クラスローダ配下では別 Class となり ClassCastException になる。
            // 複製元のクラスローダを明示して復元する共通処理を使う（INT01-22 未登録タブの再変更で発生）。
            var delivery = com.daifuku.mcm.common.CustomerScreenSupport.copy(pending.selection());
            delivery.setRestorePendingSelection(true);
            for (var removed : delivery.getTankaDelRows()) {
                if (delivery.getTankaRows().stream().noneMatch(t -> java.util.Objects.equals(t.getTkTankaId(),removed.getTkTankaId()))) delivery.getTankaRows().add(removed);
            }
            delivery.setKaisiDt(kaisiDt); delivery.setSyuryoDt(syuryoDt);
            // 【VB準拠 通番1461】欄の値は「変更」を押したときに作り直す（未登録タブでも同じ）
            service.applyMcm1006uHeader(delivery, delivery.getPlantId(), torihikisakiNk, keiyakuNo);
            delivery.setChildWindow(childWindow);
            delivery.setParentTabId(tabId);
            // 【VB準拠】閉じる時に「変更」を押したタブへ戻すため、識別子 dk で受け渡しを保持する（複数タブ競合防止）
            String dk = Mcm1006uController.registerDelivery(session, delivery, backUrl.substring("redirect:".length()), tkKeiyakuId);
            var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra) {
                sra.getRequest().setAttribute("mcm1006uDk", dk);
            }
            return null;
        }
        // 対象期間のロード
        McmTkKikanEntity selectedKikan = null;
        if (tkKikanId != null) {
            List<McmTkKikanEntity> kikanList = service.loadKikanList(tkKeiyakuId);
            for (McmTkKikanEntity k : kikanList) {
                if (tkKikanId.compareTo(k.getTkKikanId()) == 0) {
                    selectedKikan = k;
                    break;
                }
            }
        }
        if (selectedKikan == null) {
            return new LaunchError(false, "対象期間が見つかりません。先に登録してください。");
        }

        McmTkKeiyakuEntity keiyaku = service.loadKeiyaku(tkKeiyakuId);
        if (!service.canChangePeriod(keiyaku, selectedKikan, service.loadKikanList(tkKeiyakuId))) throw new InputCheckException("現在の期間では変更できません。");
        // 【VB準拠 通番1392①】旧の HenkoButton_Click の MSG_0119E は「変更摘要開始日＝SyuryoDate」で比べるが、
        //   SyuryoDate はタブの部品の変数で、登録の処理（UpdateButtonTabNaiyo）だけが入れる。登録・申請の後はタブを作り直して空になるため、
        //   旧では変更のある契約発行の直後を除いて誤りにならない（実質動いていない）。作成者の決定（旧どおり）により確かめない。
        //   契約発行の直後だけ誤りになる旧の狭い動きは再現しない。
        try {
            service.validateChangeStart(selectedKikan, service.loadKikanList(tkKeiyakuId), LocalDate.parse(kaisiDt, DATE_FMT));
        } catch (InputCheckException e) {
            // 範囲外（MSG_0076E）: 遷移・DB更新をせず、変更摘要開始日にフォーカスして1件だけ通知する。
            return new LaunchError(true, e.getErrors().get(0));
        }
        if (checkOnly) return null;
        // tkKikanId が存在する場合は TAB_HENKO(=2)、新規なら INSERT(=1)
        int seniMotoKbn = (tkKikanId != null) ? 2 : 1;

        Mcm1006uForm delivery = service.buildMcm1006uDelivery(
                selectedKikan, keiyaku, seniMotoKbn, kaisiDt, syuryoDt);
        // 【VB準拠 通番1461】納入先・プラントはマスタの今の値、取引先名・契約NO は MCM1005U の欄の値
        service.applyMcm1006uHeader(delivery, selectedKikan.getPlantId(), torihikisakiNk, keiyakuNo);
        delivery.setChildWindow(childWindow);
        delivery.setParentTabId(tabId);
        // 【VB準拠】閉じる時に「変更」を押したタブへ戻すため、識別子 dk で受け渡しを保持する（複数タブ競合防止）
        String dk = Mcm1006uController.registerDelivery(session, delivery, backUrl.substring("redirect:".length()), tkKeiyakuId);
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra) {
            sra.getRequest().setAttribute("mcm1006uDk", dk);
        }

        return null;
    }

    // ===================================================================
    // 期間タブ切替（AJAX）
    // 元VB: KikanTabControl_SelectedIndexChanged
    // ===================================================================

    @GetMapping("/loadKikan")
    @ResponseBody
    public Map<String, Object> loadKikan(@RequestParam BigDecimal tkKikanId) {
        List<McmTkTenkenEntity> tenkenList = service.loadTenkenList(tkKikanId);
        McmTkSiharaiEntity siharai = service.loadSiharai(tkKikanId);
        List<McmTkTenpuEntity> tenpuList = service.loadTenpuList(tkKikanId);
        return Map.of(
                "tenkenList", tenkenList,
                "siharai", siharai != null ? siharai : new McmTkSiharaiEntity(),
                "tenpuList", tenpuList
        );
    }

    // ===================================================================
    // 登録処理
    // 元VB: UpdateButton_Click → UpdButton()
    // ===================================================================

    @PostMapping("/save")
    public String save(
            // ── 契約ヘッダー ──
            @RequestParam(value = "tkKeiyakuId", required = false) BigDecimal tkKeiyakuId,
            @RequestParam(value = "keiyakuNo", required = false) String keiyakuNo,
            @RequestParam(value = "shokaiKeiyakuDt", required = false) String shokaiKeiyakuDt,
            @RequestParam(value = "keiyakuDt", required = false) String keiyakuDt,
            @RequestParam(value = "jidokosinFlg", defaultValue = "0") String jidokosinFlg,
            @RequestParam(value = "kaiyakuDt", required = false) String kaiyakuDt,
            @RequestParam(value = "keiyakumanryoDt", required = false) String keiyakumanryoDt,
            @RequestParam(value = "entyokeiyakumanryoDt", required = false) String entyokeiyakumanryoDt,
            @RequestParam(value = "packFlg", defaultValue = "0") String packFlg,
            @RequestParam(value = "packkeiyakunaiyo", required = false) String packkeiyakunaiyo,
            @RequestParam(value = "biko", required = false) String biko,
            @RequestParam(value = "kosinnaiyo", required = false) String kosinnaiyo,
            // ── 期間リスト ──
            @RequestParam(value = "kikanIds", required = false) List<BigDecimal> kikanIds,
            @RequestParam(value = "kaisiDts", required = false) List<String> kaisiDts,
            @RequestParam(value = "syuryoDts", required = false) List<String> syuryoDts,
            @RequestParam(value = "kikanBikos", required = false) List<String> kikanBikos,
            // ── 点検リスト ──
            @RequestParam(value = "tenkenIds", required = false) List<BigDecimal> tenkenIds,
            @RequestParam(value = "tenkenBikos", required = false) List<String> tenkenBikos,
            // ── 支払情報 ──
            @RequestParam(value = "siharaiId", required = false) List<BigDecimal> siharaiId,
            @RequestParam(value = "siharaiKikanId", required = false) List<BigDecimal> siharaiKikanId,
            @RequestParam(value = "siharaiTsuki", required = false) List<Integer> siharaiTsukiMonths,
            @RequestParam(value = "siharaiBiko", required = false) List<String> siharaiBiko,
            // ── 添付ファイル ──
            @RequestParam(value = "tenpuIds", required = false) List<BigDecimal> tenpuIds,
            @RequestParam(value = "tenpuKikanIds", required = false) List<BigDecimal> tenpuKikanIds,
            @RequestParam(value = "tenpuFileNks", required = false) List<String> tenpuFileNks,
            @RequestParam(value = "tenpuDirectories", required = false) List<String> tenpuDirectories,
            @RequestParam(value = "tenpuShoninjotais", required = false) List<String> tenpuShoninjotais,
            @RequestParam(value = "torihikisakiNk", required = false) String torihikisakiNk,
            @RequestParam(value = "nonyusakiNk", required = false) String nonyusakiNk,
            @RequestParam(value = "selectedKikanIndex", defaultValue = "0") int selectedKikanIndex,
            @RequestParam(value = "tabId", required = false) String tabId,
            RedirectAttributes ra, HttpSession session, HttpServletRequest request) {

        service.bindTabId(request, tabId);
        request.setAttribute("mcmRecoveryUrl", backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId).substring(9));
        request.setAttribute("mcmSubmittedValues", request.getParameterMap());
        // 【移植】元VB: UpdateButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        }

        var pending = draft(session, tabId, tkKeiyakuId);
        String token = request.getParameter("draftToken");
        if ((pending == null && token != null && !token.isBlank())
                || (pending != null && !pending.token().equals(token)))
            throw new com.daifuku.mcm.exception.ExclusiveControlException("他のユーザがデータを変更した可能性があります。処理をやり直してください。");
        String action = request.getParameter("operation");
        if ("upload".equals(action) || "deleteAttachment".equals(action)) {
            String period = request.getParameter("attachmentPeriodId");
            if (period == null || !period.matches("[0-9]+")) throw new InputCheckException("期間が選択されていません。");
            var periodId = new BigDecimal(period);
            if (pending != null) {
                var contract = service.loadKeiyaku(tkKeiyakuId);
                var selected = pending.periods().stream().filter(p -> p.getTkKikanId().compareTo(periodId)==0).findFirst().orElseThrow(() -> new InputCheckException("対象期間が見つかりません。"));
                if (!service.canEditPeriodDetails(contract, selected, pending.periods())) throw new InputCheckException("現在の期間では添付を変更できません。");
            }
            Runnable change = () -> {
                if ("upload".equals(action)) {
                    var multipart = org.springframework.web.util.WebUtils.getNativeRequest(request, org.springframework.web.multipart.MultipartHttpServletRequest.class);
                    attachments.add(tkKeiyakuId,periodId,multipart == null ? null : multipart.getFile("attachmentFile_"+period),getLoginUserId(),keiyakuNo);
                } else {
                    BigDecimal attachmentId = new BigDecimal(request.getParameter("attachmentDeleteId"));
                    if (service.loadTenpuList(periodId).stream().noneMatch(t -> t.getTkTenpuId().compareTo(attachmentId)==0)) throw new InputCheckException("対象ファイルが見つかりません。");
                    attachments.delete(tkKeiyakuId,attachmentId,getLoginUserId());
                }
            };
            synchronized (session) {
                if (pending != null) {
                    if (draft(session, tabId, tkKeiyakuId) != pending) throw new InputCheckException("画面を開き直してください。");
                    var tabState = service.getTabState(session, tabId, true);
                    tabState.draft = service.changeDraftAttachment(pending, getLoginUserId(), change);
                } else change.run();
            }
            ra.addFlashAttribute("submittedValues",request.getParameterMap());
            ra.addFlashAttribute("message","upload".equals(action) ? "ファイルの追加を完了しました。" : "ファイルの削除を完了しました。");
            return backUrl(tkKeiyakuId,torihikisakiNk,nonyusakiNk,selectedKikanIndex, tabId);
        }
        // ── 契約ヘッダー組み立て ──
        McmTkKeiyakuEntity keiyaku = new McmTkKeiyakuEntity();
        keiyaku.setTkKeiyakuId(tkKeiyakuId != null ? tkKeiyakuId : service.getNextKeiyakuId());
        keiyaku.setLastupdateDt(parseTimestamp(request.getParameter("keiyakuVersion")));
        // 【VB準拠】VB版(Oracle)は空文字をNULLとして登録するため、MCM_1003_V 等のビューで
        //   NVL(KEIYAKU_NO,'------') が効き、一覧に「------」（契約NOリンク）が表示される。
        //   SQL Serverは空文字とNULLを区別するので、未入力は明示的にNULLで登録する。
        keiyaku.setKeiyakuNo(keiyakuNo == null || keiyakuNo.isEmpty() ? null : keiyakuNo);
        keiyaku.setShokaiKeiyakuDt(parseDate(shokaiKeiyakuDt));
        keiyaku.setKeiyakuDt(parseDate(keiyakuDt));
        keiyaku.setJidokosinFlg(new BigDecimal(jidokosinFlg));
        keiyaku.setKaiyakuDt(parseDate(kaiyakuDt));
        keiyaku.setKeiyakumanryoDt(parseDate(keiyakumanryoDt));
        keiyaku.setEntyokeiyakumanryoDt(parseDate(entyokeiyakumanryoDt));
        keiyaku.setPackFlg(new BigDecimal(packFlg));
        keiyaku.setPackkeiyakunaiyo(emptyToNull(packkeiyakunaiyo));
        keiyaku.setBiko(emptyToNull(biko));
        keiyaku.setKosinnaiyo(emptyToNull(kosinnaiyo));
        // 依頼事業所・依頼担当者は画面から受け取らない（VB準拠：新規作成時は Service がログインユーザーの値を設定し、
        //   更新時は DB の現在値を維持する）。
        keiyaku.setJotai(McmConstants.JOTAI_KEIYAKU);
        keiyaku.setShoninjotai(McmConstants.SHONINJOTAI_SAKUSEICHU_CD);

        // ── 期間リスト組み立て ──
        List<McmTkKikanEntity> kikanList = new ArrayList<>();
        if (kikanIds != null) {
            for (int i = 0; i < kikanIds.size(); i++) {
                McmTkKikanEntity k = new McmTkKikanEntity();
                k.setTkKikanId(kikanIds.get(i));
                k.setTkKeiyakuId(keiyaku.getTkKeiyakuId());
                k.setLastupdateDt(parseTimestamp(request.getParameter("kikanVersion_" + k.getTkKikanId())));
                k.setKeiyakujikantai(emptyToNull(getAt(request.getParameterValues("keiyakujikantai") == null ? null : java.util.Arrays.asList(request.getParameterValues("keiyakujikantai")), i)));
                k.setKaisiDt(parseDate(getAt(kaisiDts, i)));
                k.setSyuryoDt(parseDate(getAt(syuryoDts, i)));
                k.setBiko(emptyToNull(getAt(kikanBikos, i)));
                String[] periodContractNos = request.getParameterValues("kikanKeiyakuNos");
                if (periodContractNos != null && i < periodContractNos.length) k.setKeiyakuNo(emptyToNull(periodContractNos[i]));
                String[] methods = request.getParameterValues("hosyuhohos");
                if (methods != null && i < methods.length) k.setHosyuhoho(methods[i]);
                String[] standard = request.getParameterValues("hyojungokeiKins"), subtotal = request.getParameterValues("sikirisyokeiKins"), discounts = request.getParameterValues("syusseinebikiKins"), totals = request.getParameterValues("sikirigokeiKins");
                if (service.isUnlocked(tkKeiyakuId)) {
                    if (standard != null && i < standard.length) k.setHyojungokeiKin(parseAmount(standard[i], "標準価格合計"));
                    if (subtotal != null && i < subtotal.length) k.setSikirisyokeiKin(parseAmount(subtotal[i], "仕切り価格小計"));
                    if (discounts != null && i < discounts.length) k.setSyusseinebikiKin(parseAmount(discounts[i], "出精値引き"));
                    if (totals != null && i < totals.length) k.setSikirigokeiKin(parseAmount(totals[i], "仕切り価格合計"));
                }
                k.setYukoFlg(new BigDecimal(McmConstants.YUKO_FLG_YUKO));
                kikanList.add(k);
            }
        }

        // ── 点検リスト組み立て ──
        List<McmTkTenkenEntity> tenkenList = new ArrayList<>();
        String[] tenkenKaisuValues = request.getParameterValues("tenkenkaisus");
        if (tenkenIds != null) {
            for (int i = 0; i < tenkenIds.size(); i++) {
                McmTkTenkenEntity t = new McmTkTenkenEntity();
                t.setTkTenkenId(tenkenIds.get(i));
                String company = request.getParameter("hoshugaisha_" + t.getTkTenkenId());
                String nightCompany = request.getParameter("yakanhoshugaisha_" + t.getTkTenkenId());
                t.setHoshugaishaId(company == null ? null : company.isBlank() ? BigDecimal.valueOf(-1) : new BigDecimal(company));
                t.setYakanhoshugaishaId(nightCompany == null ? null : nightCompany.isBlank() ? BigDecimal.valueOf(-1) : new BigDecimal(nightCompany));
                t.setTenkenkaisu(tenkenKaisuValues != null && i < tenkenKaisuValues.length
                        ? parseOptionalCount(tenkenKaisuValues[i], "点検") : null);
                t.setBiko(emptyToNull(getAt(tenkenBikos, i)));
                t.setLastupdateDt(parseTimestamp(request.getParameter("tenkenVersion_" + t.getTkTenkenId())));
                String[] weekdays = request.getParameterValues("tenkenkanoyobis");
                t.setTenkenkanoyobi(weekdays != null && i < weekdays.length ? weekdays[i] : null);
                t.setYakantaioumu(request.getParameter("yakantaioumu_" + t.getTkTenkenId()) != null ? "1" : "0");
                for (int month = 0; month < 12; month++)
                    t.setTsukiAt(month, request.getParameter("tenkenTsuki_" + t.getTkTenkenId() + "_" + month) != null ? "1" : "0");
                tenkenList.add(t);
            }
        }

        // ── 支払情報組み立て ──
        List<McmTkSiharaiEntity> siharaiList = new ArrayList<>();
        List<Boolean[]> siharaiTsukiList = new ArrayList<>();
        String[] siharaiKaisuValues = request.getParameterValues("siharaiKaisu");
        if (siharaiKikanId != null) {
            for (int i = 0; i < siharaiKikanId.size(); i++) {
                McmTkSiharaiEntity payment = new McmTkSiharaiEntity();
                payment.setTkSiharaiId(getAtBd(siharaiId, i));
                payment.setTkKikanId(siharaiKikanId.get(i));
                payment.setKaisu(siharaiKaisuValues != null && i < siharaiKaisuValues.length
                        ? parseOptionalCount(siharaiKaisuValues[i], "支払") : null);
                payment.setBiko(emptyToNull(getAt(siharaiBiko, i)));
                payment.setLastupdateDt(parseTimestamp(request.getParameter("siharaiVersion_" + payment.getTkSiharaiId())));
                Boolean[] months = new Boolean[12];
                java.util.Arrays.fill(months, false);
                String[] checked = request.getParameterValues("siharaiTsuki_" + payment.getTkSiharaiId());
                if (checked != null) for (String value : checked) {
                    int month = Integer.parseInt(value);
                    if (month < 1 || month > 12) throw new InputCheckException("支払月が不正です。");
                    months[month - 1] = true;
                }
                siharaiList.add(payment);
                siharaiTsukiList.add(months);
            }
        }

        // ── 添付ファイルリスト組み立て ──
        List<McmTkTenpuEntity> tenpuList = new ArrayList<>();
        if (tenpuIds != null) {
            for (int i = 0; i < tenpuIds.size(); i++) {
                McmTkTenpuEntity tp = new McmTkTenpuEntity();
                tp.setTkTenpuId(tenpuIds.get(i));
                tp.setTkKikanId(getAtBd(tenpuKikanIds, i));
                tp.setTenpufileNk(getAt(tenpuFileNks, i));
                tp.setDirectory(getAt(tenpuDirectories, i));
                tp.setShoninjotai(getAt(tenpuShoninjotais, i));
                tenpuList.add(tp);
            }
        }

        if (pending != null) {
            if (selectedKikanIndex < 0 || selectedKikanIndex >= kikanList.size()) throw new InputCheckException("期間が選択されていません。");
            Mcm1005uService.SavedSelection saved;
            synchronized (session) {
                if (draft(session, tabId, tkKeiyakuId) != pending) throw new InputCheckException("画面の情報が更新されています。開き直してください。");
                saved = service.saveSelection(pending, keiyaku, kikanList, tenkenList, siharaiList, siharaiTsukiList,
                        kikanList.get(selectedKikanIndex).getTkKikanId(), request.getParameter("operation"), getLoginUserId());
                var tabState = service.getTabState(session, tabId, false);
                if (tabState != null) {
                    tabState.draft = null;
                    tabState.selectionChanged = null;
                    tabState.activeContractId = saved.contractId();
                }
            }
            var actualPeriods = service.loadKikanList(saved.contractId());
            // 保存に成功した今回の再表示だけ、仮IDと採番後IDの対応を渡す。
            ra.addFlashAttribute("uiIdMapping", Map.of("contract", tkKeiyakuId.stripTrailingZeros().toPlainString(),
                    "periods", saved.periodIds(), "inspections", saved.inspectionIds()));
            for (int i=0; i<actualPeriods.size(); i++) if (actualPeriods.get(i).getTkKikanId().compareTo(saved.periodId()) == 0) selectedKikanIndex = i;
            if ("sinsei".equals(request.getParameter("operation"))) sinseiMessages(ra, request);
            else ra.addFlashAttribute("message", "登録が完了しました。");
            sinseiAfterSaveError(ra, request);
            if ("report".equals(request.getParameter("operation"))) ra.addFlashAttribute("reportPeriodId", saved.periodId().toPlainString());
            return backUrl(saved.contractId(), torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        }
        boolean report = "report".equals(request.getParameter("operation"));
        if (report) {
            if (selectedKikanIndex < 0 || selectedKikanIndex >= kikanList.size()) throw new InputCheckException("期間が選択されていません。");
            service.checkReport(tkKeiyakuId, kikanList.get(selectedKikanIndex).getTkKikanId(), keiyaku.getKaiyakuDt() != null, getLoginUserId());
        }
        if ("sinsei".equals(request.getParameter("operation"))) {
            if (selectedKikanIndex < 0 || selectedKikanIndex >= kikanList.size()) throw new InputCheckException("期間が選択されていません。");
            service.saveAndSinsei(keiyaku, kikanList, tenkenList, siharaiList, siharaiTsukiList, tenpuList,
                    kikanList.get(selectedKikanIndex).getTkKikanId(), getLoginUserId());
            sinseiMessages(ra, request);
        } else if ("sinseiSave".equals(request.getParameter("operation"))) {
            // 【VB準拠 通番1393】申請の前の登録（UpdButton）だけを保存する。添付の確かめで止めたとき・申請の確認でキャンセルしたとき。
            service.save(keiyaku, kikanList, tenkenList, siharaiList, siharaiTsukiList, tenpuList, getLoginUserId());
            ra.addFlashAttribute("message", "登録が完了しました。");
            sinseiAfterSaveError(ra, request);
        } else if (report) {
            service.save(keiyaku, kikanList, tenkenList, siharaiList, siharaiTsukiList, tenpuList, getLoginUserId());
            ra.addFlashAttribute("message", "登録が完了しました。");
        } else {
            try {
                service.saveIfChanged(keiyaku, kikanList, tenkenList, siharaiList, siharaiTsukiList, tenpuList, getLoginUserId());
            } catch (com.daifuku.mcm.exception.DataNotChangedException e) {
                // 変更なし（FWM_0010E）: 更新せず現在画面を維持し、完了メッセージは出さない。
                ra.addFlashAttribute("error", e.getMessage());
                ra.addFlashAttribute("submittedValues", request.getParameterMap());
                return backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
            }
            ra.addFlashAttribute("message", "登録が完了しました。");
        }

        if (report) ra.addFlashAttribute("reportPeriodId", kikanList.get(selectedKikanIndex).getTkKikanId().toPlainString());

        return backUrl(keiyaku.getTkKeiyakuId(), torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
    }

    /**
     * 【VB準拠 通番1393】申請の完了の知らせ。変更があったときは、旧と同じく登録の完了（UpdButton の MSG_0008G）の後に
     *   申請の完了（MSG_0121G「申請を完了しました。」）を出す。
     */
    private static void sinseiMessages(RedirectAttributes ra, HttpServletRequest request) {
        if ("1".equals(request.getParameter("sinseiWithSave"))) {
            ra.addFlashAttribute("message", "登録が完了しました。");
            ra.addFlashAttribute("infoMessage", "申請を完了しました。");
        } else {
            ra.addFlashAttribute("message", "申請を完了しました。");
        }
    }

    /** 【VB準拠 通番1393】登録の後に出す添付の誤り（MSG_0108E・MSG_0112E）。画面が送った区分だけを受け取る */
    private static void sinseiAfterSaveError(RedirectAttributes ra, HttpServletRequest request) {
        String code = request.getParameter("sinseiError");
        if ("0108".equals(code) || "0112".equals(code)) ra.addFlashAttribute("sinseiAfterSaveError", code);
    }

    // ===================================================================
    // 申請処理
    // 元VB: SinseiButton_Click
    // ===================================================================

    @PostMapping("/sinsei")
    public String sinsei(@RequestParam BigDecimal tkKeiyakuId,
                         @RequestParam BigDecimal tkKikanId,
                         @RequestParam(required = false) String torihikisakiNk,
                         @RequestParam(required = false) String nonyusakiNk,
                         @RequestParam(defaultValue = "0") int selectedKikanIndex,
                         @RequestParam(value = "tabId", required = false) String tabId,
                         RedirectAttributes ra, HttpSession session, HttpServletRequest request) {
        service.bindTabId(request, tabId);
        String backUrl = backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        // 【移植】元VB: SinseiButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return backUrl;
        }
        service.sinsei(tkKeiyakuId, tkKikanId, getLoginUserId());
        ra.addFlashAttribute("message", "申請を完了しました。");
        return backUrl;
    }

    // ===================================================================
    // 添付ファイル削除
    // 元VB: FileDelButton_Click
    // ===================================================================

    @PostMapping("/deleteTenpu")
    public String deleteTenpu(@RequestParam BigDecimal tkTenpuId,
                               @RequestParam BigDecimal tkKeiyakuId,
                               @RequestParam(required = false) String torihikisakiNk,
                               @RequestParam(required = false) String nonyusakiNk,
                               @RequestParam(defaultValue = "0") int selectedKikanIndex,
                               @RequestParam(value = "tabId", required = false) String tabId,
                               RedirectAttributes ra, HttpSession session, HttpServletRequest request) {
        service.bindTabId(request, tabId);
        String backUrl = backUrl(tkKeiyakuId, torihikisakiNk, nonyusakiNk, selectedKikanIndex, tabId);
        // 【移植】元VB: FileDelButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate()) {
            ra.addFlashAttribute("error", "権限がないため実行できません。");
            return backUrl;
        }
        if (draft(session, tabId, tkKeiyakuId) != null) throw new InputCheckException("機器選定の変更を登録してからファイルを削除してください。");
        attachments.delete(tkKeiyakuId, tkTenpuId, getLoginUserId());
        ra.addFlashAttribute("message", "ファイルの削除を完了しました。");
        return backUrl;
    }

    // ===================================================================
    // ユーティリティ
    // ===================================================================

    private McmTkKeiyakuEntity buildNewKeiyaku() {
        McmTkKeiyakuEntity e = new McmTkKeiyakuEntity();
        e.setTkKeiyakuId(BigDecimal.ZERO);
        e.setJotai(McmConstants.JOTAI_KEIYAKU);
        e.setShoninjotai(McmConstants.SHONINJOTAI_SAKUSEICHU_CD);
        e.setPackFlg(BigDecimal.ZERO);
        e.setJidokosinFlg(BigDecimal.ONE);
        return e;
    }

    private List<Map<String, String>> buildShoninjotaiOptions() {
        return List.of(
                Map.of("key", McmConstants.SHONINJOTAI_SAKUSEICHU_CD,  "value", McmConstants.SHONINJOTAI_SAKUSEICHU_NK),
                Map.of("key", McmConstants.SHONINJOTAI_SHINSACHU_CD,   "value", McmConstants.SHONINJOTAI_SHINSACHU_NK),
                Map.of("key", McmConstants.SHONINJOTAI_SHONINCHU_CD,   "value", McmConstants.SHONINJOTAI_SHONINCHU_NK),
                Map.of("key", McmConstants.SHONINJOTAI_SHONINZUMI_CD,  "value", McmConstants.SHONINJOTAI_SHONINZUMI_NK),
                Map.of("key", McmConstants.SHONINJOTAI_SASHIMODOSHI_CD,"value", McmConstants.SHONINJOTAI_SASHIMODOSHI_NK)
        );
    }

    /** VBのC0表示（円記号・3桁区切り・小数・負値・空）を受け付ける。 */
    private BigDecimal parseAmount(String value, String label) {
        if (value == null || value.trim().isEmpty()) return null;
        String number = value.trim().replaceFirst("^[¥￥]", "");
        if (number.length() >= 2 && (number.charAt(0) == '-' || number.charAt(0) == '+')
                && (number.charAt(1) == '¥' || number.charAt(1) == '￥')) {
            number = number.charAt(0) + number.substring(2);
        }
        if (!number.matches("[+-]?(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]+)?"))
            throw new InputCheckException(label + "は数値で入力してください。");
        return new BigDecimal(number.replace(",", ""));
    }

    /** 【VB準拠 通番315・1384】空は NULL。数値でなければ FWM_0003E（項目名は CPValidate.xml KAISU の「回数」）。桁・範囲は Service の validateCount。 */
    private BigDecimal parseOptionalCount(String raw, String label) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException ex) {
            throw new InputCheckException("回数は数値で入力してください。");
        }
    }

    private java.time.LocalDateTime parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDate.parse(s.trim().replace('-', '/'), DATE_FMT).atStartOfDay();
        } catch (java.time.format.DateTimeParseException e) {
            throw new InputCheckException("日付が正しくありません。実在する日付をyyyy/MM/dd形式で入力してください。");
        }
    }

    private java.time.LocalDateTime parseTimestamp(String value) {
        if (value == null || value.isBlank()) return null;
        try { return java.time.LocalDateTime.parse(value); }
        catch (java.time.format.DateTimeParseException ex) { throw new InputCheckException("更新情報が不正です。画面を開き直してください。"); }
    }

    private String backUrl(BigDecimal id, String supplier, String customer, int index, String tabId) {
        var builder = UriComponentsBuilder.fromPath("/mcm1005u")
                .queryParam("tkKeiyakuId", id).queryParam("torihikisakiNk", "{supplier}")
                .queryParam("nonyusakiNk", "{customer}").queryParam("selectedKikanIndex", index);
        if (tabId != null && !tabId.isBlank()) {
            builder.queryParam("tabId", "{tabId}");
            return "redirect:" + builder.encode().buildAndExpand(Map.of(
                    "supplier", supplier == null ? "" : supplier,
                    "customer", customer == null ? "" : customer,
                    "tabId", tabId)).toUriString();
        }
        return "redirect:" + builder.encode().buildAndExpand(Map.of("supplier", supplier == null ? "" : supplier, "customer", customer == null ? "" : customer)).toUriString();
    }

    /** Oracle互換：空文字（長さ0）のみを NULL に変換する（空白のみはそのまま保持）。 */
    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private String getAt(List<String> list, int i) {
        return (list != null && i < list.size()) ? list.get(i) : null;
    }

    private BigDecimal getAtBd(List<BigDecimal> list, int i) {
        return (list != null && i < list.size()) ? list.get(i) : null;
    }

    @Override
    protected String getScreenTitle() { return "取引先契約内容"; }

    @Override
    protected String getFunctionId() { return "MCM1005U"; }
}