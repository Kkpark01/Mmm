package com.daifuku.mcm.service;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.daifuku.mcm.form.Mcm2005uForm;
import com.daifuku.mcm.repository.Mcm2005uRepository;
import static com.daifuku.mcm.common.CustomerScreenSupport.*;
@Service
public class Mcm2005uService {
    @Autowired private Mcm2005uRepository repo;
    @Autowired private Mcm2003uService estimates;
    @Autowired private McmCustomerTotalsService totals;
    @Autowired private McmCustomerIntegrityService integrity;

    /** [改修479] 登録者・更新者の表示名変換（共通仕様3.3） */
    @Autowired private com.daifuku.mcm.common.TantoNameResolver tantoNames;

    /** [改修479] 期間・ブランド期間・機器明細の登録者／更新者の表示名。Form・保存値は変更しない。 */
    public java.util.Map<String,String> auditNames(Mcm2005uForm f) {
        var values=new java.util.ArrayList<String>();
        for(var meta:java.util.Arrays.asList(f.getPeriodMeta(),f.getBrandPeriodMeta()))
            if(meta!=null){values.add(java.util.Objects.toString(meta.get("CREATED_BY"),null));values.add(java.util.Objects.toString(meta.get("LASTUPDATE_BY"),null));}
        for(var r:f.getTankaRows()){values.add(r.getCreatedBy());values.add(r.getLastupdateBy());}
        var names=tantoNames.resolveAll(values);
        var result=new java.util.HashMap<String,String>();
        for(String v:values)if(v!=null&&!v.isBlank())result.put(v,names.getOrDefault(v.trim(),v));
        return result;
    }

    @Transactional(readOnly=true)
    public Mcm2005uForm load(BigDecimal brand,BigDecimal period){
        if(brand==null&&period==null)throw new IllegalStateException(EXPIRED);
        if(brand==null)brand=repo.findBrandIdByMitsumoriId(period);
        if(period==null)period=repo.findMitsumoriIdByBrandId(brand);
        var f=new Mcm2005uForm();f.setUmKihonBrandId(brand);f.setUmMitsumoriId(period);
        repo.fillVersion(f);repo.fillKihonBrand(f,brand);repo.fillMitsumori(f,period);repo.fillJotai(f,f.getUmKihonMitsumoriId());repo.fillBrand(f,period,brand);
        var tankaRows=repo.findTankaRows(period,brand);
        var hourNameMap=repo.hourNames(tankaRows.stream().map(Mcm2005uForm.TankaRowForm::getTorihosyujikanId).toList());
        for(var row:tankaRows){
            BigDecimal hid=row.getTorihosyujikanId();
            row.setTorihosyujikanNk(hid==null||hid.signum()==0?"":hourNameMap.getOrDefault(hid.stripTrailingZeros(),"設定を確認してください"));
        }
        f.setTankaRows(tankaRows);
        f.setHeader(estimates.loadForDetail(f.getUmKihonMitsumoriId()));repo.fillLayout(f);return f;
    }
    @Transactional
    public String save(Mcm2005uForm f,String user){
        var h=estimates.load(f.getUmKihonMitsumoriId());h.setLastupdateDt(f.getVersion());estimates.requireEditable(h);
        var current=load(f.getUmKihonBrandId(),f.getUmMitsumoriId());
        if(!same(f.getUmKihonMitsumoriId(),current.getUmKihonMitsumoriId())||isReadOnly(current))throw new IllegalStateException(EXPIRED);
        if(f.getTankaRows()==null||f.getTankaRows().size()!=current.getTankaRows().size())throw new IllegalStateException(EXPIRED);
        var seen=new HashSet<BigDecimal>();
        for(var row:f.getTankaRows()){
            var original=current.getTankaRows().stream().filter(r->same(r.getUmTankaId(),row.getUmTankaId())).findFirst().orElseThrow(()->new IllegalStateException(EXPIRED));
            if(!seen.add(row.getUmTankaId().stripTrailingZeros()))throw new IllegalStateException(EXPIRED);
            // DBの参照単価・数量を採用する。改ざんされた送信値を計算に使わない。
            row.setHyojunKin(original.getHyojunKin());row.setSikiriKin(original.getSikiriKin());row.setSuryoNm(original.getSuryoNm());
            if(row.getDaifukuhosyujikanId()!=null && repo.hours().stream().noneMatch(r->same(row.getDaifukuhosyujikanId(),(BigDecimal)r.get("TORIHOSYUJIKAN_ID"))))throw new IllegalStateException("ダイフクの保守時間を選択してください。");
            totals.checkHours(original.getTorihosyujikanId(),row.getDaifukuhosyujikanId());
            if(row.getTenkenyobi()!=null&&!row.getTenkenyobi().isBlank()&&!List.of("1","2","3","4").contains(row.getTenkenyobi()))throw new IllegalStateException("点検曜日を確認してください。");
            if(row.getHosyuhoho()!=null&&!row.getHosyuhoho().isBlank()&&!List.of("F","S","C","H","I","T").contains(row.getHosyuhoho()))throw new IllegalStateException("保守方法を確認してください。");
            amount(row.getTenkenkaisu(),"点検回数",false);length(row.getTenkenyobi(),1);length(row.getHosyuhoho(),2);length(row.getKeiyakunaiyo(),400);length(row.getKeiyakuNo(),50);length(row.getBiko(),4000);
            repo.updateTanka(row,user);
        }
        if(f.getChoseiKin()==null)f.setChoseiKin(BigDecimal.ZERO);amount(f.getChoseiKin(),"調整費",true);length(f.getMitsumorichuki(),1000);length(f.getBiko(),4000);
        if(f.isHeaderEdited()){length(f.getHeader().getIraitantoNk(),80);length(f.getHeader().getSofutantoNk(),80);length(f.getPeriodBiko(),4000);repo.updateHeader(f,user);}
        repo.mergeBrand(f,user);integrity.estimate(f.getUmKihonMitsumoriId());totals.recalculate(f.getUmKihonMitsumoriId(),user);
        return estimates.load(f.getUmKihonMitsumoriId()).getLastupdateDt();
    }
    /**
     * 全ブランドの保留入力を同一トランザクションで登録する。
     * 【変換元】Mcm2005uScreen.UpdateButton_Click（変更チェック → 全タブの入力値チェック → 更新）
     */
    @Transactional
    public String saveWorkspace(java.util.List<Mcm2005uForm> forms,String user){
        if(forms.isEmpty())throw new IllegalStateException(EXPIRED);
        String version=forms.get(0).getVersion();BigDecimal parent=forms.get(0).getUmKihonMitsumoriId();
        for(var f:forms)if(!same(parent,f.getUmKihonMitsumoriId())||!java.util.Objects.equals(version,f.getVersion()))throw new IllegalStateException("見積情報が変更されています。開き直して確認してください。");
        // VBのcheckChangedStatus相当。どのブランドにも変更が無ければ登録しない。
        if(forms.stream().noneMatch(this::isChanged))throw new IllegalStateException("変更がありません。");
        // VBのCheckUpdateButton相当。表示していないブランドの保守時間も確認する。
        checkOtherBrandHours(forms);
        for(var f:forms){f.setVersion(version);version=save(f,user);}return version;
    }

    /** 入力内容がDBの現在値と異なるかを判定する。比較対象は登録処理が書き込む項目に限る。 */
    private boolean isChanged(Mcm2005uForm f){
        var current=load(f.getUmKihonBrandId(),f.getUmMitsumoriId());
        if(f.isHeaderEdited()
            &&(!nullSafe(f.getHeader().getIraitenpoId(),current.getHeader().getIraitenpoId())
                ||!nullSafe(f.getHeader().getSofutenpoId(),current.getHeader().getSofutenpoId())
                ||!text(f.getHeader().getIraitantoNk()).equals(text(current.getHeader().getIraitantoNk()))
                ||!text(f.getHeader().getSofutantoNk()).equals(text(current.getHeader().getSofutantoNk()))
                ||!text(f.getPeriodBiko()).equals(text(current.getPeriodBiko()))))return true;
        if(!text(f.getMitsumorichuki()).equals(text(current.getMitsumorichuki()))
            ||!text(f.getBiko()).equals(text(current.getBiko()))
            ||zero(f.getChoseiKin()).compareTo(zero(current.getChoseiKin()))!=0
            ||f.getDremosFlg()!=current.getDremosFlg()
            ||f.getRemoteFlg()!=current.getRemoteFlg())return true;
        for(var row:f.getTankaRows()){
            var original=current.getTankaRows().stream().filter(r->same(r.getUmTankaId(),row.getUmTankaId())).findFirst().orElse(null);
            if(original==null)return true;
            if(!nullSafe(row.getDaifukuhosyujikanId(),original.getDaifukuhosyujikanId())
                ||!nullSafe(row.getTenkenkaisu(),original.getTenkenkaisu())
                ||!text(row.getTenkenyobi()).equals(text(original.getTenkenyobi()))
                ||!text(row.getHosyuhoho()).equals(text(original.getHosyuhoho()))
                ||row.getPackFlg()!=original.getPackFlg()
                ||!text(row.getKeiyakunaiyo()).equals(text(original.getKeiyakunaiyo()))
                ||!text(row.getKeiyakuNo()).equals(text(original.getKeiyakuNo()))
                ||!text(row.getBiko()).equals(text(original.getBiko())))return true;
        }
        return false;
    }

    /**
     * 入力していないブランドの保守時間の整合性を確認する。
     * 入力のあるブランドは save() が同じ検証を行うため対象外。
     * VB同様に取引先の時間内かどうかだけを見て、未設定行は対象にしない。
     */
    private void checkOtherBrandHours(java.util.List<Mcm2005uForm> forms){
        BigDecimal parent=forms.get(0).getUmKihonMitsumoriId(),period=forms.get(0).getUmMitsumoriId();
        for(var brand:estimates.load(parent).getBrandRows()){
            if(forms.stream().anyMatch(f->same(f.getUmKihonBrandId(),brand.getUmKihonBrandId())))continue;
            for(var row:repo.findTankaRows(period,brand.getUmKihonBrandId())){
                if(row.getDaifukuhosyujikanId()==null||row.getDaifukuhosyujikanId().signum()==0)continue;
                try{totals.checkHours(row.getTorihosyujikanId(),row.getDaifukuhosyujikanId());}
                catch(IllegalStateException ex){
                    throw new IllegalStateException("「"+text(brand.getBrandsyosaiNk())+"」の保守時間を確認してください。"+ex.getMessage());
                }
            }
        }
    }

    /** 比較用。未入力はnullと空文字を同一視し、複数行入力の改行表現の違いは差分にしない。 */
    private static String text(String v){return v==null?"":v.replace("\r\n","\n").replace("\r","\n");}
    private static BigDecimal zero(BigDecimal v){return v==null?BigDecimal.ZERO:v;}
    private static boolean nullSafe(BigDecimal a,BigDecimal b){return a==null?b==null:b!=null&&a.compareTo(b)==0;}
    private void length(String v,int max){if(v!=null&&v.length()>max)throw new IllegalStateException("入力文字数が上限（"+max+"文字）を超えています。");}
    private void amount(BigDecimal v,String name,boolean signed){if(v!=null&&((!signed&&v.signum()<0)||v.stripTrailingZeros().scale()>0||v.abs().compareTo(new BigDecimal("999999999999"))>0))throw new IllegalStateException(name+"は範囲内の整数で入力してください。");}
    public boolean isReadOnly(Mcm2005uForm f){return List.of("3","4").contains(String.valueOf(f.getJotai()))||List.of("1","2","3").contains(String.valueOf(f.getSyouninJotai()));}
    public List<Map<String,Object>> tenpoChoices(){return repo.tenpoChoices();}
    public List<Map<String,Object>> hours(){return repo.hours();}
}
