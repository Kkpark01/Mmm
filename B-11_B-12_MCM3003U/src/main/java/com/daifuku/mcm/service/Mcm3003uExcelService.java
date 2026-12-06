package com.daifuku.mcm.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.poi.hssf.usermodel.HSSFCellStyle;
import org.apache.poi.hssf.usermodel.HSSFFont;
import org.apache.poi.hssf.usermodel.HSSFPalette;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hssf.util.HSSFColor;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.FontUnderline;
import org.apache.poi.ss.usermodel.Footer;
import org.apache.poi.ss.usermodel.Header;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import com.daifuku.mcm.constants.Mcm3002pConstants;
import com.daifuku.mcm.constants.Mcm3003pConstants;
import com.daifuku.mcm.form.Mcm3003uForm.RowForm;

/**
 * 【変換元】Mcm3002pExcel.vb（定期点検DB登録データ）/ Mcm3003pExcel.vb（定期点検リスト）
 *          CPExcelManager.vb setBorders / Mcm3002pData.vb / Mcm3003pData.vb
 * MCM3003U 保守点検出力指示 Excel出力サービス
 *
 * MCM_作業用/50_帳票テンプレート の原紙（.xls / HSSF）の書式・見出し・列幅・印刷設定を
 * XSSFWorkbook へ忠実に転写し、SXSSFWorkbook（ストリーミング出力・上限 1,048,576行）で
 * .xlsx 形式で出力する。
 *
 * 原紙の構造（実ファイルをPOIで確認した結果）:
 *   MCM3002P: シート1枚「定期点検DB登録データ」/ 52列 / 縦・A4・縮小82%・横1ページ
 *             1列目「５件以上フラグ」、2列目「点検日」（書式 yyyy"年"m"月";@）、
 *             12〜51列目に8列ブロック×5組、52列目「※以下続く」
 *   MCM3003P: シート1枚「定期点検リスト」/ 10列 / 横・A4・横1ページ
 *             10列目「契約点検月」（書式 mm"月"）、9列目「回数」は右寄せ
 *             11〜15列目はVB側の後付け項目で原紙に見出し・書式が無い
 *
 * 原紙は 58行目（index 57）までしか書式が用意されていないため、
 * 明細先頭行（index 1）のセル書式と行高を退避し、以降の行へ複写する。
 */
@Service
public class Mcm3003uExcelService extends com.daifuku.mcm.common.BaseExcelService {

    /** テンプレート原紙の配置ディレクトリ（クラスパス） */
    private static final String TEMPLATE_DIR = "templates/excel/";

    /** VB版は rowIndex=1 から開始し最初の書き込み前に +1 するため、明細はExcelの2行目（POIでは index 1）から。 */
    private static final int DATA_START_ROW = 1;

    /** 出力が .xlsx（OOXML）形式のため行数上限は EXCEL2007 準拠（1,048,576行）。 */
    private static final int MAX_ROW = SpreadsheetVersion.EXCEL2007.getMaxRows();

    /** SXSSFWorkbook のメモリ保持ウィンドウ行数 */
    private static final int SXSSF_WINDOW_SIZE = 200;

    // ===================================================================
    // ＤＢ登録用データ（MCM3002P）
    // 【変換元】Mcm3002pExcel.vb WriteDataInExcel
    // ===================================================================

    /**
     * 定期点検DB登録データを生成する（.xlsx）。
     *
     * VB版のロジック:
     *   プラントID・点検月・点検可能曜日が変化した時、または 1行に 5 件展開した時に行を折り返す。
     *   折り返した行に固定項目（点検月〜納入先電話番号）を書き、
     *   機器ブロック（ブランド名〜取引先／8列）を横方向に最大5件並べる。
     *   5件目を書いた行は 1列目に "●"（＝5件以上あることを示す）を立てる。
     */
    public byte[] generateDbTorokuyo(List<RowForm> tenkenList) throws IOException {
        requireRows(tenkenList);
        // .xlsx の上限超過を、全セルを作成する前に検知する。
        checkDbRowLimit(tenkenList);

        int lastCol = Mcm3002pConstants.COL_TORIHIKISAKI_NK
                + (Mcm3002pConstants.MAX_BLOCK_PER_ROW - 1) * Mcm3002pConstants.COLINDEX_COUNT;

        PreparedTemplate prepared = prepareTemplate(Mcm3002pConstants.TEMPLATE_FILE_NAME, lastCol);
        XSSFWorkbook xssf = prepared.workbook();
        RowTemplate template = prepared.rowTemplate();

        SXSSFWorkbook book = new SXSSFWorkbook(xssf, SXSSF_WINDOW_SIZE);
        book.setCompressTempFiles(true);
        try (var out = new ByteArrayOutputStream()) {
            Sheet sheet = book.getSheetAt(0);

            // VB: rowIndex は 1 始まり。Java では 0 始まりへ読み替える。
            int rowIndex = DATA_START_ROW - 1;
            int colCount = 0;
            boolean firstRow = true;

            LocalDate tsukiBack = null;
            BigDecimal plantIdBack = null;
            String tenkenKanoYobiBack = null;

            for (RowForm data : tenkenList) {
                LocalDate tsuki = data.getTsuki();
                BigDecimal plantId = data.getPlantId();
                String tenkenKanoYobi = data.getTenkenkanoyobi();

                boolean breakRow = firstRow
                        || colCount == Mcm3002pConstants.MAX_BLOCK_PER_ROW - 1
                        || !Objects.equals(tsuki, tsukiBack)
                        || !equalsDecimal(plantId, plantIdBack)
                        || !Objects.equals(tenkenKanoYobi, tenkenKanoYobiBack);

                if (breakRow) {
                    rowIndex++;
                    checkRowLimit(rowIndex);
                    colCount = 0;
                    firstRow = false;
                    plantIdBack = plantId;
                    tsukiBack = tsuki;
                    tenkenKanoYobiBack = tenkenKanoYobi;

                    template.apply(sheet, rowIndex);

                    // 点検月は原紙の書式（yyyy"年"m"月"）を活かすため日付値として書き込む
                    putDate(sheet, rowIndex, Mcm3002pConstants.COL_TSUKI, tsuki);
                    // アポイントはVB版のSELECTに含まれないため常に空欄（Mcm3002pData.APPOINT が未設定）
                    put(sheet, rowIndex, Mcm3002pConstants.COL_APPOINT, "");
                    put(sheet, rowIndex, Mcm3002pConstants.COL_NONYUSAKI_NK, data.getNonyusakiNk());
                    put(sheet, rowIndex, Mcm3002pConstants.COL_NONYUSAKIKOJO_NK, data.getNonyusakikojoNk());
                    put(sheet, rowIndex, Mcm3002pConstants.COL_PLANT_NK, data.getPlantNk());
                    put(sheet, rowIndex, Mcm3002pConstants.COL_MEISHO4_NK, data.getMeisho4Nk());
                    put(sheet, rowIndex, Mcm3002pConstants.COL_SUPPORT_ID, formatSupportId(data.getSupportId()));
                    put(sheet, rowIndex, Mcm3002pConstants.COL_NONYUTANTOSYA_NK, data.getNonyutantosyaNk());
                    put(sheet, rowIndex, Mcm3002pConstants.COL_NONYUBUSYO_NK, data.getNonyubusyoNk());
                    put(sheet, rowIndex, Mcm3002pConstants.COL_NONYUTEL_NO, data.getNonyutelNo());
                } else {
                    colCount++;
                }

                int colPlus = colCount * Mcm3002pConstants.COLINDEX_COUNT;
                put(sheet, rowIndex, Mcm3002pConstants.COL_BRAND_NK + colPlus, data.getBrandNk());
                put(sheet, rowIndex, Mcm3002pConstants.COL_KIKIHINMEI_NK + colPlus, data.getKikihinmeiNk());
                put(sheet, rowIndex, Mcm3002pConstants.COL_HOSHUGAISHA_NK + colPlus, data.getHoshugaishaNk());
                put(sheet, rowIndex, Mcm3002pConstants.COL_HOSHUGAISHAJIGYOSYO_NK + colPlus, data.getHoshugaishajigyosyoNk());
                put(sheet, rowIndex, Mcm3002pConstants.COL_HOSHUGAISHATANTOSYA_NK + colPlus, data.getHoshugaishatantosyaNk());
                put(sheet, rowIndex, Mcm3002pConstants.COL_HOSHUGAISHATEL_NO + colPlus, data.getHoshugaishatelNo());
                put(sheet, rowIndex, Mcm3002pConstants.COL_HOSHUGAISHAFAX_NO + colPlus, data.getHoshugaishafaxNo());
                put(sheet, rowIndex, Mcm3002pConstants.COL_TORIHIKISAKI_NK + colPlus, data.getTorihikisakiNk());

                if (colCount == Mcm3002pConstants.MAX_BLOCK_PER_ROW - 1) {
                    put(sheet, rowIndex, Mcm3002pConstants.COL_5KENFLG, Mcm3002pConstants.FLG_5KEN);
                }
            }

            book.write(out);
            return out.toByteArray();
        } finally {
            book.dispose();
            book.close();
        }
    }

    // ===================================================================
    // 作業用リスト（MCM3003P）
    // 【変換元】Mcm3003pExcel.vb WriteDataInExcel
    // ===================================================================

    /**
     * 定期点検リスト（作業用リスト）を生成する（.xlsx）。
     *
     * VB版のロジック:
     *   1件を1行に出力する。契約日・解約日は値が入っている場合のみ書き込む
     *   （VB: If tenkenData.KEIYAKU_DT > "#12:00:00 AM#"）。
     *   2行目〜最終行、店舗名列〜備考列に罫線を引く（CPExcelManager.setBorders 相当）。
     *   SXSSF ストリーミングに対応するため、罫線付きスタイルは事前キャッシュし 1 パスで書き込む。
     */
    public byte[] generateSagyoyoList(List<RowForm> tenkenList) throws IOException {
        requireRows(tenkenList);
        checkRowLimit(DATA_START_ROW + tenkenList.size() - 1);

        PreparedTemplate prepared = prepareTemplate(Mcm3003pConstants.TEMPLATE_FILE_NAME, Mcm3003pConstants.COL_BIKO);
        XSSFWorkbook xssf = prepared.workbook();
        RowTemplate template = prepared.rowTemplate();

        // 11〜15列目の不足見出し・列幅は XSSFWorkbook 上（0行目）へ先に補完してから SXSSF でラップする
        writeExtraHeaders(xssf.getSheetAt(0));

        // 契約日・解約日は原紙に書式が無いため、日付書式を明示的に付与する。
        // （VB版はExcel Interopが日付値に既定の日付書式を自動適用するが、POIは適用しない）
        CellStyle dateBaseStyle = createDateStyle(xssf, template.style(Mcm3003pConstants.COL_KEIYAKU_DT));
        CellStyle defaultStyle = xssf.getCellStyleAt(0);
        Map<String, CellStyle> borderStyleCache = new HashMap<>();

        // 各行位置（先頭・中間・最終・単一行）× 各列の罫線付きスタイルを事前準備
        CellStyle[] baseStyles = new CellStyle[Mcm3003pConstants.COL_BIKO];
        for (int vbCol = Mcm3003pConstants.COL_MEISHO4_NK; vbCol <= Mcm3003pConstants.COL_BIKO; vbCol++) {
            CellStyle s = template.style(vbCol);
            baseStyles[vbCol - 1] = s != null ? s : defaultStyle;
        }

        SXSSFWorkbook book = new SXSSFWorkbook(xssf, SXSSF_WINDOW_SIZE);
        book.setCompressTempFiles(true);
        try (var out = new ByteArrayOutputStream()) {
            Sheet sheet = book.getSheetAt(0);

            int totalSize = tenkenList.size();
            int rowIndex = DATA_START_ROW - 1;
            for (int i = 0; i < totalSize; i++) {
                RowForm data = tenkenList.get(i);
                rowIndex++;
                boolean top = (i == 0);
                boolean bottom = (i == totalSize - 1);

                Row row = sheet.createRow(rowIndex);
                row.setHeight(template.height());

                for (int vbCol = Mcm3003pConstants.COL_MEISHO4_NK; vbCol <= Mcm3003pConstants.COL_BIKO; vbCol++) {
                    Cell target = row.createCell(vbCol - 1);
                    target.setCellStyle(borderedStyle(xssf, borderStyleCache, baseStyles[vbCol - 1], top, bottom));
                }

                put(row, Mcm3003pConstants.COL_MEISHO4_NK, data.getMeisho4Nk());
                put(row, Mcm3003pConstants.COL_NONYUSAKI_NK, data.getNonyusakiNk());
                put(row, Mcm3003pConstants.COL_NONYUSAKIKANA_KN, data.getNonyusakikanaKn());
                put(row, Mcm3003pConstants.COL_SUPPORT_ID, formatSupportId(data.getSupportId()));
                put(row, Mcm3003pConstants.COL_PLANT_NK, data.getPlantNk());
                put(row, Mcm3003pConstants.COL_BRAND_NK, data.getBrandNk());
                put(row, Mcm3003pConstants.COL_KIKIHINMEI_NK, data.getKikihinmeiNk());
                put(row, Mcm3003pConstants.COL_TORIHIKISAKI_NK, data.getTorihikisakiNk());
                // 点検回数は数値。文字列で書くとExcel上で「文字列として保存された数値」警告になる
                putNumber(row, Mcm3003pConstants.COL_TENKENKAISU, data.getTenkenkaisu());
                // 点検月は原紙の書式（mm"月"）を活かすため日付値として書き込む
                putDate(row, Mcm3003pConstants.COL_TSUKI, data.getTsuki());
                // VB: 契約日・解約日は値が存在する場合のみ書き込む
                if (data.getKeiyakuDt() != null) {
                    putDate(row, Mcm3003pConstants.COL_KEIYAKU_DT, data.getKeiyakuDt());
                    row.getCell(Mcm3003pConstants.COL_KEIYAKU_DT - 1)
                            .setCellStyle(borderedStyle(xssf, borderStyleCache, dateBaseStyle, top, bottom));
                }
                if (data.getKaiyakuDt() != null) {
                    putDate(row, Mcm3003pConstants.COL_KAIYAKU_DT, data.getKaiyakuDt());
                    row.getCell(Mcm3003pConstants.COL_KAIYAKU_DT - 1)
                            .setCellStyle(borderedStyle(xssf, borderStyleCache, dateBaseStyle, top, bottom));
                }
                put(row, Mcm3003pConstants.COL_KEIYAKU_NO, data.getKeiyakuNo());
                put(row, Mcm3003pConstants.COL_HOSHUGAISHA_NK, data.getHoshugaishaNk());
                put(row, Mcm3003pConstants.COL_BIKO, data.getBiko());
            }

            book.write(out);
            return out.toByteArray();
        } finally {
            book.dispose();
            book.close();
        }
    }

    // ===================================================================
    // 共通処理・原紙（.xls → .xlsx）変換
    // ===================================================================

    private record PreparedTemplate(XSSFWorkbook workbook, RowTemplate rowTemplate) {}

    /**
     * テンプレート原紙を読み込み、出力用の XSSFWorkbook（0行目のヘッダー＋印刷設定のみ保持）と
     * 明細行テンプレート（RowTemplate）を返す。
     * SXSSFWorkbook のストリーミング出力と競合しないよう、1行目（DATA_START_ROW）以降は作成・残存させない。
     */
    private PreparedTemplate prepareTemplate(String fileName, int lastVbColumn) throws IOException {
        try (Workbook rawBook = openTemplate(fileName)) {
            if (rawBook instanceof XSSFWorkbook xssfRaw) {
                Sheet sheet = xssfRaw.getSheetAt(0);
                RowTemplate rowTemplate = RowTemplate.capture(sheet, DATA_START_ROW, lastVbColumn);
                for (int r = sheet.getLastRowNum(); r >= DATA_START_ROW; r--) {
                    Row existing = sheet.getRow(r);
                    if (existing != null) {
                        sheet.removeRow(existing);
                    }
                }
                return new PreparedTemplate(xssfRaw, rowTemplate);
            }
            if (rawBook instanceof HSSFWorkbook hssf) {
                return convertHssfTemplate(hssf, lastVbColumn);
            }
            throw new IOException("サポートされていない帳票テンプレート形式です: " + fileName);
        }
    }

    private PreparedTemplate convertHssfTemplate(HSSFWorkbook hssf, int lastVbColumn) {
        XSSFWorkbook xssf = new XSSFWorkbook();
        Sheet srcSheet = hssf.getSheetAt(0);
        XSSFSheet dstSheet = xssf.createSheet(srcSheet.getSheetName());
        StyleConverter styles = new StyleConverter(hssf, xssf);

        // 列幅・既定設定の複写
        dstSheet.setDefaultColumnWidth(srcSheet.getDefaultColumnWidth());
        dstSheet.setDefaultRowHeight(srcSheet.getDefaultRowHeight());
        dstSheet.setDisplayGridlines(srcSheet.isDisplayGridlines());
        dstSheet.setPrintGridlines(srcSheet.isPrintGridlines());
        dstSheet.setAutobreaks(srcSheet.getAutobreaks());
        dstSheet.setFitToPage(srcSheet.getFitToPage());

        Row srcHeader = srcSheet.getRow(0);
        int headerLastCol = srcHeader != null ? Math.max(0, srcHeader.getLastCellNum()) : 0;
        int maxCols = Math.max(lastVbColumn, headerLastCol);
        for (int c = 0; c < maxCols; c++) {
            dstSheet.setColumnWidth(c, srcSheet.getColumnWidth(c));
            if (srcSheet.isColumnHidden(c)) {
                dstSheet.setColumnHidden(c, true);
            }
        }

        // 印刷設定・余白・タイトル行・ヘッダー/フッターの複写
        copyPrintSetup(srcSheet, dstSheet);

        // 0行目（見出し行）のセル値・書式・結合セルを複写
        if (srcHeader != null) {
            Row dstHeader = dstSheet.createRow(0);
            dstHeader.setHeight(srcHeader.getHeight());
            int lastCell = srcHeader.getLastCellNum();
            for (int c = 0; c < lastCell; c++) {
                Cell srcCell = srcHeader.getCell(c);
                if (srcCell == null) continue;
                Cell dstCell = dstHeader.createCell(c);
                copyHeaderCellValue(srcCell, dstCell);
                if (srcCell.getCellStyle() instanceof HSSFCellStyle hStyle) {
                    dstCell.setCellStyle(styles.convert(hStyle));
                }
            }
        }
        for (CellRangeAddress region : srcSheet.getMergedRegions()) {
            if (region.getLastRow() < DATA_START_ROW) {
                dstSheet.addMergedRegion(region);
            }
        }

        // 明細テンプレート行（DATA_START_ROW = 1）の書式・行高を XSSF スタイルへ変換して退避
        Row srcDetail = srcSheet.getRow(DATA_START_ROW);
        CellStyle[] detailStyles = new CellStyle[lastVbColumn];
        if (srcDetail != null) {
            for (int c = 0; c < lastVbColumn; c++) {
                Cell srcCell = srcDetail.getCell(c);
                if (srcCell != null && srcCell.getCellStyle() instanceof HSSFCellStyle hStyle) {
                    detailStyles[c] = styles.convert(hStyle);
                }
            }
        }
        short height = srcDetail == null ? srcSheet.getDefaultRowHeight() : srcDetail.getHeight();
        return new PreparedTemplate(xssf, new RowTemplate(detailStyles, height));
    }

    private static void copyPrintSetup(Sheet src, Sheet dst) {
        PrintSetup sp = src.getPrintSetup();
        PrintSetup dp = dst.getPrintSetup();
        dp.setPaperSize(sp.getPaperSize());
        dp.setLandscape(sp.getLandscape());
        dp.setScale(sp.getScale());
        dp.setFitWidth(sp.getFitWidth());
        dp.setFitHeight(sp.getFitHeight());
        dp.setHeaderMargin(sp.getHeaderMargin());
        dp.setFooterMargin(sp.getFooterMargin());
        dp.setCopies(sp.getCopies());
        dp.setDraft(sp.getDraft());
        dp.setNoColor(sp.getNoColor());
        dp.setNotes(sp.getNotes());
        dp.setLeftToRight(sp.getLeftToRight());
        dp.setPageStart(sp.getPageStart());
        dp.setUsePage(sp.getUsePage());
        dp.setHResolution(sp.getHResolution());
        dp.setVResolution(sp.getVResolution());

        dst.setMargin(Sheet.LeftMargin, src.getMargin(Sheet.LeftMargin));
        dst.setMargin(Sheet.RightMargin, src.getMargin(Sheet.RightMargin));
        dst.setMargin(Sheet.TopMargin, src.getMargin(Sheet.TopMargin));
        dst.setMargin(Sheet.BottomMargin, src.getMargin(Sheet.BottomMargin));
        dst.setMargin(Sheet.HeaderMargin, src.getMargin(Sheet.HeaderMargin));
        dst.setMargin(Sheet.FooterMargin, src.getMargin(Sheet.FooterMargin));

        CellRangeAddress repRows = src.getRepeatingRows();
        if (repRows != null) dst.setRepeatingRows(repRows);
        CellRangeAddress repCols = src.getRepeatingColumns();
        if (repCols != null) dst.setRepeatingColumns(repCols);

        Header sh = src.getHeader(), dh = dst.getHeader();
        dh.setLeft(sh.getLeft()); dh.setCenter(sh.getCenter()); dh.setRight(sh.getRight());
        Footer sf = src.getFooter(), df = dst.getFooter();
        df.setLeft(sf.getLeft()); df.setCenter(sf.getCenter()); df.setRight(sf.getRight());
    }

    private static void copyHeaderCellValue(Cell src, Cell dst) {
        switch (src.getCellType()) {
            case STRING -> dst.setCellValue(src.getStringCellValue());
            case NUMERIC -> dst.setCellValue(src.getNumericCellValue());
            case BOOLEAN -> dst.setCellValue(src.getBooleanCellValue());
            case FORMULA -> dst.setCellFormula(src.getCellFormula());
            case ERROR -> dst.setCellErrorValue(src.getErrorCellValue());
            case BLANK, _NONE -> dst.setBlank();
        }
    }

    /** HSSFWorkbook のセル書式・フォント・色を XSSFWorkbook へ忠実に変換・キャッシュする。 */
    private static final class StyleConverter {
        private final HSSFWorkbook srcBook;
        private final XSSFWorkbook dstBook;
        private final HSSFPalette palette;
        private final DataFormat dstFormat;
        private final Map<Short, XSSFCellStyle> styleCache = new HashMap<>();
        private final Map<Integer, XSSFFont> fontCache = new HashMap<>();

        StyleConverter(HSSFWorkbook srcBook, XSSFWorkbook dstBook) {
            this.srcBook = srcBook;
            this.dstBook = dstBook;
            this.palette = srcBook.getCustomPalette();
            this.dstFormat = dstBook.createDataFormat();
        }

        XSSFCellStyle convert(HSSFCellStyle src) {
            return styleCache.computeIfAbsent(src.getIndex(), idx -> {
                XSSFCellStyle dst = dstBook.createCellStyle();
                dst.setFont(convertFont(src.getFont(srcBook)));
                String fmt = src.getDataFormatString();
                if (fmt != null && !fmt.isEmpty()) {
                    dst.setDataFormat(dstFormat.getFormat(fmt));
                }
                dst.setAlignment(src.getAlignment());
                dst.setVerticalAlignment(src.getVerticalAlignment());
                dst.setWrapText(src.getWrapText());
                dst.setShrinkToFit(src.getShrinkToFit());
                dst.setIndention(src.getIndention());
                dst.setRotation(src.getRotation());
                dst.setLocked(src.getLocked());
                dst.setHidden(src.getHidden());
                dst.setQuotePrefixed(src.getQuotePrefixed());

                dst.setBorderTop(src.getBorderTop());
                dst.setBorderBottom(src.getBorderBottom());
                dst.setBorderLeft(src.getBorderLeft());
                dst.setBorderRight(src.getBorderRight());

                XSSFColor topCol = toXssfColor(src.getTopBorderColor());
                if (topCol != null) dst.setTopBorderColor(topCol);
                XSSFColor botCol = toXssfColor(src.getBottomBorderColor());
                if (botCol != null) dst.setBottomBorderColor(botCol);
                XSSFColor leftCol = toXssfColor(src.getLeftBorderColor());
                if (leftCol != null) dst.setLeftBorderColor(leftCol);
                XSSFColor rightCol = toXssfColor(src.getRightBorderColor());
                if (rightCol != null) dst.setRightBorderColor(rightCol);

                FillPatternType pattern = src.getFillPattern();
                dst.setFillPattern(pattern);
                if (pattern != FillPatternType.NO_FILL) {
                    XSSFColor fg = toXssfColor(src.getFillForegroundColorColor());
                    if (fg != null) dst.setFillForegroundColor(fg);
                    XSSFColor bg = toXssfColor(src.getFillBackgroundColorColor());
                    if (bg != null) dst.setFillBackgroundColor(bg);
                }
                return dst;
            });
        }

        private XSSFFont convertFont(HSSFFont src) {
            return fontCache.computeIfAbsent(src.getIndex(), idx -> {
                XSSFFont dst = dstBook.createFont();
                dst.setFontName(src.getFontName());
                dst.setFontHeight(src.getFontHeight());
                dst.setBold(src.getBold());
                dst.setItalic(src.getItalic());
                dst.setStrikeout(src.getStrikeout());
                dst.setUnderline(FontUnderline.valueOf(src.getUnderline()));
                dst.setTypeOffset(src.getTypeOffset());
                dst.setCharSet(src.getCharSet());
                XSSFColor col = toXssfColor(src.getHSSFColor(srcBook));
                if (col != null) dst.setColor(col);
                return dst;
            });
        }

        private XSSFColor toXssfColor(short index) {
            if (index == 0 || index == 64 || index == HSSFColor.HSSFColorPredefined.AUTOMATIC.getIndex()) {
                return null;
            }
            return toXssfColor(palette.getColor(index));
        }

        private XSSFColor toXssfColor(HSSFColor color) {
            if (color == null || color.getIndex() == HSSFColor.HSSFColorPredefined.AUTOMATIC.getIndex()) {
                return null;
            }
            short[] rgb = color.getTriplet();
            if (rgb == null) return null;
            return new XSSFColor(new byte[]{(byte) rgb[0], (byte) rgb[1], (byte) rgb[2]}, null);
        }
    }

    /**
     * MCM3003P の 11〜15列目（契約日・解約日・契約番号・保守会社名・備考）の見出しを補う。
     *
     * 支給された原紙は 2010年の改修前の版で 1〜10列目しか見出しを持たないが、
     * VB版の実出力には 11〜15列目の見出しがある（本番の原紙は更新済み）。
     * 見出しが空の場合のみ、10列目の見出しセルの書式を複製して書き込む。
     * 更新版の原紙に差し替えた場合は、既に見出しがあるため何もしない。
     */
    private void writeExtraHeaders(Sheet sheet) {
        Row header = sheet.getRow(0);
        if (header == null) {
            return;
        }
        Cell base = header.getCell(Mcm3003pConstants.COL_TSUKI - 1);
        String[] headers = Mcm3003pConstants.EXTRA_HEADERS;
        int[] widths = Mcm3003pConstants.EXTRA_HEADER_WIDTHS;
        for (int i = 0; i < headers.length; i++) {
            int vbColumn = Mcm3003pConstants.EXTRA_HEADER_START_COL + i;
            Cell target = cell(sheet, 0, vbColumn);
            if (target.getCellType() == CellType.STRING && !target.getStringCellValue().isBlank()) {
                continue; // 原紙側に見出しがある（更新版の原紙）ので尊重する
            }
            target.setCellValue(headers[i]);
            if (base != null) {
                target.setCellStyle(base.getCellStyle());
            }
            sheet.setColumnWidth(vbColumn - 1, widths[i] * 256);
        }
    }

    /** テンプレート原紙をクラスパスから読み込む。シート構成が想定外なら失敗させる。 */
    @Override
    protected Workbook openTemplate(String fileName) throws IOException {
        try (var in = new ClassPathResource(TEMPLATE_DIR + fileName).getInputStream()) {
            Workbook book = WorkbookFactory.create(in);
            if (book.getNumberOfSheets() != 1) {
                book.close();
                throw new IOException("帳票テンプレートのシート構成が不正です: " + fileName);
            }
            return book;
        }
    }

    /**
     * 明細先頭行の書式・行高を退避し、任意の行へ複写するための保持クラス。
     * 原紙は58行目までしか書式が用意されていないため、それ以降の行にも同じ体裁を与える。
     */
    private record RowTemplate(CellStyle[] styles, short height) {

        static RowTemplate capture(Sheet sheet, int rowIndex, int lastVbColumn) {
            CellStyle[] styles = new CellStyle[lastVbColumn];
            Row row = sheet.getRow(rowIndex);
            if (row != null) {
                for (int c = 0; c < lastVbColumn; c++) {
                    Cell cell = row.getCell(c);
                    if (cell != null) {
                        styles[c] = cell.getCellStyle();
                    }
                }
            }
            short height = row == null ? sheet.getDefaultRowHeight() : row.getHeight();
            return new RowTemplate(styles, height);
        }

        /** VB列番号（1始まり）に対応する退避済み書式。無ければ null。 */
        CellStyle style(int vbColumn) {
            int index = vbColumn - 1;
            return index >= 0 && index < styles.length ? styles[index] : null;
        }

        void apply(Sheet sheet, int rowIndex) {
            Row row = sheet.getRow(rowIndex);
            if (row == null) {
                row = sheet.createRow(rowIndex);
            }
            row.setHeight(height);
            for (int c = 0; c < styles.length; c++) {
                if (styles[c] == null) {
                    continue;
                }
                Cell cell = row.getCell(c);
                if (cell == null) {
                    cell = row.createCell(c);
                }
                cell.setCellStyle(styles[c]);
            }
        }
    }

    /**
     * サポートIDを「Pxx-yyyyy」形式へ変換する。
     * 【変換元】Mcm3002pExcel.vb / Mcm3003pExcel.vb setSupportId
     *   supportId を '0' で7桁まで右詰めし、"P" + 先頭2桁 + "-" + 続く5桁を返す。
     */
    static String formatSupportId(String supportId) {
        if (supportId == null || supportId.isBlank()) {
            return "";
        }
        StringBuilder padded = new StringBuilder(supportId);
        while (padded.length() < 7) {
            padded.append('0');
        }
        return "P" + padded.substring(0, 2) + "-" + padded.substring(2, 7);
    }

    /**
     * 【変換元】CPExcelManager.vb setBorders（VerticalLineStyle_Ari）
     *   外枠は細線、内側の縦線は細線、内側の横線は極細。
     *   1パス書き出し用に (baseStyleIndex, top, bottom) ごとにスタイルをキャッシュする。
     */
    private static CellStyle borderedStyle(Workbook book, Map<String, CellStyle> cache,
                                           CellStyle base, boolean top, boolean bottom) {
        String key = base.getIndex() + ":" + top + ":" + bottom;
        CellStyle style = cache.get(key);
        if (style == null) {
            style = book.createCellStyle();
            style.cloneStyleFrom(base);
            style.setBorderTop(top ? BorderStyle.THIN : BorderStyle.HAIR);
            style.setBorderBottom(bottom ? BorderStyle.THIN : BorderStyle.HAIR);
            style.setBorderLeft(BorderStyle.THIN);
            style.setBorderRight(BorderStyle.THIN);
            cache.put(key, style);
        }
        return style;
    }

    private void checkDbRowLimit(List<RowForm> rows) {
        int outputRows = 0;
        int blocks = Mcm3002pConstants.MAX_BLOCK_PER_ROW;
        RowForm previous = null;
        for (RowForm data : rows) {
            if (data == null) throw new IllegalStateException("点検データに不正な行があります。");
            if (blocks == Mcm3002pConstants.MAX_BLOCK_PER_ROW || previous == null
                    || !Objects.equals(data.getTsuki(), previous.getTsuki())
                    || !equalsDecimal(data.getPlantId(), previous.getPlantId())
                    || !Objects.equals(data.getTenkenkanoyobi(), previous.getTenkenkanoyobi())) {
                outputRows++;
                checkRowLimit(DATA_START_ROW + outputRows - 1);
                blocks = 0;
            }
            blocks++;
            previous = data;
        }
    }

    private void requireRows(List<RowForm> rows) {
        // 【変換元】MSG_0002E「検索結果が1件も存在しません。」
        if (rows == null || rows.isEmpty()) {
            throw new IllegalArgumentException("検索結果が1件も存在しません。");
        }
    }

    private void checkRowLimit(int rowIndex) {
        if (rowIndex >= MAX_ROW) {
            throw new IllegalArgumentException("出力件数がExcelの行数上限を超えています。点検対象月の範囲を狭めてください。");
        }
    }

    private static boolean equalsDecimal(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.compareTo(b) == 0;
    }

    /**
     * 原紙の書式を引き継いだ上で日付書式（yyyy年m月d日）を付与したスタイルを作る。
     * VB版の出力（Excel が日付値に自動で付ける日本語の日付書式）に合わせる。例: 2014年5月1日
     */
    private CellStyle createDateStyle(Workbook book, CellStyle base) {
        CellStyle style = book.createCellStyle();
        if (base != null) {
            style.cloneStyleFrom(base);
        }
        style.setDataFormat(book.getCreationHelper().createDataFormat().getFormat("yyyy\"年\"m\"月\"d\"日\""));
        return style;
    }

    /** VB列番号（1始まり）で文字列を書き込む。書式は既存のまま維持する。 */
    private static void put(Sheet sheet, int rowIndex, int vbColumn, String value) {
        cell(sheet, rowIndex, vbColumn).setCellValue(value == null ? "" : value);
    }

    private static void put(Row row, int vbColumn, String value) {
        cell(row, vbColumn).setCellValue(value == null ? "" : value);
    }

    /** VB列番号（1始まり）で数値を書き込む。書式は既存のまま維持する。 */
    private static void putNumber(Row row, int vbColumn, BigDecimal value) {
        Cell target = cell(row, vbColumn);
        if (value == null) {
            target.setBlank();
            return;
        }
        target.setCellValue(value.doubleValue());
    }

    /** VB列番号（1始まり）で日付値を書き込む。表示書式は原紙のものを使う。 */
    private static void putDate(Sheet sheet, int rowIndex, int vbColumn, LocalDate value) {
        Cell target = cell(sheet, rowIndex, vbColumn);
        if (value == null) {
            target.setBlank();
            return;
        }
        target.setCellValue(value);
    }

    private static void putDate(Row row, int vbColumn, LocalDate value) {
        Cell target = cell(row, vbColumn);
        if (value == null) {
            target.setBlank();
            return;
        }
        target.setCellValue(value);
    }

    /** VB列番号（1始まり）→ POI列インデックス（0始まり）でセルを取得・生成する。 */
    private static Cell cell(Sheet sheet, int rowIndex, int vbColumn) {
        Row row = sheet.getRow(rowIndex);
        if (row == null) {
            row = sheet.createRow(rowIndex);
        }
        return cell(row, vbColumn);
    }

    private static Cell cell(Row row, int vbColumn) {
        int colIndex = vbColumn - 1;
        Cell target = row.getCell(colIndex);
        return target == null ? row.createCell(colIndex) : target;
    }
}
