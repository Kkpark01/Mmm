package com.daifuku.mcm.controller;
import com.daifuku.mcm.common.BaseController;
import com.daifuku.mcm.exception.McmBusinessException;
import com.daifuku.mcm.exception.ExclusiveControlException;
import com.daifuku.mcm.form.*;
import com.daifuku.mcm.service.*;
import static com.daifuku.mcm.common.CustomerScreenSupport.*;
import static com.daifuku.mcm.repository.Mcm3007uRepository.id;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;
@Controller @RequestMapping("/mcm3007u") public class Mcm3007uController extends BaseController {
 @Autowired private Mcm3007uService service;
 @Autowired private Mcm2004uService permissions;
 private static final String SCREEN="mcm3007u";
 @InitBinder public void fields(WebDataBinder b){b.setAllowedFields("nonyusakiCd","nonyusakiNk","supportId","plantNk","jotaiUmMitsumori","jotaiUmKeiyaku","jotaiUmKaiyaku","jotaiUmHaki","jotaiTkMitsumori","jotaiTkKeiyaku","jotaiTkKaiyaku","jotaiTkHaki");}
 private String authority(HttpSession s,String screen){try{var value=permissions.getAuthority(getLoginUserId(),screen);return value==null?"0":value;}catch(org.springframework.dao.DataAccessException e){return "0";}}
 private boolean canView(HttpSession s,String screen){return hasInspectionAuthority()&&Set.of("1","2","INSPECTION","UPDATE").contains(authority(s,screen));}
 private boolean canUpdate(HttpSession s,String screen){return hasUpdateAuthority()&&Set.of("2","UPDATE").contains(authority(s,screen));}

 /*
  * ============ 【VB準拠 通番447】タブごとの画面の状態 ============
  * 旧はウィンドウごとに画面の状態（条件・3つの一覧・選んだ行）を持ち、別のウィンドウの操作で変わらない。
  * 従来はセッションに1つだけ（MCM3007U_FORM・mcm3007u.workflowToken・selectionToken）持っていたため、片方のタブで検索・破棄をすると、
  * もう片方のタブのリンク・破棄・取引先の取得が「画面の情報が更新されています。…」で止まった。
  * ブラウザのタブごとの ID（tabId。mcm3007u.js がタブの sessionStorage に持つ）で、条件・結果・トークンを分けて持つ（MCM1009U・MCM1010U と同じ考え方）。
  *   ・条件はこの数（MAX_TAB_STATES）のタブまで持つ。超えたら古いタブから捨てる。
  *   ・一覧の結果は、新しく検索・表示したタブから MAX_TAB_RESULTS まで持つ（作成者決定。MCM1009U・1010U・MCM0020U 通番958 と同じ）。
  *     結果を捨てたタブは、トークンを作り直す（残った画面の操作は止める）。次に開いたとき、残した条件で検索し直す。
  * 戻り先（/mcm3007u）は他画面の許可リストと完全一致で渡すため、tabId を付けない。tabId の無い表示では、画面がタブの sessionStorage から tabId を取って開き直す。
  */
 private static final String TABS="MCM3007U_TABS";
 private static final int MAX_TAB_STATES=100,MAX_TAB_RESULTS=5;
 private static final java.util.regex.Pattern TAB_ID=java.util.regex.Pattern.compile("[A-Za-z0-9_-]{8,64}");
 private static final java.util.concurrent.atomic.AtomicLong SEQ=new java.util.concurrent.atomic.AtomicLong();
 /** タブ1つ分の画面の状態 */
 static final class Tab implements java.io.Serializable {
  private static final long serialVersionUID=1L;
  Mcm3007uForm form=new Mcm3007uForm();
  /** リンク・破棄・取引先の取得に付ける画面の世代（検索・破棄・結果を捨てたときに作り直す） */
  String token=UUID.randomUUID().toString();
  /** 選択・スクロールを画面（sessionStorage）で覚える単位（検索のたびに作り直す） */
  String selection=UUID.randomUUID().toString();
  /** 結果を入れた・表示した順（大きいほど新しい） */
  long seq;
  /** 一覧の結果を捨てた（条件だけ残っている） */
  boolean dropped;
 }
 private static boolean validTab(String id){return id!=null&&TAB_ID.matcher(id).matches();}
 @SuppressWarnings("unchecked") private Map<String,Tab> tabs(HttpSession s){
  Object o=s.getAttribute(TABS);
  if(o instanceof Map<?,?> found&&Objects.equals(s.getAttribute(SCREEN+".owner"),getLoginUserId()))return (Map<String,Tab>)found;
  var m=new LinkedHashMap<String,Tab>();s.setAttribute(TABS,m);s.setAttribute(SCREEN+".owner",getLoginUserId());
  // 従来の1つだけの状態は使わない
  s.removeAttribute("MCM3007U_FORM");s.removeAttribute(SCREEN+".workflowToken");s.removeAttribute(SCREEN+".selectionToken");
  return m;
 }
 /** 既にあるタブの状態。無い（捨てた・別の利用者）なら、画面を開き直すよう止める */
 private Tab tab(HttpSession s,String tabId){if(!validTab(tabId))throw new IllegalStateException(EXPIRED);var t=tabs(s).get(tabId);if(t==null)throw new IllegalStateException(EXPIRED);return t;}
 /** タブの状態を取る。無ければ作る（MAX_TAB_STATES を超えたら古いタブから捨てる） */
 private Tab openTab(HttpSession s,String tabId){
  var m=tabs(s);var t=m.get(tabId);
  if(t==null){while(m.size()>=MAX_TAB_STATES)m.remove(m.keySet().iterator().next());t=new Tab();m.put(tabId,t);}
  return t;
 }
 /** t を一番新しくし、結果を持つタブを新しい順に MAX_TAB_RESULTS までにする */
 private static void touch(HttpSession s,Map<String,Tab> m,Tab t){
  t.seq=SEQ.incrementAndGet();
  m.values().stream().filter(x->!x.dropped&&hasRows(x.form)).sorted((a,b)->Long.compare(b.seq,a.seq)).skip(MAX_TAB_RESULTS)
   .forEach(x->{empty(x.form);x.dropped=true;x.token=UUID.randomUUID().toString();});
  s.setAttribute(TABS,m);   // 中身を変えたことをセッションに知らせる
 }
 private static boolean hasRows(Mcm3007uForm f){return !f.getGrid1Rows().isEmpty()||!f.getGrid2Rows().isEmpty()||!f.getGrid3Rows().isEmpty();}
 private static String self(String tabId){return validTab(tabId)?"redirect:/mcm3007u?tabId="+tabId:"redirect:/mcm3007u";}

 @GetMapping public String index(@RequestParam(required=false) String tabId,Model m,HttpSession s){
  Mcm3007uForm f;String token="",selection="";boolean resolve=!validTab(tabId);
  /*
   * 【VB準拠 通番447】tabId の無い表示は、画面がすぐにタブの ID を付けて開き直す。ほかの画面から戻ったときの知らせ（フラッシュ属性）が
   *   この表示で消えないよう、セッションに預けて、開き直した表示で出す（旧は戻った画面にそのまま知らせが出る）。
   */
  final String PENDING=SCREEN+".pendingNotice";
  final List<String> NOTICES=List.of("message","error","errors","infoMessage");
  if(resolve){
   var keep=new HashMap<String,Object>();for(String k:NOTICES){Object v=m.getAttribute(k);if(v!=null)keep.put(k,v);}
   NOTICES.forEach(k->m.asMap().remove(k));
   synchronized(s){if(!keep.isEmpty())s.setAttribute(PENDING,keep);}
   // 画面全体（空の一覧）を作らずに、タブの ID を付けた URL へすぐ移る部品（index.html の resolve）だけを返す（戻ったときに一覧が一瞬空に見えないように）
   m.addAttribute("resolveTabId",true);
   return "mcm3007u/index :: resolve";
  }else{
   Object p;synchronized(s){p=s.getAttribute(PENDING);s.removeAttribute(PENDING);}
   if(p instanceof Map<?,?> kept)kept.forEach((k,v)->{if(!m.containsAttribute((String)k))m.addAttribute((String)k,v);});
  }
  if(resolve)f=new Mcm3007uForm();
  else{
   Tab t;Mcm3007uForm redo=null;
   synchronized(s){t=openTab(s,tabId);if(t.dropped)redo=copy(t.form);}
   if(redo!=null){
    // 結果を捨てたタブ：残してある条件で検索し直す（SQL の間はセッションのロックを外す）
    try{service.search(redo);if(redo.getGrid1Rows().isEmpty())m.addAttribute("error","検索結果が1件も存在しません。");}
    catch(McmBusinessException|IllegalStateException e){empty(redo);m.addAttribute("error",e.getMessage());}
    catch(Exception e){empty(redo);logger.error("3007U検索し直し失敗",e);m.addAttribute("error","検索できませんでした。条件を確認して再検索してください。");}
   }
   synchronized(s){
    var map=tabs(s);t=openTab(s,tabId);
    if(redo!=null&&t.dropped){t.form=redo;t.dropped=false;t.token=UUID.randomUUID().toString();t.selection=UUID.randomUUID().toString();}
    touch(s,map,t);f=t.form;token=t.token;selection=t.selection;
   }
  }
  setCommonAttributes(m,s);m.addAttribute("form",f);m.addAttribute("workflowToken",token);m.addAttribute("selectionToken",selection);
  m.addAttribute("tabId",resolve?"":tabId);m.addAttribute("resolveTabId",resolve);
  var rights=new HashMap<String,Boolean>();for(String k:List.of("2003","2006","1004","1005","0011","0012","0013"))rights.put(k,canView(s,"MCM"+k+"U"));rights.put("umUpdate",canUpdate(s,"MCM2006U"));rights.put("tkUpdate",canUpdate(s,"MCM1005U"));m.addAttribute("rights",rights);
  m.addAttribute("masterJson",toJson(f.getGrid1Rows().stream().map(r->cols(r.getDisplay(),MASTER_COLS)).toList()));
  m.addAttribute("umJson",toJson(f.getGrid2Rows().stream().map(r->cols(r.getDisplay(),UM_COLS)).toList()));
  return "mcm3007u/index";
 }
 /*
  * 【性能改善 A-19】納入先（約 5,300 行）・店舗（約 1.8 万行）の一覧は全件の tr を HTML に出力せず（従来 約 23.8MB）、
  *   表示・リンクに使う項目だけを JSON（1 行＝配列）で渡す。納入先は mcm-virtual-table.js で見えている行だけを描画し、
  *   店舗は選択した納入先の行だけを作る。配列の並びは mcm3007u.js の MF／UF（列番号の定義）と一致させること。
  *   値は従来のテンプレートと同じく display の文字列（キーが無い場合は null）。
  */
 private static final List<String> MASTER_COLS=List.of("NONYUSAKI_ID","PLANT_ID","UM_KIHON_MITSUMORI_ID","NONYUSAKI_CD","NONYUSAKI_NK","KYUNONYUSAKI_NK","NONYUSAKIKOJO_NK","SUPPORT_ID","PLANT_NK","NONYU_DT","TEKKYO_DT","HOSYUSYUSOKU_DT","KIKIKOSEILINK");
 private static final List<String> UM_COLS=List.of("NONYUSAKI_ID","PLANT_ID","UM_KIHON_MITSUMORI_ID","UK_KEIYAKU_ID","JOTAI","UM_MITSUMORI_NO","SYOUNIN_JOTAI","KEIYAKU_NO","KEIYAKUJIKANTAI","MITSUMORILEVEL","KEIYAKU_DT","KAIYAKU_DT","KEIYAKU_KEIYAKU","KEIYAKU_DEL",
  "SUPPORT_ID");   // 【VB準拠 通番2257】納入先→店舗の親子は納入先ID＋サポートID（旧の DataRelation FK_MCM_MA_NONYUSAKI_MCM_2004_V）。末尾に足す（既存の添字を変えない）
 private static Object[] cols(Map<String,String> d,List<String> keys){var out=new Object[keys.size()];for(int i=0;i<keys.size();i++)out[i]=d.get(keys.get(i));return out;}
 @Autowired private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
 private String toJson(List<Object[]> rows){
  try{return objectMapper.writeValueAsString(rows).replace("<","\\u003c");}   // <script type="application/json"> に埋め込むため < をエスケープする
  catch(com.fasterxml.jackson.core.JsonProcessingException e){logger.error("MCM3007U 一覧データの作成に失敗",e);return "[]";}
 }
 @PostMapping("/search") public String search(@ModelAttribute Mcm3007uForm f,@RequestParam(required=false) String tabId,HttpSession s,RedirectAttributes ra){
  if(!validTab(tabId))tabId=UUID.randomUUID().toString();   // 画面を通らない要求は新しいタブとして扱う
  // 検索の SQL の間はセッションのロックを外す（ほかのタブの操作を待たせない）
  try{service.search(f);if(f.getGrid1Rows().isEmpty())ra.addFlashAttribute("error","検索結果が1件も存在しません。");}
  catch(McmBusinessException|IllegalStateException e){empty(f);ra.addFlashAttribute("error",e.getMessage());}
  catch(Exception e){empty(f);logger.error("3007U検索失敗",e);ra.addFlashAttribute("error","検索できませんでした。条件を確認して再検索してください。");}
  synchronized(s){var map=tabs(s);var t=openTab(s,tabId);t.form=f;t.dropped=false;t.token=UUID.randomUUID().toString();t.selection=UUID.randomUUID().toString();touch(s,map,t);}
  return self(tabId);
 }
 private static void empty(Mcm3007uForm f){f.setGrid1Rows(List.of());f.setGrid2Rows(List.of());f.setGrid3Rows(new ArrayList<>());f.setTkLoaded(new HashMap<>());}
 private static Map<String,String> row(Tab t,HttpServletRequest req,String kind,int index){
  if(t.dropped||!t.token.equals(req.getParameter("workflowToken")))throw new IllegalStateException(EXPIRED);
  var f=t.form;if(index<0)throw new McmBusinessException(EXPIRED);
  try{return switch(kind){case "master"->f.getGrid1Rows().get(index).getDisplay();case "um"->f.getGrid2Rows().get(index).getDisplay();case "tk"->f.getGrid3Rows().get(index).getDisplay();default->throw new McmBusinessException(EXPIRED);};}
  catch(IndexOutOfBoundsException e){throw new McmBusinessException(EXPIRED);}
 }
 /*
  * 【性能改善 A-20／A-21／A-22／B-13】従来はリンク・契約破棄のたびに fresh() で3つの一覧をすべて再検索し
  *   （Profiler 実測 約 40 秒）、押した行が今も同じ内容で存在するかを確かめていた。
  *   VB版（Mcm3007uScreen.vb）はリンクでは検索せずに ForwardScreen し、契約破棄では破棄後に検索を1回だけ行う。
  *   VB版に合わせて押した行の再検索をやめ、画面に表示した行（セッションの検索結果）をそのまま使う。
  *   ・リンク：遷移先の画面が ID で最新の内容を読み直す（VB版と同じ）。
  *   ・契約破棄：Mcm3007uService#discard の verifyDiscard が、ロックをかけて契約・元見積の状態と更新日時を
  *     表示時の値と比べるため、他の実施者が先に破棄・変更した行は従来どおり MSG_CONTRACT_CHANGED で中止する。
  *
  * 【VB準拠 通番2258】旧は破棄の後に SEARCHButton_Click を直接呼び、そのときの条件の欄の値（検索の後に変えたものを含む）で検索し直す。
  *   画面は破棄の送信に条件の欄の値（と condSent）を付ける。condSent があれば、その条件で検索し直す（無ければ従来どおり最後に検索した条件）。
  *   ・条件がすべて空：MSG_0001E「検索条件は、1項目以上選択して下さい。」（一覧は空。破棄は済んだ後）
  *   ・0 件：MSG_0002E「検索結果が1件も存在しません。」（一覧は空。破棄は済んだ後）
  *   ・破棄が止まったとき（支払・ほかの人の変更など）：旧と同じく検索し直さない（一覧はそのまま。条件の欄は画面が入力した値に戻す）
  */
 @PostMapping({"/break-um","/break-tk"})
 public String discard(@RequestParam int rowIndex,@RequestParam(required=false) String tabId,@RequestParam(required=false) String condSent,@ModelAttribute("cond") Mcm3007uForm cond,HttpServletRequest request,HttpSession s,RedirectAttributes ra) {
  synchronized(s) {
   try {
    boolean um=request.getRequestURI().endsWith("break-um");
    if(!canUpdate(s,um?"MCM2006U":"MCM1005U"))throw new McmBusinessException(DENIED);
    String kind=um?"um":"tk";
    var t=tab(s,tabId);
    // 他の実施者が先に破棄・変更した行は、契約破棄共通の文言で中止する（MCM1003U/1009U/1010Uと統一）
    var r=row(t,request,kind,rowIndex);
    // 【不具合修正 通番3】更新者（LASTUPDATE_BY）は共通処理の担当者名（VB: GetUpdateUser）を登録する。
    //   従来は UserInfo.getUserName() が空の場合にエラーとしていたが、他画面と同じくログインIDで代替する。
    service.discard(um,r,getLoginUserNameForUpdate());
    // 【VB準拠 通番2266・2268】旧は破棄の後に一覧を読み直す（SEARCHButton_Click）。画面に、破棄が済んだこと（選択・スクロール・押したリンクの印を最初に戻す）を伝える
    ra.addFlashAttribute("discarded",true);
    // ここからはコミット済み。再検索失敗を破棄失敗として報告しない。
    // 【VB準拠 通番2258】旧は破棄の完了の知らせを出さない（再検索の 0 件・条件が空の知らせだけ）
    t.token=UUID.randomUUID().toString();
    Mcm3007uForm next;
    if(condSent!=null){next=cond;empty(next);}else{next=copy(t.form);}
    try{service.search(next);t.form=next;if(next.getGrid1Rows().isEmpty())ra.addFlashAttribute("error","検索結果が1件も存在しません。");}
    catch(McmBusinessException|IllegalStateException e){empty(next);t.form=next;ra.addFlashAttribute("error",e.getMessage());}
    catch(Exception e){empty(next);t.form=next;logger.error("3007U破棄後の検索失敗",e);ra.addFlashAttribute("infoMessage","契約の破棄は完了しましたが、一覧を更新できませんでした。再検索してください。");}
    t.dropped=false;touch(s,tabs(s),t);
   } catch(McmBusinessException|ExclusiveControlException|IllegalStateException e){ra.addFlashAttribute("error",e.getMessage());}
   // 同時に破棄した場合のロック競合（デッドロック等）も、他の実施者による変更として扱う
   catch(org.springframework.dao.ConcurrencyFailureException e){logger.warn("3007U破棄 同時実行による競合",e);ra.addFlashAttribute("error",com.daifuku.mcm.common.McmConstants.MSG_CONTRACT_CHANGED);}
   catch(Exception e){logger.error("3007U破棄失敗",e);ra.addFlashAttribute("error","契約を破棄できませんでした。再検索してください。");}
   return self(tabId);
  }
 }
 @GetMapping("/link/{destination}") public String link(@PathVariable String destination,@RequestParam String kind,@RequestParam int rowIndex,@RequestParam(required=false) String tabId,HttpServletRequest request,HttpSession s,RedirectAttributes ra){synchronized(s){try{
  var d=row(tab(s,tabId),request,kind,rowIndex);String screen=switch(destination){case "mcm2007u"->"MCM2006U";case "mcm1006u"->"MCM1005U";default->destination.toUpperCase(Locale.ROOT);};
  if(!Set.of("mcm2003u","mcm2006u","mcm2007u","mcm1004u","mcm1005u","mcm1006u","mcm0011u","mcm0012u","mcm0013u").contains(destination)||!canView(s,screen))throw new McmBusinessException(DENIED);
  if((destination.equals("mcm2007u")||destination.equals("mcm1006u"))&&(!canUpdate(s,screen)||d.getOrDefault("KEIYAKU_KEIYAKU","").isBlank()))throw new McmBusinessException(DENIED);
  if(destination.equals("mcm0013u")&&!service.hasBrand(id(d,"PLANT_ID")))throw new McmBusinessException(MSG_0110);
  var u=UriComponentsBuilder.fromPath("/"+destination);
  switch(destination){
   // 【差分一覧 通番360】MCM2003U を開くたびにタブのキー（wk）を発行し、キーごとに見積ID・遷移元区分・戻り先を持つ
   case "mcm2003u": if(!kind.equals("um")||id(d,"UM_KIHON_MITSUMORI_ID")==null)throw new McmBusinessException(EXPIRED);clear(s,"mcm2003u.");s.removeAttribute("MCM2003U_FORM");u.queryParam("wk",Mcm2003uWorks.open(s,Map.of(Mcm2003uWorks.ID,id(d,"UM_KIHON_MITSUMORI_ID"),Mcm2003uWorks.SENIMOTO_KBN,3,Mcm2003uWorks.RETURN_TO,"/mcm3007u")));break;
   case "mcm2006u": if(!kind.equals("um")||id(d,"UK_KEIYAKU_ID")==null)throw new McmBusinessException(EXPIRED);clear(s,"mcm2006u.");s.removeAttribute("MCM2006U_FORM");s.removeAttribute("MCM2006U_DELIVERY");s.setAttribute("mcm2006u.returnTo","/mcm3007u");u.queryParam("ukKeiyakuId",d.get("UK_KEIYAKU_ID")).queryParam("seniMotoKbn",0);break;
   case "mcm2007u": if(!kind.equals("um")||id(d,"PLANT_ID")==null||id(d,"NONYUSAKI_ID")==null)throw new McmBusinessException(EXPIRED);var parent=new Mcm2006uForm();parent.setPlantId(id(d,"PLANT_ID"));parent.setNonyusakiId(id(d,"NONYUSAKI_ID"));parent.setNonyusakiCd(d.get("NONYUSAKI_CD"));parent.setNonyusakiNk(d.get("NONYUSAKI_NK"));parent.setSupportId(d.get("SUPPORT_ID"));parent.setPlantNk(d.get("PLANT_NK"));parent.setSeniMotoKbn(1);clear(s,"mcm2006u.");clear(s,"mcm2007u.");s.removeAttribute("MCM2006U_DELIVERY");s.removeAttribute("MCM2007U_FORM");s.removeAttribute("MCM2007U_STEP1_FORM");s.setAttribute("MCM2006U_FORM",parent);s.setAttribute("mcm2006u.returnTo","/mcm3007u");s.setAttribute("mcm2007u.from2004",id(d,"UM_KIHON_MITSUMORI_ID"));s.setAttribute("mcm2007u.from2004Cancel",true);s.setAttribute("mcm2007u.cancelTo","/mcm3007u");u.queryParam("seniMotoKbn",1);break;
   case "mcm1004u": if(!kind.equals("tk")||id(d,"TM_KEIYAKUJIKAN_ID")==null)throw new McmBusinessException(EXPIRED);u.queryParam("tmKeiyakujikanId",d.get("TM_KEIYAKUJIKAN_ID")).queryParam("seniMotoKbn",1).queryParam("returnTo","/mcm3007u");break;
   // 【VB準拠】旧は Mcm1005uDelivery に契約ID・取引先名・納入先名など（遷移区分 SENIMOTO_KEIYAKU_LINK＝4）を渡す。新の MCM1005U は returnTo=/mcm3007u で遷移区分 4 にし、取引先名・納入先名を受け取る
   case "mcm1005u": if(!kind.equals("tk")||id(d,"TK_KEIYAKU_ID")==null)throw new McmBusinessException(EXPIRED);u.queryParam("tkKeiyakuId",d.get("TK_KEIYAKU_ID")).queryParam("torihikisakiNk",d.get("TORIHIKISAKI_NK")).queryParam("nonyusakiNk",d.get("NONYUSAKI_NK")).queryParam("returnTo","/mcm3007u");break;
   case "mcm1006u": if(!kind.equals("tk")||id(d,"TORIHIKISAKI_ID")==null||id(d,"PLANT_ID")==null)throw new McmBusinessException(EXPIRED);String dk1006=Mcm1006uController.registerDelivery(s,null,"/mcm3007u",null);u.path("/step1").queryParam("dk",dk1006).queryParam("seniMotoKbn",1).queryParam("plantId",d.get("PLANT_ID")).queryParam("torihikisakiId",d.get("TORIHIKISAKI_ID")).queryParam("tmKeiyakujikanIdsStr",d.get("TM_KEIYAKUJIKAN_ID"));for(var e:Map.of("nonyusakiCd","NONYUSAKI_CD","nonyusakiNk","NONYUSAKI_NK","supportId","SUPPORT_ID","plantNk","PLANT_NK","torihikisakiCd","TORIHIKISAKI_CD","torihikisakiNk","TORIHIKISAKI_NK").entrySet())u.queryParam(e.getKey(),d.get(e.getValue()));break;
   // 【VB準拠】MCM0012U：旧は Mcm0012uDelivery にプラントID・納入先ID・納入先コード・納入先名（押した納入先の行の値）を渡す
   default: if(!kind.equals("master"))throw new McmBusinessException(EXPIRED);if(destination.equals("mcm0011u"))u.queryParam("nonyusakiId",d.get("NONYUSAKI_ID")).queryParam("returnUrl","/mcm3007u");else if(destination.equals("mcm0012u"))u.queryParam("plantId",d.get("PLANT_ID")).queryParam("nonyusakiId",d.get("NONYUSAKI_ID")).queryParam("nonyusakiCd",d.get("NONYUSAKI_CD")).queryParam("nonyusakiNk",d.get("NONYUSAKI_NK")).queryParam("returnUrl","/mcm3007u");else u.queryParam("plantId",d.get("PLANT_ID")).queryParam("returnTo0012Url","/mcm3007u");
  }
  return "redirect:"+u.build().encode().toUriString();
 }catch(McmBusinessException|IllegalStateException e){ra.addFlashAttribute("error",e.getMessage());}catch(Exception e){logger.error("3007U遷移失敗",e);ra.addFlashAttribute("error","遷移先を確認できませんでした。再検索してください。");}return self(tabId);}}
 /** MSG_0110E（VB: CPMessageConstant.MSG_0110）。共通ダイアログ定義と同一文言。 */
 public static final String MSG_0110="ブランド構成が設定されていない為、機器構成の設定画面には遷移することは出来ません。";
 /** 「機器構成へ」リンク押下時の事前確認。ブランド構成の有無だけを返し、遷移・セッション更新は行わない。 */
 @GetMapping("/brand-check") @ResponseBody public boolean brandCheck(@RequestParam int rowIndex,@RequestParam(required=false) String tabId,HttpServletRequest request,HttpSession s){
  Map<String,String> d;
  synchronized(s){d=row(tab(s,tabId),request,"master",rowIndex);}
  if(!canView(s,"MCM0013U"))throw new McmBusinessException(DENIED);
  return service.hasBrand(id(d,"PLANT_ID"));
 }
 private static void clear(HttpSession s,String prefix){var keys=Collections.list(s.getAttributeNames());for(String key:keys)if(key.startsWith(prefix))s.removeAttribute(key);}
 /** 取引先一覧の行を、選択中の店舗行（見積ID）分だけ返す。全件をHTMLへ出さず、選択時に取得する。 */
 @GetMapping("/tk-rows") public String tkRows(@RequestParam String quote,@RequestParam(required=false) String tabId,HttpServletRequest request,HttpSession s,Model m){
  /*
   * 【性能改善 A-19】取引先の一覧は検索では取得せず、店舗の行（見積ID）を初めて選んだ時に、その見積の分だけ取得して
   *   grid3Rows の末尾に追加する（添字はリンク・契約破棄の rowIndex に使うため、追加した行の添字は変えない）。
   *   画面の店舗一覧にない見積IDは取得しない（URL 直接指定対策）。
   *   SQL（約 1 秒）の実行中はセッションのロックを外し、先読みと選択の要求を同時に処理する（先読みに選択が待たされないようにする）。
   *   追加はロック内で行い、その間に検索し直された（フォームが入れ替わった）場合は追加しない。
   *   【通番447】取引先の行は、そのタブのフォーム（タブの検索条件）に追加する。
   */
  Tab t;Mcm3007uForm f;List<Integer> indexes=null;
  synchronized(s){
   t=tab(s,tabId);
   if(t.dropped||!t.token.equals(request.getParameter("workflowToken")))throw new IllegalStateException(EXPIRED);
   f=t.form;
   if(!quote.isBlank()){
    indexes=f.getTkLoaded().get(quote);
    if(indexes==null&&f.getGrid2Rows().stream().noneMatch(r->quote.equals(r.getDisplay().get("UM_KIHON_MITSUMORI_ID"))))throw new IllegalStateException(EXPIRED);
   }
  }
  List<Mcm3007uForm.Grid3RowForm> fetched=null;
  if(!quote.isBlank()&&indexes==null)fetched=service.searchTkByQuote(f,new java.math.BigDecimal(quote));
  var items=new ArrayList<Map<String,Object>>();
  synchronized(s){
   if(!quote.isBlank()){
    if(t.form!=f||t.dropped)throw new IllegalStateException(EXPIRED);   // 取得中に検索し直された・結果を捨てた
    indexes=f.getTkLoaded().get(quote);
    if(indexes==null){
     var rows=new ArrayList<>(f.getGrid3Rows());
     indexes=new ArrayList<>();
     for(var r:fetched){indexes.add(rows.size());rows.add(r);}
     f.setGrid3Rows(rows);f.getTkLoaded().put(quote,indexes);
     s.setAttribute(TABS,tabs(s));
    }
    for(int i:indexes){var item=new HashMap<String,Object>();item.put("index",i);item.put("row",f.getGrid3Rows().get(i));items.add(item);}
   }
   var rights=new HashMap<String,Boolean>();rights.put("1004",canView(s,"MCM1004U"));rights.put("1005",canView(s,"MCM1005U"));rights.put("tkUpdate",canUpdate(s,"MCM1005U"));
   m.addAttribute("items",items);m.addAttribute("rights",rights);m.addAttribute("workflowToken",t.token);m.addAttribute("tabId",tabId);
   return "mcm3007u/index :: tkRows";
  }
 }
 @ExceptionHandler({IllegalStateException.class,McmBusinessException.class}) @ResponseBody public org.springframework.http.ResponseEntity<String> expired(RuntimeException e){return org.springframework.http.ResponseEntity.status(409).contentType(new org.springframework.http.MediaType("text","plain",java.nio.charset.StandardCharsets.UTF_8)).body(e.getMessage());}
 @Override protected String getScreenTitle(){return "契約・解約";}
 @Override protected String getFunctionId(){return "MCM3007U";}
}
