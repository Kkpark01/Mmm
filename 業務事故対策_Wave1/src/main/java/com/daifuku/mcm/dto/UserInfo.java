package com.daifuku.mcm.dto;

/**
 * 【変換元】CPUserInfo.vb (FRAMEWORK/INFO/CPUserInfo.vb 約100行)
 *
 * ユーザー情報DTO
 * VB.NETの CPUserInfo クラスをJava DTOに変換。
 *
 * 変換マッピング:
 *   CPUserInfo.UserID           → userId
 *   CPUserInfo.UserName         → userName
 *   CPUserInfo.BusyoCD          → busyoCd (部署コード)
 *   CPUserInfo.BusyoName        → busyoName (部署名)
 *   CPUserInfo.MailAddress      → mailAddress
 *   CPUserInfo.AuthorityDivision→ authorityDivision
 */

import java.io.Serializable;
import java.math.BigDecimal;

public class UserInfo implements Serializable {

    private static final long serialVersionUID = 1L;
    private static final BigDecimal BIG_INT_MAX = BigDecimal.valueOf(Integer.MAX_VALUE);
    private static final BigDecimal BIG_INT_MIN = BigDecimal.valueOf(Integer.MIN_VALUE);

    private String userId;
    private String userName;
    private String busyoCd;
    private String busyoName;
    private String mailAddress;
    private String authorityDivision;
    
    /** ログインID — 元: CPUserInfo.UserID */
    private String loginId;


    public String getLoginId() {
		return loginId;
	}

	public void setLoginId(String loginId) {
		this.loginId = loginId;
	}

	public String getUserLastName() {
		return userLastName;
	}

	public void setUserLastName(String userLastName) {
		this.userLastName = userLastName;
	}

	public String getUserFirstName() {
		return userFirstName;
	}

	public void setUserFirstName(String userFirstName) {
		this.userFirstName = userFirstName;
	}

	public String getJigyosyoName() {
		return jigyosyoName;
	}

	public void setJigyosyoName(String jigyosyoName) {
		this.jigyosyoName = jigyosyoName;
	}

	public boolean isMaintenance() {
		return maintenance;
	}

	public void setMaintenance(boolean maintenance) {
		this.maintenance = maintenance;
	}

	public boolean isShinsa() {
		return shinsa;
	}

	public void setShinsa(boolean shinsa) {
		this.shinsa = shinsa;
	}

	public Integer getMitsumoriShinsaKin() {
		return toSafeInteger(mitsumoriShinsaKin);
	}

	public void setMitsumoriShinsaKin(Integer mitsumoriShinsaKin) {
		this.mitsumoriShinsaKin = (mitsumoriShinsaKin != null) ? BigDecimal.valueOf(mitsumoriShinsaKin) : null;
	}

	public BigDecimal getMitsumoriShinsaKinBigDecimal() {
		return mitsumoriShinsaKin;
	}

	public void setMitsumoriShinsaKinBigDecimal(BigDecimal mitsumoriShinsaKin) {
		this.mitsumoriShinsaKin = mitsumoriShinsaKin;
	}

	public Integer getKeiyakuShinsaKin() {
		return toSafeInteger(keiyakuShinsaKin);
	}

	public void setKeiyakuShinsaKin(Integer keiyakuShinsaKin) {
		this.keiyakuShinsaKin = (keiyakuShinsaKin != null) ? BigDecimal.valueOf(keiyakuShinsaKin) : null;
	}

	public BigDecimal getKeiyakuShinsaKinBigDecimal() {
		return keiyakuShinsaKin;
	}

	public void setKeiyakuShinsaKinBigDecimal(BigDecimal keiyakuShinsaKin) {
		this.keiyakuShinsaKin = keiyakuShinsaKin;
	}

	public boolean isShonin() {
		return shonin;
	}

	public void setShonin(boolean shonin) {
		this.shonin = shonin;
	}

	public Integer getMitsumoriShoninKin() {
		return toSafeInteger(mitsumoriShoninKin);
	}

	public void setMitsumoriShoninKin(Integer mitsumoriShoninKin) {
		this.mitsumoriShoninKin = (mitsumoriShoninKin != null) ? BigDecimal.valueOf(mitsumoriShoninKin) : null;
	}

	public BigDecimal getMitsumoriShoninKinBigDecimal() {
		return mitsumoriShoninKin;
	}

	public void setMitsumoriShoninKinBigDecimal(BigDecimal mitsumoriShoninKin) {
		this.mitsumoriShoninKin = mitsumoriShoninKin;
	}

	public Integer getKeiyakuShoninKin() {
		return toSafeInteger(keiyakuShoninKin);
	}

	public void setKeiyakuShoninKin(Integer keiyakuShoninKin) {
		this.keiyakuShoninKin = (keiyakuShoninKin != null) ? BigDecimal.valueOf(keiyakuShoninKin) : null;
	}

	public BigDecimal getKeiyakuShoninKinBigDecimal() {
		return keiyakuShoninKin;
	}

	public void setKeiyakuShoninKinBigDecimal(BigDecimal keiyakuShoninKin) {
		this.keiyakuShoninKin = keiyakuShoninKin;
	}

	private static Integer toSafeInteger(BigDecimal value) {
		if (value == null) {
			return null;
		}
		if (value.compareTo(BIG_INT_MAX) > 0) {
			return Integer.MAX_VALUE;
		}
		if (value.compareTo(BIG_INT_MIN) < 0) {
			return Integer.MIN_VALUE;
		}
		return value.intValue();
	}

	public String getRiyoKengen1() {
		return riyoKengen1;
	}

	public void setRiyoKengen1(String riyoKengen1) {
		this.riyoKengen1 = riyoKengen1;
	}

	public String getRiyoKengen2() {
		return riyoKengen2;
	}

	public void setRiyoKengen2(String riyoKengen2) {
		this.riyoKengen2 = riyoKengen2;
	}

	public String getRiyoKengen3() {
		return riyoKengen3;
	}

	public void setRiyoKengen3(String riyoKengen3) {
		this.riyoKengen3 = riyoKengen3;
	}

	public String getRiyoKengen4() {
		return riyoKengen4;
	}

	public void setRiyoKengen4(String riyoKengen4) {
		this.riyoKengen4 = riyoKengen4;
	}

	public String getRiyoKengen5() {
		return riyoKengen5;
	}

	public void setRiyoKengen5(String riyoKengen5) {
		this.riyoKengen5 = riyoKengen5;
	}

	public String getRiyoKengen6() {
		return riyoKengen6;
	}

	public void setRiyoKengen6(String riyoKengen6) {
		this.riyoKengen6 = riyoKengen6;
	}

	public String getRiyoKengen7() {
		return riyoKengen7;
	}

	public void setRiyoKengen7(String riyoKengen7) {
		this.riyoKengen7 = riyoKengen7;
	}

	public String getRiyoKengen8() {
		return riyoKengen8;
	}

	public void setRiyoKengen8(String riyoKengen8) {
		this.riyoKengen8 = riyoKengen8;
	}
	/** 姓 — 元: CPUserInfo.UserLastName */
    private String userLastName;

    /** 名 — 元: CPUserInfo.UserFirstName */
    private String userFirstName;

    /** 事業所名 — 元: CPUserInfo.JigyosyoName */
    private String jigyosyoName;

    /** メンテナンスフラグ — 元: CPUserInfo.Maintenance */
    private boolean maintenance;

    /** 審査フラグ — 元: CPUserInfo.Shinsa */
    private boolean shinsa;

    /** 見積審査金額 — 元: CPUserInfo.MitsumoriShinsaKin */
    private BigDecimal mitsumoriShinsaKin;

    /** 契約審査金額 — 元: CPUserInfo.KeiyakuShinsaKin */
    private BigDecimal keiyakuShinsaKin;

    /** 承認フラグ — 元: CPUserInfo.Shonin */
    private boolean shonin;

    /** 見積承認金額 — 元: CPUserInfo.MitsumoriShoninKin */
    private BigDecimal mitsumoriShoninKin;

    /** 契約承認金額 — 元: CPUserInfo.KeiyakuShoninKin */
    private BigDecimal keiyakuShoninKin;

    /** 利用権限区分1（納入機器関連） */
    private String riyoKengen1;
    /** 利用権限区分2（取引先見積関連） */
    private String riyoKengen2;
    /** 利用権限区分3（取引先契約関連） */
    private String riyoKengen3;
    /** 利用権限区分4（店舗見積関連） */
    private String riyoKengen4;
    /** 利用権限区分5（ユーザ契約関連） */
    private String riyoKengen5;
    /** 利用権限区分6（保守点検関連） */
    private String riyoKengen6;
    /** 利用権限区分7（保守支払関連） */
    private String riyoKengen7;
    /** 利用権限区分8（システム管理関連） */
    private String riyoKengen8;

    

    public UserInfo() {
    }

    public UserInfo(String userId, String userName, String authorityDivision) {
        this.userId = userId;
        this.userName = userName;
        this.authorityDivision = authorityDivision;
    }

    // --- Getters / Setters ---

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }

    public String getBusyoCd() { return busyoCd; }
    public void setBusyoCd(String busyoCd) { this.busyoCd = busyoCd; }

    public String getBusyoName() { return busyoName; }
    public void setBusyoName(String busyoName) { this.busyoName = busyoName; }

    public String getMailAddress() { return mailAddress; }
    public void setMailAddress(String mailAddress) { this.mailAddress = mailAddress; }

    public String getAuthorityDivision() { return authorityDivision; }
    public void setAuthorityDivision(String authorityDivision) { this.authorityDivision = authorityDivision; }
}
