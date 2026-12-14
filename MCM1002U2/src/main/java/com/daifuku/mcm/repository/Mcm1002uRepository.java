package com.daifuku.mcm.repository;

import com.daifuku.mcm.form.Mcm1002u1Form;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 【変換元】Mcm1002u1DataSet.xsd（TableAdapter SelectCommand）
 *   MCM1002U Screen1 - 需要家見積作成（機器構成選定）Repository
 *
 * Oracle→SQL Server 変換ルール:
 *   NVL(x,y)                    → ISNULL(x,y)
 *   DECODE(NVL(x,0),0,0,1)       → CASE WHEN ISNULL(x,0)=0 THEN 0 ELSE 1 END
 *   col = tbl.col (+)            → LEFT JOIN
 */
@Repository
public class Mcm1002uRepository {

    @Autowired
    private JdbcTemplate jdbc;

    // =========================================================================
    // 機器構成パターン（チェックフラグ付き）
    // 【変換元】Mcm1002u1DataSet.xsd - MCM_MA_KIKIKOSEITableAdapter.Fill
    //   元SQL:
    //     SELECT MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, MAE.SET_NM, MAE.TANI,
    //            MAE.TEHAISEIBAN, MAE.BIKO,
    //            NVL(TKV.TM_KIKIKOSEI_ID, 0) AS TM_KIKIKOSEI_ID,
    //            DECODE(NVL(TKV.TM_KIKIKOSEI_ID, 0), 0, 0, 1) AS CHECK_FLG,
    //            MAE.HYOJIJUN
    //       FROM MCM_MA_KIKIKOSEI MAE,
    //            (SELECT TMC.TM_KIKIKOSEI_ID, TMC.KIKIKOSEI_ID
    //               FROM MCM_TM_KIKIKOSEI TMC, MCM_TM_MITSUMORI TMA, MCM_TM_KEIYAKUJIKAN TMB
    //              WHERE TMC.TM_IRAI_ID = TMA.TM_IRAI_ID AND TMA.TM_IRAI_ID = TMB.TM_IRAI_ID
    //                AND TMB.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId) TKV
    //      WHERE MAE.KIKIKOSEI_ID = TKV.KIKIKOSEI_ID (+) AND MAE.PLANT_ID = :plantId
    //      ORDER BY MAE.HYOJIJUN
    // =========================================================================
    public List<Mcm1002u1Form.KikikoseiRow> findKikikosei(BigDecimal plantId, BigDecimal tmKeiyakujikanId) {
        String sql =
            "SELECT MAE.KIKIKOSEI_ID, MAE.KIKIKOSEI_NK, MAE.SET_NM, MAE.TANI," +
            "       MAE.TEHAISEIBAN, MAE.BIKO," +
            "       ISNULL(TKV.TM_KIKIKOSEI_ID, 0) AS TM_KIKIKOSEI_ID," +
            "       CASE WHEN ISNULL(TKV.TM_KIKIKOSEI_ID, 0) = 0 THEN 0 ELSE 1 END AS CHECK_FLG," +
            "       MAE.HYOJIJUN" +
            "  FROM MCM.MCM_MA_KIKIKOSEI MAE" +
            "  LEFT JOIN (" +
            "       SELECT TMC.TM_KIKIKOSEI_ID, TMC.KIKIKOSEI_ID" +
            "         FROM MCM.MCM_TM_KIKIKOSEI TMC" +
            "         INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TMC.TM_IRAI_ID = TMA.TM_IRAI_ID" +
            "         INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID" +
            "        WHERE TMB.TM_KEIYAKUJIKAN_ID = ?" +
            "  ) TKV ON MAE.KIKIKOSEI_ID = TKV.KIKIKOSEI_ID" +
            " WHERE MAE.PLANT_ID = ?" +
            " ORDER BY MAE.HYOJIJUN";
        List<Map<String, Object>> rows = jdbc.queryForList(sql,
                nz(tmKeiyakujikanId), plantId);
        List<Mcm1002u1Form.KikikoseiRow> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Mcm1002u1Form.KikikoseiRow f = new Mcm1002u1Form.KikikoseiRow();
            f.setKikikoseiId(toBD(row.get("KIKIKOSEI_ID")));
            f.setKikikoseiNk(toStr(row.get("KIKIKOSEI_NK")));
            f.setSetNm(toBD(row.get("SET_NM")));
            f.setTani(toStr(row.get("TANI")));
            f.setTehaiseiban(toStr(row.get("TEHAISEIBAN")));
            f.setBiko(toStr(row.get("BIKO")));
            f.setTmKikikoseiId(toBD(row.get("TM_KIKIKOSEI_ID")));
            f.setHyojijun(toBD(row.get("HYOJIJUN")));
            f.setChecked(toInt(row.get("CHECK_FLG")) == 1);
            list.add(f);
        }
        return list;
    }

    // =========================================================================
    // 1セット分の構成明細
    // 【変換元】Mcm1002u1DataSet.xsd - MCM_MA_KIKIMEISAITableAdapter.Fill
    //   元SQL:
    //     SELECT MAF.KIKIMEISAI_ID, MAF.KIKIKOSEI_ID, MAF.KIKIHINMEI_NK,
    //            MAF.KIKIKATASHIKI, MAF.SURYO_NM, MAF.BIKO, 0 AS CHECK_FLG,
    //            0 AS SEIZOMAKER_ID, '0' AS SEIZOMAKER_NK, 0 AS TM_KIKIKOSEI_ID,
    //            0 AS ATSUKAIKIKI_ID, MAH.CONTROLLER_FLG, MAF.HYOJIJUN,
    //            MAM.OYAKIKIBUNRUI_CD
    //       FROM MCM_MA_KIKIMEISAI MAF, MCM_MA_ATSUKAIKIKI MAH, MCM_MA_KIKIBUNRUI MAM
    //      WHERE MAF.ATSUKAIKIKI_ID = MAH.ATSUKAIKIKI_ID AND MAH.KIKIBUNRUI_ID = MAM.KIKIBUNRUI_ID
    //      ORDER BY MAF.HYOJIJUN
    //
    //   【Web版差異】VB版はDataRelation(FK_MCM_MA_KIKIKOSEI_MCM_MA_KIKIMEISAI)で
    //   機器構成グリッドとの親子関係によりplant単位に絞り込まれる。
    //   Web版はSQL側でMCM_MA_KIKIKOSEI経由でPLANT_IDを絞り込む（業務的に同義）。
    //   併せて製造メーカー名(SEIZOMAKER_NK)も実データで取得する（VB版は'0'固定だが
    //   画面表示上必要なため実装時に正しいマスタ結合に変更）。
    // =========================================================================
    // 【不一致修正】元VB: Mcm1002u1_MCM_MA_KIKIMEISAITableAdapter.xml
    //   DECODE(NVL(TKV.TM_KIKIMEISAI_ID, 0), 0, 0, 1) AS CHECK_FLG
    //   （TKV = 指定の取引先見積契約時間IDに登録済みの取引先見積機器明細）
    //   従来は CHECK_FLG を常に0としており、複製・修正時に複製元の選択状態が
    //   機器明細へ反映されていなかった。行の重複を避けるため EXISTS で判定する。
    public List<Mcm1002u1Form.KikimeisaiRow> findKikimeisai(BigDecimal plantId, BigDecimal tmKeiyakujikanId) {
        String sql =
            "SELECT MAF.KIKIMEISAI_ID, MAF.KIKIKOSEI_ID, MAF.KIKIHINMEI_NK," +
            "       MAF.KIKIKATASHIKI, MAF.SURYO_NM, MAF.BIKO," +
            "       MAH.ATSUKAIKIKI_ID, MAH.SEIZOMAKER_ID, MAJ.SEIZOMAKER_NK, MAH.CONTROLLER_FLG," +
            "       MAF.HYOJIJUN, MAM.OYAKIKIBUNRUI_CD," +
            // 元VB: NVL(TKV.TM_KIKIMEISAI_ID, 0) AS TM_KIKIMEISAI_ID（修正時に既存IDを引き継ぐため）
            "       ISNULL((SELECT TOP 1 TMD.TM_KIKIMEISAI_ID FROM MCM.MCM_TM_KIKIMEISAI TMD" +
            "              INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMD.TM_KIKIKOSEI_ID = TMC.TM_KIKIKOSEI_ID" +
            "              INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TMC.TM_IRAI_ID = TMA.TM_IRAI_ID" +
            "              INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID" +
            "             WHERE TMB.TM_KEIYAKUJIKAN_ID = ?" +
            "               AND TMD.KIKIMEISAI_ID = MAF.KIKIMEISAI_ID" +
            "             ORDER BY TMD.TM_KIKIMEISAI_ID), 0) AS TM_KIKIMEISAI_ID," +
            "       CASE WHEN EXISTS (" +
            "            SELECT 1 FROM MCM.MCM_TM_KIKIMEISAI TMD" +
            "              INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMD.TM_KIKIKOSEI_ID = TMC.TM_KIKIKOSEI_ID" +
            "              INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TMC.TM_IRAI_ID = TMA.TM_IRAI_ID" +
            "              INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID" +
            "             WHERE TMB.TM_KEIYAKUJIKAN_ID = ?" +
            "               AND TMD.KIKIMEISAI_ID = MAF.KIKIMEISAI_ID" +
            "       ) THEN 1 ELSE 0 END AS CHECK_FLG" +
            "  FROM MCM.MCM_MA_KIKIMEISAI MAF" +
            "  INNER JOIN MCM.MCM_MA_KIKIKOSEI MAE ON MAF.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID" +
            "  INNER JOIN MCM.MCM_MA_ATSUKAIKIKI MAH ON MAF.ATSUKAIKIKI_ID = MAH.ATSUKAIKIKI_ID" +
            "  INNER JOIN MCM.MCM_MA_KIKIBUNRUI MAM ON MAH.KIKIBUNRUI_ID = MAM.KIKIBUNRUI_ID" +
            "  LEFT JOIN MCM.MCM_MA_SEIZOMAKER MAJ ON MAH.SEIZOMAKER_ID = MAJ.SEIZOMAKER_ID" +
            " WHERE MAE.PLANT_ID = ?" +
            " ORDER BY MAF.HYOJIJUN";
        List<Map<String, Object>> rows = jdbc.queryForList(sql, nz(tmKeiyakujikanId), nz(tmKeiyakujikanId), plantId);
        List<Mcm1002u1Form.KikimeisaiRow> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Mcm1002u1Form.KikimeisaiRow f = new Mcm1002u1Form.KikimeisaiRow();
            f.setKikimeisaiId(toBD(row.get("KIKIMEISAI_ID")));
            f.setKikikoseiId(toBD(row.get("KIKIKOSEI_ID")));
            f.setKikihinmeiNk(toStr(row.get("KIKIHINMEI_NK")));
            f.setKikikatashiki(toStr(row.get("KIKIKATASHIKI")));
            f.setSuryoNm(toBD(row.get("SURYO_NM")));
            f.setBiko(toStr(row.get("BIKO")));
            f.setAtsukaikikiId(toBD(row.get("ATSUKAIKIKI_ID")));
            f.setSeizomakerId(toBD(row.get("SEIZOMAKER_ID")));
            f.setSeizomakerNk(toStr(row.get("SEIZOMAKER_NK")));
            f.setHyojijun(toBD(row.get("HYOJIJUN")));
            f.setOyakikibunruiCd(toStr(row.get("OYAKIKIBUNRUI_CD")));
            f.setTmKikimeisaiId(toBD(row.get("TM_KIKIMEISAI_ID")));
            f.setControllerFlg(toInt(row.get("CONTROLLER_FLG")) == 1);
            f.setChecked(toInt(row.get("CHECK_FLG")) == 1);
            list.add(f);
        }
        return list;
    }

    // =========================================================================
    // 機器個体毎の明細
    // 【変換元】Mcm1002u1DataSet.xsd - MCM_MA_KIKIKOTAIMEISAITableAdapter.Fill
    //   元SQL:
    //     SELECT UVB.*, NVL(TKV.TM_KOTAIMEISAI_ID,0) AS TM_KOTAIMEISAI_ID,
    //            DECODE(NVL(TKV.TM_KOTAIMEISAI_ID,0),0,0,1) AS CHECK_FLG,
    //            NVL(TKV.TM_KIKIMEISAI_ID,0) AS TM_KIKIMEISAI_ID
    //       FROM MCM_MA_KOTAIMEISAI_V UVB,
    //            (SELECT TME.TM_KOTAIMEISAI_ID, TME.KOTAIKANRI_ID, TME.TM_KIKIMEISAI_ID, TMD.KIKIMEISAI_ID
    //               FROM MCM_TM_KOTAIMEISAI TME, MCM_TM_KIKIMEISAI TMD, MCM_TM_KIKIKOSEI TMC,
    //                    MCM_TM_MITSUMORI TMA, MCM_TM_KEIYAKUJIKAN TMB
    //              WHERE TME.TM_KIKIMEISAI_ID = TMD.TM_KIKIMEISAI_ID AND TMD.TM_KIKIKOSEI_ID = TMC.TM_KIKIKOSEI_ID
    //                AND TMC.TM_IRAI_ID = TMA.TM_IRAI_ID AND TMA.TM_IRAI_ID = TMB.TM_IRAI_ID
    //                AND TMB.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId) TKV
    //      WHERE UVB.MAG_KOTAIKANRI_ID = TKV.KOTAIKANRI_ID (+)
    //        AND UVB.MAE_PLANT_ID = :plantId
    //        AND UVB.MAI_HOSYUKEIYAKUTAISYO_FLG = 0 AND UVB.MAH_DUMMY_FLG = 0
    //        AND UVB.MAF_KIKIMEISAI_ID = TKV.KIKIMEISAI_ID (+)
    //      ORDER BY UVB.MAE_HYOJIJUN, UVB.MAF_HYOJIJUN, UVB.MAG_HYOJIJUN
    // =========================================================================
    public List<Mcm1002u1Form.KotaimeisaiRow> findKotaimeisai(BigDecimal plantId, BigDecimal tmKeiyakujikanId) {
        String sql =
            "SELECT UVB.MAG_KOTAIKANRI_ID, UVB.MAG_KOTAI_NK, UVB.MAG_SERIAL_NO," +
            "       UVB.MAG_SETCHIBASYO, UVB.MAG_ITIJINONYU_DT, UVB.MAG_KEIYAKUKIGEN_DT," +
            "       UVB.MAG_ENCHOKEIYAKUKIGEN_DT, UVB.MAG_TEKKYO_DT," +
            "       UVB.MAF_KIKIMEISAI_ID, UVB.MAF_KIKIKOSEI_ID," +
            "       UVB.MAF_KIKIHINMEI_NK, UVB.MAF_KIKIKATASHIKI, UVB.MAF_ATSUKAIKIKI_ID," +
            "       UVB.MAK_TORIHIKISAKI_ID, UVB.MAK_TORIHIKISAKI_CD, UVB.MAK_TORIHIKISAKI_NK," +
            "       UVB.MAL_TORITEL_NO, UVB.MAL_TORIFAX_NO, UVB.MAL_TORIJIGYOSYO_NK," +
            "       UVB.MAL_TORISYUTANTOSYA_NK, UVB.MAL_TORIASSISTANT_NK," +
            "       ISNULL(TKV.TM_KOTAIMEISAI_ID, 0) AS TM_KOTAIMEISAI_ID," +
            "       CASE WHEN ISNULL(TKV.TM_KOTAIMEISAI_ID, 0) = 0 THEN 0 ELSE 1 END AS CHECK_FLG," +
            "       ISNULL(TKV.TM_KIKIMEISAI_ID, 0) AS TM_KIKIMEISAI_ID," +
            "       UVB.MAD_BRAND_ID, UVB.MAD_BRANDSYOSAI_NK, UVB.MAD_BRANDKOSEI_ID," +
            "       UVB.MAC_BRAND_NK, UVB.MAH_CONTROLLER_FLG" +
            "  FROM MCM.MCM_MA_KOTAIMEISAI_V UVB" +
            "  LEFT JOIN (" +
            "       SELECT TME.TM_KOTAIMEISAI_ID, TME.KOTAIKANRI_ID, TME.TM_KIKIMEISAI_ID, TMD.KIKIMEISAI_ID" +
            "         FROM MCM.MCM_TM_KOTAIMEISAI TME" +
            "         INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TME.TM_KIKIMEISAI_ID = TMD.TM_KIKIMEISAI_ID" +
            "         INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMD.TM_KIKIKOSEI_ID = TMC.TM_KIKIKOSEI_ID" +
            "         INNER JOIN MCM.MCM_TM_MITSUMORI TMA ON TMC.TM_IRAI_ID = TMA.TM_IRAI_ID" +
            "         INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID" +
            "        WHERE TMB.TM_KEIYAKUJIKAN_ID = ?" +
            "  ) TKV ON UVB.MAG_KOTAIKANRI_ID = TKV.KOTAIKANRI_ID AND UVB.MAF_KIKIMEISAI_ID = TKV.KIKIMEISAI_ID" +
            " WHERE UVB.MAE_PLANT_ID = ?" +
            "   AND UVB.MAI_HOSYUKEIYAKUTAISYO_FLG = 0 AND UVB.MAH_DUMMY_FLG = 0" +
            " ORDER BY UVB.MAE_HYOJIJUN, UVB.MAF_HYOJIJUN, UVB.MAG_HYOJIJUN";
        List<Map<String, Object>> rows = jdbc.queryForList(sql, nz(tmKeiyakujikanId), plantId);
        List<Mcm1002u1Form.KotaimeisaiRow> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Mcm1002u1Form.KotaimeisaiRow f = new Mcm1002u1Form.KotaimeisaiRow();
            f.setKotaikanriId(toBD(row.get("MAG_KOTAIKANRI_ID")));
            f.setKotaiNk(toStr(row.get("MAG_KOTAI_NK")));
            f.setSerialNo(toStr(row.get("MAG_SERIAL_NO")));
            f.setSetchibasyo(toStr(row.get("MAG_SETCHIBASYO")));
            f.setItijinonyuDt(toDateStr(row.get("MAG_ITIJINONYU_DT")));
            f.setKeiyakukigenDt(toDateStr(row.get("MAG_KEIYAKUKIGEN_DT")));
            f.setEnchokeiyakukigenDt(toDateStr(row.get("MAG_ENCHOKEIYAKUKIGEN_DT")));
            f.setTekkyoDt(toDateStr(row.get("MAG_TEKKYO_DT")));
            f.setKikimeisaiId(toBD(row.get("MAF_KIKIMEISAI_ID")));
            f.setKikikoseiId(toBD(row.get("MAF_KIKIKOSEI_ID")));
            f.setKikihinmeiNk(toStr(row.get("MAF_KIKIHINMEI_NK")));
            f.setKikikatashiki(toStr(row.get("MAF_KIKIKATASHIKI")));
            f.setAtsukaikikiId(toBD(row.get("MAF_ATSUKAIKIKI_ID")));
            f.setTorihikisakiId(toBD(row.get("MAK_TORIHIKISAKI_ID")));
            f.setTorihikisakiCd(toStr(row.get("MAK_TORIHIKISAKI_CD")));
            f.setTorihikisakiNk(toStr(row.get("MAK_TORIHIKISAKI_NK")));
            f.setToritelNo(toStr(row.get("MAL_TORITEL_NO")));
            f.setTorifaxNo(toStr(row.get("MAL_TORIFAX_NO")));
            f.setTorijigyosyoNk(toStr(row.get("MAL_TORIJIGYOSYO_NK")));
            f.setTorisyutantosyaNk(toStr(row.get("MAL_TORISYUTANTOSYA_NK")));
            f.setToriassistantNk(toStr(row.get("MAL_TORIASSISTANT_NK")));
            f.setBrandId(toBD(row.get("MAD_BRAND_ID")));
            f.setBrandsyosaiNk(toStr(row.get("MAD_BRANDSYOSAI_NK")));
            f.setBrandkoseiId(toBD(row.get("MAD_BRANDKOSEI_ID")));
            f.setBrandNk(toStr(row.get("MAC_BRAND_NK")));
            // 元VB: TM_KOTAIMEISAI_ID（修正時に既存IDを引き継ぐため）
            f.setTmKotaimeisaiId(toBD(row.get("TM_KOTAIMEISAI_ID")));
            f.setControllerFlg(toInt(row.get("MAH_CONTROLLER_FLG")) == 1);
            f.setChecked(toInt(row.get("CHECK_FLG")) == 1);
            list.add(f);
        }
        return list;
    }

    // =========================================================================
    // プラント・納入先ヘッダ情報取得
    // 【変換元】Mcm1002u1DataSet.xsd - MCM_TM_MITSUMORITableAdapter.Fill（CommandCollection(0)）
    //   元SQL:
    //     SELECT MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK,
    //            MAA.JUSYO1_NK, MAA.JUSYO2_NK,
    //            MAB.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK,
    //            MAB.NONYUBUSYO_NK, MAB.NONYUTANTOSYA_NK, MAB.NONYUTEL_NO, MAB.NONYUFAX_NO,
    //            NVL(TKV.TORIHIKISAKI_ID,0) TORIHIKISAKI_ID, NVL(TKV.TM_IRAI_ID,0) TM_IRAI_ID,
    //            TKV.TM_IRAI_NO, NVL(TKV.TM_KEIYAKUJIKAN_ID,0) TM_KEIYAKUJIKAN_ID
    //       FROM MCM_MA_NONYUSAKI MAA, MCM_MA_PLANT MAB,
    //            (SELECT TMA.TM_IRAI_ID, TMA.TM_IRAI_NO, TMA.NONYUSAKI_ID, TMA.PLANT_ID,
    //                    TMA.TORIHIKISAKI_ID, TMB.TM_KEIYAKUJIKAN_ID
    //               FROM MCM_TM_MITSUMORI TMA, MCM_TM_KEIYAKUJIKAN TMB
    //              WHERE TMA.TM_IRAI_ID = TMB.TM_IRAI_ID AND (TMB.TM_KEIYAKUJIKAN_ID = :tmKeiyakujikanId)
    //            ) TKV
    //      WHERE MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID
    //        AND MAB.NONYUSAKI_ID = TKV.NONYUSAKI_ID (+)
    //        AND MAB.PLANT_ID = TKV.PLANT_ID (+)
    //        AND (MAB.PLANT_ID = :plantId)
    //
    //   plantIdをキーにMCM_MA_PLANT/MCM_MA_NONYUSAKIマスタを結合検索した「1件のヘッダ行」。
    //   これがVB版のMCM_TM_MITSUMORI（新規見積行のNONYUSAKI_ID/PLANT_ID等）の出典であり、
    //   ユーザー入力ではなくplantId由来のマスタ再検索結果である。
    // =========================================================================
    //   【不一致修正】元SQLの TKV（指定の取引先見積契約時間IDの既存見積）を外部結合し、
    //   TORIHIKISAKI_ID / TM_IRAI_ID / TM_IRAI_NO を取得する。VB版 NextButton_Click() は
    //   この Rows(0) の値で「修正／複製時に既存の取引先見積依頼IDを引き継ぐ」判定を行う。
    public Map<String, Object> findMitsumoriHeaderByPlantId(BigDecimal plantId, BigDecimal tmKeiyakujikanId) {
        String sql =
            "SELECT MAA.NONYUSAKI_ID, MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK," +
            "       MAA.JUSYO1_NK, MAA.JUSYO2_NK," +
            "       MAB.PLANT_ID, MAB.SUPPORT_ID, MAB.PLANT_NK," +
            "       MAB.NONYUBUSYO_NK, MAB.NONYUTANTOSYA_NK, MAB.NONYUTEL_NO, MAB.NONYUFAX_NO," +
            "       ISNULL(TKV.TORIHIKISAKI_ID, 0) AS TORIHIKISAKI_ID," +
            "       ISNULL(TKV.TM_IRAI_ID, 0) AS TM_IRAI_ID, TKV.TM_IRAI_NO" +
            "  FROM MCM.MCM_MA_NONYUSAKI MAA" +
            "  INNER JOIN MCM.MCM_MA_PLANT MAB ON MAA.NONYUSAKI_ID = MAB.NONYUSAKI_ID" +
            "  LEFT JOIN (" +
            "       SELECT TMA.TM_IRAI_ID, TMA.TM_IRAI_NO, TMA.NONYUSAKI_ID, TMA.PLANT_ID, TMA.TORIHIKISAKI_ID" +
            "         FROM MCM.MCM_TM_MITSUMORI TMA" +
            "         INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID" +
            "        WHERE TMB.TM_KEIYAKUJIKAN_ID = ?" +
            "  ) TKV ON MAB.NONYUSAKI_ID = TKV.NONYUSAKI_ID AND MAB.PLANT_ID = TKV.PLANT_ID" +
            " WHERE MAB.PLANT_ID = ?";
        List<Map<String, Object>> rows = jdbc.queryForList(sql, nz(tmKeiyakujikanId), plantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    // =========================================================================
    // 複製（期間情報を複写する）用：取引先見積期間・単価・点検
    // 【変換元】Mcm1002u2Screen.vb - Mcm1002u2Screen_Load() / updateMethod()
    //   MCM_TM_KIKANTableAdapter / MCM_TM_TANKATableAdapter / MCM_TM_TENKENTableAdapter
    //   列は database/10_tbl/tbl_106〜108.sql の実テーブル定義に合わせる。
    // =========================================================================
    public List<Map<String, Object>> findTmKikan(BigDecimal tmKeiyakujikanId) {
        return jdbc.queryForList(
            "SELECT * FROM MCM.MCM_TM_KIKAN WHERE TM_KEIYAKUJIKAN_ID = ? ORDER BY TM_KIKAN_ID",
            tmKeiyakujikanId);
    }

    /** 元VB: MCM_TM_TANKA.Select(TM_KEIYAKUJIKAN_ID = 複製元 AND TM_KIKAN_ID = 複製元期間 AND MEISAI_ID = 機器明細ID) */
    public List<Map<String, Object>> findTmTankaForCopy(BigDecimal tmKikanId, BigDecimal kikimeisaiId) {
        return jdbc.queryForList(
            "SELECT TMF.* FROM MCM.MCM_TM_TANKA TMF" +
            "  INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMF.TM_KIKIMEISAI_ID = TMD.TM_KIKIMEISAI_ID" +
            " WHERE TMF.TM_KIKAN_ID = ? AND TMD.KIKIMEISAI_ID = ?" +
            " ORDER BY TMF.TM_TANKA_ID",
            tmKikanId, kikimeisaiId);
    }

    /** 元VB: MCM_TM_TENKEN.Select(TM_KEIYAKUJIKAN_ID = 複製元 AND TM_KIKAN_ID = 複製元期間 AND KIKIKOSEI_ID AND OYAKIKIBUNRUI_CD) */
    public List<Map<String, Object>> findTmTenkenForCopy(BigDecimal tmKikanId, BigDecimal kikikoseiId, String oyakikibunruiCd) {
        return jdbc.queryForList(
            "SELECT TMH.* FROM MCM.MCM_TM_TENKEN TMH" +
            "  INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMH.TM_KIKIKOSEI_ID = TMC.TM_KIKIKOSEI_ID" +
            " WHERE TMH.TM_KIKAN_ID = ? AND TMC.KIKIKOSEI_ID = ? AND TMH.OYAKIKIBUNRUI_CD = ?" +
            " ORDER BY TMH.TM_TENKEN_ID",
            tmKikanId, kikikoseiId, oyakikibunruiCd);
    }

    /** 元VB: updateMethod() maxKikanId/maxTankaId/maxTenkenId = MAX + 1 採番 */
    public BigDecimal nextId(String table, String idColumn) {
        return jdbc.queryForObject(
            "SELECT COALESCE(MAX(" + idColumn + "), 0) + 1 FROM MCM." + table + " WITH (UPDLOCK, HOLDLOCK)",
            BigDecimal.class);
    }

    /** 列名→値 のマップでINSERTする（テーブル名・列名は本クラス内の固定値のみを渡すこと） */
    public void insert(String table, Map<String, Object> values) {
        String sql = "INSERT INTO MCM." + table + " (" + String.join(",", values.keySet()) + ") VALUES ("
            + String.join(",", java.util.Collections.nCopies(values.size(), "?")) + ")";
        jdbc.update(sql, values.values().toArray());
    }

    // =========================================================================
    // 依頼書発行用：機器構成一覧（Excel帳票明細）
    // 【変換元】Mcm1002u2DataSet.xsd - MCM_TM_KIKIKOSEI_EXCELTableAdapter.Fill
    //   元SQL:
    //     SELECT TMC.TM_KIKIKOSEI_ID, TMC.KIKIKOSEI_NK, TMD.SEIZOMAKER_NK,
    //            TMD.KIKIHINMEI_NK, TMD.KIKIKATASHIKI, TMD.SURYO_NM, TMC.TEHAISEIBAN
    //       FROM MCM_TM_MITSUMORI TMA, MCM_TM_KEIYAKUJIKAN TMB,
    //            MCM_TM_KIKIKOSEI TMC, MCM_TM_KIKIMEISAI TMD, MCM_MA_KIKIMEISAI MAF
    //      WHERE TMA.TM_IRAI_ID = TMB.TM_IRAI_ID AND TMA.TM_IRAI_ID = TMC.TM_IRAI_ID
    //        AND TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID AND TMD.KIKIMEISAI_ID = MAF.KIKIMEISAI_ID
    //        AND (TMB.TM_KEIYAKUJIKAN_ID = :tmKeiyakuJikanId)
    //      ORDER BY MAF.HYOJIJUN
    // =========================================================================
    public List<Map<String, Object>> findKikikoseiExcelByKeiyakujikanId(BigDecimal tmKeiyakujikanId) {
        String sql =
            "SELECT TMC.TM_KIKIKOSEI_ID, TMC.KIKIKOSEI_NK, TMD.SEIZOMAKER_NK," +
            "       TMD.KIKIHINMEI_NK, TMD.KIKIKATASHIKI, TMD.SURYO_NM, TMC.TEHAISEIBAN" +
            "  FROM MCM.MCM_TM_MITSUMORI TMA" +
            "  INNER JOIN MCM.MCM_TM_KEIYAKUJIKAN TMB ON TMA.TM_IRAI_ID = TMB.TM_IRAI_ID" +
            "  INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMA.TM_IRAI_ID = TMC.TM_IRAI_ID" +
            "  INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID" +
            "  INNER JOIN MCM.MCM_MA_KIKIMEISAI MAF ON TMD.KIKIMEISAI_ID = MAF.KIKIMEISAI_ID" +
            " WHERE TMB.TM_KEIYAKUJIKAN_ID = ?" +
            " ORDER BY MAF.HYOJIJUN";
        return jdbc.queryForList(sql, tmKeiyakujikanId);
    }

    // =========================================================================
    // 【VB準拠】排他制御（楽観的同時実行制御）
    //   VB: Mcm1002u2Screen_Load で MCM_TM_MITSUMORI / KEIYAKUJIKAN / KIKIKOSEI / KIKIMEISAI /
    //   KOTAIMEISAI を Fill し、updateMethod の UpdateAll（TableAdapter.Update）は UPDATE / DELETE の
    //   WHERE 句に Original_*（LASTUPDATE_DT を含む）を持つ。更新0件で DBConcurrencyException → FWM_0009。
    // =========================================================================

    /**
     * 【VB準拠】画面2表示時点の LASTUPDATE_DT を取得する（VB: Mcm1002u2Screen_Load の Fill 時の Original 値）。
     *   指定した取引先見積依頼IDの見積・契約時間・機器構成・機器明細・個体明細を対象とする。
     *
     * @param tmIraiIds 取引先見積依頼ID（空の場合は空リスト）
     * @return TBL（テーブル名）・ID（主キー）・LASTUPDATE_DT の行
     */
    public List<Map<String, Object>> findLockVersions(List<BigDecimal> tmIraiIds) {
        if (tmIraiIds == null || tmIraiIds.isEmpty()) {
            return new ArrayList<>();
        }
        String in = String.join(",", java.util.Collections.nCopies(tmIraiIds.size(), "?"));
        String sql =
            "SELECT 'MCM_TM_MITSUMORI' AS TBL, TMA.TM_IRAI_ID AS ID, TMA.LASTUPDATE_DT" +
            "  FROM MCM.MCM_TM_MITSUMORI TMA WHERE TMA.TM_IRAI_ID IN (" + in + ")" +
            " UNION ALL " +
            "SELECT 'MCM_TM_KEIYAKUJIKAN', TMB.TM_KEIYAKUJIKAN_ID, TMB.LASTUPDATE_DT" +
            "  FROM MCM.MCM_TM_KEIYAKUJIKAN TMB WHERE TMB.TM_IRAI_ID IN (" + in + ")" +
            " UNION ALL " +
            "SELECT 'MCM_TM_KIKIKOSEI', TMC.TM_KIKIKOSEI_ID, TMC.LASTUPDATE_DT" +
            "  FROM MCM.MCM_TM_KIKIKOSEI TMC WHERE TMC.TM_IRAI_ID IN (" + in + ")" +
            " UNION ALL " +
            "SELECT 'MCM_TM_KIKIMEISAI', TMD.TM_KIKIMEISAI_ID, TMD.LASTUPDATE_DT" +
            "  FROM MCM.MCM_TM_KIKIMEISAI TMD" +
            "  INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID" +
            " WHERE TMC.TM_IRAI_ID IN (" + in + ")" +
            " UNION ALL " +
            "SELECT 'MCM_TM_KOTAIMEISAI', TME.TM_KOTAIMEISAI_ID, TME.LASTUPDATE_DT" +
            "  FROM MCM.MCM_TM_KOTAIMEISAI TME" +
            "  INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMD.TM_KIKIMEISAI_ID = TME.TM_KIKIMEISAI_ID" +
            "  INNER JOIN MCM.MCM_TM_KIKIKOSEI TMC ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID" +
            " WHERE TMC.TM_IRAI_ID IN (" + in + ")";
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            args.addAll(tmIraiIds);
        }
        return jdbc.queryForList(sql, args.toArray());
    }

    /**
     * 【VB準拠】更新・削除の直前に対象行をロックし、DB の LASTUPDATE_DT を取得する。
     *   WITH (UPDLOCK, HOLDLOCK) によりトランザクション終了まで他の更新を待たせるため、
     *   比較後に JPA が行う UPDATE / DELETE までの間に割り込まれない。
     *
     * @param table    テーブル名（呼出し元の固定値のみを渡すこと）
     * @param pkColumn 主キー列名（呼出し元の固定値のみを渡すこと）
     * @return 0件（他の実施者が削除済み）または1件（LASTUPDATE_DT が NULL の場合は要素が null）
     */
    public List<Timestamp> lockLastupdateDt(String table, String pkColumn, BigDecimal id) {
        return jdbc.queryForList(
            "SELECT LASTUPDATE_DT FROM MCM." + table + " WITH (UPDLOCK, HOLDLOCK) WHERE " + pkColumn + " = ?",
            Timestamp.class, id);
    }

    // =========================================================================
    // ユーティリティ
    // =========================================================================
    private BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private BigDecimal toBD(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        return new BigDecimal(v.toString());
    }

    private String toStr(Object v) {
        if (v == null) return null;
        return v.toString();
    }

    private String toDateStr(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp) {
            return ((Timestamp) v).toLocalDateTime().toLocalDate().toString().replace('-', '/');
        }
        if (v instanceof java.sql.Date) {
            return v.toString().replace('-', '/');
        }
        return v.toString();
    }

    private int toInt(Object v) {
        if (v == null) return 0;
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(v.toString()); } catch (Exception e) { return 0; }
    }
}
