/**
 * 【変換元】Mcm0012uScreen.vb（611行）
 *   MCM0012U プラントマスタ画面コントローラ
 *   ボタンマッピング:
 *     UpdateButton_Click()          → POST /mcm0012u/update
 *     NONYUSAKITSUIKAButton_Click() → POST /mcm0012u/addEquipment
 *     RowDeleteButton_Click()       → POST /mcm0012u/deleteRow
 */
package com.daifuku.mcm.controller;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;
import org.springframework.web.util.WebUtils;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.Mcm0012uConstants;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.exception.AuthorityException;
import com.daifuku.mcm.exception.ExclusiveControlException; // ★追加（#296）排他制御
import com.daifuku.mcm.form.Mcm0012uForm;
import com.daifuku.mcm.service.ComboBoxDataService;
import com.daifuku.mcm.service.Mcm0012uService;

@Controller
@RequestMapping("/mcm0012u")
public class Mcm0012uController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(Mcm0012uController.class);

    @Autowired
    private Mcm0012uService service;

    @Autowired
    private ComboBoxDataService comboBoxDataService;

    @Override
    protected String getScreenTitle() { return "プラントマスタ"; }

    @Override
    protected String getFunctionId() { return "MCM0012U"; }

    /** 明細行バインディング上限（100,000拡張による過大配列 DoS を抑制） */
    private static final int MAX_BRAND_KOSEI_ROWS = 1000;

    @Override
    protected int getAutoGrowCollectionLimit() {
        return MAX_BRAND_KOSEI_ROWS;
    }

    /** 【R-SEC-02】入力フォームのバインド許可項目を限定する（非入力・監査・契約フラグの Mass Assignment 防止） */
    @InitBinder("form")
    public void initFormBinder(WebDataBinder binder) {
        binder.setAllowedFields(
                "updateMode", "plantId", "nonyusakiId", "nonyusakiCd", "nonyusakiNk",
                "lockLastupdateDt", "headerChanged", "submitToken",
                "supportId", "plantNk", "nonyuDt", "tekkyoDt", "hosyusyusokuDt",
                "systemkadonissu", "systemkadojikan", "systemkadoyoubi",
                "nonyubusyoNk", "nonyutantosyaNk", "nonyutelNo", "nonyufaxNo",
                "tehaiseiban", "biko", "plantSakujoFlg",
                "brandKoseiRows[*].brandkoseiId", "brandKoseiRows[*].plantId", "brandKoseiRows[*].deleteFlg",
                "brandKoseiRows[*].lockLastupdateDt", "brandKoseiRows[*].rowChanged",
                "brandKoseiRows[*].hyojijun", "brandKoseiRows[*].brandId", "brandKoseiRows[*].brandsyosaiNk",
                "brandKoseiRows[*].nounyuKbn", "brandKoseiRows[*].nonyuDt", "brandKoseiRows[*].tekkyoDt",
                "brandKoseiRows[*].hosyusyusokuDt", "brandKoseiRows[*].remoteFlg", "brandKoseiRows[*].remoterenrakusaki",
                "brandKoseiRows[*].dremosFlg", "brandKoseiRows[*].dremosNm",
                "brandKoseiRows[*].systemsekkeiKin", "brandKoseiRows[*].kihonsekkeiKin",
                "brandKoseiRows[*].programsakuseiKin", "brandKoseiRows[*].biko");
    }

    /** 【R-SEC-01】DB から MCM0012U の更新権限を fail-closed で判定する */
    private boolean hasDbUpdateAuthority(HttpSession session) {
        UserInfo userInfo = getLoginUserInfo(session);
        String authority = userInfo != null
                ? service.findAuthorityDivision(userInfo.getUserId(), getFunctionId())
                : AppConstants.AUTHORITY_DIVISION_NONE;
        return AppConstants.AUTHORITY_DIVISION_UPDATE.equals(authority);
    }

    private void requireDbUpdateAuthority(HttpSession session) {
        if (!hasDbUpdateAuthority(session)) {
            throw new AuthorityException("更新権限がありません。");
        }
    }

    /** 戻り先が無い・受け付けない値のときの戻り先（納入先マスタ検索） */
    private static final String DEFAULT_RETURN_URL = "/mcm0010u";

    /**
     * 【不具合修正 通番218】戻り先（returnUrl）は画面内のパスだけを受け付ける（MCM0011U の safeReturnUrl と同じ判定）。
     *   「/」で始まり、「//」「/\」で始まらず、制御文字を含まない値だけを返し、それ以外は null。
     *   VB版は戻り先を画面の履歴で持つため、外部のサイトへ戻ることは無い。
     *   従来は値を確かめずにテンプレートの前処理（__${returnUrl}__）へ入れていたため、
     *   外部のサイトへ移る・URL に書いた式がサーバーで評価される・解析エラーの画面になる、の問題があった。
     */
    static String safeReturnUrl(String url) {
        if (url == null || url.isEmpty() || url.charAt(0) != '/') return null;
        if (url.length() > 1 && (url.charAt(1) == '/' || url.charAt(1) == '\\')) return null;
        for (int i = 0; i < url.length(); i++) {
            if (Character.isISOControl(url.charAt(i))) return null;
        }
        return url;
    }

    /**
     * 【変換元】Mcm0012uScreen_Load() + Search()
     *   元コード: Me.DaoContainer.Fill(Me.Mcm0012uDataSet, "MCM_MA_PLANT")
     *            Me.DaoContainer.Fill(Me.Mcm0012uDataSet, "MCM_MA_BRAND_KOSEI")
     */
    @GetMapping
    public String index(
            @RequestParam(required = false) Long plantId,
            @RequestParam(required = false) Long nonyusakiId,
            @RequestParam(required = false) String nonyusakiCd,
            @RequestParam(required = false) String nonyusakiNk,
            @RequestParam(required = false) String returnUrl,
            @RequestParam(required = false, defaultValue = "1") int updateMode,
            @RequestParam(required = false) String dupNotice,
            Model model, HttpSession session) {

        log.info("MCM0012U 画面表示: plantId={}, nonyusakiId={}, updateMode={}", plantId, nonyusakiId, updateMode);
        // 【不具合修正 通番218】画面内のパス以外の戻り先は受け付けない（既定の MCM0010U へ戻す）
        returnUrl = safeReturnUrl(returnUrl);
        // ★修正：BaseController.getLoginUserInfo(session) を使用する（誤ったセッションキーの不具合修正）。
        UserInfo userInfo = getLoginUserInfo(session);
        // ★不具合修正：自画面(MCM0012U)の機能ID単位の実効権限をDBから取得する。
        String authority = userInfo != null
                ? service.findAuthorityDivision(userInfo.getUserId(), getFunctionId())
                : "";

        Mcm0012uForm form;
        if (plantId != null && updateMode == Mcm0012uConstants.UPDATE_MODE_UPDATE) {
            form = service.loadPlantData(plantId, nonyusakiCd, nonyusakiNk, nonyusakiId);
            recordAllowedBrands(session, form);
        } else {
            form = new Mcm0012uForm();
            form.setUpdateMode(Mcm0012uConstants.UPDATE_MODE_INSERT);
            form.setNonyusakiCd(nonyusakiCd);
            form.setNonyusakiNk(nonyusakiNk);
            form.setNonyusakiId(nonyusakiId);

            // ★修正：デフォルト空行の手動追加を廃止（画面側の末尾空行テンプレートが1件目の入力欄になる）。
            form.setBrandKoseiRows(new ArrayList<>());
        }

        // 【不具合修正】ログインユーザー（担当者名・ログインID）を見出し帯に表示する（MCM0001U準拠・他画面と同じ）。
        setCommonAttributes(model, session);
        // 【不具合修正 通番15・217】二重送信防止の番号を発行する
        form.setSubmitToken(issueSubmitToken(session));
        model.addAttribute("form", form);
        setComboBoxData(model);
        model.addAttribute("isInspection", AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(authority));
        model.addAttribute("screenTitle", getScreenTitle());
        model.addAttribute("returnUrl", returnUrl != null ? returnUrl : DEFAULT_RETURN_URL);
        // 【不具合修正 通番674】【VB版準拠】プラントが見つからない場合は MSG_0003 を表示する
        //   （画面側でプラント削除・行削除・登録・納入機器追加を使えなくする）。
        if (form.isPlantNotFound() && !model.containsAttribute("errors")) {
            model.addAttribute("errors", List.of(Mcm0012uService.MSG_PLANT_NOT_FOUND));
        }
        // 【不具合修正 通番15・217】【VB版準拠】二重送信の2回目は、1回目の登録の後の画面に FWM_0010E を出す
        //   （1回目の完了メッセージ（MSG_0008）の後に表示する。1回だけ表示し、再読み込みでは出さない）
        if (consumeDupNotice(session, dupNotice)) {
            model.addAttribute("afterNotice", Mcm0012uService.MSG_NOT_CHANGED);
        }

        return "mcm0012u/index";
    }

    /**
     * 【変換元】UpdateButton_Click()
     *   元コード: CPValidateUtility.CheckValidate → DaoContainer.Update
     */
    @PostMapping("/update")
    public String update(@ModelAttribute("form") Mcm0012uForm form,
                         HttpSession session, RedirectAttributes ra, Model model, @RequestParam(required = false) String returnUrl) {
        // 画面のボタン非活性化だけに依存せず、サーバー側でも更新権限をDB直参照（fail-closed）で検証する。
        requireDbUpdateAuthority(session);
        // 【不具合修正 通番218】画面内のパス以外の戻り先は受け付けない
        String safeReturn = safeReturnUrl(returnUrl);
        return runOnce(session, form.getSubmitToken(), SUBMIT_KIND_UPDATE,
                () -> doUpdate(form, session, ra, model, safeReturn));
    }

    private String doUpdate(Mcm0012uForm form, HttpSession session, RedirectAttributes ra, Model model, String returnUrl) {
        log.info("MCM0012U 登録/更新: plantId={}, updateMode={}, plantSakujoFlg={}",
                form.getPlantId(), form.getUpdateMode(), form.isPlantSakujoFlg());
        // 【不具合修正 通番3】作成者・更新者にはログインIDではなく担当者名（VB: GetUpdateUser）を登録する。
        String loginUser = getLoginUserNameForUpdate();

        // 【不具合修正 通番712】【VB版準拠】新規のプラントではプラント削除は使えない（VB: Search で Enabled = False、
        //   MasterUpdate も「Not flg = "INSERT"」）。送られてきても無視して通常の新規登録にする。
        if (form.isPlantSakujoFlg() && !Mcm0012uService.isUpdateTarget(form)) {
            log.info("MCM0012U 新規のプラントでプラント削除が送られたため無視します");
            form.setPlantSakujoFlg(false);
        }

        if (form.isPlantSakujoFlg()) {
            return doPlantDelete(form, session, ra, model, returnUrl, loginUser);
        }

        List<String> errors = service.validateForSave(form);
        if (!errors.isEmpty()) {
            return renderIndex(form, model, session, returnUrl, errors);  // 【#296 追加修正】
        }
        // 【VB版準拠】CheckExistUpdated：変更が無ければ FWM_0010E（画面でも確かめるが、サーバーでも止める）
        if (!service.hasAnyChange(form)) {
            return renderIndex(form, model, session, returnUrl, List.of(Mcm0012uService.MSG_NOT_CHANGED));
        }

        try {
            Long savedPlantId = service.saveAll(form, loginUser);
            form.setPlantId(savedPlantId);
            form.setUpdateMode(Mcm0012uConstants.UPDATE_MODE_UPDATE);
            ra.addFlashAttribute("message", "登録を完了しました。");
        } catch (ExclusiveControlException e) {
            // ★追加（#296）：排他競合（VB: DBConcurrencyException → FWM_0009）。DBは更新されていない。
            //   ※ 汎用の catch (Exception) より前に置くこと。
            log.info("MCM0012U 登録/更新 排他エラー: plantId={}", form.getPlantId());
            return renderExclusiveError(form, model, session, e, returnUrl);
        } catch (Mcm0012uService.DuplicateDataException e) {
            // 【不具合修正 通番12】【VB準拠】追加でキーが重複 → FWM_0020E。登録全体はロールバック済み。
            log.info("MCM0012U 登録/更新 データの重複: plantId={}", form.getPlantId());
            return renderIndex(form, model, session, returnUrl, List.of(e.getMessage()));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // ★追加（#254）：DB制約違反（桁あふれ等）はユーザーが理解できる文言に変換
            //   （キーの重複は上の DuplicateDataException で FWM_0020E にする）
            log.error("MCM0012U 登録/更新エラー（データ整合性違反）", e);
            return renderIndex(form, model, session, returnUrl, List.of(
                "入力された数値が登録可能な桁数の上限を超えています。金額・台数などの項目をご確認のうえ、再度ご入力ください。"));  // 【#296 追加修正】
        } catch (Exception e) {
            log.error("MCM0012U 登録/更新エラー", e);
            return renderIndex(form, model, session, returnUrl,
                    List.of("登録処理でエラーが発生しました。管理者にお問い合わせください。"));  // 【#296 追加修正】
        }
        return buildRedirectUrl(form, returnUrl);
    }

    /**
     * プラント削除（登録ボタン＋プラント削除のチェック）。
     *
     * 【不具合修正 通番711】【VB版準拠】VB版の MasterUpdate → EnterUpDate は、削除の印の付いたブランド構成が
     *   個体管理（MCM_MA_KIKIKOTAIKANRI）で使われていないかを確かめ直してから削除していた（MSG_0009E）。
     *   従来は確かめ直さず、見積・期間で使われている場合はリダイレクトで画面を開き直し、
     *   削除の印・プラント削除のチェックが消えていた。止まった場合は入力を残したまま再表示する。
     * 【不具合修正 通番686】削除後も戻り先（returnUrl）を引き継ぐ。
     */
    private String doPlantDelete(Mcm0012uForm form, HttpSession session, RedirectAttributes ra, Model model,
                                 String returnUrl, String loginUser) {
        // ★ブランド構成情報が存在するプラントの削除は「入力エラー」（VB: MSG_0114）
        List<String> brandExistsErrors = service.checkBrandKoseiExistsForPlantDelete(form);
        if (!brandExistsErrors.isEmpty()) {
            return renderIndex(form, model, session, returnUrl, brandExistsErrors);  // 【#296 追加修正】
        }
        try {
            // 【VB版準拠】DeleteInfo：見積・期間で使われているプラントは削除できない（MSG_0009E）
            List<String> deleteErrors = service.checkPlantDeletable(form.getPlantId());
            if (!deleteErrors.isEmpty()) {
                return renderIndex(form, model, session, returnUrl, deleteErrors);
            }
            // 【不具合修正 通番711】【VB版準拠】EnterUpDate：削除の印の行が個体管理で使われていないか（MSG_0009E）
            List<String> kotaiErrors = service.checkBrandKoseiRowsDeletable(form);
            if (!kotaiErrors.isEmpty()) {
                return renderIndex(form, model, session, returnUrl, kotaiErrors);
            }
            // 【#296 追加修正】削除マーク済みブランド構成の削除とプラント削除を1トランザクションで実行する。
            service.deletePlantWithBrandRows(form, loginUser);
            // 【不具合修正 通番686・711】【VB版準拠】プラント削除も EnterUpDate を通り、MSG_0008G「登録を完了しました。」（見出し「完了」）を表示する
            ra.addFlashAttribute("message", "登録を完了しました。");
            return buildRedirectUrlAfterPlantDelete(form, returnUrl);
        } catch (ExclusiveControlException e) {
            log.info("MCM0012U プラント削除 排他エラー: plantId={}", form.getPlantId());
            return renderExclusiveError(form, model, session, e, returnUrl);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            log.error("MCM0012U プラント削除エラー（データ整合性違反）: plantId={}", form.getPlantId(), e);
            return renderIndex(form, model, session, returnUrl,
                    List.of("削除処理でデータ整合性エラーが発生しました。関連データをご確認のうえ、再度お試しください。"));
        } catch (Exception e) {
            log.error("MCM0012U プラント削除エラー", e);
            return renderIndex(form, model, session, returnUrl,
                    List.of("登録処理でエラーが発生しました。管理者にお問い合わせください。"));
        }
    }

    /**
     * 行削除ボタン用：指定ブランド構成が削除可能かを判定する。
     *
     * @param brandkoseiId 判定対象のブランド構成ID（新規行は空でも可）
     * @return deletable=false のとき message に理由を格納して返す
     */
    @GetMapping("/deletable")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> deletable(
            @RequestParam(name = "brandkoseiId", required = false) Long brandkoseiId,
            @RequestParam(name = "plantId", required = false) Long plantId,
            HttpSession session) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (!hasDbUpdateAuthority(session)) {
            body.put("deletable", false);
            body.put("message", "更新権限がありません。");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
        }
        if (brandkoseiId == null) {
            // 新規行（未保存）は削除可として扱う。
            body.put("deletable", true);
            return ResponseEntity.ok(body);
        }
        Long recordedPlantId = lookupAllowedBrandPlant(session, brandkoseiId);
        if (recordedPlantId == null) {
            log.warn("MCM0012U 未表示のブランド構成IDに対する削除可否照会を拒否: brandkoseiId={}", brandkoseiId);
            body.put("deletable", false);
            body.put("message", "指定されたブランド構成行にアクセスできません。");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
        }
        if (plantId != null && !plantId.equals(recordedPlantId)) {
            log.warn("MCM0012U クロスプラントの削除可否照会を拒否: brandkoseiId={}, reqPlantId={}, recordedPlantId={}",
                    brandkoseiId, plantId, recordedPlantId);
            body.put("deletable", false);
            body.put("message", "指定されたブランド構成行はこのプラントに属していません。");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
        }
        List<String> errors = service.checkBrandKoseiDeletable(brandkoseiId, recordedPlantId);
        boolean ok = errors.isEmpty();
        body.put("deletable", ok);
        body.put("message", ok ? "" : errors.get(0));
        return ResponseEntity.ok(body);
    }

    /**
     * 【変換元】RowDeleteButton_Click()
     *   元コード: If ConfirmMessage("MCM_MSG_DELETE") <> Yes Then Return
     */
    @PostMapping("/deleteRow")
    public String deleteRow(@RequestParam Long brandkoseiId,
                            @ModelAttribute("form") Mcm0012uForm form,
                            HttpSession session, RedirectAttributes ra, Model model, @RequestParam(required = false) String returnUrl) {
        requireDbUpdateAuthority(session);
        // 【不具合修正 通番218】画面内のパス以外の戻り先は受け付けない
        returnUrl = safeReturnUrl(returnUrl);
        log.info("MCM0012U 行削除: brandkoseiId={}", brandkoseiId);
        // 【不具合修正 通番3】作成者・更新者にはログインIDではなく担当者名（VB: GetUpdateUser）を登録する。
        String loginUser = getLoginUserNameForUpdate();

        try {
            if (form.getPlantId() == null) {
                log.warn("MCM0012U プラントID未指定の行削除を拒否: brandkoseiId={}", brandkoseiId);
                return renderIndex(form, model, session, returnUrl,
                        List.of("指定されたブランド構成行はこのプラントに属していません。"));
            }
            // 【変換元】BeforeDeleteBrandKoseiCheck()
            List<String> errors = service.checkBrandKoseiDeletable(brandkoseiId, form.getPlantId());
            if (!errors.isEmpty()) {
                return renderIndex(form, model, session, returnUrl, errors);  // 【#296 追加修正】
            }
            // 【VB準拠】削除対象行の排他キー（表示時点の LASTUPDATE_DT）をフォームの行から取り出して渡す。
            service.deleteBrandKosei(brandkoseiId, loginUser, findBrandRowLockKey(form, brandkoseiId), form.getPlantId());
            ra.addFlashAttribute("message", "行を削除しました");
        } catch (ExclusiveControlException e) {
            // 【VB準拠】DBConcurrencyException → FWM_0009 相当。登録時と同じ表示方法で再表示する。
            log.info("MCM0012U 行削除 排他エラー: brandkoseiId={}", brandkoseiId);
            return renderExclusiveError(form, model, session, e, returnUrl);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            log.error("MCM0012U 行削除エラー（データ整合性違反）: brandkoseiId={}", brandkoseiId, e);
            return renderIndex(form, model, session, returnUrl,
                    List.of("削除処理でデータ整合性エラーが発生しました。関連データをご確認のうえ、再度お試しください。"));
        } catch (Exception e) {
            log.error("MCM0012U 行削除エラー", e);
            return renderIndex(form, model, session, returnUrl,
                    List.of("削除処理でエラーが発生しました。管理者にお問い合わせください。"));  // 【#296 追加修正】
        }
        return buildRedirectUrl(form, returnUrl);
    }

    /**
     * 【変換元】NONYUSAKITSUIKAButton_Click()
     *   元コード: 保存後 → Mcm0013uDelivery で MCM0013U へ遷移
     */
    @PostMapping("/addEquipment")
    public String addEquipment(@ModelAttribute("form") Mcm0012uForm form,
                               HttpSession session, RedirectAttributes ra, Model model,
                               @RequestParam(required = false) String returnUrl,
                               @RequestParam(required = false) String noChange) {
        requireDbUpdateAuthority(session);
        // 【不具合修正 通番218】画面内のパス以外の戻り先は受け付けない
        String safeReturn = safeReturnUrl(returnUrl);
        return runOnce(session, form.getSubmitToken(), SUBMIT_KIND_ADD_EQUIPMENT,
                () -> doAddEquipment(form, session, ra, model, safeReturn, noChange));
    }

    private String doAddEquipment(Mcm0012uForm form, HttpSession session, RedirectAttributes ra, Model model,
                                  String returnUrl, String noChange) {
        log.info("MCM0012U 納入機器追加: plantId={}", form.getPlantId());
        // 【VB版準拠】MasterUpdate("INSERT")：入力に変更が無い場合は確認・保存をせずに MCM0013U へ遷移する（IsChangedStatus=False）。
        //   画面で変更なしと判定した登録済みのプラントだけが対象（新規のプラントは保存しないと遷移先が無いため対象外）
        if ("true".equals(noChange) && form.getPlantId() != null) {
            return redirectToMcm0013u(form, form.getPlantId(), returnUrl);
        }
        // 【不具合修正 通番3】作成者・更新者にはログインIDではなく担当者名（VB: GetUpdateUser）を登録する。
        String loginUser = getLoginUserNameForUpdate();

        List<String> errors = service.validateForAddEquipment(form);
        if (!errors.isEmpty()) {
            return renderIndex(form, model, session, returnUrl, errors);  // 【#296 追加修正】
        }

        try {
            Long plantId;
            try {
                plantId = service.saveAll(form, loginUser);
            } catch (ExclusiveControlException e) {
                // ★追加（#296）：排他競合時はMCM0013Uへ遷移せず、本画面に留まって FWM_0009 相当のメッセージを表示する。
                log.info("MCM0012U 納入機器追加 排他エラー: plantId={}", form.getPlantId());
                return renderExclusiveError(form, model, session, e, returnUrl);
            } catch (Mcm0012uService.DuplicateDataException e) {
                // 【不具合修正 通番12】【VB準拠】追加でキーが重複 → FWM_0020E（MCM0013U へは移らない）
                log.info("MCM0012U 納入機器追加 データの重複: plantId={}", form.getPlantId());
                return renderIndex(form, model, session, returnUrl, List.of(e.getMessage()));
            }

            // 【VB版準拠】EnterUpDate：登録後に MSG_0008「登録を完了しました。」を表示し、OK を押してから MCM0013U へ遷移する。
            ra.addFlashAttribute("forwardMessage", "登録を完了しました。");
            ra.addFlashAttribute("forwardUrl", mcm0013uUrl(form, plantId, returnUrl));
            return "redirect:" + mcm0012uUrl(form, plantId, returnUrl);

        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            log.error("MCM0012U 保存→遷移エラー（データ整合性違反）: plantId={}", form.getPlantId(), e);
            return renderIndex(form, model, session, returnUrl, List.of(
                    "入力された数値が登録可能な桁数の上限を超えています。金額・台数などの項目をご確認のうえ、再度ご入力ください。"));
        } catch (Exception e) {
            log.error("MCM0012U 保存→遷移エラー", e);
            return renderIndex(form, model, session, returnUrl,
                    List.of("保存処理でエラーが発生しました。管理者にお問い合わせください。"));  // 【#296 追加修正】
        }
    }

    // ========================================
    // 【不具合修正 通番15・217】二重送信の防止（送信ごとの番号）
    // ========================================

    /** セッションに保持する番号の一覧の属性名（MenuEntryResetInterceptor の画面ID一致を避けるため画面IDを含めない） */
    private static final String SUBMIT_TOKENS_ATTR = "workStates.plantMasterSubmitTokens";
    /** 画面表示済みブランド構成ID→所属プラントID のセッション属性名（画面IDを含めない） */
    private static final String ALLOWED_BRAND_IDS_ATTR = "workStates.plantMasterAllowedBrands";
    private static final int MAX_ALLOWED_BRAND_IDS = 2000;

    static final class AllowedBrandMap extends LinkedHashMap<Long, Long> {
        private static final long serialVersionUID = 1L;
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
            return size() > MAX_ALLOWED_BRAND_IDS;
        }
    }

    private void recordAllowedBrands(HttpSession session, Mcm0012uForm form) {
        if (form == null || form.getPlantId() == null || form.getBrandKoseiRows() == null) return;
        synchronized (WebUtils.getSessionMutex(session)) {
            Object o = session.getAttribute(ALLOWED_BRAND_IDS_ATTR);
            AllowedBrandMap map = (o instanceof AllowedBrandMap m) ? m : new AllowedBrandMap();
            for (Mcm0012uForm.BrandKoseiRow row : form.getBrandKoseiRows()) {
                if (row != null && row.getBrandkoseiId() != null) {
                    map.put(row.getBrandkoseiId(), form.getPlantId());
                }
            }
            session.setAttribute(ALLOWED_BRAND_IDS_ATTR, map);
        }
    }

    private Long lookupAllowedBrandPlant(HttpSession session, Long brandkoseiId) {
        if (brandkoseiId == null) return null;
        synchronized (WebUtils.getSessionMutex(session)) {
            Object o = session.getAttribute(ALLOWED_BRAND_IDS_ATTR);
            if (!(o instanceof AllowedBrandMap map)) return null;
            return map.get(brandkoseiId);
        }
    }
    /** 保持する番号の上限（古いものから捨てる。複数のタブで開いた場合も足りる数） */
    private static final int MAX_SUBMIT_TOKENS = 30;

    /** 送信の種類：登録ボタン */
    private static final String SUBMIT_KIND_UPDATE = "update";
    /** 送信の種類：納入機器追加ボタン */
    private static final String SUBMIT_KIND_ADD_EQUIPMENT = "addEquipment";
    /** 二重送信の2回目の遷移先に付ける、FWM_0010E を出すための印（値は送信番号） */
    private static final String DUP_NOTICE_PARAM = "dupNotice";

    /** 1回の画面表示に対応する送信の状態。完了した送信の遷移先（redirect）と種類を覚える */
    static final class SubmitState implements Serializable {
        private static final long serialVersionUID = 1L;
        volatile String redirect;
        volatile String kind;
        /** 遷移先の画面で FWM_0010E をまだ出していないか */
        volatile boolean noticePending;
    }

    /** 番号の一覧（古いものから捨てる） */
    static final class SubmitTokenMap extends LinkedHashMap<String, SubmitState> {
        private static final long serialVersionUID = 1L;
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, SubmitState> eldest) {
            return size() > MAX_SUBMIT_TOKENS;
        }
    }

    private SubmitTokenMap submitTokens(HttpSession session) {
        synchronized (WebUtils.getSessionMutex(session)) {
            Object o = session.getAttribute(SUBMIT_TOKENS_ATTR);
            if (o instanceof SubmitTokenMap) return (SubmitTokenMap) o;
            SubmitTokenMap m = new SubmitTokenMap();
            session.setAttribute(SUBMIT_TOKENS_ATTR, m);
            return m;
        }
    }

    /** 画面表示ごとに新しい番号を発行する */
    private String issueSubmitToken(HttpSession session) {
        String token = UUID.randomUUID().toString();
        SubmitTokenMap map = submitTokens(session);
        synchronized (map) {
            map.put(token, new SubmitState());
        }
        return token;
    }

    /**
     * 同じ画面からの送信を1回だけ処理する。
     *   【VB版準拠】VB版は画面と同じスレッドで処理するため、2回目のクリックは1回目の登録の後に動く。
     *   登録後は変更の状態が消えている（CPButton.OnClick の InitChangeStatus）ため、2回目の登録ボタンは
     *   CheckExistUpdated で FWM_0010E（値が変更されていません。）を出して止まり、登録しない。
     *   Web版は応答の前に2回目が送られると、新規のプラントが2件できていた。
     *   同じ番号の送信は前の送信が終わるまで待ち、前の送信が登録して遷移した場合は登録しない。
     *     ・登録ボタンの2回目：1回目の遷移先（新規なら登録したプラントの画面）へ移り、そこで FWM_0010E を出す
     *       （ブラウザは後の応答を表示するため、利用者が最後に見る画面は「登録後の画面＋FWM_0010E」になる。
     *        1回目の完了メッセージが未表示ならその後に出す）
     *     ・それ以外（納入機器追加の2回目など）：1回目と同じ遷移先を返す（従来どおり）
     *   前の送信が入力エラー等で画面を再表示した場合（DB を変えていない）は、後の送信も通常どおり処理する。
     *   番号が無い・知らない番号（セッションの切替え等）の場合は従来どおり処理する。
     */
    private String runOnce(HttpSession session, String token, String kind, Supplier<String> action) {
        SubmitState state = null;
        if (token != null && !token.isEmpty()) {
            SubmitTokenMap map = submitTokens(session);
            synchronized (map) {
                state = map.get(token);
            }
        }
        if (state == null) {
            return action.get();
        }
        synchronized (state) {
            if (state.redirect != null) {
                if (SUBMIT_KIND_UPDATE.equals(kind) && SUBMIT_KIND_UPDATE.equals(state.kind)) {
                    log.info("MCM0012U 同じ画面からの二重送信のため登録しません（前の送信の遷移先で FWM_0010E を表示します）");
                    state.noticePending = true;
                    return state.redirect + (state.redirect.indexOf('?') >= 0 ? "&" : "?")
                            + DUP_NOTICE_PARAM + "=" + encodeParam(token);
                }
                log.info("MCM0012U 同じ画面からの二重送信のため登録しません（前の送信の遷移先へ戻します）");
                return state.redirect;
            }
            String view = action.get();
            if (view != null && view.startsWith("redirect:")) {
                state.redirect = view;
                state.kind = kind;
            }
            return view;
        }
    }

    /**
     * 二重送信の2回目の遷移先で FWM_0010E を出すか（1回だけ true を返す）。
     *
     * @param token 遷移先に付いた送信番号（無ければ false）
     */
    private boolean consumeDupNotice(HttpSession session, String token) {
        if (token == null || token.isEmpty()) return false;
        SubmitState state;
        SubmitTokenMap map = submitTokens(session);
        synchronized (map) {
            state = map.get(token);
        }
        if (state == null) return false;
        synchronized (state) {
            if (!state.noticePending) return false;
            state.noticePending = false;
            return true;
        }
    }

    // ========================================
    // Private Methods
    // ========================================

    /** MCM0013U への遷移先（0013Uの「戻る」で0012Uに戻れるURLを付ける） */
    private String redirectToMcm0013u(Mcm0012uForm form, Long plantId, String returnUrl) {
        return "redirect:" + mcm0013uUrl(form, plantId, returnUrl);
    }
    /** 本画面（指定プラント）のURL。MCM0013Uの「戻る」の戻り先にも使う */
    private String mcm0012uUrl(Mcm0012uForm form, Long plantId, String returnUrl) {
        return "/mcm0012u?plantId=" + plantId
                + "&nonyusakiId=" + form.getNonyusakiId()
                + "&nonyusakiCd=" + encodeParam(form.getNonyusakiCd())
                + "&nonyusakiNk=" + encodeParam(form.getNonyusakiNk())
                + (returnUrl != null && !returnUrl.isBlank()
                    ? "&returnUrl=" + encodeParam(returnUrl)
                    : "");
    }
    /** MCM0013U のURL（コンテキストパスは含まない） */
    private String mcm0013uUrl(Mcm0012uForm form, Long plantId, String returnUrl) {
        return "/mcm0013u?plantId=" + plantId
                + "&nonyusakiId=" + form.getNonyusakiId()
                + "&nonyusakiCd=" + encodeParam(form.getNonyusakiCd())
                + "&nonyusakiNk=" + encodeParam(form.getNonyusakiNk())
                + "&returnTo0012Url=" + encodeParam(mcm0012uUrl(form, plantId, returnUrl));
    }

    /**
     * 【VB準拠】フォームのブランド構成行から、指定IDの行の排他キーを取り出す。
     *
     * @return 排他キー。該当行が無い場合は null
     */
    private String findBrandRowLockKey(Mcm0012uForm form, Long brandkoseiId) {
        if (form == null || form.getBrandKoseiRows() == null || brandkoseiId == null) {
            return null;
        }
        for (Mcm0012uForm.BrandKoseiRow row : form.getBrandKoseiRows()) {
            if (row != null && brandkoseiId.equals(row.getBrandkoseiId())) {
                return row.getLockLastupdateDt();
            }
        }
        return null;
    }

    /**
     * ★追加（#296）：排他エラー時の画面再表示（入力内容を保持したまま FWM_0009 相当のメッセージを表示する）。
     */
    private String renderExclusiveError(Mcm0012uForm form, Model model, HttpSession session,
                                        ExclusiveControlException e, String returnUrl) {
        return renderIndex(form, model, session, returnUrl, List.of(e.getMessage()));
    }

    /**
     * 【#296 追加修正】POST後に画面を再表示する際の共通処理（index() と同じ属性をそろえる）。
     * あわせて、送信時の行番号の抜けから自動生成された空のブランド構成行を除去する。
     */
    private String renderIndex(Mcm0012uForm form, Model model, HttpSession session,
                               String returnUrl, List<String> errors) {
        UserInfo userInfo = getLoginUserInfo(session);
        String authority = userInfo != null
                ? service.findAuthorityDivision(userInfo.getUserId(), getFunctionId())
                : "";
        compactBrandRows(form);
        // 【不具合修正 通番12】新規のプラントの登録に失敗した場合は、プラントIDを持たない状態で再表示する
        if (form.getUpdateMode() != Mcm0012uConstants.UPDATE_MODE_UPDATE) {
            form.setPlantId(null);
        }
        // 【不具合修正 通番15・217】再表示した画面にも新しい送信番号を発行する
        form.setSubmitToken(issueSubmitToken(session));
        // 【不具合修正】エラー時の再表示でもログインユーザーを表示する（index と同じ）
        setCommonAttributes(model, session);
        if (errors != null && !errors.isEmpty()) {
            model.addAttribute("errors", errors);
        }
        model.addAttribute("form", form);
        setComboBoxData(model);
        model.addAttribute("isInspection", AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(authority));
        model.addAttribute("screenTitle", getScreenTitle());
        model.addAttribute("returnUrl", returnUrl != null ? returnUrl : DEFAULT_RETURN_URL);
        return "mcm0012u/index";
    }

    /**
     * 【#296 追加修正】再表示前にブランド構成行を詰める。
     *
     * 画面JS（cleanupBeforeSubmit）が空行を DOM から除去してから送信するため、
     * brandKoseiRows[n] の添字に抜けが生じ、抜けた添字には中身が空の行が自動生成される。
     * 既存行（brandkoseiId あり）と入力のある新規行は残し、中身が空の行だけを除去する。
     * 【不具合修正 通番220】空の判定は保存処理（Mcm0012uService.isEmptyNewRow）と同じにする。
     */
    private void compactBrandRows(Mcm0012uForm form) {
        if (form.getBrandKoseiRows() == null) {
            form.setBrandKoseiRows(new ArrayList<>());
            return;
        }
        form.getBrandKoseiRows().removeIf(r -> r == null || Mcm0012uService.isEmptyNewRow(r));
    }

    /**
     * コンボボックスデータをModelに設定
     * 【変換元】Mcm0012uScreen_Load() - ComboBox.DataSource / Items 設定
     */
    private void setComboBoxData(Model model) {
        // ★修正：ComboBoxDataService.getBrandComboList()でブランドマスタ（MCM_MA_BRAND）から取得する。
        //   無効フラグ（YUKOU_FLG）がONのブランドは表示名の先頭に「X 」を付与し、有効なブランドの後に表示される。
        List<Map<String, String>> brandList = comboBoxDataService.getBrandComboList();

        // ★修正：稼働時間専用のgetKadoJikanList()（1～24）を使用する。
        List<Map<String, String>> kadojikanList = comboBoxDataService.getKadoJikanList();

        // ★修正：HTML側の参照名「kadoNissuList」に合わせて属性名を是正（期待値 1～7）
        List<Map<String, String>> kadoNissuList = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            kadoNissuList.add(Map.of("key", String.valueOf(i), "value", String.valueOf(i)));
        }

        // 【不具合修正】VB版 McmSystemkadoyoubiDataTable_Item.xml と同じ KEY（1=日, 2=月 … 7=土）・表示順（月～日）にする。
        List<Map<String, String>> kadoYoubiList = new ArrayList<>();
        kadoYoubiList.add(Map.of("key", "2", "value", "月"));
        kadoYoubiList.add(Map.of("key", "3", "value", "火"));
        kadoYoubiList.add(Map.of("key", "4", "value", "水"));
        kadoYoubiList.add(Map.of("key", "5", "value", "木"));
        kadoYoubiList.add(Map.of("key", "6", "value", "金"));
        kadoYoubiList.add(Map.of("key", "7", "value", "土"));
        kadoYoubiList.add(Map.of("key", "1", "value", "日"));

        model.addAttribute("brandList", brandList);
        model.addAttribute("kadojikanList", kadojikanList);
        model.addAttribute("kadoNissuList", kadoNissuList);
        model.addAttribute("kadoYoubiList", kadoYoubiList);

        // ★修正：納入区分リストをこちらに集約（再表示でも選択肢が消えないようにする）。
        model.addAttribute("nounyukubunList", comboBoxDataService.getNounyukubunList());
    }

    /** PRGパターン用リダイレクトURL構築 */
    private String buildRedirectUrl(Mcm0012uForm form, String returnUrl) {
        StringBuilder sb = new StringBuilder("redirect:/mcm0012u?");
        if (form.getPlantId() != null) {
            sb.append("plantId=").append(form.getPlantId()).append("&");
        }
        if (form.getNonyusakiId() != null) {
            sb.append("nonyusakiId=").append(form.getNonyusakiId()).append("&");
        }
        sb.append("nonyusakiCd=").append(encodeParam(form.getNonyusakiCd())).append("&");
        sb.append("nonyusakiNk=").append(encodeParam(form.getNonyusakiNk())).append("&");
        sb.append("updateMode=").append(form.getUpdateMode());

        if (returnUrl != null && !returnUrl.isBlank()) {
            sb.append("&returnUrl=").append(encodeParam(returnUrl));
        }

        return sb.toString();
    }

    /**
     * プラント削除後の再表示先。
     * 【VB版準拠】MasterUpdate はプラント削除後に plantId = 0 として Search し、同じ画面（MCM0012U）を新規の状態にする
     *   （画面は閉じず、戻り先も変わらない）。
     * 【不具合修正 通番686】従来は returnUrl を付けず、削除後の画面の「戻る」が既定の /mcm0010u になっていた。
     */
    private String buildRedirectUrlAfterPlantDelete(Mcm0012uForm form, String returnUrl) {
        StringBuilder sb = new StringBuilder("redirect:/mcm0012u?");
        if (form.getNonyusakiId() != null) {
            sb.append("nonyusakiId=").append(form.getNonyusakiId()).append("&");
        }
        sb.append("nonyusakiCd=").append(encodeParam(form.getNonyusakiCd())).append("&");
        sb.append("nonyusakiNk=").append(encodeParam(form.getNonyusakiNk())).append("&");
        sb.append("updateMode=").append(Mcm0012uConstants.UPDATE_MODE_INSERT);
        if (returnUrl != null && !returnUrl.isBlank()) {
            sb.append("&returnUrl=").append(encodeParam(returnUrl));
        }
        return sb.toString();
    }

    /** URLパラメータのエンコード */
    private String encodeParam(String value) {
        return UriUtils.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
