package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.form.Mcm2005uForm;

/**
 * 【変換元】Mcm2005uDataSet.Designer.vb / Mcm2005uTabControl.vb
 * MCM2005U 保守見積内容設定リポジトリ
 *
 * SQL Server 構文使用。全テーブル名に MCM. スキーマ付与。
 * 実列のみ更新し、集計はサービスでトランザクション内に実施。
 */
@Repository
public class Mcm2005uRepository {

    @Autowired
    private JdbcTemplate jdbc;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    // ===================================================================
    // エントリポイント補完クエリ
    // 【変換元】Mcm2005uDelivery.vb — UmMitsumoriID / UmKihonBrandID プロパティ参照
    // ===================================================================

    /**
     * umKihonBrandId のみ指定時: 最初の期間の umMitsumoriId を取得する
     */
    public BigDecimal findMitsumoriIdByBrandId(BigDecimal umKihonBrandId) {
        return jdbc.queryForObject(
            "SELECT TOP 1 M.UM_MITSUMORI_ID " +
            "FROM MCM.MCM_UM_MITSUMORI M " +
            "INNER JOIN MCM.MCM_UM_KIHON_BRAND B ON B.UM_KIHON_MITSUMORI_ID = M.UM_KIHON_MITSUMORI_ID " +
            "WHERE B.UM_KIHON_BRAND_ID = ? " +
            "ORDER BY M.KAISI_DT",
            BigDecimal.class, umKihonBrandId);
    }

    /**
     * umMitsumoriId のみ指定時: 最初のブランドの umKihonBrandId を取得する
     */
    public BigDecimal findBrandIdByMitsumoriId(BigDecimal umMitsumoriId) {
        return jdbc.queryForObject(
            "SELECT TOP 1 B.UM_KIHON_BRAND_ID " +
            "FROM MCM.MCM_UM_KIHON_BRAND B " +
            "INNER JOIN MCM.MCM_UM_MITSUMORI M ON M.UM_KIHON_MITSUMORI_ID = B.UM_KIHON_MITSUMORI_ID " +
            "WHERE M.UM_MITSUMORI_ID = ? " +
            "ORDER BY B.UM_KIHON_BRAND_ID",
            BigDecimal.class, umMitsumoriId);
    }

    // ===================================================================
    // ブランド基本情報取得 (MCM_UM_KIHON_BRAND)
    // 【変換元】MCM_UM_KIHON_BRANDTableAdapter.FillBrand
    // ===================================================================

    public void fillKihonBrand(Mcm2005uForm form, BigDecimal umKihonBrandId) {
        List<Mcm2005uForm> list = jdbc.query(
            "SELECT B.UM_KIHON_BRAND_ID, B.UM_KIHON_MITSUMORI_ID, B.BRAND_NK, B.BRANDSYOSAI_NK, " +
            "       B.KEIYAKUJIKANTAI, B.HARDHOSYU_KIN, B.HOSEISOFTHOSHU_KIN " +
            "FROM MCM.MCM_UM_KIHON_BRAND B " +
            "WHERE B.UM_KIHON_BRAND_ID = ?",
            new Object[]{umKihonBrandId},
            (rs, rowNum) -> {
                Mcm2005uForm tmp = new Mcm2005uForm();
                tmp.setUmKihonBrandId(rs.getBigDecimal("UM_KIHON_BRAND_ID"));
                tmp.setUmKihonMitsumoriId(rs.getBigDecimal("UM_KIHON_MITSUMORI_ID"));
                tmp.setBrandNk(rs.getString("BRAND_NK"));
                tmp.setBrandsyosaiNk(rs.getString("BRANDSYOSAI_NK"));
                tmp.setKeiyakujikantai(rs.getString("KEIYAKUJIKANTAI"));
                tmp.setHardhosyuKinKihon(rs.getBigDecimal("HARDHOSYU_KIN"));
                tmp.setHoseisofthosyuKin(rs.getBigDecimal("HOSEISOFTHOSHU_KIN"));
                return tmp;
            });
        if (!list.isEmpty()) {
            Mcm2005uForm src = list.get(0);
            form.setUmKihonBrandId(src.getUmKihonBrandId());
            form.setUmKihonMitsumoriId(src.getUmKihonMitsumoriId());
            form.setBrandNk(src.getBrandNk());
            form.setBrandsyosaiNk(src.getBrandsyosaiNk());
            form.setKeiyakujikantai(src.getKeiyakujikantai());
            form.setHardhosyuKinKihon(src.getHardhosyuKinKihon());
            form.setHoseisofthosyuKin(src.getHoseisofthosyuKin());
        }
    }

    // ===================================================================
    // 期間情報取得 (MCM_UM_MITSUMORI)
    // 【変換元】Mcm2005uDelivery.vb — UmMitsumoriID 参照
    // ===================================================================

    public void fillMitsumori(Mcm2005uForm form, BigDecimal umMitsumoriId) {
        List<String[]> list = jdbc.query(
            "SELECT UM_MITSUMORI_ID, KAISI_DT, SYURYO_DT " +
            "FROM MCM.MCM_UM_MITSUMORI " +
            "WHERE UM_MITSUMORI_ID = ?",
            new Object[]{umMitsumoriId},
            (rs, rowNum) -> {
                BigDecimal mId = rs.getBigDecimal("UM_MITSUMORI_ID");
                LocalDateTime kaisi = rs.getObject("KAISI_DT", LocalDateTime.class);
                LocalDateTime syuryo = rs.getObject("SYURYO_DT", LocalDateTime.class);
                return new String[]{
                    mId != null ? mId.toPlainString() : null,
                    kaisi != null ? DT_FMT.format(kaisi) : "",
                    syuryo != null ? DT_FMT.format(syuryo) : ""
                };
            });
        if (!list.isEmpty()) {
            String[] row = list.get(0);
            form.setUmMitsumoriId(row[0] != null ? new java.math.BigDecimal(row[0]) : null);
            form.setKaisiDt(row[1]);
            form.setSyuryoDt(row[2]);
        }
    }

    // ===================================================================
    // 見積状態取得 (MCM_UM_KIHON_MITSUMORI)
    // 【変換元】Mcm2005uTabControl.vb — jotaiValue / shoninJotaiValue
    // ===================================================================

    public void fillJotai(Mcm2005uForm form, BigDecimal umKihonMitsumoriId) {
        List<String[]> list = jdbc.query(
            "SELECT JOTAI, SYOUNIN_JOTAI " +
            "FROM MCM.MCM_UM_KIHON_MITSUMORI " +
            "WHERE UM_KIHON_MITSUMORI_ID = ?",
            new Object[]{umKihonMitsumoriId},
            (rs, rowNum) -> new String[]{rs.getString("JOTAI"), rs.getString("SYOUNIN_JOTAI")});
        if (!list.isEmpty()) {
            String[] row = list.get(0);
            form.setJotai(row[0]);
            form.setSyouninJotai(row[1]);
        }
    }

    // ===================================================================
    // 見積条件取得 (MCM_UM_BRAND)
    // 【変換元】MCM_UM_BRANDTableAdapter.Fill (umMitsumoriId + umKihonBrandId)
    // ===================================================================

    public void fillBrand(Mcm2005uForm form, BigDecimal umMitsumoriId, BigDecimal umKihonBrandId) {
        List<Mcm2005uForm> rows = jdbc.query(
            "SELECT MITSUMORICHUKI, HARDHOSYU_KIN, CHOSEI_KIN, HOSHU_KIN, BIKO " +
            "FROM MCM.MCM_UM_BRAND " +
            "WHERE UM_MITSUMORI_ID = ? AND UM_KIHON_BRAND_ID = ?",
            new Object[]{umMitsumoriId, umKihonBrandId},
            (rs, rowNum) -> {
                Mcm2005uForm tmp = new Mcm2005uForm();
                tmp.setMitsumorichuki(rs.getString("MITSUMORICHUKI"));
                tmp.setHardhosyuKin(rs.getBigDecimal("HARDHOSYU_KIN"));
                tmp.setChoseiKin(rs.getBigDecimal("CHOSEI_KIN"));
                tmp.setHoshuKin(rs.getBigDecimal("HOSHU_KIN"));
                tmp.setBiko(rs.getString("BIKO"));
                return tmp;
            });
        if (!rows.isEmpty()) {
            Mcm2005uForm src = rows.get(0);
            form.setMitsumorichuki(src.getMitsumorichuki());
            form.setHardhosyuKin(src.getHardhosyuKin());
            form.setChoseiKin(src.getChoseiKin());
            form.setHoshuKin(src.getHoshuKin());
            form.setBiko(src.getBiko());
        }
    }

    // ===================================================================
    // 機器単価グリッド取得 (MCM_UM_TANKA JOIN MCM_UM_KIKIKOSEI LEFT JOIN MCM_UM_KIKIMEISAI)
    // 【変換元】MCM_UM_TANKATableAdapter.Fill (umMitsumoriId + umKihonBrandId)
    //          親子リレーション: MCM_UM_KIKIKOSEI → MCM_UM_TANKA
    // ===================================================================

    /*
     * 【性能改善 B-21】総数・数量を求めるサブクエリ V に、外側と同じ期間・ブランドの条件を付けた。
     *   従来は V に条件が無く、全見積の単価を個体明細と結合して集計してから結合していた
     *   （SSMS 実測：CPU 103 秒、MCM_TM_KOTAIMEISAI 約 623 万ページ読み取り → 条件追加後 CPU 1 秒・経過 0.25 秒）。
     *   V の UMF は外側の T と同じ単価、UMC は外側の K と同じ機器構成のため、結果は変わらない
     *   （288 行で EXCEPT の差分 0 件を確認）。
     *   OPTION (OPTIMIZE FOR UNKNOWN)：JDBC のパラメーター付き SQL では、実際の値で見積もった実行計画（パラメーター スニッフィング）が
     *   個体明細（MCM_TM_KOTAIMEISAI・MCM_UM_KOTAIMEISAI）を単価 1 行ごとに全件読む形になり、条件追加後も 24 秒かかった。
     *   値を見ずに見積もる指定で 0.24 秒（sp_executesql で実測。結果は差分 0 件）。DB・索引は変更しない。
     *   MCM2005U の表示のほか、再集計（McmCustomerTotalsService）・
     *   見積総括表（McmCustomerReportService）もこのメソッドを使う。
     */
    public List<Mcm2005uForm.TankaRowForm> findTankaRows(BigDecimal umMitsumoriId, BigDecimal umKihonBrandId) {
        return jdbc.query(
            "SELECT M.SEIZOMAKER_NK,M.KIKIKATASHIKI,ISNULL(V.SOSU_NM,M.SOSU_NM) AS SOSU_NM,T.CREATED_DT,T.CREATED_BY,T.LASTUPDATE_DT,T.LASTUPDATE_BY,T.UM_TANKA_ID,K.UM_KIKIKOSEI_ID,ISNULL(V.SURYO_NM,M.SURYO_NM) AS SURYO_NM,T.HYOJUN_KIN, " +
            "ISNULL(ISNULL(V.SURYO_NM,M.SURYO_NM),0)*ISNULL(T.HYOJUN_KIN,0) AS HYOJUNSHOKEI_KIN, " +
            "ISNULL(ISNULL(V.SURYO_NM,M.SURYO_NM),0)*ISNULL(T.SIKIRI_KIN,0) AS SIKIRISHOKEI_KIN,ISNULL(A.CONTROLLER_FLG,K.CONTROLLER_FLG) CONTROLLER_FLG,K.CONTROLLER_FLG AS KOSEI_CONTROLLER_FLG,K.KIKIKOSEI_NK,T.SIKIRI_KIN,T.TORIHOSYUJIKAN_ID,T.DAIFUKUHOSYUJIKAN_ID,T.TENKENKAISU,T.TENKENYOBI,T.HOSYUHOHO,T.PACK_FLG,T.KEIYAKUNAIYO,T.KEIYAKU_NO,T.BIKO,K.SET_NM,K.HYOJIJUN,M.KIKIHINMEI_NK AS MEISAI_NM " +
            "FROM MCM.MCM_UM_TANKA T JOIN MCM.MCM_UM_KIKIMEISAI M ON M.UM_KIKIMEISAI_ID=T.UM_KIKIMEISAI_ID JOIN MCM.MCM_UM_KIKIKOSEI K ON K.UM_KIKIKOSEI_ID=M.UM_KIKIKOSEI_ID " +
            "LEFT JOIN MCM.MCM_MA_ATSUKAIKIKI A ON A.ATSUKAIKIKI_ID=M.ATSUKAIKIKI_ID " +
            "LEFT JOIN (SELECT SUM(MAF.SURYO_NM) AS SURYO_NM,UMF.UM_TANKA_ID,TMD.SURYO_NM AS SOSU_NM " +
            "FROM MCM.MCM_UM_TANKA UMF JOIN MCM.MCM_UM_KIKIMEISAI UMD ON UMD.UM_KIKIMEISAI_ID=UMF.UM_KIKIMEISAI_ID " +
            "JOIN MCM.MCM_UM_KIKIKOSEI UMC ON UMC.UM_KIKIKOSEI_ID=UMD.UM_KIKIKOSEI_ID " +
            "JOIN MCM.MCM_UM_KOTAIMEISAI UME ON UME.UM_KIKIMEISAI_ID=UMD.UM_KIKIMEISAI_ID " +
            "JOIN MCM.MCM_TM_TANKA TMF ON TMF.TM_TANKA_ID=UMF.TM_TANKA_ID " +
            "JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMD.TM_KIKIMEISAI_ID=TMF.TM_KIKIMEISAI_ID AND TMD.KIKIMEISAI_ID=UMD.KIKIMEISAI_ID " +
            "JOIN MCM.MCM_TM_KOTAIMEISAI TME ON TME.TM_KIKIMEISAI_ID=TMD.TM_KIKIMEISAI_ID AND TME.KOTAIKANRI_ID=UME.KOTAIKANRI_ID " +
            "JOIN MCM.MCM_MA_KIKIMEISAI MAF ON MAF.KIKIMEISAI_ID=TMD.KIKIMEISAI_ID " +
            "WHERE UMF.UM_MITSUMORI_ID=? AND UMC.UM_KIHON_BRAND_ID=? GROUP BY UMF.UM_TANKA_ID,TMD.SURYO_NM) V ON V.UM_TANKA_ID=T.UM_TANKA_ID " +
            "WHERE T.UM_MITSUMORI_ID=? AND K.UM_KIHON_BRAND_ID=? ORDER BY K.HYOJIJUN,M.HYOJIJUN,T.UM_TANKA_ID " +
            "OPTION (OPTIMIZE FOR UNKNOWN)",
            new Object[]{umMitsumoriId, umKihonBrandId, umMitsumoriId, umKihonBrandId},
            (rs, rowNum) -> {
                Mcm2005uForm.TankaRowForm row = new Mcm2005uForm.TankaRowForm();
                row.setSeizomakerNk(rs.getString("SEIZOMAKER_NK"));row.setKikikatashiki(rs.getString("KIKIKATASHIKI"));
                row.setSosuNm(rs.getBigDecimal("SOSU_NM")==null?"":rs.getBigDecimal("SOSU_NM").stripTrailingZeros().toPlainString());
                row.setCreatedDt(displayDate(rs.getObject("CREATED_DT",LocalDateTime.class)));row.setCreatedBy(rs.getString("CREATED_BY"));row.setLastupdateDt(displayDate(rs.getObject("LASTUPDATE_DT",LocalDateTime.class)));row.setLastupdateBy(rs.getString("LASTUPDATE_BY"));
                row.setUmTankaId(rs.getBigDecimal("UM_TANKA_ID"));
                row.setUmKikoseiId(rs.getBigDecimal("UM_KIKIKOSEI_ID"));
                row.setSetNm(rs.getString("SET_NM"));
                row.setMeisaiNm(rs.getString("MEISAI_NM"));
                row.setSuryoNm(rs.getBigDecimal("SURYO_NM")==null?"0":rs.getBigDecimal("SURYO_NM").stripTrailingZeros().toPlainString());
                row.setKikikoseiNk(rs.getString("KIKIKOSEI_NK"));
                row.setSikiriKin(rs.getBigDecimal("SIKIRI_KIN"));
                row.setTorihosyujikanId(rs.getBigDecimal("TORIHOSYUJIKAN_ID"));
                row.setDaifukuhosyujikanId(rs.getBigDecimal("DAIFUKUHOSYUJIKAN_ID"));
                row.setTenkenkaisu(rs.getBigDecimal("TENKENKAISU"));
                row.setTenkenyobi(rs.getString("TENKENYOBI"));
                row.setHosyuhoho(rs.getString("HOSYUHOHO"));
                row.setPackFlg(rs.getBoolean("PACK_FLG"));
                row.setKeiyakunaiyo(rs.getString("KEIYAKUNAIYO"));
                row.setKeiyakuNo(rs.getString("KEIYAKU_NO"));
                row.setBiko(rs.getString("BIKO"));
                row.setHyojunKin(rs.getBigDecimal("HYOJUN_KIN"));
                row.setHyojunshokeiKin(rs.getBigDecimal("HYOJUNSHOKEI_KIN"));
                row.setSikirishokeiKin(rs.getBigDecimal("SIKIRISHOKEI_KIN"));
                row.setControllerFlg(rs.getInt("CONTROLLER_FLG")==1?"1":"0");
                // 【VB準拠 通番66】見積合計のコントローラの行は機器構成の印で決める（列を足しただけで、ほかの列・並びは変えない）
                row.setKoseiControllerFlg(rs.getInt("KOSEI_CONTROLLER_FLG")==1?"1":"0");
                return row;
            });
    }

    // ===================================================================
    // 見積条件保存 MCM_UM_BRAND と MCM_UM_KIHON_BRAND
    // 【変換元】UpdateButtonTabNaiyo → MyBase.UpdateAll(MCM_UM_BRAND)
    //
    // HOSHU_KIN = HARDHOSYU_KIN(MCM_UM_BRAND) + HOSEISOFTHOSHU_KIN(MCM_UM_KIHON_BRAND) - CHOSEI_KIN
    // 【VB準拠 通番66・67・392】UpdateAll は変わった行だけを書く。保守費は調整費の欄を離れたときだけ計算し直す
    //   （Mcm2005uTabControl.CHOSEIHITextBoxChanged）。ハード保守費（HARDHOSYU_KIN）は DB の値のまま使い、計算し直さない。
    // ===================================================================

    /**
     * ブランド期間（MCM_UM_BRAND）の見積注記・調整費・備考を書く。
     * @param recalcHoshu 保守費を HARDHOSYU_KIN（DB の値）＋補正ソフト保守費（MCM_UM_KIHON_BRAND）－調整費で計算し直すか
     */
    public void updateBrand(Mcm2005uForm f,boolean recalcHoshu,String user) {
        int count=jdbc.update("UPDATE MCM.MCM_UM_BRAND SET MITSUMORICHUKI=?,CHOSEI_KIN=?,BIKO=?,"
            +"HOSHU_KIN=CASE WHEN ?=1 THEN ISNULL(HARDHOSYU_KIN,0)+ISNULL((SELECT K.HOSEISOFTHOSHU_KIN FROM MCM.MCM_UM_KIHON_BRAND K WHERE K.UM_KIHON_BRAND_ID=MCM_UM_BRAND.UM_KIHON_BRAND_ID),0)-ISNULL(?,0) ELSE HOSHU_KIN END,"
            +"LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_BRAND_ID=? AND UM_MITSUMORI_ID=?",
            emptyToNull(f.getMitsumorichuki()),f.getChoseiKin(),emptyToNull(f.getBiko()),recalcHoshu?1:0,f.getChoseiKin()==null?BigDecimal.ZERO:f.getChoseiKin(),user,f.getUmKihonBrandId(),f.getUmMitsumoriId());
        // 【VB準拠 通番384】ブランド期間の行がないときは、VB は書く行がないためこの表を書かず、ほかの登録を続ける
        if(count>1)throw new IllegalStateException("ブランド期間の情報を確認できません。再読み込みしてください。");
    }

    /** 基本見積ブランド（MCM_UM_KIHON_BRAND）の DREMOS・リモートの印を書く（変わったときだけ呼ぶ）。 */
    public void updateKihonBrandFlags(Mcm2005uForm f,String user) {
        if(jdbc.update("UPDATE MCM.MCM_UM_KIHON_BRAND SET DREMOS_FLG=?,REMOTE_FLG=?,LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_BRAND_ID=?",f.getDremosFlg()?1:0,f.getRemoteFlg()?1:0,user,f.getUmKihonBrandId())!=1)
            throw new IllegalStateException("ブランド情報が変更されています。見積から開き直してください。");
    }

    /**
     * 【VB準拠 通番66・67】見積合計の計算に使う、見積のブランドごとの値（今の期間）。並びはブランドのタブの順。
     * 【変換元】Mcm2005uScreen.UpdateButton_Click（見積合計）→ Mcm2005uTabControl.GetHoshuKin・getDremosKin・getRemoteKin
     */
    public List<java.util.Map<String,Object>> estimateBrands(BigDecimal umKihonMitsumoriId,BigDecimal umMitsumoriId){
        return jdbc.queryForList(
            "SELECT B.UM_KIHON_BRAND_ID,B.DREMOS_FLG,B.REMOTE_FLG,ISNULL(M.DREMOS_KIN,0) AS DREMOS_KIN,ISNULL(M.REMOTE_KIN,0) AS REMOTE_KIN,U.HOSHU_KIN "
            +"FROM MCM.MCM_UM_KIHON_BRAND B LEFT JOIN MCM.MCM_MA_BRAND M ON M.BRAND_ID=B.BRAND_ID "
            +"LEFT JOIN MCM.MCM_UM_BRAND U ON U.UM_KIHON_BRAND_ID=B.UM_KIHON_BRAND_ID AND U.UM_MITSUMORI_ID=? "
            +"LEFT JOIN MCM.MCM_MA_BRAND_KOSEI MAD ON MAD.BRANDKOSEI_ID=B.BRANDKOSEI_ID "
            +"WHERE B.UM_KIHON_MITSUMORI_ID=? "
            +"ORDER BY CASE WHEN MAD.HYOJIJUN IS NULL THEN 0 ELSE 1 END,MAD.HYOJIJUN,B.UM_KIHON_BRAND_ID",umMitsumoriId,umKihonMitsumoriId);
    }

    /** 今の期間の見積合計（MCM_UM_MITSUMORI.MITSUMORI_GKIN）。NULL は null。 */
    public BigDecimal mitsumoriTotal(BigDecimal umMitsumoriId){
        var rows=jdbc.queryForList("SELECT MITSUMORI_GKIN FROM MCM.MCM_UM_MITSUMORI WHERE UM_MITSUMORI_ID=?",umMitsumoriId);
        if(rows.size()!=1)throw new IllegalStateException("契約期間が見つかりません。");
        Object v=rows.get(0).get("MITSUMORI_GKIN");return v==null?null:new BigDecimal(v.toString());
    }

    /** 今の期間の見積合計を書く（前の値と違うときだけ呼ぶ）。 */
    public void updateMitsumoriTotal(BigDecimal umMitsumoriId,BigDecimal total,String user){
        if(jdbc.update("UPDATE MCM.MCM_UM_MITSUMORI SET MITSUMORI_GKIN=?,LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_MITSUMORI_ID=?",total,user,umMitsumoriId)!=1)
            throw new IllegalStateException("契約期間が見つかりません。");
    }

    /** 店舗基本見積の行を更新の終わりまで押さえる（版の確かめと書込みの間に、ほかの登録が割り込まないようにする）。 */
    public void lockHeader(BigDecimal umKihonMitsumoriId){
        if(jdbc.queryForList("SELECT UM_KIHON_MITSUMORI_ID FROM MCM.MCM_UM_KIHON_MITSUMORI WITH (UPDLOCK,HOLDLOCK) WHERE UM_KIHON_MITSUMORI_ID=?",umKihonMitsumoriId).size()!=1)
            throw new IllegalStateException("見積情報が見つかりません。");
    }

    /**
     * 店舗基本見積の更新日時・更新者だけを書く。
     * Web は店舗基本見積の更新日時を見積の版（MCM2003U・2005U の同時更新の確かめ）に使うため、登録のたびに進める
     * （VB は行ごとに元の値で確かめる。VB と違い、見出しを変えていない登録でもこの行の更新日時・更新者が変わる）。
     */
    public void touchHeader(BigDecimal umKihonMitsumoriId,String user){
        if(jdbc.update("UPDATE MCM.MCM_UM_KIHON_MITSUMORI SET LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_MITSUMORI_ID=?",user,umKihonMitsumoriId)!=1)
            throw new IllegalStateException("見積情報が見つかりません。");
    }

    /**
     * 【VB準拠 通番1869】ブランドのタブの順の UM_KIHON_BRAND_ID。
     * 【変換元】MCM_UM_KIHON_BRAND.Select(Nothing, "HYOJIJUN")（Mcm2005uScreen.Search）：DataTable の並べ替えは NULL を先頭にする。
     *   同じ表示順の行は UM_KIHON_BRAND_ID の順にそろえる。
     */
    public List<BigDecimal> brandTabOrder(BigDecimal umKihonMitsumoriId){
        return jdbc.queryForList(
            "SELECT B.UM_KIHON_BRAND_ID FROM MCM.MCM_UM_KIHON_BRAND B LEFT JOIN MCM.MCM_MA_BRAND_KOSEI MAD ON MAD.BRANDKOSEI_ID=B.BRANDKOSEI_ID "
            +"WHERE B.UM_KIHON_MITSUMORI_ID=? ORDER BY CASE WHEN MAD.HYOJIJUN IS NULL THEN 0 ELSE 1 END,MAD.HYOJIJUN,B.UM_KIHON_BRAND_ID",
            BigDecimal.class,umKihonMitsumoriId);
    }

    /**
     * 【VB準拠 通番1869】機器明細（単価の行）の並びの UM_TANKA_ID。
     * 【変換元】MCM_UM_TANKATableAdapter.Fill：ORDER BY UMD.HYOJIJUN, MAF.HYOJIJUN（Oracle の昇順は NULL を最後に並べる）。
     *   画面は選んだ機器構成の行だけを出すため、先に機器構成の並び（MCM2003U の findKoseiRows と同じ。VB の機器構成の Fill も
     *   ORDER BY UMC.HYOJIJUN, MAE.HYOJIJUN）でまとめ、同じ表示順の行は UM_TANKA_ID の順にそろえる。
     *   findTankaRows（帳票・MCM2003U の集計でも使う）の並びは変えず、MCM2005U の表示だけこの順に並べ替える。
     */
    public List<BigDecimal> tankaOrder(BigDecimal umMitsumoriId,BigDecimal umKihonBrandId){
        return jdbc.queryForList(
            "SELECT T.UM_TANKA_ID FROM MCM.MCM_UM_TANKA T JOIN MCM.MCM_UM_KIKIMEISAI UMD ON UMD.UM_KIKIMEISAI_ID=T.UM_KIKIMEISAI_ID "
            +"JOIN MCM.MCM_UM_KIKIKOSEI UMC ON UMC.UM_KIKIKOSEI_ID=UMD.UM_KIKIKOSEI_ID "
            +"LEFT JOIN MCM.MCM_MA_KIKIKOSEI MAE ON MAE.KIKIKOSEI_ID=UMC.KIKIKOSEI_ID "
            +"LEFT JOIN MCM.MCM_MA_KIKIMEISAI MAF ON MAF.KIKIMEISAI_ID=UMD.KIKIMEISAI_ID "
            +"WHERE T.UM_MITSUMORI_ID=? AND UMC.UM_KIHON_BRAND_ID=? "
            +"ORDER BY CASE WHEN UMC.HYOJIJUN IS NULL THEN 1 ELSE 0 END,UMC.HYOJIJUN,"
            +"CASE WHEN MAE.HYOJIJUN IS NULL THEN 1 ELSE 0 END,MAE.HYOJIJUN,UMC.UM_KIKIKOSEI_ID,"
            +"CASE WHEN UMD.HYOJIJUN IS NULL THEN 1 ELSE 0 END,UMD.HYOJIJUN,"
            +"CASE WHEN MAF.HYOJIJUN IS NULL THEN 1 ELSE 0 END,MAF.HYOJIJUN,T.UM_TANKA_ID",
            BigDecimal.class,umMitsumoriId,umKihonBrandId);
    }

    // ===================================================================
    // 機器単価更新 (MCM_UM_TANKA)
    // 【変換元】UpdateButtonTabNaiyo → MyBase.UpdateAll(MCM_UM_TANKA)
    //
    // 小計は数量×単価の計算値として表示し、テーブルの列として更新しない。
    // ===================================================================

    public void updateTanka(Mcm2005uForm.TankaRowForm row,String user) {
        // VB同様、参照単価と数量は変更せず、保守・点検・契約条件のみ保存する。
        if(jdbc.update("UPDATE MCM.MCM_UM_TANKA SET DAIFUKUHOSYUJIKAN_ID=?,TENKENKAISU=?,TENKENYOBI=?,HOSYUHOHO=?,PACK_FLG=?,KEIYAKUNAIYO=?,KEIYAKU_NO=?,BIKO=?,LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_TANKA_ID=?",row.getDaifukuhosyujikanId(),row.getTenkenkaisu(),emptyToNull(row.getTenkenyobi()),emptyToNull(row.getHosyuhoho()),row.getPackFlg()?1:0,emptyToNull(row.getKeiyakunaiyo()),emptyToNull(row.getKeiyakuNo()),emptyToNull(row.getBiko()),user,row.getUmTankaId())!=1)throw new IllegalStateException("単価明細が変更されています。再読み込みしてください。");
    }
    public void fillVersion(Mcm2005uForm f){
        var rows=jdbc.queryForList("SELECT H.LASTUPDATE_DT,B.DREMOS_FLG,B.REMOTE_FLG FROM MCM.MCM_UM_KIHON_BRAND B JOIN MCM.MCM_UM_KIHON_MITSUMORI H ON H.UM_KIHON_MITSUMORI_ID=B.UM_KIHON_MITSUMORI_ID JOIN MCM.MCM_UM_MITSUMORI P ON P.UM_KIHON_MITSUMORI_ID=H.UM_KIHON_MITSUMORI_ID WHERE B.UM_KIHON_BRAND_ID=? AND P.UM_MITSUMORI_ID=?",f.getUmKihonBrandId(),f.getUmMitsumoriId());
        if(rows.size()!=1)throw new IllegalStateException("同じ見積のブランドと期間を選択してください。");
        var r=rows.get(0);f.setVersion(r.get("LASTUPDATE_DT")==null?"":((java.sql.Timestamp)r.get("LASTUPDATE_DT")).toLocalDateTime().toString());f.setDremosFlg("1".equals(String.valueOf(r.get("DREMOS_FLG")))||r.get("DREMOS_FLG") instanceof Number n&&n.intValue()==1);f.setRemoteFlg(r.get("REMOTE_FLG") instanceof Number n&&n.intValue()==1);
    }
    public List<java.util.Map<String,Object>> hours(){var rows=jdbc.queryForList("SELECT * FROM MCM.MCM_MA_TORIHOSYUJIKAN WHERE EXISTS (SELECT 1 FROM MCM.MCM_MA_TORIHIKISAKI R WHERE R.TORIHIKISAKI_ID=MCM_MA_TORIHOSYUJIKAN.TORIHIKISAKI_ID AND R.DAIFUKU_FLG=1) ORDER BY HYOJIJUN,TORIHOSYUJIKAN_ID");for(var row:rows)row.put("label",hourLabel(row));return rows;}
    public String hourName(BigDecimal id){if(id==null||id.signum()==0)return "";var rows=jdbc.queryForList("SELECT * FROM MCM.MCM_MA_TORIHOSYUJIKAN WHERE TORIHOSYUJIKAN_ID=?",id);return rows.isEmpty()?"設定を確認してください":hourLabel(rows.get(0));}
    /**
     * 【性能改善 B-21】hourName の一括版。機器明細の行ごとに 1 本ずつ実行していた SQL（288 行で 288 本）を、
     *   重複を除いた ID の IN 句（1,000 件ずつ）にまとめる。戻り値の表示名は hourName と同じ
     *   （ID が null・0 は空文字、マスタに無い ID は「設定を確認してください」）。
     * @return 引数の ID（stripTrailingZeros 済み）→ 表示名
     */
    public java.util.Map<BigDecimal,String> hourNames(java.util.Collection<BigDecimal> ids){
        var result=new java.util.HashMap<BigDecimal,String>();
        var distinct=new java.util.ArrayList<BigDecimal>();
        for(BigDecimal id:ids){
            if(id==null||id.signum()==0)continue;
            BigDecimal key=id.stripTrailingZeros();
            if(!result.containsKey(key)){result.put(key,"設定を確認してください");distinct.add(id);}
        }
        for(int from=0;from<distinct.size();from+=1000){
            var chunk=distinct.subList(from,Math.min(from+1000,distinct.size()));
            var rows=jdbc.queryForList("SELECT * FROM MCM.MCM_MA_TORIHOSYUJIKAN WHERE TORIHOSYUJIKAN_ID IN ("+String.join(",",java.util.Collections.nCopies(chunk.size(),"?"))+")",chunk.toArray());
            for(var row:rows)if(row.get("TORIHOSYUJIKAN_ID")!=null)result.put(new BigDecimal(row.get("TORIHOSYUJIKAN_ID").toString()).stripTrailingZeros(),hourLabel(row));
        }
        return result;
    }
    /** hourNames の結果から1行分の表示名を引く（hourName と同じ値） */
    public static String hourNameOf(java.util.Map<BigDecimal,String> names,BigDecimal id){return id==null||id.signum()==0?"":names.getOrDefault(id.stripTrailingZeros(),"設定を確認してください");}
    /**
     * 保守時間帯の表示名。VBの「8H(B) 月～金 900～1700」と同じ並びにする。
     * 【変換元】McmHosyukeiyakuJikanDataTable（MCM1004Uの選択肢生成と同一書式）
     */
    private static String hourLabel(java.util.Map<String,Object> r){
        String label=numberText(r.get("HOSYUJIKAN_DT"))+"H";
        String division=numberText(r.get("HOSYU_KBN"));
        if(!division.isBlank())label+="("+division+")";
        if(r.get("KAISIYOBI")!=null)label+=" "+day(r.get("KAISIYOBI"))+"～"+day(r.get("SYURYOYOBI"));
        if(r.get("KAISIJIKAN_DT")!=null)label+=" "+numberText(r.get("KAISIJIKAN_DT"))+"～"+numberText(r.get("SYURYOJIKAN_DT"));
        // 【VB準拠 通番120】空文字の例外曜日は例外なし（Oracle では空文字は NULL で、0 とみなす）
        if(r.get("REIGAIYOBI")!=null&&!numberText(r.get("REIGAIYOBI")).isBlank()&&!numberText(r.get("REIGAIYOBI")).trim().equals("0"))label+=" ("+day(r.get("REIGAIYOBI"))+" "+numberText(r.get("REIGAIKAISIJIKAN_DT"))+"～"+numberText(r.get("REIGAISYURYOJIKAN_DT"))+")";
        return label;
    }
    private static String numberText(Object v){return v==null?"":v instanceof BigDecimal n?n.stripTrailingZeros().toPlainString():v.toString();}
    /** 曜日コードは 1=日 〜 7=土。McmHoshuJikanUtility の整合性チェックと同じ採番。 */
    private static String day(Object v){return java.util.Map.of("1","日","2","月","3","火","4","水","5","木","6","金","7","土").getOrDefault(numberText(v),"");}
    public List<java.util.Map<String,Object>> tenpoChoices(){
        // TANTO_NK はVBの SelectedIndexChanged と同じく、店舗選択時に担当者欄へ反映するために取得する。
        var rows=jdbc.queryForList("SELECT TENPO_ID,MEISHO1_NK,MEISHO2_NK,MEISHO3_NK,MEISHO4_NK,TANTO_NK FROM MCM.MCM_MA_TENPO ORDER BY MEISHO1_NK,MEISHO4_NK,TENPO_ID");
        for(var row:rows)row.put("label",java.util.List.of("MEISHO1_NK","MEISHO2_NK","MEISHO3_NK","MEISHO4_NK").stream().map(k->java.util.Objects.toString(row.get(k),"")).filter(v->!v.isBlank()).collect(java.util.stream.Collectors.joining(" ")));return rows;
    }
    /**
     * 見出し（依頼元・送付先の店舗と担当者）を書く。
     * 【通番393】店舗の名称は、店舗を変えた側だけを店舗マスタから写す（作成者の決定）。VB の MCM2005U は名称を写さないが、
     *   そのままでは店舗の ID と名称が食い違うため。変えていない側は保存済みの名称を残す。
     * @param current 登録の前の DB の値
     */
    public void updateHeader(Mcm2005uForm f,Mcm2005uForm current,String user){
        var header=f.getHeader();
        var columns=new java.util.ArrayList<String>();var args=new java.util.ArrayList<Object>();
        for(String prefix:java.util.List.of("IRAI","SOFU")){
            BigDecimal id=prefix.equals("IRAI")?header.getIraitenpoId():header.getSofutenpoId();
            BigDecimal before=prefix.equals("IRAI")?current.getHeader().getIraitenpoId():current.getHeader().getSofutenpoId();
            if(id==null?before==null:before!=null&&id.compareTo(before)==0)continue;
            var rows=id==null?java.util.List.<java.util.Map<String,Object>>of():jdbc.queryForList("SELECT * FROM MCM.MCM_MA_TENPO WHERE TENPO_ID=?",id);
            if(id!=null&&rows.isEmpty())throw new IllegalStateException("依頼元・送付先の店舗を選択し直してください。");
            columns.add(prefix+"TENPO_ID=?");args.add(id);
            for(String name:java.util.List.of("MEISHO1_NK","MEISHO2_NK","MEISHO3_NK","MEISHO4_NK","TENPORYAKU_NK")){columns.add(prefix+name+"=?");Object v=rows.isEmpty()?null:rows.get(0).get(name);args.add(v instanceof String s?emptyToNull(s):v);}
        }
        columns.add("IRAITANTO_NK=?");args.add(emptyToNull(header.getIraitantoNk()));columns.add("SOFUTANTO_NK=?");args.add(emptyToNull(header.getSofutantoNk()));args.add(user);args.add(f.getUmKihonMitsumoriId());
        if(jdbc.update("UPDATE MCM.MCM_UM_KIHON_MITSUMORI SET "+String.join(",",columns)+",LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_MITSUMORI_ID=?",args.toArray())!=1)throw new IllegalStateException("見積情報が見つかりません。");
    }
    /** 【VB準拠 通番392】期間（MCM_UM_MITSUMORI）の備考を書く（変わったときだけ呼ぶ）。 */
    public void updatePeriodBiko(Mcm2005uForm f,String user){
        if(jdbc.update("UPDATE MCM.MCM_UM_MITSUMORI SET BIKO=?,LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_MITSUMORI_ID=? AND UM_KIHON_MITSUMORI_ID=?",emptyToNull(f.getPeriodBiko()),user,f.getUmMitsumoriId(),f.getUmKihonMitsumoriId())!=1)throw new IllegalStateException("契約期間が見つかりません。");
    }
    /** Oracle互換：空文字（長さ0）のみを NULL に変換する（空白のみはそのまま保持）。 */
    private static String emptyToNull(String value){return value==null||value.isEmpty()?null:value;}
    private static String displayDate(LocalDateTime value){return value==null?"":value.format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"));}
    public void fillLayout(Mcm2005uForm f){
        var p=jdbc.queryForMap("SELECT BIKO,CREATED_DT,CREATED_BY,LASTUPDATE_DT,LASTUPDATE_BY FROM MCM.MCM_UM_MITSUMORI WHERE UM_MITSUMORI_ID=? AND UM_KIHON_MITSUMORI_ID=?",f.getUmMitsumoriId(),f.getUmKihonMitsumoriId());f.setPeriodBiko((String)p.get("BIKO"));f.setPeriodMeta(displayMeta(p));
        // 【VB準拠 通番1866】タブの下の登録日時・登録者・更新日時・更新者は基本見積ブランド（MCM_UM_KIHON_BRAND）の値
        //   （Mcm2005uTabControl.Designer.vb：CREATED_DTCPTextBox などは MCM_UM_KIHON_BRANDBindingSource にバインド）
        var rows=jdbc.queryForList("SELECT CREATED_DT,CREATED_BY,LASTUPDATE_DT,LASTUPDATE_BY FROM MCM.MCM_UM_KIHON_BRAND WHERE UM_KIHON_BRAND_ID=?",f.getUmKihonBrandId());f.setBrandPeriodMeta(displayMeta(rows.isEmpty()?new java.util.LinkedHashMap<>():rows.get(0)));
    }
    private java.util.Map<String,Object> displayMeta(java.util.Map<String,Object> row){for(String key:java.util.List.of("CREATED_DT","LASTUPDATE_DT")){Object v=row.get(key);row.put(key,v instanceof java.sql.Timestamp t?displayDate(t.toLocalDateTime()):v==null?"":v.toString());}return row;}
}
