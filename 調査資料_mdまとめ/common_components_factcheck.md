# 共通部品（config / common / 共通フロント）独立ファクトチェック＆修正仕分け

- **検証日**: 2026/12/26
- **検証方式**: 独立した3つの調査サブエージェント（`research`）が実ソース（Java / HTML / JS / `application*.yml` / `properties` / `pom.xml` / VB / XML / Oracle DDL）および `poi-ooxml-5.2.5.jar` バイトコード（`javap -c`）を直接検証。**全メソッドの呼出件数（到達性）まで確認済み**
- **元レポート**: `common_components_vb_audit.md`
- **コード変更**: なし

---

## 1. 全体サマリ（全120件・実テーブル行数検算済）

| グループ | 対象範囲 | ✅ 事実 | ⚠️ 一部相違・補足 | ❌ 誤り | ①直す(優先) | ②直す(あとで) | ③要判断 | ④直さない | 計 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **G1: 認証・認可・Web基盤** | `config/` 全10 + `BaseController`, `GlobalExceptionHandler`, `ScreenAuthorityRegistry` | 27 | 12 | 0 | **11** | 14 | 9 | 5 | **39** |
| **G2: データ・入力検証・ユーティリティ** | `common/` 主要12 + `CustomerScreenSupport` | 23 | 10 | 0 | **5** | 14 | 4 | 10 | **33** |
| **G3: ファイル・Excel・共通フロント** | `FileStorageService`, `McmTenpuPaths`, `BaseExcelService`, `error/`・`fragments/`, 共通JS 7 | 30 | 17 | 1 | **6** | 14 | 9 | 19 | **48** |
| **合計** | — | **80** | **39** | **1** | **22** | **42** | **22** | **34** | **120** |

※ `G1-04` と `G3 T-01` / `T-02` は `GlobalExceptionHandler.java:135-138` + `templates/error/500.html:23` で同一原因重複（実質 **20** 項目相当）。  
※ 画面6領域との重複も含む: `G1-02`（`3006U #1`）、`G1-03`（fail-open）、`G1-04`（`errorDetail`）、`G1-12`（`0025U #1`）、`G1-15`（`MenuEntryResetInterceptor`）、`G2-A2`（`3005U #6`）等。

---

## 2. 主な訂正・誤り・到達性による優先度見直し

### ❌ 誤り（1件）
- **G3 `E-01`（`BaseExcelService.java:48`）**: 「`Mcm3002u`/`3003u` が呼出」は誤り。両サブクラスとも `openTemplate()` を `@Override` しており基底メソッドは **実呼出0件**（`④直さない`）。

### 重大な補正・格下げ
- **`FileStorageService`（`F-01`〜`F-05`, `F-07`）**: `src/main`・`src/test` とも **呼出0件**。`F-01`/`F-02` は `③要判断`（削除 or 利用前修正）、他は `④直さない`。
- **`BaseExcelService` の未使用メソッド（`E-02`, `E-05`, `E-08`, `E-10`）**: `openTemplate`・`saveWorkbook` とも実呼出0件、`LocalDate`/`Boolean` 渡しも0件 → `④直さない`。
- **`Mcm3003uExcelService` `E-06`（`dispose()`→`close()`）**: `poi-ooxml-5.2.5.jar` バイトコード確認で `SheetDataWriter.dispose()` が `_out.close()` 後に一時ファイル削除＋例外握り潰しのため機能バグではない → `②直す(あとで)`（`xssf` 未解放と POI 5.3+ 互換のため整理推奨）。
- **`G1-07`（`UserInfo.userLastName == null`）**: `Mcm1003pExcelService:432` で `""` 変換されるため NPE ではなく、**契約手続依頼書の担当者印がサイレント空欄**になる。`Mcm1003pController:45,72` の `loginUserLastName` も未設定。
- **`G1-13`（`@InitBinder` 未定義）**: 31画面ではなく **38 Controller（うち `@PostMapping` あり33）**。
- **`G1-15`（`MenuEntryResetInterceptor` 衝突）**: 既知画面に加え **`MCM1005U_TAB_STATES`**（`Mcm1005uService:569`）と **`MCM3007U_TABS`**（`Mcm3007uController:38`）も対象。
- **`G1-27`（Log Injection）**: 両クラスに logger 自体がないため過大評価（`②`）。
- **`G1-30`（`clearMcmSession`）**: 呼出元は `MenuController:52` だけでなく `Mcm0010uController:77` にも存在。
- **`G2-B1`（`CommonUtils.isDate` `SMART`）**: 唯一の呼出元 `Mcm1005uService` が直後に `STRICT` 再パースしているため現行すり抜けなし → `②`。
- **`G2-E1`（`AppConstants.JOTAI_*` 誤値）**: 参照 **0件** → `②`（誤用防止で削除/修正推奨）。
- **`G2-E2`（`CustomerScreenSupport.workflowToken`）**: `Mcm1004u` は `tabId` 別キー化済（`?menu=1` 削除のみ残存）。一方 **`Mcm2002u`〜`2007u` は単一キー**で通常マルチタブでも相互上書き発生 → `①`。
- **`G2-A3/A6/A7/A8/B4/D3/E4/E6` / `G1-37/38`**: すべて呼出・参照 **0件** → `④直さない`。
- **`G3 J-09`**: ID照合分の `icon`・`title` 不一致は **0件**（`J-08` `FWM_0009` も L162 が VB 準拠で L211 が死コード）。

---

## 3. ① 直す（優先）— 計22件（実質20項目相当）

| # | グループ | ID | 対象・要点 |
|---:|---|---|---|
| 1 | G1 | G1-02 | `McmAuthenticationSuccessHandler.java:81-84,156-158` `intValue()` 桁溢れ |
| 2 | G1 | G1-03 | `BaseController.java:193-202` `hasFunctionUpdateAuthority` fail-open（`ROLE_UPDATE` 保持者対象） |
| 3 | G1 | G1-04 | `GlobalExceptionHandler.java:126-139` / `error/500.html:23` 生露出・HTTP 200・AJAX非対応 |
| 4 | G1 | G1-05 | `GlobalExceptionHandler.java:46-47,67-68,81-82,104-105,118-119` 未検証 `Referer` **Open Redirect** |
| 5 | G1 | G1-06 | `GlobalExceptionHandler` に `AccessDeniedException` ハンドラ不在（`@PreAuthorize` 拒否が HTTP 200 HTML 500＋生文言） |
| 6 | G1 | G1-07 | `McmAuthenticationSuccessHandler:63-101` `UserInfo` 姓名・メール・`loginId` 未設定（**`MCM1003P` 担当者印が常に空欄**） |
| 7 | G1 | G1-08 | `menu/index.html:144` `GET /menu/logout` が Spring Security `LogoutFilter`（POST）素通り |
| 8 | G1 | G1-09 | `SecurityConfig:61-64` `.maximumSessions(1)` に対し `HttpSessionEventPublisher` 未登録（リーク） |
| 9 | G1 | G1-10 | `application.yml:16` 平文DBパスワード（値非出力）・`trustServerCertificate=true`・`default: local`・`prod` の DEBUG/cache:false/12h 継承 |
| 10 | G1 | G1-12 | `McmUserDetailsService.java:104` `trim().isEmpty()` で空白PWユーザーログイン不能 |
| 11 | G1 | G1-15 | `MenuEntryResetInterceptor:53-57` `?menu=1` 全タブ消去（`1004U`/`2001U`/`1005U`/`3007U` 含む） |
| 12 | G2 | A2 | `CommonUtils.java:400-407` `getByteLength` 半角空白0B・例外時UTF-16（4ファイル実稼働） |
| 13 | G2 | C1 | `ExclusiveLockKey.java:69-78,91-96` 破損キー `parse()→null` が `LASTUPDATE_DT IS NULL` 行をすり抜け |
| 14 | G2 | C2 | `LoginUserNames.java:40-46` `TANTO_NK`(100) を監査列(50)へ未切詰め |
| 15 | G2 | D1 | `messages.properties` vs `CPMessage.xml` ID体系衝突（130件欠落・36件差異・22件プレースホルダ不一致、26ファイル/103箇所実稼働） |
| 16 | G2 | E2 | `CustomerScreenSupport.java:30-38` `workflowToken`（`Mcm2002u`〜`2007u` 単一キー衝突＋`?menu=1` 全タブ削除） |
| 17 | G3 | T-01 | `templates/error/500.html:23` 生 `ex.getMessage()` 露出（※`G1-04` 同一原因） |
| 18 | G3 | T-02 | `GlobalExceptionHandler.java:135-138` `setStatus(500)` 未設定・403/404/405不在（※`G1-04` 関連） |
| 19 | G3 | J-01 | `common.js:140-149` `submit` `preventDefault()`（`login`/`0021u`/`1004u` 等）でオーバーレイ永久デッドロック |
| 20 | G3 | J-02 | `common.js:172-179` `originalFetch.apply` 同期例外で `activeCount` リーク |
| 21 | G3 | J-04 | `mcm-maxlength.js:89,93,110` UTF-16 `.length` 判定（`R-IO-01` 違反） |
| 22 | G3 | J-13 | `mcm-readonly-grid.js` + `common.js:570-578`（`mcm0019u:457`/`mcm0024u:394` `#btnUpdate` 初期押下可・動的ロード遅延） |

---

## 4. G1: 認証・認可・Web基盤（全39件）

| ID | 判定 | 仕分け | 根拠・補足 |
|---|---|---|---|
| G1-01 | ✅ 事実 | ③要判断 | `McmUserDetailsService.java:103,122` 平文PWを毎回2倍BCrypt。ハッシュ化はDB列幅・互換方針判断 |
| G1-02 | ✅ 事実 | ①直す(優先) | `McmAuthenticationSuccessHandler.java:81-84,156-158` `intValue()` 桁溢れ |
| G1-03 | ⚠️ 一部相違・補足 | ①直す(優先) | `BaseController.java:193-202` fail-open（対象は `ROLE_UPDATE` 保持者のみ） |
| G1-04 | ✅ 事実 | ①直す(優先) | `GlobalExceptionHandler.java:126-139` HTTP 200 HTML・生露出・AJAX非対応 |
| G1-05 | ✅ 事実 | ①直す(優先) | `GlobalExceptionHandler.java:46-47,67-68,81-82,104-105,118-119` Open Redirect |
| G1-06 | ✅ 事実 | ①直す(優先) | `AccessDeniedException` ハンドラ不在 → HTTP 200 HTML 500＋生文言 |
| G1-07 | ⚠️ 一部相違・補足 | ①直す(優先) | `userLastName` 等未設定 → `Mcm1003pExcelService:432` で担当者印空欄（`Mcm1003pController:45,72` も） |
| G1-08 | ✅ 事実 | ①直す(優先) | `menu/index.html:144` `GET /menu/logout` が `LogoutFilter`（POST）素通り |
| G1-09 | ✅ 事実 | ①直す(優先) | `.maximumSessions(1)` に対し `HttpSessionEventPublisher` 未登録 |
| G1-10 | ✅ 事実 | ①直す(優先) | `application.yml:16` 平文PW・`trustServerCertificate`・`default: local`・`prod` 設定継承 |
| G1-11 | ⚠️ 一部相違・補足 | ③要判断 | `HttpOnly` は既定有効。`Secure`/`SameSite`/`12h` はインフラ・運用判断 |
| G1-12 | ✅ 事実 | ①直す(優先) | `McmUserDetailsService.java:104` `trim().isEmpty()`（コメント矛盾） |
| G1-13 | ⚠️ 一部相違・補足 | ②直す(あとで) | `setAllowedFields` 未定義は **38 Controller（`@PostMapping` あり33）** |
| G1-14 | ✅ 事実 | ③要判断 | `maxParameterCount=200000` / `110MB` / `max-swallow-size=-1`（業務要件明記あり） |
| G1-15 | ⚠️ 一部相違・補足 | ①直す(優先) | `MCM1005U_TAB_STATES`・`MCM3007U_TABS` も `contains(screenId)` 衝突対象 |
| G1-16 | ✅ 事実 | ②直す(あとで) | `ScreenAuthorityInterceptor.java:149-159` `?torokuId=` 付与・サブパス素通り |
| G1-17 | ⚠️ 一部相違・補足 | ②直す(あとで) | 一部 fail-open（L92-93 は fail-closed）。通常ログイン時は到達性低 |
| G1-18 | ⚠️ 一部相違・補足 | ②直す(あとで) | 生 `getRequestURI()` 照合（`StrictHttpFirewall` が `;`/`%2f` を遮断・未確認） |
| G1-19 | ✅ 事実 | ③要判断 | HTTPメソッド未検査・3画面のみ制限（`MCM_MO_KENGENKOSEI` 設計依存） |
| G1-20 | ✅ 事実 | ③要判断 | 6帳票中 `MCM0001P` のみマッピング（他5帳票の DB 登録有無未確認） |
| G1-21 | ✅ 事実 | ②直す(あとで) | `Mcm3006uRepository.java:433-437` `findDeniedFunctionIds` 正規化漏れ |
| G1-22 | ✅ 事実 | ②直す(あとで) | 業務系ハンドラが AJAX 非対応（常に `redirect:`） |
| G1-23 | ⚠️ 一部相違・補足 | ②直す(あとで) | 標準ハンドラ不在（`DuplicateKey`/`UploadSize` は一部画面で個別捕捉済） |
| G1-24 | ✅ 事実 | ②直す(あとで) | `AppConstants`/`messages.properties` 意味衝突・`handleSpecified` 直渡し |
| G1-25 | ✅ 事実 | ②直す(あとで) | `tanto == null` でも不完全 `UserInfo` で通過 |
| G1-26 | ✅ 事実 | ③要判断 | `TANTOKENGEN` のみ判定 vs VB 5表 JOIN（該当ユーザー実在未確認） |
| G1-27 | ⚠️ 一部相違・補足 | ②直す(あとで) | `trim()` 通過後も `L81 equals` で拒否。logger なく「Log Injection」は過大 |
| G1-28 | ✅ 事実 | ③要判断 | ロックアウト未実装（VBにも列なし） |
| G1-29 | ✅ 事実 | ②直す(あとで) | `LoginUserNames:47-51` ログインID フォールバック・`isBlank()` |
| G1-30 | ⚠️ 一部相違・補足 | ③要判断 | 呼出元に `Mcm0010uController:77` も存在。マルチタブ方針要判断 |
| G1-31 | ✅ 事実 | ②直す(あとで) | 1ログインで `findTanto` 16回（計30クエリ） |
| G1-32 | ✅ 事実 | ④直さない | `"/login?error"` 冗長（実害なし） |
| G1-33 | ✅ 事実 | ③要判断 | CSP 未設定（インラインJS/CSS多用で改修規模大） |
| G1-34 | ✅ 事実 | ②直す(あとで) | `mcmMenuEntry` Cookie `Path="/"`・属性未設定 |
| G1-35 | ✅ 事実 | ②直す(あとで) | `addPathPatterns` 大文字小文字区別・除外 `/error` なし |
| G1-36 | ✅ 事実 | ④直さない | 空クラス（HikariCP は Boot 自動構成） |
| G1-37 | ⚠️ 一部相違・補足 | ④直さない | `basename` 未登録だが参照0件 |
| G1-38 | ⚠️ 一部相違・補足 | ④直さない | `pushScreenHistory` 等は呼出0件のデッドコード |
| G1-39 | ✅ 事実 | ④直さない | `TANTO_NK` `trim()`（軽微差異） |

---

## 5. G2: データ・入力検証・ユーティリティ（全33件）

| ID | 呼出実測 | 判定 | 仕分け | 根拠・補足 |
|---|---|---|---|---|
| A1 | `ValidationService`（実経路 `1005u` 日付3箇所） | ✅ 事実 | ②直す(あとで) | `trim().isEmpty()` 全角空白見逃し（現行は日付側で別エラー拒否） |
| A2 | **4ファイル**（`0011u`,`1005u`,`3005u`,`ValidationService`） | ✅ 事実 | ①直す(優先) | `getByteLength` 半角空白0B・例外時UTF-16化 |
| A3 | 0件 | ✅ 事実 | ④直さない | 未使用 |
| A4 | `toStringOrEmpty` のみ（文字列値未使用） | ⚠️ 一部相違・補足 | ②直す(あとで) | 無条件 `trim()`。VB所在は `CPCommonUtility.vb:681-692` |
| A5 | `toIntOrZero`（`2006u:395` のみ）/`toLong`: 0件 | ⚠️ 一部相違・補足 | ②直す(あとで) | `0` 時は `Mcm2006u:396` で誤った `EXPIRED` 例外 |
| A6 | 0件 | ✅ 事実 | ④直さない | 未使用 |
| A7 | 実呼出0件 | ⚠️ 一部相違・補足 | ④直さない | `toPlainString()` は上下限値引数側のみ・未使用 |
| A8 | 0件 | ✅ 事実 | ④直さない | 未使用 |
| A9 | 5ファイル/12箇所（`isBlankVb` 13ファイル） | ✅ 事実 | ③要判断 | `.NET` ターゲット版（`\u180E`）未確認 |
| A10 | `isHalfWidth`: `Mcm3006uService:194` / 他0件 | ⚠️ 一部相違・補足 | ②直す(あとで) | 全角空白を拒否（安全側だがVB差） |
| A11 | `likeLiteralBracket`: 16ファイル | ✅ 事実 | ③要判断 | `emptyToNull` 未集約の共通化時期判断 |
| B1 | `Mcm1005uService` 3箇所のみ | ⚠️ 一部相違・補足 | ②直す(あとで) | 直後に `STRICT` 再パースしており現行すり抜けなし |
| B2 | 15ファイル/21箇所 | ✅ 事実 | ②直す(あとで) | `9999-12-31 23:59:59` ガードなし（発生確率極低） |
| B3 | `BaseService`: 0件 / `nextVersion`: 15ファイル | ⚠️ 一部相違・補足 | ③要判断 | `LocalDateTime.now()` と `GETDATE()` 混在（TZ差未確認） |
| B4 | `toDateOrNull`: 0件 / `DateUtils`: 5ファイル | ✅ 事実 | ④直さない | `DateUtils` 安全・`toDateOrNull` 未使用 |
| C1 | `parse`: 13ファイル / `matches`: 15ファイル | ✅ 事実 | ①直す(優先) | 破損キー `null` が `LASTUPDATE_DT IS NULL` 行ですり抜け |
| C2 | `current()`: 13ファイル / `of()`: 7ファイル | ✅ 事実 | ①直す(優先) | `TANTO_NK`(100)→監査列(50) 無切詰め |
| C3 | 15ファイル/21箇所 | ✅ 事実 | ②直す(あとで) | `.withNano(0)` vs `now()` 混在（実DB型要確認） |
| C4 | 13ファイル/24箇所 | ✅ 事実 | ②直す(あとで) | `FORMATTER` `SMART`・`trim()`（`C1` と同時修正推奨） |
| C5 | 13ファイル＋7ファイル | ✅ 事実 | ③要判断 | ThreadLocal 依存（非同期監査方針判断） |
| C6 | 11ファイル/25箇所 | ✅ 事実 | ②直す(あとで) | `trim()`/`isBlank()`・照合順序依存（表示専用） |
| D1 | `MessageService`: 26ファイル/103箇所 | ✅ 事実 | ①直す(優先) | VB 168中130欠落・36差異・22プレースホルダ不一致（完全一致は2件） |
| D2 | `DATE` のみ実稼働 / 範囲・行検証0件 | ⚠️ 一部相違・補足 | ②直す(あとで) | `minLength` UTF-16・`JIKAN`/`yyyy/MM` 未実装等 |
| D3 | 参照0件 | ⚠️ 一部相違・補足 | ④直さない | 孤立ファイル（不要なら削除検討） |
| D4 | `getMessage`: 26ファイル / `Type`: 0件 | ✅ 事実 | ②直す(あとで) | 例外無ログ握り潰し・`args` null NPE |
| D5 | — | ✅ 事実 | ④直さない | 改行差・古いコメントのみ |
| E1 | 0件 | ✅ 事実 | ②直す(あとで) | `JOTAI_*` 誤値（未使用だが地雷のため削除/修正推奨） |
| E2 | `Mcm1004u`/`2002u`〜`2007u` 実稼働 | ⚠️ 一部相違・補足 | ①直す(優先) | `1004u` はタブ分離済（`?menu=1` 削除のみ）、**`2002u`〜`2007u` は単一キーで通常複数タブ衝突** |
| E3 | 0件（全10呼出元は4引数版） | ✅ 事実 | ②直す(あとで) | 3引数 fail-open（削除または是正） |
| E4 | `FWM_0012E` 以外は0件 | ✅ 事実 | ④直さない | 差異定数は未使用 |
| E5 | メール3 / 画面ID1 | ⚠️ 一部相違・補足 | ④直さない | `McmConstants` は実測61定数、`\n` 行は `112,115,122,125`。未登録IDに `1002U`/`1004P`/`1006U` 等 |
| E6 | 0件 | ✅ 事実 | ④直さない | 未使用 |
| E7 | `2003u`/`2006u`/`2007u` 実稼働 | ✅ 事実 | ②直す(あとで) | `format(LocalDate)` `null` NPE（現呼出元はガード済） |

---

## 6. G3: ファイル・Excel・共通フロント（全48件）

| ID | 対象 | 判定 | 仕分け | 根拠・補足 |
|---|---|---|---|---|
| F-01 | `FileStorageService.java:44-53` | ⚠️ 一部相違・補足 | ③要判断 | **呼出0件**。削除可否を判断 |
| F-02 | `FileStorageService.java:58-67,72-74,79-85` | ⚠️ 一部相違・補足 | ③要判断 | **呼出0件**。削除/利用前修正判断 |
| F-03 | `FileStorageService.java:50` | ⚠️ 一部相違・補足 | ④直さない | **呼出0件** |
| F-04 | `FileStorageService.java:47-50,84` | ⚠️ 一部相違・補足 | ④直さない | **呼出0件** |
| F-05 | `FileStorageService.java:44-53` | ⚠️ 一部相違・補足 | ④直さない | **呼出0件** |
| F-06 | `McmTenpuPaths.java:32-47` | ⚠️ 一部相違・補足 | ②直す(あとで) | 現行5ファイル6箇所は `startsWith`+`toRealPath` 済（`2008u`/`3001u` は null 事前検査なし） |
| F-07 | `FileStorageService.java:23,37-38,64` | ✅ 事実 | ④直さない | **呼出0件** |
| E-01 | `BaseExcelService.java:48` | ❌ 誤り | ④直さない | `Mcm3002u`/`3003u` は `@Override` 済・基底メソッド **呼出0件** |
| E-02 | `BaseExcelService.java:44,85` | ⚠️ 一部相違・補足 | ④直さない | **呼出0件** |
| E-03 | `BaseExcelService.java:69-70` | ⚠️ 一部相違・補足 | ②直す(あとで) | 基底呼出は `String` のみだが **`Mcm3002u:211`/`3003u:781` に実呼出 `doubleValue()` あり** |
| E-04 | `BaseExcelService.java:74` | ⚠️ 一部相違・補足 | ③要判断 | `STRING` セルのため開くだけでは非評価。再編集/CSV対策要否判断 |
| E-05 | `BaseExcelService.java:46` | ⚠️ 一部相違・補足 | ④直さない | 基底 `openTemplate` **呼出0件** |
| E-06 | `Mcm3003uExcelService.java:178-179,274-275` | ⚠️ 一部相違・補足 | ②直す(あとで) | POI 5.2.5 では `dispose()` が `_out.close()` 済。`xssf` 未解放・POI 5.3+ 互換のため整理推奨 |
| E-07 | `BaseExcelService.java` 全体 | ✅ 事実 | ③要判断 | `Mcm3002u` は独自実装済。基底集約要否判断 |
| E-08 | `BaseExcelService.java:84-88` | ⚠️ 一部相違・補足 | ④直さない | `saveWorkbook` **呼出0件** |
| E-09 | `BaseExcelService.java:104-108` | ✅ 事実 | ③要判断 | 実呼出4箇所。出力規模実績次第で判断 |
| E-10 | `BaseExcelService.java:71-75` | ⚠️ 一部相違・補足 | ④直さない | `LocalDate`/`Boolean` 渡し **0件** |
| T-01 | `templates/error/500.html:23` | ✅ 事実 | ①直す(優先) | 生 `ex.getMessage()` 露出（`G1-04` 同一原因） |
| T-02 | `GlobalExceptionHandler.java:135-138` | ✅ 事実 | ①直す(優先) | `setStatus(500)` 未設定・403/404/405不在 |
| T-03 | `templates/error/500.html:17` | ✅ 事実 | ②直す(あとで) | エラー画面での `common.js` 不要読込 |
| T-04 | `templates/fragments/mcm-notifications.html` | ✅ 事実 | ④直さない | XSS 安全確認項目 |
| J-01 | `common.js:140-149` | ✅ 事実 | ①直す(優先) | **`login`/`0021u`/`1004u` 等で `preventDefault()` 時デッドロック** |
| J-02 | `common.js:172-179` | ✅ 事実 | ①直す(優先) | `fetch` 同期例外で `activeCount` リーク |
| J-03 | `mcm-notifications.js:261-332` | ⚠️ 一部相違・補足 | ②直す(あとで) | 通常操作時呼出で緩和だが `document.body` null 等防御推奨 |
| J-04 | `mcm-maxlength.js:89,93,110` | ✅ 事実 | ①直す(優先) | UTF-16 `.length` 判定（`R-IO-01` 違反） |
| J-05 | `mcm-maxlength.js:25-32` | ⚠️ 一部相違・補足 | ③要判断 | VB準拠の意図的設計（`data-keep-maxlength` 例外範囲判断） |
| J-06 | `mcm-maxlength.js:92-104` | ✅ 事実 | ②直す(あとで) | `setTimeout(0)` レース |
| J-07 | `mcm-maxlength.js:107-113` | ✅ 事実 | ②直す(あとで) | IME 変換中未考慮 |
| J-08 | `mcm-notifications.js:162,211` | ✅ 事実 | ②直す(あとで) | L162 が VB 準拠、L211 が死コード |
| J-09 | `mcm-notifications.js` vs `CPMessage.xml` | ⚠️ 一部相違・補足 | ③要判断 | 欠落12・文言差5。**icon/title 不一致は0件** |
| J-10 | `common.js:140-149,342-359` | ✅ 事実 | ②直す(あとで) | Enter / `form.submit()` 連打未遮断 |
| J-11 | `common.js:170-180` | ✅ 事実 | ②直す(あとで) | `fetch(` 72箇所中 CSRF 参照27（個別漏れ要確認） |
| J-12 | `mcm-readonly-grid.js:91,100` | ✅ 事実 | ②直す(あとで) | `attributeFilter` に `"value"` 欠落 |
| J-13 | `mcm-readonly-grid.js` + `common.js:570-578` | ✅ 事実 | ①直す(優先) | **`mcm0019u:457`/`mcm0024u:394` `#btnUpdate` 初期押下可** |
| J-14 | `common.js:491-516` | ✅ 事実 | ③要判断 | 状態破棄 `@GetMapping` の POST 化判断 |
| J-15 | `common.js:57-71` | ✅ 事実 | ②直す(あとで) | `ensureOverlay()` null 未ガード |
| J-16 | `common.js:425-434` | ✅ 事実 | ②直す(あとで) | `closeOrNavigate(href)` 未検証 |
| J-17 | `common.js:556-606` | ✅ 事実 | ④直さない | 同一オリジン同期読込で通常問題なし |
| J-18 | `common.js:41` / `MenuEntryResetInterceptor:61` | ✅ 事実 | ④直さない | `G1-34` 同件 |
| J-19 | `mcm-notifications.js:239-240` | ⚠️ 一部相違・補足 | ④直さない | ReDoS 影響軽微 |
| J-20 | `mcm-notifications.js:336` | ✅ 事実 | ④直さない | 軽微 |
| J-21 | `mcm-maxlength.js:22-23,30` | ✅ 事実 | ④直さない | 誤除外報告時に個別対応 |
| J-22 | `mcm-virtual-table.js:31` | ✅ 事実 | ④直さない | 軽微 |
| J-23 | `mcm-virtual-table.js:153-154,171` | ✅ 事実 | ②直す(あとで) | `onRendered()` 二重呼出 |
| J-24 | `mcm-virtual-table.js:198-199,224` | ✅ 事実 | ④直さない | MPA 遷移で影響極小 |
| J-25 | `mcm-rowhead.js:24,77` | ✅ 事実 | ④直さない | rAF 集約済 |
| J-26 | `mcm-autocomplete-off.js:23,39-43` | ✅ 事実 | ④直さない | Cookie 方式想定 |
| J-27 | `mcm-readonly-grid.js` 全体 | ✅ 事実 | ③要判断 | 再検索後実機確認項目へ編入 |

※ 補足：`templates/templates/mcm0015u/index.html`（12,171B）は参照0件の重複残骸（削除可否は運用判断）。

---

## 7. 未確認事項（DB・実行環境依存）

1. SQL Server 実DDL・データ：`PASSWORD` 列幅/型、空白PW有無、`CREATED_BY`/`LASTUPDATE_BY` 実長、`TANTO_NK` 50超有無、`LASTUPDATE_DT` 型（`datetime`/`datetime2`）・NULL件数・`9999-12-31` 有無、`NONYUSAKI_ID` int上限、`LOGIN_ID` 照合順序・末尾空白。
2. 権限マスタ：`MCM_MO_KENGENKOSEI` の `MCM1001P`〜`1004P`/`2001P` 登録有無、`KINO_ID` 空白/小文字混在、`TANTOKENGEN` のみ有効ユーザー有無。
3. 実行環境・インフラ：`StrictHttpFirewall` 実挙動、リバースプロキシ/HTTPS終端と `Secure` Cookie、WAF/プロキシ側サイズ・パラメータ上限、`whitelabel.enabled`・HTTPステータス実測、AP/DB タイムゾーン差、対象 .NET FW 版、ブラウザ最低要件。
4. 個別確認：`MessageService.getMessage`（26ファイル/103箇所）の現行文言前提確認、`fetch(` 72箇所中の POST CSRF 漏れ有無、`mcm-readonly-grid.js` 対象8画面の実機再検索確認、Excel 最大件数・金額16桁超データ有無、`FileStorageService` 利用予定・`templates/templates/mcm0015u/index.html` 削除可否。
