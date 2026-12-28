package com.daifuku.mcm.common;

import java.util.Set;

/**
 * 画面ID × 権限制限の対応表（サーバー側アクセス制御・画面表示制御の共通情報源）。
 *
 * 【背景】
 *   従来、参照専用ユーザーに非表示とする画面IDのリストは
 *   {@code MenuService} 内にのみ private static final で保持されており、
 *   メニュー画面上のボタン非表示（表示制御）にしか使われていなかった。
 *   URL直接入力・不正な画面遷移・複数セッション経由でのアクセスに対しては
 *   サーバー側の権限チェックが行われず、参照専用ユーザーでも当該画面の
 *   Controller に到達できてしまう不具合があった（FWM_0012 相当）。
 *
 *   本クラスは、その画面ID一覧を「表示制御」と「アクセス制御」の両方から
 *   参照できる単一の情報源として切り出したものである。
 *   - 表示制御側: {@code MenuService#filterByPermission}
 *   - アクセス制御側: {@code ScreenAuthorityInterceptor}
 *
 *   一覧を二重管理しないことで、「メニューには出ないが直URLでは開ける」
 *   という不整合の再発を防ぐ。
 */
public final class ScreenAuthorityRegistry {

    private ScreenAuthorityRegistry() {
        // ユーティリティクラスのためインスタンス化不可
    }

    /**
     * 参照専用ユーザー（更新権限を持たないユーザー）には
     * アクセスさせない画面IDの一覧。
     * 【変換元】MenuService.RESTRICTED_FOR_INSPECTION
     */
    public static final Set<String> RESTRICTED_FOR_INSPECTION = Set.of(
            "MCM2001U", "MCM0021U", "MCM3005U"
    );

    /**
     * 画面を開くときに、その画面（機能ID）の権限が「参照(1)」か「作成(2)」であることだけを確かめる画面ID（参照でも開ける）。
     * 【変換元】CPBaseForm.vb ControllAuthorityDisplayScreen：遷移先の機能の権限区分が無いときだけ FWM_0012。
     * 【差分一覧 通番267（通番1：権限は機能ごとに判定する）】MCM1001U は従来 {@link #RESTRICTED_FOR_INSPECTION} にあり、
     *   機能の権限が参照の利用者を断っていた。旧は参照でも開け、条件の 5 欄と検索（AuthorityIsThrough=True）を使え、
     *   一覧は読み取り専用、サポートIDのリンクも押せる（見積の作成の可否は MCM1002U 側の権限で決まる）。
     *   MCM1001U はメニューにボタンが無いため、メニューの表示（MenuService）には影響しない。
     * 判定は {@code ScreenAuthorityInterceptor} が行う。
     */
    public static final Set<String> FUNCTION_AUTHORITY_REQUIRED = Set.of(
            "MCM1001U"
    );

    /**
     * {@link #RESTRICTED_FOR_INSPECTION} のうち、参照専用ユーザーに対して
     * 「メニューからの起動」のみを制限し、他画面からの遷移（参照表示）は許可する画面ID。
     * 【変換元】
     *   Mcm0001uScreen.vb：参照権限時は MCM3005U のメニューボタンを表示しない（メニュー起動のみ制限）。
     *   CPBaseForm.vb ControllAuthorityDisplayScreen：遷移時は権限区分が無い（なし）場合のみ FWM_0012。
     *   → MCM3004U の登録IDリンクからは参照権限でも表示でき、AuthorityIsThrough=False の部品は非活性になる。
     * 判定は {@code ScreenAuthorityInterceptor} が行う。
     */
    public static final Set<String> MENU_ENTRY_ONLY_RESTRICTED_FOR_INSPECTION = Set.of(
            "MCM3005U"
    );

    /**
     * {@link #RESTRICTED_FOR_INSPECTION} の判定に使う「参照権限か」を、画面（機能ID）単位で判定する。
     * 【変換元】Mcm0001uScreen.vb：menuData.Riyokengen = AUTHORITY_DIVISION_INSPECTION
     *   （Riyokengen はログイン時に McmLogin_AuthorityInfo.xml で取得した機能ID単位の MAX(RIYOKENGEN_KBN)）
     * 機能ID単位の権限が取得できない場合（KENGENKOSEI 未登録・旧セッション）は、従来どおり
     * ログインユーザー全体の権限区分で判定する。
     *
     * @param screenId            画面ID（機能ID）
     * @param authorityDivision   ログインユーザー全体の権限区分（セッション）
     * @param functionAuthorities 機能ID → 利用権限区分（セッション。null 可）
     * @return 参照権限なら true
     */
    public static boolean isInspectionFor(String screenId, String authorityDivision,
                                          java.util.Map<String, String> functionAuthorities) {
        if (functionAuthorities != null && screenId != null && functionAuthorities.containsKey(screenId)) {
            return AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(functionAuthorities.get(screenId));
        }
        return AppConstants.AUTHORITY_DIVISION_INSPECTION.equals(authorityDivision);
    }

    /**
     * 「システム管理関連」権限（KENGENBUNRUI_ID=8）が「なし」のユーザーには
     * アクセスさせない画面IDの一覧。
     * 【変換元】MenuService.RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT （#144対応）
     */
    public static final Set<String> RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT = Set.of(
            "MCM0026U", "MCM3006U"
    );
}
