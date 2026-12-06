package com.daifuku.mcm.service;

import static com.daifuku.mcm.common.CustomerScreenSupport.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.BeanWrapperImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.daifuku.mcm.common.BaseService;
import com.daifuku.mcm.common.TantoNameResolver;
import com.daifuku.mcm.form.Mcm1004uForm;
import com.daifuku.mcm.form.Mcm1004uTabForm;
import com.daifuku.mcm.form.Mcm1004uTankaRow;
import com.daifuku.mcm.form.Mcm1004uTenkenRow;

/** 取引先見積内容。VBのTM期間・単価・点検を対象見積内で読み書きする。 */
@Service
public class Mcm1004uService extends BaseService {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Mcm2004uService permissions;
    /** [不具合461対応] 共通仕様3.3：登録者／更新者のログインID→担当者名変換は共通サービスを利用する。 */
    @Autowired private TantoNameResolver tantoNames;
    private static final String TANKA_BASE_SQL = "SELECT TMC.TM_KIKIKOSEI_ID, TMC.TM_IRAI_ID, TMC.KIKIKOSEI_ID, TMC.KIKIKOSEI_NK, TMC.SET_NM, TMC.TEHAISEIBAN, TMD.SEIZOMAKER_ID, TMD.SEIZOMAKER_NK, TMD.KIKIMEISAI_ID, TMD.KIKIHINMEI_NK, TMD.KIKIKATASHIKI, TMD.SURYO_NM, TMD.ATSUKAIKIKI_ID, TMD.TM_KIKIMEISAI_ID FROM MCM.MCM_TM_KIKIKOSEI TMC INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID LEFT JOIN MCM.MCM_MA_KIKIMEISAI MAF ON TMD.KIKIMEISAI_ID = MAF.KIKIMEISAI_ID LEFT JOIN MCM.MCM_MA_KIKIKOSEI MAE ON TMC.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID WHERE TMC.TM_IRAI_ID = ? ORDER BY TMC.HYOJIJUN, TMD.HYOJIJUN, MAE.HYOJIJUN, MAF.HYOJIJUN";
    private static final String TENKEN_BASE_SQL = "SELECT DISTINCT TMC.TM_IRAI_ID, TMD.TM_KIKIKOSEI_ID, TMA.TMC_TM_KIKIKOSEI_ID, VMA.MAM_OYAKIKIBUNRUI_CD AS OYAKIKIBUNRUI_CD, VMA.MAE_KIKIKOSEI_ID AS KIKIKOSEI_ID, VMA.MAE_KIKIKOSEI_NK AS KIKIKOSEI_NK, VMA.MAF_KIKIMEISAI_ID AS KIKIMEISAI_ID, VMA.MAF_KIKIHINMEI_NK AS KIKIHINMEI_NK, VMA.MAF_KIKIKATASHIKI AS KIKIKATASHIKI, VMA.MAE_HYOJIJUN, VMA.MAF_HYOJIJUN FROM MCM.MCM_TM_KIKIKOSEI TMC INNER JOIN MCM.MCM_TM_KIKIMEISAI TMD ON TMC.TM_KIKIKOSEI_ID = TMD.TM_KIKIKOSEI_ID INNER JOIN MCM.MCM_TM_OYAKOTAI_V TMA ON TMD.TM_KIKIMEISAI_ID = TMA.TMD_TM_KIKIMEISAI_ID INNER JOIN MCM.MCM_MA_OYAKOTAI_V VMA ON TMA.TMC_KIKIKOSEI_ID = VMA.MAE_KIKIKOSEI_ID AND TMA.MAM_OYAKIKIBUNRUI_CD = VMA.MAM_OYAKIKIBUNRUI_CD WHERE TMC.TM_IRAI_ID = ? ORDER BY VMA.MAE_HYOJIJUN, VMA.MAF_HYOJIJUN";
    public static final Map<String,String> METHODS = options("F","ｵﾝｻｲﾄ","S","ｾﾝﾄﾞﾊﾞｯｸ","C","ｺﾝﾃｯｸ製品","H","持ち帰り","I","ｽﾎﾟｯﾄ","T","TEL対応");
    public static final Map<String,String> SERVICES = options("1","1：維持保守","2","2：出張修理","3","3：持込修理","4","4：引取修理","5","5：ﾌﾟﾘﾝﾀ出張修理","6","6：ｿﾌﾄｻﾎﾟｰﾄｻｰﾋﾞｽ");
    public static final Map<String,String> DAYS = options("1","月～金","2","月～土","3","月～日","4","土・日");
    private static final Map<String,String> WEEK = options("1","日","2","月","3","火","4","水","5","木","6","金","7","土");
    private static Map<String,String> options(String...v){var m=new LinkedHashMap<String,String>();for(int i=0;i<v.length;i+=2)m.put(v[i],v[i+1]);return Collections.unmodifiableMap(m);}
    public boolean canView(String user,String screen){return Set.of("1","2").contains(Objects.toString(permissions.getAuthority(user,screen),"0"));}
    public boolean canUpdate(String user){return "2".equals(permissions.getAuthority(user,"MCM1004U"));}
    public boolean canUnlock(String user){return canUpdate(user)&&permissions.isMaintenance(user);}
    private static String str(Object value){return value==null?"":value instanceof BigDecimal n?n.stripTrailingZeros().toPlainString():value.toString();}
    private static BigDecimal num(Object v){return v==null?null:v instanceof BigDecimal n?n:new BigDecimal(v.toString());}
    private static BigDecimal bd(Object v){return v==null?null:new BigDecimal(str(v));}
    private static BigDecimal zero(BigDecimal v){return v==null?BigDecimal.ZERO:v;}
    private static LocalDate day(Object v){return v==null?null:v instanceof Timestamp t?t.toLocalDateTime().toLocalDate():v instanceof java.sql.Date d?d.toLocalDate():LocalDate.parse(v.toString().substring(0,10));}
    private static final DateTimeFormatter AUDIT_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");
    private static String audit(Object v){return v instanceof Timestamp t?t.toLocalDateTime().format(AUDIT_FMT):str(v);}
    private static String property(String col){var b=new StringBuilder();boolean upper=false;for(char c:col.toLowerCase(Locale.ROOT).toCharArray()){if(c=='_'){upper=true;continue;}b.append(upper?Character.toUpperCase(c):c);upper=false;}return b.toString();}
    private static <T>T map(T target,Map<String,Object> row){var b=new BeanWrapperImpl(target);for(var e:row.entrySet()){String p=property(e.getKey());if(!b.isWritableProperty(p))continue;Class<?> type=b.getPropertyType(p);Object v=e.getValue();if(type==String.class)v=audit(v);else if(type==LocalDate.class)v=day(v);else if(type==Long.class)v=v==null?null:num(v).longValueExact();else if(type==BigDecimal.class)v=v==null?null:new BigDecimal(str(v));b.setPropertyValue(p,v);}return target;}
    private static String state(String s){return switch(s){case "0"->"依頼";case "1"->"見積";case "2"->"契約";case "3"->"破棄";case "4"->"解約";case "9"->"作成中";default->s;};}

    private boolean computeViewFlg(BigDecimal id,int mode,boolean unlocked,String jotai,BigDecimal plantId){
        return mode!=2&&(unlocked||Set.of("0","1","9").contains(jotai)&&!checkUmMitsumori(id)&&!checkTkKiyaku(id)&&checkPlantId(id,plantId));
    }

    @Transactional(readOnly=true)
    public boolean isEditable(BigDecimal id,int mode,boolean unlocked){
        var rows=jdbc.queryForList("SELECT M.PLANT_ID,K.JOTAI FROM MCM.MCM_TM_MITSUMORI M JOIN MCM.MCM_TM_KEIYAKUJIKAN K ON K.TM_IRAI_ID=M.TM_IRAI_ID WHERE K.TM_KEIYAKUJIKAN_ID=?",id);
        if(rows.size()!=1)throw new IllegalStateException("対象の見積依頼がありません。検索画面から開き直してください。");
        return computeViewFlg(id,mode,unlocked,str(rows.get(0).get("JOTAI")),num(rows.get(0).get("PLANT_ID")));
    }

    private static Mcm1004uTankaRow buildTankaRow(Map<String,Object> base,Map<String,Object> tmf){
        var r=new Mcm1004uTankaRow();
        r.setTmKikikoseiId(bd(base.get("TM_KIKIKOSEI_ID")));
        r.setTmIraiId(bd(base.get("TM_IRAI_ID")));
        r.setKikikoseiId(bd(base.get("KIKIKOSEI_ID")));
        r.setKikikoseiNk(audit(base.get("KIKIKOSEI_NK")));
        r.setSetNm(bd(base.get("SET_NM")));
        r.setTehaiseiban(audit(base.get("TEHAISEIBAN")));
        r.setSeizomakerId(bd(base.get("SEIZOMAKER_ID")));
        r.setSeizomakerNk(audit(base.get("SEIZOMAKER_NK")));
        r.setKikimeisaiId(bd(base.get("KIKIMEISAI_ID")));
        r.setKikihinmeiNk(audit(base.get("KIKIHINMEI_NK")));
        r.setKikikatashiki(audit(base.get("KIKIKATASHIKI")));
        BigDecimal suryo=bd(base.get("SURYO_NM"));
        r.setSuryoNm(suryo);
        r.setAtsukaikikiId(bd(base.get("ATSUKAIKIKI_ID")));
        r.setTmKikimeisaiId(bd(base.get("TM_KIKIMEISAI_ID")));
        r.setShokai("照会");
        if(tmf==null){
            r.setTmKikanId(BigDecimal.ZERO);
            r.setHyojunKin(BigDecimal.ZERO);
            r.setHyojunkeiKin(BigDecimal.ZERO);
            r.setSikiriKin(BigDecimal.ZERO);
            r.setSikirikeiKin(BigDecimal.ZERO);
            r.setPackFlg("0");
            r.setKeiyakunaiyo("");
            r.setKeiyakuNo("");
            r.setTenkenumu("0");
            r.setHosyuhoho("");
            r.setServicekeitai("");
            r.setBiko("");
            r.setLastupdateBy("");
            r.setLastupdateDt("");
            r.setCreatedBy("");
            r.setCreatedDt("");
        }else{
            r.setTmTankaId(bd(tmf.get("TM_TANKA_ID")));
            BigDecimal kikan=bd(tmf.get("TM_KIKAN_ID"));
            r.setTmKikanId(kikan!=null?kikan:BigDecimal.ZERO);
            BigDecimal hyojun=zero(bd(tmf.get("HYOJUN_KIN")));
            BigDecimal sikiri=zero(bd(tmf.get("SIKIRI_KIN")));
            BigDecimal qty=zero(suryo);
            r.setHyojunKin(hyojun);
            r.setHyojunkeiKin(hyojun.multiply(qty));
            r.setSikiriKin(sikiri);
            r.setSikirikeiKin(sikiri.multiply(qty));
            Object pack=tmf.get("PACK_FLG");
            r.setPackFlg(pack!=null?audit(pack):"0");
            r.setKeiyakunaiyo(audit(tmf.get("KEIYAKUNAIYO")));
            r.setKeiyakuNo(audit(tmf.get("KEIYAKU_NO")));
            r.setTorihosyujikanId(bd(tmf.get("TORIHOSYUJIKAN_ID")));
            Object tenken=tmf.get("TENKENUMU");
            r.setTenkenumu(tenken!=null?audit(tenken):"0");
            r.setHosyuhoho(audit(tmf.get("HOSYUHOHO")));
            r.setServicekeitai(audit(tmf.get("SERVICEKEITAI")));
            r.setBiko(audit(tmf.get("BIKO")));
            r.setLastupdateBy(audit(tmf.get("LASTUPDATE_BY")));
            r.setLastupdateDt(audit(tmf.get("LASTUPDATE_DT")));
            r.setCreatedBy(audit(tmf.get("CREATED_BY")));
            r.setCreatedDt(audit(tmf.get("CREATED_DT")));
        }
        return r;
    }

    private static Mcm1004uTenkenRow buildTenkenRow(Map<String,Object> base,Map<String,Object> tmh){
        var r=new Mcm1004uTenkenRow();
        r.setTmKikikoseiId(bd(base.get("TM_KIKIKOSEI_ID")));
        r.setOyakikibunruiCd(audit(base.get("OYAKIKIBUNRUI_CD")));
        r.setKikikoseiId(bd(base.get("KIKIKOSEI_ID")));
        r.setKikikoseiNk(audit(base.get("KIKIKOSEI_NK")));
        r.setKikimeisaiId(bd(base.get("KIKIMEISAI_ID")));
        r.setKikihinmeiNk(audit(base.get("KIKIHINMEI_NK")));
        r.setKikikatashiki(audit(base.get("KIKIKATASHIKI")));
        r.setMaeHyojijun(bd(base.get("MAE_HYOJIJUN")));
        r.setMafHyojijun(bd(base.get("MAF_HYOJIJUN")));
        if(tmh==null){
            r.setTmKikanId(BigDecimal.ZERO);
            r.setTenkenkanoyobi("");
            r.setYakantaioumu("0");
            r.setBiko("");
            r.setCreatedDt("");
            r.setCreatedBy("");
            r.setLastupdateDt("");
            r.setLastupdateBy("");
        }else{
            BigDecimal kikan=bd(tmh.get("TM_KIKAN_ID"));
            r.setTmKikanId(kikan!=null?kikan:BigDecimal.ZERO);
            r.setTenkenkaisu(bd(tmh.get("TENKENKAISU")));
            r.setTenkenkanoyobi(audit(tmh.get("TENKENKANOYOBI")));
            Object yakan=tmh.get("YAKANTAIOUMU");
            r.setYakantaioumu(yakan!=null?audit(yakan):"0");
            r.setBiko(audit(tmh.get("BIKO")));
            r.setCreatedDt(audit(tmh.get("CREATED_DT")));
            r.setCreatedBy(audit(tmh.get("CREATED_BY")));
            r.setLastupdateDt(audit(tmh.get("LASTUPDATE_DT")));
            r.setLastupdateBy(audit(tmh.get("LASTUPDATE_BY")));
            r.setTmTenkenId(bd(tmh.get("TM_TENKEN_ID")));
        }
        return r;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Mcm1004uForm loadScreen(BigDecimal id,int mode,boolean unlocked){
        var rows=jdbc.queryForList("SELECT M.*,K.TM_KEIYAKUJIKAN_ID,K.KEIYAKUJIKANTAI,K.JOTAI FROM MCM.MCM_TM_MITSUMORI M JOIN MCM.MCM_TM_KEIYAKUJIKAN K ON K.TM_IRAI_ID=M.TM_IRAI_ID WHERE K.TM_KEIYAKUJIKAN_ID=?",id);
        if(rows.size()!=1)throw new IllegalStateException("対象の見積依頼がありません。検索画面から開き直してください。");
        var f=map(new Mcm1004uForm(),rows.get(0));f.setMitsumoriDt(f.getMitsumoriDt().split(" ")[0]);f.setSeniMotoKbn(mode);f.setLockReleaseFlg(unlocked);f.setJotaiDisplay(state(f.getJotai()));
        f.setViewFlg(computeViewFlg(id,mode,unlocked,f.getJotai(),f.getPlantId()));
        var periodsById=jdbc.queryForList("SELECT * FROM MCM.MCM_TM_KIKAN WHERE TM_KEIYAKUJIKAN_ID=? ORDER BY TM_KIKAN_ID",id);
        var periods=new ArrayList<Map<String,Object>>(periodsById);
        periods.sort(Comparator.comparing((Map<String,Object> r)->day(r.get("KAISI_DT")),Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(r->num(r.get("TM_KIKAN_ID")),Comparator.nullsFirst(Comparator.naturalOrder())));
        if(periods.isEmpty()){var tab=new Mcm1004uTabForm();tab.setTmKikanId(0L);f.getTabs().add(tab);}else for(var p:periods)f.getTabs().add(map(new Mcm1004uTabForm(),p));

        var baseTankaRows=jdbc.queryForList(TANKA_BASE_SQL,f.getTmIraiId());
        var allTankaTableRows=jdbc.queryForList("SELECT X.* FROM MCM.MCM_TM_TANKA X JOIN MCM.MCM_TM_KIKAN P ON P.TM_KIKAN_ID=X.TM_KIKAN_ID WHERE P.TM_KEIYAKUJIKAN_ID=? ORDER BY X.TM_TANKA_ID",id);
        var tankaMap=new LinkedHashMap<String,List<Map<String,Object>>>();
        for(var r:allTankaTableRows){
            String k=str(r.get("TM_KIKAN_ID"))+"/"+str(r.get("TM_KIKIMEISAI_ID"));
            tankaMap.computeIfAbsent(k,x->new ArrayList<>()).add(r);
        }

        var baseTenkenRows=jdbc.queryForList(TENKEN_BASE_SQL,f.getTmIraiId());
        var allTenkenTableRows=jdbc.queryForList("SELECT X.* FROM MCM.MCM_TM_TENKEN X JOIN MCM.MCM_TM_KIKAN P ON P.TM_KIKAN_ID=X.TM_KIKAN_ID WHERE P.TM_KEIYAKUJIKAN_ID=? ORDER BY X.TM_TENKEN_ID",id);
        var tenkenMap=new LinkedHashMap<String,List<Map<String,Object>>>();
        for(var r:allTenkenTableRows){
            String k=str(r.get("TM_KIKAN_ID"))+"/"+str(r.get("TM_KIKIKOSEI_ID"))+"/"+str(r.get("OYAKIKIBUNRUI_CD"));
            tenkenMap.computeIfAbsent(k,x->new ArrayList<>()).add(r);
        }

        for(int i=0;i<f.getTabs().size();i++){
            var tab=f.getTabs().get(i);tab.setTabLabel(i==0?"初回":(i+1)+"回");
            String kikanKey=String.valueOf(tab.getTmKikanId());
            for(var base:baseTankaRows){
                var matches=tankaMap.get(kikanKey+"/"+str(base.get("TM_KIKIMEISAI_ID")));
                if(matches==null||matches.isEmpty())tab.getTankaRows().add(buildTankaRow(base,null));
                else for(var tmf:matches)tab.getTankaRows().add(buildTankaRow(base,tmf));
            }
            var unique=new LinkedHashMap<String,Mcm1004uTenkenRow>();
            for(var base:baseTenkenRows){
                var matches=tenkenMap.get(kikanKey+"/"+str(base.get("TMC_TM_KIKIKOSEI_ID"))+"/"+str(base.get("OYAKIKIBUNRUI_CD")));
                if(matches==null||matches.isEmpty()){
                    var tr=buildTenkenRow(base,null);
                    unique.putIfAbsent(tenkenKey(tr),tr);
                }else{
                    for(var tmh:matches){
                        var tr=buildTenkenRow(base,tmh);
                        unique.putIfAbsent(tenkenKey(tr),tr);
                    }
                }
            }
            tab.setTenkenRows(new ArrayList<>(unique.values()));
            recalculate(tab);
        }
        var choices=new LinkedHashMap<String,String>();
        // 【変換元】McmTorihosyujikanDataTable_Sql.xml - ORDER BY HYOJIJUN ASC
        for(var r:jdbc.queryForList("SELECT * FROM MCM.MCM_MA_TORIHOSYUJIKAN WHERE TORIHIKISAKI_ID=? ORDER BY HYOJIJUN",f.getTorihikisakiId())){
            /*
             * 【不一致修正】元VB: McmTorihosyujikanDataTable_Sql.xml
             *   HOSYUJIKAN_DT || 'H' || DECODE(trim(HOSYU_KBN), NULL, '', '(' || HOSYU_KBN || ')')
             *   || ' ' || DECODE(KAISIYOBI, NULL, '', GETYOBI(KAISIYOBI) || '～' || GETYOBI(SYURYOYOBI))
             *   || ' ' || DECODE(KAISIJIKAN_DT, NULL, '', KAISIJIKAN_DT || '～' || SYURYOJIKAN_DT)
             *   || DECODE(REIGAIYOBI, NULL, '', ' (' || GETYOBI(REIGAIYOBI) || ' ' || REIGAIKAISIJIKAN_DT || '～' || REIGAISYURYOJIKAN_DT || ')')
             *
             *   VB版は「半角スペースの連結」がDECODEの外側にあるため、KAISIYOBI/KAISIJIKAN_DTが
             *   NULLでもその区切りスペース自体は必ず出力される（DECODE内部だけが空文字になる）。
             *   従来のWeb版はif文でスペースを含めて丸ごとスキップしており、
             *   例えばKAISIYOBIがNULLでKAISIJIKAN_DTがある場合に「8H9～18」のように
             *   スペースが欠落し数値がHOSYU_KBN側に直接連結されてしまう不具合があった。
             *   VB版と同様に、区切りスペースはDECODE内容の有無に関わらず常に連結する。
             */
            String label=str(r.get("HOSYUJIKAN_DT"))+"H";if(!str(r.get("HOSYU_KBN")).isBlank())label+="("+str(r.get("HOSYU_KBN"))+")";
            label+=" "+(r.get("KAISIYOBI")!=null?WEEK.getOrDefault(str(r.get("KAISIYOBI")),"")+"～"+WEEK.getOrDefault(str(r.get("SYURYOYOBI")),""):"");
            label+=" "+(r.get("KAISIJIKAN_DT")!=null?str(r.get("KAISIJIKAN_DT"))+"～"+str(r.get("SYURYOJIKAN_DT")):"");
            if(r.get("REIGAIYOBI")!=null)label+=" ("+WEEK.getOrDefault(str(r.get("REIGAIYOBI")),"")+" "+str(r.get("REIGAIKAISIJIKAN_DT"))+"～"+str(r.get("REIGAISYURYOJIKAN_DT"))+")";
            choices.put(str(r.get("TORIHOSYUJIKAN_ID")),label);
        }
        f.setHoshuOptions(choices);f.setRevision(revision(id,f.getTmIraiId(),periodsById,allTankaTableRows,allTenkenTableRows));
        resolveAuditNames(f);
        return f;
    }
    /**
     * [不具合461対応] 登録者／更新者を担当者名(MCM_MO_TANTO.TANTO_NK)で表示する。
     *   Web版はCREATED_BY/LASTUPDATE_BYにログインIDを保存し、VB版からの移行データは担当者名を保存しているため、
     *   保存値は変更せず表示時のみ変換する。担当者マスタに該当しない値（移行データの担当者名、SYSTEM等）は
     *   TantoNameResolverの仕様によりそのまま表示される。
     *   排他判定(revision)はDBの原値から計算済みであり、本変換の影響を受けない。
     */
    private void resolveAuditNames(Mcm1004uForm f){
        var ids=new ArrayList<String>();
        ids.add(f.getCreatedBy());ids.add(f.getLastupdateBy());
        for(var t:f.getTabs()){
            ids.add(t.getCreatedBy());ids.add(t.getLastupdateBy());
            for(var r:t.getTankaRows()){ids.add(r.getCreatedBy());ids.add(r.getLastupdateBy());}
            for(var r:t.getTenkenRows()){ids.add(r.getCreatedBy());ids.add(r.getLastupdateBy());}
        }
        Map<String,String> names=tantoNames.resolveAll(ids);
        f.setCreatedBy(auditName(f.getCreatedBy(),names));f.setLastupdateBy(auditName(f.getLastupdateBy(),names));
        for(var t:f.getTabs()){
            t.setCreatedBy(auditName(t.getCreatedBy(),names));t.setLastupdateBy(auditName(t.getLastupdateBy(),names));
            for(var r:t.getTankaRows()){r.setCreatedBy(auditName(r.getCreatedBy(),names));r.setLastupdateBy(auditName(r.getLastupdateBy(),names));}
            for(var r:t.getTenkenRows()){r.setCreatedBy(auditName(r.getCreatedBy(),names));r.setLastupdateBy(auditName(r.getLastupdateBy(),names));}
        }
    }
    private static String auditName(String v,Map<String,String> names){if(v==null||v.isBlank())return v;return names.getOrDefault(v.trim(),v);}
    public boolean checkUmMitsumori(BigDecimal id){return Integer.valueOf(1).equals(jdbc.queryForObject("SELECT CASE WHEN EXISTS (SELECT 1 FROM MCM.MCM_UM_TANKA U JOIN MCM.MCM_TM_TANKA T ON T.TM_TANKA_ID=U.TM_TANKA_ID JOIN MCM.MCM_TM_KIKAN P ON P.TM_KIKAN_ID=T.TM_KIKAN_ID WHERE P.TM_KEIYAKUJIKAN_ID=?) THEN 1 ELSE 0 END",Integer.class,id));}
    public boolean checkTkKiyaku(BigDecimal id){return Integer.valueOf(1).equals(jdbc.queryForObject("SELECT CASE WHEN EXISTS (SELECT 1 FROM MCM.MCM_TM_MITSUMORI M JOIN MCM.MCM_TM_KEIYAKUJIKAN K ON K.TM_IRAI_ID=M.TM_IRAI_ID JOIN MCM.MCM_TM_KEIYAKU_NO_V V ON V.TMB_TM_KEIYAKUJIKAN_ID=K.TM_KEIYAKUJIKAN_ID JOIN MCM.MCM_MA_NONYUSAKI N ON N.NONYUSAKI_ID=M.NONYUSAKI_ID WHERE K.TM_KEIYAKUJIKAN_ID=?) THEN 1 ELSE 0 END",Integer.class,id));}
    public boolean checkPlantId(BigDecimal id,BigDecimal plant){var ids=jdbc.queryForList("SELECT DISTINCT A.PLANT_ID FROM MCM.MCM_TM_KEIYAKUJIKAN K JOIN MCM.MCM_TM_KIKIKOSEI C ON C.TM_IRAI_ID=K.TM_IRAI_ID JOIN MCM.MCM_MA_KIKIKOSEI A ON A.KIKIKOSEI_ID=C.KIKIKOSEI_ID WHERE K.TM_KEIYAKUJIKAN_ID=?",BigDecimal.class,id);return ids.size()==1&&same(ids.get(0),plant);}
    private String revision(BigDecimal id,BigDecimal irai,List<Map<String,Object>> periodsById,List<Map<String,Object>> allTankaTableRows,List<Map<String,Object>> allTenkenTableRows){
        var values=new ArrayList<Object>();
        values.add(jdbc.queryForList("SELECT * FROM MCM.MCM_TM_MITSUMORI WHERE TM_IRAI_ID=?",irai));
        values.add(jdbc.queryForList("SELECT * FROM MCM.MCM_TM_KEIYAKUJIKAN WHERE TM_KEIYAKUJIKAN_ID=?",id));
        values.add(periodsById);
        values.add(allTankaTableRows);
        values.add(allTenkenTableRows);
        values.add(jdbc.queryForList("SELECT * FROM MCM.MCM_TM_KIKIKOSEI WHERE TM_IRAI_ID=? ORDER BY TM_KIKIKOSEI_ID",irai));
        values.add(jdbc.queryForList("SELECT D.* FROM MCM.MCM_TM_KIKIMEISAI D JOIN MCM.MCM_TM_KIKIKOSEI C ON C.TM_KIKIKOSEI_ID=D.TM_KIKIKOSEI_ID WHERE C.TM_IRAI_ID=? ORDER BY D.TM_KIKIMEISAI_ID",irai));
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(values.toString().getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static String tenkenKey(Mcm1004uTenkenRow r){return str(r.getTmKikikoseiId())+"/"+str(r.getOyakikibunruiCd());}
    public static void recalculate(Mcm1004uTabForm t){BigDecimal h=BigDecimal.ZERO,s=BigDecimal.ZERO;for(var r:t.getTankaRows()){r.setHyojunkeiKin(zero(r.getHyojunKin()).multiply(zero(r.getSuryoNm())));r.setSikirikeiKin(zero(r.getSikiriKin()).multiply(zero(r.getSuryoNm())));h=h.add(r.getHyojunkeiKin());s=s.add(r.getSikirikeiKin());}t.setHyojungokeiKin(h);t.setSikirisyokeiKin(s);t.setSikirigokeiKin(s.subtract(zero(t.getSyusseinebikiKin())));}
    public List<String> validatePeriods(List<Mcm1004uTabForm> tabs){
        var errors=new ArrayList<String>();if(tabs==null||tabs.isEmpty()){errors.add("期間がありません。");return errors;}
        for(int i=0;i<tabs.size();i++){var t=tabs.get(i);if(t.getKaisiDt()==null){errors.add((i+1)+"番目の期間の開始日は必須です。");continue;}if(t.getKaisiDt().getYear()<1||t.getKaisiDt().getYear()>9999||t.getSyuryoDt()!=null&&(t.getSyuryoDt().getYear()<1||t.getSyuryoDt().getYear()>9999))errors.add("期間は1～9999年で指定してください。");if(i<tabs.size()-1&&t.getSyuryoDt()==null)errors.add("最終期間以外の終了日は必須です。");if(t.getSyuryoDt()!=null&&t.getKaisiDt().isAfter(t.getSyuryoDt()))errors.add("開始日は終了日以前に設定してください。");if(i>0&&tabs.get(i-1).getSyuryoDt()!=null&&!tabs.get(i-1).getSyuryoDt().plusDays(1).equals(t.getKaisiDt()))errors.add("前の期間の終了日の翌日を開始日にしてください。");}return errors;
    }
    public List<String> validateForTabAdd(Mcm1004uForm f){
        var e=validatePeriods(f.getTabs());
        if(!e.isEmpty())return e;
        var t=f.getTabs().get(f.getTabs().size()-1);
        if(t.getSyuryoDt()==null)e.add("タブを追加するには最終期間の終了日が必要です。");
        // [不具合365対応] "9999/12/31"はエラー（処理中断）ではなくMSG_0016警告として扱うため、
        // ここではブロッキングエラーに含めない（addNewTab側でExit Sub相当なしの継続処理として判定する）
        return e;
    }
 // [不具合365対応] MSG_0016: "9999/12/31"以降の期間は設定できません
    private static final String MSG_0016 = "\"9999/12/31\"以降の期間は設定できません";

    /**
     * [不具合365対応] VB版 Mcm1004uScreen.vb TabTsuikaButton_Click 準拠。
     * 最終期間の終了日が"9999/12/31"の場合はMSG_0016を警告表示するが、
     * VB版にExit Subが存在しないため処理（タブ追加）は継続する。
     * 戻り値：警告メッセージ（該当なしはnull）。呼び出し元(Controller)でinfoMessageとして表示する。
     */
    public String addNewTab(Mcm1004uForm f){
        var errors=validateForTabAdd(f);
        if(!errors.isEmpty())throw new IllegalStateException(String.join(" ",errors));
        var last=f.getTabs().get(f.getTabs().size()-1);
        // [不具合365対応] "9999/12/31"の翌日(年10000)はDATE型/DateTimeの表現可能範囲を
        // 超えるため自動計算しない。警告のみ表示し、開始日は空欄のままタブを追加する。
        // これにより「登録」実行時はvalidatePeriods()の必須入力チェックで
        // 正しくブロックされ、不正な日付が保存されることを防ぐ。
        boolean overMax = last.getSyuryoDt().equals(LocalDate.of(9999,12,31));
        String warning = overMax ? MSG_0016 : null;
        var t=copy(last);
        t.setTmKikanId(0L);
        t.setTabLabel((f.getTabs().size()+1)+"回");
        t.setKaisiDt(overMax ? null : last.getSyuryoDt().plusDays(1));
        t.setSyuryoDt(null);
        t.setCreatedDt("");t.setCreatedBy("");t.setLastupdateDt("");t.setLastupdateBy("");
        for(var r:t.getTankaRows()){r.setTmTankaId(null);r.setTmKikanId(BigDecimal.ZERO);}
        for(var r:t.getTenkenRows()){r.setTmTenkenId(null);r.setTmKikanId(BigDecimal.ZERO);}
        f.getTabs().add(t);
        f.setSelectedIndex(f.getTabs().size()-1);
        return warning;
    }
    public void adjustDates(Mcm1004uForm f,int i,String field){
        if(i<0||i>=f.getTabs().size())throw new IllegalStateException(EXPIRED);
        var t=f.getTabs().get(i);
        if("start".equals(field)&&i>0){
            var prev=f.getTabs().get(i-1);
            if(t.getKaisiDt()==null||prev.getKaisiDt()==null||prev.getSyuryoDt()==null||!t.getKaisiDt().isAfter(prev.getKaisiDt())||t.getKaisiDt().isAfter(prev.getSyuryoDt().plusDays(1)))throw new IllegalStateException("開始日は前の期間内から、前の終了日の翌日までで指定してください。");
            prev.setSyuryoDt(t.getKaisiDt().minusDays(1));
        }else if("end".equals(field)&&i<f.getTabs().size()-1){
            var next=f.getTabs().get(i+1);
            // [不具合460対応] VB版 SyuryoDtHenkoLeave 準拠で終了日変更時の空欄は MSG_0116E とする。
            // 画面JSで送信前に止めるが、JS無効・直接POST時も後続タブを更新しないようここでも中断する。
            // 登録時の必須チェック（validatePeriods / 1004-16）の文言は変更しない。
            if(t.getSyuryoDt()==null)throw new IllegalStateException(t.getTabLabel()+"タブの終了日は必須項目です。");
            if(next.getSyuryoDt()!=null&&(t.getSyuryoDt().isBefore(next.getKaisiDt())||!t.getSyuryoDt().isBefore(next.getSyuryoDt())))throw new IllegalStateException("終了日は次の期間の開始日から、終了日の前日までで指定してください。");
            next.setKaisiDt(t.getSyuryoDt().plusDays(1));
        }else if(!Set.of("start","end").contains(field))throw new IllegalStateException(EXPIRED);
        var errors=validatePeriods(f.getTabs());if(!errors.isEmpty())throw new IllegalStateException(String.join(" ",errors));
    }

    /** The caller passes a server-side draft; posted IDs, totals and edit permissions are never bound. */
    @Transactional(isolation=Isolation.SERIALIZABLE)
    public void updateAll(Mcm1004uForm draft,String user){
        if(!canUpdate(user)||draft.isLockReleaseFlg()&&!canUnlock(user))throw new IllegalStateException("更新権限がありません。");
        jdbc.queryForList("SELECT TM_KEIYAKUJIKAN_ID FROM MCM.MCM_TM_KEIYAKUJIKAN WITH (UPDLOCK,HOLDLOCK) WHERE TM_KEIYAKUJIKAN_ID=?",draft.getTmKeiyakujikanId());
        var current=checkBeforeSave(draft);
        cleanSupplierEstimates();
        Timestamp now=Timestamp.from(Instant.now());
        saveTabs(draft,current,user,now);
    }

    /**
     * 登録前チェックのみを行う（登録処理・確認ダイアログの前に呼び出す）。
     * 【変換元】Mcm1004uScreen.vb - UpdateButton_Click()
     *   ① 変更チェック（変更なし → FWM_0010E）② 期間チェック ③ 処理続行確認ダイアログ（MSG_0007）の順。
     *   Web版は確認ダイアログを画面側で表示するため、①②をこのメソッドで先に行い、
     *   エラーが無い場合のみ画面で確認ダイアログを表示する。登録時（updateAll）にも同じチェックを再度行う。
     */
    @Transactional(readOnly=true)
    public void precheck(Mcm1004uForm draft,String user){
        if(!canUpdate(user)||draft.isLockReleaseFlg()&&!canUnlock(user))throw new IllegalStateException("更新権限がありません。");
        checkBeforeSave(draft);
    }

    private Mcm1004uForm checkBeforeSave(Mcm1004uForm draft){
        var current=loadScreen(draft.getTmKeiyakujikanId(),draft.getSeniMotoKbn(),draft.isLockReleaseFlg());
        if(!Objects.equals(current.getRevision(),draft.getRevision()))throw new IllegalStateException("他の操作で見積が更新されました。再読み込みして内容を確認してください。");
        if(!current.isViewFlg())throw new IllegalStateException("この見積は参照専用です。");
        var seen=new HashSet<Long>();for(var t:draft.getTabs()){
            Mcm1004uTabForm source;
            if(t.getTmKikanId()==null)throw new IllegalStateException(EXPIRED);
            if(t.getTmKikanId()==0)source=current.getTabs().get(current.getTabs().size()-1);else{if(!seen.add(t.getTmKikanId()))throw new IllegalStateException(EXPIRED);source=current.getTabs().stream().filter(p->Objects.equals(p.getTmKikanId(),t.getTmKikanId())).findFirst().orElseThrow(()->new IllegalStateException(EXPIRED));}
            validateRows(t,source,current);recalculate(t);
        }
        if(current.getTabs().stream().filter(t->t.getTmKikanId()!=0).anyMatch(t->!seen.contains(t.getTmKikanId())))throw new IllegalStateException(EXPIRED);
        // 【不一致修正】元VB: Mcm1004uScreen.UpdateButton_Click()
        //   変更チェック（checkChangedStatus）→ 変更が無ければ CPDataNotChangedException
        //   → CPComponentUtility で FWM_0010E「値が変更されていません。」（入力エラー）を表示。
        //   その後に期間チェック（checkKikan）を行う。従来はWeb独自の文言「データに変更がありません。」で、
        //   期間チェックが変更チェックより先に行われていたため、VB版の文言・順序に合わせる。
        if(!hasEditableChanges(draft,current))throw new IllegalStateException("値が変更されていません。");
        var errors=validatePeriods(draft.getTabs());if(!errors.isEmpty())throw new IllegalStateException(String.join(" ",errors));
        return current;
    }

    private void saveTabs(Mcm1004uForm draft,Mcm1004uForm current,String user,Timestamp now){
        for(var t:draft.getTabs()){
            boolean fresh=t.getTmKikanId()==0;BigDecimal period=fresh?nextId("MCM_TM_KIKAN","TM_KIKAN_ID"):BigDecimal.valueOf(t.getTmKikanId());
            var p=new LinkedHashMap<String,Object>();p.put("TM_KEIYAKUJIKAN_ID",draft.getTmKeiyakujikanId());p.put("KAISI_DT",t.getKaisiDt());p.put("SYURYO_DT",t.getSyuryoDt());p.put("TM_MITSUMORI_NO",t.getTmMitsumoriNo());p.put("KAITO_DT",t.getKaitoDt());p.put("HYOJUNGOKEI_KIN",t.getHyojungokeiKin());p.put("SIKIRISYOKEI_KIN",t.getSikirisyokeiKin());p.put("SYUSSEINEBIKI_KIN",zero(t.getSyusseinebikiKin()));p.put("SIKIRIGOKEI_KIN",t.getSikirigokeiKin());p.put("BIKO",t.getBiko());persist("MCM_TM_KIKAN","TM_KIKAN_ID",period,fresh,p,user,now);
            for(var r:t.getTankaRows()){
                var values=new LinkedHashMap<String,Object>();values.put("TM_KIKIMEISAI_ID",r.getTmKikimeisaiId());values.put("TM_KIKAN_ID",period);values.put("HYOJUN_KIN",zero(r.getHyojunKin()));values.put("SIKIRI_KIN",zero(r.getSikiriKin()));values.put("PACK_FLG",flag(r.getPackFlg()));values.put("KEIYAKUNAIYO",r.getKeiyakunaiyo());values.put("KEIYAKU_NO",r.getKeiyakuNo());values.put("TORIHOSYUJIKAN_ID",r.getTorihosyujikanId());values.put("TENKENUMU",flag(r.getTenkenumu()));values.put("HOSYUHOHO",r.getHosyuhoho());values.put("SERVICEKEITAI",r.getServicekeitai());values.put("BIKO",r.getBiko());boolean insert=fresh||r.getTmTankaId()==null;persist("MCM_TM_TANKA","TM_TANKA_ID",insert?nextId("MCM_TM_TANKA","TM_TANKA_ID"):r.getTmTankaId(),insert,values,user,now);
            }
            for(var r:t.getTenkenRows()){
                var values=new LinkedHashMap<String,Object>();values.put("TM_KIKIKOSEI_ID",r.getTmKikikoseiId());values.put("TM_KIKAN_ID",period);values.put("OYAKIKIBUNRUI_CD",r.getOyakikibunruiCd());values.put("TENKENKAISU",zero(r.getTenkenkaisu()));values.put("TENKENKANOYOBI",r.getTenkenkanoyobi());values.put("YAKANTAIOUMU",flag(r.getYakantaioumu()));values.put("BIKO",r.getBiko());boolean insert=fresh||r.getTmTenkenId()==null;persist("MCM_TM_TENKEN","TM_TENKEN_ID",insert?nextId("MCM_TM_TENKEN","TM_TENKEN_ID"):r.getTmTenkenId(),insert,values,user,now);
            }
        }
        String status=Set.of("0","9").contains(current.getJotai())?"1":current.getJotai();
        if(jdbc.update("UPDATE MCM.MCM_TM_KEIYAKUJIKAN SET JOTAI=?,LASTUPDATE_DT=?,LASTUPDATE_BY=? WHERE TM_KEIYAKUJIKAN_ID=?",status,now,user,draft.getTmKeiyakujikanId())!=1)throw new IllegalStateException(EXPIRED);
    }
    /** Compare editable values only: selection, audit data and decimal display scale are not edits. */
    private boolean hasEditableChanges(Mcm1004uForm draft,Mcm1004uForm current){
        if(draft.getTabs().size()!=current.getTabs().size())return true;
        for(var t:draft.getTabs()){
            if(t.getTmKikanId()==0)return true;
            var old=current.getTabs().stream().filter(p->Objects.equals(p.getTmKikanId(),t.getTmKikanId())).findFirst().orElseThrow();
            if(!editable(t,"kaisiDt","syuryoDt","tmMitsumoriNo","kaitoDt","biko","syusseinebikiKin").equals(editable(old,"kaisiDt","syuryoDt","tmMitsumoriNo","kaitoDt","biko","syusseinebikiKin")))return true;
            for(var r:t.getTankaRows()){
                var previous=old.getTankaRows().stream().filter(p->same(p.getTmKikimeisaiId(),r.getTmKikimeisaiId())).findFirst().orElseThrow();
                String[] fields={"hyojunKin","sikiriKin","packFlg","keiyakunaiyo","torihosyujikanId","tenkenumu","hosyuhoho","servicekeitai","biko"};
                if(!editable(r,fields).equals(editable(previous,fields)))return true;
            }
            for(var r:t.getTenkenRows()){
                var previous=old.getTenkenRows().stream().filter(p->tenkenKey(p).equals(tenkenKey(r))).findFirst().orElseThrow();
                String[] fields={"tenkenkaisu","tenkenkanoyobi","yakantaioumu","biko"};
                if(!editable(r,fields).equals(editable(previous,fields)))return true;
            }
        }
        return false;
    }
    private List<String> editable(Object row,String...fields){
        var bean=new BeanWrapperImpl(row);var values=new ArrayList<String>();
        for(String field:fields){Object v=bean.getPropertyValue(field);
            if(Set.of("packFlg","tenkenumu","yakantaioumu").contains(field))values.add(flag((String)v));
            else if(bean.getPropertyType(field)==BigDecimal.class&&!field.endsWith("Id"))values.add(str(zero((BigDecimal)v)));
            else values.add(str(v));
        }
        return values;
    }
    /** VB MCM_CLEAN_PAC.SP_TM: same nine predicates/order, in the save transaction.
     * SERIALIZABLE prevents dirty reads of another writer's uncommitted parent rows.
     * Validation/no-change failures never delete data; later save failures roll this back too.
     */
    private void cleanSupplierEstimates(){
        String[][] relations={
            {"MCM_TM_MITSUMORI","MCM_TM_KIKIKOSEI","TM_IRAI_ID","TM_IRAI_ID"},
            {"MCM_TM_MITSUMORI","MCM_TM_KEIYAKUJIKAN","TM_IRAI_ID","TM_IRAI_ID"},
            {"MCM_TM_KEIYAKUJIKAN","MCM_TM_MITSUMORI","TM_IRAI_ID","TM_IRAI_ID"},
            {"MCM_TM_KIKIKOSEI","MCM_TM_MITSUMORI","TM_IRAI_ID","TM_IRAI_ID"},
            {"MCM_TM_KIKIMEISAI","MCM_TM_KIKIKOSEI","TM_KIKIKOSEI_ID","TM_KIKIKOSEI_ID"},
            {"MCM_TM_KOTAIMEISAI","MCM_TM_KIKIMEISAI","TM_KIKIMEISAI_ID","TM_KIKIMEISAI_ID"},
            {"MCM_TM_TANKA","MCM_TM_KIKIMEISAI","TM_KIKIMEISAI_ID","TM_KIKIMEISAI_ID"},
            {"MCM_TM_KIKAN","MCM_TM_KEIYAKUJIKAN","TM_KEIYAKUJIKAN_ID","TM_KEIYAKUJIKAN_ID"},
            {"MCM_TM_TENKEN","MCM_TM_KIKIKOSEI","TM_KIKIKOSEI_ID","TM_KIKIKOSEI_ID"}
        };
        for(var r:relations)jdbc.update("DELETE FROM MCM."+r[0]+" WHERE NOT EXISTS (SELECT 1 FROM MCM."+r[1]+" P WHERE P."+r[3]+"=MCM."+r[0]+"."+r[2]+")");
    }
    private void validateRows(Mcm1004uTabForm t,Mcm1004uTabForm source,Mcm1004uForm f){
        length(t.getTmMitsumoriNo(),20);length(t.getBiko(),4000);amount(t.getSyusseinebikiKin());if(t.getKaitoDt()!=null&&(t.getKaitoDt().getYear()<1||t.getKaitoDt().getYear()>9999))throw new IllegalStateException("回答日の年が範囲外です。");
        if(t.getTankaRows().size()!=source.getTankaRows().size()||t.getTenkenRows().size()!=source.getTenkenRows().size())throw new IllegalStateException(EXPIRED);
        var keys=new HashSet<String>();for(var r:t.getTankaRows()){
            if(!keys.add(str(r.getTmKikimeisaiId())))throw new IllegalStateException(EXPIRED);var old=source.getTankaRows().stream().filter(x->same(x.getTmKikimeisaiId(),r.getTmKikimeisaiId())).findFirst().orElseThrow(()->new IllegalStateException(EXPIRED));
            if(t.getTmKikanId()!=0&&!Objects.equals(old.getTmTankaId(),r.getTmTankaId()))throw new IllegalStateException(EXPIRED);r.setSuryoNm(old.getSuryoNm());amount(r.getHyojunKin());amount(r.getSikiriKin());flag(r.getPackFlg());flag(r.getTenkenumu());length(r.getKeiyakunaiyo(),400);length(r.getBiko(),4000);choice(r.getHosyuhoho(),old.getHosyuhoho(),METHODS);choice(r.getServicekeitai(),old.getServicekeitai(),SERVICES);choice(str(r.getTorihosyujikanId()),str(old.getTorihosyujikanId()),f.getHoshuOptions());
        }
        keys.clear();for(var r:t.getTenkenRows()){if(!keys.add(tenkenKey(r)))throw new IllegalStateException(EXPIRED);var old=source.getTenkenRows().stream().filter(x->tenkenKey(x).equals(tenkenKey(r))).findFirst().orElseThrow(()->new IllegalStateException(EXPIRED));if(t.getTmKikanId()!=0&&!Objects.equals(old.getTmTenkenId(),r.getTmTenkenId()))throw new IllegalStateException(EXPIRED);amount(r.getTenkenkaisu());flag(r.getYakantaioumu());choice(r.getTenkenkanoyobi(),old.getTenkenkanoyobi(),DAYS);length(r.getBiko(),4000);}
    }
    private static void choice(String v,String old,Map<String,String> choices){if(v!=null&&!v.isBlank()&&!choices.containsKey(v)&&!Objects.equals(v,old))throw new IllegalStateException("選択項目の値が正しくありません。");}
    private static void length(String s,int n){if(s!=null&&s.length()>n)throw new IllegalStateException("入力文字数が上限を超えています（"+n+"文字）。");}
    private static void amount(BigDecimal n){if(n!=null&&(n.signum()<0||n.stripTrailingZeros().scale()>6||n.abs().compareTo(BigDecimal.TEN.pow(22))>=0))throw new IllegalStateException("金額・回数は0以上、小数6桁以内で入力してください。");}
    private static String flag(String v){if(v==null||v.isBlank())return "0";if(!Set.of("0","1").contains(v))throw new IllegalStateException("チェック項目の値が正しくありません。");return v;}
    private BigDecimal nextId(String table,String id){return jdbc.queryForObject("SELECT COALESCE(MAX("+id+"),0)+1 FROM MCM."+table+" WITH (UPDLOCK,HOLDLOCK)",BigDecimal.class);}
    private void persist(String table,String pk,BigDecimal id,boolean insert,LinkedHashMap<String,Object> values,String user,Timestamp now){
        values.put("LASTUPDATE_DT",now);values.put("LASTUPDATE_BY",user);
        if(insert){values.put(pk,id);values.put("CREATED_DT",now);values.put("CREATED_BY",user);String sql="INSERT INTO MCM."+table+" ("+String.join(",",values.keySet())+") VALUES ("+String.join(",",Collections.nCopies(values.size(),"?"))+")";if(jdbc.update(sql,values.values().toArray())!=1)throw new IllegalStateException(EXPIRED);}
        else{var args=new ArrayList<Object>(values.values());args.add(id);if(jdbc.update("UPDATE MCM."+table+" SET "+String.join(",",values.keySet().stream().map(k->k+"=?").toList())+" WHERE "+pk+"=?",args.toArray())!=1)throw new IllegalStateException(EXPIRED);}
    }
}
