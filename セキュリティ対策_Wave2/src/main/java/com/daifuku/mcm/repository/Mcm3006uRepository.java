/**
 * 【変換元】Mcm3006uDataSet.xsd（MCM_MO_TANTO / MCM_MO_TANTOKENGEN TableAdapter）
 * 【説明】担当者マスタ（MCM3006U）のDBアクセスクラス
 *
 * 元VBのTableAdapterで定義されたSQL（SELECT/INSERT/UPDATE/DELETE）をJava実装に変換。
 * Oracle構文はSQL Server構文へ変換済み。
 *
 * 【不具合修正 #119】
 *   SQL_SELECT_TANTOKENGEN_BY_TANTO_ID を追加。
 *   担当者権限の更新処理において、既存レコードの有無を判定するために使用する。
 *   これにより「全削除→全INSERT」から「既存あり:UPDATE / なし:INSERT」へ変更し、
 *   CREATED_DT / CREATED_BY の保護と更新対象レコードの限定を実現する。
 *
 * 【不具合修正 INT09-028】
 *   UPDATE / DELETE の WHERE 句が主キーのみで、移行元VB（TableAdapter の
 *   楽観的同時実行制御）にあった LASTUPDATE_DT の照合が欠落していた。
 *   同一レコードを複数ユーザーが同時更新すると後勝ちで上書きされ、
 *   先行更新が失われていたため、LASTUPDATE_DT による楽観的排他制御を追加。
 *   併せて更新件数を戻り値で返し、Service 側で競合判定できるようにした。
 *
 * 【不具合修正 通番127】
 *   UPDATE / DELETE の WHERE から LASTUPDATE_DT の引数での比較を外し、主キーだけにした
 *   （列が datetime だと .003・.007 で終わる値が引数と一致せず 0 件になるおそれがあったため）。
 *   代わりに findTantoByIdForUpdate / findKengenForUpdate（WITH (UPDLOCK, ROWLOCK)）で
 *   同じトランザクションの中で行を押さえ、Service が Java で更新日時を比べる。
 */
package com.daifuku.mcm.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.daifuku.mcm.entity.KengenBunruiEntity;
import com.daifuku.mcm.entity.TantoEntity;
import com.daifuku.mcm.entity.TantoKengenEntity;

@Repository
public class Mcm3006uRepository {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 担当者マスタ全件取得
     * 元VB SQL: SELECT TANTO_ID, LOGIN_ID, PASSWORD, TANTO_NK, MAILADDRESS,
     *           OYALOGIN_ID, MITSUMORI_KIN, KEIYAKUSHONIN_KIN, SYSTEMRIYO_FLG,
     *           BIKO, CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY,
     *           MAINTENANCE_FLG, MITSUMORISHONIN_KIN, KEIYAKU_KIN, JIGYOSYO_NK,
     *           SHINSA_FLG, SHONIN_FLG
     *           FROM MCM_MO_TANTO
     *           ORDER BY LOGIN_ID
     *
     * 【VB準拠】元VB SQL（Mcm3006uDataSet.xsd MCM_MO_TANTOTableAdapter）と同じ LOGIN_ID の昇順にする。
     *   以前は TANTO_ID（登録順）に変更していたが、初期表示の並びがVB版と異なっていたため戻した。
     */
    private static final String SQL_SELECT_TANTO =
            "SELECT TANTO_ID, LOGIN_ID, PASSWORD, TANTO_NK, JIGYOSYO_NK, MAILADDRESS," +
            " OYALOGIN_ID, SHINSA_FLG, MITSUMORI_KIN, KEIYAKU_KIN, SHONIN_FLG," +
            " MITSUMORISHONIN_KIN, KEIYAKUSHONIN_KIN, SYSTEMRIYO_FLG, MAINTENANCE_FLG," +
            " BIKO, CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTO" +
            // 【不具合修正 通番2222】Oracle（元VB）の並びに合わせる。
            //   Oracle は昇順のとき NULL が最後、文字はバイナリの順で並ぶ。SQL Server は NULL が先頭で、
            //   文字は照合順序（既定は大文字・小文字を区別しない）の順になるため、
            //   NULL を最後に回し、照合順序を Japanese_BIN2（コードポイントの順）に指定する。
            " ORDER BY CASE WHEN LOGIN_ID IS NULL THEN 1 ELSE 0 END, LOGIN_ID COLLATE Japanese_BIN2";

    /**
     * 担当者権限マスタ全件取得
     * 元VB SQL: SELECT MOB.TANTO_ID, MOB.KENGENBUNRUI_ID, MOB.RIYOKENGEN_KBN,
     *           MOB.BIKO, MOC.KENGENBUNRUI_NK
     *           FROM MCM_MO_TANTOKENGEN MOB, MCM_MO_KENGENBUNRUI MOC
     *           WHERE MOB.KENGENBUNRUI_ID = MOC.KENGENBUNRUI_ID
     *           ORDER BY MOC.HYOJIJUN
     * ※ Oracle「,」結合をSQL Server「INNER JOIN」に変換
     */
    private static final String SQL_SELECT_TANTOKENGEN =
            "SELECT MOB.TANTO_ID, MOB.KENGENBUNRUI_ID, MOC.KENGENBUNRUI_NK," +
            " MOB.RIYOKENGEN_KBN, MOB.BIKO, MOB.CREATED_DT, MOB.CREATED_BY," +
            " MOB.LASTUPDATE_DT, MOB.LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTOKENGEN MOB" +
            " INNER JOIN MCM.MCM_MO_KENGENBUNRUI MOC ON MOB.KENGENBUNRUI_ID = MOC.KENGENBUNRUI_ID" +
            " ORDER BY MOC.HYOJIJUN";

    /**
     * 担当者権限一覧（担当者 × 権限分類マスタ全件）
     * 権限行が未登録の担当者でも、権限分類マスタの全行（納入機器関連ほか）を
     * 「利用権限=なし(0)」として返す。元VB DataGridView の表示挙動に合わせる。
     */
    private static final String SQL_SELECT_TANTOKENGEN_ALL =
            "SELECT MOA.TANTO_ID, MOC.KENGENBUNRUI_ID, MOC.KENGENBUNRUI_NK," +
            // 【不具合修正 通番440】「なし(0)」で補うのは DB に行がない分類だけにする。
            //   行はあるが RIYOKENGEN_KBN が NULL のものは NULL のまま返し、画面が空で送り返す
            //   （以前の ISNULL では NULL の行が「なし(0)」で送り返され、変更ありと判定されていた）。
            " CASE WHEN MOB.TANTO_ID IS NULL THEN '0' ELSE MOB.RIYOKENGEN_KBN END AS RIYOKENGEN_KBN, MOB.BIKO," +
            " MOB.CREATED_DT, MOB.CREATED_BY, MOB.LASTUPDATE_DT, MOB.LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTO MOA" +
            " CROSS JOIN MCM.MCM_MO_KENGENBUNRUI MOC" +
            " LEFT JOIN MCM.MCM_MO_TANTOKENGEN MOB" +
            "   ON MOB.TANTO_ID = MOA.TANTO_ID" +
            "  AND MOB.KENGENBUNRUI_ID = MOC.KENGENBUNRUI_ID" +
            " ORDER BY MOA.TANTO_ID, MOC.HYOJIJUN";

    /**
     * 【不具合修正 #119】担当者権限：担当者ID指定で実データ行のみ取得
     * 目的: 権限の UPDATE / INSERT 判定に使用する。
     *       CROSS JOIN の SQL_SELECT_TANTOKENGEN_ALL は「なし(0)」の仮想行も含むため、
     *       実際に DB に存在するレコードだけを取得するこちらを使う。
     */
    private static final String SQL_SELECT_TANTOKENGEN_BY_TANTO_ID =
            "SELECT MOB.TANTO_ID, MOB.KENGENBUNRUI_ID, MOC.KENGENBUNRUI_NK," +
            " MOB.RIYOKENGEN_KBN, MOB.BIKO, MOB.CREATED_DT, MOB.CREATED_BY," +
            " MOB.LASTUPDATE_DT, MOB.LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTOKENGEN MOB" +
            " INNER JOIN MCM.MCM_MO_KENGENBUNRUI MOC ON MOB.KENGENBUNRUI_ID = MOC.KENGENBUNRUI_ID" +
            " WHERE MOB.TANTO_ID = ?" +
            " ORDER BY MOC.HYOJIJUN";

    /** 権限分類マスタ全件取得（行追加時の初期権限行生成用） */
    private static final String SQL_SELECT_KENGENBUNRUI =
            "SELECT KENGENBUNRUI_ID, KENGENBUNRUI_NK, HYOJIJUN, BIKO," +
            " CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_KENGENBUNRUI" +
            " ORDER BY HYOJIJUN";

    /** 担当者IDの最大値取得（新規行追加時の採番用。同時採番衝突防止のため UPDLOCK, HOLDLOCK を付与） */
    private static final String SQL_MAX_TANTO_ID =
            "SELECT ISNULL(MAX(TANTO_ID), 0) FROM MCM.MCM_MO_TANTO WITH (UPDLOCK, HOLDLOCK)";

    private static final String SQL_INSERT_TANTO =
            "INSERT INTO MCM.MCM_MO_TANTO" +
            " (TANTO_ID, LOGIN_ID, PASSWORD, TANTO_NK, JIGYOSYO_NK, MAILADDRESS," +
            "  OYALOGIN_ID, SHINSA_FLG, MITSUMORI_KIN, KEIYAKU_KIN, SHONIN_FLG," +
            "  MITSUMORISHONIN_KIN, KEIYAKUSHONIN_KIN, SYSTEMRIYO_FLG, MAINTENANCE_FLG," +
            "  BIKO, CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY)" +
            " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,GETDATE(),?,GETDATE(),?)";

    private static final String SQL_UPDATE_TANTO =
            "UPDATE MCM.MCM_MO_TANTO SET" +
            " LOGIN_ID=?, PASSWORD=?, TANTO_NK=?, JIGYOSYO_NK=?, MAILADDRESS=?," +
            " OYALOGIN_ID=?, SHINSA_FLG=?, MITSUMORI_KIN=?, KEIYAKU_KIN=?, SHONIN_FLG=?," +
            " MITSUMORISHONIN_KIN=?, KEIYAKUSHONIN_KIN=?, SYSTEMRIYO_FLG=?, MAINTENANCE_FLG=?," +
            " BIKO=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=?" +
            // 【不具合修正 通番127】WHERE は主キーだけにする。
            //   以前は「AND ((? IS NULL AND LASTUPDATE_DT IS NULL) OR LASTUPDATE_DT = ?)」で
            //   DB から読んだ LASTUPDATE_DT を Timestamp で渡して比べていた（INT09-028）。
            //   列が datetime で互換性レベルが 130 以上だと、ミリ秒の末尾が .003・.007 の値は
            //   datetime2 の引数と一致せず、競合していないのに 0 件になるおそれがあった。
            //   排他の比較は Service が Java で行う（同じトランザクションの中で
            //   SQL_SELECT_TANTO_FOR_UPDATE により WITH (UPDLOCK, ROWLOCK) で行を押さえ、
            //   画面の値と比べる）。行を押さえているため、比べてから更新するまでの間に
            //   他のトランザクションが割り込むことはない。
            //   0 件のとき排他エラーにする処理は Service に残す。
            " WHERE TANTO_ID=?";

    // 【不具合修正 通番127】削除も主キーだけにする（理由は SQL_UPDATE_TANTO と同じ）。
    private static final String SQL_DELETE_TANTO =
            "DELETE FROM MCM.MCM_MO_TANTO WHERE TANTO_ID=?";

    /**
     * 【不具合修正 通番127】排他の判定のため、担当者を1件読み直して行を押さえる。
     *   UPDLOCK により、このトランザクションが終わるまで他のトランザクションは
     *   同じ行を更新・削除（および UPDLOCK で読むこと）ができない。
     *   ROWLOCK で押さえる範囲を行にとどめる（主キーでの検索のため通常は1行）。
     */
    private static final String SQL_SELECT_TANTO_FOR_UPDATE =
            "SELECT TANTO_ID, LOGIN_ID, PASSWORD, TANTO_NK, JIGYOSYO_NK, MAILADDRESS," +
            " OYALOGIN_ID, SHINSA_FLG, MITSUMORI_KIN, KEIYAKU_KIN, SHONIN_FLG," +
            " MITSUMORISHONIN_KIN, KEIYAKUSHONIN_KIN, SYSTEMRIYO_FLG, MAINTENANCE_FLG," +
            " BIKO, CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTO WITH (UPDLOCK, ROWLOCK)" +
            " WHERE TANTO_ID = ?";

    /**
     * 【不具合修正 通番127】排他の判定のため、担当者権限を1件読み直して行を押さえる。
     *   ヒントは担当者権限（MOB）だけに付ける。権限分類（MOC）は名称を読むだけなので押さえない。
     *   権限分類の行がなくても担当者権限の行は返すよう LEFT JOIN にする
     *   （INNER JOIN だと行がないと判定され、競合していないのに排他エラーになるため）。
     */
    private static final String SQL_SELECT_TANTOKENGEN_FOR_UPDATE =
            "SELECT MOB.TANTO_ID, MOB.KENGENBUNRUI_ID, MOC.KENGENBUNRUI_NK," +
            " MOB.RIYOKENGEN_KBN, MOB.BIKO, MOB.CREATED_DT, MOB.CREATED_BY," +
            " MOB.LASTUPDATE_DT, MOB.LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTOKENGEN MOB WITH (UPDLOCK, ROWLOCK)" +
            " LEFT JOIN MCM.MCM_MO_KENGENBUNRUI MOC ON MOB.KENGENBUNRUI_ID = MOC.KENGENBUNRUI_ID" +
            " WHERE MOB.TANTO_ID = ? AND MOB.KENGENBUNRUI_ID = ?";

    private static final String SQL_INSERT_TANTOKENGEN =
            "INSERT INTO MCM.MCM_MO_TANTOKENGEN" +
            " (TANTO_ID, KENGENBUNRUI_ID, RIYOKENGEN_KBN, BIKO, CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY)" +
            " VALUES (?,?,?,?,GETDATE(),?,GETDATE(),?)";

    private static final String SQL_UPDATE_TANTOKENGEN =
            "UPDATE MCM.MCM_MO_TANTOKENGEN SET" +
            " RIYOKENGEN_KBN=?, BIKO=?, LASTUPDATE_DT=GETDATE(), LASTUPDATE_BY=?" +
            // 【不具合修正 通番127】WHERE は主キー（TANTO_ID・KENGENBUNRUI_ID）だけにする。
            //   排他の比較は Service が SQL_SELECT_TANTOKENGEN_FOR_UPDATE で行を押さえて Java で行う。
            " WHERE TANTO_ID=? AND KENGENBUNRUI_ID=?";

    private static final String SQL_DELETE_TANTOKENGEN =
            "DELETE FROM MCM.MCM_MO_TANTOKENGEN WHERE TANTO_ID=?";

    // 【不具合修正 通番441】ログインIDは大文字・小文字を区別して比べる（Oracle の元VB と同じ）。
    //   列の照合順序が区別しない設定（SQL Server の既定）でも区別するよう Japanese_BIN2 を指定する。
    //   もともと区別する設定なら結果は変わらない。
    // 【MCM3006U #3】同時登録・変更での重複すり抜け防止のため UPDLOCK, HOLDLOCK を付与する。
    private static final String SQL_COUNT_LOGIN_ID =
            "SELECT COUNT(*) FROM MCM.MCM_MO_TANTO WITH (UPDLOCK, HOLDLOCK) WHERE LOGIN_ID COLLATE Japanese_BIN2 = ? AND TANTO_ID<>?";

    /** 【追加】ログイン認証用：LOGIN_ID で担当者1件取得 */
    private static final String SQL_SELECT_TANTO_BY_LOGIN_ID =
            "SELECT TANTO_ID, LOGIN_ID, PASSWORD, TANTO_NK, JIGYOSYO_NK, MAILADDRESS," +
            " OYALOGIN_ID, SHINSA_FLG, MITSUMORI_KIN, KEIYAKU_KIN, SHONIN_FLG," +
            " MITSUMORISHONIN_KIN, KEIYAKUSHONIN_KIN, SYSTEMRIYO_FLG, MAINTENANCE_FLG," +
            " BIKO, CREATED_DT, CREATED_BY, LASTUPDATE_DT, LASTUPDATE_BY" +
            " FROM MCM.MCM_MO_TANTO" +
            // 【不具合修正 通番441】ログインIDは大文字・小文字を区別して比べる（Oracle の元VB と同じ）。
            //   照合順序が区別しない設定だと「abc」「ABC」のどちらで探しても同じ行が選ばれ、
            //   もう一人がログインできなかった。Japanese_BIN2 を指定して区別させる。
            //   もともと区別する設定なら結果は変わらない。
            //   ※ 末尾の空白は BIN2 でも無視されるため、McmUserDetailsService の equals の確認は残す。
            " WHERE LOGIN_ID COLLATE Japanese_BIN2 = ?";

    /** 【追加】ログイン認証用：担当者の利用権限区分の最大値（0=なし/1=参照/2=更新） */
    private static final String SQL_MAX_RIYOKENGEN_KBN =
            "SELECT ISNULL(MAX(RIYOKENGEN_KBN), '0')" +
            " FROM MCM.MCM_MO_TANTOKENGEN" +
            " WHERE TANTO_ID = ?";

    /**
     * 【不具合修正 MCM0000U】ログイン認証用：担当者権限（MCM_MO_TANTOKENGEN）のうち
     * 実効権限（RIYOKENGEN_KBN が「なし(0)」以外）を持つ行数を取得する。
     *
     * 【単体テストNo.113 再発対応】
     *   従来は単純な COUNT(*)（行数のみ）で判定していたため、
     *   「権限行は存在するが全カテゴリ RIYOKENGEN_KBN='0'（なし）」というユーザー
     *   （MCM3006U画面で新規登録すると権限分類マスタ全件分の行が「なし」で自動INSERTされるため
     *    実際に発生し得る状態）が「権限あり」と誤判定され、ログインできてしまっていた。
     *   RIYOKENGEN_KBN が '0' または NULL の行は実効権限なしとして除外し、
     *   「権限行が0件」と「権限行はあるが全て なし(0)」の両方を同一条件で検知する。
     */
    private static final String SQL_COUNT_TANTOKENGEN_BY_TANTO_ID =
            "SELECT COUNT(*) FROM MCM.MCM_MO_TANTOKENGEN" +
            " WHERE TANTO_ID = ? AND RIYOKENGEN_KBN IS NOT NULL AND RIYOKENGEN_KBN <> '0'";

    /**
     * 【追加 #144】権限分類ID指定で、担当者の利用権限区分を取得する。
     * 権限行が未登録のカテゴリは「なし(0)」として扱う。
     */
    /**
     * 【追加】メニュー表示制御の統一対応。
     *   MCM_MO_KENGENKOSEI（機能ID×権限分類×利用権限区分マスタ）に登録されている
     *   機能ID(E.KINO_ID)ごとに、指定担当者の実効権限（MAX(RIYOKENGEN_KBN)）を求め、
     *   その値が「なし(0)」または未登録（担当者権限行が無い）である機能IDを返す。
     *   元VB: McmLogin_AuthorityInfo.xml と同じJOIN構成（機能ID単位の実効権限判定）。
     */
    private static final String SQL_DENIED_FUNCTION_IDS =
            "SELECT E.KINO_ID FROM MCM.MCM_MO_KINO E " +
            "WHERE EXISTS (SELECT 1 FROM MCM.MCM_MO_KENGENKOSEI C WHERE C.KINO_ID = E.KINO_ID) " +
            "AND ISNULL((" +
            "  SELECT MAX(C.RIYOKENGEN_KBN) FROM MCM.MCM_MO_TANTOKENGEN B " +
            "  JOIN MCM.MCM_MO_KENGENKOSEI C ON C.KENGENBUNRUI_ID = B.KENGENBUNRUI_ID " +
            "    AND C.RIYOKENGEN_KBN = B.RIYOKENGEN_KBN " +
            "  JOIN MCM.MCM_MO_KENGENBUNRUI D ON D.KENGENBUNRUI_ID = C.KENGENBUNRUI_ID " +
            "  WHERE B.TANTO_ID = ? AND C.KINO_ID = E.KINO_ID" +
            "), '0') = '0'";

    private static final String SQL_RIYOKENGEN_KBN_BY_TANTO_AND_BUNRUI_ID =
            "SELECT ISNULL(MOB.RIYOKENGEN_KBN, '0')" +
            " FROM MCM.MCM_MO_TANTOKENGEN MOB" +
            " WHERE MOB.TANTO_ID = ? AND MOB.KENGENBUNRUI_ID = ?";

    /**
     * 担当者マスタ全件取得
     * 元VB: MCM_MO_TANTOTableAdapter.Fill()
     */
    public List<TantoEntity> findAll() {
        return jdbcTemplate.query(SQL_SELECT_TANTO, new TantoRowMapper());
    }

    /**
     * 担当者権限マスタ全件取得
     * 元VB: MCM_MO_TANTOKENGENTableAdapter.Fill()
     */
    public List<TantoKengenEntity> findAllKengen() {
        return jdbcTemplate.query(SQL_SELECT_TANTOKENGEN, new TantoKengenRowMapper());
    }

    /**
     * 担当者権限一覧取得（担当者 × 権限分類の全組み合わせ）
     * 元VB: MCM_MO_TANTOKENGENTableAdapter.Fill()
     *
     * 【修正理由】
     *   findAllKengen() は MCM_MO_TANTOKENGEN に実データがある行しか返さないため、
     *   権限未登録の担当者を選択しても利用権限グリッドが1行も表示されなかった。
     *   VB版 DataGridView は権限分類マスタ全件（納入機器関連など）を常に表示する仕様のため、
     *   CROSS JOIN で「担当者 × 権限分類マスタ全件」を作り、
     *   既存の権限行を LEFT JOIN で結合する。未登録は RIYOKENGEN_KBN='0'（なし）とする。
     *   ※ findAllKengen() は削除せずそのまま残す。
     */
    public List<TantoKengenEntity> findAllKengenCross() {
        return jdbcTemplate.query(SQL_SELECT_TANTOKENGEN_ALL, new TantoKengenRowMapper());
    }

    /**
     * 【不具合修正 #119】担当者ID指定で実在する権限レコードを取得する。
     * CROSS JOIN で生成された仮想行（なし=0）は含まない。
     * 権限の UPDATE / INSERT 振り分け判定に使用する。
     *
     * @param tantoId 担当者ID
     * @return DB に実在する担当者権限レコードのリスト
     */
    public List<TantoKengenEntity> findKengenByTantoId(BigDecimal tantoId) {
        return jdbcTemplate.query(SQL_SELECT_TANTOKENGEN_BY_TANTO_ID, new TantoKengenRowMapper(), tantoId);
    }

    /**
     * 権限分類マスタ全件取得（表示順）
     * 元VB: McmKengenBunruiDataSet TableAdapter.Fill()
     * ※ JPA経由だとスキーマ未修飾で Invalid object name となるため、
     *   他SQLと同じく MCM. 修飾付きの JdbcTemplate で取得する
     */
    public List<KengenBunruiEntity> findAllKengenBunrui() {
        return jdbcTemplate.query(SQL_SELECT_KENGENBUNRUI, new KengenBunruiRowMapper());
    }

    /**
     * 担当者IDの最大値取得
     * 元VB: MCM_MO_TANTOTableAdapter.MaxValue()（コメントアウトされていたが参照のため残す）
     */
    public BigDecimal getMaxTantoId() {
        BigDecimal max = jdbcTemplate.queryForObject(SQL_MAX_TANTO_ID, BigDecimal.class);
        return max == null ? BigDecimal.ZERO : max;
    }

    /**
     * ログインIDの重複件数取得
     * 元VB: ログインID重複チェック（UpdateButton_Click内）
     * @param loginId チェック対象ログインID
     * @param tantoId 自身のTANTO_ID（自身は除外）
     */
    public int countByLoginId(String loginId, BigDecimal tantoId) {
        Integer count = jdbcTemplate.queryForObject(SQL_COUNT_LOGIN_ID, Integer.class, loginId, tantoId);
        return count == null ? 0 : count;
    }

    /**
     * 【追加】ログイン認証用：LOGIN_ID で担当者を1件取得する。
     *
     * ※ TantoRepository（JPA）にも findByLoginId があるが、TantoEntity の
     *   @Table にスキーマ修飾が無く「Invalid object name」となるため、
     *   他SQLと同じく MCM. 修飾付きの JdbcTemplate で取得する。
     *   （findAllKengenBunrui() と同じ理由）
     *
     * @param loginId ログインID
     * @return 担当者エンティティ（該当なしは null）
     */
    public TantoEntity findTantoByLoginId(String loginId) {
        List<TantoEntity> list = jdbcTemplate.query(
                SQL_SELECT_TANTO_BY_LOGIN_ID, new TantoRowMapper(), loginId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 【追加】ログイン認証用：担当者が持つ利用権限区分の最大値を取得する。
     *
     * MCM_MO_TANTOKENGEN.RIYOKENGEN_KBN は 0=なし / 1=参照 / 2=更新 の体系。
     * 1つでも「更新」を持てば更新権限とみなす。
     *
     * @param tantoId 担当者ID
     * @return 利用権限区分の最大値（権限行が無い場合は「0」）
     */
    public String findMaxRiyokengenKbn(BigDecimal tantoId) {
        String kbn = jdbcTemplate.queryForObject(
                SQL_MAX_RIYOKENGEN_KBN, String.class, tantoId);
        return (kbn == null || kbn.trim().isEmpty()) ? "0" : kbn.trim();
    }

    /**
     * 【追加】ログイン認証用：担当者が持つ実効権限（RIYOKENGEN_KBN が「なし(0)」以外）の
     * 件数を取得する。0件の場合、その担当者には利用権限が実質的に一切設定されていないことを意味する
     * （権限行そのものが0件のケースだけでなく、行はあるが全カテゴリ「なし」のケースも含む）。
     *
     * @param tantoId 担当者ID
     * @return 実効権限の登録件数（0件の場合は0）
     */
    public int countKengenByTantoId(BigDecimal tantoId) {
        Integer count = jdbcTemplate.queryForObject(
                SQL_COUNT_TANTOKENGEN_BY_TANTO_ID, Integer.class, tantoId);
        return count == null ? 0 : count;
    }

    /**
     * 【追加 #144】権限分類ID指定で、担当者の利用権限区分を取得する。
     * 該当する MCM_MO_TANTOKENGEN 行が無い場合は「なし(0)」を返す。
     *
     * @param tantoId        担当者ID
     * @param kengenbunruiId 権限分類ID（例：システム管理関連=8）
     * @return 利用権限区分（0=なし/1=参照/2=作成）
     */
    public String findRiyokengenKbnByTantoIdAndKengenbunruiId(BigDecimal tantoId, BigDecimal kengenbunruiId) {
        List<String> list = jdbcTemplate.query(
                SQL_RIYOKENGEN_KBN_BY_TANTO_AND_BUNRUI_ID,
                (rs, rowNum) -> rs.getString(1),
                tantoId, kengenbunruiId);
        return list.isEmpty() ? "0" : list.get(0);
    }

    /**
     * 【追加】メニュー表示制御の統一対応。
     *
     * 元VB: Mcm0001uScreen.vb（メニュー画面）。McmLogin_AuthorityInfo.xml のSQLで
     *   取得した「担当者が実効権限を持つ機能ID一覧（MenuDataList）」に該当機能IDが
     *   含まれない場合、メニューにボタン自体を表示せず、画面へも遷移させなかった。
     *
     *   Web版はKENGENBUNRUI_ID=8（システム管理関連）のみ個別対応（#144）していたが、
     *   MCM_MO_KENGENKOSEI（機能ID×権限分類×利用権限区分マスタ）で管理されている
     *   全機能IDについて同様の制御を汎用化する。
     *
     *   このメソッドは、MCM_MO_KENGENKOSEI に登録されている機能ID（＝権限管理の
     *   対象画面）のうち、指定担当者の実効権限が「なし(0)」であるものだけを返す。
     *   権限管理の対象外の機能ID（KENGENKOSEIに登録が無い画面）は対象外のため
     *   一覧に含まれず、常時アクセス可能（VB版の動作と同じ）。
     *
     * @param tantoId 担当者ID
     * @return 実効権限が「なし」の機能ID（画面ID）の集合
     */
    public java.util.Set<String> findDeniedFunctionIds(BigDecimal tantoId) {
        List<String> list = jdbcTemplate.query(SQL_DENIED_FUNCTION_IDS,
                (rs, rowNum) -> rs.getString(1), tantoId);
        return new java.util.HashSet<>(list);
    }

    /** 【変換元】McmLogin_AuthorityInfo.xml（KINO_ID ごとの MAX(RIYOKENGEN_KBN)） */
    private static final String SQL_FUNCTION_AUTHORITIES =
            "SELECT C.KINO_ID, MAX(C.RIYOKENGEN_KBN) FROM MCM.MCM_MO_TANTOKENGEN B " +
            "JOIN MCM.MCM_MO_KENGENKOSEI C ON C.KENGENBUNRUI_ID = B.KENGENBUNRUI_ID " +
            "  AND C.RIYOKENGEN_KBN = B.RIYOKENGEN_KBN " +
            "JOIN MCM.MCM_MO_KENGENBUNRUI D ON D.KENGENBUNRUI_ID = C.KENGENBUNRUI_ID " +
            "WHERE B.TANTO_ID = ? GROUP BY C.KINO_ID";

    /**
     * 機能ID（画面ID）ごとの実効利用権限区分を取得する。
     * 【変換元】McmLoginForm.vb：McmLogin_AuthorityInfo.xml の結果を
     *   CPUserInfo.FunctionAuthority（機能ID→権限）と CPMenuData.Riyokengen に格納する処理。
     *
     * @param tantoId 担当者ID
     * @return 機能ID（大文字）→ 利用権限区分（"0"/"1"/"2"）。KENGENKOSEI 未登録の機能IDは含まない
     */
    public java.util.Map<String, String> findFunctionAuthorities(BigDecimal tantoId) {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        jdbcTemplate.query(SQL_FUNCTION_AUTHORITIES, rs -> {
            String id = rs.getString(1);
            String kbn = rs.getString(2);
            if (id != null && kbn != null) {
                map.put(id.trim().toUpperCase(java.util.Locale.ROOT), kbn.trim());
            }
        }, tantoId);
        return map;
    }

    /**
     * 担当者INSERT
     * 元VB: MCM_MO_TANTOTableAdapter INSERT Command
     */
    public void insertTanto(TantoEntity e, String loginUser) {
        jdbcTemplate.update(SQL_INSERT_TANTO,
                e.getTantoId(), e.getLoginId(), e.getPassword(), e.getTantoNk(),
                e.getJigyosyoNk(), e.getMailaddress(), e.getOyaloginId(),
                e.getShinsaFlg(), e.getMitsumoriKin(), e.getKeiyakuKin(), e.getShoninFlg(),
                e.getMitsumorishoninKin(), e.getKeiyakushoninKin(),
                e.getSystemriyoFlg(), e.getMaintenanceFlg(), e.getBiko(),
                loginUser, loginUser);
    }

    /**
     * 【不具合修正 通番127】排他の判定のため、担当者を1件読み直して行を押さえる（WITH (UPDLOCK, ROWLOCK)）。
     *
     * 呼び出し元のトランザクション（Mcm3006uService.save の @Transactional）が終わるまで、
     * 他のトランザクションはこの行を更新・削除できない。トランザクションの外で呼ぶと
     * 文の終わりでロックが外れるため、必ずトランザクションの中で呼ぶこと。
     *
     * @param tantoId 担当者ID
     * @return 担当者（行がなければ null）
     */
    public TantoEntity findTantoByIdForUpdate(BigDecimal tantoId) {
        List<TantoEntity> list = jdbcTemplate.query(
                SQL_SELECT_TANTO_FOR_UPDATE, new TantoRowMapper(), tantoId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 【不具合修正 通番127】排他の判定のため、担当者権限を1件読み直して行を押さえる（WITH (UPDLOCK, ROWLOCK)）。
     * 使い方は {@link #findTantoByIdForUpdate} と同じ。
     *
     * @param tantoId        担当者ID
     * @param kengenbunruiId 権限分類ID
     * @return 担当者権限（行がなければ null）
     */
    public TantoKengenEntity findKengenForUpdate(BigDecimal tantoId, BigDecimal kengenbunruiId) {
        List<TantoKengenEntity> list = jdbcTemplate.query(
                SQL_SELECT_TANTOKENGEN_FOR_UPDATE, new TantoKengenRowMapper(), tantoId, kengenbunruiId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 担当者UPDATE
     * 元VB: MCM_MO_TANTOTableAdapter UPDATE Command
     *
     * 【不具合修正 INT09-028】更新件数を戻り値で返す（0件は競合）。
     * 【不具合修正 通番127】WHERE は主キーだけにした（LASTUPDATE_DT の引数での比較をやめた）。
     *   排他の比較は、呼び出し元が {@link #findTantoByIdForUpdate} で行を押さえたうえで Java で行う。
     *
     * @param e         更新内容
     * @param loginUser 更新者（担当者名）
     * @return 更新件数（0 の場合は行がない＝競合）
     */
    public int updateTanto(TantoEntity e, String loginUser) {
        return jdbcTemplate.update(SQL_UPDATE_TANTO,
                e.getLoginId(), e.getPassword(), e.getTantoNk(),
                e.getJigyosyoNk(), e.getMailaddress(), e.getOyaloginId(),
                e.getShinsaFlg(), e.getMitsumoriKin(), e.getKeiyakuKin(), e.getShoninFlg(),
                e.getMitsumorishoninKin(), e.getKeiyakushoninKin(),
                e.getSystemriyoFlg(), e.getMaintenanceFlg(), e.getBiko(),
                loginUser, e.getTantoId());
    }

    /**
     * 担当者DELETE
     * 元VB: MCM_MO_TANTOTableAdapter DELETE Command
     *
     * 【不具合修正 INT09-028】削除件数を返す（0件は競合）。
     * 【不具合修正 通番127】WHERE は主キーだけにした（理由は updateTanto と同じ）。
     *
     * @param tantoId 担当者ID
     * @return 削除件数（0 の場合は競合、または既に削除済み）
     */
    public int deleteTanto(BigDecimal tantoId) {
        return jdbcTemplate.update(SQL_DELETE_TANTO, tantoId);
    }

    /**
     * 担当者権限INSERT
     * 元VB: MCM_MO_TANTOKENGENTableAdapter INSERT Command
     */
    public void insertTantoKengen(TantoKengenEntity e, String loginUser) {
        jdbcTemplate.update(SQL_INSERT_TANTOKENGEN,
                e.getTantoId(), e.getKengenbunruiId(), e.getRiyokengenKbn(),
                e.getBiko(), loginUser, loginUser);
    }

    /**
     * 担当者権限UPDATE
     * 元VB: MCM_MO_TANTOKENGENTableAdapter UPDATE Command
     *
     * 【不具合修正 INT09-028】更新件数を返す（0件は競合）。
     * 【不具合修正 通番127】WHERE は主キー（TANTO_ID・KENGENBUNRUI_ID）だけにした。
     *   排他の比較は、呼び出し元が {@link #findKengenForUpdate} で行を押さえたうえで Java で行う。
     *
     * @param e         更新内容
     * @param loginUser 更新者（担当者名）
     * @return 更新件数（0 の場合は行がない＝競合）
     */
    public int updateTantoKengen(TantoKengenEntity e, String loginUser) {
        return jdbcTemplate.update(SQL_UPDATE_TANTOKENGEN,
                e.getRiyokengenKbn(), e.getBiko(), loginUser,
                e.getTantoId(), e.getKengenbunruiId());
    }

    /**
     * 担当者権限の担当者ID紐づき全件DELETE
     * 元VB: UpdateAll内で担当者削除前に関連権限を削除
     */
    public void deleteTantoKengenByTantoId(BigDecimal tantoId) {
        jdbcTemplate.update(SQL_DELETE_TANTOKENGEN, tantoId);
    }

    // ===== 【不具合修正 通番440】フラグ・区分の読み方 =====

    /**
     * フラグ・区分の列を文字で読む。
     *
     * DB の列が小数を持つ数値型（例: NUMERIC(1,0) 以外の DECIMAL）だと getString は「1.0」を返し、
     * 画面の選択肢（"1"）や比較と一致しなくなる。数値として読める値は
     * BigDecimal の stripTrailingZeros().toPlainString() で整数の表記（"1"）にそろえる。
     * 数値でない値（文字の列に入った想定外の値）は前後の空白を除いてそのまま返す。
     * NULL は null のまま返す（"0" とはみなさない）。
     */
    private static String readFlagString(ResultSet rs, String column) throws SQLException {
        String s = rs.getString(column);
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.isEmpty()) {
            return t;
        }
        try {
            return new BigDecimal(t).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException ex) {
            return t;
        }
    }

    /**
     * フラグの列を整数で読む（NULL は null）。
     * 以前の rs.getInt と同じく、整数でない値は小数部を切り捨てた値になる。
     */
    private static Integer readFlagInt(ResultSet rs, String column) throws SQLException {
        BigDecimal v = rs.getBigDecimal(column);
        return v == null ? null : v.intValue();
    }

    // ===== RowMapper =====

    private static class TantoRowMapper implements RowMapper<TantoEntity> {
        @Override
        public TantoEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
            TantoEntity e = new TantoEntity();
            e.setTantoId(rs.getBigDecimal("TANTO_ID"));
            e.setLoginId(rs.getString("LOGIN_ID"));
            e.setPassword(rs.getString("PASSWORD"));
            e.setTantoNk(rs.getString("TANTO_NK"));
            e.setJigyosyoNk(rs.getString("JIGYOSYO_NK"));
            e.setMailaddress(rs.getString("MAILADDRESS"));
            e.setOyaloginId(rs.getString("OYALOGIN_ID"));
            // 【不具合修正 通番440】フラグは数値の読み方をそろえる（readFlagInt・readFlagString）。
            e.setShinsaFlg(readFlagInt(rs, "SHINSA_FLG"));
            e.setMitsumoriKin(rs.getBigDecimal("MITSUMORI_KIN"));
            e.setKeiyakuKin(rs.getBigDecimal("KEIYAKU_KIN"));
            e.setShoninFlg(readFlagInt(rs, "SHONIN_FLG"));
            e.setMitsumorishoninKin(rs.getBigDecimal("MITSUMORISHONIN_KIN"));
            e.setKeiyakushoninKin(rs.getBigDecimal("KEIYAKUSHONIN_KIN"));
            e.setSystemriyoFlg(readFlagString(rs, "SYSTEMRIYO_FLG"));
            e.setMaintenanceFlg(readFlagString(rs, "MAINTENANCE_FLG"));
            e.setBiko(rs.getString("BIKO"));
            LocalDateTime createdDt = rs.getTimestamp("CREATED_DT") != null
                    ? rs.getTimestamp("CREATED_DT").toLocalDateTime() : null;
            e.setCreatedDt(createdDt);
            e.setCreatedBy(rs.getString("CREATED_BY"));
            LocalDateTime lastupdateDt = rs.getTimestamp("LASTUPDATE_DT") != null
                    ? rs.getTimestamp("LASTUPDATE_DT").toLocalDateTime() : null;
            e.setLastupdateDt(lastupdateDt);
            e.setLastupdateBy(rs.getString("LASTUPDATE_BY"));
            return e;
        }
    }

    private static class KengenBunruiRowMapper implements RowMapper<KengenBunruiEntity> {
        @Override
        public KengenBunruiEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
            KengenBunruiEntity e = new KengenBunruiEntity();
            e.setKengenbunruiId(rs.getBigDecimal("KENGENBUNRUI_ID"));
            e.setKengenbunruiNk(rs.getString("KENGENBUNRUI_NK"));
            e.setHyojijun(rs.getBigDecimal("HYOJIJUN"));
            e.setBiko(rs.getString("BIKO"));
            LocalDateTime createdDt = rs.getTimestamp("CREATED_DT") != null
                    ? rs.getTimestamp("CREATED_DT").toLocalDateTime() : null;
            e.setCreatedDt(createdDt);
            e.setCreatedBy(rs.getString("CREATED_BY"));
            LocalDateTime lastupdateDt = rs.getTimestamp("LASTUPDATE_DT") != null
                    ? rs.getTimestamp("LASTUPDATE_DT").toLocalDateTime() : null;
            e.setLastupdateDt(lastupdateDt);
            e.setLastupdateBy(rs.getString("LASTUPDATE_BY"));
            return e;
        }
    }

    private static class TantoKengenRowMapper implements RowMapper<TantoKengenEntity> {
        @Override
        public TantoKengenEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
            TantoKengenEntity e = new TantoKengenEntity();
            e.setTantoId(rs.getBigDecimal("TANTO_ID"));
            e.setKengenbunruiId(rs.getBigDecimal("KENGENBUNRUI_ID"));
            e.setKengenbunruiNk(rs.getString("KENGENBUNRUI_NK"));
            // 【不具合修正 通番440】数値型の列でも「2.0」ではなく「2」になるよう読む。
            e.setRiyokengenKbn(readFlagString(rs, "RIYOKENGEN_KBN"));
            e.setBiko(rs.getString("BIKO"));
            LocalDateTime createdDt = rs.getTimestamp("CREATED_DT") != null
                    ? rs.getTimestamp("CREATED_DT").toLocalDateTime() : null;
            e.setCreatedDt(createdDt);
            e.setCreatedBy(rs.getString("CREATED_BY"));
            LocalDateTime lastupdateDt = rs.getTimestamp("LASTUPDATE_DT") != null
                    ? rs.getTimestamp("LASTUPDATE_DT").toLocalDateTime() : null;
            e.setLastupdateDt(lastupdateDt);
            e.setLastupdateBy(rs.getString("LASTUPDATE_BY"));
            return e;
        }
    }
}
