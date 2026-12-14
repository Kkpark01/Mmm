package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * 【変換元】Mcm1002u2DataSetTableAdapters.MCM_TM_MITSUMORITableAdapter
 *   見積依頼テーブル Repository
 */

import com.daifuku.mcm.entity.McmTmMitsumoriEntity;

@Repository
public interface McmTmMitsumoriRepository extends JpaRepository<McmTmMitsumoriEntity, Long> {

    /**
     * 【変換元】MCM_TM_MITSUMORITableAdapter.Fill
     *   元SQL: SELECT TMA.* FROM MCM_TM_MITSUMORI TMA
     *          INNER JOIN MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID
     *          WHERE TMB.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId
     */
    @Query(value = """
        SELECT DISTINCT m.*
        FROM MCM.MCM_TM_MITSUMORI m
        INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN k ON m.TM_IRAI_ID = k.TM_IRAI_ID
        WHERE k.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId
        """, nativeQuery = true)
    List<McmTmMitsumoriEntity> findByKeiyakujikanId(@Param("tmKeiyakujikanId") Long tmKeiyakujikanId);

    /**
     * 【変換元】MaxIraiId
     *   元SQL: SELECT MAX(TMA.TM_IRAI_ID) FROM MCM_TM_MITSUMORI TMA
     */
    @Query("SELECT COALESCE(MAX(m.tmIraiId), 0) FROM McmTmMitsumoriEntity m")
    Long findMaxIraiId();

    /**
     * 【変換元】依頼NOの最大連番取得
     * 【不具合修正 通番1178】3桁固定ではなく接頭辞以降全体（1000件超対応）の最大値を取得する
     */
    @Query(value = """
        SELECT ISNULL(MAX(TRY_CAST(SUBSTRING(TM_IRAI_NO, LEN(:prefix)+1, LEN(TM_IRAI_NO)) AS INT)), 0)
        FROM MCM.MCM_TM_MITSUMORI
        WHERE TM_IRAI_NO LIKE :prefix + '%'
        """, nativeQuery = true)
    Integer findMaxIraiNoByPrefix(@Param("prefix") String prefix);
    
    /**
     * 【変換元】Fill - 見積+契約時間帯を結合取得
     *   元コード: SELECT TMA.*, TMB.TM_KEIYAKUJIKAN_ID, TMB.KEIYAKUJIKANTAI, TMB.JOTAI
     *            FROM MCM_TM_MITSUMORI TMA, MCM_TM_KEIYAKUJIKAN TMB
     *            WHERE TMA.TM_IRAI_ID = TMB.TM_IRAI_ID
     *              AND TMB.TM_KEIYAKUJIKAN_ID = :TM_KEIYAKUJIKAN_ID
     */
    @Query(value = "SELECT TMA.TM_IRAI_ID, TMA.TM_IRAI_NO, TMA.NONYUSAKI_ID, "
        + "TMA.NONYUSAKI_CD, TMA.NONYUSAKI_NK, TMA.NONYUSAKIJUSYO1_NK, "
        + "TMA.NONYUSAKIJUSYO2_NK, TMA.PLANT_ID, TMA.SUPPORT_ID, TMA.PLANT_NK, "
        + "TMA.NONYUBUSYO_NK, TMA.NONYUTANTOSYA_NK, TMA.NONYUTEL_NO, TMA.NONYUFAX_NO, "
        + "TMA.TORIHIKISAKI_ID, TMA.TORIHIKISAKI_CD, TMA.TORIHIKISAKI_NK, "
        + "TMA.TORITEL_NO, TMA.TORIFAX_NO, TMA.TORIJIGYOSYO_NK, "
        + "TMA.TORISYUTANTOSYA_NK, TMA.TORIASSISTANT_NK, TMA.MITSUMORI_DT, "
        + "TMA.IRAIJIGYOSYO_NK, TMA.IRAITANTOSYA, TMA.KAITOKIZITSU_DT, "
        + "TMA.HOSYUHOHO, TMA.TENKENUMU, TMA.TENKENKANOYOBI, TMA.YAKANTAIOUMU, "
        + "TMA.BIKO, TMA.CREATED_DT, TMA.CREATED_BY, TMA.LASTUPDATE_DT, TMA.LASTUPDATE_BY, "
        + "TMB.TM_KEIYAKUJIKAN_ID, TMB.KEIYAKUJIKANTAI, TMB.JOTAI "
        + "FROM MCM.MCM_TM_MITSUMORI TMA "
        + "INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID "
        + "WHERE TMB.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId",
        nativeQuery = true)
    List<Object[]> findMitsumoriWithKeiyakujikan(
        @Param("tmKeiyakujikanId") BigDecimal tmKeiyakujikanId);
}
