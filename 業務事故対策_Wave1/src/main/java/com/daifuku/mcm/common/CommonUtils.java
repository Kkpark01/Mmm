package com.daifuku.mcm.common;

/**
 * 【変換元】CPCommonUtility.vb (FRAMEWORK/UTILITY/CPCommonUtility.vb 約500行)
 *           CPDBUtility.vb (FRAMEWORK/UTILITY/CPDBUtility.vb 約200行)
 *           CPObjectUtility.vb (FRAMEWORK/UTILITY/CPObjectUtility.vb 約150行)
 *
 * 共通ユーティリティクラス
 * VB.NETの CPCommonUtility / CPDBUtility / CPObjectUtility を統合。
 *
 * 【主なメソッド対応表】
 *   CPCommonUtility.IsNull()          → isNull()
 *   CPCommonUtility.NullToString()    → nullToString()
 *   CPCommonUtility.IsNumeric()       → isNumeric()
 *   CPCommonUtility.IsDate()          → isDate()
 *   CPCommonUtility.IsHankaku()       → isHalfWidth()
 *   CPCommonUtility.GetByteLength()   → getByteLength()
 *   CPDBUtility.ToZeroFromNull()      → toIntOrZero() / toLongOrZero() / toBigDecimalOrZero()
 *   CPDBUtility.ToKuhakuFromNull()    → toStringOrEmpty()
 *   CPObjectUtility.CompareTo()       → equals()
 */

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

public final class CommonUtils {

    private CommonUtils() {
    }

    // =========================================================================
    // Null チェック
    // 【変換元】CPCommonUtility.vb - IsNull / IsNotNull
    // =========================================================================

    /**
     * 【変換元】CPCommonUtility.vb - IsNull()
     *   元コード: Public Shared Function IsNull(value As Object) As Boolean
     */
    public static boolean isNull(Object value) {
        return value == null;
    }

    /**
     * 【変換元】CPCommonUtility.vb - IsNotNull()
     */
    public static boolean isNotNull(Object value) {
        return value != null;
    }

    /**
     * 文字列のNull/空チェック
     * 【変換元】CPCommonUtility.vb - IsNullOrEmpty()
     */
    public static boolean isNullOrEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * 文字列のNull/空チェック（否定）
     */
    public static boolean isNotNullOrEmpty(String value) {
        return !isNullOrEmpty(value);
    }

    // =========================================================================
    // Null安全な文字列変換
    // 【変換元】CPCommonUtility.vb - NullToString
    // =========================================================================

    /**
     * Null安全な文字列変換
     * 【変換元】CPCommonUtility.vb - NullToString()
     *   元コード: If value Is Nothing Then Return "" Else Return value.ToString()
     */
    public static String nullToString(Object value) {
        return (value == null) ? "" : value.toString().trim();
    }

    /**
     * Null安全な文字列変換（デフォルト値指定）
     * 【変換元】CPCommonUtility.vb - NullToString(value, defaultValue)
     */
    public static String nullToString(Object value, String defaultValue) {
        return (value == null || value.toString().trim().isEmpty()) ? defaultValue : value.toString().trim();
    }

    // =========================================================================
    // DB値変換ユーティリティ
    // 【変換元】CPDBUtility.vb - ToZeroFromNull / ToKuhakuFromNull
    //   元コード: DB読み取り結果のNull→デフォルト値変換
    // =========================================================================

    /**
     * Object → String（Null時は空文字を返す）
     * 【変換元】CPDBUtility.vb - ToKuhakuFromNull()
     *   元コード: If value Is Nothing OrElse IsDBNull(value) Then Return "" Else Return value.ToString()
     *   用途: JdbcTemplate.queryForList() の結果から安全に文字列を取得する
     */
    public static String toStringOrEmpty(Object value) {
        if (value == null) return "";
        return value.toString().trim();
    }

    /**
     * Object → int（Null時は0を返す）
     * 【変換元】CPDBUtility.vb - ToZeroFromNull()
     *   元コード: If value Is Nothing OrElse IsDBNull(value) Then Return 0 Else Return CInt(value)
     *   用途: JdbcTemplate.queryForList() の結果から安全にint値を取得する
     */
    public static int toIntOrZero(Object value) {
        if (value == null) return 0;
        try {
            if (value instanceof Number) {
                return ((Number) value).intValue();
            }
            String s = value.toString().trim();
            if (s.isEmpty()) return 0;
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Object → long（Null時は0を返す）
     * 【変換元】CPDBUtility.vb - ToZeroFromNull()（Long版）
     */
    public static long toLongOrZero(Object value) {
        if (value == null) return 0L;
        try {
            if (value instanceof Number) {
                return ((Number) value).longValue();
            }
            String s = value.toString().trim();
            if (s.isEmpty()) return 0L;
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /**
     * Object → BigDecimal（Null時はBigDecimal.ZEROを返す）
     * 【変換元】CPDBUtility.vb - ToZeroFromNull()（Decimal版）
     */
    public static BigDecimal toBigDecimalOrZero(Object value) {
        if (value == null) return BigDecimal.ZERO;
        try {
            if (value instanceof BigDecimal) {
                return (BigDecimal) value;
            }
            if (value instanceof Number) {
                return new BigDecimal(value.toString());
            }
            String s = value.toString().trim();
            if (s.isEmpty()) return BigDecimal.ZERO;
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    /**
     * Object → double（Null時は0.0を返す）
     * 【変換元】CPDBUtility.vb - ToZeroFromNull()（Double版）
     */
    public static double toDoubleOrZero(Object value) {
        if (value == null) return 0.0;
        try {
            if (value instanceof Number) {
                return ((Number) value).doubleValue();
            }
            String s = value.toString().trim();
            if (s.isEmpty()) return 0.0;
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    // =========================================================================
    // VB.NET互換エイリアス
    // =========================================================================

    /**
     * 【変換元】CPDBUtility.vb - ToZeroFromNull()（エイリアス）
     */
    public static int toZeroFromNull(Object value) {
        return toIntOrZero(value);
    }

    /**
     * 【変換元】CPDBUtility.vb - ToKuhakuFromNull()（エイリアス）
     */
    public static String toKuhakuFromNull(Object value) {
        return toStringOrEmpty(value);
    }

    // =========================================================================
    // 数値チェック
    // 【変換元】CPCommonUtility.vb - IsNumeric / IsInteger / IsDecimal
    // =========================================================================

    /**
     * 【変換元】CPCommonUtility.vb - IsNumeric()
     *   元コード: Public Shared Function IsNumeric(value As String) As Boolean
     */
    public static boolean isNumeric(String value) {
        if (isNullOrEmpty(value)) return false;
        try {
            new BigDecimal(value.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * 【変換元】CPCommonUtility.vb - IsInteger()
     */
    public static boolean isInteger(String value) {
        if (isNullOrEmpty(value)) return false;
        try {
            Integer.parseInt(value.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * 【変換元】CPCommonUtility.vb - IsDecimal()
     */
    public static boolean isDecimal(String value) {
        return isNumeric(value);
    }

    // =========================================================================
    // 日付チェック・変換
    // 【変換元】CPCommonUtility.vb - IsDate / ToDate / FormatDate
    // =========================================================================

    /**
     * 【変換元】CPCommonUtility.vb - IsDate()
     */
    public static boolean isDate(String value, String format) {
        if (isNullOrEmpty(value)) return false;
        try {
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern(format);
            LocalDate.parse(value.trim(), fmt);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    public static boolean isDate(String value) {
        return isDate(value, AppConstants.DATE_FORMAT_YYYYMMDD_SLASH);
    }

    /**
     * 【変換元】CPCommonUtility.vb - ToDate()
     */
    public static LocalDate toDate(String value, String format) {
        if (isNullOrEmpty(value)) return null;
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern(format);
        return LocalDate.parse(value.trim(), fmt);
    }

    public static LocalDate toDate(String value) {
        return toDate(value, AppConstants.DATE_FORMAT_YYYYMMDD_SLASH);
    }

    /**
     * Object → LocalDate（Null安全）
     * 【変換元】CPDBUtility.vb - DB日付カラムからLocalDateへの変換
     */
    public static LocalDate toDateOrNull(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate) return (LocalDate) value;
        if (value instanceof LocalDateTime) return ((LocalDateTime) value).toLocalDate();
        if (value instanceof java.sql.Date) return ((java.sql.Date) value).toLocalDate();
        if (value instanceof java.sql.Timestamp) return ((java.sql.Timestamp) value).toLocalDateTime().toLocalDate();
        // 文字列の場合
        String s = value.toString().trim();
        if (s.isEmpty()) return null;
        try {
            return toDate(s);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Object → LocalDateTime（Null安全）
     */
    public static LocalDateTime toDateTimeOrNull(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime) return (LocalDateTime) value;
        if (value instanceof java.sql.Timestamp) return ((java.sql.Timestamp) value).toLocalDateTime();
        if (value instanceof LocalDate) return ((LocalDate) value).atStartOfDay();
        return null;
    }

    /**
     * 【変換元】CPCommonUtility.vb - FormatDate()
     */
    public static String formatDate(LocalDate date, String format) {
        if (date == null) return "";
        return date.format(DateTimeFormatter.ofPattern(format));
    }

    public static String formatDate(LocalDate date) {
        return formatDate(date, AppConstants.DATE_FORMAT_YYYYMMDD_SLASH);
    }

    /**
     * 【変換元】CPCommonUtility.vb - FormatDateTime()
     */
    public static String formatDateTime(LocalDateTime dateTime) {
        if (dateTime == null) return "";
        return dateTime.format(DateTimeFormatter.ofPattern(AppConstants.DATE_FORMAT_YYYYMMDD_HHMMSS));
    }

    /**
     * 日付フォーマット（Object→String）
     * DB取得結果を直接フォーマットする場合に使用
     */
    public static String formatDateFromObject(Object value) {
        LocalDate d = toDateOrNull(value);
        return (d == null) ? "" : formatDate(d);
    }

    // =========================================================================
    // 半角チェック
    // 【変換元】CPCommonUtility.vb - IsHankaku / IsZenkaku
    // =========================================================================

    private static final Pattern HALFWIDTH_PATTERN = Pattern.compile("^[\u0020-\u007E\uFF61-\uFF9F]*$");

    /**
     * 【変換元】CPCommonUtility.vb - IsHankaku()
     */
    public static boolean isHalfWidth(String value) {
        if (isNullOrEmpty(value)) return true;
        return HALFWIDTH_PATTERN.matcher(value).matches();
    }

    private static final Pattern ALPHANUMERIC_PATTERN = Pattern.compile("^[a-zA-Z0-9]*$");

    /**
     * 【変換元】CPCommonUtility.vb - IsAlphaNumeric()
     */
    public static boolean isAlphaNumeric(String value) {
        if (isNullOrEmpty(value)) return true;
        return ALPHANUMERIC_PATTERN.matcher(value).matches();
    }

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$");

    /**
     * 【変換元】CPCommonUtility.vb - IsEmail()
     */
    public static boolean isEmail(String value) {
        if (isNullOrEmpty(value)) return true;
        return EMAIL_PATTERN.matcher(value).matches();
    }

    // =========================================================================
    // 比較ユーティリティ
    // 【変換元】CPObjectUtility.vb - CompareTo()
    //   元コード: 変更検知のためにオブジェクト比較
    // =========================================================================

    /**
     * 【変換元】CPObjectUtility.vb - CompareTo()
     *   Null安全な等値比較。変更検知に使用。
     */
    public static boolean equals(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.equals(b);
    }

    // =========================================================================
    // 文字列バイト長
    // 【変換元】CPCommonUtility.vb - GetByteLength()
    // =========================================================================

    private static final Charset MS932 = Charset.forName("MS932");

    /**
     * 【変換元】CPCommonUtility.vb - GetByteLength()
     *   Shift_JIS(MS932)基準のバイト長計算（全角=2byte, 半角=1byte）。
     *   空白のみの文字列もバイト数を計測する（null / 空文字のみ 0）。
     */
    public static int getByteLength(String value) {
        if (value == null || value.isEmpty()) return 0;
        return value.getBytes(MS932).length;
    }

    // =========================================================================
    // 文字列操作ユーティリティ
    // 【変換元】CPCommonUtility.vb - TrimOrEmpty / PadLeft / PadRight
    // =========================================================================

    /**
     * 【変換元】CPCommonUtility.vb - 文字列のTrim（Null安全）
     */
    public static String trimOrEmpty(String value) {
        return (value == null) ? "" : value.trim();
    }

    /**
     * 【変換元】CPCommonUtility.vb - 左パディング
     */
    public static String padLeft(String value, int length, char padChar) {
        String s = trimOrEmpty(value);
        if (s.length() >= length) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length - s.length(); i++) {
            sb.append(padChar);
        }
        sb.append(s);
        return sb.toString();
    }

    /**
     * 【変換元】CPCommonUtility.vb - 右パディング
     */
    public static String padRight(String value, int length, char padChar) {
        String s = trimOrEmpty(value);
        if (s.length() >= length) return s;
        StringBuilder sb = new StringBuilder(s);
        for (int i = 0; i < length - s.length(); i++) {
            sb.append(padChar);
        }
        return sb.toString();
    }

    /**
     * 【変換元】CPCommonUtility.vb - 文字列のゼロ埋め
     *   元コード: value.PadLeft(length, "0"c)
     */
    public static String zeroPad(String value, int length) {
        return padLeft(value, length, '0');
    }

    /**
     * 半角カナ→全角カナ変換が必要な場合に使用
     * TODO: 必要に応じて icu4j 等のライブラリで実装
     */
    public static String toFullWidth(String value) {
        // TODO: 半角カナ→全角カナ変換の実装
        return trimOrEmpty(value);
    }
}
