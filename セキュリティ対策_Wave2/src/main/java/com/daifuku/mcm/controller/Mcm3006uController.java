/**
 * 【変換元】Mcm3006uScreen.vb
 * 【説明】担当者マスタ（MCM3006U）コントローラ
 *
 * 元イベント対応:
 *   Mcm3006uScreen_Load       → index (GET)
 *   RowInsertButton_Click      → addRow (POST/AJAX)
 *   UpdateButton_Click         → save (POST)
 *
 * 【不具合修正 #119 NG③】
 *   登録者・更新者にログインIDではなく担当者名（TANTO_NK）を設定するよう変更。
 * 【不具合修正 通番3】取得は共通処理 LoginUserNames.of(session) に統一した
 *   （UserInfo の担当者名 → 認証名（ログインID）→ "SYSTEM" の順）。
 */
package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.entity.TantoKengenEntity;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.service.Mcm3006uService;

@Controller
@RequestMapping("/mcm3006u")
public class Mcm3006uController extends BaseController {

    @Autowired
    private Mcm3006uService service;

    /** 【不具合修正 INT09-028】排他制御関連メッセージの外部化に使用 */
    @Autowired
    private MessageService messageService;

    /**
     * 【不具合修正 INT09-028】排他キー（LASTUPDATE_DT）を hidden で往復させる際の書式。
     *
     * templates/mcm3006u/index.html の #temporals.format に指定している書式と
     * 必ず一致させること。片方だけ変更すると全行が排他エラーになる。
     *
     * LocalDateTime を th:value にそのまま渡すと Spring の ConversionService 設定に
     * よって書式が変わり得るため、画面・サーバーの双方で書式を固定する。
     * ナノ秒9桁まで持たせ、DBの値（Oracle DATE=秒精度 / SQL Server datetime2=最大7桁）を
     * 情報欠落なく往復させる。
     */
    private static final String LOCK_KEY_PATTERN = "yyyy-MM-dd HH:mm:ss.SSSSSSSSS";

    private static final DateTimeFormatter LOCK_KEY_FORMATTER =
            DateTimeFormatter.ofPattern(LOCK_KEY_PATTERN);

    /**
     * 初期表示
     * 元VB: Mcm3006uScreen_Load → Search()
     *   MCM_MO_TANTO / MCM_MO_TANTOKENGEN を全件取得して表示
     */
    @GetMapping
    public String index(Model model, HttpSession session) {
        List<TantoEntity> tantoList = service.loadTantoList();
        List<TantoKengenEntity> kengenList = service.loadTantoKengenList();

        model.addAttribute("tantoList", tantoList);
        model.addAttribute("kengenList", kengenList);
        model.addAttribute("systemriyoOptions", buildSystemriyoOptions());
        model.addAttribute("maintenanceOptions", buildMaintenanceOptions());
        model.addAttribute("shinsaOptions", buildShinsaOptions());
        model.addAttribute("shoninOptions", buildShoninOptions());
        model.addAttribute("riyokengenOptions", buildRiyokengenOptions());
        model.addAttribute("kengenBunruiList", service.loadKengenBunruiList());
        // 【移植】元VB: UpdateButton/MCMMOTANTOROWINSERTBUTTON/MCMMOTANTOROWDELETEBUTTON/
        //   両DataGridView.AuthorityIsThrough=False（「システム管理関連」参照専用権限で非活性）。
        model.addAttribute("canUpdate", canUpdate(session));
        // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId を設定する（MCM0015U・MCM0025U準拠）
        setCommonAttributes(model, session);
        return "mcm3006u/index";
    }

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() 相当。
     *   担当者マスタ（MCM3006U）自体は「システム管理関連」（KENGENBUNRUI_ID=8、
     *   機能ID=MCM3006U）の権限管理対象画面であり、実効権限が「作成(2)」でなければ
     *   登録・行追加・行削除を許可しない（「参照(1)」は画面表示は可だが更新不可）。
     */
    private boolean canUpdate(HttpSession session) {
        String kbn = (String) session.getAttribute(com.daifuku.mcm.common.AppConstants.SESSION_SYSTEM_MANAGEMENT_KENGEN);
        return hasUpdateAuthority() && McmConstants.RIYOKENGEN_KBN_SAKUSEI_CD.equals(kbn);
    }

    /**
     * 行追加（AJAX）
     * 元VB: RowInsertButton_Click
     *   新規担当者ID（正数採番）と権限分類に基づく初期権限行を返す
     */
    @GetMapping("/api/newRow")
    @ResponseBody
    public org.springframework.http.ResponseEntity<?> addRow(HttpSession session) {
        // 【移植】元VB: MCMMOTANTOROWINSERTBUTTON.AuthorityIsThrough=False
        //   （「システム管理関連」参照専用権限で非活性）。
        if (!canUpdate(session)) {
            return org.springframework.http.ResponseEntity.status(403)
                    .body(Map.of("error", "権限がないため実行できません。"));
        }
        BigDecimal newId = service.getNextTantoId();
        List<TantoKengenEntity> kengenRows = service.buildInitialKengenRows(newId);

        TantoEntity newTanto = new TantoEntity();
        newTanto.setTantoId(newId);
        // 元VB: 新規行の初期値設定
        newTanto.setSystemriyoFlg(McmConstants.SYSTEMRIYO_ARI_CD);
        newTanto.setPassword(McmConstants.PASSWORD_INI);
        newTanto.setShinsaFlg(0);
        newTanto.setMitsumoriKin(BigDecimal.ZERO);
        newTanto.setKeiyakuKin(BigDecimal.ZERO);
        newTanto.setShoninFlg(0);
        newTanto.setMitsumorishoninKin(BigDecimal.ZERO);
        newTanto.setKeiyakushoninKin(BigDecimal.ZERO);
        newTanto.setMaintenanceFlg(McmConstants.MAINTENANCE_NASHI_CD);

        return org.springframework.http.ResponseEntity.ok(
                Map.of("tanto", newTanto, "kengenList", kengenRows));
    }

    /**
     * 登録処理
     * 元VB: UpdateButton_Click
     *   1. ログインID重複チェック
     *   2. 上位者ID存在チェック
     *   3. UPDATE/INSERT/DELETE 実行
     *
     * 【不具合修正 #119 NG③】
     *   登録者・更新者に設定する値をログインIDから担当者名（TANTO_NK）に変更。
     *   値は resolveLoginUserName()（共通処理 LoginUserNames.of(session)、通番3）で取得する。
     */
    @PostMapping("/save")
    public String save(
            @RequestParam(value = "tantoIds", required = false) List<BigDecimal> tantoIds,
            @RequestParam(value = "loginIds", required = false) List<String> loginIds,
            @RequestParam(value = "tantoNks", required = false) List<String> tantoNks,
            @RequestParam(value = "jigyosyoNks", required = false) List<String> jigyosyoNks,
            @RequestParam(value = "mailaddresses", required = false) List<String> mailaddresses,
            @RequestParam(value = "oyaloginIds", required = false) List<String> oyaloginIds,
            @RequestParam(value = "shinsaFlgs", required = false) List<Integer> shinsaFlgs,
            // 【不具合修正 #283】BigDecimal直受けだと数値以外の入力時にSpringの型変換で
            //   MethodArgumentTypeMismatchExceptionが発生し、項目別メッセージを出せず
            //   汎用システムエラー画面に落ちてしまう。文字列で受け取り、Service側で
            //   項目別の「数値で入力してください」チェックを行った上でBigDecimalへ変換する。
            @RequestParam(value = "mitsumoriKins", required = false) List<String> mitsumoriKins,
            @RequestParam(value = "keiyakuKins", required = false) List<String> keiyakuKins,
            @RequestParam(value = "shoninFlgs", required = false) List<Integer> shoninFlgs,
            @RequestParam(value = "mitsumorishoninKins", required = false) List<String> mitsumorishoninKins,
            @RequestParam(value = "keiyakushoninKins", required = false) List<String> keiyakushoninKins,
            @RequestParam(value = "systemriyoFlgs", required = false) List<String> systemriyoFlgs,
            @RequestParam(value = "maintenanceFlgs", required = false) List<String> maintenanceFlgs,
            @RequestParam(value = "bikos", required = false) List<String> bikos,
            // 【不具合修正 INT09-028】排他キー（画面表示時点の LASTUPDATE_DT）を hidden で受け取る。
            //   #283 の金額項目と同じ方針で、型変換例外を避けるため文字列で受けて自前でパースする。
            //   新規追加行は空文字（＝DB未登録）で送信される。
            @RequestParam(value = "lastupdateDts", required = false) List<String> lastupdateDts,
            @RequestParam(value = "deleteIds", required = false) List<BigDecimal> deleteIds,
            // 【不具合修正 INT09-028】削除行はDOMから消えるため lastupdateDts に残らない。
            //   行削除時に退避した排他キーを deleteIds と同順で受け取る。
            @RequestParam(value = "deleteLastupdateDts", required = false) List<String> deleteLastupdateDts,
            @RequestParam(value = "kengenTantoIds", required = false) List<BigDecimal> kengenTantoIds,
            @RequestParam(value = "kengenBunruiIds", required = false) List<BigDecimal> kengenBunruiIds,
            @RequestParam(value = "riyokengenKbns", required = false) List<String> riyokengenKbns,
            @RequestParam(value = "kengenBikos", required = false) List<String> kengenBikos,
            // 【不具合修正 INT09-028】権限行の排他キー。
            @RequestParam(value = "kengenLastupdateDts", required = false) List<String> kengenLastupdateDts,
            RedirectAttributes ra,
            HttpSession session) {

        // 【不具合修正 通番436】処理の中身は Ajax 版（saveAjax）と共通の doSave に切り出した。
        //   このリダイレクト版は、結果を flash に入れて自画面へリダイレクトする（従来どおり）。
        //   想定外の例外は従来どおり GlobalExceptionHandler（error/500）へ流す。
        SaveResult result = doSave(tantoIds, loginIds, tantoNks, jigyosyoNks, mailaddresses,
                oyaloginIds, shinsaFlgs, mitsumoriKins, keiyakuKins, shoninFlgs, mitsumorishoninKins,
                keiyakushoninKins, systemriyoFlgs, maintenanceFlgs, bikos, lastupdateDts, deleteIds,
                deleteLastupdateDts, kengenTantoIds, kengenBunruiIds, riyokengenKbns, kengenBikos,
                kengenLastupdateDts, session);
        ra.addFlashAttribute(result.success ? "message" : "error", result.message);
        return "redirect:/mcm3006u";
    }

    /**
     * 【不具合修正 通番436・2244・2219】登録処理（Ajax 版）。
     *
     * VB版はエラーを MessageBox で知らせ、画面（グリッド）と入力はそのまま残る。
     * リダイレクト版（save）はエラーのたびに DB の値で画面を作り直すため入力が消えていた。
     * この口は save と同じ引数（フォームの項目名も同じ）を受け取り、同じ処理（doSave）をして
     * 結果を JSON で返す。画面は入力を残したままエラーを出し、誤りのセルを選べる。
     *
     * CSRF は save と同じく Spring Security の既定（_csrf パラメータまたは X-CSRF-TOKEN ヘッダ）で検証される。
     * 権限の確認も save と同じ（canUpdate）。
     *
     * 応答:
     *   成功        : 200 {"success":true,"message":"登録を完了しました。"}
     *   入力・排他  : 200 {"success":false,"message":..,"title":..,"icon":"info|warn","row":行番号|null,"field":項目名|null}
     *   権限なし    : 200 {"success":false,"message":"権限がないため実行できません。","title":"入力エラー","icon":"info","row":null,"field":null}
     *   想定外の例外: 500 {"success":false,"message":"システムエラーが発生しました。管理者に連絡してください。"}
     *   ※ 引数の型変換の失敗（tantoIds 等に数値でない値）はこのメソッドに入る前に起きるため、
     *     従来どおり GlobalExceptionHandler（error/500 の HTML）になる。CSRF の不一致は Spring Security の 403。
     */
    @PostMapping("/saveAjax")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> saveAjax(
            @RequestParam(value = "tantoIds", required = false) List<BigDecimal> tantoIds,
            @RequestParam(value = "loginIds", required = false) List<String> loginIds,
            @RequestParam(value = "tantoNks", required = false) List<String> tantoNks,
            @RequestParam(value = "jigyosyoNks", required = false) List<String> jigyosyoNks,
            @RequestParam(value = "mailaddresses", required = false) List<String> mailaddresses,
            @RequestParam(value = "oyaloginIds", required = false) List<String> oyaloginIds,
            @RequestParam(value = "shinsaFlgs", required = false) List<Integer> shinsaFlgs,
            @RequestParam(value = "mitsumoriKins", required = false) List<String> mitsumoriKins,
            @RequestParam(value = "keiyakuKins", required = false) List<String> keiyakuKins,
            @RequestParam(value = "shoninFlgs", required = false) List<Integer> shoninFlgs,
            @RequestParam(value = "mitsumorishoninKins", required = false) List<String> mitsumorishoninKins,
            @RequestParam(value = "keiyakushoninKins", required = false) List<String> keiyakushoninKins,
            @RequestParam(value = "systemriyoFlgs", required = false) List<String> systemriyoFlgs,
            @RequestParam(value = "maintenanceFlgs", required = false) List<String> maintenanceFlgs,
            @RequestParam(value = "bikos", required = false) List<String> bikos,
            @RequestParam(value = "lastupdateDts", required = false) List<String> lastupdateDts,
            @RequestParam(value = "deleteIds", required = false) List<BigDecimal> deleteIds,
            @RequestParam(value = "deleteLastupdateDts", required = false) List<String> deleteLastupdateDts,
            @RequestParam(value = "kengenTantoIds", required = false) List<BigDecimal> kengenTantoIds,
            @RequestParam(value = "kengenBunruiIds", required = false) List<BigDecimal> kengenBunruiIds,
            @RequestParam(value = "riyokengenKbns", required = false) List<String> riyokengenKbns,
            @RequestParam(value = "kengenBikos", required = false) List<String> kengenBikos,
            @RequestParam(value = "kengenLastupdateDts", required = false) List<String> kengenLastupdateDts,
            HttpSession session) {

        SaveResult result;
        try {
            result = doSave(tantoIds, loginIds, tantoNks, jigyosyoNks, mailaddresses,
                    oyaloginIds, shinsaFlgs, mitsumoriKins, keiyakuKins, shoninFlgs, mitsumorishoninKins,
                    keiyakushoninKins, systemriyoFlgs, maintenanceFlgs, bikos, lastupdateDts, deleteIds,
                    deleteLastupdateDts, kengenTantoIds, kengenBunruiIds, riyokengenKbns, kengenBikos,
                    kengenLastupdateDts, session);
        } catch (RuntimeException ex) {
            // 想定外の例外（DB のエラー等）。DB は @Transactional によりロールバック済み。
            //   JSON を待っている画面のため、共通のエラー画面（error/500）の文言を JSON で返す。
            logger.error("[システムエラー] MCM3006U saveAjax - {}", ex.getMessage(), ex);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", Boolean.FALSE);
            body.put("message", SYSTEM_ERROR_MESSAGE);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", result.success);
        body.put("message", result.message);
        if (!result.success) {
            body.put("title", result.title);
            body.put("icon", result.icon);
            body.put("row", result.row);
            body.put("field", result.field);
        }
        // 入力・排他・権限のエラーも HTTP 200（success=false）で返す（画面との取り決め）。
        return ResponseEntity.ok(body);
    }

    /** 想定外の例外の文言（GlobalExceptionHandler の error/500 と同じ） */
    private static final String SYSTEM_ERROR_MESSAGE = "システムエラーが発生しました。管理者に連絡してください。";

    /**
     * 【不具合修正 通番436】登録の結果（リダイレクト版・Ajax 版の共通）。
     */
    private static final class SaveResult {
        final boolean success;
        final String message;
        final String title;
        final String icon;
        final Integer row;
        final String field;

        private SaveResult(boolean success, String message,
                           String title, String icon, Integer row, String field) {
            this.success = success;
            this.message = message;
            this.title = title;
            this.icon = icon;
            this.row = row;
            this.field = field;
        }

        static SaveResult ok(String message) {
            return new SaveResult(true, message, null, null, null, null);
        }

        /**
         * 入力・排他・権限のエラー（行・項目が分からないもの）。
         * 見出しは「入力エラー」、アイコンは info（排他は CPMessage.xml FWM_0009E：caption="入力エラー" icon="64"）。
         */
        static SaveResult error(String message) {
            return new SaveResult(false, message,
                    Mcm3006uService.TITLE_INPUT_ERROR, Mcm3006uService.ICON_INFO, null, null);
        }

        /** 業務エラー。行番号・項目名・アイコンを持つ例外ならその値を使う。 */
        static SaveResult error(McmBusinessException ex) {
            if (ex instanceof Mcm3006uService.InputErrorException ie) {
                return new SaveResult(false, ie.getMessage(),
                        ie.getTitle(), ie.getIcon(), ie.getRow(), ie.getField());
            }
            return error(ex.getMessage());
        }
    }

    /**
     * 【不具合修正 通番436】登録処理の中身（save・saveAjax の共通）。
     * 元VB: UpdateButton_Click
     *
     * 入力・排他・権限のエラーは SaveResult で返す。想定外の例外はそのまま投げる。
     */
    private SaveResult doSave(
            List<BigDecimal> tantoIds,
            List<String> loginIds,
            List<String> tantoNks,
            List<String> jigyosyoNks,
            List<String> mailaddresses,
            List<String> oyaloginIds,
            List<Integer> shinsaFlgs,
            List<String> mitsumoriKins,
            List<String> keiyakuKins,
            List<Integer> shoninFlgs,
            List<String> mitsumorishoninKins,
            List<String> keiyakushoninKins,
            List<String> systemriyoFlgs,
            List<String> maintenanceFlgs,
            List<String> bikos,
            List<String> lastupdateDts,
            List<BigDecimal> deleteIds,
            List<String> deleteLastupdateDts,
            List<BigDecimal> kengenTantoIds,
            List<BigDecimal> kengenBunruiIds,
            List<String> riyokengenKbns,
            List<String> kengenBikos,
            List<String> kengenLastupdateDts,
            HttpSession session) {

        // 【移植】元VB: UpdateButton.AuthorityIsThrough=False（「システム管理関連」参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate(session)) {
            return SaveResult.error("権限がないため実行できません。");
        }

        // 【不具合修正 INT09-028】排他キーは行と1対1で対応する必要がある。
        //   件数がずれると別の行の排他キーで判定してしまい、誤検知・検知漏れの両方が起きる。
        //   画面改ざんやテンプレート／JSの実装ミスをここで確実に弾く。
        if (!isLockKeyCountValid(tantoIds, lastupdateDts)
                || !isLockKeyCountValid(deleteIds, deleteLastupdateDts)
                || !isLockKeyCountValid(kengenTantoIds, kengenLastupdateDts)) {
            return SaveResult.error(messageService.getMessage("mcm3006u.msg.invalidLockInfo"));
        }

        // 担当者リスト組み立て
        List<TantoEntity> updateList = new ArrayList<>();
        try {
            if (tantoIds != null) {
                for (int i = 0; i < tantoIds.size(); i++) {
                    TantoEntity e = new TantoEntity();
                    e.setTantoId(tantoIds.get(i));
                    e.setLoginId(getAt(loginIds, i));
                    // 【MCM3006U #5】passwords リクエストパラメータ受付を廃止し、新規登録時は初期パスワード固定を強制する（既存行は Service が DB 値を維持）。
                    e.setPassword(McmConstants.PASSWORD_INI);
                    e.setTantoNk(getAt(tantoNks, i));
                    e.setJigyosyoNk(getAt(jigyosyoNks, i));
                    e.setMailaddress(getAt(mailaddresses, i));
                    e.setOyaloginId(getAt(oyaloginIds, i));
                    // 【不具合修正 通番440】フラグの空文字（DB が NULL の行）は null のまま扱う
                    //   （Integer への変換で空文字は null になる）。
                    e.setShinsaFlg(getAtInt(shinsaFlgs, i));
                    // 【不具合修正 #283】数値以外が送信された場合、項目別メッセージで
                    //   McmBusinessExceptionをスローする（GlobalExceptionHandlerの
                    //   汎用500エラーに落とさない）。
                    // 【不具合修正 通番2232・2238・437】VB と同じ読み方・桁あふれ・空の扱いにし、
                    //   文言の項目名は VB の一覧の見出し（Mcm3006uScreen.Designer.vb の HeaderText）に合わせる。
                    e.setMitsumoriKin(parseKingaku(mitsumoriKins, i, "mitsumoriKins", "見積審査上限"));
                    e.setKeiyakuKin(parseKingaku(keiyakuKins, i, "keiyakuKins", "契約審査上限"));
                    e.setShoninFlg(getAtInt(shoninFlgs, i));
                    e.setMitsumorishoninKin(parseKingaku(mitsumorishoninKins, i, "mitsumorishoninKins", "見積承認上限"));
                    e.setKeiyakushoninKin(parseKingaku(keiyakushoninKins, i, "keiyakushoninKins", "契約承認上限"));
                    // 【不具合修正 通番440】空文字は null にする（"0" とはみなさない）。
                    e.setSystemriyoFlg(blankToNull(getAt(systemriyoFlgs, i)));
                    e.setMaintenanceFlg(blankToNull(getAt(maintenanceFlgs, i)));
                    e.setBiko(getAt(bikos, i));
                    // 【不具合修正 INT09-028】排他キーをEntityに載せてServiceへ渡す。
                    //   Serviceで「DBの現在値」と突き合わせて競合を判定する。
                    e.setLastupdateDt(parseLockKey(lastupdateDts, i));
                    updateList.add(e);
                }
            }
        } catch (McmBusinessException ex) {
            return SaveResult.error(ex);
        }

        // 担当者権限リスト組み立て
        List<TantoKengenEntity> kengenList = new ArrayList<>();
        try {
            if (kengenTantoIds != null) {
                for (int i = 0; i < kengenTantoIds.size(); i++) {
                    TantoKengenEntity k = new TantoKengenEntity();
                    k.setTantoId(kengenTantoIds.get(i));
                    k.setKengenbunruiId(getAtBd(kengenBunruiIds, i));
                    // 【不具合修正 通番440】空文字（DB が NULL の行）は null にする。
                    k.setRiyokengenKbn(blankToNull(getAt(riyokengenKbns, i)));
                    k.setBiko(getAt(kengenBikos, i));
                    // 【不具合修正 INT09-028】権限行の排他キー。
                    //   CROSS JOIN で表示補完された未登録行は空文字（null）で送られる。
                    k.setLastupdateDt(parseLockKey(kengenLastupdateDts, i));
                    kengenList.add(k);
                }
            }
        } catch (McmBusinessException ex) {
            return SaveResult.error(ex);
        }

        if (deleteIds == null) {
            deleteIds = new ArrayList<>();
        }

        // 【不具合修正 INT09-028】削除対象の排他キーを担当者ID→LASTUPDATE_DT のマップにする。
        //   deleteIds と deleteLastupdateDts は同順で送信される前提（件数は上でチェック済み）。
        Map<BigDecimal, LocalDateTime> deleteLastupdateDtMap = new LinkedHashMap<>();
        try {
            for (int i = 0; i < deleteIds.size(); i++) {
                deleteLastupdateDtMap.put(deleteIds.get(i), parseLockKey(deleteLastupdateDts, i));
            }
        } catch (McmBusinessException ex) {
            return SaveResult.error(ex);
        }

        // 【不具合修正 #119 NG③】
        // 登録者・更新者に担当者名（TANTO_NK）を使用する。
        // 【通番3】LoginUserNames.of(session)（担当者名 → ログインID → "SYSTEM"）で取得する。
        String loginUserName = resolveLoginUserName(session);

        try {
            service.save(updateList, deleteIds, deleteLastupdateDtMap, kengenList, loginUserName);
            // #313: 登録完了メッセージを「登録を完了しました。」に修正（messages.properties の MCM3006U 専用キーを参照）
            return SaveResult.ok(messageService.getMessage("mcm3006u.msg.saveComplete"));
        } catch (ExclusiveControlException ex) {
            // 【不具合修正 INT09-028】排他競合。
            //   移行元VBでは DBConcurrencyException を捕捉して FWM_0009 を表示していた箇所に相当。
            //   DBは @Transactional により全件ロールバック済み。
            //   リダイレクト版は再表示でDBの最新値が読み込まれるため、
            //   利用者は先行更新の内容を確認したうえで操作をやり直せる。
            // 【不具合修正 通番436】見出し・アイコンは CPMessage.xml FWM_0009E（入力エラー・info）。
            return SaveResult.error(String.join("\n", ex.getErrors()));
        } catch (McmBusinessException ex) {
            return SaveResult.error(ex);
        }
    }

    /**
     * 【不具合修正 #119 NG③】登録者・更新者に設定するユーザー名を解決する。
     *
     * 優先順位（共通処理 LoginUserNames.of(session)、通番3）:
     *   1. セッションの UserInfo.getUserName()（担当者名 = TANTO_NK）
     *   2. 認証名（ログインID）※ セッション切れ等で UserInfo が取得できない場合
     *   3. "SYSTEM"（未ログイン）
     *
     * @param session HTTPセッション
     * @return 登録者・更新者に設定する文字列
     */
    private String resolveLoginUserName(HttpSession session) {
        // 【不具合修正 通番3】共通処理（LoginUserNames）に統一する。
        return com.daifuku.mcm.common.LoginUserNames.of(session);
    }

    // ===== コンボボックス選択肢 =====

    private List<Map<String, String>> buildSystemriyoOptions() {
        return List.of(
            Map.of("key", McmConstants.SYSTEMRIYO_NASHI_CD, "value", "×"),
            Map.of("key", McmConstants.SYSTEMRIYO_ARI_CD,   "value", "○")
        );
    }

    private List<Map<String, String>> buildMaintenanceOptions() {
        return List.of(
            Map.of("key", McmConstants.MAINTENANCE_NASHI_CD, "value", "×"),
            Map.of("key", McmConstants.MAINTENANCE_ARI_CD,   "value", "○")
        );
    }

    private List<Map<String, Object>> buildShinsaOptions() {
        // 【表示統一】システム利用欄（buildSystemriyoOptions）と同じ「×/○」表記に揃える
        //   ※ 保存値(key)は元VB同様 0=なし / 1=あり のまま。表示ラベルのみ変更。
        return List.of(
            Map.of("key", 0, "value", "×"),
            Map.of("key", 1, "value", "○")
        );
    }

    private List<Map<String, Object>> buildShoninOptions() {
        // 【表示統一】システム利用欄（buildSystemriyoOptions）と同じ「×/○」表記に揃える
        //   ※ 保存値(key)は元VB同様 0=なし / 1=あり のまま。表示ラベルのみ変更。
        return List.of(
            Map.of("key", 0, "value", "×"),
            Map.of("key", 1, "value", "○")
        );
    }

    private List<Map<String, String>> buildRiyokengenOptions() {
        return List.of(
            Map.of("key", McmConstants.RIYOKENGEN_KBN_NASI_CD,    "value", "なし"),
            Map.of("key", McmConstants.RIYOKENGEN_KBN_SANSYO_CD,  "value", "参照"),
            Map.of("key", McmConstants.RIYOKENGEN_KBN_SAKUSEI_CD, "value", "作成")
        );
    }

    // ===== ユーティリティ =====

    private String getAt(List<String> list, int i) {
        return (list != null && i < list.size()) ? list.get(i) : null;
    }

    private Integer getAtInt(List<Integer> list, int i) {
        return (list != null && i < list.size()) ? list.get(i) : null;
    }

    private BigDecimal getAtBd(List<BigDecimal> list, int i) {
        return (list != null && i < list.size()) ? list.get(i) : null;
    }

    /**
     * 【不具合修正 #283】金額欄（文字列）を数値チェックした上でBigDecimalへ変換する。
     *
     * 元は @RequestParam で直接 BigDecimal 型にバインドしていたため、
     * 数値以外の文字列（例: "abc"）が送信されると Spring の型変換で
     * MethodArgumentTypeMismatchException が発生し、項目別のエラーメッセージを
     * 表示できず GlobalExceptionHandler の汎用システムエラー画面に落ちていた。
     * 文字列で受け取り、ここで明示的に数値チェックを行うことで、
     * 業務エラー（McmBusinessException）として項目別メッセージを返せるようにする。
     *
     * 【不具合修正 通番437・2232・2238・2206】判定は Mcm3006uService.parseKingaku（VB の
     *   Decimal.Parse(NumberStyles.Any, ja-JP) と同じ）に任せる。
     *   空欄・空白だけ・未送信は null（VB と同じく NULL のまま登録する。以前は 0 にしていた）。
     *   小数は丸めない。
     *
     * @param list  画面から送信された金額文字列リスト
     * @param i     行インデックス（送られた配列の添字）
     * @param field フォームの項目名（エラーの位置として返す）
     * @param label エラーメッセージに使用する項目名（VB の一覧の見出し）
     * @return 変換後の金額（空欄は null）
     * @throws McmBusinessException 数値でない・桁あふれの場合（行番号・項目名付き）
     */
    private BigDecimal parseKingaku(List<String> list, int i, String field, String label) {
        return Mcm3006uService.parseKingaku(getAt(list, i), i, field, label);
    }

    /**
     * 【不具合修正 通番440】空文字・空白だけを null にする（フラグ・利用権限区分用）。
     *   DB が NULL の行は画面が空文字で送る。SQL Server は数値の列へ '' を入れると 0 にするため、
     *   必ず null にして書く。選択肢にない値（例: "2"）はそのまま返す。
     */
    private static String blankToNull(String value) {
        return (value == null || value.trim().isEmpty()) ? null : value.trim();
    }

    /**
     * 【不具合修正 INT09-028】排他キー（LASTUPDATE_DT）と対象行の件数が一致するか確認する。
     *
     * 行のhiddenと排他キーのhiddenは必ず同数・同順で送信される必要がある。
     * 片方だけ出力されると排他キーが1つずれて別の行の値で判定してしまうため、
     * ここで不整合を検出する。対象行が0件（未送信）の場合は排他キーも空でよい。
     *
     * @param rowIds   行を識別するIDのリスト（担当者ID等）
     * @param lockKeys 排他キーのリスト
     * @return 件数が整合している場合 true
     */
    private boolean isLockKeyCountValid(List<?> rowIds, List<String> lockKeys) {
        int rowCount = (rowIds == null) ? 0 : rowIds.size();
        int keyCount = (lockKeys == null) ? 0 : lockKeys.size();
        if (rowCount == 0) {
            return keyCount == 0;
        }
        return rowCount == keyCount;
    }

    /**
     * 【不具合修正 INT09-028】hidden で往復した排他キー（LASTUPDATE_DT）を LocalDateTime へ変換する。
     *
     * hidden の値は index.html が {@link #LOCK_KEY_PATTERN} の書式で出力したもの。
     * DBから読み取った値をそのまま文字列化して戻し、同じ書式でパースし直すため、
     * パース結果はDBの値と等価になり、DB側の型精度に影響されずに比較できる。
     *
     * 空文字は「DB未登録の行」（画面で追加した新規行や、CROSS JOIN で表示補完された
     * 権限行）を意味するため null を返す。
     *
     * 形式不正は画面改ざんや想定外の実装変更を意味する。null（＝排他キーなし）として
     * 扱うと排他チェックをすり抜けてしまうため、業務エラーとして処理を中断する。
     *
     * @param list  排他キー文字列のリスト
     * @param i     行インデックス
     * @return 排他キー（DB未登録行は null）
     * @throws McmBusinessException 形式が不正な場合
     */
    private LocalDateTime parseLockKey(List<String> list, int i) {
        String value = getAt(list, i);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), LOCK_KEY_FORMATTER);
        } catch (DateTimeParseException ex) {
            throw new McmBusinessException(
                    messageService.getMessage("mcm3006u.msg.invalidLockInfo"), ex);
        }
    }

    @Override
    protected String getScreenTitle() { return "担当者マスタ"; }

    @Override
    protected String getFunctionId() { return "MCM3006U"; }
}