package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.constants.Mcm1010uConstants;
import com.daifuku.mcm.dto.Mcm1010uRowDto;
import com.daifuku.mcm.form.Mcm1010uForm;

/**
 * 【変換元】Mcm1010u_MCM_1003_VTableAdapter.xml
 *           Mcm1010uDataSet.Designer.vb - MCM_TK_SIHARAIMEISAITableAdapter.MinTsuki
 *   MCM1010U 店舗直契約・解約 JdbcTemplate Repository
 *
 *   MCM1009Uとの差分（旧SQL準拠）:
 *     - FROM句 : MCM_MA_DTSPLANT MAP, MCM_MA_TENPO MAR 追加（内部結合 / カンマ結合）
 *     - WHERE句: TMA.TENPO_FLG = 1
 *                TVA.SUPPORT_ID = REPLACE(REPLACE(UPPER(MAP.PLA_CODE),'P',''),'-','')
 *                MAP.STA_CODE   = MAR.JIGYOSHO_CD
 *     - SELECT句: MAR.JIGYOSHO_CD, MAR.MEISHO4_NK 追加
 *     - ※ フラグ列そのものの SELECT は MCM1009U と同じく TVA.PACK_FLG（旧SQL準拠）
 *
 *   Oracle->SQL Server: INSTR->CHARINDEX, ||->+, TO_NUMBER->CAST, NVL->ISNULL
 */
@Repository
public class Mcm1010uJdbcRepository {

    /*
     * 【VB版準拠】LIKE の ESCAPE 句（入力した % _ を文字扱いにする処理）は廃止した。
     *   VB版は入力値をそのまま LIKE に渡すため、% はワイルドカードとして使える。
     */

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    /**
     * 【変換元】Mcm1010u_MCM_1003_VTableAdapter.xml
     *   MCM_1003_V + MCM_TM_MITSUMORI + MCM_MA_DTSPLANT + MCM_MA_TENPO 結合検索
     *   TENPO_FLG=1 固定条件付き
     */
    public List<Mcm1010uRowDto> search(Mcm1010uForm form, String jotaiStr) {
        StringBuilder sql = new StringBuilder();
        MapSqlParameterSource params = new MapSqlParameterSource();

        // --- SELECT ---
        sql.append("SELECT DISTINCT ");
        sql.append("  TVA.TM_IRAI_ID, TVA.TM_KEIYAKUJIKAN_ID, TVA.JOTAI, ");
        sql.append("  TVA.TM_IRAI_NO, TVA.MITSUMORI_DT, TVA.IRAITANTOSYA, ");
        sql.append("  TVA.KEIYAKUJIKANTAI, ");
        // Oracle: KEIYAKU_NO || ' ' || FUSEI -> SQL Server: + concatenation
        // 【VB準拠・通番1573】Oracleでは空文字がNULL扱いとなりビューのNVLで'------'になるが、
        // SQL Serverでは空文字''がそのまま返り不可視リンクになるため、契約IDがあり契約NOが空文字の場合は'------'で補完する。
        sql.append("  CASE WHEN TVA.FUSEI IS NOT NULL ");
        sql.append("       THEN (CASE WHEN TVA.TK_KEIYAKU_ID IS NOT NULL AND LTRIM(RTRIM(ISNULL(TVA.KEIYAKU_NO,'')))='' THEN N'------' ELSE TVA.KEIYAKU_NO END) + ' ' + TVA.FUSEI ");
        sql.append("       ELSE (CASE WHEN TVA.TK_KEIYAKU_ID IS NOT NULL AND LTRIM(RTRIM(ISNULL(TVA.KEIYAKU_NO,'')))='' THEN N'------' ELSE TVA.KEIYAKU_NO END) END AS KEIYAKU_NO, ");
        /*
         * 【不具合修正】旧実装は TVA.TENPO_FLG を SELECT していたが、
         *   MCM_1003_V に TENPO_FLG 列は存在しない（Mcm1010uDataSet.xsd で確認済み）。
         *   旧SQLの SELECT 句も TVA.PACK_FLG であり、TENPO_FLG は
         *   MCM_TM_MITSUMORI 側の「抽出条件」としてのみ使用される。
         */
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
        // MCM1010U固有: MCM_MA_TENPO結合列
        sql.append("  MAR.JIGYOSHO_CD, MAR.MEISHO4_NK, ");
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
         *   ORDER BY の式が SELECT 一覧に含まれていないとエラーになる（error 145:
         *   "ORDER BY items must appear in the select list if SELECT DISTINCT is specified."）。
         *   TRY_CAST(...) を ORDER BY でのみ使っていたため検索時に500エラーとなっていた。
         *   MCM1009U と同じく同一式を SELECT 一覧に追加する。
         *   KEIYAKUJIKANTAI は既に SELECT 済みのため、DISTINCT の結果件数・並び順は変わらない。
         */
        sql.append("  TRY_CAST(TVA.KEIYAKUJIKANTAI AS DECIMAL) AS KEIYAKUJIKANTAI_SORT ");

        // --- FROM ---
        /*
         * 【変換元】FROM: MCM_1003_V TVA, MCM_TM_MITSUMORI TMA,
         *                MCM_MA_DTSPLANT MAP, MCM_MA_TENPO MAR
         *   旧SQLはカンマ結合＋WHERE条件、すなわち全て内部結合（INNER JOIN）。
         *   外部結合ではないため、DTSプラント／店舗マスタが存在しない契約は
         *   結果に含まれない（旧仕様どおり）。
         */
        sql.append("FROM MCM.MCM_1003_V TVA ");
        sql.append("  , MCM.MCM_TM_MITSUMORI TMA ");
        sql.append("  , MCM.MCM_MA_DTSPLANT MAP ");
        sql.append("  , MCM.MCM_MA_TENPO MAR ");

        // --- WHERE（固定条件） ---
        sql.append("WHERE TVA.TM_IRAI_ID = TMA.TM_IRAI_ID ");
        /*
         * 【変換元】CONDITION: TMA.TENPO_FLG = 1
         *   MCM1010U固有の固定条件。判定対象は実テーブル MCM_TM_MITSUMORI(TMA)。
         */
        sql.append("  AND TMA.TENPO_FLG = :tenpoFlg ");
        params.addValue("tenpoFlg", Mcm1010uConstants.TENPO_FLG_ON);
        /*
         * 【変換元】CONDITION:
         *   TVA.SUPPORT_ID = REPLACE(REPLACE(UPPER(MAP.PLA_CODE),'P',''),'-','')
         * 【VB準拠・通番1576】OracleのVARCHAR2バイナリ比較に合わせ、REPLACE・等号比較とも
         *   COLLATE Japanese_BIN2 を明示し、SQL Server の '=' が無視する末尾空白の違いも
         *   LEN(x + N'.') = LEN(y + N'.') で区別する。
         */
        sql.append("  AND TVA.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN)
                .append(" = REPLACE(REPLACE(UPPER(MAP.PLA_CODE) COLLATE ").append(SearchSqlUtils.BIN)
                .append(", N'P', N''), N'-', N'') COLLATE ").append(SearchSqlUtils.BIN)
                .append(" AND LEN(TVA.SUPPORT_ID + N'.') = LEN(REPLACE(REPLACE(UPPER(MAP.PLA_CODE) COLLATE ")
                .append(SearchSqlUtils.BIN).append(", N'P', N''), N'-', N'') + N'.') ");
        /* 【変換元】CONDITION: MAP.STA_CODE = MAR.JIGYOSHO_CD（バイナリ比較＋末尾空白区別） */
        sql.append("  AND MAP.STA_CODE COLLATE ").append(SearchSqlUtils.BIN)
                .append(" = MAR.JIGYOSHO_CD COLLATE ").append(SearchSqlUtils.BIN)
                .append(" AND LEN(MAP.STA_CODE + N'.') = LEN(MAR.JIGYOSHO_CD + N'.') ");

        // --- WHERE（動的条件） ---
        // 【VB版準拠】以下の文字列検索は Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。
        //   LIKE の [ は文字扱い（forwardMatch / partialMatch でエスケープ）
        /* 【変換元】CONDITION SUFFIX="%" → 前方一致 */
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
        /* 【変換元】CONDITION PREFIX="%" SUFFIX="%" → 部分一致（4項目連結） */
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
        // Oracle: INSTR(:jotai, TVA.JOTAI) > 0 -> SQL Server: CHARINDEX(TVA.JOTAI, :jotai) > 0（バイナリ比較）
        if (isNotBlank(jotaiStr)) {
            sql.append("  AND CHARINDEX(TVA.JOTAI COLLATE ").append(SearchSqlUtils.BIN)
                    .append(", :jotai COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.addValue("jotai", jotaiStr);
        }

        /*
         * 【変換元】ORDERBY: TVA.TM_IRAI_NO DESC, TO_NUMBER(TVA.KEIYAKUJIKANTAI) ASC
         *   非数値・空文字による実行時エラーを避けるため TRY_CAST を使用（並び順は同一）。
         */
        sql.append("ORDER BY TVA.TM_IRAI_NO DESC, KEIYAKUJIKANTAI_SORT ASC ");

        return jdbc.query(sql.toString(), params,
                new BeanPropertyRowMapper<>(Mcm1010uRowDto.class));
    }

    /**
     * 契約破棄の対象行が、本画面（店舗直契約）の検索対象として実在するかを検証する。
     *
     * 【追加理由】Mcm1009uJdbcRepository#existsSearchTarget と同旨。
     *   旧VB版はグリッド選択行からのみIDを取得するため組み合わせが保証されていたが、
     *   Web版はPOSTパラメータを受け取るため、サーバー側で
     *   「TENPO_FLG=1 かつ 契約IDと契約時間IDの組み合わせが実在」することを検証する。
     *   これによりMCM1009U側の契約をMCM1010UのURLから破棄する経路も遮断する。
     */
    public boolean existsSearchTarget(BigDecimal tkKeiyakuId, BigDecimal tmKeiyakujikanId) {
        String sql = "SELECT COUNT(*) "
                + "FROM MCM.MCM_1003_V TVA "
                + "  INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TVA.TM_IRAI_ID = TMA.TM_IRAI_ID "
                + "WHERE TMA.TENPO_FLG = :tenpoFlg "
                + "  AND TVA.TK_KEIYAKU_ID = :tkKeiyakuId "
                + "  AND TVA.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId ";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("tenpoFlg", Mcm1010uConstants.TENPO_FLG_ON);
        params.addValue("tkKeiyakuId", tkKeiyakuId);
        params.addValue("tmKeiyakujikanId", tmKeiyakujikanId);
        Integer count = jdbc.queryForObject(sql, params, Integer.class);
        return count != null && count > 0;
    }

    // ======================================== 【VB準拠】排他制御（契約破棄）※ MCM1009U と同一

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
     *   ※ MCM1009Uと同一SQL。旧SQLの ExecuteScalar（順序不定の先頭1行）を
     *      メソッド名・用途に合わせ MIN() で決定的にしている。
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

    /**
     * 指定機能IDに対するログイン担当者の利用権限区分（RIYOKENGEN_KBN）を取得する。
     *
     * 【変換元】CPSettingInfo.GetUserInfo.GetAuthorityDivision(functionId)
     *   SQLは Mcm0010uService / Mcm0012uService / Mcm0021uService#findAuthorityDivision と同一。
     *
     * @return 権限が存在しない場合は null
     */
    public String findRiyokengenKbn(String loginId, String functionId) {
        String sql = "SELECT MAX(C.RIYOKENGEN_KBN) FROM MCM.MCM_MO_TANTO A "
                + "JOIN MCM.MCM_MO_TANTOKENGEN B ON B.TANTO_ID = A.TANTO_ID "
                + "JOIN MCM.MCM_MO_KENGENKOSEI C ON C.KENGENBUNRUI_ID = B.KENGENBUNRUI_ID "
                + "  AND C.RIYOKENGEN_KBN = B.RIYOKENGEN_KBN "
                + "JOIN MCM.MCM_MO_KENGENBUNRUI D ON D.KENGENBUNRUI_ID = C.KENGENBUNRUI_ID "
                + "JOIN MCM.MCM_MO_KINO E ON E.KINO_ID = C.KINO_ID "
                + "WHERE A.LOGIN_ID = :loginId AND E.KINO_ID = :functionId";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("loginId", loginId);
        params.addValue("functionId", functionId);
        try {
            return jdbc.queryForObject(sql, params, String.class);
        } catch (org.springframework.dao.EmptyResultDataAccessException ex) {
            return null;
        }
    }

    /*
     * VB版（CPDBUtility.GetReplaceString）と同じく、入力値の前後に % を付けるだけにする。
     * 入力した「%」「_」は LIKE のワイルドカードとして働く（従来は ESCAPE で文字扱いにしていた）。
     * 【VB版準拠】入力した「[」は SQL Server では範囲指定になるため、Oracle と同じく文字扱いにする。
     */
    /** 前方一致（旧SQL: SUFFIX="%" のみ） */
    private String forwardMatch(String value) {
        return SearchSqlUtils.likeLiteralBracket(value.trim()) + "%";
    }

    /** 部分一致（旧SQL: PREFIX="%" SUFFIX="%"） */
    private String partialMatch(String value) {
        return "%" + SearchSqlUtils.likeLiteralBracket(value.trim()) + "%";
    }

    private boolean isNotBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
