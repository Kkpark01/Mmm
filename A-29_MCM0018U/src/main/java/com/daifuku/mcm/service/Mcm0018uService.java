package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.BaseService;
import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.constants.Mcm0018uConstants;
import com.daifuku.mcm.entity.AtsukaikikiEntity;
import com.daifuku.mcm.entity.AtsukaikikikoseiEntity;
import com.daifuku.mcm.form.Mcm0018uForm;
import com.daifuku.mcm.form.Mcm0018uForm.AtsukaikikiRowForm;
import com.daifuku.mcm.form.Mcm0018uForm.KoseiRowForm;
import com.daifuku.mcm.repository.AtsukaikikiRepository;
import com.daifuku.mcm.repository.AtsukaikikikoseiRepository;
import com.daifuku.mcm.repository.TantoRepository;

@Service
public class Mcm0018uService extends BaseService {

    private static final Logger log = LoggerFactory.getLogger(Mcm0018uService.class);

    @Autowired private AtsukaikikiRepository atsukaikikiRepository;
    @Autowired private AtsukaikikikoseiRepository koseiRepository;
    @Autowired private NamedParameterJdbcTemplate namedJdbcTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TantoRepository tantoRepository;

    private static final int IN_CHUNK_SIZE = 1000;

    /**
     * ログインID→担当者名の対応表を1リクエスト単位で構築する（スレッドセーフ）。
     * 【修正】登録者・更新者にログインIDがそのまま表示されていた不具合対応、および
     *   インスタンスフィールド共有による競合解消のためローカルMapで返す。
     */
    private void addLoginId(Set<String> ids, String loginId) {
        if (loginId == null || loginId.trim().isEmpty()) return;
        ids.add(loginId.trim());
    }

    private Map<String, String> loadTantoNameMap(Set<String> loginIds) {
        Map<String, String> map = new HashMap<>();
        if (namedJdbcTemplate == null || loginIds == null || loginIds.isEmpty()) return map;
        List<String> list = new ArrayList<>(loginIds);
        String sql = "SELECT LOGIN_ID, TANTO_NK FROM MCM.MCM_MO_TANTO WHERE LOGIN_ID IN (:loginIds)";
        for (int from = 0; from < list.size(); from += IN_CHUNK_SIZE) {
            List<String> sub = list.subList(from, Math.min(from + IN_CHUNK_SIZE, list.size()));
            MapSqlParameterSource params = new MapSqlParameterSource();
            params.addValue("loginIds", sub);
            namedJdbcTemplate.query(sql, params, rs -> {
                String id = rs.getString("LOGIN_ID");
                String nk = rs.getString("TANTO_NK");
                if (id != null && !id.trim().isEmpty() && nk != null && !nk.trim().isEmpty()) {
                    map.put(id.trim(), nk.trim());
                }
            });
        }
        return map;
    }

    /**
     * ログインID（CREATED_BY / LASTUPDATE_BY）を担当者名に変換する。
     * 対応表に無い場合は、手掛かりが失われないよう元のログインIDをそのまま返す。
     */
    private String toTantoName(Map<String, String> tantoNames, String loginId) {
        if (loginId == null || loginId.trim().isEmpty()) return "";
        String key = loginId.trim();
        return tantoNames.getOrDefault(key, key);
    }

    private static final DateTimeFormatter DT_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    public static class DataNotChangedException extends RuntimeException {
        public DataNotChangedException(String msg) { super(msg); }
    }

    // ================================================================
    // 検索処理
    // ================================================================
    /**
     * 製造メーカーの曖昧検索文字列を LIKE パターンに変換する。
     * ・前方一致（末尾に % を付与）
     * ・「%」は任意の文字列のワイルドカードとしてそのまま使用
     * ・全角「％」は VB版（Oracle の LIKE）と同じく通常の文字として扱う（従来は「%」に変換していた）
     * ・「_」は VB版（Oracle の LIKE）と同じく任意の1文字のワイルドカードとして使用（従来はエスケープしていた）
     * ・「\」「[」はエスケープしてリテラル扱いにする（Oracle では通常の文字のため。SQL Server の [ ] 範囲指定を無効にする）
     * 例）"D" → "D%"（DUMMY, DAIFUKU 等）、"%D" → "%D%"（TDK 等）
     */
    static String toSeizomakerLikePattern(String text) {
        String s = text.trim();
        StringBuilder sb = new StringBuilder(s.length() + 1);
        for (char c : s.toCharArray()) {
            if (c == '\\' || c == '[') sb.append('\\');
            sb.append(c);
        }
        if (sb.length() == 0 || sb.charAt(sb.length() - 1) != '%') sb.append('%');
        return sb.toString();
    }

    public List<AtsukaikikiRowForm> searchAtsukaikiki(Mcm0018uForm form) {
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT MAH.ATSUKAIKIKI_ID, MAH.SEIZOMAKER_ID, MAH.ATSUKAIKIKI_NK, MAH.KATASHIKI, ");
        sql.append("MAH.YUKOU_FLG, MAH.MITSUMORIHYOJI_FLG, MAH.KIKIBUNRUI_ID, MAH.DUMMY_FLG, ");
        sql.append("MAH.HYOJIJUN, MAH.CONTROLLER_FLG, MAH.CONTROLLER_KIN, MAH.UPSKOKANSHUKI, ");
        sql.append("MAH.BIKO, MAH.CREATED_DT, MAH.CREATED_BY, MAH.LASTUPDATE_DT, MAH.LASTUPDATE_BY, ");
        sql.append("MAJ.SEIZOMAKER_NK, MAM.KIKIBUNRUI_NK ");
        sql.append("FROM MCM.MCM_MA_ATSUKAIKIKI MAH ");
        sql.append("INNER JOIN MCM.MCM_MA_SEIZOMAKER MAJ ON MAH.SEIZOMAKER_ID = MAJ.SEIZOMAKER_ID ");
        sql.append("INNER JOIN MCM.MCM_MA_KIKIBUNRUI MAM ON MAH.KIKIBUNRUI_ID = MAM.KIKIBUNRUI_ID ");
        sql.append("WHERE 1=1 ");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (form.getSearchSeizomakerId() != null) {
            sql.append("AND MAH.SEIZOMAKER_ID = :seizomakerId ");
            params.addValue("seizomakerId", form.getSearchSeizomakerId());
        } else if (!isEmpty(form.getSearchSeizomakerText())) {
            // 製造メーカー曖昧検索（候補を1件に確定できなかった入力値）：前方一致＋「%」ワイルドカード
            // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2
            sql.append("AND UPPER(MAJ.SEIZOMAKER_NK) COLLATE ").append(SearchSqlUtils.BIN)
               .append(" LIKE UPPER(:seizomakerPattern) ESCAPE '\\' ");
            params.addValue("seizomakerPattern", toSeizomakerLikePattern(form.getSearchSeizomakerText()));
        }
        if (!isEmpty(form.getSearchAtsukaikikiKatashiki())) {
            // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
            sql.append("AND UPPER(ISNULL(MAH.ATSUKAIKIKI_NK,'') + ' ' + ISNULL(MAH.KATASHIKI,'')) COLLATE ").append(SearchSqlUtils.BIN)
               .append(" LIKE '%' + UPPER(:ak) + '%' ");
            params.addValue("ak", SearchSqlUtils.likeLiteralBracket(form.getSearchAtsukaikikiKatashiki().trim()));
        }
        if (form.getSearchKikibunruiId() != null) {
            sql.append("AND MAH.KIKIBUNRUI_ID = :kikibunruiId ");
            params.addValue("kikibunruiId", form.getSearchKikibunruiId());
        }
        sql.append("ORDER BY MAH.SEIZOMAKER_ID ASC, MAH.HYOJIJUN ASC");
        List<AtsukaikikiRowForm> rows = namedJdbcTemplate.query(sql.toString(), params, (rs, n) -> {
            AtsukaikikiRowForm rf = new AtsukaikikiRowForm();
            rf.setAtsukaikikiId(rs.getBigDecimal("ATSUKAIKIKI_ID"));
            rf.setSeizomakerId(rs.getBigDecimal("SEIZOMAKER_ID"));
            rf.setSeizomakerNk(nzBiko(rs.getString("SEIZOMAKER_NK")));
            rf.setAtsukaikikiNk(nzBiko(rs.getString("ATSUKAIKIKI_NK")));
            rf.setKatashiki(nzBiko(rs.getString("KATASHIKI")));
            BigDecimal yf = rs.getBigDecimal("YUKOU_FLG");
            rf.setYukoFlg(yf != null ? yf.toPlainString() : "0");
            rf.setMitsumorihyojiFlg(rs.getBigDecimal("MITSUMORIHYOJI_FLG"));
            rf.setKikibunruiId(rs.getBigDecimal("KIKIBUNRUI_ID"));
            rf.setKikibunruiNk(nzBiko(rs.getString("KIKIBUNRUI_NK")));
            rf.setDummyFlg(rs.getBigDecimal("DUMMY_FLG"));
            rf.setHyojijun(rs.getBigDecimal("HYOJIJUN"));
            rf.setControllerFlg(rs.getBigDecimal("CONTROLLER_FLG"));
            rf.setControllerKin(rs.getBigDecimal("CONTROLLER_KIN"));
            BigDecimal ups = rs.getBigDecimal("UPSKOKANSHUKI");
            rf.setUpskokanshuki(ups != null ? ups.toPlainString() : "");
            rf.setBiko(nzBiko(rs.getString("BIKO")));
            java.sql.Timestamp cdt = rs.getTimestamp("CREATED_DT");
            rf.setCreatedDt(cdt != null ? cdt.toLocalDateTime().format(DT_FORMAT) : "");
            rf.setCreatedBy(nzBiko(rs.getString("CREATED_BY")));
            java.sql.Timestamp ldt = rs.getTimestamp("LASTUPDATE_DT");
            rf.setLastupdateDt(ldt != null ? ldt.toLocalDateTime().format(DT_FORMAT) : "");
            rf.setLastupdateBy(nzBiko(rs.getString("LASTUPDATE_BY")));
            rf.setRowStatus(Mcm0018uConstants.ROW_STATUS_UNCHANGED);
            rf.setOriginalKikibunruiId(rf.getKikibunruiId());
            return rf;
        });
        // 【修正】CREATED_BY/LASTUPDATE_BY はDB上ログインIDで保持されているため、
        //   担当者マスタ（MCM_MO_TANTO）を参照し担当者名（TANTO_NK）に変換して画面表示する。
        Set<String> loginIds = new LinkedHashSet<>();
        for (AtsukaikikiRowForm rf : rows) {
            addLoginId(loginIds, rf.getCreatedBy());
            addLoginId(loginIds, rf.getLastupdateBy());
        }
        Map<String, String> tantoNames = loadTantoNameMap(loginIds);
        for (AtsukaikikiRowForm rf : rows) {
            rf.setCreatedBy(toTantoName(tantoNames, rf.getCreatedBy()));
            rf.setLastupdateBy(toTantoName(tantoNames, rf.getLastupdateBy()));
        }
        return rows;
    }

    private static final org.springframework.jdbc.core.RowMapper<KoseiRowForm> KOSEI_ROW_MAPPER = (rs, n) -> {
        KoseiRowForm rf = new KoseiRowForm();
        rf.setAtsukaikikikoseiId(rs.getBigDecimal("ATSUKAIKIKIKOSEI_ID"));
        rf.setAtsukaikikiId(rs.getBigDecimal("ATSUKAIKIKI_ID"));
        rf.setHyojijun(rs.getBigDecimal("HYOJIJUN"));
        rf.setTorihikisakiId(rs.getBigDecimal("TORIHIKISAKI_ID"));
        rf.setTorihikisakiNk(nzBiko(rs.getString("TORIHIKISAKI_NK")));
        java.sql.Timestamp mhd = rs.getTimestamp("MAKERHOSYU_DT");
        String mhdStr = mhd != null ? mhd.toLocalDateTime().format(DATE_FORMAT) : "";
        rf.setMakerhosyuDt(mhdStr);
        rf.setOriginalMakerhosyuDt(mhdStr);
        rf.setKeiyakukanokikan(nzBiko(rs.getString("KEIYAKUKANOKIKAN")));
        rf.setKisanbiKbn(nzBiko(rs.getString("KISANBI_KBN")));
        rf.setHosyukeiyakutaisyoFlg(rs.getBigDecimal("HOSYUKEIYAKUTAISYO_FLG"));
        rf.setBiko(nzBiko(rs.getString("BIKO")));
        java.sql.Timestamp cdt = rs.getTimestamp("CREATED_DT");
        rf.setCreatedDt(cdt != null ? cdt.toLocalDateTime().format(DT_FORMAT) : "");
        rf.setCreatedBy(nzBiko(rs.getString("CREATED_BY")));
        java.sql.Timestamp ldt = rs.getTimestamp("LASTUPDATE_DT");
        rf.setLastupdateDt(ldt != null ? ldt.toLocalDateTime().format(DT_FORMAT) : "");
        rf.setLastupdateBy(nzBiko(rs.getString("LASTUPDATE_BY")));
        rf.setRowStatus(Mcm0018uConstants.ROW_STATUS_UNCHANGED);
        return rf;
    };

    public Map<BigDecimal, List<KoseiRowForm>> searchKoseiForParents(List<AtsukaikikiRowForm> parents) {
        Map<BigDecimal, List<KoseiRowForm>> result = new HashMap<>();
        if (parents == null || parents.isEmpty()) return result;
        List<BigDecimal> ids = new ArrayList<>();
        for (AtsukaikikiRowForm p : parents) {
            if (p.getAtsukaikikiId() != null) {
                ids.add(p.getAtsukaikikiId());
                result.put(p.getAtsukaikikiId(), new ArrayList<>());
            }
        }
        if (ids.isEmpty()) return result;
        String sql = "SELECT MAI.ATSUKAIKIKIKOSEI_ID, MAI.TORIHIKISAKI_ID, MAI.ATSUKAIKIKI_ID, " +
                "MAI.MAKERHOSYU_DT, MAI.KEIYAKUKANOKIKAN, MAI.KISANBI_KBN, MAI.HOSYUKEIYAKUTAISYO_FLG, " +
                "MAI.HYOJIJUN, MAI.BIKO, MAI.CREATED_DT, MAI.CREATED_BY, MAI.LASTUPDATE_DT, MAI.LASTUPDATE_BY, " +
                "MAT.TORIHIKISAKI_NK FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI MAI " +
                "LEFT JOIN MCM.MCM_MA_TORIHIKISAKI MAT ON MAI.TORIHIKISAKI_ID = MAT.TORIHIKISAKI_ID " +
                "WHERE MAI.ATSUKAIKIKI_ID IN (:parentIds) " +
                // 表示順（No）が同じ取引先は、明細ID（登録順）の小さい順に並べる。
                // VB版（Oracle）は表示順だけで並べており、同じNoの並びはDB任せだったため、
                // SQL Server では並びが変わっていた。登録順に固定して、VB版の並びに近づける。
                "ORDER BY MAI.ATSUKAIKIKI_ID ASC, MAI.HYOJIJUN ASC, MAI.ATSUKAIKIKIKOSEI_ID ASC";
        /*
         * 【修正】IN句のパラメータ数が SQL Server の上限（2100個）を超えると
         *   「The incoming request has too many parameters.」で実行が拒否される。
         *   Oracleには無い制限のため移行後に顕在化した。親IDリストを一定件数ずつに
         *   分割して複数回問い合わせ、結果を結合することで上限に抵触しないようにする。
         *   分割により全体の並び順が崩れるため、結合後にアプリ側で
         *   元の ORDER BY（ATSUKAIKIKI_ID ASC, HYOJIJUN ASC）と同一キーで再ソートする。
         */
        List<KoseiRowForm> all = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK_SIZE) {
            List<BigDecimal> sub = ids.subList(from, Math.min(from + IN_CHUNK_SIZE, ids.size()));
            MapSqlParameterSource params = new MapSqlParameterSource();
            params.addValue("parentIds", sub);
            all.addAll(namedJdbcTemplate.query(sql, params, KOSEI_ROW_MAPPER));
        }
        // 分割問い合わせで崩れた並び順を、元のORDER BYと同一キーで復元する
        all.sort(java.util.Comparator
                .comparing(KoseiRowForm::getAtsukaikikiId)
                .thenComparing(KoseiRowForm::getHyojijun)
                .thenComparing(KoseiRowForm::getAtsukaikikikoseiId,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
        // 【修正】担当者マスタを参照してログインID→担当者名に変換する（親行と同様）。
        Set<String> loginIds = new LinkedHashSet<>();
        for (KoseiRowForm k : all) {
            addLoginId(loginIds, k.getCreatedBy());
            addLoginId(loginIds, k.getLastupdateBy());
        }
        Map<String, String> tantoNames = loadTantoNameMap(loginIds);
        for (KoseiRowForm k : all) {
            k.setCreatedBy(toTantoName(tantoNames, k.getCreatedBy()));
            k.setLastupdateBy(toTantoName(tantoNames, k.getLastupdateBy()));
            result.computeIfAbsent(k.getAtsukaikikiId(), key -> new ArrayList<>()).add(k);
        }
        return result;
    }

    public List<KoseiRowForm> findKoseiByAtsukaikikiId(BigDecimal atsukaikikiId) {
        if (atsukaikikiId == null) return new ArrayList<>();
        String sql = "SELECT MAI.ATSUKAIKIKIKOSEI_ID, MAI.TORIHIKISAKI_ID, MAI.ATSUKAIKIKI_ID, " +
                "MAI.MAKERHOSYU_DT, MAI.KEIYAKUKANOKIKAN, MAI.KISANBI_KBN, MAI.HOSYUKEIYAKUTAISYO_FLG, " +
                "MAI.HYOJIJUN, MAI.BIKO, MAI.CREATED_DT, MAI.CREATED_BY, MAI.LASTUPDATE_DT, MAI.LASTUPDATE_BY, " +
                "MAT.TORIHIKISAKI_NK FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI MAI " +
                "LEFT JOIN MCM.MCM_MA_TORIHIKISAKI MAT ON MAI.TORIHIKISAKI_ID = MAT.TORIHIKISAKI_ID " +
                "WHERE MAI.ATSUKAIKIKI_ID = ? " +
                "ORDER BY MAI.HYOJIJUN ASC, MAI.ATSUKAIKIKIKOSEI_ID ASC";
        List<KoseiRowForm> rows = jdbcTemplate.query(sql, KOSEI_ROW_MAPPER, atsukaikikiId);
        if (rows.isEmpty()) return rows;
        Set<String> loginIds = new LinkedHashSet<>();
        for (KoseiRowForm k : rows) {
            addLoginId(loginIds, k.getCreatedBy());
            addLoginId(loginIds, k.getLastupdateBy());
        }
        Map<String, String> tantoNames = loadTantoNameMap(loginIds);
        for (KoseiRowForm k : rows) {
            k.setCreatedBy(toTantoName(tantoNames, k.getCreatedBy()));
            k.setLastupdateBy(toTantoName(tantoNames, k.getLastupdateBy()));
        }
        return rows;
    }

    // ================================================================
    // バリデーション
    // ================================================================
    public List<String> validate(Mcm0018uForm form) {
        List<String> errors = new ArrayList<>();

        // Issue 3: 新規子行があるが親が特定できない場合のチェック
        if (form.getKoseiRows() != null && !form.getKoseiRows().isEmpty()) {
            boolean hasKoseiAdded = false;
            boolean hasUnresolvedKoseiAdded = false;
            for (KoseiRowForm k : form.getKoseiRows()) {
                if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(k.getRowStatus())
                        && k.getAtsukaikikikoseiId() == null) {
                    hasKoseiAdded = true;
                    if (k.getAtsukaikikiId() == null && k.getTempParentId() == null) {
                        if (form.getSelectedAtsukaikikiId() == null) {
                            hasUnresolvedKoseiAdded = true;
                        }
                    }
                }
            }
            boolean hasParentAvailable = false;
            if (form.getAtsukaikikiRows() != null) {
                for (AtsukaikikiRowForm p : form.getAtsukaikikiRows()) {
                    if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(p.getRowStatus())) continue;
                    if (p.getAtsukaikikiId() != null) { hasParentAvailable = true; break; }
                    if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(p.getRowStatus())
                            && p.getSeizomakerId() != null
                            && !isEmpty(p.getAtsukaikikiNk())
                            && p.getKikibunruiId() != null) {
                        hasParentAvailable = true; break;
                    }
                }
            }
            if (hasKoseiAdded && !hasParentAvailable) {
                errors.add(Mcm0018uConstants.MSG_ERR_ATSUKAIKIKI_FIRST);
                return errors;
            }
            if (hasUnresolvedKoseiAdded && !hasNewParentAdded(form)) {
                errors.add(Mcm0018uConstants.MSG_ERR_ATSUKAIKIKI_FIRST);
                return errors;
            }
        }

        int rowNo = 0;
        for (AtsukaikikiRowForm row : form.getAtsukaikikiRows()) {
            if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(row.getRowStatus())) {
                /*
                 * 【修正】現行の削除フロー（行削除ボタンで rowStatus="deleted" にして保留し、
                 *   登録ボタン押下時に updateAll() で確定削除する方式）では参照整合性チェックが
                 *   一切呼ばれておらず、他テーブルから参照中の取扱機器が無条件に削除できて
                 *   しまっていた（MCM0017Uと同種の不具合）。実際に削除が確定される
                 *   登録時バリデーションに参照チェックを追加する。
                 */
                if (row.getAtsukaikikiId() != null
                        && hasAtsukaikikiReference(row.getAtsukaikikiId(), collectAllKosei(form))) {
                    errors.add(Mcm0018uConstants.MSG_ERR_DELETE_HAS_REFERENCE);
                }
                continue;
            }
            rowNo++;
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(row.getRowStatus())
                    && row.getAtsukaikikiId() == null) {
                if (row.getSeizomakerId() == null) {
                    errors.add(Mcm0018uConstants.MSG_ERR_REQUIRED_SEIZOMAKERID);
                }
                if (isEmpty(row.getAtsukaikikiNk())) {
                    errors.add(Mcm0018uConstants.MSG_ERR_REQUIRED_ATSUKAIKIKINK);
                }
                if (row.getKikibunruiId() == null) {
                    errors.add(Mcm0018uConstants.MSG_ERR_REQUIRED_KIKIBUNRUIID);
                }
            }
            int ctrlFlg = (row.getControllerFlg() == null) ? 0 : row.getControllerFlg().intValue();
            if (ctrlFlg == 1 && row.getControllerKin() == null) {
                errors.add(Mcm0018uConstants.MSG_ERR_CONTROLLER_KIN_REQUIRED);
            }
            if (ctrlFlg == 0 && row.getControllerKin() != null) {
                errors.add(Mcm0018uConstants.MSG_ERR_CONTROLLER_KIN_MUST_CLEAR);
            }
            if (row.getAtsukaikikiId() != null && row.getOriginalKikibunruiId() != null
                    && row.getKikibunruiId() != null
                    && row.getOriginalKikibunruiId().compareTo(row.getKikibunruiId()) != 0) {
                int refCount = countKikimeisaiByAtsukaikikiId(row.getAtsukaikikiId());
                if (refCount > 0) {
                    errors.add(Mcm0018uConstants.MSG_ERR_KIKIBUNRUI_CHANGE_DENIED);
                    row.setKikibunruiId(row.getOriginalKikibunruiId());
                }
            }
        }

        /*
         * 【修正】構成行の削除参照チェックは、選択中の親だけでなく他の親に紐づく
         *   保留中の削除（form.getKoseiRowsMap() 経由）も対象にする必要があるため
         *   collectAllKosei(form) で全件確認する。
         */
        for (KoseiRowForm row : collectAllKosei(form)) {
            if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(row.getRowStatus())
                    && row.getAtsukaikikikoseiId() != null
                    && koseiRepository.countKikikotaikanriByKoseiId(row.getAtsukaikikikoseiId()) > 0) {
                errors.add(Mcm0018uConstants.MSG_ERR_DELETE_HAS_REFERENCE);
            }
        }

        int koseiRowNo = 0;
        for (KoseiRowForm row : form.getKoseiRows()) {
            if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(row.getRowStatus())) continue;
            koseiRowNo++;
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(row.getRowStatus())
                    && row.getAtsukaikikikoseiId() == null) {
                if (row.getTorihikisakiId() == null) {
                    errors.add(Mcm0018uConstants.MSG_ERR_REQUIRED_TORIHIKISAKIID);
                }
            }
            if (!isEmpty(row.getKeiyakukanokikan()) && isEmpty(row.getKisanbiKbn())) {
                errors.add(Mcm0018uConstants.MSG_ERR_KISANBI_REQUIRED);
            }
            if (isEmpty(row.getKeiyakukanokikan()) && !isEmpty(row.getKisanbiKbn())) {
                errors.add(Mcm0018uConstants.MSG_ERR_KISANBI_MUST_CLEAR);
            }
        }
        return errors;
    }

    private boolean hasNewParentAdded(Mcm0018uForm form) {
        if (form.getAtsukaikikiRows() == null) return false;
        for (AtsukaikikiRowForm p : form.getAtsukaikikiRows()) {
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(p.getRowStatus())
                    && p.getAtsukaikikiId() == null
                    && p.getSeizomakerId() != null
                    && !isEmpty(p.getAtsukaikikiNk())
                    && p.getKikibunruiId() != null) {
                return true;
            }
        }
        return false;
    }

    // ================================================================
    // 更新処理
    // ================================================================
    @Transactional(rollbackFor = Exception.class)
    public void updateAll(Mcm0018uForm form, String loginUser) {
        if (!hasAnyChanges(form)) {
            throw new DataNotChangedException(Mcm0018uConstants.MSG_ERR_DATA_NOT_CHANGED);
        }
        
        String loginUserName = resolveLoginUserName(loginUser);
        LocalDateTime now = LocalDateTime.now();
        List<KoseiRowForm> allKosei = collectAllKosei(form);

        // Step 1: Delete child rows
        for (KoseiRowForm k : allKosei) {
            if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(k.getRowStatus())
                    && k.getAtsukaikikikoseiId() != null) {
                koseiRepository.deleteById(k.getAtsukaikikikoseiId());
                log.debug("Delete kosei: id={}", k.getAtsukaikikikoseiId());
            }
        }

        // Step 2: Delete parent rows
        for (AtsukaikikiRowForm p : form.getAtsukaikikiRows()) {
            if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(p.getRowStatus())
                    && p.getAtsukaikikiId() != null) {
                atsukaikikiRepository.deleteById(p.getAtsukaikikiId());
                log.debug("Delete atsukaikiki: id={}", p.getAtsukaikikiId());
            }
        }

        // Step 3: Insert new parents
        Map<Long, BigDecimal> tempIdMap = new HashMap<>();
        BigDecimal maxAtsukaikikiId = getCurrentMaxAtsukaikikiId();  // ★追加
        for (AtsukaikikiRowForm p : form.getAtsukaikikiRows()) {
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(p.getRowStatus())
                    && p.getAtsukaikikiId() == null) {
                if (p.getHyojijun() == null) {
                    p.setHyojijun(BigDecimal.valueOf(getMaxHyojijunAllParent() + 1));
                }
                maxAtsukaikikiId = maxAtsukaikikiId.add(BigDecimal.ONE);  // ★変更
                BigDecimal newId = maxAtsukaikikiId;                       // ★変更
                AtsukaikikiEntity e = mapParentFormToEntity(p, newId, loginUserName, now, true);
                atsukaikikiRepository.save(e);
                if (p.getTempId() != null) tempIdMap.put(p.getTempId(), newId);
                p.setAtsukaikikiId(newId);
                log.debug("Insert atsukaikiki: newId={}", newId);
            }
        }

        // Step 4: Insert new kosei (親ID解決: フォールバック #4 削除版)
        BigDecimal maxKoseiId = getCurrentMaxKoseiId();  // ★追加
        for (KoseiRowForm k : allKosei) {
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(k.getRowStatus())
                    && k.getAtsukaikikikoseiId() == null) {
                BigDecimal parentId = k.getAtsukaikikiId();
                if (parentId == null && k.getTempParentId() != null) {
                    parentId = tempIdMap.get(k.getTempParentId());
                }
                if (parentId == null && form.getSelectedAtsukaikikiId() != null) {
                    parentId = form.getSelectedAtsukaikikiId();
                    log.info("Kosei parentId resolved from selectedAtsukaikikiId: {}", parentId);
                }
                if (parentId == null) {
                    // フォールバック #4 (最初の既存親) を意図的に削除
                    // validate() で検出されるはずだが、防御的に throw
                    throw new IllegalStateException(Mcm0018uConstants.MSG_ERR_ATSUKAIKIKI_FIRST);
                }
                k.setAtsukaikikiId(parentId);
                if (k.getHyojijun() == null) {
                    k.setHyojijun(BigDecimal.valueOf(getMaxHyojijunKoseiByParent(parentId) + 1));
                }
                maxKoseiId = maxKoseiId.add(BigDecimal.ONE);
                BigDecimal newKoseiId = maxKoseiId;;
                AtsukaikikikoseiEntity ke = mapChildFormToEntity(k, newKoseiId, loginUserName, now, true);
                koseiRepository.save(ke);
                k.setAtsukaikikikoseiId(newKoseiId);
                log.debug("Insert kosei: newId={}, parent={}", newKoseiId, parentId);
            }
        }

        // Step 5: Update modified parents
        for (AtsukaikikiRowForm p : form.getAtsukaikikiRows()) {
            if (Mcm0018uConstants.ROW_STATUS_MODIFIED.equals(p.getRowStatus())
                    && p.getAtsukaikikiId() != null) {
                AtsukaikikiEntity e = mapParentFormToEntity(p, p.getAtsukaikikiId(), loginUserName, now, false);
                // 【修正】UPDATE時は登録日時・登録者を上書きしない。
                //   mapParentFormToEntity は isInsert=false のため createdDt/createdBy を
                //   セットせず null のままの Entity を返すが、repository.save() は
                //   全カラムを対象にした UPDATE を発行するため、そのまま保存すると
                //   DB上の登録日時・登録者が NULL で上書きされてしまう。
                //   既存レコードから取得した値を明示的に引き継ぐ。
                atsukaikikiRepository.findById(p.getAtsukaikikiId()).ifPresent(existing -> {
                    e.setCreatedDt(existing.getCreatedDt());
                    e.setCreatedBy(existing.getCreatedBy());
                });
                atsukaikikiRepository.save(e);
                log.debug("Update atsukaikiki: id={}", p.getAtsukaikikiId());
            }
        }

        // Step 6: Update modified kosei + MakerHosyu SP call
        for (KoseiRowForm k : allKosei) {
            if (Mcm0018uConstants.ROW_STATUS_MODIFIED.equals(k.getRowStatus())
                    && k.getAtsukaikikikoseiId() != null) {
                AtsukaikikikoseiEntity ke = mapChildFormToEntity(
                        k, k.getAtsukaikikikoseiId(), loginUserName, now, false);
                // 【修正】UPDATE時は登録日時・登録者を上書きしない（親行と同様の理由）。
                koseiRepository.findById(k.getAtsukaikikikoseiId()).ifPresent(existing -> {
                    ke.setCreatedDt(existing.getCreatedDt());
                    ke.setCreatedBy(existing.getCreatedBy());
                });
                koseiRepository.save(ke);
                log.debug("Update kosei: id={}", k.getAtsukaikikikoseiId());
                if (!Objects.equals(nz(k.getMakerhosyuDt()), nz(k.getOriginalMakerhosyuDt()))) {
                    callMakerHosyuUpdProcedure(k.getAtsukaikikikoseiId(), k.getMakerhosyuDt());
                }
            }
        }
    }

    // ================================================================
    // ヘルパー
    // ================================================================
    private boolean hasAnyChanges(Mcm0018uForm form) {
        for (AtsukaikikiRowForm p : form.getAtsukaikikiRows()) {
            String s = p.getRowStatus();
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(s)
                    || Mcm0018uConstants.ROW_STATUS_MODIFIED.equals(s)
                    || Mcm0018uConstants.ROW_STATUS_DELETED.equals(s)) return true;
        }
        for (KoseiRowForm k : collectAllKosei(form)) {
            String s = k.getRowStatus();
            if (Mcm0018uConstants.ROW_STATUS_ADDED.equals(s)
                    || Mcm0018uConstants.ROW_STATUS_MODIFIED.equals(s)
                    || Mcm0018uConstants.ROW_STATUS_DELETED.equals(s)) return true;
        }
        return false;
    }

    private List<KoseiRowForm> collectAllKosei(Mcm0018uForm form) {
        Map<String, KoseiRowForm> map = new HashMap<>();
        if (form.getKoseiRowsMap() != null) {
            for (List<KoseiRowForm> list : form.getKoseiRowsMap().values()) {
                if (list == null) continue;
                for (KoseiRowForm k : list) map.put(keyOf(k), k);
            }
        }
        if (form.getKoseiRows() != null) {
            for (KoseiRowForm k : form.getKoseiRows()) map.put(keyOf(k), k);
        }
        return new ArrayList<>(map.values());
    }

    private String keyOf(KoseiRowForm k) {
        if (k.getAtsukaikikikoseiId() != null) return "id:" + k.getAtsukaikikikoseiId().toPlainString();
        if (k.getTempId() != null) return "tmp:" + k.getTempId();
        return "obj:" + System.identityHashCode(k);
    }

    private AtsukaikikiEntity mapParentFormToEntity(
            AtsukaikikiRowForm p, BigDecimal id, String loginUser, LocalDateTime now, boolean isInsert) {
        AtsukaikikiEntity e = new AtsukaikikiEntity();
        e.setAtsukaikikiId(id);
        e.setSeizomakerId(p.getSeizomakerId());
        e.setAtsukaikikiNk(p.getAtsukaikikiNk());
        e.setKatashiki(p.getKatashiki());
        if (!isEmpty(p.getYukoFlg())) {
            try { e.setYukoFlg(new BigDecimal(p.getYukoFlg().trim())); }
            catch (Exception ex) { e.setYukoFlg(BigDecimal.ZERO); }
        } else {
            e.setYukoFlg(BigDecimal.ZERO);
        }
        e.setKikibunruiId(p.getKikibunruiId());
        e.setHyojijun(p.getHyojijun());
        e.setControllerFlg(p.getControllerFlg() != null ? p.getControllerFlg() : BigDecimal.ZERO);
        e.setControllerKin(p.getControllerKin());
        e.setMitsumorihyojiFlg(p.getMitsumorihyojiFlg() != null ? p.getMitsumorihyojiFlg() : BigDecimal.ZERO);
        e.setDummyFlg(p.getDummyFlg() != null ? p.getDummyFlg() : BigDecimal.ZERO);
        if (!isEmpty(p.getUpskokanshuki())) {
            try { e.setUpskokanshuki(Integer.valueOf(p.getUpskokanshuki().trim())); }
            catch (Exception ex) { e.setUpskokanshuki(null); }
        } else {
            e.setUpskokanshuki(null);
        }
        e.setBiko(p.getBiko());
        if (isInsert) {
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
        }
        e.setLastupdateDt(now);
        e.setLastupdateBy(loginUser);
        return e;
    }

    private AtsukaikikikoseiEntity mapChildFormToEntity(
            KoseiRowForm k, BigDecimal id, String loginUser, LocalDateTime now, boolean isInsert) {
        AtsukaikikikoseiEntity e = new AtsukaikikikoseiEntity();
        e.setAtsukaikikikoseiId(id);
        e.setAtsukaikikiId(k.getAtsukaikikiId());
        e.setTorihikisakiId(k.getTorihikisakiId());
        if (!isEmpty(k.getMakerhosyuDt())) {
            try {
                e.setMakerhosyuDt(LocalDate.parse(k.getMakerhosyuDt(), DATE_FORMAT).atStartOfDay());
            } catch (Exception ignore) {}
        }
        e.setKeiyakukanokikan(k.getKeiyakukanokikan());
        e.setKisanbiKbn(k.getKisanbiKbn());
        e.setHosyukeiyakutaisyoFlg(k.getHosyukeiyakutaisyoFlg() != null ? k.getHosyukeiyakutaisyoFlg() : BigDecimal.ZERO);
        e.setHyojijun(k.getHyojijun());
        e.setBiko(k.getBiko());
        if (isInsert) {
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
        }
        e.setLastupdateDt(now);
        e.setLastupdateBy(loginUser);
        return e;
    }

    private void callMakerHosyuUpdProcedure(BigDecimal koseiId, String makerhosyuDt) {
        try {
            jdbcTemplate.update(
                "EXEC MCM_SP_MAKERHOSYU_UPD ?, ?",
                koseiId,
                isEmpty(makerhosyuDt) ? null : java.sql.Timestamp.valueOf(
                    LocalDate.parse(makerhosyuDt, DATE_FORMAT).atStartOfDay())
            );
            log.info("MakerHosyu SP called: koseiId={}", koseiId);
        } catch (Exception ex) {
            log.warn("MakerHosyu SP call failed (SP未実装の可能性): koseiId={}, err={}", koseiId, ex.getMessage());
        }
    }

    private BigDecimal getNextAtsukaikikiId() {
        BigDecimal max = jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(ATSUKAIKIKI_ID),0) FROM MCM.MCM_MA_ATSUKAIKIKI", BigDecimal.class);
        return (max == null ? BigDecimal.ZERO : max).add(BigDecimal.ONE);
    }

    /**
     * 現在のATSUKAIKIKI_IDの最大値を取得。updateAllのStep 3で使用。
     * ループ前に1回だけ呼び出し、以降ローカルでインクリメントしていく。
     */
    private BigDecimal getCurrentMaxAtsukaikikiId() {
        BigDecimal max = jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(ATSUKAIKIKI_ID), 0) FROM MCM.MCM_MA_ATSUKAIKIKI",
            BigDecimal.class);
        return max != null ? max : BigDecimal.ZERO;
    }

    /**
     * 現在のATSUKAIKIKIKOSEI_IDの最大値を取得。updateAllのStep 4で使用。
     * ループ前に1回だけ呼び出し、以降ローカルでインクリメントしていく。
     */
    private BigDecimal getCurrentMaxKoseiId() {
        BigDecimal max = jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(ATSUKAIKIKIKOSEI_ID), 0) FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI",
            BigDecimal.class);
        return max != null ? max : BigDecimal.ZERO;
    }

    private BigDecimal getNextAtsukaikikikoseiId() {
        BigDecimal max = jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(ATSUKAIKIKIKOSEI_ID),0) FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI", BigDecimal.class);
        return (max == null ? BigDecimal.ZERO : max).add(BigDecimal.ONE);
    }
    private int getMaxHyojijunAllParent() {
        Integer m = jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(HYOJIJUN),0) FROM MCM.MCM_MA_ATSUKAIKIKI", Integer.class);
        return m != null ? m : 0;
    }
    private int getMaxHyojijunKoseiByParent(BigDecimal atsukaikikiId) {
        Integer m = jdbcTemplate.queryForObject(
            "SELECT ISNULL(MAX(HYOJIJUN),0) FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI WHERE ATSUKAIKIKI_ID = ?",
            Integer.class, atsukaikikiId);
        return m != null ? m : 0;
    }

    public long countKoseiByAtsukaikikiId(BigDecimal atsukaikikiId) {
        return koseiRepository.countByAtsukaikikiId(atsukaikikiId);
    }

    /**
     * 【新規】行削除ボタン押下時（軽量チェック）用。
     * 画面上で既に削除保留（rowStatus="deleted"）にした構成行のIDを除外した上で、
     * 残存する構成行数を返す。除外することで「取引先行を先に削除保留にすれば
     * 取扱機器行も削除できる」というVB版と同じ挙動になる。
     */
    public long countKoseiByAtsukaikikiId(BigDecimal atsukaikikiId, List<BigDecimal> excludeKoseiIds) {
        if (excludeKoseiIds == null || excludeKoseiIds.isEmpty()) {
            return koseiRepository.countByAtsukaikikiId(atsukaikikiId);
        }
        return koseiRepository.countByAtsukaikikiIdAndAtsukaikikikoseiIdNotIn(atsukaikikiId, excludeKoseiIds);
    }
    public int countKikikotaikanriByKoseiId(BigDecimal koseiId) {
        return koseiRepository.countKikikotaikanriByKoseiId(koseiId);
    }
    /**
     * 【変換元】Mcm0018uScreen.vb - ValueChanged_KikibunruiId（AtsukaikikiIdCount）
     * 機器分類を変更した時（セルの値の変更時）に、その取扱機器が機器明細で使用されているかを返す。
     * 判定は登録時の validate()（MSG_0134E）と同じ。
     */
    public boolean isAtsukaikikiUsedInKikimeisai(BigDecimal atsukaikikiId) {
        return atsukaikikiId != null && countKikimeisaiByAtsukaikikiId(atsukaikikiId) > 0;
    }
    private int countKikimeisaiByAtsukaikikiId(BigDecimal atsukaikikiId) {
        Integer c = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM MCM.MCM_MA_KIKIMEISAI WHERE ATSUKAIKIKI_ID = ?",
            Integer.class, atsukaikikiId);
        return c != null ? c : 0;
    }

    /**
     * 【新規】取扱機器削除時の参照整合性チェック。
     * ATSUKAIKIKI_ID を直接参照する5テーブル（機器明細×4／機器名細）と、
     * 取扱機器構成（MCM_MA_ATSUKAIKIKI_KOSEI）経由で機器個体管理
     * （MCM_MA_KIKIKOTAIKANRI.ATSUKAIKIKIKOSEI_ID）から参照されているかを確認する。
     * いずれかに1件でも存在すれば true（削除不可）を返す。
     *
     * 【注意】同一登録処理内で、この取扱機器に紐づく構成行（KOSEI）も同時に
     *   削除対象（rowStatus="deleted"）になっている場合、DB上はまだ削除されて
     *   いないが最終的には削除される。誤って「参照あり」と判定しないよう、
     *   この請求内で削除予定の構成IDは件数から除外する（allKoseiで判定）。
     */
    /**
     * 行削除ボタン押下時（軽量チェック）用。フォーム上の他の保留削除は考慮せず、
     * 現在DBに保存されている参照だけを見る。最終確定は登録時の validate() で
     * フォーム全体の状態を踏まえて再チェックされる。
     */
    public boolean hasAtsukaikikiReference(BigDecimal atsukaikikiId) {
        return hasAtsukaikikiReference(atsukaikikiId, null);
    }

    /** 構成行（KOSEI）削除ボタン押下時（軽量チェック）用。機器個体管理からの参照有無を確認する。 */
    public boolean hasKoseiReference(BigDecimal atsukaikikikoseiId) {
        if (atsukaikikikoseiId == null) return false;
        return koseiRepository.countKikikotaikanriByKoseiId(atsukaikikikoseiId) > 0;
    }

    public boolean hasAtsukaikikiReference(BigDecimal atsukaikikiId, List<KoseiRowForm> allKosei) {
        Integer c;

        // 直接参照する5テーブル（フォーム内の保留削除では変化しない）
        String[] directTables = {
            "MCM.MCM_MA_KIKIMEISAI", "MCM.MCM_TM_KIKIMEISAI",
            "MCM.MCM_TK_KIKIMEISAI", "MCM.MCM_UM_KIKIMEISAI", "MCM.MCM_UK_KIKIMEISAI"
        };
        for (String table : directTables) {
            c = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE ATSUKAIKIKI_ID = ?",
                Integer.class, atsukaikikiId);
            if (c != null && c > 0) return true;
        }

        /*
         * 【修正】取扱機器構成（MCM_MA_ATSUKAIKIKI_KOSEI）自体の存在は削除禁止の理由にしない。
         *   構成データは取扱機器の子データであり、updateAll() では子（構成）→親（取扱機器）の
         *   順に削除するため、構成データが存在すること自体は正常な削除経路である。
         *   チェックすべきは、構成データ経由で機器個体管理（MCM_MA_KIKIKOTAIKANRI）から
         *   参照されているかどうかのみ。この請求内で削除予定（deleted）の構成行は
         *   最終的に削除されるため、参照判定から除外する。
         */
        Set<BigDecimal> pendingDeletedKoseiIds = new java.util.HashSet<>();
        if (allKosei != null) {
            for (KoseiRowForm k : allKosei) {
                if (Mcm0018uConstants.ROW_STATUS_DELETED.equals(k.getRowStatus())
                        && k.getAtsukaikikikoseiId() != null) {
                    pendingDeletedKoseiIds.add(k.getAtsukaikikikoseiId());
                }
            }
        }
        List<BigDecimal> koseiIds = jdbcTemplate.queryForList(
            "SELECT ATSUKAIKIKIKOSEI_ID FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI WHERE ATSUKAIKIKI_ID = ?",
            BigDecimal.class, atsukaikikiId);

        // 取扱機器構成 → 機器個体管理（ATSUKAIKIKIKOSEI_ID経由、削除予定分を除いた残存構成のみ対象）
        for (BigDecimal koseiId : koseiIds) {
            if (pendingDeletedKoseiIds.contains(koseiId)) continue;
            int refCount = koseiRepository.countKikikotaikanriByKoseiId(koseiId);
            if (refCount > 0) return true;
        }

        return false;
    }

    public List<Map<String, Object>> getSeizomakerComboList() {
        return jdbcTemplate.queryForList(
                "SELECT SEIZOMAKER_ID, " +
                        "       CASE WHEN YUKO_FLG = 1 THEN N'Ｘ ' ELSE '' END + SEIZOMAKER_NK AS SEIZOMAKER_NK, " +
                        "       YUKO_FLG " +
                        "FROM MCM.MCM_MA_SEIZOMAKER " +
                        "ORDER BY CASE WHEN YUKO_FLG = 1 THEN 1 ELSE 0 END, HYOJIJUN");
    }
    public List<Map<String, Object>> getKikibunruiComboList() {
        return jdbcTemplate.queryForList(
                "SELECT KIKIBUNRUI_ID, " +
                        "       CASE WHEN KOTAIKANRI_FLG = 1 THEN N'〇 ' ELSE N'　 ' END + KIKIBUNRUI_NK AS KIKIBUNRUI_NK, " +
                        "       KOTAIKANRI_FLG " +
                        "FROM MCM.MCM_MA_KIKIBUNRUI ORDER BY HYOJIJUN");
    }
    public List<Map<String, Object>> getTorihikisakiComboList() {
        return jdbcTemplate.queryForList(
                "SELECT TORIHIKISAKI_ID, " +
                        "       CASE WHEN YUKO_FLG = 1 THEN N'Ｘ ' ELSE '' END + TORIHIKISAKI_NK AS TORIHIKISAKI_NK, " +
                        "       YUKO_FLG " +
                        "FROM MCM.MCM_MA_TORIHIKISAKI " +
                        "WHERE TORIHIKISAKI_FLG = 1 " +
                        "ORDER BY CASE WHEN YUKO_FLG = 1 THEN 1 ELSE 0 END, HYOJIJUN");
    }
    /** 【変換元】McmKisanbikubunDataTable_Item.xml — 起算日区分 */
    public List<Map<String, String>> getKisanbiKbnComboList() {
        List<Map<String, String>> list = new ArrayList<>();
        list.add(Map.of("value", "", "label", ""));
        list.add(Map.of("value", "1", "label", "一次納入日"));
        list.add(Map.of("value", "2", "label", "二次納入日"));
        list.add(Map.of("value", "3", "label", "契約日"));
        return list;
    }

    private static boolean isEmpty(String s) { return s == null || s.trim().isEmpty(); }
    private static String nz(String s) { return s == null ? "" : s; }
    /** DB値に紛れ込む "NULL" 表記（<<NULL>>, «NULL», (NULL) 等）を空文字へ正規化 */
    private static final java.util.regex.Pattern NULL_LITERAL =
            java.util.regex.Pattern.compile("^[\\s\u3000]*(?:<<|\u00AB|\uFF1C\uFF1C|\u2039\u2039|\\()?[\\s\u3000]*NULL[\\s\u3000]*(?:>>|\u00BB|\uFF1E\uFF1E|\u203A\u203A|\\))?[\\s\u3000]*$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);
    private static String nzBiko(String s) {
        if (s == null) return "";
        return NULL_LITERAL.matcher(s).matches() ? "" : s;
    }
    
    /**
     * ★追加: ログインID（loginUser）を担当者名（TANTO_NK）へ変換して返す。
     *   従来、画面表示側（searchAtsukaikiki/searchKoseiForParents）は
     *   ログインID→担当者名への変換をtoTantoName()で行っていたが、
     *   updateAll()での保存処理（CREATED_BY/LASTUPDATE_BY）は
     *   コントローラーから渡されたloginUser（ログインID）をそのままDBへ
     *   保存していたため、画面上は担当者名に見えても、DB側は常にログインIDの
     *   ままになっていた。
     *   ここで保存直前にログインIDを担当者名へ変換することで、DB側の
     *   CREATED_BY/LASTUPDATE_BYにもログイン者名がそのまま記録されるようにする。
     *   担当者マスタに該当データが無い場合は、情報を失わないよう
     *   従来通りログインIDをそのまま返す（フォールバック）。
     *   tantoNameCache（検索処理で使い回すインスタンスフィールド）は
     *   ここでは使わず、専用のローカルキャッシュで問い合わせる。
     */
    private String resolveLoginUserName(String loginUser) {
        if (loginUser == null || loginUser.trim().isEmpty()) return loginUser;
        String key = loginUser.trim();
        if (tantoRepository == null) return loginUser;
        Map<String, String> localCache = new HashMap<>();
        tantoRepository.findByLoginIdIn(java.util.Collections.singleton(key)).forEach(t -> {
            String id = t.getLoginId();
            String nk = t.getTantoNk();
            if (id == null || id.trim().isEmpty()) return;
            if (nk == null || nk.trim().isEmpty()) return;
            localCache.put(id.trim(), nk.trim());
        });
        String name = localCache.get(key);
        return (name != null) ? name : loginUser;
    }
}
