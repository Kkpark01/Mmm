package com.daifuku.mcm.controller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.form.Mcm0026uForm;
import com.daifuku.mcm.service.Mcm0026uService;

/**
 * 【変換元】Mcm0026uScreen.vb (73行)
 *   画面ID: MCM0026U
 *   画面名: パスワード初期化
 *   元クラス: Mcm0026uScreen (Inherits CPBaseUserControl)
 *
 * 担当者のパスワードを初期値にリセットする画面のコントローラー。
 *
 * 【VB.NETコントロール → HTML要素 対応】
 *   UsernameLabel        → label "ユーザー名"
 *   UsernameCpCombobox   → select#selectedLoginId (DropDownList)
 *   PasswordTextBox      → （非表示 — サーバー側で処理）
 *   UpdateButton         → button "初期化"
 */
@Controller
@RequestMapping("/mcm0026u")
public class Mcm0026uController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(Mcm0026uController.class);

    @Autowired
    private Mcm0026uService mcm0026uService;

    @Autowired
    private HttpSession session;

    /** 【差分一覧 通番265〜1089・作成者決定】文言は旧の CPMessage.xml の定義（messages.properties）を使う */
    @Autowired
    private MessageService messageService;

    /**
     * 完了のメッセージ。
     * 【変換元】DisplayMessage(CPMessageConstant.MSG_0008) — CPMessage.xml MSG_0008G「登録を完了しました。」
     *   messages.properties の MSG_0008 系は別の文言で使われているため、旧の定義の文言をここに置く。
     */
    private static final String MSG_0008G_TEXT = "登録を完了しました。";

    /**
     * 画面タイトルを返す。
     * 【変換元】CPBaseUserControl.ScreenTitle プロパティ
     */
    @Override
    protected String getScreenTitle() {
        return "パスワード初期化";
    }

    /**
     * 機能IDを返す。
     * 【変換元】CPBaseUserControl.FunctionId プロパティ
     */
    @Override
    protected String getFunctionId() {
        return "MCM0026U";
    }

    /**
     * 画面初期表示（GET）。
     *
     * 【変換元】Mcm0026uScreen.vb - Mcm0026uScreen_Load()
     *   元コード:
     *     MyBase.AddTableAdapter(Me.MCM_MO_TANTOTableAdapter)
     *   → ドロップダウン用の担当者リストを取得してモデルに設定。
     */
    @GetMapping
    public String index(Model model, RedirectAttributes ra) {
        log.debug("MCM0026U 画面初期表示");

        // 【追加 #144】権限チェック：「システム管理関連」権限が無いユーザーは画面遷移を抑止する
        //   単体テスト仕様書 エビデンス0026-23 の期待結果：
        //   「権限のない担当者はボタン表示がなく、画面を開けない」に対応。
        if (!hasSystemManagementAuthority(session)) {
            log.warn("MCM0026U 権限なしユーザーによる画面起動試行 userId={}", getLoginUserId());
            // 【作成者決定】文言は旧の FWM_0012E「権限がないため遷移できません。」
            ra.addFlashAttribute("error", messageService.getMessage("FWM_0012E"));
            return "redirect:/menu";
        }

        // 共通属性（screenTitle, screenId等）を設定
        setCommonAttributes(model, session);

        // 【不具合修正 #145】権限判定：参照権限のみか判定
        //   元VB: UsernameCpCombobox / UpdateButton の AuthorityIsThrough = False
        //   利用権限が「参照（1）」の場合は画面上のコンポーネントを非活性とする。
        // 【差分一覧 通番1084】サーバーの判定（isInspectionUser）と同じ条件で、一覧とボタンを使えなくする
        boolean isInspection = isInspectionUser();
        model.addAttribute("isInspection", isInspection);

        // ドロップダウン用の担当者リストを取得
        // 【変換元】UsernameCpCombobox.DataSource = McmUserNameDataTable
        List<TantoEntity> userList = new ArrayList<>(mcm0026uService.getUserList());

        // フォームオブジェクトを設定
        if (!model.containsAttribute("mcm0026uForm")) {
            model.addAttribute("mcm0026uForm", new Mcm0026uForm());
        }

        // 【差分一覧 通番265】初期化・エラーの後の画面で、選んでいた担当者が一覧に無いとき
        //   （開いている間に消された・システム利用を外された）。
        //   旧は一覧を画面を作るときに読み、開いている間は変わらないため、選んだ担当者は一覧に残って選んだまま。
        //   新は読み直すため、そのままでは一覧に無く、ブラウザが先頭の担当者を選んでしまう
        //   （気づかずに押すと別の担当者を初期化する）。旧と同じく、選んでいた担当者を一覧に足して選んだままにする。
        Mcm0026uForm currentForm = (Mcm0026uForm) model.getAttribute("mcm0026uForm");
        keepSelectedUser(userList, currentForm);
        model.addAttribute("userList", userList);

        model.addAttribute("screenTitle", getScreenTitle());
        model.addAttribute("screenId", getFunctionId());

        return "mcm0026u/index";
    }

    /**
     * パスワード初期化処理（POST）。
     *
     * 【変換元】Mcm0026uScreen.vb - UpdateButton_Click()
     *   元コード:
     *     Me.Mcm0026uDataSet.MCM_MO_TANTO.Clear()
     *     MyBase.BeginTransaction()
     *     Me.MCM_MO_TANTOTableAdapter.Fill(..., UsernameCpCombobox.SelectedValue)
     *     PasswordTextBox.Text = McmConstant.PASSWORD_INI
     *     Me.MCM_MO_TANTOBindingSource.EndEdit()
     *     If CPMessageUtility.DisplayMessage(CPMessageConstant.MSG_0143) = Cancel Then Exit Sub
     *     Me.BeginTransaction()
     *     MyBase.UpdateAll(Me.Mcm0026uDataSet.MCM_MO_TANTO, "TANTO_ID")
     *     DisplayMessage(CPMessageConstant.MSG_0008)
     *
     * PRGパターンでリダイレクト。
     */
    @PostMapping("/initialize")
    public String initialize(@ModelAttribute Mcm0026uForm form,
                             RedirectAttributes ra) {
        log.debug("MCM0026U パスワード初期化処理 loginId={}", form.getSelectedLoginId());

        // 【追加 #144】権限チェック：「システム管理関連」権限が無いユーザーによる
        //   URL直叩き・フォーム直接送信での初期化実行を抑止する（画面遷移抑止のバックエンド側担保）。
        if (!hasSystemManagementAuthority(session)) {
            log.warn("MCM0026U 権限なしユーザーによる初期化実行試行 userId={}", getLoginUserId());
            // 【作成者決定】文言は旧の FWM_0012E「権限がないため遷移できません。」
            ra.addFlashAttribute("error", messageService.getMessage("FWM_0012E"));
            return "redirect:/menu";
        }

        // 【不具合修正 #145】更新権限チェック（参照権限ユーザーによる不正実行の抑止）
        if (isInspectionUser()) {
            UserInfo loginUser = getLoginUserInfo(session);
            log.warn("MCM0026U 更新権限なしユーザーによる初期化実行試行 loginId={}",
                    (loginUser != null ? loginUser.getUserId() : "UNKNOWN"));
            // 【作成者決定】文言は旧の FWM_0012E「権限がないため遷移できません。」
            ra.addFlashAttribute("error", messageService.getMessage("FWM_0012E"));
            return "redirect:/mcm0026u";
        }

        // 【差分一覧 通番266・作成者決定】ユーザー名が空（一覧が0件）のときの「ユーザーを選択してください。」は
        //   旧に無い文言のため廃止した。空のときは Service が FWM_0009E で止める（担当者が見つからないときと同じ）。

        // 更新者を取得
        // 【不具合修正 #0026-19】従来は UserInfo.getLoginId()（未設定のため常に null）を使っており、
        //   updatedBy が SYSTEM になっていた。現在は下記（通番3）の担当者名を使う。
        // 【変換元】Session("loginUser") → HttpSession
        // 【不具合修正 通番3】更新者（LASTUPDATE_BY）はログインIDではなく担当者名を登録する。
        //   VB版も MyBase.UpdateAll → GetUpdateUser（担当者名）で登録していた。
        String updatedBy = getLoginUserNameForUpdate();

        try {
            // パスワード初期化実行
            mcm0026uService.initializePassword(form.getSelectedLoginId(), form.getLockKey(), updatedBy);

            // 【変換元】DisplayMessage(CPMessageConstant.MSG_0008) — 完了メッセージ
            // 【作成者決定】文言は旧の MSG_0008G「登録を完了しました。」（従来は「パスワードを初期化しました。」）
            //   パスワードがすでに初期値で更新しなかったとき（通番1089）も、旧と同じく出す。
            ra.addFlashAttribute("message", MSG_0008G_TEXT);

            // 【不具合修正 #143】初期化完了後もユーザー名欄の選択状態を保持するため、
            //   実行時に選択されていたformをフラッシュ属性として渡す。
            //   index()側の `if (!model.containsAttribute("mcm0026uForm"))` により、
            //   ここで渡したformがそのまま再表示画面で使用される。
            ra.addFlashAttribute("mcm0026uForm", form);

            log.info("MCM0026U パスワード初期化完了 loginId={}", form.getSelectedLoginId());

        } catch (ExclusiveControlException e) {
            // 【VB準拠】排他競合（VB: DBConcurrencyException → FWM_0009E）。
            //   Service の @Transactional によりロールバック済み。
            //   既存のエラー表示（flash "error"）と同じ経路で文言のみを表示する。
            log.info("MCM0026U 排他競合 loginId={}", form.getSelectedLoginId());
            ra.addFlashAttribute("error", String.join("\n", e.getErrors()));
            ra.addFlashAttribute("mcm0026uForm", form);
        } catch (Exception e) {
            log.error("MCM0026U パスワード初期化エラー loginId={}", form.getSelectedLoginId(), e);
            // 【共通 #2】生例外メッセージは画面に出さずログ出力のみとし、固定文言を返す。
            ra.addFlashAttribute("error", "パスワードの初期化に失敗しました。");

            // 【不具合修正 #143】異常終了時も、利用者が再操作しやすいよう選択状態を保持する。
            ra.addFlashAttribute("mcm0026uForm", form);
        }

        return "redirect:/mcm0026u";
    }

    /**
     * 【差分一覧 通番266】初期化ボタンを押した時点の排他キーを返す（画面の JS から呼ぶ）。
     *
     * 【変換元】Mcm0026uScreen.vb - UpdateButton_Click()
     *     Me.MCM_MO_TANTOTableAdapter.Fill(..., UsernameCpCombobox.SelectedValue)  ← 確認（MSG_0143G）の前に読む
     *
     * 読み取りだけ。担当者が見つからなくても、旧と同じく確認は出す（OK の後に FWM_0009E で止まる）。
     *
     * @param loginId ログインID
     * @return ok（呼べたか）、found（担当者が有るか）、lockKey（排他キー）
     */
    @GetMapping("/lockKey")
    @ResponseBody
    public Map<String, Object> lockKey(@RequestParam(name = "loginId", required = false) String loginId) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (!hasSystemManagementAuthority(session) || isInspectionUser()) {
            result.put("ok", false);
            return result;
        }
        Optional<String> key = mcm0026uService.findLockKey(loginId);
        result.put("ok", true);
        result.put("found", key.isPresent());
        result.put("lockKey", key.orElse(""));
        return result;
    }

    /**
     * 参照権限だけのユーザーか（【不具合修正 #145】の判定。初期表示と同じ条件）。
     * 【差分一覧 通番1084・79・VB準拠】旧は自画面（システム管理関連。KENGENBUNRUI_ID=8）の権限区分が参照のとき、
     *   ユーザー名の一覧と初期化のボタン（AuthorityIsThrough=False）を使えなくする。
     *   従来はログイン全体の権限（全分類の最大値）だけを見ており、システム管理関連が参照でも、ほかの分類で作成を持つと初期化できた。
     *   MCM3006U（担当者マスタ）と同じく、システム管理関連が「作成」で、この画面の機能の権限も作成のときだけ更新できるとする。
     */
    private boolean isInspectionUser() {
        UserInfo userInfo = getLoginUserInfo(session);
        String authority = (userInfo != null) ? userInfo.getAuthorityDivision() : "";
        String systemKengen = (String) session.getAttribute(AppConstants.SESSION_SYSTEM_MANAGEMENT_KENGEN);
        return AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(authority)
                || !hasFunctionUpdateAuthority(getFunctionId())
                || !com.daifuku.mcm.common.McmConstants.RIYOKENGEN_KBN_SAKUSEI_CD.equals(systemKengen);
    }

    /**
     * 【差分一覧 通番265】選んでいた担当者が一覧に無ければ、一覧に足す（ログインID順の位置）。
     *   名前は画面から送られた表示値（selectedTantoNk）を使う。表示だけに使い、DB には書かない。
     */
    private void keepSelectedUser(List<TantoEntity> userList, Mcm0026uForm form) {
        if (form == null || form.getSelectedLoginId() == null || form.getSelectedLoginId().isEmpty()) {
            return;
        }
        String loginId = form.getSelectedLoginId();
        for (TantoEntity user : userList) {
            if (loginId.equals(user.getLoginId())) {
                return;
            }
        }
        TantoEntity kept = new TantoEntity();
        kept.setLoginId(loginId);
        String name = form.getSelectedTantoNk();
        kept.setTantoNk(name == null || name.isEmpty() ? loginId : name);
        int pos = 0;
        while (pos < userList.size() && userList.get(pos).getLoginId() != null
                && userList.get(pos).getLoginId().compareTo(loginId) < 0) {
            pos++;
        }
        userList.add(pos, kept);
        log.info("MCM0026U 一覧に無い担当者を選んだまま表示 loginId={}", loginId);
    }
}
