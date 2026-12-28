package com.daifuku.mcm.config;

import java.util.Collections;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 【VB版準拠】メニュー（MCM0001U）から画面を開いた時は、その画面の前回の状態（検索条件・検索結果など）を破棄する。
 *
 * 【不具合内容】
 *   メニューの各ボタンは新しいタブで画面を開き、「閉じる」はタブを閉じるだけ（common.js）のため、
 *   セッションに保存した検索条件・検索結果が残り、メニューから同じ画面を開き直すと前回の検索結果が表示されていた。
 *   VB版は画面を閉じるとフォームごと破棄されるため、開き直すと初期状態になる。
 *
 * 【対応】
 *   メニューのリンクには {@link #PARAM}=1 を付ける（{@code MenuItemDto#getUrl}）。
 *   その GET（パスが画面の入口 /mcmXXXXu のみ）を受けた時、セッション属性のうち名前に画面ID
 *   （大文字小文字を区別しない。例: mcm0010u_search_form、MCM3001U_FORM、mcm2004u.form）を含むものを削除し、
 *   パラメータを外した同じURLへリダイレクトする（再読込で再び消さないため）。
 *   他画面の作業中の状態（別タブ）は、名前に別の画面IDを持つため消さない。
 *   詳細画面から一覧へ戻る通常の遷移（パラメータなし）では、従来どおり状態を保持する。
 */
public class MenuEntryResetInterceptor implements HandlerInterceptor {

    /** メニューから開いたことを示すリクエストパラメータ名 */
    public static final String PARAM = "menu";

    /** 画面の入口パス（例: /mcm0010u）。サブパス（/search 等）は対象外 */
    private static final Pattern ENTRY_PATH = Pattern.compile("^/(mcm\\d{4}u)/?$", Pattern.CASE_INSENSITIVE);

    /**
     * 複数タブ管理用・トークン用のセッション属性キー（?menu=1 時に他タブの作業状態を消さないため除外）。
     */
    private static final Pattern MULTI_TAB_SESSION_KEY = Pattern.compile(
            "(?:_tab_states|\\.tabstates|_tabs|_submit_tokens|_states|returnstates|_deliveries|\\.works|works|\\.workflowtoken)$",
            Pattern.CASE_INSENSITIVE);

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!"GET".equalsIgnoreCase(request.getMethod()) || !"1".equals(request.getParameter(PARAM))) {
            return true;
        }
        String contextPath = request.getContextPath() == null ? "" : request.getContextPath();
        String path = request.getRequestURI().substring(contextPath.length());
        Matcher m = ENTRY_PATH.matcher(path);
        if (!m.matches()) {
            return true;
        }
        String screenId = m.group(1).toLowerCase(Locale.ROOT);
        HttpSession session = request.getSession(false);
        if (session != null) {
            synchronized (session) {
                for (String name : Collections.list(session.getAttributeNames())) {
                    if (shouldRemoveOnMenuEntry(name, screenId)) {
                        session.removeAttribute(name);
                    }
                }
            }
        }
        // 画面側（common.js）に、sessionStorage の表示状態（並び替え等）も初期化させる。JS で読むため HttpOnly にしない。
        jakarta.servlet.http.Cookie entry = new jakarta.servlet.http.Cookie("mcmMenuEntry", screenId);
        entry.setPath("/");
        entry.setMaxAge(60);
        response.addCookie(entry);
        // パラメータを外した入口へリダイレクトする（他のパラメータは付けない：メニューからは画面IDのみで開く）
        response.sendRedirect(contextPath + "/" + screenId);
        return false;
    }

    static boolean shouldRemoveOnMenuEntry(String attributeName, String screenId) {
        if (attributeName == null || screenId == null || screenId.isEmpty()) {
            return false;
        }
        String lower = attributeName.toLowerCase(Locale.ROOT);
        if (!lower.contains(screenId.toLowerCase(Locale.ROOT))) {
            return false;
        }
        return !MULTI_TAB_SESSION_KEY.matcher(lower).find();
    }
}
