package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jakarta.servlet.http.HttpSession;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.dto.Mcm1001uNonyusakiDto;
import com.daifuku.mcm.dto.Mcm1001uPlantDto;
import com.daifuku.mcm.form.Mcm1001uForm;
import com.daifuku.mcm.service.Mcm1001uService;

/** 取引先見積依頼作成検索。子画面から戻った場合は検索時の条件・結果を復元する。 */
@Controller
@RequestMapping("/mcm1001u")
public class Mcm1001uController extends BaseController {
    private static final String PREFIX = "mcm1001u.";
    private static final String PLANT_CACHE = PREFIX + "plantCache";
    private static final int INITIAL_PRELOAD_CUSTOMERS = 30;
    private static final int SMALL_RESULT_EAGER_LIMIT = 40;
    private static final int MAX_BATCH_CUSTOMERS = 40;
    /** 「戻る」の遷移先（VB の画面遷移履歴の直前画面）。未設定時は MCM1003U。 */
    static final String RETURN_URL = PREFIX + "returnUrl";
    /** 「戻る」で MCM1002U 画面1へ戻る場合に再表示する画面1の入力内容・連携情報。 */
    static final String RESUME_SCREEN1_FORM = PREFIX + "resumeScreen1Form";
    static final String RESUME_DELIVERY = PREFIX + "resumeDelivery";
    private static final Map<String, String> SYSTEMKADOYOUBI_MAP = Map.of(
            "1", "日", "2", "月", "3", "火", "4", "水", "5", "木", "6", "金", "7", "土");

    private final Mcm1001uService service;
    public Mcm1001uController(Mcm1001uService service) { this.service = service; }

    @GetMapping
    public String index(@RequestParam(defaultValue = "false") boolean fresh, Model model, HttpSession session) {
        if (fresh) {
            session.removeAttribute(PREFIX + "form");
            session.removeAttribute(RETURN_URL);
            session.removeAttribute(RESUME_SCREEN1_FORM);
            session.removeAttribute(RESUME_DELIVERY);
            clearResults(session);
        }
        Object returnUrl = session.getAttribute(RETURN_URL);
        model.addAttribute("returnUrl", returnUrl instanceof String url ? url : "/mcm1003u");
        Object form = session.getAttribute(PREFIX + "form");
        if (!model.containsAttribute("form")) model.addAttribute("form", form != null ? form : new Mcm1001uForm());
        for (String key : List.of("nonyusakiList", "plantList")) {
            Object rows = session.getAttribute(PREFIX + key);
            if (!model.containsAttribute(key)) model.addAttribute(key, rows != null ? rows : List.of());
        }
        Map<String, Object> initialPlantsMap = new LinkedHashMap<>();
        synchronized (session) {
            Object rawCache = session.getAttribute(PLANT_CACHE);
            if (rawCache instanceof Map<?, ?> cache) {
                for (Map.Entry<?, ?> entry : cache.entrySet()) {
                    if (entry.getKey() == null) continue;
                    @SuppressWarnings("unchecked")
                    List<Mcm1001uPlantDto> list = entry.getValue() instanceof List<?> l
                            ? (List<Mcm1001uPlantDto>) l
                            : List.of();
                    initialPlantsMap.put(entry.getKey().toString(), toPlantJsonList(list));
                }
            }
        }
        model.addAttribute("initialPlantsMap", initialPlantsMap.isEmpty() ? null : initialPlantsMap);
        // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId を設定する（共通仕様1.1章）
        setCommonAttributes(model, session);
        return "mcm1001u/index";
    }

    @PostMapping("/search")
    public String search(@ModelAttribute("form") Mcm1001uForm form, RedirectAttributes ra, HttpSession session) {
        session.setAttribute(PREFIX + "form", form);
        clearResults(session);
        List<String> errors = service.validate(form.getNonyusakiCd(), form.getSupportId(),
                form.getNonyusakiNk(), form.getPlantNk(), form.getEtc());
        if (!errors.isEmpty()) {
            ra.addFlashAttribute("errors", errors);
            return "redirect:/mcm1001u";
        }
        try {
            var nonyusakiList = service.searchNonyusaki(form.getNonyusakiCd(), form.getSupportId(),
                    form.getNonyusakiNk(), form.getPlantNk(), form.getEtc());
            List<Mcm1001uPlantDto> plantList = List.of();
            Map<String, List<Mcm1001uPlantDto>> plantCache = new LinkedHashMap<>();
            if (!nonyusakiList.isEmpty()) {
                int preloadLimit = (nonyusakiList.size() <= SMALL_RESULT_EAGER_LIMIT)
                        ? nonyusakiList.size()
                        : INITIAL_PRELOAD_CUSTOMERS;
                List<BigDecimal> preloadIds = new ArrayList<>(preloadLimit);
                for (int i = 0; i < preloadLimit; i++) {
                    BigDecimal id = nonyusakiList.get(i).getNonyusakiId();
                    if (id != null) {
                        preloadIds.add(id);
                        plantCache.put(idKey(id), new ArrayList<>());
                    }
                }
                if (!preloadIds.isEmpty()) {
                    List<Mcm1001uPlantDto> preloaded = service.searchPlantsForNonyusakis(
                            form.getSupportId(), form.getPlantNk(), preloadIds);
                    for (Mcm1001uPlantDto p : preloaded) {
                        if (p.getNonyusakiId() == null) continue;
                        plantCache.computeIfAbsent(idKey(p.getNonyusakiId()), ignored -> new ArrayList<>()).add(p);
                    }
                }
                BigDecimal firstId = nonyusakiList.get(0).getNonyusakiId();
                if (firstId != null) {
                    plantList = plantCache.getOrDefault(idKey(firstId), List.of());
                }
            }
            session.setAttribute(PREFIX + "nonyusakiList", nonyusakiList);
            session.setAttribute(PREFIX + "plantList", plantList);
            session.setAttribute(PLANT_CACHE, plantCache);
            if (nonyusakiList.isEmpty()) ra.addFlashAttribute("errors", List.of("検索結果が1件も存在しません。"));
        } catch (DataAccessException error) {
            logger.warn("MCM1001U 検索を中断", error);
            ra.addFlashAttribute("errors", List.of("処理中にエラーが発生しました。再度検索してから操作してください。"));
        }
        return "redirect:/mcm1001u";
    }

    @GetMapping("/plant")
    @ResponseBody
    public List<Mcm1001uPlantDto> getPlant(@RequestParam BigDecimal nonyusakiId) {
        return service.getPlantByNonyusakiId(nonyusakiId);
    }

    /**
     * 選択納入先に紐づくプラント一覧（検索条件維持）をJSON返却する。
     */
    @GetMapping("/api/plants")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> apiPlants(
            @RequestParam BigDecimal nonyusakiId,
            HttpSession session) {
        List<Mcm1001uNonyusakiDto> nonyusakiList;
        Mcm1001uForm form;
        Map<String, List<Mcm1001uPlantDto>> plantCache;

        synchronized (session) {
            nonyusakiList = getNonyusakiList(session);
            if (!containsNonyusaki(nonyusakiList, nonyusakiId)) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("error", "納入先を選択し直してください。"));
            }
            Object rawForm = session.getAttribute(PREFIX + "form");
            form = rawForm instanceof Mcm1001uForm f ? f : new Mcm1001uForm();
            plantCache = getOrCreatePlantCache(session);
            List<Mcm1001uPlantDto> cached = plantCache.get(idKey(nonyusakiId));
            if (cached != null) {
                return ResponseEntity.ok(buildPlantsResponse(nonyusakiId, cached));
            }
        }

        List<Mcm1001uPlantDto> loaded;
        try {
            loaded = service.searchPlantForNonyusaki(
                    form.getNonyusakiCd(), form.getSupportId(),
                    form.getNonyusakiNk(), form.getPlantNk(), form.getEtc(),
                    nonyusakiId);
        } catch (DataAccessException error) {
            logger.warn("MCM1001U プラント取得を中断", error);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "処理中にエラーが発生しました。再度検索してから操作してください。"));
        }

        synchronized (session) {
            getOrCreatePlantCache(session).put(idKey(nonyusakiId), loaded);
        }
        return ResponseEntity.ok(buildPlantsResponse(nonyusakiId, loaded));
    }

    /**
     * 可視範囲の納入先ID群に紐づくプラント一覧を一括取得してJSON返却する（スクロール先読み用）。
     */
    @GetMapping("/api/plants/batch")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> apiPlantsBatch(
            @RequestParam(value = "nonyusakiIds", required = false) List<BigDecimal> nonyusakiIds,
            HttpSession session) {
        if (nonyusakiIds == null || nonyusakiIds.isEmpty()) {
            return ResponseEntity.ok(Map.of("plantsByNonyusaki", Map.of()));
        }

        List<BigDecimal> validIds = new ArrayList<>();
        List<BigDecimal> missingIds = new ArrayList<>();
        Mcm1001uForm form;
        Map<String, List<Mcm1001uPlantDto>> outDtoMap = new LinkedHashMap<>();

        synchronized (session) {
            List<Mcm1001uNonyusakiDto> nonyusakiList = getNonyusakiList(session);
            Set<String> validKeySet = new HashSet<>(nonyusakiList.size() * 2);
            for (Mcm1001uNonyusakiDto dto : nonyusakiList) {
                if (dto != null && dto.getNonyusakiId() != null) {
                    validKeySet.add(idKey(dto.getNonyusakiId()));
                }
            }
            Object rawForm = session.getAttribute(PREFIX + "form");
            form = rawForm instanceof Mcm1001uForm f ? f : new Mcm1001uForm();
            Map<String, List<Mcm1001uPlantDto>> plantCache = getOrCreatePlantCache(session);
            Set<String> seen = new HashSet<>();
            for (BigDecimal id : nonyusakiIds) {
                if (id == null) continue;
                String key = idKey(id);
                if (!validKeySet.contains(key) || !seen.add(key)) continue;
                validIds.add(id);
                List<Mcm1001uPlantDto> cached = plantCache.get(key);
                if (cached != null) {
                    outDtoMap.put(key, cached);
                } else {
                    missingIds.add(id);
                }
                if (validIds.size() >= MAX_BATCH_CUSTOMERS) break;
            }
        }

        if (validIds.isEmpty()) {
            return ResponseEntity.ok(Map.of("plantsByNonyusaki", Map.of()));
        }

        if (!missingIds.isEmpty()) {
            Map<String, List<Mcm1001uPlantDto>> loadedMap = new LinkedHashMap<>();
            for (BigDecimal id : missingIds) {
                loadedMap.put(idKey(id), new ArrayList<>());
            }
            try {
                List<Mcm1001uPlantDto> loaded = service.searchPlantsForNonyusakis(
                        form.getSupportId(), form.getPlantNk(), missingIds);
                for (Mcm1001uPlantDto p : loaded) {
                    if (p.getNonyusakiId() == null) continue;
                    loadedMap.computeIfAbsent(idKey(p.getNonyusakiId()), ignored -> new ArrayList<>()).add(p);
                }
            } catch (DataAccessException error) {
                logger.warn("MCM1001U プラント一括先読み取得を中断", error);
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body(Map.of("error", "処理中にエラーが発生しました。"));
            }
            synchronized (session) {
                Map<String, List<Mcm1001uPlantDto>> plantCache = getOrCreatePlantCache(session);
                for (Map.Entry<String, List<Mcm1001uPlantDto>> e : loadedMap.entrySet()) {
                    plantCache.put(e.getKey(), e.getValue());
                    outDtoMap.put(e.getKey(), e.getValue());
                }
            }
        }

        Map<String, Object> plantsByNonyusaki = new LinkedHashMap<>();
        for (BigDecimal id : validIds) {
            String key = idKey(id);
            plantsByNonyusaki.put(key, toPlantJsonList(outDtoMap.get(key)));
        }
        return ResponseEntity.ok(Map.of("plantsByNonyusaki", plantsByNonyusaki));
    }

    @SuppressWarnings("unchecked")
    private static List<Mcm1001uNonyusakiDto> getNonyusakiList(HttpSession session) {
        Object raw = session.getAttribute(PREFIX + "nonyusakiList");
        return raw instanceof List<?> list ? (List<Mcm1001uNonyusakiDto>) list : List.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<Mcm1001uPlantDto>> getOrCreatePlantCache(HttpSession session) {
        Object raw = session.getAttribute(PLANT_CACHE);
        if (raw instanceof Map<?, ?> map) {
            return (Map<String, List<Mcm1001uPlantDto>>) map;
        }
        Map<String, List<Mcm1001uPlantDto>> created = new LinkedHashMap<>();
        session.setAttribute(PLANT_CACHE, created);
        return created;
    }

    private static boolean containsNonyusaki(List<Mcm1001uNonyusakiDto> list, BigDecimal nonyusakiId) {
        if (list == null || nonyusakiId == null) {
            return false;
        }
        for (Mcm1001uNonyusakiDto dto : list) {
            if (dto != null && dto.getNonyusakiId() != null
                    && dto.getNonyusakiId().compareTo(nonyusakiId) == 0) {
                return true;
            }
        }
        return false;
    }

    private static String idKey(BigDecimal id) {
        if (id == null) {
            return "";
        }
        if (id.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        return id.stripTrailingZeros().toPlainString();
    }

    private static Map<String, Object> buildPlantsResponse(BigDecimal nonyusakiId, List<Mcm1001uPlantDto> plants) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nonyusakiId", nonyusakiId.toPlainString());
        body.put("plants", toPlantJsonList(plants));
        return body;
    }

    private static List<Map<String, Object>> toPlantJsonList(List<Mcm1001uPlantDto> plants) {
        if (plants == null || plants.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>(plants.size());
        for (Mcm1001uPlantDto p : plants) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("plantId", p.getPlantId() != null ? p.getPlantId().toPlainString() : "");
            m.put("nonyusakiId", p.getNonyusakiId() != null ? p.getNonyusakiId().toPlainString() : "");
            m.put("nonyusakiCd", p.getNonyusakiCd() != null ? p.getNonyusakiCd() : "");
            m.put("nonyusakiNk", p.getNonyusakiNk() != null ? p.getNonyusakiNk() : "");
            m.put("supportId", p.getSupportId() != null ? p.getSupportId() : "");
            m.put("plantNk", p.getPlantNk() != null ? p.getPlantNk() : "");
            m.put("nonyuDt", p.getNonyuDt() != null ? p.getNonyuDt() : "");
            m.put("hosyusyusokuDt", p.getHosyusyusokuDt() != null ? p.getHosyusyusokuDt() : "");
            String youbiCode = p.getSystemkadoyoubi() == null ? "" : p.getSystemkadoyoubi().trim();
            m.put("systemkadoyoubi", SYSTEMKADOYOUBI_MAP.getOrDefault(youbiCode, ""));
            m.put("systemkadonissu", p.getSystemkadonissu() != null ? p.getSystemkadonissu().toPlainString() : "");
            m.put("systemkadojikan", p.getSystemkadojikan() != null ? p.getSystemkadojikan().toPlainString() : "");
            list.add(m);
        }
        return list;
    }

    private void clearResults(HttpSession session) {
        session.setAttribute(PREFIX + "nonyusakiList", List.of());
        session.setAttribute(PREFIX + "plantList", List.of());
        session.removeAttribute(PLANT_CACHE);
    }
    @Override protected String getScreenTitle() { return "取引先見積依頼作成検索"; }
    @Override protected String getFunctionId() { return "MCM1001U"; }
}
