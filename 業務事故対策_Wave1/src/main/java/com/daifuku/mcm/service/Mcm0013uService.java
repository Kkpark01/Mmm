/**
 * 【変換元】Mcm0013uScreen.vb — Search() / InsertButton_Click() /
 *           RowDeleteButton1_Click() / RowDeleteButton2_Click() /
 *           MCMMAKOSEIROWINSERTBUTTON_Click() / RowAddSetNum()
 *
 * MCM0013U — 機器構成マスタ登録 サービス
 *
 * 3テーブル（KIKIKOSEI / KIKIMEISAI / KIKIKOTAIKANRI）の一括更新を
 * @Transactional で管理する。
 *
 * JOINが必要な検索は JdbcTemplate、単純CRUDは JPA Repository を使用。
 *
 * ★ セッション管理方式（方針A）対応:
 *   - 仮ID（負数）の構成行をDB永続化時に正式ID採番
 *   - pendingDeliveryのkikikoseiIdを正式IDに自動差替え
 *
 * @since 2026-06-08
 * @modified 2026-06-16 セッション管理方式対応
 */
package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.Mcm0013uConstants;
import com.daifuku.mcm.dto.Mcm0014uDeliveryDto;
import com.daifuku.mcm.entity.KikikoseiEntity;
import com.daifuku.mcm.entity.KikikotaikanriEntity;
import com.daifuku.mcm.entity.KikimeisaiEntity;
import com.daifuku.mcm.form.Mcm0013uForm;
import com.daifuku.mcm.form.Mcm0013uForm.KoseiRowForm;
import com.daifuku.mcm.form.Mcm0013uForm.KotaikanriRowForm;
import com.daifuku.mcm.repository.KikikoseiRepository;
import com.daifuku.mcm.repository.KikikotaikanriRepository;
import com.daifuku.mcm.repository.KikimeisaiRepository;

@Service
public class Mcm0013uService {

    private static final Logger log = LoggerFactory.getLogger(Mcm0013uService.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("uuuu/MM/dd").withResolverStyle(java.time.format.ResolverStyle.STRICT);
    // #296: 排他制御時の共通メッセージ（既存の複数箇所で使用していた文言を集約）
    private static final String MSG_EXCLUSIVE_CONTROL =
        "他のユーザがデータを変更した可能性があります。処理をやり直してください。";

    // #296: 更新日時が一致するか判定する共通ヘルパー
    //
    // 【#296 調査用ログ追加】「排他エラーにならない」事象の切り分け用に、
    //   判定に使った実値を必ず残す。読み方は次のとおり。
    //     current(dbValue)     : DBから読み直した現在値
    //     base(screenValue)    : 画面／セッションが保持していた表示時点の値
    //     same=true かつ両者が同値 → 競合なしと判定される（＝画面保持値が既に最新）
    //     same=true かつ両方 null → LASTUPDATE_DT が未設定で判定が効いていない
    //     base=null のみ         → 画面・DTO往復のどこかで排他キーが欠落している
    private static boolean isSameLastupdateDt(LocalDateTime current, LocalDateTime base) {
        boolean same;
        if (current == null && base == null) same = true;
        else if (current == null || base == null) same = false;
        else same = current.equals(base);
        log.info("MCM0013U 排他判定 dbValue={} screenValue={} same={}", current, base, same);
        return same;
    }

    private final JdbcTemplate jdbc;
    private final KikikoseiRepository koseiRepo;
    private final KikimeisaiRepository meisaiRepo;
    private final KikikotaikanriRepository kotaiRepo;

    public Mcm0013uService(JdbcTemplate jdbc,
    					   KikikoseiRepository koseiRepo,
                           KikimeisaiRepository meisaiRepo,
                           KikikotaikanriRepository kotaiRepo) {
        this.jdbc = jdbc;
        this.koseiRepo = koseiRepo;
        this.meisaiRepo = meisaiRepo;
        this.kotaiRepo = kotaiRepo;
    }

    // ========================================================================
    // ヘッダ情報取得
    // 【変換元】Mcm0013uScreen.vb — Search()
    //   元コード: NonyusakiCdLabel.Text = plant.NonyusakiCd
    //             NonyusakiNkLabel.Text = nonyusaki.NonyusakiNk
    //             SupportIdLabel.Text   = plant.SupportId
    //             PlantNkLabel.Text     = plant.PlantNk
    // ========================================================================
    public Map<String, String> getHeaderInfo(Long plantId) {
        String sql =
            "SELECT p.SUPPORT_ID, p.PLANT_NK, n.NONYUSAKI_CD, n.NONYUSAKI_NK " +
            "FROM MCM.MCM_MA_PLANT p " +
            "INNER JOIN MCM.MCM_MA_NONYUSAKI n ON p.NONYUSAKI_ID = n.NONYUSAKI_ID " +
            "WHERE p.PLANT_ID = ?";
        try {
            return jdbc.queryForObject(sql, new Object[]{plantId}, (rs, i) -> {
                Map<String, String> m = new HashMap<>();
                m.put("supportId",   rs.getString("SUPPORT_ID"));
                m.put("plantNk",     rs.getString("PLANT_NK"));
                m.put("nonyusakiCd", rs.getString("NONYUSAKI_CD"));
                m.put("nonyusakiNk", rs.getString("NONYUSAKI_NK"));
                return m;
            });
        } catch (Exception e) {
            log.warn("ヘッダ情報取得失敗: plantId={}", plantId, e);
            return Map.of();
        }
    }

    // ========================================================================
    // DataGridView1: 機器構成パターン検索
    // 【変換元】Mcm0013uScreen.vb — Search() → Fill MCM_MA_KIKIKOSEI
    //   元SQL(DataSet): SELECT * FROM MCM_MA_KIKIKOSEI WHERE PLANT_ID = :plantId
    //                   ORDER BY HYOJIJUN
    // ========================================================================
    public List<Map<String, Object>> findKoseiByPlantId(BigDecimal plantId) {
        String sql =
            "SELECT KIKIKOSEI_ID, PLANT_ID, KIKIKOSEI_NK, SET_NM, TANI, " +
            "       TEHAISEIBAN, HYOJIJUN, BIKO, CONTROLLER_FLG, " +
            "       CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY " +
            "FROM MCM.MCM_MA_KIKIKOSEI " +
            "WHERE PLANT_ID = ? " +
            "ORDER BY HYOJIJUN ASC";
        return jdbc.queryForList(sql, plantId);
    }

    // ========================================================================
    // DataGridView2: 構成明細検索（ReadOnly表示 + JOIN）
    // 【変換元】Mcm0013uScreen.vb — Search() → Fill MCM_MA_KIKIMEISAI
    //   元SQL(DataSet): SELECT m.*, mk.SEIZOMAKER_NK, kb.KIKIBUNRUI_NK
    //                   FROM MCM_MA_KIKIMEISAI m
    //                   LEFT JOIN MCM_MA_SEIZOMAKER mk ON ...
    //                   LEFT JOIN MCM_MA_KIKIBUNRUI kb ON ...
    //                   WHERE m.KIKIKOSEI_ID = :kikikoseiId
    //                   ORDER BY m.HYOJIJUN
    // ========================================================================
    public List<Map<String, Object>> findMeisaiByKikikoseiId(BigDecimal kikikoseiId) {
        String sql =
        		"SELECT " +
				"    m.KIKIMEISAI_ID, " +
				"    m.KIKIKOSEI_ID, " +
				"    m.KIKIHINMEI_NK, " +
				"    m.KIKIKATASHIKI, " +
				"    m.SURYO_NM, " +
				"    m.ATSUKAIKIKI_ID, " +
				"    m.HYOJIJUN, " +
				"    m.BIKO, " +
				"    m.CREATED_DT, " +
				"    m.CREATED_BY, " +
				"    m.LASTUPDATE_DT, " +
				"    m.LASTUPDATE_BY, " +
				"    m.NOUNYU_KBN, " +
				"    a.CONTROLLER_FLG, " +
				"    kb.KOTAIKANRI_FLG, " +
				// 【不具合修正】【VB版準拠】製造メーカー名はそのまま（Mcm0013u_MCM_MA_KIKIMEISAITableAdapter.xml の MAJ.SEIZOMAKER_NK）。
				//   従来は無効のメーカーの先頭に「× 」を付けていた
				"    mk.SEIZOMAKER_NK, " +
				"    mk.SEIZOMAKER_ID, " +
				"    kb.KIKIBUNRUI_CD, " +
				"    kb.OYAKIKIBUNRUI_CD, " +
				"    CASE kb.KOTAIKANRI_FLG " +
				"        WHEN 1 THEN N'○ ' + kb.KIKIBUNRUI_NK " +
				"        ELSE N'　　' + kb.KIKIBUNRUI_NK " +
				"    END AS KIKIBUNRUI_NK " +
				"FROM MCM.MCM_MA_KIKIMEISAI m " +
				"INNER JOIN MCM.MCM_MA_ATSUKAIKIKI a ON m.ATSUKAIKIKI_ID = a.ATSUKAIKIKI_ID " +
				"INNER JOIN MCM.MCM_MA_KIKIBUNRUI kb ON a.KIKIBUNRUI_ID = kb.KIKIBUNRUI_ID " +
				"INNER JOIN MCM.MCM_MA_SEIZOMAKER mk ON a.SEIZOMAKER_ID = mk.SEIZOMAKER_ID " +
				"WHERE m.KIKIKOSEI_ID = ? " +
				"ORDER BY m.HYOJIJUN ASC";
        return jdbc.queryForList(sql, kikikoseiId);
    }

    // ========================================================================
    // DataGridView3: 個体管理検索（JOIN）
    // 【変換元】Mcm0013uScreen.vb — Search() → Fill MCM_MA_KIKIKOTAIKANRI
    //   元SQL(DataSet): SELECT k.*, ak.ATSUKAIKIKI_NK, ak.KATASHIKI,
    //                          t.TORIHIKISAKI_NK
    //                   FROM MCM_MA_KIKIKOTAIKANRI k
    //                   LEFT JOIN MCM_MA_ATSUKAIKIKI_KOSEI ak ON ...
    //                   LEFT JOIN MCM_MA_BRAND_KOSEI bk ON ...
    //                   LEFT JOIN MCM_MA_BRAND b ON ...
    //                   LEFT JOIN MCM_MA_TORIHIKISAKI t ON ...
    //                   WHERE k.KIKIKOSEI_ID = :kikikoseiId
    //                   ORDER BY k.HYOJIJUN
    // ========================================================================
    public List<Map<String, Object>> findKotaikanriByKikikoseiId(BigDecimal kikikoseiId) {
        String sql =
        		"SELECT k.KOTAIKANRI_ID, k.KIKIKOSEI_ID, k.BRANDKOSEI_ID, k.CREATED_DT, k.CREATED_BY, k.LASTUPDATE_DT, k.LASTUPDATE_BY, " +
				"       k.KOTAI_NK, k.SERIAL_NO, " +
				// 【通番225】FORMAT(日付, 'yyyy/MM/dd') は接続の言語（文化）で区切り文字が変わる恐れがあるため、
				//   言語に依存しない CONVERT のスタイル 111（yyyy/mm/dd）で文字にする（登録時の parseDate と同じ書式）
				"       CONVERT(varchar(10), k.ITIJINONYU_DT, 111) AS ITIJINONYU_DT, " +
				"       k.SETCHIBASYO, " +
				"       CONVERT(varchar(10), k.TEKKYO_DT, 111) AS TEKKYO_DT, " +
				"       CONVERT(varchar(10), k.KEIYAKUKIGEN_DT, 111) AS KEIYAKUKIGEN_DT, " +
				"       CONVERT(varchar(10), k.ENCHOKEIYAKUKIGEN_DT, 111) AS ENCHOKEIYAKUKIGEN_DT, " +
				"       CONVERT(varchar(10), k.KEIYAKUMANRYOYOTEI_DT, 111) AS KEIYAKUMANRYOYOTEI_DT, " +
				"       CONVERT(varchar(10), k.UPSKOKAN_DT, 111) AS UPSKOKAN_DT, " +
				"       k.HYOJIJUN, k.BIKO, " +
				"       k.ATSUKAIKIKIKOSEI_ID, " +
				"       akk.ATSUKAIKIKI_ID, " +
				"       ak.ATSUKAIKIKI_NK, ak.KATASHIKI, " +
				"       (SELECT MIN(mf.KIKIMEISAI_ID) " +
				"        FROM MCM.MCM_MA_KIKIMEISAI mf " +
				"        WHERE mf.KIKIKOSEI_ID = k.KIKIKOSEI_ID " +
				"          AND mf.ATSUKAIKIKI_ID = ak.ATSUKAIKIKI_ID " +
				"       ) AS KIKIMEISAI_ID, " +
				"       t.TORIHIKISAKI_NK " +
				// 【通番87・VB版準拠】VB版（Mcm0013uDataSet.xsd の MCM_MA_KIKIKOTAIKANRI の Fill）は取扱機器構成・取扱機器・取引先と
				//   内部結合で読むため、取扱機器構成が無い個体の行は画面に出ない（DataSet に無いため登録でも触らない）。
				//   従来は LEFT JOIN で出していたため、その行を消さないと登録できなかった。DB の行は消さない。
				"FROM MCM.MCM_MA_KIKIKOTAIKANRI k " +
				"INNER JOIN MCM.MCM_MA_ATSUKAIKIKI_KOSEI akk " +
				"    ON k.ATSUKAIKIKIKOSEI_ID = akk.ATSUKAIKIKIKOSEI_ID " +
				"INNER JOIN MCM.MCM_MA_ATSUKAIKIKI ak " +
				"    ON akk.ATSUKAIKIKI_ID = ak.ATSUKAIKIKI_ID " +
				"INNER JOIN MCM.MCM_MA_TORIHIKISAKI t " +
				"    ON akk.TORIHIKISAKI_ID = t.TORIHIKISAKI_ID " +
				"WHERE k.KIKIKOSEI_ID = ? " +
				"ORDER BY k.HYOJIJUN ASC";
        return jdbc.queryForList(sql, kikikoseiId);
    }

    // ========================================================================
    // コンボボックスデータ
    // 【変換元】Mcm0013uScreen.vb — Search() → ComboBox設定
    // ========================================================================
    public List<Map<String, Object>> getBrandKoseiCombo() {
        // TODO: 実際のブランド構成コンボデータ取得
        //       SELECT BRANDKOSEI_ID, BRANDKOSEI_NK FROM MCM_MA_BRAND_KOSEI ORDER BY HYOJIJUN
        try {
            return jdbc.queryForList(
                "SELECT BRANDKOSEI_ID, BRANDSYOSAI_NK FROM MCM.MCM_MA_BRAND_KOSEI ORDER BY HYOJIJUN");
        } catch (Exception e) {
            log.warn("ブランド構成コンボ取得失敗", e);
            return List.of();
        }
    }
    
    /**
     * ★ 取扱機器構成コンボデータ取得
     * 機器個体の取引先選択用。取引先名 + 取扱機器名 を選択肢として表示。
     */
    public List<Map<String, Object>> getAtsukaikikiKoseiCombo() {
        String sql =
            "SELECT akk.ATSUKAIKIKIKOSEI_ID, akk.ATSUKAIKIKI_ID, " +
            "       a.ATSUKAIKIKI_NK, t.TORIHIKISAKI_NK " +
            "FROM MCM.MCM_MA_ATSUKAIKIKI_KOSEI akk " +
            "INNER JOIN MCM.MCM_MA_ATSUKAIKIKI a ON akk.ATSUKAIKIKI_ID = a.ATSUKAIKIKI_ID " +
            "INNER JOIN MCM.MCM_MA_TORIHIKISAKI t ON akk.TORIHIKISAKI_ID = t.TORIHIKISAKI_ID " +
            "ORDER BY t.TORIHIKISAKI_NK, a.ATSUKAIKIKI_NK";
        try {
            return jdbc.queryForList(sql);
        } catch (Exception e) {
            log.warn("取扱機器構成コンボ取得失敗", e);
            return List.of();
        }
    }

    public List<Map<String, Object>> getTaniCombo() {
        // VB McmTaniDataTable: 登録済み単位を使用件数降順・名称昇順で表示。
        return jdbc.queryForList("SELECT TANI AS value, TANI AS label FROM MCM.MCM_MA_KIKIKOSEI WHERE TANI IS NOT NULL GROUP BY TANI ORDER BY COUNT(TANI) DESC, TANI ASC");
    }
    // 画面の全構成・全個体を一度読み、以降の操作はこの作業データを編集する。
    public Mcm0013uForm loadForm(Long plantId) {
        Mcm0013uForm f = new Mcm0013uForm(); f.setPlantId(plantId);
        var h=getHeaderInfo(plantId);
        f.setNonyusakiCd(h.get("nonyusakiCd")); f.setNonyusakiNk(h.get("nonyusakiNk"));
        f.setSupportId(h.get("supportId")); f.setPlantNk(h.get("plantNk"));
        for (var m:findKoseiByPlantId(longToBd(plantId))) {
            KoseiRowForm r=mapBean(m,new KoseiRowForm()); r.setRowStatus("unchanged");
            // 【通番17・750】画面の No・セット数は文字で持つ（DB の値を Decimal.ToString と同じ表記にする）
            r.setHyojijunText(plainText(m.get("HYOJIJUN"))); r.setSetNmText(plainText(m.get("SET_NM")));
            f.getKoseiRows().add(r); f.getKoseiDisplay().put(r.getKikikoseiId(),new HashMap<>(m));
            List<Mcm0014uDeliveryDto.MeisaiRow> details=new ArrayList<>();
            for(var d:findMeisaiByKikikoseiId(longToBd(r.getKikikoseiId()))) {
                var detail=mapBean(d,new Mcm0014uDeliveryDto.MeisaiRow());
                detail.setKotaikanriFlg(bd(d.get("KOTAIKANRI_FLG"))); detail.setRowStatus("unchanged");
                details.add(detail);
            }
            f.getDetails().put(r.getKikikoseiId(),details);
            for(var k:findKotaikanriByKikikoseiId(longToBd(r.getKikikoseiId()))) {
                var individual=mapBean(k,new KotaikanriRowForm()); individual.setRowStatus("unchanged");
                individual.setHyojijunText(plainText(k.get("HYOJIJUN")));
                f.getKotaikanriRows().add(individual); f.getKotaiDisplay().put(individual.getKotaikanriId(),new HashMap<>(k));
            }
        }
        if(!f.getKoseiRows().isEmpty()) f.setSelectedKikikoseiId(f.getKoseiRows().get(0).getKikikoseiId());
        return f;
    }

    private static <T> T mapBean(Map<String,Object> data,T bean) {
        var w=new org.springframework.beans.BeanWrapperImpl(bean);
        for(var p:w.getPropertyDescriptors()) {
            String key=p.getName().replaceAll("([a-z0-9])([A-Z])","$1_$2").toUpperCase(java.util.Locale.ROOT);
            if(w.isWritableProperty(p.getName()) && data.containsKey(key)) {
                Object v=data.get(key);
                if(v!=null&&p.getPropertyType()==String.class) v=v instanceof BigDecimal n?n.stripTrailingZeros().toPlainString():v.toString();
                if(v instanceof java.sql.Timestamp && p.getPropertyType()==LocalDateTime.class) v=((java.sql.Timestamp)v).toLocalDateTime();
                w.setPropertyValue(p.getName(),v);
            }
        }
        return bean;
    }

    public List<Map<String,Object>> getBrandKoseiCombo(Long plantId) {
        return jdbc.queryForList("SELECT BRANDKOSEI_ID, BRANDSYOSAI_NK FROM MCM.MCM_MA_BRAND_KOSEI WHERE PLANT_ID = ? ORDER BY HYOJIJUN",plantId);
    }
    public static boolean active(String status) { return !"deleted".equals(status); }
    private static boolean changed(String status) { return "new".equals(status)||"modified".equals(status)||"deleted".equals(status); }
    public boolean hasChanges(Mcm0013uForm f) {
        return f.getKoseiRows().stream().anyMatch(r->changed(r.getRowStatus()))
            || f.getKotaikanriRows().stream().anyMatch(r->changed(r.getRowStatus()))
            || f.getDetails().values().stream().flatMap(List::stream).anyMatch(r->changed(r.getRowStatus()));
    }
    public List<Mcm0014uDeliveryDto.MeisaiRow> activeDetails(Mcm0013uForm f,Long id) {
        return f.getDetails().getOrDefault(id,List.of()).stream().filter(r->active(r.getRowStatus())).toList();
    }
    public List<KotaikanriRowForm> activeIndividuals(Mcm0013uForm f,Long id) {
        return f.getKotaikanriRows().stream().filter(r->active(r.getRowStatus())&&java.util.Objects.equals(id,r.getKikikoseiId())).toList();
    }
    /**
     * 【通番17・746・750・VB版準拠】機器構成パターンの1行の入力チェック（VB版 CPDataGridView.Validate(行) と同じく列の順に調べる）。
     *   No（HYOJIJUN Decimal length=6）→ 機器構成名（必須・100バイト）→ セット数（SET_NM Decimal length=4 min=1 max=9999）
     *   → 単位（必須・10バイト）→ 手配製番（50バイト）→ 備考（4000バイト）。
     *   空白だけ（.NET の Trim で空になる値。全角空白を含む）は未入力（CPCommonUtility.IsNull）。
     */
    public List<String> checkRequired(KoseiRowForm r) {
        if(r==null) return List.of(Mcm0013uConstants.MSG_NO_SELECTION);
        return first(noError(r.getHyojijunText()),
            isVbNull(r.getKikikoseiNk())?"機器構成名は必ず入力してください。":lengthError("機器構成名",r.getKikikoseiNk(),100),
            setNmError(r.getSetNmText()),
            isVbNull(r.getTani())?"単位は必ず入力してください。":lengthError("単位",r.getTani(),10),
            isVbNull(r.getTehaiseiban())?null:lengthError("手配製番",r.getTehaiseiban(),50),
            isVbNull(r.getBiko())?null:lengthError("備考",r.getBiko(),4000));
    }

    // ===================== VB版と同じ入力値の判定 =====================
    // 【通番746・750】MCM0012U（Mcm0012uService）と同じ判定。参考元は変えずに同じ処理を持つ。

    /** .NET Framework 2.0 の String.Trim が取り除く空白文字 */
    private static boolean isDotNetTrimChar(char c) {
        // ※Java はユニコードエスケープ（バックスラッシュ＋u＋16進4桁）をコンパイル前に文字へ置き換える。
        //   改行の文字をその形で書くとコンパイルエラーになるため、制御文字は '\t'～'\r' で書く。
        return (c >= '\t' && c <= '\r') || c == ' ' || c == '\u0085' || c == '\u00A0'
                || c == '\u1680' || (c >= '\u2000' && c <= '\u200B') || c == '\u2028' || c == '\u2029'
                || c == '\u3000' || c == '\uFEFF';
    }

    /** VB: CPCommonUtility.IsNull 相当（null・空・.NET の Trim で空になる値） */
    /** isVbNull をコントローラから使うための入口 */
    public static boolean isVbNullPublic(String s) { return isVbNull(s); }
    /**
     * 【通番770・VB版準拠】セット数の文字の Decimal の値（VB: ToZeroFromNull(kikikoseiRow.SET_NM)。空・読めない値は 0）。
     *   MCM0014U との受け渡し（Mcm0013uDelivery.SetNum は Decimal）に使う
     */
    public static BigDecimal setNmDecimal(String text) {
        if (isVbNull(text)) return BigDecimal.ZERO;
        VbDecimal d = parseVbDecimal(text);
        return d == null || d.overflow ? BigDecimal.ZERO : d.value();
    }
    static boolean isVbNull(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            if (!isDotNetTrimChar(s.charAt(i))) return false;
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
     * .NET の Decimal.Parse(s, NumberStyles.Any, ja-JP) が受け付ける形を判定する（Mcm0012uService.parseVbDecimal と同じ）。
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
            BigDecimal r = new BigDecimal((ip.isEmpty() ? "0" : ip) + "." + fp).setScale(28, java.math.RoundingMode.HALF_UP);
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

    /**
     * 【通番750】No（CPValidate.xml HYOJIJUN：Decimal length=6）の文言（正しければ null）。
     *   VB版 IsErrorCell：必須（FWM_0001E）→ 数値（FWM_0003E）→ 値を文字にした長さ（符号・小数点も1文字）が6を超えたら FWM_0002E。
     */
    public static String noError(String text) {
        if (isVbNull(text)) return "Noは必ず入力してください。";
        VbDecimal d = parseVbDecimal(text);
        if (d == null) return "Noは数値で入力してください。";
        if (d.overflow || d.plain.length() > 6) return "Noは6桁以下で入力してください。";
        return null;
    }

    /**
     * 【通番746】セット数（CPValidate.xml SET_NM：Decimal length=4 min=1 max=9999）の文言（正しければ null）。
     *   VB版 IsErrorCell：必須（FWM_0001E）→ 数値（FWM_0003E）→ 長さ（FWM_0002E）→ 下限（FWM_0004E）→ 上限（FWM_0005E）。
     */
    public static String setNmError(String text) {
        if (isVbNull(text)) return "セット数は必ず入力してください。";
        VbDecimal d = parseVbDecimal(text);
        if (d == null) return "セット数は数値で入力してください。";
        if (d.overflow || d.plain.length() > 4) return "セット数は4桁以下で入力してください。";
        BigDecimal v = d.value();
        if (v.compareTo(BigDecimal.ONE) < 0) return "セット数は1より大きい値を入力してください。";
        if (v.compareTo(BigDecimal.valueOf(9999)) > 0) return "セット数は9999より小さい値を入力してください。";
        return null;
    }

    /**
     * 【通番750】正しい No・セット数の文字を、DB に保存する整数（四捨五入）にする。読めない・範囲外は null。
     *   （VB版は DataTable の Decimal 列に小数のまま持ち、DB の NUMBER 列に入れる時に丸められる）
     */
    public static Integer roundedInt(String text) {
        if (isVbNull(text)) return null;
        VbDecimal d = parseVbDecimal(text);
        if (d == null || d.overflow || d.plain.length() > 6) return null;
        return d.value().setScale(0, java.math.RoundingMode.HALF_UP).intValueExact();
    }

    /** DB の数値を Decimal.ToString と同じ表記の文字にする（null は空文字） */
    static String plainText(Object v) {
        if (v == null) return "";
        BigDecimal b = v instanceof BigDecimal x ? x : new BigDecimal(v.toString());
        return b.signum() == 0 ? "0" : b.stripTrailingZeros().toPlainString();
    }

    /** 【通番224】空文字は NULL で保存する（VB版は Oracle に保存するため、空文字は NULL になる） */
    static String nullIfEmpty(String s) { return s == null || s.isEmpty() ? null : s; }
    public List<String> checkDeleteKosei(Mcm0013uForm f,Long id) {
        var r=f.findKoseiRow(id);
        if(r==null||!active(r.getRowStatus())) return List.of(Mcm0013uConstants.MSG_NO_SELECTION);
        // 【不具合修正 通番756】【VB版準拠】RowDeleteButton1_SelectRowsBeforeRemove は個体の確認（BeforeDeleteKotaiCheck）と
        //   明細の確認（BeforeDeleteMeisaiCheck）を両方行い、使われていればそれぞれ MSG_0009E を出す（2つ続けて出る）。
        //   従来は最初の1つだけを返していた。画面は返した文言を順に出す
        List<String> errors=new ArrayList<>();
        if(!activeIndividuals(f,id).isEmpty()) errors.add(Mcm0013uConstants.MSG_DELETE_KOTAI_REF);
        if(!activeDetails(f,id).isEmpty()) errors.add(Mcm0013uConstants.MSG_DELETE_MEISAI_REF);
        return errors;
    }
    public List<String> checkDeleteKotai(Mcm0013uForm f,Long id) {
        var r=f.findKotaiRow(id);
        if(r==null||!active(r.getRowStatus())) return List.of(Mcm0013uConstants.MSG_NO_SELECTION);
        var parent=f.findKoseiRow(r.getKikikoseiId());
        for(var d:activeDetails(f,r.getKikikoseiId())) {
            if(same(d.getKikimeisaiId(),r.getKikimeisaiId())) {
                long remaining=activeIndividuals(f,r.getKikikoseiId()).stream()
                    .filter(k->same(d.getKikimeisaiId(),k.getKikimeisaiId())&&!java.util.Objects.equals(id,k.getKotaikanriId())).count();
                // 【不具合修正 通番756】【VB版準拠】RowDeleteButton2_SelectRowsBeforeRemove はセット数を ToZeroFromNull で読む
                //   （空なら 0。残る行が 0 未満にはならないため消せる）。従来は空のとき消せなかった
                int setNm=parent==null||parent.getSetNm()==null?0:parent.getSetNm();
                if(remaining<setNm) return List.of(Mcm0013uConstants.MSG_KOTAI_DELETE_SETNUM);
            }
        }
        return List.of();
    }

    // #304: VBの明細設定戻りと同様に、有効明細のフラグから構成側をONにする。
    // 数量チェック・個体管理対象判定とは独立。非コントローラだけの場合は値を変えない。
    private void enableWorkingController(Mcm0013uForm f,KoseiRowForm parent) {
        // 【通番722・VB版準拠】VB版は既にオンでもセルに 1 を代入するため、構成の行は Modified になる（登録で更新される）
        if(activeDetails(f,parent.getKikikoseiId()).stream()
            .anyMatch(d->d.getControllerFlg()!=null&&d.getControllerFlg().intValue()==1)) {
            parent.setControllerFlg("1"); mark(parent);
        }
    }

    // VB RowAddSetNum: 不足分だけ仮行を追加。減少時は自動削除せず、登録で数量を検査する。
    // 【通番722・VB版準拠】コントローラをオンにするのは MCM0014U から戻った時だけ（acceptDelivery）。
    //   VB版のセット数変更（SETNM_KIKIKOSEIDataGridView_CellValueChanged → RowAddSetNum）はコントローラを変えない。
    public void syncWorkingIndividuals(Mcm0013uForm f,Long id) {
        var parent=f.findKoseiRow(id);
        if(parent==null) return;
        if(parent.getSetNm()==null||parent.getSetNm()<1||parent.getSetNm()>9999) return;
        // 【VB版準拠】No の最大値は DataTable.Compute("MAX(HYOJIJUN)") と同じく、削除していない行が対象（無ければ 0）
        int order=activeIndividuals(f,id).stream()
            .mapToInt(k->k.getHyojijun()==null?0:k.getHyojijun()).max().orElse(0);
        for(var d:activeDetails(f,id)) {
            if(d.getKotaikanriFlg()==null||d.getKotaikanriFlg().intValue()!=1) continue;
            long count=activeIndividuals(f,id).stream().filter(k->same(d.getKikimeisaiId(),k.getKikimeisaiId())).count();
            for(long n=count;n<parent.getSetNm();n++) {
                var k=new KotaikanriRowForm(); k.setKotaikanriId(f.nextTempId()); k.setKikikoseiId(id);
                k.setKikimeisaiId(d.getKikimeisaiId().longValue());
                k.setAtsukaikikiId(d.getAtsukaikikiId()==null?null:d.getAtsukaikikiId().longValue());
                // 【通番16・VB版準拠】RowAddSetNum は足した行の個体名（KOTAI_NK）を入れない（空のまま。登録で NULL）。
                //   従来は品名を入れていた。品名・型式は表示用の列（ATSUKAIKIKI_NK・KATASHIKI）にだけ入れる
                k.setKotaiNk(null); k.setHyojijun(++order); k.setHyojijunText(Integer.toString(order)); k.setRowStatus("new");
                f.getKotaikanriRows().add(k);
                var display=new HashMap<String,Object>(); display.put("ATSUKAIKIKI_NK",d.getKikihinmeiNk()); display.put("KATASHIKI",d.getKikikatashiki());
                f.getKotaiDisplay().put(k.getKotaikanriId(),display);
            }
        }
    }
    public static void mark(KoseiRowForm r) { if(!"new".equals(r.getRowStatus())&&active(r.getRowStatus())) r.setRowStatus("modified"); }

    /**
     * 14Uの復帰内容はDBへ適用しない。複数構成・複数往復でも元の仮IDを保持する。
     * 【通番722・VB版準拠】VB版 Mcm0013uScreen_CalledFromForwardScreen と同じく、
     *   ・MCM0014U で消した明細は消す（未登録の行は取り除き、登録済みの行は削除の印を付ける）
     *   ・残した明細は、元の行の No・納入区分・数量・備考だけを入れ直す（並びは元のまま。排他の基準値も元の行のまま）
     *   ・足した明細は一覧の最後に足す
     *   ・セット数を入れ直して個体の行を足し（RowAddSetNum）、明細にコントローラの機器があれば構成のコントローラをオンにする
     *   従来は戻った明細で行を置き換え、No の順に並べ替えていた。
     */
    public void acceptDelivery(Mcm0013uForm f,Mcm0014uDeliveryDto delivery) {
        Long id=delivery.getKikikoseiId(); var parent=f.findKoseiRow(id);
        if(parent==null||!active(parent.getRowStatus())||!java.util.Objects.equals(f.getPlantId(),delivery.getPlantId())) return;
        var current=f.getDetails().computeIfAbsent(id,k->new ArrayList<>());
        // VB版 newRowFlg：MCM0014U で足した明細があるか
        boolean added=false;
        for(var incoming:delivery.getMeisaiRows()) {
            var old=current.stream().filter(d->d.getKikimeisaiId()!=null&&incoming.getKikimeisaiId()!=null&&d.getKikimeisaiId().compareTo(incoming.getKikimeisaiId())==0).findFirst().orElse(null);
            boolean removed=incoming.getDeleteFlg()==1||!active(incoming.getRowStatus());
            if(old!=null) {
                if(removed) {
                    // VB: kikimeisaiRow.Delete()（追加した行は取り除かれ、登録済みの行は削除になる）
                    if("new".equals(old.getRowStatus())) current.remove(old); else old.setRowStatus("deleted");
                    continue;
                }
                // VB: HYOJIJUN・NOUNYU_KBN・SURYO_NM・BIKO だけを入れ直す
                old.setHyojijun(incoming.getHyojijun()); old.setNounyuKbn(incoming.getNounyuKbn());
                old.setSuryoNm(incoming.getSuryoNm()); old.setBiko(incoming.getBiko());
                // 【通番722・VB版準拠】VB版は値が同じでも DataRow の列に代入するため、行は Modified になり、登録で更新される
                //   （従来は値が変わった時だけ変更ありにしていたため、何も変えずに戻って登録すると「値が変更されていません。」になっていた）
                if("unchanged".equals(old.getRowStatus())) old.setRowStatus("modified");
            } else if(!removed) {
                // VB: 足した明細は BindingSource.AddNew で一覧の最後に足す
                incoming.setKikimeisaiId(BigDecimal.valueOf(f.nextTempId())); incoming.setRowStatus("new");
                incoming.setKikikoseiId(longToBd(id)); current.add(incoming);
                added=true;
            }
        }
        // 【通番770・VB版準拠】セット数は Decimal のまま受け取り（1.5 は 1.5）、セルの文字にする。保存する整数は従来どおり roundedInt
        BigDecimal setNum=delivery.getSetNum()==null?BigDecimal.ZERO:delivery.getSetNum();
        String setNumText=setNum.toPlainString();
        // 【通番722・VB版準拠】VB版は「戻る前のセット数と同じ、かつ明細を足した」時以外は、セット数のセルに代入する
        //   （値が同じでも構成の行は Modified になり、登録で更新される）。比べるのは Decimal の値（befSetNum = setNum）
        if(!(setNmDecimal(parent.getSetNmText()).compareTo(setNum)==0&&added)) {
            parent.setSetNm(roundedInt(setNumText));parent.setSetNmText(setNumText);mark(parent);
        }
        f.setSelectedKikikoseiId(id); syncWorkingIndividuals(f,id);
        enableWorkingController(f,parent);
        // 【通番719・VB版準拠】CalledFromForwardScreen の MyBase.SetChangedStatus()（何も変えずに戻っても変更の印が立つ）
        f.setChangeStatus(true);
    }

    /**
     * 【VB版との差の修正】MCM0013U の登録で作業中データを DB から読み直した後に、登録の前から開いていた MCM0014U で
     *   「設定」した内容を、読み直した作業中データに取り込めるか調べる。取り込めない明細が1つでもあれば、メッセージを返す
     *   （呼び出し側は何も取り込まない。一部だけ取り込むと、明細・セット数・個体の行が食い違うため）。
     *   VB版 CalledFromForwardScreen は、読み直した DataSet から明細を「機器構成ID＋機器明細ID」で探して値を入れ直すが、
     *   ・登録の前は仮の ID だった明細（登録で正式な ID になった）・登録で無くなった明細は見つからず、
     *     MCM0014U で変えた内容・消した内容が何も言わずに捨てられる
     *   ・登録の前は仮の ID だった機器構成パターンに足した明細は、どの機器構成パターンにも属さない明細になる
     *   ・セット数は MCM0014U を開いた時の行の番号（kikikoseiRowIndex）の行に入るため、読み直しで並びが変わると別の行に入る
     *   といった食い違いが起きる（VB版の不具合）。Web版はこれらの場面では取り込まずにメッセージを出す。
     *   取り込める場合（機器構成パターン・明細が正式な ID のまま残っている）は、acceptDelivery で VB版と同じく
     *   ID で探した明細の No・納入区分・数量・備考だけを入れ直す（排他の基準値は読み直した値のまま）。
     */
    public List<String> checkDeliveryAfterReload(Mcm0013uForm f,Mcm0014uDeliveryDto delivery) {
        String name=delivery.getKikikoseiNk()==null?"":delivery.getKikikoseiNk();
        List<String> error=List.of("登録により画面の内容を読み直したため、機器構成パターン「"+name+"」の明細画面で設定した内容を取り込めませんでした。"
            +"明細画面を開き直して、もう一度設定してください。");
        var parent=f.findKoseiRow(delivery.getKikikoseiId());
        if(parent==null||!active(parent.getRowStatus())||!java.util.Objects.equals(f.getPlantId(),delivery.getPlantId())) return error;
        if(delivery.getMeisaiRows()==null) return List.of();
        var current=f.getDetails().getOrDefault(parent.getKikikoseiId(),List.of());
        for(var incoming:delivery.getMeisaiRows()) {
            // MCM0014U で足した明細（ID なし）は、VB版と同じく一覧の最後に足す
            if(incoming.getKikimeisaiId()==null) continue;
            boolean found=current.stream().anyMatch(d->d.getKikimeisaiId()!=null&&d.getKikimeisaiId().compareTo(incoming.getKikimeisaiId())==0);
            if(found) continue;
            // 登録済みの明細を MCM0014U で消していて、読み直した時点で既に無い場合は、消した結果と同じなので取り込める
            boolean removed=incoming.getDeleteFlg()==1||!active(incoming.getRowStatus());
            if(removed&&incoming.getKikimeisaiId().signum()>0) continue;
            return error;
        }
        return List.of();
    }

    /** 全構成を検証し終えるまで、INSERT/UPDATE/DELETEを一切実行しない。 */
    public List<String> validateWorking(Mcm0013uForm f) {
        // 【通番719・VB版準拠】CheckExistUpdated：変更の印（IsChangeStatus）かつ変更のある行（HasChanges）が無ければ FWM_0010E
        //   （行追加だけの後の登録は「値が変更されていません。」。入力チェックより先）
        if(!f.isChangeStatus()||!hasChanges(f)) return List.of(Mcm0013uConstants.MSG_NO_CHANGE);
        for(var r:f.getActiveKoseiRows()) {
            var e=checkRequired(r); if(!e.isEmpty()) return e;
            e=validateKoseiFields(r); if(!e.isEmpty()) return e;
        }
        // 【不具合修正】【VB版準拠】表示中の構成パターンの個体を検証し、非選択構成でも new/modified の編集行は検証する
        //   （非選択構成の既存未変更行は従来どおりスキップし、既存不正行による保存ブロックを避ける）
        for(var k:f.getKotaikanriRows()) {
            if(!active(k.getRowStatus())) continue;
            boolean selected=java.util.Objects.equals(k.getKikikoseiId(),f.getSelectedKikikoseiId());
            boolean edited="new".equals(k.getRowStatus())||"modified".equals(k.getRowStatus());
            if(selected||edited) {
                var e=validateKotaiFields(k); if(!e.isEmpty()) return e;
            }
        }
        // 【通番754】取引先と取扱機器の対応の確かめ（新だけ）をやめたため、取引先の候補は読まない
        // 【不具合修正】【VB版準拠】InsertButton_Click と同じ順番で、それぞれ全構成（全個体）を調べてから次へ進む：
        //   ①明細・個体が0件（MSG_0051）→ ②セット数と個体数（MSG_0051）→ ③個体が明細に無い（MSG_0093）→ ④コントローラ（MSG_0091・0092）。
        //   従来は構成パターンごとに①〜④をまとめて調べていたため、誤りが複数ある時に最初に出る文言が VB と違った
        // 【不具合修正 通番754】【VB版準拠】新だけの確かめ（明細の取扱機器の重複「データが重複しています。」、個体の取引先と取扱機器の対応）はしない
        for(var r:f.getActiveKoseiRows()) {
            if(activeDetails(f,r.getKikikoseiId()).isEmpty()||activeIndividuals(f,r.getKikikoseiId()).isEmpty()) return List.of(Mcm0013uConstants.MSG_SETNUM_KOTAI_MISMATCH);
        }
        for(var r:f.getActiveKoseiRows()) {
            var individuals=activeIndividuals(f,r.getKikikoseiId());
            int setNm=r.getSetNm()==null?0:r.getSetNm();
            for(var d:activeDetails(f,r.getKikikoseiId())) {
                if(d.getKotaikanriFlg()!=null&&d.getKotaikanriFlg().intValue()==1) {
                    long count=individuals.stream().filter(k->same(d.getKikimeisaiId(),k.getKikimeisaiId())).count();
                    if(count!=setNm) return List.of(Mcm0013uConstants.MSG_SETNUM_KOTAI_MISMATCH);
                }
            }
        }
        for(var r:f.getActiveKoseiRows()) {
            var details=activeDetails(f,r.getKikikoseiId());
            for(var k:activeIndividuals(f,r.getKikikoseiId())) {
                var detail=details.stream().filter(d->same(d.getKikimeisaiId(),k.getKikimeisaiId())&&d.getKotaikanriFlg()!=null&&d.getKotaikanriFlg().intValue()==1).findFirst().orElse(null);
                if(detail==null)
                    return List.of(Mcm0013uConstants.MSG_KOTAI_MEISAI_MISMATCH);
            }
        }
        for(var r:f.getActiveKoseiRows()) {
            boolean ctrl=activeDetails(f,r.getKikikoseiId()).stream().anyMatch(d->d.getControllerFlg()!=null&&d.getControllerFlg().intValue()==1);
            if(ctrl&&!"1".equals(r.getControllerFlg())) return List.of(Mcm0013uConstants.MSG_CONTROLLER_FLG_MISMATCH_91);
            if(!ctrl&&"1".equals(r.getControllerFlg())) return List.of(Mcm0013uConstants.MSG_CONTROLLER_FLG_MISMATCH_92);
        }
        for(var r:f.getKoseiRows()) if(!active(r.getRowStatus())) {
            Long id=r.getKikikoseiId();
            if(!activeIndividuals(f,id).isEmpty()) return List.of(Mcm0013uConstants.MSG_DELETE_KOTAI_REF);
            if(!activeDetails(f,id).isEmpty()) return List.of(Mcm0013uConstants.MSG_DELETE_MEISAI_REF);
            // 画面を開いた後に別処理で追加された子も削除しない。
            if(id>0) {
                // 【通番87】画面の機器個体は内部結合で読むため、取扱機器構成が無い個体（画面に出ない行）もここで数える
                //   （結合せずに数える。画面に出ていない個体が残っている構成は削除しない）
                for(Number kotaiId:jdbc.queryForList("SELECT KOTAIKANRI_ID FROM MCM.MCM_MA_KIKIKOTAIKANRI WHERE KIKIKOSEI_ID = ?",Number.class,longToBd(id))) {
                    var known=f.findKotaiRow(kotaiId.longValue());
                    if(known==null||active(known.getRowStatus())) return List.of(Mcm0013uConstants.MSG_DELETE_KOTAI_REF);
                }
                for(var d:findMeisaiByKikikoseiId(longToBd(id)))
                    if(f.getDetails().getOrDefault(id,List.of()).stream().noneMatch(x->!active(x.getRowStatus())&&x.getKikimeisaiId().compareTo(bd(d.get("KIKIMEISAI_ID")))==0)) return List.of(Mcm0013uConstants.MSG_DELETE_MEISAI_REF);
            }
        }
        for(var details:f.getDetails().values()) for(var d:details)
            if(!active(d.getRowStatus()) && d.getKikimeisaiId()!=null && d.getKikimeisaiId().signum()>0) {
                var errors=new Mcm0014uService(jdbc).checkDeleteReference(d.getKikimeisaiId().longValueExact());
                if(!errors.isEmpty()) return errors;
            }
        for(var k:f.getKotaikanriRows()) if(!active(k.getRowStatus())&&k.getKotaikanriId()>0) {
            var e=checkKotaiReferences(longToBd(k.getKotaikanriId())); if(!e.isEmpty()) return e;
        }
        return List.of();
    }
    private List<String> checkKotaiReferences(BigDecimal id) {
        if(kotaiRepo.countTmKotaimeisaiByKotaikanriId(id)>0||kotaiRepo.countUkKotaimeisaiByKotaikanriId(id)>0) return List.of(Mcm0013uConstants.MSG_KOTAI_REF_TM);
        return List.of();
    }

    // Shift-JISバイト数と厳密な日付書式を、登録前・確認前で共通に使用する。
    private static String lengthError(String label,String value,int max) {
        return value!=null&&value.getBytes(java.nio.charset.Charset.forName("Shift_JIS")).length>max ? label+"は"+max+"桁以下で入力してください。":null;
    }
    private static List<String> first(String... messages) {for(String m:messages) if(m!=null)return List.of(m);return List.of();}
    /** 機器構成パターンの追加検証（controllerFlg の許可値 "0"/"1" チェック） */
    private List<String> validateKoseiFields(KoseiRowForm r) {
        String flg = r.getControllerFlg();
        if (flg != null && !Mcm0013uConstants.CONTROLLER_FLG_NO.equals(flg)
                && !Mcm0013uConstants.CONTROLLER_FLG_YES.equals(flg)) {
            return List.of("コントローラフラグの値が不正です。");
        }
        return List.of();
    }
    /**
     * 機器個体の1行の入力チェック（VB版 CPDataGridView.Validate(行) と同じく列の順）。
     *   【通番750】No は VB と同じ数値の読み方（parseVbDecimal）・値の表記の長さ6。
     */
    private List<String> validateKotaiFields(KotaikanriRowForm k) {
        return first(noError(k.getHyojijunText()),k.getAtsukaikikikoseiId()==null?"取引先は必ず入力してください。":null,k.getBrandkoseiId()==null?"ブランドは必ず入力してください。":null,
            lengthError("シリアル番号",k.getSerialNo(),100),lengthError("個体名",k.getKotaiNk(),60),lengthError("設置場所",k.getSetchibasyo(),60),
            dateError("一次納入日",k.getItijinonyuDt()),dateError("撤去日",k.getTekkyoDt()),dateError("契約期限",k.getKeiyakukigenDt()),dateError("契約延長期限",k.getEnchokeiyakukigenDt()),dateError("契約満了予定日",k.getKeiyakumanryoyoteiDt()),dateError("UPS交換日",k.getUpskokanDt()),
            lengthError("備考",k.getBiko(),4000));
    }
    /**
     * 【不具合修正 通番753】【VB版準拠】機器個体の日付は DateTime.Parse（ja-JP）で読める値（MCM0012U の一覧の日付と同じ読み方。
     *   Mcm0012uService.parseVbGridDateTime を使う）。読めない値は CPDataGridView.DataError の FWM_0006E
     *   （{1}＝CPValidate.xml の Mask「yyyy/MM/dd」をそのまま）。空白だけ（全角空白を含む）は未入力（NULL）。
     *   従来は yyyy/MM/dd だけを受け付け、文言の書式も大文字（YYYY/MM/DD）だった。
     */
    private static String dateError(String label,String value) {
        if(isVbNull(value))return null;
        return Mcm0012uService.parseVbGridDateTime(value)==null?label+"はyyyy/MM/ddの書式で入力してください。":null;
    }
    private static LocalDateTime parseDate(String s) {
        if(isVbNull(s))return null;
        LocalDateTime v=Mcm0012uService.parseVbGridDateTime(s);
        if(v==null)throw new java.time.DateTimeException("date format");
        return v;
    }
    private static boolean isEmpty(String s) {return s==null||s.trim().isEmpty();}
    private static BigDecimal longToBd(Long v) {return v==null?null:BigDecimal.valueOf(v);}
    private static BigDecimal bd(Object v) {return v==null?null:new BigDecimal(v.toString());}
    /** 数値の比較用キー（1 と 1.0 を同じ値として扱う。same() の compareTo と同じ判定） */
    private static String numKey(BigDecimal v) {return v.stripTrailingZeros().toPlainString();}
    private static boolean same(BigDecimal a,Long b) {return a!=null&&b!=null&&a.compareTo(BigDecimal.valueOf(b))==0;}
    private BigDecimal nextId(String table,String column) {
        // 引数はこのクラス内の固定のテーブル名・列名のみ。
        return jdbc.queryForObject("SELECT COALESCE(MAX("+column+"),0)+1 FROM MCM."+table+" WITH (UPDLOCK,HOLDLOCK)",BigDecimal.class);
    }

    /**
     * 【不具合修正 通番226】分離レベルを既定（READ COMMITTED）にする（VB版は Oracle の既定の READ COMMITTED で、
     *   変えた行だけを「読み込んだ時の値」を条件に更新する楽観的な排他）。
     *   従来は SERIALIZABLE で、件数を数える SELECT（削除前の確認・JPA の findById 等）が範囲のロックを登録の終わりまで持つため、
     *   別のプラントを同時に登録しただけでも待ち・デッドロック（排他の文言「他のユーザがデータを変更した…」で止まる）が起きた。
     *   採番（nextId・findMaxKikikoseiIdWithLock）は UPDLOCK・HOLDLOCK で、変えた行は claimVersion の条件付き UPDATE で守るため、
     *   重複した ID・他の人の変更の上書きは起きない（同じ表の採番は先の登録が終わるまで待つ）。
     */
    @Transactional
    public List<String> saveWorking(Mcm0013uForm form,String user) {
        List<String> errors=validateWorking(form); if(!errors.isEmpty())return errors;
        // 【通番89】列の型（datetime 等）を確認できないため安全側に、追加する行の作成日時・更新日時も秒に切り捨てて保存する
        //   （更新する行は ExclusiveLockKey.nextVersion で秒に切り捨て済み。後の排他の比較で秒未満の差で一致しなくならないようにする）
        LocalDateTime now=LocalDateTime.now().withNano(0);
        // 子の明示的な削除のみ。親や明細からの一括カスケード削除は行わない。
        // #296追加: 削除実行前に、DB上の現在値が表示時点から変わっていないか（＝他ユーザーが
        // 既に更新／削除していないか）を確認する。既存の存在チェック(orElseThrow相当)と統合。
        for(var k:form.getKotaikanriRows()) if(!active(k.getRowStatus())&&k.getKotaikanriId()>0) {
            var existing=kotaiRepo.findById(BigDecimal.valueOf(k.getKotaikanriId()))
                .orElseThrow(()->new IllegalStateException(MSG_EXCLUSIVE_CONTROL));
            if(!isSameLastupdateDt(existing.getLastupdateDt(), k.getLastupdateDt()))
                throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
            claimVersion("MCM_MA_KIKIKOTAIKANRI", "KOTAIKANRI_ID", longToBd(k.getKotaikanriId()), k.getLastupdateDt());
            kotaiRepo.deleteById(longToBd(k.getKotaikanriId()));
        }
        kotaiRepo.flush();
        for(var entries:form.getDetails().values()) for(var d:entries) if(!active(d.getRowStatus())&&d.getKikimeisaiId().signum()>0) {
            var existing=meisaiRepo.findById(d.getKikimeisaiId())
                .orElseThrow(()->new IllegalStateException(MSG_EXCLUSIVE_CONTROL));
            if(!isSameLastupdateDt(existing.getLastupdateDt(), d.getLastupdateDt()))
                throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
            claimVersion("MCM_MA_KIKIMEISAI", "KIKIMEISAI_ID", d.getKikimeisaiId(), d.getLastupdateDt());
            meisaiRepo.deleteById(d.getKikimeisaiId());
        }
        meisaiRepo.flush();
        for(var r:form.getKoseiRows()) if(!active(r.getRowStatus())&&r.getKikikoseiId()>0) {
            BigDecimal id=longToBd(r.getKikikoseiId());
            var existing=koseiRepo.findByPlantIdAndKikikoseiId(longToBd(form.getPlantId()),id);
            if(existing==null) throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
            if(!isSameLastupdateDt(existing.getLastupdateDt(), r.getLastupdateDt()))
                throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
            if(koseiRepo.countKotaikanriByKikikoseiId(id)>0)throw new IllegalStateException(Mcm0013uConstants.MSG_DELETE_KOTAI_REF);
            if(koseiRepo.countMeisaiByKikikoseiId(id)>0)throw new IllegalStateException(Mcm0013uConstants.MSG_DELETE_MEISAI_REF);
            claimKoseiVersion(form.getPlantId(), id, r.getLastupdateDt());
            jdbc.update("DELETE FROM MCM.MCM_MA_KIKIKOSEI WHERE PLANT_ID = ? AND KIKIKOSEI_ID = ?",form.getPlantId(),id);
        }
        // 名前ではなく仮IDで対応させる。同名構成を複数追加しても混線しない。
        Map<Long,Long> ids=new HashMap<>();
        for(var r:form.getActiveKoseiRows()) {
            Long old=r.getKikikoseiId();
            if(changed(r.getRowStatus()))saveKoseiRow(r,form.getPlantId(),user,now,"new".equals(r.getRowStatus()));
            ids.put(old,r.getKikikoseiId());
        }
        for(var entry:form.getDetails().entrySet()) {
            Long parent=ids.get(entry.getKey()); if(parent==null)continue;
            for(var d:entry.getValue()) if(active(d.getRowStatus())&&changed(d.getRowStatus())) {
                boolean isNew="new".equals(d.getRowStatus());
                var entity=isNew?new KikimeisaiEntity():meisaiRepo.findById(d.getKikimeisaiId()).orElseThrow(()->new IllegalStateException(MSG_EXCLUSIVE_CONTROL));
                // #296追加: MeisaiRow.lastupdateDt は実装済みのため、そのまま比較可能
                if(!isNew && !isSameLastupdateDt(entity.getLastupdateDt(), d.getLastupdateDt())) {
                    throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
                }
                if(isNew) {entity.setKikimeisaiId(nextId("MCM_MA_KIKIMEISAI","KIKIMEISAI_ID"));entity.setCreatedDt(now);entity.setCreatedBy(user);}
                // 【通番224】文字の列は空文字を NULL で保存する（VB版は Oracle のため空文字が NULL になる）。MUKO_FLG は触らない（通番88）
                entity.setKikikoseiId(longToBd(parent));entity.setHyojijun(d.getHyojijun());entity.setNounyuKbn(nullIfEmpty(d.getNounyuKbn()));entity.setKikihinmeiNk(nullIfEmpty(d.getKikihinmeiNk()));entity.setKikikatashiki(nullIfEmpty(d.getKikikatashiki()));entity.setSuryoNm(d.getSuryoNm());entity.setBiko(nullIfEmpty(d.getBiko()));entity.setAtsukaikikiId(d.getAtsukaikikiId());entity.setLastupdateDt(now);entity.setLastupdateBy(user);
                if (!isNew) entity.setLastupdateDt(claimVersion("MCM_MA_KIKIMEISAI", "KIKIMEISAI_ID", d.getKikimeisaiId(), d.getLastupdateDt()));
                meisaiRepo.saveAndFlush(entity);
            }
        }
        for(var k:form.getKotaikanriRows()) if(active(k.getRowStatus())&&changed(k.getRowStatus())) {
            k.setKikikoseiId(ids.get(k.getKikikoseiId()));
            saveKotaiRow(k,user,now,"new".equals(k.getRowStatus()));
        }
        return List.of();
    }

    /** 同一トランザクション内で比較と更新を一体化し、JPA保存まで行を確保する。 */
    private LocalDateTime claimVersion(String table, String key, BigDecimal id, LocalDateTime expected) {
        LocalDateTime next = com.daifuku.mcm.common.ExclusiveLockKey.nextVersion(expected);
        int count = jdbc.update("UPDATE MCM." + table + " SET LASTUPDATE_DT=? WHERE " + key
                + "=? AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT=?)",
                next, id, expected, expected);
        if (count != 1) throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
        return next;
    }

    private LocalDateTime claimKoseiVersion(Long plantId, BigDecimal id, LocalDateTime expected) {
        LocalDateTime next = com.daifuku.mcm.common.ExclusiveLockKey.nextVersion(expected);
        int count = jdbc.update("UPDATE MCM.MCM_MA_KIKIKOSEI SET LASTUPDATE_DT=? WHERE PLANT_ID=? AND KIKIKOSEI_ID=?"
                + " AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT=?)",
                next, plantId, id, expected, expected);
        if (count != 1) throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
        return next;
    }

    private void saveKoseiRow(KoseiRowForm row, Long plantId,
                              String loginUser, LocalDateTime now, boolean isNew) {
        KikikoseiEntity e;

        if (isNew) {
            e = new KikikoseiEntity();
            // 新規ID採番: MAX(KIKIKOSEI_ID) + 1
            // 【変換元】Mcm0013uScreen.vb — kikikoseiIdMaxCnt (負数方式 → Java側はMAX+1)
            // ★ Part 2 修正: D-005 同時実行対策 — UPDLOCK付きMAXで採番
            BigDecimal newId = koseiRepo.findMaxKikikoseiIdWithLock().add(BigDecimal.ONE);
            e.setKikikoseiId(newId);
            e.setPlantId(longToBd(plantId));
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
        } else {
            // 既存行取得
            // 既存行取得（複合キー: PLANT_ID + KIKIKOSEI_ID）
            e = koseiRepo.findByPlantIdAndKikikoseiId(longToBd(plantId), longToBd(row.getKikikoseiId()));
            if (e == null) throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL); // 削除済み(既存チェック)
            // #296追加: 存在はしていても、表示時点から更新日時が変わっていれば他ユーザーの変更とみなす
            if (!isSameLastupdateDt(e.getLastupdateDt(), row.getLastupdateDt())) {
                throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
            }
        }

        if (!isNew) now = claimKoseiVersion(plantId, longToBd(row.getKikikoseiId()), row.getLastupdateDt());
        // 【通番224】文字の列は空文字を NULL で保存する（VB版は Oracle のため空文字が NULL になる）
        e.setKikikoseiNk(nullIfEmpty(row.getKikikoseiNk()));
        e.setSetNm(row.getSetNm() != null ? BigDecimal.valueOf(row.getSetNm()) : BigDecimal.ONE);
        e.setTani(nullIfEmpty(row.getTani()));
        e.setTehaiseiban(nullIfEmpty(row.getTehaiseiban()));
        e.setControllerFlg(Mcm0013uConstants.CONTROLLER_FLG_YES.equals(row.getControllerFlg())
                ? BigDecimal.ONE
                : BigDecimal.ZERO);
        e.setHyojijun(row.getHyojijun() != null ? BigDecimal.valueOf(row.getHyojijun()) : BigDecimal.ZERO);
        e.setBiko(nullIfEmpty(row.getBiko()));
        e.setLastupdateDt(now);
        e.setLastupdateBy(loginUser);

        koseiRepo.saveAndFlush(e);
        row.setKikikoseiId(e.getKikikoseiId().longValue());
    }

    // ========================================================================
    // 個体管理行保存（INSERT / UPDATE）
    // 【変換元】Mcm0013uScreen.vb — DaoContainer.Update MCM_MA_KIKIKOTAIKANRI
    // ========================================================================
    private void saveKotaiRow(KotaikanriRowForm row, String loginUser,
                              LocalDateTime now, boolean isNew) {
        KikikotaikanriEntity e;
        if (isNew) {
            e = new KikikotaikanriEntity();
            BigDecimal newId = nextId("MCM_MA_KIKIKOTAIKANRI", "KOTAIKANRI_ID");
            e.setKotaikanriId(newId);
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
        } else {
            e = kotaiRepo.findById(BigDecimal.valueOf(row.getKotaikanriId()))
                    .orElseThrow(() -> new IllegalStateException(MSG_EXCLUSIVE_CONTROL));
            // #296追加
            if (!isSameLastupdateDt(e.getLastupdateDt(), row.getLastupdateDt())) {
                throw new IllegalStateException(MSG_EXCLUSIVE_CONTROL);
            }
        }
        if (!isNew) now = claimVersion("MCM_MA_KIKIKOTAIKANRI", "KOTAIKANRI_ID", longToBd(row.getKotaikanriId()), row.getLastupdateDt());
        e.setKikikoseiId(longToBd(row.getKikikoseiId()));
        e.setBrandkoseiId(longToBd(row.getBrandkoseiId()));
        e.setAtsukaikikikoseiId(longToBd(row.getAtsukaikikikoseiId()));
        // 【通番224】文字の列は空文字を NULL で保存する（VB版は Oracle のため空文字が NULL になる）
        e.setKotaiNk(nullIfEmpty(row.getKotaiNk()));
        e.setSerialNo(nullIfEmpty(row.getSerialNo()));
        e.setItijinonyuDt(parseDate(row.getItijinonyuDt()));
        e.setSetchibasyo(nullIfEmpty(row.getSetchibasyo()));
        e.setTekkyoDt(parseDate(row.getTekkyoDt()));
        e.setKeiyakukigenDt(parseDate(row.getKeiyakukigenDt()));
        e.setEnchokeiyakukigenDt(parseDate(row.getEnchokeiyakukigenDt()));
        e.setKeiyakumanryoyoteiDt(parseDate(row.getKeiyakumanryoyoteiDt()));
        e.setUpskokanDt(parseDate(row.getUpskokanDt()));
        e.setBiko(nullIfEmpty(row.getBiko()));
        e.setHyojijun(row.getHyojijun() != null ? BigDecimal.valueOf(row.getHyojijun()) : null);
        e.setLastupdateDt(now);
        e.setLastupdateBy(loginUser);
        kotaiRepo.saveAndFlush(e);
        row.setKotaikanriId(e.getKotaikanriId().longValue());
    }
    

}
