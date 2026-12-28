package com.daifuku.mcm.common;

import com.daifuku.mcm.dto.UserInfo;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.Charset;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 【変換元】CPCoreUserControl.vb - GetUpdateUser()（CPSettingInfo.LoginUserInfo.UserName＝担当者名 TANTO_NK）
 *
 * 【不具合修正 通番3】作成者・更新者（CREATED_BY / LASTUPDATE_BY）に登録する値を、VB版と同じ「担当者名」に統一するための共通処理。
 *   VB版は UpdateAll 等で GetUpdateUser（ログイン時に担当者マスタから読んだ担当者名）を登録していた。
 *   Web版は画面ごとにログインIDと担当者名が混在していたため、登録する値は本クラスから取得する。
 *
 * <p>取得順：セッションの UserInfo.getUserName()（ログイン時に TANTO_NK を設定。TANTO_NK が空の担当者はログインID）
 * → 認証名（ログインID）→ "SYSTEM"（未ログイン・バッチ等）。</p>
 */
public final class LoginUserNames {

    /** 未ログイン時に登録する値（従来の各画面の既定値と同じ） */
    public static final String SYSTEM = "SYSTEM";

    /** 監査列（CREATED_BY / LASTUPDATE_BY）の VARCHAR2(50) 想定バイト上限 */
    private static final int MAX_AUDIT_USER_BYTES = 50;
    private static final Charset MS932 = Charset.forName("MS932");

    private LoginUserNames() {
    }

    /** 現在のリクエストのセッションから、作成者・更新者に登録する担当者名を返す（null を返さない）。 */
    public static String current() {
        HttpSession session = null;
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servlet) {
            session = servlet.getRequest().getSession(false);
        }
        return of(session);
    }

    /** 指定したセッションから、作成者・更新者に登録する担当者名を返す（null を返さない、MS932 50バイト以内）。 */
    public static String of(HttpSession session) {
        if (session != null) {
            Object info = session.getAttribute(AppConstants.SESSION_USER_INFO);
            if (info instanceof UserInfo user && user.getUserName() != null && !user.getUserName().isBlank()) {
                return truncateMs932(user.getUserName().trim(), MAX_AUDIT_USER_BYTES);
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getName() != null
                && !auth.getName().isBlank() && !"anonymousUser".equals(auth.getName())) {
            return truncateMs932(auth.getName(), MAX_AUDIT_USER_BYTES);
        }
        return SYSTEM;
    }

    /** MS932 バイト長が maxBytes を超えないよう、コードポイント境界で安全に切り詰める。 */
    static String truncateMs932(String value, int maxBytes) {
        if (value == null || value.isEmpty() || maxBytes <= 0) {
            return "";
        }
        int totalBytes = 0;
        int index = 0;
        int length = value.length();
        while (index < length) {
            int cp = value.codePointAt(index);
            int charCount = Character.charCount(cp);
            int cpBytes = value.substring(index, index + charCount).getBytes(MS932).length;
            if (totalBytes + cpBytes > maxBytes) {
                break;
            }
            totalBytes += cpBytes;
            index += charCount;
        }
        return value.substring(0, index);
    }
}
