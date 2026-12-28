package com.daifuku.mcm.service;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.daifuku.mcm.constants.Mcm2005uConstants;
import com.daifuku.mcm.repository.Mcm2005uRepository;

/** VBの数量×単価、ブランド期間保守費、期間見積合計を同一トランザクションで計算する。 */
@Service
public class McmCustomerTotalsService {
    private final JdbcTemplate jdbc;
    private final Mcm2005uRepository details;
    public McmCustomerTotalsService(JdbcTemplate jdbc,Mcm2005uRepository details){this.jdbc=jdbc;this.details=details;}

    @Transactional
    public void recalculate(BigDecimal id,String user){
        jdbc.queryForList("SELECT UM_KIHON_MITSUMORI_ID FROM MCM.MCM_UM_KIHON_MITSUMORI WITH (UPDLOCK,HOLDLOCK) WHERE UM_KIHON_MITSUMORI_ID=?",id);
        var periods=jdbc.queryForList("SELECT UM_MITSUMORI_ID FROM MCM.MCM_UM_MITSUMORI WHERE UM_KIHON_MITSUMORI_ID=? ORDER BY KAISI_DT,UM_MITSUMORI_ID",id);
        var brands=jdbc.queryForList("SELECT B.*,M.DREMOS_KIN,M.REMOTE_KIN FROM MCM.MCM_UM_KIHON_BRAND B LEFT JOIN MCM.MCM_MA_BRAND M ON M.BRAND_ID=B.BRAND_ID WHERE B.UM_KIHON_MITSUMORI_ID=?",id);
        for(var p:periods){
            BigDecimal total=BigDecimal.ZERO,hardTotal=BigDecimal.ZERO;
            for(var b:brands){
                var rows=details.findTankaRows(num(p,"UM_MITSUMORI_ID"),num(b,"UM_KIHON_BRAND_ID"));
                BigDecimal hard=BigDecimal.ZERO,controller=BigDecimal.ZERO;
                // 【VB準拠】Mcm2005uTabControl は機器構成のフラグ（K.CONTROLLER_FLG）でコントローラ判定する
                for(var r:rows){BigDecimal amount=nz(r.getHyojunKin()).multiply(new BigDecimal(r.getSuryoNm()));if("1".equals(r.getKoseiControllerFlg()))controller=controller.add(amount);else hard=hard.add(amount);}
                var bp=jdbc.queryForList("SELECT CHOSEI_KIN FROM MCM.MCM_UM_BRAND WHERE UM_KIHON_BRAND_ID=? AND UM_MITSUMORI_ID=?",b.get("UM_KIHON_BRAND_ID"),p.get("UM_MITSUMORI_ID"));
                if(bp.size()!=1)throw new IllegalStateException("ブランドと期間の組合せが不足しています。機器選定を確認してください。");
                BigDecimal hoshu=hard.add(num(b,"HOSEISOFTHOSHU_KIN")).subtract(num(bp.get(0),"CHOSEI_KIN"));
                jdbc.update("UPDATE MCM.MCM_UM_BRAND SET HARDHOSYU_KIN=?,HOSHU_KIN=?,LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_BRAND_ID=? AND UM_MITSUMORI_ID=?",hard,hoshu,user,b.get("UM_KIHON_BRAND_ID"),p.get("UM_MITSUMORI_ID"));
                hardTotal=hardTotal.add(hard);total=total.add(hoshu).add(controller);
                if(num(b,"DREMOS_FLG").intValue()==1)total=total.add(num(b,"DREMOS_KIN"));
                if(num(b,"REMOTE_FLG").intValue()==1)total=total.add(num(b,"REMOTE_KIN"));
            }
            jdbc.update("UPDATE MCM.MCM_UM_MITSUMORI SET HARDHOSYU_KIN=?,MITSUMORI_GKIN=?,LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_MITSUMORI_ID=?",hardTotal,total,user,p.get("UM_MITSUMORI_ID"));
        }
        // 手入力された補正ソフト保守費は維持し、基本ハード保守費は期間最大値を反映する。
        for(var b:brands)jdbc.update("UPDATE MCM.MCM_UM_KIHON_BRAND SET HARDHOSYU_KIN=(SELECT MAX(HARDHOSYU_KIN) FROM MCM.MCM_UM_BRAND WHERE UM_KIHON_BRAND_ID=?),LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_BRAND_ID=?",b.get("UM_KIHON_BRAND_ID"),user,b.get("UM_KIHON_BRAND_ID"));
        jdbc.update("UPDATE MCM.MCM_UM_KIHON_MITSUMORI SET LASTUPDATE_DT=GETDATE(),LASTUPDATE_BY=? WHERE UM_KIHON_MITSUMORI_ID=?",user,id);
    }

    /**
     * recalculate と同じ金額を計算し、値が変わる行だけを書く（MCM2003U の見積登録（下書きの登録）だけが使う）。
     * 【VB準拠 通番1762】CPDBUtility.Update は RowState が Modified の行だけを書き、そのときだけ更新者・更新日時を入れる。
     *   VB の SenteiAriUpdate は期間の金額・ブランドのハード保守費を値が違うときだけ代入するため、金額の変わらない行は書かれず、
     *   更新者・更新日時も変わらない。ヘッダの行は見積登録が毎回書く（依頼元・送付先の名称を代入する）ため、ここでは書かない。
     *   ほかの画面（MCM2005U など）が使う recalculate は変えない。
     * @param now 更新日時（見積登録の処理の始めに取った DB の時刻。VB のフレームと同じく1つにそろえる）
     */
    @Transactional
    public void recalculateChanged(BigDecimal id,String user,java.sql.Timestamp now){
        jdbc.queryForList("SELECT UM_KIHON_MITSUMORI_ID FROM MCM.MCM_UM_KIHON_MITSUMORI WITH (UPDLOCK,HOLDLOCK) WHERE UM_KIHON_MITSUMORI_ID=?",id);
        var periods=jdbc.queryForList("SELECT UM_MITSUMORI_ID,HARDHOSYU_KIN,MITSUMORI_GKIN FROM MCM.MCM_UM_MITSUMORI WHERE UM_KIHON_MITSUMORI_ID=? ORDER BY KAISI_DT,UM_MITSUMORI_ID",id);
        var brands=jdbc.queryForList("SELECT B.*,M.DREMOS_KIN,M.REMOTE_KIN FROM MCM.MCM_UM_KIHON_BRAND B LEFT JOIN MCM.MCM_MA_BRAND M ON M.BRAND_ID=B.BRAND_ID WHERE B.UM_KIHON_MITSUMORI_ID=?",id);
        // ブランドごとの期間別ハード保守費の最大値（MCM_UM_KIHON_BRAND.HARDHOSYU_KIN に入れる値）
        var maxHard=new HashMap<String,BigDecimal>();
        for(var p:periods){
            BigDecimal total=BigDecimal.ZERO,hardTotal=BigDecimal.ZERO;
            for(var b:brands){
                var rows=details.findTankaRows(num(p,"UM_MITSUMORI_ID"),num(b,"UM_KIHON_BRAND_ID"));
                BigDecimal hard=BigDecimal.ZERO,controller=BigDecimal.ZERO;
                // 【VB準拠】Mcm2005uTabControl は機器構成のフラグ（K.CONTROLLER_FLG）でコントローラ判定する
                for(var r:rows){BigDecimal amount=nz(r.getHyojunKin()).multiply(new BigDecimal(r.getSuryoNm()));if("1".equals(r.getKoseiControllerFlg()))controller=controller.add(amount);else hard=hard.add(amount);}
                var bp=jdbc.queryForList("SELECT CHOSEI_KIN,HARDHOSYU_KIN,HOSHU_KIN FROM MCM.MCM_UM_BRAND WHERE UM_KIHON_BRAND_ID=? AND UM_MITSUMORI_ID=?",b.get("UM_KIHON_BRAND_ID"),p.get("UM_MITSUMORI_ID"));
                if(bp.size()!=1)throw new IllegalStateException("ブランドと期間の組合せが不足しています。機器選定を確認してください。");
                BigDecimal hoshu=hard.add(num(b,"HOSEISOFTHOSHU_KIN")).subtract(num(bp.get(0),"CHOSEI_KIN"));
                if(!sameAmount(bp.get(0).get("HARDHOSYU_KIN"),hard)||!sameAmount(bp.get(0).get("HOSHU_KIN"),hoshu))
                    jdbc.update("UPDATE MCM.MCM_UM_BRAND SET HARDHOSYU_KIN=?,HOSHU_KIN=?,LASTUPDATE_DT=?,LASTUPDATE_BY=? WHERE UM_KIHON_BRAND_ID=? AND UM_MITSUMORI_ID=?",hard,hoshu,now,user,b.get("UM_KIHON_BRAND_ID"),p.get("UM_MITSUMORI_ID"));
                maxHard.merge(num(b,"UM_KIHON_BRAND_ID").stripTrailingZeros().toPlainString(),hard,(a,c)->a.max(c));
                hardTotal=hardTotal.add(hard);total=total.add(hoshu).add(controller);
                if(num(b,"DREMOS_FLG").intValue()==1)total=total.add(num(b,"DREMOS_KIN"));
                if(num(b,"REMOTE_FLG").intValue()==1)total=total.add(num(b,"REMOTE_KIN"));
            }
            if(!sameAmount(p.get("HARDHOSYU_KIN"),hardTotal)||!sameAmount(p.get("MITSUMORI_GKIN"),total))
                jdbc.update("UPDATE MCM.MCM_UM_MITSUMORI SET HARDHOSYU_KIN=?,MITSUMORI_GKIN=?,LASTUPDATE_DT=?,LASTUPDATE_BY=? WHERE UM_MITSUMORI_ID=?",hardTotal,total,now,user,p.get("UM_MITSUMORI_ID"));
        }
        // 手入力された補正ソフト保守費は維持し、基本ハード保守費は期間最大値を反映する（期間のないブランドは NULL：recalculate の MAX と同じ）。
        for(var b:brands){
            BigDecimal max=maxHard.get(num(b,"UM_KIHON_BRAND_ID").stripTrailingZeros().toPlainString());
            Object saved=b.get("HARDHOSYU_KIN");
            boolean same=max==null?saved==null:sameAmount(saved,max);
            if(!same)jdbc.update("UPDATE MCM.MCM_UM_KIHON_BRAND SET HARDHOSYU_KIN=?,LASTUPDATE_DT=?,LASTUPDATE_BY=? WHERE UM_KIHON_BRAND_ID=?",max,now,user,b.get("UM_KIHON_BRAND_ID"));
        }
    }
    /** 保存してある金額（NULL は違う値とする）と計算した金額が同じか。 */
    private static boolean sameAmount(Object saved,BigDecimal value){
        return saved!=null&&new BigDecimal(saved.toString()).compareTo(value)==0;
    }

    public void checkHours(BigDecimal supplier,BigDecimal daifuku){
        if(daifuku==null||daifuku.signum()==0){if(supplier!=null&&supplier.signum()>0)throw new IllegalStateException("ダイフク保守時間を選択してください。");return;}
        var own=hours(daifuku);if(supplier==null||supplier.signum()==0)return;
        var source=hours(supplier);
        for(int d=0;d<7;d++)if(own[d][0]==1&&(source[d][0]!=1||own[d][1]<source[d][1]||own[d][2]>source[d][2]))
            throw new IllegalStateException(Mcm2005uConstants.MSG_HOSYUJIKAN_MISMATCH);
    }
    private int[][] hours(BigDecimal id){
        var list=jdbc.queryForList("SELECT * FROM MCM.MCM_MA_TORIHOSYUJIKAN WHERE TORIHOSYUJIKAN_ID=?",id);
        if(list.size()!=1)throw new IllegalStateException("保守時間マスタを確認してください。");
        var m=list.get(0);int start=hourNum(m,"KAISIYOBI"),end=hourNum(m,"SYURYOYOBI");
        if(start<1||start>7||end<1||end>7)throw new IllegalStateException("保守時間マスタの曜日を確認してください。");
        int[][] a=new int[7][3];
        for(int d=start,i=0;i<7;i++,d=d%7+1){a[d-1]=new int[]{1,hourNum(m,"HOSYUJIKAN_DT")==24?0:hourNum(m,"KAISIJIKAN_DT"),hourNum(m,"HOSYUJIKAN_DT")==24?2400:hourNum(m,"SYURYOJIKAN_DT")};if(d==end)break;}
        int exception=hourNum(m,"REIGAIYOBI");if(exception>0&&exception<=7)a[exception-1]=new int[]{1,hourNum(m,"REIGAIKAISIJIKAN_DT"),hourNum(m,"REIGAISYURYOJIKAN_DT")};return a;
    }
    /**
     * 【VB準拠 通番120】保守時間マスタの曜日・時間を数にする。NULL と空文字（前後の空白だけを含む）は 0。
     * 【変換元】McmHoshuJikanUtility.GetHoshuJikanList：CPCommonUtility.ToZeroFromNull（Oracle では空文字は NULL のため 0 になる）。
     * MCM2005U の保守時間の確かめ（checkHours）だけが使う。集計・帳票の num は変えない。
     */
    private static int hourNum(Map<String,Object> r,String key){
        Object v=r.get(key);
        if(v==null||v.toString().trim().isEmpty())return 0;
        return new BigDecimal(v.toString().trim()).intValue();
    }
    static BigDecimal nz(BigDecimal v){return v==null?BigDecimal.ZERO:v;}
    static BigDecimal num(Map<String,Object> r,String key){return r.get(key)==null?BigDecimal.ZERO:new BigDecimal(r.get(key).toString());}
}
