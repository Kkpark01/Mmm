/**
 * 【変換元】Mcm0012uDataSet.Designer.vb - MCM_MA_BRAND_KOSEITableAdapter
 *   元コード: DaoContainer.Fill / DaoContainer.Update (MCM_MA_BRAND_KOSEI)
 */
package com.daifuku.mcm.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.entity.BrandKoseiEntity;

@Repository
public interface BrandKoseiRepository extends JpaRepository<BrandKoseiEntity, Long> {

    /**
     * 【変換元】Mcm0012uScreen.vb - Mcm0012uScreen_Load()
     *   元コード: Me.DaoContainer.Fill(Me.Mcm0012uDataSet, "MCM_MA_BRAND_KOSEI")
     */
    List<BrandKoseiEntity> findByPlantIdOrderByHyojijun(Long plantId);
    
    long countByPlantId(Long plantId);

    /**
     * 【変換元】Mcm0012uScreen.vb - RowDeleteButton_Click()
     */
    @Modifying
    @Query("DELETE FROM BrandKoseiEntity b WHERE b.brandkoseiId = :brandkoseiId")
    void deleteByBrandkoseiId(@Param("brandkoseiId") Long brandkoseiId);

    /**
     * 【変換元】SELECT MAX(BRANDKOSEI_ID) FROM MCM_MA_BRAND_KOSEI
     */
    @Query("SELECT COALESCE(MAX(b.brandkoseiId), 0) FROM BrandKoseiEntity b")
    Long findMaxBrandkoseiId();

    /**
     * 【変換元】SELECT MAX(HYOJIJUN) FROM MCM_MA_BRAND_KOSEI WHERE PLANT_ID = :plantId
     */
    @Query("SELECT COALESCE(MAX(b.hyojijun), 0) FROM BrandKoseiEntity b WHERE b.plantId = :plantId")
    Long findMaxHyojijunByPlantId(@Param("plantId") Long plantId);

    @Modifying
    @Query("DELETE FROM BrandKoseiEntity b WHERE b.plantId = :plantId")
    void deleteByPlantId(@Param("plantId") Long plantId);

    /**
     * 【変換元】有効な契約（JOTAI IN ('2','4')）が存在するブランド構成IDを返す
     */
	@Query(value = 
	    "SELECT DISTINCT bk.BRANDKOSEI_ID FROM MCM.MCM_MA_BRAND_KOSEI bk " +
	    "INNER JOIN MCM.MCM_UK_BRAND ub ON bk.BRANDKOSEI_ID = ub.BRANDKOSEI_ID " +
	    "INNER JOIN MCM.MCM_UK_KIKAN uk ON ub.UK_KIKAN_ID = uk.UK_KIKAN_ID " +
	    "INNER JOIN MCM.MCM_UK_KEIYAKU ke ON ke.UK_KEIYAKU_ID = uk.UK_KEIYAKU_ID " +
	    "WHERE bk.PLANT_ID = :plantId " +
	    "AND ke.JOTAI IN (2, 4)",
	    nativeQuery = true)
	List<Long> findBrandkoseiIdsWithActiveContracts(@Param("plantId") Long plantId);

    /**
     * 【不具合修正 通番14】【VB版準拠】契約マスタで使われているブランド構成IDを返す（MCM0012U 用）。
     *   VB版 Mcm0012uDataSet.xsd の MCM_UK_KEIYAKUTableAdapter.keiyakuCount と同じ条件
     *   （MCM_UK_KEIYAKU.JOTAI IN (2, 4) の契約の期間・ブランドに、そのブランド構成IDがある）。
     *   VB版の Search はこの件数が 1 以上の行のリモート保守・DREMOS契約・DREMOS契約台数を ReadOnly にしていた。
     */
    @Query(value =
        "SELECT DISTINCT UKC.BRANDKOSEI_ID FROM MCM.MCM_UK_KEIYAKU UKA " +
        "INNER JOIN MCM.MCM_UK_KIKAN UKB ON UKB.UK_KEIYAKU_ID = UKA.UK_KEIYAKU_ID " +
        "INNER JOIN MCM.MCM_UK_BRAND UKC ON UKC.UK_KIKAN_ID = UKB.UK_KIKAN_ID " +
        "INNER JOIN MCM.MCM_MA_BRAND_KOSEI BK ON BK.BRANDKOSEI_ID = UKC.BRANDKOSEI_ID " +
        "WHERE BK.PLANT_ID = :plantId AND UKA.JOTAI IN (2, 4)",
        nativeQuery = true)
    // 列の型（numeric／bigint）によって BigDecimal・Long のどちらでも返るため Number で受ける
    List<Number> findBrandkoseiIdsUsedByKeiyaku(@Param("plantId") Long plantId);

}
