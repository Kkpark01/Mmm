package com.daifuku.mcm.repository;

import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.dto.Mcm2001uRowDto;
import com.daifuku.mcm.form.Mcm2001uForm;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 【変換元】Mcm2001uDataSet.Designer.vb（TableAdapter群）
 *            + Mcm2001u_MCM_MA_NONYUSAKITableAdapter.xml
 *            + Mcm2001u_MCM_MA_PLANTTableAdapter.xml
 *            + Mcm2001u_MCM_TM_MITSUMORITableAdapter.xml
 *            + Mcm2001uScreen.vb - getUmKeiyakujikanId() / SENTEIButton_Click()内SQL
 *   MCM2001U カスタマー見積検索 JdbcRepository
 *   VB.NET → Java変換
 *
 *   動的SQL（5条件）× 3テーブル + ユーティリティクエリ2件
 *   Oracle → SQL Server変換済み
 */
@Repository
public class Mcm2001uJdbcRepository {

    private static final int IN_CHUNK_SIZE = 1000;

    private final NamedParameterJdbcTemplate jdbc;

    public Mcm2001uJdbcRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // =================================================================
    // コードマスタ変換（保守方法／点検有無／点検可能曜日／夜間対応有無）
    // 【変換元】McmHoshuhohoDataTable_Item.xml / McmTenkenumuDataTable_Item.xml
    //           McmTenkenKanoyobiDataTable_Item.xml / McmYakantaioumuDataTable_Item.xml
    //   VB版は MCM_TM_MITSUMORIDataGridView 上で DataGridViewComboBoxColumn
    //   （DataPropertyName=コード値／DisplayMember=VALUE）により、コード値を表示文字列に変換していた。
    //   Java版はグリッドをComboBox化していないため、Repositoryでコード値→表示文字列に変換する。
    // =================================================================
    private static final Map<String, String> HOSYUHOHO_MAP = mapOf(
            "F", "ｵﾝｻｲﾄ", "S", "ｾﾝﾄﾞﾊﾞｯｸ", "C", "ｺﾝﾃｯｸ製品",
            "H", "持ち帰り", "I", "ｽﾎﾟｯﾄ", "T", "TEL対応");
    private static final Map<String, String> TENKENUMU_MAP = mapOf(
            "0", "点検なし", "1", "点検あり");
    private static final Map<String, String> TENKENKANOYOBI_MAP = mapOf(
            "1", "月～金", "2", "月～土", "3", "月～日", "4", "土・日");
    private static final Map<String, String> YAKANTAIOUMU_MAP = mapOf(
            "0", "夜間対応なし", "1", "夜間対応あり");

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    /** コード値を表示文字列に変換する。マップに無いコード（null/空含む）はそのまま返す。 */
    private static String toDisplayValue(Map<String, String> map, String code) {
        if (code == null) {
            return null;
        }
        return map.getOrDefault(code, code);
    }

    public List<Map<String,Object>> findNonyusakiById(BigDecimal id) {
        return jdbc.queryForList("SELECT NONYUSAKI_ID, NONYUSAKI_CD, NONYUSAKI_NK, NONYUSAKIKANA_KN, NONYUSAKIEIMEI_EN, NONYUSAKIKOJO_NK, KYUNONYUSAKI_NK FROM MCM.MCM_MA_NONYUSAKI WHERE NONYUSAKI_ID=:id", new MapSqlParameterSource("id",id));
    }
    public List<Map<String,Object>> findPlantById(BigDecimal id) {
        return jdbc.queryForList("SELECT PLANT_ID, NONYUSAKI_ID, SUPPORT_ID, PLANT_NK, NONYU_DT, HOSYUSYUSOKU_DT, SYSTEMKADOYOUBI, SYSTEMKADONISSU, SYSTEMKADOJIKAN FROM MCM.MCM_MA_PLANT WHERE PLANT_ID=:id", new MapSqlParameterSource("id",id));
    }

    // ================================================================
    //  納入先検索
    // ================================================================

    /**
     * 【変換元】Mcm2001u_MCM_MA_NONYUSAKITableAdapter.xml
     *   納入先マスタ動的検索（5条件）
     *
     *   Oracle → SQL Server変換:
     *     INSTR(UPPER(A || ' ' || B), UPPER(:param)) > 0
     *     → CHARINDEX(UPPER(@param), UPPER(A + ' ' + B)) > 0
     *     || → +
     *     :param → @param
     */
    public List<Map<String, Object>> searchNonyusaki(Mcm2001uForm form) {
        StringBuilder sql = new StringBuilder();
        MapSqlParameterSource params = new MapSqlParameterSource();

        sql.append("SELECT ");
        sql.append("  MAA.NONYUSAKI_ID, ");
        sql.append("  MAA.NONYUSAKI_CD, ");
        sql.append("  MAA.NONYUSAKI_NK, ");
        sql.append("  MAA.NONYUSAKIKANA_KN, ");
        sql.append("  MAA.NONYUSAKIEIMEI_EN, ");
        sql.append("  MAA.NONYUSAKIKOJO_NK, ");
        sql.append("  MAA.KYUNONYUSAKI_NK ");
        sql.append("FROM MCM.MCM_MA_NONYUSAKI MAA ");
        sql.append("WHERE 1 = 1 ");

        /*
         * 【変換元】CONDITION[0] SUFFIX="%"
         *   元コード: MAA.NONYUSAKI_CD LIKE :{0}
         */
        // 【VB版準拠】以下の文字列検索は Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
        if (isNotBlank(form.getNonyusakiCd())) {
            sql.append("AND MAA.NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :nonyusakiCd ");
            params.addValue("nonyusakiCd", SearchSqlUtils.likeLiteralBracket(form.getNonyusakiCd()) + "%");
        }

        /*
         * 【変換元】CONDITION[1]
         *   元コード: INSTR(UPPER(MAA.NONYUSAKI_NK || ' ' || MAA.KYUNONYUSAKI_NK
         *             || ' ' || MAA.NONYUSAKIKOJO_NK || ' ' || MAA.NONYUSAKIKANA_KN
         *             || ' ' || MAA.NONYUSAKIEIMEI_EN), UPPER(:{1})) > 0
         */
        if (isNotBlank(form.getNonyusakiNk())) {
            sql.append("AND CHARINDEX(UPPER(:nonyusakiNk), ");
            sql.append("  UPPER(ISNULL(MAA.NONYUSAKI_NK,'') + ' ' + ISNULL(MAA.KYUNONYUSAKI_NK,'') ");
            sql.append("  + ' ' + ISNULL(MAA.NONYUSAKIKOJO_NK,'') + ' ' + ISNULL(MAA.NONYUSAKIKANA_KN,'') ");
            sql.append("  + ' ' + ISNULL(MAA.NONYUSAKIEIMEI_EN,'')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.addValue("nonyusakiNk", form.getNonyusakiNk());
        }

        /*
         * 【変換元】CONDITION[2]
         *   元コード: INSTR(UPPER(MAA.YUBIN_NO || ' ' || MAA.JUSYO1_NK || ... || MAA.BIKO),
         *             UPPER(:{2})) > 0
         */
        if (isNotBlank(form.getEtc())) {
            sql.append("AND CHARINDEX(UPPER(:etc), ");
            sql.append("  UPPER(ISNULL(MAA.YUBIN_NO,'') + ' ' + ISNULL(MAA.JUSYO1_NK,'') ");
            sql.append("  + ' ' + ISNULL(MAA.JUSYO2_NK,'') + ' ' + ISNULL(MAA.KUNI_NK,'') ");
            sql.append("  + ' ' + ISNULL(MAA.TEL_NO,'') + ' ' + ISNULL(MAA.FAX_NO,'') ");
            sql.append("  + ' ' + ISNULL(MAA.BIKO,'')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.addValue("etc", form.getEtc());
        }

        /*
         * 【変換元】CONDITION[3] SUFFIX="%"
         *   元コード: EXISTS (SELECT * FROM MCM_MA_PLANT MAB
         *             WHERE MAB.NONYUSAKI_ID = MAA.NONYUSAKI_ID AND MAB.SUPPORT_ID LIKE :{3})
         */
        if (isNotBlank(form.getSupportId())) {
            sql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_PLANT MAB ");
            sql.append("  WHERE MAB.NONYUSAKI_ID = MAA.NONYUSAKI_ID ");
            sql.append("  AND MAB.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :supportId) ");
            params.addValue("supportId", SearchSqlUtils.likeLiteralBracket(form.getSupportId()) + "%");
        }

        /*
         * 【変換元】CONDITION[4] PREFIX="%" SUFFIX="%"
         *   元コード: EXISTS (SELECT * FROM MCM_MA_PLANT MAB
         *             WHERE MAB.NONYUSAKI_ID = MAA.NONYUSAKI_ID
         *             AND UPPER(MAB.PLANT_NK) LIKE UPPER(:{4}))
         */
        if (isNotBlank(form.getPlantNk())) {
            sql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_PLANT MAB ");
            sql.append("  WHERE MAB.NONYUSAKI_ID = MAA.NONYUSAKI_ID ");
            sql.append("  AND UPPER(MAB.PLANT_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:plantNk)) ");
            params.addValue("plantNk", "%" + SearchSqlUtils.likeLiteralBracket(form.getPlantNk()) + "%");
        }

        sql.append("ORDER BY MAA.NONYUSAKI_ID ");

        return jdbc.queryForList(sql.toString(), params);
    }

    // ================================================================
    //  プラント検索
    // ================================================================

    /**
     * 【変換元】Mcm2001u_MCM_MA_PLANTTableAdapter.xml
     *   プラントマスタ動的検索（5条件・EXISTS副問合せ）
     *
     *   Oracle → SQL Server変換:
     *     INSTR → CHARINDEX、|| → +、:param → :param (Named)
     */
    public List<Map<String, Object>> searchPlant(Mcm2001uForm form) {
        return searchPlant(form, null);
    }

    /**
     * 納入先IDで絞り込んだプラントマスタ動的検索（オンデマンド子表読込用）
     */
    public List<Map<String, Object>> searchPlant(Mcm2001uForm form, BigDecimal nonyusakiId) {
        if (nonyusakiId != null) {
            return searchPlantsByNonyusakiIds(form, Collections.singletonList(nonyusakiId));
        }
        StringBuilder sql = new StringBuilder();
        MapSqlParameterSource params = new MapSqlParameterSource();

        sql.append("SELECT ");
        sql.append("  MAB.PLANT_ID, MAB.NONYUSAKI_ID, MAB.SUPPORT_ID, MAB.PLANT_NK, ");
        sql.append("  MAB.NONYUBUSYO_NK, MAB.NONYUTANTOSYA_NK, MAB.NONYUTEL_NO, ");
        sql.append("  MAB.NONYUFAX_NO, MAB.SYSTEMKADOJIKAN, MAB.SYSTEMKADONISSU, ");
        sql.append("  MAB.SYSTEMKADOYOUBI, MAB.NONYU_DT, MAB.TEKKYO_DT, ");
        sql.append("  MAB.HOSYUSYUSOKU_DT, MAB.BIKO, MAB.DTSRENKEI_FLG, ");
        sql.append("  MAB.CREATED_DT, MAB.CREATED_BY, MAB.LASTUPDATE_DT, MAB.LASTUPDATE_BY ");
        sql.append("FROM MCM.MCM_MA_PLANT MAB ");
        sql.append("WHERE 1 = 1 ");

        if (form != null) {
            // 【VB版準拠】以下の文字列検索は Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
            if (isNotBlank(form.getNonyusakiCd())) {
                sql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_NONYUSAKI MAA ");
                sql.append("  WHERE MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID ");
                sql.append("  AND MAA.NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :nonyusakiCd) ");
                params.addValue("nonyusakiCd", SearchSqlUtils.likeLiteralBracket(form.getNonyusakiCd()) + "%");
            }

            if (isNotBlank(form.getNonyusakiNk())) {
                sql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_NONYUSAKI MAA ");
                sql.append("  WHERE MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID ");
                sql.append("  AND CHARINDEX(UPPER(:nonyusakiNk), ");
                sql.append("    UPPER(ISNULL(MAA.NONYUSAKI_NK,'') + ' ' + ISNULL(MAA.KYUNONYUSAKI_NK,'') ");
                sql.append("    + ' ' + ISNULL(MAA.NONYUSAKIKOJO_NK,'') + ' ' + ISNULL(MAA.NONYUSAKIKANA_KN,'') ");
                sql.append("    + ' ' + ISNULL(MAA.NONYUSAKIEIMEI_EN,'')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0) ");
                params.addValue("nonyusakiNk", form.getNonyusakiNk());
            }

            if (isNotBlank(form.getEtc())) {
                sql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_NONYUSAKI MAA ");
                sql.append("  WHERE MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID ");
                sql.append("  AND CHARINDEX(UPPER(:etc), ");
                sql.append("    UPPER(ISNULL(MAA.YUBIN_NO,'') + ' ' + ISNULL(MAA.JUSYO1_NK,'') ");
                sql.append("    + ' ' + ISNULL(MAA.JUSYO2_NK,'') + ' ' + ISNULL(MAA.KUNI_NK,'') ");
                sql.append("    + ' ' + ISNULL(MAA.TEL_NO,'') + ' ' + ISNULL(MAA.FAX_NO,'') ");
                sql.append("    + ' ' + ISNULL(MAA.BIKO,'')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0) ");
                params.addValue("etc", form.getEtc());
            }

            if (isNotBlank(form.getSupportId())) {
                sql.append("AND MAB.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :supportId ");
                params.addValue("supportId", SearchSqlUtils.likeLiteralBracket(form.getSupportId()) + "%");
            }

            if (isNotBlank(form.getPlantNk())) {
                sql.append("AND UPPER(MAB.PLANT_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:plantNk) ");
                params.addValue("plantNk", "%" + SearchSqlUtils.likeLiteralBracket(form.getPlantNk()) + "%");
            }
        }

        sql.append("ORDER BY MAB.SUPPORT_ID ASC ");

        return jdbc.queryForList(sql.toString(), params);
    }

    /**
     * 複数納入先ID一括のプラントマスタ検索（可視範囲先読み・バッチ取得用）。
     * nonyusakiIds 自体が納入先側検索条件で絞り込み済みのため、納入先側の重複EXISTS(CHARINDEX)は省略する。
     */
    public List<Map<String, Object>> searchPlantsByNonyusakiIds(Mcm2001uForm form, Collection<BigDecimal> nonyusakiIds) {
        if (nonyusakiIds == null || nonyusakiIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<BigDecimal> distinctIds = new ArrayList<>(new LinkedHashSet<>(nonyusakiIds));
        distinctIds.removeIf(java.util.Objects::isNull);
        if (distinctIds.isEmpty()) {
            return Collections.emptyList();
        }

        StringBuilder filterSql = new StringBuilder();
        MapSqlParameterSource baseParams = new MapSqlParameterSource();
        if (form != null) {
            if (isNotBlank(form.getSupportId())) {
                filterSql.append("AND MAB.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :supportId ");
                baseParams.addValue("supportId", SearchSqlUtils.likeLiteralBracket(form.getSupportId()) + "%");
            }
            if (isNotBlank(form.getPlantNk())) {
                filterSql.append("AND UPPER(MAB.PLANT_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:plantNk) ");
                baseParams.addValue("plantNk", "%" + SearchSqlUtils.likeLiteralBracket(form.getPlantNk()) + "%");
            }
        }

        String selectSql =
                "SELECT " +
                "  MAB.PLANT_ID, MAB.NONYUSAKI_ID, MAB.SUPPORT_ID, MAB.PLANT_NK, " +
                "  MAB.NONYUBUSYO_NK, MAB.NONYUTANTOSYA_NK, MAB.NONYUTEL_NO, " +
                "  MAB.NONYUFAX_NO, MAB.SYSTEMKADOJIKAN, MAB.SYSTEMKADONISSU, " +
                "  MAB.SYSTEMKADOYOUBI, MAB.NONYU_DT, MAB.TEKKYO_DT, " +
                "  MAB.HOSYUSYUSOKU_DT, MAB.BIKO, MAB.DTSRENKEI_FLG, " +
                "  MAB.CREATED_DT, MAB.CREATED_BY, MAB.LASTUPDATE_DT, MAB.LASTUPDATE_BY " +
                "FROM MCM.MCM_MA_PLANT MAB " +
                "WHERE MAB.NONYUSAKI_ID IN (:nonyusakiIds) " +
                filterSql +
                "ORDER BY MAB.NONYUSAKI_ID ASC, MAB.SUPPORT_ID ASC";

        List<Map<String, Object>> result = new ArrayList<>();
        for (int from = 0; from < distinctIds.size(); from += IN_CHUNK_SIZE) {
            List<BigDecimal> sub = distinctIds.subList(from, Math.min(from + IN_CHUNK_SIZE, distinctIds.size()));
            MapSqlParameterSource params = new MapSqlParameterSource(baseParams.getValues());
            params.addValue("nonyusakiIds", sub);
            result.addAll(jdbc.queryForList(selectSql, params));
        }
        return result;
    }

    // ================================================================
    //  取引先見積検索（メイングリッド）
    // ================================================================

    /**
     * 【変換元】Mcm2001u_MCM_TM_MITSUMORITableAdapter.xml
     *   取引先見積 動的検索（6テーブル結合 + DISTINCT + 動的WHERE）
     *
     *   Oracle → SQL Server変換:
     *     NVL(a, b) → ISNULL(a, b)
     *     (+) → LEFT OUTER JOIN（XML元コードで変換済み）
     *     INSTR → CHARINDEX / || → +
     */
    public List<Mcm2001uRowDto> searchMitsumori(Mcm2001uForm form) {
        return searchMitsumori(form, null);
    }

    /**
     * プラントIDで絞り込んだ取引先見積動的検索（オンデマンド孫表読込用）
     */
    public List<Mcm2001uRowDto> searchMitsumori(Mcm2001uForm form, BigDecimal plantId) {
        if (plantId != null) {
            return searchMitsumoriByPlantIds(form, Collections.singletonList(plantId));
        }
        return executeMitsumoriQuery(form, null, false);
    }

    /**
     * 複数プラントID一括の取引先見積動的検索（先読み・バッチ取得用）
     */
    public List<Mcm2001uRowDto> searchMitsumoriByPlantIds(Mcm2001uForm form, Collection<BigDecimal> plantIds) {
        if (plantIds == null || plantIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<BigDecimal> distinctIds = new ArrayList<>(new LinkedHashSet<>(plantIds));
        distinctIds.removeIf(java.util.Objects::isNull);
        if (distinctIds.isEmpty()) {
            return Collections.emptyList();
        }
        return executeMitsumoriQuery(form, distinctIds, false);
    }

    private List<Mcm2001uRowDto> executeMitsumoriQuery(Mcm2001uForm form, List<BigDecimal> plantIds, boolean deliveryMode) {
        StringBuilder whereSql = new StringBuilder();
        MapSqlParameterSource baseParams = new MapSqlParameterSource();

        if (deliveryMode) {
            whereSql.append("WHERE TMB.JOTAI IN ('1', '2', '4') ");
        } else {
            whereSql.append("WHERE TMB.JOTAI IN ('1', '2') ");
        }

        if (!deliveryMode && form != null) {
            // 【VB版準拠】TMA.NONYUSAKI_ID と MAB.NONYUSAKI_ID が異なるレガシーデータにも対応するため、plantIds指定時も MAA.NONYUSAKI_ID = TMA.NONYUSAKI_ID の EXISTS 判定を維持する
            if (isNotBlank(form.getNonyusakiCd())) {
                whereSql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_NONYUSAKI MAA ");
                whereSql.append("  WHERE MAA.NONYUSAKI_ID = TMA.NONYUSAKI_ID ");
                whereSql.append("  AND MAA.NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :nonyusakiCd) ");
                baseParams.addValue("nonyusakiCd", SearchSqlUtils.likeLiteralBracket(form.getNonyusakiCd()) + "%");
            }
            if (isNotBlank(form.getNonyusakiNk())) {
                whereSql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_NONYUSAKI MAA ");
                whereSql.append("  WHERE MAA.NONYUSAKI_ID = TMA.NONYUSAKI_ID ");
                whereSql.append("  AND CHARINDEX(UPPER(:nonyusakiNk), ");
                whereSql.append("    UPPER(ISNULL(MAA.NONYUSAKI_NK,'') + ' ' + ISNULL(MAA.KYUNONYUSAKI_NK,'') ");
                whereSql.append("    + ' ' + ISNULL(MAA.NONYUSAKIKOJO_NK,'') + ' ' + ISNULL(MAA.NONYUSAKIKANA_KN,'') ");
                whereSql.append("    + ' ' + ISNULL(MAA.NONYUSAKIEIMEI_EN,'')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0) ");
                baseParams.addValue("nonyusakiNk", form.getNonyusakiNk());
            }
            if (isNotBlank(form.getEtc())) {
                whereSql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_NONYUSAKI MAA ");
                whereSql.append("  WHERE MAA.NONYUSAKI_ID = TMA.NONYUSAKI_ID ");
                whereSql.append("  AND CHARINDEX(UPPER(:etc), ");
                whereSql.append("    UPPER(ISNULL(MAA.YUBIN_NO,'') + ' ' + ISNULL(MAA.JUSYO1_NK,'') ");
                whereSql.append("    + ' ' + ISNULL(MAA.JUSYO2_NK,'') + ' ' + ISNULL(MAA.KUNI_NK,'') ");
                whereSql.append("    + ' ' + ISNULL(MAA.TEL_NO,'') + ' ' + ISNULL(MAA.FAX_NO,'') ");
                whereSql.append("    + ' ' + ISNULL(MAA.BIKO,'')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0) ");
                baseParams.addValue("etc", form.getEtc());
            }
            if (isNotBlank(form.getSupportId())) {
                // 【VB版準拠】Mcm2001u_MCM_TM_MITSUMORITableAdapter.xml と同じく、見積のプラント（TMA.PLANT_ID）で判定する
                whereSql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_PLANT SMB WHERE SMB.PLANT_ID = TMA.PLANT_ID ");
                whereSql.append("  AND SMB.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :supportId) ");
                baseParams.addValue("supportId", SearchSqlUtils.likeLiteralBracket(form.getSupportId()) + "%");
            }
            if (isNotBlank(form.getPlantNk())) {
                whereSql.append("AND EXISTS (SELECT 1 FROM MCM.MCM_MA_PLANT SMB WHERE SMB.PLANT_ID = TMA.PLANT_ID ");
                whereSql.append("  AND UPPER(SMB.PLANT_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:plantNk)) ");
                baseParams.addValue("plantNk", "%" + SearchSqlUtils.likeLiteralBracket(form.getPlantNk()) + "%");
            }
        }

        // CONDITION[5]: プラントID整合性チェック（MIN = 1 を EXISTS + NOT EXISTS へ等価展開し早期打切り可能にする）
        whereSql.append("AND EXISTS ( ");
        whereSql.append("  SELECT 1 ");
        whereSql.append("  FROM MCM.MCM_TM_MITSUMORI SMA ");
        whereSql.append("    INNER JOIN MCM.MCM_TM_KIKIKOSEI SMC ON SMA.TM_IRAI_ID = SMC.TM_IRAI_ID ");
        whereSql.append("    INNER JOIN MCM.MCM_TM_KIKIMEISAI SMD ON SMD.TM_KIKIKOSEI_ID = SMC.TM_KIKIKOSEI_ID ");
        whereSql.append("    INNER JOIN MCM.MCM_MA_KIKIMEISAI SAF ON SAF.KIKIMEISAI_ID = SMD.KIKIMEISAI_ID ");
        whereSql.append("  WHERE SMC.TM_IRAI_ID = TMC.TM_IRAI_ID ");
        whereSql.append(") ");
        whereSql.append("AND NOT EXISTS ( ");
        whereSql.append("  SELECT 1 ");
        whereSql.append("  FROM MCM.MCM_TM_MITSUMORI SMA ");
        whereSql.append("    INNER JOIN MCM.MCM_TM_KIKIKOSEI SMC ON SMA.TM_IRAI_ID = SMC.TM_IRAI_ID ");
        whereSql.append("    INNER JOIN MCM.MCM_TM_KIKIMEISAI SMD ON SMD.TM_KIKIKOSEI_ID = SMC.TM_KIKIKOSEI_ID ");
        whereSql.append("    INNER JOIN MCM.MCM_MA_KIKIMEISAI SAF ON SAF.KIKIMEISAI_ID = SMD.KIKIMEISAI_ID ");
        whereSql.append("    LEFT OUTER JOIN MCM.MCM_MA_KIKIKOSEI SAE ON SAE.KIKIKOSEI_ID = SAF.KIKIKOSEI_ID ");
        whereSql.append("  WHERE SMC.TM_IRAI_ID = TMC.TM_IRAI_ID ");
        whereSql.append("    AND (SMA.PLANT_ID IS NULL OR SMA.PLANT_ID <> ISNULL(SAE.PLANT_ID, 0)) ");
        whereSql.append(") ");

        String selectHead =
                "SELECT DISTINCT " +
                "  0 AS CHECKBOX, " +
                "  TMB.TM_KEIYAKUJIKAN_ID, TMB.KEIYAKUJIKANTAI, TMB.JOTAI, " +
                "  TMA.TORIHIKISAKI_NK, TMA.MITSUMORI_DT, TMA.TM_IRAI_ID, " +
                "  TMA.TM_IRAI_NO, TMA.HOSYUHOHO, TMA.TENKENUMU, " +
                "  TMA.TENKENKANOYOBI, TMA.YAKANTAIOUMU, MAE.PLANT_ID, " +
                "  TMA.NONYUSAKI_ID, TMA.NONYUSAKI_CD, TMA.NONYUSAKI_NK, " +
                "  TMA.SUPPORT_ID, TMA.PLANT_NK " +
                "FROM MCM.MCM_TM_MITSUMORI TMA " +
                "  INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID " +
                "  INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMA.TM_IRAI_ID = TMC.TM_IRAI_ID " +
                "  INNER JOIN MCM.MCM_MA_KIKIKOSEI MAE ON TMC.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID " +
                "  INNER JOIN MCM.MCM_MA_PLANT MAB ON MAE.PLANT_ID = MAB.PLANT_ID ";

        List<Mcm2001uRowDto> baseRows;
        if (plantIds == null) {
            String sql = selectHead + whereSql + "ORDER BY TMA.TM_IRAI_NO ASC ";
            baseRows = jdbc.query(sql, baseParams, (rs, rowNum) -> mapMitsumoriBaseRow(rs));
        } else {
            String sql = selectHead + whereSql + "AND MAE.PLANT_ID IN (:plantIds) ORDER BY TMA.TM_IRAI_NO ASC ";
            baseRows = new ArrayList<>();
            int chunkCount = 0;
            for (int from = 0; from < plantIds.size(); from += IN_CHUNK_SIZE) {
                List<BigDecimal> sub = plantIds.subList(from, Math.min(from + IN_CHUNK_SIZE, plantIds.size()));
                MapSqlParameterSource params = new MapSqlParameterSource(baseParams.getValues());
                params.addValue("plantIds", sub);
                baseRows.addAll(jdbc.query(sql, params, (rs, rowNum) -> mapMitsumoriBaseRow(rs)));
                chunkCount++;
            }
            if (chunkCount > 1) {
                baseRows.sort(Comparator.comparing(Mcm2001uRowDto::getTmIraiNo,
                        Comparator.nullsLast(Comparator.naturalOrder())));
            }
        }

        return attachKeiyakuInfo(baseRows, !deliveryMode);
    }

    private static final class KeiyakuNoInfo {
        final String tkaKeiyakuNo;
        final BigDecimal tkaTkKeiyakuId;
        final String tkaJotai;

        KeiyakuNoInfo(String tkaKeiyakuNo, BigDecimal tkaTkKeiyakuId, String tkaJotai) {
            this.tkaKeiyakuNo = tkaKeiyakuNo;
            this.tkaTkKeiyakuId = tkaTkKeiyakuId;
            this.tkaJotai = tkaJotai;
        }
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

    /**
     * Step B: 対象見積契約時間ID群についてのみ契約番号情報を解決（MCM_TM_KEIYAKU_NO_V の全件走査を回避）
     */
    private Map<String, List<KeiyakuNoInfo>> findKeiyakuNoByKeiyakujikanIds(Collection<BigDecimal> keiyakujikanIds) {
        Map<String, List<KeiyakuNoInfo>> result = new HashMap<>();
        if (keiyakujikanIds == null || keiyakujikanIds.isEmpty()) {
            return result;
        }
        List<BigDecimal> ids = new ArrayList<>(new LinkedHashSet<>(keiyakujikanIds));
        ids.removeIf(java.util.Objects::isNull);
        if (ids.isEmpty()) {
            return result;
        }

        String sql =
                "SELECT DISTINCT " +
                "  TMG.TM_KEIYAKUJIKAN_ID AS TMB_TM_KEIYAKUJIKAN_ID, " +
                "  TKA.KEIYAKU_NO AS TKA_KEIYAKU_NO, " +
                "  TKA.TK_KEIYAKU_ID AS TKA_TK_KEIYAKU_ID, " +
                "  TKA.JOTAI AS TKA_JOTAI " +
                "FROM MCM.MCM_TM_KIKAN TMG " +
                "  INNER JOIN MCM.MCM_TM_TANKA TMF ON TMF.TM_KIKAN_ID = TMG.TM_KIKAN_ID " +
                "  INNER JOIN MCM.MCM_TK_TANKA TKF ON TKF.TM_TANKA_ID = TMF.TM_TANKA_ID " +
                "  INNER JOIN MCM.MCM_TK_KIKIMEISAI TKD ON TKD.TK_KIKIMEISAI_ID = TKF.TK_KIKIMEISAI_ID " +
                "  INNER JOIN MCM.MCM_TK_KIKIKOSEI TKC ON TKC.TK_KIKIKOSEI_ID = TKD.TK_KIKIKOSEI_ID " +
                "  INNER JOIN MCM.MCM_TK_KIKAN TKB ON TKB.TK_KIKAN_ID = TKC.TK_KIKAN_ID " +
                "  INNER JOIN MCM.MCM_TK_KEIYAKU TKA ON TKA.TK_KEIYAKU_ID = TKB.TK_KEIYAKU_ID " +
                "WHERE TMG.TM_KEIYAKUJIKAN_ID IN (:keiyakujikanIds) " +
                "  AND TKB.YUKO_FLG <= 0 " +
                "  AND TKB.TK_KIKAN_ID = ( " +
                "    SELECT MAX(S.TK_KIKAN_ID) " +
                "    FROM MCM.MCM_TK_KIKAN S " +
                "    WHERE S.TK_KEIYAKU_ID = TKA.TK_KEIYAKU_ID " +
                "      AND S.YUKO_FLG <= 0 " +
                "  ) " +
                "  AND EXISTS ( " +
                "    SELECT 1 " +
                "    FROM MCM.MCM_TK_KOTAIMEISAI TKE " +
                "    WHERE TKE.TK_KIKIMEISAI_ID = TKD.TK_KIKIMEISAI_ID " +
                "  )";

        for (int from = 0; from < ids.size(); from += IN_CHUNK_SIZE) {
            List<BigDecimal> sub = ids.subList(from, Math.min(from + IN_CHUNK_SIZE, ids.size()));
            MapSqlParameterSource params = new MapSqlParameterSource("keiyakujikanIds", sub);
            jdbc.query(sql, params, rs -> {
                String k = idKey(rs.getBigDecimal("TMB_TM_KEIYAKUJIKAN_ID"));
                KeiyakuNoInfo info = new KeiyakuNoInfo(
                        rs.getString("TKA_KEIYAKU_NO"),
                        rs.getBigDecimal("TKA_TK_KEIYAKU_ID"),
                        rs.getString("TKA_JOTAI"));
                result.computeIfAbsent(k, ignored -> new ArrayList<>()).add(info);
            });
        }
        return result;
    }

    private List<Mcm2001uRowDto> attachKeiyakuInfo(List<Mcm2001uRowDto> baseRows, boolean filterActiveJotai) {
        if (baseRows == null || baseRows.isEmpty()) {
            return Collections.emptyList();
        }
        Set<BigDecimal> keiyakujikanIds = new LinkedHashSet<>();
        for (Mcm2001uRowDto row : baseRows) {
            if (row.getTmKeiyakujikanId() != null) {
                keiyakujikanIds.add(row.getTmKeiyakujikanId());
            }
        }
        Map<String, List<KeiyakuNoInfo>> keiyakuMap = findKeiyakuNoByKeiyakujikanIds(keiyakujikanIds);
        List<Mcm2001uRowDto> out = new ArrayList<>(baseRows.size());
        for (Mcm2001uRowDto base : baseRows) {
            List<KeiyakuNoInfo> contracts = keiyakuMap.get(idKey(base.getTmKeiyakujikanId()));
            if (contracts == null || contracts.isEmpty()) {
                out.add(base);
                continue;
            }
            Set<String> emittedKeys = new HashSet<>();
            for (KeiyakuNoInfo c : contracts) {
                if (filterActiveJotai && c.tkaJotai != null
                        && !"1".equals(c.tkaJotai) && !"2".equals(c.tkaJotai)) {
                    continue;
                }
                String dispNo = (c.tkaJotai == null || "0".equals(c.tkaJotai))
                        ? null
                        : (c.tkaKeiyakuNo != null ? c.tkaKeiyakuNo : "------");
                String dedupKey = (dispNo == null ? "<NULL>" : dispNo) + "|"
                        + (c.tkaTkKeiyakuId == null ? "<NULL>" : idKey(c.tkaTkKeiyakuId));
                if (emittedKeys.add(dedupKey)) {
                    out.add(copyRow(base, dispNo, c.tkaTkKeiyakuId));
                }
            }
        }
        return out;
    }

    private static Mcm2001uRowDto copyRow(Mcm2001uRowDto base, String tkaKeiyakuNo, BigDecimal tkaTkKeiyakuId) {
        Mcm2001uRowDto copy = new Mcm2001uRowDto();
        copy.setCheckbox(base.getCheckbox());
        copy.setTorihikisakiNk(base.getTorihikisakiNk());
        copy.setMitsumoriDt(base.getMitsumoriDt());
        copy.setTmIraiNo(base.getTmIraiNo());
        copy.setTkaKeiyakuNo(tkaKeiyakuNo);
        copy.setKeiyakujikantai(base.getKeiyakujikantai());
        copy.setHosyuhoho(base.getHosyuhoho());
        copy.setTenkenumu(base.getTenkenumu());
        copy.setTenkenkanoyobi(base.getTenkenkanoyobi());
        copy.setYakantaioumu(base.getYakantaioumu());
        copy.setJotai(base.getJotai());
        copy.setPlantId(base.getPlantId());
        copy.setNonyusakiId(base.getNonyusakiId());
        copy.setNonyusakiCd(base.getNonyusakiCd());
        copy.setNonyusakiNk(base.getNonyusakiNk());
        copy.setSupportId(base.getSupportId());
        copy.setPlantNk(base.getPlantNk());
        copy.setTmIraiId(base.getTmIraiId());
        copy.setTmKeiyakujikanId(base.getTmKeiyakujikanId());
        copy.setTkaTkKeiyakuId(tkaTkKeiyakuId);
        return copy;
    }

    private Mcm2001uRowDto mapMitsumoriBaseRow(ResultSet rs) throws SQLException {
        Mcm2001uRowDto row = new Mcm2001uRowDto();
        row.setCheckbox(rs.getInt("CHECKBOX"));
        row.setTorihikisakiNk(rs.getString("TORIHIKISAKI_NK"));
        // 【不具合修正】VB版はMITSUMORI_DT(Date型)を時刻付きでそのまま表示するが、
        //   rs.getDate()はJDBC仕様上時刻部分を切り捨てるため、rs.getTimestamp()で時刻まで取得する。
        java.sql.Timestamp mitsumoriTs = rs.getTimestamp("MITSUMORI_DT");
        row.setMitsumoriDt(mitsumoriTs != null ? mitsumoriTs.toLocalDateTime() : null);
        row.setTmIraiNo(rs.getString("TM_IRAI_NO"));
        row.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
        // 【不具合修正】VB版はDataGridViewComboBoxColumnでコード値→表示文字列に変換していたが、
        //   Java版はコード値をそのまま表示していたため、共通コードマスタと同じ変換を行う。
        row.setHosyuhoho(toDisplayValue(HOSYUHOHO_MAP, rs.getString("HOSYUHOHO")));
        row.setTenkenumu(toDisplayValue(TENKENUMU_MAP, rs.getString("TENKENUMU")));
        row.setTenkenkanoyobi(toDisplayValue(TENKENKANOYOBI_MAP, rs.getString("TENKENKANOYOBI")));
        row.setYakantaioumu(toDisplayValue(YAKANTAIOUMU_MAP, rs.getString("YAKANTAIOUMU")));
        row.setJotai(rs.getString("JOTAI"));
        row.setPlantId(rs.getBigDecimal("PLANT_ID"));
        row.setNonyusakiId(rs.getBigDecimal("NONYUSAKI_ID"));
        row.setNonyusakiCd(rs.getString("NONYUSAKI_CD"));
        row.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
        row.setSupportId(rs.getString("SUPPORT_ID"));
        row.setPlantNk(rs.getString("PLANT_NK"));
        row.setTmIraiId(rs.getBigDecimal("TM_IRAI_ID"));
        row.setTmKeiyakujikanId(rs.getBigDecimal("TM_KEIYAKUJIKAN_ID"));
        return row;
    }

    // ================================================================
    //  プラントID指定検索（delivery経由の場合）
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - Mcm2001uScreen_Load()内
     *   画面間遷移時にプラントID指定で取引先見積を検索
     *
     *   元コード: Me.DaoContainer.Fill(Me.Mcm2001uDataSet, "MCM_TM_MITSUMORI", ... plantId)
     */
    public List<Mcm2001uRowDto> searchMitsumoriByPlantId(BigDecimal plantId) {
        if (plantId == null) {
            return Collections.emptyList();
        }
        return executeMitsumoriQuery(null, Collections.singletonList(plantId), true);
    }

    // ================================================================
    //  店舗基本見積ID → 取引先見積契約時間ID取得
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - getUmKeiyakujikanId()
     *   店舗基本見積IDから取引先見積契約時間IDリストを取得
     *
     *   元コード: SELECT DISTINCT TMG.TM_KEIYAKUJIKAN_ID
     *             FROM MCM_UM_MITSUMORI UMG
     *               INNER JOIN MCM_UM_TANKA UMF ON UMG.UM_MITSUMORI_ID = UMF.UM_MITSUMORI_ID
     *               INNER JOIN MCM_TM_TANKA TMF ON UMF.TM_TANKA_ID = TMF.TM_TANKA_ID
     *               INNER JOIN MCM_TM_KIKAN TMG ON TMF.TM_KIKAN_ID = TMG.TM_KIKAN_ID
     *             WHERE UMG.UM_KIHON_MITSUMORI_ID = :umKihonMitsumoriId
     */
    public List<String> findUmKeiyakujikanIds(int umKihonMitsumoriId) {
        String sql =
            "SELECT DISTINCT TMG.TM_KEIYAKUJIKAN_ID " +
            "FROM MCM.MCM_UM_MITSUMORI UMG " +
            "  INNER JOIN MCM.MCM_UM_TANKA UMF ON UMG.UM_MITSUMORI_ID = UMF.UM_MITSUMORI_ID " +
            "  INNER JOIN MCM.MCM_TM_TANKA TMF ON UMF.TM_TANKA_ID = TMF.TM_TANKA_ID " +
            "  INNER JOIN MCM.MCM_TM_KIKAN TMG ON TMF.TM_KIKAN_ID = TMG.TM_KIKAN_ID " +
            "WHERE UMG.UM_KIHON_MITSUMORI_ID = :umKihonMitsumoriId";

        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("umKihonMitsumoriId", umKihonMitsumoriId);

        return jdbc.queryForList(sql, params, String.class);
    }

    // ================================================================
    //  機器明細重複チェック
    // ================================================================

    /**
     * 【変換元】Mcm2001uScreen.vb - SENTEIButton_Click()内SQL
     *   取引先見積内の機器明細重複チェック
     *   選定時に複数のTM_KEIYAKUJIKAN_IDで同一機器明細が重複していないか確認
     *
     *   元コード: SELECT TMD.KIKIMEISAI_ID, TME.KOTAIKANRI_ID, COUNT(*)
     *             FROM MCM_TM_KIKIKOSEI TMC, MCM_TM_KIKIMEISAI TMD,
     *                  MCM_TM_KOTAIMEISAI TME, MCM_TM_MITSUMORI TMA, MCM_TM_KEIYAKUJIKAN TMB
     *             WHERE ... AND TMB.TM_KEIYAKUJIKAN_ID IN (...)
     *             GROUP BY TMD.KIKIMEISAI_ID, TME.KOTAIKANRI_ID
     *             HAVING COUNT(*) > 1
     */
    public boolean hasDuplicateKikimeisai(List<String> tmKeiyakujikanIds) {
        if (tmKeiyakujikanIds == null || tmKeiyakujikanIds.isEmpty()) {
            return false;
        }

        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("ids", tmKeiyakujikanIds);

        String sql =
            "SELECT TMD.KIKIMEISAI_ID, TME.KOTAIKANRI_ID, COUNT(*) AS CNT " +
            "FROM MCM.MCM_TM_KIKIKOSEI TMC " +
            "  INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID " +
            "  INNER JOIN MCM.MCM_TM_KOTAIMEISAI TME ON TMD.TM_KIKIMEISAI_ID = TME.TM_KIKIMEISAI_ID " +
            "  INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TMC.TM_IRAI_ID = TMA.TM_IRAI_ID " +
            "  INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID " +
            "WHERE TMB.TM_KEIYAKUJIKAN_ID IN (:ids) " +
            "GROUP BY TMD.KIKIMEISAI_ID, TME.KOTAIKANRI_ID " +
            "HAVING COUNT(*) > 1";

        List<Map<String, Object>> result = jdbc.queryForList(sql, params);
        return !result.isEmpty();
    }

    // ================================================================
    //  ユーティリティ
    // ================================================================

    private boolean isNotBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
