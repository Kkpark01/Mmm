# マスタ更新系3画面（MCM0021U / MCM0012U / MCM0013U）独立ファクトチェック＆修正仕分け

- **検証日**: 2026/12/26
- **検証方式**: 独立した3つの調査サブエージェント（`research`）が旧VBソース・XSD・Designer・Oracle DDL・`CPMessage.xml`・`CPValidate.xml`・`migration-rules.md`・現行 `mcm-web` ソース（Java/HTML/JS/CSS/properties/`application.yml`）を直接再確認
- **元レポート**: `master_update_3_screens_vb_audit.md`
- **コード変更**: なし

---

## 1. 全体サマリ（全64件）

| 画面 | 画面名 | ✅ 事実 | ⚠️ 一部相違・補足 | ❌ 誤り | ①直す(優先) | ②直す(あとで) | ③要判断 | ④直さない | 計 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **`MCM0021U`** | プラント付替え | 18 | 5 | 0 | **3** | 13 | 2 | 5 | **23** |
| **`MCM0012U`** | プラントマスタ | 11 | 9 | 0 | **7** | 6 | 3 | 4 | **20** |
| **`MCM0013U`** | 納入機器マスタ（+`0014U`連携） | 13 | 8 | 0 | **7** | 8 | 4 | 2 | **21** |
| **合計** | — | **42** | **22** | **0** | **17** | **27** | **9** | **11** | **64** |

※ `GlobalExceptionHandler.java:137` の `errorDetail` 露出は3画面横断で1箇所の共通修正対象。

---

## 2. 元監査からの主な訂正・昇格／降格ポイント

- **昇格（🟠 → `①直す(優先)`）**
  - `MCM0012U` **🟠9**（`MCM0012U_SUBMIT_TOKENS` 衝突）: 別タブ `?menu=1` で全タブのトークンが消去され、`runOnce()`（`L450-452`）で二重送信防止が無効化されるため優先化。
  - `MCM0013U` **#12**（`MCM0014U` ⇄ `MCM0013U` `SET_NM` 丸め・桁数不整合）: `0014U`（`HALF_EVEN`・サーバー桁数検証なし）を通過した値が `0013U`（`HALF_UP`・4桁・1〜9999）でエラー・値ズレを起こすため優先化。
- **重大補足**
  - `MCM0012U` **🔴4**（IDOR）: `saveAll`（`Mcm0012uService.java:1147, 1156`）は `form.getPlantId()` 基準で `keiyakuIds` を取得するため、他プラントの `brandkoseiId` 指定により**他プラント行の改ざん＋契約中保護（`keepContractFlags`）バイパス**が同時に成立する。
  - `MCM0012U` **🔴5**（`JOTAI = '2'`）: **完全な確定バグ**。VB 全3箇所（`L116, 519, 540`）が `MCM_UK_KEIYAKUTableAdapter`（`IN (2, 4)`）を使用。
  - `MCM0012U` **🔴1・🟠13**: `doPlantDelete`/`deleteRow`/`doAddEquipment` には `DataIntegrityViolationException` の catch がなく生 `e.getMessage()` 露出経路に入る。また `POST /mcm0012u/deleteRow` は現行 `index.html` から未使用（直POST到達可）。
  - `MCM0012U` **🔴6**: 列挙13列中 `SUPPORT_ID`・`BRANDSYOSAI_NK` は `NOT NULL`＋必須検証済。通常送信で `""` が保存される実害対象は **NULL 許容11列**。
  - `MCM0013U` **#5**: `selectedKikikoseiId` 限定は「非選択構成の既存不正行で止めない」ための意図的対応。修正時は **`new`/`modified` 行のみ全構成対象で検証** すべき。
  - `MCM0013U` **#6**: `controllerFlg` の `"2"` 保存・`"abc"`/`""` による `NumberFormatException`→500 は `ctrl == false` の構成パターンのみ成立。
- **降格・`④直さない` 化**
  - `MCM0021U` **#2**（🔴→`③要判断`）: `MenuEntryResetInterceptor` に加え `GET /menu` の `clearMcmSession` でも消去されるが、`#264` 維持の意図的選定と明記あり（通番985との仕様判断）。
  - `MCM0021U` **#3**（🔴→`②`）: `application.yml:44-45` が `spring.session.store-type: none`。
  - `MCM0021U` **#4**（🔴→`②`）: `replace()` はロック＋`SERIALIZABLE` で DB 破損防御済（主リスクは `setSaki()` L466 競合 NPE 等）。
  - `MCM0021U` **#6** / `MCM0013U` **#4**（🔴→`②`）: `HYOJIJUN` の NULL 並び順差異のみ（実DBの NULL 件数未確認）。
  - `MCM0021U` **#8**（🔴→`②`）: 本画面は `WHERE PLANT_ID = ?` 経由のため通常非発生（JPA 共通負債）。
  - `MCM0021U` **#9**（🟠→`③要判断`）: 更新系3経路と UI は既に DB 直参照 fail-closed。残経路は本番権限登録有無依存。
  - `MCM0021U` **#20**（`④直さない`）: POST 後は `location.replace` / PRG で URL が `?wk=...` に遷移するため、指摘の F5 消失シナリオは非成立。
- **行番号・前提の訂正**
  - `MCM0021U` **#1**: `Mcm0021uDataSet.xsd:105,109 / :143,147` → 正しくは **`:202,206` / `:270,274`**。
  - `MCM0021U` **#22**: `Mcm0021uDataSet.xsd:300-302` → 正しくは **`:990-992`**。
  - `MCM0021U` **#23**: `Mcm0021uRepository.java:440` で既に `rs.getInt("DATA_MAX")` 変換済。
  - `MCM0012U` **🟠10**: `Mcm0013uController.index()` は `nonyusakiId` を受け取らないため、500 は `mcm0012uUrl` 側で発生。
  - `MCM0012U` **🟠11**: `Mcm0012uController.java:129` に加え `renderIndex` の **L569** にも同一判定あり。
  - `MCM0013U` **#20**: `spring.jpa.hibernate.ddl-auto` は未確認ではなく `application.yml:20` で **`none`**。また `BRANDKOSEI_ID` は VB `Mcm0013uScreen.Designer.vb:298` で `Required = True`。

---

## 3. ① 直す（優先）— 計17件（一覧）

| # | 画面 | 元ID | 内容・要点 |
|---:|---|---|---|
| 1 | `MCM0021U` | #1 | `findMotoByPlantId`/`findSakiByPlantId` の `MAE.PLANT_ID = ?` 欠落 |
| 2 | `MCM0021U` | #5 | `@InitBinder` 未定義（100,000拡張）＋ `MSG_0100E` にクライアント値使用 |
| 3 | `MCM0021U` | #7 | `GlobalExceptionHandler.java:137` 生 `ex.getMessage()` 露出（※3画面共通） |
| 4 | `MCM0012U` | 🔴1 | 生 `e.getMessage()` 返却（`Mcm0012uController.java:210, 253, 311, 370`） |
| 5 | `MCM0012U` | 🔴2 | `@InitBinder` 未定義（`plantId`/`nonyusakiId`/`updateMode`/`brandkoseiId`/配列） |
| 6 | `MCM0012U` | 🔴3 | fail-open `hasFunctionUpdateAuthority` ＆ `GET /mcm0012u/deletable` 無認可 |
| 7 | `MCM0012U` | 🔴4 | `brandkoseiId` 所属プラント未照合（他プラント改ざん＋契約保護バイパス） |
| 8 | `MCM0012U` | 🔴5 | 契約保護条件誤り（`UKA.JOTAI = '2'` → **`IN (2, 4)`**） |
| 9 | `MCM0012U` | 🔴6 | `emptyToNull` 未適用（NULL 許容11列に `""` 保存） |
| 10 | `MCM0012U` | 🟠9 | `MCM0012U_SUBMIT_TOKENS` が `?menu=1` で全タブ消去され二重送信防止無効化 |
| 11 | `MCM0013U` | #1 | `Mcm0013uController.java:310` 生 `e.getMessage()` 露出・`List.of(null)` NPE |
| 12 | `MCM0013U` | #2 | `Mcm0013uController.java:311` `DataAccessException` 無ログ握り潰し・排他誤認 |
| 13 | `MCM0013U` | #3 | fail-open `hasFunctionUpdateAuthority` 依存（`:222, 275, 292, 346, 383`） |
| 14 | `MCM0013U` | #5 | `validateWorking` 非選択構成の編集行（`new`/`modified`）検証スキップ |
| 15 | `MCM0013U` | #6 | `koseiRows[*].controllerFlg` 許可値未検証（`ctrl==false` 時に `"2"`/`"abc"`/`""`） |
| 16 | `MCM0013U` | #7 | `KikikoseiRepository.java:146` `findMaxKikikoseiIdWithLock()` の `HOLDLOCK` 欠落 |
| 17 | `MCM0013U` | #12 | `MCM0014U` ⇄ `MCM0013U` の `SET_NM` 丸め・桁数不整合（`HALF_EVEN` vs `HALF_UP`） |

---

## 4. `MCM0021U`（プラント付替え）全23件 検証・仕分け表

| # | 元区分 | 項目（要約） | 判定 | 仕分け | 根拠・補正・補足 |
|---:|---|---|---|---|---|
| 1 | 🔴 | `findMotoByPlantId`/`findSakiByPlantId` の `MAE.PLANT_ID = ?` 欠落 | `⚠️ 一部相違・補足` | `①直す(優先)` | Java `Mcm0021uRepository.java:292,298,331,337` で欠落。不整合行混入時に `Mcm0021uService.java:386,397` で恒久 `CONFLICT`。**XSD訂正**: `Mcm0021uDataSet.xsd:202,206`（MOTO）・`:270,274`（SAKI）。 |
| 2 | 🔴 | `SESSION_WORKS = "mcm0021u_search"` が `?menu=1` で全タブ消去 | `⚠️ 一部相違・補足` | `③要判断` | `MenuEntryResetInterceptor.java:54` だけでなく `GET /menu` の `BaseController.clearMcmSession()`（`MenuController.java:52` / `BaseController.java:287`）でも消去。`L71-72` に `#264` 維持の意図記載あり。通番985との仕様判断。 |
| 3 | 🔴 | セッション格納9クラスが `Serializable` 未実装 | `✅ 事実` | `②直す(あとで)` | 9クラスすべて未実装。`application.yml:44-45` は `spring.session.store-type: none`。 |
| 4 | 🔴 | `replace()`・`clearCompleted()` 以外が `synchronized (session)` 欠落 | `✅ 事実` | `②直す(あとで)` | `setSaki()` L466 等で `w.search` 競合 NPE 懸念。DB 更新自体は `replace()` ロック＋`SERIALIZABLE` で保護済。 |
| 5 | 🔴 | `@InitBinder` 未定義（100,000拡張）＋ `MSG_0100E` にクライアント値使用 | `✅ 事実` | `①直す(優先)` | `Mcm0021uController` に `@InitBinder` なし。`Mcm0021uService.java:416` で送信値 `row.getBrandsyosaiNk()` 使用。`plantId` 系は `w` 採用・XSS 非成立。 |
| 6 | 🔴 | `ORDER BY ... MAD.HYOJIJUN ASC` の NULL 順逆転 | `✅ 事実` | `②直す(あとで)` | `Mcm0021uRepository.java:235,303,342`、`tbl_004.sql:24` `NULL` 許容。実DB NULL 件数未確認。 |
| 7 | 🔴 | `GlobalExceptionHandler` が生 `ex.getMessage()` を `errorDetail` 露出 | `✅ 事実` | `①直す(優先)` | `GlobalExceptionHandler.java:137` → `templates/error/500.html:23`（共通課題）。 |
| 8 | 🔴 | `KikikoseiEntity` 複合 `@IdClass` vs DDL 単一 PK | `✅ 事実` | `②直す(あとで)` | `KikikoseiEntity.java:18-27` vs `tbl_005.sql:16,35`。本画面は `WHERE PLANT_ID = ?` 経由のため潜在不具合。 |
| 9 | 🟠 | 参照系・補助エンドポイントの fail-open 経路 | `✅ 事実` | `③要判断` | 更新系3経路と UI は既に DB 直参照 fail-closed。残経路は `ScreenAuthorityRegistry.java:77-83` 依存で本番 `MCM_MO_KENGENKOSEI` 登録有無次第。 |
| 10 | 🟠 | AJAX（`/kiki`, `/checkKeiyaku`）への権限エラーが `redirect:/menu` | `✅ 事実` | `②直す(あとで)` | `ScreenAuthorityInterceptor.java:120` → `GlobalExceptionHandler.java:89-94`。フロントは fail-closed / 空表示。 |
| 11 | 🟠 | 独自 `isEmpty()` 重複・`SearchSqlUtils.isBlankVb()` 未使用 | `✅ 事実` | `②直す(あとで)` | `Controller:800-807`・`Repository:527-534` が `\u200B`/`\uFEFF` を非空白扱い。検索値自体は非トリム。 |
| 12 | 🟠 | 一部付替え `INSERT` で `emptyToNull` 未適用 | `✅ 事実` | `②直す(あとで)` | `Mcm0021uService.java:453-476`。`nounyuKbn`/`mukoFlg` は明示 `null` 化済。防御的修正。 |
| 13 | 🟠 | `sourceFingerprint` が付替え先 `MCM_MA_PLANT` 等を対象外 | `✅ 事実` | `②直す(あとで)` | 元プラント3テーブル全列比較は強固。孤立 `BRAND_KOSEI` 時の付替え先存在確認なし。 |
| 14 | 🟡 | `mcm-notifications.js:112` の全角 `”` vs `CPMessage.xml:123` の半角 `"` | `✅ 事実` | `②直す(あとで)` | `index.html:1191-1200` の `MutationObserver` で上書き回避済。 |
| 15 | 🟡 | `MSG_TARGET_CHANGED` が `mcm-notifications.js` 未登録 | `✅ 事実` | `②直す(あとで)` | `Mcm0021uConstants.java:197`（および `Controller:606` 再取得失敗 `infoMessage` も未登録）。 |
| 16 | 🟡 | `setSaki` `plantId=0` 時の `MSG_0046E` vs `MSG_0124E` | `✅ 事実` | `②直す(あとで)` | `Mcm0021uScreen.vb:186-188` vs `Mcm0021uController.java:460-463`。 |
| 17 | 🟡 | 未使用 `KikikotaikanriRepository` メソッドの `MCM.` 欠落 | `✅ 事実` | `②直す(あとで)` | `KikikotaikanriRepository.java:120,144`（参照0件だが誤用防止対象）。 |
| 18 | 🟡 | `KikimeisaiEntity` `length=30` vs DDL `VARCHAR2(50)` | `✅ 事実` | `④直さない` | `application.yml:20` が `ddl-auto: none` のため実害なし。 |
| 19 | 🟡 | `findAuthorityDivision` `loginId == null` 時戻り値 `INSPECTION` | `✅ 事実` | `②直す(あとで)` | 現状 `UPDATE.equals(...)` 判定のみで無害だが整理候補。 |
| 20 | 🟡 | `?plantId=...` のまま F5 で付替え先消失／存在しない ID で空表示 | `⚠️ 一部相違・補足` | `④直さない` | POST 後は `mcm0021u.js:200-203`（`location.replace`）や PRG で URL が `?wk=...` に遷移するため **F5 消失は非成立**。空表示は `#298` 仕様。 |
| 21 | 🟡 | 未使用定数 `MSG_NO_PLANT_SELECTED`・`MAX_WORKS=10` 無言破棄 | `✅ 事実` | `④直さない` | 参照0件で無害、`MAX_WORKS=10` は妥当な上限制御。 |
| 22 | 🟡 | `findBrandKoseiForCombo` への `ORDER BY BRANDSYOSAI_NK ASC` 追加 | `⚠️ 一部相違・補足` | `④直さない` | 改善差分（`NOT NULL` 列）。**XSD訂正**: `Mcm0021uDataSet.xsd:990-992`。 |
| 23 | 🟡 | `DATA_MAX`（`COUNT(*)`）の `intValue()` 変換 | `⚠️ 一部相違・補足` | `④直さない` | 手前の `Mcm0021uRepository.java:440` ですでに `rs.getInt("DATA_MAX")` 変換済。実害非現実的。 |

---

## 5. `MCM0012U`（プラントマスタ）全20件 検証・仕分け表

| ID | 監査項目（要約） | 判定 | 仕分け | 根拠・補正・補足 |
|---|---|---|---|---|
| **🔴1** | 生の `e.getMessage()` 返却（`R-SEC-04`） | `⚠️ 一部相違・補足` | `①直す(優先)` | `Controller:210, 253, 311, 370` および `GlobalExceptionHandler:137` 露出を確認。`POST /deleteRow`（L311）は現行 `index.html` 未使用（直POST可）。`doPlantDelete`/`doAddEquipment` は `DataIntegrityViolationException` 未捕捉で生露出経路に入る。 |
| **🔴2** | `@InitBinder` 未定義による Mass Assignment・過大配列 | `⚠️ 一部相違・補足` | `①直す(優先)` | `plantId`/`nonyusakiId`（顧客付替え可）/`updateMode`/`brandkoseiId`/`brandKoseiRows[99999]` に実害。`createdDt/By`・`lastupdateDt/By` は DB 書込未使用（再表示偽装のみ）、`rowChanged=false`/`headerChanged=false` は更新・排他スキップ。 |
| **🔴3** | 認可 fail-open ＆ `GET /deletable` 無認可 | `✅ 事実` | `①直す(優先)` | `Controller:154, 288, 325` → `BaseController:193-202` fail-open。`GET /deletable`（L263-278）は無認可。`ScreenAuthorityRegistry` 未登録。 |
| **🔴4** | `brandkoseiId` 所属プラント照合欠落（IDOR） | `⚠️ 一部相違・補足` | `①直す(優先)` | `Controller:263, 285`、`Service:1039-1046, 1123, 1152, 1551`。`saveAll`（L1147, 1156）が `form.getPlantId()` 基準のため**他プラント行の契約保護もバイパス可能**。 |
| **🔴5** | 契約保護条件 `JOTAI = '2'` 誤り（VB乖離） | `✅ 事実` | `①直す(優先)` | **確定バグ**。VB 全3箇所（L116, 519, 540）が `MCM_UK_KEIYAKUTableAdapter`（`XSD:1497` / `Designer:15412`＝**`UKA.JOTAI IN (2, 4)`**）。`BrandKoseiRepository:64-79` は未使用アダプタ（`= '2'`）に誤変更。 |
| **🔴6** | 空文字 `""` が `NULL` へ変換されない（`R-DB-01`） | `⚠️ 一部相違・補足` | `①直す(優先)` | `Service:1216-1232, 1239-1260` に `emptyToNull` なし。13列中 `SUPPORT_ID`・`BRANDSYOSAI_NK` は `NOT NULL`＋必須検証済のため実害対象は **NULL 許容11列**。 |
| **🔴7** | 楽観排他・削除前チェックの不整合 | `✅ 事実` | `③要判断` | `LASTUPDATE_DT` 単一列比較、型未指定 NULL バインド、`@Transactional` 外の削除前チェック、`MAX+1` ロックなし、`SUPPORT_ID` 一意制約なし。DB・運用方針判断が必要。 |
| **🟠8** | `ORDER BY HYOJIJUN` の NULL 並び順 | `✅ 事実` | `②直す(あとで)` | `BrandKoseiRepository.java:24`、`tbl_004.sql:24` `NULL` 許容。 |
| **🟠9** | 二重送信トークンのセッションキー衝突 | `✅ 事実` | `①直す(優先)` | `MCM0012U_SUBMIT_TOKENS`（L379）が `?menu=1` で全タブ消去され `runOnce()`（L450-452）が素通り。 |
| **🟠10** | `nonyusakiId == null` URL生成・`safeReturnUrl`・`0010U` | `⚠️ 一部相違・補足` | `②直す(あとで)` | `Mcm0013uController.index()` は `nonyusakiId` を受け取らないため、500 は **`mcm0012uUrl` 側**（`addEquipment` 戻り等）で発生。 |
| **🟠11** | `AUTHORITY_DIVISION_NONE` 活性・`loginId == null` | `⚠️ 一部相違・補足` | `②直す(あとで)` | `Controller:129` に加え `renderIndex` の **L569** にも同一判定あり。 |
| **🟠12** | 数値入力チェック整合性（金額18桁 vs 28桁、`DREMOS_NM`） | `⚠️ 一部相違・補足` | `③要判断` | `CPValidate.xml:34` は `length="4" min="0" max="9999"`。実DB列型・丸め挙動次第で判断。 |
| **🟠13** | `DataIntegrityViolationException` の誤案内 | `⚠️ 一部相違・補足` | `②直す(あとで)` | `Controller:201-206` 一律文言に加え、`doPlantDelete`/`deleteRow`/`doAddEquipment` は未捕捉で生 `e.getMessage()` 露出。 |
| **🟠14** | メッセージ `CPMessage.xml` 不一致・フロー差異（5点） | `⚠️ 一部相違・補足` | `③要判断` | 5点すべて確認済（L303「行を削除しました」は現行 UI 未使用）。仕様/UX 判断事項。 |
| **🟡1** | `Mcm0012uService.java:610` `nm.trim()` | `✅ 事実` | `②直す(あとで)` | 既存の `netTrim`（L571）へ置換可能。 |
| **🟡2** | `Mcm0012uForm.java:24, 40, 42` 未使用 `@Size(max=50)` | `✅ 事実` | `④直さない` | `@Valid` なし、サーバー側は `sjisByteLength` 検証済。 |
| **🟡3** | `index.html:369, 442` 備考 `maxlength="4000"` | `✅ 事実` | `④直さない` | Shift_JIS 4000バイトは4000文字以下のため正常入力を拒否しない。 |
| **🟡4** | `addEquipment` 二重送信2回目が 0012U に留まる | `✅ 事実` | `②直す(あとで)` | `runOnce`（L454-463）が Flash 属性を復元しない（DB二重登録は防止済）。 |
| **🟡5** | 未使用引数 `now` ／ 旧CSSコメント残存 | `✅ 事実` | `④直さない` | 実害なし。 |
| **🟡6** | VB既存不具合・仕様差3点 | `✅ 事実` | `④直さない` | `L463`（`.Text = False`）・`L280-296`（到達不能）・`L141-143`（コメント矛盾）。再現不要。 |

---

## 6. `MCM0013U`（納入機器マスタ・`MCM0014U` 連携含む）全21件 検証・仕分け表

| # | 元区分 | 項目（要約） | 判定 | 仕分け | 根拠・補正・補足 |
|---:|---|---|---|---|---|
| 1 | 🔴 | 生 `e.getMessage()` 露出・`List.of(null)` NPE・AJAX 302 | `✅ 事実` | `①直す(優先)` | `Mcm0013uController.java:310`、`GlobalExceptionHandler.java:90-94, 137` を実確認。 |
| 2 | 🔴 | `DataAccessException` の無ログ握り潰しと排他エラー誤認 | `✅ 事実` | `①直す(優先)` | `Mcm0013uController.java:311`。接続障害・制約違反等がすべて `FWM_0009E` 扱い。 |
| 3 | 🔴 | fail-open `hasFunctionUpdateAuthority` 依存 | `✅ 事実` | `①直す(優先)` | `Controller:222, 275, 292, 346, 383` → `BaseController:193-202`。`ScreenAuthorityRegistry` 未登録。 |
| 4 | 🔴 | NULL許容列 `MCM_MA_BRAND_KOSEI.HYOJIJUN` の `ORDER BY` | `✅ 事実` | `②直す(あとで)` | `Service:319`（未使用 `L245`）、`tbl_004.sql:24` `NULL` 許容。コンボ順のみのため **②に降格**。 |
| 5 | 🔴 | `validateWorking` が `selectedKikikoseiId` の個体行しか検証しない | `⚠️ 一部相違・補足` | `①直す(優先)` | L700-702 で既存未変更行を止めない意図だが、`merge()`/`saveWorking()` は非選択構成の編集行も保存するため、`new`/`modified` 行・改ざんPOSTが500/DBエラーに抜ける。 |
| 6 | 🔴 | `koseiRows[*].controllerFlg` 許可値未検証 | `⚠️ 一部相違・補足` | `①直す(優先)` | `ctrl == false` の場合に `"2"` 保存、`"abc"`/`""` で `NumberFormatException`→500。 |
| 7 | 🔴 | `findMaxKikikoseiIdWithLock()` の `HOLDLOCK` 欠落 | `⚠️ 一部相違・補足` | `①直す(優先)` | `KikikoseiRepository.java:146` は `WITH (UPDLOCK)` のみ（L819 コメント矛盾）。主リスクは空テーブル時（`MAX=0`）・レンジ／ファントム。 |
| 8 | 🟠 | `goTo`/`acceptFrom`/`returnFromMcm0014u` の権限・状態チェック不足 | `⚠️ 一部相違・補足` | `③要判断` | `&setNm=null` は `Mcm0014uController.index()`（L51）が `wk14` のみ読むため無害。セッション書換えは `MCM0013U=参照`+`MCM0014U=作成` 構成時のみ成立。 |
| 9 | 🟠 | `returnTo0012Url` 境界検証不足・上書き・`0010U` 未許可 | `✅ 事実` | `②直す(あとで)` | `Controller:92, 124, 493`、`Mcm0010uController:382`。既定戻り先が `/mcm0010u` のため通常実害なし。 |
| 10 | 🟠 | `api/meisai`・`api/kotaikanri` の `synchronized(s)` 欠落・`wk` 省略 | `⚠️ 一部相違・補足` | `②直す(あとで)` | `src/main` 内で**内部呼出0件**（直GETのみ到達可）。廃止または修正候補。 |
| 11 | 🟠 | コミット後 `loadForm()` 失敗時に完了メッセージのみ表示 | `✅ 事実` | `②直す(あとで)` | `Controller:314, 320-328`。再表示失敗警告なし。 |
| 12 | 🟠 | `MCM0014U` 連携時の小数 `SET_NM` 検証・丸め方式不整合 | `⚠️ 一部相違・補足` | `①直す(優先)` | `0014U`（`HALF_EVEN`・サーバー桁数検証なし、blur時のみ）vs `0013U`（`HALF_UP`・4桁・1〜9999）。実害あるため **①に昇格**。 |
| 13 | 🟠 | 連携先 `MCM0014U` の備考桁数チェックが UTF-16 `.length()` | `⚠️ 一部相違・補足` | `③要判断` | `Mcm0014uController.java:210` は `#253` の意図的文字数変更だが `R-IO-01`/`Mcm0013uService:770` と矛盾。実DB `BIKO` 型（`VARCHAR` vs `NVARCHAR`）確認要。 |
| 14 | 🟠 | 楽観排他が `LASTUPDATE_DT` 単一列のみ | `✅ 事実` | `③要判断` | 双方 NULL 開始の同時画面更新は原子更新で2人目拒否済。バッチ未更新変更の検知方針判断。 |
| 15 | 🟠 | 削除チェック時の `INNER JOIN` 混入と DI 迂回 | `✅ 事実` | `②直す(あとで)` | 事前 `/validate` のみ孤立明細見逃し（`saveWorking` L856 で捕捉）。`new Mcm0014uService(jdbc)` は実害なし。 |
| 16 | 🟡 | `messages_mcm0013u.properties` 参照0件・`CPMessage.xml` 乖離 | `✅ 事実` | `②直す(あとで)` | 実使用の `Mcm0013uConstants.java` は一致。未使用ファイル整理対象。 |
| 17 | 🟡 | `index.html:248` の `colspan="12"`（`<th>`は13列） | `✅ 事実` | `②直す(あとで)` | 軽微な表示差異。 |
| 18 | 🟡 | `Shift_JIS` 使用・`mcm0013u.js` サロゲートペア1バイト計上 | `✅ 事実` | `②直す(あとで)` | `MS932` 非使用による機種依存文字境界ズレ。 |
| 19 | 🟡 | デッドコード・不要パラメータ・過剰複製 | `✅ 事実` | `④直さない` | すべて実確認（追加で `Service:807` `numKey` も未使用）。実害なし。 |
| 20 | 🟡 | Entity 長 `length=30` vs DDL `50` / `brandkoseiId` 必須 vs DDL NULL | `⚠️ 一部相違・補足` | `③要判断` | `ddl-auto: none`（`application.yml:20`）確認済。`BRANDKOSEI_ID` は VB `Designer:298` で `Required = True`。実DB NULL 件数次第で判断。 |
| 21 | 🟡 | 同一 `KIKIKOSEI_ID` 内 `ATSUKAIKIKI_ID` 重複時の挙動差 | `✅ 事実` | `④直さない` | `MIN(mf.KIKIMEISAI_ID)` 集約は `ORA-01427` 回避の意図的防御改善。 |

---

## 7. 依然 `未確認` の DB・実行時事実（別PC・検証DBで確認推奨）

1. **SQL Server 実DDL・列型・実長・制約**: `MCM_MA_PLANT`（`SUPPORT_ID` 一意性含む）、`MCM_MA_BRAND_KOSEI`（金額3列 `DECIMAL(18,0)` か、`DREMOS_NM` 小数入力時挙動）、`MCM_MA_KIKIMEISAI.BIKO`（**`VARCHAR(4000)` か `NVARCHAR(4000)` か**）、`MCM_TK_KIKAN`/`MCM_UK_KIKAN.SYURYO_DT`、`CREATED_BY`/`LASTUPDATE_BY`、`MUKO_FLG` 有無。
2. **Oracle `TRG_MCM_MA_PLANT`（`FUN_NEC_CONV` 機種依存文字変換）の SQL Server 移行有無**。
3. **SQL Server 既定照合順序**、`CHARINDEX(UPPER(?), UPPER(...) COLLATE Japanese_BIN2)` の評価挙動、`GROUP BY TANI` の区別挙動。
4. **実データ件数**: `""` 混在、`MAD.HYOJIJUN IS NULL`、`LASTUPDATE_DT IS NULL`、`MAG.BRANDKOSEI_ID IS NULL`、`MAE.PLANT_ID != MAD.PLANT_ID`、`MCM_MA_KIKIKOSEI.PLANT_ID IS NULL`、孤立 `MCM_MA_KIKIMEISAI`、非選択構成の既存不正値。
5. **本番 `MCM_MO_KENGENKOSEI` の登録状況**: `MCM0021U`/`0012U`/`0013U` の欠落有無、`MCM0013U=参照` かつ `MCM0014U=作成` の許容有無。
6. **実行時挙動**: `mssql-jdbc` での型未指定 `null` `LocalDateTime` バインド、外部バッチによる `LASTUPDATE_DT` 更新有無、`SERIALIZABLE` 同時付替え／空テーブル同時採番時のデッドロック、Tomcat セッション永続化設定。
