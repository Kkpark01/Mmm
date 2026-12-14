package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * 【変換元】Mcm1002u1Screen.vb + Mcm1002u2Screen.vb
 *   MCM1002U 需要家見積作成 Controller
 */

import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.Mcm1002uConstants;
import com.daifuku.mcm.common.Mcm2006uInputCheck;
import com.daifuku.mcm.form.Mcm1002u1Form;
import com.daifuku.mcm.form.Mcm1002u2Form;
import com.daifuku.mcm.form.Mcm1002uDeliveryDto;
import com.daifuku.mcm.service.Mcm1002uService;

@Controller
@RequestMapping("/mcm1002u")
public class Mcm1002uController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(Mcm1002uController.class);

    private final Mcm1002uService service;

    public Mcm1002uController(Mcm1002uService service) {
        this.service = service;
    }

    /** 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId 等を設定する（共通仕様1.1章）。全リクエストの画面表示で実行される。 */
    @ModelAttribute
    public void commonAttributes(Model model, HttpSession session) {
        setCommonAttributes(model, session);
    }

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision() 相当。
     *   「取引先見積関連」権限が「作成」でなければ登録・依頼書発行を許可しない。
     */
    private boolean canUpdate() {
        return hasUpdateAuthority() && service.canUpdate(getLoginUserId());
    }

    // ========================================================
    // Screen1: 機器構成選定（初期表示）
    // 【変換元】Mcm1002u1Screen_Load
    //
    //   呼出し元パターン（3種）:
    //     1) MCM1001U（新規） → URLクエリパラメータで plantId 等を直接渡す
    //     2) MCM1003U（修正/複製・プラント1件） → session["mcm1002uDelivery"] にセット済み
    //     3) MCM1008U（複製・プラント複数選択後） → session["mcm1002uDelivery"] にセット済み
    // ========================================================
    @GetMapping
    public String index(
            @RequestParam(required = false) Long plantId,
            @RequestParam(required = false) Long tmKeiyakujikanId,
            @RequestParam(name = "mitsumori", required = false) Integer mitsumoriParam,
            @RequestParam(required = false) String supportId,
            @RequestParam(required = false) String plantNk,
            @RequestParam(required = false) String nonyusakiCd,
            @RequestParam(required = false) String nonyusakiNk,
            @RequestParam(required = false) Boolean copyFlg,
            @RequestParam(name = "nav", required = false) String nav,
            Model model, HttpSession session) {

        Mcm1002uDeliveryDto delivery = null;

        if (plantId == null) {
            Object flashNav = model.asMap().get("mcm1002u.nav");
            Object flashDelivery = model.asMap().get("mcm1002u.navDelivery");

            boolean regularNavigation =
                    nav != null
                    && nav.equals(flashNav)
                    && flashDelivery instanceof Mcm1002uDeliveryDto;

            if (!regularNavigation) {
                // URL直接アクセス。前回のセッション情報は表示に使用しない。
                // 別タブの作業を壊さないよう、ここではセッションを削除しない。
                Mcm1002u1Form initialForm = new Mcm1002u1Form();
                initialForm.setReturnUrl("/mcm1001u");
                model.addAttribute("form", initialForm);
                model.addAttribute("canUpdate", false);
                return "mcm1002u/index";
            }

            delivery = (Mcm1002uDeliveryDto) flashDelivery;
            normalizeFukuseiJotai(delivery);

            Object flashTabId = model.asMap().get(FLASH_TAB_ID);
            String tabId = (flashTabId instanceof String s && !s.isBlank()) ? s : null;

            Object flashForm = model.asMap().get("mcm1002u.navScreen1Form");
            if (flashForm instanceof Mcm1002u1Form savedForm) {
                // Screen2の「前へ」または未選択エラー戻り。同じタブ状態を維持して選択済みのチェック状態を復元する。
                tabId = putTabState(session, tabId, delivery, savedForm);
                rememberScreen1(savedForm, tabId, model, session);
                model.addAttribute("tabId", tabId);
                model.addAttribute("form", savedForm);
                model.addAttribute("canUpdate", canUpdate());
                return "mcm1002u/index";
            }

            // MCM1003U/MCM1008Uからの新しい遷移（または登録後の「前へ」）。新しいタブIDを割り当てる（既存tabIdがあれば更新）。
            tabId = putTabState(session, tabId, delivery, null);
            model.addAttribute("tabId", tabId);
        }

        Mcm1002u1Form form = new Mcm1002u1Form();

        if (plantId != null) {
            // MCM1001UからのplantId付き遷移は従来どおり扱う。
            delivery = new Mcm1002uDeliveryDto();
            delivery.setMitsumoriFlg(
                    mitsumoriParam != null
                            ? mitsumoriParam
                            : Mcm1002uConstants.SHINKI);
            delivery.setPlantId(java.math.BigDecimal.valueOf(plantId));
            delivery.setPlantNk(plantNk);
            delivery.setNonyusakiCd(nonyusakiCd);
            delivery.setNonyusakiNk(nonyusakiNk);
            delivery.setSupportId(supportId);
            delivery.setTmKeiyakujikanId(tmKeiyakujikanId);
            delivery.setCopyFlg(copyFlg != null && copyFlg);
            delivery.setReturnUrl("/mcm1001u");
            // 【変換元】CPBaseForm.vb AddScreenIdHistory()：画面1 → MCM1001U → 画面1 の場合、画面1が履歴にあるため
            //   それ以降（MCM1001U）が履歴から外れ、戻る先は最初の画面1の戻る先になる。
            if (session.getAttribute(MCM1001U_RESUME_DELIVERY) instanceof Mcm1002uDeliveryDto previous
                    && previous.getReturnUrl() != null) {
                delivery.setReturnUrl(previous.getReturnUrl());
            }
            clearMcm1001uResume(session);
            normalizeFukuseiJotai(delivery);

            String tabId = putTabState(session, null, delivery, null);
            model.addAttribute("tabId", tabId);
        }

        if (delivery != null) {
            form.setPlantId(delivery.getPlantId());
            form.setTmKeiyakujikanId(delivery.getTmKeiyakujikanId());
            form.setNonyusakiCd(delivery.getNonyusakiCd());
            form.setNonyusakiNk(delivery.getNonyusakiNk());
            form.setSupportId(delivery.getSupportId());
            form.setPlantNk(delivery.getPlantNk());
            form.setJotai(delivery.getJotai());
            form.setMitsumoriFlg(delivery.getMitsumoriFlg());
            form.setReturnUrl(delivery.getReturnUrl() != null ? delivery.getReturnUrl() : "/mcm1003u");
        } else {
            form.setReturnUrl("/mcm1003u");
        }

        /*
         * 【不一致修正】元VB: Mcm1002u1Screen_Load() - MCM_TM_MITSUMORITableAdapter.Fill()
         *   plantIdをキーにMCM_MA_PLANT/MCM_MA_NONYUSAKIマスタを結合検索し、
         *   NONYUSAKI_ID・PLANT_ID・SUPPORT_ID等のヘッダ情報を取得する。
         *   この値は最終的にMCM_TM_MITSUMORI新規行の必須項目としてsaveAll()で保存される。
         *   従来はこの検索が行われておらず、nonyusakiId等がform上に存在しないまま
         *   登録され、MCM_TM_MITSUMORI.PLANT_ID等がNULLになる不具合の原因になっていた。
         */
        if (form.getPlantId() != null) {
            Map<String, Object> header = service.findMitsumoriHeader(form.getPlantId(), form.getTmKeiyakujikanId());
            if (header != null) {
                // 【不一致修正】元VB: MCM_TM_MITSUMORI.Rows(0) の TORIHIKISAKI_ID / TM_IRAI_ID / TM_IRAI_NO
                //   （修正・複製時に既存の取引先見積依頼IDを引き継ぐ判定に使用）
                form.setExistingTorihikisakiId(toBigDecimal(header.get("TORIHIKISAKI_ID")));
                form.setExistingTmIraiId(toBigDecimal(header.get("TM_IRAI_ID")));
                form.setExistingTmIraiNo(toStr(header.get("TM_IRAI_NO")));
                form.setNonyusakiId(toBigDecimal(header.get("NONYUSAKI_ID")));
                form.setNonyusakijusyo1Nk(toStr(header.get("JUSYO1_NK")));
                form.setNonyusakijusyo2Nk(toStr(header.get("JUSYO2_NK")));
                form.setNonyubusyoNk(toStr(header.get("NONYUBUSYO_NK")));
                form.setNonyutantosyaNk(toStr(header.get("NONYUTANTOSYA_NK")));
                form.setNonyutelNo(toStr(header.get("NONYUTEL_NO")));
                form.setNonyufaxNo(toStr(header.get("NONYUFAX_NO")));
                // 【不一致修正】元VB: Mcm1002u1Screen_Load()
                //   画面表示（NONYUSAKI_CD/NONYUSAKI_NK/SUPPORT_ID/PLANT_NK）は連携値をそのまま表示し、
                //   マスタ値での補完は行わない（連携値が空なら空欄表示）。
                //   一方、見積登録値（torihikisaki配列のTMA_NONYUSAKI_CD等）はマスタ検索結果
                //   （currentMitsumoriRow）から取得するため、表示用とは別項目に保持する。
                form.setMitsumoriNonyusakiCd(toStr(header.get("NONYUSAKI_CD")));
                form.setMitsumoriNonyusakiNk(toStr(header.get("NONYUSAKI_NK")));
                form.setMitsumoriSupportId(toStr(header.get("SUPPORT_ID")));
                form.setMitsumoriPlantNk(toStr(header.get("PLANT_NK")));
            }
        }

        // 【変換元】Mcm1002u1Screen_Load - 修正時・参照権限時のReadOnly制御
        // 【不具合修正 通番1143】参照専用権限（!canUpdate）の場合も契約有無チェック列を編集不可にする
        boolean hasUpdate = canUpdate();
        boolean readOnly = !hasUpdate;
        if (!readOnly && form.getMitsumoriFlg() == Mcm1002uConstants.SYUSEI) {
            String jotai = form.getJotai();
            readOnly = jotai != null
                    && !Mcm1002uConstants.JOTAI_SAKUSEICHU_NK.equals(jotai)
                    && !Mcm1002uConstants.JOTAI_IRAI_NK.equals(jotai);
        }
        form.setReadOnly(readOnly);

        // 機器構成パターン取得（チェックフラグ付き）
        Long resolvedPlantId = form.getPlantId() != null ? form.getPlantId().longValue() : null;
        if (resolvedPlantId != null) {
            Long keiyakuId = form.getTmKeiyakujikanId() != null ? form.getTmKeiyakujikanId() : 0L;
            form.setKikikoseiRows(service.loadKikikoseiWithCheckFlags(resolvedPlantId, keiyakuId));
            form.setKikimeisaiRows(service.loadKikimeisai(resolvedPlantId, keiyakuId));
            form.setKotaimeisaiRows(service.loadKotaimeisai(resolvedPlantId, keiyakuId));

            // 【不具合修正 通番109】【VB準拠】Mcm1002u1Screen_Load()：
            //   新規初期表示は、コントローラ以外の機器明細・個体明細のみON（コントローラはOFF）とし、
            //   機器構成パターンは「ONの機器明細が1件以上含まれる構成のみON（コントローラのみの構成等はOFF）」とする。
            if (form.getMitsumoriFlg() == Mcm1002uConstants.SHINKI) {
                form.getKikimeisaiRows().forEach(r -> r.setChecked(!r.isControllerFlg()));
                form.getKotaimeisaiRows().forEach(r -> r.setChecked(!r.isControllerFlg()));
                java.util.Set<Long> checkedKoseiIds = new java.util.HashSet<>();
                for (Mcm1002u1Form.KikimeisaiRow m : form.getKikimeisaiRows()) {
                    if (m.isChecked() && m.getKikikoseiId() != null) {
                        checkedKoseiIds.add(m.getKikikoseiId().longValue());
                    }
                }
                form.getKikikoseiRows().forEach(r -> r.setChecked(
                        r.getKikikoseiId() != null && checkedKoseiIds.contains(r.getKikikoseiId().longValue())));
            }
        }

        String activeTabId = (String) model.getAttribute("tabId");
        rememberScreen1(form, activeTabId, model, session);
        model.addAttribute("form", form);
        // 【移植】元VB: NextButton.AuthorityIsThrough=True だが後続のUpdateButton等が
        //   AuthorityIsThrough=False のため、参照専用ユーザーは次画面で操作できない
        //   ことを明示する目的でここでも権限フラグを渡す。
        model.addAttribute("canUpdate", hasUpdate);
        return "mcm1002u/index";
    }

    // ========================================================
    // Screen1 → Screen2 遷移（次へボタン）
    // 【変換元】Mcm1002u1Screen → Mcm1002u2Screen遷移
    // ========================================================
    @PostMapping("/next")
    public String next(@ModelAttribute Mcm1002u1Form posted,
                       @RequestParam(name = "screen1Token", required = false) String screen1Token,
                       @RequestParam(name = "tabId", required = false) String tabId,
                       HttpSession session, RedirectAttributes ra) {

        if (posted.getPlantId() == null) {
            ra.addFlashAttribute(
                    "errors",
                    List.of("プラントが選択されていません。見積作成検索画面から選択してください。"));
            return "redirect:/mcm1002u";
        }

        // 【不具合修正 通番51】タブ単位の状態から画面1の内容と受け渡しDTOを取得する
        TabState state = getTabState(session, tabId);
        // 【性能改善 B-19】画面1は3グリッドの全行全列をhiddenで送信していたため、POST本文が約6MB（10万項目）となり
        //   Tomcatの上限（2MB）を超えて接続が切られていた（HTTP 502／ERR_CONNECTION_RESET）。
        //   一覧の内容は表示時にセッションへ保持したもの（rememberScreen1）を使い、送信されたチェック状態だけを反映する。
        Mcm1002u1Form form = applyScreen1Checks(posted, screen1Token, state);
        if (form == null || state == null || state.delivery == null) {
            ra.addFlashAttribute("errors", List.of(SCREEN1_EXPIRED));
            return "redirect:/mcm1002u";
        }

        Mcm1002uDeliveryDto delivery = state.delivery;
        // Screen1の選択内容でScreen2を組み立て直す（登録後の再表示状態を解除する）
        delivery.setSaved(false);
        delivery.setSavedTmIraiIds(null);
        state.screen1Form = form;

        // 【不具合修正 通番50】【VB準拠】Mcm1002u1Screen.vb NextButton_Click()：
        //   チェックが一つもない場合は MSG_0023E を表示して例外で処理を止め、2画面目へ遷移しない。
        if (service.buildSelection(form, delivery.getMitsumoriFlg()).isEmpty()) {
            String nav = java.util.UUID.randomUUID().toString();
            ra.addAttribute("nav", nav);
            ra.addFlashAttribute("mcm1002u.nav", nav);
            ra.addFlashAttribute("mcm1002u.navDelivery", delivery);
            ra.addFlashAttribute("mcm1002u.navScreen1Form", form);
            ra.addFlashAttribute(FLASH_TAB_ID, tabId);
            ra.addFlashAttribute("errors", List.of("見積依頼する機器を選定してください。"));
            return "redirect:/mcm1002u";
        }
        return redirectToStep2(ra, tabId);
    }

    /**
     * 【不具合修正 通番52 / #471】【VB準拠】元VB: Mcm1002u1Screen_Load()
     *   If IsNull(jotai) Or Me.mitsumoriFlg = Mcm1002uConstant.FUKUSEI Then jotai = 作成中
     *   新規見積（状態が空）および複製見積は初期状態を「作成中」とする。
     *   これにより、依頼書発行時の状態遷移（作成中→依頼）が新規見積でも正しく行われる。
     */
    private static void normalizeFukuseiJotai(Mcm1002uDeliveryDto delivery) {
        if (delivery == null) {
            return;
        }
        if (delivery.getJotai() == null || delivery.getJotai().isBlank()
                || delivery.getMitsumoriFlg() == Mcm1002uConstants.FUKUSEI) {
            delivery.setJotai(Mcm1002uConstants.JOTAI_SAKUSEICHU_NK);
        }
    }

    /** Screen2への正規遷移を示すFlash属性名（#374） */
    private static final String FLASH_STEP2_NAV = "mcm1002u.step2Nav";

    /**
     * 【VB準拠】画面2の変更ステータス（VB: CPBaseForm.ChangeStatus / IsChangedStatus）を再表示後に引き継ぐFlash属性名。
     *   VB版は見積情報グリッドを利用者が編集すると True になり、値を戻しても True のまま。
     *   False に戻るのは画面遷移時と、更新件数1件以上のボタン押下後（CPButton.OnClick → InitChangeStatus）だけ。
     *   登録しなかった押下（エラー・更新対象なし）の後の再表示では押下時の値を引き継ぐ。属性が無い再表示は False。
     */
    private static final String FLASH_CHANGE_STATUS = "mcm1002u.changeStatus";

    /**
     * 【#374不一致修正】Screen2へ正規遷移する。
     *   Screen1（index）と同様に、使い捨てのnavトークンをURLパラメータとFlash属性の
     *   両方に設定する。Flash属性は1回のリダイレクトでのみ有効なため、コピーした
     *   Screen2のURLを別タブに貼り付けた直接アクセスとは区別できる。
     */
    private String redirectToStep2(RedirectAttributes ra, String tabId) {
        String nav = java.util.UUID.randomUUID().toString();
        ra.addAttribute("nav", nav);
        ra.addFlashAttribute(FLASH_STEP2_NAV, nav);
        if (tabId != null && !tabId.isBlank()) {
            ra.addFlashAttribute(FLASH_TAB_ID, tabId);
        }
        return "redirect:/mcm1002u/step2";
    }

    // ========================================================
    // Screen2: 見積依頼機器選定（表示）
    // 【変換元】Mcm1002u2Screen_Load
    // ========================================================
    @GetMapping("/step2")
    public String step2(@ModelAttribute("form") Mcm1002u2Form flashForm,
                        @RequestParam(name = "nav", required = false) String nav,
                        Model model, HttpSession session) {

        /*
         * 【#374不一致修正】【不具合修正 通番51】
         *   正規遷移（navトークン一致）かつタブIDに紐づくセッション状態（TabState）がある場合のみ表示に使用する。
         *   それ以外（URL直接アクセス）は空の画面を参照専用で表示し、別タブの状態は壊さない。
         */
        Object flashTabId = model.asMap().get(FLASH_TAB_ID);
        String tabId = (flashTabId instanceof String s && !s.isBlank()) ? s : null;
        TabState state = getTabState(session, tabId);
        boolean regularNavigation =
                nav != null
                && nav.equals(model.asMap().get(FLASH_STEP2_NAV))
                && state != null
                && state.delivery != null;

        if (!regularNavigation) {
            model.addAttribute("form", new Mcm1002u2Form());
            model.addAttribute("hosyuhohoOptions", service.getHosyuhohoOptions());
            model.addAttribute("tenkenkanoyobiOptions", service.getTenkenkanoyobiOptions());
            model.addAttribute("canUpdate", false);
            model.addAttribute("directAccess", true);
            model.addAttribute("jikantaiLocked", false);
            model.addAttribute("changeStatus", false);
            return "mcm1002u/step2";
        }

        Mcm1002uDeliveryDto delivery = state.delivery;
        Mcm1002u1Form screen1Form = state.screen1Form;

        /*
         * 【#373不一致修正】登録／依頼書発行の失敗時（SQLエラー等）に、DBから
         *   作り直したFormを表示すると、ユーザーが変更した入力内容（回答希望日・
         *   8H/24H・保守方法等）が失われてしまう。エラー時はController側で
         *   RedirectAttributes.addFlashAttribute("form", form) によりFlash経由で
         *   同じ属性名("form")の入力済みFormを引き継いでいるため、Spring MVCが
         *   自動的に@ModelAttribute("form")としてバインドしたFlash復元後のFormが
         *   ここに渡ってくる。その場合はDB再検索を行わず、そのまま画面へ戻す。
         */
        boolean restoredFromFlash = flashForm != null && !flashForm.getMitsumoriRows().isEmpty();
        Mcm1002u2Form form;
        if (restoredFromFlash) {
            form = flashForm;
            // 機器構成パターン・機器構成明細は送信されない表示専用グリッドのため、組み立て直して表示する
            Mcm1002u2Form rebuilt = service.buildScreen2Form(screen1Form, delivery);
            form.setKikikoseiRows(rebuilt.getKikikoseiRows());
            form.setKikimeisaiRows(rebuilt.getKikimeisaiRows());
        } else {
            form = service.buildScreen2Form(screen1Form, delivery);
            /*
             * 【VB準拠】排他制御：画面2表示時点の LASTUPDATE_DT を保持する。
             *   元VB: Mcm1002u2Screen_Load() で Fill した DataSet の Original 値が、updateMethod() の
             *   UpdateAll（UPDATE / DELETE の WHERE Original_LASTUPDATE_DT）の比較対象となる。
             *   登録後の再表示では登録後の値に置き換わる（VB: 登録後の DataSet の値）。
             *   入力内容を Flash で復元した再表示（上の分岐）では読み直さない。
             */
            delivery.setLockVersions(service.captureLockVersions(form, delivery));
            // 【VB準拠】選定変更フラグ（VB: Mcm1002u2Screen_Load の changedFlg）。依頼書発行の更新対象チェックに使う。
            //   登録後の再表示は登録ボタンが非活性（updateMethod を呼ばない）のため判定しない
            if (!delivery.isSaved()) {
                delivery.setChangedFlg(service.isSelectionChanged(screen1Form, delivery));
            }
        }

        model.addAttribute("tabId", tabId);
        model.addAttribute("form", form);
        model.addAttribute("delivery", delivery);
        // 入力エラー等で入力内容を引き継いで表示し直した場合は、未登録の変更が残っている（閉じる・戻るの確認に使う）
        model.addAttribute("formRestored", restoredFromFlash);
        // 保守方法・点検可能曜日のドロップダウン用
        model.addAttribute("hosyuhohoOptions", service.getHosyuhohoOptions());
        model.addAttribute("tenkenkanoyobiOptions", service.getTenkenkanoyobiOptions());
        // 【移植】元VB: UpdateButton/IraisyoHakkoButton.AuthorityIsThrough=False
        //   「取引先見積関連」権限が参照専用の場合、登録・依頼書発行ボタンを非活性にする。
        model.addAttribute("canUpdate", canUpdate());
        // 【VB版準拠】afterUpdate：登録（登録ボタン・依頼書発行）が完了した後は、登録ボタンを非活性にする（UpdateButton.Enabled = False）。
        //   VB版は画面を開き直す（前へ→次へ）まで非活性のまま。Web版の登録済みフラグ（delivery.saved）も「次へ」で解除される
        model.addAttribute("updateLocked", delivery.isSaved());
        model.addAttribute("directAccess", false);
        // 【#471】元VB: Mcm1002u2Screen_Load() If Me.copyFlg Then 8H/24H列.ReadOnly = True
        //   見積複製＋「期間情報を複写する」の場合のみ8H/24Hを編集不可にする（登録後も継続）。
        model.addAttribute("jikantaiLocked", delivery.isCopyFlg());
        // 【VB準拠】updateMethod：「修正」で画面1の選定に変更が無い（Not changedFlg）場合は、画面2の入力に変更が無ければ
        //   通常の登録を行わない（依頼書発行の確認ダイアログの要否を画面側で判定するために渡す）
        model.addAttribute("iraishoNoSelectionChange",
                delivery.getMitsumoriFlg() == Mcm1002uConstants.SYUSEI && !delivery.isChangedFlg());
        // 【VB準拠】updateMethod の更新対象チェックは見積フラグが「修正」の場合だけ行う（If mitsumoriFlg = SYUSEI Then）
        model.addAttribute("mitsumoriSyusei", delivery.getMitsumoriFlg() == Mcm1002uConstants.SYUSEI);
        // 【VB準拠】変更ステータス（IsChangedStatus）の初期値。登録しなかった押下の後の再表示は押下時の値を引き継ぐ。
        //   Flash属性が無く入力内容を引き継いだ再表示（従来の経路）は変更ありとして扱う
        Object flashChangeStatus = model.asMap().get(FLASH_CHANGE_STATUS);
        model.addAttribute("changeStatus",
                flashChangeStatus instanceof Boolean ? (Boolean) flashChangeStatus : restoredFromFlash);
        return "mcm1002u/step2";
    }

    // ========================================================
    // 登録ボタン
    // 【変換元】Mcm1002u2Screen.UpdateButton_Click → updateMethod()
    // ========================================================
    @PostMapping("/save")
    public String save(@ModelAttribute Mcm1002u2Form form,
                       @RequestParam(name = "screenChanged", required = false) Boolean screenChanged,
                       @RequestParam(name = "tabId", required = false) String tabId,
                       HttpSession session, RedirectAttributes ra) {

        // 【VB準拠】画面2の変更ステータス（IsChangedStatus）。画面側で送信直前に設定する（送信されない場合は変更なし）
        boolean changeStatus = Boolean.TRUE.equals(screenChanged);

        // 【移植】元VB: UpdateButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate()) {
            ra.addFlashAttribute("errors", List.of("権限がないため実行できません。"));
            return redirectToStep2(ra, tabId);
        }

        TabState state = getTabState(session, tabId);
        if (state == null || state.delivery == null) {
            ra.addFlashAttribute("errors", List.of(SCREEN1_EXPIRED));
            return "redirect:/mcm1002u";
        }
        Mcm1002uDeliveryDto delivery = state.delivery;
        Mcm1002u1Form screen1Form = state.screen1Form;

        // 【#471】期間情報複写ありの場合、画面非活性だけに依存せず8H/24Hを表示時の値へ戻す
        service.restoreLockedJikantai(form, screen1Form, delivery);

        /*
         * 【VB準拠】updateMethod：「修正」時の更新対象チェック（If Not changedFlg Or Not Not Me.IsChangedStatus() Then）。
         *   登録ボタン押下時（printFlg = False）は CheckExistUpdated(DataSet) を呼ぶ。
         *   CheckExistUpdated は「IsChangeStatus And DataSet.HasChanges」なら入力チェックだけ行って通常の登録に進み、
         *   それ以外は CPDataNotChangedException → CPComponentUtility.HandleException で FWM_0010E「値が変更されていません。」。
         *   ・画面1の選定に変更が無く（Not changedFlg）、画面2も未編集（IsChangedStatus = False）→ FWM_0010E（何も登録しない）
         *   ・画面2を編集した（IsChangedStatus = True）→ 通常の登録（編集すると DataSet の行が変更状態になるため HasChanges は True）
         *   ・画面1の選定に変更があり、画面2は未編集 → 分岐に入らず通常の登録
         *   チェックは保守契約時間帯チェック（MSG_0024/MSG_0145）・確認（MSG_0007）より前（VB 773行 → 865行 → 884行）。
         */
        if (delivery != null && delivery.getMitsumoriFlg() == Mcm1002uConstants.SYUSEI
                && !delivery.isChangedFlg() && !changeStatus) {
            ra.addFlashAttribute("errors", List.of(FWM_0010E_NOT_CHANGED));
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, false);
            return redirectToStep2(ra, tabId);
        }

        // バリデーション
        List<String> errors = service.validate8H24H(form);
        if (!errors.isEmpty()) {
            ra.addFlashAttribute("errors", errors);
            // 【#373不一致修正】バリデーションエラー時も入力内容を保持する。
            ra.addFlashAttribute("form", form);
            // 【VB準拠】登録しなかったため変更ステータスは押下時のまま
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
            return redirectToStep2(ra, tabId);
        }

        try {
            String loginUser = resolveLoginUserName(session);
            Mcm1002uService.SaveResult saveResult = service.saveAll(form, screen1Form, delivery, loginUser, resolveIraitantosya(session), resolveJigyosyoNk(session), false);
            // 【不具合修正 通番54】トランザクション成功後にのみ採番済み TM_IRAI_ID を Form へ反映する
            saveResult.applyTo(form);
            // 【変換元】Mcm1002u2Screen.vb - afterUpdate()
            //   登録後はmitsumoriFlgを「修正」に変更し、以後は登録済みの契約時間ID
            //   から画面を再表示する（Screen1のフォールバック情報には頼らない）。
            updateDeliveryAfterSave(delivery, saveResult.keiyakujikanId(), form);
            ra.addFlashAttribute("message", "登録を完了しました。");
        } catch (com.daifuku.mcm.exception.ExclusiveControlException e) {
            // 【VB準拠】DBConcurrencyException → FWM_0009E（登録は全てロールバック済み）
            log.warn("MCM1002U 登録 排他エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", e.getErrors());
            ra.addFlashAttribute("form", form);
            // 【VB準拠】ロールバックしたため変更ステータスは押下時のまま（CPButton.OnClick の Catch では初期化しない）
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
        } catch (org.springframework.dao.DataIntegrityViolationException | jakarta.persistence.EntityExistsException e) {
            // 【不具合修正 通番55】【VB準拠】一意制約違反（採番重複）→ FWM_0020E（登録は全てロールバック済み）
            log.warn("MCM1002U 登録 重複エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", List.of(Mcm2006uInputCheck.FWM_0020));
            ra.addFlashAttribute("form", form);
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
        } catch (Exception e) {
            log.error("MCM1002U 登録処理に失敗しました", e);
            ra.addFlashAttribute("errors", List.of("登録に失敗しました: " + e.getMessage()));
            // 【#373不一致修正】登録失敗時（SQLエラー等）も入力内容を保持する。
            ra.addFlashAttribute("form", form);
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
        }

        return redirectToStep2(ra, tabId);
    }

    /** 【VB準拠】CPMessage.xml FWM_0010E（入力エラー）：CPDataNotChangedException の表示文言 */
    private static final String FWM_0010E_NOT_CHANGED = "値が変更されていません。";

    /**
     * 登録後、delivery情報を更新してセッションに保存し直す。
     * 【変換元】Mcm1002u2Screen.vb - afterUpdate()
     *   mitsumoriFlg = Mcm1002uConstant.SYUSEI （見積フラグを「修正」とする）
     */
    private void updateDeliveryAfterSave(Mcm1002uDeliveryDto delivery, Long keiyakujikanId, Mcm1002u2Form form) {
        if (delivery == null || keiyakujikanId == null) {
            return;
        }
        // 【不具合修正】登録した全ての見積行（saveAll で採番済みの取引先見積依頼ID）を保持し、再表示で全行を表示する。
        //   VB版は登録後も DataSet（全行）を表示し続けるが、従来は代表の契約時間IDの見積（1行目）だけを再表示していた
        if (form != null) {
            delivery.setSavedTmIraiIds(form.getMitsumoriRows().stream()
                .map(r -> r.getTmIraiId())
                .filter(id -> id != null && id > 0)
                .distinct()
                .collect(java.util.stream.Collectors.toList()));
        }
        delivery.setTmKeiyakujikanId(keiyakujikanId);
        delivery.setMitsumoriFlg(Mcm1002uConstants.SYUSEI);
        // 【VB版準拠】新規（状態なし）は「作成中」として扱う（Mcm1002u1Screen_Load：IsNull(jotai) なら作成中）。
        //   状態なしのまま「修正」にすると、再表示時に「作成中・依頼以外」と判定され、登録ボタンが非表示になっていた
        if (delivery.getJotai() == null || delivery.getJotai().isBlank()) {
            delivery.setJotai(Mcm1002uConstants.JOTAI_SAKUSEICHU_NK);
        }
        // 元VB: 登録後も登録済みのDataSetを表示し続ける → 再表示はDBの登録内容から行う
        delivery.setSaved(true);
    }

    // ========================================================
    // 依頼書発行ボタン
    // 【変換元】Mcm1002u2Screen.IraisyoHakkoButton_Click
    // ========================================================
    @PostMapping("/iraisho")
    public String iraisho(@ModelAttribute Mcm1002u2Form form,
                          @RequestParam(name = "screenChanged", required = false) Boolean screenChanged,
                          @RequestParam(name = "tabId", required = false) String tabId,
                          HttpSession session, RedirectAttributes ra) {

        /*
         * 【不一致修正】元VB: Mcm1002u2Screen.vb - IraisyoHakkoButton_Click()
         *   IraisyoHakkoButton自体はAuthorityIsThrough=True（常時活性）。
         *   クリック時、UpdateButton.Enabled=True（作成権限あり）かつ状態が
         *   「作成中」/「依頼」の場合のみ登録処理を実行し、参照権限の場合は
         *   登録処理をスキップして帳票出力のみ実行する（continueする）。
         *   以前の実装は canUpdate() が false の場合に処理全体を中断していたが、
         *   これはVBの実際の挙動（参照権限でも依頼書発行=帳票出力は可能）と異なる。
         *   参照権限時は登録をスキップし、帳票出力のみ行うよう修正する。
         *   【VB準拠】参照権限時は登録ボタンが共通基盤の権限制御で Enabled = False になるため、
         *   VB版は Else 分岐（changeJotai → UpdateAll(MCM_TM_KEIYAKUJIKAN)）に入り、「作成中」の状態は「依頼」になる。
         */
        TabState state = getTabState(session, tabId);
        if (state == null || state.delivery == null) {
            ra.addFlashAttribute("errors", List.of(SCREEN1_EXPIRED));
            return "redirect:/mcm1002u";
        }
        Mcm1002uDeliveryDto delivery = state.delivery;
        Mcm1002u1Form screen1Form = state.screen1Form;
        String loginUser = resolveLoginUserName(session);

        // 【#471】期間情報複写ありの場合、画面非活性だけに依存せず8H/24Hを表示時の値へ戻す
        service.restoreLockedJikantai(form, screen1Form, delivery);

        // 【VB版準拠】IraisyoHakkoButton_Click：登録処理（updateMethod）を行うのは、登録ボタンが使えて、
        //   状態が「作成中」「依頼」の場合だけ（登録ボタンが不可視になる「見積」「契約」等の状態では登録しない）。
        //   新規（状態なし）は「作成中」として扱う（VB版 Mcm1002u1Screen_Load：IsNull(jotai) なら作成中）
        //   登録済み（登録・依頼書発行で一度登録した後。VB版 afterUpdate で登録ボタンが非活性）の場合は登録処理を行わず、
        //   状態の変更（作成中→依頼）だけを行う（VB版 If UpdateButton.Enabled ... Else changeJotai → UpdateAll）
        String jotaiNow = delivery != null ? delivery.getJotai() : null;
        boolean updateLocked = delivery != null && delivery.isSaved();
        boolean jotaiSakuseichu = jotaiNow == null || jotaiNow.isBlank()
                || Mcm1002uConstants.JOTAI_SAKUSEICHU_NK.equals(jotaiNow);
        // 【VB準拠】UpdateButton.Enabled 相当。参照権限の場合は共通基盤の権限制御（CPCoreUserControl.AuthorityControllComponent：
        //   AuthorityIsThrough=False のボタンを Enabled = False）で、登録後は afterUpdate で非活性になる
        boolean updateEnabled = canUpdate() && !updateLocked;
        boolean doUpdate = updateEnabled
                && (jotaiSakuseichu || Mcm1002uConstants.JOTAI_IRAI_NK.equals(jotaiNow));
        // 【VB準拠】updateMethod：「修正」時の更新対象チェック（If Not changedFlg Or Not Not Me.IsChangedStatus() Then）。
        //   条件は「画面1の選定に変更が無い（Not changedFlg）」または「画面2を編集した（IsChangedStatus = True）」。
        //   依頼書発行ボタン押下時（printFlg = True）にこの分岐に入ると、入力内容・選定の変更は登録しない。
        //   作成中：確認（MSG_0007）の上、契約時間の状態だけを「依頼」にして（changeJotai → UpdateAll(MCM_TM_KEIYAKUJIKAN)）
        //   afterUpdate → 登録完了（MSG_0008）。依頼：何も登録しない（Return True）。どちらも帳票は画面の値で出力する。
        //   画面2の変更ステータス（screenChanged）は画面側で送信直前に設定する（VB: IsChangedStatus。送信されない場合は変更なし）
        boolean changeStatus = Boolean.TRUE.equals(screenChanged);
        boolean mitsumoriSyusei = delivery != null && delivery.getMitsumoriFlg() == Mcm1002uConstants.SYUSEI;
        boolean noUpdateTarget = doUpdate && mitsumoriSyusei && (!delivery.isChangedFlg() || changeStatus);
        boolean jotaiOnly = noUpdateTarget && jotaiSakuseichu;
        boolean normalUpdate = doUpdate && !noUpdateTarget;
        // 【VB準拠】帳票は画面の見積行（DataSet）の値で出力する（IraisyoHakkoButton_Click 1450行～）。
        //   見積情報グリッドの入力欄が送信されるのは編集可の状態（「修正」以外、または状態「作成中」「依頼」）だけ。
        //   それ以外（「見積」「契約」等。画面側で入力欄を disabled にする）は画面の値が送信されないため DB の値を使う
        //   （VB版も読取専用のため DataSet の値は DB の値と同じ）。判定は登録で状態が変わる前の値で行う
        //   （画面側の判定 step2.html「mitsumoriFlg === 3 で jotai が '作成中'・'依頼' 以外なら disabled」と同じ条件）
        boolean screenEditable = !mitsumoriSyusei
                || Mcm1002uConstants.JOTAI_SAKUSEICHU_NK.equals(jotaiNow)
                || Mcm1002uConstants.JOTAI_IRAI_NK.equals(jotaiNow);
        // 【VB準拠】更新件数（CPButton.OnClick：1件以上なら変更ステータスを初期化する）
        int updateCount = 0;

        // バリデーション
        // 【不具合修正】VB版の保守契約時間帯チェック（MSG_0024／MSG_0145）は updateMethod() の中にあり、
        //   登録処理を行わない場合（状態「見積」「契約」等・参照権限・登録済み）はチェックせずに帳票を出力する。
        //   従来は常にチェックしていたため、見積情報グリッドが編集不可（8H/24Hが送信されない）の状態「見積」「契約」で
        //   依頼書発行がエラーになる・出力されないことがあった。登録処理を行う場合だけチェックする。
        if (normalUpdate) {
            List<String> errors = service.validate8H24H(form);
            if (!errors.isEmpty()) {
                ra.addFlashAttribute("errors", errors);
                // 【#373不一致修正】バリデーションエラー時も入力内容を保持する。
                ra.addFlashAttribute("form", form);
                // 【VB準拠】登録しなかったため変更ステータスは押下時のまま
                ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
                return redirectToStep2(ra, tabId);
            }
        }
        try {
            // 【VB準拠】IraisyoHakkoButton_Click の Else 分岐（登録ボタンが非活性）：登録せず changeJotai → UpdateAll(MCM_TM_KEIYAKUJIKAN)。
            //   参照権限の場合も登録ボタンは非活性（共通基盤の権限制御で Enabled = False）のためこの分岐に入り、
            //   状態が「作成中」の契約時間は「依頼」になる（従来は作成権限ありの登録済みの場合だけ行っていた）
            if (!updateEnabled && delivery != null) {
                List<Long> lockedIraiIds = form.getMitsumoriRows().stream()
                    .map(row -> row.getTmIraiId())
                    .filter(id -> id != null && id > 0)
                    .distinct()
                    .collect(java.util.stream.Collectors.toList());
                // 【VB準拠】画面2表示時の LASTUPDATE_DT で排他チェックする（VB: UpdateAll(MCM_TM_KEIYAKUJIKAN)）
                updateCount += service.changeJotaiToIrai(lockedIraiIds, loginUser, delivery.getLockVersions());
                if (Mcm1002uConstants.JOTAI_SAKUSEICHU_NK.equals(jotaiNow)) {
                    delivery.setJotai(Mcm1002uConstants.JOTAI_IRAI_NK);
                }
            }
            if (jotaiOnly) {
                // 【VB準拠】updateMethod の更新対象なし・作成中の分岐：
                //   changeJotai() → UpdateAll(MCM_TM_KEIYAKUJIKAN) → afterUpdate() → MSG_0008
                //   見積・機器構成等は登録せず、契約時間の状態だけを「作成中」から「依頼」にする（LASTUPDATE_DT / LASTUPDATE_BY も更新）
                List<Long> iraiIds = form.getMitsumoriRows().stream()
                    .map(row -> row.getTmIraiId())
                    .filter(id -> id != null && id > 0)
                    .distinct()
                    .collect(java.util.stream.Collectors.toList());
                updateCount += service.changeJotaiToIrai(iraiIds, loginUser, delivery.getLockVersions());
                // afterUpdate：見積フラグを「修正」、登録ボタンを非活性（登録済み）にする
                updateDeliveryAfterSave(delivery, delivery.getTmKeiyakujikanId(), form);
                delivery.setJotai(Mcm1002uConstants.JOTAI_IRAI_NK);
                ra.addFlashAttribute("message", "登録を完了しました。");
            }
            // 【VB準拠】更新対象なし・依頼の分岐（「作成中」以外の場合は登録処理を抜ける）：登録せずに帳票を出力する
            if (normalUpdate) {
                // 作成権限あり：登録 + 状態変更
                Mcm1002uService.SaveResult saveResult = service.saveAll(form, screen1Form, delivery, loginUser, resolveIraitantosya(session), resolveJigyosyoNk(session), true);
                // 【不具合修正 通番54】トランザクション成功後にのみ採番済み TM_IRAI_ID を Form へ反映する
                saveResult.applyTo(form);
                // 通常の登録は見積等を更新する（更新件数1件以上）
                updateCount++;
                updateDeliveryAfterSave(delivery, saveResult.keiyakujikanId(), form);
                // 依頼書発行で状態が「作成中」から「依頼」になる（VB版 changeJotai／afterUpdate）。
                //   再表示時の編集可否・登録ボタンの表示の判定に使うため、セッションの状態も合わせる
                if (delivery != null && (jotaiNow == null || jotaiNow.isBlank() || Mcm1002uConstants.JOTAI_SAKUSEICHU_NK.equals(jotaiNow))) {
                    delivery.setJotai(Mcm1002uConstants.JOTAI_IRAI_NK);
                }
                // 【VB版準拠】updateMethod の完了メッセージ MSG_0008（従来は独自の「依頼書を発行しました」）
                ra.addFlashAttribute("message", "登録を完了しました。");
            }
            // 参照権限のみの場合：登録処理は行わない（上の Else 分岐で「作成中」の契約時間だけ「依頼」にする）。

            /*
             * 【#373不一致修正】元VB: IraisyoHakkoButton_Click() 帳票出力処理
             *   登録処理（updateMethod()）が正常に完了した場合のみ、見積データごとに
             *   Mcm1001pData_Header/Mcm1001pData_Viewを組み立ててexcelOutput()を呼ぶ。
             *   Web版では従来Excel出力がTODOのまま未実装だったため、
             *   Mcm1001pExcelService（既存のMCM1001P帳票サービス）を用いて実装する。
             *   取引先(TM_IRAI_ID)ごとに1件のExcel帳票を生成するため、複数取引先が
             *   対象の場合は複数のDeliveryDtoをセッションに積み、1件ずつダウンロード
             *   させる（PRGパターン：MCM1001PのMcm1001pController#downloadを再利用）。
             */
            List<Long> tmIraiIds = form.getMitsumoriRows().stream()
                .map(row -> row.getTmIraiId())
                .filter(id -> id != null && id > 0)
                .distinct()
                .collect(java.util.stream.Collectors.toList());
            // 【VB準拠】ヘッダーの回答期日・保守方法・点検有無・点検可能曜日・夜間対応有無は画面の見積行（DataSet）の値、
            //   納入先名は画面ヘッダー（NONYUSAKI_NKTextBox = 連携値の納入先名）の値を使う。登録しなかった場合も
            //   画面で変更した値で出力する（DB には保存しない）。契約時間帯・一覧（機器構成・明細）は DB から取る
            List<com.daifuku.mcm.dto.Mcm1001pDeliveryDto> deliveries = service.buildIraisyoDeliveryList(
                tmIraiIds,
                screenEditable ? form.getMitsumoriRows() : null,
                delivery != null ? delivery.getNonyusakiNk() : null);

            if (deliveries.size() == 1) {
                // 【VB版準拠】帳票出力（excelOutput）ではメッセージを出さない（従来は独自の「依頼書を発行しました」を表示していた）
                session.setAttribute("mcm1001pDelivery", deliveries.get(0));
                ra.addFlashAttribute("excelDownloadUrl", "/mcm1001p/download");
            } else if (deliveries.size() > 1) {
                // 【不具合修正 通番113】複数取引先が対象の場合は全取引先分のExcelをZIPにまとめて一括ダウンロードする
                String zipToken = Mcm1001pController.storeZipDeliveries(session, deliveries);
                ra.addFlashAttribute("excelDownloadUrl", "/mcm1001p/download-zip?token=" + zipToken);
                log.info("MCM1002U 依頼書発行: 複数取引先（{}件）の見積依頼書をZIP出力します", deliveries.size());
            } else {
                // 帳票対象データが1件も無い場合（対象データ不整合）。VB版は対象が無ければ何も出力せずメッセージも出さないため、
                // 画面には出さずログだけ残す（登録した場合の完了メッセージは上で設定済み）
                log.info("MCM1002U 依頼書発行: 出力対象の明細がありませんでした");
            }

            /*
             * 【VB準拠】画面2を編集したまま登録しなかった場合（更新対象チェックの分岐・登録ボタン非活性の分岐）、
             *   VB版は DataSet（画面）の値を変えたまま表示し続ける（DB から読み直さない）。
             *   Web版も送信された入力内容で画面を表示し直す（Flash の "form"。DB には保存していない）。
             *   変更ステータスは、更新件数が1件以上（状態を「依頼」にした）なら初期化（False）、
             *   1件も更新しなかった（状態が「依頼」で何も登録しない等）なら True のまま（CPButton.OnClick）。
             *   通常の登録をした場合・画面2を編集していない場合は従来どおり DB から表示し直す（変更ステータスは False）。
             */
            if (!normalUpdate && changeStatus) {
                ra.addFlashAttribute("form", form);
                ra.addFlashAttribute(FLASH_CHANGE_STATUS, updateCount == 0);
            }
        } catch (com.daifuku.mcm.exception.ExclusiveControlException e) {
            // 【VB準拠】DBConcurrencyException → FWM_0009E（登録・状態変更は全てロールバック済み。帳票は出力しない）
            log.warn("MCM1002U 依頼書発行 排他エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", e.getErrors());
            ra.addFlashAttribute("form", form);
            // 【VB準拠】ロールバックしたため変更ステータスは押下時のまま
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
        } catch (org.springframework.dao.DataIntegrityViolationException | jakarta.persistence.EntityExistsException e) {
            // 【不具合修正 通番55】【VB準拠】一意制約違反（採番重複）→ FWM_0020E（登録・状態変更は全てロールバック済み。帳票は出力しない）
            log.warn("MCM1002U 依頼書発行 重複エラー: {}", e.getMessage());
            ra.addFlashAttribute("errors", List.of(Mcm2006uInputCheck.FWM_0020));
            ra.addFlashAttribute("form", form);
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
        } catch (Exception e) {
            log.error("MCM1002U 依頼書発行に失敗しました", e);
            ra.addFlashAttribute("errors", List.of("依頼書発行に失敗しました: " + e.getMessage()));
            // 【#373不一致修正】登録失敗時（SQLエラー等）は入力内容を保持し、
            //   完了メッセージ・Excel出力を行わない。
            ra.addFlashAttribute("form", form);
            ra.addFlashAttribute(FLASH_CHANGE_STATUS, changeStatus);
        }

        return redirectToStep2(ra, tabId);
    }

    /**
     * 登録者・更新者（CREATED_BY / LASTUPDATE_BY）に登録する値を返す。
     * 【変換元】TODO: ログインユーザー名を取得 のプレースホルダを解消。
     * 【不具合修正 通番3】従来はメソッド名に反してログインID（未ログイン時 "system"）を返していた。
     *   VB版（GetUpdateUser）と同じ担当者名を返すよう、共通処理に統一する（未ログイン時は "SYSTEM"）。
     */
    private String resolveLoginUserName(HttpSession session) {
        return getLoginUserNameForUpdate();
    }

    /**
     * 依頼事業所（ログインユーザーの事業所名）を返す。
     * 【変換元】Mcm1002u2Screen.vb - CPSettingInfo.GetUserInfo.JigyosyoName
     */
    private String resolveJigyosyoNk(HttpSession session) {
        var userInfo = getLoginUserInfo(session);
        return userInfo != null ? userInfo.getJigyosyoName() : null;
    }

    /**
     * 依頼担当者として登録するログインユーザーの担当者名を取得する。
     * 【変換元】Mcm1002u2Screen.vb - mitsumoriRow.IRAITANTOSYA = CPSettingInfo.GetUserInfo.UserName
     *   セッションの UserInfo の担当者名を返す。取得できない場合は resolveLoginUserName()
     *   （getLoginUserNameForUpdate()：担当者名 → ログインID → "SYSTEM"）を返す。
     */
    private String resolveIraitantosya(HttpSession session) {
        var userInfo = getLoginUserInfo(session);
        if (userInfo != null && userInfo.getUserName() != null && !userInfo.getUserName().isBlank()) {
            return userInfo.getUserName();
        }
        return resolveLoginUserName(session);
    }

    // ========================================================
    // 前へボタン
    // 【変換元】Mcm1002u2Screen.MaeButton_Click
    // ========================================================
    @GetMapping("/back")
    public String back(@RequestParam(name = "tabId", required = false) String tabId,
                       HttpSession session, RedirectAttributes ra) {
        TabState state = getTabState(session, tabId);
        if (state == null || state.delivery == null || state.screen1Form == null) {
            return "redirect:/mcm1002u";
        }
        Mcm1002uDeliveryDto delivery = state.delivery;
        Mcm1002u1Form screen1Form = state.screen1Form;

        String nav = java.util.UUID.randomUUID().toString();
        ra.addAttribute("nav", nav);
        ra.addFlashAttribute("mcm1002u.nav", nav);
        ra.addFlashAttribute("mcm1002u.navDelivery", delivery);
        ra.addFlashAttribute(FLASH_TAB_ID, tabId);
        // 登録後に「前へ」で戻った場合、セッションのScreen1は登録前の内容（既存IDを持たない）のため、
        // 登録済みの見積を修正モードで検索し直して表示する（再度「次へ」で二重登録・全件作り直しにならないように）。
        if (!delivery.isSaved()) {
            ra.addFlashAttribute("mcm1002u.navScreen1Form", screen1Form);
        }

        return "redirect:/mcm1002u";
    }

    // ========================================================
    // 見積作成検索画面へ
    // 【変換元】TorihikisakiMitsumoriSakuseiKensakuGamenButton_Click
    //   元コード: '' 取引先見積作成検索画面へ遷移する
    //             ForwardScreen(McmScreenIdConstant.MCM1001U)
    // ========================================================
    @GetMapping("/search")
    public String toSearch() {
        return "redirect:/mcm1001u";
    }

    /**
     * 見積作成検索画面へ（画面1の入力内容を預かって遷移する）。
     * 【変換元】CPBaseForm.vb AddScreenIdHistory()：遷移先が履歴にあればそれ以降の履歴を削除、無ければ現在画面を履歴に追加。
     *   ・MCM1001U から来た画面1：MCM1001U が履歴にあるため本画面は履歴から外れ、MCM1001U の戻る先は変わらない。
     *   ・MCM1003U/MCM1008U から来た画面1：本画面が履歴に追加され、MCM1001U の「戻る」で本画面に戻る
     *     （VB の戻るは DisplayScreen(…, isRedraw=True) のため入力内容を保ったまま再表示する）。
     */
    @PostMapping("/search")
    public String toSearch(@ModelAttribute Mcm1002u1Form posted,
                           @RequestParam(name = "screen1Token", required = false) String screen1Token,
                           @RequestParam(name = "tabId", required = false) String tabId,
                           HttpSession session) {
        TabState state = getTabState(session, tabId);
        Mcm1002uDeliveryDto delivery = state != null ? state.delivery : null;
        // 【性能改善 B-19】一覧の内容は表示時にセッションへ保持したものを使い、送信されたチェック状態だけを反映する。
        //   保持した内容が無い（別の画面1が開かれた等）場合は、入力内容を預けずに遷移する。
        Mcm1002u1Form form = applyScreen1Checks(posted, screen1Token, state);
        if (form != null && !"/mcm1001u".equals(form.getReturnUrl()) && delivery != null) {
            session.setAttribute(MCM1001U_RESUME_FORM, form);
            session.setAttribute(MCM1001U_RESUME_DELIVERY, delivery);
            session.setAttribute(Mcm1001uController.RETURN_URL, "/mcm1002u/resume");
        }
        return "redirect:/mcm1001u";
    }

    /** MCM1001U の「戻る」で、見積作成検索画面へ遷移する前の画面1を再表示する。 */
    @GetMapping("/resume")
    public String resume(HttpSession session, RedirectAttributes ra) {
        Object delivery = session.getAttribute(MCM1001U_RESUME_DELIVERY);
        Object form = session.getAttribute(MCM1001U_RESUME_FORM);
        clearMcm1001uResume(session);
        if (!(delivery instanceof Mcm1002uDeliveryDto) || !(form instanceof Mcm1002u1Form)) {
            return "redirect:/mcm1003u";
        }
        String nav = java.util.UUID.randomUUID().toString();
        ra.addAttribute("nav", nav);
        ra.addFlashAttribute("mcm1002u.nav", nav);
        ra.addFlashAttribute("mcm1002u.navDelivery", delivery);
        ra.addFlashAttribute("mcm1002u.navScreen1Form", form);
        return "redirect:/mcm1002u";
    }

    // ========================================================
    // 【不具合修正 通番51】タブ単位の状態分離（2タブ同時作業での混在防止）
    //   各タブに一意の tabId（UUID）を発行し、delivery・画面1 Form・画面1ベース一覧を
    //   セッション内の Map<tabId, TabState> で独立管理する。
    // ========================================================
    private static final String SESSION_TAB_STATES = "mcm1002u.tabStates";
    private static final String FLASH_TAB_ID = "mcm1002u.tabId";
    private static final int MAX_TAB_STATES = 30;

    private static final class TabState implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        Mcm1002uDeliveryDto delivery;
        Mcm1002u1Form screen1Form;
        Mcm1002u1Form screen1Base;
        String screen1Token;
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, TabState> tabStateMap(HttpSession session, boolean create) {
        Object existing = session.getAttribute(SESSION_TAB_STATES);
        if (existing instanceof java.util.Map<?, ?> m) {
            return (java.util.Map<String, TabState>) m;
        }
        if (!create) {
            return null;
        }
        java.util.Map<String, TabState> map = new java.util.LinkedHashMap<>();
        session.setAttribute(SESSION_TAB_STATES, map);
        return map;
    }

    private static String putTabState(HttpSession session, String tabId,
                                      Mcm1002uDeliveryDto delivery, Mcm1002u1Form screen1Form) {
        synchronized (session) {
            java.util.Map<String, TabState> map = tabStateMap(session, true);
            String key = (tabId != null && !tabId.isBlank()) ? tabId : java.util.UUID.randomUUID().toString();
            TabState state = map.get(key);
            if (state == null) {
                while (map.size() >= MAX_TAB_STATES) {
                    String oldest = map.keySet().iterator().next();
                    map.remove(oldest);
                }
                state = new TabState();
                map.put(key, state);
            }
            state.delivery = delivery;
            state.screen1Form = screen1Form;
            return key;
        }
    }

    private static TabState getTabState(HttpSession session, String tabId) {
        if (tabId == null || tabId.isBlank()) {
            return null;
        }
        synchronized (session) {
            java.util.Map<String, TabState> map = tabStateMap(session, false);
            return map != null ? map.get(tabId) : null;
        }
    }

    // ========================================================
    // 【性能改善 B-19】画面1の一覧内容のサーバー保持
    //   画面1の表示時に、表示した内容（ヘッダー・3グリッドの全行）をタブ状態に保持し、
    //   画面の hidden には持たせない。「次へ」「見積作成検索画面へ」では、送信されたチェック状態
    //   （各行の checked）だけを、保持した内容へ反映して使う。
    // ========================================================
    /** 保持した画面1の内容と送信元の画面が一致しない場合のメッセージ。
     *  新しい文言は追加せず、プラント未選択時（next の先頭）と同じ既存の文言を使う。 */
    private static final String SCREEN1_EXPIRED =
            "プラントが選択されていません。見積作成検索画面から選択してください。";

    private static void rememberScreen1(Mcm1002u1Form form, String tabId, Model model, HttpSession session) {
        String token = java.util.UUID.randomUUID().toString();
        TabState state = getTabState(session, tabId);
        if (state != null) {
            state.screen1Base = form;
            state.screen1Token = token;
        }
        model.addAttribute("screen1Token", token);
    }

    /**
     * 保持した画面1の内容に、送信されたチェック状態を反映して返す。
     * 保持した内容が無い・識別子が一致しない・プラントが一致しない・行数が一致しない場合は null。
     */
    private static Mcm1002u1Form applyScreen1Checks(Mcm1002u1Form posted, String token, TabState state) {
        if (state == null || state.screen1Base == null || token == null || !token.equals(state.screen1Token)) {
            return null;
        }
        Mcm1002u1Form form = state.screen1Base;
        if (form.getPlantId() == null || posted.getPlantId() == null
                || form.getPlantId().compareTo(posted.getPlantId()) != 0) return null;
        // 編集不可（契約有無チェック列が ReadOnly）の画面は、表示時のチェック状態のまま使う
        if (form.isReadOnly()) return form;
        if (!copyChecks(form.getKikikoseiRows(), posted.getKikikoseiRows(), Mcm1002u1Form.KikikoseiRow::isChecked,
                Mcm1002u1Form.KikikoseiRow::setChecked)) return null;
        if (!copyChecks(form.getKikimeisaiRows(), posted.getKikimeisaiRows(), Mcm1002u1Form.KikimeisaiRow::isChecked,
                Mcm1002u1Form.KikimeisaiRow::setChecked)) return null;
        if (!copyChecks(form.getKotaimeisaiRows(), posted.getKotaimeisaiRows(), Mcm1002u1Form.KotaimeisaiRow::isChecked,
                Mcm1002u1Form.KotaimeisaiRow::setChecked)) return null;
        return form;
    }

    /** 送信された各行の checked を、保持した行へ写す。送信は表示した行数と同じ件数（チェックなしの行も未選択の印で届く）。 */
    private static <T> boolean copyChecks(List<T> base, List<T> posted,
            java.util.function.Predicate<T> getter, java.util.function.BiConsumer<T, Boolean> setter) {
        if (posted.size() > base.size()) return false;
        for (int i = 0; i < base.size(); i++) {
            T p = i < posted.size() ? posted.get(i) : null;
            setter.accept(base.get(i), p != null && getter.test(p));
        }
        return true;
    }

    private static final String MCM1001U_RESUME_FORM = Mcm1001uController.RESUME_SCREEN1_FORM;
    private static final String MCM1001U_RESUME_DELIVERY = Mcm1001uController.RESUME_DELIVERY;

    private static void clearMcm1001uResume(HttpSession session) {
        session.removeAttribute(MCM1001U_RESUME_FORM);
        session.removeAttribute(MCM1001U_RESUME_DELIVERY);
        session.removeAttribute(Mcm1001uController.RETURN_URL);
    }

    private static BigDecimal toBigDecimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        return new BigDecimal(v.toString());
    }

    private static String toStr(Object v) {
        return v == null ? null : v.toString();
    }

    @Override
    protected String getScreenTitle() {
        return "需要家見積作成";
    }

    @Override
    protected String getFunctionId() {
        return "MCM1002U";
    }
}
