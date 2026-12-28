/**
 * 【変換元】Mcm0021uDataSet.Designer.vb（15,756行）
 *           Mcm0021u_MCM_MA_*.xml（5ファイル）
 *           Mcm0021uScreen.vb - getTkKeiyakuList() / getUkKeiyakuList()
 *   MCM0021U プラント付替え 専用リポジトリ
 *   元コード: 各TableAdapterのFill/GetData/スカラクエリ + 画面内の生SQL
 *
 *   Oracle → SQL Server 変換:
 *     INSTR(a, b) → CHARINDEX(b, a)
 *     || → + (文字列結合)
 *     NVL(a, b) → ISNULL(a, b)
 *     SYSDATE → GETDATE()
 *     TO_DATE(SYSDATE, 'YYYY/MM/DD') → CAST(GETDATE() AS DATE)
 *     :param → ? (JdbcTemplate positional)
 */
package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.dto.Mcm0021uKikikoseiDto;
import com.daifuku.mcm.dto.Mcm0021uKikimeisaiSearchDto;
import com.daifuku.mcm.dto.Mcm0021uMotoRowDto;
import com.daifuku.mcm.dto.Mcm0021uNonyusakiDto;
import com.daifuku.mcm.dto.Mcm0021uSakiRowDto;

/**
 * MCM0021U（プラント付替え）画面専用リポジトリ
 * <p>JdbcTemplateを使用した動的SQL組み立て + 複雑な結合クエリを実装する。</p>
 */
@Repository
public class Mcm0021uRepository {

    private final JdbcTemplate jdbcTemplate;

    public Mcm0021uRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // =================================================================
    // RowMapper定義
    // =================================================================

    /**
     * 納入先検索結果 RowMapper
     * 【変換元】MCM_MA_NONYUSAKIDataTable の列定義
     */
    private static final RowMapper<Mcm0021uNonyusakiDto> NONYUSAKI_ROW_MAPPER = (rs, rowNum) -> {
        Mcm0021uNonyusakiDto dto = new Mcm0021uNonyusakiDto();
        dto.setNonyusakiId(rs.getBigDecimal("NONYUSAKI_ID"));
        dto.setNonyusakiCd(rs.getString("NONYUSAKI_CD"));
        dto.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
        dto.setNonyusakikojoNk(rs.getString("NONYUSAKIKOJO_NK"));
        dto.setPlantId(rs.getBigDecimal("PLANT_ID"));
        dto.setSupportId(rs.getString("SUPPORT_ID"));
        dto.setPlantNk(rs.getString("PLANT_NK"));
        return dto;
    };

    /**
     * 機器構成+ブランド検索結果 RowMapper
     * 【変換元】MCM_MA_KIKIKOSEIDataTable の列定義
     */
    private static final RowMapper<Mcm0021uKikikoseiDto> KIKIKOSEI_ROW_MAPPER = (rs, rowNum) -> {
        Mcm0021uKikikoseiDto dto = new Mcm0021uKikikoseiDto();
        dto.setPlantId(rs.getBigDecimal("PLANT_ID"));
        dto.setKikikoseiId(rs.getBigDecimal("KIKIKOSEI_ID"));
        dto.setKikikoseiNk(rs.getString("KIKIKOSEI_NK"));
        dto.setSetNm(rs.getBigDecimal("SET_NM"));
        dto.setTehaiseiban(rs.getString("TEHAISEIBAN"));
        dto.setBrandkoseiId(rs.getBigDecimal("BRANDKOSEI_ID"));
        dto.setBrandsyosaiNk(rs.getString("BRANDSYOSAI_NK"));
        dto.setBrandId(rs.getBigDecimal("BRAND_ID"));
        dto.setIkosaki(BigDecimal.ZERO);
        return dto;
    };

    /**
     * 機器明細検索結果 RowMapper
     * 【変換元】MCM_MA_KIKIMEISAIDataTable の列定義
     */
    private static final RowMapper<Mcm0021uKikimeisaiSearchDto> KIKIMEISAI_ROW_MAPPER = (rs, rowNum) -> {
        Mcm0021uKikimeisaiSearchDto dto = new Mcm0021uKikimeisaiSearchDto();
        dto.setSeizomakerNk(rs.getString("SEIZOMAKER_NK"));
        dto.setKikimeisaiId(rs.getBigDecimal("KIKIMEISAI_ID"));
        dto.setKikihinmeiNk(rs.getString("KIKIHINMEI_NK"));
        dto.setKikikatashiki(rs.getString("KIKIKATASHIKI"));
        dto.setSuryoNm(rs.getBigDecimal("SURYO_NM"));
        dto.setKikikoseiId(rs.getBigDecimal("KIKIKOSEI_ID"));
        dto.setBrandkoseiId(rs.getBigDecimal("BRANDKOSEI_ID"));
        return dto;
    };

    /**
     * 付替え元 RowMapper
     * 【変換元】MCM_MA_KIKIKOSEI_MOTODataTable の列定義
     */
    private static final RowMapper<Mcm0021uMotoRowDto> MOTO_ROW_MAPPER = (rs, rowNum) -> {
        Mcm0021uMotoRowDto dto = new Mcm0021uMotoRowDto();
        dto.setNonyusakiId(rs.getBigDecimal("NONYUSAKI_ID"));
        dto.setNonyusakiCd(rs.getString("NONYUSAKI_CD"));
        dto.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
        dto.setNonyusakikojoNk(rs.getString("NONYUSAKIKOJO_NK"));
        dto.setPlantId(rs.getBigDecimal("PLANT_ID"));
        dto.setSupportId(rs.getString("SUPPORT_ID"));
        dto.setPlantNk(rs.getString("PLANT_NK"));
        dto.setKikikoseiId(rs.getBigDecimal("KIKIKOSEI_ID"));
        dto.setKikikoseiNk(rs.getString("KIKIKOSEI_NK"));
        dto.setSetNm(rs.getBigDecimal("SET_NM"));
        dto.setTehaiseiban(rs.getString("TEHAISEIBAN"));
        dto.setBrandsyosaiNk(rs.getString("BRANDSYOSAI_NK"));
        dto.setIdoCheck(1); // 初期値: チェックON
        dto.setHyojijun(rs.getBigDecimal("HYOJIJUN"));
        dto.setHyojijun1(rs.getBigDecimal("HYOJIJUN1"));
        dto.setBrandkoseiId(rs.getBigDecimal("BRANDKOSEI_ID"));
        dto.setIkosaki(null); // 初期値: 未選択
        return dto;
    };

    /**
     * 付替え先 RowMapper
     * 【変換元】MCM_MA_KIKIKOSEI_SAKIDataTable の列定義
     */
    private static final RowMapper<Mcm0021uSakiRowDto> SAKI_ROW_MAPPER = (rs, rowNum) -> {
        Mcm0021uSakiRowDto dto = new Mcm0021uSakiRowDto();
        dto.setNonyusakiId(rs.getBigDecimal("NONYUSAKI_ID"));
        dto.setNonyusakiCd(rs.getString("NONYUSAKI_CD"));
        dto.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
        dto.setNonyusakikojoNk(rs.getString("NONYUSAKIKOJO_NK"));
        dto.setPlantId(rs.getBigDecimal("PLANT_ID"));
        dto.setSupportId(rs.getString("SUPPORT_ID"));
        dto.setPlantNk(rs.getString("PLANT_NK"));
        dto.setKikikoseiId(rs.getBigDecimal("KIKIKOSEI_ID"));
        dto.setKikikoseiNk(rs.getString("KIKIKOSEI_NK"));
        dto.setSetNm(rs.getBigDecimal("SET_NM"));
        dto.setTehaiseiban(rs.getString("TEHAISEIBAN"));
        dto.setBrandId(rs.getBigDecimal("BRAND_ID"));
        dto.setBrandsyosaiNk(rs.getString("BRANDSYOSAI_NK"));
        dto.setHyojijun(rs.getBigDecimal("HYOJIJUN"));
        dto.setHyojijun1(rs.getBigDecimal("HYOJIJUN1"));
        dto.setIdoCheck(1); // 付替え先は表示専用（固定値1）
        return dto;
    };

    // =================================================================
    // 1. 納入先検索（動的SQL）
    // 【変換元】Mcm0021u_MCM_MA_NONYUSAKITableAdapter.xml
    //   SearchButton_Click() → Me.Fill(MCM_MA_NONYUSAKI, ...)
    //   4つの動的条件: NONYUSAKI_CD, NONYUSAKI_NK, SUPPORT_ID, PLANT_NK
    // =================================================================
    /**
     * 納入先を動的条件で検索する
     * @param nonyusakiCd 納入先コード（前方一致、大文字小文字区別あり）
     * @param nonyusakiNk 納入先名（部分一致、旧名・工場名・カナ名・英名を含む5項目をOR横断検索。英名のみ大文字小文字無視）
     * @param supportId サポートID（前方一致、大文字小文字区別あり）
     * @param plantNk プラント名（部分一致、大文字小文字無視）
     * @return 納入先+プラント結合リスト
     */
    public List<Mcm0021uNonyusakiDto> searchNonyusaki(
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk) {

        StringBuilder sql = new StringBuilder();
        List<Object> params = new ArrayList<>();

        sql.append("SELECT MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, ");
        sql.append("       MAA.NONYUSAKIKOJO_NK, MAB.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK ");
        sql.append("FROM MCM.MCM_MA_NONYUSAKI MAA ");
        sql.append("INNER JOIN MCM.MCM_MA_PLANT MAB ON MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID ");
        sql.append("WHERE 1=1 ");

        /*
         * 【チケット#327】検索方式修正
         *   4条件はそれぞれ独立した検索方式・対象カラムを持つ（VB版
         *   Mcm0021u_MCM_MA_NONYUSAKITableAdapter.xmlの仕様に準拠）。
         *   - 納入先コード: 前方一致、大文字小文字区別あり（単一カラム）
         *   - 納入先名: 部分一致、大文字小文字無視（5項目のみをOR横断検索）
         *   - サポートID: 前方一致、大文字小文字区別あり（単一カラム）
         *   - プラント名: 部分一致、大文字小文字無視（単一カラム）
         */
        // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
        if (!isEmpty(nonyusakiCd)) {
            sql.append("AND MAA.NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE ? ");
            params.add(SearchSqlUtils.likeLiteralBracket(nonyusakiCd) + "%");
        }
        if (!isEmpty(nonyusakiNk)) {
            sql.append("AND CHARINDEX(UPPER(?), UPPER( ");
            sql.append("  ISNULL(MAA.NONYUSAKI_NK, '') + ' ' + ISNULL(MAA.KYUNONYUSAKI_NK, '') + ' ' + ");
            sql.append("  ISNULL(MAA.NONYUSAKIKOJO_NK, '') + ' ' + ISNULL(MAA.NONYUSAKIKANA_KN, '') + ' ' + ");
            sql.append("  ISNULL(MAA.NONYUSAKIEIMEI_EN, '')) COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(nonyusakiNk);
        }
        if (!isEmpty(supportId)) {
            sql.append("AND MAB.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE ? ");
            params.add(SearchSqlUtils.likeLiteralBracket(supportId) + "%");
        }
        if (!isEmpty(plantNk)) {
            sql.append("AND UPPER(MAB.PLANT_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(?) ");
            params.add("%" + SearchSqlUtils.likeLiteralBracket(plantNk) + "%");
        }

        sql.append("ORDER BY MAA.NONYUSAKI_CD ASC, MAB.SUPPORT_ID ASC ");

        return jdbcTemplate.query(sql.toString(), NONYUSAKI_ROW_MAPPER, params.toArray());
    }

    // =================================================================
    // 【性能改善 A-26】選択したプラントの機器構成＋ブランド・機器明細
    //   プラントIDで絞って取得する。納入先検索の結果にあるプラントだけが対象（呼び出し側で確認する）。
    // =================================================================================
    /** 選択したプラントの機器構成＋ブランド（全件検索時と同じ列・並び順） */
    public List<Mcm0021uKikikoseiDto> findKikikoseiByPlantId(BigDecimal plantId) {
        String sql =
            "SELECT MAE.PLANT_ID, MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, " +
            "  MAX(KC.SET_NM) AS SET_NM, " +
            "  MAE.TEHAISEIBAN, MAD.BRANDKOSEI_ID, " +
            "  MAD.BRANDSYOSAI_NK, MAC.BRAND_ID " +
            "FROM MCM.MCM_MA_KIKIKOSEI MAE " +
            "INNER JOIN MCM.MCM_MA_KIKIKOTAIKANRI MAG ON MAG.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID " +
            "INNER JOIN MCM.MCM_MA_BRAND_KOSEI MAD ON MAD.BRANDKOSEI_ID = MAG.BRANDKOSEI_ID " +
            "INNER JOIN MCM.MCM_MA_BRAND MAC ON MAC.BRAND_ID = MAD.BRAND_ID " +
            "OUTER APPLY (SELECT COUNT(S.KOTAIKANRI_ID) AS SET_NM " +
            "  FROM MCM.MCM_MA_KIKIKOTAIKANRI S " +
            "  WHERE S.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID AND S.BRANDKOSEI_ID = MAD.BRANDKOSEI_ID " +
            "  AND S.ATSUKAIKIKIKOSEI_ID = MAG.ATSUKAIKIKIKOSEI_ID) KC " +
            "WHERE MAE.PLANT_ID = ? " +
            "GROUP BY MAE.PLANT_ID, MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, " +
            "  MAE.TEHAISEIBAN, MAE.HYOJIJUN, MAD.BRANDKOSEI_ID, " +
            "  MAD.BRANDSYOSAI_NK, MAC.BRAND_ID, MAD.HYOJIJUN " +
            "ORDER BY MAE.PLANT_ID ASC, MAE.HYOJIJUN ASC, MAD.HYOJIJUN ASC ";
        return jdbcTemplate.query(sql, KIKIKOSEI_ROW_MAPPER, plantId);
    }

    /** 選択したプラントの機器明細（全件検索時と同じ列・並び順） */
    public List<Mcm0021uKikimeisaiSearchDto> findKikimeisaiByPlantId(BigDecimal plantId) {
        String sql =
            "SELECT DISTINCT " +
            "  MAV.MAE_PLANT_ID AS PLANT_ID, " +
            "  MAV.MAF_HYOJIJUN AS HYOJIJUN, " +
            "  MAV.MAJ_SEIZOMAKER_NK AS SEIZOMAKER_NK, " +
            "  MAV.MAF_KIKIMEISAI_ID AS KIKIMEISAI_ID, " +
            "  MAV.MAF_KIKIHINMEI_NK AS KIKIHINMEI_NK, " +
            "  MAV.MAF_KIKIKATASHIKI AS KIKIKATASHIKI, " +
            "  MAV.MAF_SURYO_NM AS SURYO_NM, " +
            "  MAV.MAE_KIKIKOSEI_ID AS KIKIKOSEI_ID, " +
            "  MAV.MAD_BRANDKOSEI_ID AS BRANDKOSEI_ID " +
            "FROM MCM.MCM_MA_KOTAIMEISAI_V MAV " +
            "WHERE MAV.MAE_PLANT_ID = ? " +
            "ORDER BY MAV.MAE_PLANT_ID ASC, MAV.MAE_KIKIKOSEI_ID ASC, MAV.MAF_HYOJIJUN ASC ";
        return jdbcTemplate.query(sql, KIKIMEISAI_ROW_MAPPER, plantId);
    }

    // =================================================================
    // 4. 付替え元データ取得
    // 【変換元】Mcm0021u_MCM_MA_KIKIKOSEI_MOTOTableAdapter.xml
    //   TsukekaemotoButton_Click() → Me.Fill(MCM_MA_KIKIKOSEI_MOTO, plantId)
    //   6テーブル結合: KIKIKOSEI + KIKIKOTAIKANRI + BRAND_KOSEI + BRAND + PLANT + NONYUSAKI
    //   SET_NM = MAX((SELECT COUNT(S.KOTAIKANRI_ID) ...))
    //   初期値: 1 AS IDO_CHECK, '' AS IKOSAKI
    // =================================================================
    /**
     * 付替え元の機器構成データを取得する
     */
    /** #298: 個体管理と結合せず、受け取ったプラントIDに一致する基本情報を取得する。 */
    public Mcm0021uNonyusakiDto findPlantInfoById(BigDecimal plantId) {
        String sql = "SELECT MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, "
                + "MAA.NONYUSAKIKOJO_NK, MAB.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK "
                + "FROM MCM.MCM_MA_PLANT MAB "
                + "INNER JOIN MCM.MCM_MA_NONYUSAKI MAA ON MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID "
                + "WHERE MAB.PLANT_ID = ?";
        return jdbcTemplate.query(sql, NONYUSAKI_ROW_MAPPER, plantId).stream().findFirst().orElse(null);
    }

    public List<Mcm0021uMotoRowDto> findMotoByPlantId(BigDecimal plantId) {
        String sql =
            "SELECT " +
            "  MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, " +
            "  MAA.NONYUSAKIKOJO_NK, MAE.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK, " +
            "  MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, " +
            "  MAX(KC.SET_NM) AS SET_NM, " +
            "  MAE.TEHAISEIBAN, MAD.BRANDKOSEI_ID, MAD.BRANDSYOSAI_NK, " +
            "  MAE.HYOJIJUN, MAD.HYOJIJUN AS HYOJIJUN1 " +
            "FROM MCM.MCM_MA_KIKIKOSEI MAE " +
            "INNER JOIN MCM.MCM_MA_KIKIKOTAIKANRI MAG ON MAG.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID " +
            "INNER JOIN MCM.MCM_MA_BRAND_KOSEI MAD ON MAD.BRANDKOSEI_ID = MAG.BRANDKOSEI_ID " +
            "INNER JOIN MCM.MCM_MA_BRAND MAC ON MAC.BRAND_ID = MAD.BRAND_ID " +
            "INNER JOIN MCM.MCM_MA_PLANT MAB ON MAB.PLANT_ID = MAD.PLANT_ID AND MAB.PLANT_ID = MAE.PLANT_ID " +
            "INNER JOIN MCM.MCM_MA_NONYUSAKI MAA ON MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID " +
            "OUTER APPLY (SELECT COUNT(S.KOTAIKANRI_ID) AS SET_NM " +
            "  FROM MCM.MCM_MA_KIKIKOTAIKANRI S " +
            "  WHERE S.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID AND S.BRANDKOSEI_ID = MAD.BRANDKOSEI_ID " +
            "  AND S.ATSUKAIKIKIKOSEI_ID = MAG.ATSUKAIKIKIKOSEI_ID) KC " +
            "WHERE MAB.PLANT_ID = ? AND MAE.PLANT_ID = ? " +
            "GROUP BY MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, " +
            "  MAA.NONYUSAKIKOJO_NK, MAE.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK, " +
            "  MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, MAE.TEHAISEIBAN, " +
            "  MAD.BRANDKOSEI_ID, MAD.BRANDSYOSAI_NK, MAE.HYOJIJUN, MAD.HYOJIJUN " +
            "ORDER BY MAE.HYOJIJUN ASC, MAD.HYOJIJUN ASC";

        return jdbcTemplate.query(sql, MOTO_ROW_MAPPER, plantId, plantId);
    }


    // =================================================================
    // 5. 付替え先データ取得
    // 【変換元】Mcm0021u_MCM_MA_KIKIKOSEI_SAKITableAdapter.xml
    //   TsukekaesakiButton_Click() → Me.Fill(MCM_MA_KIKIKOSEI_SAKI, plantId)
    //   付替え元と同構造だが BRAND_ID を取得（付替え先はブランドIDで表示）
    // =================================================================
    /**
     * 付替え先の機器構成データを取得する
     */
    public List<Mcm0021uSakiRowDto> findSakiByPlantId(BigDecimal plantId) {
        String sql =
            "SELECT " +
            "  MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, " +
            "  MAA.NONYUSAKIKOJO_NK, MAE.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK, " +
            "  MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, " +
            "  MAX(KC.SET_NM) AS SET_NM, " +
            "  MAE.TEHAISEIBAN, MAD.BRAND_ID, MAD.BRANDSYOSAI_NK, " +
            "  MAE.HYOJIJUN, MAD.HYOJIJUN AS HYOJIJUN1 " +
            "FROM MCM.MCM_MA_KIKIKOSEI MAE " +
            "INNER JOIN MCM.MCM_MA_KIKIKOTAIKANRI MAG ON MAG.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID " +
            "INNER JOIN MCM.MCM_MA_BRAND_KOSEI MAD ON MAD.BRANDKOSEI_ID = MAG.BRANDKOSEI_ID " +
            "INNER JOIN MCM.MCM_MA_BRAND MAC ON MAC.BRAND_ID = MAD.BRAND_ID " +
            "INNER JOIN MCM.MCM_MA_PLANT MAB ON MAB.PLANT_ID = MAD.PLANT_ID AND MAB.PLANT_ID = MAE.PLANT_ID " +
            "INNER JOIN MCM.MCM_MA_NONYUSAKI MAA ON MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID " +
            "OUTER APPLY (SELECT COUNT(S.KOTAIKANRI_ID) AS SET_NM " +
            "  FROM MCM.MCM_MA_KIKIKOTAIKANRI S " +
            "  WHERE S.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID AND S.BRANDKOSEI_ID = MAD.BRANDKOSEI_ID " +
            "  AND S.ATSUKAIKIKIKOSEI_ID = MAG.ATSUKAIKIKIKOSEI_ID) KC " +
            "WHERE MAB.PLANT_ID = ? AND MAE.PLANT_ID = ? " +
            "GROUP BY MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, " +
            "  MAA.NONYUSAKIKOJO_NK, MAE.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK, " +
            "  MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, MAE.TEHAISEIBAN, " +
            "  MAD.BRAND_ID, MAD.BRANDSYOSAI_NK, MAE.HYOJIJUN, MAD.HYOJIJUN " +
            "ORDER BY MAE.HYOJIJUN ASC, MAD.HYOJIJUN ASC";

        return jdbcTemplate.query(sql, SAKI_ROW_MAPPER, plantId, plantId);
    }

    // =================================================================
    // 6. ブランド構成コンボ用データ取得
    // 【変換元】MCM_MA_BRAND_KOSEI_FOR_COMBOTableAdapter
    //   SELECT DISTINCT BRANDKOSEI_ID, BRANDSYOSAI_NK
    //   FROM MCM_MA_BRAND_KOSEI WHERE PLANT_ID = :plantId
    // =================================================================
    /**
     * 付替え先プラントのブランド構成リストを取得する（コンボボックス用）
     * @param plantId 付替え先プラントID
     * @return [BRANDKOSEI_ID, BRANDSYOSAI_NK] のリスト
     */
    public List<Object[]> findBrandKoseiForCombo(BigDecimal plantId) {
        String sql = "SELECT DISTINCT BRANDKOSEI_ID, BRANDSYOSAI_NK " +
                     "FROM MCM.MCM_MA_BRAND_KOSEI WHERE PLANT_ID = ? " +
                     "ORDER BY BRANDSYOSAI_NK ASC";
        return jdbcTemplate.query(sql, (rs, rowNum) ->
            new Object[] { rs.getBigDecimal("BRANDKOSEI_ID"), rs.getString("BRANDSYOSAI_NK") },
            plantId);
    }

    // =================================================================
    // 7. スカラクエリ群
    // 【変換元】MCM_MA_KIKIKOSEITableAdapter.MaxValueId() / MaxValueNo()
    //           MCM_MA_KIKIMEISAITableAdapter.MaxValueId() / MaxValueNo()
    //   Oracle NVL(MAX(...), 0) → SQL Server ISNULL(MAX(...), 0)
    // =================================================================

    /**
     * 機器構成IDの最大値を取得
     * 【変換元】MCM_MA_KIKIKOSEITableAdapter.MaxValueId()
     *   元コード: SELECT NVL(MAX(KIKIKOSEI_ID), 0) FROM MCM_MA_KIKIKOSEI
     */
    public BigDecimal getMaxKikikoseiId() {
        return jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(KIKIKOSEI_ID), 0) FROM MCM.MCM_MA_KIKIKOSEI WITH (UPDLOCK,HOLDLOCK)",
            BigDecimal.class);
    }

    /**
     * 指定プラントの機器構成表示順の最大値を取得
     * 【変換元】MCM_MA_KIKIKOSEITableAdapter.MaxValueNo()
     *   元コード: SELECT NVL(MAX(HYOJIJUN), 0) FROM MCM_MA_KIKIKOSEI WHERE PLANT_ID = :plantId
     */
    public BigDecimal getMaxKikikoseiHyojijun(BigDecimal plantId) {
        return jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(HYOJIJUN), 0) FROM MCM.MCM_MA_KIKIKOSEI WHERE PLANT_ID = ?",
            BigDecimal.class, plantId);
    }

    /**
     * 機器明細IDの最大値を取得
     * 【変換元】MCM_MA_KIKIMEISAITableAdapter.MaxValueId()
     *   元コード: SELECT NVL(MAX(KIKIMEISAI_ID), 0) FROM MCM_MA_KIKIMEISAI
     */
    public BigDecimal getMaxKikimeisaiId() {
        return jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(KIKIMEISAI_ID), 0) FROM MCM.MCM_MA_KIKIMEISAI WITH (UPDLOCK,HOLDLOCK)",
            BigDecimal.class);
    }

    /**
     * 指定プラント+機器構成の機器明細表示順の最大値を取得
     * 【変換元】MCM_MA_KIKIMEISAITableAdapter.MaxValueNo()
     */
    public BigDecimal getMaxKikimeisaiHyojijun(BigDecimal plantId, BigDecimal kikikoseiId) {
        return jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(MAF.HYOJIJUN), 0) " +
            "FROM MCM.MCM_MA_KIKIMEISAI MAF " +
            "INNER JOIN MCM.MCM_MA_KIKIKOSEI MAE ON MAF.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID " +
            "WHERE MAE.PLANT_ID = ? AND MAE.KIKIKOSEI_ID = ?",
            BigDecimal.class, plantId, kikikoseiId);
    }

    // =================================================================
    // 8. セット数取得（MCM_MA_KOTAIMEISAI_V ビュー）
    // 【変換元】MCM_MA_KOTAIMEISAI_V_DATA_MAXTableAdapter
    //   SELECT MAF_ATSUKAIKIKI_ID, COUNT(*) AS DATA_MAX
    //   FROM MCM_MA_KOTAIMEISAI_V
    //   WHERE MAE_KIKIKOSEI_ID = :kikikoseiId AND MAG_BRANDKOSEI_ID = :brandkoseiId
    //     AND MAM_KOTAIKANRI_FLG = 1
    //   GROUP BY MAF_ATSUKAIKIKI_ID
    // =================================================================
    /**
     * セット数を取得する（MCM_MA_KOTAIMEISAI_V ビュー使用）
     * @return [ATSUKAIKIKI_ID, DATA_MAX(件数)] のリスト
     */
    public List<Object[]> findKotaimeisaiVDataMax(BigDecimal kikikoseiId, BigDecimal brandkoseiId) {
        String sql =
            "SELECT MAF_ATSUKAIKIKI_ID, COUNT(*) AS DATA_MAX " +
            "FROM MCM.MCM_MA_KOTAIMEISAI_V " +
            "WHERE MAE_KIKIKOSEI_ID = ? AND MAG_BRANDKOSEI_ID = ? AND MAM_KOTAIKANRI_FLG = 1 " +
            "GROUP BY MAF_ATSUKAIKIKI_ID";
        return jdbcTemplate.query(sql, (rs, rowNum) ->
            new Object[] { rs.getBigDecimal("MAF_ATSUKAIKIKI_ID"), rs.getInt("DATA_MAX") },
            kikikoseiId, brandkoseiId);
    }

    // =================================================================
    // 9. 契約チェック：取引先契約期間ID取得
    // 【変換元】Mcm0021uScreen.vb - getTkKeiyakuList()
    //   Oracle: TO_DATE(SYSDATE, 'YYYY/MM/DD') → SQL Server: CAST(GETDATE() AS DATE)
    //   Oracle: NVL(TO_DATE(TKB.SYURYO_DT, 'YYYY/MM/DD'), TO_DATE('9999/12/31', ...))
    //         → SQL Server: ISNULL(CAST(TKV.TKB_SYURYO_DT AS DATE), '9999-12-31')
    // =================================================================
    /**
     * 取引先契約期間IDリストを取得する（契約不整合チェック用）
     * <p>指定されたブランド構成+機器構成に紐づく有効な取引先契約期間を検索する。</p>
     */
    public List<BigDecimal> getTkKeiyakuList(BigDecimal brandKoseiId, BigDecimal kikiKoseiId) {
        String sql =
            "SELECT DISTINCT TKV.TKB_TK_KIKAN_ID " +
            "FROM MCM.MCM_TK_KOTAIMEISAI_V TKV " +
            "INNER JOIN MCM.MCM_TK_KEIYAKU TKA ON TKV.TKB_TK_KEIYAKU_ID = TKA.TK_KEIYAKU_ID " +
            "WHERE CAST(GETDATE() AS DATE) < ISNULL(CAST(TKV.TKB_SYURYO_DT AS DATE), '9999-12-31') " +
            "AND TKA.JOTAI = 2 " +
            "AND TKV.TKE_BRANDKOSEI_ID = ? " +
            "AND TKV.TKC_KIKIKOSEI_ID = ?";
        return jdbcTemplate.query(sql, (rs, rowNum) ->
            rs.getBigDecimal("TKB_TK_KIKAN_ID"), brandKoseiId, kikiKoseiId);
    }

    // =================================================================
    // 10. 契約チェック：店舗契約期間ID取得
    // 【変換元】Mcm0021uScreen.vb - getUkKeiyakuList()
    //   Oracle → SQL Server 同上の変換ルール
    // =================================================================
    /**
     * 店舗契約期間IDリストを取得する（契約不整合チェック用）
     * <p>指定されたブランド構成+機器構成に紐づく有効な店舗契約期間を検索する。</p>
     */
    public List<BigDecimal> getUkKeiyakuList(BigDecimal brandKoseiId, BigDecimal kikiKoseiId) {
        String sql =
            "SELECT DISTINCT UKB.UK_KIKAN_ID " +
            "FROM MCM.MCM_UK_KEIYAKU UKA " +
            "INNER JOIN MCM.MCM_UK_KIKAN UKB ON UKA.UK_KEIYAKU_ID = UKB.UK_KEIYAKU_ID " +
            "INNER JOIN MCM.MCM_UK_BRAND UKC ON UKB.UK_KIKAN_ID = UKC.UK_KIKAN_ID " +
            "INNER JOIN MCM.MCM_UK_KIKIKOSEI UKD ON UKC.UK_BRAND_ID = UKD.UK_BRAND_ID " +
            "WHERE CAST(GETDATE() AS DATE) < ISNULL(CAST(UKB.SYURYO_DT AS DATE), '9999-12-31') " +
            "AND UKA.JOTAI = 2 " +
            "AND UKC.BRANDKOSEI_ID = ? " +
            "AND UKD.KIKIKOSEI_ID = ?";
        return jdbcTemplate.query(sql, (rs, rowNum) ->
            rs.getBigDecimal("UK_KIKAN_ID"), brandKoseiId, kikiKoseiId);
    }

    // =================================================================
    // 11. プラント数カウント（契約不整合チェック用）
    // 【変換元】MCM_MA_KIKIKOSEITableAdapter.CountPlantId()
    //   SELECT COUNT(DISTINCT PLANT_ID) FROM MCM_MA_KIKIKOSEI WHERE KIKIKOSEI_ID = :kikikoseiId
    // =================================================================
    /**
     * 指定機器構成IDに紐づくプラント数をカウントする
     * <p>付替え後にプラントが複数となるかチェックするために使用。</p>
     */
    /** #265: 全件移動・一部分割の両方で個体の関連IDを同じSQLで更新する。 */
    public int moveIndividuals(BigDecimal sourceComposition, BigDecimal sourceBrand,
                               BigDecimal destinationBrand, BigDecimal destinationComposition,
                               String user, java.time.LocalDateTime now) {
        return jdbcTemplate.update("UPDATE MCM.MCM_MA_KIKIKOTAIKANRI "
                + "SET BRANDKOSEI_ID = ?, KIKIKOSEI_ID = ?, LASTUPDATE_BY = ?, LASTUPDATE_DT = ? "
                + "WHERE KIKIKOSEI_ID = ? AND BRANDKOSEI_ID = ?",
                destinationBrand, destinationComposition, user, now, sourceComposition, sourceBrand);
    }

    public int countPlantIdByKikikoseiId(BigDecimal kikikoseiId) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(DISTINCT PLANT_ID) FROM MCM.MCM_MA_KIKIKOSEI WHERE KIKIKOSEI_ID = ?",
            Integer.class, kikikoseiId);
        return count != null ? count : 0;
    }

    // =================================================================
    // ユーティリティ
    // =================================================================
    /**
     * 文字列が空またはnullかチェック
     * 【不具合修正 通番988・VB版準拠】VB版 CPDBUtility.GetReplaceString は CPCommonUtility.IsNull（.NET の String.Trim。
     *   全角空白・NBSP 等の Unicode の空白も除く）で空と判定した条件を SQL から外す。従来は trim()（半角の制御文字・空白だけ）
     *   のため、全角空白だけを入れた欄も「全角空白で始まる」等の条件として検索していた。
     */
    private static boolean isEmpty(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && c != (char) 0x85) return false;
        }
        return true;
    }

    /** #347: 更新日時を含む元プラントの構成・明細・個体を比較する。
     * SERIALIZABLEの呼出元で読み、比較後の更新までロックを保持する。 */
    public String sourceFingerprint(BigDecimal plantId) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            String[] queries = {
                "SELECT k.* FROM MCM.MCM_MA_KIKIKOSEI k WHERE k.PLANT_ID = ? ORDER BY k.KIKIKOSEI_ID",
                "SELECT d.* FROM MCM.MCM_MA_KIKIMEISAI d WHERE EXISTS (SELECT 1 FROM MCM.MCM_MA_KIKIKOSEI k WHERE k.KIKIKOSEI_ID=d.KIKIKOSEI_ID AND k.PLANT_ID=?) ORDER BY d.KIKIMEISAI_ID",
                "SELECT i.* FROM MCM.MCM_MA_KIKIKOTAIKANRI i WHERE EXISTS (SELECT 1 FROM MCM.MCM_MA_KIKIKOSEI k WHERE k.KIKIKOSEI_ID=i.KIKIKOSEI_ID AND k.PLANT_ID=?) ORDER BY i.KOTAIKANRI_ID"
            };
            for (String sql : queries) {
                digest.update((byte) 1);
                jdbcTemplate.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    digest.update((byte) 2);
                    for (int n=1; n<=rs.getMetaData().getColumnCount(); n++) {
                        String value=rs.getString(n);
                        byte[] bytes=value==null?new byte[0]:value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        digest.update(java.nio.ByteBuffer.allocate(4).putInt(value==null?-1:bytes.length).array());
                        digest.update(bytes);
                    }
                }, plantId);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
