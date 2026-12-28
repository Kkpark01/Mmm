package com.daifuku.mcm.common;

/**
 * 【変換元】CPComponentUtility.vb (FRAMEWORK/UTILITY/CPComponentUtility.vb) - HandleException()
 *           CPBaseForm.vb - Try-Catch → MessageBox.Show パターン
 *
 * グローバル例外ハンドラー
 * VB.NETでは Try-Catch → MessageBox.Show で例外を処理していたが、
 * Web版では @ControllerAdvice でグローバルに例外をキャッチし、
 * エラーページまたはFlash Attributeでメッセージを返す。
 */

import com.daifuku.mcm.exception.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.RequestContextUtils;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.Locale;
import java.util.Map;

@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final String ACCESS_DENIED_MESSAGE = "権限がないため実行できません。";
    private static final String SYSTEM_ERROR_MESSAGE = "システムエラーが発生しました。管理者に連絡してください。";
    private static final String RECOVERY_ERROR_MESSAGE = "登録処理に失敗しました。入力内容は保持されています。管理者に連絡してください。";

    @ExceptionHandler({McmBusinessException.class, ExclusiveControlException.class})
    public String handleBusiness(RuntimeException ex, HttpServletRequest request, RedirectAttributes ra) {
        logger.warn("[業務エラー] {} uri={}", ex.getMessage(), request.getRequestURI());
        // 排他エラーは発生箇所の特定が必要なため、呼出元を併せて出力する
        if (ex instanceof ExclusiveControlException) {
            StackTraceElement[] trace = ex.getStackTrace();
            StringBuilder where = new StringBuilder();
            for (int i = 0, n = 0; i < trace.length && n < 6; i++) {
                if (!trace[i].getClassName().startsWith("com.daifuku.mcm")) continue;
                where.append("\n    at ").append(trace[i]);
                n++;
            }
            logger.warn("[排他エラー発生箇所]{}", where);
        }
        ra.addFlashAttribute("error", ex.getMessage());
        if (request.getAttribute("mcmRecoveryUrl") != null) return recover(request, ra);
        return "redirect:" + safeRefererRedirect(request, "/menu");
    }

    private String recover(HttpServletRequest request, RedirectAttributes ra) {
        Object values = request.getAttribute("mcmSubmittedValues");
        if (values != null) ra.addFlashAttribute("submittedValues", values);
        String raw = String.valueOf(request.getAttribute("mcmRecoveryUrl"));
        return "redirect:" + safeInternalPath(raw, "/menu");
    }

    /**
     * 【変換元】CPComponentUtility.vb - HandleException (InputCheckException)
     *   元コード: MessageBox.Show(ex.ErrorMessages, "入力エラー", Warning)
     */
    @ExceptionHandler(InputCheckException.class)
    public String handleInputCheck(InputCheckException ex,
                                   HttpServletRequest request,
                                   RedirectAttributes ra) {
        logger.warn("[入力エラー] {}", ex.getErrors());
        ra.addFlashAttribute("errors", ex.getErrors());
        if (request.getAttribute("mcmRecoveryUrl") != null) return recover(request, ra);
        return "redirect:" + safeRefererRedirect(request, "/menu");
    }

    /**
     * 【変換元】CPComponentUtility.vb - HandleException (DataNotChangedException)
     *   元コード: MessageBox.Show("データに変更がありません", "情報", Information)
     */
    @ExceptionHandler(DataNotChangedException.class)
    public String handleNoChange(DataNotChangedException ex,
                                 HttpServletRequest request,
                                 RedirectAttributes ra) {
        logger.info("[未変更] {}", ex.getMessage());
        ra.addFlashAttribute("info", ex.getMessage());
        return "redirect:" + safeRefererRedirect(request, "/menu");
    }

    /**
     * 【変換元】CPComponentUtility.vb - HandleException (AuthorityException)
     *   元コード: MessageBox.Show("権限がありません", "権限エラー", Error)
     */
    @ExceptionHandler(AuthorityException.class)
    public Object handleAuthority(AuthorityException ex, HttpServletRequest request) {
        logger.warn("[権限エラー] uri={} msg={}", request.getRequestURI(), ex.getMessage());
        if (isAjaxRequest(request)) {
            return jsonError(HttpStatus.FORBIDDEN, ACCESS_DENIED_MESSAGE);
        }
        FlashMap flash = RequestContextUtils.getOutputFlashMap(request);
        if (flash != null) {
            flash.put("error", ex.getMessage());
        }
        return "redirect:/menu";
    }

    /**
     * Spring Security @PreAuthorize 等によるアクセス拒否ハンドラー。
     * AJAX 要求時は 403 JSON、通常要求時は /menu へリダイレクトする（生メッセージ非露出）。
     */
    @ExceptionHandler(AccessDeniedException.class)
    public Object handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        logger.warn("[アクセス拒否] uri={} msg={}", request.getRequestURI(), ex.getMessage());
        if (isAjaxRequest(request)) {
            return jsonError(HttpStatus.FORBIDDEN, ACCESS_DENIED_MESSAGE);
        }
        FlashMap flash = RequestContextUtils.getOutputFlashMap(request);
        if (flash != null) {
            flash.put("error", ACCESS_DENIED_MESSAGE);
        }
        return "redirect:/menu";
    }

    /**
     * 【変換元】CPComponentUtility.vb - HandleException (ProcessCanceledException)
     *   元コード: (処理キャンセル - ログのみ)
     */
    @ExceptionHandler(ProcessCanceledException.class)
    public String handleCancel(ProcessCanceledException ex,
                               HttpServletRequest request) {
        logger.info("[処理キャンセル] {}", ex.getMessage());
        return "redirect:" + safeRefererRedirect(request, "/menu");
    }

    /**
     * 【変換元】CPComponentUtility.vb - HandleException (SpecifiedException)
     *   元コード: MessageBox.Show(ex.Message, "エラー", Error)
     */
    @ExceptionHandler(SpecifiedException.class)
    public String handleSpecified(SpecifiedException ex,
                                  HttpServletRequest request,
                                  RedirectAttributes ra) {
        logger.error("[業務エラー] {}", ex.getMessage());
        ra.addFlashAttribute("error", ex.getMessage());
        return "redirect:" + safeRefererRedirect(request, "/menu");
    }

    /**
     * 【変換元】CPComponentUtility.vb - HandleException (Exception - 汎用)
     *   元コード: MessageBox.Show("システムエラーが発生しました", "システムエラー", Error)
     */
    @ExceptionHandler(Exception.class)
    public Object handleGeneral(Exception ex, HttpServletRequest request, HttpServletResponse response) {
        logger.error("[システムエラー] URL: {} - {}", request.getRequestURI(), ex.getMessage(), ex);
        if (isAjaxRequest(request)) {
            return jsonError(HttpStatus.INTERNAL_SERVER_ERROR, SYSTEM_ERROR_MESSAGE);
        }
        if (request.getAttribute("mcmRecoveryUrl") != null) {
            FlashMap flash = RequestContextUtils.getOutputFlashMap(request);
            if (flash != null) {
                flash.put("error", RECOVERY_ERROR_MESSAGE);
                flash.put("submittedValues", request.getAttribute("mcmSubmittedValues"));
            }
            String recoveryPath = safeInternalPath(String.valueOf(request.getAttribute("mcmRecoveryUrl")), "/menu");
            return new ModelAndView("redirect:" + recoveryPath);
        }
        response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        ModelAndView mav = new ModelAndView("error/500");
        mav.setStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        mav.addObject("errorMessage", SYSTEM_ERROR_MESSAGE);
        return mav;
    }

    private static ResponseEntity<Map<String, Object>> jsonError(HttpStatus status, String message) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "status", status.value(),
                        "error", message,
                        "message", message));
    }

    static boolean isAjaxRequest(HttpServletRequest request) {
        if ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))) {
            return true;
        }
        String accept = request.getHeader("Accept");
        if (accept == null || accept.isEmpty()) {
            return false;
        }
        String lower = accept.toLowerCase(Locale.ROOT);
        int jsonIdx = lower.indexOf("application/json");
        if (jsonIdx < 0) {
            return false;
        }
        int htmlIdx = lower.indexOf("text/html");
        return htmlIdx < 0 || jsonIdx < htmlIdx;
    }

    /**
     * Referer ヘッダーを同一オリジンの相対パスへ安全に正規化する（Open Redirect 対策）。
     * 外部URL・プロトコル相対（//）・バックスラッシュ・制御文字・改行等はすべて fallback を返す。
     */
    static String safeRefererRedirect(HttpServletRequest request, String fallback) {
        if (request == null) {
            return fallback;
        }
        String referer = request.getHeader("Referer");
        return validateSameOriginRedirect(
                referer,
                request.getScheme(),
                request.getServerName(),
                request.getServerPort(),
                request.getContextPath(),
                fallback);
    }

    static String validateSameOriginRedirect(String target,
                                             String reqScheme,
                                             String reqHost,
                                             int reqPort,
                                             String contextPath,
                                             String fallback) {
        if (target == null || target.isEmpty() || containsUnsafeRedirectChar(target)) {
            return fallback;
        }
        URI uri;
        try {
            uri = URI.create(target);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
        String rawPath;
        String rawQuery = uri.getRawQuery();
        if (uri.isAbsolute()) {
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null) {
                return fallback;
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return fallback;
            }
            if (reqScheme == null || reqHost == null
                    || !scheme.equalsIgnoreCase(reqScheme)
                    || !host.equalsIgnoreCase(reqHost)) {
                return fallback;
            }
            if (effectivePort(scheme, uri.getPort()) != effectivePort(reqScheme, reqPort)) {
                return fallback;
            }
            rawPath = uri.getRawPath();
        } else {
            if (uri.getScheme() != null || uri.getRawAuthority() != null) {
                return fallback;
            }
            rawPath = uri.getRawPath();
        }
        String relative = (rawQuery != null) ? rawPath + "?" + rawQuery : rawPath;
        String sanitized = safeInternalPath(relative, fallback);
        if (sanitized.equals(fallback) && !fallback.equals(rawPath)) {
            return fallback;
        }
        return safeInternalPath(stripContextPath(sanitized, contextPath), fallback);
    }

    static String safeInternalPath(String path, String fallback) {
        if (path == null || path.isEmpty() || containsUnsafeRedirectChar(path)) {
            return fallback;
        }
        if (!path.startsWith("/") || path.startsWith("//")) {
            return fallback;
        }
        int qIdx = path.indexOf('?');
        String pathOnly = (qIdx >= 0) ? path.substring(0, qIdx) : path;
        if (pathOnly.contains("://")) {
            return fallback;
        }
        return path;
    }

    private static String stripContextPath(String path, String contextPath) {
        if (contextPath == null || contextPath.isEmpty() || "/".equals(contextPath)) {
            return path;
        }
        if (path.equals(contextPath)) {
            return "/";
        }
        if (path.startsWith(contextPath + "/") || path.startsWith(contextPath + "?")) {
            String stripped = path.substring(contextPath.length());
            return stripped.startsWith("/") ? stripped : "/" + stripped;
        }
        return path;
    }

    private static int effectivePort(String scheme, int port) {
        if (port > 0) {
            return port;
        }
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    private static boolean containsUnsafeRedirectChar(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '\\') {
                return true;
            }
        }
        return false;
    }
}
