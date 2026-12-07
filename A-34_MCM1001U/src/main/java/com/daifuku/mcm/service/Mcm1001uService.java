/**
 * 【変換元】Mcm1001uScreen.vb - SearchButton_Click() / SearchNonyusaki() / SearchPlant()
 *   元ファイル行数: 約4,296行（Screen.vb全体）
 *   MCM1001U（取引先見積依頼作成検索）サービスクラス
 *
 * @author MCM Migration Tool
 * @since v8
 */
package com.daifuku.mcm.service;

import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.dto.Mcm1001uNonyusakiDto;
import com.daifuku.mcm.dto.Mcm1001uPlantDto;
import com.daifuku.mcm.repository.Mcm1001uRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * MCM1001U 取引先見積依頼作成検索 サービス.
 *
 * 【変換元】Mcm1001uScreen.vb
 *   - SearchButton_Click() → search()
 *   - DataGridView_NONYUSAKI_SelectionChanged → getPlantByNonyusakiId()
 */
@Service
public class Mcm1001uService {

    private final Mcm1001uRepository repository;

    public Mcm1001uService(Mcm1001uRepository repository) {
        this.repository = repository;
    }

    // ========================================================
    // バリデーション
    // 【変換元】Mcm1001uScreen.vb - SearchButton_Click() 内の入力チェック
    // ========================================================

    public List<String> validate(String nonyusakiCd, String supportId,
            String nonyusakiNk, String plantNk, String etc) {
        List<String> errors = new ArrayList<>();
        if (isEmpty(nonyusakiCd) && isEmpty(supportId)
                && isEmpty(nonyusakiNk) && isEmpty(plantNk) && isEmpty(etc)) {
            errors.add("検索条件は、1項目以上選択して下さい。");
        }
        return errors;
    }

    // ========================================================
    // 納入先検索
    // 【変換元】Mcm1001uScreen.vb - SearchNonyusaki()
    //   ※ LIKEパラメータに%ワイルドカードを付与してRepositoryに渡す
    // ========================================================

    public List<Mcm1001uNonyusakiDto> searchNonyusaki(
            String nonyusakiCd, String supportId,
            String nonyusakiNk, String plantNk, String etc) {

        String cdParam = addPrefixWildcard(nonyusakiCd);
        String sidParam = addPrefixWildcard(supportId);
        String pnkParam = addWildcard(plantNk);

        return repository.searchNonyusaki(cdParam, sidParam, nonyusakiNk, pnkParam, etc);
    }

    // ========================================================
    // プラント検索（納入先ID指定）
    // 【変換元】Mcm1001uScreen.vb - DataGridView_NONYUSAKI_SelectionChanged
    // ========================================================

    public List<Mcm1001uPlantDto> getPlantByNonyusakiId(BigDecimal nonyusakiId) {
        return repository.searchPlant(nonyusakiId);
    }

    // ========================================================
    // プラント検索（検索条件付き）
    // ========================================================

    public List<Mcm1001uPlantDto> searchPlant(
            String nonyusakiCd, String supportId,
            String nonyusakiNk, String plantNk, String etc) {

        String cdParam = addPrefixWildcard(nonyusakiCd);
        String sidParam = addPrefixWildcard(supportId);
        String pnkParam = addWildcard(plantNk);

        return repository.searchPlantWithConditions(cdParam, sidParam, nonyusakiNk, pnkParam, etc);
    }

    /**
     * 検索条件＋納入先ID指定でプラント一覧を取得する（オンデマンド子表読込用）。
     */
    public List<Mcm1001uPlantDto> searchPlantForNonyusaki(
            String nonyusakiCd, String supportId,
            String nonyusakiNk, String plantNk, String etc,
            BigDecimal nonyusakiId) {
        if (nonyusakiId == null) {
            return List.of();
        }
        String cdParam = addPrefixWildcard(nonyusakiCd);
        String sidParam = addPrefixWildcard(supportId);
        String pnkParam = addWildcard(plantNk);

        return repository.searchPlantWithConditions(cdParam, sidParam, nonyusakiNk, pnkParam, etc, nonyusakiId);
    }

    /**
     * 検索条件＋複数納入先ID一括でプラント一覧を取得する（可視範囲先読み・バッチ取得用）。
     */
    public List<Mcm1001uPlantDto> searchPlantsForNonyusakis(
            String supportId, String plantNk, Collection<BigDecimal> nonyusakiIds) {
        if (nonyusakiIds == null || nonyusakiIds.isEmpty()) {
            return Collections.emptyList();
        }
        String sidParam = addPrefixWildcard(supportId);
        String pnkParam = addWildcard(plantNk);
        return repository.searchPlantsByNonyusakiIds(sidParam, pnkParam, nonyusakiIds);
    }

    // ========================================================
    // ユーティリティ
    // ========================================================

    // 【VB版準拠】入力値の [ は SQL Server の LIKE では範囲指定になるため、Oracle と同じく文字扱いにする（% _ はワイルドカードのまま）
    private String addPrefixWildcard(String value) {
        return isEmpty(value) ? null : SearchSqlUtils.likeLiteralBracket(value.trim()) + "%";
    }

    private String addWildcard(String value) {
        if (isEmpty(value)) {
            return null;
        }
        return "%" + SearchSqlUtils.likeLiteralBracket(value.trim()) + "%";
    }

    private static boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }
}
