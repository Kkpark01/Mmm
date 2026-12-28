package com.daifuku.mcm.config;

import java.util.Collections;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * ユーザー認証サービス
 *
 * Spring Security の UserDetailsService 実装。
 *
 * 【変更前】インメモリのテストユーザー（admin/admin, user/user）で認証していた。
 * 【変更後】担当者マスタ MCM.MCM_MO_TANTO を参照して認証する。
 *           ・ログインID : MCM_MO_TANTO.LOGIN_ID
 *           ・パスワード : MCM_MO_TANTO.PASSWORD（平文20桁のまま）
 *           ・権限       : MCM_MO_TANTOKENGEN.RIYOKENGEN_KBN の最大値
 *                          2（更新）→ ROLE_UPDATE / それ以外 → ROLE_INSPECTION
 *
 * ※ MCM_MA_USER というテーブルは存在しないため MCM_MO_TANTO を正とする。
 * ※ 旧テストユーザー定義は削除せずコメントとして残す（下部参照）。
 *
 * ※ PASSWORD は平文のため、PasswordEncoderConfig（BCrypt）は変更せず、
 *   DBの平文値をその場で encode して UserDetails に渡す。
 *   DaoAuthenticationProvider が画面入力値と matches() するため平文運用のまま動作する。
 */

import com.daifuku.mcm.common.AppConstants;
import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.repository.Mcm3006uRepository;

@Service
public class McmUserDetailsService implements UserDetailsService {

    /**
     * システム利用フラグ「有効(利用可)」を表す値。
     * TantoEntity.systemriyoFlg（MCM_MO_TANTO.SYSTEMRIYO_FLG）は String型。
     * "1"=利用可, "0"=利用不可
     */
    private static final String SYSTEM_RIYO_FLG_ON = "1";

    private final PasswordEncoder passwordEncoder;

    /** 担当者マスタ／担当者権限マスタ参照用リポジトリ */
    private final Mcm3006uRepository mcm3006uRepository;

    public McmUserDetailsService(PasswordEncoder passwordEncoder,
                                 Mcm3006uRepository mcm3006uRepository) {
        this.passwordEncoder = passwordEncoder;
        this.mcm3006uRepository = mcm3006uRepository;
    }

    /**
     * MCM_MO_TANTO からログインIDで担当者を取得する。
     * @return 該当なしは null
     */
    private TantoEntity findTanto(String username) {
        if (username == null || username.trim().isEmpty()) {
            return null;
        }
        return mcm3006uRepository.findTantoByLoginId(username);
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        TantoEntity tanto = findTanto(username);
        if (tanto == null) {
            throw new UsernameNotFoundException("ユーザーが見つかりません: " + username);
        }
        
        // 【不具合修正 MCM0000U】入力ユーザーIDと登録LOGIN_IDの厳密一致を担保する。
        //   SQL Server の "=" 比較は末尾空白を無視するため、"USER001 " でも USER001 の行が
        //   ヒットし得る。ここで入力値そのものと登録値を equals で突き合わせ、
        //   先頭・末尾に空白を含む入力は不一致として認証失敗させる（入力値は加工しない）。
        if (!username.equals(tanto.getLoginId())) {
            throw new UsernameNotFoundException("ユーザーが見つかりません: " + username);
        }

        // 【不具合修正 MCM0000U】担当者権限（MCM_MO_TANTOKENGEN）に実効権限（なし(0)以外）が
        //   1件も無いユーザーはログイン不可とする。
        //   従来は権限0件でも findMaxRiyokengenKbn() が '0'（なし）を返し、
        //   toRole('0') → ROLE_INSPECTION（参照権限あり）として扱われてしまい、
        //   ログインできてしまっていた（過去仕様＝現MCMではアプリケーションエラーとしていた）。
        //   【単体テストNo.113 再発対応】
        //     countKengenByTantoId() を「行数(COUNT(*))」ではなく「実効権限の件数
        //     （RIYOKENGEN_KBN が なし(0)/NULL 以外）」に修正済み。これにより
        //     「権限行が0件」だけでなく「権限行はあるが全カテゴリ なし(0)」の場合も
        //     0件として検知できる。
        //   UsernameNotFoundException は画面には「ユーザーIDまたはパスワードが正しくありません。」
        //   としてのみ表示されるため、権限未設定であることは利用者に伝わらない。
        int kengenCount = mcm3006uRepository.countKengenByTantoId(tanto.getTantoId());
        if (kengenCount == 0) {
            throw new UsernameNotFoundException("担当者権限が未設定です: " + username);
        }

        // PASSWORD は平文20桁。未設定（null / 空文字）ユーザーはログイン不可とする（空白のみのPWは有意として許可）。
        String plainPassword = tanto.getPassword();
        if (plainPassword == null || plainPassword.isEmpty()) {
            throw new UsernameNotFoundException("パスワードが未設定です: " + username);
        }

        String role = toRole(getAuthorityDivision(username));

        // システム利用フラグ判定
        // TantoEntity.getSystemriyoFlg() : String型 ("1"=利用可, "0"=利用不可)
        boolean systemUseEnabled = SYSTEM_RIYO_FLG_ON.equals(tanto.getSystemriyoFlg());

        return new User(
                tanto.getLoginId(),
                // 【不具合修正 MCM0000U】DB上の正解パスワードを trim せず、そのままハッシュ化して照合対象とする。
                //   従来は plainPassword.trim() により正解パスワードの先頭・末尾の空白を除去していたため、
                //   照合基準から空白が失われ、空白の有無を区別できないケースが生じ得た。
                //   認証時は入力値・登録値ともに加工せず、そのまま照合する（先頭・末尾空白も有意）。
                //   【#126調査結果】本コメントが示す#112対応(コミット565fd82)により、#126で報告された
                //   空白トリムによる認証不備は既に修正済みである。#126において追加の機能修正は行っていない。
                passwordEncoder.encode(plainPassword),          // 平文パスワードをその場でハッシュ化（trimしない）
                systemUseEnabled,                               // enabled（システム利用フラグ）
                true,                                           // accountNonExpired
                true,                                           // credentialsNonExpired
                true,                                           // accountNonLocked
                Collections.singletonList(new SimpleGrantedAuthority(role))  // 権限
        );
    }

    /**
     * 権限区分（0/1/2）→ ロール名 に変換する。
     *
     * 【不具合修正 MCM0000U 多層防御】
     *   従来は UPDATE 以外を無条件に ROLE_INSPECTION（参照権限あり）へフォールバックしており、
     *   実効権限が「なし」の場合でも参照可のロールが付与され得る実装になっていた。
     *   本メソッドは呼び出し元 loadUserByUsername() で実効権限0件チェックを通過した後にのみ
     *   呼ばれるため通常は NONE に到達しないが、安全側に倒すため NONE の場合は
     *   認証失敗として扱う。
     */
    private String toRole(String authorityDivision) {
        if (AppConstants.AUTHORITY_DIVISION_UPDATE.equals(authorityDivision)) {
            return AppConstants.ROLE_UPDATE;
        }
        if (AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(authorityDivision)) {
            return AppConstants.ROLE_INSPECTION;
        }
        throw new UsernameNotFoundException("担当者権限が未設定です");
    }

    /**
     * ユーザーの表示名を取得する（セッション設定用）
     * MCM_MO_TANTO.TANTO_NK を返す。未設定時はログインIDを返す。
     */
    public String getDisplayName(String username) {
        TantoEntity tanto = findTanto(username);
        if (tanto == null || tanto.getTantoNk() == null || tanto.getTantoNk().trim().isEmpty()) {
            return username;
        }
        return tanto.getTantoNk().trim();
    }

    /**
     * ログインユーザーの担当者マスタ情報を取得する（セッション設定用）。
     * 【変換元】McmLoginForm.vb - btnLogin_Click():
     *   userInfo.MitsumoriShinsaKin = MITSUMORI_KIN
     *   userInfo.KeiyakuShinsaKin   = KEIYAKU_KIN
     *   userInfo.MitsumoriShoninKin = MITSUMORISHONIN_KIN
     *   userInfo.KeiyakuShoninKin   = KEIYAKUSHONIN_KIN
     * 見積／契約の審査・承認上限金額を UserInfo へ設定するために使用する。
     *
     * @param username ログインID
     * @return 担当者マスタ MCM_MO_TANTO の該当行。該当なしは null。
     */
    public TantoEntity getTanto(String username) {
        return findTanto(username);
    }

    /**
     * ユーザーの権限区分を取得する（セッション設定用）
     * MCM_MO_TANTOKENGEN.RIYOKENGEN_KBN の最大値を権限区分として返す。
     *   2（更新）→ AUTHORITY_DIVISION_UPDATE
     *   1（参照）→ AUTHORITY_DIVISION_INSPECTION
     *   上記以外 → AUTHORITY_DIVISION_NONE
     */
    public String getAuthorityDivision(String username) {
        TantoEntity tanto = findTanto(username);
        if (tanto == null) {
            return AppConstants.AUTHORITY_DIVISION_NONE;
        }

        String maxKbn = mcm3006uRepository.findMaxRiyokengenKbn(tanto.getTantoId());
        if (AppConstants.AUTHORITY_DIVISION_UPDATE.equals(maxKbn)) {
            return AppConstants.AUTHORITY_DIVISION_UPDATE;
        }
        if (AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(maxKbn)) {
            return AppConstants.AUTHORITY_DIVISION_INSPECTION;
        }
        return AppConstants.AUTHORITY_DIVISION_NONE;
    }

    /**
     * 【追加 #144】担当者の「システム管理関連」カテゴリ（KENGENBUNRUI_ID=8）の
     * 利用権限区分を取得する。MCM0026U（パスワード初期化）等の起動制御・表示制御に使用する。
     *
     * @param username ログインID
     * @return 利用権限区分（0=なし/1=参照/2=作成）。担当者が存在しない場合も「0」
     */
    public String getSystemManagementRiyokengenKbn(String username) {
        TantoEntity tanto = findTanto(username);
        if (tanto == null) {
            return McmConstants.RIYOKENGEN_KBN_NASI_CD;
        }
        return mcm3006uRepository.findRiyokengenKbnByTantoIdAndKengenbunruiId(
                tanto.getTantoId(), AppConstants.KENGENBUNRUI_ID_SYSTEM_MANAGEMENT);
    }

    /**
     * 【不具合修正】担当者の権限分類ID指定の利用権限区分を取得する。
     * 【変換元】McmLogin_UserInfo.xml
     *   (SELECT MOB.RIYOKENGEN_KBN FROM MCM_MO_TANTOKENGEN MOB
     *     WHERE MOB.TANTO_ID = MOA.TANTO_ID AND MOB.KENGENBUNRUI_ID = n) AS RIYOKENGENn_KBN
     *   → McmLoginForm.vb で userInfo.RiyoKengen1〜8 にセットされる。
     *
     * @param username       ログインID
     * @param kengenbunruiId 権限分類ID（1〜8）
     * @return 利用権限区分（0=なし/1=参照/2=作成）。担当者・権限行が存在しない場合は「0」
     */
    public String getRiyokengenKbn(String username, int kengenbunruiId) {
        TantoEntity tanto = findTanto(username);
        if (tanto == null) {
            return McmConstants.RIYOKENGEN_KBN_NASI_CD;
        }
        return mcm3006uRepository.findRiyokengenKbnByTantoIdAndKengenbunruiId(
                tanto.getTantoId(), java.math.BigDecimal.valueOf(kengenbunruiId));
    }

    /**
     * 【追加】メニュー表示制御の統一対応。
     *   MCM_MO_KENGENKOSEI（機能ID×権限分類×利用権限区分マスタ）に登録されている
     *   全画面のうち、この担当者の実効権限が「なし(0)」である機能ID（画面ID）の
     *   集合を返す。ログイン時に一度だけ取得しセッションへ保存する
     *   （{@link com.daifuku.mcm.common.AppConstants#SESSION_DENIED_FUNCTION_IDS}）。
     *
     *   元VB: Mcm0001uScreen.vb（メニュー画面）が MenuDataList（ログイン時に
     *   McmLogin_AuthorityInfo.xml のSQLで取得した実効権限のある機能ID一覧）に
     *   存在しない機能IDのボタンを表示しなかった動作を汎用的に再現する。
     *
     * @param username ログインID
     * @return 実効権限が「なし」の機能IDの集合。担当者が存在しない場合は空集合
     */
    public java.util.Set<String> getDeniedFunctionIds(String username) {
        TantoEntity tanto = findTanto(username);
        if (tanto == null) {
            return java.util.Set.of();
        }
        return mcm3006uRepository.findDeniedFunctionIds(tanto.getTantoId());
    }

    /**
     * 機能ID（画面ID）ごとの実効利用権限区分を返す。ログイン時に一度だけ取得しセッションへ保存する
     * （{@link com.daifuku.mcm.common.AppConstants#SESSION_FUNCTION_AUTHORITIES}）。
     * 【変換元】McmLoginForm.vb：CPUserInfo.FunctionAuthority / CPMenuData.Riyokengen
     *
     * @param username ログインID
     * @return 機能ID → 利用権限区分。担当者が存在しない場合は空
     */
    public java.util.Map<String, String> getFunctionAuthorities(String username) {
        TantoEntity tanto = findTanto(username);
        if (tanto == null) {
            return java.util.Map.of();
        }
        return mcm3006uRepository.findFunctionAuthorities(tanto.getTantoId());
    }

    /* ------------------------------------------------------------------
     * 【変更前の実装（削除せず記録として残す）】
     *   インメモリのテストユーザーで認証していた。
     *
     *   private final Map<String, String[]> testUsers = new HashMap<>();
     *   testUsers.put("admin", new String[]{"admin", AppConstants.ROLE_UPDATE, "管理者 太郎"});
     *   testUsers.put("user",  new String[]{"user",  AppConstants.ROLE_INSPECTION, "参照 花子"});
     * ------------------------------------------------------------------ */
}















































































