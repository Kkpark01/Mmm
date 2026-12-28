/**
 * 【変換元】Mcm0021uScreen.vb（724行）/ Mcm0021uScreen.Designer.vb（1,945行）
 *   MCM0021U プラント付替え コントローラ
 *   元コード: Mcm0021uScreen_Load / SearchButton_Click /
 *             TsukekaemotoButton_Click / TsukekaesakiButton_Click / ReplaceButton_Click
 *
 *   各ボタンイベントをHTTPエンドポイントにマッピング。
 *   付替え元/先のプラントIDはHttpSessionで保持（【通番985】画面を開くたびのキー（wk）ごと）。
 *   PRGパターン（Post-Redirect-Get）を採用。
 */
package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.constants.Mcm0021uConstants;
import com.daifuku.mcm.dto.Mcm0021uKikikoseiDto;
import com.daifuku.mcm.dto.Mcm0021uKikimeisaiSearchDto;
import com.daifuku.mcm.dto.Mcm0021uMotoRowDto;
import com.daifuku.mcm.dto.Mcm0021uNonyusakiDto;
import com.daifuku.mcm.dto.Mcm0021uSakiRowDto;
import com.daifuku.mcm.form.Mcm0021uForm;
import com.daifuku.mcm.form.Mcm0021uForm.MotoRowForm;
import com.daifuku.mcm.service.Mcm0021uService;

/**
 * MCM0021U（プラント付替え）画面のコントローラ
 * <p>画面URL: /mcm0021u</p>
 * <p>エンドポイント一覧（画面からの送信はすべて、このタブの作業中データのキー wk を送る）:</p>
 * <ul>
 *   <li>GET  /mcm0021u           - 画面初期表示（wk が無い・見つからない時は新しい作業中データで開く）</li>
 *   <li>POST /mcm0021u/search    - 検索</li>
 *   <li>POST /mcm0021u/setMoto   - 付替え元に設定</li>
 *   <li>POST /mcm0021u/setSaki   - 付替え先に設定</li>
 *   <li>POST /mcm0021u/replace   - 付替え実行</li>
 *   <li>POST /mcm0021u/checkKeiyaku - 契約チェックAPI（Ajax。付替えの確認の前に呼ぶ）</li>
 * </ul>
 */
@Controller
@RequestMapping("/mcm0021u")
public class Mcm0021uController extends BaseController {

    private final Mcm0021uService service;

    /** 明細行バインディング上限（100,000拡張による過大配列 DoS を抑制） */
    private static final int MAX_MOTO_ROWS = 1000;

    @Override
    protected int getAutoGrowCollectionLimit() {
        return MAX_MOTO_ROWS;
    }

    /** 【R-SEC-02】フォームバインド許可項目を検索条件と移動対象最小項目に限定する */
    @InitBinder("mcm0021uForm")
    public void initFormBinder(WebDataBinder binder) {
        binder.setAllowedFields(
                "nonyusakiCd", "nonyusakiNk", "supportId", "plantNk",
                "motoRows[*].idoCheck", "motoRows[*].kikikoseiId",
                "motoRows[*].brandkoseiId", "motoRows[*].ikosaki");
    }

    /*
     * 【不具合修正 通番985・VB版準拠】作業中データ（Works）
     *   VB版はウィンドウ（フォーム）ごとに付替え元・付替え先・検索の結果を持つ。従来の Web 版はセッションに1つだけ持っていたため、
     *   同じ人が2つのタブで開くと付替え元・付替え先・検索の結果を共有し、片方のタブの設定がもう片方のタブの付替えに使われていた。
     *   MCM0013U と同じく、画面を開くたびにキー（wk）を発行し、作業中データをキーごとに持つ。
     *   入れ物は、BaseController.clearMcmSession が消す属性名（mcm0021u_search）に入れる
     *   （メニューを出した時に全タブ分を消す従来の動き（#264）を、共通部品を変えずに保つ）。
     */
    private static final String SESSION_WORKS = "mcm0021u_search";
    /** 1つのセッションで持つ作業中データ（タブ）の数の上限。超えたら古いものから捨てる（MCM0013U と同じ） */
    private static final int MAX_WORKS = 10;

    /** この画面で最後に完了した検索結果。検索条件と選択位置を元/先設定後も保持する。 */
    private static class SearchState {
        final String token = UUID.randomUUID().toString();
        final Mcm0021uForm criteria;
        final List<Mcm0021uNonyusakiDto> plants;
        BigDecimal selectedPlant, selectedComposition, selectedBrand;
        // 【性能改善 A-26】機器構成・機器明細は保持しない（プラント選択時に /kiki でそのプラントの分だけ取得する）
        SearchState(Mcm0021uForm form, List<Mcm0021uNonyusakiDto> plants) {
            criteria = new Mcm0021uForm();
            criteria.setNonyusakiCd(form.getNonyusakiCd()); criteria.setNonyusakiNk(form.getNonyusakiNk());
            criteria.setSupportId(form.getSupportId()); criteria.setPlantNk(form.getPlantNk());
            this.plants = List.copyOf(plants);
            // 選択は利用者が元/先を設定した時に保存する。新しい検索の画面は先頭のプラントを選んで開く（【VB不整合 D1】画面側。#257 を戻した）。
        }
        /** @param compositions 選択したプラント（plant）の機器構成＋ブランド */
        void select(BigDecimal plant, BigDecimal composition, BigDecimal brand, List<Mcm0021uKikikoseiDto> compositions) {
            selectedPlant = plant;
            var candidates = compositions.stream().filter(k -> sameId(k.getPlantId(), plant)).toList();
            var row = candidates.stream().filter(k -> sameId(k.getKikikoseiId(), composition)
                    && (sameId(k.getBrandkoseiId(), brand) || (k.getBrandkoseiId() == null && brand == null)))
                    .findFirst().orElse(candidates.isEmpty() ? null : candidates.get(0));
            selectedComposition = row == null ? null : row.getKikikoseiId();
            selectedBrand = row == null ? null : row.getBrandkoseiId();
        }
    }

    /** 【通番985】1つのタブ（画面を開くたびのキー）の作業中データ。従来セッションに直接持っていた値をまとめたもの */
    private static final class Work {
        final String key;
        /** 【変換元】MCM_MA_NONYUSAKI 等（検索の結果） */
        SearchState search;
        /** 【変換元】Private plantIdMoto As Integer */
        BigDecimal plantIdMoto;
        /** 【変換元】Private plantIdSaki As Integer */
        BigDecimal plantIdSaki;
        /** 【変換元】MCM_MA_KIKIKOSEI_MOTODataTable */
        List<Mcm0021uMotoRowDto> motoRows;
        Mcm0021uService.SourceState sourceState;
        /** 【変換元】MCM_MA_KIKIKOSEI_SAKIDataTable */
        List<Mcm0021uSakiRowDto> sakiRows;
        /** 【変換元】MCM_MA_BRAND_KOSEI_FOR_COMBODataTable */
        List<Object[]> brandCombo;
        /** 付替え先の納入先表示情報 */
        Map<String, String> sakiNonyusaki;
        boolean completed;
        String clearToken;
        /*
         * 【通番984】付替え元・付替え先の一覧を読み直した印（読み直すたびに変える）。画面は出し直しの前の
         *   チェック・付替え先ブランド・選択・スクロールを、この値が同じ（＝VB版で一覧を読み直していない）時だけ戻す。
         */
        String motoLoadId = UUID.randomUUID().toString();
        String sakiLoadId = UUID.randomUUID().toString();

        Work(String key) { this.key = key; }

        /** 付替え元・付替え先の設定を消す（VB版 MSG_0098 で OK の時の Clear） */
        void clearTransfer() {
            plantIdMoto = null; plantIdSaki = null; motoRows = null; sourceState = null;
            sakiRows = null; brandCombo = null; sakiNonyusaki = null; completed = false; clearToken = null;
            motoLoadId = UUID.randomUUID().toString(); sakiLoadId = UUID.randomUUID().toString();
        }
    }

    /** 【通番985】作業中データの入れ物（キー → 作業中データ。古い順） */
    private static final class Works {
        final LinkedHashMap<String, Work> map = new LinkedHashMap<>();
    }

    /**
     * 【移植】元VB: CPCoreUserControl.GetAuthorityDivision()
     *   「納入機器関連」（KENGENBUNRUI_ID=1）の実効権限区分を、本画面の機能ID
     *   （MCM0021U）指定で取得する。検索ボタン・付替え元/先設定ボタン・付替え
     *   ボタンは元VBでいずれも AuthorityIsThrough=False（自動権限制御対象）。
     */
    private String getAuthorityDivision(HttpSession session) {
        return service.findAuthorityDivision(getLoginUserId(), Mcm0021uConstants.SCREEN_ID);
    }

    private boolean canUpdate(HttpSession session) {
        return AppConstants.AUTHORITY_DIVISION_UPDATE.equals(getAuthorityDivision(session));
    }

    private static boolean sameId(BigDecimal a, BigDecimal b) { return a != null && b != null && a.compareTo(b) == 0; }
    private static BigDecimal parseId(String value) {
        try { return value == null || value.isBlank() ? null : new BigDecimal(value.trim()); }
        catch (NumberFormatException ex) { return null; }
    }

    // =================================================================
    // 【通番985】作業中データの取り出し
    // =================================================================
    private static boolean validKey(String key) { return key != null && key.matches("[0-9A-Za-z-]{1,64}"); }

    private static Works works(HttpSession session) {
        synchronized (session) {
            Object v = session.getAttribute(SESSION_WORKS);
            if (v instanceof Works w) return w;
            // 無い（初回・メニューを出して消えた）か、従来の形式（検索の結果だけ）の時は作り直す
            Works w = new Works();
            session.setAttribute(SESSION_WORKS, w);
            return w;
        }
    }

    /** キーの作業中データ（無ければ null） */
    private static Work findWork(HttpSession session, String key) {
        if (!validKey(key)) return null;
        Works w = works(session);
        synchronized (w) { return w.map.get(key); }
    }

    /**
     * キーの作業中データを返す。無い時（メニューを出して消えた・上限を超えて捨てた）は同じキーで空の作業中データを作る
     * （従来の「セッションに何も設定していない」時と同じ動き。付替え元が未設定等の既存のメッセージになる）。
     * キーが無い・形式が違う時は新しいキーを発行する。
     */
    private static Work openWork(HttpSession session, String key) {
        Works w = works(session);
        synchronized (w) {
            String k = validKey(key) ? key : UUID.randomUUID().toString();
            Work work = w.map.remove(k);
            if (work == null) work = new Work(k);
            w.map.put(k, work);
            while (w.map.size() > MAX_WORKS) w.map.remove(w.map.keySet().iterator().next());
            session.setAttribute(SESSION_WORKS, w);
            return work;
        }
    }

    /** このタブの画面へ戻る（PRG） */
    private static String back(Work w) { return "redirect:/mcm0021u?wk=" + w.key; }

    private static Mcm0021uNonyusakiDto searchedPlant(Work w, String token, BigDecimal id) {
        var state = w.search;
        if (state == null || !state.token.equals(token) || id == null || id.signum() <= 0) return null;
        return state.plants.stream().filter(p -> sameId(p.getPlantId(), id)).findFirst().orElse(null);
    }

    /*
     * 【VB版準拠 VB不整合 D1】VB版は検索の後、プラントの一覧の先頭行が CurrentRow になり、行を押さずに「付替え元に設定」
     *   「付替え先に設定」を押しても CurrentRow（先頭のプラント）で設定する（Mcm0021uScreen.vb:141・183。.NET の既定）。
     *   画面は先頭行を選んだ状態で開き、そのプラントIDを送る。プラントIDが送られなかった時（画面の処理が動かなかった時）は、
     *   検索の結果の先頭（SQL の並び）のプラントにする。#257・#259 の「付替え元（先）が１件もチェックされていません。」は出さない。
     */
    private static BigDecimal firstPlantIfBlank(Work w, String token, String rawPlantId) {
        if (rawPlantId != null && !rawPlantId.isBlank()) return parseId(rawPlantId);
        var state = w.search;
        if (state == null || !state.token.equals(token) || state.plants.isEmpty()) return null;
        return state.plants.get(0).getPlantId();
    }

    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    public Mcm0021uController(Mcm0021uService service, com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    // =================================================================
    // 画面表示（GET）
    // 【変換元】Mcm0021uScreen_Load()
    //   元コード: Dim delivery As Mcm0021uDelivery = MyBase.GetDeliveryData()
    //             If IsNotNull(delivery) Then plantId = delivery.PLANT_ID
    //             MCM_MA_KIKIKOSEI_MOTOTableAdapter.Fill(... plantId)
    // =================================================================
    /**
     * 画面初期表示
     * @param plantId 連携値プラントID（MCM0020U等からの遷移時）
     * @param wk このタブの作業中データのキー（自画面への再表示の時）
     */
    @GetMapping
    public String index(@RequestParam(required = false) BigDecimal plantId,
                        @RequestParam(name = "wk", required = false) String wk,
                        Model model, HttpSession session) {

        Mcm0021uForm form = new Mcm0021uForm();
        Work w;
        boolean fresh;
        /*
         * 【変換元】連携値プラントIDを取得した場合、付替え元を検索する
         *   元コード: If IsNotNull(delivery) Then
         *               plantId = delivery.PLANT_ID
         *               MCM_MA_KIKIKOSEI_MOTOTableAdapter.Fill(... plantId)
         */
        if (plantId != null) {
            // #298: 外部リンクからの新規起動では、前回の付替え先・候補を引き継がない（【通番985】新しいキーで開く）。
            w = openWork(session, null);
            fresh = true;
            var sourceState = service.loadSource(plantId);
            w.plantIdMoto = plantId;
            w.motoRows = sourceState.rows();
            w.sourceState = sourceState;
            w.motoLoadId = UUID.randomUUID().toString();
            form.setPlantIdMoto(plantId);
        } else {
            // 【通番985】キーが無い・見つからない GET は画面を開いた時（新しい作業中データ）。見つかれば自画面への再表示
            fresh = findWork(session, wk) == null;
            w = openWork(session, fresh ? null : wk);
            // 【VB不整合 D6】MSG_0001 の後は、入れた検索条件を出す（検索の結果が無いため addSessionDataToModel では入らない）
            if (!fresh && model.getAttribute(FLASH_CRITERIA) instanceof Mcm0021uForm c) {
                form.setNonyusakiCd(c.getNonyusakiCd()); form.setNonyusakiNk(c.getNonyusakiNk());
                form.setSupportId(c.getSupportId()); form.setPlantNk(c.getPlantNk());
            }
        }
        model.addAttribute("form", form);
        model.addAttribute("searched", false);
        model.addAttribute("nonyusakiList", List.of());
        model.addAttribute("kikikoseiList", List.of());
        model.addAttribute("kikimeisaiList", List.of());
        // 【通番976】画面を開いた時だけ、初期フォーカスを区切りの線（VB版 LINELabel）に置く
        model.addAttribute("freshLoad", fresh);
        addSessionDataToModel(model, session, w);
        return "mcm0021u/index";

    }

    // =================================================================
    // 検索（POST）
    // 【変換元】SearchButton_Click()
    //   元コード: 全項目空白チェック → 3テーブル同時検索 → 0件チェック
    // =================================================================
    /**
     * 検索ボタン処理
     */
    /*
     * 【VB版準拠 VB不整合 D6】検索も、付替え元・先に設定・付替えと同じく PRG（このタブの画面へリダイレクト）にする。
     *   VB版はウィンドウが1つで、検索しても画面が増えない。従来は検索の結果を POST の応答で出していたため、
     *   ブラウザの戻るで /mcm0021u/search の画面（フォームの再送信の確認）に戻った。
     *   画面側（mcm0021u.js の submitInPlace）は、送信を fetch で行い、戻り先を location.replace で開いて履歴を増やさない。
     */
    @PostMapping("/search")
    public String search(@ModelAttribute Mcm0021uForm form,
                         @RequestParam(name = "wk", required = false) String wk,
                         HttpSession session, RedirectAttributes ra) {
        Work w = openWork(session, wk);
        // 再検索が空・0件・失敗でも以前の検索対象を利用させない（VB版も最初に3つの一覧を Clear する）。
        w.search = null;

        /*
         * 【変換元】入力項目全てが空白かチェックする（#181対応）
         *   元コード: If IsNull(NONYUSAKI_CDTextBox.Text) And IsNull(SUPPORT_IDTextBox.Text)
         *             And IsNull(NONYUSAKI_NKTextBox.Text) And IsNull(PLANT_NKTextBox.Text) Then
         *               DisplayMessage(CPMessageConstant.MSG_0001)
         */
        if (isEmpty(form.getNonyusakiCd()) && isEmpty(form.getSupportId())
                && isEmpty(form.getNonyusakiNk()) && isEmpty(form.getPlantNk())) {
            // 【通番984・VB版準拠】VB版は画面を読み直さないため、入れた検索条件は残る（リダイレクトの先へ flash で渡す）
            ra.addFlashAttribute(FLASH_CRITERIA, criteriaOf(form));
            ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_SEARCH_EMPTY));
            return back(w);
        }

        /*
         * 【変換元】3テーブル同時検索
         *   元コード: Me.Fill(MCM_MA_NONYUSAKI, ...) → nonyuCount
         *             Me.Fill(MCM_MA_KIKIKOSEI, ...)
         *             Me.Fill(MCM_MA_KIKIMEISAI, ...)
         */
        List<Mcm0021uNonyusakiDto> nonyusakiList = service.searchNonyusaki(
                form.getNonyusakiCd(), form.getNonyusakiNk(),
                form.getSupportId(), form.getPlantNk());

        /*
         * 【変換元】検索結果0件チェック（#180対応）
         *   元コード: If nonyuCount = 0 Then DisplayMessage(CPMessageConstant.MSG_0002)
         *   検索処理は正常終了し、入力条件を保持して一覧を0件表示する。
         */
        if (nonyusakiList.isEmpty()) {
            w.search = new SearchState(form, List.of());
            ra.addFlashAttribute("errors",
                    List.of(Mcm0021uConstants.MSG_NO_DATA));
            return back(w);
        }

        // 【性能改善 A-26】VB版は機器構成・機器明細も全プラント分をここで取得していた（Me.Fill ×2）。
        //   全プラント分の取得に約14秒かかるため、プラントを選んだ時に /kiki でそのプラントの分だけ取得する。
        //   取得する行・表示内容は同じ（Mcm0021uRepository.findKikikoseiByPlantId のコメント参照）。
        w.search = new SearchState(form, nonyusakiList);
        return back(w);
    }

    /** 【VB不整合 D6】MSG_0001 の時に、入れた検索条件をリダイレクトの先へ渡す flash の名前 */
    private static final String FLASH_CRITERIA = "mcm0021uCriteria";

    private static Mcm0021uForm criteriaOf(Mcm0021uForm form) {
        var c = new Mcm0021uForm();
        c.setNonyusakiCd(form.getNonyusakiCd()); c.setNonyusakiNk(form.getNonyusakiNk());
        c.setSupportId(form.getSupportId()); c.setPlantNk(form.getPlantNk());
        return c;
    }

    // =================================================================
    // 付替え元に設定（POST）
    // 【変換元】TsukekaemotoButton_Click()
    //   元コード: plantId = MCM_MA_NONYUSAKIDataGridView(COL_PLANT_ID_NONYUSAKI)
    //             MCM_MA_KIKIKOSEI_MOTOTableAdapter.Fill(... plantId)
    //             Me.plantIdMoto = plantId
    // =================================================================
    /**
     * 付替え元に設定ボタン処理
     */
    @PostMapping("/setMoto")
    public String setMoto(@RequestParam(name = "plantId", required = false) String rawPlantId,
                          @RequestParam(required = false) String searchToken,
                          @RequestParam(required = false) String selectedKikikoseiId,
                          @RequestParam(required = false) String selectedBrandkoseiId,
                          @RequestParam(name = "wk", required = false) String wk,
                          HttpSession session, RedirectAttributes ra) {
        Work w = openWork(session, wk);
        // 【移植】元VB: TsukekaemotoButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        //   画面側のボタン非活性だけに依存せず、サーバー側でも実効権限を検証する。
        if (!canUpdate(session)) {
            ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_AUTHORITY_ERROR));
            return back(w);
        }
        BigDecimal plantId = firstPlantIfBlank(w, searchToken, rawPlantId);
        if (searchedPlant(w, searchToken, plantId) == null) {
            ra.addFlashAttribute("errors",
                    List.of(Mcm0021uConstants.MSG_NOT_SEARCHED));
            return back(w);
        }

        var state = w.search;
        state.select(plantId, parseId(selectedKikikoseiId), parseId(selectedBrandkoseiId),
                service.findKikikoseiByPlantId(plantId));
        /*
         * 【変換元】機器情報が存在しない場合、エラーを表示して処理を中止する
         *   元コード: If Me.MCM_MA_KIKIKOSEIDataGridView.RowCount = 0 Then DisplayMessage(MSG_0133)
         * 【不具合修正 通番254・VB版準拠】選んだプラントに機器構成＋ブランドの行があれば付替え元に設定する。
         *   従来は #258 で「選んだ構成（最初は先頭）に構成明細が無い」時と「付替え元の一覧が0行」の時も MSG_0133 で断っていた
         *   （#258 の理由：他の構成に明細があっても、選択した構成に明細がなければ元に設定しない）。VB版にはこの確かめが無く、
         *   付替えでは明細の無い構成も移すため外す。
         */
        if (state.selectedComposition == null) {
            ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_NO_KIKI_DATA));
            return back(w);
        }
        var sourceState = service.loadSource(plantId);

        w.plantIdMoto = plantId;
        w.motoRows = sourceState.rows();
        w.sourceState = sourceState;
        w.completed = false; w.clearToken = null;
        // 【通番984】VB版は付替え元の一覧を読み直す（チェックは全部 ON、付替え先ブランドは空、先頭行・先頭のスクロール）
        w.motoLoadId = UUID.randomUUID().toString();
        // 【VB版準拠 VB不整合 No.10】VB版は設定の後に知らせを出さない（Mcm0021uScreen.vb:158-163）。従来は「付替え元に設定しました。」を出していた

        return back(w);
    }

    // =================================================================
    // 付替え先に設定（POST）
    // 【変換元】TsukekaesakiButton_Click()
    //   元コード: plantId = MCM_MA_NONYUSAKIDataGridView(COL_PLANT_ID_NONYUSAKI)
    //             MCM_MA_KIKIKOSEI_SAKITableAdapter.Fill(... plantId)
    //             MCM_MA_BRAND_KOSEI_FOR_COMBOTableAdapter.Fill(... plantId)
    //             Me.plantIdSaki = plantId
    // =================================================================
    /**
     * 付替え先に設定ボタン処理
     */
    @PostMapping("/setSaki")
    public String setSaki(@RequestParam(name = "plantId", required = false) String rawPlantId,
                          @RequestParam(required = false) String searchToken,
                          @RequestParam(required = false) String selectedKikikoseiId,
                          @RequestParam(required = false) String selectedBrandkoseiId,
                          @RequestParam(required = false) String nonyusakiCd,
                          @RequestParam(required = false) String nonyusakiNk,
                          @RequestParam(required = false) String nonyusakikojoNk,
                          @RequestParam(required = false) String supportId,
                          @RequestParam(required = false) String plantNk,
                          @RequestParam(name = "wk", required = false) String wk,
                          HttpSession session, RedirectAttributes ra) {
        Work w = openWork(session, wk);
        // 【移植】元VB: TsukekaesakiButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate(session)) {
            ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_AUTHORITY_ERROR));
            return back(w);
        }

        BigDecimal plantId = firstPlantIfBlank(w, searchToken, rawPlantId);
        var selected = searchedPlant(w, searchToken, plantId);
        if (selected == null) {
            ra.addFlashAttribute("errors",
                    List.of(Mcm0021uConstants.MSG_NOT_SEARCHED));
            return back(w);
        }

        w.search.select(plantId, parseId(selectedKikikoseiId), parseId(selectedBrandkoseiId),
                service.findKikikoseiByPlantId(plantId));
        // 表示情報も検索結果から取得する（hiddenの書換えを表示へ反映しない）。
        nonyusakiCd = selected.getNonyusakiCd(); nonyusakiNk = selected.getNonyusakiNk();
        nonyusakikojoNk = selected.getNonyusakikojoNk(); supportId = selected.getSupportId(); plantNk = selected.getPlantNk();
        List<Mcm0021uSakiRowDto> sakiRows = service.findSakiByPlantId(plantId);
        List<Object[]> brandCombo = service.findBrandKoseiForCombo(plantId);

        w.plantIdSaki = plantId;
        w.clearToken = null;
        w.sakiRows = sakiRows;
        w.brandCombo = brandCombo;
        // 【通番984】VB版は付替え先の一覧を読み直す（先頭行・先頭のスクロール）。付替え元の一覧は読み直さない
        //   （付替え先のプラントを変えた時だけ付替え先ブランドを空にする。画面側で行う）
        w.sakiLoadId = UUID.randomUUID().toString();

        // 付替え先の納入先情報をセッション保持（画面表示用）
        java.util.HashMap<String, String> sakiNonyusaki = new java.util.HashMap<>();
        sakiNonyusaki.put("nonyusakiCd", nonyusakiCd != null ? nonyusakiCd : "");
        sakiNonyusaki.put("nonyusakiNk", nonyusakiNk != null ? nonyusakiNk : "");
        sakiNonyusaki.put("nonyusakikojoNk", nonyusakikojoNk != null ? nonyusakikojoNk : "");
        sakiNonyusaki.put("supportId", supportId != null ? supportId : "");
        sakiNonyusaki.put("plantNk", plantNk != null ? plantNk : "");
        w.sakiNonyusaki = sakiNonyusaki;

        // 【VB版準拠 VB不整合 No.10】VB版は設定の後に知らせを出さない（Mcm0021uScreen.vb:194-233）。従来は「付替え先に設定しました。」を出していた
        return back(w);
    }

    // =================================================================
    // 付替え実行（POST）
    // 【変換元】ReplaceButton_Click()
    //   元コード: バリデーション → 契約チェック → 確認ダイアログ
    //             → 付替え実行 → UpdateAll → 元/先の設定保持（#265）
    //   契約チェック（MSG_0132G）と確認（MSG_0099G）は画面側で /checkKeiyaku を呼んで行う。
    // =================================================================
    /**
     * 付替え実行ボタン処理（#194対応: BindingResult追加でバインドエラー防止）
     */
    @PostMapping("/replace")
    public String replace(@ModelAttribute Mcm0021uForm form,
                          BindingResult bindingResult,
                          @RequestParam(name = "wk", required = false) String wk,
                          Model model, HttpSession session, RedirectAttributes ra) {
        synchronized (session) {
            return replaceLocked(form, bindingResult, model, session, ra, openWork(session, wk));
        }
    }

    private String replaceLocked(Mcm0021uForm form, BindingResult bindingResult,
                                 Model model, HttpSession session, RedirectAttributes ra, Work w) {

        // 【移植】元VB: ReplaceButton.AuthorityIsThrough=False（参照専用権限で非活性）。
        if (!canUpdate(session)) {
            ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_AUTHORITY_ERROR));
            return back(w);
        }

        if (w.completed) {
            ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_TARGET_CHANGED));
            return back(w);
        }

        BigDecimal plantIdMoto = w.plantIdMoto;
        BigDecimal plantIdSaki = w.plantIdSaki;

        // バインドエラー検知時（型変換エラー等によるシステムエラーを防止し、メッセージを表示）
        // #194対応：送信済みの選択内容（チェック・付替え先ブランド）を保持したまま再表示する。
        // 【VB版準拠 VB不整合 D4】従来は forward で出していたため、F5 でブラウザが「フォームの再送信」を確かめた（VB版に無い）。
        //   送られたチェック・付替え先ブランドを作業中データ（付替え元の一覧）に入れてからリダイレクトする（PRG。エラーは flash）。
        //   付替え元の一覧を読み直した印（motoLoadId）は変えないため、画面は出し直しの前の選択・スクロールも戻す（通番984）。
        if (bindingResult.hasErrors()) {
            return backWithSelections(form, w, ra, List.of(bindingResult.getFieldErrors().stream()
                    .anyMatch(e -> e.getField().endsWith(".ikosaki"))
                    ? Mcm0021uConstants.MSG_IKOSAKI_NOT_SELECTED : Mcm0021uConstants.MSG_TARGET_CHANGED));
        }

        // バリデーション（#194・D4：上と同じく、送った選択を保ってリダイレクトする）
        List<String> errors = service.validateReplace(
                plantIdMoto, plantIdSaki, form.getMotoRows());
        if (!errors.isEmpty()) {
            return backWithSelections(form, w, ra, errors);
        }

        // 付替え実行
        // 【不具合修正 通番3】作成者・更新者にはログインIDではなく担当者名（VB: GetUpdateUser）を登録する。
        String loginUser = getLoginUserNameForUpdate();
        String errorMsg;
        try {
            errorMsg = service.executeReplace(plantIdMoto, plantIdSaki, form.getMotoRows(), loginUser, w.sourceState);
        } catch (IllegalStateException | org.springframework.dao.ConcurrencyFailureException ex) {
            errorMsg = Mcm0021uService.CONFLICT;
        }

        if (errorMsg != null) {
            return backWithSelections(form, w, ra, List.of(errorMsg));
        }

        // #265: 元・先と選択内容を保持する。元は実行時の設定、先は更新後のDB内容を表示。
        w.motoRows = withSelections(w.motoRows, form);
        w.completed = true;

        // 付替え前の検索スナップショットを残さず、同じ条件で上段3一覧を再取得する。
        // executeReplace のトランザクション完了後に行い、再取得失敗でも付替えを再実行させない。
        refreshSearchAfterReplace(w, ra);

        // VB MSG_0098: 更新完了後にのみ、元・先の表示をクリアするか利用者に確認する。
        String clearToken = UUID.randomUUID().toString();
        w.clearToken = clearToken;
        ra.addFlashAttribute("clearConfirmationToken", clearToken);
        ra.addFlashAttribute("message", Mcm0021uConstants.MSG_REPLACE_COMPLETE);
        return back(w);
    }

    /**
     * 付替えの入力エラー等で、送信した選択内容（チェック・付替え先ブランド）を保ったまま再表示する（#194）。
     * 【VB不整合 D4】従来の forward（forwardWithForm）に代えて、選択を作業中データの付替え元の一覧へ入れてからリダイレクトする（PRG）。
     *   表示の結果は従来と同じ（addSessionDataToModel が付替え元の一覧の idoCheck・ikosaki を出す）。
     */
    private String backWithSelections(Mcm0021uForm form, Work w, RedirectAttributes ra, List<String> errors) {
        if (w.motoRows != null) w.motoRows = withSelections(w.motoRows, form);
        ra.addFlashAttribute("errors", errors);
        return back(w);
    }

    private void refreshSearchAfterReplace(Work w, RedirectAttributes ra) {
        var previous = w.search;
        if (previous == null) return; // 他画面から直接開き、検索していない場合。
        var criteria = previous.criteria;
        // 再取得が失敗しても、付替え前の行を再表示・再選択させない。検索条件は残す。
        w.search = new SearchState(criteria, List.of());
        try {
            var plants = service.searchNonyusaki(criteria.getNonyusakiCd(), criteria.getNonyusakiNk(),
                    criteria.getSupportId(), criteria.getPlantNk());
            // 機器構成・機器明細は、検索と同じくプラント選択時に /kiki で取得する（性能改善 A-26）。
            // 新しい検索トークンにする（【VB不整合 D1】画面は先頭のプラントを選んだ状態で出す。#257 の「先頭行を選ばない」は戻した）。
            w.search = new SearchState(criteria, plants);
        } catch (org.springframework.dao.DataAccessException ex) {
            org.slf4j.LoggerFactory.getLogger(Mcm0021uController.class)
                    .warn("付替え完了後の検索一覧再取得に失敗しました。", ex);
            ra.addFlashAttribute("infoMessage", "付替えは完了しましたが、検索結果を更新できませんでした。検索を再実行してください。");
        }
    }

    /** 完了した付替えの画面設定のみを消す。DBの付替え処理は実行しない。 */
    @PostMapping("/clearCompleted")
    public String clearCompleted(@RequestParam(required=false) String clearToken,
                                 @RequestParam(name = "wk", required = false) String wk,
                                 HttpSession session, RedirectAttributes ra) {
        synchronized(session) {
            Work w = openWork(session, wk);
            if (!w.completed || clearToken == null || !clearToken.equals(w.clearToken)) {
                ra.addFlashAttribute("errors", List.of(Mcm0021uConstants.MSG_TARGET_CHANGED));
                return back(w);
            }
            w.clearTransfer();
            return back(w);
        }
    }

    // =================================================================
    // 契約チェックAPI（Ajax用）
    // 【変換元】ReplaceButton_Click() 内の契約チェック部分
    //   元コード: getTkKeiyakuList() / getUkKeiyakuList() → IndexOfで交差判定
    //   JavaではAjaxリクエストで事前チェックし、結果をJavaScript側でconfirm表示
    // =================================================================
    /**
     * 契約不整合チェック（Ajax API）
     * 【不具合修正 通番43・VB版準拠】付替えの確認の前に画面から呼ぶ（従来は呼ばれていなかった）。
     *   VB版は付替え元の一覧（MCM_MA_KIKIKOSEI_MOTO）の行ごとのチェックで判定するため、行（機器構成ID・ブランド構成ID）は
     *   このタブの作業中データの付替え元の一覧から取り、画面から受け取るのはチェックの ON/OFF だけにする。
     * @return {"conflict": true} = 不整合あり（MSG_0132G で確認する）。作業中データ・付替え元が無い時は 409
     */
    @PostMapping("/checkKeiyaku")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> checkKeiyaku(
            @RequestParam(name = "wk", required = false) String wk,
            @RequestBody(required = false) List<MotoRowForm> posted,
            HttpSession session) {
        Work w = findWork(session, wk);
        if (w == null || w.motoRows == null) return ResponseEntity.status(409).build();
        var rows = new ArrayList<MotoRowForm>();
        for (var dto : w.motoRows) {
            var row = new MotoRowForm();
            row.setKikikoseiId(dto.getKikikoseiId());
            row.setBrandkoseiId(dto.getBrandkoseiId());
            boolean checked = dto.getIdoCheck() == null || dto.getIdoCheck() == 1;
            if (posted != null) {
                for (var p : posted) {
                    if (p != null && sameId(p.getKikikoseiId(), dto.getKikikoseiId())
                            && sameId(p.getBrandkoseiId(), dto.getBrandkoseiId())) {
                        checked = p.isIdoCheck();
                        break;
                    }
                }
            }
            row.setIdoCheck(checked);
            rows.add(row);
        }
        var body = new java.util.HashMap<String, Object>();
        body.put("conflict", service.checkKeiyakuConflict(rows));
        return ResponseEntity.ok(body);
    }

    // =================================================================
    // ユーティリティ
    // =================================================================

    /**
     * 作業中データの付替え元/先データをModelに追加する
     */
    private void addSessionDataToModel(Model model, HttpSession session, Work w) {
        // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId 等を設定する（共通仕様1.1章）
        setCommonAttributes(model, session);
        model.addAttribute("canUpdate",
                AppConstants.AUTHORITY_DIVISION_UPDATE.equals(getAuthorityDivision(session)));
        // 【通番985】このタブの作業中データのキー（画面からの送信はすべてこのキーを送る）
        model.addAttribute("workKey", w.key);
        // 【通番984】付替え元・付替え先の一覧を読み直した印（画面が出し直しの前の状態を戻すかを決める）
        model.addAttribute("motoLoadId", w.motoLoadId);
        model.addAttribute("sakiLoadId", w.sakiLoadId);
        // 【通番43】MSG_0132G（契約不整合の確認）の文言
        model.addAttribute("msgKeiyakuWarning", Mcm0021uConstants.MSG_KEIYAKU_WARNING);
        if (!model.containsAttribute("freshLoad")) model.addAttribute("freshLoad", false);
        var form = (Mcm0021uForm) model.getAttribute("form");
        if (form != null) {
            form.setPlantIdMoto(w.plantIdMoto);
            form.setPlantIdSaki(w.plantIdSaki);
        }
        var state = w.search;
        if (state != null) {
            if (form != null) {
                form.setNonyusakiCd(state.criteria.getNonyusakiCd()); form.setNonyusakiNk(state.criteria.getNonyusakiNk());
                form.setSupportId(state.criteria.getSupportId()); form.setPlantNk(state.criteria.getPlantNk());
            }
            model.addAttribute("searched", true);
            model.addAttribute("nonyusakiList", state.plants);
            model.addAttribute("nonyusakiJson", toPlantsJson(state.plants));
            model.addAttribute("searchToken", state.token);
            model.addAttribute("selectedPlantId", state.selectedPlant);
            model.addAttribute("selectedKikikoseiId", state.selectedComposition);
            model.addAttribute("selectedBrandkoseiId", state.selectedBrand);
        }
        model.addAttribute("plantIdMoto", w.plantIdMoto);
        model.addAttribute("plantIdSaki", w.plantIdSaki);
        var motoRows = withSelections(w.motoRows, form);
        model.addAttribute("motoRows", motoRows);
        // #298: 個体情報がなくてもリンクで受け取ったプラントの基本情報を表示する。
        var motoPlantId = w.plantIdMoto;
        model.addAttribute("motoPlant", !motoRows.isEmpty() ? motoRows.get(0)
                : (motoPlantId != null && motoPlantId.signum() > 0
                    ? service.findPlantInfoById(motoPlantId) : null));
        boolean completed = w.completed;
        if (completed) {
            // 元のブランド名を持つ古いDTOを再利用せず、更新後の関連IDから名称を取得する。
            w.sakiRows = service.findSakiByPlantId(w.plantIdSaki);
        }
        model.addAttribute("replaceCompleted", completed);
        model.addAttribute("sakiRows", w.sakiRows);
        model.addAttribute("brandCombo", w.brandCombo);
        model.addAttribute("sakiNonyusaki", w.sakiNonyusaki);
    }

    // =================================================================
    // 【性能改善 A-26】一覧の表示データ
    //   納入先は全件の tr を出力せず、表示に使う項目だけを JSON（1行＝配列）で渡し、画面側で見えている範囲だけを描画する。
    //   機器構成＋ブランド・構成明細は全プラント分を出力せず、プラント選択時に /kiki で選択したプラントの分だけを返す。
    //   配列の並びは index.html の P／K／M（列番号の定義）と一致させること。
    //   値は従来のテンプレート（th:text・th:data-*）と同じく toString の文字列にする。
    // =================================================================
    private String toPlantsJson(List<Mcm0021uNonyusakiDto> plants) {
        var out = new java.util.ArrayList<Object[]>(plants.size());
        for (var p : plants) {
            out.add(new Object[] { text(p.getPlantId()), p.getNonyusakiCd(), p.getNonyusakiNk(),
                    p.getNonyusakikojoNk(), p.getSupportId(), p.getPlantNk() });
        }
        try {
            // <script type="application/json"> に埋め込むため、「</script>」等にならないよう < をエスケープする
            return objectMapper.writeValueAsString(out).replace("<", "\\u003c");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            org.slf4j.LoggerFactory.getLogger(Mcm0021uController.class).error("MCM0021U 納入先一覧データの作成に失敗", e);
            return "[]";
        }
    }

    /**
     * 選択したプラントの機器構成＋ブランド・構成明細を返す（Ajax）。
     * 納入先検索の結果にあるプラントだけ、そのプラントIDで取得する（結果に無いプラントは空で返し、SQL は実行しない）。
     * 検索結果が無い・検索トークンが一致しない場合は 409。
     */
    @GetMapping("/kiki")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> kiki(
            @RequestParam(required = false) String plantId,
            @RequestParam(required = false) String searchToken,
            @RequestParam(name = "wk", required = false) String wk,
            HttpSession session) {
        Work w = findWork(session, wk);
        var state = w == null ? null : w.search;
        BigDecimal id = parseId(plantId);
        if (state == null || searchToken == null || !state.token.equals(searchToken) || id == null) {
            return ResponseEntity.status(409).build();
        }
        var compositions = new java.util.ArrayList<Object[]>();
        var compositionIds = new java.util.HashSet<String>();
        boolean searched = state.plants.stream().anyMatch(p -> sameId(p.getPlantId(), id));
        List<Mcm0021uKikikoseiDto> plantCompositions = searched ? service.findKikikoseiByPlantId(id) : List.of();
        List<Mcm0021uKikimeisaiSearchDto> plantDetails = searched ? service.findKikimeisaiByPlantId(id) : List.of();
        for (var k : plantCompositions) {
            if (!sameId(k.getPlantId(), id)) continue;
            compositions.add(new Object[] { text(k.getPlantId()), text(k.getKikikoseiId()), text(k.getBrandkoseiId()),
                    k.getKikikoseiNk(), text(k.getSetNm()), k.getTehaiseiban(), k.getBrandsyosaiNk() });
            if (k.getKikikoseiId() != null) compositionIds.add(idKey(k.getKikikoseiId()));
        }
        var details = new java.util.ArrayList<Object[]>();
        for (var m : plantDetails) {
            if (m.getKikikoseiId() == null || !compositionIds.contains(idKey(m.getKikikoseiId()))) continue;
            details.add(new Object[] { text(m.getKikikoseiId()), text(m.getBrandkoseiId()), m.getSeizomakerNk(),
                    m.getKikihinmeiNk(), m.getKikikatashiki(), text(m.getSuryoNm()) });
        }
        var body = new java.util.HashMap<String, Object>();
        body.put("compositions", compositions);
        body.put("details", details);
        return ResponseEntity.ok(body);
    }

    private static String text(Object value) { return value == null ? null : value.toString(); }
    /** BigDecimal の 1 と 1.0 を同じ ID として扱う */
    private static String idKey(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }

    /**
     * 文字列が空またはnullかチェック
     * 【通番988・VB版準拠】VB版 IsNull（.NET の String.Trim：全角空白・NBSP 等の Unicode の空白を除く）と同じ判定
     */
    private static boolean isEmpty(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && c != (char) 0x85) return false;
        }
        return true;
    }

    private static List<Mcm0021uMotoRowDto> withSelections(List<Mcm0021uMotoRowDto> source, Mcm0021uForm form) {
        if (source == null) return List.of();
        if (form == null || form.getMotoRows() == null || form.getMotoRows().isEmpty()) return source;
        return source.stream().map(row -> {
            var copy = new Mcm0021uMotoRowDto();
            org.springframework.beans.BeanUtils.copyProperties(row, copy);
            form.getMotoRows().stream().filter(r -> r != null
                    && sameId(r.getKikikoseiId(), row.getKikikoseiId())
                    && sameId(r.getBrandkoseiId(), row.getBrandkoseiId())).findFirst().ifPresent(r -> {
                copy.setIdoCheck(r.isIdoCheck() ? 1 : 0); copy.setIkosaki(r.getIkosaki());
            });
            return copy;
        }).toList();
    }

    @Override
    protected String getScreenTitle() {
        return Mcm0021uConstants.SCREEN_TITLE;
    }

    @Override
    protected String getFunctionId() {
        return Mcm0021uConstants.SCREEN_ID;
    }
}
