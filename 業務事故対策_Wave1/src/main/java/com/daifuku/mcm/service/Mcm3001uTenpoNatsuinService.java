package com.daifuku.mcm.service;

import com.daifuku.mcm.common.BaseExcelService;
import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.constants.Mcm2008uConstants;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm3001uForm.TenpuRowForm;
import com.daifuku.mcm.repository.Mcm3001uRepository;
import org.apache.poi.ddf.EscherComplexProperty;
import org.apache.poi.ddf.EscherPropertyTypes;
import org.apache.poi.hssf.usermodel.HSSFClientAnchor;
import org.apache.poi.hssf.usermodel.HSSFPatriarch;
import org.apache.poi.hssf.usermodel.HSSFRichTextString;
import org.apache.poi.hssf.usermodel.HSSFSheet;
import org.apache.poi.hssf.usermodel.HSSFSimpleShape;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFSimpleShape;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MCM3001U 店舗見積（UM）承認時の添付Excel捺印（.xls / .xlsm 用）。
 *
 * <p>.xlsx は従来どおり {@link Mcm2008uNatsuinService}（MCM2008Uと同一処理）で捺印する。
 * 本サービスは MCM1011U と同じく .xls / .xlsm も捺印対象とするため、
 * MCM2008U が対象外としている .xls / .xlsm のみを処理する。
 * MCM2008U・MCM1011U の動作には影響しない（どちらのクラスも変更しない）。</p>
 *
 * <p>捺印内容は店舗見積の仕様（VB版 Mcm3001uExcel / KENSAKU_KBN_TENPO）どおり:</p>
 * <ul>
 *   <li>対象シート：「見積総括表」「保守見積総括表(原価）」で始まるシート</li>
 *   <li>審査中(1) → 審査印（shinsa_*）／承認中(2) → 承認印（shonin_*）</li>
 *   <li>枠（circle / topline / btmline）は見本 stp_* と同じ形・相対位置で描画</li>
 *   <li>文字：苗字欄="DTS"、日付欄=処理日(yy.MM.dd)、名前欄=ログインユーザーの姓</li>
 * </ul>
 * <p>図形の扱い（.xls=HSSF / .xlsm=XSSF）は MCM1011U の捺印処理と同じ方式。
 * 承認処理がロールバックされた場合は捺印前のファイル内容に戻す。</p>
 */
@Service
public class Mcm3001uTenpoNatsuinService extends BaseExcelService {

    /** 本サービスで捺印する拡張子（.xlsx は Mcm2008uNatsuinService が担当） */
    private static final String[] TARGET_EXTENSIONS = {".xls", ".xlsm"};

    private static final List<String> TEXT_PARTS = List.of("lastname", "date", "firstname");
    private static final List<String> FRAME_PARTS = List.of("circle", "topline", "btmline");

    @Autowired
    private Mcm3001uRepository repository;

    /** 添付ファイルの保存ルート。MCM2003U と同一の保管場所を参照する。 */
    @Value("${mcm.file.upload-path:/opt/mcm/upload}")
    private String uploadPath;

    /**
     * 店舗見積の添付（.xls / .xlsm）へ、承認状態に応じた捺印を行う。
     *
     * @param umKihonMitsumoriId 店舗基本見積ID
     * @param syouninJotai       更新前の承認状態コード（1=審査中 / 2=承認中）
     * @param userName           ログインユーザーの氏名（MCM_MO_TANTO.TANTO_NK）
     */
    public void stamp(BigDecimal umKihonMitsumoriId, String syouninJotai, String userName) {
        Mcm2008uNatsuinService.assertTransactionActive();
        String prefix;
        if (McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(syouninJotai)) {
            prefix = Mcm2008uConstants.SHAPE_NAME_SHINSA;
        } else if (McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(syouninJotai)) {
            prefix = Mcm2008uConstants.SHAPE_NAME_SHONIN;
        } else {
            return;
        }
        LocalDate today = LocalDate.now();

        for (TenpuRowForm tenpu : repository.findTenpuByKihonMitsumoriId(umKihonMitsumoriId)) {
            String fileName = tenpu.getTenpufileNk();
            if (!isTarget(fileName)) {
                continue;
            }
            Path realFile = resolveFile(tenpu);
            if (Mcm2008uNatsuinService.isBackupRegistered(realFile)) {
                throw new McmBusinessException(
                    "複数の添付資料が同じ実ファイルを参照しています。保存先を確認してください。（" + fileName + "）");
            }
            byte[] original;
            byte[] stamped;
            try {
                original = Files.readAllBytes(realFile);
                stamped = stampBytes(original, fileName, prefix, userName, today);
            } catch (McmBusinessException e) {
                throw e;
            } catch (Exception e) {
                logger.error("MCM3001U 捺印に失敗しました: {}", fileName, e);
                throw new McmBusinessException("添付資料への捺印に失敗しました。（" + fileName + "）", e);
            }
            if (Arrays.equals(original, stamped)) {
                continue;
            }
            // 書込み前に復元処理を登録し、承認処理のロールバック時は初回捺印前に戻す。
            registerRestore(realFile, fileName, original);
            try {
                Mcm2008uNatsuinService.writeAtomically(realFile, stamped);
            } catch (IOException e) {
                logger.error("MCM3001U 捺印ファイルの保存に失敗しました: {}", fileName, e);
                throw new McmBusinessException("添付資料への捺印に失敗しました。（" + fileName + "）", e);
            }
        }
    }

    private boolean isTarget(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (String ext : TARGET_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    // ===================================================================
    // ファイル単位の処理
    // ===================================================================

    /** 添付ファイルの物理パスを解決する（Mcm2008uNatsuinService と同一の検証・メッセージ）。 */
    private Path resolveFile(TenpuRowForm tenpu) {
        String fileName = tenpu.getTenpufileNk();
        String directory = tenpu.getDirectory();
        if (directory == null || directory.isBlank()) {
            throw new McmBusinessException("該当ファイルがありません。（" + fileName + "）");
        }
        try {
            Path root = Paths.get(uploadPath).toAbsolutePath().normalize().toRealPath();
            // 【不具合修正 通番70】DIRECTORY は VB移行データ・MCM2003U ともファイル名まで含むフルパスのため、
            //   従来の Paths.get(DIRECTORY).resolve(ファイル名) では存在しないパスになり承認全体が失敗していた。
            //   開く・.xlsx の捺印（Mcm2008uNatsuinService）と同じく、フルパス・フォルダの両形式に対応する。
            Path file = com.daifuku.mcm.common.McmTenpuPaths.resolve(directory, fileName).toAbsolutePath().normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                throw new McmBusinessException("該当ファイルがありません。（" + fileName + "）");
            }
            Path realFile = file.toRealPath();
            if (!realFile.startsWith(root)) {
                throw new McmBusinessException("添付資料の保存先を確認してください。（" + fileName + "）");
            }
            return realFile;
        } catch (IOException e) {
            logger.error("MCM3001U 捺印対象ファイルの解決に失敗しました: {}", fileName, e);
            throw new McmBusinessException("該当ファイルがありません。（" + fileName + "）", e);
        }
    }

    /** 承認処理がコミットされなかった場合に、ファイルを捺印前の内容へ戻す（MCM2008Uと共有レジストリ）。 */
    private void registerRestore(Path file, String fileName, byte[] original) {
        Mcm2008uNatsuinService.registerRestoreBackup(file, fileName, original);
    }

    /**
     * 帳票へ捺印したバイト列を返す（原本と同じ形式で出力）。
     * 捺印対象シートが無い場合は原本をそのまま返す。
     * 対象シートに描画情報・必須図形が欠落している場合は例外を送出する（未捺印承認の防止）。
     */
    private byte[] stampBytes(byte[] source, String fileName, String prefix, String userName, LocalDate date)
            throws IOException {
        try (Workbook book = WorkbookFactory.create(new ByteArrayInputStream(source))) {
            boolean changed = false;
            for (Sheet sheet : book) {
                if (!isTargetSheet(sheet.getSheetName())) {
                    continue;
                }
                if (sheet instanceof HSSFSheet h) {
                    changed |= stampHssf(h, fileName, prefix, userName, date);
                } else if (sheet instanceof XSSFSheet x) {
                    changed |= stampXssf(x, fileName, prefix, userName, date);
                } else {
                    throw new McmBusinessException("対応していない帳票形式です。（" + fileName + "）");
                }
            }
            if (!changed) {
                logger.info("MCM3001U 捺印対象シートが無いため捺印しません: {}", fileName);
                return source;
            }
            return toByteArray(book);
        }
    }

    /** 捺印対象のシート名か（前方一致）。全角・半角の括弧の違いは同一とみなす。 */
    private boolean isTargetSheet(String sheetName) {
        String name = normalizeParen(sheetName);
        return name.startsWith(normalizeParen(Mcm2008uConstants.SHEET_NAME_TENPO_SOKATSU))
            || name.startsWith(normalizeParen(Mcm2008uConstants.SHEET_NAME_TENPO_GENKA));
    }

    private String normalizeParen(String value) {
        return value == null ? "" : value.replace('（', '(').replace('）', ')');
    }

    private String text(String part, String userName, LocalDate date) {
        return switch (part) {
            case "lastname" -> McmConstants.NATSUON_UE;
            case "date" -> date.format(DateTimeFormatter.ofPattern(Mcm2008uConstants.NATSUIN_DATE_FORMAT));
            default -> Mcm2008uNatsuinService.extractLastName(userName);
        };
    }

    private String key(String name) {
        return name == null ? "" : name.replace("\u0000", "").toLowerCase(Locale.ROOT);
    }

    private McmBusinessException missingTarget(String prefix, String fileName) {
        return new McmBusinessException(
            "捺印枠（" + prefix + "_lastname／" + prefix + "_date／" + prefix + "_firstname）がテンプレートに見つかりません。（"
                + fileName + "）");
    }

    private McmBusinessException missingSample(String fileName) {
        return new McmBusinessException(
            "捺印枠（stp_circle／stp_topline／stp_btmline）がテンプレートに見つかりません。（" + fileName + "）");
    }

    /** 捺印先の文字図形（{prefix}_lastname/_date/_firstname）が揃っているか。 */
    private boolean hasTargets(Map<String, ?> shapes, String prefix) {
        return TEXT_PARTS.stream().allMatch(p -> shapes.containsKey(prefix + "_" + p));
    }

    /** 見本図形（stp_*）が揃っているか。 */
    private boolean hasSamples(Map<String, ?> shapes) {
        return TEXT_PARTS.stream().allMatch(p -> shapes.containsKey("stp_" + p))
            && FRAME_PARTS.stream().allMatch(p -> shapes.containsKey("stp_" + p));
    }

    // ===================================================================
    // .xls（HSSF）— MCM1011U の捺印処理と同じ方式
    // ===================================================================

    private boolean stampHssf(HSSFSheet sheet, String fileName, String prefix, String userName, LocalDate date) {
        HSSFPatriarch drawing = sheet.getDrawingPatriarch();
        if (drawing == null) {
            logger.warn("MCM3001U 捺印図形がないため承認を中止します: file={}, sheet={}", fileName, sheet.getSheetName());
            throw missingTarget(prefix, fileName);
        }
        Map<String, HSSFSimpleShape> shapes = new HashMap<>();
        for (var s : drawing.getChildren()) {
            if (s instanceof HSSFSimpleShape simple) {
                shapes.put(key(s.getShapeName()), simple);
            }
        }
        if (!hasTargets(shapes, prefix)) {
            logger.warn("MCM3001U 捺印枠の図形がないため承認を中止します: file={}, sheet={}", fileName, sheet.getSheetName());
            throw missingTarget(prefix, fileName);
        }
        if (!hasSamples(shapes)) {
            throw missingSample(fileName);
        }

        ClientAnchor origin = hssfAnchor(shapes.get("stp_lastname"), fileName);
        ClientAnchor target = hssfAnchor(shapes.get(prefix + "_lastname"), fileName);
        for (String part : FRAME_PARTS) {
            String frameName = prefix + "_" + part;
            // 再捺印時に枠が重複しないよう、同名の枠があれば削除してから描画する
            if (shapes.containsKey(frameName)) {
                drawing.removeShape(shapes.get(frameName));
            }
            HSSFSimpleShape sample = shapes.get("stp_" + part);
            HSSFSimpleShape frame = drawing.createSimpleShape(
                (HSSFClientAnchor) shifted(sheet, hssfAnchor(sample, fileName), origin, target, fileName));
            frame.setShapeType(sample.getShapeType());
            frame.setLineStyle(sample.getLineStyle());
            frame.setLineStyleColor(sample.getLineStyleColor());
            frame.setLineWidth(sample.getLineWidth());
            frame.setNoFill(true);
            byte[] bytes = (frameName + "\u0000").getBytes(StandardCharsets.UTF_16LE);
            var property = new EscherComplexProperty(EscherPropertyTypes.GROUPSHAPE__SHAPENAME, false, bytes.length);
            property.setComplexData(bytes);
            frame.getOptRecord().setEscherProperty(property);
            frame.getOptRecord().sortProperties();
        }
        for (String part : TEXT_PARTS) {
            HSSFRichTextString sample = shapes.get("stp_" + part).getString();
            HSSFRichTextString value = new HSSFRichTextString(text(part, userName, date));
            if (sample != null && sample.numFormattingRuns() > 0) {
                value.applyFont(sample.getFontOfFormattingRun(0));
            }
            shapes.get(prefix + "_" + part).setString(value);
        }
        return true;
    }

    private HSSFClientAnchor hssfAnchor(HSSFSimpleShape shape, String fileName) {
        if (!(shape.getAnchor() instanceof HSSFClientAnchor a)) {
            throw new McmBusinessException("捺印枠の配置情報を取得できません。（" + fileName + "）");
        }
        return a;
    }

    // ===================================================================
    // .xlsm（XSSF）— MCM1011U の捺印処理と同じ方式
    // ===================================================================

    private boolean stampXssf(XSSFSheet sheet, String fileName, String prefix, String userName, LocalDate date) {
        XSSFDrawing drawing = sheet.getDrawingPatriarch();
        if (drawing == null) {
            logger.warn("MCM3001U 捺印図形がないため承認を中止します: file={}, sheet={}", fileName, sheet.getSheetName());
            throw missingTarget(prefix, fileName);
        }
        Map<String, XSSFSimpleShape> shapes = new HashMap<>();
        for (var s : drawing.getShapes()) {
            if (s instanceof XSSFSimpleShape simple
                    && simple.getCTShape().getNvSpPr() != null
                    && simple.getCTShape().getNvSpPr().getCNvPr() != null) {
                shapes.put(key(simple.getCTShape().getNvSpPr().getCNvPr().getName()), simple);
            }
        }
        if (!hasTargets(shapes, prefix)) {
            logger.warn("MCM3001U 捺印枠の図形がないため承認を中止します: file={}, sheet={}", fileName, sheet.getSheetName());
            throw missingTarget(prefix, fileName);
        }
        if (!hasSamples(shapes)) {
            throw missingSample(fileName);
        }

        ClientAnchor origin = xssfAnchor(shapes.get("stp_lastname"), fileName);
        ClientAnchor target = xssfAnchor(shapes.get(prefix + "_lastname"), fileName);
        for (String part : FRAME_PARTS) {
            String frameName = prefix + "_" + part;
            // 同名の枠が既にある場合は再利用して重複を防ぐ
            if (shapes.containsKey(frameName)) {
                continue;
            }
            XSSFSimpleShape sample = shapes.get("stp_" + part);
            XSSFSimpleShape frame = drawing.createSimpleShape(
                (XSSFClientAnchor) shifted(sheet, xssfAnchor(sample, fileName), origin, target, fileName));
            var position = frame.getCTShape().getSpPr().getXfrm().copy();
            frame.getCTShape().getSpPr().set(sample.getCTShape().getSpPr());
            frame.getCTShape().getSpPr().getXfrm().set(position);
            frame.getCTShape().getNvSpPr().getCNvPr().setName(frameName);
        }
        for (String part : TEXT_PARTS) {
            var dest = shapes.get(prefix + "_" + part);
            var sample = shapes.get("stp_" + part);
            if (!dest.getCTShape().isSetTxBody() || !sample.getCTShape().isSetTxBody()) {
                dest.setText(text(part, userName, date));
                continue;
            }
            var body = dest.getCTShape().getTxBody();
            body.set(sample.getCTShape().getTxBody());
            if (body.sizeOfPArray() == 0) {
                body.addNewP();
            }
            var p = body.getPArray(0);
            var style = p.sizeOfRArray() > 0 && p.getRArray(0).isSetRPr() ? p.getRArray(0).getRPr().copy() : null;
            while (body.sizeOfPArray() > 1) {
                body.removeP(1);
            }
            while (p.sizeOfRArray() > 0) {
                p.removeR(0);
            }
            var run = p.addNewR();
            if (style != null) {
                run.addNewRPr().set(style);
            }
            run.setT(text(part, userName, date));
        }
        return true;
    }

    private XSSFClientAnchor xssfAnchor(XSSFSimpleShape shape, String fileName) {
        if (!(shape.getAnchor() instanceof XSSFClientAnchor a)) {
            throw new McmBusinessException("捺印枠の配置情報を取得できません。（" + fileName + "）");
        }
        return a;
    }

    // ===================================================================
    // 位置計算（MCM1011U と同じ方式）
    //   HSSF のセル内相対座標 / XSSF の EMU をピクセルに統一し、
    //   見本(stp_lastname)→捺印先({prefix}_lastname) の移動量を枠図形に適用する。
    // ===================================================================

    private double x(Sheet s, int col, int dx, boolean xssf) {
        double result = 0;
        for (int i = 0; i < col; i++) {
            result += s.getColumnWidthInPixels(i);
        }
        return result + (xssf ? dx / 9525.0 : s.getColumnWidthInPixels(col) * dx / 1024.0);
    }

    private double height(Sheet s, int row) {
        return (s.getRow(row) == null ? s.getDefaultRowHeightInPoints() : s.getRow(row).getHeightInPoints())
            * 96.0 / 72.0;
    }

    private double y(Sheet s, int row, int dy, boolean xssf) {
        double result = 0;
        for (int i = 0; i < row; i++) {
            result += height(s, i);
        }
        return result + (xssf ? dy / 9525.0 : height(s, row) * dy / 256.0);
    }

    private int[] marker(Sheet s, double pos, boolean col, boolean xssf, String fileName) {
        int i = 0;
        int max = xssf ? (col ? 16383 : 1048575) : (col ? 255 : 65535);
        double size = col ? s.getColumnWidthInPixels(i) : height(s, i);
        while (i < max && pos >= size) {
            pos -= size;
            i++;
            size = col ? s.getColumnWidthInPixels(i) : height(s, i);
        }
        if (pos < 0 || size <= 0) {
            throw new McmBusinessException("捺印枠の配置情報を取得できません。（" + fileName + "）");
        }
        return new int[]{i, (int) Math.round(xssf ? pos * 9525.0 : pos / size * (col ? 1024 : 256))};
    }

    private ClientAnchor shifted(Sheet s, ClientAnchor a, ClientAnchor origin, ClientAnchor target, String fileName) {
        boolean isX = s instanceof XSSFSheet;
        double dx = x(s, target.getCol1(), target.getDx1(), isX) - x(s, origin.getCol1(), origin.getDx1(), isX);
        double dy = y(s, target.getRow1(), target.getDy1(), isX) - y(s, origin.getRow1(), origin.getDy1(), isX);
        int[] c1 = marker(s, x(s, a.getCol1(), a.getDx1(), isX) + dx, true, isX, fileName);
        int[] c2 = marker(s, x(s, a.getCol2(), a.getDx2(), isX) + dx, true, isX, fileName);
        int[] r1 = marker(s, y(s, a.getRow1(), a.getDy1(), isX) + dy, false, isX, fileName);
        int[] r2 = marker(s, y(s, a.getRow2(), a.getDy2(), isX) + dy, false, isX, fileName);
        ClientAnchor result = s.getWorkbook().getCreationHelper().createClientAnchor();
        result.setCol1(c1[0]);
        result.setDx1(c1[1]);
        result.setCol2(c2[0]);
        result.setDx2(c2[1]);
        result.setRow1(r1[0]);
        result.setDy1(r1[1]);
        result.setRow2(r2[0]);
        result.setDy2(r2[1]);
        return result;
    }
}
