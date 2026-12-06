package com.daifuku.mcm.constants;

/**
 * 【変換元】Mcm3002pConstant.vb
 * MCM3002P 定期点検DB登録データ 定数
 *
 * VB版の列番号は 1 始まり（Excel.Cells）。POI は 0 始まりのため、
 * 本クラスでは VB の値をそのまま保持し、書き込み時に -1 する。
 */
public final class Mcm3002pConstants {

    private Mcm3002pConstants() {}

    /**
     * テンプレート原紙ファイル名（VB: TEMPLATE_FILE_NAME）。
     * 支給された原紙は .xls（HSSF）形式のため既存の原紙ファイルを読み込み、
     * 出力時に .xlsx（SXSSF）形式へ変換して生成する。
     * 配置先: src/main/resources/templates/excel/
     */
    public static final String TEMPLATE_FILE_NAME = "MCM3002P_定期点検DB登録データテンプレート.xls";

    /**
     * 作成ファイル名サフィックス（VB: CREATE_FILE_NAME）。
     * VB版と同様に .xlsx 形式で出力する。
     */
    public static final String CREATE_FILE_NAME = "_定期点検DB登録データ.xlsx";

    // ---- ヘッダー（VB版 Mcm3002pConstant.vb と同じ列番号） ----
    // 原紙1行目の見出しは次の通り（VB列番号 → 原紙の見出し）
    //   1:５件以上フラグ 2:点検日 3:アポイント 4:納入先名 5:工場名 6:システム名
    //   7:担当工営 8:ユーザーシステムコード 9:客先担当者 10:客先担当部署 11:客先電話番号
    //   12〜19:ブランド名/品名/保守会社/保守営業所/保守担当者/保守会社電話番号/保守会社FAX番号/取引先
    //   （12〜19 の8列ブロックが5組並び、52列目は「※以下続く」）
    public static final int COL_5KENFLG = 1;                 // ５件以上フラグ
    public static final int COL_TSUKI = 2;                   // 点検月（原紙見出しは「点検日」/ 書式 yyyy"年"m"月"）
    public static final int COL_APPOINT = 3;                 // アポイント
    public static final int COL_NONYUSAKI_NK = 4;            // 納入先名
    public static final int COL_NONYUSAKIKOJO_NK = 5;        // 納入先工場名（原紙見出しは「工場名」）
    public static final int COL_PLANT_NK = 6;                // プラント名（原紙見出しは「システム名」）
    public static final int COL_MEISHO4_NK = 7;              // 店舗名（原紙見出しは「担当工営」）
    public static final int COL_SUPPORT_ID = 8;              // サポートID（原紙見出しは「ユーザーシステムコード」）
    public static final int COL_NONYUTANTOSYA_NK = 9;        // 納入先担当者
    public static final int COL_NONYUBUSYO_NK = 10;          // 納入先部署
    public static final int COL_NONYUTEL_NO = 11;            // 納入先電話番号
    public static final int COL_BRAND_NK = 12;               // ブランド名
    public static final int COL_KIKIHINMEI_NK = 13;          // 機器品名
    public static final int COL_HOSHUGAISHA_NK = 14;         // 保守会社名
    public static final int COL_HOSHUGAISHAJIGYOSYO_NK = 15; // 保守会社事業所名
    public static final int COL_HOSHUGAISHATANTOSYA_NK = 16; // 保守会社担当
    public static final int COL_HOSHUGAISHATEL_NO = 17;      // 保守会社電話番号
    public static final int COL_HOSHUGAISHAFAX_NO = 18;      // 保守会社FAX番号
    public static final int COL_TORIHIKISAKI_NK = 19;        // 取引先

    /** 機器ブロック1件分の列数（VB: COLINDEX_COUNT） */
    public static final int COLINDEX_COUNT = 8;

    /**
     * 1行に横展開できる機器ブロックの最大数。
     * VB版は colCount が 0→4 まで進んだ時点で行を折り返すため 5 件。
     * 5件目を書いた行には COL_5KENFLG に "●" を立てる。
     * 原紙も 12〜51 列目に 8 列ブロックを 5 組もつ構成になっている。
     */
    public static final int MAX_BLOCK_PER_ROW = 5;

    /** ５件以上フラグに立てる文字（VB: "●"） */
    public static final String FLG_5KEN = "●";
}
