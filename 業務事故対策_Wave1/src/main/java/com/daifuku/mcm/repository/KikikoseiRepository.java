package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daifuku.mcm.entity.KikikoseiEntity;
import com.daifuku.mcm.entity.KikikoseiEntity.Pk;

public interface KikikoseiRepository extends JpaRepository<KikikoseiEntity, Pk> {

    /**
     * プラント単位取得
     */
    List<KikikoseiEntity> findByPlantId(BigDecimal plantId);

    /**
     * 単一取得
     */
    KikikoseiEntity findByPlantIdAndKikikoseiId(BigDecimal plantId, BigDecimal kikikoseiId);

    /**
     * 付替え元プラントの機器構成を表示順で取得
     * Service: findByPlantIdOrderByHyojijun(plantIdMoto)
     */
    List<KikikoseiEntity> findByPlantIdOrderByHyojijunAsc(BigDecimal plantId);

    /**
     * プラントID更新
     * 【想定変換元】MCM0021U 付替え処理
     *
     * 指定された機器構成IDのプラントIDを付替え先へ更新する。
     * 監査項目（LASTUPDATE_BY / LASTUPDATE_DT）も同時更新する。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE MCM.MCM_MA_KIKIKOSEI
           SET PLANT_ID = :plantIdSaki,
               LASTUPDATE_BY = :loginUser,
               LASTUPDATE_DT = :now
         WHERE KIKIKOSEI_ID = :koseiId
        """, nativeQuery = true)
    int updatePlantId(
            @Param("koseiId") BigDecimal koseiId,
            @Param("plantIdSaki") BigDecimal plantIdSaki,
            @Param("loginUser") String loginUser,
            @Param("now") LocalDateTime now
    );

    /**
     * セット数減算
     * 【想定変換元】MCM0021U 一部付替え時の残数調整
     *
     * SET_NM = SET_NM - :decrementValue
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE MCM.MCM_MA_KIKIKOSEI
           SET SET_NM = SET_NM - :decrementValue,
               LASTUPDATE_BY = :loginUser,
               LASTUPDATE_DT = :now
         WHERE KIKIKOSEI_ID = :koseiId
        """, nativeQuery = true)
    int decrementSetNm(
            @Param("koseiId") BigDecimal koseiId,
            @Param("decrementValue") BigDecimal decrementValue,
            @Param("loginUser") String loginUser,
            @Param("now") LocalDateTime now
    );

    /**
     * セット数加算
     * 【想定変換元】MCM0021U 新規構成への統合時など
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE MCM.MCM_MA_KIKIKOSEI
           SET SET_NM = SET_NM + :incrementValue,
               LASTUPDATE_BY = :loginUser,
               LASTUPDATE_DT = :now
         WHERE KIKIKOSEI_ID = :koseiId
        """, nativeQuery = true)
    int incrementSetNm(
            @Param("koseiId") BigDecimal koseiId,
            @Param("incrementValue") BigDecimal incrementValue,
            @Param("loginUser") String loginUser,
            @Param("now") LocalDateTime now
    );

    /**
     * 機器構成IDの最大値取得（新規採番用）
     * Service側で別Repositoryから取得している場合は不要だが、
     * KikikoseiRepository側にもあると保守上便利である。
     */
    @Query("SELECT COALESCE(MAX(e.kikikoseiId), 0) FROM KikikoseiEntity e")
    BigDecimal findMaxKikikoseiId();

    /**
     * 表示順の最大値取得（付替え先プラント用）
     */
    @Query("SELECT COALESCE(MAX(e.hyojijun), 0) FROM KikikoseiEntity e WHERE e.plantId = :plantId")
    BigDecimal findMaxHyojijunByPlantId(@Param("plantId") BigDecimal plantId);
    
    /**
     * 【変換元】Mcm0013uScreen.vb — BeforeDeleteKotaiCheck
     * 機器個体管理テーブルでの使用件数チェック
     */
    @Query(value = "SELECT COUNT(*) FROM MCM.MCM_MA_KIKIKOTAIKANRI WHERE KIKIKOSEI_ID = :kikikoseiId",
           nativeQuery = true)
    long countKotaikanriByKikikoseiId(@Param("kikikoseiId") BigDecimal kikikoseiId);

    /**
     * 【変換元】Mcm0013uScreen.vb — BeforeDeleteMeisaiCheck
     * 機器明細テーブルでの使用件数チェック
     */
    @Query(value = "SELECT COUNT(*) FROM MCM.MCM_MA_KIKIMEISAI WHERE KIKIKOSEI_ID = :kikikoseiId",
           nativeQuery = true)
    long countMeisaiByKikikoseiId(@Param("kikikoseiId") BigDecimal kikikoseiId);
    
    // ★ Part 2 追加: D-008 行追加時に既存行の必須チェック用
    /**
     * 【変換元】Mcm0013uScreen.vb — MCMMAKOSEIROWINSERTBUTTON_Click
     *   元コード: For Each row As ... In DataSet.MCM_MA_KIKIKOSEI
     *             If IsNullOrEmpty(row.KIKIKOSEI_NK) Or row.SET_NM Is Nothing Or
     *                IsNullOrEmpty(row.TANI) Then → MSG_0054
     *
     * 必須項目（構成名・セット数・単位）が未入力の構成行を検索
     */
    @Query("SELECT e FROM KikikoseiEntity e WHERE e.plantId = :plantId " +
           "AND (e.kikikoseiNk IS NULL OR TRIM(e.kikikoseiNk) = '' " +
           " OR e.setNm IS NULL " +
           " OR e.tani IS NULL OR TRIM(e.tani) = '')")
    List<KikikoseiEntity> findIncompleteRowsByPlantId(@Param("plantId") BigDecimal plantId);

    // ★ Part 2 追加: D-005 同時実行対策 — ネイティブクエリでロック付きMAX取得
    /**
     * SQL Server の UPDLOCK, HOLDLOCK ヒントで同時実行時のID重複・レンジ競合を防止
     * VB.NET では DataSet が仮ID（負数）を使い DB 保存時に正式 ID を振る方式だったが、
     * Java では即時に正式IDを確定するため、同時実行対策が必要
     */
    @Query(value = "SELECT COALESCE(MAX(KIKIKOSEI_ID), 0) FROM MCM.MCM_MA_KIKIKOSEI WITH (UPDLOCK, HOLDLOCK)",
           nativeQuery = true)
    BigDecimal findMaxKikikoseiIdWithLock();
}