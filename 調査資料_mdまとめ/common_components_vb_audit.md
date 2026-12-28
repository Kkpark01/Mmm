# 共通部品（config / common / 共通フロント）VB vs Java 差分・セキュリティ監査レポート

- **調査日**: 2026/12/26
- **調査方式**: 3つの独立した調査サブエージェント（`research`）が `mcm-web/src/main/` の共通部品・設定・共通JS・エラー/フラグメントHTML を旧VB `10_FRAMEWORK/`・`20_COMMON/`・`migration-rules.md` と直接照合
- **対象外**: `MailService.java`（メール送信不要方針のため）
- **注意**: 本レポートは **独立ファクトチェック前・4分類仕分け前** の監査結果です。SQL Server 実DBの型・照合順序・データ実値・実行時挙動は「未確認」と記載しています。集計は各テーブルの**実記載行数**基準で検算済みです。

---

## 1. 全体サマリ（実テーブル行数ベース：全120件）

| グループ | 対象範囲 | 🔴 業務・セキュリティ・データ整合性 | 🟠 入力チェック・権限・制御 | 🟡 UI・操作性・軽微 | 合計 | 既知 / 新規 |
|---|---|---:|---:|---:|---:|---|
| **G1: 認証・認可・Web基盤** | `config/` 全10 + `BaseController`, `GlobalExceptionHandler`, `ScreenAuthorityRegistry` | 14 | 16 | 9 | **39** | 既知 8 / **新規 31** |
| **G2: データ・入力検証・ユーティリティ** | `common/` 主要12 + `CustomerScreenSupport` | 8 | 15 | 10 | **33** | 既知 9 / **新規 24**（※`D1` 一部既知） |
| **G3: ファイル・Excel・共通フロント** | `FileStorageService`, `McmTenpuPaths`, `BaseExcelService`, `error/`・`fragments/`, 共通JS 7 | 14 | 17 | 17 | **48** | 既知 3 / **新規 45** |
| **合計** | — | **36** | **48** | **36** | **120** | 既知 **20** / 新規 **100** |

※ グループ間の同一原因重複あり（例：`G1-04` と `T-01`/`T-02` はともに `GlobalExceptionHandler:137` + `error/500.html:23`、`G2-A2` の `CommonUtils.getByteLength()` 空白0バイト問題は `MCM3005U #6` で既知＋例外時 UTF-16 フォールバック等が新規）。

### 今回の監査で新たに見つかった重大指摘（トップ10）
1. **`G1-05` Open Redirect**: `GlobalExceptionHandler.java:46-47,67-68,81-82,104-105,118-119` が未検証 `Referer` を `"redirect:" + referer` へ直渡し。
2. **`G1-06` `AccessDeniedException` 未ハンドリング**: `@EnableMethodSecurity` 有効だが `@ExceptionHandler(AccessDeniedException.class)` がなく、`handleGeneral` が **HTTP 200 HTML `error/500` ＋生 `ex.getMessage()`** を返す。
3. **`G1-07` `UserInfo` 姓名・メール未設定（実害あり）**: `McmAuthenticationSuccessHandler.java:74-101` が `userLastName` 等を未設定 → `Mcm1005uController.java:108` 経由で `MCM1003P`（契約手続依頼書）に **`null`** が渡る。
4. **`G1-08` / `G1-09` ログアウト・セッションリーク**: メニューが `GET /menu/logout` で Spring Security `LogoutFilter`（POST）を素通り。`.maximumSessions(1)` に対し `HttpSessionEventPublisher` 未登録で `SessionRegistry` が滞留。
5. **`G1-10` / `G1-11` 設定リスク**: `application.yml:16` に平文検証DBパスワード（値は非出力）、`trustServerCertificate=true`、`profiles.default: local`、`application-prod.yml` が `thymeleaf.cache: false`・`DEBUG` ログ・`12h` タイムアウト・`max-swallow-size: -1` を継承、Cookie 属性未設定。
6. **`G2-B1` / `G2-C1` / `G2-C2` 検証・排他・監査列**:
   - `CommonUtils.isDate`/`toDate` が `SMART` 解決（`2026/02/29`・`02/31` 等が通過）
   - `ExclusiveLockKey.parse()` が破損文字列で `null` を返すため DB `LASTUPDATE_DT IS NULL` 時に `matches(null, null) == true` ですり抜け
   - `LoginUserNames.of()` が `TANTO_NK`（100）を監査列長（50）へ切り詰めず返却
7. **`G2-D1` / `G2-E1` ID体系・状態定数の地雷**: `messages.properties` は VB `CPMessage.xml` 168件中130件欠落・36件意味差異。`AppConstants.JOTAI_*` が誤値（参照0件だが誤用すると全滅）。
8. **`G3-E-06` `SXSSFWorkbook` 解放逆順**: `Mcm3003uExcelService.java:178-179,274-275` で `dispose()` → `close()` の逆順（`R-IO-03` 違反）。`BaseExcelService:48` / `FileStorageService:50` も `try-with-resources` 欠落。
9. **`G3-F-01〜04` / `G3-E-02〜05` トラバーサル・桁落ち**: 未使用 `FileStorageService` の全メソッドでルート検証欠落。`BaseExcelService` もトラバーサル検証なし・`Number.doubleValue()` 桁落ち・内部パス露出・Formula Injection リスク。
10. **`G3-J-01〜03` 共通JS デッドロック**: `common.js` の `submit` キャンセル／`fetch` 同期例外、`mcm-notifications.js` の `DOMContentLoaded` 前呼出でオーバーレイ／ダイアログが永久操作不能になる。

---

## 2. G1: 認証・認可・Web基盤（39件：🔴14 / 🟠16 / 🟡9）

### 🔴 業務・セキュリティ・データ整合性（14件：既知6 / 新規8）

| ID | 区分 | 規約 | 対象ファイル・行番号 | 内容・根拠・影響 |
|---|---|---|---|---|
| G1-01 | 既知 | — | `McmUserDetailsService.java:21,103,122` / `PasswordEncoderConfig.java:13` | DBに平文PW保存しログインごとに `encode()`＋`matches()` の2倍BCrypt計算。タイミング差と72B上限あり（DB `PASSWORD` 列幅未確認）。 |
| G1-02 | 既知 | `R-IO-02` | `McmAuthenticationSuccessHandler.java:81-84,156-158` / `dto/UserInfo.java:202-214` | `value.intValue()` で `2,147,483,647` 超の上限金額がサイレント桁溢れ。 |
| G1-03 | 既知 | `R-SEC-01` | `BaseController.java:193-202` | `hasFunctionUpdateAuthority(String)` がセッション/マップ/キー欠落時に `true`（fail-open）。 |
| G1-04 | 既知 | `R-SEC-04` | `GlobalExceptionHandler.java:126-139` / `templates/error/500.html:23` | `handleGeneral` が生 `ex.getMessage()` 露出・HTTP 200 HTML 返却・AJAX 非対応。 |
| G1-05 | **新規** | — | `GlobalExceptionHandler.java:46-47,67-68,81-82,104-105,118-119` | 未検証 `Referer` を `"redirect:" + referer` に直渡し（**Open Redirect** リスク）。 |
| G1-06 | **新規** | `R-SEC-04` | `GlobalExceptionHandler.java:126-139` / `SecurityConfig.java:26` / `Mcm0023uController.java:63,91` | `@ExceptionHandler(AccessDeniedException.class)` 不在のため `@PreAuthorize` 拒否が HTTP 200 HTML `error/500` ＋生 `ex.getMessage()` になる。 |
| G1-07 | **新規** | — | `McmAuthenticationSuccessHandler.java:74-101`（対 `McmLoginForm.vb:90,95,119-143`） | `UserInfo` に `userLastName`/`userFirstName`/`mailAddress`/`loginId` 未設定。`Mcm1005uController.java:108` → `MCM1003P` へ常に `null` が渡る。 |
| G1-08 | **新規** | — | `SecurityConfig.java:54-60` / `MenuController.java:100-104` / `templates/menu/index.html:144` | `GET /menu/logout` が Spring Security `LogoutFilter`（POST）を素通りし、クッキー削除・`SecurityContext` クリア・`/login?logout` 遷移が動かない。 |
| G1-09 | **新規** | — | `SecurityConfig.java:61-64` | `.maximumSessions(1)` に対し `HttpSessionEventPublisher` 未登録で `SessionRegistry` 滞留・メモリリーク。 |
| G1-10 | **新規** | — | `application.yml:11,14-16,41,76,85,100` / `application-prod.yml:14-22` | 平文検証DBパスワード（値非出力）・`trustServerCertificate=true`・`profiles.default: local`・`prod` が `thymeleaf.cache: false` / `DEBUG` ログ / `12h` タイムアウト / `max-swallow-size: -1` を継承。 |
| G1-11 | **新規** | — | `application.yml:85` / `SecurityConfig.java:35-75` | `session.cookie.*`（`http-only`/`secure`/`same-site`）未設定・無操作タイムアウト `12h`。 |
| G1-12 | 既知 | `R-IO-01` | `McmUserDetailsService.java:104` | `trim().isEmpty()` により空白のみパスワードのユーザーがログイン不能。 |
| G1-13 | 既知 | `R-SEC-02` | `BaseController.java:312,318-322` | `AUTO_GROW_COLLECTION_LIMIT = 100000` を全画面共通継承（`setAllowedFields` 未定義31画面でリスク）。 |
| G1-14 | **新規** | — | `WebMvcConfig.java:63-66` / `application.yml:61-63,100` | `maxParameterCount=200000` 全URL適用・`max-swallow-size=-1`・`max-request-size=110MB`（DoS耐性低下）。 |

### 🟠 入力チェック・権限・制御（16件：既知2 / 新規14）

| ID | 区分 | 規約 | 対象ファイル・行番号 | 内容・根拠 |
|---|---|---|---|---|
| G1-15 | 既知 | `R-WEB-02` | `MenuEntryResetInterceptor.java:53-57` / `MenuItemDto.java:60-69` | `?menu=1` 時 `contains(screenId)` で全タブ削除。既知7画面に加え **`MCM1004U_TAB_STATES`** (`Mcm1004uController:48`) と **`MCM2001U_TAB_STATES`** (`Mcm2001uController:60`) も衝突確認。 |
| G1-16 | **新規** | `R-SEC-01` | `ScreenAuthorityInterceptor.java:149-159` | `MCM3005U` 制限が任意の `?torokuId=` 付与だけで回避可。サブパスも HTTP メソッド不問で素通り。 |
| G1-17 | **新規** | `R-SEC-01` | `ScreenAuthorityInterceptor.java:72-76,92-93,100-102,105-107,113-114` | `session == null`・`functionAuthorities == null`・`deniedFunctionIds == null` 時が fail-open（方針不統一）。 |
| G1-18 | **新規** | `R-SEC-01` | `ScreenAuthorityInterceptor.java:52,167-178` | `resolveScreenId` が生 `getRequestURI()` 照合（`;`/`%xx` で素通り構造。`StrictHttpFirewall` 動作は未確認）。 |
| G1-19 | **新規** | `R-SEC-01` | `ScreenAuthorityInterceptor.java:60-124` / `ScreenAuthorityRegistry.java:35-37` | HTTP メソッド未検査・`RESTRICTED_FOR_INSPECTION` は3画面のみ。他は各 Controller 個別実装依存。 |
| G1-20 | **新規** | `R-SEC-01` | `ScreenAuthorityInterceptor.java:70` / `Mcm*pController.java` | 帳票IDマッピングは `MCM0001P` のみ（`1001P`〜`1004P`, `2001P` は DB登録有無依存・未確認）。 |
| G1-21 | **新規** | `R-SEC-01` | `Mcm3006uRepository.java:433-437` | `findDeniedFunctionIds` が `trim().toUpperCase()` 未実施（`KINO_ID` の空白/小文字ですり抜け恐れ）。 |
| G1-22 | 既知 | `R-SEC-04` | `GlobalExceptionHandler.java:30-120` | 業務系各ハンドラが AJAX 判定なしで常に `redirect:...`（302 HTML）返却。 |
| G1-23 | **新規** | `R-SEC-04` | `GlobalExceptionHandler.java:30-139` | `MaxUploadSizeExceededException`/`MethodArgumentTypeMismatchException`/`DuplicateKeyException`（VB `FWM_0020` 相当）等の `@ExceptionHandler` 未実装。 |
| G1-24 | **新規** | — | `AppConstants.java:227-230` / `messages.properties:23-33` | `FWM_0001E`/`FWM_0010E`/`FWM_0011E` の意味が VB `CPMessage.xml` と衝突。`handleSpecified` は `ex.getMessage()` 直表示。 |
| G1-25 | **新規** | `R-SEC-01` | `McmAuthenticationSuccessHandler.java:74` | `getTanto(userId) == null` でもログインを中断せず不完全 `UserInfo` で通過。 |
| G1-26 | **新規** | — | `McmUserDetailsService.java:97-100` / `Mcm3006uRepository.java:248-250` | VBは機能ID結合0件でログイン拒否するが、Javaは `MCM_MO_TANTOKENGEN` のみ判定。 |
| G1-27 | **新規** | `R-IO-01` | `McmLoginUserIdWhitespaceGuardFilter.java:46-58` / `McmUserDetailsService.java:74,82,99,105` | フィルターが `trim()`（全角空白素通し）・`userId` 制御文字のログ連結（Log Injection）。 |
| G1-28 | **新規** | — | `SecurityConfig.java:35-75` / `McmUserDetailsService.java:126` | ログイン試行回数制限・アカウントロックアウト未実装（VBにも列なし・要判断）。 |
| G1-29 | **新規** | `R-IO-01` | `McmAuditingConfig.java:39,43-48` / `LoginUserNames.java:40-53` | コメント「ログインIDは返さない」に反し `auth.getName()` へフォールバック。`isBlank()` 使用。 |
| G1-30 | **新規** | `R-WEB-01` | `BaseController.java:272-300`（呼出: `MenuController.java:52`） | `clearMcmSession` が4画面のみハードコード削除（別タブ作業中の4画面が `/menu` で消去、他画面は残留）。 |

### 🟡 UI・操作性・軽微（9件：既知0 / 新規9）

| ID | 対象ファイル・行番号 | 内容 |
|---|---|---|
| G1-31 | `McmUserDetailsService.java:108` / `McmAuthenticationSuccessHandler.java:51-59,73,109-116` | 1ログインで `findTanto` 最大16回（計26〜30クエリ）。 |
| G1-32 | `SecurityConfig.java:40` | `"/login?error"` が冗長（クエリ文字列非マッチ）。 |
| G1-33 | `SecurityConfig.java:35-75` | `Content-Security-Policy` 未設定。 |
| G1-34 | `MenuEntryResetInterceptor.java:60-63` | `mcmMenuEntry` クッキーの `Path="/"` 固定・`Secure`/`SameSite` 未設定。 |
| G1-35 | `WebMvcConfig.java:44-45,48-49` / `MenuEntryResetInterceptor.java:36` | `addPathPatterns` 大文字小文字区別（`/MCM0010U?menu=1` 未到達）、除外に `/error` なし。 |
| G1-36 | `DataSourceConfig.java:1-61` | 空クラス（HikariCP プール・リーク検知の明示設定なし）。 |
| G1-37 | `application.yml:71` | `messages_mcm0013u.properties` / `messages_mcm0018u_part1.properties` が `basename` 未登録。 |
| G1-38 | `BaseController.java:240-260` / `GlobalExceptionHandler.java:23` / `McmAuditingConfig.java:25-26` | `pushScreenHistory`/`popScreenHistory` の `synchronized(session)` なし・履歴値未検証 `redirect:`・未使用 import。 |
| G1-39 | `McmUserDetailsService.java:155-161` | `getDisplayName` が `TANTO_NK` を `trim()`（VB非トリム）。 |

---

## 3. G2: データ・入力検証・ユーティリティ（33件：🔴8 / 🟠15 / 🟡10）

※実測値: `CPMessage.xml` 168件 vs `messages.properties` 72キー（一致2 / 差異36 / うちプレースホルダ不一致22 / 欠落130）、`CPValidate.xml` 394件、`McmConstant.vb` 60 vs `McmConstants.java` 56、`McmScreenIdConstant.vb` 54 vs Java 58。

### 🔴 業務・セキュリティ・データ整合性（8件：既知2 / 新規6）

| ID | 区分 | 規約 | 対象ファイル・行 | 内容・影響 |
|---|---|---|---|---|
| A1 | 既知 | `R-IO-01` | `CommonUtils.java:59-61` | `isNullOrEmpty` が `trim().isEmpty()` で全角空白・`\u00A0`・`\u200B`・`\uFEFF` を空と判定しない。 |
| A2 | **新規** | `R-IO-01` | `CommonUtils.java:400-407` | `getByteLength` が半角空白のみで `0`、全角空白で `2` を返す。さらに例外時 UTF-16 `length()` へ無言フォールバック（※空白0B問題は `MCM3005U #6` で既知）。 |
| A5 | **新規** | `R-IO-02` | `CommonUtils.java:115-145` | `toIntOrZero` / `toLongOrZero` が丸め・桁溢れ・`NumberFormatException` を無言で `0` にする。 |
| B1 | 既知 | `R-DB-06` | `CommonUtils.java:251-277` | `isDate`/`toDate` が `ResolverStyle.SMART`（`"2026/02/29"`, `"02/30"`, `"02/31"`, `"04/31"` が月末丸め通過）。 |
| C1 | **新規** | `R-DB-05` | `ExclusiveLockKey.java:69-78,91-96` | `parse(value)` が破損文字列でも `null` を返すため、DB `LASTUPDATE_DT IS NULL` 行で `matches(null, null) == true` ですり抜け。 |
| C2 | **新規** | `R-DB-05`/`R-IO-01` | `LoginUserNames.java:40-46` | `TANTO_NK`（`VARCHAR2(100)`）を監査列 `CREATED_BY`/`LASTUPDATE_BY`（`VARCHAR2(50)`）へ切り詰めず返却（桁溢れ恐れ）。 |
| D1 | **新規** | — | `messages.properties:23-73` vs `CPMessage.xml` | VB 168件中130件欠落・38件中36件で文言/意味差異（22件プレースホルダ不一致）。完全一致は `FWM_0009E`, `FWM_0012E` の2件のみ。 |
| E1 | **新規** | — | `AppConstants.java:258-261` | `JOTAI_IRAI="1"`, `JOTAI_MITSUMORI="2"`, `JOTAI_SAKUSEICHU="3"`（正値は `"0"`, `"1"`, `"9"`）。参照0件だが誤用で全滅する地雷。 |

### 🟠 入力チェック・権限・制御（15件：既知3 / 新規12）

| ID | 区分 | 規約 | 対象ファイル・行 | 内容 |
|---|---|---|---|---|
| A3 | **新規** | `R-IO-01` | `CommonUtils.java:44-46` | `isNull(Object)` が `value == null` のみ（VBは `DBNull`/空/空白も `true`）。 |
| A4 | **新規** | `R-IO-01` | `CommonUtils.java:80-82,104-107` | `nullToString`/`toStringOrEmpty` が無条件 `.trim()`（コメント矛盾）。`McmDataLookupService` でDB値前後空白を暗黙除去。 |
| A6 | **新規** | `R-IO-02` | `CommonUtils.java:151-184` | `toBigDecimalOrZero` が `"1,000"`/`NaN`/`Infinity` を無言 `0` 化。`toDoubleOrZero` の精度誤差。 |
| A7 | **新規** | `R-IO-01` | `CommonUtils.java:213-221` | `isNumeric` が指数表記 `"1e5"` 許可・カンマ/全角数字拒否。巨大指数 `toPlainString()` のメモリ消費リスク。 |
| A8 | **新規** | — | `CommonUtils.java:385-389` | `equals` は一致時 `true`（VB `CompareTo` は不一致時 `true` と逆）。`BigDecimal.equals` の scale 依存。 |
| A9 | **新規** | `R-IO-01` | `SearchSqlUtils.java:21-25` | `isDotNetTrimChar` に `\u180E`/`\u202F`/`\u205F` 欠落、`\u200B` を含む（対象 .NET 版は未確認）。 |
| B2 | **新規** | `R-DB-06` | `ExclusiveLockKey.java:40-43` | `plusSeconds(1)` に `9999-12-31 23:59:59` 上限ガードなし。 |
| B3 | **新規** | `R-DB-06` | `BaseService.java:72-74` / `ExclusiveLockKey.java:41` | `LocalDateTime.now()`（JVM既定TZ）と DB `GETDATE()` が混在。 |
| C3 | 既知 | `R-DB-05` | `ExclusiveLockKey.java:40-43` | `.withNano(0)` vs `LocalDateTime.now()` 書込行（`datetime`/`datetime2` 比較ズレ恐れ）。 |
| C4 | **新規** | `R-DB-06` | `ExclusiveLockKey.java:33-34,69-78` | `FORMATTER` が `ResolverStyle.SMART`、`trim()` 使用。 |
| C5 | **新規** | — | `LoginUserNames.java:30-37,47-51` | ThreadLocal 依存で `@Async`/バッチ時はログインID/`"SYSTEM"` にフォールバック。 |
| D2 | **新規** | `R-IO-01` | `ValidationService.java:51-57,66-69,94-104` | `minLength` UTF-16、`DATE` が `SMART`・`yyyy/MM` 非対応、`JIKAN`/`JIKAN_HUN` 未実装、境界文言矛盾。 |
| D3 | 既知 | — | `application.yml:71` | `messages_mcm0013u.properties`（17キー）/ `messages_mcm0018u_part1.properties`（6キー）未登録。 |
| E2 | **新規** | `R-WEB-02`/`04` | `CustomerScreenSupport.java:30-38` | `screen + ".workflowToken"` が非同期（`synchronized` なし）かつ `MenuEntryResetInterceptor` で全タブ削除。 |
| E3 | 既知 | `R-SEC-01` | `CustomerScreenSupport.java:92-98` | 3引数 `update(s, screen, role)` が `NONE` 未チェック・fail-open（現行呼出0件）。 |

### 🟡 UI・操作性・軽微（10件：既知3 / 新規7）

| ID | 区分 | 対象ファイル・行 | 内容 |
|---|---|---|---|
| A10 | **新規** | `CommonUtils.java:344-352,364-373,424-446,460-463` | `isHalfWidth("　")=false`、`isEmail` 緩い、`padLeft`/`padRight` UTF-16、`toFullWidth` 未実装スタブ。 |
| A11 | 既知 | `CommonUtils.java` / `SearchSqlUtils.java:10,40-42` | `emptyToNull` が共通部品に未集約。`likeLiteralBracket`/`BIN` は仕様通り。 |
| B4 | **新規** | `CommonUtils.java:283-297` | `toDateOrNull` が `"yyyy-MM-dd"`/`java.util.Date` 非対応（`DateUtils` はスレッドセーフで問題なし）。 |
| C6 | **新規** | `TantoNameResolver.java:16-28` | `trim()`/`isBlank()` 使用・DB 照合順序依存。 |
| D4 | **新規** | `ValidationService.java:128-134` / `MessageService.java:44-50,59-69` | `args` null NPE、例外無ログ握り潰し、`'G'` サフィックス非対応。 |
| D5 | 既知 | `messages.properties:73,114,136` | `MSG_0145E` 改行差異、L114/136 の古い `FWM_0009E` コメント残存。 |
| E4 | **新規** | `AppConstants.java:69-70,126-136,206-237` | `CHECKBOX_ON`/`OFF` 型差、`VALIDATE_TYPE_*`・`MSG_*`/`FWM_*` の VB 差異。 |
| E5 | **新規** | `McmConstants.java:38,111-125` / `McmScreenIdConstants.java` | メール改行 `\n` vs `vbCrLf`、Web独自画面ID未登録。 |
| E6 | 既知 | `BaseService.java:57-60,72-74` | `@Deprecated getCurrentUserId()`（呼出0件）が `anonymousUser` 未判定。 |
| E7 | **新規** | `CustomerScreenSupport.java:29` | `format(LocalDate)` が `null` で NPE。 |

---

## 4. G3: ファイル・Excel・共通フロント（48件：🔴14 / 🟠17 / 🟡17）

※ 共通JS全7ファイルで `innerHTML` / `outerHTML` / `document.write` / `eval` / `new Function` / `insertAdjacentHTML` は **0件**（DOM XSS なし）。

### 🔴 業務・セキュリティ・データ整合性（14件：既知0 / 新規14）

| ID | 規約 | 対象ファイル・行 | 内容・影響 |
|---|---|---|---|
| F-01 | — | `FileStorageService.java:44-53` | パストラバーサル（`subDir`・元ファイル名に正規化/境界検証なし。※現呼出0件） |
| F-02 | — | `FileStorageService.java:58-67,72-74,79-85` | `delete`/`exists`/`move` にルート配下チェックなし |
| F-03 | — | `FileStorageService.java:50` | `Files.copy(file.getInputStream(), ...)` の FD リーク（`try-with-resources` なし） |
| F-04 | — | `FileStorageService.java:47-50,84` | 秒単位ファイル名＋`REPLACE_EXISTING` で無言上書き、`move` 非原子 |
| E-01 | — | `BaseExcelService.java:48` | `new FileInputStream(templateFile)` の FD リーク（`Mcm3002u`/`3003u` が呼出） |
| E-02 | — | `BaseExcelService.java:44,85` | `openTemplate`/`saveWorkbook` にルート境界検証なし（パストラバーサル） |
| E-03 | `R-IO-02` | `BaseExcelService.java:69-70` | `((Number)value).doubleValue()` 無条件変換（16桁超の丸め・桁落ち） |
| E-04 | — | `BaseExcelService.java:74` | `value.toString()` 先頭 `=,+,-,@,\t,\r` の Formula Injection 対策なし |
| E-05 | `R-SEC-04` | `BaseExcelService.java:46` | `templateFile.getPath()`（サーバー内部パス）を例外メッセージに埋込 |
| E-06 | `R-IO-03` | `Mcm3003uExcelService.java:178-179,274-275` | **`SXSSFWorkbook` を `dispose()` → `close()` の逆順解放**（規定は `close()` → `dispose()` 別 `try/finally`）。L103-108/218-224 の `xssf` 未解放も該当 |
| T-01 | `R-SEC-04` | `templates/error/500.html:23`（`GlobalExceptionHandler:137`） | 生 `ex.getMessage()` の `errorDetail` 出力（※`th:text` で XSS 自体は防止） |
| J-01 | `R-WEB` | `common.js:140-149` | `submit` `capture:true` で `showProgress()` 呼出 → 後続 `e.preventDefault()` 時や DL form で**オーバーレイ永久デッドロック** |
| J-02 | `R-WEB` | `common.js:172-179` | `originalFetch.apply(...)` の同期例外で `activeCount` が戻らず操作不能 |
| J-03 | `R-WEB` | `mcm-notifications.js:261-302,304-319,321-332` | `DOMContentLoaded` 前呼出で `TypeError` → キュー永久詰まり。`showModal()` 例外・外部 `close()` 監視なし |

### 🟠 入力チェック・権限・制御（17件：既知2 / 新規15）

| ID | 区分 | 規約 | 対象ファイル・行 | 内容 |
|---|---|---|---|---|
| F-05 | 新規 | — | `FileStorageService.java:44-53` | 許可拡張子・空ファイル・予約名・制御文字・ファイル名長チェック欠落 |
| F-06 | 新規 | `R-SEC-03` | `McmTenpuPaths.java:32-47` | null非防御・`endsWith(fileName)` 部分一致誤認・境界検証を呼出側任せ（現行5呼出元は検証済） |
| E-07 | 新規 | `R-IO-03` | `BaseExcelService.java` 全体 | シート名サニタイズ・31文字制限・`fitHeight`/`repeatingRows` 検証・通貨書式ヘルパー不在 |
| E-08 | 新規 | — | `BaseExcelService.java:84-88` | `mkdirs()` 戻り値未検証・一時ファイル＋`ATOMIC_MOVE` 未使用 |
| E-09 | 新規 | — | `BaseExcelService.java:104-108` | `toByteArray()` のメモリ全展開（OOM リスク） |
| T-02 | 新規 | `R-SEC-04` | `GlobalExceptionHandler.java:135-138` | `setStatus(500)` 未設定（HTTP 200 返却恐れ）、403/404/405 テンプレート不在 |
| J-04 | 新規 | `R-IO-01` | `mcm-maxlength.js:89,93,110` | UTF-16 `.length` 判定（Shift_JIS バイト超過が全角で2倍通過・サロゲートペア誤認） |
| J-05 | 既知 | `R-IO-01` | `mcm-maxlength.js:25-32` | `maxlength` 無条件除去が他全画面で未解消（`mcm3006u` のみ個別回避） |
| J-06 | 新規 | — | `mcm-maxlength.js:92-104` | `blur` 時 `setTimeout(0)` がボタン `click`/`submit` より遅れるレース |
| J-07 | 新規 | — | `mcm-maxlength.js:107-113` | IME 変換中（`compositionstart`/`end`）未考慮 |
| J-08 | 新規 | — | `mcm-notifications.js:162,211` | `FWM_0009`（`入力エラー`/`Information`）が L211（`排他エラー`/`Exclamation`）をシャドーイング |
| J-09 | 新規 | — | `mcm-notifications.js:12-173` vs `CPMessage.xml` | 欠落ID 12件（`FWM_0007E/0011E/0012E/0014E/0015E/0018E`, `MSG_0138E/0140E〜0144G`）・文言差異6件（`FWM_0001/0013`, `MSG_0016/0100/0113/0145E`）・アイコン差2件 |
| J-10 | 新規 | — | `common.js:140-149,342-359` | オーバーレイ表示中の Enter キー / `form.submit()` 重複送信を未遮断 |
| J-11 | 新規 | — | `common.js:170-180` | 共通 `fetch()` の `X-CSRF-TOKEN` 自動付与なし |
| J-12 | 新規 | — | `mcm-readonly-grid.js:91,100` | `MutationObserver` の `attributeFilter` に `"value"` 欠落（L91 死コード） |
| J-13 | 既知 | `R-SEC-01` | `mcm-readonly-grid.js:28-34,66-71` + `common.js:570-578` | 動的読込遅延（`0019u`/`0024u` の `#btnUpdate` 初期クリック可）・8画面固定・文言一致判定・非活性漏れ |
| J-14 | 新規 | — | `common.js:491-516` | `handleCloseClick` が `GET` で状態破棄 `fetch()` 実行（CSRF 対象外） |

### 🟡 UI・操作性・軽微（17件：既知1 / 新規16）

| ID | 区分 | 対象ファイル・行 | 内容 |
|---|---|---|---|
| F-07 | 新規 | `FileStorageService.java:23,37-38,64` | 未使用 import/`outputPath`、例外スタック欠落、VB機能未実装 |
| E-10 | 新規 | `BaseExcelService.java:71-75` | `LocalDate`/`Boolean` を文字列化 |
| T-03 | 新規 | `templates/error/500.html:17` | 500画面で `common.js`（＋補助4JS）を不要読込 |
| T-04 | 新規 | `templates/fragments/mcm-notifications.html:1-13` | 自体は XSS 安全（`th:text`→`textContent`）。CSRF は `common.js` 側補足 |
| J-15 | 新規 | `common.js:57-71` | `ensureOverlay()` の `document.body` null 未ガード |
| J-16 | 新規 | `common.js:425-434` | `closeOrNavigate(href)` のスキーム/同一オリジン未検証 |
| J-17 | 新規 | `common.js:556-606` | `document.currentScript` 依存・SRI なし |
| J-18 | 新規 | `common.js:41` / `MenuEntryResetInterceptor.java:61` | Cookie `path=/` 固定 |
| J-19 | 新規 | `mcm-notifications.js:239-240` | `[\s\S]*?` 誤一致・軽微 ReDoS |
| J-20 | 新規 | `mcm-notifications.js:336` | `info("")` が `Promise.resolve(false)` 返却 |
| J-21 | 新規 | `mcm-maxlength.js:22-23,30` | 日付欄除外ヒューリスティック過剰一致リスク |
| J-22 | 新規 | `mcm-virtual-table.js:31` | `overscan \|\| 30` で `0` 指定無視 |
| J-23 | 新規 | `mcm-virtual-table.js:153-154,171` | `onRendered()` 二重呼出 |
| J-24 | 新規 | `mcm-virtual-table.js:198-199,224` | `destroy()` 未提供（リーク）・`setRowHeight` 負数/`NaN` 未検証 |
| J-25 | 新規 | `mcm-rowhead.js:24,77` | CSS `:has()`/`:is()` 要件・大規模 DOM 監視負荷 |
| J-26 | 新規 | `mcm-autocomplete-off.js:23,39-43` | `;jsessionid=` 非一致・属性変更未監視 |
| J-27 | 既知 | `mcm-readonly-grid.js` 全体 | 再検索後の読取専用維持の実機未確認 |

※ 補足：`templates/templates/mcm0015u/index.html` に重複テンプレート残存を確認。

---

## 5. 未確認事項（DB・実行環境依存）

1. SQL Server 実DDL・型・長さ（`PASSWORD` 72B制限、`CREATED_BY`/`LASTUPDATE_BY`、`TANTO_NK` 50超有無、`LASTUPDATE_DT` が `datetime` か `datetime2` か・互換性レベル130以上か）。
2. 実データ（`MCM_MO_KENGENKOSEI` 網羅性・`KINO_ID` 小文字/空白、`MCM_MO_TANTOKENGEN` の有効機能0件ユーザー有無、`LASTUPDATE_DT IS NULL` 件数、`LOGIN_ID` 一意性・照合順序）。
3. 実行環境（AP/DB タイムゾーン差、`StrictHttpFirewall` 動作、リバースプロキシ/HTTPS終端、`server.error.whitelabel.enabled`、実測 HTTP ステータスコード、Linux/Windows OS、`DIRECTORY` 列形式・到達不能 UNC 挙動、`ATOMIC_MOVE` 対応可否、対象 .NET Framework バージョン、ブラウザ最低要件）。
