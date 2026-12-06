package com.daifuku.mcm.constants;

/**
 * 【変換元】Mcm3003pConstant.vb
 * MCM3003P 定期点検リスト（作業用リスト）定数
 *
 * VB版の列番号は 1 始まり（Excel.Cells）。POI は 0 始まりのため、
 * 本クラスでは VB の値をそのまま保持し、書き込み時に -1 する。
 */
public final class Mcm3003pConstants {

    private Mcm3003pConstants() {}

    /**
     * テンプレート原紙ファイル名（VB: TEMPLATE_FILE_NAME）。
     * 支給された原紙は .xls（HSSF）形式のため既存の原紙ファイルを読み込み、
     * 出力時に .xlsx（SXSSF）形式へ変換して生成する。
     * 配置先: src/main/resources/templates/excel/
     */
    public static final String TEMPLATE_FILE_NAME = "MCM3003P_定期点検リストテンプレート.xls";

    /**
     * 作成ファイル名サフィックス（VB: CREATE_FILE_NAME）。
     * VB版と同様に .xlsx 形式で出力する。
     */
    public static final String CREATE_FILE_NAME = "_定期点検リスト.xlsx";

    // ---- ヘッダー（VB版 Mcm3003pConstant.vb と同じ列番号） ----
    // 原紙1行目の見出しは 1〜10列目のみ定義されている。
    //   1:店舗 2:納入先名 3:納入先読み 4:CSNO 5:プラント名
    //   6:ブランド名 7:品名 8:取引先 9:回数 10:契約点検月
    // 11〜15列目（契約日・解約日・契約番号・保守会社名・備考）は
    // 2010年の改修でVB側だけが追記されたため原紙に見出しが無い。
    // VB版の出力も見出し無しのまま値だけが入るので、Web版もそれに合わせる。
    public static final int COL_MEISHO4_NK = 1;         // 店舗名
    public static final int COL_NONYUSAKI_NK = 2;       // 納入先名
    public static final int COL_NONYUSAKIKANA_KN = 3;   // 納入先かな名（原紙見出しは「納入先読み」）
    public static final int COL_SUPPORT_ID = 4;         // サポートID（原紙見出しは「CSNO」）
    public static final int COL_PLANT_NK = 5;           // プラント名
    public static final int COL_BRAND_NK = 6;           // ブランド名
    public static final int COL_KIKIHINMEI_NK = 7;      // 機器品名（原紙見出しは「品名」）
    public static final int COL_TORIHIKISAKI_NK = 8;    // 取引先
    public static final int COL_TENKENKAISU = 9;        // 点検回数（原紙見出しは「回数」）
    public static final int COL_TSUKI = 10;             // 点検月（原紙見出しは「契約点検月」/ 書式 mm"月"）
    public static final int COL_KEIYAKU_DT = 11;        // 契約日
    public static final int COL_KAIYAKU_DT = 12;        // 解約日
    public static final int COL_KEIYAKU_NO = 13;        // 契約番号
    public static final int COL_HOSHUGAISHA_NK = 14;    // 保守会社名
    public static final int COL_BIKO = 15;              // 備考

    /**
     * 11〜15列目の見出し。
     *
     * 支給された原紙は 2010年の改修（契約日・解約日・契約番号・保守会社名・備考の追加）
     * より前の版で、1〜10列目しか見出しを持たない。
     * 一方 VB版の実出力には 11〜15列目の見出しが存在する（本番環境の原紙は更新済み）。
     * そのため原紙に見出しが無い場合はコード側で補う。
     * 更新版の原紙を入手できたら、この補完処理は不要になる。
     */
    public static final String[] EXTRA_HEADERS = {
        "契約日", "解約日", "契約番号", "保守会社名", "備考"
    };

    /** EXTRA_HEADERS の開始列（VB列番号） */
    public static final int EXTRA_HEADER_START_COL = COL_KEIYAKU_DT;

    /** EXTRA_HEADERS を補完する際の列幅（文字数） */
    public static final int[] EXTRA_HEADER_WIDTHS = { 11, 11, 14, 22, 40 };
}
