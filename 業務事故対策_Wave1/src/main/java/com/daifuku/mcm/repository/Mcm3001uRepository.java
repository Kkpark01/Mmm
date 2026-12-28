package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.form.Mcm3001uForm;
import com.daifuku.mcm.form.Mcm3001uForm.RowForm;
import com.daifuku.mcm.form.Mcm3001uForm.TenpuRowForm;

/**
 * 【変換元】Mcm3001uDataSet.xsd / Mcm3001u_*TableAdapter.xml
 * MCM3001U 承認申請一覧リポジトリ
 *
 * 取引先契約（TK）と店舗見積（UM）の検索・承認・差戻しを担当。
 * SQL Server構文使用。Oracle NVL → ISNULL、INSTR → LIKE/IN。
 */
@Repository
public class Mcm3001uRepository {

    @Autowired
    private JdbcTemplate jdbc;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    // ===================================================================
    // 取引先契約検索
    // 【変換元】Mcm3001u_MCM_TK_KEIYAKUTableAdapter.xml
    //   TK_KIKAN_ID = RELATION_ID（期間単位で行を返す）
    //   TK_KEIYAKU_ID は承認UPDATE用に取得
    // ===================================================================

    public List<RowForm> searchTorihikisaki(
            String nonyusakiCd, String nonyusakiNk,
            String supportId, String plantNk,
            List<String> syouninJotaiList, List<String> jotaiList) {

        List<Object> params = new ArrayList<>();
        String sql =
            "SELECT TKB.TK_KIKAN_ID AS RELATION_ID, " +
            "       TKG.SYOUNIN_JOTAI, " +
            "       ISNULL(TKA.KEIYAKU_NO, '------') AS SHORUI_NO, " +
            "       TKB.KEIYAKUJIKANTAI, TKB.NONYUSAKI_NK, TKB.SUPPORT_ID, " +
            "       TKB.PLANT_NK, TKB.PLANT_ID, " +
            "       TKA.IRAITANTOSYA AS IRAITANTO_NK, " +
            "       TKB.SIKIRIGOKEI_KIN AS KINGAKU, " +
            // 【VB準拠 通番2068】開始日は期間（TKB）の開始日（Mcm3001u_MCM_TK_KEIYAKUTableAdapter.xml の TKB.KAISI_DT）。
            //   契約ごとの最小の開始日（TKV）は VB と同じく結合するだけで列には使わない（従来は TKV.KAISI_DT を出していた）。
            "       TKA.TK_KEIYAKU_ID, TKB.KAISI_DT, " +
            "       TKB.TORIHIKISAKI_NK, TKA.JOTAI, TKG.HISTORY_KEY " +
            tkFromWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList, jotaiList) +
            "ORDER BY TKB.LASTUPDATE_DT DESC";

        return jdbc.query(sql, params.toArray(), (rs, rowNum) -> {
            RowForm row = new RowForm();
            row.setRelationId(rs.getBigDecimal("RELATION_ID"));
            row.setTkKeiyakuId(rs.getBigDecimal("TK_KEIYAKU_ID"));
            row.setHistoryKey(rs.getString("HISTORY_KEY"));
            row.setSyouninJotai(rs.getString("SYOUNIN_JOTAI"));
            row.setJotai(rs.getString("JOTAI"));
            row.setShoruiNo(rs.getString("SHORUI_NO"));
            row.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
            row.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
            row.setSupportId(rs.getString("SUPPORT_ID"));
            row.setPlantNk(rs.getString("PLANT_NK"));
            row.setPlantId(rs.getBigDecimal("PLANT_ID"));
            row.setIraitantoNk(rs.getString("IRAITANTO_NK"));
            row.setKingaku(rs.getBigDecimal("KINGAKU"));
            row.setKaisiDt(toDateStr(rs.getDate("KAISI_DT")));
            row.setTorihikisakiNk(rs.getString("TORIHIKISAKI_NK"));
            return row;
        });
    }

    /**
     * 取引先契約検索の FROM 句・WHERE 句（末尾は空白）。
     * 一覧（searchTorihikisaki）と添付のまとめての取得（findTkTenpuBySearch）で同じ条件を使う。
     */
    private String tkFromWhere(List<Object> params,
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk,
            List<String> syouninJotaiList, List<String> jotaiList) {
        StringBuilder sql = new StringBuilder(
            "FROM MCM.MCM_TK_KEIYAKU TKA " +
            "JOIN MCM.MCM_TK_KIKAN TKB ON TKA.TK_KEIYAKU_ID = TKB.TK_KEIYAKU_ID " +
            "JOIN (SELECT TK_KEIYAKU_ID, MIN(KAISI_DT) AS KAISI_DT " +
            "      FROM MCM.MCM_TK_KIKAN GROUP BY TK_KEIYAKU_ID) TKV " +
            "    ON TKA.TK_KEIYAKU_ID = TKV.TK_KEIYAKU_ID " +
            // 【VB準拠 通番124】Mcm3001u_MCM_TK_KEIYAKUTableAdapter.xml の TKG：期間の添付を
            //   「承認済は更新日時ごと、承認済でないものは1つ」（SHONIN_NO）の組に分け、組ごとに1行を出す（承認状態は組の最大値）。
            //   承認済の添付と、申請し直した（解約など）審査中・承認中の添付が同じ期間にあると、承認済の行と審査中・承認中の行が並ぶ。
            //   従来は期間ごとに1行（最大値）だけを出していたため、承認済の添付がある期間の申請が一覧に出なかった。
            "JOIN (SELECT TK_KIKAN_ID, " + historySql("") + " AS HISTORY_KEY, MAX(SHONINJOTAI) AS SYOUNIN_JOTAI " +
            "      FROM MCM.MCM_TK_TENPU GROUP BY TK_KIKAN_ID, " + historySql("") + ") TKG " +
            "    ON TKG.TK_KIKAN_ID = TKB.TK_KIKAN_ID " +
            "WHERE TKG.SYOUNIN_JOTAI <> '0' "
        );
        inList(sql, params, "TKG.SYOUNIN_JOTAI", syouninJotaiList);
        inList(sql, params, "TKA.JOTAI", jotaiList);
        textConditions(sql, params, "TKB", nonyusakiCd, nonyusakiNk, supportId, plantNk);
        return sql.toString();
    }

    // ===================================================================
    // 店舗見積検索
    // 【変換元】Mcm3001u_MCM_UM_MITSUMORITableAdapter.xml
    //   UM_KIHON_MITSUMORI_ID = RELATION_ID
    // ===================================================================

    public List<RowForm> searchTenpo(
            String nonyusakiCd, String nonyusakiNk,
            String supportId, String plantNk,
            List<String> syouninJotaiList, List<String> jotaiList) {

        List<Object> params = new ArrayList<>();
        String sql =
            "SELECT UMA.UM_KIHON_MITSUMORI_ID AS RELATION_ID, " +
            "       UMA.SYOUNIN_JOTAI, " +
            "       ISNULL(UMA.UM_MITSUMORI_NO, '------') AS SHORUI_NO, " +
            "       UMA.KEIYAKUJIKANTAI, UMA.NONYUSAKI_NK, UMA.SUPPORT_ID, " +
            "       UMA.PLANT_NK, UMA.PLANT_ID, " +
            "       UMA.MITSUMORISAKUSEISYA_NK AS IRAITANTO_NK, " +
            "       UMG.KINGAKU, UMV.KAISI_DT, UMA.JOTAI " +
            "FROM MCM.MCM_UM_KIHON_MITSUMORI UMA " +
            "INNER JOIN (SELECT UM_KIHON_MITSUMORI_ID, MAX(MITSUMORI_GKIN) AS KINGAKU " +
            "            FROM MCM.MCM_UM_MITSUMORI GROUP BY UM_KIHON_MITSUMORI_ID) UMG " +
            "    ON UMG.UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID " +
            "INNER JOIN (SELECT UM_KIHON_MITSUMORI_ID, MIN(KAISI_DT) AS KAISI_DT " +
            "            FROM MCM.MCM_UM_MITSUMORI GROUP BY UM_KIHON_MITSUMORI_ID) UMV " +
            "    ON UMV.UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID " +
            umWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList, jotaiList) +
            "ORDER BY UMA.MITSUMORI_DT, UMA.NONYUSAKI_CD, UMA.SUPPORT_ID";

        return jdbc.query(sql, params.toArray(), (rs, rowNum) -> {
            RowForm row = new RowForm();
            row.setRelationId(rs.getBigDecimal("RELATION_ID"));
            row.setTkKeiyakuId(null);
            row.setSyouninJotai(rs.getString("SYOUNIN_JOTAI"));
            row.setJotai(rs.getString("JOTAI"));
            row.setShoruiNo(rs.getString("SHORUI_NO"));
            row.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
            row.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
            row.setSupportId(rs.getString("SUPPORT_ID"));
            row.setPlantNk(rs.getString("PLANT_NK"));
            row.setPlantId(rs.getBigDecimal("PLANT_ID"));
            row.setIraitantoNk(rs.getString("IRAITANTO_NK"));
            row.setKingaku(rs.getBigDecimal("KINGAKU"));
            row.setKaisiDt(toDateStr(rs.getDate("KAISI_DT")));
            row.setTorihikisakiNk("");
            return row;
        });
    }

    /**
     * 店舗見積検索の WHERE 句（UMA＝MCM_UM_KIHON_MITSUMORI。末尾は空白）。
     * 一覧（searchTenpo）と添付のまとめての取得（findUmTenpuBySearch）で同じ条件を使う。
     */
    private String umWhere(List<Object> params,
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk,
            List<String> syouninJotaiList, List<String> jotaiList) {
        StringBuilder sql = new StringBuilder("WHERE UMA.SYOUNIN_JOTAI <> '0' ");
        inList(sql, params, "UMA.SYOUNIN_JOTAI", syouninJotaiList);
        inList(sql, params, "UMA.JOTAI", jotaiList);
        textConditions(sql, params, "UMA", nonyusakiCd, nonyusakiNk, supportId, plantNk);
        return sql.toString();
    }

    private static void inList(StringBuilder sql, List<Object> params, String column, List<String> values) {
        if (values == null || values.isEmpty()) return;
        sql.append("AND ").append(column).append(" IN (");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sql.append(",");
            sql.append("?");
            params.add(values.get(i));
        }
        sql.append(") ");
    }

    /** 納入先コード・納入先名・サポートID・プラント名の条件（alias は TKB または UMA）。従来の検索条件と同じ */
    private static void textConditions(StringBuilder sql, List<Object> params, String alias,
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk) {
        // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
        if (nonyusakiCd != null && !nonyusakiCd.isBlank()) {
            sql.append("AND ").append(alias).append(".NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE ? ");
            // 【VB準拠】VB は入力値の前後の空白を削らずに条件にする（空白だけの欄は条件にしない）
            params.add(SearchSqlUtils.likeLiteralBracket(nonyusakiCd) + "%");
        }
        // 【VB版準拠】納入先名・サポートID・プラント名は INSTR(列, 値) > 0（部分一致。% は文字として扱う）
        //   （Mcm3001u_MCM_TK_KEIYAKUTableAdapter.xml・Mcm3001u_MCM_UM_MITSUMORITableAdapter.xml）。
        //   SQL Server では CHARINDEX(値, 列 COLLATE Japanese_BIN2) > 0 とする。
        if (nonyusakiNk != null && !nonyusakiNk.isBlank()) {
            sql.append("AND CHARINDEX(?, ").append(alias).append(".NONYUSAKI_NK COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(nonyusakiNk);
        }
        if (supportId != null && !supportId.isBlank()) {
            sql.append("AND CHARINDEX(?, ").append(alias).append(".SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(supportId);
        }
        if (plantNk != null && !plantNk.isBlank()) {
            sql.append("AND CHARINDEX(?, ").append(alias).append(".PLANT_NK COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(plantNk);
        }
    }

    /** relationId（TK_KIKAN_ID／UM_KIHON_MITSUMORI_ID）のキー（BigDecimal の桁表現の違いを吸収する） */
    public static String idKey(BigDecimal id) {
        return id == null ? null : id.stripTrailingZeros().toPlainString();
    }

    /**
     * 【性能改善 A-06】検索条件に合う取引先契約の添付を 1 回でまとめて取得し、TK_KIKAN_ID ごとに分ける。
     *   従来は一覧の 1 行ごとに findTenpuByKikanId を実行していた（約 2 万行で約 2 万回）。
     *   列・並び順（TK_TENPU_ID）は findTenpuByKikanId と同じで、対象の期間を一覧と同じ条件で絞り込む。
     */
    public java.util.Map<String, List<TenpuRowForm>> findTkTenpuBySearch(
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk,
            List<String> syouninJotaiList, List<String> jotaiList) {
        List<Object> params = new ArrayList<>();
        // 【VB準拠 通番2066】Mcm3001u_MCM_TK_TENPUTableAdapter.xml：添付ごとの承認状態が検索の承認状態に入り、
        //   作成中（0）でないものだけを出し、一覧の行とは期間と行の区切り（RELATION_ID・SHONIN_NO）で結び付ける
        //   （Mcm3001uDataSet.xsd のリレーション）。キーは「期間ID＋行の区切り」（tkTenpuKey）。
        //   従来は期間の添付をすべて出していた（ほかの行の区切りの添付・作成中の添付・検索の承認状態に入らない添付も出た）。
        StringBuilder where = new StringBuilder();
        List<Object> tenpuParams = new ArrayList<>();
        where.append("AND T.SHONINJOTAI <> '0' ");
        inList(where, tenpuParams, "T.SHONINJOTAI", syouninJotaiList);
        String sql = "SELECT T.TK_KIKAN_ID AS RID, " + historySql("T.") + " AS HISTORY_KEY, " +
            "       T.TK_TENPU_ID AS TENPU_ID, T.TENPUFILE_NK, T.[DIRECTORY] " +
            "FROM MCM.MCM_TK_TENPU T " +
            "WHERE T.TK_KIKAN_ID IN (SELECT TKB.TK_KIKAN_ID " +
            tkFromWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList, jotaiList) + ") " +
            where +
            "ORDER BY T.TK_KIKAN_ID, T.TK_TENPU_ID";
        params.addAll(tenpuParams);
        var result = new java.util.HashMap<String, List<TenpuRowForm>>();
        jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            TenpuRowForm t = new TenpuRowForm();
            t.setTenpuId(rs.getBigDecimal("TENPU_ID"));
            t.setTenpufileNk(rs.getString("TENPUFILE_NK"));
            t.setDirectory(rs.getString("DIRECTORY"));
            result.computeIfAbsent(tkTenpuKey(rs.getBigDecimal("RID"), rs.getString("HISTORY_KEY")), k -> new ArrayList<>()).add(t);
        }, params.toArray());
        return result;
    }

    /**
     * 【VB準拠 通番124】取引先契約の一覧の行の区切り（VB: SHONIN_NO）を作る SQL の式。
     *   承認済（3）の添付は更新日時、承認済でない添付はまとめて 'PENDING'（VB は検索した日時）。
     *   MCM1011U（Mcm1011uRepository#historySql）と同じ式。VB は更新日時を「秒まで・時は12時間制（hh）」で比べるため、
     *   同じ日の午前と午後の同じ時刻に承認された添付が1行にまとまるが、これは VB の不具合候補として真似しない（24時間制）。
     *
     * @param alias 列の前に付ける別名（"T." 等。無ければ ""）
     */
    private static String historySql(String alias) {
        return "CASE WHEN " + alias + "SHONINJOTAI='3' THEN COALESCE(CONVERT(varchar(19), " + alias + "LASTUPDATE_DT, 126),'UNKNOWN') ELSE 'PENDING' END";
    }

    /** 取引先契約の添付の振り分けキー（期間ID＋行の区切り） */
    public static String tkTenpuKey(BigDecimal tkKikanId, String historyKey) {
        return idKey(tkKikanId) + "|" + (historyKey == null ? "" : historyKey);
    }

    /**
     * 【性能改善 A-08】検索条件に合う店舗見積の添付を 1 回でまとめて取得し、UM_KIHON_MITSUMORI_ID ごとに分ける。
     *   従来は一覧の 1 行ごとに findTenpuByKihonMitsumoriId を実行していた（約 1.8 万行で約 1.8 万回）。
     *   列・並び順（UM_TENPU_ID）は findTenpuByKihonMitsumoriId と同じで、対象の見積を一覧と同じ条件で絞り込む。
     */
    public java.util.Map<String, List<TenpuRowForm>> findUmTenpuBySearch(
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk,
            List<String> syouninJotaiList, List<String> jotaiList) {
        List<Object> params = new ArrayList<>();
        String sql = "SELECT T.UM_KIHON_MITSUMORI_ID AS RID, T.UM_TENPU_ID AS TENPU_ID, T.TENPUFILE_NK, T.[DIRECTORY] " +
            "FROM MCM.MCM_UM_TENPU T " +
            "WHERE T.UM_KIHON_MITSUMORI_ID IN (SELECT UMA.UM_KIHON_MITSUMORI_ID FROM MCM.MCM_UM_KIHON_MITSUMORI UMA " +
            umWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList, jotaiList) + ") " +
            "ORDER BY T.UM_KIHON_MITSUMORI_ID, T.UM_TENPU_ID";
        return groupTenpu(sql, params);
    }

    private java.util.Map<String, List<TenpuRowForm>> groupTenpu(String sql, List<Object> params) {
        var result = new java.util.HashMap<String, List<TenpuRowForm>>();
        jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            TenpuRowForm t = new TenpuRowForm();
            t.setTenpuId(rs.getBigDecimal("TENPU_ID"));
            t.setTenpufileNk(rs.getString("TENPUFILE_NK"));
            t.setDirectory(rs.getString("DIRECTORY"));
            result.computeIfAbsent(idKey(rs.getBigDecimal("RID")), k -> new ArrayList<>()).add(t);
        }, params.toArray());
        return result;
    }

    // ===================================================================
    // 取引先契約添付ファイル検索（TK_KIKAN_ID単位）
    // 【変換元】Mcm3001u_MCM_TK_TENPUTableAdapter.xml
    // ===================================================================

    public List<TenpuRowForm> findTenpuByKikanId(BigDecimal tkKikanId) {
        return jdbc.query(
            "SELECT TK_TENPU_ID AS TENPU_ID, TENPUFILE_NK, [DIRECTORY] " +
            "FROM MCM.MCM_TK_TENPU " +
            "WHERE TK_KIKAN_ID = ? " +
            "ORDER BY TK_TENPU_ID",
            new Object[]{tkKikanId},
            (rs, rowNum) -> {
                TenpuRowForm t = new TenpuRowForm();
                t.setTenpuId(rs.getBigDecimal("TENPU_ID"));
                t.setTenpufileNk(rs.getString("TENPUFILE_NK"));
                t.setDirectory(rs.getString("DIRECTORY"));
                return t;
            });
    }

    // ===================================================================
    // 店舗見積添付ファイル検索（UM_KIHON_MITSUMORI_ID単位）
    // 【変換元】Mcm3001u_MCM_UM_TENPUTableAdapter.xml
    // ===================================================================

    public List<TenpuRowForm> findTenpuByKihonMitsumoriId(BigDecimal umKihonMitsumoriId) {
        return jdbc.query(
            "SELECT UM_TENPU_ID AS TENPU_ID, TENPUFILE_NK, [DIRECTORY] " +
            "FROM MCM.MCM_UM_TENPU " +
            "WHERE UM_KIHON_MITSUMORI_ID = ? " +
            "ORDER BY UM_TENPU_ID",
            new Object[]{umKihonMitsumoriId},
            (rs, rowNum) -> {
                TenpuRowForm t = new TenpuRowForm();
                t.setTenpuId(rs.getBigDecimal("TENPU_ID"));
                t.setTenpufileNk(rs.getString("TENPUFILE_NK"));
                t.setDirectory(rs.getString("DIRECTORY"));
                return t;
            });
    }

    // ===================================================================
    // 承認・差戻し直前の現在値取得（排他ロック付き）
    // 【VB準拠】Mcm3001uScreen.vb SYONINButton_Click / SASHIMODOSHIButton_Click は、
    //   ボタン押下時に各 TableAdapter.GetData で行を取り直し（MCM_TK_KEIYAKU: TK_KEIYAKU_ID、
    //   MCM_TK_KIKAN / MCM_TK_TENPU: TK_KIKAN_ID、MCM_UM_KIHON_MITSUMORI: UM_KIHON_MITSUMORI_ID）、
    //   その値を Original_* として UPDATE の WHERE 句に並べていた（UseOptimisticConcurrency=true）。
    //   Web版は取り直しを UPDLOCK,HOLDLOCK 付きで行い、更新完了まで他の更新と直列化する。
    // ===================================================================

    /** 排他ロック取得時の承認対象スナップショット（DB最新値）。 */
    public record LockedRow(String syouninJotai, String jotai, BigDecimal kingaku, String shoruiNo) {}

    /**
     * 取引先契約の現在の承認状態・状態・期間金額を排他ロック付きで取得し、同じ期間の添付も
     * 更新完了までロックする。
     *
     * @return DB最新値（承認状態・状態は前後空白除去、NULLは空文字）。契約が無い場合は Optional.empty()
     */
    public java.util.Optional<LockedRow> lockTkCurrent(BigDecimal tkKeiyakuId, BigDecimal tkKikanId) {
        List<String[]> keiyaku = jdbc.query(
            "SELECT SHONINJOTAI, JOTAI, ISNULL(KEIYAKU_NO, '------') AS SHORUI_NO " +
            "FROM MCM.MCM_TK_KEIYAKU WITH (UPDLOCK, HOLDLOCK) WHERE TK_KEIYAKU_ID=?",
            (rs, rowNum) -> new String[] {
                trimOrEmpty(rs.getString("SHONINJOTAI")),
                trimOrEmpty(rs.getString("JOTAI")),
                rs.getString("SHORUI_NO")
            },
            tkKeiyakuId);
        if (keiyaku.isEmpty()) {
            return java.util.Optional.empty();
        }
        // 期間はロック目的を兼ねて最新金額（SIKIRIGOKEI_KIN）を取得する。
        List<BigDecimal> kikan = jdbc.query(
            "SELECT SIKIRIGOKEI_KIN FROM MCM.MCM_TK_KIKAN WITH (UPDLOCK, HOLDLOCK) WHERE TK_KIKAN_ID=?",
            (rs, rowNum) -> rs.getBigDecimal("SIKIRIGOKEI_KIN"),
            tkKikanId);
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM MCM.MCM_TK_TENPU WITH (UPDLOCK, HOLDLOCK) WHERE TK_KIKAN_ID=?",
            Integer.class, tkKikanId);
        BigDecimal kingaku = kikan.isEmpty() ? null : kikan.get(0);
        String[] k = keiyaku.get(0);
        return java.util.Optional.of(new LockedRow(k[0], k[1], kingaku, k[2]));
    }

    /**
     * 取引先契約の現在の承認状態を排他ロック付きで取得し、同じ期間の MCM_TK_KIKAN・MCM_TK_TENPU も
     * 更新完了までロックする。
     *
     * @return 契約の現在の承認状態（前後空白除去、NULLは空文字）。契約が無い場合は Optional.empty()
     */
    public java.util.Optional<String> lockTk(BigDecimal tkKeiyakuId, BigDecimal tkKikanId) {
        return lockTkCurrent(tkKeiyakuId, tkKikanId).map(LockedRow::syouninJotai);
    }

    /**
     * 店舗基本見積の現在の承認状態・状態・明細最大金額を排他ロック付きで取得する。
     *
     * @return DB最新値（承認状態・状態は前後空白除去、NULLは空文字）。行が無い場合は Optional.empty()
     */
    public java.util.Optional<LockedRow> lockUmCurrent(BigDecimal umKihonMitsumoriId) {
        List<String[]> head = jdbc.query(
            "SELECT SYOUNIN_JOTAI, JOTAI, ISNULL(UM_MITSUMORI_NO, '------') AS SHORUI_NO " +
            "FROM MCM.MCM_UM_KIHON_MITSUMORI WITH (UPDLOCK, HOLDLOCK) " +
            "WHERE UM_KIHON_MITSUMORI_ID=?",
            (rs, rowNum) -> new String[] {
                trimOrEmpty(rs.getString("SYOUNIN_JOTAI")),
                trimOrEmpty(rs.getString("JOTAI")),
                rs.getString("SHORUI_NO")
            },
            umKihonMitsumoriId);
        if (head.isEmpty()) {
            return java.util.Optional.empty();
        }
        BigDecimal kingaku = jdbc.queryForObject(
            "SELECT MAX(MITSUMORI_GKIN) FROM MCM.MCM_UM_MITSUMORI WITH (UPDLOCK, HOLDLOCK) " +
            "WHERE UM_KIHON_MITSUMORI_ID=?",
            BigDecimal.class, umKihonMitsumoriId);
        String[] h = head.get(0);
        return java.util.Optional.of(new LockedRow(h[0], h[1], kingaku, h[2]));
    }

    /**
     * 店舗基本見積の現在の承認状態を排他ロック付きで取得する。
     *
     * @return 現在の承認状態（前後空白除去、NULLは空文字）。行が無い場合は Optional.empty()
     */
    public java.util.Optional<String> lockUm(BigDecimal umKihonMitsumoriId) {
        return lockUmCurrent(umKihonMitsumoriId).map(LockedRow::syouninJotai);
    }

    private static String trimOrEmpty(String v) {
        return v == null ? "" : v.trim();
    }

    // ===================================================================
    // 取引先契約承認: 審査中(1) → 承認中(2)
    // 【変換元】Mcm3001uScreen.vb SYONINButton_Click (KENSAKU_KBN_TORIHIKISAKI)
    //   MCM_TK_KEIYAKU.SHONINJOTAI + MCM_TK_TENPU.SHONINJOTAI='1'→'2'
    // ===================================================================

    /**
     * 【不具合修正】SHINSA_BY は VB版・MCM1011U と同じく担当者名（shinsaBy）を設定する。
     *   LASTUPDATE_BY も担当者名（通番3。引数 loginUser には呼び出し元が担当者名を渡す）。
     *   従来は両方にログインIDを設定していた。
     * 【VB準拠】契約の UPDATE は WHERE 句に取り直した時点の承認状態（Original_SHONINJOTAI 相当）を含め、
     *   更新件数を返す。呼び出し元は1件でなければ排他エラー（FWM_0009E）とする。
     */
    public int approveTkShinsachu(BigDecimal tkKeiyakuId, BigDecimal tkKikanId, String originalJotai,
            String shinsaBy, String loginUser) {
        // originalJotai が null のときは、同じクリックで同じ契約を更新済みのため契約は更新しない。
        int keiyaku = 1;
        if (originalJotai != null) {
            keiyaku = jdbc.update(
                "UPDATE MCM.MCM_TK_KEIYAKU " +
                "SET SHONINJOTAI=?, SHINSA_DT=GETDATE(), SHINSA_BY=?, " +
                "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
                "WHERE TK_KEIYAKU_ID=? AND SHONINJOTAI=?",
                McmConstants.SHONINJOTAI_SHONINCHU_CD, shinsaBy, loginUser, tkKeiyakuId, originalJotai);
            if (keiyaku != 1) {
                return keiyaku;
            }
        }

        advanceTkTenpu(tkKikanId, shinsaBy, loginUser);
        return keiyaku;
    }

    /**
     * 【VB準拠 通番417】期間の添付の承認状態を1段だけ進める。
     *   元VB SYONINButton_Click（KENSAKU_KBN_TORIHIKISAKI）の「取引先契約添付テーブルの承認状態の更新処理」は、
     *   契約が審査中・承認中のどちらの場合も、期間の添付を1件ずつ
     *   審査中なら承認中（審査日・審査者）、承認中なら承認済（承認日・承認者）へ進め、そのほかの状態（作成中・承認済・差戻中）は変えない。
     *   従来は契約が承認中の場合に、承認済以外の添付（作成中・審査中・差戻中を含む）をすべて承認済にしていた。
     *   1件が2段進まないよう、承認中→承認済を先に、審査中→承認中を後に更新する。
     */
    public void advanceTkTenpu(BigDecimal tkKikanId, String approver, String loginUser) {
        jdbc.update(
            "UPDATE MCM.MCM_TK_TENPU " +
            "SET SHONINJOTAI=?, SHONIN_DT=GETDATE(), SHONIN_BY=?, " +
            "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE TK_KIKAN_ID=? AND SHONINJOTAI=?",
            McmConstants.SHONINJOTAI_SHONINZUMI_CD, approver, loginUser,
            tkKikanId, McmConstants.SHONINJOTAI_SHONINCHU_CD);
        jdbc.update(
            "UPDATE MCM.MCM_TK_TENPU " +
            "SET SHONINJOTAI=?, SHINSA_DT=GETDATE(), SHINSA_BY=?, " +
            "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE TK_KIKAN_ID=? AND SHONINJOTAI=?",
            McmConstants.SHONINJOTAI_SHONINCHU_CD, approver, loginUser,
            tkKikanId, McmConstants.SHONINJOTAI_SHINSACHU_CD);
    }

    // ===================================================================
    // 取引先契約承認: 承認中(2) → 承認済(3)
    // 【変換元】Mcm3001uScreen.vb SYONINButton_Click (KENSAKU_KBN_TORIHIKISAKI)
    //   MCM_TK_KEIYAKU.SHONINJOTAI + MCM_TK_KIKAN.YUKO_FLG=0 + MCM_TK_TENPU.SHONINJOTAI
    // ===================================================================

    /**
     * 【不具合修正】SHONIN_BY は VB版・MCM1011U と同じく担当者名（shoninBy）を設定する。
     *   LASTUPDATE_BY も担当者名（通番3。引数 loginUser には呼び出し元が担当者名を渡す）。
     *   従来は両方にログインIDを設定していた。
     * 【VB準拠】契約の UPDATE は WHERE 句に取り直した時点の承認状態を含め、更新件数を返す
     *   （originalJotai が null のときは同じクリックで更新済みのため契約は更新しない）。
     */
    public int approveTkShoninchu(BigDecimal tkKeiyakuId, BigDecimal tkKikanId, String originalJotai,
            String shoninBy, String loginUser) {
        int keiyaku = 1;
        if (originalJotai != null) {
            keiyaku = jdbc.update(
                "UPDATE MCM.MCM_TK_KEIYAKU " +
                "SET SHONINJOTAI=?, SHONIN_DT=GETDATE(), SHONIN_BY=?, " +
                "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
                "WHERE TK_KEIYAKU_ID=? AND SHONINJOTAI=?",
                McmConstants.SHONINJOTAI_SHONINZUMI_CD, shoninBy, loginUser, tkKeiyakuId, originalJotai);
            if (keiyaku != 1) {
                return keiyaku;
            }
        }

        jdbc.update(
            "UPDATE MCM.MCM_TK_KIKAN " +
            "SET YUKO_FLG=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE TK_KIKAN_ID=?",
            McmConstants.YUKO_FLG_YUKO, loginUser, tkKikanId);

        // 【VB準拠 通番417】添付は1段だけ進める（従来は承認済以外をすべて承認済にしていた）
        advanceTkTenpu(tkKikanId, shoninBy, loginUser);
        return keiyaku;
    }

    // ===================================================================
    // 取引先契約差戻し
    // 【変換元】Mcm3001uScreen.vb SASHIMODOSHIButton_Click (KENSAKU_KBN_TORIHIKISAKI)
    //   MCM_TK_KEIYAKU + MCM_TK_KIKAN.YUKO_FLG=0 + MCM_TK_TENPU
    // ===================================================================

    /**
     * 【VB準拠】契約の UPDATE は WHERE 句に取り直した時点の承認状態（Original_SHONINJOTAI 相当）を含め、
     *   契約の更新件数を返す。1件でなければ期間・添付は更新せずに戻る（呼び出し元で FWM_0009E）。
     */
    public int rejectTk(BigDecimal tkKeiyakuId, BigDecimal tkKikanId, String originalJotai, String loginUser) {
        int keiyaku = jdbc.update(
            "UPDATE MCM.MCM_TK_KEIYAKU " +
            "SET SHONINJOTAI=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE TK_KEIYAKU_ID=? AND SHONINJOTAI=?",
            McmConstants.SHONINJOTAI_SASHIMODOSHI_CD, loginUser, tkKeiyakuId, originalJotai);
        if (keiyaku != 1) {
            return keiyaku;
        }

        jdbc.update(
            "UPDATE MCM.MCM_TK_KIKAN " +
            "SET YUKO_FLG=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE TK_KIKAN_ID=?",
            McmConstants.YUKO_FLG_YUKO, loginUser, tkKikanId);

        jdbc.update(
            "UPDATE MCM.MCM_TK_TENPU " +
            "SET SHONINJOTAI=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE TK_KIKAN_ID=? AND SHONINJOTAI<>?",
            McmConstants.SHONINJOTAI_SASHIMODOSHI_CD, loginUser,
            tkKikanId, McmConstants.SHONINJOTAI_SHONINZUMI_CD);
        return keiyaku;
    }

    // ===================================================================
    // 店舗見積承認: 審査中(1) → 承認中(2)
    // 【変換元】Mcm3001uScreen.vb SYONINButton_Click (KENSAKU_KBN_TENPO)
    // ===================================================================

    /**
     * 【不具合修正】SHINSA_BY は VB版・MCM2008U と同じく担当者名。LASTUPDATE_BY も担当者名（通番3。引数 loginUser は担当者名）。
     * 【VB準拠】WHERE 句に取り直した時点の承認状態を含め、更新件数を返す。
     */
    public int approveUmShinsachu(BigDecimal umKihonMitsumoriId, String originalJotai, String shinsaBy, String loginUser) {
        return jdbc.update(
            "UPDATE MCM.MCM_UM_KIHON_MITSUMORI " +
            "SET SYOUNIN_JOTAI=?, SHINSA_DT=GETDATE(), SHINSA_BY=?, " +
            "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE UM_KIHON_MITSUMORI_ID=? AND SYOUNIN_JOTAI=?",
            McmConstants.SHONINJOTAI_SHONINCHU_CD, shinsaBy, loginUser, umKihonMitsumoriId, originalJotai);
    }

    // ===================================================================
    // 店舗見積承認: 承認中(2) → 承認済(3)
    // 【変換元】Mcm3001uScreen.vb SYONINButton_Click (KENSAKU_KBN_TENPO)
    // ===================================================================

    /**
     * 【不具合修正】SYOUNIN_BY は VB版・MCM2008U と同じく担当者名。LASTUPDATE_BY も担当者名（通番3。引数 loginUser は担当者名）。
     * 【VB準拠】WHERE 句に取り直した時点の承認状態を含め、更新件数を返す。
     */
    public int approveUmShoninchu(BigDecimal umKihonMitsumoriId, String originalJotai, String syouninBy, String loginUser) {
        return jdbc.update(
            "UPDATE MCM.MCM_UM_KIHON_MITSUMORI " +
            "SET SYOUNIN_JOTAI=?, SYOUNIN_DT=GETDATE(), SYOUNIN_BY=?, " +
            "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE UM_KIHON_MITSUMORI_ID=? AND SYOUNIN_JOTAI=?",
            McmConstants.SHONINJOTAI_SHONINZUMI_CD, syouninBy, loginUser, umKihonMitsumoriId, originalJotai);
    }

    // ===================================================================
    // 店舗見積差戻し
    // 【変換元】Mcm3001uScreen.vb SASHIMODOSHIButton_Click (KENSAKU_KBN_TENPO)
    // ===================================================================

    /** 【VB準拠】WHERE 句に取り直した時点の承認状態を含め、更新件数を返す。 */
    public int rejectUm(BigDecimal umKihonMitsumoriId, String originalJotai, String loginUser) {
        return jdbc.update(
            "UPDATE MCM.MCM_UM_KIHON_MITSUMORI " +
            "SET SYOUNIN_JOTAI=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE UM_KIHON_MITSUMORI_ID=? AND SYOUNIN_JOTAI=?",
            McmConstants.SHONINJOTAI_SASHIMODOSHI_CD, loginUser, umKihonMitsumoriId, originalJotai);
    }

    // ===================================================================
    // private
    // ===================================================================

    private String toDateStr(Date d) {
        if (d == null) return "";
        return d.toLocalDate().format(DT_FMT);
    }
}
