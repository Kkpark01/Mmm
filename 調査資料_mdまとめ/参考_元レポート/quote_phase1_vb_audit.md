# 見積関連（2004U・1003U配下）VB運用突合 監査レポート【Phase 1：最優先】

- **調査日**: 2026/12/25（差し替え後の現行 `mcm-web/mcm-web/src` 実コード基準）
- **対象（Phase 1：最優先の中核データ入出力・全4帳票）**:
  - **店舗見積系**: `MCM2003U`（保守見積内容基本設定）・`MCM2005U`（保守見積内容設定）・帳票 `MCM2001P`（店舗見積書類 7シート）
  - **取引先契約系**: `MCM1005U`（取引先契約内容）・`MCM1006U1/U2`（取引先契約機器設定）・帳票 `MCM1003P`（契約手続依頼書）
  - **その他見積帳票**: 帳票 `MCM1001P`（見積依頼書）・帳票 `MCM1002P`（見積依頼リスト）
- **前提・制約**: 静的ソースコードおよび配備済み `.xls` テンプレート（Apache POI による構造検証）に基づく突合。実機DBのトリガー・メールサーバー設定・実行時挙動は未確認。

---

## 1. Phase 1 サマリ一覧

| 対象 | 種別 | 🔴 重大（整合性・計算・出力誤り） | 🟠 中（書式・制御・順） | 🟡 軽微/保守 | 最重要ポイント |
|---|---|---:|---:|---:|---|
| **MCM2003U** | 画面/DB/メール | 2 | 5 | 2 | 下書き編集時に `CHOSEI_KIN`（1,000円端数）未再計算、審査依頼メール設定未定義＆握り潰しで未稼働 |
| **MCM2005U** | 画面/DB/計算 | 3 | 1 | 1 | 空文字 `""` 保存、`CONTROLLER_FLG` 参照元が `McmCustomerTotalsService` と不一致、戻り時に2003U未保存期間編集消失 |
| **MCM2001P** | Excel 7シート | 2 | 4 | 2 | 帳票抽出5クエリで `HYOJIJUN IS NULL` 並び順逆転、固定枠超過時の HSSF `shiftRows` 数式拡張リスク |
| **MCM1005U** | 画面/DB/メール | 5 | 4 | 2 | `SP_TK` 孤立削除未実装、期間変更時の旧 `SYURYO_DT` 短縮＆前有効タブ無効化欠落、空文字 `""` 保存、メール黙殺スキップリスク |
| **MCM1006U1/U2** | 画面/連携 | 1 | 2 | 0 | 起動時・新規契約完了時の単一スロットセッション競合（複数タブでデータ混入リスク） |
| **MCM1001P** | Excel 帳票 | 3 | 3 | 1 | シート名に余分な `見積依頼書_` 付与、明細0件時間帯への他時間帯先頭明細混入バグ、NULL時「点検なし」出力 |
| **MCM1002P** | Excel 帳票 | 0 | 2 | 2 | **重大不整合なし**（11列・D列動的挿入・日付書式・罫線・権限すべて整合） |
| **MCM1003P** | Excel 帳票 | 2 | 5 | 1 | 金額セルが通貨記号 `\` なしの文字列書込みになりテンプレート書式が効かない |

---

## 2. Phase 1 共通・横断の重要ポイント

1. **空文字 `""` → `NULL` 変換漏れ（MCM2005U / MCM1005U）**
   - Oracle（VB）は `""` を自動で `NULL` 格納するが、SQL Server（新）では別値になる。MCM2003U は対応済みだが、**MCM2005U**（ブランド・単価・ヘッダ・期間備考）および **MCM1005U**（ヘッダ `keiyakuNo` 以外の7項目）は `""` のまま DB 保存される。
2. **審査・申請メール送信の環境設定＆サイレントスキップ（MCM2003U / MCM1005U）**
   - `application*.yml` に `spring.mail.*` および `mcm.customer.mail-enabled` が未定義のため、MCM2003U は Outbox 登録すらされず警告ログのみで続行、MCM1005U は `mailSender == null` で警告も例外もなく黙殺スキップされる（VB は SMTP 設定あり時に同期送信し、失敗時は申請更新を止める）。
3. **Excel 帳票4種の拡張子差異（`.xlsx` vs `.xls`）**
   - VB 定数は4帳票とも `.xlsx` だが、新実装および配備済みテンプレートは4帳票とも `.xls`（HSSF）。運用要件として `.xls` 維持でよいか要確認。

---

## 3. 対象別 詳細不整合一覧

### 3.1 MCM2003U（保守見積内容基本設定）

#### 🔴 重大（業務/データ整合性・欠落）
1. **下書き状態で「補正ソフトウェア保守費」等を編集して登録しても `CHOSEI_KIN`（1,000円未満端数調整）が再計算されない**
   - **VB**: [Mcm2003uTabControl.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/30_CUSTOMER/MCM2003U/Mcm2003uTabControl.vb#L963-L978) — 新規期間行は登録時の画面値 `HOSEISOFTHOSHU_KIN` で `choseiKin = hoshuKin - Math.Floor(hoshuKin/1000)*1000`、`HOSHU_KIN = hoshuKin - choseiKin` を再計算。
   - **新**: [Mcm2003uDraftService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uDraftService.java#L252)（`prepare` 時点で計算）の後、[save](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uDraftService.java#L304) も [McmCustomerTotalsService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmCustomerTotalsService.java#L65-L76) も `CHOSEI_KIN` を再計算せず古い端数を使う。結果、`HOSHU_KIN` が1,000円単位に切り捨てられず `MITSUMORI_GKIN` が VB と不一致になる（負数時の `remainder` vs `Math.Floor` 差異もあり）。
2. **審査依頼メール送信が実質未稼働（設定未定義・例外握り潰し）**
   - **VB**: [Mcm2003uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/30_CUSTOMER/MCM2003U/Mcm2003uScreen.vb#L782-L827) — 同期送信し、例外時は後続の `SYOUNIN_JOTAI=1` 更新を行わない。
   - **新**: [McmEstimateMailService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmEstimateMailService.java#L22-L50) の `mcm.customer.mail-enabled` が既定 `false` かつ `application*.yml` に設定なし。[Mcm2003uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uService.java#L217-L236) が `RuntimeException` を握り潰して申請続行するため Outbox 登録もされない。

#### 🟠 中（計算・DB制御・順）
1. **NULL 並び順漏れ**: [Mcm2003uDraftService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uDraftService.java#L170)（ブランドマスタ読込）および [Mcm2003uChohyoService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L223-L274) の5クエリで `NULLS LAST` 未対応。
2. **`SP_UM` スコープ差異**: VB（`CleanProcedure("SP_UM")`）は全9テーブルのDB全体孤児削除だが、新 [McmCustomerIntegrityService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmCustomerIntegrityService.java#L13-L23) は対象見積内の `TANKA`/`BRAND` のみ（全体は運用SQLへ分離）。
3. **見積発行トランザクション境界の非対称**: 登録済み見積は帳票失敗でDB更新もロールバック（[Mcm2003uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uService.java#L191-L205)）、下書きからはDB確定後に帳票生成（[Mcm2003uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm2003uController.java#L167-L176)）。
4. **Oracle トリガー `TRG_MCM_UM_KIHON_MITSUMORI`（`FUN_NEC_CONV` 機種依存文字変換）**: Java 側に実装なし（SQL Server 側での有無・Unicode 廃止方針は要DB確認）。
5. **既存期間行の `HOSHU_KIN` 調整費符号（VBバグ是正）**: VB（[Mcm2003uTabControl.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/30_CUSTOMER/MCM2003U/Mcm2003uTabControl.vb#L985-L987)）は既存行に `CHOSEI_KIN` を加算するバグあり、新は減算に統一（新が正当）。

#### 🟡 軽微/保守
- [Mcm2003uAttachmentService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uAttachmentService.java#L140-L150) の `afterCommit` 削除および旧パス `estimates/` 空フォルダ削除デッドコード、添付100MB上限、[Mcm2003uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2003uRepository.java#L19) の陳腐化コメント。

---

### 3.2 MCM2005U（保守見積内容設定）＋ MCM2001P（店舗見積書類 7シート）

#### 🔴 重大（データ整合性・出力誤り/リスク）
1. **【MCM2005U】空文字 `""` が `NULL` ではなく空文字のまま SQL Server へ保存される**
   - 新: [Mcm2005uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2005uRepository.java#L255-L258)・[L354](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2005uRepository.java#L354)・[L424-L431](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2005uRepository.java#L424-L431)（ブランド・単価・ヘッダ店舗未選択時・期間備考）。
2. **【MCM2005U / 集計共通】`CONTROLLER_FLG` の参照元が `Mcm2005uService` と `McmCustomerTotalsService` で不一致**
   - 新: [Mcm2005uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2005uService.java#L241) は `K.CONTROLLER_FLG`（VB一致）だが、[McmCustomerTotalsService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmCustomerTotalsService.java#L28) は `A.CONTROLLER_FLG` 優先。構成=コントローラ・取扱機器=非コントローラの明細で、2003U保存と2005U保存のハード保守費/コントローラ費振り分けが食い違う。
3. **【MCM2005U→2003U連携】MCM2005U から戻った際、MCM2003U の未保存の期間編集が上書き消失する**
   - 新: [Mcm2003uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm2003uController.java#L75-L83) で `brandRows` はオーバーレイ復元するが、`mitsumoriRows` は DB 値で丸ごと差し替える。
4. **【MCM2001P】後半5クエリの `ORDER BY` で `HYOJIJUN IS NULL` の並び順が VB（Oracle）と逆転**
   - 新: [Mcm2003uChohyoService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L223)（`SQL_TANKATORI`）・[L236](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L236)（`SQL_TANKAMAKER`）・[L250](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L250)（`SQL_TANKACONT`）・[L259](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L259)（`SQL_MA_KIKIKOSEI`）・[L274](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L274)（`SQL_MA_KOTAIMEISAI`）。NULL行が先頭に出る。
5. **【MCM2001P】固定枠超過時の `insertRow`（HSSF `shiftRows`）における合計数式範囲の未拡張リスク**
   - 新: [Mcm2001pExcelService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2001pExcelService.java#L582-L593)（総括原価41行・見積34行・原価表52行超過時の境界で、POI `shiftRows` が `SUM` 終了行を自動拡張しない恐れ。実出力確認要）。

#### 🟠 中（書式・計算・制御）
- **MCM2001P**: `.xlsx` vs `.xls`、シート5/6インデックス順（実テンプレートに合わせた意図的変更だが Javadoc 記述ズレ）、`isNull`（[Mcm2001pExcelService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2001pExcelService.java#L769-L771)）が空白のみを空扱いせず `"   回/年"` 等を出力、`vbInt`（[Mcm2003uChohyoService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2003uChohyoService.java#L1040-L1042)）の21.4億超サイレントオーバーフロー。
- **MCM2005U**: 見出し未変更でも `touchHeader` で `LASTUPDATE_DT`/`BY` 更新（排他管理上の意図的差異）、店舗変更時の店舗名称自動同期（VBバグ改善）。

#### 🟡 軽微/保守
- 未使用残骸クラス [McmCustomerReportService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmCustomerReportService.java)・[McmCustomerReportLayout.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmCustomerReportLayout.java)、`Mcm2005uRepository.java:359` のフラグ読込判定不統一、`Mcm2001pController.java:22` の権限粒度。

---

### 3.3 MCM1005U（取引先契約内容）＋ MCM1006U1/U2（取引先契約機器設定）

#### 🔴 重大（業務/データ整合性・欠落）
1. **【MCM1005U】登録時の孤立レコードクリーンアップ（`MCM_CLEAN_PAC.SP_TK`）が未実装**
   - **VB**: [Mcm1005uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/20_CONSUMER/MCM1005U/Mcm1005uScreen.vb#L655)（`CleanProcedure("SP_TK")` で11テーブルの親なし行を削除）。
   - **新**: `Mcm1005uController` / `Mcm1005uService` / `Mcm1005uRepository` に未実装（MCM1004U の `SP_TM` は移植済み）。
2. **【MCM1005U】期間変更（MCM1006U反映）時の旧期間 `SYURYO_DT` 短縮・前有効タブ無効化の仕様差異**
   - **VB**: [Mcm1005uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/20_CONSUMER/MCM1005U/Mcm1005uScreen.vb#L116-L156)・[L247-L268](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/20_CONSUMER/MCM1005U/Mcm1005uScreen.vb#L247-L268) — 新規期間追加時は元期間の `SYURYO_DT` を変更しない。未承認未来タブ上書き時は前有効タブを無効化（`YUKO_FLG=1`）する。
   - **新**: [Mcm1005uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uService.java#L422-L426)・[L1549-L1567](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uService.java#L1549-L1567) — 元期間の `SYURYO_DT` を `start.minusDays(1)` に短縮し、未承認未来タブ上書き時の前有効タブ無効化が欠落。
3. **【MCM1005U】添付ファイル追加時の取引先名取得（`NAME_NONE` 到達不能）＆契約NO参照元差異**
   - **新**: [Mcm1005uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1005uRepository.java#L167-L175) が0件/複数/空白で即例外のため [Mcm1005uAttachmentService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uAttachmentService.java#L130-L132) の `NAME_NONE` 到達不能。また契約NOはDB値参照のため画面未保存の契約NOがファイル名接頭辞に反映されない。
4. **【MCM1005U】空文字 `""` が `NULL` ではなく空文字保存（ヘッダ `keiyakuNo` 以外の7項目）**
   - 新: [Mcm1005uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1005uController.java#L741-L812)。
5. **【MCM1005U】申請メール送信は実装済みだが `JavaMailSender` 未設定時に黙殺スキップ**
   - 新: [Mcm1005uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uService.java#L1778)・[L1827](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uService.java#L1827)（`spring.mail.*` 未設定時は警告ログも例外もなし）。
6. **【MCM1006U】起動時・新規契約完了時の単一スロットセッション競合**
   - 新: [Mcm1005uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1005uController.java#L567-L612)・[Mcm1003uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1003uController.java#L620-L622)・[Mcm1006uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1006uController.java#L225-L230)・[L473-L487](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1006uController.java#L473-L487)。2タブ同時起動で別契約データ混入リスク。

#### 🟠 中（入力チェック・計算・制御）
- 期間開始/終了日の直接編集・前後タブ連動なし（MCM1006U経由のみ）、`refreshNextRenewal` が `MAX(SYURYO_DT)+1` 使用（VBは最終タブ基準：[Mcm1005uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1005uRepository.java#L69-L77)）、回数入力の空白のみ判定基準が `keiyakujikantai` と不統一、MCM1006U2 単価月割り端数（`BigDecimal` vs VB `Integer Mod`）、MCM1006U2 未選択チェック停止制御（#527仕様）。

#### 🟡 軽微/保守
- [Mcm1005uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1005uRepository.java#L745-L766) の旧 `2000-MM-01` 支払明細メソッド・単独 `/sinsei`/`/deleteTenpu` 残骸、ロック解除時金額編集のDB桁数チェックなし。

---

### 3.4 取引先系 Excel 帳票3種（MCM1001P / MCM1002P / MCM1003P）

#### MCM1001P（見積依頼書）
- **🔴#1 シート名不一致**: VB（[Mcm1001pExcel.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/20_CONSUMER/MCM1001P/Mcm1001pExcel.vb#L71)）は `"8H"`, `"24H"` だが、新（[Mcm1001pExcelService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1001pExcelService.java#L87-L88)）は余分な `"見積依頼書_"` を付けて `"見積依頼書_8H"` 等になる。
- **🔴#2 明細0件時間帯への他時間帯先頭明細混入バグ**: [Mcm1002uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1002uService.java#L2070) の `endIndex = koseiRows.isEmpty() ? startIndex : cursor - 1` により、1つ目が0件・2つ目が1件以上のとき2つ目の先頭明細が1つ目のシートへ誤出力される。
- **🔴#3 「保守点検」「夜間点検」DB値NULL時の出力差異**: VB は空欄だが新（[Mcm1002uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1002uService.java#L2081-L2085)）は `"点検なし"` / `"夜間対応なし"`。
- **🟠**: `.xls` vs `.xlsx`、中横罫線が `HAIR` でなく `THIN`（[Mcm1001pExcelService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1001pExcelService.java#L353-L363)）、複数取引先・複数契約時間帯の昇順ソート未指定。

#### MCM1002P（見積依頼リスト）
- **🔴なし**（11列・D列動的挿入・日付書式・罫線・権限制御すべて VB 整合。0件時中断は新側で VB バグ改善済み）。
- **🟠/🟡**: `.xls` vs `.xlsx`、ダウンロード後のセッション属性クリアなし（[Mcm1002pController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1002pController.java#L92-L123)）。

#### MCM1003P（契約手続依頼書）
- **🔴#1 金額セルの通貨記号 `\` 欠落＋文字列書込み**: VB は通貨書式値で数値認識されテンプレートの `"\"#,##0` が適用されるが、新（[Mcm1005uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uService.java#L741-L804) ＋ [Mcm1003pExcelService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1003pExcelService.java#L293-L359)）は `\` なし文字列を `setCellValue(String)` で書き込むため書式が効かない。
- **🔴#2 更新時の完全解約行の点検情報参照期間差異**: 新（[Mcm1005uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1005uService.java#L769)）は旧期間から取得（VB は新期間を見るバグあり、新側が妥当）。
- **🟠/🟡**: `.xls` vs `.xlsx`、総ページ数・2ページ目以降ページ番号は新側でVBバグ修正済み、2ページ目以降の印刷範囲 `$A$1:$K$52` 追加、未使用コントローラ [Mcm1003pController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1003pController.java) 残存。

---

## 4. 次の段階（Phase 2・Phase 3 予定）

- **Phase 2（高優先）**: `MCM1004U`（取引先見積内容）＋ `MCM1007U`（単価精査）／ `MCM2006U`（ユーザー契約内容）＋ `MCM2007U/U2`（ユーザ契約内容変更）
- **Phase 3（中優先）**: `MCM1001U`・`MCM1008U`・`MCM1002U1/U2`・`MCM1003U` ／ `MCM2001U`・`MCM2002U`・`MCM2004U`
