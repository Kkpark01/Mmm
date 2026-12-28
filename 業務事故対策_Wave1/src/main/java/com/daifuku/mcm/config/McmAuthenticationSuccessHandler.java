package com.daifuku.mcm.config;

/**
 * ログイン成功ハンドラー
 *
 * Spring Security のログイン認証成功後に、
 * セッションに UserInfo 等の情報をセットする。
 *
 * 【変換元】McmLoginForm.vb - btnLogin_Click()
 *   元コード:
 *     CPSettingInfo.LoginUserInfo = userInfo
 *     CPSettingInfo.AuthorityDivision = authority
 *     Me.DialogResult = DialogResult.OK
 */

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.dto.UserInfo;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class McmAuthenticationSuccessHandler implements AuthenticationSuccessHandler {

    private static final Logger logger = LoggerFactory.getLogger(McmAuthenticationSuccessHandler.class);

    private final McmUserDetailsService userDetailsService;

    public McmAuthenticationSuccessHandler(McmUserDetailsService userDetailsService) {
        this.userDetailsService = userDetailsService;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication)
            throws IOException, ServletException {

        String userId = authentication.getName();
        String displayName = userDetailsService.getDisplayName(userId);
        String authorityDivision = userDetailsService.getAuthorityDivision(userId);
        // 【追加 #144】システム管理関連カテゴリ（KENGENBUNRUI_ID=8）の利用権限区分を取得
        String systemManagementKengen = userDetailsService.getSystemManagementRiyokengenKbn(userId);
        // 【追加】メニュー表示制御の統一対応：権限管理対象の全画面のうち実効権限が
        //   「なし」の機能ID一覧を取得する。
        java.util.Set<String> deniedFunctionIds = userDetailsService.getDeniedFunctionIds(userId);
        // 機能ID（画面ID）ごとの実効権限（VB: CPUserInfo.FunctionAuthority / CPMenuData.Riyokengen）
        java.util.Map<String, String> functionAuthorities = userDetailsService.getFunctionAuthorities(userId);

        // セッションに UserInfo をセット
        // 【変換元】McmLoginForm.vb - CPSettingInfo.LoginUserInfo = userInfo
        UserInfo userInfo = new UserInfo(userId, displayName, authorityDivision);
        userInfo.setLoginId(userId);

        // 【不具合修正】審査／承認の上限金額を UserInfo にセットする。
        //   従来は未設定（null）のままで、MCM2008U 等の審査・承認画面において
        //   金額超過時のチェックボックス選択制御（限度額判定）が常にスキップされていた。
        //   【変換元】McmLoginForm.vb - btnLogin_Click():
        //     userInfo.MitsumoriShinsaKin = MITSUMORI_KIN
        //     userInfo.KeiyakuShinsaKin   = KEIYAKU_KIN
        //     userInfo.MitsumoriShoninKin = MITSUMORISHONIN_KIN
        //     userInfo.KeiyakuShoninKin   = KEIYAKUSHONIN_KIN
        com.daifuku.mcm.entity.TantoEntity tanto = userDetailsService.getTanto(userId);
        if (tanto != null) {
            // 【不具合修正】事業所名を UserInfo にセットする。
            //   従来は未設定（null）のままで、MCM1005U の新規契約作成時に
            //   依頼事業所（IRAIJIGYOSYO_NK）が空欄で表示・登録されていた。
            //   【変換元】McmLoginForm.vb - btnLogin_Click():
            //     userInfo.JigyosyoName = reader.Item("JIGYOSYO_NK")
            userInfo.setLoginId(tanto.getLoginId());
            userInfo.setMailAddress(tanto.getMailaddress() != null ? tanto.getMailaddress() : "");
            applyUserNames(userInfo, tanto.getTantoNk());
            userInfo.setJigyosyoName(tanto.getJigyosyoNk());
            userInfo.setMitsumoriShinsaKinBigDecimal(tanto.getMitsumoriKin());
            userInfo.setKeiyakuShinsaKinBigDecimal(tanto.getKeiyakuKin());
            userInfo.setMitsumoriShoninKinBigDecimal(tanto.getMitsumorishoninKin());
            userInfo.setKeiyakuShoninKinBigDecimal(tanto.getKeiyakushoninKin());
            // 【不具合修正 #528】審査フラグ／承認フラグを UserInfo にセットする。
            //   従来は未設定（false）のままで、MCM1011U の審査中／承認中行のチェックボックスが
            //   限度額に関係なく常に非活性となっていた。
            //   【変換元】McmLoginForm.vb - btnLogin_Click():
            //     userInfo.Shinsa = SHINSA_FLG / userInfo.Shonin = SHONIN_FLG
            userInfo.setShinsa(isFlagOn(tanto.getShinsaFlg()));
            userInfo.setShonin(isFlagOn(tanto.getShoninFlg()));
            // 【不具合修正】メンテナンスフラグを UserInfo にセットする。
            //   従来は未設定（false）のままで、MCM0010U のプラント情報「行削除」ボタンが
            //   メンテナンス権限のある担当者でも常に非表示（削除も不可）になっていた。
            //   【変換元】McmLoginForm.vb - btnLogin_Click():
            //     userInfo.Maintenance = reader.Item("MAINTENANCE_FLG")
            //   MAINTENANCE_FLG は TantoEntity では文字列（"1"＝○ / "0"＝×。McmConstants.MAINTENANCE_ARI_CD）
            String maintenanceFlg = tanto.getMaintenanceFlg();
            userInfo.setMaintenance(maintenanceFlg != null
                    && com.daifuku.mcm.common.McmConstants.MAINTENANCE_ARI_CD.equals(maintenanceFlg.trim()));
        }

        // 【不具合修正】権限分類1〜8の利用権限区分を UserInfo にセットする。
        //   従来は未設定（null）のままで、MCM3004U「取引先契約確認」タブの
        //   金額4列（標準価格合計／仕切り価格小計／出精値引き／仕切り価格合計）が
        //   RiyoKengen3 > 0 のユーザーでも常に非表示・Excel非出力になっていた。
        //   【変換元】McmLoginForm.vb - btnLogin_Click():
        //     userInfo.RiyoKengen1 = reader.Item("RIYOKENGEN1_KBN") 〜 RiyoKengen8
        userInfo.setRiyoKengen1(userDetailsService.getRiyokengenKbn(userId, 1));
        userInfo.setRiyoKengen2(userDetailsService.getRiyokengenKbn(userId, 2));
        userInfo.setRiyoKengen3(userDetailsService.getRiyokengenKbn(userId, 3));
        userInfo.setRiyoKengen4(userDetailsService.getRiyokengenKbn(userId, 4));
        userInfo.setRiyoKengen5(userDetailsService.getRiyokengenKbn(userId, 5));
        userInfo.setRiyoKengen6(userDetailsService.getRiyokengenKbn(userId, 6));
        userInfo.setRiyoKengen7(userDetailsService.getRiyokengenKbn(userId, 7));
        userInfo.setRiyoKengen8(userDetailsService.getRiyokengenKbn(userId, 8));

        HttpSession session = request.getSession();
        session.setAttribute(AppConstants.SESSION_USER_INFO, userInfo);
        session.setAttribute(AppConstants.SESSION_USER_ID, userId);
        session.setAttribute(AppConstants.SESSION_USER_NAME, displayName);
        session.setAttribute(AppConstants.SESSION_AUTHORITY_DIVISION, authorityDivision);
        // 【追加 #144】システム管理関連カテゴリの権限をセッションへ保存
        session.setAttribute(AppConstants.SESSION_SYSTEM_MANAGEMENT_KENGEN, systemManagementKengen);
        // 【追加】メニュー表示制御の統一対応：実効権限「なし」の機能ID一覧をセッションへ保存
        session.setAttribute(AppConstants.SESSION_DENIED_FUNCTION_IDS, deniedFunctionIds);
        session.setAttribute(AppConstants.SESSION_FUNCTION_AUTHORITIES, new java.util.HashMap<>(functionAuthorities));

        logger.info("[ログイン成功] userId={}, displayName={}, authority={}",
                userId, displayName, authorityDivision);

        // 【不具合修正 通番601・608】ログイン画面のスクリプトからの送信は、移り先の URL を本文で返す
        //   （画面のスクリプトがその URL へ移る。リダイレクトを fetch が追うと、メニューを2回読むため）。
        if (SecurityConfig.isLoginAjax(request)) {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write(request.getContextPath() + "/menu");
            return;
        }

        // メニュー画面へリダイレクト
        response.sendRedirect(request.getContextPath() + "/menu");
    }

    /**
     * 担当者名（TANTO_NK）を VB 準拠の規則で姓・名に分割して UserInfo へ設定する。
     * 【変換元】McmLoginForm.vb:118-143
     */
    private static void applyUserNames(UserInfo userInfo, String rawName) {
        String trimmedName = (rawName != null) ? rawName.strip() : "";
        if (trimmedName.isEmpty()) {
            userInfo.setUserLastName("");
            userInfo.setUserFirstName("");
            return;
        }
        int spaceIdx = trimmedName.indexOf(' ');
        if (spaceIdx < 0) {
            spaceIdx = trimmedName.indexOf('\u3000');
        }
        if (spaceIdx < 0) {
            int endIdx = Math.min(3, trimmedName.length());
            userInfo.setUserLastName(trimmedName.substring(0, endIdx));
            userInfo.setUserFirstName("");
        } else {
            userInfo.setUserLastName(trimmedName.substring(0, spaceIdx));
            userInfo.setUserFirstName(trimmedName.substring(spaceIdx + 1).strip());
        }
    }

    private boolean isFlagOn(Integer flag) {
        return flag != null && flag.intValue() == 1;
    }
}
