/**
 * 【変換元】MCM1001P 見積依頼書（帳票出力）
 *   VB.NETでは画面から直接Excel Interopを呼び出していたが、
 *   Java版ではControllerからServiceを呼び出しHTTPレスポンスとして返却する。
 *
 *   元コード: McmXXXXxScreen.vb 内の帳票出力ボタンクリックイベント
 */
package com.daifuku.mcm.controller;

import com.daifuku.mcm.dto.Mcm1001pDeliveryDto;
import com.daifuku.mcm.service.Mcm1001pExcelService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * MCM1001P 見積依頼書 帳票出力コントローラー
 * <p>
 * セッションに格納された帳票出力用データ（Mcm1001pDeliveryDto）を取得し、
 * Excel帳票を生成してダウンロードレスポンスとして返却する。
 * </p>
 *
 * 【変換元】MCM1001P 帳票出力画面
 *   元コード: VB.NETでは呼び出し元画面のボタンイベントから
 *            Mcm1001pExcel.CreateExcel() を直接呼び出していた
 */
@Controller
@RequestMapping("/mcm1001p")
@RequiredArgsConstructor
@Slf4j
public class Mcm1001pController {

    /** Excel帳票出力サービス */
    private final Mcm1001pExcelService excelService;

    /** セッションキー：帳票出力データ */
    private static final String SESSION_KEY_DELIVERY = "mcm1001pDelivery";

    /** 【不具合修正 通番113】セッションキー：複数取引先ZIP出力用トークンマップ */
    private static final String SESSION_KEY_ZIP_MAP = "mcm1001pZipDeliveries";
    private static final int MAX_ZIP_ENTRIES = 20;
    private static final DateTimeFormatter ZIP_TIMESTAMP_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /**
     * 【不具合修正 通番113】複数取引先の見積依頼書データを一意トークン付きでセッションへ格納する。
     */
    @SuppressWarnings("unchecked")
    public static String storeZipDeliveries(HttpSession session, List<Mcm1001pDeliveryDto> deliveries) {
        String token = UUID.randomUUID().toString();
        synchronized (session) {
            Object existing = session.getAttribute(SESSION_KEY_ZIP_MAP);
            Map<String, List<Mcm1001pDeliveryDto>> map;
            if (existing instanceof Map<?, ?> m) {
                map = (Map<String, List<Mcm1001pDeliveryDto>>) m;
            } else {
                map = new LinkedHashMap<>();
                session.setAttribute(SESSION_KEY_ZIP_MAP, map);
            }
            while (map.size() >= MAX_ZIP_ENTRIES) {
                String oldestKey = map.keySet().iterator().next();
                map.remove(oldestKey);
            }
            map.put(token, deliveries);
        }
        return token;
    }

    /**
     * 見積依頼書Excel帳票をダウンロードする。
     *
     * 【変換元】MCM1001P - 帳票出力処理
     *   元コード: Mcm1001pExcel.CreateExcel(delivery)
     *   変換: VB.NETのファイル保存ダイアログ → HTTPレスポンスでダウンロード
     *
     * @param session HttpSession（帳票出力データを取得）
     * @param response HttpServletResponse（Excelファイルをストリーム出力）
     * @param redirectAttributes リダイレクト時のメッセージ用
     * @return エラー時のリダイレクト先（正常時はvoid相当でnull返却）
     */
    @GetMapping("/download")
    public String download(HttpSession session,
                           HttpServletResponse response,
                           RedirectAttributes redirectAttributes) {
        log.info("見積依頼書帳票ダウンロード開始");

        // セッションから帳票出力データを取得
        Mcm1001pDeliveryDto delivery =
                (Mcm1001pDeliveryDto) session.getAttribute(SESSION_KEY_DELIVERY);

        if (delivery == null) {
            log.warn("セッションに帳票出力データが存在しません");
            redirectAttributes.addFlashAttribute("error",
                    "帳票出力データが見つかりません。見積画面から再度操作してください。");
            return "redirect:/mcm1002u";
        }

        try {
            // Excel帳票生成
            byte[] excelData = excelService.generateReport(delivery);

            // レスポンスヘッダー設定
            String fileName = excelService.getOutputFileName(delivery);
            response.setContentType(
                    "application/vnd.ms-excel");
            response.setHeader("Content-Disposition",
                    "attachment; filename*=UTF-8''" + fileName);
            response.setContentLength(excelData.length);

            // Excelファイルをレスポンスに書き込み
            try (OutputStream os = response.getOutputStream()) {
                os.write(excelData);
                os.flush();
            }

            log.info("見積依頼書帳票ダウンロード完了: {}", fileName);

            // セッションから帳票データをクリア（メモリ解放）
            session.removeAttribute(SESSION_KEY_DELIVERY);

            return null; // ストリーム出力済みのため遷移なし

        } catch (IOException e) {
            log.error("見積依頼書帳票ダウンロードでエラー発生", e);
            redirectAttributes.addFlashAttribute("error",
                    "帳票出力中にエラーが発生しました。");
            return "redirect:/mcm1002u";
        }
    }

    /**
     * 【不具合修正 通番113】複数取引先の見積依頼書Excel帳票をZIPにまとめてダウンロードする。
     *
     * @param token 呼び出し元（MCM1002U2）で発行された使い捨てトークン
     */
    @GetMapping("/download-zip")
    @SuppressWarnings("unchecked")
    public String downloadZip(@RequestParam("token") String token,
                              HttpSession session,
                              HttpServletResponse response,
                              RedirectAttributes redirectAttributes) {
        log.info("見積依頼書ZIPダウンロード開始");

        List<Mcm1001pDeliveryDto> deliveries = null;
        synchronized (session) {
            Object existing = session.getAttribute(SESSION_KEY_ZIP_MAP);
            if (existing instanceof Map<?, ?> m) {
                Map<String, List<Mcm1001pDeliveryDto>> map = (Map<String, List<Mcm1001pDeliveryDto>>) m;
                deliveries = map.remove(token);
            }
        }

        if (deliveries == null || deliveries.isEmpty()) {
            log.warn("セッションにZIP用の帳票出力データが存在しません: token={}", token);
            redirectAttributes.addFlashAttribute("error",
                    "帳票出力データが見つかりません。見積画面から再度操作してください。");
            return "redirect:/mcm1002u";
        }

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            Set<String> usedNames = new HashSet<>();
            try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
                for (Mcm1001pDeliveryDto delivery : deliveries) {
                    byte[] excelData = excelService.generateReport(delivery);
                    String rawName = URLDecoder.decode(
                            excelService.getOutputFileName(delivery), StandardCharsets.UTF_8);
                    String entryName = uniqueZipEntryName(sanitizeEntryName(rawName), usedNames);
                    zos.putNextEntry(new ZipEntry(entryName));
                    zos.write(excelData);
                    zos.closeEntry();
                }
            }
            byte[] zipBytes = baos.toByteArray();
            String rawZipName = "見積依頼書_" + LocalDateTime.now().format(ZIP_TIMESTAMP_FMT) + ".zip";
            String encodedZipName = URLEncoder.encode(rawZipName, StandardCharsets.UTF_8)
                    .replace("+", "%20");

            response.setContentType("application/zip");
            response.setHeader("Content-Disposition",
                    "attachment; filename*=UTF-8''" + encodedZipName);
            response.setContentLength(zipBytes.length);

            try (OutputStream os = response.getOutputStream()) {
                os.write(zipBytes);
                os.flush();
            }

            log.info("見積依頼書ZIPダウンロード完了: {} ({}件)", rawZipName, deliveries.size());
            return null;
        } catch (IOException e) {
            log.error("見積依頼書ZIPダウンロードでエラー発生", e);
            redirectAttributes.addFlashAttribute("error",
                    "帳票出力中にエラーが発生しました。");
            return "redirect:/mcm1002u";
        }
    }

    private static String sanitizeEntryName(String name) {
        if (name == null || name.isBlank()) {
            return "見積依頼書.xls";
        }
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static String uniqueZipEntryName(String baseName, Set<String> usedNames) {
        if (usedNames.add(baseName)) {
            return baseName;
        }
        int dot = baseName.lastIndexOf('.');
        String stem = dot > 0 ? baseName.substring(0, dot) : baseName;
        String ext = dot > 0 ? baseName.substring(dot) : "";
        int seq = 2;
        while (true) {
            String candidate = stem + "_" + seq + ext;
            if (usedNames.add(candidate)) {
                return candidate;
            }
            seq++;
        }
    }
}
