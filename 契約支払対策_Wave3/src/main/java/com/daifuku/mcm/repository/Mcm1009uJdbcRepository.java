package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.dto.Mcm1009uRowDto;
import com.daifuku.mcm.form.Mcm1009uForm;

/**
 * 【変換元】Mcm1009u_MCM_1003_VTableAdapter.xml
 *           Mcm1009uDataSet.Designer.vb - MCM_TK_SIHARAIMEISAITableAdapter.MinTsuki
 *   MCM1009U パック契約・解約 JdbcTemplate Repository
 *   Oracle->SQL Server: INSTR->CHARINDEX, ||->+, TO_NUMBER->CAST, NVL->ISNULL
 */
@Repository
public class Mcm1009uJdbcRepository {

    /*
     * 【VB版準拠】LIKE の ESCAPE 句（入力した % _ を文字扱いにする処理）は廃止した。
     *   VB版は入力値をそのまま LIKE に渡すため、% はワイルドカードとして使える。
     */

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    /**
     * 【変換元】Mcm1009u_MCM_1003_VTableAdapter.xml
     *   MCM_1003_V ビュー検索（PACK_FLG=1 固定条件付き）
     */
    public List<Mcm1009uRowDto> search(Mcm1009uForm form, String jotaiStr) {
        StringBuilder sql = new StringBuilder();
        MapSqlParameterSource params = new MapSqlParameterSource();

        sql.append("SELECT DISTINCT ");
        sql.append("  TVA.TM_IRAI_ID, TVA.TM_KEIYAKUJIKAN_ID, TVA.JOTAI, ");
        sql.append("  TVA.TM_IRAI_NO, TVA.MITSUMORI_DT, TVA.IRAITANTOSYA, ");
        sql.append("  TVA.KEIYAKUJIKANTAI, ");
        // Oracle: KEIYAKU_NO || ' ' || FUSEI -> SQL Server: + concatenation
        // 【VB準拠 通番1547】契約NOが空文字/NULLで登録された契約も「------」でリンク表示する（契約が存在する行のみ）
        String contractNoDisplay = "CASE WHEN TVA.TK_KEIYAKU_ID IS NOT NULL AND LTRIM(RTRIM(ISNULL(TVA.KEIYAKU_NO,'')))='' "
                + "THEN N'------' ELSE TVA.KEIYAKU_NO END";
        sql.append("  CASE WHEN TVA.FUSEI IS NOT NULL ");
        sql.append("       THEN ").append(contractNoDisplay).append(" + ' ' + TVA.FUSEI ");
        sql.append("       ELSE ").append(contractNoDisplay).append(" END AS KEIYAKU_NO, ");
        sql.append("  TVA.PACK_FLG, TVA.FUSEI, ");
        sql.append("  TVA.TORIHIKISAKI_ID, TVA.TORIHIKISAKI_CD, TVA.TORIHIKISAKI_NK, ");
        sql.append("  TVA.NONYUSAKI_ID, TVA.NONYUSAKI_CD, TVA.NONYUSAKI_NK, ");
        sql.append("  TVA.KYUNONYUSAKI_NK, TVA.NONYUSAKIKOJO_NK, ");
        sql.append("  TVA.PLANT_ID, TVA.SUPPORT_ID, TVA.PLANT_NK, ");
        sql.append("  TVA.HOSYUHOHO, TVA.TENKENUMU, TVA.TENKENKANOYOBI, TVA.YAKANTAIOUMU, ");
        sql.append("  TVA.KEIYAKU_DT, TVA.KAIYAKU_DT, ");
        sql.append("  TVA.MITSUMORI_IRAI, TVA.MITSUMORI_COPY, TVA.MITSUMORI_DEL, ");
        sql.append("  TVA.KEIYAKU_KEIYAKU, TVA.KEIYAKU_DEL, ");
        sql.append("  TVA.TK_KEIYAKU_ID, TVA.SHONINJOTAI, TVA.KAITOKIZITSU_DT, ");
        /*
         * 【VB準拠】排他制御：契約破棄で更新する2テーブルの検索時点の LASTUPDATE_DT。
         *   VB版は TableAdapter.Update の WHERE 句に Original_LASTUPDATE_DT を持ち、
         *   更新0件で DBConcurrencyException → FWM_0009 としていた。
         *   主キーによる1行参照のため、DISTINCT の結果件数は変わらない。
         */
        sql.append("  (SELECT TKX.LASTUPDATE_DT FROM MCM.MCM_TK_KEIYAKU TKX ");
        sql.append("    WHERE TKX.TK_KEIYAKU_ID = TVA.TK_KEIYAKU_ID) AS TK_LASTUPDATE_DT, ");
        sql.append("  (SELECT TMX.LASTUPDATE_DT FROM MCM.MCM_TM_KEIYAKUJIKAN TMX ");
        sql.append("    WHERE TMX.TM_KEIYAKUJIKAN_ID = TVA.TM_KEIYAKUJIKAN_ID) AS TM_LASTUPDATE_DT, ");
        /*
         * 【不具合修正】SQL Serverは SELECT DISTINCT と ORDER BY を併用する場合、
         *   ORDER BY で使用する式（列そのものでなく変換式でも）が SELECT 一覧に
         *   同一の形で含まれていないとエラーになる（SQL state S0001, error 145）。
         *   TRY_CAST(...) をORDER BYでのみ使っていたため発生していた。
         *   ORDER BY句と同一式をSELECT一覧に追加する（並び順の仕様自体は変更なし）。
         */
        sql.append("  TRY_CAST(TVA.KEIYAKUJIKANTAI AS DECIMAL) AS KEIYAKUJIKANTAI_SORT, ");
        // 【MCM1009U No.1】SELECT DISTINCT 併用時の Oracle NULL 順補正（error 145 回避のため SELECT 句にも含める）
        sql.append("  CASE WHEN TVA.TM_IRAI_NO IS NULL THEN 0 ELSE 1 END AS TM_IRAI_NO_NULL_ORDER, ");
        sql.append("  CASE WHEN TRY_CAST(TVA.KEIYAKUJIKANTAI AS DECIMAL) IS NULL THEN 1 ELSE 0 END AS KEIYAKUJIKANTAI_NULL_ORDER ");

        sql.append("FROM MCM.MCM_1003_V TVA, MCM.MCM_TM_MITSUMORI TMA ");

        sql.append("WHERE TVA.TM_IRAI_ID = TMA.TM_IRAI_ID ");
        /*
         * 【変換元】CONDITION: TMA.PACK_FLG = 1
         *   MCM1009U固有の固定条件。判定対象は実テーブル MCM_TM_MITSUMORI であり、
         *   ビュー側の TVA.PACK_FLG ではない点に注意（旧SQL準拠）。
         */
        sql.append("  AND TMA.PACK_FLG = :packFlg ");
        params.addValue("packFlg", com.daifuku.mcm.constants.Mcm1009uConstants.PACK_FLG_ON);

        /*
         * 【変換元】CONDITION SUFFIX="%"  → 前方一致
         *   元コード: TVA.TORIHIKISAKI_CD LIKE :{0}   (PREFIX指定なし)
         */
        // 【VB版準拠】以下の文字列検索は Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。
        //   LIKE の [ は文字扱い（forwardMatch / partialMatch でエスケープ）
        if (isNotBlank(form.getTorihikisakiCd())) {
            sql.append("  AND TVA.TORIHIKISAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :torihikisakiCd ");
            params.addValue("torihikisakiCd", forwardMatch(form.getTorihikisakiCd()));
        }
        /* 【変換元】CONDITION PREFIX="%" SUFFIX="%" → 部分一致 */
        if (isNotBlank(form.getTorihikisakiNk())) {
            sql.append("  AND UPPER(TVA.TORIHIKISAKI_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:torihikisakiNk) ");
            params.addValue("torihikisakiNk", partialMatch(form.getTorihikisakiNk()));
        }
        /* 【変換元】CONDITION SUFFIX="%" → 前方一致 */
        if (isNotBlank(form.getNonyusakiCd())) {
            sql.append("  AND TVA.NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :nonyusakiCd ");
            params.addValue("nonyusakiCd", forwardMatch(form.getNonyusakiCd()));
        }
        /*
         * 【変換元】CONDITION PREFIX="%" SUFFIX="%" → 部分一致（4項目連結の横断検索）
         *   Oracle: NONYUSAKI_NK || ' ' || KYUNONYUSAKI_NK || ' ' || NONYUSAKIKANA_KN || ' ' || NONYUSAKIEIMEI_EN
         *   → SQL Server: + 連結。NULL伝播を避けるため ISNULL を付与。
         */
        if (isNotBlank(form.getNonyusakiNk())) {
            sql.append("  AND UPPER(ISNULL(TVA.NONYUSAKI_NK,'') + ' ' ");
            sql.append("         + ISNULL(TVA.KYUNONYUSAKI_NK,'') + ' ' ");
            sql.append("         + ISNULL(TVA.NONYUSAKIKANA_KN,'') + ' ' ");
            sql.append("         + ISNULL(TVA.NONYUSAKIEIMEI_EN,'')) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:nonyusakiNk) ");
            params.addValue("nonyusakiNk", partialMatch(form.getNonyusakiNk()));
        }
        /* 【変換元】CONDITION SUFFIX="%" → 前方一致 */
        if (isNotBlank(form.getSupportId())) {
            sql.append("  AND TVA.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE :supportId ");
            params.addValue("supportId", forwardMatch(form.getSupportId()));
        }
        /* 【変換元】CONDITION PREFIX="%" SUFFIX="%" → 部分一致 */
        if (isNotBlank(form.getPlantNk())) {
            sql.append("  AND UPPER(TVA.PLANT_NK) COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE UPPER(:plantNk) ");
            params.addValue("plantNk", partialMatch(form.getPlantNk()));
        }
        // Oracle: INSTR(:jotai, TVA.JOTAI) > 0 -> SQL Server: CHARINDEX(TVA.JOTAI, :jotai) > 0
        if (isNotBlank(jotaiStr)) {
            sql.append("  AND CHARINDEX(TVA.JOTAI COLLATE ").append(SearchSqlUtils.BIN)
               .append(", :jotai COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.addValue("jotai", jotaiStr);
        }

        /*
         * 【変換元】ORDERBY: TVA.TM_IRAI_NO DESC, TO_NUMBER(TVA.KEIYAKUJIKANTAI) ASC
         *   KEIYAKUJIKANTAI が空文字/非数値の行で CAST が実行時エラーになるため、
         *   MCM1003U（同一ビューを扱う既存実装）と同じく TRY_CAST を使用する。
         *   並び順そのものは旧仕様と同一。
         */
        // 【MCM1009U No.1】Oracle 互換の NULL 並び順（DESC=NULLS FIRST / ASC=NULLS LAST）を明示する。
        sql.append("ORDER BY TM_IRAI_NO_NULL_ORDER ASC, TVA.TM_IRAI_NO DESC, KEIYAKUJIKANTAI_NULL_ORDER ASC, KEIYAKUJIKANTAI_SORT ASC ");

        return jdbc.query(sql.toString(), params,
                new BeanPropertyRowMapper<>(Mcm1009uRowDto.class));
    }

    /**
     * 契約破棄の対象行が、本画面（パック契約）の検索対象として実在するかを検証する。
     *
     * 【追加理由】旧VB版は画面グリッド上で選択された行からのみ ID を取得するため、
     *   「取引先契約IDと取引先見積契約時間IDの組み合わせ」および
     *   「PACK_FLG=1 であること」が構造的に保証されていた。
     *   Web版は POST パラメータで ID を受け取るため、hidden改ざん・URL直接送信により
     *   別画面（店舗直契約）や無関係な契約を破棄できてしまう。
     *   旧仕様と同じ前提を成立させるため、検索SQLと同一の固定条件でサーバー側検証する。
     *
     * @return 組み合わせが有効なら true
     */
    public boolean existsSearchTarget(BigDecimal tkKeiyakuId, BigDecimal tmKeiyakujikanId) {
        String sql = "SELECT COUNT(*) "
                + "FROM MCM.MCM_1003_V TVA "
                + "  INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TVA.TM_IRAI_ID = TMA.TM_IRAI_ID "
                + "WHERE TMA.PACK_FLG = :packFlg "
                + "  AND TVA.TK_KEIYAKU_ID = :tkKeiyakuId "
                + "  AND TVA.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId ";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("packFlg", com.daifuku.mcm.constants.Mcm1009uConstants.PACK_FLG_ON);
        params.addValue("tkKeiyakuId", tkKeiyakuId);
        params.addValue("tmKeiyakujikanId", tmKeiyakujikanId);
        Integer count = jdbc.queryForObject(sql, params, Integer.class);
        return count != null && count > 0;
    }

    // ======================================== 【VB準拠】排他制御（契約破棄）

    /**
     * 【VB準拠】契約破棄で更新する取引先契約をロックし、現在の JOTAI / LASTUPDATE_DT を取得する。
     *   WITH (UPDLOCK, HOLDLOCK) により、比較から UPDATE までの間に他の更新が割り込まないようにする。
     *
     * @return 0件（他の実施者が削除済み）または1件
     */
    public List<java.util.Map<String, Object>> lockTkKeiyaku(BigDecimal tkKeiyakuId) {
        return jdbc.queryForList(
                "SELECT JOTAI, LASTUPDATE_DT FROM MCM.MCM_TK_KEIYAKU WITH (UPDLOCK, HOLDLOCK) "
                + "WHERE TK_KEIYAKU_ID = :id",
                new MapSqlParameterSource("id", tkKeiyakuId));
    }

    /** 【VB準拠】契約破棄で更新する取引先見積契約時間をロックし、現在の JOTAI / LASTUPDATE_DT を取得する。 */
    public List<java.util.Map<String, Object>> lockTmKeiyakujikan(BigDecimal tmKeiyakujikanId) {
        return jdbc.queryForList(
                "SELECT JOTAI, LASTUPDATE_DT FROM MCM.MCM_TM_KEIYAKUJIKAN WITH (UPDLOCK, HOLDLOCK) "
                + "WHERE TM_KEIYAKUJIKAN_ID = :id",
                new MapSqlParameterSource("id", tmKeiyakujikanId));
    }

    /**
     * 【VB準拠】取引先契約の状態を更新する（VB: MCM_TK_KEIYAKUTableAdapter.Update）。
     *   VB版の UPDATE 文と同じく WHERE 句に更新前の LASTUPDATE_DT（Original_LASTUPDATE_DT）を指定する。
     *   既に指定の状態（破棄）の場合も0件とする（Web版の二重破棄防止。従来の updateJotaiIfChanged と同じ条件）。
     *
     * @param originalLastupdateDt ロックして読んだ DB の LASTUPDATE_DT
     * @return 更新件数（0件＝他の実施者が変更済み）
     */
    public int updateTkKeiyakuJotai(BigDecimal tkKeiyakuId, String jotai, String lastupdateBy,
                                    java.time.LocalDateTime lastupdateDt,
                                    java.time.LocalDateTime originalLastupdateDt) {
        MapSqlParameterSource params = versionParams(tkKeiyakuId, jotai, lastupdateBy, lastupdateDt, originalLastupdateDt);
        return jdbc.update(
                "UPDATE MCM.MCM_TK_KEIYAKU SET JOTAI = :jotai, LASTUPDATE_DT = :lastupdateDt, LASTUPDATE_BY = :lastupdateBy "
                + "WHERE TK_KEIYAKU_ID = :id "
                + "  AND (JOTAI IS NULL OR JOTAI <> :jotai) "
                + "  AND ((:original IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = :original)",
                params);
    }

    /**
     * 【VB準拠】取引先見積契約時間の状態を更新する（VB: MCM_TM_KEIYAKUJIKANTableAdapter.Update）。
     *   WHERE 句に更新前の LASTUPDATE_DT（Original_LASTUPDATE_DT）を指定する。
     *
     * @return 更新件数（0件＝他の実施者が変更済み）
     */
    public int updateTmKeiyakujikanJotai(BigDecimal tmKeiyakujikanId, String jotai, String lastupdateBy,
                                         java.time.LocalDateTime lastupdateDt,
                                         java.time.LocalDateTime originalLastupdateDt) {
        MapSqlParameterSource params = versionParams(tmKeiyakujikanId, jotai, lastupdateBy, lastupdateDt, originalLastupdateDt);
        return jdbc.update(
                "UPDATE MCM.MCM_TM_KEIYAKUJIKAN SET JOTAI = :jotai, LASTUPDATE_DT = :lastupdateDt, LASTUPDATE_BY = :lastupdateBy "
                + "WHERE TM_KEIYAKUJIKAN_ID = :id "
                + "  AND ((:original IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = :original)",
                params);
    }

    private static MapSqlParameterSource versionParams(BigDecimal id, String jotai, String lastupdateBy,
                                                       java.time.LocalDateTime lastupdateDt,
                                                       java.time.LocalDateTime originalLastupdateDt) {
        return new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("jotai", jotai)
                .addValue("lastupdateBy", lastupdateBy)
                .addValue("lastupdateDt", java.sql.Timestamp.valueOf(lastupdateDt), java.sql.Types.TIMESTAMP)
                .addValue("original", originalLastupdateDt == null ? null
                        : java.sql.Timestamp.valueOf(originalLastupdateDt), java.sql.Types.TIMESTAMP);
    }

    /**
     * 【変換元】MCM_TK_SIHARAIMEISAITableAdapter.MinTsuki(tkKeiyakuId)
     *   元SQL: SELECT TKK.TSUKI
     *          FROM MCM_TK_SIHARAIMEISAI TKK, MCM_TK_SIHARAI TKJ,
     *               MCM_TK_KIKAN TKB, MCM_TK_KEIYAKU TKA
     *          WHERE TKK.TK_SIHARAI_ID = TKJ.TK_SIHARAI_ID
     *            AND TKJ.TK_KIKAN_ID   = TKB.TK_KIKAN_ID
     *            AND TKB.TK_KEIYAKU_ID = TKA.TK_KEIYAKU_ID
     *            AND TKA.TK_KEIYAKU_ID = :tkKeiyakuId
     *
     *   ※旧SQLは MIN() を持たず ExecuteScalar で「最初の1行」を取得していた（順序不定）。
     *     メソッド名（MinTsuki）と利用箇所（支払発生済み＝過去月の有無判定）の意図に従い
     *     MIN() を明示する。結果として判定が決定的になる（判定条件自体は変更なし）。
     *
     * @return 支払明細が存在しない場合は null
     */
    public String findMinTsukiByTkKeiyakuId(BigDecimal tkKeiyakuId) {
        String sql = "SELECT MIN(TKK.TSUKI) "
                + "FROM MCM.MCM_TK_SIHARAIMEISAI TKK "
                + "  INNER JOIN MCM.MCM_TK_SIHARAI TKJ ON TKK.TK_SIHARAI_ID = TKJ.TK_SIHARAI_ID "
                + "  INNER JOIN MCM.MCM_TK_KIKAN TKB ON TKJ.TK_KIKAN_ID = TKB.TK_KIKAN_ID "
                + "  INNER JOIN MCM.MCM_TK_KEIYAKU TKA ON TKB.TK_KEIYAKU_ID = TKA.TK_KEIYAKU_ID "
                + "WHERE TKA.TK_KEIYAKU_ID = :tkKeiyakuId ";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("tkKeiyakuId", tkKeiyakuId);
        return jdbc.queryForObject(sql, params, String.class);
    }

    /*
     * VB版（CPDBUtility.GetReplaceString）と同じく、入力値の前後に % を付けるだけにする。
     * 入力した「%」「_」は LIKE のワイルドカードとして働く（従来は ESCAPE で文字扱いにしていた）。
     * 【VB版準拠】入力した「[」は SQL Server では範囲指定になるため、Oracle と同じく文字扱いにする。
     */
    /** 前方一致（旧SQL: SUFFIX="%" のみ。非空白値はトリムしない） */
    private String forwardMatch(String value) {
        return SearchSqlUtils.likeLiteralBracket(value) + "%";
    }

    /** 部分一致（旧SQL: PREFIX="%" SUFFIX="%"。非空白値はトリムしない） */
    private String partialMatch(String value) {
        return "%" + SearchSqlUtils.likeLiteralBracket(value) + "%";
    }

    private boolean isNotBlank(String s) {
        return !SearchSqlUtils.isBlankVb(s);
    }
}
