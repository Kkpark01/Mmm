package com.daifuku.mcm.service;

import com.daifuku.mcm.common.ExclusiveLockKey;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.repository.TantoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 【変換元】Mcm0025uScreen.vb (101行)
 *   画面ID: MCM0025U
 *   画面名: パスワード変更
 *
 * ログイン中のユーザーが自分のパスワードを変更するサービス。
 * TantoRepository は MCM0026U（パスワード初期化）と共有。
 *
 * 【変換パターン】
 *   MCM_MO_TANTOTableAdapter.Fill(..., UserId) → repository.findByLoginId()
 *   DaoContainer.Update()                      → repository.save()
 *   BeginTransaction()                         → @Transactional
 *   OldPasswordTextBox.Text                    → DB上の現在パスワード
 */
@Service
public class Mcm0025uService {

    private static final Logger log = LoggerFactory.getLogger(Mcm0025uService.class);

    @Autowired
    private TantoRepository tantoRepository;

    /** 【不具合修正 INT09-010】排他エラーメッセージの外部化に使用 */
    @Autowired
    private MessageService messageService;

    /**
     * 現在のログインユーザーの担当者情報を取得する。
     *
     * 【変換元】Mcm0025uScreen.vb - Mcm0025uScreen_Load()
     *   元コード:
     *     Me.MCM_MO_TANTOTableAdapter.Fill(Me.Mcm0025uDataSet.MCM_MO_TANTO, CPSettingInfo.GetUserInfo.UserId)
     *
     * @param loginId ログインID
     * @return 担当者エンティティ（見つからない場合はnull）
     */
    public TantoEntity getCurrentUser(String loginId) {
        return tantoRepository.findByLoginId(loginId).orElse(null);
    }

    /**
     * パスワードを変更する。
     *
     * 【変換元】Mcm0025uScreen.vb - UpdateButton_Click()
     *   元コード:
     *     If NewPassword1TextBox.Text <> OldPasswordTextBox.Text Then
     *         PasswordTextBox.Text = NewPassword1TextBox.Text
     *     Else
     *         DisplayMessage(CPMessageConstant.MSG_0141)  ' 旧パスワードと同じ
     *     End If
     *     Me.MCM_MO_TANTOBindingSource.EndEdit()
     *     OldPasswordTextBox.Text = NewPassword1TextBox.Text
     *     Me.BeginTransaction()
     *     MyBase.UpdateAll(Me.Mcm0025uDataSet.MCM_MO_TANTO, "TANTO_ID")
     *     DisplayMessage(CPMessageConstant.MSG_0008)
     *
     * 【不具合修正 INT09-010】楽観的排他制御を追加。
     *   移行元VB（TableAdapter の楽観的同時実行制御）にあった排他判定がWEB移行時に
     *   欠落しており、同一ユーザーが2クライアントから同時にパスワードを変更すると
     *   後勝ちで上書きされていた（先行クライアントの変更が失われる）。
     *   先に登録した内容を有効とし、後続クライアントには排他エラーを返す。
     *
     *   判定は次の2段構えとする。
     *   (1) 画面が保持していた LASTUPDATE_DT と DB の現在値を Java 側で比較する。
     *       LASTUPDATE_DT の型精度に影響されず確実に競合を検知できる。
     *   (2) UPDATE の WHERE 句でも LASTUPDATE_DT を照合し、更新件数0件を競合とする。
     *       (1) から実際の更新までのわずかな時間差で割り込まれるケースを塞ぐ。
     *
     *   同一ユーザーによる複数クライアントからの更新も排他対象とする。
     *   旧VBの WHERE 条件も操作者の同一性を判定していないため、旧実装と同じ挙動。
     *
     * @param loginId            ログインID
     * @param newPassword        新パスワード
     * @param updatedBy          更新者（LASTUPDATE_BY）に登録する担当者名（【不具合修正 通番3】ログインIDではない）
     * @param screenLastupdateDt 画面表示時点の LASTUPDATE_DT（排他キー）。
     *                           DB未設定の場合のみ null を許容する。
     * @return 結果（変更した・現在と同じ・21文字以上）と、変更後の排他キー
     * @throws RuntimeException              ユーザーが見つからない場合
     * @throws ExclusiveControlException     排他競合を検知した場合
     */
    @Transactional
    public ChangeResult changePassword(String loginId, String newPassword, String updatedBy,
                                       LocalDateTime screenLastupdateDt) {
        return doChangePassword(loginId, newPassword, updatedBy, screenLastupdateDt);
    }

    /** パスワードの最大文字数（旧 DataSet の MaxLength 20。新 DB は nvarchar(20)） */
    public static final int PASSWORD_MAX_LENGTH = 20;

    /** 変更の結果 */
    public enum Status {
        /** 変更した */
        DONE,
        /** 現在のパスワードと同じ（旧 MSG_0141E） */
        SAME_AS_CURRENT,
        /** 21文字以上（旧は DataSet の MaxLength で .NET の例外） */
        TOO_LONG,
        /** 空白のみ・未入力（半角/全角空白のみをサーバー側で拒否） */
        BLANK
    }

    /** 変更の結果と、変更後の排他キー（DB から読み直した LASTUPDATE_DT） */
    public static final class ChangeResult {
        private final Status status;
        private final LocalDateTime lockKey;

        ChangeResult(Status status, LocalDateTime lockKey) {
            this.status = status;
            this.lockKey = lockKey;
        }

        public Status getStatus() { return status; }

        public LocalDateTime getLockKey() { return lockKey; }
    }

    /**
     * 【差分一覧 通番1067・旧の確認の順】新パスワードが現在のパスワードと同じかを返す（確認の前に画面の JS から呼ぶ）。
     *
     * 【変換元】Mcm0025uScreen.vb - UpdateButton_Click()
     *     If NewPassword1TextBox.Text <> OldPasswordTextBox.Text Then ... Else DisplayMessage(MSG_0141)
     *   旧の OldPasswordTextBox は、画面を開いた時点のパスワード。
     *   画面を開いた後にほかの場所でパスワードが変わっていれば（排他キーが違えば）、開いた時点の値は分からないため
     *   「同じではない」を返す（その後の変更は FWM_0009E で止まる）。
     *
     * @return 同じなら true
     */
    @Transactional(readOnly = true)
    public boolean isSameAsCurrent(String loginId, String newPassword, LocalDateTime screenLastupdateDt) {
        Optional<TantoEntity> opt = tantoRepository.findByLoginId(loginId);
        if (opt.isEmpty() || newPassword == null) {
            return false;
        }
        TantoEntity entity = opt.get();
        if (!sameLastupdateDt(entity.getLastupdateDt(), screenLastupdateDt)) {
            return false;
        }
        return newPassword.equals(entity.getPassword());
    }

    /** changePassword の本体（changePassword の @Transactional の中で呼ばれる） */
    private ChangeResult doChangePassword(String loginId, String newPassword, String updatedBy,
                                          LocalDateTime screenLastupdateDt) {
        log.debug("パスワード変更開始 loginId={}", loginId);

        // 【MCM0025U #1】半角/全角空白のみのパスワードはログイン不能になるためサーバー側で拒否する。
        if (SearchSqlUtils.isBlankVb(newPassword)) {
            return new ChangeResult(Status.BLANK, screenLastupdateDt);
        }

        // 【変換元】MCM_MO_TANTOTableAdapter.Fill(..., CPSettingInfo.GetUserInfo.UserId)
        Optional<TantoEntity> opt = tantoRepository.findByLoginId(loginId);

        if (opt.isEmpty()) {
            // 【MCM0025U #5】ユーザー削除済時は LOGIN_ID を露出させず FWM_0009E（排他エラー）とする（MCM0026U と統一）。
            log.info("パスワード変更 担当者が見つからない loginId={}", loginId);
            throw new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
        }

        TantoEntity entity = opt.get();

        // 【不具合修正 INT09-010】排他チェック（1段目）
        //   画面表示時点の LASTUPDATE_DT と DB の現在値を比較する。
        //   入力内容の妥当性チェックより先に判定する。画面が古い時点の情報を
        //   前提にしているため、入力値が何であれ処理を続行してはならない。
        //   （例：先行クライアントが設定した値と偶然同じ値を入力した場合も
        //     「やり直し」を促すのが正しい。旧VBも同様に更新0件でエラーとなる）
        if (!sameLastupdateDt(entity.getLastupdateDt(), screenLastupdateDt)) {
            log.info("パスワード変更 排他競合検知（画面保持値とDB現在値の不一致） loginId={}", loginId);
            throw new ExclusiveControlException(
                    messageService.getMessage("mcm0025u.msg.exclusive"));
        }

        // 旧パスワードとの同一チェック
        // 【変換元】If NewPassword1TextBox.Text <> OldPasswordTextBox.Text → DisplayMessage(MSG_0141)
        if (newPassword.equals(entity.getPassword())) {
            return new ChangeResult(Status.SAME_AS_CURRENT, entity.getLastupdateDt());
        }

        // 【差分一覧 通番1067】桁数。旧は「現在と同じ」の確認の後（EndEdit）で DataSet の MaxLength 20 により例外になり、保存しない。
        //   新は文字数（UTF-16 の数。.NET の String.Length と同じ数え方）で止める。
        if (newPassword.length() > PASSWORD_MAX_LENGTH) {
            return new ChangeResult(Status.TOO_LONG, entity.getLastupdateDt());
        }

        // 【変換元】PasswordTextBox.Text = NewPassword1TextBox.Text
        //          MyBase.UpdateAll(Me.Mcm0025uDataSet.MCM_MO_TANTO, "TANTO_ID")
        // 【#126調査結果】新パスワードに対してtrim()等の空白除去処理は行わない。
        //   先頭・末尾の空白もそのまま保持してDBに保存する。本経路には元々空白除去処理は存在しなかった。
        //
        // 【不具合修正 INT09-010】排他チェック（2段目）
        //   UPDATE の WHERE でも LASTUPDATE_DT を照合し、更新件数0件を競合とする。
        //   1段目のチェックから実際の更新までのわずかな時間差で割り込まれた場合を塞ぐ。
        //   ※ entity は変更しない。変更すると Hibernate のダーティチェックにより
        //     排他条件を持たない UPDATE が二重に発行されてしまう。
        int updated = tantoRepository.updatePasswordWithLock(
                entity.getTantoId(),
                newPassword,
                ExclusiveLockKey.nextVersion(entity.getLastupdateDt()),
                updatedBy,
                entity.getLastupdateDt());

        if (updated == 0) {
            log.info("パスワード変更 排他競合検知（更新件数0件） loginId={}", loginId);
            throw new ExclusiveControlException(
                    messageService.getMessage("mcm0025u.msg.exclusive"));
        }

        // 旧は変更の後も画面を開いたままで、続けて変えられる（DataSet の行が更新後の値になる）。
        //   新も画面を開き直さないため、変更後の排他キーを DB から読み直して返す。
        //   DB の列の精度（datetime2(0) は秒まで）で丸められた値を使うため、アプリの時刻は使わない。
        //   updatePasswordWithLock は clearAutomatically=true のため、ここでの読み直しは DB の値になる。
        LocalDateTime newLockKey = tantoRepository.findByLoginId(loginId)
                .map(TantoEntity::getLastupdateDt).orElse(null);

        log.info("パスワード変更完了 loginId={}", loginId);
        return new ChangeResult(Status.DONE, newLockKey);
    }

    /**
     * 【不具合修正 INT09-010】排他キー（LASTUPDATE_DT）が一致するか判定する。
     *
     * 画面が hidden で往復させた値と、DB から読み取った現在値を比較する。
     * どちらも DB 由来の値を LocalDateTime へ変換したものなので、
     * DB の型精度に関係なく等価比較できる。
     *
     * 双方 null（移行データ等で LASTUPDATE_DT が未設定のレコード）の場合は
     * 一致として扱う。この場合は排他判定が実質的に効かないが、
     * 既存の他画面（MCM0022U / MCM3006U）と同じ挙動に揃える。
     *
     * 画面値のみ null（hidden を送らない直接POST等）の場合は不一致となり
     * 排他エラーになる。安全側に倒す意図であり、意図した挙動。
     *
     * @param dbValue     DB の現在値
     * @param screenValue 画面が保持していた値
     * @return 一致する場合 true（＝競合していない）
     */
    private static boolean sameLastupdateDt(LocalDateTime dbValue, LocalDateTime screenValue) {
        return ExclusiveLockKey.matches(dbValue, screenValue);
    }

    // ========== ユーティリティ ==========

    /**
     * BigDecimal ↔ Long 変換ヘルパー（プロジェクト規約）。
     */
    private BigDecimal longToBd(Long v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }

    private Long bdToLong(BigDecimal bd) {
        return bd == null ? null : bd.longValue();
    }

    /**
     * Null/空文字チェック。
     * TODO: CommonUtils.isEmpty() が実装された場合はそちらに切り替えてください。
     */
    private static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }
}
