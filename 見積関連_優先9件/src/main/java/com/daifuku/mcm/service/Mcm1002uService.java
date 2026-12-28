package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 【変換元】Mcm1002u1Screen.vb + Mcm1002u2Screen.vb
 *   MCM1002U 需要家見積作成 Service
 *
 *   元コード: Mcm1002u2Screen_Load(), updateMethod(), changeJotai(),
 *            afterUpdate(), excelOutput()
 */

import com.daifuku.mcm.common.Mcm1002uConstants;
import com.daifuku.mcm.dto.Mcm1001pDeliveryDto;
import com.daifuku.mcm.dto.Mcm1001pHeaderDto;
import com.daifuku.mcm.dto.Mcm1001pViewDto;
import com.daifuku.mcm.entity.McmTmKeiyakujikanEntity;
import com.daifuku.mcm.entity.McmTmKikikoseiEntity;
import com.daifuku.mcm.entity.McmTmKikimeisaiEntity;
import com.daifuku.mcm.entity.McmTmKotaimeisaiEntity;
import com.daifuku.mcm.entity.McmTmMitsumoriEntity;
import com.daifuku.mcm.form.Mcm1002u1Form;
import com.daifuku.mcm.form.Mcm1002u1Form.KotaimeisaiRow;
import com.daifuku.mcm.form.Mcm1002u2Form;
import com.daifuku.mcm.form.Mcm1002u2Form.MitsumoriRow;
import com.daifuku.mcm.form.Mcm1002uDeliveryDto;
import com.daifuku.mcm.repository.Mcm1002uRepository;
import com.daifuku.mcm.repository.McmTmKeiyakujikanRepository;
import com.daifuku.mcm.repository.McmTmKikanRepository;
import com.daifuku.mcm.repository.McmTmKikikoseiRepository;
import com.daifuku.mcm.repository.McmTmKikimeisaiRepository;
import com.daifuku.mcm.repository.McmTmKotaimeisaiRepository;
import com.daifuku.mcm.repository.McmTmMitsumoriRepository;
import com.daifuku.mcm.repository.McmTmTankaRepository;
import com.daifuku.mcm.repository.McmTmTenkenRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class Mcm1002uService {

    private final McmTmMitsumoriRepository mitsumoriRepo;
    private final McmTmKeiyakujikanRepository keiyakujikanRepo;
    private final McmTmKikikoseiRepository kikikoseiRepo;
    private final McmTmKikimeisaiRepository kikimeisaiRepo;
    private final McmTmKotaimeisaiRepository kotaimeisaiRepo;
    private final McmTmKikanRepository kikanRepo;
    private final McmTmTankaRepository tankaRepo;
    private final McmTmTenkenRepository tenkenRepo;
    private final Mcm1002uRepository mcm1002uRepo;
    private final Mcm2004uService permissions;
    private final MessageSource messageSource;
    /** 【差分一覧 通番55】新しく作る見積を必ず INSERT（persist）にするため */
    private final jakarta.persistence.EntityManager entityManager;

    /**
     * 【移植】元VB: Mcm1002u2Screen.UpdateButton/IraisyoHakkoButton.AuthorityIsThrough=False
     *   「取引先見積関連」（KENGENBUNRUI_ID=2、機能ID=MCM1002U）の実効権限が
     *   作成（"2"）の場合のみ登録・依頼書発行を許可する。参照専用ユーザーは
     *   画面上のボタン非活性に加え、サーバー側でも必ず検証する。
     */
    public boolean canUpdate(String user) {
        return "2".equals(permissions.getAuthority(user, "MCM1002U"));
    }

    /**
     * plantIdをキーにMCM_MA_PLANT/MCM_MA_NONYUSAKIマスタを結合検索し、
     * 見積依頼ヘッダ（納入先・プラント関連項目）を取得する。
     * 【変換元】Mcm1002u1Screen_Load - MCM_TM_MITSUMORITableAdapter.Fill()
     */
    @Transactional(readOnly = true)
    public Map<String, Object> findMitsumoriHeader(BigDecimal plantId, Long tmKeiyakujikanId) {
        if (plantId == null) return null;
        return mcm1002uRepo.findMitsumoriHeaderByPlantId(plantId,
            tmKeiyakujikanId != null ? BigDecimal.valueOf(tmKeiyakujikanId) : null);
    }

    // ================================================================
    // 【変換元】Mcm1002u1Screen.vb - NextButton_Click()
    //   個体明細（CHECK_FLG=ON）を起点に、取引先Array・機器明細Array・機器構成Array・
    //   個体明細Arrayを組み立てる。IDは新規なら負数の仮ID、既存（修正・複製時の引継ぎ）
    //   なら既存IDとし、existing=true（VB: *_ID2 <> 0）とする。
    //   Screen2の表示（Mcm1002u2Screen_Load）と登録（updateMethod）はこの結果を基に行う。
    // ================================================================
    public static final class Selection {
        public final List<Tori> toris = new ArrayList<>();
        public final List<Kosei> koseis = new ArrayList<>();
        public final List<Meisai> meisais = new ArrayList<>();
        public final List<Kotai> kotais = new ArrayList<>();

        /** チェックが一つもない場合（元VB: kotaiIndex < 0 Or kikimeisaiIndex < 0 Or kikikoseiIndex < 0） */
        public boolean isEmpty() {
            return kotais.isEmpty() || meisais.isEmpty() || koseis.isEmpty();
        }
    }

    /** 取引先Array（TMA_*） */
    public static final class Tori {
        long id; boolean existing; String iraiNo; KotaimeisaiRow src;
    }

    /** 機器構成Array（TMC_*） */
    public static final class Kosei {
        long id; boolean existing; long iraiId; Mcm1002u1Form.KikikoseiRow src;
    }

    /** 機器明細Array（TMD_*）。total = TMD_TOTAL_NM */
    public static final class Meisai {
        long id; boolean existing; long iraiId; long koseiId; BigDecimal total;
        Mcm1002u1Form.KikimeisaiRow src;
    }

    /** 個体明細Array（TME_*） */
    public static final class Kotai {
        long id; boolean existing; long iraiId; long meisaiId; KotaimeisaiRow src;
    }

    public Selection buildSelection(Mcm1002u1Form screen1Form, int mitsumoriFlg) {
        Selection sel = new Selection();
        if (screen1Form == null || screen1Form.getKotaimeisaiRows() == null) {
            return sel;
        }
        boolean syusei = mitsumoriFlg == Mcm1002uConstants.SYUSEI;
        boolean fukusei = mitsumoriFlg == Mcm1002uConstants.FUKUSEI;
        long maxTma = 0, maxTmd = 0, maxTmc = 0, maxTme = 0;

        for (KotaimeisaiRow k : screen1Form.getKotaimeisaiRows()) {
            // チェックがONの場合、Arrayに格納
            if (!k.isChecked()) {
                continue;
            }

            // ---------- 個体明細Array格納 ----------
            boolean existsMitsumori = false;
            Kotai kt = new Kotai();
            kt.id = --maxTme;
            kt.src = k;
            // 修正の場合、既存のTM_KOTAIMEISAI_IDがあれば既存値を配列に格納する
            if (syusei && positive(k.getTmKotaimeisaiId())) {
                kt.id = k.getTmKotaimeisaiId().longValue();
                kt.existing = true;
            }
            sel.kotais.add(kt);

            // ---------- 取引先Array格納 ----------
            Tori tori = null;
            for (Tori t : sel.toris) {
                if (sameKey(t.src.getTorihikisakiId(), k.getTorihikisakiId())) {
                    tori = t;
                    // 既存の取引先見積依頼IDがある場合、依頼を保持
                    existsMitsumori = t.id > 0;
                    break;
                }
            }
            if (tori == null) {
                tori = new Tori();
                tori.id = --maxTma;
                tori.iraiNo = "";
                tori.src = k;
                // 修正／複製の場合、既存のTM_IRAI_IDがあれば、既存値を配列に格納する
                if ((syusei || fukusei)
                        && sameKey(k.getTorihikisakiId(), screen1Form.getExistingTorihikisakiId())
                        && positive(screen1Form.getExistingTmIraiId())) {
                    tori.id = screen1Form.getExistingTmIraiId().longValue();
                    tori.iraiNo = screen1Form.getExistingTmIraiNo();
                    tori.existing = true;
                    existsMitsumori = true;
                }
                sel.toris.add(tori);
            }
            kt.iraiId = tori.id;

            // ---------- 機器明細Array格納 ----------
            // ①同じ機器明細ID、取引先見積依頼IDが機器明細Arrayに存在するか確認
            Meisai meisai = null;
            for (Meisai m : sel.meisais) {
                if (sameId(m.src.getKikimeisaiId(), k.getKikimeisaiId()) && m.iraiId == kt.iraiId) {
                    m.total = m.total.add(nz(m.src.getSuryoNm()));
                    meisai = m;
                    break;
                }
            }
            if (meisai != null) {
                kt.meisaiId = meisai.id;
                continue;
            }
            // ①で該当しなかった場合、機器明細Arrayに追加する
            Mcm1002u1Form.KikimeisaiRow meisaiSrc = screen1Form.getKikimeisaiRows().stream()
                .filter(m -> sameId(m.getKikimeisaiId(), k.getKikimeisaiId()))
                .findFirst().orElse(null);
            if (meisaiSrc == null) {
                continue;
            }
            meisai = new Meisai();
            meisai.id = --maxTmd;
            meisai.src = meisaiSrc;
            meisai.iraiId = kt.iraiId;
            meisai.total = nz(meisaiSrc.getSuryoNm());
            // 修正の場合、「既存のTM_KIKIMEISAI_IDがある」且つ「既存の見積」の場合、既存値を格納する
            if (syusei && positive(meisaiSrc.getTmKikimeisaiId()) && existsMitsumori) {
                meisai.id = meisaiSrc.getTmKikimeisaiId().longValue();
                meisai.existing = true;
            }
            sel.meisais.add(meisai);
            kt.meisaiId = meisai.id;

            // ---------- 機器構成Array格納 ----------
            Kosei kosei = null;
            for (Kosei c : sel.koseis) {
                if (sameId(c.src.getKikikoseiId(), meisaiSrc.getKikikoseiId()) && c.iraiId == meisai.iraiId) {
                    kosei = c;
                    break;
                }
            }
            if (kosei == null) {
                Mcm1002u1Form.KikikoseiRow koseiSrc = screen1Form.getKikikoseiRows().stream()
                    .filter(c -> sameId(c.getKikikoseiId(), meisaiSrc.getKikikoseiId()))
                    .findFirst().orElse(null);
                if (koseiSrc != null) {
                    kosei = new Kosei();
                    kosei.id = --maxTmc;
                    kosei.src = koseiSrc;
                    kosei.iraiId = kt.iraiId;
                    // 修正の場合、既存のTM_KIKIKOSEI_IDがあり、既存の見積の場合、既存値を格納する
                    if (syusei && positive(koseiSrc.getTmKikikoseiId()) && existsMitsumori) {
                        kosei.id = koseiSrc.getTmKikikoseiId().longValue();
                        kosei.existing = true;
                    }
                    sel.koseis.add(kosei);
                }
            }
            if (kosei != null) {
                meisai.koseiId = kosei.id;
            }
        }
        return sel;
    }

    private static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }

    /** 取引先ID等の比較（元VB: ToKuhakuFromNull した値同士の比較。nullは空として扱う） */
    private static boolean sameKey(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return a == null && b == null;
        }
        return a.compareTo(b) == 0;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    // ================================================================
    // Screen1: 機器構成パターン取得（チェックフラグ付き）
    // 【変換元】Mcm1002u1DataSet - MCM_MA_KIKIKOSEITableAdapter.Fill
    //   元SQL: SELECT MAE.KIKIKOSEI_ID, ... NVL(TKV.TM_KIKIKOSEI_ID, 0),
    //          DECODE(NVL(TKV.TM_KIKIKOSEI_ID, 0), 0, 0, 1) AS CHECK_FLG
    //          FROM MCM_MA_KIKIKOSEI MAE LEFT JOIN (subquery) TKV ...
    // ================================================================
    @Transactional(readOnly = true)
    public List<Mcm1002u1Form.KikikoseiRow> loadKikikoseiWithCheckFlags(Long plantId, Long tmKeiyakujikanId) {
        log.info("loadKikikoseiWithCheckFlags: plantId={}, tmKeiyakujikanId={}", plantId, tmKeiyakujikanId);
        if (plantId == null) return new ArrayList<>();
        BigDecimal plant = BigDecimal.valueOf(plantId);
        BigDecimal keiyakujikan = tmKeiyakujikanId != null ? BigDecimal.valueOf(tmKeiyakujikanId) : null;
        return mcm1002uRepo.findKikikosei(plant, keiyakujikan);
    }

    // ================================================================
    // Screen1: 機器明細取得
    // 【変換元】MCM_MA_KIKIMEISAITableAdapter.Fill
    //   元SQL: SELECT MAF.KIKIMEISAI_ID, ... FROM MCM_MA_KIKIMEISAI MAF,
    //          MCM_MA_ATSUKAIKIKI MAH, MCM_MA_KIKIBUNRUI MAM ...
    // ================================================================
    @Transactional(readOnly = true)
    public List<Mcm1002u1Form.KikimeisaiRow> loadKikimeisai(Long plantId, Long tmKeiyakujikanId) {
        log.info("loadKikimeisai: plantId={}, tmKeiyakujikanId={}", plantId, tmKeiyakujikanId);
        if (plantId == null) return new ArrayList<>();
        BigDecimal keiyakujikan = tmKeiyakujikanId != null ? BigDecimal.valueOf(tmKeiyakujikanId) : null;
        return mcm1002uRepo.findKikimeisai(BigDecimal.valueOf(plantId), keiyakujikan);
    }

    // ================================================================
    // Screen1: 個体明細取得
    // 【変換元】MCM_MA_KIKIKOTAIMEISAITableAdapter.Fill
    //   元SQL: SELECT UVB.* FROM MCM_MA_KOTAIMEISAI_V UVB LEFT JOIN ...
    // ================================================================
    @Transactional(readOnly = true)
    public List<KotaimeisaiRow> loadKotaimeisai(Long plantId, Long tmKeiyakujikanId) {
        log.info("loadKotaimeisai: plantId={}, tmKeiyakujikanId={}", plantId, tmKeiyakujikanId);
        if (plantId == null) return new ArrayList<>();
        BigDecimal plant = BigDecimal.valueOf(plantId);
        BigDecimal keiyakujikan = tmKeiyakujikanId != null ? BigDecimal.valueOf(tmKeiyakujikanId) : null;
        return mcm1002uRepo.findKotaimeisai(plant, keiyakujikan);
    }

    // ================================================================
    // Screen2: Form構築
    // 【変換元】Mcm1002u2Screen_Load
    // 【不一致修正】@Transactionalが無いと、Repositoryから返却されたEntityの
    //   遅延ロードコレクション(keiyakujikanList等)にコントローラー側でアクセスした際、
    //   セッションが既に閉じているためLazyInitializationExceptionが発生する。
    // ================================================================
    @Transactional(readOnly = true)
    public Mcm1002u2Form buildScreen2Form(Mcm1002u1Form screen1Form,
                                           Mcm1002uDeliveryDto delivery) {
        // 登録後の再表示：VB版は登録済みのDataSetをそのまま表示し続けるため、DBの登録内容を表示する
        if (delivery != null && delivery.isSaved()) {
            return buildScreen2FormFromDb(delivery);
        }

        int mitsumoriFlg = delivery != null ? delivery.getMitsumoriFlg() : Mcm1002uConstants.SHINKI;
        Selection sel = buildSelection(screen1Form, mitsumoriFlg);
        Long tmKeiyakujikanId = delivery != null ? delivery.getTmKeiyakujikanId() : null;
        boolean hasSource = tmKeiyakujikanId != null && tmKeiyakujikanId > 0;
        boolean syusei = mitsumoriFlg == Mcm1002uConstants.SYUSEI;

        Mcm1002u2Form form = new Mcm1002u2Form();
        if (delivery != null) {
            form.setNonyusakiCd(delivery.getNonyusakiCd());
            form.setNonyusakiNk(delivery.getNonyusakiNk());
            form.setSupportId(delivery.getSupportId());
            form.setPlantNk(delivery.getPlantNk());
        }

        // ---------- 見積情報 ----------
        // 元VB: 取引先見積契約時間IDがあれば MCM_TM_MITSUMORI を検索し、
        //   「見積テーブル削除設定」で取引先Arrayに存在しない見積行を削除する（修正・複製共通）。
        //   複製時は残った行を新規行（依頼NO空・回答期日なし）に置き換える。
        java.util.Set<Long> toriIds = sel.toris.stream().map(t -> t.id).collect(Collectors.toSet());
        if (hasSource) {
            for (McmTmMitsumoriEntity e : mitsumoriRepo.findByKeiyakujikanId(tmKeiyakujikanId)) {
                if (!toriIds.contains(e.getTmIraiId())) {
                    continue;
                }
                MitsumoriRow row = toMitsumoriRow(e, tmKeiyakujikanId);
                row.setIraiKey(String.valueOf(e.getTmIraiId()));
                if (mitsumoriFlg == Mcm1002uConstants.FUKUSEI) {
                    row.setTmIraiId(null);
                    row.setTmIraiNo("");
                    row.setKaitokizitsuDt(null);
                }
                form.getMitsumoriRows().add(row);
            }
        }
        // 元VB: 見積テーブル追加設定（取引先Arrayの TMA_TM_IRAI_ID2 = 0 の行のみ追加）
        for (Tori t : sel.toris) {
            if (t.existing) {
                continue;
            }
            MitsumoriRow row = newMitsumoriRow(t.src, screen1Form);
            row.setIraiKey(String.valueOf(t.id));
            form.getMitsumoriRows().add(row);
        }

        // ---------- 機器構成パターン・機器構成明細 ----------
        // 元VB: 修正時のみ既存の機器構成・機器明細を検索し、配列に存在しない行を削除、
        //   残った機器明細の数量を TMD_TOTAL_NM に置き換える。その後、配列の新規行（*_ID2 = 0）を追加する。
        Map<Long, Meisai> meisaiById = new LinkedHashMap<>();
        sel.meisais.forEach(m -> meisaiById.put(m.id, m));
        java.util.Set<Long> koseiIds = sel.koseis.stream().map(c -> c.id).collect(Collectors.toSet());
        List<Mcm1002u2Form.KikimeisaiRow> existingMeisaiRows = new ArrayList<>();
        if (syusei && hasSource) {
            for (McmTmKikikoseiEntity ke : kikikoseiRepo.findByKeiyakujikanId(tmKeiyakujikanId)) {
                if (!koseiIds.contains(ke.getTmKikikoseiId())) {
                    continue;
                }
                Mcm1002u2Form.KikikoseiRow kr = new Mcm1002u2Form.KikikoseiRow();
                kr.setKikikoseiId(ke.getKikikoseiId());
                kr.setKikikoseiNk(ke.getKikikoseiNk());
                kr.setTehaiseiban(ke.getTehaiseiban());
                kr.setIraiKey(ke.getMitsumori() != null ? String.valueOf(ke.getMitsumori().getTmIraiId()) : null);
                kr.setKoseiKey(String.valueOf(ke.getTmKikikoseiId()));
                form.getKikikoseiRows().add(kr);
                for (McmTmKikimeisaiEntity me : kikimeisaiRepo
                        .findByKikikosei_TmKikikoseiIdOrderByHyojijun(ke.getTmKikikoseiId())) {
                    Meisai m = meisaiById.get(me.getTmKikimeisaiId());
                    if (m == null || !m.existing) {
                        continue;
                    }
                    Mcm1002u2Form.KikimeisaiRow mr = new Mcm1002u2Form.KikimeisaiRow();
                    mr.setKikikoseiId(ke.getKikikoseiId());
                    mr.setKoseiKey(String.valueOf(ke.getTmKikikoseiId()));
                    mr.setSeizomakerNk(me.getSeizomakerNk());
                    mr.setKikihinmeiNk(me.getKikihinmeiNk());
                    mr.setKikikatashiki(me.getKikikatashiki());
                    mr.setSuryoNm(m.total);
                    existingMeisaiRows.add(mr);
                }
            }
        }
        // 元VB: 機器構成テーブル追加設定（TMC_TM_KIKIKOSEI_ID2 = 0 の行のみ）
        for (Kosei c : sel.koseis) {
            if (c.existing) {
                continue;
            }
            Mcm1002u2Form.KikikoseiRow kr = new Mcm1002u2Form.KikikoseiRow();
            kr.setKikikoseiId(c.src.getKikikoseiId());
            kr.setKikikoseiNk(c.src.getKikikoseiNk());
            kr.setTehaiseiban(c.src.getTehaiseiban());
            kr.setIraiKey(String.valueOf(c.iraiId));
            kr.setKoseiKey(String.valueOf(c.id));
            form.getKikikoseiRows().add(kr);
        }
        form.getKikimeisaiRows().addAll(existingMeisaiRows);
        // 元VB: 機器明細テーブル追加設定（TMD_TM_KIKIMEISAI_ID2 = 0 の行のみ。数量 = TMD_TOTAL_NM）
        for (Meisai m : sel.meisais) {
            if (m.existing) {
                continue;
            }
            Mcm1002u2Form.KikimeisaiRow mr = new Mcm1002u2Form.KikimeisaiRow();
            mr.setKikikoseiId(m.src.getKikikoseiId());
            mr.setKoseiKey(String.valueOf(m.koseiId));
            mr.setSeizomakerNk(m.src.getSeizomakerNk());
            mr.setKikihinmeiNk(m.src.getKikihinmeiNk());
            mr.setKikikatashiki(m.src.getKikikatashiki());
            mr.setSuryoNm(m.total);
            form.getKikimeisaiRows().add(mr);
        }
        return form;
    }

    /**
     * 【VB準拠】選定変更フラグ（VB: changedFlg）を判定する。
     * 【変換元】Mcm1002u2Screen_Load()
     *   changedFlg = delivery.ShuseiFlg の後、次の場合に changedFlg = True とする。
     *   ・修正時：既存の個体明細・機器明細・機器構成のうち、画面1の配列に存在しない行がある（削除設定）
     *   ・既存の見積のうち、取引先配列に存在しない行がある（見積テーブル削除設定）
     *   ・複製の場合（複製処理）
     *   ・配列に新規行（*_ID2 = 0）がある（個体明細・機器明細・機器構成・見積テーブル追加設定）
     *   比較の仕方は buildScreen2Form() / applySelection() の削除設定・追加設定と同じ。
     */
    @Transactional(readOnly = true)
    public boolean isSelectionChanged(Mcm1002u1Form screen1Form, Mcm1002uDeliveryDto delivery) {
        if (delivery == null) {
            return false;
        }
        // 元VB: changedFlg = delivery.ShuseiFlg
        if (delivery.isShuseiFlg()) {
            return true;
        }
        int mitsumoriFlg = delivery.getMitsumoriFlg();
        Selection sel = buildSelection(screen1Form, mitsumoriFlg);
        Long tmKeiyakujikanId = delivery.getTmKeiyakujikanId();
        boolean hasSource = tmKeiyakujikanId != null && tmKeiyakujikanId > 0;

        if (hasSource) {
            if (mitsumoriFlg == Mcm1002uConstants.SYUSEI) {
                // 元VB: 個体明細・機器明細・機器構成テーブル削除設定（配列に存在しない既存行を削除 → changedFlg = True）
                java.util.Set<Long> koseiIds = sel.koseis.stream().map(c -> c.id).collect(Collectors.toSet());
                java.util.Set<Long> meisaiIds = sel.meisais.stream().map(m -> m.id).collect(Collectors.toSet());
                java.util.Set<Long> kotaiIds = sel.kotais.stream().map(k -> k.id).collect(Collectors.toSet());
                for (McmTmKikikoseiEntity ke : kikikoseiRepo.findByKeiyakujikanId(tmKeiyakujikanId)) {
                    if (!koseiIds.contains(ke.getTmKikikoseiId())) {
                        return true;
                    }
                    for (McmTmKikimeisaiEntity me : kikimeisaiRepo
                            .findByKikikosei_TmKikikoseiIdOrderByHyojijun(ke.getTmKikikoseiId())) {
                        if (!meisaiIds.contains(me.getTmKikimeisaiId())) {
                            return true;
                        }
                        for (McmTmKotaimeisaiEntity ko : me.getKotaimeisaiList()) {
                            if (!kotaiIds.contains(ko.getTmKotaimeisaiId())) {
                                return true;
                            }
                        }
                    }
                }
            }
            // 元VB: 見積テーブル削除設定（取引先配列に存在しない既存の見積を削除 → changedFlg = True）
            java.util.Set<Long> toriIds = sel.toris.stream().map(t -> t.id).collect(Collectors.toSet());
            for (McmTmMitsumoriEntity e : mitsumoriRepo.findByKeiyakujikanId(tmKeiyakujikanId)) {
                if (!toriIds.contains(e.getTmIraiId())) {
                    return true;
                }
            }
        }
        // 元VB: 複製処理（mitsumoriFlg = FUKUSEI → changedFlg = True）
        if (mitsumoriFlg == Mcm1002uConstants.FUKUSEI) {
            return true;
        }
        // 元VB: 各テーブル追加設定（配列の *_ID2 = 0 の行を追加 → changedFlg = True）
        return sel.kotais.stream().anyMatch(k -> !k.existing)
            || sel.meisais.stream().anyMatch(m -> !m.existing)
            || sel.koseis.stream().anyMatch(c -> !c.existing)
            || sel.toris.stream().anyMatch(t -> !t.existing);
    }

    /** 新規の見積行（元VB: Mcm1002u2Screen.vb 見積テーブル追加設定部） */
    private MitsumoriRow newMitsumoriRow(KotaimeisaiRow row, Mcm1002u1Form screen1Form) {
        MitsumoriRow mr = new MitsumoriRow();
        mr.setTorihikisakiId(row.getTorihikisakiId());
        mr.setTorihikisakiCd(row.getTorihikisakiCd());
        mr.setTorihikisakiNk(row.getTorihikisakiNk());
        // 元VB: torihikisaki(TMA_TORITEL_NO 等) は個体明細行（currentKotaiRow）由来
        mr.setToritelNo(row.getToritelNo());
        mr.setTorifaxNo(row.getTorifaxNo());
        mr.setTorijigyosyoNk(row.getTorijigyosyoNk());
        mr.setTorisyutantosyaNk(row.getTorisyutantosyaNk());
        mr.setToriassistantNk(row.getToriassistantNk());
        // 元VB: torihikisaki(TMA_NONYUSAKI_ID 等) は Screen1 の MCM_TM_MITSUMORI.Rows(0)（マスタ検索結果）由来
        mr.setNonyusakiId(screen1Form.getNonyusakiId());
        mr.setNonyusakiCd(screen1Form.getMitsumoriNonyusakiCd());
        mr.setNonyusakiNk(screen1Form.getMitsumoriNonyusakiNk());
        mr.setNonyusakijusyo1Nk(screen1Form.getNonyusakijusyo1Nk());
        mr.setNonyusakijusyo2Nk(screen1Form.getNonyusakijusyo2Nk());
        mr.setPlantId(screen1Form.getPlantId());
        mr.setSupportId(screen1Form.getMitsumoriSupportId());
        mr.setPlantNk(screen1Form.getMitsumoriPlantNk());
        mr.setNonyubusyoNk(screen1Form.getNonyubusyoNk());
        mr.setNonyutantosyaNk(screen1Form.getNonyutantosyaNk());
        mr.setNonyutelNo(screen1Form.getNonyutelNo());
        mr.setNonyufaxNo(screen1Form.getNonyufaxNo());
        // 元VB: H8 = 1 / H24 = 0 / YAKANTAIOUMU = 0 / TENKENUMU = 0 / TENKENKANOYOBI = 1 / HOSYUHOHO = "" / PACK_FLG = 0 / TENPO_FLG = 0
        mr.setH8(true);
        mr.setH24(false);
        mr.setTenkenkanoyobi("1");
        mr.setHosyuhoho("");
        return mr;
    }

    /** 既存の見積行（元VB: Mcm1002u2_MCM_TM_MITSUMORITableAdapter.xml の検索結果） */
    private MitsumoriRow toMitsumoriRow(McmTmMitsumoriEntity e, long selectedKeiyakujikanId) {
        MitsumoriRow row = new MitsumoriRow();
        row.setTmIraiId(e.getTmIraiId());
        row.setTmIraiNo(e.getTmIraiNo());
        row.setTorihikisakiId(e.getTorihikisakiId());
        row.setTorihikisakiCd(e.getTorihikisakiCd());
        row.setTorihikisakiNk(e.getTorihikisakiNk());
        row.setToritelNo(e.getToritelNo());
        row.setTorifaxNo(e.getTorifaxNo());
        row.setTorijigyosyoNk(e.getTorijigyosyoNk());
        row.setTorisyutantosyaNk(e.getTorisyutantosyaNk());
        row.setToriassistantNk(e.getToriassistantNk());
        row.setNonyusakiId(e.getNonyusakiId());
        row.setNonyusakiCd(e.getNonyusakiCd());
        row.setNonyusakiNk(e.getNonyusakiNk());
        row.setNonyusakijusyo1Nk(e.getNonyusakijusyo1Nk());
        row.setNonyusakijusyo2Nk(e.getNonyusakijusyo2Nk());
        row.setPlantId(e.getPlantId());
        row.setSupportId(e.getSupportId());
        row.setPlantNk(e.getPlantNk());
        row.setNonyubusyoNk(e.getNonyubusyoNk());
        row.setNonyutantosyaNk(e.getNonyutantosyaNk());
        row.setNonyutelNo(e.getNonyutelNo());
        row.setNonyufaxNo(e.getNonyufaxNo());
        if (e.getKaitokizitsuDt() != null) {
            row.setKaitokizitsuDt(e.getKaitokizitsuDt().toLocalDate().format(DateTimeFormatter.ofPattern("yyyy/MM/dd")));
        }
        // 元VB: H8/H24 は指定の取引先見積契約時間IDの KEIYAKUJIKANTAI（'8'/'24'）の有無
        row.setH8(e.getKeiyakujikanList().stream()
            .filter(k -> k.getTmKeiyakujikanId() != null && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId)
            .anyMatch(k -> Mcm1002uConstants.JIKAN_8.equals(k.getKeiyakujikantai())));
        row.setH24(e.getKeiyakujikanList().stream()
            .filter(k -> k.getTmKeiyakujikanId() != null && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId)
            .anyMatch(k -> Mcm1002uConstants.JIKAN_24.equals(k.getKeiyakujikantai())));
        row.setTenkenumu("1".equals(e.getTenkenumu()));
        row.setTenkenkanoyobi(e.getTenkenkanoyobi());
        row.setYakantaioumu("1".equals(e.getYakantaioumu()));
        row.setHosyuhoho(e.getHosyuhoho());
        row.setPackFlg(BigDecimal.ONE.equals(e.getPackFlg()));
        row.setTenpoFlg(BigDecimal.ONE.equals(e.getTenpoFlg()));
        return row;
    }

    /**
     * 登録後の再表示（DBの登録内容をそのまま表示する）
     * 【変換元】Mcm1002u2Screen.vb - afterUpdate()（登録後も登録済みのDataSetを表示し続ける）
     */
    private Mcm1002u2Form buildScreen2FormFromDb(Mcm1002uDeliveryDto delivery) {
        Mcm1002u2Form form = new Mcm1002u2Form();
        if (delivery != null) {
            form.setNonyusakiCd(delivery.getNonyusakiCd());
            form.setNonyusakiNk(delivery.getNonyusakiNk());
            form.setSupportId(delivery.getSupportId());
            form.setPlantNk(delivery.getPlantNk());
        }

        if (delivery != null && delivery.getTmKeiyakujikanId() != null
                && delivery.getTmKeiyakujikanId() > 0) {
            List<McmTmMitsumoriEntity> existing = new ArrayList<>(
                mitsumoriRepo.findByKeiyakujikanId(delivery.getTmKeiyakujikanId()));
            /*
             * 【不具合修正】元VB: 登録後（afterUpdate）は再検索せず、見積情報の DataSet（全行）を表示し続ける。
             *   従来は代表の契約時間ID（delivery.tmKeiyakujikanId）の見積だけを検索していたため、
             *   見積情報が複数行（取引先が複数）ある状態で登録すると、再表示で1行目しか表示されなかった。
             *   登録した全ての見積（delivery.savedTmIraiIds）を登録時の行順で表示する。
             */
            List<Long> savedIds = delivery.getSavedTmIraiIds();
            if (savedIds != null && !savedIds.isEmpty()) {
                List<McmTmMitsumoriEntity> ordered = new ArrayList<>();
                for (Long id : savedIds) {
                    McmTmMitsumoriEntity found = existing.stream()
                        .filter(m -> id.equals(m.getTmIraiId())).findFirst()
                        .orElseGet(() -> mitsumoriRepo.findById(id).orElse(null));
                    if (found != null && !ordered.contains(found)) ordered.add(found);
                }
                for (McmTmMitsumoriEntity m : existing) if (!ordered.contains(m)) ordered.add(m);
                existing = ordered;
            }
            for (McmTmMitsumoriEntity e : existing) {
                MitsumoriRow row = new MitsumoriRow();
                row.setIraiKey(String.valueOf(e.getTmIraiId()));
                row.setTmIraiId(e.getTmIraiId());
                row.setTmIraiNo(e.getTmIraiNo());
                row.setTorihikisakiId(e.getTorihikisakiId());
                row.setTorihikisakiCd(e.getTorihikisakiCd());
                row.setTorihikisakiNk(e.getTorihikisakiNk());
                row.setToritelNo(e.getToritelNo());
                row.setTorifaxNo(e.getTorifaxNo());
                row.setTorijigyosyoNk(e.getTorijigyosyoNk());
                row.setTorisyutantosyaNk(e.getTorisyutantosyaNk());
                row.setToriassistantNk(e.getToriassistantNk());
                row.setNonyusakiId(e.getNonyusakiId());
                row.setNonyusakiCd(e.getNonyusakiCd());
                row.setNonyusakiNk(e.getNonyusakiNk());
                row.setNonyusakijusyo1Nk(e.getNonyusakijusyo1Nk());
                row.setNonyusakijusyo2Nk(e.getNonyusakijusyo2Nk());
                row.setPlantId(e.getPlantId());
                row.setSupportId(e.getSupportId());
                row.setPlantNk(e.getPlantNk());
                row.setNonyubusyoNk(e.getNonyubusyoNk());
                row.setNonyutantosyaNk(e.getNonyutantosyaNk());
                row.setNonyutelNo(e.getNonyutelNo());
                row.setNonyufaxNo(e.getNonyufaxNo());
                // 【不一致修正】H8/H24はMCM_TM_MITSUMORIの実カラムではなく、
                //   MCM_TM_KEIYAKUJIKAN.KEIYAKUJIKANTAI('8'/'24')の行の存在有無から判定する。
                // 【不一致修正】元VB: Mcm1002u2_MCM_TM_MITSUMORITableAdapter.xml
                //   NVL((SELECT 1 FROM MCM_TM_KEIYAKUJIKAN S8
                //        WHERE S8.TM_KEIYAKUJIKAN_ID = TMB.TM_KEIYAKUJIKAN_ID
                //          AND S8.KEIYAKUJIKANTAI = '8'),0) H8 （24Hも同様）
                //   判定対象は遷移元で選択された取引先見積契約時間ID（TMB.TM_KEIYAKUJIKAN_ID）の
                //   行のみ。従来は見積に紐づく全契約時間行で判定しており、VBと結果が異なっていた。
                final long selectedKeiyakujikanId = delivery.getTmKeiyakujikanId();
                // 代表の契約時間IDを持たない見積（登録で一緒に作成した2行目以降）は、その見積の契約時間行から判定する
                final boolean ownsSelected = e.getKeiyakujikanList().stream()
                    .anyMatch(k -> k.getTmKeiyakujikanId() != null
                        && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId);
                boolean has8h = e.getKeiyakujikanList().stream()
                    .filter(k -> !ownsSelected || (k.getTmKeiyakujikanId() != null
                        && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId))
                    .anyMatch(k -> Mcm1002uConstants.JIKAN_8.equals(k.getKeiyakujikantai()));
                boolean has24h = e.getKeiyakujikanList().stream()
                    .filter(k -> !ownsSelected || (k.getTmKeiyakujikanId() != null
                        && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId))
                    .anyMatch(k -> Mcm1002uConstants.JIKAN_24.equals(k.getKeiyakujikantai()));
                row.setH8(has8h);
                row.setH24(has24h);
                row.setTenkenumu("1".equals(e.getTenkenumu()));
                row.setTenkenkanoyobi(e.getTenkenkanoyobi());
                row.setYakantaioumu("1".equals(e.getYakantaioumu()));
                row.setHosyuhoho(e.getHosyuhoho());
                row.setPackFlg(BigDecimal.ONE.equals(e.getPackFlg()));
                row.setTenpoFlg(BigDecimal.ONE.equals(e.getTenpoFlg()));

                if (e.getKaitokizitsuDt() != null) {
                    row.setKaitokizitsuDt(e.getKaitokizitsuDt().toLocalDate()
                        .format(DateTimeFormatter.ofPattern("yyyy/MM/dd")));
                }
                form.getMitsumoriRows().add(row);
            }

            // 機器構成パターン・機器構成明細（登録済みのDB内容）
            //   表示する全ての見積の機器構成を対象にする（代表の契約時間IDの見積に加え、2行目以降の見積の分も）
            List<McmTmKikikoseiEntity> koseiList = new ArrayList<>(kikikoseiRepo.findByKeiyakujikanId(delivery.getTmKeiyakujikanId()));
            java.util.Set<Object> koseiSeen = new java.util.HashSet<>();
            koseiList.forEach(k -> koseiSeen.add(k.getTmKikikoseiId()));
            for (McmTmMitsumoriEntity e : existing) {
                if (e.getKeiyakujikanList().isEmpty()) continue;
                Long kid = e.getKeiyakujikanList().get(0).getTmKeiyakujikanId().longValue();
                if (kid == delivery.getTmKeiyakujikanId().longValue()) continue;
                for (McmTmKikikoseiEntity ke : kikikoseiRepo.findByKeiyakujikanId(kid)) {
                    if (koseiSeen.add(ke.getTmKikikoseiId())) koseiList.add(ke);
                }
            }
            for (McmTmKikikoseiEntity ke : koseiList) {
                Mcm1002u2Form.KikikoseiRow kr = new Mcm1002u2Form.KikikoseiRow();
                kr.setKikikoseiId(ke.getKikikoseiId());
                kr.setKikikoseiNk(ke.getKikikoseiNk());
                kr.setTehaiseiban(ke.getTehaiseiban());
                kr.setIraiKey(ke.getMitsumori() != null ? String.valueOf(ke.getMitsumori().getTmIraiId()) : null);
                kr.setKoseiKey(String.valueOf(ke.getTmKikikoseiId()));
                form.getKikikoseiRows().add(kr);

                for (McmTmKikimeisaiEntity me : kikimeisaiRepo
                        .findByKikikosei_TmKikikoseiIdOrderByHyojijun(ke.getTmKikikoseiId())) {
                    Mcm1002u2Form.KikimeisaiRow mr = new Mcm1002u2Form.KikimeisaiRow();
                    mr.setKikikoseiId(ke.getKikikoseiId());
                    mr.setKoseiKey(String.valueOf(ke.getTmKikikoseiId()));
                    mr.setSeizomakerNk(me.getSeizomakerNk());
                    mr.setKikihinmeiNk(me.getKikihinmeiNk());
                    mr.setKikikatashiki(me.getKikikatashiki());
                    mr.setSuryoNm(me.getSuryoNm());
                    form.getKikimeisaiRows().add(mr);
                }
            }
        }
        return form;
    }

    // ================================================================
    // 【#471】期間情報複写あり時の8H/24H値の固定
    // 【変換元】Mcm1002u2Screen_Load()
    //   If Me.copyFlg Then
    //     KEIYAKUJIKANTAI8H_MITSUMORI_CheckBox.ReadOnly = True
    //     KEIYAKUJIKANTAI24H_MITSUMORI_CheckBox.ReadOnly = True
    //   Web版は画面側で非活性にするが、送信値の改ざんに備え、登録・依頼書発行時に
    //   画面表示時と同じ組み立て（buildScreen2Form）で得た値へ上書きする。
    //   copyFlg=false（通常新規・修正・複写なし複製・MCM1008U経由）の場合は何もしない。
    // ================================================================
    @Transactional(readOnly = true)
    public void restoreLockedJikantai(Mcm1002u2Form form,
                                      Mcm1002u1Form screen1Form,
                                      Mcm1002uDeliveryDto delivery) {
        if (form == null || delivery == null || !delivery.isCopyFlg()) {
            return;
        }
        List<MitsumoriRow> expectedRows = buildScreen2Form(screen1Form, delivery).getMitsumoriRows();
        List<MitsumoriRow> postedRows = form.getMitsumoriRows();
        for (int i = 0; i < postedRows.size(); i++) {
            MitsumoriRow posted = postedRows.get(i);
            MitsumoriRow expected = expectedRows.stream()
                .filter(r -> sameId(r.getTorihikisakiId(), posted.getTorihikisakiId()))
                .findFirst()
                .orElse(i < expectedRows.size() ? expectedRows.get(i) : null);
            if (expected == null) {
                continue;
            }
            posted.setH8(expected.isH8());
            posted.setH24(expected.isH24());
        }
    }

    // ================================================================
    // バリデーション: 8H / 24H チェック
    // 【変換元】updateMethod() 内の時間帯チェック
    //   元コード: If 8H=0 And 24H=0 → MSG_0024
    //            If 8H=1 And 24H=1 → MSG_0145
    // ================================================================
    public List<String> validate8H24H(Mcm1002u2Form form) {
        // 【差分一覧 通番1154・1165・1167・VB準拠】E のメッセージは表示の後に処理を止めるため、最初の誤りだけを返す。
        //   回答希望日は旧ではセルの確定（DataError → FWM_0006E）で確かめるため、時間帯より先に見る。
        for (MitsumoriRow row : form.getMitsumoriRows()) {
            if (!isVbDate(row.getKaitokizitsuDt())) {
                // FWM_0006「{0}は{1}の書式で入力してください。」に項目名と書式を入れた文（この画面の既存の文言）。
                //   messages.properties の FWM_0006E は別の文（排他制御エラー）のため使わない
                return List.of("回答希望日はYYYY/MM/DDの書式で入力してください。");
            }
        }
        for (MitsumoriRow row : form.getMitsumoriRows()) {
            if (!row.isH8() && !row.isH24()) {
                return List.of("保守契約時間帯を選択してください。");
            }
            if (row.isH8() && row.isH24()) {
                return List.of(messageSource.getMessage("MSG_0145E", null, Locale.JAPANESE));
            }
        }
        return new ArrayList<>();
    }

    /** 【通番1165・1167】回答希望日として読めるか（空は可） */
    private static boolean isVbDate(String raw) {
        try {
            parseVbDate(raw);
            return true;
        } catch (java.time.DateTimeException e) {
            return false;
        }
    }

    /**
     * 【差分一覧 通番1165・1167・VB準拠】回答希望日を旧（ja-JP の DateTime への変換）と同じ規則で読む。
     *   画面の parseVbDate（step2.html）と同じ規則：区切りは / - .、和暦（M・T・S・H・R）、2桁の年（49 までが 20xx）、
     *   年の省略（今年）、年と月だけ（1日）、時刻付き、前後の空白（半角・全角）を受け付ける。
     *   空白だけ・数字だけ（20100401）・全角の数字・ありえない日付・1753 年より前（SQL Server の datetime に入らない）は誤り。
     * @return 空（null・""）なら null
     * @throws java.time.DateTimeException 読めない場合
     */
    static LocalDateTime parseVbDate(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String v = raw.replaceAll("^[\\s\u3000]+|[\\s\u3000]+$", "");
        if (v.isEmpty()) throw new java.time.DateTimeException("blank");
        int hh = 0, mi = 0, ss = 0;
        java.util.regex.Matcher tm = java.util.regex.Pattern.compile("^(.*?)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$").matcher(v);
        if (tm.matches()) {
            v = tm.group(1);
            hh = Integer.parseInt(tm.group(2));
            mi = Integer.parseInt(tm.group(3));
            ss = tm.group(4) != null ? Integer.parseInt(tm.group(4)) : 0;
        }
        int y, m, d;
        java.util.regex.Matcher mm;
        if ((mm = java.util.regex.Pattern.compile("^([MTSHRmtshr])(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{1,2})$").matcher(v)).matches()) {
            int base = switch (Character.toUpperCase(mm.group(1).charAt(0))) {
                case 'M' -> 1867; case 'T' -> 1911; case 'S' -> 1925; case 'H' -> 1988; default -> 2018;
            };
            y = base + Integer.parseInt(mm.group(2));
            m = Integer.parseInt(mm.group(3));
            d = Integer.parseInt(mm.group(4));
        } else if ((mm = java.util.regex.Pattern.compile("^(\\d{1,4})[/.\\-](\\d{1,2})[/.\\-](\\d{1,2})$").matcher(v)).matches()) {
            y = Integer.parseInt(mm.group(1));
            if (mm.group(1).length() <= 2) y += (y < 50 ? 2000 : 1900);
            m = Integer.parseInt(mm.group(2));
            d = Integer.parseInt(mm.group(3));
        } else if ((mm = java.util.regex.Pattern.compile("^(\\d{4})[/.\\-](\\d{1,2})$").matcher(v)).matches()) {
            y = Integer.parseInt(mm.group(1));
            m = Integer.parseInt(mm.group(2));
            d = 1;
        } else if ((mm = java.util.regex.Pattern.compile("^(\\d{1,2})[/.\\-](\\d{1,2})$").matcher(v)).matches()) {
            y = java.time.LocalDate.now().getYear();
            m = Integer.parseInt(mm.group(1));
            d = Integer.parseInt(mm.group(2));
        } else {
            throw new java.time.DateTimeException("format");
        }
        if (y < 1753) throw new java.time.DateTimeException("year");
        return LocalDateTime.of(y, m, d, hh, mi, ss);   // ありえない日付・時刻は DateTimeException
    }

    /**
     * 日付文字列(YYYY/MM/DD)の書式チェック
     * 【変換元】Mcm0013uService.dateError() 準拠
     */
    private static String dateError(String label, String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        if (!value.matches("\\d{4}/\\d{2}/\\d{2}")) {
            return label + "はYYYY/MM/DDの書式で入力してください。";
        }
        try {
            java.time.LocalDate.parse(value, DateTimeFormatter.ofPattern("yyyy/MM/dd"));
        } catch (java.time.DateTimeException e) {
            return label + "はYYYY/MM/DDの書式で入力してください。";
        }
        return null;
    }

    // ================================================================
    // 登録処理（メイン）
    // 【変換元】Mcm1002u2Screen.updateMethod()
    //   元コード: 約300行の巨大メソッド
    //   ・契約時間の削除/追加
    //   ・ID採番（MAX+1）→ JPA IDENTITYで自動化
    //   ・親子ID付替え → Cascadeで自動化
    //   ・状態変更（依頼書発行時）
    // ================================================================
    /**
     * 【差分一覧 通番55・VB準拠】登録。番号（ID）が重なったら FWM_0020E で止めて、すべて取り消す。
     *   VB版は DataMax の SQL で各表の最大値を読み（ロックなし）、メモリで足して ID を振る。2人が同時に登録して
     *   同じ番号になると、後の INSERT が一意制約違反になり、FWM_0020E ですべて取り消す。
     *   従来の Web版は、ID を入れた Entity を save()（merge）していたため、その ID の行がほかの人の登録で既にあると
     *   INSERT ではなく UPDATE になり、ほかの人の見積と子の行を上書き・削除していた。
     *   新しく作る行は必ず INSERT（persist）にし、重なりは一意制約違反（または既にある行の検知）として FWM_0020E にする。
     */
    @Transactional
    public Long saveAll(Mcm1002u2Form form,
                        Mcm1002u1Form screen1Form,
                        Mcm1002uDeliveryDto delivery,
                        String loginUser,
                        String loginUserName,
                        String loginJigyosyoNk,
                        boolean printFlg) {
        try {
            Long result = saveAllInner(form, screen1Form, delivery, loginUser, loginUserName, loginJigyosyoNk, printFlg);
            // 重なりをここで検知するため、確定（コミット）の前に DB へ送る
            entityManager.flush();
            return result;
        } catch (RuntimeException e) {
            if (isDuplicateKey(e)) {
                log.warn("MCM1002U 登録 ID の重複: {}", e.toString());
                throw new com.daifuku.mcm.exception.ExclusiveControlException(
                    messageSource.getMessage("FWM_0020E", null, "データの重複が発生しました。再度登録してください。", Locale.JAPANESE));
            }
            throw e;
        }
    }

    /** 【差分一覧 通番55】主キー・一意制約の重なり（SQL Server 2627・2601）か、既にある行を新しく作ろうとした例外か */
    private static boolean isDuplicateKey(Throwable e) {
        for (Throwable t = e; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof jakarta.persistence.EntityExistsException
                    || t instanceof org.hibernate.PersistentObjectException
                    || t instanceof org.hibernate.NonUniqueObjectException) {
                return true;
            }
            if (t instanceof java.sql.SQLException sql
                    && (sql.getErrorCode() == 2627 || sql.getErrorCode() == 2601)) {
                return true;
            }
        }
        return false;
    }

    private Long saveAllInner(Mcm1002u2Form form,
                        Mcm1002u1Form screen1Form,
                        Mcm1002uDeliveryDto delivery,
                        String loginUser,
                        String loginUserName,
                        String loginJigyosyoNk,
                        boolean printFlg) {

        int mitsumoriFlg = delivery != null ? delivery.getMitsumoriFlg() : Mcm1002uConstants.SHINKI;
        String jotai = delivery != null ? delivery.getJotai() : null;
        // 【VB準拠】新規（状態なし）は「作成中」として扱う（元VB: Mcm1002u1Screen_Load：IsNull(jotai) なら JOTAI_SAKUSEICHU_NK）。
        //   従来は状態なしのまま判定していたため、新規で依頼書発行しても契約時間の状態が「作成中」→「依頼」にならず、
        //   MCM1003U の一覧で「作成中」のままになっていた（VB: updateMethod の printFlg And jotai = 作成中 → changeJotai）
        if (jotai == null || jotai.isBlank()) {
            jotai = Mcm1002uConstants.JOTAI_SAKUSEICHU_NK;
        }
        LocalDateTime now = LocalDateTime.now();
        // 【VB準拠】画面2表示時の LASTUPDATE_DT（VB: Load 時に Fill した DataSet の Original 値）
        Map<String, String> lockVersions = delivery != null ? delivery.getLockVersions() : null;

        // 修正モードの状態チェック
        // ※ VB版も画面遷移時の連携値（delivery.Jotai）で判定しており、DB を読み直さない（VB準拠のため変更しない）。
        if (mitsumoriFlg == Mcm1002uConstants.SYUSEI) {
            if (Mcm1002uConstants.JOTAI_KAIYAKU_NK.equals(jotai)
                || Mcm1002uConstants.JOTAI_KEIYAKU_NK.equals(jotai)
                || Mcm1002uConstants.JOTAI_HAKI_NK.equals(jotai)) {
                throw new IllegalStateException(
                    "状態が「" + jotai + "」のため登録できません");
            }
        }

        // 【不一致修正】VB版はTM_IRAI_ID/TM_KIKIKOSEI_ID/TM_KIKIMEISAI_ID/
        //   TM_KOTAIMEISAI_ID/TM_KEIYAKUJIKAN_IDをDBの自動採番(IDENTITY)に
        //   任せず、アプリ側でMAX(該当列)+1を計算して明示的にセットしていた
        //   (Mcm1002u2Screen.vb updateMethod()の新規ID採番部)。
        //   このトランザクション内で複数件新規作成される可能性があるため、
        //   採番済みIDが重複しないようAtomicLongで1件ずつインクリメントする。
        BigDecimal maxKeiyakujikanId = keiyakujikanRepo.findMaxKeiyakujikanId();
        IdAllocator idAllocator = new IdAllocator(
            mitsumoriRepo.findMaxIraiId(),
            kikikoseiRepo.findMaxKikikoseiId(),
            kikimeisaiRepo.findMaxKikimeisaiId(),
            kotaimeisaiRepo.findMaxKotaimeisaiId(),
            maxKeiyakujikanId != null ? maxKeiyakujikanId.longValue() : 0L);

        // 登録後、呼び出し元(Controller)がdelivery.tmKeiyakujikanIdを更新して
        // 次回表示を修正モードへ切り替えるための代表ID（複数見積依頼行がある場合は先頭のもの）
        Long resultKeiyakujikanId = delivery != null ? delivery.getTmKeiyakujikanId() : null;
        if (resultKeiyakujikanId != null && resultKeiyakujikanId <= 0) {
            resultKeiyakujikanId = null;
        }
        // 【#471不一致修正】複製時のdelivery.tmKeiyakujikanIdは複製元のIDのため、
        //   これを返すと登録後の再表示（修正モード）で複製元の見積が表示されてしまう。
        //   複製時は今回新規作成した契約時間IDを返す。
        if (mitsumoriFlg == Mcm1002uConstants.FUKUSEI) {
            resultKeiyakujikanId = null;
        }

        /*
         * 【不一致修正】元VB: Mcm1002u1Screen.vb NextButton_Click() で組み立てた配列
         *   （取引先・機器構成・機器明細・個体明細）を基に、Mcm1002u2Screen_Load() で
         *   削除設定・追加設定を行い、updateMethod() で一括登録する。
         *   Web版は登録時に Screen1 の選択内容から同じ配列（Selection）を組み立て直して反映する。
         *   登録後の再登録（delivery.saved）は、VB版と同様に配列の再反映は行わず、
         *   見積行の項目と契約時間帯のみを更新する。
         */
        boolean saved = delivery != null && delivery.isSaved();
        Selection sel = (!saved && screen1Form != null) ? buildSelection(screen1Form, mitsumoriFlg) : null;
        Long sourceKeiyakujikanId = delivery != null ? delivery.getTmKeiyakujikanId() : null;
        Map<Long, McmTmKikikoseiEntity> koseiById = new java.util.HashMap<>();
        Map<Long, McmTmKikimeisaiEntity> meisaiById = new java.util.HashMap<>();

        // 元VB: 見積テーブル削除設定（修正時、取引先Arrayに存在しない既存の見積を削除する）
        //   複製時は複製元を削除しない（VB版も見積DataTableをClearして新規行に置き換えるのみ）。
        if (sel != null && mitsumoriFlg == Mcm1002uConstants.SYUSEI
                && sourceKeiyakujikanId != null && sourceKeiyakujikanId > 0) {
            java.util.Set<Long> toriIds = sel.toris.stream().map(t -> t.id).collect(Collectors.toSet());
            for (McmTmMitsumoriEntity e : mitsumoriRepo.findByKeiyakujikanId(sourceKeiyakujikanId)) {
                if (!toriIds.contains(e.getTmIraiId())) {
                    // 【VB準拠】DELETE の WHERE Original_LASTUPDATE_DT 相当（子テーブルも Cascade で削除される）
                    verifyMitsumoriTree(lockVersions, e);
                    mitsumoriRepo.delete(e);
                }
            }
        }

        // 【通番3・VB準拠】複製元の見積の依頼事業所（TM_IRAI_ID → IRAIJIGYOSYO_NK）。
        //   元VB: Mcm1002u2Screen_Load() の複製処理は複製元の見積行をそのままコピーするため、
        //   複製した行の IRAIJIGYOSYO_NK は複製元の値になる。画面（hidden）から送られた値は使わず、
        //   DB の複製元の値を使う（画面行の iraiKey が複製元の TM_IRAI_ID）。
        Map<Long, String> copySourceJigyosyoNk = new java.util.HashMap<>();
        // 【差分一覧 通番1139（通番79関連）】複製元の見積行（新しい行の納入先・プラント・取引先の値の元）
        Map<Long, McmTmMitsumoriEntity> copySourceRows = new java.util.HashMap<>();
        if (mitsumoriFlg == Mcm1002uConstants.FUKUSEI
                && sourceKeiyakujikanId != null && sourceKeiyakujikanId > 0) {
            for (McmTmMitsumoriEntity e : mitsumoriRepo.findByKeiyakujikanId(sourceKeiyakujikanId)) {
                copySourceJigyosyoNk.put(e.getTmIraiId(), e.getIraijigyosyoNk());
                copySourceRows.put(e.getTmIraiId(), e);
            }
        }

        // 見積行ごとに処理
        for (MitsumoriRow row : form.getMitsumoriRows()) {
            McmTmMitsumoriEntity mitsumori;
            boolean existingMitsumori = row.getTmIraiId() != null && row.getTmIraiId() > 0;

            if (existingMitsumori) {
                // 既存データ更新
                // 【VB準拠】UPDATE の WHERE Original_LASTUPDATE_DT 相当（既存の見積行は常に更新するため必ず判定する）。
                //   他の実施者が削除済みの場合も、VB版（更新0件 → DBConcurrencyException）と同じく FWM_0009E とする。
                verifyLock(lockVersions, LOCK_MITSUMORI, row.getTmIraiId());
                mitsumori = mitsumoriRepo.findById(row.getTmIraiId())
                    .orElseThrow(() -> new RuntimeException("見積データが見つかりません: " + row.getTmIraiId()));
            } else {
                // 新規作成
                mitsumori = new McmTmMitsumoriEntity();
                mitsumori.setTmIraiId(idAllocator.nextIraiId());
                mitsumori.setTmIraiNo(generateIraiNo());
                mitsumori.setCreatedDt(now);
                mitsumori.setCreatedBy(loginUser);
                // 【差分一覧 通番1175・VB準拠】見積日は画面2を開いた日時（VB: Load の GetSystemDate）。無ければ登録した日時
                mitsumori.setMitsumoriDt(delivery != null && delivery.getScreen2OpenedAt() != null
                    ? delivery.getScreen2OpenedAt() : now);
                // 【不一致修正】元VB: Mcm1002u2Screen.vb mitsumoriRow.IRAITANTOSYA = CPSettingInfo.GetUserInfo.UserName
                //   依頼担当者はログインユーザーの氏名を登録する（従来はユーザーIDを登録しており、
                //   MCM1003U/MCM1004U等で依頼担当者が氏名コードで表示されていた）。
                mitsumori.setIraitantosya(loginUserName);
                // 【不一致修正】元VB: Mcm1002u2Screen.vb
                //   新規行: mitsumoriNewRow.IRAIJIGYOSYO_NK = CPSettingInfo.GetUserInfo.JigyosyoName
                //   複製行: 複製元の見積行をコピーするため複製元の IRAIJIGYOSYO_NK を引き継ぐ
                //   従来は設定しておらず、Web版で新規作成・複製した見積の依頼事業所がNULLになり、
                //   MCM1004U等で空欄表示されていた。
                // 【通番3・VB準拠】依頼事業所は画面に表示されない項目（VB: 画面コントロールなし）のため、
                //   画面（hidden）から送られた値は使わずサーバー側で決める。
                //   従来は hidden の値が null でなければそれを使っていたため、新規行で空文字が送られると
                //   ログインユーザーの事業所名ではなく空文字が登録されていた。
                Long copySourceIraiId = parseIraiKey(row);
                if (copySourceIraiId != null && copySourceJigyosyoNk.containsKey(copySourceIraiId)) {
                    // 複製行：複製元の値を引き継ぐ
                    mitsumori.setIraijigyosyoNk(copySourceJigyosyoNk.get(copySourceIraiId));
                } else {
                    // 新規行：ログインユーザーの事業所名（VB: CPSettingInfo.GetUserInfo.JigyosyoName）
                    mitsumori.setIraijigyosyoNk(loginJigyosyoNk);
                }

                /*
                 * 【不一致修正】元VB: Mcm1002u2Screen.vb updateMethod() 見積テーブル追加設定部
                 *   mitsumoriNewRow.NONYUSAKI_ID/NONYUSAKI_CD/NONYUSAKI_NK/NONYUSAKIJUSYO1_NK/
                 *   NONYUSAKIJUSYO2_NK/PLANT_ID/SUPPORT_ID/PLANT_NK/NONYUBUSYO_NK/
                 *   NONYUTANTOSYA_NK/NONYUTEL_NO/NONYUFAX_NO/TORIHIKISAKI_ID/TORIHIKISAKI_CD/
                 *   TORIHIKISAKI_NK/TORITEL_NO/TORIFAX_NO/TORIJIGYOSYO_NK/TORISYUTANTOSYA_NK/
                 *   TORIASSISTANT_NKを新規行に設定していたが、Web版では従来これらが
                 *   一切setされておらずNULLで登録されていた（PLANT_ID等がNULLになる不具合の
                 *   直接原因。行削除ボタンでも同様の欠落があったため今回まとめて追加）。
                 * 【差分一覧 通番1139（通番79関連）】これらは画面に入力欄がない項目（VB: 画面1の配列・複製元の見積行の値）のため、
                 *   画面（hidden）から送られた値は使わず、サーバー側の値（画面1の選択内容・複製元の見積行）で決める。
                 *   元が特定できない新しい行は、画面2の表示で作っていない行のため登録しない。
                 */
                MitsumoriRow source = resolveNewRowSource(row, sel, screen1Form, copySourceRows, sourceKeiyakujikanId);
                if (source == null) {
                    log.warn("MCM1002U 登録 元の分からない新しい見積行: iraiKey={}", row.getIraiKey());
                    throw new IllegalStateException("登録する見積の行を特定できません。画面を開き直してください。");
                }
                mitsumori.setNonyusakiId(source.getNonyusakiId());
                mitsumori.setNonyusakiCd(source.getNonyusakiCd());
                mitsumori.setNonyusakiNk(source.getNonyusakiNk());
                mitsumori.setNonyusakijusyo1Nk(source.getNonyusakijusyo1Nk());
                mitsumori.setNonyusakijusyo2Nk(source.getNonyusakijusyo2Nk());
                mitsumori.setPlantId(source.getPlantId());
                mitsumori.setSupportId(source.getSupportId());
                mitsumori.setPlantNk(source.getPlantNk());
                mitsumori.setNonyubusyoNk(source.getNonyubusyoNk());
                mitsumori.setNonyutantosyaNk(source.getNonyutantosyaNk());
                mitsumori.setNonyutelNo(source.getNonyutelNo());
                mitsumori.setNonyufaxNo(source.getNonyufaxNo());
                mitsumori.setTorihikisakiId(source.getTorihikisakiId());
                mitsumori.setTorihikisakiCd(source.getTorihikisakiCd());
                mitsumori.setTorihikisakiNk(source.getTorihikisakiNk());
                mitsumori.setToritelNo(source.getToritelNo());
                mitsumori.setTorifaxNo(source.getTorifaxNo());
                mitsumori.setTorijigyosyoNk(source.getTorijigyosyoNk());
                mitsumori.setTorisyutantosyaNk(source.getTorisyutantosyaNk());
                mitsumori.setToriassistantNk(source.getToriassistantNk());
            }

            // 【#373不一致修正】新規作成した見積依頼の採番済みTM_IRAI_IDを画面Form側にも
            //   反映する。saveAll()実行前はrow.tmIraiIdがnullのままのため、依頼書発行時の
            //   Excel帳票データ組み立て（buildIraisyoDelivery）が対象を特定できなかった。
            row.setTmIraiId(mitsumori.getTmIraiId());

            // Form → Entity マッピング
            // 【不一致修正】H8/H24はMCM_TM_MITSUMORIの実カラムではないため、
            //   Entityへの直接setterは行わない。永続化はsyncKeiyakujikan()が
            //   MCM_TM_KEIYAKUJIKANへの行追加/削除として行う。
            /*
             * 【差分一覧 通番1180・VB準拠】既にある見積の行は、画面の値が DB と違うときだけ書く（更新日時・更新者も変えない）。
             *   VB版の TableAdapter は変わった行だけを UPDATE する。従来は変更の有無によらず毎回書いていたため、
             *   見ただけ・依頼書を出しただけでも更新日時・更新者が変わり、NULL の点検有無・夜間対応が 0 に、
             *   回答希望日の時刻が 0 時になっていた。比べるときは NULL と 0（チェックなし）を同じとみなす。
             */
            // 【差分一覧 通番1165・1167】回答希望日は旧と同じ規則で読む（時刻付きなら時刻も保存する）
            LocalDateTime postedKaito = isVbDate(row.getKaitokizitsuDt()) ? parseVbDate(row.getKaitokizitsuDt()) : null;
            boolean postedHasTime = row.getKaitokizitsuDt() != null && row.getKaitokizitsuDt().contains(":");
            boolean rowChanged = !existingMitsumori
                || !"1".equals(mitsumori.getTenkenumu()) == row.isTenkenumu()
                || !java.util.Objects.equals(nzStr(mitsumori.getTenkenkanoyobi()), nzStr(row.getTenkenkanoyobi()))
                || !"1".equals(mitsumori.getYakantaioumu()) == row.isYakantaioumu()
                || !java.util.Objects.equals(nzStr(mitsumori.getHosyuhoho()), nzStr(row.getHosyuhoho()))
                || !BigDecimal.ONE.equals(mitsumori.getPackFlg()) == row.isPackFlg()
                || !BigDecimal.ONE.equals(mitsumori.getTenpoFlg()) == row.isTenpoFlg()
                || (postedHasTime ? !java.util.Objects.equals(mitsumori.getKaitokizitsuDt(), postedKaito)
                                  : !sameDay(mitsumori.getKaitokizitsuDt(), postedKaito));
            if (rowChanged) {
                mitsumori.setTenkenumu(row.isTenkenumu() ? "1" : "0");
                mitsumori.setTenkenkanoyobi(row.getTenkenkanoyobi());
                mitsumori.setYakantaioumu(row.isYakantaioumu() ? "1" : "0");
                mitsumori.setHosyuhoho(row.getHosyuhoho());
                mitsumori.setPackFlg(row.isPackFlg() ? BigDecimal.ONE : BigDecimal.ZERO);
                mitsumori.setTenpoFlg(row.isTenpoFlg() ? BigDecimal.ONE : BigDecimal.ZERO);
                // 【#373不一致修正】回答希望日(KAITOKIZITSU_DT)がこれまでEntityへ反映されておらず、
                //   常にNULLで保存されていた（依頼書発行のExcel帳票ヘッダに反映されない不具合の
                //   一因でもあるため合わせて修正）。画面の文字列(yyyy/MM/dd)をLocalDateTimeへ変換する。
                mitsumori.setKaitokizitsuDt(postedKaito);
                mitsumori.setLastupdateDt(now);
                mitsumori.setLastupdateBy(loginUser);
            }

            // -----------------------------------------------
            // 契約時間帯の同期（8H / 24H）
            // 【変換元】updateMethod() 内の契約時間DataTable削除/追加
            // -----------------------------------------------
            // 【差分一覧 通番56】開いた契約時間（受け渡しの契約時間ID）を持つ見積は、その1行だけを対象にする
            final Long openedK = sourceKeiyakujikanId != null && sourceKeiyakujikanId > 0 ? sourceKeiyakujikanId : null;
            boolean ownsOpened = existingMitsumori && openedK != null && mitsumori.getKeiyakujikanList().stream()
                .anyMatch(k -> k.getTmKeiyakujikanId() != null && k.getTmKeiyakujikanId().longValue() == openedK.longValue());
            Long keptK = syncKeiyakujikan(mitsumori, row, now, loginUser, printFlg, jotai, idAllocator, lockVersions, openedK);
            // 開いた契約時間を消して別の時間帯を作った（8H→24H 等）ときは、以後の再表示・再登録を作った行で行う
            if (ownsOpened && keptK != null && resultKeiyakujikanId != null
                    && resultKeiyakujikanId.longValue() == openedK.longValue()) {
                resultKeiyakujikanId = keptK;
            }

            // -----------------------------------------------
            // 機器構成・機器明細・個体明細の保存
            // 【変換元】Mcm1002u2Screen.vb - Mcm1002u2Screen_Load()（配列による削除設定・追加設定）
            //         Mcm1002u2Screen.vb - updateMethod()（新規ID採番→親子ID付替え→一括保存）
            //   既存行は配列に存在しないものだけ削除し、新規行（*_ID2 = 0）だけを追加する。
            // -----------------------------------------------
            if (sel != null) {
                Long iraiKey = parseIraiKey(row);
                if (iraiKey != null) {
                    applySelection(mitsumori, iraiKey, sel, existingMitsumori,
                        koseiById, meisaiById, now, loginUser, idAllocator, lockVersions);
                }
            }

            // 保存（Cascade で子テーブルも一括保存）
            // 【差分一覧 通番55】新しく作る見積は persist（必ず INSERT）。既にある見積はこのトランザクションで読んだ
            //   管理中の Entity のため save（merge）しない（merge は新しく足した子の行を、同じ ID の他人の行への UPDATE にしてしまう）。
            //   足した子の行は、確定時に Cascade の persist で INSERT される。
            if (!existingMitsumori) {
                entityManager.persist(mitsumori);
            }

            // 【不一致修正】元VB: afterUpdate() でmitsumoriFlgを「修正」に変更し、
            //   以後は登録済みの契約時間IDを用いて画面を再表示する。
            //   Web版では呼び出し元(Controller)がdelivery.tmKeiyakujikanIdを
            //   更新して次回表示を修正モードに切り替えるため、代表となる
            //   契約時間IDをここで収集して返す。
            if (resultKeiyakujikanId == null && !mitsumori.getKeiyakujikanList().isEmpty()) {
                resultKeiyakujikanId = mitsumori.getKeiyakujikanList().get(0).getTmKeiyakujikanId().longValue();
            }
        }

        // 元VB: If Me.copyFlg Then 取引先見積期間・単価・点検を複写して登録する（複製時のみ）
        if (sel != null && mitsumoriFlg == Mcm1002uConstants.FUKUSEI && delivery.isCopyFlg()
                && sourceKeiyakujikanId != null && sourceKeiyakujikanId > 0) {
            // JPAで登録した機器構成・機器明細のIDをJDBCのINSERTから参照するため、先に反映する
            mitsumoriRepo.flush();
            copyKikanTankaTenken(sourceKeiyakujikanId, idAllocator.lastKeiyakujikanId(),
                sel, koseiById, meisaiById, now, loginUser);
        }
        return resultKeiyakujikanId;
    }

    /**
     * 【差分一覧 通番1139（通番79関連）】新しい見積行の納入先・プラント・取引先の値の元（サーバー側の値）。
     *   画面2の表示（buildScreen2Form）と同じ作り方で、行のキー（iraiKey）から決める。
     *   ・複製で引き継いだ行：キー＝複製元の TM_IRAI_ID → 複製元の見積行（DB）の値
     *   ・新しい取引先の行：キー＝取引先Arrayの仮ID → 画面1の選択内容（newMitsumoriRow）の値
     *   どちらでもない場合は null（画面2の表示で作っていない行）。
     */
    private MitsumoriRow resolveNewRowSource(MitsumoriRow row, Selection sel, Mcm1002u1Form screen1Form,
                                             Map<Long, McmTmMitsumoriEntity> copySourceRows,
                                             Long sourceKeiyakujikanId) {
        Long key = parseIraiKey(row);
        if (key == null || sel == null || screen1Form == null) {
            return null;
        }
        boolean inSelection = sel.toris.stream().anyMatch(t -> t.id == key);
        if (!inSelection) {
            return null;
        }
        McmTmMitsumoriEntity copySource = copySourceRows.get(key);
        if (copySource != null) {
            return toMitsumoriRow(copySource, sourceKeiyakujikanId != null ? sourceKeiyakujikanId : 0L);
        }
        for (Tori t : sel.toris) {
            if (!t.existing && t.id == key) {
                return newMitsumoriRow(t.src, screen1Form);
            }
        }
        return null;
    }

    /** 見積行のキー（元VB: TMA_TM_IRAI_ID）。未送信の場合は取引先見積依頼IDを使う */
    private static Long parseIraiKey(MitsumoriRow row) {
        if (row.getIraiKey() != null && !row.getIraiKey().isBlank()) {
            try {
                return Long.valueOf(row.getIraiKey().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return row.getTmIraiId();
    }

    /**
     * 見積行1件分の機器構成・機器明細・個体明細を、配列（Selection）の内容に合わせる。
     * 【変換元】Mcm1002u2Screen.vb - Mcm1002u2Screen_Load()
     *   ・修正時：既存の個体明細・機器明細・機器構成のうち、配列に存在しない行を削除する。
     *            残った機器明細の数量は TMD_TOTAL_NM に置き換える。
     *   ・個体明細／機器明細／機器構成テーブル追加設定：配列の *_ID2 = 0 の要素を新規行として追加する。
     */
    private void applySelection(McmTmMitsumoriEntity mitsumori, long iraiKey, Selection sel,
                                boolean existingMitsumori,
                                Map<Long, McmTmKikikoseiEntity> koseiById,
                                Map<Long, McmTmKikimeisaiEntity> meisaiById,
                                LocalDateTime now, String loginUser, IdAllocator idAllocator,
                                Map<String, String> lockVersions) {
        if (sel.toris.stream().noneMatch(t -> t.id == iraiKey)) {
            return;
        }

        // ---------- 削除設定（修正時の既存行） ----------
        if (existingMitsumori) {
            java.util.Set<Long> keepKosei = sel.koseis.stream().filter(c -> c.existing)
                .map(c -> c.id).collect(Collectors.toSet());
            Map<Long, Meisai> keepMeisai = new java.util.HashMap<>();
            sel.meisais.stream().filter(m -> m.existing).forEach(m -> keepMeisai.put(m.id, m));
            java.util.Set<Long> keepKotai = sel.kotais.stream().filter(k -> k.existing)
                .map(k -> k.id).collect(Collectors.toSet());

            // 【VB準拠】削除する既存行は DELETE の WHERE Original_LASTUPDATE_DT 相当の排他チェックを行う
            for (McmTmKikikoseiEntity c : mitsumori.getKikikoseiList()) {
                if (!keepKosei.contains(c.getTmKikikoseiId())) {
                    verifyKoseiTree(lockVersions, c);
                }
            }
            mitsumori.getKikikoseiList().removeIf(c -> !keepKosei.contains(c.getTmKikikoseiId()));
            for (McmTmKikikoseiEntity kosei : mitsumori.getKikikoseiList()) {
                koseiById.put(kosei.getTmKikikoseiId(), kosei);
                for (McmTmKikimeisaiEntity m : kosei.getKikimeisaiList()) {
                    if (!keepMeisai.containsKey(m.getTmKikimeisaiId())) {
                        verifyMeisaiTree(lockVersions, m);
                    }
                }
                kosei.getKikimeisaiList().removeIf(m -> !keepMeisai.containsKey(m.getTmKikimeisaiId()));
                for (McmTmKikimeisaiEntity meisai : kosei.getKikimeisaiList()) {
                    BigDecimal total = keepMeisai.get(meisai.getTmKikimeisaiId()).total;
                    if (meisai.getSuryoNm() == null || meisai.getSuryoNm().compareTo(total) != 0) {
                        // 【VB準拠】数量を更新する既存行は UPDATE の WHERE Original_LASTUPDATE_DT 相当の排他チェックを行う
                        verifyLock(lockVersions, LOCK_KIKIMEISAI, meisai.getTmKikimeisaiId());
                        meisai.setSuryoNm(total);
                        meisai.setLastupdateDt(now);
                        meisai.setLastupdateBy(loginUser);
                    }
                    meisaiById.put(meisai.getTmKikimeisaiId(), meisai);
                    for (McmTmKotaimeisaiEntity k : meisai.getKotaimeisaiList()) {
                        if (!keepKotai.contains(k.getTmKotaimeisaiId())) {
                            verifyLock(lockVersions, LOCK_KOTAIMEISAI, k.getTmKotaimeisaiId());
                        }
                    }
                    meisai.getKotaimeisaiList().removeIf(k -> !keepKotai.contains(k.getTmKotaimeisaiId()));
                }
            }
        }

        // ---------- 機器構成テーブル追加設定（TMC_TM_KIKIKOSEI_ID2 = 0） ----------
        for (Kosei c : sel.koseis) {
            if (c.existing || c.iraiId != iraiKey) {
                continue;
            }
            McmTmKikikoseiEntity e = new McmTmKikikoseiEntity();
            e.setTmKikikoseiId(idAllocator.nextKikikoseiId());
            e.setMitsumori(mitsumori);
            e.setKikikoseiId(c.src.getKikikoseiId());
            e.setKikikoseiNk(c.src.getKikikoseiNk());
            e.setSetNm(c.src.getSetNm());
            e.setTehaiseiban(c.src.getTehaiseiban());
            e.setHyojijun(c.src.getHyojijun());
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
            // 【通番3・VB準拠】CPDBUtility.SetCreatedInfo は追加行に作成者と更新者の両方を設定する。
            e.setLastupdateDt(now);
            e.setLastupdateBy(loginUser);
            mitsumori.getKikikoseiList().add(e);
            koseiById.put(c.id, e);
        }

        // ---------- 機器明細テーブル追加設定（TMD_TM_KIKIMEISAI_ID2 = 0。数量 = TMD_TOTAL_NM） ----------
        for (Meisai d : sel.meisais) {
            if (d.existing || d.iraiId != iraiKey) {
                continue;
            }
            McmTmKikikoseiEntity parent = koseiById.get(d.koseiId);
            if (parent == null) {
                continue;
            }
            McmTmKikimeisaiEntity e = new McmTmKikimeisaiEntity();
            e.setTmKikimeisaiId(idAllocator.nextKikimeisaiId());
            e.setKikikosei(parent);
            e.setSeizomakerId(d.src.getSeizomakerId());
            e.setSeizomakerNk(d.src.getSeizomakerNk());
            e.setKikimeisaiId(d.src.getKikimeisaiId());
            e.setKikihinmeiNk(d.src.getKikihinmeiNk());
            e.setKikikatashiki(d.src.getKikikatashiki());
            e.setSuryoNm(d.total);
            e.setAtsukaikikiId(d.src.getAtsukaikikiId());
            e.setHyojijun(d.src.getHyojijun());
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
            // 【通番3・VB準拠】追加行は作成者と更新者の両方を設定する（SetCreatedInfo）。
            e.setLastupdateDt(now);
            e.setLastupdateBy(loginUser);
            parent.getKikimeisaiList().add(e);
            meisaiById.put(d.id, e);
        }

        // ---------- 個体明細テーブル追加設定（TME_TM_KOTAIMEISAI_ID2 = 0） ----------
        for (Kotai k : sel.kotais) {
            if (k.existing || k.iraiId != iraiKey) {
                continue;
            }
            McmTmKikimeisaiEntity parent = meisaiById.get(k.meisaiId);
            if (parent == null) {
                continue;
            }
            KotaimeisaiRow kotai = k.src;
            McmTmKotaimeisaiEntity e = new McmTmKotaimeisaiEntity();
            e.setTmKotaimeisaiId(idAllocator.nextKotaimeisaiId());
            e.setKikimeisai(parent);
            e.setKotaikanriId(kotai.getKotaikanriId());
            e.setKotaiNk(kotai.getKotaiNk());
            e.setSerialNo(kotai.getSerialNo());
            e.setSetchibasyo(kotai.getSetchibasyo());
            e.setItijinonyuDt(parseDateTime(kotai.getItijinonyuDt()));
            e.setTekkyobiDt(parseDateTime(kotai.getTekkyoDt()));
            e.setKeiyakukigenDt(parseDateTime(kotai.getKeiyakukigenDt()));
            e.setEnchokeiyakukigenDt(parseDateTime(kotai.getEnchokeiyakukigenDt()));
            e.setBrandId(kotai.getBrandId());
            e.setBrandNk(kotai.getBrandNk());
            e.setBrandkoseiId(kotai.getBrandkoseiId());
            e.setBrandsyosaiNk(kotai.getBrandsyosaiNk());
            e.setCreatedDt(now);
            e.setCreatedBy(loginUser);
            // 【通番3・VB準拠】追加行は作成者と更新者の両方を設定する（SetCreatedInfo）。
            e.setLastupdateDt(now);
            e.setLastupdateBy(loginUser);
            parent.getKotaimeisaiList().add(e);
        }
    }

    /**
     * 複製（期間情報を複写する）：取引先見積期間・単価・点検の複写
     * 【変換元】Mcm1002u2Screen.vb
     *   Mcm1002u2Screen_Load() 期間テーブル追加設定／単価テーブル追加設定／点検テーブル追加設定
     *   updateMethod() 取引先見積期間・単価・点検へ新規IDをセット
     *     期間の TM_KEIYAKUJIKAN_ID は最後に採番した取引先見積契約時間ID（maxKeiyakujikanId）。
     *   単価：新規の機器明細ごと×期間ごとに、複製元の同じ機器明細IDの単価を複写する（無ければ0の行）。
     *   点検：同じ取引先見積機器構成・親機器分類コードの最初の機器明細でのみ、期間ごとに
     *         複製元の同じ機器構成ID・親機器分類コードの点検を複写する（無ければ0の行）。
     */
    private void copyKikanTankaTenken(long sourceKeiyakujikanId, Long newKeiyakujikanId, Selection sel,
                                      Map<Long, McmTmKikikoseiEntity> koseiById,
                                      Map<Long, McmTmKikimeisaiEntity> meisaiById,
                                      LocalDateTime now, String loginUser) {
        if (newKeiyakujikanId == null) {
            return;
        }
        java.sql.Timestamp ts = java.sql.Timestamp.valueOf(now);

        // ---------- 期間テーブル追加設定 ----------
        List<BigDecimal[]> kikanPairs = new ArrayList<>();    // {複製元の期間ID, 新しい期間ID}
        for (Map<String, Object> k : mcm1002uRepo.findTmKikan(BigDecimal.valueOf(sourceKeiyakujikanId))) {
            BigDecimal newKikanId = mcm1002uRepo.nextId("MCM_TM_KIKAN", "TM_KIKAN_ID");
            LinkedHashMap<String, Object> v = new LinkedHashMap<>();
            v.put("TM_KIKAN_ID", newKikanId);
            v.put("TM_KEIYAKUJIKAN_ID", BigDecimal.valueOf(newKeiyakujikanId));
            v.put("KAISI_DT", k.get("KAISI_DT"));
            v.put("SYURYO_DT", k.get("SYURYO_DT"));
            v.put("TM_MITSUMORI_NO", k.get("TM_MITSUMORI_NO"));
            v.put("KAITO_DT", k.get("KAITO_DT"));
            v.put("HYOJUNGOKEI_KIN", zero(k.get("HYOJUNGOKEI_KIN")));
            // 元VB: kikanNewRow.SIKIRISYOKEI_KIN = ToZeroFromNull(kikanRow.Item("SIKIRIGOKEI_KIN"))（VB版の記述どおり）
            v.put("SIKIRISYOKEI_KIN", zero(k.get("SIKIRIGOKEI_KIN")));
            v.put("SYUSSEINEBIKI_KIN", zero(k.get("SYUSSEINEBIKI_KIN")));
            v.put("SIKIRIGOKEI_KIN", zero(k.get("SIKIRIGOKEI_KIN")));
            v.put("BIKO", k.get("BIKO"));
            audit(v, ts, loginUser);
            mcm1002uRepo.insert("MCM_TM_KIKAN", v);
            kikanPairs.add(new BigDecimal[] {toDecimal(k.get("TM_KIKAN_ID")), newKikanId});
        }

        for (int n = 0; n < sel.meisais.size(); n++) {
            Meisai d = sel.meisais.get(n);
            if (d.existing) {
                continue;
            }
            McmTmKikimeisaiEntity meisai = meisaiById.get(d.id);
            if (meisai == null) {
                continue;
            }
            BigDecimal tmKikimeisaiId = BigDecimal.valueOf(meisai.getTmKikimeisaiId());

            // ---------- 単価テーブル追加設定 ----------
            for (BigDecimal[] pair : kikanPairs) {
                List<Map<String, Object>> tankaRows = mcm1002uRepo.findTmTankaForCopy(pair[0], d.src.getKikimeisaiId());
                for (Map<String, Object> t : tankaRows) {
                    LinkedHashMap<String, Object> v = new LinkedHashMap<>();
                    v.put("TM_TANKA_ID", mcm1002uRepo.nextId("MCM_TM_TANKA", "TM_TANKA_ID"));
                    v.put("TM_KIKIMEISAI_ID", tmKikimeisaiId);
                    v.put("TM_KIKAN_ID", pair[1]);
                    v.put("HYOJUN_KIN", zero(t.get("HYOJUN_KIN")));
                    v.put("SIKIRI_KIN", zero(t.get("SIKIRI_KIN")));
                    v.put("PACK_FLG", zero(t.get("PACK_FLG")));
                    v.put("KEIYAKUNAIYO", t.get("KEIYAKUNAIYO"));
                    v.put("KEIYAKU_NO", t.get("KEIYAKU_NO"));
                    v.put("TORIHOSYUJIKAN_ID", t.get("TORIHOSYUJIKAN_ID"));
                    v.put("TENKENUMU", zeroStr(t.get("TENKENUMU")));
                    v.put("HOSYUHOHO", t.get("HOSYUHOHO"));
                    v.put("SERVICEKEITAI", t.get("SERVICEKEITAI"));
                    v.put("BIKO", t.get("BIKO"));
                    audit(v, ts, loginUser);
                    mcm1002uRepo.insert("MCM_TM_TANKA", v);
                }
                if (tankaRows.isEmpty()) {
                    LinkedHashMap<String, Object> v = new LinkedHashMap<>();
                    v.put("TM_TANKA_ID", mcm1002uRepo.nextId("MCM_TM_TANKA", "TM_TANKA_ID"));
                    v.put("TM_KIKIMEISAI_ID", tmKikimeisaiId);
                    v.put("TM_KIKAN_ID", pair[1]);
                    v.put("HYOJUN_KIN", BigDecimal.ZERO);
                    v.put("SIKIRI_KIN", BigDecimal.ZERO);
                    v.put("PACK_FLG", BigDecimal.ZERO);
                    v.put("TENKENUMU", "0");
                    audit(v, ts, loginUser);
                    mcm1002uRepo.insert("MCM_TM_TANKA", v);
                }
            }

            // ---------- 点検テーブル追加設定 ----------
            //   元VB: 同じ取引先見積機器構成ID・親機器分類コードの機器明細のうち、配列で最初の明細でのみ追加する
            int first = -1;
            for (int p = 0; p < sel.meisais.size(); p++) {
                Meisai q = sel.meisais.get(p);
                if (q.koseiId == d.koseiId
                        && java.util.Objects.equals(q.src.getOyakikibunruiCd(), d.src.getOyakikibunruiCd())) {
                    first = p;
                    break;
                }
            }
            McmTmKikikoseiEntity kosei = koseiById.get(d.koseiId);
            if (first != n || kosei == null) {
                continue;
            }
            BigDecimal tmKikikoseiId = BigDecimal.valueOf(kosei.getTmKikikoseiId());
            for (BigDecimal[] pair : kikanPairs) {
                List<Map<String, Object>> tenkenRows = mcm1002uRepo.findTmTenkenForCopy(
                    pair[0], d.src.getKikikoseiId(), d.src.getOyakikibunruiCd());
                for (Map<String, Object> t : tenkenRows) {
                    LinkedHashMap<String, Object> v = new LinkedHashMap<>();
                    v.put("TM_TENKEN_ID", mcm1002uRepo.nextId("MCM_TM_TENKEN", "TM_TENKEN_ID"));
                    v.put("TM_KIKIKOSEI_ID", tmKikikoseiId);
                    v.put("TM_KIKAN_ID", pair[1]);
                    v.put("OYAKIKIBUNRUI_CD", d.src.getOyakikibunruiCd());
                    v.put("TENKENKAISU", zero(t.get("TENKENKAISU")));
                    v.put("TENKENKANOYOBI", t.get("TENKENKANOYOBI"));
                    v.put("YAKANTAIOUMU", zeroStr(t.get("YAKANTAIOUMU")));
                    v.put("BIKO", t.get("BIKO"));
                    audit(v, ts, loginUser);
                    mcm1002uRepo.insert("MCM_TM_TENKEN", v);
                }
                if (tenkenRows.isEmpty()) {
                    LinkedHashMap<String, Object> v = new LinkedHashMap<>();
                    v.put("TM_TENKEN_ID", mcm1002uRepo.nextId("MCM_TM_TENKEN", "TM_TENKEN_ID"));
                    v.put("TM_KIKIKOSEI_ID", tmKikikoseiId);
                    v.put("TM_KIKAN_ID", pair[1]);
                    v.put("OYAKIKIBUNRUI_CD", d.src.getOyakikibunruiCd());
                    v.put("TENKENKAISU", BigDecimal.ZERO);
                    v.put("YAKANTAIOUMU", "0");
                    audit(v, ts, loginUser);
                    mcm1002uRepo.insert("MCM_TM_TENKEN", v);
                }
            }
        }
    }

    private static void audit(Map<String, Object> v, java.sql.Timestamp ts, String user) {
        v.put("CREATED_DT", ts);
        v.put("CREATED_BY", user);
        v.put("LASTUPDATE_DT", ts);
        v.put("LASTUPDATE_BY", user);
    }

    /** 元VB: CPCommonUtility.ToZeroFromNull（数値） */
    private static BigDecimal zero(Object v) {
        BigDecimal d = toDecimal(v);
        return d != null ? d : BigDecimal.ZERO;
    }

    /** 元VB: CPCommonUtility.ToZeroFromNull（VARCHAR2(1) のフラグ列） */
    private static String zeroStr(Object v) {
        return v == null || v.toString().isBlank() ? "0" : v.toString();
    }

    private static BigDecimal toDecimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        return new BigDecimal(v.toString());
    }

    /** BigDecimal同士をスケール差異を無視して比較する（null安全） */
    private boolean sameId(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    /** 【通番1180】比べるときの文字（NULL は空文字） */
    private static String nzStr(String v) {
        return v == null ? "" : v;
    }

    /** 【通番1180】同じ日か（画面は日付だけを出すため、時刻は比べない。両方 NULL も同じ） */
    private static boolean sameDay(LocalDateTime a, LocalDateTime b) {
        if (a == null || b == null) return a == null && b == null;
        return a.toLocalDate().equals(b.toLocalDate());
    }

    /** "yyyy/MM/dd"等の日付文字列をLocalDateTimeへ変換する（変換不可・空文字はnull） */
    private LocalDateTime parseDateTime(String dateStr) {
        if (dateStr == null || dateStr.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(dateStr.replace("/", "-")).atStartOfDay();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 契約時間帯の同期処理
     * 【変換元】updateMethod() 内の契約時間DataTableの行削除/追加ロジック
     */
    /**
     * 【差分一覧 通番56・VB準拠】対象にする契約時間は、画面に出している契約時間だけ。
     *   VB版は修正のとき、受け渡しの契約時間ID（Load の Fill の条件）の1行だけを契約時間の DataTable に読み、
     *   8H・24H のチェックの削除・追加・状態の変更（changeJotai）はこの DataTable の行だけを対象にする。
     *   同じ見積に 8H と 24H の両方の契約時間があっても、開いていない方は読まず、消さない。
     *   従来の Web版は見積に結び付くすべての契約時間を対象にしたため、開いていない方の契約時間と、
     *   その期間・単価・点検（連鎖の削除）を消していた。
     *   開いた契約時間（selectedKeiyakujikanId）を持つ見積はその1行だけ、持たない見積（この画面で作った見積）はすべての行を対象にする
     *   （画面の 8H・24H の表示 buildScreen2FormFromDb の ownsSelected と同じ判定）。
     *
     * @return 対象の契約時間のうち、処理の後に残る（または作った）最初の行の ID（無ければ null）
     */
    private Long syncKeiyakujikan(McmTmMitsumoriEntity mitsumori,
                                   MitsumoriRow row,
                                   LocalDateTime now,
                                   String loginUser,
                                   boolean printFlg,
                                   String jotai,
                                   IdAllocator idAllocator,
                                   Map<String, String> lockVersions,
                                   Long selectedKeiyakujikanId) {

        List<McmTmKeiyakujikanEntity> existing = mitsumori.getKeiyakujikanList();
        // 【VB準拠】今回新規に作成した行（INSERT。VB版も排他チェックなし）
        java.util.Set<McmTmKeiyakujikanEntity> created =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final boolean ownsSelected = selectedKeiyakujikanId != null && existing.stream()
            .anyMatch(k -> k.getTmKeiyakujikanId() != null
                && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId.longValue());
        // 画面に出している（VB: DataTable に読んだ）契約時間か
        java.util.function.Predicate<McmTmKeiyakujikanEntity> inView = k -> created.contains(k) || !ownsSelected
            || (k.getTmKeiyakujikanId() != null && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId.longValue());
        Map<String, McmTmKeiyakujikanEntity> byJikantai = existing.stream()
            .filter(inView)
            .collect(Collectors.toMap(
                McmTmKeiyakujikanEntity::getKeiyakujikantai,
                e -> e,
                (a, b) -> a));

        // 8H 処理
        if (row.isH8()) {
            if (!byJikantai.containsKey(Mcm1002uConstants.JIKAN_8)) {
                McmTmKeiyakujikanEntity newK = createKeiyakujikan(
                    mitsumori, Mcm1002uConstants.JIKAN_8, now, loginUser, idAllocator);
                existing.add(newK);
                created.add(newK);
            }
        } else {
            // 【VB準拠】削除する既存行は DELETE の WHERE Original_LASTUPDATE_DT 相当の排他チェックを行う
            // 【通番56】画面に出している契約時間だけを消す
            for (McmTmKeiyakujikanEntity k : existing) {
                if (inView.test(k) && Mcm1002uConstants.JIKAN_8.equals(k.getKeiyakujikantai())) {
                    verifyLock(lockVersions, LOCK_KEIYAKUJIKAN, k.getTmKeiyakujikanId());
                }
            }
            existing.removeIf(k -> inView.test(k) && Mcm1002uConstants.JIKAN_8.equals(k.getKeiyakujikantai()));
        }

        // 24H 処理
        if (row.isH24()) {
            if (!byJikantai.containsKey(Mcm1002uConstants.JIKAN_24)) {
                McmTmKeiyakujikanEntity newK = createKeiyakujikan(
                    mitsumori, Mcm1002uConstants.JIKAN_24, now, loginUser, idAllocator);
                existing.add(newK);
                created.add(newK);
            }
        } else {
            // 【VB準拠】削除する既存行は DELETE の WHERE Original_LASTUPDATE_DT 相当の排他チェックを行う
            // 【通番56】画面に出している契約時間だけを消す
            for (McmTmKeiyakujikanEntity k : existing) {
                if (inView.test(k) && Mcm1002uConstants.JIKAN_24.equals(k.getKeiyakujikantai())) {
                    verifyLock(lockVersions, LOCK_KEIYAKUJIKAN, k.getTmKeiyakujikanId());
                }
            }
            existing.removeIf(k -> inView.test(k) && Mcm1002uConstants.JIKAN_24.equals(k.getKeiyakujikantai()));
        }

        // 依頼書発行時の状態変更
        if (printFlg && Mcm1002uConstants.JOTAI_SAKUSEICHU_NK.equals(jotai)) {
            // 【VB準拠】状態を変更する既存行は UPDATE の WHERE Original_LASTUPDATE_DT 相当の排他チェックを行う
            // 【通番56】状態を変えるのも画面に出している契約時間だけ（VB: changeJotai は DataTable の行だけ）
            List<McmTmKeiyakujikanEntity> targets = existing.stream().filter(inView).collect(Collectors.toList());
            for (McmTmKeiyakujikanEntity k : targets) {
                if (!created.contains(k) && Mcm1002uConstants.JOTAI_SAKUSEICHU.equals(k.getJotai())) {
                    verifyLock(lockVersions, LOCK_KEIYAKUJIKAN, k.getTmKeiyakujikanId());
                    // 【VB準拠】VB版の UpdateAll（CPDBUtility.Update）は更新行の LASTUPDATE_DT / LASTUPDATE_BY を設定する。
                    //   従来は状態だけを変更しており排他キーが変わらなかったため、他の実施者が変更を検知できなかった。
                    k.setLastupdateDt(now);
                    k.setLastupdateBy(loginUser);
                }
            }
            changeJotai(targets);
        }
        return existing.stream().filter(inView)
            .map(McmTmKeiyakujikanEntity::getTmKeiyakujikanId)
            .filter(java.util.Objects::nonNull)
            .map(id -> ((Number) id).longValue())
            .findFirst().orElse(null);
    }

    private McmTmKeiyakujikanEntity createKeiyakujikan(
            McmTmMitsumoriEntity mitsumori, String jikantai,
            LocalDateTime now, String loginUser, IdAllocator idAllocator) {
        McmTmKeiyakujikanEntity k = new McmTmKeiyakujikanEntity();
        k.setTmKeiyakujikanId(idAllocator.nextKeiyakujikanId());
        // 【不一致修正】setMitsumori()はTODOスタブで実装が空のため、
        //   実際にINSERT対象となるFK列(tmIraiId)へ直接値をセットする。
        //   これが無いとMCM_TM_KEIYAKUJIKAN.TM_IRAI_IDがNULLで保存され、
        //   MCM_TM_MITSUMORIとの結合検索(findByKeiyakujikanId)が0件になり、
        //   登録後に「見積情報」グリッドが空になる不具合が起きていた。
        k.setTmIraiId(mitsumori.getTmIraiId() != null
            ? BigDecimal.valueOf(mitsumori.getTmIraiId()) : null);
        k.setMitsumori(mitsumori);
        k.setKeiyakujikantai(jikantai);
        k.setJotai(Mcm1002uConstants.JOTAI_SAKUSEICHU);
        k.setCreatedDt(now);
        k.setCreatedBy(loginUser);
        // 【通番3・VB準拠】追加行は作成者と更新者の両方を設定する（SetCreatedInfo）。
        k.setLastupdateDt(now);
        k.setLastupdateBy(loginUser);
        return k;
    }

    /**
     * 見積依頼登録処理内で使用するID採番ヘルパー。
     * 【変換元】Mcm1002u2Screen.vb updateMethod() の maxTma/maxTmc/maxTmd/maxKotaiId/
     *   maxKeiyakujikanId のMAX+1手動採番ロジック。VB版はDB自動採番(IDENTITY)を使わず、
     *   トランザクション開始時に各テーブルのMAX値を取得し、以後1件ずつインクリメントして
     *   新規行に採番する。Web版でも同じ方式を採用する（1トランザクション内で複数件
     *   新規作成される場合でもID重複が起きないようにするため）。
     */
    private static final class IdAllocator {
        private long iraiId;
        private long kikikoseiId;
        private long kikimeisaiId;
        private long kotaimeisaiId;
        private long keiyakujikanId;

        IdAllocator(Long maxIraiId, Long maxKikikoseiId, Long maxKikimeisaiId,
                    Long maxKotaimeisaiId, Long maxKeiyakujikanId) {
            this.iraiId = maxIraiId != null ? maxIraiId : 0L;
            this.kikikoseiId = maxKikikoseiId != null ? maxKikikoseiId : 0L;
            this.kikimeisaiId = maxKikimeisaiId != null ? maxKikimeisaiId : 0L;
            this.kotaimeisaiId = maxKotaimeisaiId != null ? maxKotaimeisaiId : 0L;
            this.keiyakujikanId = maxKeiyakujikanId != null ? maxKeiyakujikanId : 0L;
        }

        private Long lastKeiyakujikanId;

        Long nextIraiId() { return ++iraiId; }
        Long nextKikikoseiId() { return ++kikikoseiId; }
        Long nextKikimeisaiId() { return ++kikimeisaiId; }
        Long nextKotaimeisaiId() { return ++kotaimeisaiId; }
        BigDecimal nextKeiyakujikanId() {
            lastKeiyakujikanId = ++keiyakujikanId;
            return BigDecimal.valueOf(keiyakujikanId);
        }
        /** 元VB: updateMethod() で最後に採番した maxKeiyakujikanId（このトランザクションで採番が無ければnull） */
        Long lastKeiyakujikanId() { return lastKeiyakujikanId; }
    }

    // ================================================================
    // 【VB準拠】排他制御（楽観的同時実行制御）
    // 【変換元】Mcm1002u2Screen.vb
    //   Mcm1002u2Screen_Load() : MCM_TM_MITSUMORI / KEIYAKUJIKAN / KIKIKOSEI / KIKIMEISAI / KOTAIMEISAI を Fill
    //   updateMethod()         : UpdateAll（TableAdapter.Update）。UPDATE / DELETE の WHERE 句に
    //                            Original_*（LASTUPDATE_DT を含む）を持ち、更新0件で DBConcurrencyException
    //                            → CPComponentUtility.HandleException が FWM_0009 を表示し、全体をロールバック。
    //   ※ INSERT（新規行）と、複製時の TM_KIKAN / TM_TANKA / TM_TENKEN（INSERT のみ）は VB も排他チェックなし。
    //   Web版：画面2表示時の LASTUPDATE_DT（delivery.lockVersions）を、更新・削除する行ごとに
    //   ロック（UPDLOCK, HOLDLOCK）して読んだ DB の値と比較する。
    // ================================================================
    private static final String LOCK_MITSUMORI = "MCM_TM_MITSUMORI";
    private static final String LOCK_KEIYAKUJIKAN = "MCM_TM_KEIYAKUJIKAN";
    private static final String LOCK_KIKIKOSEI = "MCM_TM_KIKIKOSEI";
    private static final String LOCK_KIKIMEISAI = "MCM_TM_KIKIMEISAI";
    private static final String LOCK_KOTAIMEISAI = "MCM_TM_KOTAIMEISAI";
    /** 排他チェック対象テーブル → 主キー列名（SQL に埋め込むため固定値のみ） */
    private static final Map<String, String> LOCK_PK = Map.of(
        LOCK_MITSUMORI, "TM_IRAI_ID",
        LOCK_KEIYAKUJIKAN, "TM_KEIYAKUJIKAN_ID",
        LOCK_KIKIKOSEI, "TM_KIKIKOSEI_ID",
        LOCK_KIKIMEISAI, "TM_KIKIMEISAI_ID",
        LOCK_KOTAIMEISAI, "TM_KOTAIMEISAI_ID");

    /**
     * 【VB準拠】画面2表示時（VB: Mcm1002u2Screen_Load の Fill）の LASTUPDATE_DT を取得する。
     *   対象：画面2に表示する既存の見積行、および修正時に元の取引先見積契約時間IDで検索される見積
     *   （見積テーブル削除設定で削除され得る行）と、その契約時間・機器構成・機器明細・個体明細。
     *
     * @return キー「テーブル名:主キー」→ 排他キー（ExclusiveLockKey 書式）
     */
    @Transactional(readOnly = true)
    public java.util.HashMap<String, String> captureLockVersions(Mcm1002u2Form form, Mcm1002uDeliveryDto delivery) {
        java.util.LinkedHashSet<BigDecimal> iraiIds = new java.util.LinkedHashSet<>();
        if (form != null) {
            for (MitsumoriRow row : form.getMitsumoriRows()) {
                if (row.getTmIraiId() != null && row.getTmIraiId() > 0) {
                    iraiIds.add(BigDecimal.valueOf(row.getTmIraiId()));
                }
            }
        }
        if (delivery != null && delivery.getMitsumoriFlg() == Mcm1002uConstants.SYUSEI
                && delivery.getTmKeiyakujikanId() != null && delivery.getTmKeiyakujikanId() > 0) {
            for (McmTmMitsumoriEntity e : mitsumoriRepo.findByKeiyakujikanId(delivery.getTmKeiyakujikanId())) {
                if (e.getTmIraiId() != null) {
                    iraiIds.add(BigDecimal.valueOf(e.getTmIraiId()));
                }
            }
        }
        java.util.HashMap<String, String> versions = new java.util.HashMap<>();
        for (Map<String, Object> r : mcm1002uRepo.findLockVersions(new ArrayList<>(iraiIds))) {
            Object ts = r.get("LASTUPDATE_DT");
            versions.put(lockKey(String.valueOf(r.get("TBL")), r.get("ID")),
                com.daifuku.mcm.common.ExclusiveLockKey.format(
                    ts instanceof java.sql.Timestamp t ? t.toLocalDateTime() : null));
        }
        return versions;
    }

    /**
     * 【VB準拠】更新・削除する既存行の排他チェック（VB: UPDATE / DELETE の WHERE Original_LASTUPDATE_DT）。
     *   行をロックして DB の LASTUPDATE_DT を読み、画面2表示時の値と一致しない場合は中止する。
     *   削除済み、または画面2表示後に他の実施者が追加した行（表示時の値なし）も競合として扱う。
     *
     * @throws com.daifuku.mcm.exception.ExclusiveControlException 競合時（FWM_0009E。全体をロールバック）
     */
    private void verifyLock(Map<String, String> versions, String table, Object id) {
        if (id == null) {
            return;
        }
        List<java.sql.Timestamp> rows = mcm1002uRepo.lockLastupdateDt(table, LOCK_PK.get(table), toDecimal(id));
        String key = lockKey(table, id);
        if (rows.size() != 1 || versions == null || !versions.containsKey(key)) {
            log.info("MCM1002U 排他エラー table={} id={} rows={} snapshot={}", table, id, rows.size(),
                versions == null ? null : versions.get(key));
            throw exclusiveError();
        }
        LocalDateTime dbValue = rows.get(0) != null ? rows.get(0).toLocalDateTime() : null;
        if (!com.daifuku.mcm.common.ExclusiveLockKey.matches(dbValue,
                com.daifuku.mcm.common.ExclusiveLockKey.parse(versions.get(key)))) {
            log.info("MCM1002U 排他エラー table={} id={} db={} snapshot={}", table, id, dbValue, versions.get(key));
            throw exclusiveError();
        }
    }

    /** 【VB準拠】見積行の削除（子テーブルも JPA の Cascade で削除される）前の排他チェック */
    private void verifyMitsumoriTree(Map<String, String> versions, McmTmMitsumoriEntity mitsumori) {
        verifyLock(versions, LOCK_MITSUMORI, mitsumori.getTmIraiId());
        for (McmTmKeiyakujikanEntity k : mitsumori.getKeiyakujikanList()) {
            verifyLock(versions, LOCK_KEIYAKUJIKAN, k.getTmKeiyakujikanId());
        }
        for (McmTmKikikoseiEntity kosei : mitsumori.getKikikoseiList()) {
            verifyKoseiTree(versions, kosei);
        }
    }

    /** 【VB準拠】機器構成の削除（機器明細・個体明細も Cascade で削除される）前の排他チェック */
    private void verifyKoseiTree(Map<String, String> versions, McmTmKikikoseiEntity kosei) {
        verifyLock(versions, LOCK_KIKIKOSEI, kosei.getTmKikikoseiId());
        for (McmTmKikimeisaiEntity meisai : kosei.getKikimeisaiList()) {
            verifyMeisaiTree(versions, meisai);
        }
    }

    /** 【VB準拠】機器明細の削除（個体明細も Cascade で削除される）前の排他チェック */
    private void verifyMeisaiTree(Map<String, String> versions, McmTmKikimeisaiEntity meisai) {
        verifyLock(versions, LOCK_KIKIMEISAI, meisai.getTmKikimeisaiId());
        for (McmTmKotaimeisaiEntity kotai : meisai.getKotaimeisaiList()) {
            verifyLock(versions, LOCK_KOTAIMEISAI, kotai.getTmKotaimeisaiId());
        }
    }

    /** 排他キーのキー（テーブル名:主キー）。主キーの型（Long / BigDecimal）の違いを吸収する */
    private static String lockKey(String table, Object id) {
        return table + ":" + new BigDecimal(String.valueOf(id)).stripTrailingZeros().toPlainString();
    }

    /** 【VB準拠】排他エラー（VB: CPMessageConstant.FWM_0009）を生成する */
    private com.daifuku.mcm.exception.ExclusiveControlException exclusiveError() {
        return new com.daifuku.mcm.exception.ExclusiveControlException(
            messageSource.getMessage("FWM_0009E", null, Locale.JAPANESE));
    }

    // ================================================================
    // 状態変更：作成中 → 依頼
    // 【変換元】Mcm1002u2Screen.changeJotai()
    //   元コード: keiyakujikanRow.JOTAI = McmConstant.JOTAI_IRAI
    // ================================================================
    /**
     * 【変換元】Mcm1002u2Screen.IraisyoHakkoButton_Click の Else 分岐（登録ボタンが非活性＝登録済みの場合）
     *   元コード: changeJotai() → UpdateAll(MCM_TM_KEIYAKUJIKAN)
     *   画面の入力内容は登録せず、指定した取引先見積依頼の契約時間の状態だけを「作成中」から「依頼」にする。
     */
    @Transactional
    public int changeJotaiToIrai(List<Long> tmIraiIds, String loginUser, Map<String, String> lockVersions,
                                 Long selectedKeiyakujikanId) {
        // 【VB準拠】更新件数を返す（VB: UpdateAll の戻り値 → CPButton.OnClick で 1件以上なら変更ステータス（ChangeStatus）を初期化）
        int count = 0;
        if (tmIraiIds == null) return count;
        LocalDateTime now = LocalDateTime.now();
        for (Long tmIraiId : tmIraiIds) {
            // 【差分一覧 通番1139（通番79関連）】状態を変えるのは、この画面2に表示した見積（表示時に排他キーを取った行）だけ。
            //   VB版は画面の DataSet の行だけを changeJotai するため、画面から送られた別の取引先見積依頼IDは対象にしない。
            if (tmIraiId == null || lockVersions == null
                    || !lockVersions.containsKey(lockKey(LOCK_MITSUMORI, tmIraiId))) {
                log.warn("MCM1002U 状態変更 表示していない見積のため対象外: tmIraiId={}", tmIraiId);
                continue;
            }
            List<McmTmKeiyakujikanEntity> list = keiyakujikanRepo.findByMitsumori_TmIraiId(tmIraiId);
            // 【差分一覧 通番56・VB準拠】開いた契約時間を持つ見積は、その1行だけの状態を変える（VB: changeJotai は DataTable の行だけ）
            if (selectedKeiyakujikanId != null && list.stream().anyMatch(k -> k.getTmKeiyakujikanId() != null
                    && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId.longValue())) {
                list = list.stream().filter(k -> k.getTmKeiyakujikanId() != null
                    && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId.longValue()).collect(Collectors.toList());
            }
            for (McmTmKeiyakujikanEntity k : list) {
                if (Mcm1002uConstants.JOTAI_SAKUSEICHU.equals(k.getJotai())) {
                    // 【VB準拠】UpdateAll(MCM_TM_KEIYAKUJIKAN) の Original_LASTUPDATE_DT 相当の排他チェック
                    verifyLock(lockVersions, LOCK_KEIYAKUJIKAN, k.getTmKeiyakujikanId());
                    keiyakujikanRepo.updateJotai(Mcm1002uConstants.JOTAI_IRAI, loginUser, now, k.getTmKeiyakujikanId());
                    count++;
                }
            }
        }
        return count;
    }

    public void changeJotai(List<McmTmKeiyakujikanEntity> keiyakujikanList) {
        for (McmTmKeiyakujikanEntity k : keiyakujikanList) {
            if (Mcm1002uConstants.JOTAI_SAKUSEICHU.equals(k.getJotai())) {
                k.setJotai(Mcm1002uConstants.JOTAI_IRAI);
            }
        }
    }

    // ================================================================
    // 依頼NO生成
    // 【変換元】updateMethod() 内の iraiNoStr 生成
    //   元コード: Mcm1002uConstant.IRAI_NO_Pre & Format(Now, "YYYYMM") & 連番3桁
    // ================================================================
    public String generateIraiNo() {
        String prefix = Mcm1002uConstants.IRAI_NO_PREFIX
            + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMM"));
        Integer maxNo = mitsumoriRepo.findMaxIraiNoByPrefix(prefix);
        int nextNo = (maxNo != null ? maxNo : 0) + 1;
        return prefix + String.format("%03d", nextNo);
    }

    // ================================================================
    // ドロップダウン用マスタ
    // ================================================================
    // 【変換元】McmHoshuhohoDataTable_Item.xml（20_COMMON/DATATABLE）
    //   VB版はDBマスタではなく、アプリ内固定のXML設定（CPComboBoxDataTable派生）から
    //   選択肢を読み込んでいた。Web版でも同じキー・表示値をそのまま移植する。
    public Map<String, String> getHosyuhohoOptions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("", "");                  // AddBlankRow=True 相当（先頭に空行）
        map.put("F", "ｵﾝｻｲﾄ");
        map.put("S", "ｾﾝﾄﾞﾊﾞｯｸ");
        map.put("C", "ｺﾝﾃｯｸ製品");
        map.put("H", "持ち帰り");
        map.put("I", "ｽﾎﾟｯﾄ");
        map.put("T", "TEL対応");
        return map;
    }

    public Map<String, String> getTenkenkanoyobiOptions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("", "");                  // AddBlankRow=True 相当（先頭に空行）
        map.put("1", "月～金");
        map.put("2", "月～土");
        map.put("3", "月～日");
        map.put("4", "土・日");
        return map;
    }

    // ================================================================
    // Excel帳票出力用データ組み立て
    // 【変換元】Mcm1002u2Screen.vb - IraisyoHakkoButton_Click() 帳票出力処理
    //   元コード: 見積DataTableを取引先(TM_IRAI_ID)単位でループし、契約時間
    //            (8H/24H)ごとにヘッダー情報＋一覧情報を組み立てて
    //            excelOutput()を呼び出す（取引先1件＝Excel1ファイル）。
    // ================================================================
    @Transactional(readOnly = true)
    public List<Mcm1001pDeliveryDto> buildIraisyoDeliveryList(List<Long> tmIraiIds) {
        return buildIraisyoDeliveryList(tmIraiIds, null, null);
    }

    /**
     * 依頼書（Excel）の出力データを組み立てる（画面の値を使う版）。
     * 【変換元】Mcm1002u2Screen.vb - IraisyoHakkoButton_Click() 帳票出力処理
     *   VB版はヘッダーの次の項目を画面の DataSet（MCM_TM_MITSUMORI の行）・画面のテキストボックスから取る。
     *   updateMethod で登録しなかった場合（更新対象チェックの分岐・登録ボタン非活性）も、画面で変更した値のまま出力する。
     *   ・納入先名：NONYUSAKI_NKTextBox.Text（画面2表示時の連携値 delivery.NonyusakiNk）→ screenNonyusakiNk
     *   ・回答期日 KAITOKIZITSU_DT／保守方法 HOSYUHOHO／点検有無 TENKENUMU／点検可能曜日 TENKENKANOYOBI／
     *     夜間対応有無 YAKANTAIOUMU：見積情報グリッドの入力値 → screenRows（取引先見積依頼IDで対応付け）
     *   次の項目は DB から取る（VB版も画面で変更できない項目、または DB を読む項目）。
     *   ・依頼NO・取引先名・納入先住所1/2・見積日：DataSet の値だが画面で変更できない（画面2表示時の DB の値と同じ）
     *   ・契約時間帯：DataSet の MCM_TM_KEIYAKUJIKAN（8H/24H の行の追加・削除は updateMethod の通常の登録でだけ行うため、
     *     登録しない場合は画面2表示時の DB の値のまま）
     *   ・一覧（機器構成・明細）：MCM_TM_KIKIKOSEI_EXCELTableAdapter.GetData（DB）
     *
     * @param tmIraiIds         出力する取引先見積依頼ID（画面の見積行の順）
     * @param screenRows        画面から送信された見積行（null の場合は DB の値を使う）
     * @param screenNonyusakiNk 画面ヘッダーの納入先名（null の場合は DB の値を使う）
     */
    @Transactional(readOnly = true)
    public List<Mcm1001pDeliveryDto> buildIraisyoDeliveryList(List<Long> tmIraiIds,
                                                              List<Mcm1002u2Form.MitsumoriRow> screenRows,
                                                              String screenNonyusakiNk) {
        return buildIraisyoDeliveryList(tmIraiIds, screenRows, screenNonyusakiNk, null);
    }

    /** 【通番56】開いた契約時間（selectedKeiyakujikanId）を持つ見積は、その契約時間の依頼書だけを作る */
    @Transactional(readOnly = true)
    public List<Mcm1001pDeliveryDto> buildIraisyoDeliveryList(List<Long> tmIraiIds,
                                                              List<Mcm1002u2Form.MitsumoriRow> screenRows,
                                                              String screenNonyusakiNk,
                                                              Long selectedKeiyakujikanId) {
        List<Mcm1001pDeliveryDto> result = new ArrayList<>();
        if (tmIraiIds == null) {
            return result;
        }
        // 画面の見積行を取引先見積依頼IDで引けるようにする（DB には保存しない）
        Map<Long, Mcm1002u2Form.MitsumoriRow> screenRowMap = new java.util.HashMap<>();
        if (screenRows != null) {
            for (Mcm1002u2Form.MitsumoriRow r : screenRows) {
                if (r != null && r.getTmIraiId() != null && r.getTmIraiId() > 0) {
                    screenRowMap.putIfAbsent(r.getTmIraiId(), r);
                }
            }
        }
        for (Long tmIraiId : tmIraiIds) {
            if (tmIraiId == null || tmIraiId <= 0) {
                continue;
            }
            McmTmMitsumoriEntity mitsumori = mitsumoriRepo.findById(tmIraiId).orElse(null);
            if (mitsumori == null) {
                continue;
            }
            Mcm1002u2Form.MitsumoriRow screenRow = screenRowMap.get(tmIraiId);
            // 【VB準拠】ヘッダーの画面由来の項目（画面の行が無い場合は DB の値）
            String nonyusakiNk = screenNonyusakiNk != null ? screenNonyusakiNk : mitsumori.getNonyusakiNk();
            // 【通番1165・1167】画面の回答希望日は旧と同じ規則で読む
            LocalDateTime kaitokizitsuDt = screenRow != null
                ? (isVbDate(screenRow.getKaitokizitsuDt()) ? parseVbDate(screenRow.getKaitokizitsuDt()) : null)
                : mitsumori.getKaitokizitsuDt();
            String hosyuhoho = screenRow != null ? screenRow.getHosyuhoho() : mitsumori.getHosyuhoho();
            String tenkenumu = screenRow != null ? (screenRow.isTenkenumu() ? "1" : "0") : mitsumori.getTenkenumu();
            String tenkenkanoyobi = screenRow != null ? screenRow.getTenkenkanoyobi() : mitsumori.getTenkenkanoyobi();
            String yakantaioumu = screenRow != null ? (screenRow.isYakantaioumu() ? "1" : "0") : mitsumori.getYakantaioumu();

            Mcm1001pDeliveryDto delivery = new Mcm1001pDeliveryDto();
            delivery.setTmIraiNo(mitsumori.getTmIraiNo());
            delivery.setTorihikisakiCd(mitsumori.getTorihikisakiCd());

            List<Mcm1001pHeaderDto> headerList = new ArrayList<>();
            List<Mcm1001pViewDto> allMeisaiList = new ArrayList<>();
            int cursor = 0;

            // 【変換元】keiyakujikanTable = MCM_TM_KEIYAKUJIKAN.Select(TM_IRAI_ID = ...)
            List<McmTmKeiyakujikanEntity> keiyakujikanList =
                keiyakujikanRepo.findByMitsumori_TmIraiId(tmIraiId);
            // 【差分一覧 通番56・VB準拠】依頼書も画面に出している契約時間だけ（VB: DataSet の契約時間＝開いた契約時間の1行）
            if (selectedKeiyakujikanId != null && keiyakujikanList.stream().anyMatch(k -> k.getTmKeiyakujikanId() != null
                    && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId.longValue())) {
                keiyakujikanList = keiyakujikanList.stream().filter(k -> k.getTmKeiyakujikanId() != null
                    && k.getTmKeiyakujikanId().longValue() == selectedKeiyakujikanId.longValue()).collect(Collectors.toList());
            }

            for (McmTmKeiyakujikanEntity keiyakujikan : keiyakujikanList) {
                if (delivery.getKeiyakujikan() == null) {
                    delivery.setKeiyakujikan(keiyakujikan.getKeiyakujikantai() != null
                        ? new BigDecimal(keiyakujikan.getKeiyakujikantai().replaceAll("\\D", ""))
                        : null);
                }

                // 【変換元】MCM_TM_KIKIKOSEI_EXCELTableAdapter.GetData(tmKeiyakujikanId)
                List<Map<String, Object>> koseiRows = mcm1002uRepo
                    .findKikikoseiExcelByKeiyakujikanId(keiyakujikan.getTmKeiyakujikanId());

                int startIndex = cursor;
                for (Map<String, Object> koseiRow : koseiRows) {
                    Mcm1001pViewDto view = new Mcm1001pViewDto();
                    view.setKikikoseiNk(toStr(koseiRow.get("KIKIKOSEI_NK")));
                    view.setSeizomakerNk(toStr(koseiRow.get("SEIZOMAKER_NK")));
                    view.setKikihinmeiNk(toStr(koseiRow.get("KIKIHINMEI_NK")));
                    view.setKikikatashiki(toStr(koseiRow.get("KIKIKATASHIKI")));
                    Object suryo = koseiRow.get("SURYO_NM");
                    view.setSuryoNm(suryo != null ? new BigDecimal(suryo.toString()) : null);
                    view.setTehaiseiban(toStr(koseiRow.get("TEHAISEIBAN")));
                    allMeisaiList.add(view);
                    cursor++;
                }
                int endIndex = koseiRows.isEmpty() ? startIndex : cursor - 1;

                Mcm1001pHeaderDto header = new Mcm1001pHeaderDto();
                header.setIraiNo(mitsumori.getTmIraiNo());
                header.setTorihikisakiNk(mitsumori.getTorihikisakiNk());
                header.setNonyusakiNk(nonyusakiNk);
                header.setNonyusakijusyo1Nk(mitsumori.getNonyusakijusyo1Nk());
                header.setNonyusakijusyo2Nk(mitsumori.getNonyusakijusyo2Nk());
                header.setKaitokizitsuDt(formatDate(kaitokizitsuDt));
                header.setMitsumoriDt(formatDate(mitsumori.getMitsumoriDt()));
                header.setHosyuhoho(getHosyuhohoOptions().getOrDefault(hosyuhoho, hosyuhoho));
                // 【VB準拠】Mcm1002u2Screen.vb:1541-1545：NULL/空文字時は空欄
                header.setTenkenumu(tenkenumu == null || tenkenumu.isEmpty() ? "" : ("1".equals(tenkenumu) ? "点検あり" : "点検なし"));
                header.setKeiyakujikantai(nz(keiyakujikan.getKeiyakujikantai()) + "H");
                header.setTenkenkanobi(getTenkenkanoyobiOptions()
                    .getOrDefault(tenkenkanoyobi, tenkenkanoyobi));
                // 【VB準拠】Mcm1002u2Screen.vb:1557-1561：NULL/空文字時は空欄
                header.setYakanTenken(yakantaioumu == null || yakantaioumu.isEmpty() ? "" : ("1".equals(yakantaioumu) ? "夜間対応あり" : "夜間対応なし"));
                header.setStartIndex(startIndex);
                header.setEndIndex(endIndex);
                headerList.add(header);
            }

            delivery.setHeaderList(headerList);
            delivery.setMeisaiList(allMeisaiList);
            result.add(delivery);
        }
        return result;
    }

    private static String toStr(Object v) {
        return v == null ? null : v.toString();
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private static String formatDate(LocalDateTime dt) {
        if (dt == null) {
            return "";
        }
        return dt.format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
    }
}
