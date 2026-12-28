package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.DateUtils;
import com.daifuku.mcm.common.TantoNameResolver;
import com.daifuku.mcm.common.Mcm0013uConstants;
import com.daifuku.mcm.dto.Mcm0014uDeliveryDto;
import com.daifuku.mcm.form.Mcm0013uForm;
import com.daifuku.mcm.service.ComboBoxDataService;
import com.daifuku.mcm.service.Mcm0013uService;

/** 納入機器マスタ。画面操作はセッション内、DB更新は登録時の一括処理のみ。 */
@Controller
@RequestMapping("/mcm0013u")
public class Mcm0013uController extends BaseController {
    /**
     * タブごとの作業中データ（Works）のセッションの属性名。
     *   【通番785・VB版準拠】名前に画面ID（mcm0013u）を入れず、BaseController の画面状態の破棄（clearMcmSession。
     *   メニュー・MCM0010U を開いた時）の対象にも入れない（従来の mcm0013uForm は対象だったため、どのタブでメニュー・MCM0010U を
     *   開いても、すべてのタブの MCM0013U の作業中データが消え、次の操作がエラーになっていた。VB版はウィンドウごとに持ち、消えない）。
     *   作業中データはキー（workKey）で引き、キーの無い GET（画面を開いた時）は DB から読み直すため、消さなくても他の画面・
     *   他のタブが古いデータを使うことは無い。溜まり続けないよう、件数は MAX_WORKS で古い順に捨てる。
     */
    private static final String FORM="workStates.deliveredEquipmentMaster";
    /** 【調査用・一時】登録前の検証の所要時間ログ */
    private static final org.slf4j.Logger TIMING_LOG=org.slf4j.LoggerFactory.getLogger(Mcm0013uController.class);
    private static final String SESSION_ERROR="セッションが切れました。画面を再読み込みしてください。";
    /** 1つのセッションで持つ作業中データ（タブ）の数の上限。超えたら古いものから捨てる */
    private static final int MAX_WORKS=10;
    private final Mcm0013uService service;
    @Autowired private ComboBoxDataService comboBoxDataService;
    @Autowired private TantoNameResolver tantoNameResolver;
    public Mcm0013uController(Mcm0013uService service){this.service=service;}
    @Override protected String getScreenTitle(){return Mcm0013uConstants.SCREEN_TITLE;}
    @Override protected String getFunctionId(){return Mcm0013uConstants.SCREEN_ID;}

    /**
     * 【通番18・221・222】タブ（画面を開いた単位）ごとの作業中データ。
     *   VB版は画面ごとに DataSet を持ち、登録時は変えた行だけを「読み込んだ時の値」を条件に更新する（先に変わっていれば FWM_0009E）。
     *   従来の Web 版はセッションに作業中データを1つだけ持っていたため、同じ人が2つのタブで開くと作業中データ・排他の基準値
     *   （LASTUPDATE_DT）を共有し、片方のタブの登録で読み直した値で、もう片方の古いタブの変更が上書きされていた。
     *   画面を開くたびにキー（workKey）を発行し、作業中データをキーごとに持つ。画面からの送信はすべてこのキーを送る。
     *   セッションの属性名は FORM（【通番785】BaseController の画面状態の破棄の対象から外した）。
     */
    static final class Works implements java.io.Serializable {
        private static final long serialVersionUID=1L;
        final LinkedHashMap<String,Mcm0013uForm> forms=new LinkedHashMap<>();
        // 【通番18・221】MCM0014U から戻った内容を取り込む先は、MCM0014U の作業中データ（Mcm0014uWorks）ごとに持つ
        //   （従来はここに1つだけ持っていたため、2つのタブから MCM0014U を開くと先に開いた方が取り込めなかった）
    }
    private static Works works(HttpSession s,boolean create) {
        Object v=s.getAttribute(FORM);
        if(v instanceof Works w)return w;
        if(!create)return null;
        Works w=new Works();s.setAttribute(FORM,w);return w;
    }
    private static void store(HttpSession s,Mcm0013uForm f) {
        Works w=works(s,true);
        w.forms.remove(f.getWorkKey());w.forms.put(f.getWorkKey(),f);
        while(w.forms.size()>MAX_WORKS) {
            String eldest=w.forms.keySet().iterator().next();w.forms.remove(eldest);
            // 捨てた作業中データから開いた MCM0014U も捨てる（MCM0014U の次の操作で、開き直しを求めるメッセージになる）
            Mcm0014uWorks.removeOwnedBy(s,eldest);
        }
        s.setAttribute(FORM,w);
    }
    /** このタブの作業中データを捨てる（このタブから開いた MCM0014U の作業中データも捨てる。他のタブから開いた MCM0014U は残す） */
    private static void release(HttpSession s,Mcm0013uForm f) {
        Works w=works(s,false);if(w==null||f==null)return;
        w.forms.remove(f.getWorkKey());
        Mcm0014uWorks.removeOwnedBy(s,f.getWorkKey());
        s.setAttribute(FORM,w);
    }

    @InitBinder("input")
    public void bindInput(WebDataBinder binder) {
        binder.setAutoGrowCollectionLimit(100000);
        // 【通番17】構成の No（hyojijunText）を受け取る。No・セット数は VB と同じ数値の読み方で調べるため文字で受け取る
        binder.setAllowedFields("plantId","workKey","selectedKikikoseiId","returnTo0012Url",
            "koseiRows[*].kikikoseiId","koseiRows[*].hyojijunText","koseiRows[*].kikikoseiNk","koseiRows[*].setNmText","koseiRows[*].tani","koseiRows[*].tehaiseiban","koseiRows[*].controllerFlg","koseiRows[*].biko",
            // 【通番715】行のセルの値を変えたか
            "koseiRows[*].edited","kotaikanriRows[*].edited",
            "kotaikanriRows[*].kotaikanriId","kotaikanriRows[*].brandkoseiId","kotaikanriRows[*].atsukaikikikoseiId","kotaikanriRows[*].hyojijunText","kotaikanriRows[*].kotaiNk","kotaikanriRows[*].serialNo","kotaikanriRows[*].itijinonyuDt","kotaikanriRows[*].setchibasyo","kotaikanriRows[*].tekkyoDt","kotaikanriRows[*].keiyakukigenDt","kotaikanriRows[*].enchokeiyakukigenDt","kotaikanriRows[*].keiyakumanryoyoteiDt","kotaikanriRows[*].upskokanDt","kotaikanriRows[*].biko");
    }
    private Mcm0013uForm current(HttpSession s,Long plant,String workKey) {
        Works w=works(s,false);if(w==null||workKey==null)return null;
        Mcm0013uForm f=w.forms.get(workKey);
        return f!=null&&Objects.equals(plant,f.getPlantId())?f:null;
    }
    private static String encode(String v){return URLEncoder.encode(v==null?"":v,StandardCharsets.UTF_8);}
    private String back(Mcm0013uForm f){return "redirect:/mcm0013u?plantId="+f.getPlantId()+"&wk="+encode(f.getWorkKey());}
    /**
     * 【通番222・VB版準拠】画面を開いた時（作業中データのキーが無い・見つからない GET）は DB から読み直す（VB版は開くたびに Search）。
     *   同じ画面の中の操作（行追加・行削除・MCM0014U から戻った時・セット数変更後の再表示）はキー付きで再表示し、作業中データを使う。
     */
    @GetMapping
    public String index(@RequestParam Long plantId,@RequestParam(name="wk",required=false) String workKey,@RequestParam(required=false) String returnTo0012Url,@RequestParam(required=false) Long selectedKikikoseiId,Model m,HttpSession s) {
        synchronized(s) {
            Mcm0013uForm f=current(s,plantId,workKey);
            boolean fresh=f==null;
            if(fresh) {
                f=service.loadForm(plantId);f.setWorkKey(UUID.randomUUID().toString());
                // #301: 登録直後のリダイレクトでは、読み直しにより loadForm() が
                // HYOJIJUN先頭行を選択してしまう。登録直前に選択していた行がまだ存在し
                // 有効な場合のみ、その選択状態を復元する（存在しない場合は従来通り先頭行）。
                if(selectedKikikoseiId!=null) {
                    var row=f.findKoseiRow(selectedKikikoseiId);
                    if(row!=null&&Mcm0013uService.active(row.getRowStatus())) f.setSelectedKikikoseiId(selectedKikikoseiId);
                }
            }
            if(returnTo0012Url!=null&&(returnTo0012Url.startsWith("/mcm0012u")||returnTo0012Url.equals("/mcm3007u")||returnTo0012Url.equals("/mcm2008u"))&&!returnTo0012Url.contains("\r")&&!returnTo0012Url.contains("\n")) f.setReturnTo0012Url(returnTo0012Url);
            store(s,f);
            // 【通番723】画面を開いた時だけ初期フォーカス（VB版 InitializeFocus）を行う
            //   登録の後（作業中データを DB から読み直した時）も、従来どおり初期フォーカスを行う（登録処理が freshLoad を引き継ぐ）
            m.addAttribute("freshLoad",fresh||Boolean.TRUE.equals(m.getAttribute("freshLoad")));
            return render(f,m,s);
        }
    }
    private String render(Mcm0013uForm f,Model m,HttpSession s) {
        if(f.findKoseiRow(f.getSelectedKikikoseiId())==null||!Mcm0013uService.active(f.findKoseiRow(f.getSelectedKikikoseiId()).getRowStatus()))
            f.setSelectedKikikoseiId(f.getActiveKoseiRows().isEmpty()?null:f.getActiveKoseiRows().get(0).getKikikoseiId());
        List<Map<String,Object>> parents=new ArrayList<>();
        for(var r:f.getActiveKoseiRows()) {var values=new HashMap<String,Object>(f.getKoseiDisplay().getOrDefault(r.getKikikoseiId(),Map.of()));values.putAll(toMap(r));values.put("CONTROLLER_FLG","1".equals(r.getControllerFlg())?1:0);parents.add(values);}
        // 【VB版準拠】VB版は画面表示時にプラントの構成明細・機器個体をすべて読み込み、機器構成パターンの行切替では
        //   DataRelation で表示を切り替えるだけ（画面の再表示・DBアクセスなし）。
        //   Web版も有効な全構成パターンの構成明細・機器個体を出力し、行切替はJSで表示を切り替える（選択中以外の行は非表示）。
        //   各行には所属する構成パターンのID（OWNER_KOSEI_ID／kikikoseiId）を持たせる。
        List<Mcm0013uForm.KotaikanriRowForm> visible=new ArrayList<>();
        for(var r:f.getActiveKoseiRows())visible.addAll(service.activeIndividuals(f,r.getKikikoseiId()));
        Mcm0013uForm view=f.copy();view.setKotaikanriRows(new ArrayList<>(visible));
        List<Map<String,Object>> individualDisplay=new ArrayList<>();
        for(var k:visible)individualDisplay.add(f.getKotaiDisplay().getOrDefault(k.getKotaikanriId(),Map.of()));
        List<Map<String,Object>> details=new ArrayList<>();
        Map<String,String> names=new HashMap<>();
        for(var n:comboBoxDataService.getNounyukubunList())names.put(n.get("key"),n.get("value"));
        for(var r:f.getActiveKoseiRows()) for(var d:service.activeDetails(f,r.getKikikoseiId())) {
            var data=toMap(d);data.put("KOTAIKANRI_FLG",d.getKotaikanriFlg());data.put("NOUNYU_KBN_NAME",names.getOrDefault(d.getNounyuKbn(),""));
            data.put("OWNER_KOSEI_ID",r.getKikikoseiId());details.add(data);
        }
        // 共通仕様3.2/3.3：登録日時・更新日時は yyyy/MM/dd HH:mm:ss、登録者・更新者は担当者名で表示する（表示用のキーを追加。排他制御用の値は変更しない）
        addAuditDisplay(parents,details,individualDisplay);
        m.addAttribute("form",view);m.addAttribute("koseiList",parents);m.addAttribute("meisaiList",details);m.addAttribute("kotaikanriList",individualDisplay);
        m.addAttribute("brandKoseiCombo",service.getBrandKoseiCombo(f.getPlantId()));m.addAttribute("atsukaikikiKoseiCombo",service.getAtsukaikikiKoseiCombo());m.addAttribute("taniCombo",service.getTaniCombo());
        // 全候補を各個体行で繰り返し展開しない。必要な機器の候補だけを描画する。
        Map<Long,List<Map<String,Object>>> partnersByEquipment=new HashMap<>();
        @SuppressWarnings("unchecked") var partners=(List<Map<String,Object>>)m.getAttribute("atsukaikikiKoseiCombo");
        for(var partner:partners) {
            Object equipment=partner.get("ATSUKAIKIKI_ID");
            if(equipment instanceof Number n)partnersByEquipment.computeIfAbsent(n.longValue(),key->new ArrayList<>()).add(partner);
        }
        m.addAttribute("partnersByEquipment",partnersByEquipment);
        // 【通番719・VB版準拠】戻る・閉じるの確認は画面の変更の印（IsChangeStatus）で決める（行追加だけでは出ない）
        m.addAttribute("returnTo0012Url",f.getReturnTo0012Url());m.addAttribute("hasChanges",f.isChangeStatus());
        // 【通番18】このタブの作業中データのキー（画面からの送信はすべてこのキーを送る）
        m.addAttribute("workKey",f.getWorkKey());
        if(!m.containsAttribute("freshLoad"))m.addAttribute("freshLoad",false);
        setCommonAttributes(m,s);m.addAttribute("screenId",Mcm0013uConstants.SCREEN_ID);
        return "mcm0013u/index";
    }
    private static final String[][] AUDIT_KEYS={{"CREATED_DT","CREATED_DT_TEXT"},{"LASTUPDATE_DT","LASTUPDATE_DT_TEXT"}};
    private static final String[][] AUDIT_USERS={{"CREATED_BY","CREATED_BY_NAME"},{"LASTUPDATE_BY","LASTUPDATE_BY_NAME"}};
    /** 各リストの行を表示用コピーに置き換え、登録日時・更新日時の文字列と登録者・更新者の担当者名を追加する。 */
    @SafeVarargs
    private void addAuditDisplay(List<Map<String,Object>>... lists) {
        Set<String> loginIds=new HashSet<>();
        for(var list:lists) for(int i=0;i<list.size();i++) {
            Map<String,Object> row=new HashMap<>(list.get(i));
            for(String[] k:AUDIT_KEYS) row.put(k[1],auditDateTime(row.get(k[0])));
            for(String[] k:AUDIT_USERS) if(row.get(k[0]) instanceof String id&&!id.isBlank()) loginIds.add(id.trim());
            list.set(i,row);
        }
        Map<String,String> names=loginIds.isEmpty()?Map.of():tantoNameResolver.resolveAll(loginIds);
        for(var list:lists) for(var row:list) for(String[] k:AUDIT_USERS) {
            Object id=row.get(k[0]);
            row.put(k[1],id instanceof String s&&!s.isBlank()?names.getOrDefault(s.trim(),s):"");
        }
    }
    private static String auditDateTime(Object v) {
        if(v instanceof java.sql.Timestamp t) return DateUtils.formatDateTime(t.toLocalDateTime());
        if(v instanceof java.time.LocalDateTime t) return DateUtils.formatDateTime(t);
        return v==null?"":v.toString();
    }
    private static Map<String,Object> toMap(Object bean) {
        var w=new BeanWrapperImpl(bean);Map<String,Object> map=new HashMap<>();
        for(var p:w.getPropertyDescriptors())if(!"class".equals(p.getName()))map.put(p.getName().replaceAll("([a-z0-9])([A-Z])","$1_$2").toUpperCase(Locale.ROOT),w.getPropertyValue(p.getName()));
        return map;
    }
    private static boolean equalValue(Object a,Object b){return Objects.equals(a,b)||(a==null&&"".equals(b))||(b==null&&"".equals(a));}
    private boolean copyFields(Object from,Object to,String... fields) {
        var a=new BeanWrapperImpl(from);var b=new BeanWrapperImpl(to);boolean changed=false;
        for(String key:fields)if(!equalValue(a.getPropertyValue(key),b.getPropertyValue(key))){b.setPropertyValue(key,a.getPropertyValue(key));changed=true;}
        return changed;
    }
    /** 【通番17・750】No・セット数の文字が正しければ、保存する整数（四捨五入）を入れる（正しくなければ前の整数のまま。登録はチェックで止まる） */
    private static void applyNumbers(Mcm0013uForm.KoseiRowForm r) {
        if(Mcm0013uService.noError(r.getHyojijunText())==null)r.setHyojijun(Mcm0013uService.roundedInt(r.getHyojijunText()));
        if(Mcm0013uService.setNmError(r.getSetNmText())==null)r.setSetNm(Mcm0013uService.roundedInt(r.getSetNmText()));
    }
    private void merge(Mcm0013uForm f,Mcm0013uForm input) {
        // 【不具合修正】参照権限（!hasUpdateAuthority）時、グリッドの入力欄をth:disabled/th:readonlyで
        //   非活性化した際、disabledなselect（単位=tani等）はブラウザがFormDataに含めずPOSTされない。
        //   その結果、merge()がPOSTされなかった値(null)で既存データを上書きしてしまい、
        //   「選択」ボタン（非活性化対象外）押下時に単位等の既存入力値が消える不具合が発生していた。
        //   参照権限時はグリッドの編集内容を反映する必要がないため、merge自体をスキップする。
        // 行切替は画面を再表示せずJSで行うため、画面で選択中の構成パターン（selectedKikikoseiId）を送信のたびに反映する
        //   （参照権限でも行切替はできるため、権限の判定より前に行う。存在しない・削除済みの行は反映しない）
        applySelection(f,input.getSelectedKikikoseiId());
        // 【差分一覧 通番79】画面の活性（isUpdateAuthority）と同じく、この画面の機能の権限で判定する
        if (!hasScreenUpdateAuthority()) return;
        for(var r:input.getKoseiRows()) {
            var target=f.findKoseiRow(r.getKikikoseiId());if(target==null||!Mcm0013uService.active(target.getRowStatus()))continue;
            Integer oldSet=target.getSetNm();
            // 【通番17・VB版準拠】構成の No（HYOJIJUN）も変えた行として登録する（従来は受け取っていなかった）
            // 【通番715・VB版準拠】値を変えて元に戻した行も変えた行として登録する（VB版は DataRow が Modified のまま）
            if(copyFields(r,target,"hyojijunText","kikikoseiNk","setNmText","tani","tehaiseiban","controllerFlg","biko")|"true".equals(r.getEdited())) {applyNumbers(target);Mcm0013uService.mark(target);f.setChangeStatus(true);}
            if(!Objects.equals(oldSet,target.getSetNm()))service.syncWorkingIndividuals(f,target.getKikikoseiId());
        }
        // 【性能改善】全構成パターン分の機器個体を送るようになったため、1行ごとに全個体から探す（findKotaiRow）のをやめ、
        //   最初にIDから引ける表を1回だけ作る（同じIDが複数ある場合は findKotaiRow と同じく先頭の行）
        Map<Long,Mcm0013uForm.KotaikanriRowForm> kotaiById=new HashMap<>();
        for(var k:f.getKotaikanriRows())if(k.getKotaikanriId()!=null)kotaiById.putIfAbsent(k.getKotaikanriId(),k);
        for(var r:input.getKotaikanriRows()) {
            var target=r.getKotaikanriId()==null?null:kotaiById.get(r.getKotaikanriId());if(target==null||!Mcm0013uService.active(target.getRowStatus()))continue;
            if(copyFields(r,target,"brandkoseiId","atsukaikikikoseiId","hyojijunText","kotaiNk","serialNo","itijinonyuDt","setchibasyo","tekkyoDt","keiyakukigenDt","enchokeiyakukigenDt","keiyakumanryoyoteiDt","upskokanDt","biko")|"true".equals(r.getEdited())) {
                // 【通番750】No は VB と同じ数値の読み方で正しければ四捨五入した整数を入れる
                if(Mcm0013uService.noError(target.getHyojijunText())==null)target.setHyojijun(Mcm0013uService.roundedInt(target.getHyojijunText()));
                if(!"new".equals(target.getRowStatus())) target.setRowStatus("modified");
                f.setChangeStatus(true);   // 【通番719】
            }
        }
    }
    private static void applySelection(Mcm0013uForm f,Long id) {
        if(id==null)return;
        var row=f.findKoseiRow(id);
        if(row!=null&&Mcm0013uService.active(row.getRowStatus()))f.setSelectedKikikoseiId(id);
    }
    /**
     * 機器構成パターンの行切替（画面の再表示なし）で、選択中の行だけをセッションへ記録する。
     * 入力内容は画面に残っており登録・行追加等の送信で反映されるため、ここでは反映しない（F5・戻り時の選択行の復元用）。
     */
    @PostMapping("/selectKoseiRowOnly") @ResponseBody
    public Map<String,Object> selectKoseiRowOnly(@RequestParam Long plantId,@RequestParam(required=false) String workKey,@RequestParam Long kikikoseiId,HttpSession s) {
        synchronized(s) {
            var f=current(s,plantId,workKey);if(f==null)return response(List.of(SESSION_ERROR));
            applySelection(f,kikikoseiId);return response(List.of());
        }
    }
    private List<String> bindingErrors(BindingResult b) {
        if(!b.hasErrors())return List.of();
        String field=b.getFieldErrors().isEmpty()?"":b.getFieldErrors().get(0).getField();
        String name=field.endsWith("setNm")?"セット数":field.endsWith("hyojijun")?"No":field.endsWith("brandkoseiId")?"ブランド":"取引先";
        return List.of(name+"は数値で入力してください。");
    }
    private Map<String,Object> response(List<String> errors) {
        String title=!errors.isEmpty()&&errors.get(0).contains("既に使用されている為")?"削除エラー":"入力エラー";
        return Map.of("errors",errors,"title",title);
    }
    // 確認ダイアログより前の検証。ここでは入力保存のみ、DB更新・削除マークは行わない。
    @PostMapping("/validate") @ResponseBody
    public Map<String,Object> validate(@ModelAttribute("input") Mcm0013uForm input,BindingResult b,@RequestParam String action,@RequestParam(required=false) Long targetId,HttpSession s) {
        // 【差分一覧 通番79】登録・行削除の前の検証も、この画面の機能の権限で判定する（旧は参照ならボタンを押せない）
        if(!hasScreenUpdateAuthority()) return response(List.of("この操作を行う権限がありません。"));
        // 【調査用・一時】登録前の検証が30秒を超える原因の切り分け。各段階の所要時間をログに出す（原因が分かったら削除する）
        long t0=System.currentTimeMillis();
        synchronized(s) {
            long t1=System.currentTimeMillis();
            var f=current(s,input.getPlantId(),input.getWorkKey());if(f==null)return response(List.of(SESSION_ERROR));
            var errors=bindingErrors(b);if(!errors.isEmpty())return response(errors);merge(f,input);
            long t2=System.currentTimeMillis();
            var result=switch(action){case "update"->service.validateWorking(f);case "deleteKosei"->service.checkDeleteKosei(f,targetId);case "deleteKotai"->service.checkDeleteKotai(f,targetId);default->List.of(Mcm0013uConstants.MSG_NO_SELECTION);};
            long t3=System.currentTimeMillis();
            TIMING_LOG.info("[MCM0013U validate] action={} 送信個体数={} 保持個体数={} 構成数={} ロック待ち={}ms 反映(merge)={}ms 検証={}ms",
                action,input.getKotaikanriRows().size(),f.getKotaikanriRows().size(),f.getKoseiRows().size(),t1-t0,t2-t1,t3-t2);
            return response(result);
        }
    }
    @PostMapping("/update")
    public String update(@ModelAttribute("input") Mcm0013uForm input,BindingResult b,Model m,HttpSession s,RedirectAttributes ra) {
        requireUpdateAuthority();
        synchronized(s) {
            var f=current(s,input.getPlantId(),input.getWorkKey());if(f==null){ra.addFlashAttribute("errors",List.of(SESSION_ERROR));return "redirect:/mcm0013u?plantId="+input.getPlantId();}
            var errors=bindingErrors(b);
            Long selected=f.getSelectedKikikoseiId();
            if(errors.isEmpty()) {
                merge(f,input);
                // 画面で切り替えた選択行（merge で反映）を登録後の再表示に引き継ぐ
                selected=f.getSelectedKikikoseiId();
                // 採番や保存の途中で例外になっても、元の未登録セッションを変更しない。
                try {
                    var saving=f.copy();
                    var selectedRow=saving.findKoseiRow(selected);
                    // 【通番3・VB準拠】作成者・更新者には担当者名（VB版 GetUpdateUser 相当）を渡す
                    errors=service.saveWorking(saving,getLoginUserNameForUpdate());
                    // #301: 新規構成も、保存用コピーで採番された正式IDを使って復元する。
                    if(errors.isEmpty()&&selectedRow!=null) selected=selectedRow.getKikikoseiId();
                }
                catch(IllegalStateException e) {
                    String msg=e.getMessage();
                    if("他のユーザがデータを変更した可能性があります。処理をやり直してください。".equals(msg)
                            ||Mcm0013uConstants.MSG_DELETE_KOTAI_REF.equals(msg)
                            ||Mcm0013uConstants.MSG_DELETE_MEISAI_REF.equals(msg)) {
                        errors=List.of(msg);
                    } else {
                        TIMING_LOG.error("MCM0013U 登録処理エラー: plantId={}",f.getPlantId(),e);
                        errors=List.of("登録処理でエラーが発生しました。管理者にお問い合わせください。");
                    }
                }
                catch(org.springframework.dao.DataAccessException e) {
                    TIMING_LOG.error("MCM0013U 登録処理DBエラー: plantId={}",f.getPlantId(),e);
                    if(e instanceof org.springframework.dao.ConcurrencyFailureException) {
                        errors=List.of("他のユーザがデータを変更した可能性があります。処理をやり直してください。");
                    } else if(e instanceof org.springframework.dao.DataIntegrityViolationException) {
                        errors=List.of("データ整合性エラーのため登録できませんでした。入力内容をご確認のうえ、再度お試しください。");
                    } else {
                        errors=List.of("登録処理でエラーが発生しました。管理者にお問い合わせください。");
                    }
                }
            }
            if(!errors.isEmpty()){m.addAttribute("errors",errors);return render(f,m,s);}
            ra.addFlashAttribute("message",Mcm0013uConstants.MSG_UPDATE_SUCCESS);ra.addFlashAttribute("freshLoad",true);
            // 【VB版準拠】登録後は DB から読み直す（VB版 InsertButton_Click の最後の Search）。
            //   VB版は同じフォームのまま DataSet を読み直すため、登録の前から開いていた MCM0014U は開いたまま使い続けられる。
            //   Web版もこのタブの作業中データのキー（workKey）は変えずに、作業中データだけを読み直したものに入れ替え、
            //   このタブから開いた MCM0014U の作業中データは捨てない（従来は両方を捨てて開き直していたため、
            //   MCM0014U の次の操作が開き直しを求めるメッセージになっていた）。
            Mcm0013uForm reloaded;
            try{reloaded=service.loadForm(f.getPlantId());}
            catch(org.springframework.dao.DataAccessException e) {
                // 読み直しに失敗した場合は従来どおり作業中データを捨て、画面を開き直す（開き直しで DB から読み直す）
                release(s,f);
                // 【通番737】先頭の行で開き直す（VB版準拠）
                return "redirect:/mcm0013u?plantId="+f.getPlantId()
                    +(f.getReturnTo0012Url()==null?"":"&returnTo0012Url="+encode(f.getReturnTo0012Url()));
            }
            reloaded.setWorkKey(f.getWorkKey());reloaded.setReturnTo0012Url(f.getReturnTo0012Url());
            // 仮の ID は登録前の続きから振る（登録の前から開いていた MCM0014U が持つ仮の ID と、読み直した後に振る仮の ID を重ねない）
            reloaded.setTempIdCounter(Math.min(reloaded.getTempIdCounter(),f.getTempIdCounter()));
            // 【不具合修正 通番737】【VB版準拠】登録の後は先頭の行を表示中の行にする（VB版 InsertButton_Click の最後の Search：
            //   DataSet を空にして読み直すため、機器構成パターンの一覧は先頭の行・先頭の位置に戻る）。
            //   従来（#301）は登録の前に選んでいた行を選び直していたが、一覧の位置は先頭に戻るため、その行が見えなくなっていた
            store(s,reloaded);
            // このタブから開いていた MCM0014U に、登録で読み直したことを記録する（設定した内容を取り込む前に、取り込めるか調べる）
            Mcm0014uWorks.markOwnerReloaded(s,reloaded.getWorkKey());
            return back(reloaded);
        }
    }
    @PostMapping({"/addKoseiRow","/deleteKoseiRow","/deleteKotaiRow","/selectKoseiRow"})
    public String edit(@ModelAttribute("input") Mcm0013uForm input,BindingResult b,@RequestParam(required=false) Long kikikoseiId,@RequestParam(required=false) Long kotaikanriId,jakarta.servlet.http.HttpServletRequest request,HttpSession s,RedirectAttributes ra) {
        String requestUri=request.getRequestURI();
        boolean isSelectOnly=requestUri.endsWith("/selectKoseiRow");
        // 行選択のみは参照権限でも許可し、追加・削除操作のみ更新権限を要求する。
        if(!isSelectOnly) requireUpdateAuthority();
        synchronized(s) {
            var f=current(s,input.getPlantId(),input.getWorkKey());if(f==null){ra.addFlashAttribute("errors",List.of(SESSION_ERROR));return "redirect:/mcm0013u?plantId="+input.getPlantId();}
            var errors=bindingErrors(b);if(!errors.isEmpty()){ra.addFlashAttribute("errors",errors);return back(f);}merge(f,input);
            String action=request.getRequestURI();
            if(action.endsWith("/addKoseiRow")) {
                for(var r:f.getActiveKoseiRows()){errors=required3(r);if(!errors.isEmpty())break;}
                if(errors.isEmpty()) {
                    // 【通番720・VB版準拠】MCMMAKOSEIROWINSERTBUTTON_Click：機器構成名・セット数・単位は空、No は最大値＋1、コントローラは 0
                    //   （従来はセット数に 1 を入れていた）
                    var r=new Mcm0013uForm.KoseiRowForm();r.setKikikoseiId(f.nextTempId());r.setPlantId(f.getPlantId());r.setSetNm(null);r.setSetNmText("");r.setKikikoseiNk("");r.setTani("");r.setControllerFlg("0");r.setRowStatus("new");
                    r.setHyojijun(f.getActiveKoseiRows().stream().mapToInt(x->x.getHyojijun()==null?0:x.getHyojijun()).max().orElse(0)+1);r.setHyojijunText(r.getHyojijun().toString());
                    f.getKoseiRows().add(r);f.setSelectedKikikoseiId(r.getKikikoseiId());
                }
            } else if(action.endsWith("/deleteKoseiRow")) {
                errors=service.checkDeleteKosei(f,kikikoseiId);
                // 【通番719・VB版準拠】行削除（CPButtonDataGridViewRemoveRows）は変更の印を立てる
                if(errors.isEmpty()){var r=f.findKoseiRow(kikikoseiId);if("new".equals(r.getRowStatus())){f.getKoseiRows().remove(r);f.getDetails().remove(kikikoseiId);}else r.setRowStatus("deleted");f.setChangeStatus(true);}
                // 【通番736】削除後に表示中にする行（次の行）は画面が selectedKikikoseiId で送る。削除しなかった場合は消そうとした行のまま
                else if(f.findKoseiRow(kikikoseiId)!=null) applySelection(f,kikikoseiId);
            } else if(action.endsWith("/deleteKotaiRow")) {
                errors=service.checkDeleteKotai(f,kotaikanriId);
                if(errors.isEmpty()){var r=f.findKotaiRow(kotaikanriId);if("new".equals(r.getRowStatus()))f.getKotaikanriRows().remove(r);else r.setRowStatus("deleted");f.setChangeStatus(true);}
            } else if(f.findKoseiRow(kikikoseiId)!=null) f.setSelectedKikikoseiId(kikikoseiId);
            if(!errors.isEmpty())ra.addFlashAttribute("errors",errors);
            return back(f);
        }
    }
    /** 【不具合修正】【VB版準拠】行追加・選択の前の確認：機器構成名・セット数・単位のどれかが空なら MSG_0054E（No・桁数は見ない） */
    private static List<String> required3(Mcm0013uForm.KoseiRowForm r) {
        if(r==null) return List.of(Mcm0013uConstants.MSG_NO_SELECTION);
        return Mcm0013uService.isVbNullPublic(r.getKikikoseiNk())||Mcm0013uService.isVbNullPublic(r.getSetNmText())||Mcm0013uService.isVbNullPublic(r.getTani())
            ? List.of("必須項目を入力して下さい。") : List.of();
    }
    @PostMapping("/syncKotaiForSetNum") @ResponseBody
    public Map<String,Object> syncKotaiForSetNum(@ModelAttribute("input") Mcm0013uForm input,BindingResult b,@RequestParam Long kikikoseiId,@RequestParam String setNm,HttpSession s) {
        // 【不具合修正】参照の権限ではセット数を変えられない（VB版は一覧が読み取り専用）。画面を通らない送信でも作業中データを変えない
        if(!hasScreenUpdateAuthority()) return response(List.of("この操作を行う権限がありません。"));
        synchronized(s) {
            var f=current(s,input.getPlantId(),input.getWorkKey());if(f==null)return response(List.of(SESSION_ERROR));
            var errors=bindingErrors(b);if(!errors.isEmpty())return response(errors);
            // 【通番746】空白だけ・数値でない値でもエラー画面にせず、VB と同じ文言を返す（VB版 IsErrorCell）
            String error=Mcm0013uService.setNmError(setNm);
            if(error!=null)return response(List.of(error));
            Integer value=Mcm0013uService.roundedInt(setNm);
            var r=f.findKoseiRow(kikikoseiId);if(r==null||!Mcm0013uService.active(r.getRowStatus()))return response(List.of(Mcm0013uConstants.MSG_NO_SELECTION));
            merge(f,input);
            if(!Objects.equals(r.getSetNm(),value)||!Objects.equals(r.getSetNmText(),setNm)){r.setSetNm(value);r.setSetNmText(setNm);Mcm0013uService.mark(r);f.setChangeStatus(true);}
            service.syncWorkingIndividuals(f,kikikoseiId);return response(List.of());
        }
    }
    @PostMapping("/goToMcm0014u")
    public String goToMcm0014u(@ModelAttribute("input") Mcm0013uForm input,BindingResult b,@RequestParam Long kikikoseiId,HttpSession s,RedirectAttributes ra) {
        synchronized(s) {
            var f=current(s,input.getPlantId(),input.getWorkKey());if(f==null){ra.addFlashAttribute("errors",List.of(SESSION_ERROR));return "redirect:/mcm0013u?plantId="+input.getPlantId();}
            var errors=bindingErrors(b);if(errors.isEmpty())merge(f,input);
            var row=f.findKoseiRow(kikikoseiId);if(errors.isEmpty())errors=required3(row);
            if(!errors.isEmpty()){ra.addFlashAttribute("errors",errors);return back(f);}
            f.setSelectedKikikoseiId(kikikoseiId);
            var d=new Mcm0014uDeliveryDto();d.setPlantId(f.getPlantId());d.setKikikoseiId(kikikoseiId);d.setKikikoseiNk(row.getKikikoseiNk());
            // 【通番770・VB版準拠】VB: newDel.SetNum = ToZeroFromNull(kikikoseiRow.SET_NM)（Decimal。小数も丸めない）
            d.setSetNum(Mcm0013uService.setNmDecimal(row.getSetNmText()));
            d.setNonyusakiCd(f.getNonyusakiCd());d.setNonyusakiNk(f.getNonyusakiNk());d.setSupportId(f.getSupportId());d.setPlantNk(f.getPlantNk());
            d.setMeisaiRows(new ArrayList<>(f.copy().getDetails().getOrDefault(kikikoseiId,List.of())));
            // 【通番18・221・VB版準拠】MCM0014U を開くたびに MCM0014U の作業中データのキー（wk14）を発行し、
            //   受け取る内容と取り込む先（このタブの作業中データのキー）をキーごとに持つ（VB版 AddFormDisplay はフォームごとに独立）
            String key14=Mcm0014uWorks.open(s,f.getWorkKey(),d);
            return "redirect:/mcm0014u?wk14="+encode(key14)+"&kikikoseiId="+kikikoseiId+"&plantId="+f.getPlantId()+"&kikikoseiNk="+encode(row.getKikikoseiNk())+"&setNm="+row.getSetNm()+"&returnTo0013Url="+encode("/mcm0013u?plantId="+f.getPlantId()+"&wk="+f.getWorkKey())+(f.getReturnTo0012Url()==null?"":"&returnTo0012Url="+encode(f.getReturnTo0012Url()));
        }
    }
    /**
     * 【VB版準拠】MCM0014U を別のタブで開いた場合の戻り（VB版 Mcm0013uScreen_CalledFromForwardScreen）。
     *   MCM0014U の「設定」後に、MCM0014U のタブから呼出元（この画面のタブ）がこの処理を送信する。
     *   MCM0014U を開いた後にこの画面で入力した内容を先に反映してから、設定内容を取り込んで再表示する。
     *   【通番18・221】このタブ（作業中データのキーが同じ）から開いた MCM0014U で「設定」した内容だけを取り込む
     *   （他のタブから開いた MCM0014U の内容は取り込まない）。このタブから複数の MCM0014U を開いていた場合は、設定した順に取り込む。
     */
    @PostMapping("/acceptFromMcm0014u")
    public String acceptFromMcm0014u(@ModelAttribute("input") Mcm0013uForm input,BindingResult b,HttpSession s,RedirectAttributes ra) {
        synchronized(s) {
            var f=current(s,input.getPlantId(),input.getWorkKey());if(f==null){ra.addFlashAttribute("errors",List.of(SESSION_ERROR));return "redirect:/mcm0013u?plantId="+input.getPlantId();}
            List<String> errors=new ArrayList<>(bindingErrors(b));if(errors.isEmpty())merge(f,input);
            for(var e:Mcm0014uWorks.takeReturned(s,f.getWorkKey()))errors.addAll(accept(f,e));
            store(s,f);
            if(!errors.isEmpty())ra.addFlashAttribute("errors",errors);
            return back(f);
        }
    }
    /**
     * MCM0014U を同じタブで開いた場合（ポップアップがブロックされた等）の戻り。
     *   wk14：「設定」した MCM0014U の作業中データのキー（設定した内容を、開いた元の作業中データに取り込む）
     *   wk  ：「閉じる」の時の、開いた元の作業中データのキー（取り込まずに戻る）
     *   開いた元の作業中データが見つからない場合は、従来どおり MCM0010U へ戻る。
     */
    @GetMapping("/returnFromMcm0014u")
    public String returnFromMcm0014u(@RequestParam(name="wk14",required=false) String key14,@RequestParam(name="wk",required=false) String workKey,HttpSession s,RedirectAttributes ra) {
        synchronized(s) {
            var e=key14==null?null:Mcm0014uWorks.remove(s,key14);
            String owner=e!=null?e.ownerWorkKey:workKey;
            Works w=works(s,false);
            Mcm0013uForm f=w==null||owner==null?null:w.forms.get(owner);
            if(f==null)return "redirect:/mcm0010u";
            if(e!=null&&e.returnData!=null) {
                var errors=accept(f,e);
                if(!errors.isEmpty())ra.addFlashAttribute("errors",errors);
            }
            store(s,f);
            return back(f);
        }
    }
    /**
     * MCM0014U で「設定」した内容を取り込む（VB版 Mcm0013uScreen_CalledFromForwardScreen）。取り込めなかった場合はメッセージを返す。
     *   MCM0014U を開いた後にこのタブで登録した（作業中データを DB から読み直した）場合は、先に取り込めるかを調べ、
     *   取り込めない明細が1つでもあれば何も取り込まない（Mcm0013uService.checkDeliveryAfterReload。VB版で食い違いが起きる場面）。
     */
    private List<String> accept(Mcm0013uForm f,Mcm0014uWorks.Entry e) {
        if(e.ownerReloaded) {
            var errors=service.checkDeliveryAfterReload(f,e.returnData);
            if(!errors.isEmpty())return errors;
        }
        service.acceptDelivery(f,e.returnData);
        return List.of();
    }
    /** 参照APIのための作業中データ（キーが無い場合は最後に使った作業中データ） */
    private static Mcm0013uForm lookup(HttpSession s,String workKey) {
        Works w=works(s,false);if(w==null||w.forms.isEmpty())return null;
        if(workKey!=null)return w.forms.get(workKey);
        Mcm0013uForm last=null;for(var f:w.forms.values())last=f;return last;
    }
    // 従来の参照APIも、表示中の未登録データを含む同じ状態を返す。
    @GetMapping("/api/meisai") @ResponseBody
    public List<Map<String,Object>> getMeisaiApi(@RequestParam Long kikikoseiId,@RequestParam(name="wk",required=false) String workKey,HttpSession s) {
        var f=lookup(s,workKey);
        if(f==null||f.findKoseiRow(kikikoseiId)==null)return List.of();
        return service.activeDetails(f,kikikoseiId).stream().map(d->{var m=toMap(d);m.put("KOTAIKANRI_FLG",d.getKotaikanriFlg());return m;}).toList();
    }
    @GetMapping("/api/kotaikanri") @ResponseBody
    public List<Map<String,Object>> getKotaikanriApi(@RequestParam Long kikikoseiId,@RequestParam(name="wk",required=false) String workKey,HttpSession s) {
        var f=lookup(s,workKey);
        if(f==null||f.findKoseiRow(kikikoseiId)==null)return List.of();
        return service.activeIndividuals(f,kikikoseiId).stream().map(k->{var m=new HashMap<String,Object>(f.getKotaiDisplay().getOrDefault(k.getKotaikanriId(),Map.of()));m.putAll(toMap(k));return (Map<String,Object>)m;}).toList();
    }
    @PostMapping("/discard")
    public String discard(@RequestParam String destination,@RequestParam(required=false) String workKey,HttpSession s) {
        synchronized(s) {
            Works w=works(s,false);
            var f=w==null||workKey==null?null:w.forms.get(workKey);
            String dest="back".equals(destination)&&f!=null&&f.getReturnTo0012Url()!=null?f.getReturnTo0012Url():"back".equals(destination)?"/mcm0010u":"/menu";
            release(s,f);return "redirect:"+dest;
        }
    }
}
