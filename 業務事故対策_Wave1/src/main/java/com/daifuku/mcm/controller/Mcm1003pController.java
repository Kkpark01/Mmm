package com.daifuku.mcm.controller;

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.constants.Mcm1003pConstants;
import com.daifuku.mcm.dto.Mcm1003pKihonDto;
import com.daifuku.mcm.dto.Mcm1003pMeisaiDto;
import com.daifuku.mcm.dto.UserInfo;
import com.daifuku.mcm.service.Mcm1003pExcelService;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 【変換元】MCM1003P 契約手続依頼書
 * 【変換元ファイル】Mcm1003pExcel.vb + Mcm1003pDelivery.vb
 *
 * 元コード（Mcm1003pDelivery.vb）:
 *   Inherits CPDeliveryData
 *   Property KihonData As Mcm1003pData_Kihon → 基本情報
 *   Property MeisaiList As List(Of Mcm1003pData_Meisai) → 明細リスト
 * 変換後:
 *   HttpSession に "mcm1003pKihonData" と "mcm1003pMeisaiList" で格納。
 *   呼び出し元画面（MCM1003U等）がsession.setAttributeでセット済みの想定。
 */
@Controller
@RequestMapping("/mcm1003p")
public class Mcm1003pController {

    private static final Logger log = LoggerFactory.getLogger(Mcm1003pController.class);

    /** セッションキー：基本情報DTO */
    private static final String SESSION_KEY_KIHON = "mcm1003pKihonData";
    /** セッションキー：明細リスト */
    private static final String SESSION_KEY_MEISAI = "mcm1003pMeisaiList";
    /** セッションキー：ログインユーザー苗字 */
    private static final String SESSION_KEY_LOGIN_LAST_NAME = "loginUserLastName";

    private final Mcm1003pExcelService excelService;

    public Mcm1003pController(Mcm1003pExcelService excelService) {
        this.excelService = excelService;
    }

    /**
     * 契約手続依頼書 Excel ダウンロード。
     *
     * 【変換元】Mcm1003pDelivery.vb
     *   元コード: Dim delivery As Mcm1003pDelivery = MyBase.GetDeliveryData(Of Mcm1003pDelivery)()
     *             Dim kihonData As Mcm1003pData_Kihon = delivery.KihonData
     *             Dim meisaiList As List(Of Mcm1003pData_Meisai) = delivery.MeisaiList
     *
     * @param session HTTPセッション
     * @return Excelファイルのダウンロードレスポンス
     */
    @GetMapping("/download")
    @SuppressWarnings("unchecked")
    public ResponseEntity<byte[]> download(HttpSession session) {
        try {
            Mcm1003pKihonDto kihonData =
                    (Mcm1003pKihonDto) session.getAttribute(SESSION_KEY_KIHON);
            List<Mcm1003pMeisaiDto> meisaiList =
                    (List<Mcm1003pMeisaiDto>) session.getAttribute(SESSION_KEY_MEISAI);
            String loginUserLastName =
                    (String) session.getAttribute(SESSION_KEY_LOGIN_LAST_NAME);
            if (loginUserLastName == null || loginUserLastName.isEmpty()) {
                Object userInfoObj = session.getAttribute(AppConstants.SESSION_USER_INFO);
                if (userInfoObj instanceof UserInfo userInfo && userInfo.getUserLastName() != null) {
                    loginUserLastName = userInfo.getUserLastName();
                }
            }

            if (kihonData == null) {
                log.warn("MCM1003P: セッションに基本情報が存在しません (key={})", SESSION_KEY_KIHON);
                return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
            }

            if (meisaiList == null) {
                log.warn("MCM1003P: セッションに明細リストが存在しません (key={})", SESSION_KEY_MEISAI);
                meisaiList = List.of(); // 空リストで続行
            }

            byte[] excelBytes = excelService.generate(kihonData, meisaiList,
                    loginUserLastName != null ? loginUserLastName : "");

            // ファイル名をURLエンコード（日本語対応）
            String encodedFileName = URLEncoder.encode(
                    Mcm1003pConstants.CREATE_FILE_NAME, StandardCharsets.UTF_8)
                    .replace("+", "%20");

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            headers.set(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"" + encodedFileName + "\"; "
                    + "filename*=UTF-8''" + encodedFileName);
            headers.setContentLength(excelBytes.length);

            log.info("MCM1003P: Excelダウンロード完了 (明細{}件)", meisaiList.size());
            return new ResponseEntity<>(excelBytes, headers, HttpStatus.OK);

        } catch (Exception e) {
            log.error("MCM1003P: Excel生成エラー", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
}
