# 審査・承認グループ3画面 VB vs Java 監査レポート

- **調査日**: 2026/12/25
- **対象画面**: `MCM2008U`（審査・承認（店舗見積））、`MCM1011U`（審査・承認（取引先契約））、`MCM3001U`（審査・承認）
  - ※ `MCM3001P`（`MCM3001P_発注確認書テンプレート.xls`）は `MCM3001U` / `Mcm3001uTenpoNatsuinService` からは非参照（`Mcm3002uExcelService` が参照）のため対象外。
  - ※ `MCM1011U.ng` は未使用。正本 `MCM1011U` を使用。
- **突合根拠**: 旧VBソース、Oracle DDL（`database/10_tbl/`）、`CPMessage.xml`、現行 `mcm-web` 実ソース
- **前提・制約**: 静的コード突合のみ。実稼働 SQL Server の照合順序・インデックス・実データ NULL 件数・ファイルシステムの `ATOMIC_MOVE` 対応可否は未確認。

---

## 1. サマリ（3画面・全62件）

| 画面ID | 画面名 | 🔴 業務・データ整合性 | 🟠 入力チェック・権限・制御 | 🟡 UI・操作性・軽微 | 合計 |
|---|---|---:|---:|---:|---:|
| **MCM2008U** | 審査・承認（店舗見積） | 5 | 8 | 7 | **20** |
| **MCM1011U** | 審査・承認（取引先契約） | 5 | 4 | 7 | **16** |
| **MCM3001U** | 審査・承認 | 9 | 9 | 8 | **26** |
| **合計** | — | **19** | **21** | **22** | **62** |

（※ `MCM2008U` 🟡No.20 はメール省略の参考注記。`MCM1011U` 🟡 は本文10〜16の7項目を計上。）

---

## 2. 横断的に重大なリスク・共通パターン

| 重大度 | 対象 | 内容 |
|---|---|---|
| **最重大** | `MCM3001U` | **`@InitBinder` 未設定（Mass Assignment）**：検索例外時に偽造 `rows[*]`（`kingaku=0`, `syouninJotai=1` 等）をセッション保存可能。さらに限度額判定がセッション保持金額を参照するため組み合わせで回避余地あり（`O2` + `R5`） |
| **最重大** | `MCM3001U` | **`search`/`approve`/`reject` が `MCM1005U`/`MCM2003U` 権限未チェック**＋両ラジオ無効時に `kensakuKbn` 既定 `1`（TK）へフォールバック（`O1`） |
| **重大** | `MCM2008U` / `MCM3001U` | **店舗見積 `MCM_UM_MITSUMORI` が `INNER JOIN` → `LEFT JOIN` 化**：明細0件の見積が一覧に混入し、`kingaku == null` で限度額チェックを素通り（`2008U` #1 / `3001U` R1） |
| **重大** | `MCM2008U` / `MCM3001U` | **承認時の金額/状態チェックがセッション上の古いスナップショット参照**（`2008U` #8 / `3001U` R5）＋**差戻し0件更新でも「差戻しを完了しました。」表示**（`2008U` #6 / `3001U` R7） |
| **重大** | `MCM1011U` / `MCM3001U` | **捺印処理リスク**：`.xls`/`.xlsm` 対象拡張（`1011U` #3）・`ATOMIC_MOVE` 環境依存（`1011U` #4）・`.xls`/`.xlsm` 図形欠落の無言スキップ（`3001U` R3）・同一実ファイル重複時の復元上書きバグ（`3001U` R4） |
| **重大** | `MCM1011U` / `MCM3001U` | **`MCM1005U` 遷移が単一フラットキー `mcm1005u.*` で衝突**（契約・解約監査と同根）＋`MCM1011U` は自画面も複数タブ未分離（`1011U` #5, #9 / `3001U` R8） |
| **高** | `MCM2008U` / `MCM3001U` | **生 `e.getMessage()` の画面露出**（`2008U` #11 / `3001U` O7）＋**限度額 `null` 時の fail-open**（`2008U` #10 / `3001U` O5） |
| **高** | 全3画面 | **Oracle DDL 上 NULL 許容列の `ORDER BY` 逆転**：`2008U` `LASTUPDATE_DT ASC`、`1011U` `LASTUPDATE_DT ASC`、`3001U` TK `LASTUPDATE_DT DESC` / UM `MITSUMORI_DT, NONYUSAKI_CD, SUPPORT_ID ASC` |

---

## 3. 画面別 監査詳細

### 3.1 MCM2008U（審査・承認（店舗見積））— 🔴5 / 🟠8 / 🟡7

#### 🔴 業務・データ整合性
1. **`MCM_UM_MITSUMORI` が `LEFT JOIN` 化**: `Mcm2008uRepository.java:57-62`（VBは `INNER JOIN`）。0件孤立行が混入し、`KINGAKU=NULL` で限度額チェック（`Mcm2008uService.java:175,179,243,261`）をすり抜ける。
2. **`ORDER BY UMA.LASTUPDATE_DT ASC` NULL 逆転**: `Mcm2008uRepository.java:69` / `tbl_201.sql:58`（`DATE NULL`）。
3. **楽観排他がロック取得後の最新 `SYOUNIN_JOTAI` のみ照合**: `Mcm2008uRepository.java:284-343`（`SYOUNIN_JOTAI IS NULL` は `""` 変換で差戻し失敗）。
4. **`MCM_MO_TANTO` `LEFT JOIN` による行重複リスク**: `Mcm2008uRepository.java:50-51,63-64` / `tbl_301.sql:15,40-43`（`LOGIN_ID` に一意制約なし。実SQL Serverインデックスは未確認）。
5. **`search()` の並列クエリが `@Transactional(readOnly=true)` 外**: `Mcm2008uService.java:112-136`（3クエリ間で読取時点がズレ得る）。

#### 🟠 入力チェック・権限・制御
6. **`reject` 0件更新でも「差戻しを完了しました。」表示**: `Mcm2008uController.java:377-401`（VBは `MSG_0126E`）。
7. **`reject` にサーバー側金額限度額チェックなし**: `Mcm2008uService.java:288-306`（`approve` と非対称）。
8. **`approve` がセッション保持の古い `jotai`/`kingaku` を参照**＋`syouninJotai` 非トリム比較（`Mcm2008uService.java:169-177,220-267`）。
9. **検索条件の `.trim()` / `isBlank()` 使用**: `Mcm2008uRepository.java:115-132`（VBは非トリム・`isBlankVb`）。
10. **限度額 `null` 時の fail-open**: `Mcm2008uService.java:165-180,205-206,243,261`（`tbl_301.sql:22,25` は NULL 許容）。
11. **生 `e.getMessage()` の画面露出**: `Mcm2008uController.java:168,279,353,403`。
12. **`checkedIds` に `null` 要素で NPE**: `Mcm2008uController.java:312-315,383-386`。
13. **タブ状態消失時の2段階リダイレクトで Flash `"error"` 消失**: `Mcm2008uController.java:194-197` ほか。

#### 🟡 UI・操作性・軽微（7件）
- `14`: 0件メッセージが VB（無表示）・`CPMessage.xml`（`MSG_0002E`）と不一致（`Controller:275-277`）
- `15`: 添付不存在文言差（`"該当ファイルがありません。"` vs `"該当ファイルが存在しません。"`）
- `16`: 捺印 `extractLastName` が全角空白 `\u3000` を事前トリムせず（`Mcm2008uNatsuinService.java:160,166`）
- `17`: 捺印シート名括弧正規化・拡張子判定元差（`DIRECTORY` vs `TENPUFILE_NK`）
- `18`: `KEIYAKUJIKANTAI` `N2` 書式欠落、納入先名ラベル差、破棄・解約チェックUI自動解除なし、`doReject` 後再検索、コメント陳腐化
- `19`: `TANTO_NK` 100桁 vs `SHINSA_BY`/`SYOUNIN_BY`/`LASTUPDATE_BY` 50桁（Oracle DDL・共通潜在リスク）
- `20`: メール送信省略（スコープ外・参考記録）

---

### 3.2 MCM1011U（審査・承認（取引先契約））— 🔴5 / 🟠4 / 🟡7

#### 🔴 業務・データ整合性
1. **添付取得SQLに `TKB.NONYUSAKI_NK` 絞込欠落**: `Mcm1011uRepository.java:171-193`（契約マスタ名変更時にVBと添付件数・捺印対象が乖離）。
2. **審査・承認上限金額の `intValue()` 桁溢れリスク**: `McmAuthenticationSuccessHandler.java:82,84,156-158`、`Mcm1011uService.java:245-246`（`tbl_301.sql:23,26` は上限なし `NUMBER`）。
3. **捺印対象拡張子がVBより広い（`.xls`/`.xlsm`）**: `Mcm1011uNatsuinService.java:36`（VBは `.xlsx` のみ）。
4. **`ATOMIC_MOVE` の環境依存失敗リスク**: `Mcm1011uNatsuinService.java:222-228`（非対応FSで承認・復元とも失敗）。
5. **`MCM1005U` 遷移の単一スロットセッション競合**: `Mcm1011uController.java:128-131`、`Mcm1005uController.java:207-216`（`mcm1005u.*`）。

#### 🟠 入力チェック・権限・制御
6. **検索条件に `.trim()` 適用**: `Mcm1011uRepository.java:93,99,103,107`（VBは非トリム）。
7. **UIチェック可否（`TKG.SHONINJOTAI`）とサーバー検証（`TKA.SHONINJOTAI`）の基準不一致**: `Mcm1011uController.java:259-267` vs `Mcm1011uService.java:241-247`。
8. **参照系の機能ID単位権限 fail-open 余地**: `ScreenAuthorityRegistry.java:35-50`、`Mcm1011uController.java:119,151,186,342`（更新系は fail-closed）。
9. **`MCM1011U` 自画面の複数タブ未分離**: `Mcm1011uController.java:42-49`（単一キー保持＋`MenuEntryResetInterceptor` 全削除）。

#### 🟡 UI・操作性・軽微（7件）
- `10`: `ORDER BY TKA.LASTUPDATE_DT ASC` NULL順（`tbl_121.sql:41` NULL許容）
- `11`: `SHONIN_NO` / `HISTORY_KEY` 12h vs 24h（改善）
- `12`: `String.isBlank()` vs `isBlankVb()`
- `13`: 捺印対象添付の絞込差（`IN ('1','2')`、改善）
- `14`: 捺印時ファイル不存在で `MSG_0109E` が汎用文言へ置換
- `15`: 差戻し後の自動再検索・事前フィルタなし（文言差）
- `16`: 検索失敗時の二重実行（`markFresh` 未呼出）・未使用定数/属性・Tab順（通番1586）

---

### 3.3 MCM3001U（審査・承認）— 🔴9 / 🟠9 / 🟡8

#### 🔴 業務・データ整合性
- **R1**: `searchTenpo` の `MCM_UM_MITSUMORI` が `LEFT JOIN` 化（明細0件露出＋`KINGAKU=NULL` で限度額素通り）
- **R2**: `ORDER BY` NULL逆転（TK `LASTUPDATE_DT DESC` / UM `MITSUMORI_DT, NONYUSAKI_CD, SUPPORT_ID ASC`、全4列 DDL NULL許容）
- **R3**: `Mcm3001uTenpoNatsuinService`（`.xls`/`.xlsm`）で図形欠落時に無言スキップして承認確定
- **R4**: 捺印時のロールバック復元・書込み安全性不備（同一実ファイル重複時の原本上書き・非原子書込み・Tx非活性時無言スキップ）
- **R5**: 承認時の限度額チェックがセッション保持金額を参照
- **R6**: 差戻し時に `SHONINJOTAI` / `SYOUNIN_JOTAI` が NULL だと楽観ロックが常に失敗
- **R7**: 差戻し時に処理0件でも `"差戻しを完了しました。"` 表示
- **R8**: `MCM1005U` 遷移の共有 `mcm1005u.*` 衝突（`clearForwardAttributes` 漏れ含む）
- **R9**: TK 履歴キー 24h化・捺印対象添付 `IN ('1','2')`（いずれも意図的改善）

#### 🟠 入力チェック・権限・制御
- **O1**: `search`/`approve`/`reject` の `MCM1005U`/`MCM2003U` 権限未チェック＋両ラジオ非活性時に TK（`1`）へフォールバック
- **O2**: `@InitBinder`（`setAllowedFields`）欠如による Mass Assignment
- **O3**: `GET /mcm3001u/attachment` が `tenpuId` の画面表示所属を未検証
- **O4**: `GET /mcm3001u/link/mcm1005u` が `torihikisakiNk`/`nonyusakiNk` をクエリから無検証で格納
- **O5**: 権限（`deniedFunctionIds`・`BaseController`）・限度額 `null` の fail-open 構造
- **O6**: `String.isBlank()` vs `SearchSqlUtils.isBlankVb()`
- **O7**: 生 `e.getMessage()` の画面露出・コミット後再検索失敗時の誤エラー表示
- **O8**: `>5` タブ時の `formOf` 無排他再検索・`tabId` 未検証・`WebUtils.getSessionMutex` 未使用
- **O9**: 自己承認・審査者/承認者フラグ制限なし（VB/Java共通・未実装）

#### 🟡 UI・操作性・軽微（8件）
- **Y1**: UM 承認時の `MSG_0090G` 表示（VBは加算漏れで非表示 → 意図的差異）
- **Y2**: メール送信省略（参考記録）
- **Y3**: `.xls`/`.xlsm` 捺印対象拡張・`stampXssf` の `maxShapeId`/印刷属性未継承
- **Y4**: `doReject` 事前確認条件差（`checked.size === 0` のみ）
- **Y5**: `KEIYAKUJIKANTAI` `N2`・負数金額 `¥-1,000` 表記差
- **Y6**: 添付一覧 `ORDER BY` 決定化（改善）
- **Y7**: `CPMessage.xml` 照合結果（完全一致確認済）
- **Y8**: VB既存不具合（承認後 `ReadOnly` 再設定の誤定数）はWebで解消済

---

## 4. 未確認事項（実稼働SQL Server・環境依存）
1. `MCM_MO_KINO` / `MCM_MO_KENGENKOSEI` への `MCM2008U` / `MCM1011U` / `MCM3001U` 登録有無
2. `MCM_MO_TANTO.LOGIN_ID` の一意インデックス有無、`KEIYAKU_KIN` / `KEIYAKUSHONIN_KIN` の `Integer.MAX_VALUE` 超データ有無、上限金額 NULL の担当者有無
3. 実データの NULL 件数（`LASTUPDATE_DT`, `SYOUNIN_JOTAI`, `SHONINJOTAI`, `MITSUMORI_DT`, `NONYUSAKI_CD`, `SUPPORT_ID`）および `MCM_UM_MITSUMORI` 0件孤立行の有無
4. 添付ストレージの `ATOMIC_MOVE` 対応可否、`.xls`/`.xlsm` 添付帳票の実在有無
5. `MCM2008U` の `SHINSA_BY` / `SYOUNIN_BY` 列長、`KEIYAKUJIKANTAI` 実データ形式
6. `TKA.SHONINJOTAI != TKG.SHONINJOTAI` や `MAA.NONYUSAKI_NK != TKB.NONYUSAKI_NK` の実データ有無
