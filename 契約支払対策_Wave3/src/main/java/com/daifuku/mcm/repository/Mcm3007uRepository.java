package com.daifuku.mcm.repository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import com.daifuku.mcm.common.DateUtils;
import com.daifuku.mcm.common.SearchSqlUtils;
import com.daifuku.mcm.exception.ExclusiveControlException;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.daifuku.mcm.form.Mcm3007uForm.*;
/** MCM3007UのTableAdapter XMLに基づく検索・選択行の更新。 */
@Repository public class Mcm3007uRepository {
 @Autowired private JdbcTemplate jdbc;
 private static String marks(int n){return String.join(",",Collections.nCopies(n,"?"));}
 private static List<String> states(List<String> values){var r=new ArrayList<String>();for(String s:values){r.add(s);r.add(switch(s){case "1"->"見積";case "2"->"契約";case "3"->"破棄";case "4"->"解約";default->s;});}return r;}
 private static void textFilter(StringBuilder sql,List<Object> args,String column,String value,boolean prefix) {
  if(value==null||value.isBlank())return;
  // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
  if(prefix){sql.append(" AND "+column+" COLLATE "+SearchSqlUtils.BIN+" LIKE ?");args.add(SearchSqlUtils.likeLiteralBracket(value.trim())+"%");}
  else{sql.append(" AND CHARINDEX(?,"+column+" COLLATE "+SearchSqlUtils.BIN+") > 0");args.add(value.trim());}
 }
 private static void names(StringBuilder sql,List<Object> args,String alias,String value,boolean factory,boolean like) {
  if(value==null||value.isBlank())return;
  // 【VB版準拠】店舗見積・契約（searchUva：Mcm3007u_MCM_2004_VTableAdapter.xml）はカナ名と英名の間を空白なし（|| '' ||）で連結する。
  //   納入先（工場名あり）・取引先（UVA）側は空白で区切る（VB版のとおり）。
  String kanaEimeiSep=(!factory&&!like)?"''":"' '";
  String expression="UPPER(CONCAT("+alias+".NONYUSAKI_NK,' ',"+alias+".KYUNONYUSAKI_NK,' ',"+(factory?alias+".NONYUSAKIKOJO_NK,' ',":"")+alias+".NONYUSAKIKANA_KN,"+kanaEimeiSep+","+alias+".NONYUSAKIEIMEI_EN))";
  // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
  sql.append(like?" AND "+expression+" COLLATE "+SearchSqlUtils.BIN+" LIKE UPPER(?)":" AND CHARINDEX(UPPER(?),"+expression+" COLLATE "+SearchSqlUtils.BIN+") > 0");
  args.add(like?"%"+SearchSqlUtils.likeLiteralBracket(value.trim())+"%":value.trim());
 }
 private static void plantName(StringBuilder sql,List<Object> args,String alias,String value,boolean like) {
  if(value==null||value.isBlank())return;
  // 【VB版準拠】Oracle と同じ比較（大文字小文字・全角半角・かなを区別）にするため COLLATE Japanese_BIN2。LIKE の [ は文字扱い
  //   CHARINDEX 側は Mcm3007u_MCM_2004_VTableAdapter.xml の INSTR(UVA.PLANT_NK, :{3}) > 0 と同じく UPPER なし（従来は UPPER で大文字小文字を無視していた）
  sql.append(like?" AND UPPER("+alias+".PLANT_NK) COLLATE "+SearchSqlUtils.BIN+" LIKE UPPER(?)":" AND CHARINDEX(?,"+alias+".PLANT_NK COLLATE "+SearchSqlUtils.BIN+") > 0");args.add(like?"%"+SearchSqlUtils.likeLiteralBracket(value.trim())+"%":value.trim());
 }
 private static void filters(StringBuilder sql,List<Object> args,String alias,String cd,String nk,String sid,String pnk,boolean prefix) {
  textFilter(sql,args,alias+".NONYUSAKI_CD",cd,prefix);names(sql,args,alias,nk,false,prefix);
  textFilter(sql,args,alias+".SUPPORT_ID",sid,prefix);plantName(sql,args,alias,pnk,prefix);
 }
 public static Map<String,String> display(Map<String,Object> row) {
  var d=new LinkedHashMap<String,String>();
  row.forEach((rawKey,v)->{
   String k=rawKey.toUpperCase(Locale.ROOT),text=v==null?"":v.toString();
   if(v instanceof BigDecimal b)text=b.stripTrailingZeros().toPlainString();
   else if(k.endsWith("_DT")) {
    if(v instanceof Timestamp t)text=DateUtils.formatDateTime(t.toLocalDateTime()).substring(0,10);
    else if(v instanceof java.sql.Date dt)text=dt.toLocalDate().toString().replace('-','/');
    else if(v instanceof LocalDateTime dt)text=DateUtils.formatDateTime(dt).substring(0,10);
    else if(v instanceof LocalDate dt)text=dt.toString().replace('-','/');
   }
   // CONTRACT_VERSION/SOURCE_VERSIONは更新判定用の原値。年月日へ丸めない。
   d.put(k,text);
  });
  return d;
 }
 private static String approval(String value) {
  return switch(value==null?"":value){case "0"->"作成中";case "1"->"審査中";case "2"->"承認中";case "3"->"承認済";case "4"->"差戻中";default->value;};
 }
 public static BigDecimal id(Map<String,String>d,String key){String v=d.get(key);return v==null||v.isBlank()?null:new BigDecimal(v);}
 private static String state(String v){return switch(v==null?"":v){case "1"->"見積";case "2"->"契約";case "3"->"破棄";case "4"->"解約";default->v;};}
 /** MCM_2004_V の状態（JOTAI）と同じ計算（UMA＝MCM_UM_KIHON_MITSUMORI、UKV＝MCM_UM_KEIYAKU_NO_V） */
 private static final String UM_JOTAI_EXPR="CASE ISNULL(UKV.UKA_JOTAI,'0') WHEN '2' THEN N'契約' WHEN '3' THEN N'破棄' WHEN '4' THEN N'解約' WHEN '0' THEN CASE UMA.JOTAI WHEN '9' THEN N'作成中' WHEN '0' THEN N'依頼' WHEN '1' THEN N'見積' WHEN '3' THEN N'破棄' ELSE NULL END END";
 /**
  * 【性能改善 A-19】MCM_2004_V と同じ列・計算式の V。不整（FUSEI）だけを、行ごとの相関サブクエリから店舗契約ごとの集計（F）に置き換えた。
  *   ビューのままでは不整のサブクエリが行ごとに繰り返し実行され（Worktable のスキャン約 106 万回）、店舗の検索が SSMS 実測 経過 5.9 秒・CPU 8.0 秒かかっていた
  *   （書き直し後 3.7 秒・3.7 秒）。
  *   不整は UKA_UK_KEIYAKU_ID だけで決まるため、DISTINCT の結果の行数は変わらない。集計に行が無い契約（有効な期間が無い・契約が無い）は
  *   従来の COUNT＝0 と同じく NULL にする（ISNULL(F.PLANT_CNT,0)）。
  *   全件で MCM_2004_V と EXCEPT が双方向 0 件であることを確認済み。ビューの定義を変える場合は、ここも合わせて変える。
  */
 private static final String UM_V_CTE="""
  WITH F AS (
   SELECT UKB.UK_KEIYAKU_ID, COUNT(DISTINCT MAE.PLANT_ID) AS PLANT_CNT
   FROM MCM.MCM_UK_KIKAN UKB
   INNER JOIN MCM.MCM_UK_BRAND UKC           ON UKC.UK_KIKAN_ID     = UKB.UK_KIKAN_ID
   LEFT OUTER JOIN MCM.MCM_UK_KIKIKOSEI UKD  ON UKD.UK_BRAND_ID     = UKC.UK_BRAND_ID
   LEFT OUTER JOIN MCM.MCM_UK_KIKIMEISAI UKE ON UKE.UK_KIKIKOSEI_ID = UKD.UK_KIKIKOSEI_ID
   LEFT OUTER JOIN MCM.MCM_MA_KIKIMEISAI MAF ON MAF.KIKIMEISAI_ID   = UKE.KIKIMEISAI_ID
   LEFT OUTER JOIN MCM.MCM_MA_KIKIKOSEI MAE  ON MAE.KIKIKOSEI_ID    = MAF.KIKIKOSEI_ID
   WHERE UKB.YUKO_FLG <= 0
   GROUP BY UKB.UK_KEIYAKU_ID
  ), V AS (
   SELECT DISTINCT
     UMA.UM_KIHON_MITSUMORI_ID AS UM_KIHON_MITSUMORI_ID
   , CASE ISNULL(UKV.UKA_JOTAI,'0') WHEN '2' THEN N'契約' WHEN '3' THEN N'破棄' WHEN '4' THEN N'解約'
       WHEN '0' THEN CASE UMA.JOTAI WHEN '9' THEN N'作成中' WHEN '0' THEN N'依頼' WHEN '1' THEN N'見積' WHEN '3' THEN N'破棄' ELSE NULL END END AS JOTAI
   , ISNULL(UMA.UM_MITSUMORI_NO, N'(未登録)') AS UM_MITSUMORI_NO
   , CASE ISNULL(UKV.UKA_JOTAI,'0') WHEN '0' THEN NULL ELSE ISNULL(UKV.UKA_KEIYAKU_NO, N'------') END AS KEIYAKU_NO
   , UKV.UKA_UK_KEIYAKU_ID AS UK_KEIYAKU_ID
   , CASE ISNULL(F.PLANT_CNT,0) WHEN 0 THEN NULL WHEN 1 THEN NULL ELSE N'※' END AS FUSEI
   , UMA.NONYUSAKI_ID AS NONYUSAKI_ID
   , ISNULL(MAA.NONYUSAKI_CD, UMA.NONYUSAKI_CD) AS NONYUSAKI_CD
   , ISNULL(MAA.NONYUSAKI_NK, UMA.NONYUSAKI_NK) AS NONYUSAKI_NK
   , MAA.KYUNONYUSAKI_NK AS KYUNONYUSAKI_NK
   , MAA.NONYUSAKIKOJO_NK AS NONYUSAKIKOJO_NK
   , MAA.NONYUSAKIKANA_KN AS NONYUSAKIKANA_KN
   , MAA.NONYUSAKIEIMEI_EN AS NONYUSAKIEIMEI_EN
   , UMA.PLANT_ID AS PLANT_ID
   , ISNULL(MAB.SUPPORT_ID, UMA.SUPPORT_ID) AS SUPPORT_ID
   , ISNULL(MAB.PLANT_NK, UMA.PLANT_NK) AS PLANT_NK
   , UMA.KEIYAKUJIKANTAI AS KEIYAKUJIKANTAI
   , UMA.HOSYUHOHO AS HOSYUHOHO
   , UMA.MITSUMORILEVEL AS MITSUMORILEVEL
   , CAST(UMA.MITSUMORI_DT AS date) AS MITSUMORI_DT
   , UMA.MITSUMORISAKUSEISYA_NK AS MITSUMORISAKUSEISYA_NK
   , UMA.SOFUTENPO_ID AS SOFUTENPO_ID
   , ISNULL(MAR.MEISHO1_NK, UMA.SOFUMEISHO1_NK) AS SOFUMEISHO1_NK
   , ISNULL(MAR.MEISHO2_NK, UMA.SOFUMEISHO2_NK) AS SOFUMEISHO2_NK
   , ISNULL(MAR.MEISHO3_NK, UMA.SOFUMEISHO3_NK) AS SOFUMEISHO3_NK
   , ISNULL(MAR.MEISHO4_NK, UMA.SOFUMEISHO4_NK) AS SOFUMEISHO4_NK
   , ISNULL(MAR.TENPORYAKU_NK, UMA.SOFUTENPORYAKU_NK) AS SOFUTENPORYAKU_NK
   , ISNULL(MAR.TANTO_NK, UMA.SOFUTANTO_NK) AS SOFUTANTO_NK
   , UKV.UKB_IRAITENPO_ID AS IRAITENPO_ID
   , UKV.UKB_IRAIMEISHO1_NK AS IRAIMEISHO1_NK
   , UKV.UKB_IRAIMEISHO2_NK AS IRAIMEISHO2_NK
   , UKV.UKB_IRAIMEISHO3_NK AS IRAIMEISHO3_NK
   , UKV.UKB_IRAIMEISHO4_NK AS IRAIMEISHO4_NK
   , UKV.UKB_IRAITENPORYAKU_NK AS IRAITENPORYAKU_NK
   , UKV.UKB_IRAITANTO_NK AS IRAITANTO_NK
   , UKV.UKA_KEIYAKU_DT AS KEIYAKU_DT
   , UKV.UKA_KAIYAKU_DT AS KAIYAKU_DT
   , CASE UMA.SYOUNIN_JOTAI WHEN '0' THEN N'作成中' WHEN '1' THEN N'審査中' WHEN '2' THEN N'承認中' WHEN '3' THEN N'承認済' WHEN '4' THEN N'差戻中' ELSE N'不明' END AS SYOUNIN_JOTAI
   , CASE WHEN ISNULL(UKV.UKA_JOTAI,'0') IN ('0','3') THEN CASE UMA.JOTAI WHEN '0' THEN N'編集' WHEN '1' THEN N'編集' WHEN '9' THEN N'編集' ELSE NULL END ELSE NULL END AS MITSUMORI_UPD
   , CASE WHEN UMA.UM_KIHON_MITSUMORI_ID IS NOT NULL THEN N'複製' ELSE NULL END AS MITSUMORI_COPY
   , CASE WHEN UKV.UKA_UK_KEIYAKU_ID IS NOT NULL THEN NULL ELSE CASE ISNULL(UMA.JOTAI,'0') WHEN '3' THEN NULL ELSE N'破棄' END END AS MITSUMORI_DEL
   , CASE UMA.JOTAI WHEN '3' THEN NULL ELSE CASE UMA.SYOUNIN_JOTAI WHEN '3' THEN N'契約' ELSE NULL END END AS KEIYAKU_KEIYAKU
   , CASE WHEN UKV.UKA_UK_KEIYAKU_ID IS NOT NULL THEN CASE ISNULL(UKV.UKA_JOTAI,'0') WHEN '3' THEN NULL ELSE N'破棄' END ELSE NULL END AS KEIYAKU_DEL
   FROM MCM.MCM_UM_KIHON_MITSUMORI UMA
   LEFT OUTER JOIN MCM.MCM_UM_KEIYAKU_NO_V UKV ON UKV.UMG_UM_KIHON_MITSUMORI_ID = UMA.UM_KIHON_MITSUMORI_ID
   LEFT OUTER JOIN F                           ON F.UK_KEIYAKU_ID = UKV.UKA_UK_KEIYAKU_ID
   LEFT OUTER JOIN MCM.MCM_MA_NONYUSAKI MAA    ON MAA.NONYUSAKI_ID = UMA.NONYUSAKI_ID
   LEFT OUTER JOIN MCM.MCM_MA_PLANT MAB        ON MAB.PLANT_ID = UMA.PLANT_ID
   LEFT OUTER JOIN MCM.MCM_MA_TENPO MAR        ON MAR.TENPO_ID = UMA.SOFUTENPO_ID
  )
  """;
 public List<Grid1RowForm> searchNonyusaki(String cd,String nk,String sid,String pnk){return searchNonyusaki(cd,nk,sid,pnk,List.of("1","2","3","4"));}
 public List<Grid1RowForm> searchNonyusaki(String cd,String nk,String sid,String pnk,List<String> status){
  // 店舗状態が全て未選択の場合は、VB版（空の状態条件を検索条件から除外）と同様に状態で絞り込まない。
  var st=states(status);var args=new ArrayList<Object>(st);
  // 【性能改善 A-19】MCM_2004_V に行があるかの確認を、状態（JOTAI）の計算に必要な店舗見積・店舗契約だけで行う（UM_JOTAI_EXPR）。
  //   ビューは SELECT DISTINCT のため、行があるかの確認だけでも不整（FUSEI）の計算まで行われていた（SSMS 実測 経過 2.2 秒・CPU 7.9 秒 → 0.63 秒・0.19 秒）。
  //   MCM_2004_V の NONYUSAKI_ID・PLANT_ID は UMA の列そのもので、UMA 以外の結合はすべて LEFT OUTER JOIN のため、行の有無は変わらない。
  //   全件（状態 1〜4）で旧 SQL との EXCEPT が双方向 0 件であることを確認済み。
  var sql=new StringBuilder("SELECT N.*,P.PLANT_ID,P.SUPPORT_ID,P.PLANT_NK,P.NONYU_DT,P.TEKKYO_DT,P.HOSYUSYUSOKU_DT FROM MCM.MCM_MA_NONYUSAKI N JOIN MCM.MCM_MA_PLANT P ON P.NONYUSAKI_ID=N.NONYUSAKI_ID WHERE EXISTS (SELECT 1 FROM MCM.MCM_UM_KIHON_MITSUMORI UMA LEFT OUTER JOIN MCM.MCM_UM_KEIYAKU_NO_V UKV ON UKV.UMG_UM_KIHON_MITSUMORI_ID=UMA.UM_KIHON_MITSUMORI_ID WHERE UMA.NONYUSAKI_ID=N.NONYUSAKI_ID AND UMA.PLANT_ID=P.PLANT_ID"+(st.isEmpty()?"":" AND "+UM_JOTAI_EXPR+" IN ("+marks(st.size())+")")+")");
  textFilter(sql,args,"N.NONYUSAKI_CD",cd,true);names(sql,args,"N",nk,true,false);textFilter(sql,args,"P.SUPPORT_ID",sid,true);plantName(sql,args,"P",pnk,true);sql.append(" ORDER BY N.NONYUSAKI_ID,P.PLANT_ID");
  return jdbc.queryForList(sql.toString(),args.toArray()).stream().map(m->{var d=display(m);var r=new Grid1RowForm();r.setDisplay(d);r.setNonyusakiId(id(d,"NONYUSAKI_ID"));r.setNonyusakiCd(d.get("NONYUSAKI_CD"));r.setNonyusakiNk(d.get("NONYUSAKI_NK"));r.setSupportId(d.get("SUPPORT_ID"));r.setPlantNk(d.get("PLANT_NK"));return r;}).toList();
 }
 public List<Grid2RowForm> searchUva(String cd,String nk,String sid,String pnk,List<String> status){
  // 店舗状態が全て未選択の場合は、VB版と同様に状態で絞り込まない。
  var st=states(status);var args=new ArrayList<Object>(st);
  // 【性能改善 A-19】MCM_2004_V の代わりに、不整（FUSEI）の計算だけを集計に置き換えた同じ内容の V（UM_V_CTE）を使う。
  var sql=new StringBuilder(UM_V_CTE+" SELECT V.*,K.JOTAI AS CONTRACT_STATE,K.LASTUPDATE_DT AS CONTRACT_VERSION,Q.JOTAI AS SOURCE_STATE,Q.LASTUPDATE_DT AS SOURCE_VERSION FROM V LEFT JOIN MCM.MCM_UK_KEIYAKU K ON K.UK_KEIYAKU_ID=V.UK_KEIYAKU_ID LEFT JOIN MCM.MCM_UM_KIHON_MITSUMORI Q ON Q.UM_KIHON_MITSUMORI_ID=V.UM_KIHON_MITSUMORI_ID WHERE "+(st.isEmpty()?"1=1":"V.JOTAI IN ("+marks(st.size())+")"));filters(sql,args,"V",cd,nk,sid,pnk,false);
  // 【VB準拠 通番2274】旧（Oracle）は ORDER BY UM_MITSUMORI_NO ASC, KEIYAKU_NO ASC：文字は2進順、昇順の NULL は最後。
  //   SQL Server は昇順の NULL が先頭のため、契約NO が NULL の行（契約が無い行）を同じ見積NO の中で最後にする。文字の並びは Japanese_BIN2（2進順）にする。
  sql.append(" ORDER BY V.UM_MITSUMORI_NO COLLATE "+SearchSqlUtils.BIN+",CASE WHEN V.KEIYAKU_NO IS NULL THEN 1 ELSE 0 END,V.KEIYAKU_NO COLLATE "+SearchSqlUtils.BIN+",V.UM_KIHON_MITSUMORI_ID,V.UK_KEIYAKU_ID");
  return jdbc.queryForList(sql.toString(),args.toArray()).stream().map(m->{var d=display(m);d.put("JOTAI",state(d.get("JOTAI")));d.put("SYOUNIN_JOTAI",approval(d.get("SYOUNIN_JOTAI")));var r=new Grid2RowForm();r.setDisplay(d);r.setUkKeiyakuId(id(d,"UK_KEIYAKU_ID"));r.setUmKihonMitsumoriId(id(d,"UM_KIHON_MITSUMORI_ID"));r.setJotai(d.get("JOTAI"));r.setShoruiNo(d.get("UM_MITSUMORI_NO"));r.setNonyusakiNk(d.get("NONYUSAKI_NK"));r.setSupportId(d.get("SUPPORT_ID"));r.setPlantNk(d.get("PLANT_NK"));r.setKeiyakuNo(d.get("KEIYAKU_NO"));r.setKeiyakuDt(d.get("KEIYAKU_DT"));r.setKaiyakuDt(d.get("KAIYAKU_DT"));r.setShoninJotai(d.get("SYOUNIN_JOTAI"));return r;}).toList();
 }
 public List<Grid3RowForm> searchTka(String cd,String nk,String sid,String pnk,List<String> status){
  // 取引先状態が全て未選択の場合は、VB版（空の状態条件を検索条件から除外）と同様に状態で絞り込まない。
  var st=states(status);var args=new ArrayList<Object>(st);
  var sql=new StringBuilder("SELECT DISTINCT V.*,X.UM_KIHON_MITSUMORI_ID,K.JOTAI AS CONTRACT_STATE,K.LASTUPDATE_DT AS CONTRACT_VERSION,TM.JOTAI AS SOURCE_STATE,TM.LASTUPDATE_DT AS SOURCE_VERSION,CASE WHEN K.JOTAI='3' AND TM.JOTAI='1' THEN 1 ELSE 0 END AS RETURNED_ESTIMATE,TRY_CAST(V.KEIYAKUJIKANTAI AS DECIMAL(18,6)) AS SORT_HOURS,CASE WHEN TRY_CAST(V.KEIYAKUJIKANTAI AS DECIMAL(18,6)) IS NULL THEN 1 ELSE 0 END AS SORT_HOURS_NULL,V.TM_IRAI_NO COLLATE "+SearchSqlUtils.BIN+" AS SORT_IRAI_NO FROM MCM.MCM_1003_V V JOIN (SELECT DISTINCT C.TM_IRAI_ID,B.UM_KIHON_MITSUMORI_ID FROM MCM.MCM_TM_KIKIKOSEI C JOIN MCM.MCM_TM_KIKIMEISAI D ON D.TM_KIKIKOSEI_ID=C.TM_KIKIKOSEI_ID JOIN MCM.MCM_TM_KOTAIMEISAI E ON E.TM_KIKIMEISAI_ID=D.TM_KIKIMEISAI_ID JOIN MCM.MCM_UM_KOTAIMEISAI UE ON UE.KOTAIKANRI_ID=E.KOTAIKANRI_ID JOIN MCM.MCM_UM_KIKIMEISAI UD ON UD.UM_KIKIMEISAI_ID=UE.UM_KIKIMEISAI_ID JOIN MCM.MCM_UM_KIKIKOSEI UC ON UC.UM_KIKIKOSEI_ID=UD.UM_KIKIKOSEI_ID JOIN MCM.MCM_UM_KIHON_BRAND B ON B.UM_KIHON_BRAND_ID=UC.UM_KIHON_BRAND_ID) X ON X.TM_IRAI_ID=V.TM_IRAI_ID LEFT JOIN MCM.MCM_TK_KEIYAKU K ON K.TK_KEIYAKU_ID=V.TK_KEIYAKU_ID LEFT JOIN MCM.MCM_TM_KEIYAKUJIKAN TM ON TM.TM_KEIYAKUJIKAN_ID=V.TM_KEIYAKUJIKAN_ID WHERE "+(st.isEmpty()?"1=1":"V.JOTAI IN ("+marks(st.size())+")"));filters(sql,args,"V",cd,nk,sid,pnk,true);sql.append(" ORDER BY SORT_IRAI_NO DESC,SORT_HOURS_NULL,SORT_HOURS,V.TM_KEIYAKUJIKAN_ID,X.UM_KIHON_MITSUMORI_ID");
  return jdbc.queryForList(sql.toString(),args.toArray()).stream().map(Mcm3007uRepository::tkRow).toList();
 }
 /** 取引先の一覧の1行（searchTka・searchTkaByQuote 共通） */
 private static Grid3RowForm tkRow(Map<String,Object> m){var d=display(m);if(d.containsKey("KEIYAKU_NO_DISPLAY")){String disp=d.remove("KEIYAKU_NO_DISPLAY");d.put("KEIYAKU_NO",disp==null?"":disp);}d.put("JOTAI",state(d.get("JOTAI")));if("1".equals(d.remove("RETURNED_ESTIMATE"))){d.put("KEIYAKU_KEIYAKU","契約");d.put("KEIYAKU_DEL","");}d.remove("SORT_HOURS");d.remove("SORT_HOURS_NULL");d.remove("SORT_IRAI_NO");d.put("SHONINJOTAI",approval(d.get("SHONINJOTAI")));
   var r=new Grid3RowForm();r.setDisplay(d);r.setTkKeiyakuId(id(d,"TK_KEIYAKU_ID"));r.setTmKeiyakujikanId(id(d,"TM_KEIYAKUJIKAN_ID"));r.setJotai(d.get("JOTAI"));r.setIraino(d.get("TM_IRAI_NO"));r.setTorihikisakiCd(d.get("TORIHIKISAKI_CD"));r.setTorihikisakiNk(d.get("TORIHIKISAKI_NK"));r.setNonyusakiNk(d.get("NONYUSAKI_NK"));r.setSupportId(d.get("SUPPORT_ID"));r.setPlantNk(d.get("PLANT_NK"));r.setKeiyakuNo(d.get("KEIYAKU_NO"));r.setKeiyakuDt(d.get("KEIYAKU_DT"));r.setKaiyakuDt(d.get("KAIYAKU_DT"));r.setShoninJotai(d.get("SHONINJOTAI"));return r;}
 /**
  * 【性能改善 A-19】searchTka を見積ID（UM_KIHON_MITSUMORI_ID）1件分に絞ったもの。
  *   searchTka のサブクエリ X（取引先見積の個体と店舗見積の個体の突き合わせ）は絞り込みなしで全データ（約 20 万組）を作り、
  *   SQL 全体で 40 秒（SSMS 実測）かかっていた。X を店舗見積の側から見積ID で絞って作る（SSMS 実測 約 1 秒・231 行）。
  *   SELECT 句・結合・検索条件・並び順は searchTka と同じ。結果は searchTka の結果から X.UM_KIHON_MITSUMORI_ID が
  *   一致する行を抜き出したものと同じになる。
  */
 private List<Grid3RowForm> searchTkaByQuoteView(String cd,String nk,String sid,String pnk,List<String> status,BigDecimal umKihonMitsumoriId){
  var st=states(status);var args=new ArrayList<Object>();args.add(umKihonMitsumoriId);args.addAll(st);
  var sql=new StringBuilder("SELECT DISTINCT V.*,CASE WHEN V.FUSEI IS NOT NULL AND DATALENGTH(V.FUSEI)>0 THEN ISNULL(V.KEIYAKU_NO,N'')+N' '+V.FUSEI ELSE V.KEIYAKU_NO END AS KEIYAKU_NO_DISPLAY,X.UM_KIHON_MITSUMORI_ID,K.JOTAI AS CONTRACT_STATE,K.LASTUPDATE_DT AS CONTRACT_VERSION,TM.JOTAI AS SOURCE_STATE,TM.LASTUPDATE_DT AS SOURCE_VERSION,CASE WHEN K.JOTAI='3' AND TM.JOTAI='1' THEN 1 ELSE 0 END AS RETURNED_ESTIMATE,TRY_CAST(V.KEIYAKUJIKANTAI AS DECIMAL(18,6)) AS SORT_HOURS,CASE WHEN TRY_CAST(V.KEIYAKUJIKANTAI AS DECIMAL(18,6)) IS NULL THEN 1 ELSE 0 END AS SORT_HOURS_NULL,V.TM_IRAI_NO COLLATE "+SearchSqlUtils.BIN+" AS SORT_IRAI_NO FROM (SELECT DISTINCT C.TM_IRAI_ID,B.UM_KIHON_MITSUMORI_ID FROM MCM.MCM_UM_KIHON_BRAND B JOIN MCM.MCM_UM_KIKIKOSEI UC ON UC.UM_KIHON_BRAND_ID=B.UM_KIHON_BRAND_ID JOIN MCM.MCM_UM_KIKIMEISAI UD ON UD.UM_KIKIKOSEI_ID=UC.UM_KIKIKOSEI_ID JOIN MCM.MCM_UM_KOTAIMEISAI UE ON UE.UM_KIKIMEISAI_ID=UD.UM_KIKIMEISAI_ID JOIN MCM.MCM_TM_KOTAIMEISAI E ON E.KOTAIKANRI_ID=UE.KOTAIKANRI_ID JOIN MCM.MCM_TM_KIKIMEISAI D ON D.TM_KIKIMEISAI_ID=E.TM_KIKIMEISAI_ID JOIN MCM.MCM_TM_KIKIKOSEI C ON C.TM_KIKIKOSEI_ID=D.TM_KIKIKOSEI_ID WHERE B.UM_KIHON_MITSUMORI_ID=?) X JOIN MCM.MCM_1003_V V ON V.TM_IRAI_ID=X.TM_IRAI_ID LEFT JOIN MCM.MCM_TK_KEIYAKU K ON K.TK_KEIYAKU_ID=V.TK_KEIYAKU_ID LEFT JOIN MCM.MCM_TM_KEIYAKUJIKAN TM ON TM.TM_KEIYAKUJIKAN_ID=V.TM_KEIYAKUJIKAN_ID WHERE "+(st.isEmpty()?"1=1":"V.JOTAI IN ("+marks(st.size())+")"));filters(sql,args,"V",cd,nk,sid,pnk,true);sql.append(" ORDER BY SORT_IRAI_NO DESC,SORT_HOURS_NULL,SORT_HOURS,V.TM_KEIYAKUJIKAN_ID,X.UM_KIHON_MITSUMORI_ID");
  return jdbc.queryForList(sql.toString(),args.toArray()).stream().map(Mcm3007uRepository::tkRow).toList();
 }
 /** 見積ID（UM_KIHON_MITSUMORI_ID）の個体と突き合わせた取引先見積依頼ID（searchTkaByQuoteView のサブクエリ X と同じ） */
 private static final String TK_IRAI_IDS_BY_QUOTE="SELECT DISTINCT C.TM_IRAI_ID FROM MCM.MCM_UM_KIHON_BRAND B JOIN MCM.MCM_UM_KIKIKOSEI UC ON UC.UM_KIHON_BRAND_ID=B.UM_KIHON_BRAND_ID JOIN MCM.MCM_UM_KIKIMEISAI UD ON UD.UM_KIKIKOSEI_ID=UC.UM_KIKIKOSEI_ID JOIN MCM.MCM_UM_KOTAIMEISAI UE ON UE.UM_KIKIMEISAI_ID=UD.UM_KIKIMEISAI_ID JOIN MCM.MCM_TM_KOTAIMEISAI E ON E.KOTAIKANRI_ID=UE.KOTAIKANRI_ID JOIN MCM.MCM_TM_KIKIMEISAI D ON D.TM_KIKIMEISAI_ID=E.TM_KIKIMEISAI_ID JOIN MCM.MCM_TM_KIKIKOSEI C ON C.TM_KIKIKOSEI_ID=D.TM_KIKIKOSEI_ID WHERE B.UM_KIHON_MITSUMORI_ID=?";
 /**
  * MCM_1003_V（内部の MCM_TM_KEIYAKU_NO_V・MCM_TK_KOTAIMEISAI_V を含む）と同じ列・計算式を、取引先見積依頼ID（{IDS}）で先に絞り込んで作る。
  *   ビューのままでは、MCM_TM_KEIYAKU_NO_V（DISTINCT と MAX(TK_KIKAN_ID) のサブクエリを含む）に依頼IDの条件が入らず、
  *   毎回全件を並列で集計していた（SSMS 実測：CPU 約 3.2 秒／経過 0.5 秒。同時に実行されると 1 件 3〜12 秒）。
  *   書き直し後は CPU 約 0.2 秒／経過 0.2 秒（SSMS 実測）。全件（63,451 行）で MCM_1003_V と EXCEPT が双方向 0 件であることを確認済み。
  *   ビューの定義を変える場合は、ここも合わせて変える。
  */
 private static final String TK_V_BY_IRAI_IDS="""
  WITH TMBX AS (
   SELECT * FROM MCM.MCM_TM_KEIYAKUJIKAN WHERE TM_IRAI_ID IN ({IDS})
  ), TKV AS (
   SELECT DISTINCT TKA.KEIYAKU_NO AS TKA_KEIYAKU_NO, ISNULL(TKA.SHOKAI_KEIYAKU_DT,TKA.KEIYAKU_DT) AS TKA_KEIYAKU_DT, TKA.KAIYAKU_DT AS TKA_KAIYAKU_DT,
          TKA.TK_KEIYAKU_ID AS TKA_TK_KEIYAKU_ID, TKA.SHONINJOTAI AS TKA_SHONINJOTAI, TKA.JOTAI AS TKA_JOTAI, TKA.PACK_FLG AS TKA_PACK_FLG,
          TMB.TM_KEIYAKUJIKAN_ID AS TMB_TM_KEIYAKUJIKAN_ID
   FROM TMBX TMB
   JOIN MCM.MCM_TM_KIKAN TMG       ON TMG.TM_KEIYAKUJIKAN_ID = TMB.TM_KEIYAKUJIKAN_ID
   JOIN MCM.MCM_TM_TANKA TMF       ON TMF.TM_KIKAN_ID        = TMG.TM_KIKAN_ID
   JOIN MCM.MCM_TK_TANKA TKF       ON TKF.TM_TANKA_ID        = TMF.TM_TANKA_ID
   JOIN MCM.MCM_TK_KIKIMEISAI TKD  ON TKD.TK_KIKIMEISAI_ID   = TKF.TK_KIKIMEISAI_ID
   JOIN MCM.MCM_TK_KIKIKOSEI TKC   ON TKC.TK_KIKIKOSEI_ID    = TKD.TK_KIKIKOSEI_ID
   JOIN MCM.MCM_TK_KIKAN TKB       ON TKB.TK_KIKAN_ID        = TKC.TK_KIKAN_ID
   JOIN MCM.MCM_TK_KOTAIMEISAI TKE ON TKE.TK_KIKIMEISAI_ID   = TKD.TK_KIKIMEISAI_ID
   JOIN MCM.MCM_TK_KEIYAKU TKA     ON TKA.TK_KEIYAKU_ID      = TKB.TK_KEIYAKU_ID
   WHERE TKB.YUKO_FLG <= 0
     AND TKB.TK_KIKAN_ID = (SELECT MAX(S.TK_KIKAN_ID) FROM MCM.MCM_TK_KIKAN S WHERE S.TK_KEIYAKU_ID = TKA.TK_KEIYAKU_ID AND S.YUKO_FLG <= 0)
  ), V AS (
   SELECT TMB.TM_IRAI_ID, TMB.TM_KEIYAKUJIKAN_ID,
    CASE ISNULL(TKV.TKA_JOTAI,'0') WHEN '2' THEN N'契約' WHEN '3' THEN N'破棄' WHEN '4' THEN N'解約'
         WHEN '0' THEN CASE TMB.JOTAI WHEN '9' THEN N'作成中' WHEN '0' THEN N'依頼' WHEN '1' THEN N'見積' WHEN '3' THEN N'破棄' ELSE NULL END END AS JOTAI,
    TMA.TM_IRAI_NO, TMA.MITSUMORI_DT, TMA.IRAITANTOSYA, TMA.KAITOKIZITSU_DT, TMB.KEIYAKUJIKANTAI,
    CASE ISNULL(TKV.TKA_JOTAI,'0') WHEN '0' THEN NULL ELSE ISNULL(TKV.TKA_KEIYAKU_NO,'------') END AS KEIYAKU_NO,
    TKV.TKA_PACK_FLG AS PACK_FLG, TKV.TKA_TK_KEIYAKU_ID AS TK_KEIYAKU_ID,
    CASE (SELECT COUNT(DISTINCT MAE.PLANT_ID)
            FROM MCM.MCM_TK_KIKAN TKB
            JOIN MCM.MCM_TK_KIKIKOSEI TKC  ON TKC.TK_KIKAN_ID     = TKB.TK_KIKAN_ID
            JOIN MCM.MCM_TK_KIKIMEISAI TKD ON TKD.TK_KIKIKOSEI_ID = TKC.TK_KIKIKOSEI_ID
            JOIN MCM.MCM_MA_KIKIMEISAI MAF ON MAF.KIKIMEISAI_ID   = TKD.KIKIMEISAI_ID
            JOIN MCM.MCM_MA_KIKIKOSEI MAE  ON MAE.KIKIKOSEI_ID    = MAF.KIKIKOSEI_ID
           WHERE TKB.TK_KEIYAKU_ID = TKV.TKA_TK_KEIYAKU_ID AND TKB.YUKO_FLG <= 0)
         WHEN 0 THEN NULL WHEN 1 THEN NULL ELSE '※' END AS FUSEI,
    TMA.TORIHIKISAKI_ID, TMA.TORIHIKISAKI_CD, TMA.TORIHIKISAKI_NK, TMA.NONYUSAKI_ID,
    MAA.NONYUSAKI_CD, MAA.NONYUSAKI_NK, MAA.KYUNONYUSAKI_NK, MAA.NONYUSAKIKOJO_NK, MAA.NONYUSAKIKANA_KN, MAA.NONYUSAKIEIMEI_EN,
    TMA.PLANT_ID, TMA.SUPPORT_ID, TMA.PLANT_NK, TMA.HOSYUHOHO, TMA.TENKENUMU, TMA.TENKENKANOYOBI, TMA.YAKANTAIOUMU,
    TKV.TKA_KEIYAKU_DT AS KEIYAKU_DT, TKV.TKA_KAIYAKU_DT AS KAIYAKU_DT,
    N'依頼' AS MITSUMORI_IRAI, N'複製' AS MITSUMORI_COPY,
    CASE WHEN ISNULL(TKV.TKA_JOTAI,'0') IN ('2','4') THEN NULL ELSE CASE ISNULL(TMB.JOTAI,'0') WHEN '3' THEN NULL ELSE N'破棄' END END AS MITSUMORI_DEL,
    CASE TMB.JOTAI WHEN '1' THEN N'契約' ELSE NULL END AS KEIYAKU_KEIYAKU,
    CASE WHEN TKV.TKA_TK_KEIYAKU_ID IS NOT NULL THEN CASE ISNULL(TKV.TKA_JOTAI,'0') WHEN '3' THEN NULL ELSE N'破棄' END ELSE NULL END AS KEIYAKU_DEL,
    CASE TKV.TKA_SHONINJOTAI WHEN '0' THEN N'作成中' WHEN '1' THEN N'審査中' WHEN '2' THEN N'承認中' WHEN '3' THEN N'承認済' WHEN '4' THEN N'差戻中' ELSE NULL END AS SHONINJOTAI
   FROM MCM.MCM_TM_MITSUMORI TMA
   JOIN TMBX TMB ON TMB.TM_IRAI_ID = TMA.TM_IRAI_ID
   LEFT JOIN TKV ON TKV.TMB_TM_KEIYAKUJIKAN_ID = TMB.TM_KEIYAKUJIKAN_ID
   LEFT JOIN MCM.MCM_MA_NONYUSAKI MAA ON MAA.NONYUSAKI_ID = TMA.NONYUSAKI_ID
  )
  """;
 /** 依頼IDの IN 句に並べる上限。超える場合はビューを使う従来の SQL（searchTkaByQuoteView）で取得する（パラメーター数の上限 2,100 の手前） */
 private static final int TK_IN_MAX=1000;
 /**
  * 【性能改善 A-19】取引先の一覧（選択した店舗の行の見積ID 1件分）。
  *   1. 見積IDの個体と突き合わせた依頼IDを取得する（SSMS 実測 0.1〜0.2 秒）。0件なら取引先も0行（SQL は実行しない）。
  *   2. 依頼IDで先に絞り込んだ MCM_1003_V 相当（TK_V_BY_IRAI_IDS）から、従来と同じ列・検索条件・並び順で取得する。
  *   結果は searchTkaByQuoteView（ビュー＋サブクエリ X の結合）と同じ。X は見積ID 1件分のため依頼IDは重複せず、
  *   X.UM_KIHON_MITSUMORI_ID は常に引数の見積IDになる。
  *   IN 句の個数は 2 のべき乗に切り上げ、余りは最後の依頼IDで埋める（同じ値の重複は結果に影響しない。実行計画の再利用のため）。
  */
 public List<Grid3RowForm> searchTkaByQuote(String cd,String nk,String sid,String pnk,List<String> status,BigDecimal umKihonMitsumoriId){
  var ids=jdbc.queryForList(TK_IRAI_IDS_BY_QUOTE,BigDecimal.class,umKihonMitsumoriId).stream().filter(Objects::nonNull).toList();
  if(ids.isEmpty())return List.of();
  if(ids.size()>TK_IN_MAX)return searchTkaByQuoteView(cd,nk,sid,pnk,status,umKihonMitsumoriId);
  int n=1;while(n<ids.size())n<<=1;if(n>TK_IN_MAX)n=ids.size();
  var args=new ArrayList<Object>();for(int i=0;i<n;i++)args.add(ids.get(Math.min(i,ids.size()-1)));
  args.add(umKihonMitsumoriId);
  var st=states(status);args.addAll(st);
  var sql=new StringBuilder(TK_V_BY_IRAI_IDS.replace("{IDS}",marks(n)));
  sql.append(" SELECT DISTINCT V.*,CASE WHEN V.FUSEI IS NOT NULL AND DATALENGTH(V.FUSEI)>0 THEN ISNULL(V.KEIYAKU_NO,N'')+N' '+V.FUSEI ELSE V.KEIYAKU_NO END AS KEIYAKU_NO_DISPLAY,? AS UM_KIHON_MITSUMORI_ID,K.JOTAI AS CONTRACT_STATE,K.LASTUPDATE_DT AS CONTRACT_VERSION,TM.JOTAI AS SOURCE_STATE,TM.LASTUPDATE_DT AS SOURCE_VERSION,CASE WHEN K.JOTAI='3' AND TM.JOTAI='1' THEN 1 ELSE 0 END AS RETURNED_ESTIMATE,TRY_CAST(V.KEIYAKUJIKANTAI AS DECIMAL(18,6)) AS SORT_HOURS,CASE WHEN TRY_CAST(V.KEIYAKUJIKANTAI AS DECIMAL(18,6)) IS NULL THEN 1 ELSE 0 END AS SORT_HOURS_NULL,V.TM_IRAI_NO COLLATE "+SearchSqlUtils.BIN+" AS SORT_IRAI_NO FROM V LEFT JOIN MCM.MCM_TK_KEIYAKU K ON K.TK_KEIYAKU_ID=V.TK_KEIYAKU_ID LEFT JOIN MCM.MCM_TM_KEIYAKUJIKAN TM ON TM.TM_KEIYAKUJIKAN_ID=V.TM_KEIYAKUJIKAN_ID WHERE "+(st.isEmpty()?"1=1":"V.JOTAI IN ("+marks(st.size())+")"));
  filters(sql,args,"V",cd,nk,sid,pnk,true);sql.append(" ORDER BY SORT_IRAI_NO DESC,SORT_HOURS_NULL,SORT_HOURS,V.TM_KEIYAKUJIKAN_ID");
  return jdbc.queryForList(sql.toString(),args.toArray()).stream().map(Mcm3007uRepository::tkRow).toList();
 }
 /** 再検索とUPDATEの間に変わった契約/元見積も、同じトランザクション内で検出する。 */
 public void verifyDiscard(boolean um,BigDecimal contract,BigDecimal source,Map<String,String> snapshot) {
  String table=um?"MCM_UK_KEIYAKU":"MCM_TK_KEIYAKU",key=um?"UK_KEIYAKU_ID":"TK_KEIYAKU_ID";
  String sourceTable=um?"MCM_UM_KIHON_MITSUMORI":"MCM_TM_KEIYAKUJIKAN",sourceKey=um?"UM_KIHON_MITSUMORI_ID":"TM_KEIYAKUJIKAN_ID";
  checkLocked(table,key,contract,snapshot,"CONTRACT");checkLocked(sourceTable,sourceKey,source,snapshot,"SOURCE");
  var count=jdbc.queryForObject("SELECT COUNT(*) FROM MCM."+(um?"MCM_2004_V":"MCM_1003_V")+" WHERE "+key+"=? AND "+sourceKey+"=? AND KEIYAKU_DEL IS NOT NULL AND LTRIM(RTRIM(KEIYAKU_DEL)) <> ''",Integer.class,contract,source);
  if(count==null||count==0||!Set.of("1","2","4").contains(snapshot.getOrDefault("CONTRACT_STATE","")))throw conflict();
 }
 private void checkLocked(String table,String key,BigDecimal value,Map<String,String> snapshot,String prefix) {
  var rows=jdbc.queryForList("SELECT JOTAI AS CURRENT_STATE,LASTUPDATE_DT AS CURRENT_VERSION FROM MCM."+table+" WITH (UPDLOCK, HOLDLOCK) WHERE "+key+"=?",value);
  if(rows.size()!=1||!snapshot.containsKey(prefix+"_STATE")||!snapshot.containsKey(prefix+"_VERSION"))throw conflict();
  var current=display(rows.get(0));if(current.get("CURRENT_STATE").isBlank())throw conflict();
  if(!Objects.equals(current.get("CURRENT_STATE"),snapshot.get(prefix+"_STATE"))||!Objects.equals(current.get("CURRENT_VERSION"),snapshot.get(prefix+"_VERSION")))throw conflict();
 }
 /** 契約破棄の競合。文言は契約破棄共通（MCM1003U/1009U/1010Uと統一）。 */
 private static ExclusiveControlException conflict(){return new ExclusiveControlException(com.daifuku.mcm.common.McmConstants.MSG_CONTRACT_CHANGED);}
 private static Timestamp version(String value){return value==null||value.isBlank()?null:Timestamp.valueOf(value.replace('T',' '));}
 public void discard(boolean um,BigDecimal contract,BigDecimal source,Map<String,String> snapshot,String userName) {
  String table=um?"MCM_UK_KEIYAKU":"MCM_TK_KEIYAKU",key=um?"UK_KEIYAKU_ID":"TK_KEIYAKU_ID";
  Timestamp ts=version(snapshot.get("CONTRACT_VERSION"));
  int count=jdbc.update("UPDATE MCM."+table+" SET JOTAI='3',LASTUPDATE_DT=CURRENT_TIMESTAMP,LASTUPDATE_BY=? WHERE "+key+"=? AND JOTAI=? AND (LASTUPDATE_DT=? OR (LASTUPDATE_DT IS NULL AND ? IS NULL))",userName,contract,snapshot.get("CONTRACT_STATE"),ts,ts);
  if(count!=1)throw conflict();
  String sourceTable=um?"MCM_UM_KIHON_MITSUMORI":"MCM_TM_KEIYAKUJIKAN",sourceKey=um?"UM_KIHON_MITSUMORI_ID":"TM_KEIYAKUJIKAN_ID";
  Timestamp sourceTs=version(snapshot.get("SOURCE_VERSION"));
  // 【VB準拠 通番2282】旧の店舗の見積（MCM_UM_KIHON_MITSUMORI）の UPDATE は SET JOTAI だけ（更新者・更新日時は変えない）。
  //   取引先の契約時間（MCM_TM_KEIYAKUJIKAN）は旧も全列の UPDATE のため、更新者・更新日時も変える。条件（状態・更新日時）は両方とも同じ
  String sourceSet=um?"JOTAI='1'":"JOTAI='1',LASTUPDATE_DT=CURRENT_TIMESTAMP,LASTUPDATE_BY=?";
  var sourceArgs=new ArrayList<Object>();if(!um)sourceArgs.add(userName);
  sourceArgs.addAll(Arrays.asList(source,snapshot.get("SOURCE_STATE"),snapshot.get("SOURCE_STATE"),sourceTs,sourceTs));
  count=jdbc.update("UPDATE MCM."+sourceTable+" SET "+sourceSet+" WHERE "+sourceKey+"=? AND (JOTAI=? OR (JOTAI IS NULL AND ? IS NULL)) AND (LASTUPDATE_DT=? OR (LASTUPDATE_DT IS NULL AND ? IS NULL))",sourceArgs.toArray());
  if(count!=1)throw conflict();
 }
 public YearMonth currentMonth(){return YearMonth.from(jdbc.queryForObject("SELECT CURRENT_TIMESTAMP",Timestamp.class).toLocalDateTime());}
 public LocalDate getMinSiharaiTsuki(BigDecimal id){var d=jdbc.queryForObject("SELECT MIN(D.TSUKI) FROM MCM.MCM_TK_SIHARAIMEISAI D JOIN MCM.MCM_TK_SIHARAI S ON S.TK_SIHARAI_ID=D.TK_SIHARAI_ID JOIN MCM.MCM_TK_KIKAN K ON K.TK_KIKAN_ID=S.TK_KIKAN_ID WHERE K.TK_KEIYAKU_ID=?",java.sql.Date.class,id);return d==null?null:d.toLocalDate();}
 public boolean hasBrand(BigDecimal plantId){return plantId!=null&&jdbc.queryForObject("SELECT COUNT(*) FROM MCM.MCM_MA_BRAND_KOSEI WHERE PLANT_ID=?",Integer.class,plantId)>0;}
}
