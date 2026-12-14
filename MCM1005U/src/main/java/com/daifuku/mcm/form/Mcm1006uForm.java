package com.daifuku.mcm.form;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 【変換元】Mcm1006uDelivery.vb + 各DataSet
 * MCM1006U 取引先契約機器選定 フォーム（Session格納用）
 *
 * VBのCPDeliveryData（画面間受け渡し）＋ 各DataTableを統合したクラス。
 * HttpSessionに "MCM1006U_FORM" キーで格納する。
 */
public class Mcm1006uForm implements Serializable {

    private static final long serialVersionUID = 1L;
    /** Server-side delivery snapshot. Never bind from request parameters. */
    private boolean restorePendingSelection;
    public boolean isRestorePendingSelection() { return restorePendingSelection; }
    public void setRestorePendingSelection(boolean value) { restorePendingSelection = value; }
    /**
     * MCM1005U「変更」ボタンから別ウィンドウ（ブラウザの新規タブ）で開いたか。
     * VB: Mcm1005uScreen.TabHenkoButtonClick → AddFormDisplay(MCM1006U1)（別フォームで表示）。
     * Server-side delivery snapshot. Never bind from request parameters.
     */
    private boolean childWindow;
    public boolean isChildWindow() { return childWindow; }
    public void setChildWindow(boolean value) { childWindow = value; }
    private String selectionVersion;
    public String getSelectionVersion() { return selectionVersion; }
    public void setSelectionVersion(String value) { selectionVersion = value; }
    private String parentTabId;
    public String getParentTabId() { return parentTabId; }
    public void setParentTabId(String value) { parentTabId = value; }

    // ===== Delivery フィールド =====
    /** 遷移元区分: 1=INSERT, 2=TAB_HENKO */
    private int seniMotoKbn;
    private BigDecimal nonyusakiId;
    private String nonyusakiCd;
    private String nonyusakiNk;
    private BigDecimal plantId;
    private String supportId;
    private String plantNk;
    /** 契約期間・開始日（入力値、"yyyy/MM/dd"形式） */
    private String kaisiDt;
    /** 契約期間・終了日（入力値、"yyyy/MM/dd"形式） */
    private String syuryoDt;
    private BigDecimal torihikisakiId;
    private String torihikisakiCd;
    private String torihikisakiNk;
    private String keiyakuNo;
    private BigDecimal tkKeiyakuId;
    private BigDecimal tkKikanId;
    private int tabFlg;

    /** チェックされた取引先見積契約時間IDリスト（1画面目→2画面目） */
    private List<BigDecimal> tmKeiyakujikanIds = new ArrayList<>();
    /** 取引先見積期間IDリスト（1画面目checkTanka後→2画面目） */
    private List<BigDecimal> tmKikanIds = new ArrayList<>();
    /** 出精値引き合計 */
    private BigDecimal syusseinebikiGokei = BigDecimal.ZERO;

    // ===== 1画面目: 見積グリッド =====
    private List<MitsumoriRowForm> mitsumoriRows = new ArrayList<>();

    // ===== 2画面目: 各グリッド =====
    private List<KoseiRowForm>  koseiRows  = new ArrayList<>();
    private List<MeisaiRowForm> meisaiRows = new ArrayList<>();
    private List<KotaiRowForm>  kotaiRows  = new ArrayList<>();
    private List<TankaRowForm>  tankaRows  = new ArrayList<>();
    /** 契約期間見直しにより対象外となった単価行（DB上の削除対象）。
     *  【変換元】Mcm1006u2Screen.vb tankaDelRowList */
    private List<TankaRowForm>  tankaDelRows = new ArrayList<>();

    /** 続行型の警告（VB: MSG_0038/MSG_0023）。画面からはバインドさせない。 */
    private transient String warningMsg;

    // ===== Getters / Setters =====
    public int getSeniMotoKbn() { return seniMotoKbn; }
    public void setSeniMotoKbn(int v) { this.seniMotoKbn = v; }
    public BigDecimal getNonyusakiId() { return nonyusakiId; }
    public void setNonyusakiId(BigDecimal v) { this.nonyusakiId = v; }
    public String getNonyusakiCd() { return nonyusakiCd; }
    public void setNonyusakiCd(String v) { this.nonyusakiCd = v; }
    public String getNonyusakiNk() { return nonyusakiNk; }
    public void setNonyusakiNk(String v) { this.nonyusakiNk = v; }
    public BigDecimal getPlantId() { return plantId; }
    public void setPlantId(BigDecimal v) { this.plantId = v; }
    public String getSupportId() { return supportId; }
    public void setSupportId(String v) { this.supportId = v; }
    public String getPlantNk() { return plantNk; }
    public void setPlantNk(String v) { this.plantNk = v; }
    public String getKaisiDt() { return kaisiDt; }
    public void setKaisiDt(String v) { this.kaisiDt = v; }
    public String getSyuryoDt() { return syuryoDt; }
    public void setSyuryoDt(String v) { this.syuryoDt = v; }
    public BigDecimal getTorihikisakiId() { return torihikisakiId; }
    public void setTorihikisakiId(BigDecimal v) { this.torihikisakiId = v; }
    public String getTorihikisakiCd() { return torihikisakiCd; }
    public void setTorihikisakiCd(String v) { this.torihikisakiCd = v; }
    public String getTorihikisakiNk() { return torihikisakiNk; }
    public void setTorihikisakiNk(String v) { this.torihikisakiNk = v; }
    public String getKeiyakuNo() { return keiyakuNo; }
    public void setKeiyakuNo(String v) { this.keiyakuNo = v; }
    public BigDecimal getTkKeiyakuId() { return tkKeiyakuId; }
    public void setTkKeiyakuId(BigDecimal v) { this.tkKeiyakuId = v; }
    public BigDecimal getTkKikanId() { return tkKikanId; }
    public void setTkKikanId(BigDecimal v) { this.tkKikanId = v; }
    public int getTabFlg() { return tabFlg; }
    public void setTabFlg(int v) { this.tabFlg = v; }
    public List<BigDecimal> getTmKeiyakujikanIds() { return tmKeiyakujikanIds; }
    public void setTmKeiyakujikanIds(List<BigDecimal> v) { this.tmKeiyakujikanIds = v; }
    public List<BigDecimal> getTmKikanIds() { return tmKikanIds; }
    public void setTmKikanIds(List<BigDecimal> v) { this.tmKikanIds = v; }
    public BigDecimal getSyusseinebikiGokei() { return syusseinebikiGokei == null ? BigDecimal.ZERO : syusseinebikiGokei; }
    public void setSyusseinebikiGokei(BigDecimal v) { this.syusseinebikiGokei = v == null ? BigDecimal.ZERO : v; }
    public List<MitsumoriRowForm> getMitsumoriRows() { return mitsumoriRows; }
    public void setMitsumoriRows(List<MitsumoriRowForm> v) { this.mitsumoriRows = v; }
    public List<KoseiRowForm> getKoseiRows() { return koseiRows; }
    public void setKoseiRows(List<KoseiRowForm> v) { this.koseiRows = v; }
    public List<MeisaiRowForm> getMeisaiRows() { return meisaiRows; }
    public void setMeisaiRows(List<MeisaiRowForm> v) { this.meisaiRows = v; }
    public List<KotaiRowForm> getKotaiRows() { return kotaiRows; }
    public void setKotaiRows(List<KotaiRowForm> v) { this.kotaiRows = v; }
    public List<TankaRowForm> getTankaRows() { return tankaRows; }
    public void setTankaRows(List<TankaRowForm> v) { this.tankaRows = v; }
    public List<TankaRowForm> getTankaDelRows() { return tankaDelRows; }
    public void setTankaDelRows(List<TankaRowForm> v) { this.tankaDelRows = v; }
    public String getWarningMsg() { return warningMsg; }
    public void setWarningMsg(String v) { this.warningMsg = v; }

    // =========================================================================
    // 内部クラス: 1画面目 見積行
    // 【変換元】Mcm1006u1DataSet.MCM_TM_MITSUMORI
    // =========================================================================
    public static class MitsumoriRowForm implements Serializable {
        private static final long serialVersionUID = 1L;
        private BigDecimal tmIraiId;
        private BigDecimal tmKeiyakujikanId;
        private String     tmIraiNo;
        private String     keiyakujikantai;
        private String     kaisiDt;
        private String     syuryoDt;
        /** チェック状態（1=ON, 0=OFF） */
        private int        checkFlg;
        // 【変換元】Mcm1006u1Screen 見積グリッド（保守方法・点検・点検可能曜日・点検夜間対応）
        private String     hosyuhoho;
        private String     tenkenumu;
        private String     tenkenkanoyobi;
        private String     yakantaioumu;
        // 【変換元】Mcm1006u1Screen 見積期間グリッド
        private BigDecimal tmKikanId;
        private String     tmMitsumoriNo;
        private BigDecimal hyojungokeiKin;
        private BigDecimal sikirisyokeiKin;
        private BigDecimal syusseinebikiKin;
        private BigDecimal sikirigokeiKin;

        public String getHosyuhoho() { return hosyuhoho; }
        public void setHosyuhoho(String v) { this.hosyuhoho = v; }
        public String getTenkenumu() { return tenkenumu; }
        public void setTenkenumu(String v) { this.tenkenumu = v; }
        public String getTenkenkanoyobi() { return tenkenkanoyobi; }
        public void setTenkenkanoyobi(String v) { this.tenkenkanoyobi = v; }
        public String getYakantaioumu() { return yakantaioumu; }
        public void setYakantaioumu(String v) { this.yakantaioumu = v; }
        public BigDecimal getTmKikanId() { return tmKikanId; }
        public void setTmKikanId(BigDecimal v) { this.tmKikanId = v; }
        public String getTmMitsumoriNo() { return tmMitsumoriNo; }
        public void setTmMitsumoriNo(String v) { this.tmMitsumoriNo = v; }
        public BigDecimal getHyojungokeiKin() { return hyojungokeiKin; }
        public void setHyojungokeiKin(BigDecimal v) { this.hyojungokeiKin = v; }
        public BigDecimal getSikirisyokeiKin() { return sikirisyokeiKin; }
        public void setSikirisyokeiKin(BigDecimal v) { this.sikirisyokeiKin = v; }
        public BigDecimal getSyusseinebikiKin() { return syusseinebikiKin; }
        public void setSyusseinebikiKin(BigDecimal v) { this.syusseinebikiKin = v; }
        public BigDecimal getSikirigokeiKin() { return sikirigokeiKin; }
        public void setSikirigokeiKin(BigDecimal v) { this.sikirigokeiKin = v; }

        public BigDecimal getTmIraiId() { return tmIraiId; }
        public void setTmIraiId(BigDecimal v) { this.tmIraiId = v; }
        public BigDecimal getTmKeiyakujikanId() { return tmKeiyakujikanId; }
        public void setTmKeiyakujikanId(BigDecimal v) { this.tmKeiyakujikanId = v; }
        public String getTmIraiNo() { return tmIraiNo; }
        public void setTmIraiNo(String v) { this.tmIraiNo = v; }
        public String getKeiyakujikantai() { return keiyakujikantai; }
        public void setKeiyakujikantai(String v) { this.keiyakujikantai = v; }
        public String getKaisiDt() { return kaisiDt; }
        public void setKaisiDt(String v) { this.kaisiDt = v; }
        public String getSyuryoDt() { return syuryoDt; }
        public void setSyuryoDt(String v) { this.syuryoDt = v; }
        public int getCheckFlg() { return checkFlg; }
        public void setCheckFlg(int v) { this.checkFlg = v; }
    }

    // =========================================================================
    // 内部クラス: 2画面目 機器構成行
    // 【変換元】Mcm1006uData_Kosei.vb + Mcm1006u2DataSet.MCM_MA_KIKIKOSEI
    // =========================================================================
    public static class KoseiRowForm implements Serializable {
        private static final long serialVersionUID = 1L;
        private BigDecimal kikikosei_id;
        private String     kikikoseiNk;
        private String     setNm;
        private String     tani;
        private String     tehaiseiban;
        private String     biko;
        private BigDecimal hyojijun;
        /** 依頼番号（カンマ区切りで複数件を保持。VB: TM_IRAI_NO はカンマ結合文字列） */
        private String     tmIraiNo;
        private BigDecimal tmKikikoseiId;
        private BigDecimal tkKikikoseiId;
        /** チェック状態（1=ON, 0=OFF） */
        private int        checkFlg;
        private int        checkFlgOld;
        private int        mitsumoriCheckFlg;

        public BigDecimal getKikikoseiId() { return kikikosei_id; }
        public void setKikikoseiId(BigDecimal v) { this.kikikosei_id = v; }
        public String getKikikoseiNk() { return kikikoseiNk; }
        public void setKikikoseiNk(String v) { this.kikikoseiNk = v; }
        public String getSetNm() { return setNm; }
        public void setSetNm(String v) { this.setNm = v; }
        public String getTani() { return tani; }
        public void setTani(String v) { this.tani = v; }
        public String getTehaiseiban() { return tehaiseiban; }
        public void setTehaiseiban(String v) { this.tehaiseiban = v; }
        public String getBiko() { return biko; }
        public void setBiko(String v) { this.biko = v; }
        public BigDecimal getHyojijun() { return hyojijun; }
        public void setHyojijun(BigDecimal v) { this.hyojijun = v; }
        public String getTmIraiNo() { return tmIraiNo; }
        public void setTmIraiNo(String v) { this.tmIraiNo = v; }
        public BigDecimal getTmKikikoseiId() { return tmKikikoseiId; }
        public void setTmKikikoseiId(BigDecimal v) { this.tmKikikoseiId = v; }
        public BigDecimal getTkKikikoseiId() { return tkKikikoseiId; }
        public void setTkKikikoseiId(BigDecimal v) { this.tkKikikoseiId = v; }
        public int getCheckFlg() { return checkFlg; }
        public void setCheckFlg(int v) { this.checkFlg = v; }
        public int getCheckFlgOld() { return checkFlgOld; }
        public void setCheckFlgOld(int v) { this.checkFlgOld = v; }
        public int getMitsumoriCheckFlg() { return mitsumoriCheckFlg; }
        public void setMitsumoriCheckFlg(int v) { this.mitsumoriCheckFlg = v; }
    }

    // =========================================================================
    // 内部クラス: 2画面目 機器明細行
    // 【変換元】Mcm1006uData_Meisai.vb + Mcm1006u2DataSet.MCM_MA_KIKIMEISAI
    // =========================================================================
    public static class MeisaiRowForm implements Serializable {
        private static final long serialVersionUID = 1L;
        private BigDecimal kikikoseiId;
        private String     kikikoseiNk;
        private BigDecimal kikimeisaiId;
        private String     kikihinmeiNk;
        private String     kikikatashiki;
        private BigDecimal suryoNm;
        private BigDecimal atsukaikikiId;
        private BigDecimal hyojijun;
        private String     biko;
        private BigDecimal seizomakerId;
        private String     seizomakerNk;
        /** 依頼番号（カンマ区切りで複数件を保持） */
        private String     tmIraiNo;
        private BigDecimal tmKikikoseiId;
        private BigDecimal tmKikimeisaiId;
        private BigDecimal tkKikikoseiId;
        private BigDecimal tkKikimeisaiId;
        private int        dummyFlg;
        private int        kotaikanriFlg;
        private BigDecimal oyakikimeisaiId;
        private String     oyakikihinmeiNk;
        private String     oyakikikatashiki;
        private String     oyakikibunruiCd;
        private int        checkFlg;
        private int        checkFlgOld;
        private int        mitsumoriCheckFlg;

        public BigDecimal getKikikoseiId() { return kikikoseiId; }
        public void setKikikoseiId(BigDecimal v) { this.kikikoseiId = v; }
        public String getKikikoseiNk() { return kikikoseiNk; }
        public void setKikikoseiNk(String v) { this.kikikoseiNk = v; }
        public BigDecimal getKikimeisaiId() { return kikimeisaiId; }
        public void setKikimeisaiId(BigDecimal v) { this.kikimeisaiId = v; }
        public String getKikihinmeiNk() { return kikihinmeiNk; }
        public void setKikihinmeiNk(String v) { this.kikihinmeiNk = v; }
        public String getKikikatashiki() { return kikikatashiki; }
        public void setKikikatashiki(String v) { this.kikikatashiki = v; }
        public BigDecimal getSuryoNm() { return suryoNm; }
        public void setSuryoNm(BigDecimal v) { this.suryoNm = v; }
        public BigDecimal getAtsukaikikiId() { return atsukaikikiId; }
        public void setAtsukaikikiId(BigDecimal v) { this.atsukaikikiId = v; }
        public BigDecimal getHyojijun() { return hyojijun; }
        public void setHyojijun(BigDecimal v) { this.hyojijun = v; }
        public String getBiko() { return biko; }
        public void setBiko(String v) { this.biko = v; }
        public BigDecimal getSeizomakerId() { return seizomakerId; }
        public void setSeizomakerId(BigDecimal v) { this.seizomakerId = v; }
        public String getSeizomakerNk() { return seizomakerNk; }
        public void setSeizomakerNk(String v) { this.seizomakerNk = v; }
        public String getTmIraiNo() { return tmIraiNo; }
        public void setTmIraiNo(String v) { this.tmIraiNo = v; }
        public BigDecimal getTmKikikoseiId() { return tmKikikoseiId; }
        public void setTmKikikoseiId(BigDecimal v) { this.tmKikikoseiId = v; }
        public BigDecimal getTmKikimeisaiId() { return tmKikimeisaiId; }
        public void setTmKikimeisaiId(BigDecimal v) { this.tmKikimeisaiId = v; }
        public BigDecimal getTkKikikoseiId() { return tkKikikoseiId; }
        public void setTkKikikoseiId(BigDecimal v) { this.tkKikikoseiId = v; }
        public BigDecimal getTkKikimeisaiId() { return tkKikimeisaiId; }
        public void setTkKikimeisaiId(BigDecimal v) { this.tkKikimeisaiId = v; }
        public int getDummyFlg() { return dummyFlg; }
        public void setDummyFlg(int v) { this.dummyFlg = v; }
        public int getKotaikanriFlg() { return kotaikanriFlg; }
        public void setKotaikanriFlg(int v) { this.kotaikanriFlg = v; }
        public BigDecimal getOyakikimeisaiId() { return oyakikimeisaiId; }
        public void setOyakikimeisaiId(BigDecimal v) { this.oyakikimeisaiId = v; }
        public String getOyakikihinmeiNk() { return oyakikihinmeiNk; }
        public void setOyakikihinmeiNk(String v) { this.oyakikihinmeiNk = v; }
        public String getOyakikikatashiki() { return oyakikikatashiki; }
        public void setOyakikikatashiki(String v) { this.oyakikikatashiki = v; }
        public String getOyakikibunruiCd() { return oyakikibunruiCd; }
        public void setOyakikibunruiCd(String v) { this.oyakikibunruiCd = v; }
        public int getCheckFlg() { return checkFlg; }
        public void setCheckFlg(int v) { this.checkFlg = v; }
        public int getCheckFlgOld() { return checkFlgOld; }
        public void setCheckFlgOld(int v) { this.checkFlgOld = v; }
        public int getMitsumoriCheckFlg() { return mitsumoriCheckFlg; }
        public void setMitsumoriCheckFlg(int v) { this.mitsumoriCheckFlg = v; }
    }

    // =========================================================================
    // 内部クラス: 2画面目 個体明細行
    // 【変換元】Mcm1006uData_Kotai.vb + Mcm1006u2DataSet.MCM_MA_KOTAIMEISAI_V
    // =========================================================================
    public static class KotaiRowForm implements Serializable {
        private static final long serialVersionUID = 1L;
        private BigDecimal kikikoseiId;
        private BigDecimal kikimeisaiId;
        private BigDecimal kotaikanriId;
        private BigDecimal atsukaikikiId;
        private String     kotaiNk;
        private String     serialNo;
        private String     itijinonyugDt;
        private String     setchibasyo;
        private String     kikihinmeiNk;
        private String     kikikatashiki;
        private BigDecimal suryoNm;
        private String     setNm;
        private String     torihikisakiNk;
        private BigDecimal brandId;
        private String     brandNk;
        private BigDecimal brandkoseiId;
        private String     brandsyosaiNk;
        private String     tekkyoDt;
        private String     enchokeiyakukigenDt;
        /** 依頼番号（機器明細と同一。VBでは個体側は明細のTM_IRAI_NOを流用） */
        private String     tmIraiNo;
        private BigDecimal tmKikikoseiId;
        private BigDecimal tmKikimeisaiId;
        private BigDecimal tmKotaimeisaiId;
        private BigDecimal tkKikikoseiId;
        private BigDecimal tkKikimeisaiId;
        private BigDecimal tkKotaimeisaiId;
        private int        checkFlg;
        private int        checkFlgOld;
        private int        mitsumoriCheckFlg;

        public BigDecimal getKikikoseiId() { return kikikoseiId; }
        public void setKikikoseiId(BigDecimal v) { this.kikikoseiId = v; }
        public BigDecimal getKikimeisaiId() { return kikimeisaiId; }
        public void setKikimeisaiId(BigDecimal v) { this.kikimeisaiId = v; }
        public BigDecimal getKotaikanriId() { return kotaikanriId; }
        public void setKotaikanriId(BigDecimal v) { this.kotaikanriId = v; }
        public BigDecimal getAtsukaikikiId() { return atsukaikikiId; }
        public void setAtsukaikikiId(BigDecimal v) { this.atsukaikikiId = v; }
        public String getKotaiNk() { return kotaiNk; }
        public void setKotaiNk(String v) { this.kotaiNk = v; }
        public String getSerialNo() { return serialNo; }
        public void setSerialNo(String v) { this.serialNo = v; }
        public String getItijinonyugDt() { return itijinonyugDt; }
        public void setItijinonyugDt(String v) { this.itijinonyugDt = v; }
        public String getSetchibasyo() { return setchibasyo; }
        public void setSetchibasyo(String v) { this.setchibasyo = v; }
        public String getKikihinmeiNk() { return kikihinmeiNk; }
        public void setKikihinmeiNk(String v) { this.kikihinmeiNk = v; }
        public String getKikikatashiki() { return kikikatashiki; }
        public void setKikikatashiki(String v) { this.kikikatashiki = v; }
        public BigDecimal getSuryoNm() { return suryoNm; }
        public void setSuryoNm(BigDecimal v) { this.suryoNm = v; }
        public String getSetNm() { return setNm; }
        public void setSetNm(String v) { this.setNm = v; }
        public String getTorihikisakiNk() { return torihikisakiNk; }
        public void setTorihikisakiNk(String v) { this.torihikisakiNk = v; }
        public BigDecimal getBrandId() { return brandId; }
        public void setBrandId(BigDecimal v) { this.brandId = v; }
        public String getBrandNk() { return brandNk; }
        public void setBrandNk(String v) { this.brandNk = v; }
        public BigDecimal getBrandkoseiId() { return brandkoseiId; }
        public void setBrandkoseiId(BigDecimal v) { this.brandkoseiId = v; }
        public String getBrandsyosaiNk() { return brandsyosaiNk; }
        public void setBrandsyosaiNk(String v) { this.brandsyosaiNk = v; }
        public String getTekkyoDt() { return tekkyoDt; }
        public void setTekkyoDt(String v) { this.tekkyoDt = v; }
        public String getEnchokeiyakukigenDt() { return enchokeiyakukigenDt; }
        public void setEnchokeiyakukigenDt(String v) { this.enchokeiyakukigenDt = v; }
        public String getTmIraiNo() { return tmIraiNo; }
        public void setTmIraiNo(String v) { this.tmIraiNo = v; }
        public BigDecimal getTmKikikoseiId() { return tmKikikoseiId; }
        public void setTmKikikoseiId(BigDecimal v) { this.tmKikikoseiId = v; }
        public BigDecimal getTmKikimeisaiId() { return tmKikimeisaiId; }
        public void setTmKikimeisaiId(BigDecimal v) { this.tmKikimeisaiId = v; }
        public BigDecimal getTmKotaimeisaiId() { return tmKotaimeisaiId; }
        public void setTmKotaimeisaiId(BigDecimal v) { this.tmKotaimeisaiId = v; }
        public BigDecimal getTkKikikoseiId() { return tkKikikoseiId; }
        public void setTkKikikoseiId(BigDecimal v) { this.tkKikikoseiId = v; }
        public BigDecimal getTkKikimeisaiId() { return tkKikimeisaiId; }
        public void setTkKikimeisaiId(BigDecimal v) { this.tkKikimeisaiId = v; }
        public BigDecimal getTkKotaimeisaiId() { return tkKotaimeisaiId; }
        public void setTkKotaimeisaiId(BigDecimal v) { this.tkKotaimeisaiId = v; }
        public int getCheckFlg() { return checkFlg; }
        public void setCheckFlg(int v) { this.checkFlg = v; }
        public int getCheckFlgOld() { return checkFlgOld; }
        public void setCheckFlgOld(int v) { this.checkFlgOld = v; }
        public int getMitsumoriCheckFlg() { return mitsumoriCheckFlg; }
        public void setMitsumoriCheckFlg(int v) { this.mitsumoriCheckFlg = v; }
    }

    // =========================================================================
    // 内部クラス: 2画面目 単価行
    // 【変換元】Mcm1006uData_Tanka.vb + Mcm1006u2DataSet.MCM_TM_TANKA
    // =========================================================================
    public static class TankaRowForm implements Serializable {
        private static final long serialVersionUID = 1L;
        private BigDecimal kikikoseiId;
        private BigDecimal kikimeisaiId;
        private BigDecimal tmKeiyakujikanId;
        private BigDecimal tmKikanId;
        private String     kaisiDt;
        private String     syuryoDt;
        private Integer    packFlg;
        private String     keiyakunaiyo;
        private String     keiyakuNo;
        private BigDecimal torihosyujikanId;
        private BigDecimal tenkenumu;
        private String     hosyuhoho;
        private String     servicekeitai;
        private BigDecimal hyojunKin;
        private BigDecimal sikiriKin;
        private BigDecimal suryoNm;
        private BigDecimal syusseinebikiKin;
        private BigDecimal tmKikikoseiId;
        private BigDecimal tmKikimeisaiId;
        private BigDecimal tmTankaId;
        private BigDecimal tkKikikoseiId;
        private BigDecimal tkKikimeisaiId;
        private BigDecimal tkKotaimeisaiId;
        private BigDecimal tkTankaId;
        private int        checkFlg;
        private int        checkFlgOld;
        private int        mitsumoriCheckFlg;

        public BigDecimal getKikikoseiId() { return kikikoseiId; }
        public void setKikikoseiId(BigDecimal v) { this.kikikoseiId = v; }
        public BigDecimal getKikimeisaiId() { return kikimeisaiId; }
        public void setKikimeisaiId(BigDecimal v) { this.kikimeisaiId = v; }
        public BigDecimal getTmKeiyakujikanId() { return tmKeiyakujikanId; }
        public void setTmKeiyakujikanId(BigDecimal v) { this.tmKeiyakujikanId = v; }
        public BigDecimal getTmKikanId() { return tmKikanId; }
        public void setTmKikanId(BigDecimal v) { this.tmKikanId = v; }
        public String getKaisiDt() { return kaisiDt; }
        public void setKaisiDt(String v) { this.kaisiDt = v; }
        public String getSyuryoDt() { return syuryoDt; }
        public void setSyuryoDt(String v) { this.syuryoDt = v; }
        public Integer getPackFlg() { return packFlg; }
        public void setPackFlg(Integer v) { this.packFlg = v; }
        public String getKeiyakunaiyo() { return keiyakunaiyo; }
        public void setKeiyakunaiyo(String v) { this.keiyakunaiyo = v; }
        public String getKeiyakuNo() { return keiyakuNo; }
        public void setKeiyakuNo(String v) { this.keiyakuNo = v; }
        public BigDecimal getTorihosyujikanId() { return torihosyujikanId; }
        public void setTorihosyujikanId(BigDecimal v) { this.torihosyujikanId = v; }
        public BigDecimal getTenkenumu() { return tenkenumu; }
        public void setTenkenumu(BigDecimal v) { this.tenkenumu = v; }
        public String getHosyuhoho() { return hosyuhoho; }
        public void setHosyuhoho(String v) { this.hosyuhoho = v; }
        public String getServicekeitai() { return servicekeitai; }
        public void setServicekeitai(String v) { this.servicekeitai = v; }
        public BigDecimal getHyojunKin() { return hyojunKin; }
        public void setHyojunKin(BigDecimal v) { this.hyojunKin = v; }
        public BigDecimal getSikiriKin() { return sikiriKin; }
        public void setSikiriKin(BigDecimal v) { this.sikiriKin = v; }
        public BigDecimal getSuryoNm() { return suryoNm; }
        public void setSuryoNm(BigDecimal v) { this.suryoNm = v; }
        public BigDecimal getSyusseinebikiKin() { return syusseinebikiKin; }
        public void setSyusseinebikiKin(BigDecimal v) { this.syusseinebikiKin = v; }
        public BigDecimal getTmKikikoseiId() { return tmKikikoseiId; }
        public void setTmKikikoseiId(BigDecimal v) { this.tmKikikoseiId = v; }
        public BigDecimal getTmKikimeisaiId() { return tmKikimeisaiId; }
        public void setTmKikimeisaiId(BigDecimal v) { this.tmKikimeisaiId = v; }
        public BigDecimal getTmTankaId() { return tmTankaId; }
        public void setTmTankaId(BigDecimal v) { this.tmTankaId = v; }
        public BigDecimal getTkKikikoseiId() { return tkKikikoseiId; }
        public void setTkKikikoseiId(BigDecimal v) { this.tkKikikoseiId = v; }
        public BigDecimal getTkKikimeisaiId() { return tkKikimeisaiId; }
        public void setTkKikimeisaiId(BigDecimal v) { this.tkKikimeisaiId = v; }
        public BigDecimal getTkKotaimeisaiId() { return tkKotaimeisaiId; }
        public void setTkKotaimeisaiId(BigDecimal v) { this.tkKotaimeisaiId = v; }
        public BigDecimal getTkTankaId() { return tkTankaId; }
        public void setTkTankaId(BigDecimal v) { this.tkTankaId = v; }
        public int getCheckFlg() { return checkFlg; }
        public void setCheckFlg(int v) { this.checkFlg = v; }
        public int getCheckFlgOld() { return checkFlgOld; }
        public void setCheckFlgOld(int v) { this.checkFlgOld = v; }
        public int getMitsumoriCheckFlg() { return mitsumoriCheckFlg; }
        public void setMitsumoriCheckFlg(int v) { this.mitsumoriCheckFlg = v; }
    }
}
