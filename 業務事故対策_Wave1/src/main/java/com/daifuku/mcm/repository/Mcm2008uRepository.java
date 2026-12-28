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
import com.daifuku.mcm.form.Mcm2008uForm;

/**
 * 【変換元】Mcm2008uDataSet.xsd / Mcm2008u*.xml
 * MCM2008U 審査・承認（店舗見積）リポジトリ
 *
 * SQL Server 構文使用。
 * MCM_UM_KIHON_MITSUMORI を主テーブルとし、
 * MCM_UM_MITSUMORI サブクエリで MAX(MITSUMORI_GKIN)/MIN(KAISI_DT) を算出。
 */
@Repository
public class Mcm2008uRepository {

    @Autowired
    private JdbcTemplate jdbc;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    // ===================================================================
    // 申請一覧検索
    // 【変換元】Mcm2008u_MCM_UM_MITSUMORITableAdapter.xml
    //   MCM_UM_KIHON_MITSUMORI + MCM_UM_MITSUMORI サブクエリ。
    //   SYOUNIN_JOTAI <> '0'（作成中除外）を基本条件。
    // ===================================================================

    public List<Mcm2008uForm.MitsumoriRowForm> search(
            String nonyusakiCd, String nonyusakiNk,
            String supportId, String plantNk,
            List<String> syouninJotaiList) {

        StringBuilder sql = new StringBuilder(
            // SHINSA_BY / SYOUNIN_BY は担当者名で表示する。
            //   ・過去データ（ログインIDが保存されている）は MCM_MO_TANTO を突き合わせて TANTO_NK を表示。
            //   ・現行データ（担当者名が保存されている）は一致しないため保存値をそのまま表示（ISNULL で吸収）。
            "SELECT UMA.UM_KIHON_MITSUMORI_ID, UMA.SYOUNIN_JOTAI, UMA.JOTAI, " +
            "       UMA.SHINSA_DT, ISNULL(TSA.TANTO_NK, UMA.SHINSA_BY) AS SHINSA_BY, " +
            "       UMA.SYOUNIN_DT, ISNULL(TSO.TANTO_NK, UMA.SYOUNIN_BY) AS SYOUNIN_BY, " +
            "       ISNULL(UMA.UM_MITSUMORI_NO, '------') AS SHORUI_NO, " +
            "       UMA.KEIYAKUJIKANTAI, UMA.NONYUSAKI_CD, UMA.NONYUSAKI_NK, " +
            "       UMA.SUPPORT_ID, UMA.PLANT_NK, UMA.PLANT_ID, " +
            "       UMA.MITSUMORISAKUSEISYA_NK, UMG.KINGAKU, UMV.KAISI_DT " +
            "FROM MCM.MCM_UM_KIHON_MITSUMORI UMA " +
            "INNER JOIN (SELECT MAX(MITSUMORI_GKIN) AS KINGAKU, UM_KIHON_MITSUMORI_ID " +
            "            FROM MCM.MCM_UM_MITSUMORI GROUP BY UM_KIHON_MITSUMORI_ID) UMG " +
            "    ON UMG.UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID " +
            "INNER JOIN (SELECT MIN(KAISI_DT) AS KAISI_DT, UM_KIHON_MITSUMORI_ID " +
            "            FROM MCM.MCM_UM_MITSUMORI GROUP BY UM_KIHON_MITSUMORI_ID) UMV " +
            "    ON UMV.UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID " +
            "LEFT JOIN MCM.MCM_MO_TANTO TSA ON TSA.LOGIN_ID = UMA.SHINSA_BY " +
            "LEFT JOIN MCM.MCM_MO_TANTO TSO ON TSO.LOGIN_ID = UMA.SYOUNIN_BY "
        );

        List<Object> params = new ArrayList<>();
        sql.append(searchWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList));
        sql.append("ORDER BY UMA.LASTUPDATE_DT ASC");

        return jdbc.query(sql.toString(), params.toArray(), (rs, rowNum) -> {
            Mcm2008uForm.MitsumoriRowForm row = new Mcm2008uForm.MitsumoriRowForm();
            row.setUmKihonMitsumoriId(rs.getBigDecimal("UM_KIHON_MITSUMORI_ID"));
            row.setSyouninJotai(rs.getString("SYOUNIN_JOTAI"));
            row.setJotai(rs.getString("JOTAI"));
            // 審査日・承認日は日時で保存されている（VB: Me.SystemDate）。VB版の列は書式指定なしのため分まで表示する（VB版の表示は yyyy/MM/dd HH:mm。共通仕様3.2）
            row.setShinsaDt(toDateTimeStr(rs.getTimestamp("SHINSA_DT")));
            row.setShinsaBy(rs.getString("SHINSA_BY"));
            row.setSyouninDt(toDateTimeStr(rs.getTimestamp("SYOUNIN_DT")));
            row.setSyouninBy(rs.getString("SYOUNIN_BY"));
            row.setShoruiNo(rs.getString("SHORUI_NO"));
            row.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
            row.setNonyusakiCd(rs.getString("NONYUSAKI_CD"));
            row.setNonyusakiNk(rs.getString("NONYUSAKI_NK"));
            row.setSupportId(rs.getString("SUPPORT_ID"));
            row.setPlantNk(rs.getString("PLANT_NK"));
            row.setPlantId(rs.getBigDecimal("PLANT_ID"));
            row.setIraitantoNk(rs.getString("MITSUMORISAKUSEISYA_NK"));
            row.setKingaku(rs.getBigDecimal("KINGAKU"));
            row.setKaisiDt(toDateStr(rs.getDate("KAISI_DT")));
            return row;
        });
    }

    /**
     * 申請一覧の検索条件（UMA＝MCM_UM_KIHON_MITSUMORI）。WHERE から始まり、末尾は空白。
     * 一覧（search）と、添付ファイル・取引先見積関連のまとめての取得（findTenpuBySearch・findTvaBySearch）で同じ条件を使う。
     */
    private String searchWhere(List<Object> params,
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk,
            List<String> syouninJotaiList) {
        StringBuilder sql = new StringBuilder("WHERE UMA.SYOUNIN_JOTAI <> '0' ");

        if (syouninJotaiList != null && !syouninJotaiList.isEmpty()) {
            sql.append("AND UMA.SYOUNIN_JOTAI IN (");
            for (int i = 0; i < syouninJotaiList.size(); i++) {
                if (i > 0) sql.append(",");
                sql.append("?");
                params.add(syouninJotaiList.get(i));
            }
            sql.append(") ");
        }

        // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
        if (nonyusakiCd != null && !nonyusakiCd.isBlank()) {
            sql.append("AND UMA.NONYUSAKI_CD COLLATE ").append(SearchSqlUtils.BIN).append(" LIKE ? ");
            params.add(SearchSqlUtils.likeLiteralBracket(nonyusakiCd.trim()) + "%");
        }
        // 【VB版準拠】納入先名・サポートID・プラント名は INSTR(列, 値) > 0（部分一致。% は文字として扱う）
        //   （Mcm2008u_MCM_UM_MITSUMORITableAdapter.xml）。SQL Server では CHARINDEX(値, 列 COLLATE Japanese_BIN2) > 0 とする。
        if (nonyusakiNk != null && !nonyusakiNk.isBlank()) {
            sql.append("AND CHARINDEX(?, UMA.NONYUSAKI_NK COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(nonyusakiNk.trim());
        }
        if (supportId != null && !supportId.isBlank()) {
            sql.append("AND CHARINDEX(?, UMA.SUPPORT_ID COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(supportId.trim());
        }
        if (plantNk != null && !plantNk.isBlank()) {
            sql.append("AND CHARINDEX(?, UMA.PLANT_NK COLLATE ").append(SearchSqlUtils.BIN).append(") > 0 ");
            params.add(plantNk.trim());
        }
        return sql.toString();
    }

    /** 店舗基本見積IDのキー（BigDecimal の桁表現の違いを吸収する） */
    public static String idKey(BigDecimal id) {
        return id == null ? null : id.stripTrailingZeros().toPlainString();
    }

    /**
     * 【性能改善 A-01】検索条件に合う申請の添付ファイルを 1 回でまとめて取得し、店舗基本見積IDごとに分ける。
     *   従来は一覧の 1 行ごとに findTenpuByKihonMitsumoriId を実行していた（1.8 万行で 1.8 万回）。
     *   SQL・並び順（UM_TENPU_ID）は findTenpuByKihonMitsumoriId と同じで、対象の見積を一覧と同じ条件で絞り込む。
     */
    public java.util.Map<String, List<Mcm2008uForm.TenpuRowForm>> findTenpuBySearch(
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk, List<String> syouninJotaiList) {
        List<Object> params = new ArrayList<>();
        String sql = "SELECT T.UM_KIHON_MITSUMORI_ID, T.UM_TENPU_ID, T.TENPUFILE_NK, T.[DIRECTORY] " +
            "FROM MCM.MCM_UM_TENPU T " +
            "WHERE T.UM_KIHON_MITSUMORI_ID IN (SELECT UMA.UM_KIHON_MITSUMORI_ID FROM MCM.MCM_UM_KIHON_MITSUMORI UMA " +
            searchWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList) + ") " +
            "ORDER BY T.UM_KIHON_MITSUMORI_ID, T.UM_TENPU_ID";
        var result = new java.util.HashMap<String, List<Mcm2008uForm.TenpuRowForm>>();
        jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            Mcm2008uForm.TenpuRowForm row = new Mcm2008uForm.TenpuRowForm();
            row.setUmTenpuId(rs.getBigDecimal("UM_TENPU_ID"));
            row.setTenpufileNk(rs.getString("TENPUFILE_NK"));
            row.setDirectory(rs.getString("DIRECTORY"));
            result.computeIfAbsent(idKey(rs.getBigDecimal("UM_KIHON_MITSUMORI_ID")), k -> new ArrayList<>()).add(row);
        }, params.toArray());
        return result;
    }

    /**
     * 【性能改善 A-01】検索条件に合う申請の取引先見積関連を 1 回でまとめて取得し、店舗基本見積IDごとに分ける。
     *   従来は一覧の 1 行ごとに findTvaByKihonMitsumoriId を実行していた（1 回ごとに MCM_UM_TANKA を全件読み取り、
     *   SSMS 実測 1 回 約 30 ミリ秒 × 1.8 万回）。まとめて取得すると SSMS 実測 約 2.1 秒・46,859 行。
     *   結合・列は findTvaByKihonMitsumoriId と同じ。DISTINCT に店舗基本見積IDを加えたが、UM_MITSUMORI_NO・SYOUNIN_JOTAI は
     *   店舗基本見積ごとに 1 つのため、見積ごとの行は従来の DISTINCT と同じになる。
     *   並び順は従来も ORDER BY なし（DB の返す順）のため、指定しない。
     */
    public java.util.Map<String, List<Mcm2008uForm.TvaRowForm>> findTvaBySearch(
            String nonyusakiCd, String nonyusakiNk, String supportId, String plantNk, List<String> syouninJotaiList) {
        List<Object> params = new ArrayList<>();
        String sql = "SELECT DISTINCT UMA.UM_KIHON_MITSUMORI_ID, " +
            "    TMA.TM_IRAI_NO, TMA.MITSUMORI_DT, TMA.TORIHIKISAKI_NK, " +
            "    TMB.TM_KEIYAKUJIKAN_ID, TMB.KEIYAKUJIKANTAI, TMB.JOTAI, " +
            "    UMA.UM_MITSUMORI_NO, UMA.SYOUNIN_JOTAI " +
            "FROM MCM.MCM_TM_MITSUMORI TMA " +
            "JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID " +
            "JOIN MCM.MCM_TM_KIKAN TMG ON TMB.TM_KEIYAKUJIKAN_ID = TMG.TM_KEIYAKUJIKAN_ID " +
            "JOIN MCM.MCM_TM_TANKA TMF ON TMG.TM_KIKAN_ID = TMF.TM_KIKAN_ID " +
            "JOIN MCM.MCM_UM_TANKA UMF ON TMF.TM_TANKA_ID = UMF.TM_TANKA_ID " +
            "JOIN MCM.MCM_UM_MITSUMORI UMG ON UMF.UM_MITSUMORI_ID = UMG.UM_MITSUMORI_ID " +
            "JOIN MCM.MCM_UM_KIHON_MITSUMORI UMA ON UMG.UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID " +
            searchWhere(params, nonyusakiCd, nonyusakiNk, supportId, plantNk, syouninJotaiList);
        var result = new java.util.HashMap<String, List<Mcm2008uForm.TvaRowForm>>();
        jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            Mcm2008uForm.TvaRowForm row = new Mcm2008uForm.TvaRowForm();
            row.setTmIraiNo(rs.getString("TM_IRAI_NO"));
            // 【VB準拠】Mcm2008uScreen.designer.vb MITSUMORI_DT_TVA_TextBox は書式指定なし（日付＋時刻の表示）。
        //   VB版の実際の表示（yyyy/MM/dd HH:mm）に合わせ、時刻も表示する（従来は getDate で時刻が落ちていた）
        row.setMitsumoriDt(toDateTimeStr(rs.getTimestamp("MITSUMORI_DT")));
            row.setTorihikisakiNk(rs.getString("TORIHIKISAKI_NK"));
            row.setTmKeiyakujikanId(rs.getBigDecimal("TM_KEIYAKUJIKAN_ID"));
            row.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
            row.setJotai(rs.getString("JOTAI"));
            row.setUmMitsumoriNo(rs.getString("UM_MITSUMORI_NO"));
            row.setSyouninJotai(rs.getString("SYOUNIN_JOTAI"));
            result.computeIfAbsent(idKey(rs.getBigDecimal("UM_KIHON_MITSUMORI_ID")), k -> new ArrayList<>()).add(row);
        }, params.toArray());
        return result;
    }

    // ===================================================================
    // 添付ファイル検索（MCM_UM_TENPU）
    // 【変換元】Mcm2008u_MCM_UM_TENPUTableAdapter.xml
    // ===================================================================

    public List<Mcm2008uForm.TenpuRowForm> findTenpuByKihonMitsumoriId(
            BigDecimal umKihonMitsumoriId) {

        return jdbc.query(
            "SELECT UM_TENPU_ID, TENPUFILE_NK, [DIRECTORY] " +
            "FROM MCM.MCM_UM_TENPU " +
            "WHERE UM_KIHON_MITSUMORI_ID = ? " +
            "ORDER BY UM_TENPU_ID",
            new Object[]{umKihonMitsumoriId},
            (rs, rowNum) -> {
                Mcm2008uForm.TenpuRowForm row = new Mcm2008uForm.TenpuRowForm();
                row.setUmTenpuId(rs.getBigDecimal("UM_TENPU_ID"));
                row.setTenpufileNk(rs.getString("TENPUFILE_NK"));
                row.setDirectory(rs.getString("DIRECTORY"));
                return row;
            });
    }

    // ===================================================================
    // 取引先見積関連検索（TVAグリッド）
    // 【変換元】Mcm2008u_TVATableAdapter.xml
    //   MCM_TM_MITSUMORI → MCM_UM_KIHON_MITSUMORI のリンクを
    //   MCM_UM_TANKA 経由でたどる。
    // ===================================================================

    public List<Mcm2008uForm.TvaRowForm> findTvaByKihonMitsumoriId(
            BigDecimal umKihonMitsumoriId) {

        return jdbc.query(
            "SELECT DISTINCT " +
            "    TMA.TM_IRAI_NO, TMA.MITSUMORI_DT, TMA.TORIHIKISAKI_NK, " +
            "    TMB.TM_KEIYAKUJIKAN_ID, TMB.KEIYAKUJIKANTAI, TMB.JOTAI, " +
            "    UMA.UM_MITSUMORI_NO, UMA.SYOUNIN_JOTAI " +
            "FROM MCM.MCM_TM_MITSUMORI TMA " +
            "JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID " +
            "JOIN MCM.MCM_TM_KIKAN TMG ON TMB.TM_KEIYAKUJIKAN_ID = TMG.TM_KEIYAKUJIKAN_ID " +
            "JOIN MCM.MCM_TM_TANKA TMF ON TMG.TM_KIKAN_ID = TMF.TM_KIKAN_ID " +
            "JOIN MCM.MCM_UM_TANKA UMF ON TMF.TM_TANKA_ID = UMF.TM_TANKA_ID " +
            "JOIN MCM.MCM_UM_MITSUMORI UMG ON UMF.UM_MITSUMORI_ID = UMG.UM_MITSUMORI_ID " +
            "JOIN MCM.MCM_UM_KIHON_MITSUMORI UMA ON UMG.UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID " +
            "WHERE UMA.UM_KIHON_MITSUMORI_ID = ?",
            new Object[]{umKihonMitsumoriId},
            (rs, rowNum) -> {
                Mcm2008uForm.TvaRowForm row = new Mcm2008uForm.TvaRowForm();
                row.setTmIraiNo(rs.getString("TM_IRAI_NO"));
                // 【VB準拠】Mcm2008uScreen.designer.vb MITSUMORI_DT_TVA_TextBox は書式指定なし（日付＋時刻の表示）。
        //   VB版の実際の表示（yyyy/MM/dd HH:mm）に合わせ、時刻も表示する（従来は getDate で時刻が落ちていた）
        row.setMitsumoriDt(toDateTimeStr(rs.getTimestamp("MITSUMORI_DT")));
                row.setTorihikisakiNk(rs.getString("TORIHIKISAKI_NK"));
                row.setTmKeiyakujikanId(rs.getBigDecimal("TM_KEIYAKUJIKAN_ID"));
                row.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
                row.setJotai(rs.getString("JOTAI"));
                row.setUmMitsumoriNo(rs.getString("UM_MITSUMORI_NO"));
                row.setSyouninJotai(rs.getString("SYOUNIN_JOTAI"));
                return row;
            });
    }

    // ===================================================================
    // 承認・差戻し直前の現在値取得（排他ロック付き）
    // 【VB準拠】Mcm2008uScreen.vb SYONINButton_Click / SASHIMODOSHIButton_Click は、
    //   ボタン押下時に MCM_UM_KIHON_MITSUMORITableAdapter.GetData(RELATION_ID) で行を取り直し、
    //   その値を Original_* として UPDATE の WHERE 句に並べていた（UseOptimisticConcurrency=true）。
    //   Web版は取り直しを UPDLOCK,HOLDLOCK 付きで行い、更新完了まで他の更新と直列化する。
    // ===================================================================

    /** 排他ロック取得時の店舗見積スナップショット（DB最新値）。 */
    public record LockedMitsumori(String syouninJotai, String jotai, BigDecimal kingaku, String shoruiNo) {}

    /**
     * 店舗基本見積の現在の承認状態・状態・明細最大金額を排他ロック付きで取得する。
     *
     * @param umKihonMitsumoriId 店舗基本見積ID
     * @return DB最新値（承認状態・状態は前後空白除去、NULLは空文字）。行が無い場合は Optional.empty()
     */
    public java.util.Optional<LockedMitsumori> lockCurrent(BigDecimal umKihonMitsumoriId) {
        List<String[]> head = jdbc.query(
            "SELECT SYOUNIN_JOTAI, JOTAI, ISNULL(UM_MITSUMORI_NO, '------') AS SHORUI_NO " +
            "FROM MCM.MCM_UM_KIHON_MITSUMORI WITH (UPDLOCK, HOLDLOCK) " +
            "WHERE UM_KIHON_MITSUMORI_ID=?",
            (rs, rowNum) -> {
                String sj = rs.getString("SYOUNIN_JOTAI");
                String jt = rs.getString("JOTAI");
                return new String[] {
                    sj == null ? "" : sj.trim(),
                    jt == null ? "" : jt.trim(),
                    rs.getString("SHORUI_NO")
                };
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
        return java.util.Optional.of(new LockedMitsumori(h[0], h[1], kingaku, h[2]));
    }

    /**
     * 店舗基本見積の現在の承認状態を排他ロック付きで取得する。
     *
     * @param umKihonMitsumoriId 店舗基本見積ID
     * @return 現在の承認状態（前後空白除去、NULLは空文字）。行が無い場合は Optional.empty()
     *         （VB版 GetData が0件のときは何も更新しないため、呼び出し元は処理を飛ばす）
     */
    public java.util.Optional<String> lockSyouninJotai(BigDecimal umKihonMitsumoriId) {
        return lockCurrent(umKihonMitsumoriId).map(LockedMitsumori::syouninJotai);
    }

    // ===================================================================
    // 承認処理: 審査中(1) → 承認中(2)
    // 【変換元】Mcm2008uScreen.vb SYONINButton_Click
    // ===================================================================

    /**
     * 【VB準拠】WHERE 句に取り直した時点の承認状態（Original_SYOUNIN_JOTAI 相当）を含め、更新件数を返す。
     *   呼び出し元は更新件数が1件でなければ排他エラー（FWM_0009E）とする（VB: DBConcurrencyException）。
     */
    public int approveShinsachu(BigDecimal umKihonMitsumoriId, String originalJotai, String shinsaBy, String loginUser) {
        return jdbc.update(
            "UPDATE MCM.MCM_UM_KIHON_MITSUMORI " +
            "SET SYOUNIN_JOTAI=?, SHINSA_DT=GETDATE(), SHINSA_BY=?, " +
            "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE UM_KIHON_MITSUMORI_ID=? AND SYOUNIN_JOTAI=?",
            McmConstants.SHONINJOTAI_SHONINCHU_CD, shinsaBy, loginUser,
            umKihonMitsumoriId, originalJotai);
    }

    // ===================================================================
    // 承認処理: 承認中(2) → 承認済(3)
    // 【変換元】Mcm2008uScreen.vb SYONINButton_Click
    // ===================================================================

    /** 【VB準拠】approveShinsachu と同じく WHERE 句に取り直した時点の承認状態を含め、更新件数を返す。 */
    public int approveShoninchu(BigDecimal umKihonMitsumoriId, String originalJotai, String syouninBy, String loginUser) {
        return jdbc.update(
            "UPDATE MCM.MCM_UM_KIHON_MITSUMORI " +
            "SET SYOUNIN_JOTAI=?, SYOUNIN_DT=GETDATE(), SYOUNIN_BY=?, " +
            "    LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE UM_KIHON_MITSUMORI_ID=? AND SYOUNIN_JOTAI=?",
            McmConstants.SHONINJOTAI_SHONINZUMI_CD, syouninBy, loginUser,
            umKihonMitsumoriId, originalJotai);
    }

    // ===================================================================
    // 差戻し処理
    // 【変換元】Mcm2008uScreen.vb SASHIMODOSHIButton_Click
    // ===================================================================

    /** 【VB準拠】WHERE 句に取り直した時点の承認状態を含め、更新件数を返す。 */
    public int sashimodoshi(BigDecimal umKihonMitsumoriId, String originalJotai, String loginUser) {
        return jdbc.update(
            "UPDATE MCM.MCM_UM_KIHON_MITSUMORI " +
            "SET SYOUNIN_JOTAI=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=? " +
            "WHERE UM_KIHON_MITSUMORI_ID=? AND SYOUNIN_JOTAI=?",
            McmConstants.SHONINJOTAI_SASHIMODOSHI_CD, loginUser, umKihonMitsumoriId, originalJotai);
    }

    // ===================================================================
    // private
    // ===================================================================

    private String toDateTimeStr(java.sql.Timestamp t) {
        return t == null ? "" : com.daifuku.mcm.common.DateUtils.formatDateTimeMinutes(t.toLocalDateTime());
    }

    private String toDateStr(Date d) {
        if (d == null) return "";
        return d.toLocalDate().format(DT_FMT);
    }
}
