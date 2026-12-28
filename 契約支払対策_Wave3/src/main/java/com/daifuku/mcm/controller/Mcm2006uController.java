package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.Mcm2006uInputCheck;
import com.daifuku.mcm.form.Mcm2006uForm;
import com.daifuku.mcm.service.Mcm2006uService;
import static com.daifuku.mcm.common.CustomerScreenSupport.*;

/** VB版の契約読込・編集・登録・変更画面への受け渡し。 */
@Controller
@RequestMapping("/mcm2006u")
public class Mcm2006uController extends BaseController {
    @Autowired private Mcm2006uService service;
    @Autowired private com.daifuku.mcm.service.Mcm2004uService permissions;
    @Autowired private com.daifuku.mcm.service.McmDataLookupService lookup;
    private static final String FORM = "MCM2006U_FORM", SCREEN = "mcm2006u";
    /** 他画面（MCM3007U 等）からの起動ハンドオフ格納マップ（dk トークン単位・1回消費・MenuEntryResetInterceptor 除外対象）。 */
    static final String DELIVERIES_ATTR = "MCM_2006U_DELIVERIES";
    private static final int MAX_DELIVERIES = 20;
    private static final java.util.regex.Pattern DELIVERY_KEY_PATTERN = java.util.regex.Pattern.compile("[0-9a-f]{16}");
    private static final java.security.SecureRandom DELIVERY_RANDOM = new java.security.SecureRandom();

    /** MCM2006U 起動ハンドオフをトークン(dk)で登録する（上限20・synchronized(session)）。 */
    public static String registerDelivery(HttpSession session, BigDecimal ukKeiyakuId, Integer seniMotoKbn, String returnTo) {
        synchronized (session) {
            java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, Object>> map = getDeliveries(session, true);
            while (map.size() >= MAX_DELIVERIES) {
                map.remove(map.keySet().iterator().next());
            }
            byte[] buf = new byte[8];
            DELIVERY_RANDOM.nextBytes(buf);
            String dk = java.util.HexFormat.of().formatHex(buf);
            var payload = new java.util.LinkedHashMap<String, Object>();
            if (ukKeiyakuId != null) payload.put("ukKeiyakuId", ukKeiyakuId);
            if (seniMotoKbn != null) payload.put("seniMotoKbn", seniMotoKbn);
            if (returnTo != null) payload.put("returnTo", returnTo);
            map.put(dk, payload);
            session.setAttribute(DELIVERIES_ATTR, map);
            return dk;
        }
    }

    /** dk トークンのハンドオフを1回だけ消費して返す（形式不正・未登録・使用済みは null）。 */
    static Map<String, Object> consumeDelivery(HttpSession session, String dk) {
        if (dk == null || !DELIVERY_KEY_PATTERN.matcher(dk).matches()) {
            return null;
        }
        synchronized (session) {
            java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, Object>> map = getDeliveries(session, false);
            if (map == null) {
                return null;
            }
            Map<String, Object> payload = map.remove(dk);
            if (payload != null) {
                session.setAttribute(DELIVERIES_ATTR, map);
            }
            return payload;
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, Object>> getDeliveries(
            HttpSession session, boolean create) {
        Object existing = session.getAttribute(DELIVERIES_ATTR);
        if (existing instanceof java.util.LinkedHashMap<?, ?> m) {
            return (java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, Object>>) m;
        }
        if (!create) {
            return null;
        }
        var created = new java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, Object>>();
        session.setAttribute(DELIVERIES_ATTR, created);
        return created;
    }
    /** 契約作成（2004U/3007U → 2007U → 2007U2 → 適用）の 2007U/2007U2 の状態の退避先（変更ボタンの 2007U で上書きされるため）。 */
    private static final String HISTORY_2007U = "mcm2006u.history2007u";
    private static final java.util.List<String> HISTORY_2007U_KEYS = java.util.List.of(
        "MCM2007U_FORM", "MCM2007U_STEP1_FORM", "mcm2007u.from2004", "mcm2007u.from2004Cancel",
        "mcm2007u.cancelTo", "mcm2007u.parentBefore");
    /**
     * 変更フラグ。【変換元】CPBaseForm.vb ChangeStatus（戻る・閉じるの CheckChangeStatus → FWM_0016）。
     *   ON : 利用者が入力欄・チェック・プルダウン・グリッドのセルの値を変えた（画面の hidden changeStatus=1 で受け取る）、
     *        行削除（CPButtonDataGridViewRemoveRows）、別タブの MCM2007U2「適用」の反映（Mcm2006uScreen.vb CalledFromForwardScreen 200行）。
     *   OFF: 画面表示（CPBaseForm.DisplayScreen 302行 InitChangeStatus）、登録成功（CPButton.OnClick の GetUpdateCount>0）。
     *   値を元に戻しても OFF にはしない（VB と同じ）。属性が無い場合は OFF。
     */
    public static final String CHANGE_STATUS = "mcm2006u.changeStatus";
    /** 画面から送られた変更フラグ（hidden changeStatus）が ON ならセッションへ反映する。OFF への戻しはサーバー側だけで行う。 */
    private static void rememberChangeStatus(HttpServletRequest request, HttpSession session) {
        if ("1".equals(request.getParameter("changeStatus"))) session.setAttribute(CHANGE_STATUS, Boolean.TRUE);
    }

    @GetMapping
    public String index(@RequestParam(required=false) BigDecimal ukKeiyakuId,
                        @RequestParam(required=false) Integer seniMotoKbn,
                        @RequestParam(required=false) BigDecimal kikanId,
                        @RequestParam(required=false) Integer tabIndex,
                        @RequestParam(required=false) String dk,
                        HttpServletRequest request,
                        Model model, HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            try {
                if (dk != null) {
                    Map<String, Object> delivery = consumeDelivery(session, dk);
                    if (delivery == null) {
                        throw new IllegalStateException(EXPIRED);
                    }
                    if (delivery.get("ukKeiyakuId") instanceof BigDecimal delivId) {
                        ukKeiyakuId = delivId;
                    }
                    if (delivery.get("seniMotoKbn") instanceof Integer delivKbn) {
                        seniMotoKbn = delivKbn;
                    }
                    if (delivery.get("returnTo") instanceof String returnTo) {
                        session.setAttribute("mcm2006u.returnTo", returnTo);
                    } else {
                        session.removeAttribute("mcm2006u.returnTo");
                    }
                } else if (session.getAttribute("MCM2006U_DELIVERY") instanceof Map<?,?> delivery) {
                    ukKeiyakuId = new BigDecimal(delivery.get("ukKeiyakuId").toString());
                    seniMotoKbn = Integer.valueOf(delivery.get("seniMotoKbn").toString());
                    session.setAttribute("mcm2006u.returnTo", "/mcm3007u");
                    session.removeAttribute("MCM2006U_DELIVERY");
                }
                var form = (Mcm2006uForm) session.getAttribute(FORM);
                if (ukKeiyakuId != null) {
                    service.clearUnlock(session);
                    form = service.load(ukKeiyakuId);
                    form.setSeniMotoKbn(seniMotoKbn == null ? 0 : seniMotoKbn);
                    session.setAttribute("mcm2006u.ukKeiyakuId", ukKeiyakuId);
                    session.setAttribute("mcm2006u.seniMotoKbn", form.getSeniMotoKbn());
                    rotate(session, SCREEN);
                    // VB CPBaseForm.DisplayScreen：画面を表示したら変更フラグを OFF（InitChangeStatus）
                    session.removeAttribute(CHANGE_STATUS);
                } else if (form == null && session.getAttribute("mcm2006u.ukKeiyakuId") instanceof BigDecimal id) {
                    form = service.load(id);
                    Object mode = session.getAttribute("mcm2006u.seniMotoKbn");
                    form.setSeniMotoKbn(mode instanceof Integer i ? i : 0);
                    // DB から読み直して表示する場合も変更フラグは OFF
                    session.removeAttribute(CHANGE_STATUS);
                }
                if (form == null || form.getPlantId() == null) throw new IllegalStateException(EXPIRED);
                if (kikanId != null) {
                    final BigDecimal wanted = kikanId;
                    if (form.getKikanTabs().stream().noneMatch(t -> same(wanted, t.getUkKikanId()))) throw new IllegalStateException(EXPIRED);
                    form.setSelectedKikanId(kikanId);
                }
                if (tabIndex != null) {
                    if (tabIndex < 0 || tabIndex >= form.getKikanTabs().size()) throw new IllegalStateException(EXPIRED);
                    form.setSelectedKikanId(form.getKikanTabs().get(tabIndex).getUkKikanId());
                }
                if ((tabIndex != null || kikanId != null) && form.getSelectedTab() != null) {
                    var tab=form.getSelectedTab();
                    form.setNonyubusyoNk(tab.getNonyubusyoNk());form.setNonyutantosyaNk(tab.getNonyutantosyaNk());
                    form.setNonyutelNo(tab.getNonyutelNo());form.setNonyufaxNo(tab.getNonyufaxNo());
                }
                com.daifuku.mcm.common.Mcm2006uFields.initialize(form);
                session.setAttribute(FORM, form);
                boolean unlocked=service.isUnlocked(form,session);
                model.addAttribute("adminUnlocked",unlocked);
                model.addAttribute("canUnlock",form.getUkKeiyakuId()!=null&&form.getSeniMotoKbn()==0&&service.canReleaseLock(session));
                // 【差分一覧 通番395・VB準拠】状態（破棄・解約）による制限は期間タブの中だけ（View()）
                model.addAttribute("periodReadOnly",readOnly(form,session)||service.isPeriodReadOnly(form,form.getSelectedTab(),unlocked));
                // VB SearchKeiykuLink: 最新タブ以外は HenkoButton.Enabled = False（View() の後に設定するためロック解除時も不可）
                model.addAttribute("canChange",!readOnly(form,session)&&isLatestTab(form)&&service.canChangeTab(form,form.getSelectedTab(),unlocked));
                model.addAttribute("tenpoChoices",service.tenpoChoices());model.addAttribute("hours",service.hours());
                setCommonAttributes(model, session);
                model.addAttribute("auditNames", service.auditNames(form)); // 登録者・更新者の表示名（共通仕様3.3章）
                model.addAttribute("form", form);
                model.addAttribute("readOnly", readOnly(form, session));
                model.addAttribute("selectedTab", form.getSelectedTab());
                model.addAttribute("selectedIndex", form.getKikanTabs().indexOf(form.getSelectedTab()));
                model.addAttribute("workflowToken", token(session, SCREEN));
                model.addAttribute("changeStatus", Boolean.TRUE.equals(session.getAttribute(CHANGE_STATUS)));
                // 【差分一覧 通番397】このタブの作業中データのキー（画面の hidden・リンクに付ける）
                model.addAttribute("wk", request.getAttribute(Works.REQUEST_KEY));
                return "mcm2006u/index";
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
            catch (org.springframework.dao.DataAccessException e) {
                logger.error("MCM2006U 読み込み失敗", e);
                ra.addFlashAttribute("error", "契約情報を読み込めませんでした。再検索してください。");
            }
            return "redirect:/mcm2004u";
        }
    }


    @PostMapping("/lock-release")
    public String releaseLock(HttpServletRequest request,HttpSession session,RedirectAttributes ra){synchronized(session){
        try{check(session,SCREEN,request);
            // VB LockReleaseButton_Click は読み直すだけで画面を表示し直さない（DisplayScreen を通らない）ため、変更フラグはそのまま
            rememberChangeStatus(request,session);
            var current=(Mcm2006uForm)session.getAttribute(FORM);
            var latest=service.releaseLock(current,session);session.setAttribute(FORM,latest);
            session.removeAttribute("MCM2007U_FORM");session.removeAttribute("MCM2007U_STEP1_FORM");session.removeAttribute("mcm2007u.parentToken");
            // VB LockReleaseButton_Click は読み直すだけで完了メッセージを表示しない
            rotate(session,SCREEN);
        }catch(IllegalStateException ex){ra.addFlashAttribute("error",ex.getMessage());}
        catch(Exception ex){service.clearUnlock(session);logger.error("MCM2006U 編集制限解除失敗",ex);ra.addFlashAttribute("error","編集制限を解除できませんでした。再検索してください。");}
        return "redirect:/mcm2006u";
    }}
    @PostMapping("/period") @org.springframework.web.bind.annotation.ResponseBody
    public Map<String,Object> period(HttpServletRequest request,HttpSession session){synchronized(session){
        // 古い画面へ新しいトークンや編集中の期間を返さない。
        try{check(session,SCREEN,request);}catch(IllegalStateException ex){return Map.of("error",ex.getMessage(),"periods",java.util.List.of());}
        try{var form=input(request,session);session.setAttribute(FORM,form);rotate(session,SCREEN);return periodResponse(form,session,"",request.getAttribute(PERIOD_NOTICES));}
        catch(Mcm2006uInputCheck.FieldError ex){
            // VB CPTextBox_Leave: 標準入力チェック（FWM_0001/0006）のエラーは入力前の値に戻す。
            //   MSG_0027 等の業務チェックは戻さない（下の IllegalStateException）。
            var result=periodResponse((Mcm2006uForm)session.getAttribute(FORM),session,ex.getMessage(),null);
            if("KAISI_DT".equals(ex.getKey()))result.put("revert","start");
            else if("SYURYO_DT".equals(ex.getKey()))result.put("revert","end");
            return result;
        }
        catch(IllegalStateException ex){return periodResponse((Mcm2006uForm)session.getAttribute(FORM),session,ex.getMessage(),null);}
    }}
    /** 期間変更時の通知（VB MSG_0077）。画面側でダイアログ表示する。 */
    private static final String PERIOD_NOTICES = "mcm2006u.periodNotices";
    private Map<String,Object> periodResponse(Mcm2006uForm form,HttpSession session,String error,Object notices){
        var result=new java.util.LinkedHashMap<String,Object>();result.put("error",error);result.put("notices",notices==null?java.util.List.of():notices);result.put("workflowToken",token(session,SCREEN));
        result.put("periods",form==null?java.util.List.of():form.getKikanTabs().stream().map(t->Map.of("start",t.getKaisiDt(),"end",t.getSyuryoDt(),"label",t.getTabLabel())).toList());
        result.put("nextRenewal",form==null?"":java.util.Objects.toString(form.getJikaikosinDt(),""));return result;
    }
    /**
     * 【変換元】Mcm2006uScreen.vb UpdateButton_Click、CPButton.OnClick → CPComponentUtility.HandleException
     *   入力チェック・業務エラー  : 個別メッセージを表示して自画面へ戻る（CPInputCheckException）
     *   変更なし                  : FWM_0010（CPDataNotChangedException）
     *   排他エラー                : FWM_0009（DBConcurrencyException）
     *   一意制約違反              : FWM_0020（ORA-00001）
     *   上記以外                  : VB は再スロー（システムエラー）。Web 版は GlobalExceptionHandler へ委譲する。
     * トランザクションは @Transactional により例外時にロールバックされる（VB: dao.Rollback）。
     */
    @PostMapping("/save")
    public String save(HttpServletRequest request, HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            try {
                var form = input(request, session, true);
                // 保存失敗時のID採番や途中処理が、編集中のフォームに残らないようにする。
                session.setAttribute(FORM, form);
                var saving = copy(form);
                // VB CPCoreUserControl.GetUpdateUser: 作成者・更新者には担当者名（UserInfo.UserName）を設定する
                String userName = loginUserName(session);
                service.save(saving, userName, userName);
                session.setAttribute("mcm2006u.ukKeiyakuId", saving.getUkKeiyakuId());
                session.setAttribute("mcm2006u.seniMotoKbn", form.getSeniMotoKbn() == 1 ? 0 : form.getSeniMotoKbn());
                session.removeAttribute(FORM);
                // VB CPButton.OnClick：更新件数 > 0 なら変更フラグを OFF（InitChangeStatus）
                session.removeAttribute(CHANGE_STATUS);
                rotate(session, SCREEN);
                session.setAttribute("mcm2004u.refresh", true);
                // MSG_0008G
                ra.addFlashAttribute("message", "登録を完了しました。");
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); }
            catch (com.daifuku.mcm.exception.DataNotChangedException e) { ra.addFlashAttribute("error", e.getMessage()); }
            // 【VB準拠】明細行（製番・期間・ブランド・機器明細・点検）の LASTUPDATE_DT 不一致 → FWM_0009E。登録はロールバック済み。
            catch (com.daifuku.mcm.exception.ExclusiveControlException e) {
                logger.warn("MCM2006U 登録時の排他エラー: {}", e.getMessage());
                ra.addFlashAttribute("error", e.getMessage());
            }
            catch (org.springframework.dao.DuplicateKeyException e) {
                logger.warn("MCM2006U 登録時の一意制約違反", e);
                ra.addFlashAttribute("error", Mcm2006uInputCheck.FWM_0020);
            }
            catch (org.springframework.dao.OptimisticLockingFailureException e) {
                logger.warn("MCM2006U 登録時の排他エラー", e);
                ra.addFlashAttribute("error", Mcm2006uInputCheck.FWM_0009);
            }
            // それ以外の例外は捕捉せず GlobalExceptionHandler（システムエラー）へ委ねる。
            return "redirect:/mcm2006u";
        }
    }
    /**
     * 登録ボタン押下時、確認ダイアログ（MSG_0007）より前に行うチェック。
     * 【変換元】Mcm2006uScreen.vb UpdateButton_Click: 変更・入力・製番・期間のチェックでエラーなら
     *   確認ダイアログを出さずにエラーを表示して処理を抜ける。
     * セッションのフォームは更新せず、トークンも進めない（後続の登録送信で同じトークンを使う）。
     *
     * @return error: エラーメッセージ（なければ空文字）
     */
    @PostMapping("/precheck") @org.springframework.web.bind.annotation.ResponseBody
    public Map<String,Object> precheck(HttpServletRequest request, HttpSession session) {
        synchronized (session) {
            try {
                service.checkForSave(copy(input(request, session, true)));
                return Map.of("error", "");
            } catch (IllegalStateException | com.daifuku.mcm.exception.DataNotChangedException e) {
                var result = new java.util.HashMap<String,Object>();
                result.put("error", e.getMessage());
                // 【差分一覧 通番1918・VB準拠】CPValidateUtilty.ValidateAuto：エラーの欄へフォーカスを移し、テキストボックスは DB の元の値に戻す。
                //   グリッドのセル（CPDataGridView.Validate）はセルを選ぶだけで値は戻さない。
                if (e instanceof Mcm2006uInputCheck.FieldError fe && fe.getField() != null) {
                    result.put("field", fe.getField());
                    if (session.getAttribute(FORM) instanceof Mcm2006uForm saved) {
                        String restore = restoreValue(saved, fe.getField());
                        if (restore != null) result.put("restore", restore);
                    }
                }
                return result;
            }
        }
    }
    /** 【差分一覧 通番1918】テキストボックスの DB の元の値（ValidateAuto の GetOrginalValue。無ければ空）。グリッドのセルは null。 */
    private static String restoreValue(Mcm2006uForm form, String field) {
        if (field.startsWith("contract.")) {
            String v = com.daifuku.mcm.common.Mcm2006uFields.originalText(form, field.substring("contract.".length()));
            return v == null ? "" : v;
        }
        String key = switch (field) {
            case "keiyakujikantai" -> "KEIYAKUJIKANTAI";
            case "hosyuGkin" -> "HOSYU_GKIN";
            case "iraitantoNk" -> "IRAITANTO_NK";
            case "biko" -> "BIKO";
            case "kaisiDt" -> "KAISI_DT";
            case "syuryoDt" -> "SYURYO_DT";
            default -> null;
        };
        if (key == null || form.getSelectedTab() == null) return null;
        String v = form.getSelectedTab().getExtra().get(key);
        return v == null ? "" : v;
    }
    /**
     * 【差分一覧 通番1915・VB準拠】欄を離れたとき・セルを確定したときの標準入力チェック（CPTextBox_Leave・CellValueChanged）。
     * セッションのフォームは読まず、書き換えない。エラーなら画面が入力前の値に戻す。
     *
     * @return error: エラーメッセージ（なければ空文字）
     */
    @PostMapping("/field-check") @org.springframework.web.bind.annotation.ResponseBody
    public Map<String,Object> fieldCheck(@RequestParam String name, @RequestParam(required = false) String value) {
        String error = Mcm2006uInputCheck.fieldError(name, value == null ? "" : value);
        return Map.of("error", error == null ? "" : error);
    }
    /**
     * 変更ボタン押下時、MSG_0117（過去日の確認）より前に行うチェック。
     * 【変換元】Mcm2006uTabControl.vb HenkoButton_Click: MSG_0118 → FWM_0001 / FWM_0006 / MSG_0076 → MSG_0117 の順。
     * セッションのフォームは更新せず、トークンも進めない。
     *
     * @return error: エラーメッセージ（なければ空文字）、past: 変更摘要開始日が当日より前か（MSG_0117 の要否）
     */
    @PostMapping("/change-check") @org.springframework.web.bind.annotation.ResponseBody
    public Map<String,Object> changeCheck(HttpServletRequest request, HttpSession session) {
        synchronized (session) {
            try {
                var form = input(request, session);
                var tab = form.getSelectedTab();
                if (!canChange(form, session)) throw new IllegalStateException(DENIED);
                var start = service.checkChangeStart(form, tab, request.getParameter("changeStart"));
                // VB: IsCheckRelation(システム日付, 変更摘要開始日) = False（当日より前）のとき MSG_0117
                return Map.of("error", "", "past", start.isBefore(java.time.LocalDate.now()));
            } catch (IllegalStateException e) {
                return Map.of("error", e.getMessage(), "past", false);
            }
        }
    }
    /**
     * 「戻る」「閉じる」押下時の変更有無の問い合わせ。
     * 【変換元】CPBaseForm.vb CheckChangeStatus / Mcm2006uScreen.vb checkChangedStatus
     * セッションのフォームは更新せず、トークンも進めない（/precheck と同じ扱い）。
     * ※ 画面（mcm2006u.js）は変更フラグ（CHANGE_STATUS／hidden changeStatus）で判定するようになったため、現在は呼び出していない。
     *
     * @return changed: 未保存の変更がある場合 true
     */
    @PostMapping("/discard-check") @org.springframework.web.bind.annotation.ResponseBody
    public Map<String,Object> discardCheck(HttpServletRequest request, HttpSession session) {
        synchronized (session) {
            try {
                var form = input(request, session);
                boolean changed = Mcm2006uInputCheck.changed(form)
                    || form.getKikanTabs().stream().anyMatch(Mcm2006uInputCheck::changed);
                return Map.of("changed", changed);
            } catch (IllegalStateException e) {
                // 読取専用・セッション切れなどは変更なしとして扱い、画面を閉じられるようにする。
                return Map.of("changed", false);
            }
        }
    }
    /** 変更摘要開始日・変更ボタンが使えるか（画面の canChange と同じ条件）。【差分一覧 通番395】 */
    private boolean canChange(Mcm2006uForm form, HttpSession session) {
        return isLatestTab(form) && service.canChangeTab(form, form.getSelectedTab(), service.isUnlocked(form, session));
    }
    /** 選択中のタブが最新のタブか。VB は最新タブだけ変更ボタンを有効にする。 */
    private boolean isLatestTab(Mcm2006uForm form) {
        // VB SearchKeiykuLink：最新タブ（取得順 UK_KIKAN_ID, KAISI_DT, SYURYO_DT, YUKO_FLG DESC の最後）以外は HenkoButton.Enabled = False
        var latest = service.latestTab(form.getKikanTabs());
        return latest != null && form.getSelectedTab() == latest;
    }
    /** VB CPSettingInfo.GetUserInfo.UserName（担当者名）。取得できない場合はログインID。 */
    private String loginUserName(HttpSession session) {
        // 【不具合修正 通番3】作成者・更新者に登録する担当者名は共通処理（LoginUserNames）から取得する（取得順・結果は従来と同じ）。
        return com.daifuku.mcm.common.LoginUserNames.of(session);
    }

    @PostMapping("/tab")
    public String tab(@RequestParam int tabIndex,HttpServletRequest request,HttpSession session,RedirectAttributes ra) {
        synchronized(session) {
            try {
                var form=input(request,session);
                if(tabIndex<0 || tabIndex>=form.getKikanTabs().size())throw new IllegalStateException(EXPIRED);
                form.setSelectedKikanId(form.getKikanTabs().get(tabIndex).getUkKikanId());
                var selected=form.getSelectedTab();
                form.setNonyubusyoNk(selected.getNonyubusyoNk());form.setNonyutantosyaNk(selected.getNonyutantosyaNk());
                form.setNonyutelNo(selected.getNonyutelNo());form.setNonyufaxNo(selected.getNonyufaxNo());
                session.setAttribute(FORM,form);rotate(session,SCREEN);
            }catch(IllegalStateException ex){ra.addFlashAttribute("error",ex.getMessage());}
            return "redirect:/mcm2006u";
        }
    }
    @PostMapping("/change")
    public String change(HttpServletRequest request, HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            try {
                var form = input(request, session);
                var tab = form.getSelectedTab();
                if (!canChange(form, session)) throw new IllegalStateException(DENIED);
                // VB Mcm2006uTabControl.HenkoButton_Click の各種チェック（FWM_0001 / FWM_0006 / MSG_0076）。
                prepareChange(request, session, form, tab, false);
                return "redirect:/mcm2007u";
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/mcm2006u"; }
        }
    }
    /**
     * 変更ボタン（別タブ表示）。
     * 【変換元】Mcm2006uScreen.vb TabHenkoButtonClick → MyBase.AddFormDisplay(MCM2007U)：
     *   別フォームで MCM2007U を開き、MCM2006U はそのまま残す。MCM2007U2 の「適用」で
     *   CloseAndSendDataToBaseForm により別フォームを閉じ、MCM2006U（CalledFromForwardScreen）へ結果を渡す。
     * @return ok=true と別タブで開く url、またはエラー（ok=false, message）
     */
    @PostMapping("/change/window") @org.springframework.web.bind.annotation.ResponseBody
    public Map<String,Object> changeWindow(HttpServletRequest request, HttpSession session) {
        synchronized (session) {
            try {
                var form = input(request, session);
                var tab = form.getSelectedTab();
                if (!canChange(form, session)) throw new IllegalStateException(DENIED);
                prepareChange(request, session, form, tab, true);
                return Map.of("ok", true, "url", "/mcm2007u");
            } catch (IllegalStateException e) {
                return Map.of("ok", false, "message", e.getMessage());
            }
        }
    }
    /**
     * 納入先コードのリンク。
     * 【変換元】Mcm2006uTabControl.vb NONYUSAKI_CDTextBox_Click：
     *   McmGetNewDataUtility.getPlantJoho(PlantId) の納入先IDで、同じフォームに MCM0011U を表示する（DisplayScreen）。
     *   VB は MCM2006U の画面（入力中の内容）を残したまま遷移し、MCM0011U の「戻る」で MCM2006U に戻る。
     *   Web 版は入力中の内容をセッションの画面状態へ保存してから MCM0011U へ遷移し、戻り先を /mcm2006u にする。
     */
    @PostMapping("/link/mcm0011u")
    public String linkMcm0011u(HttpServletRequest request, HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            try {
                if (!(session.getAttribute(FORM) instanceof Mcm2006uForm saved)) throw new IllegalStateException(EXPIRED);
                Mcm2006uForm current = saved;
                // 編集可能な画面だけ入力中の内容を保存する（参照のみの画面は保存する入力がない）。
                if (!readOnly(saved, session)) { current = input(request, session); session.setAttribute(FORM, current); }
                else check(session, SCREEN, request);
                if (current.getPlantId() == null) throw new IllegalStateException(EXPIRED);
                Integer nonyusakiId = lookup.getPlantInfo(current.getPlantId().toPlainString()).getNonyusakiId();
                if (nonyusakiId == null || nonyusakiId == 0) throw new IllegalStateException(EXPIRED);
                // VB：MCM0011U の「戻る」は ReturnToPreviousScreen → DisplayScreen(MCM2006U) で再表示し、
                //   DisplayScreen 302行の InitChangeStatus で変更フラグが OFF になる。
                session.removeAttribute(CHANGE_STATUS);
                rotate(session, SCREEN);
                // 【差分一覧 通番397】MCM0011U の「戻る」でこのタブの MCM2006U に戻る（キー wk を付ける）
                String back = request.getAttribute(Works.REQUEST_KEY) instanceof String wk ? "/mcm2006u?wk=" + wk : "/mcm2006u";
                return "redirect:/mcm0011u?nonyusakiId=" + nonyusakiId + "&returnUrl="
                    + java.net.URLEncoder.encode(back, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IllegalStateException e) { ra.addFlashAttribute("error", e.getMessage()); return "redirect:/mcm2006u"; }
        }
    }
    /** VB Mcm2006uTabControl.HenkoButton_Click の各種チェック（FWM_0001 / FWM_0006 / MSG_0076）と MCM2007U への受け渡し。 */
    private void prepareChange(HttpServletRequest request, HttpSession session, Mcm2006uForm form,
                               Mcm2006uForm.KikanTabForm tab, boolean childWindow) {
        var start = service.checkChangeStart(form, tab, request.getParameter("changeStart"));
        // VB: 変更ボタンの MCM2007U は別フォーム（AddFormDisplay）のため、呼出元フォームの履歴（契約作成の 2007U→2007U2）は残る。
        // Web 版は 2007U の画面状態を同じセッション属性で持つので、変更用の 2007U で上書きされる前に退避する（「戻る」で復元）。
        if (Boolean.TRUE.equals(session.getAttribute("mcm2006u.backTo2007u2"))
                && session.getAttribute(HISTORY_2007U) == null && session.getAttribute("MCM2007U_FORM") != null) {
            var saved = new java.util.HashMap<String, Object>();
            for (String key : HISTORY_2007U_KEYS) saved.put(key, session.getAttribute(key));
            session.setAttribute(HISTORY_2007U, saved);
        }
        session.setAttribute(FORM, form);
        session.removeAttribute("MCM2007U_FORM"); session.removeAttribute("MCM2007U_STEP1_FORM");
        session.removeAttribute("mcm2007u.from2004"); session.removeAttribute("mcm2007u.from2004Cancel");
        session.setAttribute("mcm2007u.changeStart", format(start));
        if (childWindow) session.setAttribute("mcm2007u.childWindow", Boolean.TRUE);
        else session.removeAttribute("mcm2007u.childWindow");
    }
    private Mcm2006uForm input(HttpServletRequest request, HttpSession session) { return input(request, session, false); }
    /** @param saving 登録時は、期間項目を型変換前に VB の標準入力チェックで検査する。 */
    private Mcm2006uForm input(HttpServletRequest request, HttpSession session, boolean saving) {
        check(session, SCREEN, request);
        if (!(session.getAttribute(FORM) instanceof Mcm2006uForm saved)) throw new IllegalStateException(EXPIRED);
        if (readOnly(saved, session)) throw new IllegalStateException(DENIED);
        // 利用者の操作で立った変更フラグを、タブ切替・行削除・期間確認・登録などのサーバー往復をまたいで保持する
        rememberChangeStatus(request, session);
        var form = copy(saved);
        bind(request, form, "nonyubusyoNk", "nonyutantosyaNk", "nonyutelNo", "nonyufaxNo");
        var tab = form.getSelectedTab();
        boolean unlocked=service.isUnlocked(form,session);
        boolean periodEditable = !service.isPeriodReadOnly(form, tab, unlocked);
        if (periodEditable) {
            String index = request.getParameter("selectedIndex");
            if (index == null || !index.equals(String.valueOf(form.getKikanTabs().indexOf(tab)))) throw new IllegalStateException(EXPIRED);
            if (saving) Mcm2006uInputCheck.periodInput(request, unlocked);
            bind(request, tab, "biko", "hosyuhoho", "keiyakujikantai", "iraitenpoId", "iraitantoNk");
            // 【差分一覧 通番1886・1903・VB準拠】合計金額は書式 C0（「¥1,234」）で表示し、確定のときに IsNumeric の読み方で数に戻す。
            //   DataBinder の BigDecimal 変換は「¥」「,」を読めないため、ここで変換する。空は空（NULL）のまま。
            String amount = request.getParameter("hosyuGkin");
            if (amount != null) {
                if (amount.trim().isEmpty()) tab.setHosyuGkin(null);
                else {
                    var number = Mcm2006uInputCheck.vbNumeric(amount);
                    if (number == null) throw new IllegalStateException("入力内容を確認してください。");
                    tab.setHosyuGkin(number);
                }
            }
            tab.setNonyubusyoNk(form.getNonyubusyoNk());tab.setNonyutantosyaNk(form.getNonyutantosyaNk());
            tab.setNonyutelNo(form.getNonyutelNo());tab.setNonyufaxNo(form.getNonyufaxNo());
        }
        request.setAttribute(PERIOD_NOTICES, service.adjustPeriodDates(form,request.getParameter("kaisiDt"),request.getParameter("syuryoDt"),unlocked));
        com.daifuku.mcm.common.Mcm2006uFields.bind(request,form,periodEditable);
        return form;
    }
    /** VBに行追加ボタンは無く、グリッド末尾の新規行（AllowUserToAddRows）で追加する。ここは行削除だけを扱う。 */
    @PostMapping("/rows") public String rows(@RequestParam String table,@RequestParam String operation,@RequestParam(required=false) Integer rowIndex,HttpServletRequest request,HttpSession session,RedirectAttributes ra){synchronized(session){try{
        var form=input(request,session);var tab=form.getSelectedTab();
        if(!java.util.Set.of("seiban","inspection").contains(table)||!operation.equals("remove"))throw new IllegalStateException(EXPIRED);
        if(table.equals("inspection")&&service.isPeriodReadOnly(form,tab,service.isUnlocked(form,session)))throw new IllegalStateException(DENIED);
        if(rowIndex==null||rowIndex<0)throw new IllegalStateException("削除する行を選択してください。");
        if(table.equals("seiban")){if(rowIndex>=form.getSeibanRows().size())throw new IllegalStateException(EXPIRED);form.getSeibanRows().get(rowIndex).setRemoved(true);}
        else{if(rowIndex>=tab.getTenkenRows().size())throw new IllegalStateException(EXPIRED);tab.getTenkenRows().get(rowIndex).setRemoved(true);}
        // VB CPButtonDataGridViewRemoveRows：行を削除したら変更フラグを ON（SetChangeStatus）
        session.setAttribute(CHANGE_STATUS,Boolean.TRUE);
        session.setAttribute(FORM,form);rotate(session,SCREEN);
    }catch(IllegalStateException ex){ra.addFlashAttribute("error",ex.getMessage());}return "redirect:/mcm2006u";}}
    private boolean readOnly(Mcm2006uForm f, HttpSession s) {
        // 【差分一覧 通番395・VB準拠】画面全体を読取専用にするのは権限（参照）だけ。状態（破棄・解約）は期間タブの中だけ（isPeriodReadOnly）。
        return !update(s,"MCM2006U",hasUpdateAuthority(),()->permissions.getAuthority(getLoginUserId(),"MCM2006U"));
    }
    @GetMapping("/back")
    public String back(HttpSession session) {
        synchronized (session) {
            String destination = "/mcm3007u".equals(session.getAttribute("mcm2006u.returnTo")) ? "/mcm3007u" : "/mcm2004u";
            // 変更ボタン（MCM2007U）の前に退避した契約作成の 2007U/2007U2 の状態を戻す。
            if (session.getAttribute(HISTORY_2007U) instanceof Map<?,?> saved) {
                for (String key : HISTORY_2007U_KEYS) {
                    Object value = saved.get(key);
                    if (value == null) session.removeAttribute(key); else session.setAttribute(key, value);
                }
                session.removeAttribute(HISTORY_2007U);
            }
            boolean to2007u2 = Boolean.TRUE.equals(session.getAttribute("mcm2006u.backTo2007u2"))
                && session.getAttribute("mcm2007u.parentBefore") instanceof Mcm2006uForm
                && session.getAttribute("MCM2007U_FORM") != null && session.getAttribute("MCM2007U_STEP1_FORM") != null;
            service.clearUnlock(session);session.removeAttribute(FORM);
            session.removeAttribute("mcm2006u.ukKeiyakuId"); session.removeAttribute("mcm2006u.pendingKikan");
            session.removeAttribute("mcm2006u.backTo2007u2");
            session.removeAttribute(CHANGE_STATUS);
            rotate(session, SCREEN);
            if (to2007u2) {
                // VB CPBaseForm.ReturnToPreviousScreen：契約作成（2004U/3007U → 2007U → 2007U2 → 適用）で表示した MCM2006U の
                // 「戻る」は、履歴の MCM2007U2 を再表示（Redraw）する。MCM2006U は破棄し、2007U の呼出元情報を適用前に戻す。
                session.setAttribute(FORM, session.getAttribute("mcm2007u.parentBefore"));
                session.removeAttribute("mcm2007u.parentBefore");
                session.setAttribute("mcm2007u.parentToken", token(session, SCREEN));
                return "redirect:/mcm2007u/step2";
            }
            return "redirect:" + destination;
        }
    }
    /** VBヘッダー右の「閉じる」。MCM2003Uと同じく画面状態を破棄してメニューへ戻る（左の「戻る」は呼出元へ）。 */
    @GetMapping("/close")
    public String close(HttpSession session) {
        synchronized (session) {
            service.clearUnlock(session);session.removeAttribute(FORM);
            session.removeAttribute("mcm2006u.ukKeiyakuId"); session.removeAttribute("mcm2006u.pendingKikan");
            session.removeAttribute("mcm2006u.returnTo"); session.removeAttribute("mcm2006u.backTo2007u2");
            session.removeAttribute(HISTORY_2007U);
            session.removeAttribute(CHANGE_STATUS);
            rotate(session, SCREEN);
            return "redirect:/menu";
        }
    }
    @Override protected String getScreenTitle() { return "ユーザ契約内容"; }
    @Override protected String getFunctionId() { return "MCM2006U"; }

    /**
     * 【差分一覧 通番397・396・VB準拠】MCM2006U の作業中データ（ブラウザのタブごとのキー wk ごと）。
     *   VB はフォーム（ウィンドウ）ごとに画面の状態を持つため、2つの契約を別の窓で開いても互いに影響しない。
     *   Web 版は従来どおりセッションの属性（KEYS）で処理し、要求ごとにキーの作業中データをセッションの属性へ戻し（enter）、
     *   処理の後にキーの作業中データへ写す（leave）。MCM2007U の Works（通番303・407）と同じ作り。
     *   セッションの属性名 mcm2006uWorks は「mcm2006u.」で始めない（MCM2004U・MCM3007U が「mcm2006u.」で始まる属性を消すため）。
     */
    static final class Works implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        static final String ATTR = "mcm2006uWorks";
        /** 要求の中で使う今のキー（リクエストの属性） */
        static final String REQUEST_KEY = "mcm2006uWk";
        /** MCM2007U の作業中データに持たせる呼出元 MCM2006U のキー（Mcm2007uController.Works.KEYS に含める） */
        static final String PARENT_ATTR = "mcm2007u.parentWk";
        /** 1つのセッションで持つ作業中データ（タブ）の数の上限（MCM2007U と同じ）。超えたら古いものから捨てる */
        static final int MAX_WORKS = 10;
        static final java.util.List<String> KEYS = java.util.List.of(
            FORM, "mcm2006u.ukKeiyakuId", "mcm2006u.seniMotoKbn", "mcm2006u.returnTo", "mcm2006u.from2004",
            "mcm2006u.backTo2007u2", HISTORY_2007U, CHANGE_STATUS, "mcm2006u.pendingKikan", "mcm2006u.adminUnlock",
            SCREEN + ".workflowToken");
        private final java.util.LinkedHashMap<String, java.util.HashMap<String, Object>> entries = new java.util.LinkedHashMap<>();
        private Works() { }
        static boolean validKey(String key) { return key != null && key.matches("[0-9A-Za-z-]{1,64}"); }
        private static Works get(HttpSession s) {
            if (s.getAttribute(ATTR) instanceof Works w) return w;
            var w = new Works(); s.setAttribute(ATTR, w); return w;
        }
        static boolean known(HttpSession s, String key) {
            return validKey(key) && s.getAttribute(ATTR) instanceof Works w && w.entries.containsKey(key);
        }
        /** キーの作業中データをセッションの属性へ戻す */
        static void enter(HttpSession s, String key) {
            var values = get(s).entries.get(key);
            for (String name : KEYS) { Object v = values.get(name); if (v == null) s.removeAttribute(name); else s.setAttribute(name, v); }
        }
        /** セッションの MCM2006U の状態を消す（期限切れのキー：別のタブの状態で処理しない） */
        static void clearState(HttpSession s) { for (String name : KEYS) s.removeAttribute(name); }
        /** 処理の後のセッションの属性をキーの作業中データへ写す。画面を閉じた（戻る・閉じる）場合は捨てる */
        static void leave(HttpSession s, String key) {
            var w = get(s);
            if (s.getAttribute(FORM) == null && s.getAttribute("mcm2006u.ukKeiyakuId") == null) { w.entries.remove(key); s.setAttribute(ATTR, w); return; }
            var values = w.entries.remove(key);
            if (values == null) values = new java.util.HashMap<>();
            values.clear();
            for (String name : KEYS) { Object v = s.getAttribute(name); if (v != null) values.put(name, v); }
            w.entries.put(key, values); // 最後に使ったものを末尾へ（古いものから捨てる）
            while (w.entries.size() > MAX_WORKS) w.entries.remove(w.entries.keySet().iterator().next());
            s.setAttribute(ATTR, w);
        }
    }

    /**
     * 【差分一覧 通番397】/mcm2006u と /mcm2007u の要求を、呼出元のタブの MCM2006U の作業中データで処理する。
     *   /mcm2006u：パラメータ wk のキー（無ければ新しいキー。入口の 2004U・3007U・2007U 適用からの表示）。
     *   /mcm2007u：MCM2007U のキー wk に記録した呼出元のキー、または入口のパラメータ pwk（変更ボタン）。
     *   リダイレクト先が /mcm2006u ならキーを wk で、MCM2006U から /mcm2007u へなら pwk で付ける。
     *   要求の間はセッションの排他（WebUtils.getSessionMutex）を持ち、他の要求の作業中データと混ざらないようにする。
     */
    @org.springframework.stereotype.Component
    static class WorksFilter extends org.springframework.web.filter.OncePerRequestFilter {
        private static boolean under(String path, String base) {
            return path.equals(base) || path.startsWith(base + "/");
        }
        private static String path(HttpServletRequest r) { return r.getRequestURI().substring(r.getContextPath().length()); }
        private static boolean hasParam(String url, String name) { return java.util.regex.Pattern.compile("[?&]" + name + "=").matcher(url).find(); }
        @Override protected boolean shouldNotFilter(HttpServletRequest request) {
            String p = path(request);
            return !(under(p, "/mcm2006u") || under(p, "/mcm2007u"));
        }
        @Override protected void doFilterInternal(HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response,
                                                  jakarta.servlet.FilterChain chain) throws jakarta.servlet.ServletException, java.io.IOException {
            HttpSession session = request.getSession(false);
            if (session == null) { chain.doFilter(request, response); return; }
            synchronized (org.springframework.web.util.WebUtils.getSessionMutex(session)) {
                boolean own = under(path(request), "/mcm2006u");
                String key;
                if (own) {
                    String wk = request.getParameter("wk");
                    if (Works.known(session, wk)) { Works.enter(session, wk); key = wk; }
                    else {
                        // キーが無いのは入口からの表示。キーがあるのに見つからない（古いタブ）は、別のタブの状態で処理しない
                        if (wk != null) Works.clearState(session);
                        key = java.util.UUID.randomUUID().toString();
                    }
                } else {
                    String wk = request.getParameter("wk"), pwk = request.getParameter("pwk"), parent;
                    if (Mcm2007uController.Works.validKey(wk)) parent = Mcm2007uController.Works.parentKey(session, wk);
                    else {
                        // MCM2007U の入口：変更ボタン（pwk あり）か、契約作成（pwk なし）。前に開いた画面の呼出元を持ち込まない
                        parent = Works.validKey(pwk) ? pwk : null;
                        if (parent == null) session.removeAttribute(Works.PARENT_ATTR); else session.setAttribute(Works.PARENT_ATTR, parent);
                    }
                    if (parent != null && Works.known(session, parent)) { Works.enter(session, parent); key = parent; }
                    else {
                        // 呼出元のタブが閉じられている：別のタブの MCM2006U へ結果を渡さない（適用は世代の不一致で止まる）
                        if (parent != null) Works.clearState(session);
                        key = null;
                    }
                }
                request.setAttribute(Works.REQUEST_KEY, key);
                final String current = key;
                var wrapped = new jakarta.servlet.http.HttpServletResponseWrapper(response) {
                    @Override public void sendRedirect(String location) throws java.io.IOException {
                        super.sendRedirect(withKey(request, location, current, own));
                    }
                };
                try { chain.doFilter(request, wrapped); }
                finally { if (key != null) Works.leave(session, key); }
            }
        }
        private static String withKey(HttpServletRequest request, String location, String key, boolean own) {
            if (key == null || location == null) return location;
            int scheme = location.indexOf("://");
            int start = scheme < 0 ? 0 : location.indexOf('/', scheme + 3);
            if (start < 0) return location;
            String target = location.substring(start).split("[?#]", 2)[0];
            String ctx = request.getContextPath();
            if (!ctx.isEmpty() && target.startsWith(ctx)) target = target.substring(ctx.length());
            String sep = location.contains("?") ? "&" : "?";
            if (under(target, "/mcm2006u") && !hasParam(location, "wk")) return location + sep + "wk=" + key;
            if (own && under(target, "/mcm2007u") && !hasParam(location, "wk") && !hasParam(location, "pwk")) return location + sep + "pwk=" + key;
            return location;
        }
    }
}
