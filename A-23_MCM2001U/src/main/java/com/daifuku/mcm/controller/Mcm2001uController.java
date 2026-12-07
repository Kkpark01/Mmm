package com.daifuku.mcm.controller;

import com.daifuku.mcm.constants.Mcm2001uConstants;
import com.daifuku.mcm.dto.Mcm2001uDeliveryDto;
import com.daifuku.mcm.dto.Mcm2002uDeliveryDto;
import com.daifuku.mcm.dto.Mcm2001uRowDto;
import com.daifuku.mcm.form.Mcm2001uForm;
import com.daifuku.mcm.service.Mcm2001uService;
import com.daifuku.mcm.service.Mcm2001uService.SearchResult;
import com.daifuku.mcm.service.Mcm2001uService.SenteiResult;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 【変換元】Mcm2001uScreen.vb
 *   MCM2001U カスタマー見積検索 コントローラ
 *   VB.NET → Java変換
 *
 *   画面タイトル: 保守見積作成検索
 *   3グリッド構成（納入先 / プラント / 取引先見積）
 *   ボタン2個（検索 / 選定）
 *   リンク2種（見積依頼NO→MCM1004U / 契約NO→MCM1005U）
 *
 *   変換パターン: C（検索参照） + F（画面間連携）
 */
@Controller
@RequestMapping("/mcm2001u")
public class Mcm2001uController extends com.daifuku.mcm.common.BaseController {
    @org.springframework.beans.factory.annotation.Autowired private com.daifuku.mcm.service.Mcm2004uService permissions;

    private static final Logger log = LoggerFactory.getLogger(Mcm2001uController.class);

    private static final DateTimeFormatter MITSUMORI_DT_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");
    private static final Map<String, String> SYSTEMKADOYOUBI_MAP = Map.of(
            "1", "日", "2", "月", "3", "火", "4", "水", "5", "木", "6", "金", "7", "土");

    private final Mcm2001uService service;

    public Mcm2001uController(Mcm2001uService service) {
        this.service = service;
    }

    /**
     * 【移植】元VB: SENTEIButton.AuthorityIsThrough=False
     *   選定ボタンは遷移先MCM2003Uの機能ID基準で権限を判定する（sentei()内の
     *   サーバー側チェックと同じロジック）。テンプレート側の見た目上の非活性化に使用する。
     */
    private boolean canUpdateMcm2003u(HttpSession session) {
        return com.daifuku.mcm.common.CustomerScreenSupport.update(session, "MCM2003U",
                hasUpdateAuthority(), () -> permissions.getAuthority(getLoginUserId(), "MCM2003U"));
    }

    // ================================================================
    //  初期表示
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - Mcm2001uScreen_Load()
     *   初期表示
     *
     *   元コード:
     *     Dim delivery = MyBase.GetDeliveryData
     *     If IsNotNull(delivery) Then
     *       Me.search()
     *       検索条件をReadOnly化
     *     End If
     *
     * @param model Thymeleafモデル
     * @param session HTTPセッション
     * @return テンプレートパス
     */
    @GetMapping
    public String index(Model model, HttpSession session) {

        // delivery経由のアクセスかチェック
        Mcm2001uDeliveryDto delivery = (Mcm2001uDeliveryDto)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_DELIVERY);

        if (delivery != null) {
            /*
             * 【変換元】L18-28
             *   元コード: Me.search()
             *             Me.NONYUSAKI_CDTextBox.ReadOnly = True ...
             *             Me.SEARCHButton.Enabled = False
             */
            SearchResult result = service.searchByDelivery(delivery);
            com.daifuku.mcm.common.CustomerScreenSupport.rotate(session,"mcm2001u");
            Mcm2001uForm form = new Mcm2001uForm();
            form.setNonyusakiCd(delivery.getNonyusakiCd());form.setNonyusakiNk(delivery.getNonyusakiNk());
            form.setSupportId(delivery.getSupportId());form.setPlantNk(delivery.getPlantNk());
            session.setAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT, result);
            session.setAttribute(Mcm2001uConstants.SESSION_KEY_FORM, form);
            model.addAttribute("form", form);
            model.addAttribute("nonyusakiList", result.getNonyusakiList());
            model.addAttribute("plantList", result.getPlantList());
            model.addAttribute("mitsumoriList", result.getMitsumoriList());
            model.addAttribute("readOnly", true);
            model.addAttribute("canUpdate", canUpdateMcm2003u(session));
            model.addAttribute("hasDelivery", true);
            model.addAttribute("initialPlantsMap", null);
            model.addAttribute("initialMitsumoriMap", null);
        } else {
            // セッションに検索結果があれば復元（PRGパターン）
            @SuppressWarnings("unchecked")
            SearchResult savedResult = (SearchResult)
                    session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
            Mcm2001uForm savedForm = (Mcm2001uForm)
                    session.getAttribute(Mcm2001uConstants.SESSION_KEY_FORM);

            model.addAttribute("form", savedForm != null ? savedForm : new Mcm2001uForm());
            if (savedResult != null) {
                List<Map<String, Object>> nonyusakiList = savedResult.getNonyusakiList();
                model.addAttribute("nonyusakiList", nonyusakiList);

                BigDecimal savedNonyusakiId = (BigDecimal) session.getAttribute("mcm2001u.selectedNonyusakiId");
                BigDecimal activeNonyusakiId = null;
                if (containsId(nonyusakiList, "NONYUSAKI_ID", savedNonyusakiId)) {
                    activeNonyusakiId = savedNonyusakiId;
                } else if (nonyusakiList != null && !nonyusakiList.isEmpty()) {
                    activeNonyusakiId = decimalId(nonyusakiList.get(0).get("NONYUSAKI_ID"));
                }

                List<Map<String, Object>> activePlants = activeNonyusakiId != null
                        ? service.getOrLoadPlants(savedResult, savedForm, activeNonyusakiId)
                        : List.of();

                BigDecimal savedPlantId = (BigDecimal) session.getAttribute("mcm2001u.selectedPlantId");
                BigDecimal activePlantId = null;
                if (containsPlant(activePlants, savedPlantId, activeNonyusakiId)) {
                    activePlantId = savedPlantId;
                } else if (!activePlants.isEmpty()) {
                    activePlantId = decimalId(activePlants.get(0).get("PLANT_ID"));
                }

                List<Mcm2001uRowDto> activeMitsumori = activePlantId != null
                        ? service.getOrLoadMitsumori(savedResult, savedForm, activePlantId)
                        : List.of();

                model.addAttribute("plantList", activePlants);
                model.addAttribute("mitsumoriList", activeMitsumori);

                Map<String, Object> initialPlantsMap = new LinkedHashMap<>();
                for (Map.Entry<String, List<Map<String, Object>>> e : savedResult.snapshotPlantsByNonyusaki().entrySet()) {
                    initialPlantsMap.put(e.getKey(), toPlantJsonList(e.getValue()));
                }
                Map<String, Object> initialMitsumoriMap = new LinkedHashMap<>();
                for (Map.Entry<String, List<Mcm2001uRowDto>> e : savedResult.snapshotMitsumoriByPlant().entrySet()) {
                    initialMitsumoriMap.put(e.getKey(), toMitsumoriJsonList(e.getValue()));
                }
                model.addAttribute("initialPlantsMap", initialPlantsMap);
                model.addAttribute("initialMitsumoriMap", initialMitsumoriMap);
            }
            model.addAttribute("readOnly", false);
            model.addAttribute("canUpdate", canUpdateMcm2003u(session));
            model.addAttribute("hasDelivery", false);
        }

        // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId を設定する（共通仕様1.1章）
        setCommonAttributes(model, session);
        model.addAttribute("selectedNonyusakiId",session.getAttribute("mcm2001u.selectedNonyusakiId"));
        model.addAttribute("selectedPlantId",session.getAttribute("mcm2001u.selectedPlantId"));
        model.addAttribute("selectedTmIds",session.getAttribute("mcm2001u.selectedTmIds"));
        model.addAttribute("workflowToken",com.daifuku.mcm.common.CustomerScreenSupport.token(session,"mcm2001u"));
        return "mcm2001u/index";
    }

    // ================================================================
    //  オンデマンド子・孫グリッド取得 API
    // ================================================================

    /**
     * 選択納入先に紐づくプラント一覧（および必要に応じ先頭プラントの見積一覧）をJSON返却する
     */
    @GetMapping("/api/plants")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> apiPlants(
            @RequestParam BigDecimal nonyusakiId,
            @RequestParam(defaultValue = "true") boolean includeFirstMitsumori,
            HttpSession session) {
        SearchResult searchResult = (SearchResult)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
        Mcm2001uForm savedForm = (Mcm2001uForm)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_FORM);

        if (searchResult == null || !containsId(searchResult.getNonyusakiList(), "NONYUSAKI_ID", nonyusakiId)) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", "納入先を選択し直してください。"));
        }

        try {
            List<Map<String, Object>> plants = service.getOrLoadPlants(searchResult, savedForm, nonyusakiId);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("nonyusakiId", nonyusakiId.toPlainString());
            body.put("plants", toPlantJsonList(plants));

            if (includeFirstMitsumori && !plants.isEmpty()) {
                int plantLimit = Math.min(plants.size(), 20);
                List<BigDecimal> plantIds = new ArrayList<>(plantLimit);
                for (int i = 0; i < plantLimit; i++) {
                    BigDecimal pId = decimalId(plants.get(i).get("PLANT_ID"));
                    if (pId != null) plantIds.add(pId);
                }
                Map<String, List<Mcm2001uRowDto>> mMap = plantIds.isEmpty()
                        ? Map.of()
                        : service.getOrLoadMitsumoriForPlants(searchResult, savedForm, plantIds);
                BigDecimal firstPlantId = decimalId(plants.get(0).get("PLANT_ID"));
                if (firstPlantId != null) {
                    List<Mcm2001uRowDto> mitsumori = mMap.getOrDefault(firstPlantId.stripTrailingZeros().toPlainString(), List.of());
                    body.put("firstPlantId", firstPlantId.toPlainString());
                    body.put("mitsumori", toMitsumoriJsonList(mitsumori));
                } else {
                    body.put("firstPlantId", null);
                    body.put("mitsumori", List.of());
                }
                Map<String, Object> mitsumoriByPlant = new LinkedHashMap<>();
                for (Map.Entry<String, List<Mcm2001uRowDto>> e : mMap.entrySet()) {
                    mitsumoriByPlant.put(e.getKey(), toMitsumoriJsonList(e.getValue()));
                }
                body.put("mitsumoriByPlant", mitsumoriByPlant);
            } else {
                body.put("firstPlantId", null);
                body.put("mitsumori", List.of());
                body.put("mitsumoriByPlant", Map.of());
            }
            return ResponseEntity.ok(body);
        } catch (DataAccessException e) {
            log.error("MCM2001U apiPlants data access failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "画面の情報を取得できませんでした。再検索してから、もう一度操作してください。"));
        }
    }

    /**
     * 可視範囲の納入先ID群に紐づくプラントおよび見積を一括先読みしてJSON返却する
     */
    @GetMapping("/api/prefetch")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> apiPrefetch(
            @RequestParam(value = "nonyusakiIds", required = false) List<BigDecimal> nonyusakiIds,
            HttpSession session) {
        SearchResult searchResult = (SearchResult)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
        Mcm2001uForm savedForm = (Mcm2001uForm)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_FORM);

        if (searchResult == null || nonyusakiIds == null || nonyusakiIds.isEmpty()) {
            return ResponseEntity.ok(Map.of("plantsByNonyusaki", Map.of(), "mitsumoriByPlant", Map.of()));
        }

        List<Map<String, Object>> nonyusakiList = searchResult.getNonyusakiList();
        java.util.Set<String> validIdSet = new java.util.HashSet<>(nonyusakiList != null ? nonyusakiList.size() * 2 : 16);
        if (nonyusakiList != null) {
            for (Map<String, Object> row : nonyusakiList) {
                BigDecimal id = decimalId(row.get("NONYUSAKI_ID"));
                if (id != null) {
                    validIdSet.add(id.compareTo(BigDecimal.ZERO) == 0 ? "0" : id.stripTrailingZeros().toPlainString());
                }
            }
        }
        List<BigDecimal> validIds = new ArrayList<>();
        for (BigDecimal id : nonyusakiIds) {
            if (id == null) continue;
            String key = id.compareTo(BigDecimal.ZERO) == 0 ? "0" : id.stripTrailingZeros().toPlainString();
            if (validIdSet.contains(key)) {
                validIds.add(id);
                if (validIds.size() >= 30) break;
            }
        }
        if (validIds.isEmpty()) {
            return ResponseEntity.ok(Map.of("plantsByNonyusaki", Map.of(), "mitsumoriByPlant", Map.of()));
        }

        try {
            service.prefetchBatch(searchResult, savedForm, validIds);
            Map<String, Object> plantsByNonyusaki = new LinkedHashMap<>();
            Map<String, Object> mitsumoriByPlant = new LinkedHashMap<>();
            for (BigDecimal nId : validIds) {
                String nKey = nId.compareTo(BigDecimal.ZERO) == 0 ? "0" : nId.stripTrailingZeros().toPlainString();
                List<Map<String, Object>> plants = searchResult.getCachedPlants(nId);
                plantsByNonyusaki.put(nKey, toPlantJsonList(plants));
                if (plants != null) {
                    for (Map<String, Object> p : plants) {
                        BigDecimal pId = decimalId(p.get("PLANT_ID"));
                        if (pId == null) continue;
                        List<Mcm2001uRowDto> mitsumori = searchResult.getCachedMitsumori(pId);
                        if (mitsumori != null) {
                            String pKey = pId.compareTo(BigDecimal.ZERO) == 0 ? "0" : pId.stripTrailingZeros().toPlainString();
                            mitsumoriByPlant.put(pKey, toMitsumoriJsonList(mitsumori));
                        }
                    }
                }
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("plantsByNonyusaki", plantsByNonyusaki);
            body.put("mitsumoriByPlant", mitsumoriByPlant);
            return ResponseEntity.ok(body);
        } catch (DataAccessException e) {
            log.warn("MCM2001U apiPrefetch data access failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "先読み取得に失敗しました。"));
        }
    }

    /**
     * 選択プラントに紐づく取引先見積一覧をJSON返却する
     */
    @GetMapping("/api/mitsumori")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> apiMitsumori(
            @RequestParam BigDecimal plantId,
            @RequestParam(required = false) BigDecimal nonyusakiId,
            HttpSession session) {
        SearchResult searchResult = (SearchResult)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
        Mcm2001uForm savedForm = (Mcm2001uForm)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_FORM);

        if (searchResult == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", "プラントを選択し直してください。"));
        }

        try {
            boolean valid;
            if (nonyusakiId != null) {
                if (!containsId(searchResult.getNonyusakiList(), "NONYUSAKI_ID", nonyusakiId)) {
                    valid = false;
                } else {
                    service.getOrLoadPlants(searchResult, savedForm, nonyusakiId);
                    valid = containsPlant(searchResult.getPlantList(), plantId, nonyusakiId);
                }
            } else {
                valid = containsId(searchResult.getPlantList(), "PLANT_ID", plantId);
            }

            if (!valid) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("error", "プラントを選択し直してください。"));
            }

            List<Mcm2001uRowDto> mitsumori = service.getOrLoadMitsumori(searchResult, savedForm, plantId);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("plantId", plantId.toPlainString());
            body.put("mitsumori", toMitsumoriJsonList(mitsumori));
            return ResponseEntity.ok(body);
        } catch (DataAccessException e) {
            log.error("MCM2001U apiMitsumori data access failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "画面の情報を取得できませんでした。再検索してから、もう一度操作してください。"));
        }
    }

    // ================================================================
    //  検索
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - SEARCHButton_Click()
     *   検索ボタン押下
     *
     *   元コード:
     *     Me.Fill(MCM_MA_NONYUSAKI, params)
     *     Me.Fill(MCM_MA_PLANT, params)
     *     Me.Fill(MCM_TM_MITSUMORI, params)
     *
     * @param form 検索フォーム
     * @param ra リダイレクト属性
     * @param session HTTPセッション
     * @return リダイレクト先
     */
    @PostMapping("/search")
    public String search(@ModelAttribute Mcm2001uForm form,
                          RedirectAttributes ra,
                          HttpSession session) {

        SearchResult result = service.searchByForm(form);

        if (result.hasErrors()) {
            ra.addFlashAttribute("errors", result.getErrors());
        }

        com.daifuku.mcm.common.CustomerScreenSupport.rotate(session,"mcm2001u");
        // PRGパターン: セッションに検索結果を保持
        session.setAttribute(Mcm2001uConstants.SESSION_KEY_FORM, form);
        session.setAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT, result);

        return "redirect:/mcm2001u";
    }

    // ================================================================
    //  選定
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - SENTEIButton_Click()
     *   選定ボタン押下 → MCM2002Uへ遷移
     *
     *   元コード:
     *     チェック行収集 → 重複チェック → 納入先/プラント情報取得
     *     → ForwardScreen(MCM2002U, delivery)
     *
     * @param selectedNonyusakiId 選択中の納入先ID
     * @param selectedPlantId 選択中のプラントID
     * @param selectedIds チェックした見積の契約時間ID（検索結果との照合対象）
     * @param ra リダイレクト属性
     * @param session HTTPセッション
     * @return リダイレクト先
     */
    @PostMapping("/sentei")
    public String sentei(@RequestParam(required=false) String workflowToken,@RequestParam(required = false) BigDecimal selectedNonyusakiId,
                          @RequestParam(required = false) BigDecimal selectedPlantId,
                          @RequestParam(value="selectedTmKeiyakujikanId", required=false) List<BigDecimal> selectedIds,
                          RedirectAttributes ra,
                          HttpSession session) {

        if(!com.daifuku.mcm.common.CustomerScreenSupport.token(session,"mcm2001u").equals(workflowToken)){ra.addFlashAttribute("error","画面の情報が更新されています。再検索してください。");return "redirect:/mcm2001u";}
        // セッションからデータ復元
        @SuppressWarnings("unchecked")
        SearchResult searchResult = (SearchResult)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
        Mcm2001uDeliveryDto delivery = (Mcm2001uDeliveryDto)
                session.getAttribute(Mcm2001uConstants.SESSION_KEY_DELIVERY);

        List<Map<String, Object>> nonyusakiList =
                searchResult != null ? searchResult.getNonyusakiList() : null;
        List<Map<String, Object>> plantList =
                searchResult != null ? searchResult.getPlantList() : null;

        /*
         * 【不具合修正 #418】元VB: SENTEIButton_Click の判定順序に合わせ、
         *   不一致チェック（再選択メッセージ）より前に以下を判定する。
         *   ・納入先一覧0件 → MSG_0067E
         *   ・プラント未選択（CurrentRow無し／PLANT_ID空） → MSG_0125E
         *   ※空文字のselectedPlantIdはSpringの型変換でnullになる。
         */
        if (searchResult != null && (nonyusakiList == null || nonyusakiList.isEmpty())) {
            ra.addFlashAttribute("errors",List.of("納入先情報が存在しません。"));
            return "redirect:/mcm2001u";
        }
        if (searchResult != null && selectedPlantId == null) {
            ra.addFlashAttribute("errors",List.of("プラント情報にデータが存在しません。"));
            return "redirect:/mcm2001u";
        }
        // 選択IDをサーバー側の検索結果と照合し、別の納入先・プラントを混在させない。
        if (searchResult == null || !containsId(nonyusakiList,"NONYUSAKI_ID",selectedNonyusakiId)
                || !containsPlant(plantList,selectedPlantId,selectedNonyusakiId)) {
            ra.addFlashAttribute("errors",List.of("納入先・プラントを選択し直してください。"));
            return "redirect:/mcm2001u";
        }
        List<Mcm2001uRowDto> rows = new java.util.ArrayList<>();
        for (BigDecimal id : selectedIds == null ? List.<BigDecimal>of() : selectedIds) {
            Mcm2001uRowDto source = searchResult.getMitsumoriList().stream()
                .filter(r -> same(id,r.getTmKeiyakujikanId()) && same(selectedPlantId,r.getPlantId())
                    && same(selectedNonyusakiId,r.getNonyusakiId())).findFirst().orElse(null);
            if (source == null) {
                ra.addFlashAttribute("errors",List.of("選択した見積を確認できません。再検索してください。"));
                return "redirect:/mcm2001u";
            }
            if (rows.stream().noneMatch(r -> same(id,r.getTmKeiyakujikanId()))) {
                Mcm2001uRowDto row = new Mcm2001uRowDto();org.springframework.beans.BeanUtils.copyProperties(source,row);
                row.setCheckbox(1);rows.add(row);
            }
        }

        // 選定処理実行
        if(!com.daifuku.mcm.common.CustomerScreenSupport.update(session,"MCM2003U",hasUpdateAuthority(),()->permissions.getAuthority(getLoginUserId(),"MCM2003U"))){ra.addFlashAttribute("error","権限がないため遷移できません。");return "redirect:/mcm2001u";}
        SenteiResult result = service.sentei(
                rows, selectedNonyusakiId, selectedPlantId,
                nonyusakiList, plantList, delivery);

        if (!result.isSuccess()) {
            ra.addFlashAttribute("errors", List.of(result.getErrorMessage()));
            return "redirect:/mcm2001u";
        }

        session.setAttribute("mcm2001u.selectedNonyusakiId",selectedNonyusakiId);
        session.setAttribute("mcm2001u.selectedPlantId",selectedPlantId);
        session.setAttribute("mcm2001u.selectedTmIds",selectedIds==null?List.of():selectedIds);
        com.daifuku.mcm.common.CustomerScreenSupport.rotate(session,"mcm2001u");
        Mcm2002uDeliveryDto next = new Mcm2002uDeliveryDto();
        next.setNonyusakiId(BigDecimal.valueOf(result.getNonyusakiId()));next.setNonyusakiCd(result.getNonyusakiCd());
        next.setNonyusakiNk(result.getNonyusakiNk());next.setPlantId(BigDecimal.valueOf(result.getPlantId()));
        next.setPlantNk(result.getPlantNk());next.setSupportId(result.getSupportId());
        next.setTmKeiyakujikanId(result.getTmKeiyakujikanId());next.setSeniMotoKbn(result.getSeniMotoKbn());
        next.setUmKihonMitsumoriId(result.getUmKihonMitsumoriId()>0?BigDecimal.valueOf(result.getUmKihonMitsumoriId()):null);
        for(String key:java.util.Collections.list(session.getAttributeNames()))if(key.startsWith("mcm2002u."))session.removeAttribute(key);
        session.setAttribute("mcm2002u.delivery",next);
        for(String key:java.util.Collections.list(session.getAttributeNames()))if(key.startsWith("mcm2003u."))session.removeAttribute(key);
        session.removeAttribute("MCM2003U_FORM");

        log.info("MCM2001U → MCM2002U 遷移: 納入先ID={}, プラントID={}",
                result.getNonyusakiId(), result.getPlantId());

        return "redirect:/mcm2002u";
    }

    // ================================================================
    //  リンク遷移
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - MCM_TM_MITSUMORIDataGridView_CellContentClick()
     *   見積依頼NOリンク → MCM1004Uへ遷移
     *
     *   元コード:
     *     If dgv.Columns(e.ColumnIndex).Name = TM_IRAI_NO_MITUMORI Then
     *       newDelMcm1004u.TmKeiyakujikanID = TM_KEIYAKUJIKAN_ID
     *       newDelMcm1004u.SeniMotoKbn = SENIMOTO_TENPO
     *       ForwardScreen(MCM1004U, newDelMcm1004u)
     *
     * @param tmKeiyakujikanId 取引先見積契約時間ID
     * @param session HTTPセッション
     * @return リダイレクト先
     */
    @GetMapping("/link/mcm1004u")
    public String linkToMcm1004u(@RequestParam BigDecimal tmKeiyakujikanId,HttpSession session) {
        SearchResult result=(SearchResult)session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
        if(result==null||result.getMitsumoriList().stream().noneMatch(r->same(r.getTmKeiyakujikanId(),tmKeiyakujikanId)))return "redirect:/mcm2001u";
        // 遷移元(MCM2001U)を戻り先として引き継ぐ（VB CPBaseForm.ReturnToPreviousScreen 準拠）
        return "redirect:/mcm1004u?tmKeiyakujikanId="+tmKeiyakujikanId.toPlainString()+"&seniMotoKbn=2&returnTo=/mcm2001u";
    }

    /**
     * 【変換元】Mcm2001uScreen.vb - MCM_TM_MITSUMORIDataGridView_CellContentClick()
     *   契約NOリンク → MCM1005Uへ遷移
     *
     *   元コード:
     *     ElseIf dgv.Columns(e.ColumnIndex).Name = TKA_KEIYAKU_NO_MITUMORI Then
     *       newDelMcm1005u.KeiyakuId = TKA_TK_KEIYAKU_ID
     *       newDelMcm1005u.SeniMotoKbn = SENIMOTO_TENPO
     *       ForwardScreen(MCM1005U, newDelMcm1005u)
     *
     * @param keiyakuId 取引先契約ID
     * @param session HTTPセッション
     * @return リダイレクト先
     */
    @GetMapping("/link/mcm1005u")
    public String linkToMcm1005u(@RequestParam BigDecimal keiyakuId,HttpSession session) {
        SearchResult result=(SearchResult)session.getAttribute(Mcm2001uConstants.SESSION_KEY_SEARCH_RESULT);
        if(result==null||result.getMitsumoriList().stream().noneMatch(r->same(r.getTkaTkKeiyakuId(),keiyakuId)))return "redirect:/mcm2001u";
        session.setAttribute("MCM1005U_TENPO_ID", keiyakuId);
        return "redirect:/mcm1005u?tkKeiyakuId="+keiyakuId.toPlainString();
    }
    private static List<Map<String, Object>> toPlantJsonList(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            list.add(toPlantJson(row));
        }
        return list;
    }

    private static Map<String, Object> toPlantJson(Map<String, Object> row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plantId", asPlainString(row.get("PLANT_ID")));
        m.put("nonyusakiId", asPlainString(row.get("NONYUSAKI_ID")));
        m.put("supportId", asPlainString(row.get("SUPPORT_ID")));
        m.put("plantNk", asPlainString(row.get("PLANT_NK")));
        m.put("nonyuDt", asPlainString(row.get("NONYU_DT")));
        m.put("hosyusyusokuDt", asPlainString(row.get("HOSYUSYUSOKU_DT")));
        Object youbiObj = row.get("SYSTEMKADOYOUBI");
        String youbiCode = youbiObj == null ? "" : youbiObj.toString().trim();
        m.put("systemkadoyoubi", SYSTEMKADOYOUBI_MAP.getOrDefault(youbiCode, ""));
        m.put("systemkadonissu", asPlainString(row.get("SYSTEMKADONISSU")));
        m.put("systemkadojikan", asPlainString(row.get("SYSTEMKADOJIKAN")));
        return m;
    }

    private static List<Map<String, Object>> toMitsumoriJsonList(List<Mcm2001uRowDto> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>(rows.size());
        for (Mcm2001uRowDto row : rows) {
            list.add(toMitsumoriJson(row));
        }
        return list;
    }

    private static Map<String, Object> toMitsumoriJson(Mcm2001uRowDto row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plantId", row.getPlantId() != null ? row.getPlantId().toPlainString() : "");
        m.put("nonyusakiId", row.getNonyusakiId() != null ? row.getNonyusakiId().toPlainString() : "");
        m.put("tmKeiyakujikanId", row.getTmKeiyakujikanId() != null ? row.getTmKeiyakujikanId().toPlainString() : "");
        m.put("tkaTkKeiyakuId", row.getTkaTkKeiyakuId() != null ? row.getTkaTkKeiyakuId().toPlainString() : null);
        m.put("checkbox", row.getCheckbox());
        m.put("torihikisakiNk", row.getTorihikisakiNk() != null ? row.getTorihikisakiNk() : "");
        m.put("mitsumoriDt", row.getMitsumoriDt() != null ? MITSUMORI_DT_FORMAT.format(row.getMitsumoriDt()) : "");
        m.put("tmIraiNo", row.getTmIraiNo());
        m.put("tkaKeiyakuNo", row.getTkaKeiyakuNo());
        m.put("keiyakujikantai", row.getKeiyakujikantai() != null ? row.getKeiyakujikantai() : "");
        m.put("hosyuhoho", row.getHosyuhoho() != null ? row.getHosyuhoho() : "");
        m.put("tenkenumu", row.getTenkenumu() != null ? row.getTenkenumu() : "");
        m.put("tenkenkanoyobi", row.getTenkenkanoyobi() != null ? row.getTenkenkanoyobi() : "");
        m.put("yakantaioumu", row.getYakantaioumu() != null ? row.getYakantaioumu() : "");
        return m;
    }

    private static String asPlainString(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof BigDecimal bd) {
            return bd.toPlainString();
        }
        return value.toString();
    }

    private static BigDecimal decimalId(Object value) {
        return value == null ? null : new BigDecimal(value.toString());
    }

    private static boolean same(BigDecimal a,BigDecimal b){return a!=null&&b!=null&&a.compareTo(b)==0;}
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public String dataAccessFailure(org.springframework.dao.DataAccessException e, RedirectAttributes ra) {
        log.error("MCM2001U data access failed",e);
        ra.addFlashAttribute("errors",List.of("画面の情報を取得できませんでした。再検索してから、もう一度操作してください。"));
        return "redirect:/mcm2004u";
    }
    private static boolean containsId(List<Map<String,Object>> rows,String key,BigDecimal id) {
        return id!=null&&rows!=null&&rows.stream().anyMatch(r->r.get(key)!=null&&same(id,new BigDecimal(r.get(key).toString())));
    }
    private static boolean containsPlant(List<Map<String,Object>> rows,BigDecimal plant,BigDecimal nonyu) {
        return rows!=null&&rows.stream().anyMatch(r->containsId(List.of(r),"PLANT_ID",plant)&&containsId(List.of(r),"NONYUSAKI_ID",nonyu));
    }
    @Override protected String getScreenTitle(){return "保守見積作成検索";}
    @Override protected String getFunctionId(){return "MCM2001U";}
}
