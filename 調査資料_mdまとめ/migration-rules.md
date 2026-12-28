# MCM 移行開発・レビュー規約（migration-rules.md）

本ファイルは、現行 MCM（VB.NET / Oracle）から新 MCM（Java / Spring Boot / SQL Server）への移行において、**実際に多発した不整合パターン**をまとめたチェック規約です。
機能修正・新規実装・レビュー時は、単発修正で終わらせず **該当パターンが他画面にもないか横断確認** してください。

> **重要原則**
> - 「VBのコード＝常に正解」ではない。VB側の既存不具合・非決定性（例：未ソート `ExecuteScalar`、主検索と副検索の条件不一致）が見つかった場合は、そのまま再現せず判断事項として明示する。
> - SQL Server 照合順序・カラム実型・NULL 実データ件数など、静的解析で確認できない項目は「未確認」と明記する。

---

## 1. DB・SQL（Oracle → SQL Server）

### R-DB-01: 空文字 `""` は `NULL` として保存する（Oracle 互換）
- **現象**: Oracle では `""` と `NULL` が同一視されるが、SQL Server では別値として保存され、検索・表示・差分判定・`IS NULL` 条件がズレる。
- **規約**: DB へ書き込む任意文字列は `emptyToNull`（`value == null || value.isEmpty() ? null : value`）を通す。**空白のみの文字列は削らない**（`isBlank()` ではなく `isEmpty()`）。
- **実績**: `MCM2005U`, `MCM1005U`, `MCM0015U`, `MCM0024U` 等で発生。

### R-DB-02: `ORDER BY` では Oracle の NULL 並び順を明示再現する
- **現象**: Oracle は `ASC = NULLS LAST` / `DESC = NULLS FIRST`。SQL Server は **真逆**。
- **規約**: DDL（`MCM_作業用/database/10_tbl`・`40_view`）で **NULL 許容または `LEFT OUTER JOIN` 由来** の列を `ORDER BY` するときは必ず `CASE WHEN col IS NULL THEN ... END` を先行させる。
  - `ASC`: `CASE WHEN col IS NULL THEN 1 ELSE 0 END ASC, col ASC`
  - `DESC`: `CASE WHEN col IS NULL THEN 0 ELSE 1 END ASC, col DESC`
  - ※ `NOT NULL` / PK / `WHERE col IS NOT NULL` の列には不要（誤検知防止）。
- **注意**: `SELECT DISTINCT` では `ORDER BY` 式を `SELECT` 句にも含める必要がある（SQL Server error 145）。

### R-DB-03: 文字列比較・`DISTINCT`・`MAX` は照合順序と空文字 `''` を意識する
- **規約**:
  - バイナリ比較が必要な箇所は `COLLATE Japanese_BIN2`（または `Latin1_General_BIN2`）を使用する。
  - 日本語文字列リテラルには **`N'...'`** を付ける（非 `N` リテラルはDB既定照合順序次第で文字化け）。
  - SQL Server 上で `''` が混在し得る列は `IS NULL` だけでなく `DATALENGTH(col) = 0` も考慮する。
- **実績**: `MCM3003U` `search_tenken.sql`、`MCM3007U` L226 `'※'`。

### R-DB-04: `INNER JOIN` を安易に `LEFT JOIN` に変えない
- **現象**: 明細0件の孤立行が一覧に混入し、`MAX(金額)` が `NULL` になって限度額チェックを素通りする。
- **規約**: VB SQL でカンマ結合（暗黙 `INNER JOIN`）の箇所は `INNER JOIN` を維持する。やむを得ず `LEFT JOIN` にする場合は `NULL` 時の業務判定（例：限度額チェックは fail-closed）を明示実装する。
- **実績**: `MCM2008U` #1、`MCM3001U` R1。

### R-DB-05: 楽観排他・`WHERE` 句で `NULL` 許容列を `= ?` 比較しない
- **現象**: `NULL = ''` や `NULL = NULL` は SQL Server で偽（UNKNOWN）になり更新0件エラーになる。
- **規約**: NULL 許容列の照合は `(col = ? OR (col IS NULL AND ? IS NULL))` のように書く。`LASTUPDATE_DT` 双方 NULL で排他が効かないケースに注意する。
- **実績**: `MCM3001U` R6、`MCM3007U` No.6、`MCM2008U` #3。

### R-DB-06: `DATE` / `DATETIME2` 境界値オーバーフローを防止する
- **規約**: `DATEADD(MONTH, -13, @F)`（`0001/01〜0002/01` でアンダーフロー）や `plusDays(1)`（`9999/12/31` で `10000-01-01` オーバーフロー）を避け、範囲チェックまたは `< end` 以外の境界表現を検討する。
- **実績**: `MCM3003U` #3、`MCM3002U` R-3。

---

## 2. Web 状態管理・複数タブ・遷移

### R-WEB-01: 画面間ハンドオフは単一セッションキーを使わない
- **現象**: 複数タブや連続クリックで `mcm1005u.*` / `MCM1006U_DELIVERY` / `MCM2006U_FORM` / `MCM3005U_DELIVERY` 等が上書き・消去され、別契約が開く・`EXPIRED` になる。
- **規約**: 遷移元の受け渡しは **ランダム識別子（`dk` / `wk`）付きマップ** に格納し、リダイレクトURLに `?dk=<key>` を渡して受信側で消費する（`Mcm1006uController.registerDelivery` 方式）。

### R-WEB-02: タブ状態マップのセッションキー名に画面ID（連続文字列）をそのまま含めない
- **現象**: `MenuEntryResetInterceptor` は `?menu=1` 時にキー名を小文字化し `contains("mcmxxxxu")` で一致した属性を**全タブ分まとめて削除**する。
- **規約**: `MCM_1009U_TAB_STATES` のように区切り文字を入れて一致を回避するか、`MenuEntryResetInterceptor` 側で `*_TAB_STATES` を除外対象とする。
- **実績**: `MCM1003U_TAB_STATES`, `MCM1009U_TAB_STATES`, `MCM1010U_TAB_STATES`, `MCM2008U_TAB_STATES`。

### R-WEB-03: 更新・承認・差戻しはセッション保持値ではなく DB 最新値で検証する
- **現象**: 検索時のキャッシュ（`kingaku`, `jotai`, `syouninJotai`）を信頼すると、検索後の金額増額・破棄/解約変更を検知できず不正承認が通る。
- **規約**: トランザクション内で `WITH (UPDLOCK, HOLDLOCK)` により状態・金額・対象フラグを **DB から再取得** して限度額・状態チェックを行う。
- **実績**: `MCM2008U` #8、`MCM3001U` R5。

### R-WEB-04: セッション直列化・同期ロック・二重送信・戻り通知
- **規約**:
  - `TabState` および配下の Form/DTO は `implements Serializable` とする。
  - `TabState` の読み書きはすべて `synchronized (session)`（または `WebUtils.getSessionMutex(session)`）内で行う。
  - 処理件数 0 件時は完了メッセージを出さない（特に `reject` の `MSG_0126E`）。
  - コミット後の再検索が失敗した場合、「更新完了だが再表示失敗」と「更新失敗」を混同させない。

---

## 3. セキュリティ・認可・例外処理

### R-SEC-01: 認可チェックは機能ID単位かつ fail-closed とする
- **現象**:
  - `BaseController.hasFunctionUpdateAuthority` はマップ未格納時・属性欠落時に `ROLE_UPDATE` で **`true`（fail-open）** を返す。
  - `Mcm3006uRepository` コメントと異なり、VB `CPBaseForm.vb:427-434` は権限未取得/空で `FWM_0012` 拒否（**fail-closed**）。
- **規約**: 更新・承認・差戻し・添付DL・パスワード初期化等すべてのエンドポイントで、**DBまたは明確な fail-closed 判定**により対象機能IDの権限を検証する（複合画面は `kensakuKbn` に対応する機能IDをサーバー側で必ず検証）。

### R-SEC-02: Form バインドする Controller には `@InitBinder` で許可項目を絞る
- **現象**: `BaseController` が `AUTO_GROW_COLLECTION_LIMIT = 100000` を設定しているため、`setAllowedFields` が無いとクライアントから一覧行（`rows[*].kingaku` 等）を偽造バインド（Mass Assignment）できる。
- **規約**: `@PostMapping` で Form を受け取る Controller は `@InitBinder` で `setAllowedFields(...)`（検索条件等の最小限）を定義する。`catch` 節で未検証のバインド済 `form` をそのままセッション保存しない。

### R-SEC-03: 添付・リンク等の ID 指定は「画面表示済みリスト」と照合する
- **規約**: `tenpuId` や `torihikisakiNk` / `nonyusakiNk` はリクエスト値をそのまま信用せず、セッション上の表示一覧と照合・一致行の値を使用する。

### R-SEC-04: 生の `e.getMessage()` を画面に返さない
- **規約**: `McmBusinessException` / `ExclusiveControlException` / 自前固定文言の業務例外のみメッセージ表示し、その他の `Exception` / `IllegalArgumentException` はサーバーログへ出力して固定エラー文言を返す。
- **補足**: `fetch` / AJAX 要求に対して `GlobalExceptionHandler` が `redirect:/menu`（HTML）を返すとフロント側で汎用エラー扱いになる。`X-Requested-With: XMLHttpRequest` 等には 403/4xx JSON を返す設計に統一する。

---

## 4. 入力チェック・数値型・Excel / ファイル I/O

### R-IO-01: 空白判定・トリムは VB 準拠（`SearchSqlUtils.isBlankVb` / 非トリム）
- **規約**:
  - 検索条件・必須チェックの空判定は `SearchSqlUtils.isBlankVb(s)` を使う（`String.trim()` は全角空白 `\u3000` を削らない、`String.isBlank()` は `\u00A0`/`\u200B`/`\uFEFF` 等を削らない）。
  - 非空白の検索値は **トリムせず** SQL 条件に渡す（VB `CPDBUtility.vb:927-935` 準拠）。
  - 文字列桁数チェックは Shift_JIS バイト数（UTF-16 `.length` 禁止）。

### R-IO-02: 金額・上限値は `intValue()` に丸めず `BigDecimal` / `Long` で扱う
- **実績**: `McmAuthenticationSuccessHandler` / `MCM1011U` #2（`2,147,483,647` 超でサイレント桁溢れ）。

### R-IO-03: Excel 帳票・捺印処理の安全チェック
- **規約**:
  - 金額セルは文字列ではなく数値セルで書き込む（テンプレート通貨書式 `"\"#,##0` 適用：`MCM1003P`）。
  - 印刷設定（`fitHeight` / `repeatingRows`）をテンプレート任せにせず POI で明示検証する（`MCM3005P` の `fitH=1` 問題）。
  - `SXSSFWorkbook` は `close()` → `dispose()` の順で確実に解放する（別 `try/finally`）。
  - 捺印処理：対象図形欠落の無言スキップ禁止、**同一実ファイル重複参照の検知**、`ATOMIC_MOVE` 非対応 FS へのフォールバック、トランザクション非活性時の例外送出。

---

## 5. 横断検索チェックコマンド（PowerShell 例）

修正前後で以下の検索を `mcm-web/mcm-web/src/main` にかけ、同種パターンが新規混入・未解消でないか確認する。

- 単一セッション属性: `Select-String -Pattern 'setAttribute\("mcm\d{4}u\.|setAttribute\("MCM\d{4}U_'`
- タブ状態リセット衝突: `Select-String -Pattern 'SESSION.*TAB_STATES'`
- 例外露出: `Select-String -Pattern 'e\.getMessage\(\)|ex\.getMessage\(\)'`
- fail-open 権限: `Select-String -Pattern 'hasFunctionUpdateAuthority'`
- `trim()` / `isBlank()`: Repository 全ファイルで `isBlankVb` 未使用箇所を抽出
- 捺印・ファイル置換: `Select-String -Pattern 'ATOMIC_MOVE|Files\.write|registerRestore'`

---

## 6. テスト方針（DB非接続環境でも回せる特性テスト）
- **単体/ロジックテスト**: 金額計算・丸め・`emptyToNull`・`isBlankVb`・限度額判定（`null` / 境界値 / 桁溢れ）・`ORDER BY` SQL検証。
- **Excel/POI テスト**: 実テンプレート読込後のシート名・セル型（NUMERIC）・通貨書式・`fitHeight`・`repeatingRows`・合計行罫線・捺印図形欠落エラー・重複ファイル復元。
- **Web/Controller テスト**: 認可拒否（機能ID別・複合画面 `kensakuKbn` 改ざん・`tenpuId` 改ざん）・`@InitBinder` Mass Assignment 遮断・複数タブ `dk` 独立性・`reject` 0件時の `MSG_0126E`。
