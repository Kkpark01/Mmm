package com.daifuku.mcm.service;

import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.entity.McmTkTenpuEntity;
import com.daifuku.mcm.exception.InputCheckException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.repository.Mcm1005uRepository;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.format.DateTimeFormatter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/** VB FileUpButton_Click: attachment persistence is independent of contract form edits. */
@Service
public class Mcm1005uAttachmentService {
    @Autowired private Mcm1005uRepository repository;
    @Autowired private Mcm1005uService contracts;
    @Autowired private Mcm2004uService permissions;
    @Value("${mcm.file.upload-path:/opt/mcm/upload}") private String uploadPath;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Mcm1005uAttachmentService.class);

    @Transactional(rollbackFor = Exception.class)
    public void delete(BigDecimal contractId, BigDecimal attachmentId, String user) {
        // 実ファイルを変更する前に、既存の権限・所属・承認状態を検査して契約をロックする。
        if (!contracts.canUpdate(user)) throw new McmBusinessException("権限がないため実行できません。");
        var contract = repository.lockKeiyaku(contractId);
        var row = find(contractId, attachmentId, user);
        if (java.util.Set.of("1", "2", "3").contains(String.valueOf(row.getShoninjotai())))
            throw new McmBusinessException("承認済みのファイルの為、削除できません。");
        if (contract == null || !contracts.canEditWithUnlock(contract))
            throw new McmBusinessException("現在の状態では削除できません。");
        contracts.checkAttachmentEditable(contract, row.getTkKikanId());
        Path target;
        try { target = resolvePathForDelete(row); }
        catch (IOException ex) { throw new McmBusinessException("添付ファイルを確認できません。管理者に確認してください。"); }
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            // 【VB準拠 通番1426】CPFileManager.DeleteFile は File.Delete を呼ぶ。File.Delete はファイルがなくても誤りにしないため、
            //   フォルダがあれば DB の行を消す。フォルダもなければ DirectoryNotFoundException で止まり、行は消さない。
            //   旧の文言は .NET の例外の文（パスを含む）のため再現せず、従来の文言で止める。
            Path parent = target.getParent();
            if (parent == null || !Files.isDirectory(parent))
                throw new McmBusinessException("添付資料の保存先を確認してください。");
            contracts.deleteTenpu(attachmentId, contractId, user);
            return;
        }
        Path backup;
        try { backup = Files.createTempFile(target.getParent(), ".mcm-delete-", ".bak"); }
        catch (IOException ex) { throw new McmBusinessException("添付ファイルを削除できませんでした。保存先の権限を確認してください。"); }
        try {
            Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
            // VBと同じくファイル削除が成功した場合だけDBの行を削除する。
            Files.delete(target);
        } catch (IOException ex) {
            cleanupDeleteBackup(backup);
            log.error("添付ファイル削除失敗: {}", attachmentId, ex);
            throw new McmBusinessException("添付ファイルを削除できませんでした。保存先の権限を確認してください。");
        }
        boolean synchronizedTransaction = TransactionSynchronizationManager.isSynchronizationActive();
        try {
            if (synchronizedTransaction) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        if (status == STATUS_COMMITTED) cleanupDeleteBackup(backup);
                        else restoreDeletedFile(target, backup);
                    }
                });
            }
            contracts.deleteTenpu(attachmentId, contractId, user);
            if (!synchronizedTransaction) cleanupDeleteBackup(backup);
        } catch (RuntimeException ex) {
            restoreDeletedFile(target, backup);
            throw ex;
        }
    }

    private static void cleanupDeleteBackup(Path backup) {
        try { Files.deleteIfExists(backup); }
        catch (IOException ex) { log.error("添付削除の一時バックアップ削除失敗: {}", backup, ex); }
    }

    private static void restoreDeletedFile(Path target, Path backup) {
        try {
            if (!Files.exists(backup)) return;
            // 他の処理で作成された同名ファイルを上書きしない。
            try { Files.copy(backup, target); }
            catch (FileAlreadyExistsException ex) {
                if (Files.mismatch(backup, target) != -1) throw ex;
            }
            cleanupDeleteBackup(backup);
        } catch (IOException ex) {
            // 復元に失敗した場合は復旧に必要なバックアップを残す。
            log.error("添付ファイル復元失敗。バックアップを保持: target={}, backup={}", target, backup, ex);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void add(BigDecimal contractId, BigDecimal periodId, MultipartFile file, String user) {
        add(contractId, periodId, file, user, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void add(BigDecimal contractId, BigDecimal periodId, MultipartFile file, String user, String inputKeiyakuNo) {
        if (!contracts.canUpdate(user)) throw new McmBusinessException("権限がないため実行できません。");
        var contract = repository.lockKeiyaku(contractId);
        if (!contracts.canEditWithUnlock(contract)) throw new InputCheckException("現在の状態では追加できません。");
        var period = repository.findKikanByKeiyakuId(contractId).stream()
                .filter(p -> p.getTkKikanId().compareTo(periodId) == 0).findFirst()
                .orElseThrow(() -> new InputCheckException("対象期間が見つかりません。画面を開き直してください。"));
        contracts.checkAttachmentEditable(contract, periodId);
        if (file == null || file.getOriginalFilename() == null || file.getOriginalFilename().isBlank())
            throw new InputCheckException("添付ファイルを選択してください。");
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > 180
                || name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*") || name.endsWith(".") || name.endsWith(" ")
                || name.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?"))
            throw new InputCheckException("ファイル名を変更して添付してください。");
        if (repository.findTenpuByKikanId(periodId).stream().anyMatch(a -> name.equalsIgnoreCase(a.getTenpufileNk())))
            throw new InputCheckException("同一名のファイルが既にアップロードされている為、ファイル追加することは出来ません。");
        Path root = Paths.get(uploadPath).toAbsolutePath().normalize();
        // VB FileUpButton_Click: 契約ID_取引先名 / 期間ID_期間開始日 / 契約No_元ファイル名。
        // 名称はVBの1003U引継ぎ元ビュー、開始日は対象契約に所属する指定期間から取得する。
        if (period.getKaisiDt() == null || period.getKaisiDt().getYear() < 1
                || period.getKaisiDt().getYear() > 9999)
            throw new InputCheckException("契約期間の開始日を確認してください。");
        // 【VB準拠 通番319】FileUpButton_Click：取引先名・契約NOが取れなければ McmConstant.NAME_NONE（"NONE"）を使う。
        //   契約NOは「契約NO_ファイル名」の先頭に付くだけのため単独では確かめず、つないだ保存ファイル名で確かめる
        //   （末尾の空白・「.」は名前の途中になる。「\」「/」は旧もフォルダが見つからず止まる）。
        String supplierName = repository.findAttachmentSupplierName(contractId);
        String supplier = pathElement(supplierName == null || supplierName.isEmpty() ? NAME_NONE : supplierName, "取引先名");
        // 【VB準拠】Mcm1005uTabControl.vb:1727-1741 画面入力中の契約NO（未保存値含む）を優先し、空なら NAME_NONE
        String rawContractNo = inputKeiyakuNo != null ? inputKeiyakuNo : contract.getKeiyakuNo();
        String contractNo = rawContractNo == null || rawContractNo.isEmpty() ? NAME_NONE : rawContractNo;
        String contractFolder = pathElement(idText(contractId, "取引先契約ID") + "_" + supplier, "契約フォルダ名");
        String periodFolder = idText(periodId, "取引先契約期間ID") + "_"
                + period.getKaisiDt().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String storedName = pathElement(contractNo + "_" + name, "保存ファイル名");
        Path directory = root.resolve("取引先").resolve(contractFolder).resolve(periodFolder);
        Path target = directory.resolve(storedName);
        boolean created = false;
        try {
            Files.createDirectories(directory);
            if (!directory.toRealPath().startsWith(root.toRealPath())) throw new IOException("Attachment directory escapes upload root");
            // 同名の実ファイルも上書きしない。作成に成功したファイルだけを取消対象にする。
            try (var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                created = true;
                try (var input = file.getInputStream()) { input.transferTo(output); }
            }
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) discard(target, directory);
                    }
                });
            }
            var row = new McmTkTenpuEntity();
            row.setTkTenpuId(repository.nextTenpuId()); row.setTkKikanId(periodId);
            row.setTenpufileNk(name); row.setDirectory(target.toString());
            row.setShoninjotai(McmConstants.SHONINJOTAI_SAKUSEICHU_CD);
            repository.insertTenpu(row, user);
        } catch (FileAlreadyExistsException ex) {
            throw new InputCheckException("同一名のファイルが保存先に存在する為、ファイル追加することは出来ません。");
        } catch (IOException ex) {
            if (created) discard(target, directory);
            log.error("添付ファイル保存失敗", ex);
            throw new McmBusinessException("添付ファイルを保存できませんでした。保存先を確認してください。");
        } catch (RuntimeException ex) {
            if (created) discard(target, directory);
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public McmTkTenpuEntity find(BigDecimal contractId, BigDecimal attachmentId, String user) {
        if (!java.util.Set.of("1", "2").contains(String.valueOf(permissions.getAuthority(user, "MCM1005U"))))
            throw new McmBusinessException("権限がないため実行できません。");
        return repository.findKikanByKeiyakuId(contractId).stream()
                .flatMap(p -> repository.findTenpuByKikanId(p.getTkKikanId()).stream())
                .filter(a -> a.getTkTenpuId().compareTo(attachmentId) == 0).findFirst()
                .orElseThrow(() -> new InputCheckException("添付資料が見つかりません。"));
    }

    /** CPMessage.xml MSG_0109E */
    public static final String MSG_0109E = "該当ファイルが存在しません。";

    public Path file(McmTkTenpuEntity row) throws IOException {
        // 【VB準拠 通番1425】旧 CellContentClick は Dir(DIRECTORY) が空ならMSG_0109E。保存先のフォルダが無いときも同じ。
        if (row.getDirectory() == null || row.getDirectory().isBlank()) throw new InputCheckException(MSG_0109E);
        Path rawRoot = Paths.get(uploadPath).toAbsolutePath().normalize();
        Path root = Files.exists(rawRoot) ? rawRoot.toRealPath() : rawRoot;
        // VB DIRECTORY contains the full file path, not just its parent directory.
        Path path = Paths.get(row.getDirectory()).toAbsolutePath().normalize();
        if (!path.startsWith(root)) throw new InputCheckException("添付資料の保存先を確認してください。");
        if (!Files.isRegularFile(path)) throw new InputCheckException(MSG_0109E);
        if (!path.toRealPath().startsWith(root))
            throw new InputCheckException("添付資料の保存先を確認してください。");
        return path;
    }

    private Path resolvePathForDelete(McmTkTenpuEntity row) throws IOException {
        Path rawRoot = Paths.get(uploadPath).toAbsolutePath().normalize();
        Path root = Files.exists(rawRoot) ? rawRoot.toRealPath() : rawRoot;
        if (row.getDirectory() == null || row.getDirectory().isBlank()) {
            throw new InputCheckException("添付資料の保存先を確認してください。");
        }
        Path path = Paths.get(row.getDirectory()).toAbsolutePath().normalize();
        if (!path.startsWith(root)) {
            throw new InputCheckException("添付資料の保存先を確認してください。");
        }
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(path) || !path.toRealPath().startsWith(root)) {
                throw new InputCheckException("添付資料の保存先を確認してください。");
            }
        } else {
            Path parent = path.getParent();
            if (parent != null && Files.exists(parent) && !parent.toRealPath().startsWith(root)) {
                throw new InputCheckException("添付資料の保存先を確認してください。");
            }
        }
        return path;
    }

    private static String idText(BigDecimal value, String label) {
        try {
            if (value == null || value.signum() <= 0) throw new ArithmeticException();
            return value.toBigIntegerExact().toString();
        } catch (ArithmeticException ex) {
            throw new InputCheckException(label + "を確認してください。");
        }
    }

    /** McmConstant.NAME_NONE（旧 20_COMMON\McmConstant.vb） */
    private static final String NAME_NONE = "NONE";

    private static String pathElement(String value, String label) {
        // 使用不可文字を勝手に置換するとVBの名称と変わるため、案内して中止する。
        if (value == null || value.isBlank() || value.length() > 255
                || value.matches("(?s).*[\\\\/:*?\"<>|\\p{Cntrl}].*") || value.endsWith(".") || value.endsWith(" ")
                || value.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?"))
            throw new InputCheckException(label + "を保存先に使用できません。登録内容を確認してください。");
        return value;
    }

    private static void discard(Path target, Path directory) {
        try {
            Files.deleteIfExists(target);
            // 複数添付が同じ期間フォルダを使用する。別の添付があるフォルダは残す。
            try { Files.deleteIfExists(directory); }
            catch (DirectoryNotEmptyException ignored) { /* 他の添付を維持する。 */ }
        } catch (IOException ex) { log.error("アップロード取消時のファイル削除失敗: {}", target, ex); }
    }
}
