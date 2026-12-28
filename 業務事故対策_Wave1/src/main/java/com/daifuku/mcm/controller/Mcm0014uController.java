package com.daifuku.mcm.controller;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.common.TantoNameResolver;
import com.daifuku.mcm.dto.Mcm0014uDeliveryDto;
import com.daifuku.mcm.form.Mcm0014uForm;
import com.daifuku.mcm.form.Mcm0014uForm.MeisaiRowForm;
import com.daifuku.mcm.service.ComboBoxDataService;
import com.daifuku.mcm.service.Mcm0014uService;

/** 14U内の編集を保持し、設定に成功した時だけ13Uへ渡す。DB更新は13U登録時のみ。 */
@Controller @RequestMapping("/mcm0014u")
public class Mcm0014uController extends BaseController {
    private static final String SESSION_ERROR="画面の情報が更新されたか、有効期限が切れています。13Uから明細画面を開き直してください。";
    private static final String FAILURE="処理を完了できませんでした。入力内容を保持しています。もう一度操作してください。";
    private static final String REF_FAILURE="見積・契約情報の使用状況を確認できませんでした。削除せず、入力内容を保持しています。もう一度操作してください。";
    private final Mcm0014uService service;
    @Autowired private ComboBoxDataService comboBoxDataService;
    @Autowired private TantoNameResolver tantoNameResolver;
    public Mcm0014uController(Mcm0014uService service){this.service=service;}
    @Override protected String getScreenTitle(){return "納入機器明細選定";}
    @Override protected String getFunctionId(){return "MCM0014U";}
    private static class Work implements java.io.Serializable {
        Mcm0014uDeliveryDto source;
        Mcm0014uForm form=new Mcm0014uForm();
        List<Map<String,Object>> results=new ArrayList<>(),partners=new ArrayList<>();
        boolean edited;
    }
    /** 同じタブで MCM0013U へ戻る URL（「設定」した時は wk14、「閉じる」の時は開いた元の作業中データのキー wk を付ける） */
    private static String returnUrl(HttpServletRequest request,String param,String key) {
        return request.getContextPath()+"/mcm0013u/returnFromMcm0014u?"+param+"="+URLEncoder.encode(key==null?"":key,StandardCharsets.UTF_8);
    }
    /**
     * 【通番18・221・VB版準拠】作業中データは MCM0014U を開くたびに発行したキー（wk14）ごとに持つ（Mcm0014uWorks）。
     *   2つのタブの MCM0013U からそれぞれ開いた MCM0014U は、それぞれ独立して操作・設定でき、設定した内容は開いた元の MCM0013U に戻る。
     */
    @GetMapping
    public String index(@RequestParam(name="wk14",required=false) String key14,Model model,HttpSession s) {
        synchronized(s) {
            var entry=Mcm0014uWorks.find(s,key14);
            // キーが無い・見つからない（セッション切れ・上限で捨てた）場合は、従来どおり MCM0013U への戻りへ回す（取り込む内容は無い）
            if(entry==null||entry.delivery==null)return "redirect:/mcm0013u/returnFromMcm0014u";
            // 「設定」した後に MCM0013U が取り込む前の場合（タブを閉じられなかった等）は、取り込みへ回す
            if(entry.returnData!=null)return "redirect:/mcm0013u/returnFromMcm0014u?wk14="+URLEncoder.encode(key14,StandardCharsets.UTF_8);
            var delivery=entry.delivery;
            Work w=entry.screen instanceof Work old ? old : null;
            if(w==null) {
                w=new Work();w.source=delivery;var f=w.form;
                f.setPlantId(delivery.getPlantId());f.setKikikoseiId(delivery.getKikikoseiId());f.setKikikoseiNk(delivery.getKikikoseiNk());
                // 【通番770・VB版準拠】SET_NMTextBox.Text = delivery.SetNum（Decimal の文字。1.5 は "1.5"）
                BigDecimal setNum=delivery.getSetNum();
                f.setSetNm(setNum==null?null:setNum.setScale(0,java.math.RoundingMode.HALF_UP).intValue());
                f.setSetNmText(setNum==null?"":setNum.toPlainString());rotate(w);
                if(delivery.getMeisaiRows()!=null)for(var d:delivery.getMeisaiRows())f.getMeisaiRows().add(fromDto(d));
                entry.screen=w;Mcm0014uWorks.touch(s);
            }
            // この画面の作業中データのキー（画面からの送信はすべてこのキーを送る）
            model.addAttribute("workKey14",key14);
            // 【移植】元VB: 全コントロール AuthorityIsThrough=False（参照権限のみで非活性）。
            // 見出し帯のログインユーザー表示（担当者名（ログインID））用に loginUserName / loginUserId 等を設定する（共通仕様1.1章）
            setCommonAttributes(model,s);
            // 【差分一覧 通番79】この画面の機能の権限で判定する
            model.addAttribute("isUpdateAuthority", hasScreenUpdateAuthority());
            // 共通仕様3.3：登録者・更新者はログインIDではなく担当者名で表示する（未登録のIDはそのまま表示）
            Set<String> loginIds=new HashSet<>();
            for(var r:w.form.getMeisaiRows()) {
                if(r.getCreatedBy()!=null&&!r.getCreatedBy().isBlank())loginIds.add(r.getCreatedBy().trim());
                if(r.getLastupdateBy()!=null&&!r.getLastupdateBy().isBlank())loginIds.add(r.getLastupdateBy().trim());
            }
            model.addAttribute("tantoNames",loginIds.isEmpty()?Map.of():tantoNameResolver.resolveAll(loginIds));
            model.addAttribute("form",w.form);model.addAttribute("atsukaikikiList",w.results);model.addAttribute("atsukaikikiPartnerList",w.partners);
            model.addAttribute("hasChanges",w.edited);model.addAttribute("nounyukubunList",comboBoxDataService.getNounyukubunList());
            model.addAttribute("activeMeisaiCount",w.form.getMeisaiRows().stream().filter(Mcm0014uController::active).count());
            model.addAttribute("seizomakerCombo",service.getSeizomakerCombo());model.addAttribute("kikibunruiCombo",service.getKikibunruiCombo());model.addAttribute("torihikisakiCombo",service.getTorihikisakiCombo());
            return "mcm0014u/index";
        }
    }
    @PostMapping({"/search","/selectAtsukaikiki","/deleteMeisaiRow","/validateDelete","/settei","/discard"}) @ResponseBody
    public Map<String,Object> action(@RequestParam MultiValueMap<String,String> input,HttpSession s,HttpServletRequest request) {
        synchronized(s) {
            // 【通番18・221】送られたキー（wk14）の作業中データだけを使う。他のタブの MCM0014U の作業中データには触れない
            String key14=input.getFirst("wk14");
            var entry=Mcm0014uWorks.find(s,key14);
            Work w=entry!=null&&entry.returnData==null&&entry.screen instanceof Work value?value:null;
            if(w==null||!Objects.equals(w.form.getEditToken(),input.getFirst("editToken")))return answer(null,List.of(SESSION_ERROR));
            String op=request.getRequestURI().substring(request.getRequestURI().lastIndexOf('/')+1);
            // 【移植】元VB: 全コントロール AuthorityIsThrough=False。discard（破棄・画面遷移のみ）は権限不問。
            // 【差分一覧 通番79】この画面の機能の権限で判定する
            if(!"discard".equals(op) && !hasScreenUpdateAuthority()) return answer(w,List.of("この操作を行う権限がありません。"));
            if("discard".equals(op)) {
                // VB版：閉じた時は受け取ったデータが無いため、MCM0013U は何もしない。この画面の作業中データだけを捨てる
                Mcm0014uWorks.remove(s,key14);
                var a=answer(w,List.of());a.put("redirect",returnUrl(request,"wk",entry.ownerWorkKey));return a;
            }
            List<String> errors=merge(w,input);
            if(!errors.isEmpty())return answer(w,errors);
            rotate(w); // 古い画面・二重送信が、別の行を編集しないようにする。
            try {
                switch(op) {
                    case "search": errors=search(w);break;
                    case "selectAtsukaikiki": errors=select(w,input.getFirst("atsukaikikiId"));break;
                    case "validateDelete": return answer(w,delete(w,input.getFirst("rowIndex"),false));
                    case "deleteMeisaiRow": errors=delete(w,input.getFirst("rowIndex"),true);break;
                    case "settei":
                        errors=validate(w);
                        if(errors.isEmpty()) {
                            // 設定した内容はこの画面の作業中データに持ち、開いた元の MCM0013U だけが取り込む（取り込んだら作業中データごと捨てる）
                            entry.returnData=toDelivery(w);entry.screen=null;Mcm0014uWorks.touch(s);
                            var a=answer(w,List.of());a.put("redirect",returnUrl(request,"wk14",key14));return a;
                        }
                        break;
                    default: errors=List.of(SESSION_ERROR);
                }
            } catch(org.springframework.dao.DataAccessException ex) {
                org.slf4j.LoggerFactory.getLogger(getClass()).error("MCM0014U {} failed",op,ex);
                errors=List.of(op.contains("Delete")||op.contains("delete")||"settei".equals(op)?REF_FAILURE:FAILURE);
            }
            Mcm0014uWorks.touch(s);
            var a=answer(w,errors);
            if(!errors.isEmpty()) {if("search".equals(op))a.put("clearSearch",true);return a;}
            a.put("redirect",request.getContextPath()+"/mcm0014u?wk14="+URLEncoder.encode(key14,StandardCharsets.UTF_8));return a;
        }
    }
    /** 編集可能な値だけ取り込む。ID・分類・行状態は画面から受け取らない。 */
    private List<String> merge(Work w,MultiValueMap<String,String> p) {
        var f=w.form;var keys=p.getOrDefault("editRowKey",List.of());var expected=new ArrayList<String>();
        for(int i=0;i<f.getMeisaiRows().size();i++)if(active(f.getMeisaiRows().get(i)))expected.add(Integer.toString(i));
        if(!keys.equals(expected)||p.getOrDefault("editSuryoNm",List.of()).size()!=keys.size()
            ||p.getOrDefault("editHyojijun",List.of()).size()!=keys.size()
            ||p.getOrDefault("editNounyuKbn",List.of()).size()!=keys.size()||p.getOrDefault("editBiko",List.of()).size()!=keys.size()||!p.containsKey("setNm"))return List.of(SESSION_ERROR);
        w.edited|=!Objects.equals(f.getSetNmText(),p.getFirst("setNm"));f.setSetNmText(p.getFirst("setNm"));
        for(int i=0;i<keys.size();i++) {
            var r=f.getMeisaiRows().get(Integer.parseInt(keys.get(i)));String qty=p.get("editSuryoNm").get(i),kbn=p.get("editNounyuKbn").get(i),biko=p.get("editBiko").get(i),order=p.get("editHyojijun").get(i);
            if(!Objects.equals(str(r.getBiko()),biko)||!Objects.equals(str(r.getNounyuKbn()),kbn)||!Objects.equals(r.getSuryoNmText(),qty)||!Objects.equals(r.getHyojijunText(),order)) {
                w.edited=true;if(!"new".equals(r.getRowStatus()))r.setRowStatus("modified");
            }
            r.setSuryoNmText(qty);r.setBiko(biko);r.setNounyuKbn(kbn);r.setHyojijunText(order);
        }
        try {
            f.setSeizomakerId(id(p.getFirst("seizomakerId")));f.setKikibunruiId(id(p.getFirst("kikibunruiId")));f.setTorihikisakiId(id(p.getFirst("torihikisakiId")));
            f.setKikihinmeiNk(p.getFirst("kikihinmeiNk"));f.setKikikatashiki(p.getFirst("kikikatashiki"));
            f.setSeizomakerText(p.getFirst("seizomakerText"));
        }catch(IllegalArgumentException|ArithmeticException e){return List.of("検索条件を選択し直してください。");}
        return List.of();
    }
    private List<String> search(Work w) {
        var f=w.form;w.results=new ArrayList<>();w.partners=new ArrayList<>();f.setSelectedAtsukaikikiId(null);
        if(f.getSeizomakerId()==null&&f.getKikibunruiId()==null&&f.getTorihikisakiId()==null&&SearchSqlUtils.isBlankVb(f.getKikihinmeiNk())&&SearchSqlUtils.isBlankVb(f.getKikikatashiki())&&str(f.getSeizomakerText()).isBlank())return List.of("検索条件は、1項目以上選択して下さい。");
        var results=f.getSeizomakerId()==null&&!str(f.getSeizomakerText()).isBlank()
            ?service.searchAtsukaikiki(null,f.getKikihinmeiNk(),f.getKikikatashiki(),f.getKikibunruiId(),f.getTorihikisakiId(),f.getSeizomakerText())
            :service.searchAtsukaikiki(f.getSeizomakerId(),f.getKikihinmeiNk(),f.getKikikatashiki(),f.getKikibunruiId(),f.getTorihikisakiId());
        var partners=service.getAtsukaikikiPartners(results,f.getTorihikisakiId());w.results=results;w.partners=partners;
        if(results.isEmpty())return List.of("検索結果が１件も存在しません。");
        return List.of();
    }
    private List<String> select(Work w,String raw) {
        Long id;try{id=id(raw);}catch(RuntimeException e){return List.of("検索結果から機器を選択してください。");}
        if(id==null||w.results.stream().noneMatch(m->same(m.get("ATSUKAIKIKI_ID"),id)))return List.of("検索結果から機器を選択してください。");
        var m=service.getAtsukaikikiById(id);
        if(m==null||!one(m.get("SELECTABLE")))return List.of("有効な取引先がある取扱機器を選択してください。");
        var rows=w.form.getMeisaiRows();String cd=str(m.get("KIKIBUNRUI_CD"));
        // 【通番90・VB版準拠】旧版と同様の動きにする（Mcm0014uScreen.vb ATSUKAIKIKIDataGridView_CellContentClick）。
        //   VB版は、選んだ取扱機器の個体管理フラグ（KOTAIKANRI_FLG）が 1 の時だけ、明細に同じ機器分類コードの行があれば
        //   MSG_0060E で止める。個体管理でない分類は、違う取扱機器なら同じ分類でも足せる。
        //   判定の順も VB版と同じにする（分類の判定 MSG_0060E → 同じ取扱機器の判定 MSG_0061E）。
        //   （以前の #246 は個体管理によらず止めていた。#245 は型式の判定を先にしていた）
        //   消した行（deleted）は対象にしない（VB版は消した行を一覧から除いているため）。
        if(one(m.get("KOTAIKANRI_FLG"))&&!cd.isEmpty()&&rows.stream().anyMatch(r->active(r)&&cd.equals(str(r.getKikibunruiCd()))))return List.of("同じ分類となる機器は複数登録できません。");
        if(rows.stream().anyMatch(r->active(r)&&Objects.equals(id,r.getAtsukaikikiId())))return List.of("既に同じ型式が指定されています。");
        var r=new MeisaiRowForm();r.setAtsukaikikiId(id);r.setKikikoseiId(w.form.getKikikoseiId());r.setSeizomakerId(id(str(m.get("SEIZOMAKER_ID"))));
        r.setSeizomakerNk(str(m.get("SEIZOMAKER_NK")));r.setKikihinmeiNk(str(m.get("ATSUKAIKIKI_NK")));r.setKikikatashiki(str(m.get("KATASHIKI")));
        r.setKikibunruiCd(cd);r.setOyakikibunruiCd(str(m.get("OYAKIKIBUNRUI_CD")));r.setKikibunruiNk(str(m.get("KIKIBUNRUI_NK")));
        r.setKotaikanriFlg(one(m.get("KOTAIKANRI_FLG"))?"1":"0");r.setControllerFlg(one(m.get("CONTROLLER_FLG"))?"1":"0");
        r.setSuryoNm(1);r.setSuryoNmText("1");r.setNounyuKbn("");r.setBiko("");r.setRowStatus("new");
        // 【VB版準拠】HYOJIJUN = ToZeroFromNull(Compute("MAX(HYOJIJUN)")) + 1（No の小数も保つ。例：2.5 → 3.5）
        BigDecimal nextNo=rows.stream().filter(Mcm0014uController::active).map(Mcm0014uController::orderForAddition)
            .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO).add(BigDecimal.ONE);
        r.setHyojijunText(nextNo.toPlainString());
        r.setHyojijun(nextNo.setScale(0,java.math.RoundingMode.DOWN).intValue());
        rows.add(r);w.form.setSelectedAtsukaikikiId(id);w.edited=true;return List.of();
    }
    private List<String> delete(Work w,String raw,boolean execute) {
        int at;try{at=Integer.parseInt(raw);}catch(RuntimeException e){return List.of("行が選択されていません。");}
        var rows=w.form.getMeisaiRows();if(at<0||at>=rows.size()||!active(rows.get(at)))return List.of("行が選択されていません。");
        var row=rows.get(at);var errors=service.checkDeleteReference(row.getKikimeisaiId());if(!errors.isEmpty())return errors;
        if(execute) {if(row.getKikimeisaiId()==null)rows.remove(at);else row.setRowStatus("deleted");w.edited=true;}
        return List.of();
    }
    private List<String> validate(Work w) {
        String error=setNmError(w.form.getSetNmText());if(error!=null)return List.of(error);
        var active=w.form.getMeisaiRows().stream().filter(Mcm0014uController::active).toList();
        Set<String> kbns=new HashSet<>(List.of(""));for(var item:comboBoxDataService.getNounyukubunList())kbns.add(item.get("key"));
        for(var row:active) {
            error=orderError(row.getHyojijunText());if(error!=null)return List.of(error);
            error=suryoError(row.getSuryoNmText());if(error!=null)return List.of(error);
            // ★修正(#253): バイト数(Shift_JIS換算)ではなく、業務仕様どおり文字数(全角/半角問わず1文字=1カウント)で判定する
            if(str(row.getBiko()).length()>4000)return List.of("備考は4000桁以下で入力してください。");
            if(!kbns.contains(str(row.getNounyuKbn())))return List.of("納入区分を選択し直してください。");
            String parent=str(row.getOyakikibunruiCd());
            if(!parent.equals(str(row.getKikibunruiCd()))&&active.stream().noneMatch(r->parent.equals(str(r.getKikibunruiCd()))))
                return List.of("品名：\""+row.getKikihinmeiNk()+"\"\n型式：\""+row.getKikikatashiki()+"\"\nに該当する親機器が見つかりません。");
        }
        for(var row:w.form.getMeisaiRows())if(!active(row)) {var errors=service.checkDeleteReference(row.getKikimeisaiId());if(!errors.isEmpty())return errors;}
        return List.of();
    }
    /*
     * 【通番770・788・791・VB版準拠】数値の読み方を VB版に合わせる（Mcm0014uScreen.vb・CPDataGridView.vb・CPTextBox.vb・CPValidateUtilty.vb）。
     *   ・一覧のセル（No・数量）：DataGridView が入力文字を Decimal.Parse(文字, NumberStyles.Any, ja-JP) で読む
     *     （System.Windows.Forms.Formatter の InvokeStringParseMethod）。前後の空白・符号・( )・「¥」・桁区切りの「,」・小数点・指数を受け付け、
     *     全角の数字は受け付けない（読めない時は CPDataGridView_DataError）。値は Decimal のまま持つ（小数も丸めない）。
     *   ・セット数（テキストボックス）：VB の IsNumeric・CType(…, Decimal)・CInt（全角の英数字を半角にしてから NumberStyles.Any で読む。
     *     「&H」「&O」で始まる16進・8進も数値）。
     *   画面側（mcm0014u.js の vbNum）と同じ規則。
     */
    private static final BigDecimal VB_DECIMAL_MAX=new BigDecimal("79228162514264337593543950335");
    /** 読んだ結果（value は読めた値。overflow は Decimal の範囲外＝OverflowException） */
    private record VbNum(BigDecimal value,boolean overflow) {}
    private static boolean vbWhite(char c){return c==' '||(c>='\t'&&c<='\r');}
    /** Decimal.Parse(s, NumberStyles.Any, ja-JP) 相当。読めない（FormatException）時は null */
    private static VbNum vbParseAny(String src) {
        String s=src==null?"":src;int p=0,n=s.length();boolean sign=false,neg=false,parens=false,cur=false;
        while(p<n) {
            char c=s.charAt(p);
            if(vbWhite(c)&&(!sign||cur)){p++;continue;}
            if(!sign&&(c=='+'||c=='-')){sign=true;neg=c=='-';p++;continue;}
            if(!sign&&c=='('){sign=true;parens=true;neg=true;p++;continue;}
            if(!cur&&c=='\u00A5'){cur=true;p++;continue;}
            break;
        }
        StringBuilder intD=new StringBuilder(),fracD=new StringBuilder();boolean dec=false,any=false;
        while(p<n) {
            char c=s.charAt(p);
            if(c>='0'&&c<='9'){any=true;(dec?fracD:intD).append(c);p++;continue;}
            if(c=='.'&&!dec){dec=true;p++;continue;}
            if(c==','&&any&&!dec){p++;continue;}
            break;
        }
        if(!any)return null;
        int exp=0;
        if(p<n&&(s.charAt(p)=='e'||s.charAt(p)=='E')) {
            int q=p+1;boolean eneg=false;
            if(q<n&&s.charAt(q)=='+')q++;else if(q<n&&s.charAt(q)=='-'){eneg=true;q++;}
            if(q<n&&s.charAt(q)>='0'&&s.charAt(q)<='9') {
                int e=0;while(q<n&&s.charAt(q)>='0'&&s.charAt(q)<='9'){if(e<=1000)e=e*10+(s.charAt(q)-'0');q++;}
                if(e>1000)e=9999;exp=eneg?-e:e;p=q;
            }
        }
        while(p<n) {
            char c=s.charAt(p);
            if(vbWhite(c)){p++;continue;}
            if(!sign&&(c=='+'||c=='-')){sign=true;neg=c=='-';p++;continue;}
            if(c==')'&&parens){parens=false;p++;continue;}
            if(!cur&&c=='\u00A5'){cur=true;p++;continue;}
            break;
        }
        if(parens||p<n)return null;
        String mant=(intD.toString()+fracD).replaceFirst("^0+","");
        int e10=exp-fracD.length();
        if(mant.isEmpty())return new VbNum(e10<0?BigDecimal.ZERO.setScale(Math.min(-e10,28)):BigDecimal.ZERO,false);
        if(e10>=0&&mant.length()+e10>29)return new VbNum(null,true);
        BigDecimal v=e10>=0?new BigDecimal(new java.math.BigInteger(mant)).scaleByPowerOfTen(e10).setScale(0)
                          :new BigDecimal(new java.math.BigInteger(mant),-e10);
        if(v.scale()>28)v=v.setScale(28,java.math.RoundingMode.HALF_UP);
        if(v.abs().compareTo(VB_DECIMAL_MAX)>0)return new VbNum(null,true);
        return new VbNum(neg?v.negate():v,false);
    }
    /** VB の ToHalfwidthNumbers（日本語の LCMapString LCMAP_HALFWIDTH）のうち数値の読みに関わる文字：全角の英数字・記号・空白・「￥」 */
    private static String vbHalfwidth(String s) {
        StringBuilder b=new StringBuilder(s.length());
        for(char c:s.toCharArray())b.append(c>='\uFF01'&&c<='\uFF5E'?(char)(c-0xFEE0):c=='\u3000'?' ':c=='\uFFE5'?'\u00A5':c);
        return b.toString();
    }
    /** VB の Utils.IsHexOrOctValue（先頭の空白の後の「&H」「&O」）。16進・8進でなければ null、書式の誤りは例外 */
    private static BigDecimal vbHexOct(String s) {
        int i=0;while(i<s.length()&&(s.charAt(i)==' '||s.charAt(i)=='\u3000'))i++;
        if(i+2>=s.length()||s.charAt(i)!='&')return null;
        char k=Character.toLowerCase(s.charAt(i+1));String body=vbHalfwidth(s.substring(i+2));
        if(k=='h') {
            if(body.startsWith("0x")||body.startsWith("0X"))body=body.substring(2);
            if(!body.matches("[0-9A-Fa-f]{1,16}"))throw new NumberFormatException();
            return new BigDecimal(new java.math.BigInteger(body,16).longValue());
        }
        if(k=='o') {
            if(!body.matches("[0-7]{1,22}"))throw new NumberFormatException();
            var v=new java.math.BigInteger(body,8);if(v.bitLength()>64)throw new NumberFormatException();
            return new BigDecimal(v.longValue());
        }
        throw new NumberFormatException();
    }
    /** VB の CType(文字, Decimal)（Conversions.ToDecimal）。読めない・範囲外は null */
    private static BigDecimal vbTextToDecimal(String s) {
        try{BigDecimal h=vbHexOct(s);if(h!=null)return h;}catch(NumberFormatException e){return null;}
        VbNum r=vbParseAny(vbHalfwidth(s));
        return r==null||r.overflow()?null:r.value();
    }
    /**
     * セット数の「設定」の時の確かめ（MCM0013U 整合）。
     *   Mcm0013uService.setNmError / roundedInt と同じく、HALF_UP 丸め・文字長4桁以下・1〜9999 で検証する。
     *   空・空白のみは MSG_0050E と同じ文言で拒否する。
     */
    private static String setNmError(String raw) {
        String v=raw==null?"":raw;
        if(v.isEmpty()||SearchSqlUtils.isBlankVb(v))return "セット数は1以上の値を入力して下さい。";
        BigDecimal n=vbTextToDecimal(v);
        if(n==null)return "セット数は数値で入力してください。";
        if(n.toPlainString().length()>4)return "セット数は4桁以下で入力してください。";
        BigDecimal rounded=n.setScale(0,java.math.RoundingMode.HALF_UP);
        if(n.compareTo(BigDecimal.ONE)<0||rounded.compareTo(BigDecimal.ONE)<0)return "セット数は1以上の値を入力して下さい。";
        if(n.compareTo(BigDecimal.valueOf(9999))>0||rounded.compareTo(BigDecimal.valueOf(9999))>0)return "セット数は9999以下で入力してください。";
        return null;
    }
    /**
     * 数量の「設定」の時の確かめ（VB: suryoNm = ToZeroFromNull(セルの値)、0 なら MSG_0028E）。空のセル（DBNull）は 0。
     *   セルを離れた時の確かめ（FWM_0003E・0002E・0004E・0005E）は画面のスクリプトで行う（VB: CPDataGridView の DataError・CellValueChanged）。
     */
    private static String suryoError(String raw) {
        if(SearchSqlUtils.isBlankVb(raw))return "数量は1以上の値を入力して下さい。";
        VbNum r=vbParseAny(raw);
        if(r==null)return "数量は数値で入力してください。";
        if(r.overflow())return "数量は4桁以下で入力してください。";
        if(r.value().signum()==0)return "数量は1以上の値を入力して下さい。";
        return null;
    }
    /** 画面から送られた数値のセルの値（No・数量）。空は null */
    private static BigDecimal cellDecimal(String raw) {
        if(SearchSqlUtils.isBlankVb(raw))return null;
        VbNum r=vbParseAny(raw);return r==null?null:r.value();
    }
    private Mcm0014uDeliveryDto toDelivery(Work w) {
        var d=new Mcm0014uDeliveryDto();BeanUtils.copyProperties(w.source,d,"meisaiRows");
        /* 【通番770・VB版準拠（作成者の決定）】VB: newDel.SetNum = ToZeroFromNull(SET_NMTextBox.Text)（CType で Decimal。1.5 は 1.5 のまま）。
             MCM0013U はセルの文字を "1.5" にし、保存する整数は従来どおり四捨五入（Mcm0013uService.roundedInt） */
        BigDecimal setNum=vbTextToDecimal(w.form.getSetNmText());
        d.setSetNum(setNum==null?BigDecimal.ZERO:setNum);
        var rows=new ArrayList<Mcm0014uDeliveryDto.MeisaiRow>();
        for(var r:w.form.getMeisaiRows()) {
            var x=new Mcm0014uDeliveryDto.MeisaiRow();BeanUtils.copyProperties(r,x);
            x.setKikimeisaiId(bd(r.getKikimeisaiId()));x.setKikikoseiId(bd(w.form.getKikikoseiId()));x.setAtsukaikikiId(bd(r.getAtsukaikikiId()));x.setSeizomakerId(bd(r.getSeizomakerId()));
            // 【通番770・788・791・VB版準拠】No・数量は読んだ Decimal の値のまま渡す（VB: DataRow の値を Dxo で Mcm0013uData へ。小数も丸めない）
            x.setHyojijun(active(r)?cellDecimal(r.getHyojijunText()):bd(r.getHyojijun()));x.setSuryoNm(active(r)?cellDecimal(r.getSuryoNmText()):bd(r.getSuryoNm()));
            x.setKotaikanriFlg(bd(r.getKotaikanriFlg()));x.setControllerFlg(bd(r.getControllerFlg()));x.setDeleteFlg(active(r)?0:1);rows.add(x);
        }
        rows.sort(Comparator.comparing(Mcm0014uDeliveryDto.MeisaiRow::getHyojijun,Comparator.nullsLast(Comparator.naturalOrder())));
        d.setMeisaiRows(rows);return d;
    }
    private static MeisaiRowForm fromDto(Mcm0014uDeliveryDto.MeisaiRow d) {
        var r=new MeisaiRowForm();BeanUtils.copyProperties(d,r);
        r.setKikimeisaiId(asLong(d.getKikimeisaiId()));r.setKikikoseiId(asLong(d.getKikikoseiId()));r.setAtsukaikikiId(asLong(d.getAtsukaikikiId()));r.setSeizomakerId(asLong(d.getSeizomakerId()));
        r.setHyojijun(d.getHyojijun()==null?null:d.getHyojijun().intValue());r.setSuryoNm(d.getSuryoNm()==null?null:d.getSuryoNm().intValue());r.setSuryoNmText(d.getSuryoNm()==null?"":d.getSuryoNm().stripTrailingZeros().toPlainString());
        r.setHyojijunText(d.getHyojijun()==null?"":d.getHyojijun().stripTrailingZeros().toPlainString());
        r.setKotaikanriFlg(one(d.getKotaikanriFlg())?"1":"0");r.setControllerFlg(one(d.getControllerFlg())?"1":"0");
        String status=str(d.getRowStatus()).toLowerCase(Locale.ROOT);
        r.setRowStatus(d.getDeleteFlg()==1||List.of("delete","deleted").contains(status)?"deleted":List.of("new","added").contains(status)?"new":List.of("upd","updated","modified").contains(status)?"modified":"unchanged");return r;
    }
    private static Map<String,Object> answer(Work w,List<String> errors) {
        var a=new HashMap<String,Object>();a.put("errors",errors);if(w!=null)a.put("editToken",w.form.getEditToken());
        if(!errors.isEmpty())a.put("title",errors.get(0).startsWith("検索")?"検索エラー":errors.get(0).contains("既に使用されている為")||errors.get(0).startsWith("見積・契約")?"削除エラー":"入力エラー");return a;
    }
    private static void rotate(Work w){w.form.setEditToken(UUID.randomUUID().toString());}
    /**
     * No の「設定」の時の確かめ。【通番791・VB版準拠】数値の読み方と桁数（Decimal.ToString の文字数が 6 以下。CPValidate.xml の HYOJIJUN）は VB と同じ。
     *   符号・小数も受け付ける（HYOJIJUN に min・max は無い）。
     *   【要確認】空の No は VB の SETUPButton_Click では止めずに MCM0013U へ渡す（No は DBNull）。新は従来どおり止める。
     */
    private static String orderError(String raw) {
        if(SearchSqlUtils.isBlankVb(raw))return "Noは必ず入力してください。";
        VbNum r=vbParseAny(raw);
        if(r==null)return "Noは数値で入力してください。";
        if(r.overflow()||r.value().toPlainString().length()>6)return "Noは6桁以下で入力してください。";
        return null;
    }
    /** 足す行の No を決めるための値（VB: Compute("MAX(HYOJIJUN)") は空の No を数えない）。数えない行は null */
    private static BigDecimal orderForAddition(MeisaiRowForm r) {
        return orderError(r.getHyojijunText())==null?cellDecimal(r.getHyojijunText()):null;
    }
    private static String str(Object o){return o==null?"":o.toString();}
    private static Long id(String s){return s==null||s.isBlank()?null:new BigDecimal(s).longValueExact();}
    private static boolean same(Object value,Long id){return value!=null&&new BigDecimal(value.toString()).compareTo(BigDecimal.valueOf(id))==0;}
    private static boolean one(Object value){return value!=null&&new BigDecimal(value.toString()).compareTo(BigDecimal.ONE)==0;}
    private static BigDecimal bd(Object value){return value==null||str(value).isBlank()?null:new BigDecimal(value.toString());}
    private static Long asLong(BigDecimal value){return value==null?null:value.longValueExact();}
    private static boolean active(MeisaiRowForm r){return !"deleted".equals(r.getRowStatus());}
}
