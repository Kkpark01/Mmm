/**
 * 【変換元】Mcm0012uScreen.vb（611行）
 *   MCM0012U プラントマスタ画面のビジネスロジック
 *
 *   ★ PlantEntity.plantId / nonyusakiId が BigDecimal 型のため、
 *     Form(Long) ? Entity(BigDecimal) の変換を行っています。
 */
package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;      // ★追加（#300）
import java.util.HashSet;
import java.util.List;
import java.util.Map;          // ★追加（#300）
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.AppConstants;           // ★追加（#不具合修正）画面固有権限判定
import com.daifuku.mcm.common.ExclusiveLockKey;      // ★追加（#296）排他制御
import com.daifuku.mcm.common.Mcm0012uConstants;
import com.daifuku.mcm.common.McmConstants;          // ★追加（#不具合修正）画面固有権限判定
import com.daifuku.mcm.common.MessageService;        // ★追加（#296）排他制御
import com.daifuku.mcm.entity.BrandKoseiEntity;
import com.daifuku.mcm.entity.NonyusakiEntity;
import com.daifuku.mcm.entity.PlantEntity;
import com.daifuku.mcm.entity.TantoEntity;              // ★追加（#300）担当者マスタ
import com.daifuku.mcm.exception.ExclusiveControlException; // ★追加（#296）排他制御
import com.daifuku.mcm.exception.SpecifiedException;
import com.daifuku.mcm.form.Mcm0012uForm;
import com.daifuku.mcm.form.Mcm0012uForm.BrandKoseiRow;
import com.daifuku.mcm.repository.BrandKoseiRepository;
import com.daifuku.mcm.repository.NonyusakiRepository;
import com.daifuku.mcm.repository.PlantRepository;
import com.daifuku.mcm.repository.TantoRepository;       // ★追加（#300）担当者マスタ

@Service
public class Mcm0012uService {

    private static final Logger log = LoggerFactory.getLogger(Mcm0012uService.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    /** 【不具合修正 通番12】データの重複（VB: CPMessage.xml FWM_0020E の原文。caption="入力エラー"） */
    public static final String MSG_DUPLICATE = "データの重複が発生しました。再度登録してください。";
    /** 【VB版準拠】CPMessage.xml FWM_0010E（CPDataNotChangedException）の原文 */
    public static final String MSG_NOT_CHANGED = "値が変更されていません。";
    /** 【不具合修正 通番674】CPMessage.xml MSG_0003E の原文（caption="検索エラー"。定義の文がそのまま表示される） */
    public static final String MSG_PLANT_NOT_FOUND = "検索結果から遷移したが、対応するデータが存在しない場合のエラー";
    /** 【VB版準拠】MSG_0009E（{0}＝"個体管理情報のブランド構成として、"） */
    static final String MSG_KOTAI_USED = "個体管理情報のブランド構成として、既に使用されている為、削除する事が出来ません。";

    @Autowired
    private PlantRepository plantRepository;

    @Autowired
    private BrandKoseiRepository brandKoseiRepository;

    @Autowired
    private NonyusakiRepository nonyusakiRepository;

    // ★追加（#300）：担当者マスタ（MCM_MO_TANTO）参照用
    @Autowired
    private TantoRepository tantoRepository;

    /** 【#296 追加修正】排他エラーメッセージ（FWM_0009E）の取得に使用 */
    @Autowired
    private MessageService messageService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ========================================
    // ユーティリティ（private）
    // ========================================

    /**
     * 【不具合修正 通番690】空の判定を VB版 CPCommonUtility.IsNull と同じにする
     *   （null・空文字・.NET Framework 2.0 の String.Trim で空になる値（全角空白などを含む））。
     *   従来は Java の trim（U+0020 以下の文字だけを除く）で、全角空白だけの値を「値あり」としていた。
     */
    private static boolean isEmpty(String s) {
        return isVbNull(s);
    }

    private String fmtDate(LocalDateTime dt) {
        return dt == null ? "" : dt.format(DATE_FMT);
    }

    /**
     * 日時フォーマット（更新履歴 / グリッド監査列用）
     * 【変換元】VB Format="G" → "yyyy/MM/dd HH:mm:ss"
     */
    private static final DateTimeFormatter DATETIME_FMT =
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");

    private String fmtDateTime(LocalDateTime dt) {
        return dt == null ? "" : dt.format(DATETIME_FMT);
    }

    // ========================================
    // ★追加（#300）：担当者マスタ変換ユーティリティ
    //   更新履歴枠・ブランド情報グリッドの登録者／更新者表示を、
    //   担当者マスタ（MCM_MO_TANTO）の「担当者名」に統一するための変換処理。
    // ========================================

    /**
     * ログインIDの集合から、担当者マスタを1クエリでまとめて取得し、
     * 「ログインID → 担当者名」のマップを作成する（N+1回避）。
     */
    private Map<String, String> buildTantoNkMap(Set<String> loginIds) {
        loginIds.remove(null);
        loginIds.remove("");
        Map<String, String> map = new HashMap<>();
        if (loginIds.isEmpty()) {
            return map;
        }
        for (TantoEntity t : tantoRepository.findByLoginIdIn(loginIds)) {
            map.put(t.getLoginId(), t.getTantoNk());
        }
        return map;
    }

    // ★追加（不具合修正）：システムが自動セットする擬似ログインID（Controller既定値
    //   "system" / AuditorAware既定値 "SYSTEM"）は担当者マスタに実在しないため、
    //   ログインIDそのままではなく固定の表示文言に変換する。
    private static final String SYSTEM_LOGIN_ID = "system";
    private static final String SYSTEM_DISPLAY_NAME = "システム";

    /**
     * ログインIDを担当者名に変換する。
     * ★担当者マスタに該当データが無い場合、
     *   ログインIDが システム用擬似ID（"system"/"SYSTEM"、大文字小文字を区別しない）であれば
     *   固定文言「システム」を表示する。
     *   それ以外（退職者ID等）は追跡可能性を優先し、ログインIDをそのまま表示する。
     */
    private String resolveTantoNk(String loginId, Map<String, String> tantoNkMap) {
        if (loginId == null || loginId.isEmpty()) {
            return "";
        }
        String tantoNk = tantoNkMap.get(loginId);
        if (tantoNk != null && !tantoNk.isEmpty()) {
            return tantoNk;
        }
        if (SYSTEM_LOGIN_ID.equalsIgnoreCase(loginId)) {
            return SYSTEM_DISPLAY_NAME;
        }
        return loginId;
    }

    private String bdToStr(BigDecimal bd) {
        return bd == null ? "" : bd.toPlainString();
    }

    /**
     * 画面の値（文字列）を VB と同じ読み方で数値にする（空白だけ・読めない・Decimal の範囲外は null）。
     * 【不具合修正 通番690・694・697】VB版の DataGridView は Decimal 列の入力を
     *   Decimal.Parse(NumberStyles.Any, ja-JP) で値にする（桁区切り・通貨記号・小数・かっこの負数を受け付ける）。
     */
    private BigDecimal toBd(String s) {
        if (isVbNull(s)) return null;
        VbDecimal d = parseVbDecimal(s);
        return d == null ? null : d.value();
    }

    /** Long → BigDecimal 変換（null安全） */
    private BigDecimal longToBd(Long v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }

    /** BigDecimal → Long 変換（null安全） */
    private Long bdToLong(BigDecimal bd) {
        return bd == null ? null : bd.longValue();
    }

    /**
     * 単票（ヘッダー）の日付（納入日・撤去日・保守終息日）を読む。
     * 【VB版準拠】VB版は CPTextBox の離れた時のチェック（IsErrorCell → CPCommonUtility.IsCheckDate）で
     *   DateTime.ParseExact(値, "yyyy/MM/dd") を使うため、yyyy/MM/dd の形（前後の空白も不可）だけを受け付ける。
     *   空白だけの値は TextChanged（NONYU_DTTextBox_TextChanged 等）で DBNull にしていた（通番690）。
     */
    private LocalDateTime parseHeaderDate(String s) {
        if (isEmpty(s)) return null;
        LocalDate d = parseExactYmd(s);
        return d == null ? null : d.atStartOfDay();
    }

    /** DateTime.ParseExact(s, "yyyy/MM/dd") 相当（年4桁・月2桁・日2桁、存在しない日付は不可） */
    private static LocalDate parseExactYmd(String s) {
        if (s == null || !s.matches("[0-9]{4}/[0-9]{2}/[0-9]{2}")) return null;
        return toLocalDate(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(5, 7)),
                Integer.parseInt(s.substring(8, 10)));
    }

    private static LocalDate toLocalDate(int y, int m, int d) {
        if (y < 1 || y > 9999) return null;
        try {
            return LocalDate.of(y, m, d);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /**
     * 一覧（ブランド情報）の日付を読む。
     * 【不具合修正 通番698】VB版の DataGridView は DateTime 列の入力を DateTime.Parse（ja-JP、DateTimeStyles の既定）で値にする。
     *   .NET Framework 4.8 の DateTime.Parse（ja-JP）で実際に確かめた結果のうち、実務で入りうる次の形を受け付ける
     *   （画面の JS の parseVbGridDateTime と同じ。読めない場合は null）。
     *     ・年 区切り 月 区切り 日（区切りは「/」「-」「.」「,」か空白。前後の空白は可。年は1～4桁、2桁以下は fullYear で西暦にする）
     *     ・月 区切り 日 区切り 年（年は4桁。例：1/5/2026 は 2026/01/05。13/1/2026 は読めない）
     *     ・年 区切り 月（年は3～4桁。日は1日）、月 区切り 日（年は今年）
     *     ・「2026年1月5日」「2026年1月5」「2026年1月」（1日）、「1月5日」（今年）、「2026年」「26年」（1月1日）
     *     ・元号：明治・大正・昭和・平成・令和、略称 M・T・S・H・R（大文字小文字は区別しない）、明・大・昭・平・令。
     *       元号＋年の後は「/」「-」「.」の区切りか「年月日」（例：令和8年1月5日、R8/1/5、H20.1.5、令和8年（1月1日））。1868/09/08 より前は読めない
     *     ・英語の月名（January／Jan.／Jan 等）：Jan 5 2026、5 Jan 2026、2026 Jan 5（年は4桁。前に英語の曜日を付けられる）、
     *       Jan 2026・2026 Jan（1日）、Jan 5（今年）
     *     ・時刻（年月日がそろった形の後ろに空白をはさんで。「日」・曜日の後ろは空白なしでも可）：
     *       時:分、時:分:秒、時:分:秒.小数（ミリ秒まで。「:」の前後の空白は可）、10時、10時30分、10時30分15秒。
     *       午前・午後・AM・PM を時刻の前か後ろに1つ付けられる（午前は 12 を 0 時、13 以上は不可。午後は 12 未満に 12 を足す）
     *     ・T 区切り（年4桁の「年 区切り 月 区切り 日」の後ろに T、続けて 時:分、時:分:秒、時:分:秒.小数。時・分・秒は2桁。例：2026-01-05T10:30）
     *     ・時刻だけ（上の時刻の形。日付は今日）
     *     ・曜日：「(月)」「月曜日」を日付の後ろか末尾に1つ。日付の曜日と違う場合は読めない
     *   次の形は VB版も読むが、利用者の意図と違う値になる（VB版の不具合）ため受け付けない：
     *     「R8/1」（VB は 2026/08/01）、「10時30」（VB は 10:00）、「10:30分」（VB は 0:30）、「5 Jan」（VB は 2005/01/01）、
     *     「Jan 5 26」（VB は 2005/01/26）。ほかに全角数字・「20260105」・時差付き（Z、+09:00）なども受け付けない。
     */
    static LocalDateTime parseVbGridDateTime(String v) {
        if (v == null) return null;
        String s = netTrim(v);
        if (s.isEmpty()) return null;
        Matcher hit = null;
        String kind = null;
        for (int i = 0; i < GD_DATE_PATTERNS.length && hit == null; i++) {
            Matcher m = GD_DATE_PATTERNS[i].matcher(s);
            if (m.lookingAt()) {
                hit = m;
                kind = GD_DATE_KINDS[i];
            }
        }
        LocalDate today = LocalDate.now();
        // 時刻だけ（日付は今日）。時刻の読み方は日付の後ろの時刻と同じ
        if (hit == null) {
            int[] t0 = gdParseTime(s);
            if (t0 == null || t0[4] != s.length()) return null;
            return today.atTime(t0[0], t0[1], t0[2], t0[3] * 1_000_000);
        }
        int y, mo, d;
        // full：時刻を続けられる形か／endsDay：「日」で終わるか（時刻の前の空白を省ける）／noTail：後ろに何も続けられない（「2026年1月5」）
        // isoT：T 区切りの時刻を続けられる形か（年4桁の「年 区切り 月 区切り 日」）／enDow：英語の曜日（日曜 0 ～ 土曜 6）
        boolean full = true, endsDay = false, noTail = false, era = false, isoT = false;
        int enDow = -1;
        switch (kind) {
            case "eraSep":
            case "eraKanji":
            case "eraYear": {
                String eraName = hit.group(1);
                Integer start = GD_ERA_START.get(eraName.length() == 1 ? eraName.toUpperCase(java.util.Locale.ROOT) : eraName);
                int n = Integer.parseInt(hit.group(2));
                if (start == null || n < 1) return null;
                y = start + n - 1;
                era = true;
                if ("eraYear".equals(kind)) {
                    mo = 1;
                    d = 1;
                    full = false;
                    break;
                }
                mo = Integer.parseInt(hit.group(3));
                if ("eraSep".equals(kind)) {
                    d = Integer.parseInt(hit.group(4));
                } else if (hit.group(4) == null) {
                    d = 1;
                    full = false;
                } else {
                    d = Integer.parseInt(hit.group(4));
                    endsDay = hit.group(5) != null;
                    noTail = !endsDay;
                }
                break;
            }
            case "mdy":
                mo = Integer.parseInt(hit.group(1));
                d = Integer.parseInt(hit.group(2));
                y = Integer.parseInt(hit.group(3));
                break;
            case "ymd":
                y = fullYear(hit.group(1));
                mo = Integer.parseInt(hit.group(2));
                d = Integer.parseInt(hit.group(3));
                isoT = hit.group(1).length() == 4;
                break;
            case "year":
                y = fullYear(hit.group(1));
                mo = 1;
                d = 1;
                full = false;
                break;
            case "monMdy":
                enDow = gdEnDow(hit.group(1));
                mo = gdMonth(hit.group(2));
                d = Integer.parseInt(hit.group(3));
                y = Integer.parseInt(hit.group(4));
                break;
            case "monDmy":
                enDow = gdEnDow(hit.group(1));
                d = Integer.parseInt(hit.group(2));
                mo = gdMonth(hit.group(3));
                y = Integer.parseInt(hit.group(4));
                break;
            case "monYmd":
                enDow = gdEnDow(hit.group(1));
                y = Integer.parseInt(hit.group(2));
                mo = gdMonth(hit.group(3));
                d = Integer.parseInt(hit.group(4));
                break;
            case "monMy":
                mo = gdMonth(hit.group(1));
                y = Integer.parseInt(hit.group(2));
                d = 1;
                full = false;
                break;
            case "monYm":
                y = Integer.parseInt(hit.group(1));
                mo = gdMonth(hit.group(2));
                d = 1;
                full = false;
                break;
            case "monMd":
                y = today.getYear();
                mo = gdMonth(hit.group(1));
                d = Integer.parseInt(hit.group(2));
                full = false;
                break;
            case "ym":
                y = Integer.parseInt(hit.group(1));
                mo = Integer.parseInt(hit.group(2));
                d = 1;
                full = false;
                break;
            case "md":
                y = LocalDate.now().getYear();
                mo = Integer.parseInt(hit.group(1));
                d = Integer.parseInt(hit.group(2));
                full = false;
                break;
            case "kanji":
                y = fullYear(hit.group(1));
                mo = Integer.parseInt(hit.group(2));
                if (hit.group(3) == null) {
                    d = 1;
                    full = false;
                } else {
                    d = Integer.parseInt(hit.group(3));
                    endsDay = hit.group(4) != null;
                    noTail = !endsDay;
                }
                break;
            default: // kanjiMd
                y = LocalDate.now().getYear();
                mo = Integer.parseInt(hit.group(1));
                d = Integer.parseInt(hit.group(2));
                full = false;
                endsDay = true;
                break;
        }
        LocalDate date = toLocalDate(y, mo, d);
        if (date == null) return null;
        // 元号の日付は和暦の最初の日（1868/09/08）より前を読めない（.NET の JapaneseCalendar の範囲）
        if (era && date.isBefore(LocalDate.of(1868, 9, 8))) return null;
        String rest = s.substring(hit.end());
        if (noTail && !rest.isEmpty()) return null;
        // 英語の曜日が日付と違う場合は読めない
        if (enDow >= 0 && date.getDayOfWeek().getValue() % 7 != enDow) return null;
        // T 区切りの時刻（例：2026-01-05T10:30）。後ろには何も続けられない（曜日・午前午後・時差も不可）
        Matcher tMatch = isoT ? GD_T_RE.matcher(rest) : null;
        if (tMatch != null && tMatch.lookingAt()) {
            Matcher it = GD_ISO_TIME_RE.matcher(rest.substring(tMatch.end()));
            if (!it.matches()) return null;
            int th = Integer.parseInt(it.group(1)), tmi = Integer.parseInt(it.group(2)), ts = 0, tms = 0;
            if (it.group(3) != null) ts = Integer.parseInt(it.group(3));
            if (it.group(4) != null) tms = Integer.parseInt((it.group(4) + "000").substring(0, 3));
            if (th > 23 || tmi > 59 || ts > 59) return null;
            return date.atTime(th, tmi, ts, tms * 1_000_000);
        }
        int dow = -1;
        Matcher dm = GD_DOW_RE.matcher(rest);
        boolean afterDow = false;
        if (dm.lookingAt()) {
            dow = GD_DOW.indexOf(dm.group(1) != null ? dm.group(1) : dm.group(2));
            rest = rest.substring(dm.end());
            afterDow = true;
        }
        int hh = 0, mi = 0, ss = 0, ms = 0;
        if (!rest.isEmpty()) {
            if (!full) return null;
            Matcher ws = GD_WS_RE.matcher(rest);
            if (ws.lookingAt()) {
                rest = rest.substring(ws.end());
            } else if (!endsDay && !afterDow) {
                return null;
            }
            int[] t1 = gdParseTime(rest);
            if (t1 == null) return null;
            hh = t1[0];
            mi = t1[1];
            ss = t1[2];
            ms = t1[3];
            rest = rest.substring(t1[4]);
            Matcher dm2 = GD_DOW_RE.matcher(rest);
            if (dow < 0 && dm2.lookingAt()) {
                dow = GD_DOW.indexOf(dm2.group(1) != null ? dm2.group(1) : dm2.group(2));
                rest = rest.substring(dm2.end());
            }
            if (!rest.isEmpty()) return null;
        }
        // 曜日（日曜 0 ～ 土曜 6）が日付と違う場合は読めない
        if (dow >= 0 && date.getDayOfWeek().getValue() % 7 != dow) return null;
        return date.atTime(hh, mi, ss, ms * 1_000_000);
    }

    /** 時刻を先頭から読む（読めない場合は null。戻り値は 時・分・秒・ミリ秒・読んだ文字数。画面の gdParseTime と同じ） */
    private static int[] gdParseTime(String str) {
        Matcher tm = GD_TIME_RE.matcher(str);
        if (!tm.lookingAt()) return null;
        if (tm.group(1) != null && tm.group(9) != null) return null;
        String ap = tm.group(1) != null ? tm.group(1) : (tm.group(9) != null ? tm.group(9) : "");
        ap = ap.toUpperCase(java.util.Locale.ROOT);
        int hh, mi = 0, ss = 0, ms = 0;
        if (tm.group(2) != null) {
            hh = Integer.parseInt(tm.group(2));
            mi = Integer.parseInt(tm.group(3));
            if (tm.group(4) != null) ss = Integer.parseInt(tm.group(4));
            if (tm.group(5) != null) ms = Integer.parseInt((tm.group(5) + "000").substring(0, 3));
        } else {
            hh = Integer.parseInt(tm.group(6));
            if (tm.group(7) != null) mi = Integer.parseInt(tm.group(7));
            if (tm.group(8) != null) ss = Integer.parseInt(tm.group(8));
        }
        if ("午前".equals(ap) || "AM".equals(ap)) {
            if (hh > 12) return null;
            if (hh == 12) hh = 0;
        } else if ("午後".equals(ap) || "PM".equals(ap)) {
            if (hh > 23) return null;
            if (hh < 12) hh += 12;
        }
        if (hh > 23 || mi > 59 || ss > 59) return null;
        return new int[] { hh, mi, ss, ms, tm.end() };
    }

    /** 英語の月名から月（1～12） */
    private static int gdMonth(String name) {
        return GD_MON3.indexOf(name.substring(0, 3).toUpperCase(java.util.Locale.ROOT)) / 3 + 1;
    }

    /** 英語の曜日（日曜 0 ～ 土曜 6。無い場合は -1） */
    private static int gdEnDow(String name) {
        return name == null ? -1 : GD_EDOW3.indexOf(name.substring(0, 3).toUpperCase(java.util.Locale.ROOT)) / 3;
    }

    /** .NET の char.IsWhiteSpace と同じ空白（日付の中の空白） */
    private static final String GD_W = "[\\t-\\r \\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]";
    private static final String GD_SEP = GD_W + "*[/.\\-]" + GD_W + "*";
    private static final String GD_ERA = "(明治|大正|昭和|平成|令和|[MTSHRmtshr明大昭平令])" + GD_W + "*";
    private static final String GD_KANJI_TAIL = GD_W + "*年" + GD_W + "*([0-9]{1,2})" + GD_W + "*月(?:" + GD_W
            + "*([0-9]{1,2})(" + GD_W + "*日)?)?";
    /** 数字だけの年月日の区切り（「/」「-」「.」「,」の前後の空白は可。空白だけも区切り） */
    private static final String GD_NSEP = "(?:" + GD_W + "*[/.\\-,]" + GD_W + "*|" + GD_W + "+)";
    /** 英語の月名（大文字小文字は区別しない。略称の後ろの「.」は可）と、その前後の区切り（無くても可） */
    private static final String GD_MON = "(January|February|March|April|May|June|July|August|September|October|November|December"
            + "|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sep|Oct|Nov|Dec)(?![A-Za-z])\\.?";
    private static final String GD_MSEP = GD_W + "*[,/.\\-]?" + GD_W + "*";
    /** 数字と数字の間の区切り（英語の月名の形。「,」「/」「.」「-」か空白） */
    private static final String GD_DSEP = "(?:" + GD_W + "*[,/.\\-]" + GD_W + "*|" + GD_W + "+)";
    /** 英語の曜日（先頭に1つ。日付の曜日と違う場合は読めない） */
    private static final String GD_EDOW = "(?:(Sunday|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sun|Mon|Tue|Wed|Thu|Fri|Sat)(?![A-Za-z])\\.?"
            + GD_W + "*,?" + GD_W + "*)?";
    private static final int GD_CI = Pattern.CASE_INSENSITIVE;
    /** 日付の形（上から順に試す。画面の GD_DATE_PATTERNS と同じ順番） */
    private static final Pattern[] GD_DATE_PATTERNS = {
        Pattern.compile(GD_ERA + "([0-9]{1,2})" + GD_SEP + "([0-9]{1,2})" + GD_SEP + "([0-9]{1,2})"),
        Pattern.compile(GD_ERA + "([0-9]{1,2})" + GD_KANJI_TAIL),
        Pattern.compile(GD_ERA + "([0-9]{1,2})" + GD_W + "*年\\z"),
        Pattern.compile("([0-9]{1,2})" + GD_NSEP + "([0-9]{1,2})" + GD_NSEP + "([0-9]{4})(?![0-9])"),
        Pattern.compile("([0-9]{1,4})" + GD_NSEP + "([0-9]{1,2})" + GD_NSEP + "([0-9]{1,2})"),
        Pattern.compile("([0-9]{3,4})" + GD_NSEP + "([0-9]{1,2})"),
        Pattern.compile("([0-9]{1,2})" + GD_NSEP + "([0-9]{1,2})"),
        Pattern.compile("([0-9]{1,4})" + GD_KANJI_TAIL),
        Pattern.compile("([0-9]{1,2})" + GD_W + "*月" + GD_W + "*([0-9]{1,2})" + GD_W + "*日"),
        Pattern.compile("([0-9]{1,4})" + GD_W + "*年\\z"),
        Pattern.compile(GD_EDOW + GD_MON + GD_MSEP + "([0-9]{1,2})" + GD_DSEP + "([0-9]{4})(?![0-9])", GD_CI),
        Pattern.compile(GD_EDOW + "([0-9]{1,2})" + GD_MSEP + GD_MON + GD_MSEP + "([0-9]{4})(?![0-9])", GD_CI),
        Pattern.compile(GD_EDOW + "([0-9]{4})" + GD_MSEP + GD_MON + GD_MSEP + "([0-9]{1,2})(?![0-9])", GD_CI),
        Pattern.compile(GD_MON + GD_MSEP + "([0-9]{4})(?![0-9])", GD_CI),
        Pattern.compile("([0-9]{4})" + GD_MSEP + GD_MON, GD_CI),
        Pattern.compile(GD_MON + GD_MSEP + "([0-9]{1,2})(?![0-9])", GD_CI)
    };
    private static final String[] GD_DATE_KINDS = { "eraSep", "eraKanji", "eraYear", "mdy", "ymd", "ym", "md", "kanji", "kanjiMd",
        "year", "monMdy", "monDmy", "monYmd", "monMy", "monYm", "monMd" };
    /** 英語の月名・曜日の先頭3文字（大文字） */
    private static final String GD_MON3 = "JANFEBMARAPRMAYJUNJULAUGSEPOCTNOVDEC";
    private static final String GD_EDOW3 = "SUNMONTUEWEDTHUFRISAT";
    /** T 区切りの時刻（T の前後の空白は可。T の後ろは 時:分、時:分:秒、時:分:秒.小数だけ。時・分・秒は2桁、「:」の前後の空白は可） */
    private static final Pattern GD_T_RE = Pattern.compile(GD_W + "*[Tt]" + GD_W + "*");
    private static final Pattern GD_ISO_TIME_RE = Pattern.compile("([0-9]{2})" + GD_W + "*:" + GD_W + "*([0-9]{2})(?:" + GD_W + "*:" + GD_W
            + "*([0-9]{2})(?:\\.([0-9]+))?)?");
    private static final Pattern GD_DOW_RE = Pattern.compile(GD_W + "*(?:\\(([日月火水木金土])\\)|([日月火水木金土])曜日)");
    private static final String GD_AP = "(午前|午後|AM|PM)";
    private static final Pattern GD_TIME_RE = Pattern.compile("(?:" + GD_AP + GD_W + "*)?(?:([0-9]{1,2})" + GD_W + "*:" + GD_W + "*([0-9]{1,2})(?:" + GD_W + "*:" + GD_W + "*([0-9]{1,2})(?:\\.([0-9]+))?)?"
            + "|([0-9]{1,2})" + GD_W + "*時(?:" + GD_W + "*([0-9]{1,2})" + GD_W + "*分(?:" + GD_W + "*([0-9]{1,2})" + GD_W + "*秒)?)?)"
            + "(?:" + GD_W + "*" + GD_AP + ")?", Pattern.CASE_INSENSITIVE);
    private static final Pattern GD_WS_RE = Pattern.compile(GD_W + "+");
    private static final String GD_DOW = "日月火水木金土";
    /** 元号の最初の年（西暦）。略称（M・T・S・H・R、明・大・昭・平・令）も同じ */
    private static final Map<String, Integer> GD_ERA_START = Map.ofEntries(
            Map.entry("明治", 1868), Map.entry("大正", 1912), Map.entry("昭和", 1926), Map.entry("平成", 1989), Map.entry("令和", 2019),
            Map.entry("M", 1868), Map.entry("T", 1912), Map.entry("S", 1926), Map.entry("H", 1989), Map.entry("R", 2019),
            Map.entry("明", 1868), Map.entry("大", 1912), Map.entry("昭", 1926), Map.entry("平", 1989), Map.entry("令", 2019));

    /**
     * 【不具合修正 通番698】一覧の日付の表示を VB版と同じにする。
     *   VB版の一覧の日付列は書式なし（Mcm0012uScreen.Designer.vb に DefaultCellStyle.Format が無い）で、
     *   DataGridView は DateTime を DateTimeConverter で文字にする（0時0分0秒なら yyyy/MM/dd、それ以外は yyyy/MM/dd H:mm）。
     */
    static String fmtVbGridDate(LocalDateTime dt) {
        if (dt == null) return "";
        String s = dt.format(DATE_FMT);
        if (dt.toLocalTime().equals(java.time.LocalTime.MIDNIGHT)) return s;
        return s + " " + dt.getHour() + ":" + String.format("%02d", dt.getMinute());
    }

    /**
     * 一覧の日付を保存する値にする。画面の値が DB の値の表示と同じ（変えていない）場合は DB の値をそのまま残す
     * （VB版は変えていないセルの値を読み直さないため、表示されない秒も残る）。
     */
    private static LocalDateTime gridDateOrKeep(String s, LocalDateTime current) {
        if (current != null && s != null && fmtVbGridDate(current).equals(s)) return current;
        return parseGridDate(s);
    }

    /**
     * 【不具合修正 通番698】2桁以下の年は TwoDigitYearMax=2049 で西暦にする（00～49 は 2000 年代、50～99 は 1900 年代）。
     *   VB版の DateTime.Parse は Windows の「2桁の年の解釈」を使う。Windows 10/11 の既定は 1950～2049
     *   （この PC は Windows 11 25H2、利用者の設定なしで 2049 を確認）。従来は 2029 にしていた。
     */
    private static int fullYear(String y) {
        int n = Integer.parseInt(y);
        if (y.length() <= 2) return n <= 49 ? 2000 + n : 1900 + n;
        return n;
    }

    /** .NET の空白文字を前後から取り除く */
    private static String netTrim(String s) {
        int b = 0, e = s.length();
        while (b < e && isDotNetTrimChar(s.charAt(b))) b++;
        while (e > b && isDotNetTrimChar(s.charAt(e - 1))) e--;
        return s.substring(b, e);
    }

    /** 【不具合修正 通番698】【VB版準拠】一覧の日付は時刻付きで入力すれば時刻も保存する（従来は日付だけにしていた） */
    private static LocalDateTime parseGridDate(String s) {
        return parseVbGridDateTime(s);
    }

    // ★追加：画面側のmaxlength制限撤廃に伴う、サーバー側桁数チェック用の最大桁数
    //   出典：PlantEntity / BrandKoseiEntity の @Column(length=…) 定義に一致
    private static final int MAX_DREMOSNM_DIGITS = 4;  // DREMOS_NM：実DBは decimal(4,0)
    private static final int MAX_SUPPORT_ID_LENGTH      = 7;  // SUPPORT_ID（CPValidate.xml length=7）
    private static final int MAX_PLANT_NK_LENGTH        = 80; // PLANT_NK
    private static final int MAX_NONYUBUSYO_NK_LENGTH   = 60; // NONYUBUSYO_NK
    private static final int MAX_NONYUTANTOSYA_NK_LENGTH = 40; // NONYUTANTOSYA_NK
    private static final int MAX_NONYUTEL_NO_LENGTH     = 50; // NONYUTEL_NO
    private static final int MAX_BRANDSYOSAI_NK_LENGTH  = 80; // BRANDSYOSAI_NK
    private static final int MAX_BIKO_LENGTH            = 4000; // BIKO（PlantEntity#biko @Column length=4000）
    private static final int MAX_REMOTERENRAKUSAKI_LENGTH = 200; // REMOTERENRAKUSAKI（BrandKoseiEntity#remoterenrakusaki @Column length=200）
    /** 【不具合修正 通番694】No（HYOJIJUN）：CPValidate.xml length=6（値を文字にした長さ） */
    private static final int MAX_HYOJIJUN_LENGTH = 6;

    /**
     * 【不具合修正 通番220】中身の無い新規行（送信時の行番号の抜けから Spring が作った空の行など）か。
     *   ブランド構成IDが無く、ブランド・文字・数値・日付のどの欄も空（.NET の空白だけを含む）、チェックも無い行。
     *   DREMOS契約台数は空行の既定値「0」を空とみなす（画面の isRowContentEmpty と同じ）。
     *   No は画面が自動で振るため判定に使わない（画面の isRowContentEmpty と同じ）。
     *   従来は「ブランドとブランド詳細名が空」だけで判定していたため、他の欄だけ入力した新規行が
     *   入力チェックを通らずに保存へ進み、NOT NULL 違反で関係のない文言が出ていた。
     */
    public static boolean isEmptyNewRow(BrandKoseiRow row) {
        if (row == null) return true;
        if (row.getBrandkoseiId() != null) return false;
        if (row.getBrandId() != null || row.isRemoteFlg() || row.isDremosFlg()) return false;
        String nm = row.getDremosNm();
        if (!isVbNull(nm) && !"0".equals(nm.trim())) return false;
        return isVbNull(row.getBrandsyosaiNk()) && isVbNull(row.getNounyuKbn())
                && isVbNull(row.getNonyuDt()) && isVbNull(row.getTekkyoDt()) && isVbNull(row.getHosyusyusokuDt())
                && isVbNull(row.getRemoterenrakusaki())
                && isVbNull(row.getSystemsekkeiKin()) && isVbNull(row.getKihonsekkeiKin())
                && isVbNull(row.getProgramsakuseiKin()) && isVbNull(row.getBiko());
    }

    private int countAliveBrandRows(Mcm0012uForm form) {
        if (form == null || form.getBrandKoseiRows() == null) {
            return 0;
        }
        int count = 0;
        for (BrandKoseiRow row : form.getBrandKoseiRows()) {
            if (row != null && !row.isDeleteFlg() && !isEmptyNewRow(row)) {
                count++;
            }
        }
        return count;
    }

    private long countMitsumoriByPlantId(Long plantId) {
        String sql = "SELECT COUNT(1) FROM MCM.MCM_TM_MITSUMORI WHERE PLANT_ID = ?";
        Long count = jdbcTemplate.queryForObject(sql, Long.class, plantId);
        return count == null ? 0L : count;
    }

    private long countKikanByPlantId(Long plantId) {
        String sql = "SELECT COUNT(1) FROM MCM.MCM_TK_KIKAN WHERE PLANT_ID = ?";
        Long count = jdbcTemplate.queryForObject(sql, Long.class, plantId);
        return count == null ? 0L : count;
    }

    private long countKikiKotaikanriByBrandkoseiId(Long brandkoseiId) {
        String sql = "SELECT COUNT(1) FROM MCM.MCM_MA_KIKIKOTAIKANRI WHERE BRANDKOSEI_ID = ?";
        Long count = jdbcTemplate.queryForObject(sql, Long.class, brandkoseiId);
        return count == null ? 0L : count;
    }

    /**
     * 【不具合修正 通番14】【VB版準拠】契約マスタで使われているブランド構成ID（VB版 keiyakuCount と同じ条件）。
     *   VB版はこの行のリモート保守・DREMOS契約・DREMOS契約台数を ReadOnly にして、読み込んだ値のまま保存していた。
     */
    private Set<Long> findKeiyakuBrandkoseiIds(Long plantId) {
        Set<Long> ids = new HashSet<>();
        if (plantId == null) return ids;
        for (Number n : brandKoseiRepository.findBrandkoseiIdsUsedByKeiyaku(plantId)) {
            if (n != null) ids.add(n.longValue());
        }
        return ids;
    }

    /**
     * 【不具合修正】画面固有（KENGENBUNRUI_ID=1「納入機器関連」）の実効権限区分を取得する。
     *
     * 元VB: Mcm0012uScreen.vb 161行 GetAuthorityDivision() = CPConstant.AUTHORITY_DIVISION_INSPECTION
     *   → CPCoreUserControl.GetAuthorityDivision() → CPUserInfo.GetAuthorityDivision(functionId)
     *   VB版は「自画面（MCM0012U）が属する機能分類」に対する担当者個別の権限で
     *   非活性制御を行っていたが、mcm-web版のControllerは
     *   UserInfo.getAuthorityDivision()（担当者の全カテゴリ横断の最大権限）を
     *   誤って使用していたため、他カテゴリで更新権限を持つ担当者は
     *   MCM0012U（納入機器関連）が参照権限のみでも「登録」「行削除」「納入機器追加」が
     *   非活性にならない不具合があった（Mcm0010uService/Mcm0021uServiceと同一パターンで修正）。
     *
     * @param loginId    ログインID
     * @param functionId 機能ID（画面ID。MCM0012U自身を渡せば「納入機器関連」カテゴリの実効権限が得られる）
     * @return AppConstants.AUTHORITY_DIVISION_UPDATE / INSPECTION / NONE
     */
    public String findAuthorityDivision(String loginId, String functionId) {
        if (loginId == null) {
            return AppConstants.AUTHORITY_DIVISION_INSPECTION;
        }
        String sql = "SELECT MAX(C.RIYOKENGEN_KBN) FROM MCM.MCM_MO_TANTO A " +
                "JOIN MCM.MCM_MO_TANTOKENGEN B ON B.TANTO_ID=A.TANTO_ID " +
                "JOIN MCM.MCM_MO_KENGENKOSEI C ON C.KENGENBUNRUI_ID=B.KENGENBUNRUI_ID AND C.RIYOKENGEN_KBN=B.RIYOKENGEN_KBN " +
                "JOIN MCM.MCM_MO_KENGENBUNRUI D ON D.KENGENBUNRUI_ID=C.KENGENBUNRUI_ID " +
                "JOIN MCM.MCM_MO_KINO E ON E.KINO_ID=C.KINO_ID WHERE A.LOGIN_ID=? AND E.KINO_ID=?";
        try {
            String kbn = jdbcTemplate.queryForObject(sql, String.class, loginId, functionId);
            if (McmConstants.RIYOKENGEN_KBN_SAKUSEI_CD.equals(kbn)) {
                return AppConstants.AUTHORITY_DIVISION_UPDATE;
            } else if (McmConstants.RIYOKENGEN_KBN_SANSYO_CD.equals(kbn)) {
                return AppConstants.AUTHORITY_DIVISION_INSPECTION;
            }
            return AppConstants.AUTHORITY_DIVISION_NONE;
        } catch (org.springframework.dao.EmptyResultDataAccessException ex) {
            return AppConstants.AUTHORITY_DIVISION_NONE;
        }
    }

    // ========================================
    // データ読込
    // 【変換元】Mcm0012uScreen_Load() + Search()
    // ========================================

    public Mcm0012uForm loadPlantData(Long plantId, String nonyusakiCd,
            String nonyusakiNk, Long nonyusakiId) {
        Mcm0012uForm form = new Mcm0012uForm();
        form.setUpdateMode(Mcm0012uConstants.UPDATE_MODE_UPDATE);
        form.setPlantId(plantId);

        // まずは遷移元から受け取った値を仮設定
        form.setNonyusakiCd(nonyusakiCd);
        form.setNonyusakiNk(nonyusakiNk);
        form.setNonyusakiId(nonyusakiId);

        // 【通番3】登録者/更新者は担当者名で登録している（通番3対応前の古い行はログインIDの可能性があるため表示時に変換する）。
        // ★追加（#300）：ヘッダー側の登録者/更新者（DBの値）を一時保持する変数。
        //   担当者マスタへの変換はブランド構成側のログインIDも合わせて
        //   1クエリでまとめて行うため、この時点ではformにセットしない。
        String plantCreatedBy = "";
        String plantLastupdateBy = "";

        // ★ Long → BigDecimal に変換して findById に渡す
        Optional<PlantEntity> plantOpt = plantRepository.findById(longToBd(plantId));
        if (plantOpt.isPresent()) {
            PlantEntity p = plantOpt.get();

            // plant から採れる情報を設定
            form.setSupportId(p.getSupportId());
            form.setPlantNk(p.getPlantNk());
            form.setTehaiseiban(p.getTehaiseiban());
            form.setNonyuDt(fmtDate(p.getNonyuDt()));
            form.setTekkyoDt(fmtDate(p.getTekkyoDt()));
            form.setHosyusyusokuDt(fmtDate(p.getHosyusyusokuDt()));
            form.setSystemkadojikan(bdToStr(p.getSystemkadojikan()));
            form.setSystemkadonissu(bdToStr(p.getSystemkadonissu()));
            form.setSystemkadoyoubi(p.getSystemkadoyoubi());
            form.setNonyubusyoNk(p.getNonyubusyoNk());
            form.setNonyutantosyaNk(p.getNonyutantosyaNk());
            form.setNonyutelNo(p.getNonyutelNo());
            form.setNonyufaxNo(p.getNonyufaxNo());
            form.setBiko(p.getBiko());
            form.setDtsrenkeiFlg(p.getDtsrenkeiFlg() != null && p.getDtsrenkeiFlg() == 1);

            // 【変換元】KOSINRIREKIGroupBox ? 登録日時/登録者/更新日時/更新者（ReadOnly）
            // ★修正（#300）：登録者/更新者は古い行のログインIDをそのまま出さず、
            //   担当者マスタ変換後の値をform確定時（後段）にまとめてセットする。
            form.setCreatedDt(fmtDateTime(p.getCreatedDt()));
            form.setLastupdateDt(fmtDateTime(p.getLastupdateDt()));
            // 【不具合修正 #296】表示時点の LASTUPDATE_DT を排他キーとして画面へ渡す
            form.setLockLastupdateDt(ExclusiveLockKey.format(p.getLastupdateDt()));
            plantCreatedBy = p.getCreatedBy() != null ? p.getCreatedBy() : "";
            plantLastupdateBy = p.getLastupdateBy() != null ? p.getLastupdateBy() : "";

            // ★ URLから nonyusakiId が来ていなくても、Plant から補完する
            if (form.getNonyusakiId() == null && p.getNonyusakiId() != null) {
                form.setNonyusakiId(bdToLong(p.getNonyusakiId()));
            }
        } else {
            // 【不具合修正 通番674】【VB版準拠】Search：取得件数が0件なら MSG_0003 を表示し、
            //   プラント削除・行削除・登録・納入機器追加を使えなくする（画面側で無効にする）。
            form.setPlantNotFound(true);
        }

        // ★ 納入先コード・納入先名を DB から補完する
        //    これにより、0010のサポートIDリンクのように
        //    URLに nonyusakiCd / nonyusakiNk が無い遷移でも右上表示が出る
        if (form.getNonyusakiId() != null) {
            Optional<NonyusakiEntity> nonyusakiOpt =
                nonyusakiRepository.findById(longToBd(form.getNonyusakiId()));

            if (nonyusakiOpt.isPresent()) {
                NonyusakiEntity n = nonyusakiOpt.get();

                // DBの正を優先して表示項目を設定
                form.setNonyusakiCd(n.getNonyusakiCd());
                form.setNonyusakiNk(n.getNonyusakiNk());
            }
        }

        // もしDBから取得できなかった場合のみ、遷移元パラメータを利用
        if (isEmpty(form.getNonyusakiCd())) {
            form.setNonyusakiCd(nonyusakiCd);
        }
        if (isEmpty(form.getNonyusakiNk())) {
            form.setNonyusakiNk(nonyusakiNk);
        }

        // ブランド構成読込（VB版はプラントが見つからない場合はブランド構成を読まない）
        List<BrandKoseiEntity> bkList = form.isPlantNotFound()
                ? new ArrayList<>()
                : brandKoseiRepository.findByPlantIdOrderByHyojijun(plantId);

        // 【不具合修正 通番14】契約マスタで使われている行（VB版 Search の keiyakuCount と同じ条件 JOTAI='2'）。
        //   従来は JOTAI IN (2, 4) で判定しており、VB版と ReadOnly になる行が異なっていた。
        Set<Long> activeSet;
        try {
            activeSet = form.isPlantNotFound() ? new HashSet<>() : findKeiyakuBrandkoseiIds(plantId);
        } catch (Exception e) {
            log.warn("契約チェックスキップ（テーブル未作成の可能性）: {}", e.getMessage());
            activeSet = new HashSet<>();
        }

        // ★追加（#300）：ヘッダー＋ブランド構成グリッド全行の登録者/更新者の値（古い行ではログインID）を収集し、
        //   担当者マスタを1クエリでまとめて取得する（N+1回避）。
        Set<String> loginIds = new HashSet<>();
        loginIds.add(plantCreatedBy);
        loginIds.add(plantLastupdateBy);
        for (BrandKoseiEntity entity : bkList) {
            loginIds.add(entity.getCreatedBy());
            loginIds.add(entity.getLastupdateBy());
        }
        Map<String, String> tantoNkMap = buildTantoNkMap(loginIds);

        // ★追加（#300）：ヘッダー側の登録者/更新者を担当者名に変換して確定
        form.setCreatedBy(resolveTantoNk(plantCreatedBy, tantoNkMap));
        form.setLastupdateBy(resolveTantoNk(plantLastupdateBy, tantoNkMap));

        List<BrandKoseiRow> rows = new ArrayList<>();
        for (BrandKoseiEntity entity : bkList) {
            BrandKoseiRow r = new BrandKoseiRow();
            r.setBrandkoseiId(entity.getBrandkoseiId());
            r.setPlantId(entity.getPlantId());
            r.setHyojijun(bdToStr(entity.getHyojijun()));
            r.setBrandId(entity.getBrandId());
            r.setBrandsyosaiNk(entity.getBrandsyosaiNk());
            r.setNounyuKbn(entity.getNounyuKbn());
            // 【不具合修正 通番698】【VB版準拠】一覧の日付は VB版の表示（書式なしの DateTime 列）と同じにする
            r.setNonyuDt(fmtVbGridDate(entity.getNonyuDt()));
            r.setTekkyoDt(fmtVbGridDate(entity.getTekkyoDt()));
            r.setHosyusyusokuDt(fmtVbGridDate(entity.getHosyusyusokuDt()));
            r.setRemoteFlg(entity.getRemoteFlg() != null && entity.getRemoteFlg() == 1);
            r.setRemoterenrakusaki(entity.getRemoterenrakusaki());
            r.setDremosFlg(entity.getDremosFlg() != null && entity.getDremosFlg() == 1);
            r.setDremosNm(bdToStr(entity.getDremosNm()));
            r.setSystemsekkeiKin(bdToStr(entity.getSystemsekkeiKin()));
            r.setKihonsekkeiKin(bdToStr(entity.getKihonsekkeiKin()));
            r.setProgramsakuseiKin(bdToStr(entity.getProgramsakuseiKin()));
            r.setBiko(entity.getBiko());

            r.setCreatedDt(fmtDateTime(entity.getCreatedDt()));
            r.setLastupdateDt(fmtDateTime(entity.getLastupdateDt()));
            // 【不具合修正 #296】ブランド構成行ごとの排他キー
            r.setLockLastupdateDt(ExclusiveLockKey.format(entity.getLastupdateDt()));
            // ★修正（#300）：登録者/更新者を担当者マスタの担当者名に変換してセット
            r.setCreatedBy(resolveTantoNk(entity.getCreatedBy(), tantoNkMap));
            r.setLastupdateBy(resolveTantoNk(entity.getLastupdateBy(), tantoNkMap));

            r.setHasActiveContract(activeSet.contains(entity.getBrandkoseiId()));
            rows.add(r);
        }
        form.setBrandKoseiRows(rows);

        // ★修正：既存ブランド構成が0件の場合でも、デフォルト空行は追加しない。
        //   HTML側の末尾空行テンプレートが brandKoseiRows[0] として機能するため、
        //   ここで rows が空のままでも画面上は問題なく1行目の入力欄が表示される。
        return form;
    }

    // ========================================
    // バリデーション
    // ========================================

    /** 更新対象のプラントがあるか（更新モードでプラントIDがある） */
    public static boolean isUpdateTarget(Mcm0012uForm form) {
        return form != null && form.getUpdateMode() == Mcm0012uConstants.UPDATE_MODE_UPDATE && form.getPlantId() != null;
    }

    public List<String> validate(Mcm0012uForm form) {
        List<String> errors = new ArrayList<>();

        // 【不具合修正 通番695】【VB版準拠】サポートID：必須（FWM_0001E）→ 桁数（Shift_JIS 7バイト、FWM_0002E）
        //   → 半角（CPCommonUtility.IsCheckHankaku：[!-~｡-ﾟ ]、FWM_0008E）の順（CPValidateUtilty.IsErrorCell）。
        //   従来はサーバーで半角を確かめず、桁数も文字数で数えていた。
        String supportId = form.getSupportId();
        if (isEmpty(supportId)) {
            errors.add("サポートIDは必ず入力してください。");
        } else if (sjisByteLength(supportId) > MAX_SUPPORT_ID_LENGTH) {
            errors.add("サポートIDは" + MAX_SUPPORT_ID_LENGTH + "桁以下で入力してください。");
        } else if (!isVbHankaku(supportId)) {
            errors.add("サポートIDは半角で入力してください。");
        }
        // 【不具合修正】【VB版準拠】文字の桁数は Shift_JIS のバイト数（CPCommonUtility.IsCheckMaxByte。CPValidate.xml の length）。
        //   項目名は登録の時の ValidateAuto と同じ CPValidate.xml の名前（Tag が無いため）。一覧は列見出し。
        //   従来は文字数で数え、文言も画面と違っていた（「…50文字以内で」「ブランド構成 n行目: …」）。
        addByteLengthError(errors, form.getPlantNk(), 80, "プラント名");
        // 【不具合修正 通番690】【VB版準拠】単票の日付は空白だけなら未入力、それ以外は yyyy/MM/dd だけ（前後の空白も不可）。
        //   文言は VB版 FWM_0006E（CPValidateUtilty.IsErrorCell：Mask.ToUpper）と同じ。
        addHeaderDateError(errors, form.getNonyuDt(), "納入日");
        addHeaderDateError(errors, form.getTekkyoDt(), "撤去日");
        addHeaderDateError(errors, form.getHosyusyusokuDt(), "保守終息日");
        addByteLengthError(errors, form.getNonyubusyoNk(), 60, "納入部署");
        addByteLengthError(errors, form.getNonyutantosyaNk(), 40, "納入担当者");
        addByteLengthError(errors, form.getNonyutelNo(), 50, "納入電話");
        addByteLengthError(errors, form.getNonyufaxNo(), 50, "納入FAX");
        addByteLengthError(errors, form.getTehaiseiban(), 50, "手配製番");
        addByteLengthError(errors, form.getBiko(), 4000, "備考");

        if (form.getBrandKoseiRows() != null) {
            for (int i = 0; i < form.getBrandKoseiRows().size(); i++) {
                BrandKoseiRow row = form.getBrandKoseiRows().get(i);
                if (row == null || row.isDeleteFlg()) {
                    continue;
                }
                // 【不具合修正 通番220】中身の無い新規行（行番号の抜け等）は対象外
                if (isEmptyNewRow(row)) {
                    continue;
                }
                int n = i + 1;

                // 【不具合修正 通番694】【VB版準拠】No：必須（FWM_0001E）・数値（FWM_0003E）・6桁（値を文字にした長さ、FWM_0002E）。
                //   VB版の文言（行番号を付けない原文）にする。
                addUnique(errors, validateHyojijun(row.getHyojijun()));
                // 【不具合修正 通番700】【VB版準拠】文言は VB版の原文 FWM_0001E（{0}＝列見出し。行番号は付けない。画面と同じ）
                if (row.getBrandId() == null) {
                    addUnique(errors, "ブランドは必ず入力してください。");
                }
                if (isEmpty(row.getBrandsyosaiNk())) {
                    addUnique(errors, "ブランド詳細は必ず入力してください。");
                }
                addByteLengthError(errors, row.getBrandsyosaiNk(), 80, "ブランド詳細");
                // 【不具合修正 通番698】【VB版準拠】一覧の日付は DateTime.Parse（ja-JP）で読める値。
                //   文言は VB版 CPDataGridView.DataError の FWM_0006E（Mask をそのまま使う）と同じ。
                addGridDateError(errors, row.getNonyuDt(), "納入日");
                addGridDateError(errors, row.getTekkyoDt(), "撤去日");
                addGridDateError(errors, row.getHosyusyusokuDt(), "保守終息日");
                // 【不具合修正 通番697】【VB版準拠】金額：Decimal.Parse(NumberStyles.Any) で読めない値は FWM_0003E、
                //   Decimal の範囲を超える値は FWM_0002E（桁数指定なしのため 28 桁）。MCM0015U の金額と同じ。
                addKinError(errors, row.getSystemsekkeiKin(), "システム設計費");
                addKinError(errors, row.getKihonsekkeiKin(), "基本設計費");
                addKinError(errors, row.getProgramsakuseiKin(), "プログラム作成費");
                // ★重要：#254の主原因カラム（実DB decimal(4,0)＝最大9999）
                // ★修正：負数チェックを追加。負数は桁数チェックより先に判定し、専用メッセージを表示する。
                // 【不具合修正】【VB版準拠】CPValidate.xml DREMOS_NM（Decimal・length=4・min=0）：読めない値は FWM_0003E、
                //   値を文字にした長さが4を超えると FWM_0002E、0 未満は FWM_0004E の順（IsErrorCell）。行番号は付けない
                if (!isEmpty(row.getDremosNm())) {
                    VbDecimal nm = parseVbDecimal(row.getDremosNm());
                    if (nm == null) {
                        addUnique(errors, "DREMOS契約台数は数値で入力してください。");
                    } else if (nm.overflow) {
                        addUnique(errors, "DREMOS契約台数は28桁以下で入力してください。");
                    } else if (nm.plain.length() > MAX_DREMOSNM_DIGITS) {
                        addUnique(errors, "DREMOS契約台数は" + MAX_DREMOSNM_DIGITS + "桁以下で入力してください。");
                    } else if (nm.plain.startsWith("-")) {
                        addUnique(errors, "DREMOS契約台数は0より大きい値を入力してください。");
                    }
                }
                addByteLengthError(errors, row.getRemoterenrakusaki(), 200, "リモート連絡先");
                addByteLengthError(errors, row.getBiko(), 4000, "備考");
            }
        }
        return errors;
    }

    /** 文字の桁数の誤り（FWM_0002E。Shift_JIS のバイト数。空白だけの値は確かめない：VB版 IsErrorCell） */
    private static void addByteLengthError(List<String> errors, String v, int max, String label) {
        if (!isEmpty(v) && sjisByteLength(v) > max) {
            addUnique(errors, label + "は" + max + "桁以下で入力してください。");
        }
    }

    /** 同じ文言（行番号を含まない VB版の原文）は1回だけ加える */
    private static void addUnique(List<String> errors, String msg) {
        if (msg != null && !errors.contains(msg)) errors.add(msg);
    }

    /** 単票の日付の書式エラー（FWM_0006E。VB版 IsErrorCell は Mask を大文字にして表示する） */
    private static void addHeaderDateError(List<String> errors, String v, String label) {
        if (!isEmpty(v) && parseExactYmd(v) == null) {
            addUnique(errors, label + "はYYYY/MM/DDの書式で入力してください。");
        }
    }

    /** 一覧の日付の書式エラー（FWM_0006E。VB版 CPDataGridView.DataError は Mask をそのまま表示する） */
    private static void addGridDateError(List<String> errors, String v, String label) {
        if (!isEmpty(v) && parseVbGridDateTime(v) == null) {
            addUnique(errors, label + "はyyyy/MM/ddの書式で入力してください。");
        }
    }

    /** 金額の数値エラー（FWM_0003E）・範囲エラー（FWM_0002E、28桁） */
    private static void addKinError(List<String> errors, String v, String label) {
        if (isEmpty(v)) return;
        VbDecimal d = parseVbDecimal(v);
        if (d == null) {
            addUnique(errors, label + "は数値で入力してください。");
        } else if (d.overflow) {
            addUnique(errors, label + "は28桁以下で入力してください。");
        }
    }

    /** No（HYOJIJUN）のエラー文言（無ければ null） */
    private static String validateHyojijun(String v) {
        if (isVbNull(v)) return "Noは必ず入力してください。";
        VbDecimal d = parseVbDecimal(v);
        if (d == null) return "Noは数値で入力してください。";
        if (d.overflow || d.plain.length() > MAX_HYOJIJUN_LENGTH) {
            return "Noは" + MAX_HYOJIJUN_LENGTH + "桁以下で入力してください。";
        }
        return null;
    }

    /** 整数部の桁数 */
    private static int integerDigits(BigDecimal bd) {
        BigDecimal a = bd.abs().setScale(0, RoundingMode.DOWN);
        return a.signum() == 0 ? 1 : a.precision();
    }

    /**
     * 【変換元】MasterUpdate()
     * ブランド構成が1件以上存在することを保証して保存系前提条件を確認する。
     */
    public List<String> validateForSave(Mcm0012uForm form) {
        List<String> errors = validate(form);
        if (countAliveBrandRows(form) == 0) {
            // 【VB版準拠】MasterUpdate のブランド構成0件チェック：CPMessage.xml MSG_0049E と同じ文言
            errors.add("ブランド情報が設定されていません。");
        }
        // ★追加：ブランド構成削除の参照整合性チェック
        //   画面の「行削除」ボタン押下時点ではdeleteFlgを立てて非表示にするだけで、
        //   実際の削除はUpdateButton押下時のsaveAll()内で一括実行される。
        //   そのため、削除対象行が機器個体管理で使用中でないかを保存前にここで検証する。
        errors.addAll(checkBrandKoseiRowsDeletable(form));
        return errors;
    }

    /**
     * 【変換元】BeforeDeleteBrandKoseiCheck()
     * フォーム上で削除フラグが立っている既存ブランド構成行について、
     * 機器個体管理（MCM_MA_KIKIKOTAIKANRI）で使用中でないかをチェックする。
     *
     * 【不具合修正 通番711】プラント削除の時も Controller から呼ぶ（VB版 EnterUpDate の確認と同じ）。
     */
    public List<String> checkBrandKoseiRowsDeletable(Mcm0012uForm form) {
        List<String> errors = new ArrayList<>();
        if (form.getBrandKoseiRows() == null) {
            return errors;
        }
        for (BrandKoseiRow row : form.getBrandKoseiRows()) {
            if (row == null || !row.isDeleteFlg() || row.getBrandkoseiId() == null) {
                continue;
            }
            if (!isUpdateTarget(form)) {
                String msg = "指定されたブランド構成行はこのプラントに属していません。";
                if (!errors.contains(msg)) errors.add(msg);
                continue;
            }
            for (String e : checkBrandKoseiDeletable(row.getBrandkoseiId(), form.getPlantId())) {
                // 同じ文言は1回だけにする（VB版は最初の1件で止まる）
                if (!errors.contains(e)) errors.add(e);
            }
        }
        return errors;
    }

    /**
     * 【変換元】NONYUSAKITSUIKAButton_Click()
     * 納入機器追加前専用チェック。
     */
    public List<String> validateForAddEquipment(Mcm0012uForm form) {
        return validateForSave(form);
    }

    /**
     * 【VB版準拠】登録する変更があるか（VB版 CheckExistUpdated：DataSet.HasChanges が False なら FWM_0010E）。
     *   新規のプラントは常に変更あり。既存のプラントは、プラントを変えた・行を追加／削除した・既存行を変えた場合に変更あり。
     *   変更の有無が届かない（null）場合は変更ありとして扱う。
     */
    public boolean hasAnyChange(Mcm0012uForm form) {
        if (!isUpdateTarget(form)) return true;
        if (!Boolean.FALSE.equals(form.getHeaderChanged())) return true;
        if (form.getBrandKoseiRows() == null) return false;
        for (BrandKoseiRow row : form.getBrandKoseiRows()) {
            if (row == null) continue;
            if (row.getBrandkoseiId() == null) {
                if (!row.isDeleteFlg() && !isEmptyNewRow(row)) return true;
                continue;
            }
            if (row.isDeleteFlg()) return true;
            if (!Boolean.FALSE.equals(row.getRowChanged())) return true;
        }
        return false;
    }

    // ========================================
    // プラント + ブランド構成 一括保存
    // ========================================

    /**
     * プラント＋ブランド構成の一括保存。
     *
     * 【不具合修正 #296】楽観的排他制御（画面表示時点の LASTUPDATE_DT と DB の現在値の比較＋排他条件付き UPDATE）。
     *
     * 【不具合修正 通番12】【VB準拠】処理の順番を VB版 CPCoreUserControl.UpdateAll(親, 子, 親キー, 子キー)
     *   （CPCoreUserControl.vb 504～581）と同じにする。
     *     (1) 子（ブランド構成）の削除 → (2) 親（プラント）の更新 → (3) 子の更新 → DB へ送る（flush）
     *     → (4) 親・子それぞれ「DBの最大値＋1」を1回だけ取得 → (5) 親の追加 → (6) 子の追加（1行ごとに＋1）。
     *   従来は findNextPlantId・findMaxBrandkoseiId（MAX+1）で決めた番号を持つ新しいエンティティを
     *   save()/saveAndFlush() していたため merge（SELECT → UPDATE）となり、他の人が同じ番号で登録していると
     *   その人の行を上書きし得た。追加は必ず INSERT し、一意制約違反なら FWM_0020E で全体をロールバックする。
     *
     * 【不具合修正 通番219・713】【VB準拠】変えた行だけを更新する（VB版は DataAdapter の行の状態で、変えた行だけを送る）。
     *   プラントは画面で変えた場合（headerChanged）だけ、既存行は変えた行（rowChanged）だけを UPDATE し、
     *   変えていないプラント・行は更新日時・更新者を書き換えず、排他チェックの対象にもしない。
     *
     * 【不具合修正 通番13】DTSマスタ連携フラグは画面の値で更新しない（更新は DB の値のまま、新規は 0）。
     * 【不具合修正 通番14】契約マスタで使われている行のリモート保守・DREMOS契約・DREMOS契約台数は DB の値のまま。
     * 【不具合修正 通番220】中身の無い新規行（行番号の抜けから作られた行）は保存しない。
     *
     * @throws ExclusiveControlException 排他競合を検知した場合（DBは更新しない）
     * @throws DuplicateDataException     追加でキーが重複した場合（FWM_0020E。DBは更新しない）
     */
    @Transactional
    public Long saveAll(Mcm0012uForm form, String loginUser) {
        LocalDateTime now = LocalDateTime.now();
        boolean isUpdate = isUpdateTarget(form);
        List<BrandKoseiRow> rows = new ArrayList<>();
        if (form.getBrandKoseiRows() != null) {
            for (BrandKoseiRow row : form.getBrandKoseiRows()) {
                if (row == null) continue;
                if (row.getBrandkoseiId() == null && (row.isDeleteFlg() || isEmptyNewRow(row))) continue;
                rows.add(row);
            }
        }

        // (1) 子を削除（VB: DeleteRows(childDataTable)）
        for (BrandKoseiRow row : rows) {
            if (row.isDeleteFlg() && row.getBrandkoseiId() != null) {
                // 【不具合修正 #296】【R-SEC-03】所属プラント一致と排他キーを検証して削除する
                deleteBrandKoseiWithLock(row.getBrandkoseiId(), row.getLockLastupdateDt(),
                        isUpdate ? form.getPlantId() : null);
            }
        }

        // (2) 親を更新（VB: UpdateRows(parentDataTable)。変えた場合だけ）
        Long savedPlantId = isUpdate ? form.getPlantId() : null;
        if (isUpdate && !Boolean.FALSE.equals(form.getHeaderChanged())) {
            PlantEntity plant = plantRepository.findById(longToBd(form.getPlantId()))
                    // 【不具合修正 #296】他ユーザーが削除済みのケースも排他エラーとする
                    .orElseThrow(this::exclusiveError);
            // 【不具合修正 #296】排他チェック（入力内容の妥当性より先に判定する）
            LocalDateTime version = ExclusiveLockKey.nextVersion(plant.getLastupdateDt());
            checkPlantLock(plant, form.getLockLastupdateDt(), version, loginUser);
            copyHeaderToPlant(form, plant);
            // 【不具合修正 通番13】DTSマスタ連携フラグは画面の値で更新しない（DB の値のまま）
            plant.setLastupdateDt(version);
            plant.setLastupdateBy(loginUser);
            plantRepository.save(plant);
            plantRepository.flush();
        }

        // (3) 子を更新（VB: UpdateRows(childDataTable)。変えた行だけ）
        Set<Long> keiyakuIds = isUpdate ? findKeiyakuBrandkoseiIds(form.getPlantId()) : new HashSet<>();
        for (BrandKoseiRow row : rows) {
            if (row.isDeleteFlg() || row.getBrandkoseiId() == null || row.getBrandkoseiId() <= 0) continue;
            if (Boolean.FALSE.equals(row.getRowChanged())) continue;
            // 【不具合修正 #296】既存行が他ユーザーに削除されていた場合は排他エラー
            BrandKoseiEntity entity = brandKoseiRepository.findById(row.getBrandkoseiId())
                    .orElseThrow(this::exclusiveError);
            // 【R-SEC-03】他プラントのブランド構成行の更新・契約保護バイパスを拒否
            if (!isUpdate || entity.getPlantId() == null || !form.getPlantId().equals(entity.getPlantId())) {
                log.warn("MCM0012U 他プラントのブランド構成行更新を拒否: formPlantId={}, entityPlantId={}, brandkoseiId={}",
                        form.getPlantId(), entity.getPlantId(), row.getBrandkoseiId());
                throw exclusiveError();
            }
            // 【不具合修正 #296】排他チェック
            checkBrandKoseiLock(entity, row.getLockLastupdateDt(), now, loginUser);
            boolean keiyaku = keiyakuIds.contains(entity.getBrandkoseiId());
            copyRowToEntity(row, entity, keiyaku);
            LocalDateTime brandVersion = entity.getLastupdateDt();
            brandKoseiRepository.saveAndFlush(entity);
            // JPA監査リスナーの時刻設定後にも、確保した排他キーを保持する。
            jdbcTemplate.update("UPDATE MCM.MCM_MA_BRAND_KOSEI SET LASTUPDATE_DT=?, LASTUPDATE_BY=? WHERE BRANDKOSEI_ID=?",
                    brandVersion, loginUser, entity.getBrandkoseiId());
        }
        // VB版と同じく「削除・更新 → 採番（MAX の SELECT）→ 追加（INSERT）」の順で SQL を実行する
        brandKoseiRepository.flush();

        // (4)(5) 親の採番・追加（VB: GetMaxValue(parentDataTable) + 1 → InsertRow(parentRow)）
        if (!isUpdate) {
            BigDecimal max = jdbcTemplate.queryForObject("SELECT MAX(PLANT_ID) FROM MCM.MCM_MA_PLANT", BigDecimal.class);
            BigDecimal nextPlantId = (max == null ? BigDecimal.ZERO : max).add(BigDecimal.ONE);
            PlantEntity plant = new PlantEntity();
            plant.setPlantId(nextPlantId);
            copyHeaderToPlant(form, plant);
            // 【不具合修正 通番13】【VB版準拠】新規は DTSマスタ連携フラグ 0（Search：plantNewRow.DTSRENKEI_FLG = 0）
            plant.setDtsrenkeiFlg(0);
            plant.setCreatedDt(now);
            plant.setCreatedBy(loginUser);
            plant.setLastupdateDt(now);
            plant.setLastupdateBy(loginUser);
            insertPlant(plant);
            savedPlantId = nextPlantId.longValue();
        }

        // (4)(6) 子の採番・追加（VB: GetMaxValue(childDataTable) + 1 → 1行ごとに＋1 して InsertRow）
        Long nextBrandkoseiId = null;
        for (BrandKoseiRow row : rows) {
            if (row.getBrandkoseiId() != null || row.isDeleteFlg()) continue;
            if (nextBrandkoseiId == null && isUpdate && Boolean.FALSE.equals(form.getHeaderChanged())
                    && !plantRepository.existsById(longToBd(savedPlantId))) {
                // プラントを変えずに行だけ追加する場合、他の人がプラントを削除していたら排他エラーにする
                // （外部キー違反を「桁数の上限」の文言で出さないため）
                throw exclusiveError();
            }
            if (nextBrandkoseiId == null) {
                BigDecimal max = jdbcTemplate.queryForObject(
                        "SELECT MAX(BRANDKOSEI_ID) FROM MCM.MCM_MA_BRAND_KOSEI", BigDecimal.class);
                nextBrandkoseiId = (max == null ? 0L : max.longValue()) + 1;
            }
            BrandKoseiEntity entity = new BrandKoseiEntity();
            entity.setBrandkoseiId(nextBrandkoseiId++);
            entity.setPlantId(savedPlantId);
            copyRowToEntity(row, entity, false);
            entity.setCreatedDt(now);
            entity.setCreatedBy(loginUser);
            entity.setLastupdateDt(now);
            entity.setLastupdateBy(loginUser);
            insertBrandKosei(entity);
        }

        // 登録がすべて成功してからフォームへ反映する（失敗時に新しい番号が画面へ残らないようにする）
        form.setPlantId(savedPlantId);
        return savedPlantId;
    }

    /** 【R-DB-01 / Oracle 互換】空文字 "" を NULL に変換する（空白のみの文字列は保持する） */
    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** 単票の値をプラントに写す（DTSマスタ連携フラグ・監査列は写さない） */
    private void copyHeaderToPlant(Mcm0012uForm form, PlantEntity plant) {
        plant.setNonyusakiId(longToBd(form.getNonyusakiId()));
        plant.setSupportId(form.getSupportId());
        plant.setPlantNk(emptyToNull(form.getPlantNk()));
        plant.setTehaiseiban(emptyToNull(form.getTehaiseiban()));
        plant.setNonyuDt(parseHeaderDate(form.getNonyuDt()));
        plant.setTekkyoDt(parseHeaderDate(form.getTekkyoDt()));
        plant.setHosyusyusokuDt(parseHeaderDate(form.getHosyusyusokuDt()));
        plant.setSystemkadojikan(toBd(form.getSystemkadojikan()));
        plant.setSystemkadonissu(toBd(form.getSystemkadonissu()));
        plant.setSystemkadoyoubi(emptyToNull(form.getSystemkadoyoubi()));
        plant.setNonyubusyoNk(emptyToNull(form.getNonyubusyoNk()));
        plant.setNonyutantosyaNk(emptyToNull(form.getNonyutantosyaNk()));
        plant.setNonyutelNo(emptyToNull(form.getNonyutelNo()));
        plant.setNonyufaxNo(emptyToNull(form.getNonyufaxNo()));
        plant.setBiko(emptyToNull(form.getBiko()));
    }

    /**
     * 画面の行をブランド構成に写す。
     * @param keepContractFlags true のとき（契約マスタで使われている行）、リモート保守・DREMOS契約・DREMOS契約台数は
     *                          画面の値を使わず DB の値のまま残す（通番14。VB版はこれらのセルを ReadOnly にしていた）
     */
    private void copyRowToEntity(BrandKoseiRow row, BrandKoseiEntity entity, boolean keepContractFlags) {
        entity.setBrandId(row.getBrandId());
        entity.setBrandsyosaiNk(row.getBrandsyosaiNk());
        entity.setNounyuKbn(emptyToNull(row.getNounyuKbn()));
        // 【不具合修正 通番698】時刻付きの入力は時刻も保存する。表示のまま（変えていない）値は DB の値を残す（秒を落とさない）
        entity.setNonyuDt(gridDateOrKeep(row.getNonyuDt(), entity.getNonyuDt()));
        entity.setTekkyoDt(gridDateOrKeep(row.getTekkyoDt(), entity.getTekkyoDt()));
        entity.setHosyusyusokuDt(gridDateOrKeep(row.getHosyusyusokuDt(), entity.getHosyusyusokuDt()));
        if (!keepContractFlags) {
            entity.setRemoteFlg(row.isRemoteFlg() ? 1 : 0);
            entity.setDremosFlg(row.isDremosFlg() ? 1 : 0);
            entity.setDremosNm(toBd(row.getDremosNm()));
        }
        entity.setRemoterenrakusaki(emptyToNull(row.getRemoterenrakusaki()));
        // 【不具合修正 通番694】No は DB 列 decimal(6,0) と同じく小数を四捨五入して整数にする（MCM0015U と同じ）
        BigDecimal no = toBd(row.getHyojijun());
        entity.setHyojijun(no == null ? null : no.setScale(0, RoundingMode.HALF_UP));
        entity.setSystemsekkeiKin(toBd(row.getSystemsekkeiKin()));
        entity.setKihonsekkeiKin(toBd(row.getKihonsekkeiKin()));
        entity.setProgramsakuseiKin(toBd(row.getProgramsakuseiKin()));
        entity.setBiko(emptyToNull(row.getBiko()));
    }

    // ===================== 新規登録（INSERT） =====================

    /**
     * 【不具合修正 通番12】プラントを INSERT する（VB: Mcm0012uDataSet.xsd の MCM_MA_PLANT の InsertCommand と同じ21列）。
     * 一意制約違反（PLANT_ID の重複）の場合は FWM_0020E の {@link DuplicateDataException} をスローする。
     */
    private void insertPlant(PlantEntity p) {
        Object[] args = {
                p.getPlantId(), p.getNonyusakiId(), p.getSupportId(), p.getPlantNk(), p.getNonyubusyoNk(),
                p.getNonyutantosyaNk(), p.getNonyutelNo(), p.getNonyufaxNo(), p.getSystemkadojikan(),
                p.getSystemkadonissu(), p.getSystemkadoyoubi(), toTimestamp(p.getNonyuDt()), toTimestamp(p.getTekkyoDt()),
                toTimestamp(p.getHosyusyusokuDt()), p.getBiko(), toTimestamp(p.getCreatedDt()), p.getCreatedBy(),
                toTimestamp(p.getLastupdateDt()), p.getLastupdateBy(), p.getDtsrenkeiFlg(), p.getTehaiseiban() };
        int[] types = {
                Types.NUMERIC, Types.NUMERIC, Types.NVARCHAR, Types.NVARCHAR, Types.NVARCHAR,
                Types.NVARCHAR, Types.NVARCHAR, Types.NVARCHAR, Types.NUMERIC,
                Types.NUMERIC, Types.NVARCHAR, Types.TIMESTAMP, Types.TIMESTAMP,
                Types.TIMESTAMP, Types.NVARCHAR, Types.TIMESTAMP, Types.NVARCHAR,
                Types.TIMESTAMP, Types.NVARCHAR, Types.INTEGER, Types.NVARCHAR };
        try {
            jdbcTemplate.update(
                    "INSERT INTO MCM.MCM_MA_PLANT (PLANT_ID, NONYUSAKI_ID, SUPPORT_ID, PLANT_NK, NONYUBUSYO_NK,"
                    + " NONYUTANTOSYA_NK, NONYUTEL_NO, NONYUFAX_NO, SYSTEMKADOJIKAN,"
                    + " SYSTEMKADONISSU, SYSTEMKADOYOUBI, NONYU_DT, TEKKYO_DT,"
                    + " HOSYUSYUSOKU_DT, BIKO, CREATED_DT, CREATED_BY,"
                    + " LASTUPDATE_DT, LASTUPDATE_BY, DTSRENKEI_FLG, TEHAISEIBAN)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    args, types);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateKey(ex)) {
                log.info("MCM0012U 新規登録で PLANT_ID が重複しました PLANT_ID={}", p.getPlantId());
                throw new DuplicateDataException(MSG_DUPLICATE);
            }
            throw ex;
        }
    }

    /**
     * 【不具合修正 通番12】ブランド構成を INSERT する（BrandKoseiEntity の全列）。
     * 一意制約違反（BRANDKOSEI_ID の重複）の場合は FWM_0020E の {@link DuplicateDataException} をスローする。
     * 呼び出し元の @Transactional により、登録全体（削除・更新を含む）がロールバックされる。
     */
    private void insertBrandKosei(BrandKoseiEntity e) {
        Object[] args = {
                e.getBrandkoseiId(), e.getPlantId(), e.getBrandId(), e.getBrandsyosaiNk(),
                e.getSystemsekkeiKin(), e.getKihonsekkeiKin(), e.getProgramsakuseiKin(),
                toTimestamp(e.getNonyuDt()), toTimestamp(e.getTekkyoDt()), toTimestamp(e.getHosyusyusokuDt()),
                e.getHyojijun(), e.getBiko(), e.getRemoteFlg(), e.getRemoterenrakusaki(), e.getDremosFlg(),
                e.getDremosNm(), e.getNounyuKbn(), toTimestamp(e.getCreatedDt()), e.getCreatedBy(),
                toTimestamp(e.getLastupdateDt()), e.getLastupdateBy() };
        int[] types = {
                Types.BIGINT, Types.BIGINT, Types.BIGINT, Types.NVARCHAR,
                Types.NUMERIC, Types.NUMERIC, Types.NUMERIC,
                Types.TIMESTAMP, Types.TIMESTAMP, Types.TIMESTAMP,
                Types.NUMERIC, Types.NVARCHAR, Types.INTEGER, Types.NVARCHAR, Types.INTEGER,
                Types.NUMERIC, Types.NVARCHAR, Types.TIMESTAMP, Types.NVARCHAR,
                Types.TIMESTAMP, Types.NVARCHAR };
        try {
            jdbcTemplate.update(
                    "INSERT INTO MCM.MCM_MA_BRAND_KOSEI (BRANDKOSEI_ID, PLANT_ID, BRAND_ID, BRANDSYOSAI_NK,"
                    + " SYSTEMSEKKEI_KIN, KIHONSEKKEI_KIN, PROGRAMSAKUSEI_KIN,"
                    + " NONYU_DT, TEKKYO_DT, HOSYUSYUSOKU_DT,"
                    + " HYOJIJUN, BIKO, REMOTE_FLG, REMOTERENRAKUSAKI, DREMOS_FLG,"
                    + " DREMOS_NM, NOUNYU_KBN, CREATED_DT, CREATED_BY,"
                    + " LASTUPDATE_DT, LASTUPDATE_BY)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    args, types);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateKey(ex)) {
                log.info("MCM0012U 新規登録で BRANDKOSEI_ID が重複しました BRANDKOSEI_ID={}", e.getBrandkoseiId());
                throw new DuplicateDataException(MSG_DUPLICATE);
            }
            throw ex;
        }
    }

    /** 一意制約違反か（DuplicateKeyException、または SQL Server のエラー番号 2627／2601） */
    private static boolean isDuplicateKey(Throwable ex) {
        if (ex instanceof DuplicateKeyException) return true;
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof SQLException) {
                int code = ((SQLException) t).getErrorCode();
                if (code == 2627 || code == 2601) return true;
            }
            if (t.getCause() == t) break;
        }
        return false;
    }

    private static Timestamp toTimestamp(LocalDateTime v) {
        return v == null ? null : Timestamp.valueOf(v);
    }

    /**
     * 【不具合修正 通番12】データの重複（FWM_0020E）。
     * VB: CPComponentUtility.HandleException で OracleException.Code = 1（一意制約違反）の場合に表示する。
     * CPMessage.xml: caption="入力エラー" icon="64"（情報アイコン）。
     */
    public static class DuplicateDataException extends SpecifiedException {
        private static final long serialVersionUID = 1L;
        public DuplicateDataException(String message) { super(message); }
    }

    // ========================================
    // プラント削除
    // ========================================

    public List<String> checkPlantDeletable(Long plantId) {
        List<String> errors = new ArrayList<>();
        if (plantId == null) {
            errors.add("プラントIDが指定されていません。");
            return errors;
        }

        long tmPlantDataCount = countMitsumoriByPlantId(plantId);
        long tkPlantDataCount = countKikanByPlantId(plantId);
        if (tmPlantDataCount > 0 || tkPlantDataCount > 0) {
            errors.add("見積・契約関連情報のプラントとして使用されているため、削除できません。");
        }
        return errors;
    }

    /**
     * ★修正：プラント削除チェックボックス押下時の確認ダイアログでは判定せず、
     *   登録ボタン押下時（update）に入力エラーとして扱うためのブランド構成存在チェック。
     *
     * ★修正：DBの実登録件数ではなく、フォーム上の有効行数（countAliveBrandRows）で判定する。
     *   「ブランド構成グリッドで行削除→プラント削除チェック→登録」という操作順の場合、
     *   グリッドの行削除はdeleteFlgを立てるだけで、実際のDB削除は登録処理時に行われるため。
     */
    public List<String> checkBrandKoseiExistsForPlantDelete(Mcm0012uForm form) {
        List<String> errors = new ArrayList<>();
        if (countAliveBrandRows(form) > 0) {
            errors.add("ブランド構成情報を削除して下さい。");
        }
        return errors;
    }

    /**
     * プラント削除。
     *
     * 【不具合修正 #296】削除も更新と同じ方式で排他判定する。
     *   元VBの DELETE 文も WHERE 句に Original_* 値を持つ楽観的同時実行制御が有効だった。
     *
     * @param screenLockKey 画面が保持していた排他キー（LASTUPDATE_DT）
     * @throws ExclusiveControlException 排他競合を検知した場合（DBは更新しない）
     */
    @Transactional
    public void deletePlant(Long plantId, String loginUser, String screenLockKey) {
        log.info("プラント削除: plantId={}, loginUser={}", plantId, loginUser);

        PlantEntity plant = plantRepository.findById(longToBd(plantId))
                .orElseThrow(this::exclusiveError);
        if (!ExclusiveLockKey.matches(plant.getLastupdateDt(),
                                      ExclusiveLockKey.parse(screenLockKey))) {
            log.info("プラント削除 排他競合検知（画面保持値とDB現在値の不一致）: plantId={}", plantId);
            throw exclusiveError();
        }

        int deleted = jdbcTemplate.update(
                "DELETE FROM MCM.MCM_MA_PLANT WHERE PLANT_ID = ?"
                + " AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = ?)",
                plantId, plant.getLastupdateDt(), plant.getLastupdateDt());
        if (deleted == 0) {
            log.info("プラント削除 排他競合検知（削除件数0件）: plantId={}", plantId);
            throw exclusiveError();
        }
    }

    // ========================================
    // 【不具合修正 #296】排他制御ヘルパー
    // ========================================

    /** 排他エラー（FWM_0009 相当）を生成する */
    private ExclusiveControlException exclusiveError() {
        return new ExclusiveControlException(
                messageService.getMessage("FWM_0009E")); // 【#296 追加修正】FWMに統一
    }

    /**
     * プラント行の排他チェック。
     *
     * <p>1段目として画面保持値とDB現在値を Java 側で比較し、
     * 2段目として排他条件付き UPDATE（更新日時のみ更新）で更新件数0件を競合と判定する。
     * 2段目の UPDATE は対象行に排他ロックを掛けるため、以降の
     * {@code plantRepository.save()} までの間に他トランザクションが割り込めない。</p>
     *
     * @param plant         DBから読み取った現在のプラント
     * @param screenLockKey 画面が保持していた排他キー
     * @param now           今回の更新日時（後続の save() と同じ値を設定する）
     * @param loginUser     更新者
     */
    private void checkPlantLock(PlantEntity plant, String screenLockKey,
                                LocalDateTime now, String loginUser) {
        LocalDateTime dbValue = plant.getLastupdateDt();
        // 【#296 調査用ログ】排他判定に使った実値を必ず残す。
        log.info("MCM0012U 排他判定[プラント] plantId={} screenLockKey='{}' parsed={} dbValue={}",
                 plant.getPlantId(), screenLockKey, ExclusiveLockKey.parse(screenLockKey), dbValue);
        if (!ExclusiveLockKey.matches(dbValue, ExclusiveLockKey.parse(screenLockKey))) {
            log.info("プラント更新 排他競合検知（画面保持値とDB現在値の不一致）: plantId={}",
                     plant.getPlantId());
            throw exclusiveError();
        }
        // WHERE 句へはDBから読み取った値を渡す（型精度による誤判定を回避する）。
        int updated = jdbcTemplate.update(
                "UPDATE MCM.MCM_MA_PLANT SET LASTUPDATE_DT = ?, LASTUPDATE_BY = ?"
                + " WHERE PLANT_ID = ?"
                + " AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = ?)",
                now, loginUser, plant.getPlantId(), dbValue, dbValue);
        if (updated == 0) {
            log.info("プラント更新 排他競合検知（更新件数0件）: plantId={}", plant.getPlantId());
            throw exclusiveError();
        }
    }

    /**
     * ブランド構成行の排他チェック。プラント行と同一方式。
     *
     * @param entity        DBから読み取った現在のブランド構成
     * @param screenLockKey 画面が保持していた行ごとの排他キー
     */
    private void checkBrandKoseiLock(BrandKoseiEntity entity, String screenLockKey,
                                     LocalDateTime now, String loginUser) {
        LocalDateTime dbValue = entity.getLastupdateDt();
        now = ExclusiveLockKey.nextVersion(dbValue);
        // 【#296 調査用ログ】判定に使った実値を残す（checkPlantLock と同じ意図）
        log.info("MCM0012U 排他判定[ブランド構成] brandkoseiId={} screenLockKey='{}' parsed={} dbValue={}",
                 entity.getBrandkoseiId(), screenLockKey,
                 ExclusiveLockKey.parse(screenLockKey), dbValue);
        if (!ExclusiveLockKey.matches(dbValue, ExclusiveLockKey.parse(screenLockKey))) {
            log.info("ブランド構成更新 排他競合検知（画面保持値とDB現在値の不一致）: brandkoseiId={}",
                     entity.getBrandkoseiId());
            throw exclusiveError();
        }
        int updated = jdbcTemplate.update(
                "UPDATE MCM.MCM_MA_BRAND_KOSEI SET LASTUPDATE_DT = ?, LASTUPDATE_BY = ?"
                + " WHERE BRANDKOSEI_ID = ?"
                + " AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = ?)",
                now, loginUser, entity.getBrandkoseiId(), dbValue, dbValue);
        if (updated == 0) {
            log.info("ブランド構成更新 排他競合検知（更新件数0件）: brandkoseiId={}",
                     entity.getBrandkoseiId());
            throw exclusiveError();
        }
        // JDBCで確保した新しい排他キーをJPAの保存で旧値に戻さない。
        entity.setLastupdateDt(now);
        entity.setLastupdateBy(loginUser);
    }

    /**
     * 所属プラント一致と排他条件を検証してブランド構成行を削除する。
     *
     * @param screenLockKey   画面が保持していた行ごとの排他キー
     * @param expectedPlantId 操作対象のプラントID（null または不一致の場合は拒否）
     */
    private void deleteBrandKoseiWithLock(Long brandkoseiId, String screenLockKey, Long expectedPlantId) {
        if (expectedPlantId == null) {
            log.warn("MCM0012U プラントID未指定のブランド構成削除を拒否: brandkoseiId={}", brandkoseiId);
            throw exclusiveError();
        }
        BrandKoseiEntity entity = brandKoseiRepository.findById(brandkoseiId).orElse(null);
        if (entity == null) {
            // 他ユーザーが既に削除済み。画面が古い情報を前提にしているため「やり直し」を促す。
            throw exclusiveError();
        }
        if (entity.getPlantId() == null || !expectedPlantId.equals(entity.getPlantId())) {
            log.warn("MCM0012U 他プラントのブランド構成削除を拒否: expectedPlantId={}, entityPlantId={}, brandkoseiId={}",
                    expectedPlantId, entity.getPlantId(), brandkoseiId);
            throw exclusiveError();
        }
        if (!ExclusiveLockKey.matches(entity.getLastupdateDt(),
                                      ExclusiveLockKey.parse(screenLockKey))) {
            log.info("ブランド構成削除 排他競合検知（画面保持値とDB現在値の不一致）: brandkoseiId={}",
                     brandkoseiId);
            throw exclusiveError();
        }
        int deleted = jdbcTemplate.update(
                "DELETE FROM MCM.MCM_MA_BRAND_KOSEI WHERE BRANDKOSEI_ID = ? AND PLANT_ID = ?"
                + " AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = ?)",
                brandkoseiId, expectedPlantId, entity.getLastupdateDt(), entity.getLastupdateDt());
        if (deleted == 0) {
            log.info("ブランド構成削除 排他競合検知（削除件数0件）: brandkoseiId={}", brandkoseiId);
            throw exclusiveError();
        }
    }

    /**
     * ★追加：プラント削除時、フォーム上で削除マーク（deleteFlg=true）された
     *   既存ブランド構成行を実際にDBから削除する（FK制約対策も兼ねる）。
     *
     * 【不具合修正 #296】ここでの削除も排他判定の対象とする。
     */
    @Transactional
    public void deleteMarkedBrandKoseiRows(Mcm0012uForm form, String loginUser) {
        if (form == null || form.getBrandKoseiRows() == null) {
            return;
        }
        Long expectedPlantId = isUpdateTarget(form) ? form.getPlantId() : null;
        for (BrandKoseiRow row : form.getBrandKoseiRows()) {
            if (row != null && row.isDeleteFlg() && row.getBrandkoseiId() != null) {
                deleteBrandKoseiWithLock(row.getBrandkoseiId(), row.getLockLastupdateDt(), expectedPlantId);
            }
        }
    }

    /**
     * 【#296 追加修正】プラント削除（削除マーク済みブランド構成の削除を含む）を1トランザクションで実行する。
     * （同一クラス内の呼び出しのため、内側の @Transactional は本メソッドのトランザクションに合流する）
     */
    @Transactional
    public void deletePlantWithBrandRows(Mcm0012uForm form, String loginUser) {
        deleteMarkedBrandKoseiRows(form, loginUser);
        deletePlant(form.getPlantId(), loginUser, form.getLockLastupdateDt());
    }

    // ========================================
    // ブランド構成行 削除
    // ========================================

    public List<String> checkBrandKoseiDeletable(Long brandkoseiId) {
        return checkBrandKoseiDeletable(brandkoseiId, null);
    }

    /**
     * 所属プラント一致（指定時）と機器個体管理での参照有無を検証する。
     */
    public List<String> checkBrandKoseiDeletable(Long brandkoseiId, Long expectedPlantId) {
        List<String> errors = new ArrayList<>();
        if (brandkoseiId == null) {
            errors.add("ブランド構成IDが指定されていません。");
            return errors;
        }
        if (expectedPlantId != null) {
            BrandKoseiEntity entity = brandKoseiRepository.findById(brandkoseiId).orElse(null);
            if (entity == null) {
                errors.add(messageService.getMessage("FWM_0009E"));
                return errors;
            }
            if (entity.getPlantId() == null || !expectedPlantId.equals(entity.getPlantId())) {
                log.warn("MCM0012U 他プラントのブランド構成行削除チェックを拒否: expectedPlantId={}, entityPlantId={}, brandkoseiId={}",
                        expectedPlantId, entity.getPlantId(), brandkoseiId);
                errors.add("指定されたブランド構成行はこのプラントに属していません。");
                return errors;
            }
        }

        long count = countKikiKotaikanriByBrandkoseiId(brandkoseiId);
        if (count > 0) {
            errors.add(MSG_KOTAI_USED);
        }
        return errors;
    }

    /**
     * ブランド構成行の単体削除（POST /mcm0012u/deleteRow）。
     *
     * 【VB準拠】削除件数0件のとき DBConcurrencyException → FWM_0009 となっていたため、
     *   登録処理（saveAll）と同じ deleteBrandKoseiWithLock() で所属プラント・排他判定してから削除する。
     *
     * @param screenLockKey   画面が保持していた行ごとの排他キー（LASTUPDATE_DT）
     * @param expectedPlantId 操作対象のプラントID
     * @throws ExclusiveControlException 排他競合・プラント不一致を検知した場合（DBは更新しない）
     */
    @Transactional
    public void deleteBrandKosei(Long brandkoseiId, String loginUser, String screenLockKey, Long expectedPlantId) {
        log.info("ブランド構成行削除: brandkoseiId={}, expectedPlantId={}, loginUser={}",
                brandkoseiId, expectedPlantId, loginUser);
        deleteBrandKoseiWithLock(brandkoseiId, screenLockKey, expectedPlantId);
    }

    // ===================== VB版と同じ入力値の判定 =====================

    /** .NET Framework 2.0 の String.Trim が取り除く空白文字 */
    private static boolean isDotNetTrimChar(char c) {
        // ※Java はユニコードエスケープ（バックスラッシュ＋u＋16進4桁）をコンパイル前に文字へ置き換える。
        //   改行（U+000A・U+000D）をその形で書くとコンパイルエラーになるため、制御文字は '\t'～'\r' で書く。
        return (c >= '\t' && c <= '\r') || c == ' ' || c == '\u0085' || c == '\u00A0'
                || c == '\u1680' || (c >= '\u2000' && c <= '\u200B') || c == '\u2028' || c == '\u2029'
                || c == '\u3000' || c == '\uFEFF';
    }

    /** VB: CPCommonUtility.IsNull 相当（null・空・.NET の Trim で空になる値） */
    static boolean isVbNull(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            if (!isDotNetTrimChar(s.charAt(i))) return false;
        }
        return true;
    }

    /** VB: CPCommonUtility.IsCheckMaxByte 相当（Shift_JIS のバイト数） */
    static int sjisByteLength(String s) {
        if (s == null) return 0;
        return s.getBytes(Charset.forName("Windows-31J")).length;
    }

    /** VB: CPCommonUtility.IsCheckHankaku 相当（空白だけは true。1文字ずつ [!-~｡-ﾟ ] に合うか） */
    static boolean isVbHankaku(String s) {
        if (isVbNull(s)) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '!' && c <= '~') || (c >= '\uFF61' && c <= '\uFF9F') || c == ' ')) return false;
        }
        return true;
    }

    /** .NET の Decimal.Parse の結果（plain：Decimal.ToString と同じ表記、overflow：Decimal の範囲外） */
    static final class VbDecimal {
        final String plain;
        final boolean overflow;
        VbDecimal(String plain, boolean overflow) { this.plain = plain; this.overflow = overflow; }
        BigDecimal value() { return overflow ? null : new BigDecimal(plain); }
    }

    private static final String DECIMAL_MAX = "79228162514264337593543950335";

    private static boolean isNetWhite(char c) { return c == ' ' || (c >= '\t' && c <= '\r'); }
    private static boolean isYen(char c) { return c == '\u00A5' || c == '\\'; }

    /**
     * 【不具合修正 通番694・697】.NET の Decimal.Parse(s, NumberStyles.Any, ja-JP) が受け付ける形を判定する
     * （MCM0015U の Mcm0015uService.parseVbDecimal と同じ判定。参考元は変えずに同じ処理を持つ）。
     *   前後の空白（U+0009～U+000D・U+0020）、先頭または末尾の +／-、かっこの負数、
     *   桁区切り「,」（数字の後のみ）、小数点「.」、指数 E／e、通貨記号「¥」（U+00A5）と「\」（U+005C）。
     *   全角数字・全角の「￥」は受け付けない。読めない場合は null を返す。
     */
    static VbDecimal parseVbDecimal(String v) {
        if (v == null) return null;
        String s = v;
        int i = 0, n = s.length();
        boolean neg = false, signSeen = false, parens = false, cur = false;
        // 先頭部（空白・符号・かっこ・通貨記号）
        while (i < n) {
            char c = s.charAt(i);
            if (isNetWhite(c) && !(signSeen && !cur)) { i++; continue; }
            if (!signSeen && (c == '+' || c == '-')) { signSeen = true; neg = (c == '-'); i++; continue; }
            if (!signSeen && c == '(') { signSeen = true; parens = true; neg = true; i++; continue; }
            if (!cur && isYen(c)) { cur = true; i++; continue; }
            break;
        }
        // 数字部
        StringBuilder intDigits = new StringBuilder(), fracDigits = new StringBuilder();
        boolean digits = false, dec = false;
        while (i < n) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') { digits = true; (dec ? fracDigits : intDigits).append(c); i++; continue; }
            if (c == '.' && !dec) { dec = true; i++; continue; }
            if (c == ',' && digits && !dec) { i++; continue; }
            break;
        }
        if (!digits) return null;
        // 指数部（E の後に数字が無ければ E は読まない）
        long exp = 0;
        if (i < n && (s.charAt(i) == 'E' || s.charAt(i) == 'e')) {
            int j = i + 1;
            int esign = 1;
            if (j < n && (s.charAt(j) == '+' || s.charAt(j) == '-')) { if (s.charAt(j) == '-') esign = -1; j++; }
            if (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') {
                long e = 0;
                while (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') {
                    if (e < 100000) e = e * 10 + (s.charAt(j) - '0');
                    j++;
                }
                exp = esign * e;
                i = j;
            }
        }
        // 末尾部（空白・符号・閉じかっこ・通貨記号）
        while (i < n) {
            char c = s.charAt(i);
            if (isNetWhite(c)) { i++; continue; }
            if (!signSeen && (c == '+' || c == '-')) { signSeen = true; neg = (c == '-'); i++; continue; }
            if (parens && c == ')') { parens = false; i++; continue; }
            if (!cur && isYen(c)) { cur = true; i++; continue; }
            break;
        }
        if (i < n || parens) return null;
        return buildVbDecimal(neg, intDigits.toString(), fracDigits.toString(), exp);
    }

    /** 数字列・小数部・指数から Decimal.ToString と同じ表記を作る（小数部の桁数は .NET と同じく保持し、上限28桁） */
    private static VbDecimal buildVbDecimal(boolean neg, String intDigits, String fracDigits, long exp) {
        String all = intDigits + fracDigits;
        long scale = fracDigits.length() - exp;
        if (scale < 0) {
            if (-scale > 100) {
                // 桁が大きすぎる指数：0 以外は Decimal の範囲外
                return all.replace("0", "").isEmpty() ? new VbDecimal("0", false) : new VbDecimal(null, true);
            }
            StringBuilder sb = new StringBuilder(all);
            for (long k = 0; k < -scale; k++) sb.append('0');
            all = sb.toString();
            scale = 0;
        }
        if (scale > all.length()) {
            StringBuilder sb = new StringBuilder();
            for (long k = all.length(); k < scale; k++) sb.append('0');
            all = sb.append(all).toString();
        }
        String ip = all.substring(0, (int) (all.length() - scale)).replaceFirst("^0+", "");
        String fp = all.substring((int) (all.length() - scale));
        if (fp.length() > 28) {
            // Decimal の小数部は28桁まで（それを超える分は四捨五入）
            BigDecimal r = new BigDecimal((ip.isEmpty() ? "0" : ip) + "." + fp).setScale(28, RoundingMode.HALF_UP);
            String p = r.toPlainString();
            int dot = p.indexOf('.');
            ip = p.substring(0, dot).replaceFirst("^0+", "");
            fp = p.substring(dot + 1);
        }
        if (ip.length() > DECIMAL_MAX.length()
                || (ip.length() == DECIMAL_MAX.length() && ip.compareTo(DECIMAL_MAX) > 0)) {
            return new VbDecimal(null, true);
        }
        String body = (ip.isEmpty() ? "0" : ip) + (fp.isEmpty() ? "" : "." + fp);
        boolean zero = (ip + fp).replace("0", "").isEmpty();
        return new VbDecimal((neg && !zero ? "-" : "") + body, false);
    }
}
