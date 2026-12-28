package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.exception.AuthorityException;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.InputCheckException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm3005uForm;
import com.daifuku.mcm.form.Mcm3005uForm.TenpuRowForm;
import com.daifuku.mcm.service.Mcm3005uAttachmentService;
import com.daifuku.mcm.service.Mcm3005uService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 【変換元】Mcm3005uScreen.vb
 * MCM3005U 作業予定登録コントローラ。
 *
 * <table>
 *   <tr><th>VB</th><th>Web</th></tr>
 *   <tr><td>Mcm3005uScreen_Load / Search</td><td>GET /mcm3005u</td></tr>
 *   <tr><td>UpdateButton_Click（確認前チェック）</td><td>POST /mcm3005u/validate（JSON）</td></tr>
 *   <tr><td>UpdateButton_Click（登録・削除）</td><td>POST /mcm3005u/save（PRG）</td></tr>
 *   <tr><td>FileUpdateButton_Click</td><td>POST /mcm3005u/tenpu/add（JSON）</td></tr>
 *   <tr><td>FileDelButton_Click</td><td>POST /mcm3005u/tenpu/delete（JSON）</td></tr>
 *   <tr><td>CellContentClick（ファイル名リンク）</td><td>GET /mcm3005u/tenpu/check → /tenpu/download</td></tr>
 * </table>
 *
 * 起動経路:
 *   ・メニュー（MCM0001U）: デリバリーなし → 新規登録モード。閉じる → /menu
 *   ・MCM3004U 登録IDリンク: MCM3005U_DELIVERY{torokuId} → 既存レコード。閉じる → /mcm3004u
 *   ・VB版同様、デリバリーの登録IDが 0 の場合は MSG_0002E を表示し登録不可とする。
 * 添付の追加・削除・参照は、未登録の入力内容を失わないよう JSON で処理する
 * （そのため JSON 系エンドポイントのみ業務例外を捕捉して JSON に変換する）。
 */
@Controller
@RequestMapping("/mcm3005u")
public class Mcm3005uController extends BaseController {

    /**
     * 【差分一覧 通番 433】編集用の情報（画面表示時の値）を、ブラウザのタブごと（編集トークンごと）に持つ場所。
     * 旧（VB）は、画面ごとに別のウィンドウで、それぞれの登録 ID・DataSet を持つため、2 つの MCM3005U を同時に使える。
     * 以前は、ログインごとに 1 組だけ持ったため、あとから開いたタブが、先のタブの情報を置き換えていた。
     * 通番 303（MCM2007U の Works）と同じ考え方で、古いものから捨てる。
     */
    private static final String STATES = "MCM3005U_STATES";
    /** タブごとの編集用の情報は、この数まで持つ（古いものから捨てる。MCM2007U の Works と同じ 10） */
    private static final int MAX_STATES = 10;
    private static final String DELIVERY = "MCM3005U_DELIVERY";
    private static final String DELIVERIES = "MCM3005U_DELIVERIES";
    private static final java.util.regex.Pattern DELIVERY_KEY = java.util.regex.Pattern.compile("^[0-9a-f]{16}$");
    /**
     * 呼び出し元（MCM3004U）から開いたことを表す、URL の指定（from=mcm3004u）。
     * 【差分一覧 通番 433】以前は、セッションに 1 つ持っていたため、別のタブをメニューから開くと、先のタブの「戻る」が消えた。
     * URL に持たせると、登録後の再表示・エラー後の再表示でも、タブごとに保たれる。
     */
    private static final String FROM_CALLER = "mcm3004u";
    private static final String MENU_URL = "/menu";
    private static final String CALLER_URL = "/mcm3004u";
    /** 登録のエラーのあとに、入力した値を戻す対象の項目（【差分一覧 通番 2195】） */
    private static final List<String> RESTORE_FIELDS =
        List.of("yoteiDt", "kanryoFlg", "naiyo", "biko", "deleteFlg", "tenpuIds", "tenpuBikos");

    /** MSG_0002E */
    private static final String MSG_NOT_FOUND = "検索結果が1件も存在しません。";
    /** MSG_0008G */
    private static final String MSG_SAVED = "登録を完了しました。";
    /** MSG_0072G */
    private static final String MSG_FILE_ADDED = "ファイルの追加を完了しました。";
    /** MSG_0073G */
    private static final String MSG_FILE_DELETED = "ファイルの削除を完了しました。";
    /** FWM_0017E */
    private static final String MSG_NO_ROW = "行が選択されていません。";
    /** 物理ファイルを削除できなかった（使用中・権限など）。VB 版は OS の例外のメッセージを表示する。 */
    private static final String MSG_FILE_NOT_DELETED = "ファイルを削除できませんでした。使用中、または権限を確認してください。";
    private static final String MSG_TOKEN = "画面の情報が更新されています。開き直してください。";
    private static final String MSG_AUTHORITY = "権限がないため実行できません。";

    @Autowired
    private Mcm3005uService service;

    @Autowired
    private Mcm3005uAttachmentService attachments;

    /**
     * 画面から受け付ける項目を限定する（登録ID・新規区分・監査項目・排他用日時はセッション値を使う）。
     *
     * @param binder バインダ
     */
    @InitBinder("form")
    public void bindEditableFields(WebDataBinder binder) {
        binder.setAllowedFields("yoteiDt", "kanryoFlg", "naiyo", "biko", "deleteFlg", "changeStatus", "tenpuIds", "tenpuBikos");
    }

    /**
     * 初期表示。
     * 【変換元】Mcm3005uScreen_Load / Search / Create_NewRow
     *
     * @param torokuId 登録ID（登録後の再表示・MCM3004Uからの起動時）
     * @param mode     "new" = 削除後の新規モード（呼び出し元を維持する）
     * @param model    モデル
     * @param session  セッション
     * @return テンプレート名
     */
    @GetMapping
    public String index(@RequestParam(required = false) BigDecimal torokuId,
                        @RequestParam(required = false) String mode,
                        @RequestParam(required = false) String from,
                        @RequestParam(name = "fk", required = false) String fk,
                        @RequestParam(name = "dk", required = false) String dk,
                        Model model, HttpSession session) {
        synchronized (session) {
            // 【MCM3005U #1】トークン（dk）分離された受け渡しを消費する（複数タブ同時遷移時の上書き衝突防止）。
            if (dk != null) {
                Map<String, Object> tokenDelivery = takeDelivery(session, dk);
                if (tokenDelivery != null) {
                    BigDecimal id = BigDecimal.ZERO;
                    if (tokenDelivery.get("torokuId") instanceof Number n) {
                        id = new BigDecimal(n.toString());
                    }
                    String callerKey = validCallerKey(tokenDelivery.get("callerKey"));
                    return "redirect:/mcm3005u?torokuId=" + id.toPlainString() + "&from=" + FROM_CALLER
                        + (callerKey == null ? "" : "&fk=" + callerKey);
                }
            } else {
                Object delivery = session.getAttribute(DELIVERY);
                if (delivery != null) {
                    // 旧単一スロット受け渡し（後方互換）
                    session.removeAttribute(DELIVERY);
                    BigDecimal id = BigDecimal.ZERO;
                    String callerKey = null;
                    if (delivery instanceof Map<?, ?> values) {
                        if (values.get("torokuId") instanceof Number n) {
                            id = new BigDecimal(n.toString());
                        }
                        // 【差分一覧 通番 427】呼び出し元（MCM3004U）の画面の目印。「戻る」で、同じ画面へ戻すために、URL に持たせる。
                        callerKey = validCallerKey(values.get("callerKey"));
                    }
                    return "redirect:/mcm3005u?torokuId=" + id.toPlainString() + "&from=" + FROM_CALLER
                        + (callerKey == null ? "" : "&fk=" + callerKey);
                }
            }
            boolean fromCaller = FROM_CALLER.equals(from);

            Mcm3005uForm form;
            boolean found = true;
            if (torokuId == null) {
                form = service.createNew();
            } else {
                var loaded = service.load(torokuId);
                found = loaded.isPresent();
                form = loaded.orElseGet(Mcm3005uForm::new);
                if (!found && !model.containsAttribute("error")) {
                    // 【変換元】MSG_0002E 表示後、UpdateButton.Enabled = False
                    model.addAttribute("error", MSG_NOT_FOUND);
                }
            }
            String token = "";
            if (found) {
                // 【差分一覧 通番 433】開くたびに新しい編集トークンを発行し、そのタブの情報として持つ（ほかのタブの情報は、置き換えない）。
                token = UUID.randomUUID().toString();
                form.setFromCaller(fromCaller);
                form.setCallerKey(fromCaller ? validCallerKey(fk) : null);
                putState(session, token, form);
            }
            return render(form, found, token, fromCaller, model, session);
        }
    }

    private String render(Mcm3005uForm form, boolean found, String token, boolean fromCaller,
                          Model model, HttpSession session) {
        setCommonAttributes(model, session);
        // 【変換元】CPCoreUserControl.AuthorityControllComponent：MCM3005U の機能ID単位の権限が参照なら部品を非活性
        boolean canEdit = found && canUpdate(session);
        model.addAttribute("form", form);
        model.addAttribute("found", found);
        model.addAttribute("editToken", found ? token : "");
        model.addAttribute("canEdit", canEdit);
        // 【変換元】Create_NewRow：新規時は削除チェック・ファイル追加・ファイル削除を無効化
        model.addAttribute("canExisting", canEdit && !form.isNewRecord());
        // 【変換元】CPBaseForm.vb
        //   BackButton（戻る）：画面履歴がある場合のみ表示し、ReturnToPreviousScreen で呼び出し元へ戻る。
        //   CloseButton（閉じる）：Me.Close（画面を閉じてメニューへ）。
        //   MCM3004U から起動した場合のみ「戻る」→ /mcm3004u を表示する。メニュー起動時は履歴が無いため非表示。
        // 【差分一覧 通番 427】戻り先は、呼び出し元の画面の目印（fk）つき（ブラウザタブごとの MCM3004U の画面へ戻る）
        model.addAttribute("backUrl", fromCaller
            ? CALLER_URL + (form.getCallerKey() == null ? "" : "?fk=" + form.getCallerKey()) : null);
        model.addAttribute("fromCaller", fromCaller);
        model.addAttribute("closeUrl", MENU_URL);
        // 【差分一覧 通番 2195】登録のエラーのあと、入力した値を、画面に戻すための値（JSON）
        model.addAttribute("submittedJson", restoreJson(model.getAttribute("submittedValues")));
        return "mcm3005u/index";
    }

    /**
     * 登録のエラーのあと（GlobalExceptionHandler が、入力した値を flash 属性 submittedValues で渡す）、
     * 戻す対象の項目だけを JSON にする。値が無いときは null。
     */
    private static String restoreJson(Object submitted) {
        if (!(submitted instanceof Map<?, ?> values)) {
            return null;
        }
        Map<String, List<String>> picked = new LinkedHashMap<>();
        for (String name : RESTORE_FIELDS) {
            Object value = values.get(name);
            if (value instanceof String[] array) {
                picked.put(name, Arrays.asList(array));
            } else if (value instanceof List<?> list) {
                picked.put(name, list.stream().map(String::valueOf).toList());
            }
        }
        if (picked.isEmpty()) {
            return null;
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(picked);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return null;
        }
    }

    /**
     * 登録ボタン押下時の事前チェック（確認ダイアログ表示前）。
     *
     * @param form      入力値
     * @param binding   バインド結果
     * @param editToken 編集トークン
     * @param session   セッション
     * @return {"error": メッセージ（正常時は空）}
     */
    @PostMapping("/validate")
    @ResponseBody
    public Map<String, Object> validate(@ModelAttribute("form") Mcm3005uForm form, BindingResult binding,
                                        HttpServletRequest request,
                                        @RequestParam(required = false) String editToken, HttpSession session) {
        synchronized (session) {
            return json(() -> {
                // 【残課題 R-017】添付の備考にカンマがあると、Spring が分割し、添付の件数と合わなくなる。送信値をそのまま読む。
                form.setTenpuBikos(submittedTenpuBikos(request));
                prepare(form, binding, editToken, session);
                return new LinkedHashMap<>();
            });
        }
    }

    /**
     * 登録・更新・削除。
     * 【変換元】UpdateButton_Click → EnterUpDate（MSG_0008G）
     * 業務エラーは GlobalExceptionHandler が捕捉して自画面へ戻す（共通仕様4.3）。
     *
     * @param form      入力値
     * @param binding   バインド結果
     * @param editToken 編集トークン
     * @param session   セッション
     * @param ra        リダイレクト属性
     * @return リダイレクト先
     */
    @PostMapping("/save")
    public String save(@ModelAttribute("form") Mcm3005uForm form, BindingResult binding,
                       @RequestParam(required = false) String editToken,
                       HttpServletRequest request, HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            // 【残課題 R-017】添付の備考にカンマがあると、Spring が分割し、添付の件数と合わなくなる。送信値をそのまま読む。
            form.setTenpuBikos(submittedTenpuBikos(request));
            // 【差分一覧 通番 2195】登録の送信のあとに失敗（入力のエラー、DB のエラーなど）したとき、入力した値を残す。
            //   GlobalExceptionHandler が、この属性を見て、直前の画面を、入力した値つきで開き直す（MCM1005U と同じ仕組み）。
            //   排他のエラー（他のユーザが先に更新した）は、データが変わっているため、旧と同じく、最新のデータで開き直す（値は戻さない）。
            Mcm3005uForm state = editToken == null ? null : states(session).get(editToken);
            if (state != null) {
                request.setAttribute("mcmRecoveryUrl", pageUrl(state, !state.isNewRecord()));
                request.setAttribute("mcmSubmittedValues", submittedValues(request));
            }
            try {
                Mcm3005uForm original = prepare(form, binding, editToken, session);
                String redirect;
                if (form.isDeleteFlg()) {
                    service.delete(original);
                    // 【変換元】削除後は torokuId = 0 で Search() → 新規登録モード
                    redirect = "redirect:" + pageUrl(original, false, "mode=new");
                } else {
                    // 【不具合修正 通番3】作成者・更新者（CREATED_BY / LASTUPDATE_BY）は担当者名（VB: GetUpdateUser）を登録する。
                    BigDecimal id = service.save(form, original, getLoginUserNameForUpdate());
                    // 【変換元】登録後は登録IDで再検索し、削除チェック・ファイルボタンを有効化
                    redirect = "redirect:" + pageUrl(original, false, "torokuId=" + id.toPlainString());
                }
                states(session).remove(editToken);
                ra.addFlashAttribute("message", MSG_SAVED);
                return redirect;
            } catch (ExclusiveControlException ex) {
                request.removeAttribute("mcmRecoveryUrl");
                request.removeAttribute("mcmSubmittedValues");
                throw ex;
            }
        }
    }

    /**
     * この画面の URL。呼び出し元（MCM3004U）から開いた画面は、from=mcm3004u を付ける（タブごとに「戻る」を保つため）。
     *
     * @param state       編集用の情報
     * @param withId      登録 ID を付ける（登録済みの作業予定を開く）か
     * @param extraParams 追加の指定（例: mode=new）
     */
    private static String pageUrl(Mcm3005uForm state, boolean withId, String... extraParams) {
        List<String> params = new ArrayList<>();
        if (withId && state.getTorokuId() != null) {
            params.add("torokuId=" + state.getTorokuId().toPlainString());
        }
        params.addAll(Arrays.asList(extraParams));
        if (state.isFromCaller()) {
            params.add("from=" + FROM_CALLER);
            if (state.getCallerKey() != null) {
                params.add("fk=" + state.getCallerKey());
            }
        }
        return "/mcm3005u" + (params.isEmpty() ? "" : "?" + String.join("&", params));
    }

    /** 受け渡しトークン（dk）を消費して内容を返す（synchronized (session) 内で呼ぶこと）。 */
    private static Map<String, Object> takeDelivery(HttpSession session, String dk) {
        if (dk == null || !DELIVERY_KEY.matcher(dk).matches()) {
            return null;
        }
        Object raw = session.getAttribute(DELIVERIES);
        if (!(raw instanceof LinkedHashMap<?, ?> stored)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        LinkedHashMap<String, Map<String, Object>> map = (LinkedHashMap<String, Map<String, Object>>) stored;
        Map<String, Object> delivery = map.remove(dk);
        if (delivery != null) {
            session.setAttribute(DELIVERIES, map);
        }
        return delivery;
    }

    /** 呼び出し元の画面の目印として使える文字（英数字とハイフン。64 文字まで）。それ以外は、無いものとして扱う。 */
    private static final java.util.regex.Pattern CALLER_KEY = java.util.regex.Pattern.compile("^[A-Za-z0-9-]{1,64}$");

    private static String validCallerKey(Object value) {
        return value instanceof String s && CALLER_KEY.matcher(s).matches() ? s : null;
    }

    /** 送信された値のうち、エラーのあとに画面へ戻す項目（カンマで分割されない生の値）。 */
    private static Map<String, String[]> submittedValues(HttpServletRequest request) {
        Map<String, String[]> values = new LinkedHashMap<>();
        for (String name : RESTORE_FIELDS) {
            String[] array = request.getParameterValues(name);
            if (array != null) {
                values.put(name, array);
            }
        }
        return values;
    }

    /**
     * ファイル追加。
     * 【変換元】FileUpdateButton_Click
     *
     * @param file      アップロードファイル
     * @param editToken 編集トークン
     * @param request   リクエスト（画面にある添付の備考 tenpuIds・tenpuBikos を、カンマで分割せずに読む）
     * @param session   セッション
     * @return {"message", "row"} または {"error"}
     */
    @PostMapping("/tenpu/add")
    @ResponseBody
    public Map<String, Object> addTenpu(@RequestParam(required = false) MultipartFile file,
                                        @RequestParam(required = false) String editToken,
                                        HttpServletRequest request, HttpSession session) {
        synchronized (session) {
            return json(() -> {
                Mcm3005uForm original = existingOriginal(editToken, session);
                // 【不具合修正 通番3】添付の作成者・更新者は担当者名（VB: GetUpdateUser）を登録する。
                // 【変換元】差分一覧 通番 434：画面で直した添付の備考も、ファイルの追加と同時に DB へ書く（VB: UpdateAll(MCM_MO_TENPU)）。
                var addResult = service.addTenpu(original, file, submittedTenpuIds(request),
                    submittedTenpuBikos(request), getLoginUserNameForUpdate());
                applyUpdatedTenpu(original, addResult.updatedRows());
                TenpuRowForm row = addResult.added();
                List<TenpuRowForm> list = new ArrayList<>(original.getTenpuList());
                list.add(row);
                original.setTenpuList(list);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("message", MSG_FILE_ADDED);
                result.put("tenpuId", row.getTenpuId().toPlainString());
                result.put("tenpufileNk", row.getTenpufileNk());
                return result;
            });
        }
    }

    /**
     * ファイル削除。
     * 【変換元】FileDelButton_Click（未選択時 FWM_0017E）
     *
     * @param tenpuId   添付ID
     * @param editToken 編集トークン
     * @param request   リクエスト（画面にある添付の備考 tenpuIds・tenpuBikos を、カンマで分割せずに読む）
     * @param session   セッション
     * @return {"message"} または {"error"}。物理ファイルを削除できなかったときは {"message", "warning"}
     */
    @PostMapping("/tenpu/delete")
    @ResponseBody
    public Map<String, Object> deleteTenpu(@RequestParam(required = false) BigDecimal tenpuId,
                                           @RequestParam(required = false) String editToken,
                                           HttpServletRequest request, HttpSession session) {
        synchronized (session) {
            return json(() -> {
                Mcm3005uForm original = existingOriginal(editToken, session);
                if (tenpuId == null) {
                    throw new InputCheckException(MSG_NO_ROW);
                }
                boolean onScreen = original.getTenpuList().stream()
                    .anyMatch(r -> r.getTenpuId().compareTo(tenpuId) == 0);
                if (!onScreen) {
                    throw new InputCheckException(Mcm3005uService.MSG_INVALID);
                }
                // 【変換元】差分一覧 通番 434：画面で直した、ほかの添付の備考も、ファイルの削除と同時に DB へ書く（VB: UpdateAll(MCM_MO_TENPU)）。
                var deleted = service.deleteTenpu(original, tenpuId, submittedTenpuIds(request),
                    submittedTenpuBikos(request), getLoginUserNameForUpdate());
                applyUpdatedTenpu(original, deleted.updatedRows());
                List<TenpuRowForm> list = new ArrayList<>(original.getTenpuList());
                list.removeIf(r -> r.getTenpuId().compareTo(tenpuId) == 0);
                original.setTenpuList(list);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("message", MSG_FILE_DELETED);
                if (deleted.deletion().isFailed()) {
                    // 【変換元】差分一覧 通番 2199：物理ファイルを削除できなかったことを利用者に伝える
                    // （DB の行は削除済み。画面の行も消す。VB: DeleteFile が例外のメッセージを表示する）。
                    result.put("warning", MSG_FILE_NOT_DELETED);
                }
                return result;
            });
        }
    }

    /**
     * ファイル名リンク押下時の存在確認（存在しない場合は画面上にMSG_0109Eを出すため、先にJSONで確認する）。
     *
     * @param tenpuId 添付ID
     * @param session セッション
     * @return {"error": メッセージ（正常時は空）}
     */
    @GetMapping("/tenpu/check")
    @ResponseBody
    public Map<String, Object> checkTenpu(@RequestParam(required = false) BigDecimal tenpuId,
                                          @RequestParam(required = false) String editToken, HttpSession session) {
        synchronized (session) {
            return json(() -> {
                attachments.resolve(displayedTorokuId(editToken, session), requireTenpuId(tenpuId));
                return new LinkedHashMap<>();
            });
        }
    }

    /**
     * 添付ファイルのダウンロード。
     * 【変換元】McmFileOpenUtility.Start(directory)（Web版はブラウザでダウンロードして開く）
     *
     * @param tenpuId 添付ID
     * @param session セッション
     * @return ファイル
     * @throws IOException ファイル読込失敗時
     */
    @GetMapping("/tenpu/download")
    public ResponseEntity<Resource> downloadTenpu(@RequestParam(required = false) BigDecimal tenpuId,
                                                  @RequestParam(required = false) String editToken,
                                                  HttpSession session) throws IOException {
        if (!canView(session)) {
            throw new AuthorityException(MSG_AUTHORITY);
        }
        BigDecimal torokuId;
        synchronized (session) {
            torokuId = displayedTorokuId(editToken, session);
        }
        var file = attachments.resolve(torokuId, requireTenpuId(tenpuId));
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(file.row().getTenpufileNk(), StandardCharsets.UTF_8).build().toString())
            .contentLength(Files.size(file.path()))
            .body(new FileSystemResource(file.path()));
    }

    // =====================================================================
    // 内部処理
    // =====================================================================

    /** 画面表示時の値を取得し、送信値の検証を行う。 */
    private Mcm3005uForm prepare(Mcm3005uForm form, BindingResult binding, String token, HttpSession session) {
        requireUpdate(session);
        Mcm3005uForm original = original(token, session);
        if (binding.hasErrors()) {
            throw new InputCheckException(Mcm3005uService.MSG_INVALID);
        }
        form.setTorokuId(original.getTorokuId());
        form.setNewRecord(original.isNewRecord());
        if (form.isDeleteFlg()) {
            // VB版は新規時に削除チェックボックスを無効化しているため、新規＋削除は改ざんとみなす。
            if (original.isNewRecord()) {
                throw new InputCheckException(Mcm3005uService.MSG_INVALID);
            }
            service.validateDelete(original.getTorokuId());
        } else {
            service.validate(form, original);
        }
        return original;
    }

    /** 編集トークンに対応する、そのタブの画面表示時の値。無い（古いものとして捨てた、セッションが変わった）場合は排他エラー。 */
    private Mcm3005uForm original(String token, HttpSession session) {
        Mcm3005uForm original = token == null ? null : states(session).get(token);
        if (original == null) {
            throw new ExclusiveControlException(MSG_TOKEN);
        }
        return original;
    }

    /** タブごとの編集用の情報（編集トークン → 画面表示時の値）。セッションに 1 つ。 */
    private static Map<String, Mcm3005uForm> states(HttpSession session) {
        if (session.getAttribute(STATES) instanceof LinkedHashMap<?, ?> stored) {
            @SuppressWarnings("unchecked")
            Map<String, Mcm3005uForm> states = (Map<String, Mcm3005uForm>) stored;
            return states;
        }
        LinkedHashMap<String, Mcm3005uForm> created = new LinkedHashMap<>();
        session.setAttribute(STATES, created);
        return created;
    }

    /** そのタブの編集用の情報を足す。数が上限を超えたら、古いものから捨てる。 */
    private static void putState(HttpSession session, String token, Mcm3005uForm form) {
        Map<String, Mcm3005uForm> states = states(session);
        states.put(token, form);
        while (states.size() > MAX_STATES) {
            var oldest = states.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    /** 添付操作は登録済みレコードのみ許可する（VB版は新規時にファイルボタンを無効化）。 */
    private Mcm3005uForm existingOriginal(String token, HttpSession session) {
        requireUpdate(session);
        Mcm3005uForm original = original(token, session);
        if (original.isNewRecord()) {
            throw new InputCheckException(Mcm3005uService.MSG_INVALID);
        }
        return original;
    }

    /**
     * MCM3005U の機能ID単位の利用権限区分を取得する。
     * 【変換元】CPCoreUserControl.GetAuthorityDivision → CPUserInfo.GetAuthorityDivision("MCM3005U")
     *
     * @return "0"/"1"/"2"。取得できない場合（旧セッション・KENGENKOSEI 未登録）は null
     */
    private static String functionAuthority(HttpSession session) {
        if (session.getAttribute(AppConstants.SESSION_FUNCTION_AUTHORITIES) instanceof Map<?, ?> map
                && map.get("MCM3005U") instanceof String kbn) {
            return kbn;
        }
        return null;
    }

    /** 作成権限か（機能ID単位。取得できない場合はログインユーザー全体の権限）。 */
    private boolean canUpdate(HttpSession session) {
        String kbn = functionAuthority(session);
        return kbn != null ? AppConstants.AUTHORITY_DIVISION_UPDATE.equals(kbn) : hasUpdateAuthority();
    }

    /** 参照以上の権限か（機能ID単位。取得できない場合はログインユーザー全体の権限）。 */
    private boolean canView(HttpSession session) {
        String kbn = functionAuthority(session);
        return kbn != null
            ? AppConstants.AUTHORITY_DIVISION_UPDATE.equals(kbn) || AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(kbn)
            : hasInspectionAuthority();
    }

    private void requireUpdate(HttpSession session) {
        if (!canUpdate(session)) {
            throw new AuthorityException(MSG_AUTHORITY);
        }
    }

    /**
     * 画面にある添付ID（グリッドの行の順）。
     * 備考にカンマを含められるため、@RequestParam の List（カンマで分割される）は使わず、送信値をそのまま読む。
     */
    private static List<BigDecimal> submittedTenpuIds(HttpServletRequest request) {
        List<BigDecimal> ids = new ArrayList<>();
        String[] values = request.getParameterValues("tenpuIds");
        if (values != null) {
            for (String value : values) {
                try {
                    ids.add(new BigDecimal(value.trim()));
                } catch (NumberFormatException ex) {
                    throw new InputCheckException(Mcm3005uService.MSG_INVALID);
                }
            }
        }
        return ids;
    }

    /** 画面にある添付の備考（tenpuIds と同じ順）。カンマで分割しない。 */
    private static List<String> submittedTenpuBikos(HttpServletRequest request) {
        String[] values = request.getParameterValues("tenpuBikos");
        return values == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(values));
    }

    /** 備考を更新した添付の値（備考と更新日時）を、セッションの画面表示時の値へ反映する（次の登録の排他と変更判定のため）。 */
    private static void applyUpdatedTenpu(Mcm3005uForm original, List<TenpuRowForm> updatedRows) {
        for (TenpuRowForm updated : updatedRows) {
            for (TenpuRowForm row : original.getTenpuList()) {
                if (row.getTenpuId().compareTo(updated.getTenpuId()) == 0) {
                    row.setBiko(updated.getBiko());
                    row.setLastupdateDtValue(updated.getLastupdateDtValue());
                }
            }
        }
    }

    /** 画面に表示している作業予定の登録 ID（そのタブの編集トークンで探す。通番 433）。 */
    private static BigDecimal displayedTorokuId(String token, HttpSession session) {
        Mcm3005uForm original = token == null ? null : states(session).get(token);
        if (original != null && !original.isNewRecord()) {
            return original.getTorokuId();
        }
        throw new ExclusiveControlException(MSG_TOKEN);
    }

    private static BigDecimal requireTenpuId(BigDecimal tenpuId) {
        if (tenpuId == null) {
            throw new InputCheckException(Mcm3005uService.MSG_INVALID);
        }
        return tenpuId;
    }

    /** JSON系エンドポイント共通：業務例外を {"error"} に変換する（リダイレクトではJSONを返せないため）。 */
    private Map<String, Object> json(java.util.function.Supplier<Map<String, Object>> action) {
        try {
            Map<String, Object> result = action.get();
            result.putIfAbsent("error", "");
            return result;
        } catch (InputCheckException ex) {
            return Map.of("error", String.join("\n", ex.getErrors()));
        } catch (ExclusiveControlException ex) {
            return Map.of("error", String.join("\n", ex.getErrors()));
        } catch (McmBusinessException ex) {
            logger.warn("[MCM3005U 業務エラー] {}", ex.getMessage());
            return Map.of("error", ex.getMessage());
        } catch (AuthorityException ex) {
            return Map.of("error", MSG_AUTHORITY);
        }
    }

    @Override
    protected String getScreenTitle() {
        return "作業予定登録";
    }

    @Override
    protected String getFunctionId() {
        return "MCM3005U";
    }
}
