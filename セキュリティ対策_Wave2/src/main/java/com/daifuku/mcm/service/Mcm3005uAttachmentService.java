package com.daifuku.mcm.service;

import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.InputCheckException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm3005uForm.TenpuRowForm;
import com.daifuku.mcm.repository.Mcm3005uRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 【変換元】Mcm3005uScreen.vb FileUpdateButton_Click / FileDelButton_Click / CellContentClick
 * MCM3005U 作業予定の添付ファイル（MCM_MO_TENPU）の追加・削除・参照を行うサービス。
 *
 * VB版はクライアントPCのファイルを共有フォルダ「作業予定\登録ID」へコピーし、
 * DIRECTORY 列にファイルのフルパスを保持していた。Web版も同じく
 * mcm.file.upload-path 配下の 作業予定\登録ID\元のファイル名 に保存し、そのフルパスを DIRECTORY に保持する
 * （【変換元】McmFileUploadUtility.FileUploadSagyoYotei → CPFileManager.CopyFile。中間フォルダは作らない）。
 */
@Service
public class Mcm3005uAttachmentService {

    private static final Logger log = LoggerFactory.getLogger(Mcm3005uAttachmentService.class);

    /** MSG_0138E */
    public static final String MSG_DUPLICATE = "同一名のファイルが既にアップロードされている為、ファイル追加することは出来ません。";
    /** MSG_0109E */
    public static final String MSG_NOT_FOUND = "該当ファイルが存在しません。";
    /** アップロードファイル未選択 */
    public static final String MSG_NOT_SELECTED = "添付ファイルを選択してください。";
    /** ファイル名がWindows上で保存できない */
    public static final String MSG_BAD_NAME = "ファイル名を変更して添付してください。";
    /** 保存失敗 */
    public static final String MSG_SAVE_FAILED = "添付ファイルを保存できませんでした。保存先を確認してください。";
    /** 保存先がアップロードルート外（VB版の共有フォルダパス等） */
    public static final String MSG_OUTSIDE_ROOT = "添付資料の保存先を確認してください。";
    /** 保存先のルートがない（【変換元】CPFileManager.CreateFolder のメッセージ） */
    public static final String MSG_ROOT_MISSING = "作成元のフォルダが存在しません。";
    /** 削除するファイルの保存先のフォルダがない（旧は OS の例外のメッセージ。DirectoryNotFoundException） */
    public static final String MSG_FOLDER_MISSING = "ファイルの保存先のフォルダが見つかりません。ファイルを削除できません。";

    /** 【変換元】app.config FileUploadFolder3 = 作業予定 */
    private static final String FOLDER = "作業予定";
    /**
     * ファイル名の長さの上限（文字数）。Windows のファイル名の上限（255 文字）に合わせる。
     * 【変換元】VB 版は名前の長さを制限しない（コピー先の Windows の上限まで）。差分一覧 通番 2194。
     */
    private static final int MAX_NAME_LENGTH = 255;
    /** DIRECTORY（保存先のフルパス）・TENPUFILE_NK は NVARCHAR(2000)（2026/12/22 に SYSDEV で確認）。パスの文字数がこれを超える場合は保存しない。 */
    private static final int MAX_DIRECTORY_LENGTH = 2000;

    @Autowired
    private Mcm3005uRepository repository;

    @Value("${mcm.file.upload-path:/opt/mcm/upload}")
    private String uploadPath;

    /**
     * 添付ファイルを追加する。
     * 【変換元】FileUpdateButton_Click（同名チェック MSG_0138E → アップロード → MCM_MO_TENPU 追加 → MSG_0072）
     *
     * @param torokuId  登録ID
     * @param file      アップロードファイル
     * @param loginUser 作成者・更新者に登録する担当者名
     * @return 追加した添付行
     */
    @Transactional(rollbackFor = Exception.class)
    public TenpuRowForm add(BigDecimal torokuId, MultipartFile file, String loginUser) {
        // 親の作業予定が他ユーザに削除されていないことをロック下で確認する。
        if (repository.lockAndGetLastupdate(torokuId).isEmpty()) {
            throw new ExclusiveControlException(Mcm3005uService.MSG_STALE);
        }
        // 【変換元】差分一覧 通番 2194：0 バイトのファイルも添付できる（VB 版はファイルが選ばれていないときだけ断る）。
        // MultipartFile.isEmpty() は「ファイル未選択」と「0 バイト」の両方で true になるため、名前が無いときだけ未選択とする。
        if (file == null || (file.isEmpty()
                && (file.getOriginalFilename() == null || file.getOriginalFilename().isEmpty()))) {
            throw new InputCheckException(MSG_NOT_SELECTED);
        }
        String name = baseName(file.getOriginalFilename());
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH
                || name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*") || name.endsWith(".") || name.endsWith(" ")
                || name.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?")) {
            throw new InputCheckException(MSG_BAD_NAME);
        }
        if (repository.existsTenpuName(torokuId, name)) {
            throw new InputCheckException(MSG_DUPLICATE);
        }
        Path root = Paths.get(uploadPath).toAbsolutePath().normalize();
        // 【変換元】差分一覧 通番 2203：CPFileManager.CreateFolder は、保存先のルート（FileUploadRootPath）がなければ
        // 「作成元のフォルダが存在しません。」で止まる（ルートは作らない）。ルートの下の「作業予定」と登録 ID のフォルダは作る。
        if (!Files.isDirectory(root)) {
            log.error("添付の保存先のルートがありません: {}", root);
            throw new McmBusinessException(MSG_ROOT_MISSING);
        }
        // 【変換元】CPFileManager.CreateFolder(作業予定, 登録ID) → 作業予定\登録ID 直下に保存する
        Path directory = registeredFolder(root, torokuId);
        Path target = directory.resolve(name);
        if (target.toString().length() > MAX_DIRECTORY_LENGTH) {
            // DIRECTORY 列（NVARCHAR(2000)）に収まらない長さ
            throw new InputCheckException(MSG_BAD_NAME);
        }
        Path temp = null;
        BackupState state = new BackupState();
        try {
            Files.createDirectories(directory);
            Path rootReal = root.toRealPath();
            if (!directory.toRealPath().startsWith(rootReal)) {
                throw new IOException("添付保存先がアップロードルート外です: " + directory);
            }
            if (Files.isSymbolicLink(target)) {
                throw new IOException("シンボリックリンクは上書きできません: " + target);
            }
            if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("添付保存先と同名のフォルダが存在します: " + target);
            }
            boolean targetExists = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            if (targetExists && !target.toRealPath().startsWith(rootReal)) {
                throw new IOException("添付保存先がアップロードルート外です: " + target);
            }

            // 【MCM3005U #4】まず一時ファイルへ書き込み、既存ファイルを直接破壊しないようにする。
            temp = Files.createTempFile(directory, ".mcm3005-", ".tmp");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }

            // 【変換元】File.Copy(from, to, True)：同名ファイルは上書きする。
            // 既存ファイルがある場合は退避バックアップし、ロールバック時に復元、コミット後に削除する。
            if (targetExists) {
                Path backup = Files.createTempFile(directory, ".mcm3005-bak-", ".bak");
                try {
                    Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                } catch (IOException | RuntimeException ex) {
                    discard(backup);
                    throw ex;
                }
                state.backup = backup;
            }

            try {
                moveWithAtomicFallback(temp, target);
                state.replaced = true;
            } catch (IOException | RuntimeException ex) {
                if (state.backup != null) {
                    if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                        state.replaced = true;
                        state.restoreOrDiscard(target);
                    } else {
                        state.commitCleanup();
                    }
                }
                throw ex;
            }

            registerRollbackCleanup(target, state);
            TenpuRowForm row = new TenpuRowForm();
            row.setTenpuId(repository.nextTenpuId());
            row.setTorokuId(torokuId);
            row.setTenpufileNk(name);
            row.setDirectory(target.toString());
            row.setBiko("");
            repository.insertTenpu(row, loginUser);
            // 画面側で後続の備考更新を行う際の排他判定用に、登録直後の値を取得し直す。
            repository.findTenpu(torokuId, row.getTenpuId())
                .ifPresent(saved -> row.setLastupdateDtValue(saved.getLastupdateDtValue()));
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                state.commitCleanup();
            }
            return row;
        } catch (IOException ex) {
            state.restoreOrDiscard(target);
            log.error("作業予定添付ファイルの保存に失敗しました: torokuId={}", torokuId, ex);
            throw new McmBusinessException(MSG_SAVE_FAILED, ex);
        } catch (RuntimeException ex) {
            state.restoreOrDiscard(target);
            throw ex;
        } finally {
            if (temp != null) {
                discard(temp);
            }
        }
    }

    /**
     * 添付ファイルを削除する。
     * 【変換元】FileDelButton_Click（MCM_MO_TENPU 行削除 + McmFileUploadUtility.DeleteFile → MSG_0073）
     * 物理ファイルはDB削除のコミット後に削除する（ロールバック時にファイルだけ消えるのを防ぐため）。
     *
     * 【変換元】差分一覧 通番 2199：物理ファイルを削除できなかったとき（使用中・権限など）は、
     * 戻り値の {@link FileDeletion#isFailed()} が true になる。呼び出し元が利用者へ伝える
     * （VB 版は DeleteFile が例外のメッセージを表示する）。結果は、トランザクションのコミット後に確定する。
     *
     * @param torokuId 登録ID
     * @param tenpuId  添付ID
     * @return 物理ファイルの削除結果（トランザクション内から呼ばれた場合は、外側のコミット後に確定する）
     */
    @Transactional(rollbackFor = Exception.class)
    public FileDeletion delete(BigDecimal torokuId, BigDecimal tenpuId) {
        if (repository.lockTenpuAndGetLastupdate(torokuId, tenpuId).isEmpty()) {
            throw new ExclusiveControlException(Mcm3005uService.MSG_STALE);
        }
        TenpuRowForm row = repository.findTenpu(torokuId, tenpuId)
            .orElseThrow(() -> new ExclusiveControlException(Mcm3005uService.MSG_STALE));
        if (repository.deleteTenpu(torokuId, tenpuId) != 1) {
            throw new ExclusiveControlException(Mcm3005uService.MSG_STALE);
        }
        FileDeletion deletion = new FileDeletion();
        Path file = insideRoot(row.getDirectory());
        // 【変換元】差分一覧 通番 2200：File.Delete は、ファイルがなくてもフォルダがあればエラーにならないが、
        // フォルダがないと例外（DirectoryNotFoundException）になり、メッセージを出して、行は消えない（DB を更新しない）。
        // フォルダがないときは、DB の行を消す前に止める（例外でトランザクション全体を取り消す）。
        if (file != null && (file.getParent() == null || !Files.isDirectory(file.getParent()))) {
            log.warn("添付の保存先のフォルダがないため削除しません: tenpuId={}", tenpuId);
            throw new McmBusinessException(MSG_FOLDER_MISSING);
        }
        if (file == null) {
            // VB版の共有フォルダ等、アップロードルート外のパスはWebサーバから削除しない（任意パス削除の防止）。
            log.warn("アップロードルート外の添付のため物理ファイルは削除しません: tenpuId={}", tenpuId);
            return deletion;
        }
        Runnable cleanup = () -> {
            try {
                // 【変換元】McmFileUploadUtility.DeleteFile：ファイルのみ削除し、登録IDフォルダは残す
                Files.deleteIfExists(file);
                // 修正前の形式（作業予定\登録ID\(UUID)\ファイル名）で保存された添付は、空になった UUID フォルダのみ片付ける
                Path parent = file.getParent();
                Path folder = registeredFolder(Paths.get(uploadPath).toAbsolutePath().normalize(), torokuId);
                if (parent != null && !parent.equals(folder) && folder.equals(parent.getParent())) {
                    try {
                        Files.deleteIfExists(parent);
                    } catch (IOException ex) {
                        log.debug("添付フォルダが空でないため残します: {}", parent);
                    }
                }
            } catch (IOException | RuntimeException ex) {
                // 【変換元】差分一覧 通番 2199：失敗を記録し、呼び出し元が利用者へ伝える
                deletion.failed = true;
                log.error("添付削除後の物理ファイル削除に失敗しました: tenpuId={}", tenpuId, ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.run();
                }
            });
        } else {
            cleanup.run();
        }
        return deletion;
    }

    /** 物理ファイルの削除結果。失敗したとき（使用中・権限など）は failed が true になる。 */
    public static final class FileDeletion {
        private volatile boolean failed;

        public boolean isFailed() {
            return failed;
        }
    }

    /**
     * 添付ファイルの実体を取得する（ファイル名リンク押下時）。
     * 【変換元】MCM_MO_TENPUCPDataGridView_CellContentClick（存在しない場合 MSG_0109E）
     *
     * @param torokuId 登録ID
     * @param tenpuId  添付ID
     * @return 添付行と実ファイルパス
     * @throws McmBusinessException ファイルが存在しない・保存先がアップロードルート外の場合
     */
    @Transactional(readOnly = true)
    public AttachmentFile resolve(BigDecimal torokuId, BigDecimal tenpuId) {
        TenpuRowForm row = repository.findTenpu(torokuId, tenpuId)
            .orElseThrow(() -> new McmBusinessException(MSG_NOT_FOUND));
        Path path = insideRoot(row.getDirectory());
        if (path == null) {
            throw new McmBusinessException(MSG_OUTSIDE_ROOT);
        }
        if (!Files.isRegularFile(path)) {
            throw new McmBusinessException(MSG_NOT_FOUND);
        }
        return new AttachmentFile(row, path);
    }

    /** 添付行と実ファイルの組。 */
    public record AttachmentFile(TenpuRowForm row, Path path) { }

    /** DIRECTORY（ファイルのフルパス）がアップロードルート配下なら正規化したパスを返す。 */
    private Path insideRoot(String directory) {
        if (directory == null || directory.isBlank()) {
            return null;
        }
        try {
            Path root = Paths.get(uploadPath).toAbsolutePath().normalize();
            Path path = Paths.get(directory).toAbsolutePath().normalize();
            if (!path.startsWith(root)) {
                return null;
            }
            // シンボリックリンク経由でルート外を指していないか、実在する場合は実パスでも確認する。
            if (Files.exists(path) && !path.toRealPath().startsWith(root.toRealPath())) {
                return null;
            }
            return path;
        } catch (IOException | RuntimeException ex) {
            log.warn("添付保存先を解決できません: {}", directory, ex);
            return null;
        }
    }

    /** ブラウザによってはフルパスが送られるため、ファイル名部分だけを取り出す。 */
    private static String baseName(String original) {
        if (original == null) {
            return "";
        }
        String name = original.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        return (slash >= 0 ? name.substring(slash + 1) : name).trim();
    }

    /** 添付の保存先フォルダ（アップロードルート\作業予定\登録ID）。 */
    private static Path registeredFolder(Path root, BigDecimal torokuId) {
        return root.resolve(FOLDER).resolve(torokuId.toPlainString());
    }

    private static void registerRollbackCleanup(Path target, BackupState state) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    state.commitCleanup();
                } else {
                    state.restoreOrDiscard(target);
                }
            }
        });
    }

    /** ATOMIC_MOVE 非対応 FS へフォールバックして置換する。 */
    static void moveWithAtomicFallback(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            log.debug("ATOMIC_MOVE 非対応のため通常の REPLACE_EXISTING で置換します: {} -> {}", source, target);
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 既存ファイルの退避バックアップと、コミット／ロールバック時の後処理を一度だけ実行するための状態保持。 */
    static final class BackupState {
        Path backup;
        boolean replaced;
        private boolean restored;

        synchronized void restoreOrDiscard(Path target) {
            if (restored || !replaced) {
                return;
            }
            restored = true;
            if (backup != null) {
                if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
                    try {
                        moveWithAtomicFallback(backup, target);
                    } catch (IOException ex) {
                        log.error("アップロード取消時の既存ファイル復元に失敗しました: backup={}, target={}", backup, target, ex);
                    }
                }
            } else {
                discard(target);
            }
        }

        synchronized void commitCleanup() {
            if (backup != null) {
                try {
                    Files.deleteIfExists(backup);
                    backup = null;
                } catch (IOException ex) {
                    log.error("アップロード完了後の退避バックアップ削除に失敗しました: backup={}", backup, ex);
                }
            }
        }
    }

    /** 今回保存したファイルのみ削除する。登録IDフォルダは他の添付と共有するため残す（VB版も削除しない）。 */
    private static void discard(Path target) {
        try {
            Files.deleteIfExists(target);
        } catch (IOException ex) {
            log.error("アップロード取消時のファイル削除に失敗しました: {}", target, ex);
        }
    }
}
