package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.ExclusiveLockKey;
import com.daifuku.mcm.common.MessageService;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.repository.TantoRepository;

/**
 * 【変換元】Mcm0026uScreen.vb (73行)
 *   画面ID: MCM0026U
 *   画面名: パスワード初期化
 *
 * 担当者のパスワードを初期値にリセットするサービス。
 *
 * 【変換パターン】
 *   DaoContainer.Fill()   → repository.findByLoginId()
 *   DaoContainer.Update() → repository.save()
 *   BeginTransaction()    → @Transactional
 */
@Service
public class Mcm0026uService {

    private static final Logger log = LoggerFactory.getLogger(Mcm0026uService.class);

    /**
     * パスワード初期値。
     * 【変換元】McmConstant.PASSWORD_INI
     * TODO: McmConstants.PASSWORD_INI に定数が定義されている場合はそちらを参照してください。
     *       現行VB.NETの McmConstant.PASSWORD_INI の実際の値を確認し、必要に応じて変更してください。
     */
    private static final String PASSWORD_INI = "000000";

    /**
     * システム利用フラグ：利用可能。
     * 【変換元】McmUserNameDataTable_Sql.xml - WHERE MOA.SYSTEMRIYO_FLG = 1
     * TODO: AppConstants 等に同様の定数（例：SYSTEMRIYO_FLG_VALID）が
     *       既に定義されている場合はそちらに差し替えてください。
     */
    private static final String SYSTEMRIYO_FLG_VALID = "1";

    @Autowired
    private TantoRepository tantoRepository;

    /** 【VB準拠】排他エラーメッセージ（FWM_0009E）の取得に使用 */
    @Autowired
    private MessageService messageService;

    /**
     * ドロップダウン用の担当者リストを取得する。
     *
     * 【変換元】Mcm0026uScreen.designer.vb - UsernameCpCombobox
     *   元コード: UsernameCpCombobox.DataSource = McmUserNameDataTable
     *             DisplayMember = "VALUE" (担当者名)
     *             ValueMember   = "KEY"   (ログインID)
     *
     * 【不具合修正 #139】McmUserNameDataTable_Sql.xml の WHERE句
     *   （SYSTEMRIYO_FLG = 1）が実際のデータ取得処理に反映されておらず、
     *   利用停止中（SYSTEMRIYO_FLG = 0）の担当者も一覧表示・選択できて
     *   しまっていた不具合を修正。システム利用フラグが"1"の担当者のみ、
     *   ログインID昇順で取得するよう変更する。
     *
     * @return 担当者リスト（システム利用フラグ="1"、LOGIN_ID昇順）
     */
    public List<TantoEntity> getUserList() {
        return tantoRepository.findBySystemriyoFlgOrderByLoginId(SYSTEMRIYO_FLG_VALID);
    }

    /**
     * 【差分一覧 通番266】初期化ボタンを押した時点の排他キー（LASTUPDATE_DT）を返す。
     *
     * 【変換元】Mcm0026uScreen.vb - UpdateButton_Click()
     *     Me.MCM_MO_TANTOTableAdapter.Fill(Me.Mcm0026uDataSet.MCM_MO_TANTO, UsernameCpCombobox.SelectedValue)
     *   旧はボタンを押した時点（確認 MSG_0143G を出す前）に担当者を読み、その値を UPDATE の条件に使う。
     *
     * @param loginId ログインID
     * @return 排他キー（ExclusiveLockKey の書式。LASTUPDATE_DT が未設定なら空文字）。担当者が無ければ empty
     */
    @Transactional(readOnly = true)
    public Optional<String> findLockKey(String loginId) {
        if (isEmpty(loginId)) {
            return Optional.empty();
        }
        return tantoRepository.findByLoginId(loginId)
                // 【MCM0026U #4】利用停止中（SYSTEMRIYO_FLG != '1'）の担当者の LASTUPDATE_DT は返却しない。
                .filter(entity -> SYSTEMRIYO_FLG_VALID.equals(entity.getSystemriyoFlg()))
                .map(entity -> ExclusiveLockKey.format(entity.getLastupdateDt()));
    }

    /**
     * 指定した担当者のパスワードを初期値にリセットする。
     *
     * 【変換元】Mcm0026uScreen.vb - UpdateButton_Click()
     *   元コード:
     *     Me.Mcm0026uDataSet.MCM_MO_TANTO.Clear()
     *     MyBase.BeginTransaction()
     *     Me.MCM_MO_TANTOTableAdapter.Fill(Me.Mcm0026uDataSet.MCM_MO_TANTO, UsernameCpCombobox.SelectedValue)
     *     PasswordTextBox.Text = McmConstant.PASSWORD_INI
     *     Me.MCM_MO_TANTOBindingSource.EndEdit()
     *     Me.BeginTransaction()
     *     MyBase.UpdateAll(Me.Mcm0026uDataSet.MCM_MO_TANTO, "TANTO_ID")
     *
     * @param loginId   初期化対象のログインID
     * @param lockKey   初期化ボタンを押した時点の排他キー（{@link #findLockKey(String)} の値）
     * @param updatedBy 更新者（LASTUPDATE_BY）に登録する担当者名（【不具合修正 通番3】ログインIDではない）
     * @throws ExclusiveControlException 担当者が見つからない・ボタンを押した後にほかの人が変えた場合（FWM_0009E）
     */
    @Transactional
    public void initializePassword(String loginId, String lockKey, String updatedBy) {
        log.debug("パスワード初期化開始 loginId={}", loginId);

        // 【差分一覧 通番266・作成者決定】担当者が見つからない（開いている間に消された）・ユーザー名が空のとき。
        //   旧は Fill が0件のまま UpdateAll が0件で終わり、初期化していないのに MSG_0008G（完了）を出していた
        //   （旧の不具合候補）。旧の真似はせず、FWM_0009E で止める。
        if (isEmpty(loginId)) {
            throw new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
        }

        // 【変換元】MCM_MO_TANTOTableAdapter.Fill(..., UsernameCpCombobox.SelectedValue)
        Optional<TantoEntity> opt = tantoRepository.findByLoginId(loginId);

        if (opt.isEmpty()) {
            log.info("パスワード初期化 担当者が見つからない loginId={}", loginId);
            throw new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
        }

        TantoEntity entity = opt.get();
        // 【差分一覧 通番1084・79】旧は一覧（SYSTEMRIYO_FLG = 1 の担当者）からしか選べない。一覧に無い担当者を送られたときは、
        //   担当者が見つからないときと同じく FWM_0009E で止める（何も書かない）
        if (!SYSTEMRIYO_FLG_VALID.equals(entity.getSystemriyoFlg())) {
            log.warn("パスワード初期化 システム利用でない担当者 loginId={}", loginId);
            throw new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
        }
        LocalDateTime dbLastupdateDt = entity.getLastupdateDt();

        // 【差分一覧 通番266】旧の排他：ボタンを押した時点で読んだ値と、いまの値を比べる。
        //   旧は確認（MSG_0143G）を出している間にほかの人がその担当者を変えると、UPDATE が0件になり
        //   FWM_0009E で止まっていた（初期化しない）。
        if (!ExclusiveLockKey.matches(dbLastupdateDt, ExclusiveLockKey.parse(lockKey))) {
            log.info("パスワード初期化 排他競合検知（ボタン押下後に変更） loginId={}", loginId);
            throw new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
        }

        // 【差分一覧 通番1089】パスワードがすでに初期値のとき。
        //   旧は初期値を写しても値が変わらず、行が変わった行にならないため UPDATE を送らない
        //   （更新日・更新者は変わらない）。完了の MSG_0008G は出す（呼び出し側）。
        if (PASSWORD_INI.equals(entity.getPassword())) {
            log.info("パスワード初期化 すでに初期値のため更新しない loginId={}", loginId);
            return;
        }

        // 【変換元】PasswordTextBox.Text = McmConstant.PASSWORD_INI
        //          MyBase.UpdateAll(Me.Mcm0026uDataSet.MCM_MO_TANTO, "TANTO_ID")
        //   更新の条件にも LASTUPDATE_DT を入れ、比べてから書くまでの間の変更でも0件で止める。
        //   ※ entity は変更しない。変更すると Hibernate のダーティチェックにより
        //     排他条件を持たない UPDATE が二重に発行されてしまう（MCM0025U と同じ注意点）。
        int updated = tantoRepository.updatePasswordWithLock(
                entity.getTantoId(),
                PASSWORD_INI,
                ExclusiveLockKey.nextVersion(dbLastupdateDt),
                updatedBy,
                dbLastupdateDt);
        if (updated == 0) {
            log.info("パスワード初期化 排他競合検知（更新件数0件） loginId={}", loginId);
            throw new ExclusiveControlException(messageService.getMessage("FWM_0009E"));
        }

        log.info("パスワード初期化完了 loginId={}", loginId);
    }

    // ========== ユーティリティ ==========

    /**
     * BigDecimal ↔ Long 変換ヘルパー（プロジェクト規約）。
     * Entity PK が BigDecimal のため、Long値との変換に使用。
     */
    private BigDecimal longToBd(Long v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }

    private Long bdToLong(BigDecimal bd) {
        return bd == null ? null : bd.longValue();
    }

    /**
     * Null/空文字チェック。
     * 【変換元】CommonUtils.isEmpty() がCommon層に存在しない場合のローカル定義。
     * TODO: CommonUtils.isEmpty() が実装された場合はそちらに切り替えてください。
     */
    private static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }
}
