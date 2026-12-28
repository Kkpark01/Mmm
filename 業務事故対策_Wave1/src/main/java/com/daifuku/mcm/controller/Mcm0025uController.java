package com.daifuku.mcm.controller;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.common.ScreenAuthorityRegistry;
import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.form.Mcm0025uForm;
import com.daifuku.mcm.service.Mcm0025uService;

/**
 * 【変換元】Mcm0025uScreen.vb (101行)
 *   画面ID: MCM0025U
 *   画面名: パスワード変更
 *   元クラス: Mcm0025uScreen (Inherits CPBaseUserControl)
 *
 * ログイン中のユーザーが自分のパスワードを変更する画面のコントローラー。
 *
 * 【VB.NETコントロール → HTML要素 対応】
 *   UsernameLabel        → label "ユーザー名"
 *   UsernameTextBox      → input#username (ReadOnly, bound to TANTO_NK)
 *   NewPassword1Label    → label "新パスワード"
 *   NewPassword1TextBox  → input#newPassword1 (type="password")
 *   NewPassword2Label    → label "新パスワード（確認）"
 *   NewPassword2TextBox  → input#newPassword2 (type="password")
 *   OldPasswordLabel     → （非表示 — サーバー側で旧パスワードを保持）
 *   OldPasswordTextBox   → （非表示 — サーバー側で旧パスワードを保持）
 *   PasswordTextBox      → （非表示 — PASSWORDカラムにバインド）
 *   UpdateButton         → button "変更"
 *
 * 【差分の修正（旧と同じ動きにする。作成者決定）】
 *   ・通番264：変更ボタンは、MCM0025U の機能の権限が参照（"1"）なら使えない（旧 AuthorityIsThrough=False）。
 *   ・通番1067・旧の確認の順：新パスワード空 → 確認空 → 不一致 → 現在と同じ → 桁数 → 確認ダイアログ。
 *     「現在と同じ」は旧と同じく確認ダイアログの前に出すため、/check で判定する。
 *   ・旧は変更の後も画面を開いたまま（入力した値も残る）。新も画面を開き直さず、/change は JSON で結果を返す。
 *   ・文言は旧の CPMessage.xml の定義（FWM_0001E・MSG_0140E・MSG_0141E・MSG_0008G・FWM_0009E・FWM_0012E）。
 */
@Controller
@RequestMapping("/mcm0025u")
public class Mcm0025uController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(Mcm0025uController.class);

    /** 画面の機能ID（権限構成 MCM_MO_KENGENKOSEI.KINO_ID） */
    private static final String FUNCTION_ID = "MCM0025U";

    // ===== 旧の CPMessage.xml の定義（文言・見出し・アイコン） =====
    // FWM_0001E（入力エラー、icon 64）「{0}は必ず入力してください。」の {0} は見出しの文字（NewPassword1Label・NewPassword2Label）。
    //   ※ messages.properties の FWM_0001E は別の文言のため使わない。
    static final String MSG_FWM_0001E_PW1 = "新パスワードは必ず入力してください。";
    static final String MSG_FWM_0001E_PW2 = "新パスワード（確認）は必ず入力してください。";
    /** MSG_0140E（入力エラー、icon 48） */
    static final String MSG_0140E = "パスワードが異なります。再度入力してください。";
    /** MSG_0141E（入力エラー、icon 48） */
    static final String MSG_0141E = "現在のパスワードと異なる値を入力してください。";
    /** MSG_0008G（完了、icon 64） */
    static final String MSG_0008G = "登録を完了しました。";
    /** 21文字以上。旧は .NET の例外のダイアログで、文言の定義が無い（従来の新の文言を残す） */
    static final String MSG_TOO_LONG = "新パスワードは20桁以下で入力してください。";

    static final String TITLE_INPUT_ERROR = "入力エラー";
    static final String TITLE_AUTHORITY_ERROR = "権限エラー";
    static final String TITLE_DONE = "完了";
    /** アイコン：旧の icon 64（情報）・48（注意） */
    static final String ICON_INFO = "info";
    static final String ICON_WARNING = "warning";

    /**
     * 【不具合修正 INT09-010】排他キー（LASTUPDATE_DT）を hidden で往復させる際の書式。
     *
     * LocalDateTime を th:field でそのまま扱うと Spring の ConversionService 設定に
     * よって書式が変わり得るため、Form 側は String で保持し、書式をここで固定する。
     * ナノ秒9桁まで持たせ、DBの値（Oracle DATE=秒精度 / SQL Server datetime2=最大7桁）を
     * 情報欠落なく往復させる。
     *
     * ※ MCM3006U（Mcm3006uController.LOCK_KEY_PATTERN）と同じ書式だが、
     *   片方の変更が他方へ波及しないよう意図的に共通化していない。
     */
    private static final DateTimeFormatter LOCK_KEY_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSSSSS");

    @Autowired
    private Mcm0025uService mcm0025uService;

    @Autowired
    private MessageService messageService;

    @Autowired
    private HttpSession session;

    /**
     * 【不具合修正 INT09-010】排他キーを hidden 出力用の文字列へ変換する。
     *
     * @param value DBから読み取った LASTUPDATE_DT（未設定の場合は null）
     * @return 固定書式の文字列。null の場合は空文字
     */
    private String formatLockKey(LocalDateTime value) {
        return (value == null) ? "" : value.format(LOCK_KEY_FORMATTER);
    }

    /**
     * 【差分一覧 通番264】変更ボタンを使えるか。
     *
     * 【変換元】Mcm0025uScreen.designer.vb - UpdateButton.AuthorityIsThrough = False
     *          CPCoreUserControl.AuthorityControllComponent：
     *            自画面の機能ID（MCM0025U）の権限区分が参照（"1"）のときだけ、ボタンを使えなくする。
     *          CPUserInfo.GetAuthorityDivision：ログイン時に McmLogin_AuthorityInfo.xml で読んだ
     *            機能IDごとの MAX(RIYOKENGEN_KBN)。MCM0025U は全8分類に登録されている。
     *   旧の実機確認（権限テスト抜け確認 Q-79・C-04、2026-10-28）：全分類が参照以下の担当者では変更ボタンが無効。
     *   ※ 従来のコメント「参照の権限でも変えられるのが VB 版の動作（ユーザー確認済み）」は、この実機確認と食い違うため改めた。
     *
     * 機能IDごとの権限はセッションの functionAuthorities（ログイン時に読む）。無い場合（旧セッション）は
     * ログインユーザー全体の権限区分で判定する（ScreenAuthorityRegistry.isInspectionFor と同じ）。
     */
    private boolean isPasswordChangeAllowed() {
        if (getLoginUserInfo(session) == null) {
            return false;
        }
        String authorityDivision = (String) session.getAttribute(AppConstants.SESSION_AUTHORITY_DIVISION);
        @SuppressWarnings("unchecked")
        Map<String, String> functionAuthorities =
                (Map<String, String>) session.getAttribute(AppConstants.SESSION_FUNCTION_AUTHORITIES);
        return !ScreenAuthorityRegistry.isInspectionFor(FUNCTION_ID, authorityDivision, functionAuthorities);
    }

    /**
     * 【不具合修正 INT09-010】hidden で往復した排他キーを LocalDateTime へ復元する。
     *
     * 空文字・未送信は「DBの LASTUPDATE_DT が未設定」を意味するため null を返す。
     * 書式不正の場合も null を返す。null は Service 側の排他チェックで
     * DB現在値と不一致となり排他エラーになるため、チェックをすり抜けることはない
     * （安全側に倒す）。
     *
     * @param value hidden から受け取った文字列
     * @return 排他キー（未設定・不正時は null）
     */
    private LocalDateTime parseLockKey(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), LOCK_KEY_FORMATTER);
        } catch (DateTimeParseException e) {
            log.warn("MCM0025U 排他キーの書式が不正です。排他エラーとして扱います。value={}", value);
            return null;
        }
    }

    /**
     * 画面タイトルを返す。
     * 【変換元】CPBaseUserControl.ScreenTitle プロパティ
     */
    @Override
    protected String getScreenTitle() {
        return "パスワード変更";
    }

    /**
     * 機能IDを返す。
     * 【変換元】CPBaseUserControl.FunctionId プロパティ
     */
    @Override
    protected String getFunctionId() {
        return FUNCTION_ID;
    }

    /**
     * 画面初期表示（GET）。
     *
     * 【変換元】Mcm0025uScreen.vb - Mcm0025uScreen_Load()
     *   元コード:
     *     MyBase.AddTableAdapter(Me.MCM_MO_TANTOTableAdapter)
     *     Me.Mcm0025uDataSet.MCM_MO_TANTO.Clear()
     *     MyBase.BeginTransaction()
     *     Me.MCM_MO_TANTOTableAdapter.Fill(Me.Mcm0025uDataSet.MCM_MO_TANTO, CPSettingInfo.GetUserInfo.UserId)
     *     OldPasswordTextBox.Text = PasswordTextBox.Text
     *   → 現在のログインユーザー情報を取得してモデルに設定。
     */
    @GetMapping
    public String index(Model model) {
        log.debug("MCM0025U 画面初期表示");

        // 【変換元】CPSettingInfo.GetUserInfo.UserId → HttpSession
        UserInfo loginUser = getLoginUserInfo(session);
        if (loginUser == null) {
            return "redirect:/login";
        }

        // 【変換元】MCM_MO_TANTOTableAdapter.Fill(..., CPSettingInfo.GetUserInfo.UserId)
        TantoEntity currentUser = mcm0025uService.getCurrentUser(loginUser.getUserId());

        // 【変換元】UsernameTextBox.Text = TANTO_NK（ReadOnly表示）
        String username = (currentUser != null) ? currentUser.getTantoNk() : loginUser.getUserId();
        model.addAttribute("username", username);

        Mcm0025uForm form = (Mcm0025uForm) model.getAttribute("mcm0025uForm");
        if (form == null) {
            form = new Mcm0025uForm();
            model.addAttribute("mcm0025uForm", form);
        }

        // 【不具合修正 INT09-010】排他キー（画面表示時点の LASTUPDATE_DT）を hidden に載せる。
        //   旧の TableAdapter も、画面を開いた時点（Fill）の値で更新の条件を作る。
        //   ※ パスワード自体は排他キーに使わない。平文をhiddenに出力できないため。
        form.setLastupdateDt(
                formatLockKey(currentUser != null ? currentUser.getLastupdateDt() : null));

        // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId を設定する（MCM0015U・MCM0026U準拠）
        setCommonAttributes(model, session);
        // ★setCommonAttributes は isUpdateAuthority をログインユーザー全体の権限で上書きするため、
        //   本画面の変更ボタンの判定（【差分一覧 通番264】機能ID MCM0025U の権限）を設定し直す
        model.addAttribute("isUpdateAuthority", isPasswordChangeAllowed());
        model.addAttribute("screenTitle", getScreenTitle());
        model.addAttribute("screenId", getFunctionId());

        return "mcm0025u/index";
    }

    /**
     * 【旧の確認の順】新パスワードが現在のパスワードと同じか（確認ダイアログの前に画面の JS から呼ぶ）。
     *
     * 【変換元】Mcm0025uScreen.vb - UpdateButton_Click()
     *     If NewPassword1TextBox.Text <> OldPasswordTextBox.Text Then ... Else DisplayMessage(MSG_0141)
     *
     * 読み取りだけ。パスワードの値は返さない（同じかどうかだけ）。
     *
     * @return ok（判定できたか）、same（同じか）。権限が無いときは ok=false と FWM_0012E
     */
    @PostMapping("/check")
    @ResponseBody
    public Map<String, Object> check(@ModelAttribute Mcm0025uForm form) {
        Map<String, Object> result = new LinkedHashMap<>();
        UserInfo loginUser = getLoginUserInfo(session);
        if (loginUser == null || !isPasswordChangeAllowed()) {
            return authorityError(result);
        }
        boolean same = mcm0025uService.isSameAsCurrent(
                loginUser.getUserId(), form.getNewPassword1(), parseLockKey(form.getLastupdateDt()));
        result.put("ok", true);
        result.put("same", same);
        return result;
    }

    /**
     * パスワード変更処理（POST）。画面を開き直さず、結果を JSON で返す。
     *
     * 【変換元】Mcm0025uScreen.vb - UpdateButton_Click()
     *   元コード:
     *     If NewPassword1TextBox.Text <> vbNullString Then
     *         If NewPassword2TextBox.Text <> vbNullString Then
     *             If NewPassword1TextBox.Text = NewPassword2TextBox.Text Then
     *                 If NewPassword1TextBox.Text <> OldPasswordTextBox.Text Then
     *                     PasswordTextBox.Text = NewPassword1TextBox.Text
     *                 Else → DisplayMessage(MSG_0141)  ' 現在のパスワードと同じ
     *             Else → DisplayMessage(MSG_0140)      ' 不一致
     *         Else → DisplayMessage(FWM_0001, "新パスワード（確認）")
     *     Else → DisplayMessage(FWM_0001, "新パスワード")
     *     EndEdit()                                    ' 21文字以上はここで例外（DataSet の MaxLength 20）
     *     If CPMessageUtility.DisplayMessage(MSG_0142) = Cancel Then Exit Sub
     *     OldPasswordTextBox.Text = NewPassword1TextBox.Text
     *     BeginTransaction()
     *     UpdateAll(MCM_MO_TANTO, "TANTO_ID")          ' 競合は DBConcurrencyException → FWM_0009
     *     DisplayMessage(MSG_0008)
     *
     * 確認ダイアログ（MSG_0142G）までは画面の JS が同じ順で確かめる。ここでも同じ順で確かめる（直接の送信への備え）。
     *
     * @return ok（変更したか）、title・icon・message（出すメッセージ）、lockKey（変更後の排他キー）
     */
    @PostMapping("/change")
    @ResponseBody
    public Map<String, Object> changePassword(@ModelAttribute Mcm0025uForm form) {
        log.debug("MCM0025U パスワード変更処理");
        Map<String, Object> result = new LinkedHashMap<>();

        // 【差分一覧 通番264】画面のボタンを使えなくするだけでなく、サーバーでも確かめる。
        //   旧はボタンが使えないため、この場面の文言が無い。MCM0026U と同じ FWM_0012E（権限エラー）にする。
        UserInfo loginUser = getLoginUserInfo(session);
        if (loginUser == null || !isPasswordChangeAllowed()) {
            return authorityError(result);
        }
        String loginId = loginUser.getUserId();
        String pw1 = form.getNewPassword1();
        String pw2 = form.getNewPassword2();

        // 1. 新パスワード空（【MCM0025U #1】半角/全角空白のみも拒否する。非空白の前後の空白はトリムしない）
        if (SearchSqlUtils.isBlankVb(pw1)) {
            return message(result, false, TITLE_INPUT_ERROR, ICON_INFO, MSG_FWM_0001E_PW1);
        }
        // 2. 新パスワード（確認）空
        if (SearchSqlUtils.isBlankVb(pw2)) {
            return message(result, false, TITLE_INPUT_ERROR, ICON_INFO, MSG_FWM_0001E_PW2);
        }
        // 3. 不一致
        if (!pw1.equals(pw2)) {
            return message(result, false, TITLE_INPUT_ERROR, ICON_WARNING, MSG_0140E);
        }

        // 4. 排他・現在と同じ・桁数・更新はサービスで行う
        try {
            // 【不具合修正 通番3】更新者（LASTUPDATE_BY）はログインIDではなく担当者名を登録する。
            Mcm0025uService.ChangeResult r = mcm0025uService.changePassword(
                    loginId, pw1, getLoginUserNameForUpdate(),
                    // 【不具合修正 INT09-010】hidden で往復した排他キーを渡す
                    parseLockKey(form.getLastupdateDt()));

            switch (r.getStatus()) {
                case BLANK:
                    return message(result, false, TITLE_INPUT_ERROR, ICON_INFO, MSG_FWM_0001E_PW1);
                case SAME_AS_CURRENT:
                    return message(result, false, TITLE_INPUT_ERROR, ICON_WARNING, MSG_0141E);
                case TOO_LONG:
                    return message(result, false, TITLE_INPUT_ERROR, ICON_INFO, MSG_TOO_LONG);
                default:
                    break;
            }

            // 【変換元】DisplayMessage(CPMessageConstant.MSG_0008) — 完了メッセージ
            log.info("MCM0025U パスワード変更完了 loginId={}", loginId);
            message(result, true, TITLE_DONE, ICON_INFO, MSG_0008G);
            result.put("lockKey", formatLockKey(r.getLockKey()));
            return result;

        } catch (ExclusiveControlException e) {
            // 【不具合修正 INT09-010】排他競合。旧は DBConcurrencyException → FWM_0009E（入力エラー、icon 64）。
            //   旧と同じく画面の排他キーは変えないため、画面を開き直すまで同じエラーになる。
            //   ※ 汎用の catch (Exception) より前に置くこと。
            log.info("MCM0025U パスワード変更 排他エラー loginId={}", loginId);
            return message(result, false, TITLE_INPUT_ERROR, ICON_INFO, e.getMessage());

        } catch (Exception e) {
            // 旧はフレームワークの例外の画面。文言の定義が無いため、従来の文言のまま（MCM0026U と同じく未決）。
            log.error("MCM0025U パスワード変更エラー loginId={}", loginId, e);
            return message(result, false, TITLE_INPUT_ERROR, ICON_INFO,
                    "パスワードの変更に失敗しました。" + e.getMessage());
        }
    }

    /** FWM_0012E（権限エラー）を返す */
    private Map<String, Object> authorityError(Map<String, Object> result) {
        return message(result, false, TITLE_AUTHORITY_ERROR, ICON_INFO, messageService.getMessage("FWM_0012E"));
    }

    private static Map<String, Object> message(Map<String, Object> result, boolean ok,
                                               String title, String icon, String text) {
        result.put("ok", ok);
        result.put("title", title);
        result.put("icon", icon);
        result.put("message", text);
        return result;
    }
}
