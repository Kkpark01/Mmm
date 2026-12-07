package com.daifuku.mcm.service;

import com.daifuku.mcm.dto.Mcm2001uDeliveryDto;
import com.daifuku.mcm.dto.Mcm2001uRowDto;
import com.daifuku.mcm.form.Mcm2001uForm;
import com.daifuku.mcm.repository.Mcm2001uJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 【変換元】Mcm2001uScreen.vb
 *   MCM2001U カスタマー見積検索 サービス
 *   VB.NET → Java変換
 *
 *   画面ロジック:
 *     Screen_Load → searchByDelivery()
 *     SEARCHButton_Click → searchByForm()
 *     SENTEIButton_Click → sentei()
 */
@Service
public class Mcm2001uService {

    private static final Logger log = LoggerFactory.getLogger(Mcm2001uService.class);

    private static final int INITIAL_PRELOAD_CUSTOMERS = 25;
    private static final int SMALL_RESULT_EAGER_LIMIT = 30;
    private static final int MAX_PREFETCH_CUSTOMERS = 30;
    private static final int MAX_PREFETCH_PLANTS = 60;

    private final Mcm2001uJdbcRepository jdbcRepository;

    public Mcm2001uService(Mcm2001uJdbcRepository jdbcRepository) {
        this.jdbcRepository = jdbcRepository;
    }

    // ================================================================
    //  検索結果格納用の内部クラス
    // ================================================================

    /**
     * 3グリッド分の検索結果を一括で返すための結果クラス
     *
     * 【変換元】VB.NETでは3つのDataTableをDataSet内に保持していたが、
     *   Java版では1つの結果オブジェクトに集約
     */
    public static class SearchResult {
        private List<Map<String, Object>> nonyusakiList = Collections.emptyList();
        private volatile List<Map<String, Object>> plantList = Collections.emptyList();
        private volatile List<Mcm2001uRowDto> mitsumoriList = Collections.emptyList();
        private boolean lazyLoad;
        private final Map<String, List<Map<String, Object>>> plantsByNonyusaki = new LinkedHashMap<>();
        private final Map<String, List<Mcm2001uRowDto>> mitsumoriByPlant = new LinkedHashMap<>();
        private List<String> errors = new ArrayList<>();

        private static String idKey(BigDecimal id) {
            if (id == null) {
                return "";
            }
            if (id.compareTo(BigDecimal.ZERO) == 0) {
                return "0";
            }
            return id.stripTrailingZeros().toPlainString();
        }

        public List<Map<String, Object>> getNonyusakiList() { return nonyusakiList; }
        public void setNonyusakiList(List<Map<String, Object>> v) { this.nonyusakiList = v; }
        public List<Map<String, Object>> getPlantList() { return plantList; }
        public void setPlantList(List<Map<String, Object>> v) { this.plantList = v; }
        public List<Mcm2001uRowDto> getMitsumoriList() { return mitsumoriList; }
        public void setMitsumoriList(List<Mcm2001uRowDto> v) { this.mitsumoriList = v; }
        public boolean isLazyLoad() { return lazyLoad; }
        public void setLazyLoad(boolean v) { this.lazyLoad = v; }

        public synchronized List<Map<String, Object>> getCachedPlants(BigDecimal nonyusakiId) {
            return plantsByNonyusaki.get(idKey(nonyusakiId));
        }

        public synchronized void putPlants(BigDecimal nonyusakiId, List<Map<String, Object>> rows) {
            List<Map<String, Object>> entry = rows == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(rows));
            plantsByNonyusaki.put(idKey(nonyusakiId), entry);
            rebuildPlantList();
        }

        public synchronized void putPlantsBatch(Map<BigDecimal, List<Map<String, Object>>> batch) {
            if (batch == null || batch.isEmpty()) {
                return;
            }
            for (Map.Entry<BigDecimal, List<Map<String, Object>>> e : batch.entrySet()) {
                if (e.getKey() == null) continue;
                List<Map<String, Object>> entry = e.getValue() == null
                        ? Collections.emptyList()
                        : Collections.unmodifiableList(new ArrayList<>(e.getValue()));
                plantsByNonyusaki.put(idKey(e.getKey()), entry);
            }
            rebuildPlantList();
        }

        private void rebuildPlantList() {
            List<Map<String, Object>> flat = new ArrayList<>();
            for (List<Map<String, Object>> list : plantsByNonyusaki.values()) {
                flat.addAll(list);
            }
            this.plantList = Collections.unmodifiableList(flat);
        }

        public synchronized Map<String, List<Map<String, Object>>> snapshotPlantsByNonyusaki() {
            return new LinkedHashMap<>(plantsByNonyusaki);
        }

        public synchronized List<Mcm2001uRowDto> getCachedMitsumori(BigDecimal plantId) {
            return mitsumoriByPlant.get(idKey(plantId));
        }

        public synchronized void putMitsumori(BigDecimal plantId, List<Mcm2001uRowDto> rows) {
            List<Mcm2001uRowDto> entry = rows == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(rows));
            mitsumoriByPlant.put(idKey(plantId), entry);
            rebuildMitsumoriList();
        }

        public synchronized void putMitsumoriBatch(Map<BigDecimal, List<Mcm2001uRowDto>> batch) {
            if (batch == null || batch.isEmpty()) {
                return;
            }
            for (Map.Entry<BigDecimal, List<Mcm2001uRowDto>> e : batch.entrySet()) {
                if (e.getKey() == null) continue;
                List<Mcm2001uRowDto> entry = e.getValue() == null
                        ? Collections.emptyList()
                        : Collections.unmodifiableList(new ArrayList<>(e.getValue()));
                mitsumoriByPlant.put(idKey(e.getKey()), entry);
            }
            rebuildMitsumoriList();
        }

        private void rebuildMitsumoriList() {
            List<Mcm2001uRowDto> flat = new ArrayList<>();
            for (List<Mcm2001uRowDto> list : mitsumoriByPlant.values()) {
                flat.addAll(list);
            }
            this.mitsumoriList = Collections.unmodifiableList(flat);
        }

        public synchronized Map<String, List<Mcm2001uRowDto>> snapshotMitsumoriByPlant() {
            return new LinkedHashMap<>(mitsumoriByPlant);
        }

        public List<String> getErrors() { return errors; }
        public void addError(String msg) { this.errors.add(msg); }
        public boolean hasErrors() { return !errors.isEmpty(); }
    }

    // ================================================================
    //  Delivery経由の検索（Screen_Load時）
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - search()
     *   画面間遷移（MCM2003U等）からのdelivery経由検索
     *
     *   元コード:
     *     Dim tmKeiyakujikanID = Me.getUmKeiyakujikanId(delivery.UmKihonMitsumoriID)
     *     Me.MCM_MA_NONYUSAKITableAdapter.Fill(... delivery.NonyusakiID)
     *     Me.MCM_MA_PLANTTableAdapter.Fill(... delivery.PlantId)
     *     Me.MCM_TM_MITSUMORITableAdapter.Fill(... delivery.PlantId)
     *     If IsNotNull(tmKeiyakujikanID) Then
     *       For i = 0 To tmKeiyakujikanID.Length - 1
     *         mitsumoriRow.CHECKBOX = CHECKBOX_FLAG_ON
     *
     * @param delivery 呼び出し元画面からの受渡しデータ
     * @return 3グリッド分の検索結果（チェック済み）
     */
    public SearchResult searchByDelivery(Mcm2001uDeliveryDto delivery) {
        SearchResult result = new SearchResult();

        // 店舗基本見積IDから取引先見積契約時間IDを取得
        List<String> tmKeiyakujikanIds = Collections.emptyList();
        if (delivery.getUmKihonMitsumoriId() > 0) {
            tmKeiyakujikanIds = jdbcRepository.findUmKeiyakujikanIds(
                    delivery.getUmKihonMitsumoriId());
        }

        // プラントID指定で見積検索
        List<Mcm2001uRowDto> mitsumoriRows = jdbcRepository.searchMitsumoriByPlantId(
                BigDecimal.valueOf(delivery.getPlantId()));

        /*
         * 【変換元】Mcm2001uScreen.vb L56-65
         *   元コード: For i = 0 To tmKeiyakujikanID.Length - 1
         *             Dim mitsumoriRowList = Me.Mcm2001uDataSet.MCM_TM_MITSUMORI.Select(
         *               "TM_KEIYAKUJIKAN_ID=" & tmKeiyakujikanID(i))
         *             For Each mitsumoriRow ... mitsumoriRow.CHECKBOX = CHECKBOX_FLAG_ON
         */
        // チェックボックスON処理
        if (!tmKeiyakujikanIds.isEmpty() && mitsumoriRows != null) {
            for (Mcm2001uRowDto row : mitsumoriRows) {
                if (row.getTmKeiyakujikanId() != null
                        && tmKeiyakujikanIds.contains(
                                row.getTmKeiyakujikanId().toPlainString())) {
                    row.setCheckbox(1); // CHECKBOX_FLAG_ON
                }
            }
        }

        result.setMitsumoriList(mitsumoriRows != null ? mitsumoriRows : Collections.emptyList());

        result.setNonyusakiList(jdbcRepository.findNonyusakiById(BigDecimal.valueOf(delivery.getNonyusakiId())));
        result.setPlantList(jdbcRepository.findPlantById(BigDecimal.valueOf(delivery.getPlantId())));

        return result;
    }

    // ================================================================
    //  フォーム検索（検索ボタン押下時）
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - SEARCHButton_Click()
     *   検索ボタン押下時の処理
     *
     *   元コード:
     *     If IsNull(NONYUSAKI_CDTextBox.Text) And ... Then
     *       DisplayMessage(MSG_0001)
     *       Return
     *     End If
     *     Me.Fill(MCM_MA_NONYUSAKI, params)
     *     If nonyuCount = 0 Then DisplayMessage(MSG_0002)
     *     Me.Fill(MCM_MA_PLANT, params)
     *     Me.Fill(MCM_TM_MITSUMORI, params)
     *     リレーション設定
     *
     * @param form 検索フォーム（5条件）
     * @return 3グリッド分の検索結果（オンデマンドモード時は初期表示分のみ）
     */
    public SearchResult searchByForm(Mcm2001uForm form) {
        SearchResult result = new SearchResult();

        /*
         * 【変換元】L90-94
         *   元コード: If IsNull(NONYUSAKI_CDTextBox.Text) And ... Then
         *             MyBase.DisplayMessage(CPMessageConstant.MSG_0001)
         */
        // 全条件空白チェック
        if (form.isEmpty()) {
            result.addError("検索条件は、1項目以上選択して下さい。");
            return result;
        }

        // 納入先マスタ検索
        List<Map<String, Object>> nonyusakiList = jdbcRepository.searchNonyusaki(form);

        /*
         * 【変換元】L102-105
         *   元コード: If nonyuCount = 0 Then
         *             MyBase.DisplayMessage(CPMessageConstant.MSG_0002)
         */
        if (nonyusakiList.isEmpty()) {
            result.addError("検索結果が1件も存在しません。");
            return result;
        }
        result.setNonyusakiList(nonyusakiList);
        result.setLazyLoad(true);

        // 初期表示＋可視範囲（少数時は全件）を2本のバッチクエリで先読みし、クリック待ちを抑える
        int preloadLimit = (nonyusakiList.size() <= SMALL_RESULT_EAGER_LIMIT)
                ? nonyusakiList.size()
                : INITIAL_PRELOAD_CUSTOMERS;
        List<BigDecimal> preloadIds = new ArrayList<>(preloadLimit);
        for (int i = 0; i < preloadLimit; i++) {
            BigDecimal nId = decimalId(nonyusakiList.get(i).get("NONYUSAKI_ID"));
            if (nId != null) {
                preloadIds.add(nId);
            }
        }
        prefetchBatch(result, form, preloadIds);

        BigDecimal firstNonyusakiId = preloadIds.isEmpty() ? null : preloadIds.get(0);
        List<Map<String, Object>> initialPlants = firstNonyusakiId != null
                ? result.getCachedPlants(firstNonyusakiId)
                : Collections.emptyList();
        if (initialPlants == null) initialPlants = Collections.emptyList();
        List<Mcm2001uRowDto> initialMitsumori = Collections.emptyList();
        if (!initialPlants.isEmpty()) {
            BigDecimal firstPlantId = decimalId(initialPlants.get(0).get("PLANT_ID"));
            if (firstPlantId != null) {
                List<Mcm2001uRowDto> cachedM = result.getCachedMitsumori(firstPlantId);
                if (cachedM != null) initialMitsumori = cachedM;
            }
        }

        /*
         * 【変換元】L113-120 リレーション設定
         *   VB.NETではDataSetのリレーションで親子孫を連動表示していたが、
         *   Java(Web)版ではHTML上でJavaScript/API連動で親子孫連動を実現
         *   → サーバ側のリレーション設定は不要
         */

        log.info("MCM2001U 検索完了: 納入先={}件, 先読み納入先={}件, 初期プラント={}件, 初期見積={}件",
                nonyusakiList.size(), preloadIds.size(), initialPlants.size(), initialMitsumori.size());

        return result;
    }

    /**
     * 指定納入先ID群のプラントおよび配下プラントの見積を一括先読みしてキャッシュする
     */
    public void prefetchBatch(SearchResult searchResult, Mcm2001uForm form, List<BigDecimal> nonyusakiIds) {
        if (searchResult == null || !searchResult.isLazyLoad() || nonyusakiIds == null || nonyusakiIds.isEmpty()) {
            return;
        }
        List<BigDecimal> missingNonyusakiIds = new ArrayList<>();
        List<BigDecimal> requestedNonyusakiIds = new ArrayList<>();
        Set<String> seenN = new LinkedHashSet<>();
        for (BigDecimal nId : nonyusakiIds) {
            if (nId == null) continue;
            String key = SearchResult.idKey(nId);
            if (!seenN.add(key)) continue;
            if (requestedNonyusakiIds.size() >= MAX_PREFETCH_CUSTOMERS) break;
            requestedNonyusakiIds.add(nId);
            if (searchResult.getCachedPlants(nId) == null) {
                missingNonyusakiIds.add(nId);
            }
        }

        if (!missingNonyusakiIds.isEmpty()) {
            Map<BigDecimal, List<Map<String, Object>>> plantBatch = new LinkedHashMap<>();
            Map<String, BigDecimal> keyToId = new LinkedHashMap<>();
            for (BigDecimal nId : missingNonyusakiIds) {
                plantBatch.put(nId, new ArrayList<>());
                keyToId.put(SearchResult.idKey(nId), nId);
            }
            List<Map<String, Object>> loadedPlants = jdbcRepository.searchPlantsByNonyusakiIds(form, missingNonyusakiIds);
            for (Map<String, Object> row : loadedPlants) {
                BigDecimal nId = decimalId(row.get("NONYUSAKI_ID"));
                if (nId == null) continue;
                BigDecimal canonical = keyToId.getOrDefault(SearchResult.idKey(nId), nId);
                plantBatch.computeIfAbsent(canonical, ignored -> new ArrayList<>()).add(row);
            }
            searchResult.putPlantsBatch(plantBatch);
        }

        // 各納入先の先頭プラントを優先し、続けて残りのプラントの見積を一括先読み
        List<BigDecimal> prioritizedPlantIds = new ArrayList<>();
        List<BigDecimal> secondaryPlantIds = new ArrayList<>();
        Set<String> seenP = new LinkedHashSet<>();
        for (BigDecimal nId : requestedNonyusakiIds) {
            List<Map<String, Object>> plants = searchResult.getCachedPlants(nId);
            if (plants == null || plants.isEmpty()) continue;
            for (int i = 0; i < plants.size(); i++) {
                BigDecimal pId = decimalId(plants.get(i).get("PLANT_ID"));
                if (pId == null) continue;
                if (!seenP.add(SearchResult.idKey(pId))) continue;
                if (searchResult.getCachedMitsumori(pId) != null) continue;
                if (i == 0) prioritizedPlantIds.add(pId);
                else secondaryPlantIds.add(pId);
            }
        }
        List<BigDecimal> missingPlantIds = new ArrayList<>(Math.min(MAX_PREFETCH_PLANTS,
                prioritizedPlantIds.size() + secondaryPlantIds.size()));
        for (BigDecimal pId : prioritizedPlantIds) {
            if (missingPlantIds.size() >= MAX_PREFETCH_PLANTS) break;
            missingPlantIds.add(pId);
        }
        for (BigDecimal pId : secondaryPlantIds) {
            if (missingPlantIds.size() >= MAX_PREFETCH_PLANTS) break;
            missingPlantIds.add(pId);
        }

        if (!missingPlantIds.isEmpty()) {
            loadAndCacheMitsumoriBatch(searchResult, form, missingPlantIds);
        }
    }

    /**
     * 指定プラントID群の見積一覧をキャッシュまたは一括SQLで取得する
     */
    public Map<String, List<Mcm2001uRowDto>> getOrLoadMitsumoriForPlants(SearchResult searchResult,
                                                                         Mcm2001uForm form,
                                                                         List<BigDecimal> plantIds) {
        Map<String, List<Mcm2001uRowDto>> out = new LinkedHashMap<>();
        if (searchResult == null || plantIds == null || plantIds.isEmpty()) {
            return out;
        }
        if (!searchResult.isLazyLoad()) {
            for (BigDecimal pId : plantIds) {
                if (pId != null) {
                    out.put(SearchResult.idKey(pId), getOrLoadMitsumori(searchResult, form, pId));
                }
            }
            return out;
        }
        List<BigDecimal> missing = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (BigDecimal pId : plantIds) {
            if (pId == null) continue;
            String key = SearchResult.idKey(pId);
            if (!seen.add(key)) continue;
            List<Mcm2001uRowDto> cached = searchResult.getCachedMitsumori(pId);
            if (cached != null) {
                out.put(key, cached);
            } else {
                missing.add(pId);
            }
        }
        if (!missing.isEmpty()) {
            loadAndCacheMitsumoriBatch(searchResult, form, missing);
            for (BigDecimal pId : missing) {
                List<Mcm2001uRowDto> cached = searchResult.getCachedMitsumori(pId);
                out.put(SearchResult.idKey(pId), cached != null ? cached : Collections.emptyList());
            }
        }
        return out;
    }

    private void loadAndCacheMitsumoriBatch(SearchResult searchResult,
                                            Mcm2001uForm form,
                                            List<BigDecimal> missingPlantIds) {
        Map<BigDecimal, List<Mcm2001uRowDto>> mitsumoriBatch = new LinkedHashMap<>();
        Map<String, BigDecimal> keyToId = new LinkedHashMap<>();
        for (BigDecimal pId : missingPlantIds) {
            mitsumoriBatch.put(pId, new ArrayList<>());
            keyToId.put(SearchResult.idKey(pId), pId);
        }
        List<Mcm2001uRowDto> loaded = jdbcRepository.searchMitsumoriByPlantIds(form, missingPlantIds);
        for (Mcm2001uRowDto row : loaded) {
            BigDecimal pId = row.getPlantId();
            if (pId == null) continue;
            BigDecimal canonical = keyToId.getOrDefault(SearchResult.idKey(pId), pId);
            mitsumoriBatch.computeIfAbsent(canonical, ignored -> new ArrayList<>()).add(row);
        }
        searchResult.putMitsumoriBatch(mitsumoriBatch);
    }

    /**
     * 指定納入先ID配下のプラント一覧をキャッシュまたはDBから取得する
     */
    public List<Map<String, Object>> getOrLoadPlants(SearchResult searchResult,
                                                     Mcm2001uForm form,
                                                     BigDecimal nonyusakiId) {
        if (searchResult == null || nonyusakiId == null) {
            return Collections.emptyList();
        }
        if (!searchResult.isLazyLoad()) {
            List<Map<String, Object>> filtered = new ArrayList<>();
            for (Map<String, Object> row : searchResult.getPlantList()) {
                BigDecimal nId = decimalId(row.get("NONYUSAKI_ID"));
                if (nId != null && nId.compareTo(nonyusakiId) == 0) {
                    filtered.add(row);
                }
            }
            return filtered;
        }
        List<Map<String, Object>> cached = searchResult.getCachedPlants(nonyusakiId);
        if (cached != null) {
            return cached;
        }
        List<Map<String, Object>> loaded = jdbcRepository.searchPlant(form, nonyusakiId);
        searchResult.putPlants(nonyusakiId, loaded);
        return searchResult.getCachedPlants(nonyusakiId);
    }

    /**
     * 指定プラントID配下の取引先見積一覧をキャッシュまたはDBから取得する
     */
    public List<Mcm2001uRowDto> getOrLoadMitsumori(SearchResult searchResult,
                                                    Mcm2001uForm form,
                                                    BigDecimal plantId) {
        if (searchResult == null || plantId == null) {
            return Collections.emptyList();
        }
        if (!searchResult.isLazyLoad()) {
            List<Mcm2001uRowDto> filtered = new ArrayList<>();
            for (Mcm2001uRowDto row : searchResult.getMitsumoriList()) {
                if (row.getPlantId() != null && row.getPlantId().compareTo(plantId) == 0) {
                    filtered.add(row);
                }
            }
            return filtered;
        }
        List<Mcm2001uRowDto> cached = searchResult.getCachedMitsumori(plantId);
        if (cached != null) {
            return cached;
        }
        List<Mcm2001uRowDto> loaded = jdbcRepository.searchMitsumori(form, plantId);
        searchResult.putMitsumori(plantId, loaded);
        return searchResult.getCachedMitsumori(plantId);
    }

    // ================================================================
    //  選定処理（選定ボタン押下時）
    // ================================================================

    /**
     * 選定処理の結果を格納するクラス
     */
    public static class SenteiResult {
        private boolean success;
        private String errorMessage;
        // MCM2002Uへの遷移パラメータ
        private int nonyusakiId;
        private String nonyusakiCd;
        private String nonyusakiNk;
        private int plantId;
        private String plantNk;
        private String supportId;
        private String[] tmKeiyakujikanId;
        private int umKihonMitsumoriId;
        private int seniMotoKbn;

        public boolean isSuccess() { return success; }
        public void setSuccess(boolean v) { this.success = v; }
        public String getErrorMessage() { return errorMessage; }
        public void setErrorMessage(String v) { this.errorMessage = v; }
        public int getNonyusakiId() { return nonyusakiId; }
        public void setNonyusakiId(int v) { this.nonyusakiId = v; }
        public String getNonyusakiCd() { return nonyusakiCd; }
        public void setNonyusakiCd(String v) { this.nonyusakiCd = v; }
        public String getNonyusakiNk() { return nonyusakiNk; }
        public void setNonyusakiNk(String v) { this.nonyusakiNk = v; }
        public int getPlantId() { return plantId; }
        public void setPlantId(int v) { this.plantId = v; }
        public String getPlantNk() { return plantNk; }
        public void setPlantNk(String v) { this.plantNk = v; }
        public String getSupportId() { return supportId; }
        public void setSupportId(String v) { this.supportId = v; }
        public String[] getTmKeiyakujikanId() { return tmKeiyakujikanId; }
        public void setTmKeiyakujikanId(String[] v) { this.tmKeiyakujikanId = v; }
        public int getUmKihonMitsumoriId() { return umKihonMitsumoriId; }
        public void setUmKihonMitsumoriId(int v) { this.umKihonMitsumoriId = v; }
        public int getSeniMotoKbn() { return seniMotoKbn; }
        public void setSeniMotoKbn(int v) { this.seniMotoKbn = v; }
    }

    /**
     * 【変換元】Mcm2001uScreen.vb - SENTEIButton_Click()
     *   選定ボタン押下時の処理
     *
     *   元コード:
     *     1. 納入先テーブルにデータが存在しない場合 → MSG_0067
     *     2. チェック行を収集 → keiyakujikanId配列
     *     3. 重複チェック → MSG_0056
     *     4. 納入先/プラント情報 → MCM2002Uへのdelivery構築
     *     5. ForwardScreen(Mcm2002uScreen, delivery)
     *
     * @param rows           見積グリッドの全行（チェック状態含む）
     * @param selectedNonyusakiId  選択中の納入先ID
     * @param selectedPlantId      選択中のプラントID
     * @param nonyusakiList  納入先検索結果（グリッド1）
     * @param plantList      プラント検索結果（グリッド2）
     * @param delivery       元のdelivery（遷移元区分等・nullの場合あり）
     * @return 選定結果（成功時はMCM2002U遷移パラメータを含む）
     */
    public SenteiResult sentei(List<Mcm2001uRowDto> rows,
                                BigDecimal selectedNonyusakiId,
                                BigDecimal selectedPlantId,
                                List<Map<String, Object>> nonyusakiList,
                                List<Map<String, Object>> plantList,
                                Mcm2001uDeliveryDto delivery) {

        SenteiResult result = new SenteiResult();

        /*
         * 【変換元】L136-139
         *   元コード: If Me.MCM_MA_NONYUSAKIDataGridView.RowCount = 0 Then
         *             MyBase.DisplayMessage(CPMessageConstant.MSG_0067)
         */
        if (nonyusakiList == null || nonyusakiList.isEmpty()) {
            result.setErrorMessage("納入先情報が存在しません。");
            return result;
        }

        /*
         * 【変換元】L144-157
         *   元コード: For i = 0 To MCM_TM_MITSUMORIDataGridView.RowCount - 1
         *             If Cells(SENTAKU_MITSUMORI_CheckBox).Value = CHECKBOX_FLAG_ON Then
         *               ReDim Preserve keiyakujikanId(count)
         *               keiyakujikanId(count) = TM_KEIYAKUJIKAN_ID
         */
        // チェック行を収集
        List<String> checkedIds = new ArrayList<>();
        if (rows != null) {
            for (Mcm2001uRowDto row : rows) {
                if (row.getCheckbox() == 1 && row.getTmKeiyakujikanId() != null) {
                    checkedIds.add(row.getTmKeiyakujikanId().toPlainString());
                }
            }
        }

        /*
         * 【変換元】L160-172
         *   元コード: If checkFlg Then
         *             sql = "SELECT TMD.KIKIMEISAI_ID, TME.KOTAIKANRI_ID, COUNT(*) ..."
         *             If listCount > 1 Then
         *               MyBase.DisplayMessage(CPMessageConstant.MSG_0056)
         *               Return
         */
        // チェック行が存在する場合、重複チェック
        if (!checkedIds.isEmpty()) {
            boolean hasDuplicate = jdbcRepository.hasDuplicateKikimeisai(checkedIds);
            if (hasDuplicate) {
                result.setErrorMessage("個体管理情報が重複しています。");
                return result;
            }
        }

        /*
         * 【変換元】L180-190
         *   元コード: Dim nonyusakiId = CInt(MCM_MA_NONYUSAKIDataGridView.CurrentRow.Cells(...))
         *             Dim plantId = CInt(MCM_MA_PLANTDataGridView.CurrentRow.Cells(...))
         */
        // プラント選択チェック
        if (selectedPlantId == null) {
            result.setErrorMessage("プラント情報にデータが存在しません。");
            return result;
        }

        /*
         * 【変換元】L192-230
         *   元コード: 納入先情報取得 → プラント情報取得 → delivery構築
         *             newDelMcm2002u.NonyusakiID = nonyusakiId
         *             newDelMcm2002u.NonyusakiCD = nonyusakiCd ... etc
         *             ForwardScreen(Mcm2002uScreen, newDelMcm2002u)
         */
        // 納入先情報を検索結果から取得
        String nonyusakiCd = "";
        String nonyusakiNk = "";
        if (selectedNonyusakiId != null) {
            for (Map<String, Object> nRow : nonyusakiList) {
                BigDecimal nId = decimalId(nRow.get("NONYUSAKI_ID"));
                if (nId != null && nId.compareTo(selectedNonyusakiId) == 0) {
                    nonyusakiCd = (String) nRow.getOrDefault("NONYUSAKI_CD", "");
                    nonyusakiNk = (String) nRow.getOrDefault("NONYUSAKI_NK", "");
                    break;
                }
            }
        }

        // プラント情報を検索結果から取得
        String plantNk = "";
        String supportId = "";
        if (plantList != null) {
            for (Map<String, Object> pRow : plantList) {
                BigDecimal pId = decimalId(pRow.get("PLANT_ID"));
                if (pId != null && pId.compareTo(selectedPlantId) == 0) {
                    supportId = (String) pRow.getOrDefault("SUPPORT_ID", "");
                    Object pNk = pRow.get("PLANT_NK");
                    plantNk = pNk != null ? pNk.toString() : "";
                    break;
                }
            }
        }

        // 結果構築（MCM2002Uへの遷移パラメータ）
        result.setSuccess(true);
        result.setNonyusakiId(selectedNonyusakiId != null ? selectedNonyusakiId.intValue() : 0);
        result.setNonyusakiCd(nonyusakiCd);
        result.setNonyusakiNk(nonyusakiNk);
        result.setPlantId(selectedPlantId.intValue());
        result.setPlantNk(plantNk);
        result.setSupportId(supportId);
        result.setTmKeiyakujikanId(
                checkedIds.isEmpty() ? null : checkedIds.toArray(new String[0]));

        /*
         * 【変換元】L232-240
         *   元コード: If IsNotNull(delivery) Then
         *             newDelMcm2002u.UmKihonMitsumoriID = delivery.UmKihonMitsumoriID
         *             newDelMcm2002u.SeniMotoKbn = delivery.SeniMotoKbn
         *           Else
         *             newDelMcm2002u.SeniMotoKbn = Mcm2002uConstant.SENIMOTO_KBN_KENSAKU
         */
        if (delivery != null) {
            result.setUmKihonMitsumoriId(delivery.getUmKihonMitsumoriId());
            result.setSeniMotoKbn(delivery.getSeniMotoKbn());
        } else {
            // 検索画面から直接遷移の場合
            // TODO: Mcm2002uConstant.SENIMOTO_KBN_KENSAKU の値を設定
            result.setSeniMotoKbn(0);
        }

        log.info("MCM2001U 選定完了: 納入先ID={}, プラントID={}, チェック行数={}",
                result.getNonyusakiId(), result.getPlantId(), checkedIds.size());

        return result;
    }
    private static BigDecimal decimalId(Object value) { return value == null ? null : new BigDecimal(value.toString()); }
}
