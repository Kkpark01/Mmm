package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.common.ExclusiveLockKey;
import com.daifuku.mcm.entity.TantoEntity;

/**
 * 【変換元】Mcm0026uDataSet.Designer.vb - MCM_MO_TANTOTableAdapter
 *   元コード: Me.MCM_MO_TANTOTableAdapter.Fill(Me.Mcm0026uDataSet.MCM_MO_TANTO, UsernameCpCombobox.SelectedValue)
 *
 * 担当者マスタ（MCM_MO_TANTO）リポジトリ。
 * MCM0026U パスワード初期化画面で使用。
 */
@Repository
public interface TantoRepository extends JpaRepository<TantoEntity, BigDecimal> {

    /**
     * ログインIDで担当者を検索する。
     * 【変換元】MCM_MO_TANTOTableAdapter.Fill() — LOGIN_ID で1件取得
     *
     * @param loginId ログインID
     * @return 担当者エンティティ（Optional）
     */
    Optional<TantoEntity> findByLoginId(String loginId);

    /**
     * 全担当者をログインID昇順で取得する。
     * 【変換元】UsernameCpCombobox のドロップダウンリスト用データソース
     *   元コード: McmUserNameDataTable（KEY=LOGIN_ID, VALUE=担当者名）
     *
     * @return 担当者リスト（LOGIN_ID昇順）
     */
    List<TantoEntity> findAllByOrderByLoginId();

    /**
     * 【不具合修正 #139】システム利用フラグが指定値の担当者のみ、
     * ログインID昇順で取得する。
     *
     * 【変換元】McmUserNameDataTable_Sql.xml
     *   元コード: WHERE MOA.SYSTEMRIYO_FLG = 1
     *            ORDER BY MOA.LOGIN_ID
     *
     * MCM0026U（パスワード初期化）の「ユーザー名」ドロップダウン用。
     * SYSTEMRIYO_FLG は VARCHAR2 型のため、比較値は文字列で渡すこと（例："1"）。
     *
     * @param systemriyoFlg システム利用フラグ（"1"＝利用可能）
     * @return 該当する担当者リスト（LOGIN_ID昇順）
     */
    List<TantoEntity> findBySystemriyoFlgOrderByLoginId(String systemriyoFlg);

    /**
     * 指定したログインIDの担当者だけをまとめて取得する。
     *
     * ★性能対策：画面表示・登録応答で担当者名に変換する際、従来は findAll() で
     *   担当者マスタを全件読み込んでいた。実際に必要なログインIDだけを
     *   IN句 1クエリで引くことで、無駄な全件取得をなくす。
     *
     * @param loginIds ログインIDの集合（空の場合は呼び出さないこと）
     * @return 該当する担当者リスト
     */
    List<TantoEntity> findByLoginIdIn(Collection<String> loginIds);

    // ============================================================
    // 【不具合修正 INT09-010】楽観的排他制御付きパスワード更新
    // ============================================================

    /**
     * 楽観ロック付きでパスワードのみを更新する。
     *
     * 【変換元】Mcm0025uDataSet.xsd - UpdateCommand
     *   元コード（抜粋）:
     *     UPDATE "MCM_MO_TANTO" SET ... "PASSWORD" = :PASSWORD, ...
     *      WHERE (("TANTO_ID" = :Original_TANTO_ID)
     *         AND (... OR ("PASSWORD" = :Original_PASSWORD))
     *         AND (... OR ("LASTUPDATE_DT" = :Original_LASTUPDATE_DT)) AND ...)
     *
     * 【なぜ save() ではなくこのメソッドが必要か】
     *   JpaRepository#save() が生成する UPDATE の WHERE は TANTO_ID のみで、
     *   TantoEntity に @Version も無いため競合を検知できない。加えて save() は
     *   更新件数を返さないため「更新0件＝競合」の判定もできなかった。
     *   WHERE に LASTUPDATE_DT の一致を要求し、更新件数を返すことで
     *   先に登録した内容を保護する（先勝ち）。
     *
     * 【更新対象を PASSWORD に限定している理由】
     *   MCM0025U はパスワード変更専用画面であり、担当者名・権限等は扱わない。
     *   全カラムを更新対象にすると、MCM3006U（担当者マスタ）で並行して行われた
     *   他項目の変更を巻き戻すおそれがあるため、必要最小限の列だけを更新する。
     *   CREATED_DT / CREATED_BY は登録時の値を維持する。
     *
     *   ※ TantoEntity を変更せずこのメソッドで直接 UPDATE すること。
     *     エンティティを変更すると Hibernate のダーティチェックにより
     *     排他条件を持たない UPDATE が二重に発行されてしまう。
     *
     * @param tantoId              担当者ID
     * @param newPassword          新パスワード
     * @param now                  更新日時に設定する値
     * @param updatedBy            更新者
     * @param originalLastupdateDt 画面が保持していた更新前の LASTUPDATE_DT（競合判定用）
     * @return 更新件数（0 の場合は他ユーザー・他クライアントによる更新済み＝競合）
     */
    /**
     * 【0025U/0026U 共通 #4】楽観排他判定のため、行を UPDLOCK, ROWLOCK で押さえて
     * TANTO_ID と現在の LASTUPDATE_DT を取得する（通番127 と同方式）。
     * 行が存在しない場合は空リスト、LASTUPDATE_DT が NULL の場合は 2要素目が null になる。
     */
    @Query(value =
        "SELECT TANTO_ID, LASTUPDATE_DT FROM MCM.MCM_MO_TANTO WITH (UPDLOCK, ROWLOCK) "
        + "WHERE TANTO_ID = :tantoId",
        nativeQuery = true)
    List<Object[]> lockAndFetchLastupdateDt(@Param("tantoId") BigDecimal tantoId);

    /**
     * 【0025U/0026U 共通 #4】主キー指定でパスワード・更新日時・更新者を更新する。
     * 排他比較は {@link #updatePasswordWithLock} が UPDLOCK 取得後に Java 側で行う
     * （datetime と datetime2 パラメータの精度差による誤不一致を防ぐため WHERE から除外）。
     */
    @Modifying(clearAutomatically = true)
    @Query(value =
        "UPDATE MCM.MCM_MO_TANTO SET "
        + "PASSWORD = :newPassword, "
        + "LASTUPDATE_DT = :now, "
        + "LASTUPDATE_BY = :updatedBy "
        + "WHERE TANTO_ID = :tantoId",
        nativeQuery = true)
    int updatePasswordByTantoId(@Param("tantoId") BigDecimal tantoId,
                                @Param("newPassword") String newPassword,
                                @Param("now") LocalDateTime now,
                                @Param("updatedBy") String updatedBy);

    /**
     * 楽観ロック付きでパスワードのみを更新する（既存シグネチャ互換）。
     *
     * 【0025U/0026U 共通 #4】SQL WHERE での LASTUPDATE_DT 比較を廃止し、
     * 同一トランザクション内で WITH (UPDLOCK, ROWLOCK) により行を押さえたうえで
     * {@link ExclusiveLockKey#matches(LocalDateTime, LocalDateTime)} により Java 側で比較する。
     *
     * @param tantoId              担当者ID
     * @param newPassword          新パスワード
     * @param now                  更新日時に設定する値
     * @param updatedBy            更新者
     * @param originalLastupdateDt 画面・呼び出し元が保持していた更新前の LASTUPDATE_DT（競合判定用）
     * @return 更新件数（0 の場合は他ユーザー・他クライアントによる更新・削除済み＝競合）
     */
    default int updatePasswordWithLock(BigDecimal tantoId,
                                       String newPassword,
                                       LocalDateTime now,
                                       String updatedBy,
                                       LocalDateTime originalLastupdateDt) {
        List<Object[]> rows = lockAndFetchLastupdateDt(tantoId);
        if (rows.isEmpty()) {
            return 0;
        }
        LocalDateTime currentLastupdateDt = toLocalDateTime(rows.get(0)[1]);
        if (!ExclusiveLockKey.matches(currentLastupdateDt, originalLastupdateDt)) {
            return 0;
        }
        return updatePasswordByTantoId(tantoId, newPassword, now, updatedBy);
    }

    private static LocalDateTime toLocalDateTime(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof LocalDateTime ldt) {
            return ldt;
        }
        if (raw instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (raw instanceof java.util.Date d) {
            return new Timestamp(d.getTime()).toLocalDateTime();
        }
        throw new IllegalStateException("Unexpected LASTUPDATE_DT type: " + raw.getClass().getName());
    }
}
