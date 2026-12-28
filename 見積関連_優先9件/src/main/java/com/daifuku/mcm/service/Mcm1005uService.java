/**
 * 【変換元】Mcm1005uScreen.vb / Mcm1005uTabControl.vb
 * 【説明】取引先契約内容（MCM1005U）サービスクラス
 *
 * 元イベント対応:
 *   Mcm1005uScreen_Load / SearchUpdate / SearchInsert → load()
 *   UpdateButton_Click / UpdButton()                  → save()
 *   SinseiButton_Click                                → sinsei()
 */
package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.McmConstants;
import com.daifuku.mcm.entity.McmTkKeiyakuEntity;
import com.daifuku.mcm.entity.McmTkKikanEntity;
import com.daifuku.mcm.entity.McmTkSiharaiEntity;
import com.daifuku.mcm.entity.McmTkTenkenEntity;
import com.daifuku.mcm.entity.McmTkTenpuEntity;
import com.daifuku.mcm.exception.DataNotChangedException;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.exception.InputCheckException;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.form.Mcm1006uForm;
import com.daifuku.mcm.repository.Mcm1005uRepository;

@Service
public class Mcm1005uService {
    // VBの各DataTable_Item.xmlのVALUE。保存用コードは変換せず表示用のコピーに設定する。
    private static final Map<String, String> INSPECTION_LABELS = Map.of("0", "点検なし", "1", "点検あり");
    private static final Map<String, String> MAINTENANCE_METHOD_LABELS = Map.of(
            "F", "ｵﾝｻｲﾄ", "S", "ｾﾝﾄﾞﾊﾞｯｸ", "C", "ｺﾝﾃｯｸ製品",
            "H", "持ち帰り", "I", "ｽﾎﾟｯﾄ", "T", "TEL対応");
    private static final Map<String, String> SERVICE_TYPE_LABELS = Map.of(
            "1", "1：維持保守", "2", "2：出張修理", "3", "3：持込修理",
            "4", "4：引取修理", "5", "5：ﾌﾟﾘﾝﾀ出張修理", "6", "6：ｿﾌﾄｻﾎﾟｰﾄｻｰﾋﾞｽ");

    /** VBの契約時間SQLと同じ書式。IDを時間数として表示しない。 */
    public Map<String, String> maintenanceTimeLabels() {
        Map<String, String> labels = new HashMap<>();
        for (var row : repository.findMaintenanceTimes()) {
            String category = displayCode(row.get("HOSYU_KBN"));
            String label = displayCode(row.get("HOSYUJIKAN_DT")) + "H"
                    + (category.isEmpty() ? "" : "(" + category + ")")
                    + " " + weekdayLabel(row.get("KAISIYOBI")) + "～" + weekdayLabel(row.get("SYURYOYOBI"))
                    + " " + displayCode(row.get("KAISIJIKAN_DT")) + "～" + displayCode(row.get("SYURYOJIKAN_DT"));
            if (row.get("REIGAIYOBI") != null) {
                label += " (" + weekdayLabel(row.get("REIGAIYOBI")) + " "
                        + displayCode(row.get("REIGAIKAISIJIKAN_DT")) + "～"
                        + displayCode(row.get("REIGAISYURYOJIKAN_DT")) + ")";
            }
            labels.put(displayCode(row.get("TORIHOSYUJIKAN_ID")), label);
        }
        return labels;
    }

    public List<Map<String, Object>> equipmentDisplay(List<Map<String, Object>> rows, Map<String, String> timeLabels) {
        List<Map<String, Object>> display = new ArrayList<>();
        for (var row : rows) {
            Map<String, Object> copy = new HashMap<>(row);
            copy.put("TORIHOSYUJIKAN_LABEL", equipmentLabel(timeLabels, row.get("TORIHOSYUJIKAN_ID")));
            copy.put("TENKENUMU_LABEL", equipmentLabel(INSPECTION_LABELS, row.get("TENKENUMU")));
            copy.put("HOSYUHOHO_LABEL", equipmentLabel(MAINTENANCE_METHOD_LABELS, row.get("HOSYUHOHO")));
            copy.put("SERVICEKEITAI_LABEL", equipmentLabel(SERVICE_TYPE_LABELS, row.get("SERVICEKEITAI")));
            display.add(copy);
        }
        return display;
    }

    private static String equipmentLabel(Map<String, String> labels, Object value) {
        String code = displayCode(value);
        // 未定義値は隠さず原値を残し、未設定は空欄にする。
        return labels.getOrDefault(code, code);
    }

    private static String displayCode(Object value) {
        if (value == null) return "";
        if (value instanceof Number) return new BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
        return value.toString().trim();
    }

    private static String weekdayLabel(Object value) {
        return switch (displayCode(value)) {
            case "1" -> "日"; case "2" -> "月"; case "3" -> "火"; case "4" -> "水";
            case "5" -> "木"; case "6" -> "金"; case "7" -> "土"; default -> "";
        };
    }

    /** Server-owned, unsaved selection. Negative IDs exist only in this preview. */
    @Autowired
    private com.daifuku.mcm.common.TantoNameResolver tantoNames;

    /** 表示情報を別に作り、排他判定・登録に用いるEntityの原値は保持する。 */
    public Map<String, Map<String, String>> auditDisplay(McmTkKeiyakuEntity contract,
            List<McmTkTenkenEntity> inspections) {
        List<String> ids = new ArrayList<>();
        ids.add(contract.getCreatedBy()); ids.add(contract.getLastupdateBy());
        for (var row : inspections) { ids.add(row.getCreatedBy()); ids.add(row.getLastupdateBy()); }
        Map<String, String> names = tantoNames.resolveAll(ids);
        Map<String, Map<String, String>> result = new java.util.HashMap<>();
        result.put("contract", auditValues(contract.getCreatedDt(), contract.getCreatedBy(), contract.getLastupdateDt(), contract.getLastupdateBy(), names));
        for (var row : inspections)
            result.put("tenken_" + row.getTkTenkenId(), auditValues(row.getCreatedDt(), row.getCreatedBy(), row.getLastupdateDt(), row.getLastupdateBy(), names));
        return result;
    }

    private Map<String, String> auditValues(LocalDateTime created, String creator, LocalDateTime updated,
            String updater, Map<String, String> names) {
        String c = creator == null ? "" : creator.trim(), u = updater == null ? "" : updater.trim();
        return Map.of("createdDt", com.daifuku.mcm.common.DateUtils.formatDateTimeMinutes(created),
                "lastupdateDt", com.daifuku.mcm.common.DateUtils.formatDateTimeMinutes(updated),
                "createdBy", names.getOrDefault(c,c), "lastupdateBy", names.getOrDefault(u,u));
    }

    public Map<String,Map<String,String>> periodAuditDisplay(List<McmTkKikanEntity> periods) {
        List<String> ids = new ArrayList<>();
        for(var period:periods){ids.add(period.getCreatedBy());ids.add(period.getLastupdateBy());}
        Map<String,String> names=tantoNames.resolveAll(ids);
        Map<String,Map<String,String>> result=new HashMap<>();
        for(var period:periods) result.put(period.getTkKikanId().toString(), auditValues(period.getCreatedDt(),period.getCreatedBy(),period.getLastupdateDt(),period.getLastupdateBy(),names));
        return result;
    }

    public Map<String,String> maintenanceCompanies(BigDecimal periodId, SelectionDraft draft) {
        boolean quote = periodId.signum() < 0;
        Map<String,String> choices = new java.util.LinkedHashMap<>();
        // 【VB準拠 通番1523】選定に単価の行がない（チェックした単価の行がない）とき、旧の MCM1006U2 は値のない要素1つの配列を返し、
        //   McmHoshugaishaDataTable2 の条件（CPDBUtility.GetReplaceString）ごと外れるため、見積の単価の行に結び付くすべての保守会社を出す。
        if (quote && draft != null && draft.selection().getTmKikanIds().isEmpty()) {
            for (var row : repository.findMaintenanceCompanies(null, true))
                choices.put(uiId(toBD(row.get("HOSHUGAISHA_ID"))), str(row.get("HOSHUGAISHA_NK")));
            return choices;
        }
        BigDecimal source = quote && draft != null && !draft.selection().getTmKikanIds().isEmpty()
            ? draft.selection().getTmKikanIds().get(0) : periodId;
        if (source.signum() > 0) for (var row : repository.findMaintenanceCompanies(source, quote))
            choices.put(uiId(toBD(row.get("HOSHUGAISHA_ID"))), str(row.get("HOSHUGAISHA_NK")));
        return choices;
    }

    /** VB Settings.ShinseiKisanDt。配備先の設定が異なる場合は上書き可能。 */
    @org.springframework.beans.factory.annotation.Value("${mcm.contract.application-start-date:2009-05-01}")
    private String applicationStartDate = "2009-05-01";

    public int initialPeriodIndex(List<McmTkKikanEntity> periods) {
        // 【VB準拠 通番309】VB実挙動（ループ内SelectTabでSelectedIndexChangedが上書き）どおり最後の期間タブを選択する
        return Math.max(0, periods.size() - 1);
    }

    public String periodLabel(McmTkKikanEntity period, List<McmTkTenpuEntity> files) {
        return periodLabel(period, files, false);
    }

    public String periodLabel(McmTkKikanEntity period, List<McmTkTenpuEntity> files, boolean dropUnappliedMark) {
        String label = reportDate(period.getKaisiDt());
        if (period.getTkKikanId().signum() < 0) return label;
        if (period.getYukoFlg() != null && period.getYukoFlg().compareTo(BigDecimal.ONE) == 0) return label + "*";
        if (period.getYukoFlg() != null && period.getYukoFlg().signum() < 0) return label + "(申請中)";
        if (!dropUnappliedMark && period.getYukoFlg() != null && period.getYukoFlg().signum() == 0 && period.getKaisiDt() != null
                && !period.getKaisiDt().toLocalDate().isBefore(java.time.LocalDate.parse(applicationStartDate))
                && files.stream().noneMatch(f -> java.util.Set.of("1", "2", "3").contains(String.valueOf(f.getShoninjotai())))) return label + "(未)";
        return label;
    }

    /** MSG_0076E（CPMessage.xml）。変更摘要開始日が適用期間の範囲外のとき。 */
    private static final String MSG_0076_CHANGE_START_RANGE = "{0}から{1}の間の日付を設定してください。";
    private static final java.time.format.DateTimeFormatter MSG_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd");

    /** VB変更摘要日の範囲。未来のタブは一つ前の有効期間を基準にする。 */
    public void validateChangeStart(McmTkKikanEntity period, List<McmTkKikanEntity> periods, java.time.LocalDate start) {
        var lower = period;
        boolean future = period.getKaisiDt().toLocalDate().isAfter(java.time.LocalDate.now());
        if (future) {
            lower = null;
            for (var p : periods) {
                if (sameId(p.getTkKikanId(), period.getTkKikanId())) break;
                if (p.getYukoFlg() != null && p.getYukoFlg().signum() == 0) lower = p;
            }
        }
        if (lower != null && (start.isBefore(lower.getKaisiDt().toLocalDate()) || start.isAfter(lower.getSyuryoDt().toLocalDate().plusDays(1))))
            // MSG_0076E「{0}から{1}の間の日付を設定してください。」（{0}=適用期間の開始日、{1}=終了日の翌日。yyyy/MM/dd）
            throw new InputCheckException(MSG_0076_CHANGE_START_RANGE
                    .replace("{0}", lower.getKaisiDt().toLocalDate().format(MSG_DATE_FMT))
                    .replace("{1}", lower.getSyuryoDt().toLocalDate().plusDays(1).format(MSG_DATE_FMT)));
    }

    public record SelectionDraft(String token, String user, Mcm1006uForm selection,
            List<McmTkKikanEntity> periods, List<Map<String,Object>> data, BigDecimal periodId) { }
    public record SavedSelection(BigDecimal contractId, BigDecimal periodId,
            Map<String,String> periodIds, Map<String,String> inspectionIds) { }
    private static String uiId(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }

    private static void requireSameIds(List<BigDecimal> expected, List<BigDecimal> actual) {
        var left = new java.util.TreeSet<BigDecimal>(); var right = new java.util.TreeSet<BigDecimal>();
        if (expected.stream().anyMatch(java.util.Objects::isNull) || actual.stream().anyMatch(java.util.Objects::isNull)) throw conflict();
        left.addAll(expected); right.addAll(actual);
        if (left.size() != expected.size() || right.size() != actual.size() || !left.equals(right)) throw conflict();
    }

    /** Selection, form values and optional application are committed together, only on POST save. */
    @Transactional(rollbackFor = Exception.class)
    @SuppressWarnings("unchecked")
    public SavedSelection saveSelection(SelectionDraft draft, McmTkKeiyakuEntity submitted,
            List<McmTkKikanEntity> periodInputs, List<McmTkTenkenEntity> inspectionInputs,
            List<McmTkSiharaiEntity> paymentInputs, List<Boolean[]> months,
            BigDecimal selectedId, String operation, String user) {
        if (draft == null || !draft.user().equals(user) || !canUpdate(user)) throw conflict();
        var selection = copySelection(draft.selection());
        boolean fresh = selection.getTkKeiyakuId() == null;
        if (!sameId(submitted.getTkKeiyakuId(), fresh ? BigDecimal.ZERO : selection.getTkKeiyakuId())) throw conflict();
        requireSameIds(draft.periods().stream().map(McmTkKikanEntity::getTkKikanId).toList(), periodInputs.stream().map(McmTkKikanEntity::getTkKikanId).toList());
        List<McmTkTenkenEntity> expectedInspections = new ArrayList<>();
        List<McmTkSiharaiEntity> expectedPayments = new ArrayList<>();
        for (var data : draft.data()) {
            expectedInspections.addAll((List<McmTkTenkenEntity>) data.get("tenken"));
            if (data.get("siharai") instanceof McmTkSiharaiEntity payment) expectedPayments.add(payment);
        }
        requireSameIds(expectedInspections.stream().map(McmTkTenkenEntity::getTkTenkenId).toList(), inspectionInputs.stream().map(McmTkTenkenEntity::getTkTenkenId).toList());
        requireSameIds(expectedPayments.stream().map(McmTkSiharaiEntity::getTkSiharaiId).toList(), paymentInputs.stream().map(McmTkSiharaiEntity::getTkSiharaiId).toList());
        if (months.size() != paymentInputs.size() || draft.periods().stream().noneMatch(p -> sameId(p.getTkKikanId(), selectedId))) throw conflict();
        var contract = copyBean(submitted, McmTkKeiyakuEntity::new);
        var originallyEditable = new java.util.TreeSet<BigDecimal>();
        var originallyEditableCosts = new java.util.TreeSet<BigDecimal>();
        if (!fresh) {
            var originalContract = repository.lockKeiyaku(selection.getTkKeiyakuId());
            var originals = repository.lockKikanList(selection.getTkKeiyakuId());
            originals.stream().filter(p -> canEditPeriodDetails(originalContract,p,originals)).forEach(p -> originallyEditable.add(p.getTkKikanId()));
        }
        // 新規・機器選定後の保存でも、最初のINSERT/UPDATE前に入力を検査する。
        for (var input : periodInputs) {
            if (fresh || sameId(input.getTkKikanId(), draft.periodId()) || originallyEditable.contains(input.getTkKikanId()))
                validateContractHours(input.getKeiyakujikantai());
        }
        BigDecimal actualPeriodId;
        if (fresh) {
            // Fail before the first write if the parent masters disappeared while editing.
            repository.newContractPeriod(selection.getPlantId(), selection.getTorihikisakiId());
            contract.setTkKeiyakuId(repository.getMaxKeiyakuId().add(BigDecimal.ONE));
            contract.setJotai(McmConstants.JOTAI_KEIYAKU); contract.setShoninjotai(McmConstants.SHONINJOTAI_SAKUSEICHU_CD);
            // 【通番3・VB準拠】依頼担当者は VB版（SearchInsert：IRAITANTOSYA = UserName、画面は読取専用）と同じく
            //   ログインユーザーの担当者名をサーバー側で設定する（画面から送られた値は使わない）。
            contract.setIraitantosya(com.daifuku.mcm.common.LoginUserNames.current());
            // 【VB準拠】依頼事業所も VB版（SearchInsert：IRAIJIGYOSYO_NK = CPSettingInfo.GetUserInfo.JigyosyoName、
            //   画面は ReadOnly・DataSourceUpdateMode.Never）と同じく、ログインユーザーの事業所名を
            //   サーバー側で設定する（画面から送られた値は使わない）。新規作成時のみ設定し、
            //   更新時は saveInternal が DB の現在値を維持する（VB も画面から値を書き戻さない）。
            contract.setIraijigyosyoNk(currentLoginJigyosyoName());
            repository.insertKeiyaku(contract, user);
            var period = copyBean(draft.periods().get(0), McmTkKikanEntity::new);
            actualPeriodId = repository.getMaxKikanId().add(BigDecimal.ONE);
            period.setTkKikanId(actualPeriodId); period.setTkKeiyakuId(contract.getTkKeiyakuId());
            repository.insertKikan(period, user);
            var payment = new McmTkSiharaiEntity(); payment.setTkSiharaiId(repository.getMaxSiharaiId().add(BigDecimal.ONE));
            payment.setTkKikanId(actualPeriodId); payment.setKaisu(null); repository.insertSiharai(payment, user);
            selection.getKoseiRows().forEach(r -> r.setCheckFlgOld(0)); selection.getMeisaiRows().forEach(r -> r.setCheckFlgOld(0));
            selection.getKotaiRows().forEach(r -> r.setCheckFlgOld(0)); selection.getTankaRows().forEach(r -> r.setCheckFlgOld(0));
            selection.setTankaDelRows(new ArrayList<>());
            persistSelectionRows(selection, actualPeriodId, user);
        } else {
            actualPeriodId = applyMcm1006uResult(selection, user);
            if (repository.lockSiharai(actualPeriodId) == null) {
                var payment = new McmTkSiharaiEntity(); payment.setTkSiharaiId(repository.getMaxSiharaiId().add(BigDecimal.ONE));
                payment.setTkKikanId(actualPeriodId); payment.setKaisu(null); repository.insertSiharai(payment, user);
            }
        }
        if (fresh || (draft.periodId() != null && draft.periodId().signum() < 0)) {
            originallyEditable.add(actualPeriodId);
            originallyEditableCosts.add(actualPeriodId);
        }
        BigDecimal contractId = contract.getTkKeiyakuId();
        var storedPeriods = repository.lockKikanList(contractId);
        Map<String,String> periodIds = new HashMap<>(), inspectionIds = new HashMap<>();
        List<McmTkKikanEntity> periods = new ArrayList<>();
        for (var input : periodInputs) {
            var p = copyBean(input, McmTkKikanEntity::new);
            if (sameId(p.getTkKikanId(), draft.periodId())) p.setTkKikanId(actualPeriodId);
            var stored = storedPeriods.stream().filter(k -> sameId(k.getTkKikanId(), p.getTkKikanId())).findFirst().orElseThrow(Mcm1005uService::conflict);
            periodIds.put(uiId(input.getTkKikanId()), uiId(stored.getTkKikanId()));
            // Selection may shorten the old tab. Keep its entered notes/method, but never undo those history dates.
            if (!sameId(p.getTkKikanId(),actualPeriodId) && originallyEditable.contains(p.getTkKikanId())) {
                p.setKaisiDt(stored.getKaisiDt()); p.setSyuryoDt(stored.getSyuryoDt());
            }
            p.setTkKeiyakuId(contractId); p.setLastupdateDt(stored.getLastupdateDt()); periods.add(p);
        }
        List<McmTkTenkenEntity> inspections = new ArrayList<>();
        for (var input : inspectionInputs) {
            var expected = expectedInspections.stream().filter(t -> sameId(t.getTkTenkenId(), input.getTkTenkenId())).findFirst().orElseThrow(Mcm1005uService::conflict);
            BigDecimal periodId = sameId(expected.getTkKikanId(), draft.periodId()) ? actualPeriodId : expected.getTkKikanId();
            var stored = repository.lockTenkenList(periodId).stream().filter(t ->
                    inspectionGroup(t.getKikikoseiId(), t.getOyakikibunruiCd()).equals(inspectionGroup(expected.getKikikoseiId(), expected.getOyakikibunruiCd())))
                    .findFirst().orElseThrow(Mcm1005uService::conflict);
            var t = copyBean(input, McmTkTenkenEntity::new); t.setTkTenkenId(stored.getTkTenkenId()); t.setLastupdateDt(stored.getLastupdateDt()); inspections.add(t);
            inspectionIds.put(uiId(expected.getTkTenkenId()), uiId(stored.getTkTenkenId()));
        }
        List<McmTkSiharaiEntity> payments = new ArrayList<>();
        for (var input : paymentInputs) {
            var expected = expectedPayments.stream().filter(p -> sameId(p.getTkSiharaiId(), input.getTkSiharaiId())).findFirst().orElseThrow(Mcm1005uService::conflict);
            if (!sameId(input.getTkKikanId(), expected.getTkKikanId())) throw conflict();
            BigDecimal periodId = sameId(expected.getTkKikanId(), draft.periodId()) ? actualPeriodId : expected.getTkKikanId();
            var stored = repository.lockSiharai(periodId); if (stored == null) throw conflict();
            var p = copyBean(input, McmTkSiharaiEntity::new); p.setTkSiharaiId(stored.getTkSiharaiId()); p.setTkKikanId(periodId); p.setLastupdateDt(stored.getLastupdateDt()); payments.add(p);
        }
        contract.setLastupdateDt(repository.lockKeiyaku(contractId).getLastupdateDt());
        BigDecimal selected = sameId(selectedId, draft.periodId()) ? actualPeriodId : selectedId;
        if ("report".equals(operation)) checkReport(contractId, selected, contract.getKaiyakuDt() != null, user);
        if ("sinsei".equals(operation)) saveAndSinseiInternal(contract, periods, inspections, payments, months, List.of(), selected, user, originallyEditable, originallyEditableCosts);
        else saveInternal(contract, periods, inspections, payments, months, List.of(), user, originallyEditable, originallyEditableCosts, false);
        if (fresh) initializeDeviceTerms(contract, user);
        return new SavedSelection(contractId, selected, Map.copyOf(periodIds), Map.copyOf(inspectionIds));
    }

    /**
     * ログインユーザーの事業所名（セッションの UserInfo.jigyosyoName）を返す。
     * 【変換元】CPSettingInfo.GetUserInfo.JigyosyoName
     *   （McmLoginForm.vb でログイン時に担当者マスタ MCM_MO_TANTO.JIGYOSYO_NK を設定。
     *    Web版は McmAuthenticationSuccessHandler で同じ列を UserInfo に設定している）。
     * 画面初期表示（Mcm1005uController の新規契約表示）と同じ取得元。未ログイン等で取得できない場合は null。
     */
    private static String currentLoginJigyosyoName() {
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servlet) {
            var session = servlet.getRequest().getSession(false);
            if (session != null
                    && session.getAttribute(com.daifuku.mcm.common.AppConstants.SESSION_USER_INFO)
                            instanceof com.daifuku.mcm.dto.UserInfo info) {
                return info.getJigyosyoName();
            }
        }
        return null;
    }

    /** VB UpdButton: initialize missing individual dates only when creating a contract. */
    private void initializeDeviceTerms(McmTkKeiyakuEntity contract, String user) {
        LocalDateTime firstContract = contract.getShokaiKeiyakuDt() != null ? contract.getShokaiKeiyakuDt() : contract.getKeiyakuDt();
        for (var device : repository.lockNewContractDeviceTerms(contract.getTkKeiyakuId(), java.time.LocalDate.now())) {
            LocalDateTime base = switch (device.baseKind() == null ? "" : device.baseKind()) {
                case McmConstants.KISANBI_KBN_ITIJI -> device.firstDelivery();
                case McmConstants.KISANBI_KBN_NIJI -> device.secondDelivery();
                case McmConstants.KISANBI_KBN_KEIYAKU -> firstContract;
                default -> null;
            };
            java.time.LocalDate expiry = null;
            if (base != null && device.years() != null && device.years().signum() > 0) {
                try {
                    expiry = base.toLocalDate().plusYears(device.years().intValueExact()).minusDays(1);
                    if (expiry.getYear() > 9999) throw new java.time.DateTimeException("Out of range");
                } catch (ArithmeticException | java.time.DateTimeException ex) {
                    throw new InputCheckException("機器個体の契約可能期間を確認してください。契約期限を計算できません。");
                }
            }
            java.time.LocalDate makerEnd = device.makerEnd() == null ? null : device.makerEnd().toLocalDate();
            java.time.LocalDate deadline = makerEnd == null ? expiry : expiry == null || makerEnd.isBefore(expiry) ? makerEnd : expiry;
            if (deadline != null || expiry != null) repository.fillMissingDeviceTerms(device.id(), deadline, expiry, user);
        }
    }

    private static <T> T copyBean(T source, java.util.function.Supplier<T> factory) {
        T target = factory.get(); org.springframework.beans.BeanUtils.copyProperties(source, target); return target;
    }
    private static <T> List<T> copySelectionRows(List<T> source, java.util.function.Supplier<T> factory) { if (source == null) return null; List<T> rows = new ArrayList<>(); for (T row : source) rows.add(copyBean(row, factory)); return rows; }
    private LocalDateTime selectionDate(String value, String label) {
        String error = validation.validateField(label, value, true, com.daifuku.mcm.common.AppConstants.VALIDATE_TYPE_DATE, 10, 0);
        if (error != null) throw new InputCheckException(error);
        try { return java.time.LocalDate.parse(value, java.time.format.DateTimeFormatter.ofPattern("uuuu/MM/dd")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT)).atStartOfDay(); }
        catch (java.time.format.DateTimeParseException ex) { throw new InputCheckException("契約期間を正しく入力してください。"); }
    }
    private static Mcm1006uForm copySelection(Mcm1006uForm source) { Mcm1006uForm target = copyBean(source, Mcm1006uForm::new); target.setTmKeiyakujikanIds(source.getTmKeiyakujikanIds() == null ? null : new ArrayList<>(source.getTmKeiyakujikanIds())); target.setTmKikanIds(source.getTmKikanIds() == null ? null : new ArrayList<>(source.getTmKikanIds())); target.setMitsumoriRows(copySelectionRows(source.getMitsumoriRows(), Mcm1006uForm.MitsumoriRowForm::new)); target.setKoseiRows(copySelectionRows(source.getKoseiRows(), Mcm1006uForm.KoseiRowForm::new)); target.setMeisaiRows(copySelectionRows(source.getMeisaiRows(), Mcm1006uForm.MeisaiRowForm::new)); target.setKotaiRows(copySelectionRows(source.getKotaiRows(), Mcm1006uForm.KotaiRowForm::new)); target.setTankaRows(copySelectionRows(source.getTankaRows(), Mcm1006uForm.TankaRowForm::new)); target.setTankaDelRows(copySelectionRows(source.getTankaDelRows(), Mcm1006uForm.TankaRowForm::new)); return target; }
    /** Construct the screen without writing or allocating database IDs (VB DataSet behaviour). */
    @Transactional(readOnly = true)
    public SelectionDraft previewSelection(Mcm1006uForm source, String user) {
        if (!canUpdate(user)) throw new McmBusinessException("権限がないため実行できません。");
        if (source == null) throw conflict();
        var result = copySelection(source);
        boolean fresh = result.getTkKeiyakuId() == null;
        var start = selectionDate(result.getKaisiDt(), "期間開始日");
        var end = selectionDate(result.getSyuryoDt(), "期間終了日");
        if (end.isBefore(start)) throw new InputCheckException("終了日が開始日より前になっています。");
        List<McmTkKikanEntity> periods = new ArrayList<>();
        McmTkKikanEntity target;
        boolean separate;
        if (fresh) {
            if (result.getSeniMotoKbn() != 1 || result.getPlantId() == null || result.getTorihikisakiId() == null)
                throw conflict();
            target = repository.newContractPeriod(result.getPlantId(), result.getTorihikisakiId());
            target.setTkKeiyakuId(BigDecimal.ZERO); target.setYukoFlg(BigDecimal.ZERO);
            repository.fillContractTerms(target, result.getTmKeiyakujikanIds());
            separate = true;
        } else {
            var current = repository.findKeiyakuById(result.getTkKeiyakuId());
            if (current == null) throw conflict();
            if (result.getSelectionVersion() == null || !result.getSelectionVersion().equals(repository.selectionVersion(result.getTkKeiyakuId(), false))) throw conflict();
            repository.findKikanByKeiyakuId(result.getTkKeiyakuId()).forEach(p -> periods.add(copyBean(p, McmTkKikanEntity::new)));
            var old = periods.stream().filter(p -> sameId(p.getTkKikanId(), result.getTkKikanId())).findFirst().orElseThrow(Mcm1005uService::conflict);
            if (!canChangePeriod(current, old, periods)) throw new McmBusinessException("現在の期間では変更できません。");
            var latest = periods.stream().filter(p -> p.getYukoFlg() == null || p.getYukoFlg().signum() == 0)
                    .max(java.util.Comparator.comparing(McmTkKikanEntity::getTkKikanId)).orElse(null);
            if (!isUnlocked(result.getTkKeiyakuId()) && (latest == null || !sameId(latest.getTkKikanId(), old.getTkKikanId())))
                throw new InputCheckException("最新の有効な期間から機器を変更してください。");
            validateChangeStart(old, periods, start.toLocalDate());
            boolean approved = repository.findTenpuByKikanId(old.getTkKikanId()).stream()
                    .anyMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai()));
            separate = !old.getKaisiDt().toLocalDate().isAfter(java.time.LocalDate.now()) || approved;
            if (separate) {
                BigDecimal plantId = result.getPlantId() != null ? result.getPlantId() : old.getPlantId();
                BigDecimal supplierId = result.getTorihikisakiId() != null ? result.getTorihikisakiId() : old.getTorihikisakiId();
                target = repository.newContractPeriod(plantId, supplierId);
                target.setTkKeiyakuId(current.getTkKeiyakuId());
                target.setYukoFlg(BigDecimal.ZERO);
                repository.fillContractTerms(target, result.getTmKeiyakujikanIds());
                // 【VB準拠】Mcm1005uTabControl.vb:1630-1707 TekiyoButtonUpdate は元期間の SYURYO_DT を変更しない
                if (!start.isAfter(old.getKaisiDt())) old.setYukoFlg(BigDecimal.ONE);
            } else {
                // 【VB準拠】Mcm1005uScreen.vb:247-268 未承認未来タブ上書き時、前有効タブの開始日が変更適用開始日以前なら無効化する
                var prevActive = findPreviousActivePeriod(periods, old);
                if (prevActive != null && !start.isAfter(prevActive.getKaisiDt())) {
                    prevActive.setYukoFlg(BigDecimal.ONE);
                }
                target = old;
            }
        }
        if (separate) { target.setTkKikanId(BigDecimal.ONE.negate()); target.setLastupdateDt(null); periods.add(target); }
        target.setKaisiDt(start); target.setSyuryoDt(end);
        var equipment = selectionEquipment(result);
        target.setHyojungokeiKin(equipment.stream().map(r -> reportNumber(r.get("HYOJUN_KIN")).multiply(reportNumber(r.get("SURYO_NM")))).reduce(BigDecimal.ZERO, BigDecimal::add));
        target.setSikirisyokeiKin(equipment.stream().map(r -> reportNumber(r.get("SIKIRI_KIN")).multiply(reportNumber(r.get("SURYO_NM")))).reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal discount = repository.sumQuoteDiscount(result.getTmKikanIds());
        result.setSyusseinebikiGokei(discount);
        target.setSyusseinebikiKin(discount);
        target.setSikirigokeiKin(target.getSikirisyokeiKin().subtract(target.getSyusseinebikiKin()));
        List<Map<String,Object>> data = new ArrayList<>();
        for (var period : periods) {
            var entry = new HashMap<String,Object>();
            boolean selected = sameId(period.getTkKikanId(), target.getTkKikanId());
            if (selected) {
                entry.put("kiki", equipment);
                entry.put("tenken", previewInspections(result, period.getTkKikanId(), separate ? List.of() : loadTenkenList(period.getTkKikanId())));
                var payment = separate ? new McmTkSiharaiEntity() : loadSiharai(period.getTkKikanId());
                if (payment == null) payment = new McmTkSiharaiEntity();
                if (payment.getTkSiharaiId() == null) { payment.setTkSiharaiId(BigDecimal.ONE.negate()); payment.setTkKikanId(period.getTkKikanId()); payment.setKaisu(null); }
                entry.put("siharai", payment); entry.put("tenpu", separate ? List.of() : loadTenpuList(period.getTkKikanId()));
            } else {
                entry.put("kiki", loadKikiList(period.getTkKikanId())); entry.put("tenken", loadTenkenList(period.getTkKikanId()));
                entry.put("siharai", loadSiharai(period.getTkKikanId())); entry.put("tenpu", loadTenpuList(period.getTkKikanId()));
            }
            data.add(entry);
        }
        return new SelectionDraft(java.util.UUID.randomUUID().toString(), user, result, periods, data, target.getTkKikanId());
    }

    /** Re-selection replaces the same unsaved tab, as VB TAB_FLG_NEW does. */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public SelectionDraft previewSelection(Mcm1006uForm result, String user, SelectionDraft previous) {
        var next = previewSelection(result, user);
        if (previous == null) return next;
        if (!previous.user().equals(user)) throw conflict();
        var oldRows = (List<McmTkTenkenEntity>) previous.data().get(java.util.stream.IntStream.range(0,previous.periods().size()).filter(i -> sameId(previous.periods().get(i).getTkKikanId(),previous.periodId())).findFirst().orElseThrow()).get("tenken");
        var newRows = (List<McmTkTenkenEntity>) next.data().get(java.util.stream.IntStream.range(0,next.periods().size()).filter(i -> sameId(next.periods().get(i).getTkKikanId(),next.periodId())).findFirst().orElseThrow()).get("tenken");
        long min = oldRows.stream().map(McmTkTenkenEntity::getTkTenkenId).mapToLong(BigDecimal::longValue).min().orElse(0);
        for (var row : newRows) {
            var prior = oldRows.stream().filter(t -> inspectionGroup(t.getKikikoseiId(),t.getOyakikibunruiCd()).equals(inspectionGroup(row.getKikikoseiId(),row.getOyakikibunruiCd()))).findFirst().orElse(null);
            if (prior != null) row.setTkTenkenId(prior.getTkTenkenId());
            else if (row.getTkTenkenId().signum() < 0) row.setTkTenkenId(BigDecimal.valueOf(--min));
        }
        return next;
    }

    /** Own attachment changes advance the draft snapshot while the contract remains locked. */
    @Transactional(rollbackFor = Exception.class)
    public SelectionDraft changeDraftAttachment(SelectionDraft draft, String user, Runnable change) {
        if (!draft.user().equals(user) || draft.selection().getTkKeiyakuId() == null) throw conflict();
        var id = draft.selection().getTkKeiyakuId();
        repository.lockKeiyaku(id);
        if (!draft.selection().getSelectionVersion().equals(repository.selectionVersion(id,true))) throw conflict();
        change.run();
        var selection = copySelection(draft.selection());
        selection.setSelectionVersion(repository.selectionVersion(id,true));
        List<Map<String,Object>> data = new ArrayList<>();
        for (int i=0;i<draft.periods().size();i++) {
            var entry = new HashMap<>(draft.data().get(i));
            var periodId = draft.periods().get(i).getTkKikanId();
            if (periodId.signum()>0) entry.put("tenpu",loadTenpuList(periodId));
            data.add(entry);
        }
        return new SelectionDraft(draft.token(),user,selection,draft.periods(),data,draft.periodId());
    }

    private List<Map<String,Object>> selectionEquipment(Mcm1006uForm selection) {
        List<Map<String,Object>> rows = new ArrayList<>();
        for (var detail : selection.getMeisaiRows()) {
            if (detail.getCheckFlg() != 1) continue;
            var parent = selection.getKoseiRows().stream().filter(k -> k.getCheckFlg() == 1 && sameId(k.getKikikoseiId(), detail.getKikikoseiId())).findFirst().orElseThrow(Mcm1005uService::conflict);
            var prices = selection.getTankaRows().stream().filter(t -> t.getCheckFlg() == 1
                    && sameId(t.getKikikoseiId(), detail.getKikikoseiId()) && sameId(t.getKikimeisaiId(), detail.getKikimeisaiId()))
                    .sorted(java.util.Comparator.comparing(t -> t.getKaisiDt() == null ? "" : t.getKaisiDt())).toList();
            var price = prices.isEmpty() ? null : prices.get(0);
            Map<String,Object> row = new HashMap<>();
            row.put("KIKIKOSEI_NK", parent.getKikikoseiNk()); row.put("SEIZOMAKER_NK", detail.getSeizomakerNk());
            row.put("KIKIHINMEI_NK", detail.getKikihinmeiNk()); row.put("KIKIKATASHIKI", detail.getKikikatashiki());
            row.put("SURYO_NM", detail.getSuryoNm()); row.put("TEHAISEIBAN", parent.getTehaiseiban()); row.put("MAB_SUPPORT_ID", selection.getSupportId());
            row.put("HYOJUN_KIN", prices.stream().map(t -> reportNumber(t.getHyojunKin())).reduce(BigDecimal.ZERO, BigDecimal::add));
            row.put("SIKIRI_KIN", prices.stream().map(t -> reportNumber(t.getSikiriKin())).reduce(BigDecimal.ZERO, BigDecimal::add));
            row.put("TORIHOSYUJIKAN_ID", price == null ? null : price.getTorihosyujikanId()); row.put("TENKENUMU", price == null ? null : price.getTenkenumu());
            row.put("HOSYUHOHO", price == null ? null : price.getHosyuhoho()); row.put("SERVICEKEITAI", price == null ? null : price.getServicekeitai()); rows.add(row);
        }
        if (rows.isEmpty()) throw new InputCheckException("契約対象の機器が選択されていません。");
        return rows;
    }

    private List<McmTkTenkenEntity> previewInspections(Mcm1006uForm selection, BigDecimal periodId, List<McmTkTenkenEntity> existing) {
        var groups = new java.util.LinkedHashMap<InspectionGroup, Mcm1006uForm.MeisaiRowForm>();
        selection.getMeisaiRows().stream().filter(r -> r.getCheckFlg() == 1).forEach(r -> groups.putIfAbsent(inspectionGroup(r.getKikikoseiId(), r.getOyakikibunruiCd()), r));
        List<McmTkTenkenEntity> rows = new ArrayList<>();
        for (var group : groups.entrySet()) {
            var row = existing.stream().filter(t -> group.getKey().equals(inspectionGroup(t.getKikikoseiId(), t.getOyakikibunruiCd())))
                    .map(t -> copyBean(t, McmTkTenkenEntity::new)).findFirst().orElse(null);
            if (row == null) {
                row = newInspection(selection, group.getValue()); row.setTkTenkenId(BigDecimal.valueOf(-rows.size()-1)); row.setTkKikanId(periodId);
            }
            rows.add(row);
        }
        // synchronizeInspections は「チェックを変更したグループ」の点検しか削除しない。
        // 選定明細に対応しない既存点検（変更対象外）はDBに残るため、画面にも残して
        // 登録時の点検行照合（saveInternal）と一致させる。
        var changed = new java.util.HashSet<InspectionGroup>();
        selection.getMeisaiRows().stream().filter(r -> r.getCheckFlg() != r.getCheckFlgOld())
                .forEach(r -> changed.add(inspectionGroup(r.getKikikoseiId(), r.getOyakikibunruiCd())));
        for (var t : existing) {
            var key = inspectionGroup(t.getKikikoseiId(), t.getOyakikibunruiCd());
            if (!groups.containsKey(key) && !changed.contains(key)) rows.add(copyBean(t, McmTkTenkenEntity::new));
        }
        return rows;
    }

    private McmTkTenkenEntity newInspection(Mcm1006uForm selection, Mcm1006uForm.MeisaiRowForm source) {
        if (source.getOyakikibunruiCd() == null) throw conflict();
        var row = new McmTkTenkenEntity(); row.setKikikoseiId(source.getKikikoseiId()); row.setOyakikibunruiCd(source.getOyakikibunruiCd());
        row.setKikihinmeiNk(source.getOyakikihinmeiNk()); row.setKikikatashiki(source.getOyakikikatashiki());
        row.setKikikoseiNk(selection.getKoseiRows().stream().filter(k -> sameId(k.getKikikoseiId(), source.getKikikoseiId()))
                .map(Mcm1006uForm.KoseiRowForm::getKikikoseiNk).filter(java.util.Objects::nonNull).findFirst().orElse(""));
        row.setTenkenkaisu(null); row.setTenkenkanoyobi(null); row.setYakantaioumu(null);
        if (!selection.getTmKikanIds().isEmpty() && source.getTmKikikoseiId() != null) {
            var settings = repository.findQuoteInspection(selection.getTmKikanIds().get(0), source.getTmKikikoseiId(), source.getOyakikibunruiCd());
            if (settings.size() == 1) {
                var values = settings.get(0);
                row.setTenkenkaisu(reportNumber(values.get("TENKENKAISU")));
                // str() は NULL の列で null を返すため、null と空文字のどちらも未設定（NULL）にする
                String yobi = str(values.get("TENKENKANOYOBI"));
                row.setTenkenkanoyobi(yobi == null || yobi.isEmpty() ? null : yobi);
                String yakan = str(values.get("YAKANTAIOUMU"));
                row.setYakantaioumu(yakan == null || yakan.isEmpty() ? null : yakan);
            }
        }
        return row;
    }
    public static final String REQUEST_TAB_ID = "mcm1005u.tabId";
    private static final String SESSION_TAB_STATES = "MCM1005U_TAB_STATES";
    private static final int MAX_TAB_STATES = 20;

    public static class TabState implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public EntryMode entryMode;
        public AdminUnlock adminUnlock;
        public SelectionDraft draft;
        public Boolean selectionChanged;
        public String returnUrl;
        public String backUrl;
        public BigDecimal activeContractId;
        public String torihikisakiNk;
        public String nonyusakiNk;
    }

    public void bindTabId(jakarta.servlet.http.HttpServletRequest request, String tabId) {
        if (request != null && tabId != null && !tabId.isBlank()) {
            request.setAttribute(REQUEST_TAB_ID, tabId);
        }
    }

    private String currentTabId() {
        if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes() instanceof org.springframework.web.context.request.ServletRequestAttributes attrs)) {
            return null;
        }
        var request = attrs.getRequest();
        Object attr = request.getAttribute(REQUEST_TAB_ID);
        if (attr instanceof String s && !s.isBlank()) return s;
        String param = request.getParameter("tabId");
        return param == null || param.isBlank() ? null : param;
    }

    @SuppressWarnings("unchecked")
    public TabState getTabState(jakarta.servlet.http.HttpSession session, String tabId, boolean create) {
        if (session == null || tabId == null || tabId.isBlank()) return null;
        synchronized (session) {
            Object raw = session.getAttribute(SESSION_TAB_STATES);
            java.util.LinkedHashMap<String, TabState> map;
            if (raw instanceof java.util.LinkedHashMap<?, ?> existing) {
                map = (java.util.LinkedHashMap<String, TabState>) existing;
            } else {
                if (!create) return null;
                map = new java.util.LinkedHashMap<>();
                session.setAttribute(SESSION_TAB_STATES, map);
            }
            TabState state = map.get(tabId);
            if (state == null && create) {
                while (map.size() >= MAX_TAB_STATES) {
                    String oldest = map.keySet().iterator().next();
                    map.remove(oldest);
                }
                state = new TabState();
                map.put(tabId, state);
            }
            return state;
        }
    }

    public void removeTabState(jakarta.servlet.http.HttpSession session, String tabId) {
        if (session == null || tabId == null || tabId.isBlank()) return;
        synchronized (session) {
            Object raw = session.getAttribute(SESSION_TAB_STATES);
            if (raw instanceof java.util.Map<?, ?> map) {
                map.remove(tabId);
            }
        }
    }

    private record EntryMode(BigDecimal contractId, String user, int mode) implements java.io.Serializable { }
    public void setEntryMode(jakarta.servlet.http.HttpSession session, String tabId, BigDecimal id, String user, int mode) {
        var state = getTabState(session, tabId, true);
        if (state != null) state.entryMode = new EntryMode(id, user, mode);
    }
    private int entryMode(BigDecimal id) {
        if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes() instanceof org.springframework.web.context.request.ServletRequestAttributes attrs)) return 0;
        var session = attrs.getRequest().getSession(false);
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        var state = getTabState(session, currentTabId(), false);
        if (state == null || auth == null || state.entryMode == null
                || !state.entryMode.user().equals(auth.getName()) || !sameId(id, state.entryMode.contractId())) return 0;
        return state.entryMode.mode();
    }
    public boolean canSave(McmTkKeiyakuEntity contract) {
        return contract != null && (entryMode(contract.getTkKeiyakuId()) != 6 || isUnlocked(contract.getTkKeiyakuId()));
    }
    private BigDecimal validAmount(BigDecimal value) {
        return value;
    }

    private static void validateMaxBytesIfChanged(String label, String incoming, String existing, int maxBytes) {
        if (incoming == null || incoming.isEmpty() || sameValue(incoming, existing)) return;
        if (com.daifuku.mcm.common.CommonUtils.getByteLength(incoming) > maxBytes) {
            throw new InputCheckException(label + "は" + maxBytes + "桁以下で入力してください。");
        }
    }
    private record AdminUnlock(BigDecimal contractId, String user) implements java.io.Serializable { }

    public boolean canReleaseLock(String user) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !auth.getName().equals(user)
                || auth.getAuthorities().stream().noneMatch(a -> "ROLE_UPDATE".equals(a.getAuthority()))) return false;
        return canUpdate(user) && repository.canReleaseLock(user);
    }

    public void clearUnlock(jakarta.servlet.http.HttpSession session, String tabId) {
        var state = getTabState(session, tabId, false);
        if (state != null) state.adminUnlock = null;
    }

    public void releaseLock(BigDecimal contractId, String user, jakarta.servlet.http.HttpSession session, String tabId) {
        clearUnlock(session, tabId);
        if (!canReleaseLock(user)) throw new McmBusinessException("管理者用ロック解除の権限がありません。");
        if (contractId == null || repository.findKeiyakuById(contractId) == null)
            throw new InputCheckException("対象の契約が見つかりません。検索画面から開き直してください。");
        var state = getTabState(session, tabId, true);
        if (state != null) state.adminUnlock = new AdminUnlock(contractId, user);
    }

    /** VBの解除は当該画面の編集許可。DBの契約状態・承認状態は変更しない。 */
    public boolean isUnlocked(BigDecimal contractId) {
        if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes attrs)) return false;
        var session = attrs.getRequest().getSession(false);
        String tabId = currentTabId();
        var state = getTabState(session, tabId, false);
        if (state == null || state.adminUnlock == null) return false;
        var grant = state.adminUnlock;
        if (!canReleaseLock(grant.user())) { clearUnlock(session, tabId); return false; }
        return sameId(contractId, grant.contractId());
    }

    public boolean canEditWithUnlock(McmTkKeiyakuEntity contract) {
        return contract != null && (canEditDetails(contract) || isUnlocked(contract.getTkKeiyakuId()));
    }
    @Autowired private Mcm1003pExcelService reportExcel;

    /** VB KeiyakuHakoButton_Click: enforce period ownership and approved attachment restriction. */
    @Transactional(readOnly = true)
    public void checkReport(BigDecimal contractId, BigDecimal periodId, boolean cancellation, String user) {
        if (!canUpdate(user)) throw new McmBusinessException("権限がないため実行できません。");
        var current = repository.findKeiyakuById(contractId);
        if (current == null || repository.findKikanByKeiyakuId(contractId).stream().noneMatch(p -> sameId(p.getTkKikanId(), periodId))) throw conflict();
        if (!canEditWithUnlock(current)) throw new McmBusinessException("現在の状態では契約発行できません。");
        if (!cancellation && repository.findTenpuByKikanId(periodId).stream().anyMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai())))
            // 【VB準拠 通番1394】CPMessage.xml MSG_0107E は vbCrLf で2行
            throw new McmBusinessException(MSG_0107E);
    }
    /** CPMessage.xml MSG_0107E（vbCrLf の位置で改行） */
    public static final String MSG_0107E = "承認済みな契約手続依頼書が存在する為、再発行できません。\n期間タブを作成し直して下さい。";

    @Transactional(readOnly = true)
    public byte[] contractReport(BigDecimal contractId, BigDecimal periodId, String user, String lastName) throws java.io.IOException {
        var contract = repository.findKeiyakuById(contractId);
        checkReport(contractId, periodId, contract != null && contract.getKaiyakuDt() != null, user);
        var periods = repository.findKikanByKeiyakuId(contractId);
        int index = 0;
        while (!sameId(periods.get(index).getTkKikanId(), periodId)) index++;
        var selected = periods.get(index);
        McmTkKikanEntity previous = null;
        boolean cancellation = contract.getKaiyakuDt() != null;
        if (cancellation) previous = selected;
        else for (int i = index - 1; i >= 0; i--) {
            if (periods.get(i).getYukoFlg() != null && periods.get(i).getYukoFlg().signum() == 0) { previous = periods.get(i); break; }
        }
        var data = new com.daifuku.mcm.dto.Mcm1003pKihonDto();
        data.setKubun(cancellation ? com.daifuku.mcm.constants.Mcm1003pConstants.KUBUN_DELETE : previous == null ? com.daifuku.mcm.constants.Mcm1003pConstants.KUBUN_INSERT : com.daifuku.mcm.constants.Mcm1003pConstants.KUBUN_UPDATE);
        data.setCreatedDt(reportDate(LocalDateTime.now()));
        var contact = repository.findReportContact(selected.getTorihikisakiId());
        data.setTorihikisakiNk(reportText(contact.get("TORIHIKISAKI_NK")));
        data.setTorisyutantosyaNk(reportText(contact.get("TORISYUTANTOSYA_NK")));
        data.setNonyusakiNk(selected.getNonyusakiNk());
        data.setYubinNo(repository.findReportPostalCode(periodId));
        data.setNonyusakijusyo1Nk(reportText(selected.getNonyusakijusyo1Nk()) + reportText(selected.getNonyusakijusyo2Nk()));
        data.setNonyutelNo(selected.getNonyutelNo()); data.setNonyubusyoNk(selected.getNonyubusyoNk());
        data.setNonyutantosyaNk(selected.getNonyutantosyaNk()); data.setSupportId(selected.getSupportId());
        if (!cancellation) {
            data.setSikiriKeiyaku(reportAmount(selected.getSikirigokeiKin()));
            data.setSiharaiKeiyaku(reportPayment(periodId)); data.setKeiyakukaisiDt(reportDate(contract.getKeiyakuDt()));
            String hours = reportText(selected.getKeiyakujikantai()); data.setKeiyakujikantai(hours.isBlank() ? "" : hours + "H");
            data.setTmMitsumoriNo(reportJoin(repository.findReportQuotationNumbers(periodId)));
            data.setTehaiseiban(reportJoin(repository.findReportOrderNumbers(periodId)));
        }
        if (previous != null) {
            data.setSikiriKaiyaku(reportAmount(previous.getSikirigokeiKin())); data.setSiharaiKaiyaku(reportPayment(previous.getTkKikanId()));
            data.setKaiyakuDt(reportDate(contract.getKaiyakuDt())); data.setKeiyakuNo(contract.getKeiyakuNo());
        }
        var nowRows = repository.findReportDetails(periodId);
        var lines = new ArrayList<com.daifuku.mcm.dto.Mcm1003pMeisaiDto>();
        var currentInspection = reportInspections(periodId);
        if (cancellation || previous == null) {
            for (var row : nowRows) addReportLine(lines, row, reportNumber(row.get("SURYO_NM")), "", currentInspection);
        } else {
            var oldRows = repository.findReportDetails(previous.getTkKikanId());
            var oldInspection = reportInspections(previous.getTkKikanId());
            var oldByKey = new java.util.LinkedHashMap<String,Map<String,Object>>();
            var newByKey = new java.util.LinkedHashMap<String,Map<String,Object>>();
            for (var row : oldRows) oldByKey.putIfAbsent(reportKey(row), row);
            for (var row : nowRows) newByKey.putIfAbsent(reportKey(row), row);
            var ordered = new java.util.LinkedHashMap<String,Map<String,Object>>(oldByKey); ordered.putAll(newByKey);
            var keys = new ArrayList<>(ordered.keySet());
            keys.sort(java.util.Comparator.comparing((String k) -> reportNumber(ordered.get(k).get("MAE_HYOJIJUN"))).thenComparing(k -> reportNumber(ordered.get(k).get("HYOJIJUN"))));
            for (String key : keys) {
                var n = newByKey.get(key); var o = oldByKey.get(key);
                if (o == null) addReportLine(lines, n, reportNumber(n.get("SURYO_NM")), "契約", currentInspection);
                else if (n == null) addReportLine(lines, o, reportNumber(o.get("SURYO_NM")), "解約", oldInspection);
                else {
                    BigDecimal nq = reportNumber(n.get("SURYO_NM")), oq = reportNumber(o.get("SURYO_NM"));
                    addReportLine(lines, n, nq.min(oq), "契約(継続）", currentInspection);
                    if (nq.compareTo(oq) > 0) addReportLine(lines, n, nq.subtract(oq), "契約", currentInspection);
                    if (nq.compareTo(oq) < 0) addReportLine(lines, o, oq.subtract(nq), "解約", oldInspection);
                }
            }
        }
        return reportExcel.generate(data, lines, lastName);
    }

    private String reportPayment(BigDecimal period) {
        var row = repository.findSiharaiByKikanId(period);
        return row == null || row.getKaisu() == null ? "" : "年" + row.getKaisu().stripTrailingZeros().toPlainString() + "回";
    }
    private Map<String,String[]> reportInspections(BigDecimal period) {
        var map = new HashMap<String,String[]>();
        for (var row : repository.findTenkenByKikanId(period)) {
            String months = repository.findTenkenMeisaiTsukiMonths(row.getTkTenkenId()).stream().distinct().sorted().map(m -> m + "月").collect(Collectors.joining(","));
            map.put(reportText(row.getTkKikokoseiId()) + ":" + reportText(row.getOyakikibunruiCd()), new String[]{reportNumber(row.getTenkenkaisu()).stripTrailingZeros().toPlainString() + "回/年", months});
        }
        return map;
    }
    private static void addReportLine(List<com.daifuku.mcm.dto.Mcm1003pMeisaiDto> list, Map<String,Object> row, BigDecimal quantity, String note, Map<String,String[]> inspections) {
        var line = new com.daifuku.mcm.dto.Mcm1003pMeisaiDto();
        line.setHyojijun(Integer.toString(list.size()+1)); line.setKikihinmeiNk(reportText(row.get("KIKIHINMEI_NK")));
        line.setKikikatashiki(reportText(row.get("KIKIKATASHIKI"))); line.setSuryoNm(quantity); line.setBiko(note);
        var inspection = inspections.get(reportText(row.get("TK_KIKIKOSEI_ID")) + ":" + reportText(row.get("OYAKIKIBUNRUI_CD")));
        if (inspection != null) { line.setTenkenkaisu(inspection[0]); line.setTenkenTsuki(inspection[1]); }
        list.add(line);
    }
    private static String reportKey(Map<String,Object> row) { return reportText(row.get("KIKIKOSEI_ID")) + ":" + reportText(row.get("KIKIMEISAI_ID")); }
    private static String reportText(Object value) { return value == null ? "" : value instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : value.toString(); }
    private static BigDecimal reportNumber(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static String reportAmount(BigDecimal value) { return value == null ? "" : String.format(java.util.Locale.JAPAN, "%,.0f", value); }
    private static String reportDate(LocalDateTime value) { return value == null ? "" : value.format(java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd")); }
    private static String reportJoin(List<String> values) { return values.stream().filter(java.util.Objects::nonNull).collect(Collectors.joining(",")); }

    @Autowired
    private Mcm1005uRepository repository;

    @Autowired
    private Mcm2004uService permissions;

    @Autowired
    private com.daifuku.mcm.common.ValidationService validation;

    /**
     * 【移植】元VB: Mcm1005uScreen.UpdateButton/SinseiButton/KeiyakuHakoButton.AuthorityIsThrough=False
     *   「取引先契約関連」（KENGENBUNRUI_ID=3、機能ID=MCM1005U）の実効権限が
     *   作成（"2"）の場合のみ登録・申請・破棄・機器選定起動を許可する。
     *   参照専用ユーザーは画面上のボタン非活性に加え、サーバー側でも必ず検証する。
     */
    public boolean canUpdate(String user) {
        return "2".equals(permissions.getAuthority(user, "MCM1005U"));
    }

    // ===================================================================
    // 初期表示
    // ===================================================================

    /** 契約ヘッダー取得 */
    @Transactional(readOnly = true)
    public McmTkKeiyakuEntity loadKeiyaku(BigDecimal tkKeiyakuId) {
        return repository.findKeiyakuById(tkKeiyakuId);
    }

    /** 期間一覧取得（TK_KIKAN_ID昇順） */
    @Transactional(readOnly = true)
    public List<McmTkKikanEntity> loadKikanList(BigDecimal tkKeiyakuId) {
        return repository.findKikanByKeiyakuId(tkKeiyakuId);
    }

    /** 期間に紐づく点検情報取得 */
    @Transactional(readOnly = true)
    public List<McmTkTenkenEntity> loadTenkenList(BigDecimal tkKikanId) {
        List<McmTkTenkenEntity> list = repository.findTenkenByKikanId(tkKikanId);
        // 月チェックを点検明細から再構築
        for (McmTkTenkenEntity tenken : list) {
            List<Integer> months = repository.findTenkenMeisaiTsukiMonths(tenken.getTkTenkenId());
            String[] tsuki = new String[12];
            for (int i = 0; i < 12; i++) tsuki[i] = "0";
            for (int m : months) {
                if (m >= 1 && m <= 12) tsuki[m - 1] = "1";
            }
            tenken.setTsuki(tsuki);
        }
        return list;
    }

    /** 期間に紐づく支払情報取得 */
    @Transactional(readOnly = true)
    public McmTkSiharaiEntity loadSiharai(BigDecimal tkKikanId) {
        McmTkSiharaiEntity siharai = repository.findSiharaiByKikanId(tkKikanId);
        if (siharai == null) return null;
        List<Integer> months = repository.findSiharaiMeisaiTsukiMonths(siharai.getTkSiharaiId());
        boolean[] tsuki = new boolean[12];
        for (int m : months) {
            if (m >= 1 && m <= 12) tsuki[m - 1] = true;
        }
        siharai.setShiharaiTsuki(tsuki);
        return siharai;
    }

    /** 期間に紐づく添付ファイル一覧取得 */
    @Transactional(readOnly = true)
    public List<McmTkTenpuEntity> loadTenpuList(BigDecimal tkKikanId) {
        return repository.findTenpuByKikanId(tkKikanId);
    }

    // ===================================================================
    // 新規契約ID採番
    // ===================================================================

    @Transactional(readOnly = true)
    public BigDecimal getNextKeiyakuId() {
        return repository.getMaxKeiyakuId().add(BigDecimal.ONE);
    }

    // ===================================================================
    // 登録処理
    // 元VB: UpdateButton_Click → UpdButton()
    // ===================================================================

    @Transactional(rollbackFor = Exception.class)
    public void save(McmTkKeiyakuEntity keiyaku,
                     List<McmTkKikanEntity> kikanList,
                     List<McmTkTenkenEntity> tenkenList,
                     List<McmTkSiharaiEntity> siharaiList,
                     List<Boolean[]> siharaiTsukiList,
                     List<McmTkTenpuEntity> tenpuList,
                     String loginUser) {
        saveInternal(keiyaku,kikanList,tenkenList,siharaiList,siharaiTsukiList,tenpuList,loginUser,Set.of(),Set.of(),false);
    }

    /**
     * 登録ボタン（既存契約の通常更新）。表示時から実質的な変更がない場合は更新SQLを実行せず
     * DataNotChangedException（FWM_0010E「値が変更されていません。」）をスローする。
     * 【変換元】Mcm1005uScreen.vb UpdateButton_Click: checkChangedStatus=False → Throw CPDataNotChangedException
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveIfChanged(McmTkKeiyakuEntity keiyaku,
                     List<McmTkKikanEntity> kikanList,
                     List<McmTkTenkenEntity> tenkenList,
                     List<McmTkSiharaiEntity> siharaiList,
                     List<Boolean[]> siharaiTsukiList,
                     List<McmTkTenpuEntity> tenpuList,
                     String loginUser) {
        saveInternal(keiyaku,kikanList,tenkenList,siharaiList,siharaiTsukiList,tenpuList,loginUser,Set.of(),Set.of(),true);
    }

    /** FWM_0010E（CPMessage.xml）: 値が変更されていません。 */
    public static final String FWM_0010E_NOT_CHANGED = "値が変更されていません。";

    /** 文字列は null と空文字を同一視し、数値はスケール差を無視して比較する。 */
    private static boolean sameValue(Object a, Object b) {
        if (a instanceof String s) a = s.isEmpty() ? null : s;
        if (b instanceof String s) b = s.isEmpty() ? null : s;
        if (a == null || b == null) return a == b;
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) return x.compareTo(y) == 0;
        if (a instanceof Object[] x && b instanceof Object[] y) return java.util.Arrays.deepEquals(x, y);
        return a.equals(b);
    }

    /** 同一型のエンティティ同士を、無視するプロパティを除いて全プロパティで比較する。 */
    private static boolean sameValues(Object before, Object after, Set<String> ignore) {
        var left = new org.springframework.beans.BeanWrapperImpl(before);
        var right = new org.springframework.beans.BeanWrapperImpl(after);
        for (var pd : left.getPropertyDescriptors()) {
            String name = pd.getName();
            if ("class".equals(name) || ignore.contains(name)) continue;
            if (!left.isReadableProperty(name) || !right.isReadableProperty(name)) continue;
            if (!sameValue(left.getPropertyValue(name), right.getPropertyValue(name))) return false;
        }
        return true;
    }

    private static boolean sameMonths(List<Integer> stored, String[] posted) {
        var expected = new java.util.TreeSet<Integer>(stored);
        var actual = new java.util.TreeSet<Integer>();
        for (int i = 0; i < 12; i++) if (posted != null && i < posted.length && "1".equals(posted[i])) actual.add(i + 1);
        return expected.equals(actual);
    }

    private static boolean sameMonths(List<Integer> stored, Boolean[] posted) {
        String[] flags = new String[12];
        for (int i = 0; i < 12; i++) flags[i] = posted != null && i < posted.length && Boolean.TRUE.equals(posted[i]) ? "1" : "0";
        return sameMonths(stored, flags);
    }

    private void saveInternal(McmTkKeiyakuEntity keiyaku, List<McmTkKikanEntity> kikanList,
            List<McmTkTenkenEntity> tenkenList,List<McmTkSiharaiEntity> siharaiList,List<Boolean[]> siharaiTsukiList,
            List<McmTkTenpuEntity> tenpuList,String loginUser,Set<BigDecimal> originallyEditable,Set<BigDecimal> originallyEditableCosts,boolean requireChange) {
        if (!canUpdate(loginUser)) throw new McmBusinessException("権限がないため実行できません。");
        // Serialize writes to this contract, then compare the version originally displayed.
        McmTkKeiyakuEntity current = repository.lockKeiyaku(keiyaku.getTkKeiyakuId());
        if (current == null) throw new InputCheckException("対象の契約が見つかりません。検索画面から開き直してください。");
        checkVersion(keiyaku.getLastupdateDt(), current.getLastupdateDt());
        if (!canSave(current)) throw new McmBusinessException("参照画面からは登録できません。");
        boolean headerEditable = canEditWithUnlock(current);
        List<McmTkKikanEntity> periods = repository.lockKikanList(current.getTkKeiyakuId());
        // 変更有無の判定用に、画面入力を反映する前の値（DBの現在値）を保持する。
        boolean changed = false;
        McmTkKeiyakuEntity currentBefore = copyBean(current, McmTkKeiyakuEntity::new);
        List<McmTkKikanEntity> periodsBefore = new ArrayList<>();
        for (var p : periods) periodsBefore.add(copyBean(p, McmTkKikanEntity::new));
        if (kikanList.isEmpty()) throw conflict();
        requireSameIds(periods.stream().map(McmTkKikanEntity::getTkKikanId).toList(), kikanList.stream().map(McmTkKikanEntity::getTkKikanId).toList());
        for (var period : periods) {
            if (period.getKaisiDt() == null || period.getSyuryoDt() == null || !period.getSyuryoDt().isAfter(period.getKaisiDt()))
                throw new InputCheckException("期間の終了日は開始日より後の日付を指定してください。");
        }
        // Decide from stored dates, before accepting any posted period edits.
        var editableCostIds = new java.util.TreeSet<BigDecimal>();
        editableCostIds.addAll(originallyEditableCosts);
        periods.stream().filter(p -> canEditPeriodCosts(current, p)).forEach(p -> editableCostIds.add(p.getTkKikanId()));
        var editablePeriodIds = new java.util.TreeSet<BigDecimal>();
        editablePeriodIds.addAll(originallyEditable);
        periods.stream().filter(p -> canEditPeriodDetails(current, p, periods)).forEach(p -> editablePeriodIds.add(p.getTkKikanId()));
        var changedPeriods = new ArrayList<McmTkKikanEntity>();
        for (int idx = 0; idx < kikanList.size(); idx++) {
            McmTkKikanEntity input = kikanList.get(idx);
            McmTkKikanEntity period = periods.stream().filter(p -> sameId(p.getTkKikanId(), input.getTkKikanId()))
                    .findFirst().orElseThrow(Mcm1005uService::conflict);
            McmTkKikanEntity periodBefore = periodsBefore.stream().filter(p -> sameId(p.getTkKikanId(), period.getTkKikanId()))
                    .findFirst().orElseThrow(Mcm1005uService::conflict);
            checkVersion(input.getLastupdateDt(), period.getLastupdateDt());
            // 【VB準拠 通番311】期間の契約NOは最新以外・過去・承認済み期間でも編集・保存可能
            if (input.getKeiyakuNo() != null) {
                validateMaxBytesIfChanged("契約番号", input.getKeiyakuNo(), periodBefore.getKeiyakuNo(), 50);
                period.setKeiyakuNo(input.getKeiyakuNo());
            }
            if (!editablePeriodIds.contains(period.getTkKikanId())) {
                if (!sameValues(periodBefore, period, Set.of())) {
                    changedPeriods.add(period);
                }
                continue;
            }
            // 期間は機器選定で確定済み。通常登録で金額・履歴と独立して書き換えない。
            validateContractHoursIfChanged(input.getKeiyakujikantai(), periodBefore.getKeiyakujikantai());
            validateMaxBytesIfChanged("備考", input.getBiko(), periodBefore.getBiko(), 4000);
            period.setBiko(input.getBiko()); period.setKeiyakujikantai(input.getKeiyakujikantai());
            if (input.getHosyuhoho() != null) {
                if (!java.util.Set.of("", "F", "S", "C", "H", "I", "T").contains(input.getHosyuhoho())
                        && !java.util.Objects.equals(input.getHosyuhoho(), period.getHosyuhoho()))
                    throw new InputCheckException("保守方法を選択してください。");
                // 【VB準拠 通番1379】一覧にない文字を打った保守方法は、旧（SelectedValue のバインド）と同じく NULL で書く。
                //   空のまま変えていない期間（NULL・空文字）は元の値のままにして、変えていない行を書かない（通番1419）。
                String method = input.getHosyuhoho();
                if (method.isEmpty()) method = period.getHosyuhoho() == null || period.getHosyuhoho().isEmpty() ? period.getHosyuhoho() : null;
                period.setHosyuhoho(method);
            }
            // 【VB準拠 通番1437】ロック解除はその時のタブと、登録で作り直したタブにだけ効く。ロック解除の後に機器選定で足した期間
            //   （originallyEditableCosts＝今回の登録で採番した新しい期間）は普通の制限のままで、金額は画面の値を書かない。
            if (isUnlocked(current.getTkKeiyakuId()) && !originallyEditableCosts.contains(period.getTkKikanId())) {
                period.setHyojungokeiKin(validAmount(input.getHyojungokeiKin()));
                period.setSikirisyokeiKin(validAmount(input.getSikirisyokeiKin()));
                period.setSyusseinebikiKin(validAmount(input.getSyusseinebikiKin()));
                period.setSikirigokeiKin(validAmount(input.getSikirigokeiKin()));
            }
            if (!sameValues(periodBefore, period, Set.of())) {
                changedPeriods.add(period);
            }
        }
        // Only fields editable in this screen may change. Preserve state, totals and parent IDs.
        if (headerEditable) {
        validateMaxBytesIfChanged("契約番号", keiyaku.getKeiyakuNo(), currentBefore.getKeiyakuNo(), 50);
        validateMaxBytesIfChanged("契約内容", keiyaku.getPackkeiyakunaiyo(), currentBefore.getPackkeiyakunaiyo(), 400);
        current.setKeiyakuNo(keiyaku.getKeiyakuNo()); current.setShokaiKeiyakuDt(keiyaku.getShokaiKeiyakuDt());
        current.setKeiyakuDt(keiyaku.getKeiyakuDt()); current.setJidokosinFlg(keiyaku.getJidokosinFlg());
        current.setKaiyakuDt(keiyaku.getKaiyakuDt()); current.setKeiyakumanryoDt(keiyaku.getKeiyakumanryoDt());
        current.setEntyokeiyakumanryoDt(keiyaku.getEntyokeiyakumanryoDt()); current.setPackFlg(keiyaku.getPackFlg());
        current.setPackkeiyakunaiyo(keiyaku.getPackkeiyakunaiyo()); current.setBiko(keiyaku.getBiko());
        current.setKosinnaiyo(keiyaku.getKosinnaiyo());
        // VB 2010/05/10 correction deliberately uses the last tab, not MAX(end date).
        current.setJikaikosinDt(periods.get(periods.size() - 1).getSyuryoDt().plusDays(1));
        }
        validateMaxBytesIfChanged("備考", keiyaku.getBiko(), currentBefore.getBiko(), 4000);
        validateMaxBytesIfChanged("更新内容", keiyaku.getKosinnaiyo(), currentBefore.getKosinnaiyo(), 4000);
        current.setBiko(keiyaku.getBiko()); current.setKosinnaiyo(keiyaku.getKosinnaiyo());

        List<McmTkTenkenEntity> inspectionRowUpdates = new ArrayList<>();
        List<McmTkTenkenEntity> inspectionMonthUpdates = new ArrayList<>();
        int inspectionCount = 0;
        for (McmTkKikanEntity period : periods) {
            for (McmTkTenkenEntity stored : repository.lockTenkenList(period.getTkKikanId())) {
                McmTkTenkenEntity input = tenkenList.stream().filter(t -> sameId(t.getTkTenkenId(), stored.getTkTenkenId()))
                        .findFirst().orElse(null);
                if (input == null) {
                    // 【調査用】DBにあるが画面から送られていない点検行を特定する
                    org.slf4j.LoggerFactory.getLogger(Mcm1005uService.class).warn(
                            "[排他調査] 未送信の点検行: kikanId={} tenkenId={} kikikoseiId={} oyaCd={} / 送信tenkenIds={}",
                            period.getTkKikanId(), stored.getTkTenkenId(), stored.getKikikoseiId(), stored.getOyakikibunruiCd(),
                            tenkenList.stream().map(t -> String.valueOf(t.getTkTenkenId())).toList());
                    throw conflict();
                }
                checkVersion(input.getLastupdateDt(), stored.getLastupdateDt());
                inspectionCount++;
                if (!editableCostIds.contains(period.getTkKikanId())) continue;
                validateCount(input.getTenkenkaisu(), java.util.Arrays.stream(input.getTsuki()).filter("1"::equals).count(), "点検");
                validateMaxBytesIfChanged("備考", input.getBiko(), stored.getBiko(), 4000);
                String weekday = input.getTenkenkanoyobi();
                if (weekday != null && !java.util.Set.of("", "1", "2", "3", "4").contains(weekday) && !java.util.Objects.equals(weekday, stored.getTenkenkanoyobi()))
                    throw new InputCheckException("点検の可能曜日を一覧から選択してください。");
                McmTkTenkenEntity storedBefore = copyBean(stored, McmTkTenkenEntity::new);
                stored.setTenkenkaisu(input.getTenkenkaisu()); stored.setTenkenkanoyobi(weekday == null || weekday.isEmpty() ? null : weekday);
                String yakan = (storedBefore.getYakantaioumu() == null && "0".equals(input.getYakantaioumu()))
                        ? null : input.getYakantaioumu();
                stored.setYakantaioumu(yakan); stored.setBiko(input.getBiko()); stored.setTsuki(input.getTsuki());
                // Validate only changed selections. Existing retired choices remain displayable.
                for (BigDecimal company : java.util.Arrays.asList(input.getHoshugaishaId(),input.getYakanhoshugaishaId())) {
                    if (company != null && company.compareTo(BigDecimal.valueOf(-1)) != 0 && !sameId(company,stored.getHoshugaishaId()) && !sameId(company,stored.getYakanhoshugaishaId())
                            && !maintenanceCompanies(period.getTkKikanId(),null).containsKey(uiId(company)))
                        throw new InputCheckException("保守会社を一覧から選択してください。");
                }
                // null = field absent (older form); -1 = explicitly cleared dropdown.
                if (input.getHoshugaishaId() != null) stored.setHoshugaishaId(input.getHoshugaishaId().signum() < 0 ? null : input.getHoshugaishaId());
                if (input.getYakanhoshugaishaId() != null) stored.setYakanhoshugaishaId(input.getYakanhoshugaishaId().signum() < 0 ? null : input.getYakanhoshugaishaId());
                // 月チェックは点検明細に保持されるため、tsuki は別途DBの現在値と比較する。
                boolean rowChanged = !sameValues(storedBefore, stored, Set.of("tsuki"));
                boolean monthsChanged = !sameMonths(repository.findTenkenMeisaiTsukiMonths(stored.getTkTenkenId()), input.getTsuki());
                if (rowChanged) inspectionRowUpdates.add(stored);
                if (monthsChanged) inspectionMonthUpdates.add(stored);
                if (rowChanged || monthsChanged) changed = true;
            }
        }
        if (inspectionCount != tenkenList.size()) throw conflict();
        List<McmTkSiharaiEntity> paymentRowUpdates = new ArrayList<>();
        List<Integer> paymentMonthUpdateIndices = new ArrayList<>();
        for (int i = 0; i < siharaiList.size(); i++) {
            McmTkSiharaiEntity input = siharaiList.get(i);
            if (periods.stream().noneMatch(p -> sameId(p.getTkKikanId(), input.getTkKikanId()))) throw conflict();
            McmTkSiharaiEntity stored = repository.lockSiharai(input.getTkKikanId());
            if (stored == null || !sameId(stored.getTkSiharaiId(), input.getTkSiharaiId())) throw conflict();
            checkVersion(input.getLastupdateDt(), stored.getLastupdateDt());
            if (!editableCostIds.contains(input.getTkKikanId())) continue;
            validateCount(input.getKaisu(), java.util.Arrays.stream(siharaiTsukiList.get(i)).filter(Boolean.TRUE::equals).count(), "支払");
            validateMaxBytesIfChanged("備考", input.getBiko(), stored.getBiko(), 4000);
            boolean rowChanged = !sameValue(stored.getKaisu(), input.getKaisu()) || !sameValue(stored.getBiko(), input.getBiko());
            boolean monthsChanged = !sameMonths(repository.findSiharaiMeisaiTsukiMonths(stored.getTkSiharaiId()), siharaiTsukiList.get(i));
            if (rowChanged) paymentRowUpdates.add(input);
            if (monthsChanged) paymentMonthUpdateIndices.add(i);
            if (rowChanged || monthsChanged) changed = true;
        }
        // 契約ヘッダーと期間の変更有無（次回更新日は期間から導出される値のため比較対象外）。
        boolean contractChanged = !sameValues(currentBefore, current, Set.of("jikaikosinDt"));
        boolean contractNeedsUpdate = contractChanged || !sameValue(currentBefore.getJikaikosinDt(), current.getJikaikosinDt());
        if (contractChanged || !changedPeriods.isEmpty()) changed = true;
        // 【不具合修正 #513】実質的な変更がない場合は更新SQLを実行せず中止する（VB: CPDataNotChangedException）。
        if (requireChange && !changed) throw new DataNotChangedException(FWM_0010E_NOT_CHANGED);
        // Validation of the entire form precedes writes. Any later failure rolls back all updates.
        if (contractNeedsUpdate) repository.updateKeiyaku(current, loginUser);
        for (McmTkKikanEntity period : changedPeriods) repository.updateKikan(period, loginUser);
        for (McmTkTenkenEntity inspection : inspectionRowUpdates) repository.updateTenken(inspection, loginUser);
        for (McmTkTenkenEntity inspection : inspectionMonthUpdates) {
            McmTkKikanEntity period = periods.stream().filter(p -> sameId(p.getTkKikanId(), inspection.getTkKikanId())).findFirst().orElseThrow();
            boolean[] months = new boolean[12];
            for (int i = 0; i < 12; i++) months[i] = "1".equals(inspection.getTsukiAt(i));
            repository.saveMonthChecks(true, inspection.getTkTenkenId(), period.getKaisiDt(), period.getSyuryoDt(), months, loginUser);
        }
        for (McmTkSiharaiEntity payment : paymentRowUpdates) repository.updateSiharai(payment, loginUser);
        for (int i : paymentMonthUpdateIndices) {
            McmTkSiharaiEntity payment = siharaiList.get(i);
            McmTkKikanEntity period = periods.stream().filter(p -> sameId(p.getTkKikanId(), payment.getTkKikanId())).findFirst().orElseThrow();
            boolean[] months = new boolean[12];
            for (int m = 0; m < 12; m++) months[m] = Boolean.TRUE.equals(siharaiTsukiList.get(i)[m]);
            repository.saveMonthChecks(false, payment.getTkSiharaiId(), period.getKaisiDt(), period.getSyuryoDt(), months, loginUser);
        }
        // Attachment names/paths/status are read-only; never trust hidden values as updates.
    }

    /** Both actions share one transaction: failed application cannot leave a partial save. */
    @Transactional(rollbackFor = Exception.class)
    public void saveAndSinsei(McmTkKeiyakuEntity contract, List<McmTkKikanEntity> periods,
            List<McmTkTenkenEntity> inspections, List<McmTkSiharaiEntity> payments,
            List<Boolean[]> months, List<McmTkTenpuEntity> attachments, BigDecimal selectedPeriod, String user) {
        saveAndSinseiInternal(contract,periods,inspections,payments,months,attachments,selectedPeriod,user,Set.of(),Set.of());
    }

    private void saveAndSinseiInternal(McmTkKeiyakuEntity contract,List<McmTkKikanEntity> periods,
            List<McmTkTenkenEntity> inspections,List<McmTkSiharaiEntity> payments,List<Boolean[]> months,
            List<McmTkTenpuEntity> attachments,BigDecimal selectedPeriod,String user,Set<BigDecimal> originallyEditable,Set<BigDecimal> originallyEditableCosts) {
        // Check approval preconditions before the first write as well as inside sinsei.
        var current = repository.lockKeiyaku(contract.getTkKeiyakuId());
        if (!canUpdate(user) || !canEditDetails(current)) throw new McmBusinessException("現在の状態では申請できません。");
        var files = repository.findTenpuByKikanId(selectedPeriod);
        if (contract.getKaiyakuDt() == null && files.stream().anyMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai())))
            throw new McmBusinessException("再申請はできません。期間タブを作成し直して下さい。");
        if (files.stream().noneMatch(a -> McmConstants.SHONINJOTAI_SAKUSEICHU_CD.equals(a.getShoninjotai()) || McmConstants.SHONINJOTAI_SASHIMODOSHI_CD.equals(a.getShoninjotai())))
            throw new McmBusinessException("契約依頼資料を添付してください。");
        saveInternal(contract, periods, inspections, payments, months, attachments, user, originallyEditable, originallyEditableCosts, false);
        sinsei(contract.getTkKeiyakuId(), selectedPeriod, user);
    }

    /**
     * 【VB準拠 通番1387】CPValidate.xml KEIYAKUJIKANTAI（Decimal・桁2・min0・max24、Required=False）を
     *   CPValidateUtilty.IsErrorCell と同じ順で確かめる：空は確かめない → IsNumeric（FWM_0003E）→ 入力した文字数2以下（FWM_0002E）
     *   → 0以上（FWM_0004E）→ 24以下（FWM_0005E）。値は入力したまま保存する（旧も文字の列にそのまま書く）。
     */
    private void validateContractHours(String value) {
        if (value == null || value.isEmpty() || value.isBlank()) return;
        BigDecimal number = vbNumeric(value);
        if (number == null) throw new InputCheckException("保守契約時間帯は数値で入力してください。");
        if (value.length() > 2) throw new InputCheckException("保守契約時間帯は2桁以下で入力してください。");
        if (number.signum() < 0) throw new InputCheckException("保守契約時間帯は0より大きい値を入力してください。");
        if (number.compareTo(new BigDecimal("24")) > 0) throw new InputCheckException("保守契約時間帯は24より小さい値を入力してください。");
    }

    /** 【通番316】登録のときは、値を変えた欄だけを確かめる（旧は欄を離れたとき、値が変わったときだけ確かめる）。 */
    private void validateContractHoursIfChanged(String value, String stored) {
        if (!sameValue(value, stored)) validateContractHours(value);
    }

    /**
     * VB の IsNumeric（日本語の環境）に近い判定。前後の空白（全角を含む）、全角の数字・記号、先頭の符号、
     * 通貨記号（¥・￥・\）、3桁区切りの「,」、小数点、指数を受け付ける。数値でなければ null。
     */
    static BigDecimal vbNumeric(String value) {
        if (value == null) return null;
        StringBuilder sb = new StringBuilder();
        for (char ch : value.toCharArray()) {
            if (ch >= '０' && ch <= '９') ch = (char) (ch - '０' + '0');
            else if (ch == '＋') ch = '+'; else if (ch == '－' || ch == 'ー' || ch == '−') ch = '-';
            else if (ch == '．') ch = '.'; else if (ch == '，') ch = ',';
            else if (ch == 'Ｅ') ch = 'E'; else if (ch == 'ｅ') ch = 'e';
            else if (ch == '　') ch = ' ';
            sb.append(ch);
        }
        String s = sb.toString().trim();
        String sign = "";
        if (s.startsWith("+") || s.startsWith("-")) { sign = s.substring(0, 1); s = s.substring(1).trim(); }
        if (s.startsWith("¥") || s.startsWith("￥") || s.startsWith("\\")) s = s.substring(1).trim();
        if (sign.isEmpty() && (s.startsWith("+") || s.startsWith("-"))) { sign = s.substring(0, 1); s = s.substring(1).trim(); }
        if (!s.matches("(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)?(?:\\.[0-9]*)?(?:[eE][+-]?[0-9]+)?") || !s.matches(".*[0-9].*")
                || s.matches("[eE].*") || s.matches("\\.[eE].*")) return null;
        try { return new BigDecimal(sign + s.replace(",", "")); } catch (NumberFormatException ex) { return null; }
    }

    private void validateCount(BigDecimal count, long checked, String label) {
        if (count != null) {
            // 【VB準拠 通番315・1384】CPValidateUtilty.IsErrorCell（KAISU：桁2・0～12）の順と文言（FWM_0002E・0004E・0005E、項目名「回数」）。
            if (count.toPlainString().length() > 2) throw new InputCheckException("回数は2桁以下で入力してください。");
            if (count.signum() < 0) throw new InputCheckException("回数は0より大きい値を入力してください。");
            if (count.compareTo(new BigDecimal("12")) > 0) throw new InputCheckException("回数は12より小さい値を入力してください。");
        }
        BigDecimal effective = count == null ? BigDecimal.ZERO : count;
        if (effective.compareTo(BigDecimal.valueOf(checked)) < 0)
            throw new InputCheckException(label + "回数と月のチェックの数が一致していません。");
    }

    public boolean canEditDetails(McmTkKeiyakuEntity contract) {
        return contract != null && entryMode(contract.getTkKeiyakuId()) != 5 && entryMode(contract.getTkKeiyakuId()) != 6 && !McmConstants.JOTAI_HAKI.equals(contract.getJotai())
                && !McmConstants.JOTAI_KAIYAKU.equals(contract.getJotai())
                && !McmConstants.SHONINJOTAI_SHINSACHU_CD.equals(contract.getShoninjotai())
                && !McmConstants.SHONINJOTAI_SHONINCHU_CD.equals(contract.getShoninjotai());
    }

    public boolean canEditPeriodCosts(McmTkKeiyakuEntity contract, McmTkKikanEntity period) {
        return contract != null && period != null && canSave(contract)
                && (isUnlocked(contract.getTkKeiyakuId())
                    || (period.getTkKikanId() != null && period.getTkKikanId().signum() < 0)
                    || (period.getSyuryoDt() != null && !period.getSyuryoDt().toLocalDate().isBefore(java.time.LocalDate.now())));
    }

    /** VB View: only the latest current/unapproved future tab permits period and attachment edits. */
    public boolean canEditPeriodDetails(McmTkKeiyakuEntity contract, McmTkKikanEntity period,
            List<McmTkKikanEntity> periods) {
        if (!canEditWithUnlock(contract) || period == null || periods.isEmpty()) return false;
        if (isUnlocked(contract.getTkKeiyakuId())) return true;
        if (period.getTkKikanId().signum() < 0) return true; // Unsaved selection tab.
        if (!sameId(period.getTkKikanId(), periods.get(periods.size() - 1).getTkKikanId())) return false;
        var today = java.time.LocalDate.now();
        if (period.getKaisiDt() == null || period.getSyuryoDt() == null || period.getSyuryoDt().toLocalDate().isBefore(today)) return false;
        return !period.getKaisiDt().toLocalDate().isAfter(today)
                || repository.findTenpuByKikanId(period.getTkKikanId()).stream()
                    .noneMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai()));
    }

    public boolean canChangePeriod(McmTkKeiyakuEntity contract, McmTkKikanEntity period, List<McmTkKikanEntity> periods) {
        if (contract == null || period == null || periods.isEmpty()) return false;
        if (isUnlocked(contract.getTkKeiyakuId())) return true;
        if (entryMode(contract.getTkKeiyakuId()) == 6 || !sameId(period.getTkKikanId(),periods.get(periods.size()-1).getTkKikanId())) return false;
        if (canEditDetails(contract)) return true;
        var today=java.time.LocalDate.now();
        return period.getSyuryoDt()!=null && period.getSyuryoDt().toLocalDate().isBefore(today)
            || period.getKaisiDt()!=null && period.getKaisiDt().toLocalDate().isAfter(today)
               && repository.findTenpuByKikanId(period.getTkKikanId()).stream().anyMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai()));
    }

    public void checkAttachmentEditable(McmTkKeiyakuEntity contract, BigDecimal periodId) {
        var periods = repository.findKikanByKeiyakuId(contract.getTkKeiyakuId());
        var period = periods.stream().filter(p -> sameId(p.getTkKikanId(), periodId)).findFirst().orElseThrow(Mcm1005uService::conflict);
        if (!canEditPeriodDetails(contract, period, periods)) throw new McmBusinessException("現在の状態では添付ファイルを変更できません。");
    }

    private static boolean sameId(BigDecimal left, BigDecimal right) {
        return left != null && right != null && left.compareTo(right) == 0;
    }

    private static ExclusiveControlException conflict() {
        return new ExclusiveControlException("他のユーザがデータを変更した可能性があります。処理をやり直してください。");
    }

    private static void checkVersion(LocalDateTime expected, LocalDateTime actual) {
        if (!java.util.Objects.equals(expected, actual)) throw conflict();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> loadKikiList(BigDecimal periodId) {
        return repository.findKikiList(periodId);
    }

    // ===================================================================
    // 添付ファイル削除
    // ===================================================================

    @Transactional(rollbackFor = Exception.class)
    public void deleteTenpu(BigDecimal tkTenpuId, BigDecimal contractId, String loginUser) {
        if (!canUpdate(loginUser)) throw new McmBusinessException("権限がないため実行できません。");
        McmTkKeiyakuEntity contract = repository.lockKeiyaku(contractId);
        if (contract == null) throw conflict();

        McmTkTenpuEntity attachment = repository.findKikanByKeiyakuId(contractId).stream()
                .flatMap(p -> repository.findTenpuByKikanId(p.getTkKikanId()).stream())
                .filter(a -> sameId(a.getTkTenpuId(), tkTenpuId)).findFirst().orElseThrow(Mcm1005uService::conflict);
        // 画面表示後に状態が変わった場合も、承認済み等は削除確認と同じ文言で中止する。
        if (java.util.Set.of(McmConstants.SHONINJOTAI_SHINSACHU_CD,
                McmConstants.SHONINJOTAI_SHONINCHU_CD, McmConstants.SHONINJOTAI_SHONINZUMI_CD)
                .contains(String.valueOf(attachment.getShoninjotai())))
            throw new McmBusinessException("承認済みのファイルの為、削除できません。");
        if (!canEditWithUnlock(contract)) throw new McmBusinessException("現在の状態では削除できません。");
        checkAttachmentEditable(contract, attachment.getTkKikanId());
        if (!McmConstants.SHONINJOTAI_SAKUSEICHU_CD.equals(attachment.getShoninjotai())
                && !McmConstants.SHONINJOTAI_SASHIMODOSHI_CD.equals(attachment.getShoninjotai()))
            throw new McmBusinessException("承認処理中または承認済みの添付ファイルは削除できません。");
        repository.deleteTenpu(tkTenpuId);
    }

    // ===================================================================
    // MCM1006U 連携: 変更ボタン用 Delivery 構築
    // 元VB: Mcm1005uTabControl.vb HenkoButton_Click — buildDelivery相当
    // ===================================================================

    /**
     * 変更ボタン押下時に MCM1006U へ渡す Delivery Form を構築する。
     * 期間に既存の機器レコードが存在する場合はその内容を全て checkFlg=1 でセットする。
     * seniMotoKbn=1(INSERT) の場合はkiki行なし、seniMotoKbn=2(TAB_HENKO) の場合は既存行をロード。
     */
    /**
     * 【VB準拠 通番1461】Mcm1005uTabControl.HenkoButton_Click・Mcm1005uScreen.TabHenkoButtonClick が MCM1006U へ渡す欄の値。
     *   ・納入先ID・コード・名、プラントID、サポートID、プラント名：getPlantJoho（プラントIDでマスタを読み直した今の値）。
     *     1件でなければ旧と同じく空の値（IDは0）になる。
     *   ・取引先名：MCM1005U が受け取って画面に出している値（DeliveryValue.TorihikisakiNK）。
     *   ・契約NO：MCM1005U の契約NO の欄の文字（KEIYAKU_NOTextBox.Text。登録していない変更も含む）。
     *   プラントIDは選んだ期間の値を使う（旧の MCM1005U が受けたプラントIDの扱いは Task 048）。
     *   取引先ID・コードは、新の MCM1005U が呼出元の値を持たないため、期間の値のまま。
     * @param torihikisakiNk MCM1005U の取引先の欄の値（null なら変えない）
     * @param keiyakuNo      MCM1005U の契約NO の欄の値（null なら変えない）
     */
    public void applyMcm1006uHeader(Mcm1006uForm delivery, BigDecimal plantId, String torihikisakiNk, String keiyakuNo) {
        var plant = repository.findPlantJoho(plantId);
        if (plant != null) {
            delivery.setNonyusakiId(toBD(plant.get("NONYUSAKI_ID")));
            delivery.setNonyusakiCd(str(plant.get("NONYUSAKI_CD")));
            delivery.setNonyusakiNk(str(plant.get("NONYUSAKI_NK")));
            delivery.setPlantId(toBD(plant.get("PLANT_ID")));
            delivery.setSupportId(str(plant.get("SUPPORT_ID")));
            delivery.setPlantNk(str(plant.get("PLANT_NK")));
        } else {
            delivery.setNonyusakiId(BigDecimal.ZERO);
            delivery.setNonyusakiCd(null);
            delivery.setNonyusakiNk(null);
            delivery.setPlantId(BigDecimal.ZERO);
            delivery.setSupportId(null);
            delivery.setPlantNk(null);
        }
        if (torihikisakiNk != null) delivery.setTorihikisakiNk(torihikisakiNk);
        if (keiyakuNo != null) delivery.setKeiyakuNo(keiyakuNo);
    }

    @Transactional(readOnly = true)
    public Mcm1006uForm buildMcm1006uDelivery(McmTkKikanEntity kikan, McmTkKeiyakuEntity keiyaku,
                                               int seniMotoKbn, String kaisiDt, String syuryoDt) {
        Mcm1006uForm form = new Mcm1006uForm();
        form.setSelectionVersion(repository.selectionVersion(keiyaku.getTkKeiyakuId(), false));
        form.setSeniMotoKbn(seniMotoKbn);
        form.setNonyusakiId(kikan.getNonyusakiId());
        form.setNonyusakiCd(kikan.getNonyusakiCd());
        form.setNonyusakiNk(kikan.getNonyusakiNk());
        form.setPlantId(kikan.getPlantId());
        form.setSupportId(kikan.getSupportId());
        form.setPlantNk(kikan.getPlantNk());
        form.setTorihikisakiId(kikan.getTorihikisakiId());
        form.setTorihikisakiCd(kikan.getTorihikisakiCd());
        form.setTorihikisakiNk(kikan.getTorihikisakiNk());
        form.setKeiyakuNo(keiyaku.getKeiyakuNo());
        form.setTkKeiyakuId(keiyaku.getTkKeiyakuId());
        form.setTkKikanId(kikan.getTkKikanId());
        form.setKaisiDt(kaisiDt);
        form.setSyuryoDt(syuryoDt);

        if (seniMotoKbn == 2 && kikan.getTkKikanId() != null) {
            // 既存機器レコードを読み込み delivery にセット（restoreCheckState で利用される）
            BigDecimal tkKikanId = kikan.getTkKikanId();
            List<Mcm1006uForm.KoseiRowForm> koseiRows = new ArrayList<>();
            List<Mcm1006uForm.MeisaiRowForm> meisaiRows = new ArrayList<>();
            List<Mcm1006uForm.KotaiRowForm> kotaiRows = new ArrayList<>();
            List<Mcm1006uForm.TankaRowForm> tankaRows = new ArrayList<>();

            for (java.util.Map<String, Object> r : repository.findKoseiRawByKikanId(tkKikanId)) {
                Mcm1006uForm.KoseiRowForm row = new Mcm1006uForm.KoseiRowForm();
                row.setKikikoseiId(toBD(r.get("KIKIKOSEI_ID")));
                row.setKikikoseiNk(str(r.get("KIKIKOSEI_NK")));
                row.setSetNm(str(r.get("SET_NM")));
                row.setTehaiseiban(str(r.get("TEHAISEIBAN")));
                row.setHyojijun(toBD(r.get("HYOJIJUN")));
                row.setTkKikikoseiId(toBD(r.get("TK_KIKIKOSEI_ID")));
                row.setCheckFlg(1);
                row.setCheckFlgOld(1);
                koseiRows.add(row);
            }
            for (java.util.Map<String, Object> r : repository.findMeisaiRawByKikanId(tkKikanId)) {
                Mcm1006uForm.MeisaiRowForm row = new Mcm1006uForm.MeisaiRowForm();
                row.setKikikoseiId(toBD(r.get("KIKIKOSEI_ID")));
                row.setKikimeisaiId(toBD(r.get("KIKIMEISAI_ID")));
                row.setSeizomakerId(toBD(r.get("SEIZOMAKER_ID")));
                row.setSeizomakerNk(str(r.get("SEIZOMAKER_NK")));
                row.setKikihinmeiNk(str(r.get("KIKIHINMEI_NK")));
                row.setKikikatashiki(str(r.get("KIKIKATASHIKI")));
                row.setSuryoNm(toBD(r.get("SURYO_NM")));
                row.setTkKikikoseiId(toBD(r.get("TK_KIKIKOSEI_ID")));
                row.setTkKikimeisaiId(toBD(r.get("TK_KIKIMEISAI_ID")));
                row.setCheckFlg(1);
                row.setCheckFlgOld(1);
                meisaiRows.add(row);
            }
            for (java.util.Map<String, Object> r : repository.findKotaiRawByKikanId(tkKikanId)) {
                Mcm1006uForm.KotaiRowForm row = new Mcm1006uForm.KotaiRowForm();
                row.setKikikoseiId(toBD(r.get("KIKIKOSEI_ID")));
                row.setKikimeisaiId(toBD(r.get("KIKIMEISAI_ID")));
                row.setKotaikanriId(toBD(r.get("KOTAIKANRI_ID")));
                row.setKotaiNk(str(r.get("KOTAI_NK")));
                row.setSerialNo(str(r.get("SERIAL_NO")));
                row.setTkKikikoseiId(toBD(r.get("TK_KIKIKOSEI_ID")));
                row.setTkKikimeisaiId(toBD(r.get("TK_KIKIMEISAI_ID")));
                row.setTkKotaimeisaiId(toBD(r.get("TK_KOTAIMEISAI_ID")));
                row.setCheckFlg(1);
                row.setCheckFlgOld(1);
                kotaiRows.add(row);
            }
            for (java.util.Map<String, Object> r : repository.findTankaRawByKikanId(tkKikanId)) {
                Mcm1006uForm.TankaRowForm row = new Mcm1006uForm.TankaRowForm();
                row.setKikikoseiId(toBD(r.get("KIKIKOSEI_ID")));
                row.setKikimeisaiId(toBD(r.get("KIKIMEISAI_ID")));
                row.setTmKikimeisaiId(toBD(r.get("TM_KIKIMEISAI_ID")));
                row.setTmTankaId(toBD(r.get("TM_TANKA_ID")));
                row.setTkKikikoseiId(toBD(r.get("TK_KIKIKOSEI_ID")));
                row.setTkKikimeisaiId(toBD(r.get("TK_KIKIMEISAI_ID")));
                row.setTkTankaId(toBD(r.get("TK_TANKA_ID")));
                row.setCheckFlg(1);
                row.setCheckFlgOld(1);
                tankaRows.add(row);
            }
            form.setKoseiRows(koseiRows);
            form.setMeisaiRows(meisaiRows);
            form.setKotaiRows(kotaiRows);
            form.setTankaRows(tankaRows);

            // 既存の TM_KEIYAKUJIKAN_ID リストをセット（step1 見積選択の初期チェック用）
            List<BigDecimal> tmKjIds = repository.findTmKeiyakujikanIdsByKikanId(tkKikanId);
            form.setTmKeiyakujikanIds(tmKjIds);
        }
        if (!form.getSelectionVersion().equals(repository.selectionVersion(keiyaku.getTkKeiyakuId(), false))) throw conflict();
        return form;
    }

    private BigDecimal toBD(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        return new BigDecimal(v.toString());
    }

    private String str(Object v) {
        return v == null ? null : v.toString();
    }

    // ===================================================================
    // MCM1006U 連携: 選定結果適用
    // 元VB: Mcm1005uTabControl.vb — applyMcm1006uResult 相当
    // ===================================================================

    /**
     * MCM1006U（取引先契約機器選定）の選定結果を DB に適用する。
     * 元VB: MCM1005Uタブ内 TabHenkoButtonClick → SearchInsert/setKikiKoseiDataTable等
     *
     * VB版は CHECK_FLG_OLD と CHECK_FLG の比較により、行単位で
     *   OFF→ON: 新規追加, ON→OFF: 該当行削除, ON→ON: 値のみ更新（既存IDは維持）
     * を行い、全削除・再登録は行わない。既存機器（TK_KIKIKOSEI_ID等）や
     * その関連データ（点検情報等）を安全に維持するため、Java版もこの差分更新方式を踏襲する。
     *
     * 対象期間に既存機器が1件も無い場合（新規期間からの起動）は、
     * 全行が CHECK_FLG_OLD=OFF として扱われるため、結果的に全行が新規追加となる。
     */
    @Transactional(rollbackFor = Exception.class)
    public BigDecimal applyMcm1006uResult(Mcm1006uForm result, String loginUser) {
        if (!canUpdate(loginUser)) throw new McmBusinessException("権限がないため実行できません。");
        if (result == null || result.getTkKeiyakuId() == null || result.getTkKikanId() == null) throw conflict();
        BigDecimal tkKikanId = result.getTkKikanId();
        // 選定画面を開いている間の承認・契約状態変更を保存直前にも確認する。
        var current = repository.lockKeiyaku(result.getTkKeiyakuId());
        if (current == null) throw conflict();
        var periods = repository.lockKikanList(result.getTkKeiyakuId());
        var originalPeriodId = tkKikanId;
        var period = periods.stream().filter(p -> sameId(p.getTkKikanId(), originalPeriodId)).findFirst().orElseThrow(Mcm1005uService::conflict);
        if (!canChangePeriod(current, period, periods)) throw new McmBusinessException("現在の期間では変更できません。");
        if (result.getSelectionVersion() == null
                || !result.getSelectionVersion().equals(repository.selectionVersion(current.getTkKeiyakuId(), true))) throw conflict();
        // 失敗時にセッションの選定結果を壊さないよう作業用コピーを使う。
        result = copySelection(result);
        period = prepareSelectionPeriod(result, period, periods, loginUser);
        tkKikanId = period.getTkKikanId();

        persistSelectionRows(result, tkKikanId, loginUser);
        repository.refreshNextRenewal(current.getTkKeiyakuId(), loginUser);
        return tkKikanId;
    }

    private void persistSelectionRows(Mcm1006uForm result, BigDecimal tkKikanId, String loginUser) {

        // kikikoseiId → 新規追加したTK_KIKIKOSEI_ID マッピング（既存の場合は既存IDが入る）
        // JDBC decimals may have a different scale from the delivery (5 vs 5.0000).
        Map<BigDecimal, BigDecimal> koseiIdMap = new java.util.TreeMap<>();
        // kikimeisaiId → 新規追加/既存のTK_KIKIMEISAI_ID マッピング
        Map<BigDecimal, BigDecimal> meisaiIdMap = new java.util.TreeMap<>();

        diffApplyKosei(result, tkKikanId, loginUser, koseiIdMap);
        diffApplyMeisai(result, tkKikanId, loginUser, koseiIdMap, meisaiIdMap);
        synchronizeInspections(result, tkKikanId, loginUser, koseiIdMap);
        diffApplyKotai(result, tkKikanId, loginUser, koseiIdMap, meisaiIdMap);
        diffApplyTanka(result, tkKikanId, loginUser, koseiIdMap, meisaiIdMap);
        BigDecimal discount = repository.sumQuoteDiscount(result.getTmKikanIds());
        result.setSyusseinebikiGokei(discount);
        repository.refreshPeriodTotals(tkKikanId, discount, loginUser);
    }

    /** VB CalledFromForwardScreen: current/past/approved periods retain their equipment history. */
    private McmTkKikanEntity prepareSelectionPeriod(Mcm1006uForm result, McmTkKikanEntity period,
            List<McmTkKikanEntity> periods, String user) {
        String error = validation.validateField("期間開始日", result.getKaisiDt(), true, com.daifuku.mcm.common.AppConstants.VALIDATE_TYPE_DATE, 10, 0);
        if (error == null) error = validation.validateField("期間終了日", result.getSyuryoDt(), true, com.daifuku.mcm.common.AppConstants.VALIDATE_TYPE_DATE, 10, 0);
        if (error != null) throw new InputCheckException(error);
        var fmt = java.time.format.DateTimeFormatter.ofPattern("uuuu/MM/dd").withResolverStyle(java.time.format.ResolverStyle.STRICT);
        java.time.LocalDate start, end;
        try {
            start = java.time.LocalDate.parse(result.getKaisiDt(), fmt);
            end = java.time.LocalDate.parse(result.getSyuryoDt(), fmt);
        } catch (RuntimeException ex) { throw new InputCheckException("契約期間を正しく入力してください。"); }
        if (end.isBefore(start)) throw new InputCheckException("終了日が開始日より前になっています。");
        if (period.getKaisiDt() == null || period.getSyuryoDt() == null) throw conflict();
        boolean unlocked = isUnlocked(result.getTkKeiyakuId());
        var latest = periods.stream().filter(p -> p.getYukoFlg() == null || p.getYukoFlg().signum() == 0)
                .max(java.util.Comparator.comparing(McmTkKikanEntity::getTkKikanId)).orElse(null);
        if (!unlocked && (latest == null || !sameId(latest.getTkKikanId(), period.getTkKikanId())))
            throw new InputCheckException("最新の有効な期間から機器を変更してください。");
        validateChangeStart(period, periods, start);
        boolean approved = repository.findTenpuByKikanId(period.getTkKikanId()).stream()
                .anyMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai()));
        boolean newPeriod = !period.getKaisiDt().toLocalDate().isAfter(java.time.LocalDate.now()) || approved;
        if (newPeriod) {
            BigDecimal plantId = result.getPlantId() != null ? result.getPlantId() : period.getPlantId();
            BigDecimal supplierId = result.getTorihikisakiId() != null ? result.getTorihikisakiId() : period.getTorihikisakiId();
            var next = repository.newContractPeriod(plantId, supplierId);
            next.setTkKeiyakuId(period.getTkKeiyakuId());
            next.setTkKikanId(repository.getMaxKikanId().add(BigDecimal.ONE));
            next.setYukoFlg(BigDecimal.ZERO);
            repository.fillContractTerms(next, result.getTmKeiyakujikanIds());
            next.setKaisiDt(start.atStartOfDay()); next.setSyuryoDt(end.atStartOfDay());
            repository.insertKikan(next, user);
            // 元期間と同日またはそれ以前への変更では元期間を無効とする。
            // 【VB準拠】Mcm1005uTabControl.vb:1630-1707 TekiyoButtonUpdate は元期間の SYURYO_DT を変更しない
            if (!start.isAfter(period.getKaisiDt().toLocalDate())) period.setYukoFlg(BigDecimal.ONE);
            repository.updateKikan(period, user);
            var payment = new McmTkSiharaiEntity();
            payment.setTkSiharaiId(repository.getMaxSiharaiId().add(BigDecimal.ONE));
            payment.setTkKikanId(next.getTkKikanId()); payment.setKaisu(null);
            repository.insertSiharai(payment, user);
            // 新しい期間には選定された内容のみを登録。旧期間の子レコードは変更しない。
            result.getKoseiRows().forEach(r -> r.setCheckFlgOld(0));
            result.getMeisaiRows().forEach(r -> r.setCheckFlgOld(0));
            result.getKotaiRows().forEach(r -> r.setCheckFlgOld(0));
            result.getTankaRows().forEach(r -> r.setCheckFlgOld(0));
            result.setTankaDelRows(new ArrayList<>());
            result.setTkKikanId(next.getTkKikanId());
            return next;
        }
        // 【VB準拠】Mcm1005uScreen.vb:247-268 未承認未来タブ上書き時、前有効タブの開始日が変更適用開始日以前なら無効化する
        var prevActive = findPreviousActivePeriod(periods, period);
        if (prevActive != null && !start.isAfter(prevActive.getKaisiDt().toLocalDate())) {
            prevActive.setYukoFlg(BigDecimal.ONE);
            repository.updateKikan(prevActive, user);
        }
        period.setKaisiDt(start.atStartOfDay()); period.setSyuryoDt(end.atStartOfDay());
        repository.updateKikan(period, user);
        return period;
    }

    /** 対象期間の直前にある有効な期間タブを返す（VB: yukoTabIndexBack 相当）。 */
    private static McmTkKikanEntity findPreviousActivePeriod(List<McmTkKikanEntity> periods, McmTkKikanEntity target) {
        if (periods == null || target == null) return null;
        int idx = -1;
        for (int i = 0; i < periods.size(); i++) {
            if (sameId(periods.get(i).getTkKikanId(), target.getTkKikanId())) { idx = i; break; }
        }
        for (int i = idx - 1; i >= 0; i--) {
            McmTkKikanEntity p = periods.get(i);
            if (p.getYukoFlg() == null || p.getYukoFlg().signum() == 0) return p;
        }
        return null;
    }

    /** 【変換元】Mcm1005uTabControl.vb setKikiKoseiDataTable() */
    private void diffApplyKosei(Mcm1006uForm result, BigDecimal tkKikanId, String loginUser,
            Map<BigDecimal, BigDecimal> koseiIdMap) {
        BigDecimal koseiMaxId = repository.getMaxKikikoseiId();
        for (Mcm1006uForm.KoseiRowForm r : result.getKoseiRows()) {
            boolean wasOn = r.getCheckFlgOld() == 1;
            boolean isOn  = r.getCheckFlg() == 1;
            if (!wasOn && isOn) {
                // 新規追加
                koseiMaxId = koseiMaxId.add(BigDecimal.ONE);
                koseiIdMap.put(r.getKikikoseiId(), koseiMaxId);
                repository.insertKikikosei(koseiMaxId, tkKikanId,
                    r.getKikikoseiId(), r.getKikikoseiNk(), r.getSetNm(),
                    r.getTehaiseiban(), r.getHyojijun(), loginUser);
            } else if (wasOn && !isOn) {
                // 既存行削除（配下の機器明細・個体明細・単価・点検も削除）
                for (Map<String, Object> row : repository.findExistingKoseiByKikikoseiId(tkKikanId, r.getKikikoseiId())) {
                    repository.deleteKikikoseiById(toBD(row.get("TK_KIKIKOSEI_ID")));
                }
            } else if (wasOn && isOn) {
                // 既存行を維持し、値のみ更新
                for (Map<String, Object> row : repository.findExistingKoseiByKikikoseiId(tkKikanId, r.getKikikoseiId())) {
                    BigDecimal tkKikikoseiId = toBD(row.get("TK_KIKIKOSEI_ID"));
                    koseiIdMap.put(r.getKikikoseiId(), tkKikikoseiId);
                    repository.updateKikikosei(tkKikikoseiId, r.getKikikoseiNk(), r.getSetNm(),
                        r.getTehaiseiban(), loginUser);
                }
            }
        }
    }

    /** 【変換元】Mcm1005uTabControl.vb setKikiMeisaiDataTable() */
    private void diffApplyMeisai(Mcm1006uForm result, BigDecimal tkKikanId, String loginUser,
            Map<BigDecimal, BigDecimal> koseiIdMap, Map<BigDecimal, BigDecimal> meisaiIdMap) {
        BigDecimal meisaiMaxId = repository.getMaxKikimeisaiId();
        for (Mcm1006uForm.MeisaiRowForm r : result.getMeisaiRows()) {
            boolean wasOn = r.getCheckFlgOld() == 1;
            boolean isOn  = r.getCheckFlg() == 1;
            if (!wasOn && isOn) {
                BigDecimal newKoseiId = koseiIdMap.get(r.getKikikoseiId());
                if (newKoseiId == null) throw conflict();
                meisaiMaxId = meisaiMaxId.add(BigDecimal.ONE);
                meisaiIdMap.put(r.getKikimeisaiId(), meisaiMaxId);
                repository.insertKikimeisai(meisaiMaxId, newKoseiId,
                    r.getKikikoseiId(), r.getKikimeisaiId(),
                    r.getSeizomakerId(), r.getSeizomakerNk(),
                    r.getKikihinmeiNk(), r.getKikikatashiki(),
                    r.getSuryoNm(), r.getAtsukaikikiId(), r.getHyojijun(), loginUser);
            } else if (wasOn && !isOn) {
                for (Map<String, Object> row : repository.findExistingMeisaiByKikimeisaiId(tkKikanId, r.getKikimeisaiId())) {
                    repository.deleteKikimeisaiById(toBD(row.get("TK_KIKIMEISAI_ID")));
                }
            } else if (wasOn && isOn) {
                for (Map<String, Object> row : repository.findExistingMeisaiByKikimeisaiId(tkKikanId, r.getKikimeisaiId())) {
                    BigDecimal tkKikimeisaiId = toBD(row.get("TK_KIKIMEISAI_ID"));
                    meisaiIdMap.put(r.getKikimeisaiId(), tkKikimeisaiId);
                    repository.updateKikimeisai(tkKikimeisaiId, r.getKikihinmeiNk(), r.getKikikatashiki(),
                        r.getSuryoNm(), loginUser);
                }
            }
        }
    }

    private record InspectionGroup(BigDecimal component, String classification) { }

    private static InspectionGroup inspectionGroup(BigDecimal component, String classification) {
        return new InspectionGroup(component == null ? null : component.stripTrailingZeros(), classification);
    }

    /** 同じ構成・親分類で1点検。既存の点検ID、入力値、実施月を保持する。 */
    private void synchronizeInspections(Mcm1006uForm result, BigDecimal periodId, String user,
            Map<BigDecimal, BigDecimal> componentIds) {
        if (result.getMeisaiRows().isEmpty()) return;
        var selected = new HashMap<InspectionGroup, Mcm1006uForm.MeisaiRowForm>();
        var changed = new java.util.HashSet<InspectionGroup>();
        for (var row : result.getMeisaiRows()) {
            var key = inspectionGroup(row.getKikikoseiId(), row.getOyakikibunruiCd());
            if (row.getCheckFlg() == 1) selected.putIfAbsent(key, row);
            if (row.getCheckFlg() != row.getCheckFlgOld()) changed.add(key);
        }
        var stored = repository.lockTenkenList(periodId);
        var existing = new java.util.HashSet<InspectionGroup>();
        for (var row : stored) {
            var key = inspectionGroup(row.getKikikoseiId(), row.getOyakikibunruiCd());
            existing.add(key);
            if (changed.contains(key) && !selected.containsKey(key)) repository.deleteInspection(row.getTkTenkenId());
        }
        BigDecimal nextId = null;
        for (var key : changed) {
            if (existing.contains(key) || !selected.containsKey(key)) continue;
            var source = selected.get(key);
            var parentId = componentIds.get(source.getKikikoseiId());
            if (parentId == null || key.classification() == null) throw conflict();
            if (nextId == null) nextId = repository.getMaxTenkenId();
            nextId = nextId.add(BigDecimal.ONE);
            var row = newInspection(result, source);
            row.setTkTenkenId(nextId); row.setTkKikokoseiId(parentId); row.setTkKikanId(periodId);
            repository.insertTenken(row, user);
        }
    }

    /** 【変換元】Mcm1005uTabControl.vb setKotaimeisaiDataTable() */
    private void diffApplyKotai(Mcm1006uForm result, BigDecimal tkKikanId, String loginUser,
            Map<BigDecimal, BigDecimal> koseiIdMap, Map<BigDecimal, BigDecimal> meisaiIdMap) {
        BigDecimal kotaiMaxId = repository.getMaxKotaimeisaiId();
        for (Mcm1006uForm.KotaiRowForm r : result.getKotaiRows()) {
            boolean wasOn = r.getCheckFlgOld() == 1;
            boolean isOn  = r.getCheckFlg() == 1;
            if (!wasOn && isOn) {
                BigDecimal newKoseiId  = koseiIdMap.get(r.getKikikoseiId());
                BigDecimal newMeisaiId = meisaiIdMap.get(r.getKikimeisaiId());
                if (newKoseiId == null || newMeisaiId == null) throw conflict();
                kotaiMaxId = kotaiMaxId.add(BigDecimal.ONE);
                repository.insertKotaimeisai(kotaiMaxId, newKoseiId, newMeisaiId,
                    r.getKikikoseiId(), r.getKikimeisaiId(),
                    r.getKotaikanriId(), r.getKotaiNk(), r.getSerialNo(),
                    r.getItijinonyugDt(), r.getSetchibasyo(),
                    r.getTekkyoDt(),
                    // 【変換元】setKotaimeisaiDataTable(): BRAND_ID/BRAND_NK/BRANDKOSEI_ID/BRANDSYOSAI_NK を引き継ぐ
                    r.getBrandId(), r.getBrandNk(), r.getBrandkoseiId(), r.getBrandsyosaiNk(),
                    loginUser);
            } else if (wasOn && !isOn) {
                for (Map<String, Object> row : repository.findExistingKotaiByKotaikanriId(
                        tkKikanId, r.getKikimeisaiId(), r.getKotaikanriId())) {
                    repository.deleteKotaimeisaiById(toBD(row.get("TK_KOTAIMEISAI_ID")));
                }
            } else if (wasOn && isOn) {
                for (Map<String, Object> row : repository.findExistingKotaiByKotaikanriId(
                        tkKikanId, r.getKikimeisaiId(), r.getKotaikanriId())) {
                    repository.updateKotaimeisai(toBD(row.get("TK_KOTAIMEISAI_ID")),
                        r.getKotaiNk(), r.getSerialNo(), r.getItijinonyugDt(), r.getSetchibasyo(),
                        r.getTekkyoDt(), loginUser);
                }
            }
        }
    }

    /** 【変換元】Mcm1005uTabControl.vb setTankaDataTable()（tankaDelRowList＝期間不一致行削除を含む） */
    private void diffApplyTanka(Mcm1006uForm result, BigDecimal tkKikanId, String loginUser,
            Map<BigDecimal, BigDecimal> koseiIdMap, Map<BigDecimal, BigDecimal> meisaiIdMap) {
        BigDecimal tankaMaxId = repository.getMaxTankaId();
        for (Mcm1006uForm.TankaRowForm r : result.getTankaRows()) {
            boolean wasOn = r.getCheckFlgOld() == 1;
            boolean isOn  = r.getCheckFlg() == 1;
            if (!wasOn && isOn) {
                BigDecimal newKoseiId  = koseiIdMap.get(r.getKikikoseiId());
                BigDecimal newMeisaiId = meisaiIdMap.get(r.getKikimeisaiId());
                if (newKoseiId == null || newMeisaiId == null) throw conflict();
                tankaMaxId = tankaMaxId.add(BigDecimal.ONE);
                repository.insertTanka(tankaMaxId, newKoseiId, newMeisaiId,
                    r.getKikikoseiId(), r.getKikimeisaiId(),
                    r.getTmKikimeisaiId(), r.getTmTankaId(),
                    r.getPackFlg(), r.getKeiyakuNo(), r.getKeiyakunaiyo(),
                    r.getTorihosyujikanId(), r.getTenkenumu(),
                    r.getHosyuhoho(), r.getServicekeitai(),
                    r.getHyojunKin(), r.getSikiriKin(), r.getSuryoNm(),
                    r.getKaisiDt(), r.getSyuryoDt(), loginUser);
            } else if (wasOn && !isOn) {
                repository.deleteTankaByTmTankaId(tkKikanId, r.getTmTankaId());
            } else if (wasOn && isOn) {
                for (Map<String, Object> row : repository.findExistingTankaByTmTankaId(tkKikanId, r.getTmTankaId())) {
                    repository.updateTanka(toBD(row.get("TK_TANKA_ID")), r.getKaisiDt(), r.getSyuryoDt(),
                        r.getSuryoNm(), r.getHyojunKin(), r.getSikiriKin(), loginUser);
                }
            }
        }

        // 契約期間の見直しにより対象外となった単価行を削除する
        // 【変換元】Mcm1006u2Screen_Load() tankaDelRowList → setTankaDataTable() 末尾ループ
        if (result.getTankaDelRows() != null) {
            for (Mcm1006uForm.TankaRowForm r : result.getTankaDelRows()) {
                repository.deleteTankaByTmTankaId(tkKikanId, r.getTmTankaId());
            }
        }
    }

    // ===================================================================
    // 申請処理
    // 元VB: SinseiButton_Click
    //   MCM_TK_KEIYAKU.SHONINJOTAI → 審査中
    //   MCM_TK_KIKAN.YUKO_FLG      → 審査中(-1)
    //   MCM_TK_TENPU.SHONINJOTAI   → 審査中(作成中/差戻しのみ)
    // ===================================================================

    @Transactional(rollbackFor = Exception.class)
    public void sinsei(BigDecimal tkKeiyakuId, BigDecimal tkKikanId, String loginUser) {
        if (!canUpdate(loginUser)) throw new McmBusinessException("権限がないため実行できません。");
        McmTkKeiyakuEntity contract = repository.lockKeiyaku(tkKeiyakuId);
        McmTkKikanEntity applied = contract == null ? null : repository.findKikanByKeiyakuId(tkKeiyakuId).stream()
                .filter(p -> sameId(p.getTkKikanId(), tkKikanId)).findFirst().orElse(null);
        if (applied == null) throw conflict();
        if (!canEditDetails(contract)) throw new McmBusinessException("現在の状態では申請できません。");
        List<McmTkTenpuEntity> attachments = repository.findTenpuByKikanId(tkKikanId);
        if (contract.getKaiyakuDt() == null && attachments.stream().anyMatch(a -> McmConstants.SHONINJOTAI_SHONINZUMI_CD.equals(a.getShoninjotai())))
            throw new McmBusinessException("再申請はできません。期間タブを作成し直して下さい。");
        if (attachments.stream().noneMatch(a -> McmConstants.SHONINJOTAI_SAKUSEICHU_CD.equals(a.getShoninjotai()) || McmConstants.SHONINJOTAI_SASHIMODOSHI_CD.equals(a.getShoninjotai())))
            throw new McmBusinessException("契約依頼資料を添付してください。");
        repository.updateKeiyakuShoninjotai(tkKeiyakuId,
                McmConstants.SHONINJOTAI_SHINSACHU_CD, loginUser);
        repository.updateKikanShoninjotai(tkKikanId,
                new BigDecimal(McmConstants.YUKI_FLG_SHONIN), loginUser);
        repository.updateTenpuShoninjotaiToShinsachu(tkKikanId, loginUser);
        // 【VB準拠 通番1424】SinseiButton_Click（Mcm1005uScreen.vb 1222〜1250）：状態を書いた後、コミットの前に
        //   仕切合計を整数にし、審査依頼先を求めてメールを送る。ここでの例外（桁あふれ・担当者の輪・送信の失敗）は、
        //   旧と同じく申請（同じ操作で先にした登録も）を取り消す。
        sendShinsaMail(applied.getSikirigokeiKin(), loginUser);
    }

    @Autowired(required = false) private org.springframework.mail.javamail.JavaMailSender mailSender;

    /**
     * 【VB準拠 通番1424】CPCommonUtility.ToIntFromCharRemoveComma(SIKIRIGOKEI_KINCPTextBox.Text)。
     *   欄は C0 の書式（Mcm1005uTabControl.Designer.vb 1679）で、小数は四捨五入（中間は0から遠い方）した整数で出る。
     *   空は Nothing（0）。CInt は Integer の範囲を超えると OverflowException（文言は .NET のもの）。
     */
    static int vbDisplayedAmountToInt(BigDecimal amount) {
        if (amount == null) return 0;
        BigDecimal shown = amount.setScale(0, java.math.RoundingMode.HALF_UP);
        try {
            return shown.intValueExact();
        } catch (ArithmeticException ex) {
            throw new ArithmeticException("算術演算の結果オーバーフローが発生しました。");
        }
    }

    /**
     * 【VB準拠 通番1424】McmGetNewDataUtility.getShoninJoho（kingaku, ログインID, KEIYAKUSHONIN_KIN）と CPSendMailClass.sendMail。
     *   旧の SQL は CONNECT BY でログイン者から上位担当者（OYALOGIN_ID）をたどり、LEVEL>1 の行を LEVEL 順に読む。
     *   条件 NVL(申請者の KEIYAKUSHONIN_KIN, 999999999999) > 金額 は申請者の値で決まるため、宛先は直属の上位担当者（LEVEL 2）か、なし。
     *   送信元は申請者、宛先は上位担当者のメールアドレス（NULL は空）。どちらかが空なら送らない。
     *   CONNECT BY は担当者の輪で ORA-01436 になるため、輪があれば例外にする。
     *   旧はSMTPの設定（My.Settings.SmtpAddress・SmtpPort）が無ければ送らない。新はメール送信の設定（JavaMailSender）が無ければ送らない。
     */
    private void sendShinsaMail(BigDecimal sikirigokeiKin, String loginUser) {
        int kingaku = vbDisplayedAmountToInt(sikirigokeiKin);
        var applicant = repository.findTantoForMail(loginUser);
        if (applicant == null) return;
        var visited = new java.util.HashSet<String>();
        visited.add(String.valueOf(applicant.get("LOGIN_ID")));
        java.util.Map<String, Object> parent = null;
        Object nextId = applicant.get("OYALOGIN_ID");
        boolean first = true;
        while (nextId != null) {
            var row = repository.findTantoForMail(nextId.toString());
            if (row == null) break;
            if (!visited.add(String.valueOf(row.get("LOGIN_ID"))))
                throw new IllegalStateException("ORA-01436: CONNECT BY loop in user data");
            if (first) { parent = row; first = false; }
            nextId = row.get("OYALOGIN_ID");
        }
        if (parent == null) return;
        Object limitValue = applicant.get("KEIYAKUSHONIN_KIN");
        BigDecimal limit = limitValue == null ? new BigDecimal("999999999999") : new BigDecimal(limitValue.toString());
        if (limit.compareTo(BigDecimal.valueOf(kingaku)) <= 0) return;
        String from = applicant.get("MAILADDRESS") == null ? "" : applicant.get("MAILADDRESS").toString();
        String to = parent.get("MAILADDRESS") == null ? "" : parent.get("MAILADDRESS").toString();
        if (from.isEmpty() || to.isEmpty()) return;
        if (mailSender == null) return;
        var message = new org.springframework.mail.SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(McmConstants.TORI_SHINSA_TITLE);
        message.setText(McmConstants.TORI_SHINSA_BODY);
        mailSender.send(message);
    }
}
