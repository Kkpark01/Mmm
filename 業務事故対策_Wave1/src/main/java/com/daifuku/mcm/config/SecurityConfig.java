package com.daifuku.mcm.config;

/**
 * 【変換元】CPSettingInfo.vb + CPBaseForm.vb + McmLoginForm.vb
 *
 * セキュリティ設定（更新版）
 * McmAuthenticationSuccessHandler を組み込み、
 * ログイン成功時にセッションへユーザー情報をセットする。
 */

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.session.HttpSessionEventPublisher;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class SecurityConfig {

    private final McmAuthenticationSuccessHandler successHandler;

    public SecurityConfig(McmAuthenticationSuccessHandler successHandler) {
        this.successHandler = successHandler;
    }

    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/css/**", "/js/**", "/images/**", "/favicon.ico").permitAll()
                .requestMatchers("/login", "/login?error").permitAll()
                .anyRequest().authenticated()
            )
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .successHandler(successHandler)  // ★ カスタムSuccessHandler
                // 【不具合修正 通番601・608】ログイン画面のスクリプトからの送信（ヘッダ X-MCM-Login）は、
                //   失敗を 401 で返す（画面を作り直さず、VB版と同じく入力を残す）。それ以外は従来どおり /login?error。
                .failureHandler(loginFailureHandler())
                .usernameParameter("userId")
                .passwordParameter("password")
                .permitAll()
            )
            .logout(logout -> logout
                .logoutUrl("/menu/logout")
                .logoutSuccessUrl("/login?logout")
                .invalidateHttpSession(true)
                .deleteCookies("JSESSIONID")
                .permitAll()
            )
            .sessionManagement(session -> session
                .maximumSessions(1)
                .expiredUrl("/login?expired")
            )
            // 【不具合修正 MCM0000U】標準の UsernamePasswordAuthenticationFilter は
            //   username を無条件に trim() してしまうため、その手前に専用フィルターを
            //   追加し、前後空白を含むユーザーID入力を認証処理へ進める前に弾く。
            //   formLogin() の配線自体には変更を加えない。
            .addFilterBefore(
                new McmLoginUserIdWhitespaceGuardFilter(),
                UsernamePasswordAuthenticationFilter.class
            );

        return http.build();
    }

    /** ログイン画面のスクリプトからの送信に付けるヘッダ（login.html）。 */
    static final String LOGIN_AJAX_HEADER = "X-MCM-Login";

    /** ログイン画面のスクリプトからの送信か。 */
    static boolean isLoginAjax(HttpServletRequest request) {
        return "1".equals(request.getHeader(LOGIN_AJAX_HEADER));
    }

    /**
     * 【不具合修正 通番601・608】ログイン失敗の処理。
     *   スクリプトからの送信は 401（本文なし）を返し、画面側が FWM_0011E を出す。
     *   それ以外（スクリプトが動かない時の通常の送信）は従来どおり /login?error へリダイレクトする。
     */
    private static AuthenticationFailureHandler loginFailureHandler() {
        SimpleUrlAuthenticationFailureHandler redirect = new SimpleUrlAuthenticationFailureHandler("/login?error");
        return (request, response, exception) -> {
            if (isLoginAjax(request)) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            redirect.onAuthenticationFailure(request, response, exception);
        };
    }

}
