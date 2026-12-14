package com.daifuku.mcm.form;

/**
 * 【変換元】Mcm1002u1Screen.Designer.vb
 *   MCM1002U Screen1 - 需要家見積作成（機器構成選定）Form
 *   元コード: DataGridView dgvKikikosei / dgvKikimeisai / dgvKotaimeisai
 */

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class Mcm1002u1Form {

    // ========================================
    // ヘッダ情報（納入先・プラント）
    // 【変換元】Mcm1002u1Screen.lblNonyusaki 等
    // ========================================
    private String nonyusakiCd;
    private String nonyusakiNk;
    /**
     * 納入先ID。
     * 【変換元】Mcm1002u1Screen.vb - MCM_TM_MITSUMORIDataTable(検索用マスタ結合結果).NONYUSAKI_ID
     *   plantIdからMCM_MA_PLANT/MCM_MA_NONYUSAKIを結合して取得する（ユーザー入力ではない）。
     */
    private BigDecimal nonyusakiId;
    private String nonyusakijusyo1Nk;
    private String nonyusakijusyo2Nk;
    private String supportId;
    private String plantNk;
    private BigDecimal plantId;
    private String nonyubusyoNk;
    private String nonyutantosyaNk;
    private String nonyutelNo;
    private String nonyufaxNo;

    /**
     * 【不一致修正】見積登録用のマスタ値（納入先コード・納入先名・サポートID・プラント名）
     * 【変換元】Mcm1002u1Screen.vb
     *   画面表示: NONYUSAKI_CDTextBox/NONYUSAKI_NKTextBox/SUPPORT_IDTextBox/PLANT_NKTextBox
     *             ← 連携値（delivery）をそのまま表示（nonyusakiCd/nonyusakiNk/supportId/plantNk）
     *   登録値:   torihikisaki(TMA_NONYUSAKI_CD/TMA_NONYUSAKI_NK/TMA_SUPPORT_ID/TMA_PLANT_NK)
     *             ← MCM_TM_MITSUMORITableAdapter（MCM_MA_NONYUSAKI/MCM_MA_PLANT）の検索結果
     *   VB版は表示値と登録値の出典が異なるため、Web版も別項目で保持する。
     */
    private String mitsumoriNonyusakiCd;
    private String mitsumoriNonyusakiNk;
    private String mitsumoriSupportId;
    private String mitsumoriPlantNk;

    private Long tmKeiyakujikanId;

    /**
     * 既存の取引先見積（修正・複製元）の取引先ID・取引先見積依頼ID・依頼NO
     * 【変換元】Mcm1002u1Screen.vb - Me.Mcm1002u1DataSet.MCM_TM_MITSUMORI.Rows(0)
     *   .TORIHIKISAKI_ID / .TM_IRAI_ID / .TM_IRAI_NO
     *   NextButton_Click() で、修正・複製時に既存の取引先見積依頼IDを引き継ぐ判定に使用する。
     */
    private BigDecimal existingTorihikisakiId;
    private BigDecimal existingTmIraiId;
    private String existingTmIraiNo;

    // 見積フラグ（1:新規, 2:複製, 3:修正）
    private int mitsumoriFlg;
    private String jotai;

    /**
     * 契約有無チェック列の編集可否
     * 【変換元】Mcm1002u1Screen_Load 修正時の ReadOnly 制御
     *   jotai が「作成中」「依頼」以外の場合に true（編集不可）
     */
    private boolean readOnly;

    /** 画面上部「戻る」ボタンの遷移先（呼出し元画面のURL） */
    private String returnUrl;

    // ========================================
    // 機器構成パターン選択グリッド
    // 【変換元】dgvKikikosei
    // ========================================
    private List<KikikoseiRow> kikikoseiRows = new ArrayList<>();

    // ========================================
    // 機器構成明細グリッド
    // 【変換元】dgvKikimeisai
    // ========================================
    private List<KikimeisaiRow> kikimeisaiRows = new ArrayList<>();

    // ========================================
    // 個体明細グリッド
    // 【変換元】dgvKotaimeisai
    // ========================================
    private List<KotaimeisaiRow> kotaimeisaiRows = new ArrayList<>();

    @Data
    public static class KikikoseiRow {
        private BigDecimal kikikoseiId;
        private String kikikoseiNk;
        private BigDecimal setNm;
        private String tani;
        private String tehaiseiban;
        private String biko;
        private boolean checked;           // CHECK_FLG_KIKIKOSEI_CheckBox
        private BigDecimal tmKikikoseiId;
        private BigDecimal hyojijun;
    }

    @Data
    public static class KikimeisaiRow {
        private BigDecimal kikimeisaiId;
        private BigDecimal kikikoseiId;
        private String kikihinmeiNk;
        private String kikikatashiki;
        private BigDecimal suryoNm;
        private String biko;
        private boolean checked;           // CHECK_FLG_KIKIMEISAI_CheckBox
        private BigDecimal seizomakerId;
        private String seizomakerNk;
        private BigDecimal atsukaikikiId;
        private BigDecimal hyojijun;
        private String oyakikibunruiCd;
        /** 既存の取引先見積機器明細ID（元VB: TM_KIKIMEISAI_ID。未登録は0） */
        private BigDecimal tmKikimeisaiId;
        /** 【不具合修正 通番109】コントローラフラグ（1=コントローラ。新規初期表示でOFFにする） */
        private boolean controllerFlg;
    }

    @Data
    public static class KotaimeisaiRow {
        private BigDecimal kotaikanriId;
        private String kotaiNk;
        private String serialNo;
        private String setchibasyo;
        private String itijinonyuDt;
        private String keiyakukigenDt;
        private String enchokeiyakukigenDt;
        private String tekkyoDt;
        private BigDecimal kikimeisaiId;
        private BigDecimal kikikoseiId;
        private String kikihinmeiNk;
        private String kikikatashiki;
        private boolean checked;           // CHECK_FLG_KOTAIMEISAI_CheckBox
        private BigDecimal brandId;
        private String brandNk;
        private BigDecimal brandkoseiId;
        private String brandsyosaiNk;

        // ========================================
        // 取引先情報（「次へ」押下時の依頼グルーピングに使用）
        // 【変換元】UVB.MAK_TORIHIKISAKI_ID 等
        // ========================================
        private BigDecimal torihikisakiId;
        private String torihikisakiCd;
        private String torihikisakiNk;
        private String toritelNo;
        private String torifaxNo;
        private String torijigyosyoNk;
        private String torisyutantosyaNk;
        private String toriassistantNk;
        private BigDecimal atsukaikikiId;
        /** 既存の取引先見積個体明細ID（元VB: TM_KOTAIMEISAI_ID。未登録は0） */
        private BigDecimal tmKotaimeisaiId;
        /** 【不具合修正 通番109】コントローラフラグ（1=コントローラ。新規初期表示でOFFにする） */
        private boolean controllerFlg;
    }
}
