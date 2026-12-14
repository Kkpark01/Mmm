package com.daifuku.mcm.repository;

import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.dto.Mcm1007uHeaderDto;
import com.daifuku.mcm.dto.Mcm1007uRowDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

/**
 * 【変換元】Mcm1007uDataSet.Designer.vb - MCM_MA_ATSUKAIKIKITableAdapter + MCM_TM_MITSUMORITableAdapter
 * 【変換元行数】約110,000行（DataSet.Designer.vb全体）
 * 【作成者】T.Kajimura (2009/02/10)
 *
 * 単価精査画面のデータ取得用Repository。
 */
@Repository
public class Mcm1007uJdbcRepository {

    private static final Logger log = LoggerFactory.getLogger(Mcm1007uJdbcRepository.class);

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public Mcm1007uJdbcRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 取扱機器のヘッダー情報を取得する。
     *
     * 【変換元】Mcm1007uDataSet.Designer.vb - MCM_MA_ATSUKAIKIKITableAdapter.InitCommandCollection()
     *   元コード:
     *     SELECT MAK.TORIHIKISAKI_ID, MAK.TORIHIKISAKI_NK, MAJ.SEIZOMAKER_NK,
     *            MAH.ATSUKAIKIKI_NK, MAH.KATASHIKI
     *     FROM MCM_MA_ATSUKAIKIKI MAH
     *     JOIN MCM_MA_ATSUKAIKIKI_KOSEI MAI ON MAH.ATSUKAIKIKI_ID = MAI.ATSUKAIKIKI_ID
     *     JOIN MCM_MA_SEIZOMAKER MAJ ON MAH.SEIZOMAKER_ID = MAJ.SEIZOMAKER_ID
     *     JOIN MCM_MA_TORIHIKISAKI MAK ON MAI.TORIHIKISAKI_ID = MAK.TORIHIKISAKI_ID
     *     WHERE MAK.TORIHIKISAKI_ID = :torihikisakiId AND MAI.ATSUKAIKIKI_ID = :atsukaikikiId
     *
     * @param torihikisakiId 取引先ID
     * @param atsukaikikiId  取扱機器ID
     * @return ヘッダー情報（null の場合あり）
     */
    public Mcm1007uHeaderDto findAtsukaikikiInfo(BigDecimal torihikisakiId, BigDecimal atsukaikikiId) {
        String sql =
                "SELECT MAK.TORIHIKISAKI_ID, MAK.TORIHIKISAKI_NK, " +
                "       MAJ.SEIZOMAKER_NK, MAH.ATSUKAIKIKI_NK, MAH.KATASHIKI " +
                "FROM MCM.MCM_MA_ATSUKAIKIKI MAH " +
                "INNER JOIN MCM.MCM_MA_ATSUKAIKIKI_KOSEI MAI ON MAH.ATSUKAIKIKI_ID = MAI.ATSUKAIKIKI_ID " +
                "INNER JOIN MCM.MCM_MA_SEIZOMAKER MAJ ON MAH.SEIZOMAKER_ID = MAJ.SEIZOMAKER_ID " +
                "INNER JOIN MCM.MCM_MA_TORIHIKISAKI MAK ON MAI.TORIHIKISAKI_ID = MAK.TORIHIKISAKI_ID " +
                "WHERE MAK.TORIHIKISAKI_ID = :torihikisakiId " +
                "  AND MAI.ATSUKAIKIKI_ID = :atsukaikikiId";

        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("torihikisakiId", torihikisakiId);
        params.addValue("atsukaikikiId", atsukaikikiId);

        List<Mcm1007uHeaderDto> results = jdbcTemplate.query(sql, params, (rs, rowNum) -> {
            Mcm1007uHeaderDto dto = new Mcm1007uHeaderDto();
            dto.setTorihikisakiId(rs.getBigDecimal("TORIHIKISAKI_ID"));
            dto.setTorihikisakiNk(rs.getString("TORIHIKISAKI_NK"));
            dto.setSeizomakerNk(rs.getString("SEIZOMAKER_NK"));
            dto.setAtsukaikikiNk(rs.getString("ATSUKAIKIKI_NK"));
            dto.setKatashiki(rs.getString("KATASHIKI"));
            return dto;
        });

        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 単価精査一覧データを取得する。
     *
     * 【変換元】Mcm1007uDataSet.Designer.vb - MCM_TM_MITSUMORITableAdapter.InitCommandCollection()
     *   元コード:
     *     SELECT TMA.NONYUSAKI_NK, TMA.SUPPORT_ID, TMA.PLANT_NK, TMA.MITSUMORI_DT,
     *            TMC.KIKIKOSEI_NK, TMD.SURYO_NM, TMF.HYOJUN_KIN, TMF.SIKIRI_KIN,
     *            TMG.KAISI_DT, TMG.SYURYO_DT, TMF.TENKENUMU
     *     FROM MCM_TM_MITSUMORI TMA
     *     JOIN MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID
     *     JOIN MCM_TM_KIKIKOSEI TMC ON TMA.TM_IRAI_ID = TMC.TM_IRAI_ID
     *     JOIN MCM_TM_KIKAN TMG ON TMB.TM_KEIYAKUJIKAN_ID = TMG.TM_KEIYAKUJIKAN_ID
     *     JOIN MCM_TM_TANKA TMF ON TMG.TM_KIKAN_ID = TMF.TM_KIKAN_ID
     *     JOIN MCM_TM_KIKIMEISAI TMD ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID
     *                                AND TMF.TM_KIKIMEISAI_ID = TMD.TM_KIKIMEISAI_ID
     *     WHERE TMA.TORIHIKISAKI_ID = :torihikisakiId
     *       AND TMD.ATSUKAIKIKI_ID = :atsukaikikiId
     *       AND TMB.KEIYAKUJIKANTAI = :keiyakujikantai
     *     ORDER BY TMA.MITSUMORI_DT DESC, TMA.SUPPORT_ID ASC,
     *              TMG.KAISI_DT ASC, TMG.SYURYO_DT ASC
     *
     * @param torihikisakiId 取引先ID
     * @param atsukaikikiId  取扱機器ID
     * @param keiyakujikantai 契約時間帯
     * @return 一覧データ
     */
    public List<Mcm1007uRowDto> findMitsumoriList(BigDecimal torihikisakiId,
                                                   BigDecimal atsukaikikiId,
                                                   BigDecimal keiyakujikantai) {
        String sql =
                "SELECT TMA.NONYUSAKI_NK, TMA.SUPPORT_ID, TMA.PLANT_NK, TMA.MITSUMORI_DT, " +
                "       TMC.KIKIKOSEI_NK, TMD.SURYO_NM, TMF.HYOJUN_KIN, TMF.SIKIRI_KIN, " +
                "       TMG.KAISI_DT, TMG.SYURYO_DT, TMF.TENKENUMU " +
                "FROM MCM.MCM_TM_MITSUMORI TMA " +
                "INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID " +
                "INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMA.TM_IRAI_ID = TMC.TM_IRAI_ID " +
                "INNER JOIN MCM.MCM_TM_KIKAN TMG ON TMB.TM_KEIYAKUJIKAN_ID = TMG.TM_KEIYAKUJIKAN_ID " +
                "INNER JOIN MCM.MCM_TM_TANKA TMF ON TMG.TM_KIKAN_ID = TMF.TM_KIKAN_ID " +
                "INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID " +
                "  AND TMF.TM_KIKIMEISAI_ID = TMD.TM_KIKIMEISAI_ID " +
                "WHERE TMA.TORIHIKISAKI_ID = :torihikisakiId " +
                "  AND TMD.ATSUKAIKIKI_ID = :atsukaikikiId " +
                "  AND TMB.KEIYAKUJIKANTAI = :keiyakujikantai " +
                "ORDER BY CASE WHEN TMA.MITSUMORI_DT IS NULL THEN 0 ELSE 1 END, TMA.MITSUMORI_DT DESC, " +
                "         CASE WHEN TMA.SUPPORT_ID IS NULL THEN 1 ELSE 0 END, TMA.SUPPORT_ID COLLATE " + SearchSqlUtils.BIN + " ASC, " +
                "         CASE WHEN TMG.KAISI_DT IS NULL THEN 1 ELSE 0 END, TMG.KAISI_DT ASC, " +
                "         CASE WHEN TMG.SYURYO_DT IS NULL THEN 1 ELSE 0 END, TMG.SYURYO_DT ASC";

        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("torihikisakiId", torihikisakiId);
        params.addValue("atsukaikikiId", atsukaikikiId);
        params.addValue("keiyakujikantai", keiyakujikantai);

        return jdbcTemplate.query(sql, params, (rs, rowNum) -> {
            Mcm1007uRowDto dto = new Mcm1007uRowDto();
            dto.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
            dto.setSupportId(rs.getString("SUPPORT_ID"));
            dto.setPlantNk(rs.getString("PLANT_NK"));
            Timestamp mitsumoriTs = rs.getTimestamp("MITSUMORI_DT");
            if (mitsumoriTs != null) dto.setMitsumoriDt(mitsumoriTs.toLocalDateTime());
            dto.setKikikoseiNk(rs.getString("KIKIKOSEI_NK"));
            dto.setSuryoNm(rs.getBigDecimal("SURYO_NM"));
            dto.setHyojunKin(rs.getBigDecimal("HYOJUN_KIN"));
            dto.setSikiriKin(rs.getBigDecimal("SIKIRI_KIN"));
            Timestamp kaisiTs = rs.getTimestamp("KAISI_DT");
            if (kaisiTs != null) dto.setKaisiDt(kaisiTs.toLocalDateTime());
            Timestamp syuryoTs = rs.getTimestamp("SYURYO_DT");
            if (syuryoTs != null) dto.setSyuryoDt(syuryoTs.toLocalDateTime());
            dto.setTenkenumu(rs.getString("TENKENUMU"));
            return dto;
        });
    }
}
