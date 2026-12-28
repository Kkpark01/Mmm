# マスタ更新系3画面（MCM0021U / MCM0012U / MCM0013U）VB vs Java 差分・規約監査レポート

- **調査日**: 2026/12/26
- **調査方式**: 3つの独立した調査サブエージェント（`research`）が旧VBソース・Oracle DDL・`CPMessage.xml`・`migration-rules.md`・現行 `mcm-web` ソースを直接照合
- **対象**:
  - **`MCM0021U`（プラント付替え）**
  - **`MCM0012U`（プラントマスタ）**
  - **`MCM0013U`（納入機器マスタ）**（※連携先 `MCM0014U` の整合点も含む）
- **注意**: 本レポートは **独立ファクトチェック前・4分類仕分け前** の監査結果です。SQL Server 実DBの型・照合順序・NULL実データ件数・トリガー移行有無は静的解析では確定できないため「未確認」と記載しています。

---

## 1. 全体サマリ（全64件）

| 画面 | 画面名 | VB文字コード | 🔴 業務・セキュリティ・データ整合性 | 🟠 入力チェック・権限・制御 | 🟡 UI・操作性・軽微 | 合計 |
|---|---|---|---:|---:|---:|---:|
| **`MCM0021U`** | プラント付替え | UTF-8 BOM（`.resx`除く） | 8 | 5 | 10 | **23** |
| **`MCM0012U`** | プラントマスタ | UTF-8 BOM | 7 | 7 | 6 | **20** |
| **`MCM0013U`** | 納入機器マスタ（+`0014U`連携） | UTF-8 BOM | 7 | 8 | 6 | **21** |
| **合計** | — | — | **22** | **20** | **22** | **64** |

### 特に重大な検出事項（抜粋）
1. **`MCM0012U` 契約保護条件の誤り**（`BrandKoseiRepository.java:64-79`）: 実VB `MCM_UK_KEIYAKUTableAdapter` は **`UKA.JOTAI IN (2, 4)`** だが、Java は未使用アダプタ由来の `UKA.JOTAI = '2'` に変更されており、**解約済（`4`）契約に紐づく行の ReadOnly 保護が外れている**。
2. **`MCM0012U` クロスプラント IDOR / `@InitBinder` 未定義 / `/deletable` 無認可**: `brandkoseiId` の所属プラント検証がなく、`@InitBinder` 未定義により `plantId`・`nonyusakiId`・`rowChanged` 等が Mass Assignment 可能。
3. **`MCM0021U` 結合・抽出条件 `MAE.PLANT_ID = ?` 欠落**（`Mcm0021uRepository.java:288-303, 327-342`）: `MAD.PLANT_ID` と `MAE.PLANT_ID` が食い違う不整合データが存在すると一覧混入・付替え時恒久 `CONFLICT` となる。
4. **`MCM0021U` セッション管理不備**: `SESSION_WORKS = "mcm0021u_search"` が `MenuEntryResetInterceptor` で全タブ消去される／`Works`・`Form`・`Dto` 全般が `Serializable` 未実装／`replace()`・`clearCompleted()` 以外が `synchronized (session)` 欠落。
5. **`MCM0013U` `DataAccessException` の無ログ握り潰しと `e.getMessage()` 露出・NPE**（`Mcm0013uController.java:310-311`）: 接続障害や制約違反をログなしで排他エラー（`FWM_0009E`）として誤通知し、`IllegalStateException` は生メッセージ返却（`null` 時は `List.of(null)` で NPE）。
6. **`MCM0013U` ⇄ `MCM0014U` 連携の `SET_NM` 丸め・備考桁数不整合**: `MCM0014U` は `HALF_EVEN`＋桁数検証なし＋UTF-16 `.length()`、`MCM0013U` は `HALF_UP`＋4桁チェック＋バイト長。
7. **`MCM0013U` `findMaxKikikoseiIdWithLock()` の `HOLDLOCK` 欠落**（`KikikoseiRepository.java:146`）＋ **`controllerFlg` 未検証**＋**非選択行の検証スキップ**。
8. **3画面共通の横断課題**: `GlobalExceptionHandler.java:137` の `errorDetail` 露出・AJAX 302、`BaseController.hasFunctionUpdateAuthority` の fail-open、`MCM_MA_BRAND_KOSEI.HYOJIJUN`（NULL許容、`tbl_004.sql:24`）の `ORDER BY` NULL 順逆転。

---

## 2. `MCM0021U`（プラント付替え）— 23件（🔴8 / 🟠5 / 🟡10）

調査対象 VB: `MCM_作業用\30_APPLICATION\10_MASTER\MCM0021U\`（`.resx` 以外の VB/XML/XSD はすべて **UTF-8 BOM**、`.resx` は BOM なし）  
自動テスト: `src/test` 配下に `*0021*` テストファイルは存在せず（0件）。

### 🔴 業務・セキュリティ・データ整合性（8件）

| # | 規約 / 種別 | 箇所（ファイル:行） | 内容・根拠 |
|---|---|---|---|
| 1 | **VB差分 / データ整合性** | `Mcm0021uRepository.java:288-303` (`findMotoByPlantId`) / `:327-342` (`findSakiByPlantId`) | **結合・抽出条件から `MAE.PLANT_ID = ?` が欠落。** VB は XSD（`Mcm0021uDataSet.xsd:105,109` / `:143,147`）および XML（`Mcm0021u_MCM_MA_KIKIKOSEI_MOTOTableAdapter.xml:41-42` / `..._SAKITableAdapter.xml:39-40`）の双方で `MAB.PLANT_ID = MAE.PLANT_ID AND PLANT_ID = :plantId` を要求しているが、Java は `INNER JOIN MCM.MCM_MA_PLANT MAB ON MAB.PLANT_ID = MAD.PLANT_ID ... WHERE MAB.PLANT_ID = ?` のみ。`MAG.BRANDKOSEI_ID` がプラントAを指し `MAE.PLANT_ID` がプラントB（または `NULL`）の不整合データが存在すると、Java ではプラントAの一覧に混入し、付替え時に `findByPlantIdOrderByHyojijunAsc(plantIdMoto)`（`Mcm0021uService.java:386`）で見つからず恒久的に `CONFLICT` となる。 |
| 2 | **R-WEB-02 / 複数タブ破壊** | `Mcm0021uController.java:74` (`SESSION_WORKS = "mcm0021u_search"`) / `MenuEntryResetInterceptor.java:54` | セッションキー名に画面ID `"mcm0021u"` を連続文字列のまま含めているため、**別タブでメニューから `/mcm0021u?menu=1` を開いた瞬間に全タブ分の `Works` マップが削除される**（`MenuEntryResetInterceptor` の `contains(screenId)`）。※コードコメント（L71-72）では `clearMcmSession` によるクリア（#264）を維持するための意図的選定と記載されているが、作業中タブの付替え元・先・検索状態が消失し `MSG_0047E` または `/checkKeiyaku` の `409` になる。 |
| 3 | **R-WEB-04 / セッション直列化** | `Mcm0021uController.java:79,105,142` / `Mcm0021uService.java:341` / `Mcm0021uForm.java:15,84` / `Mcm0021u*Dto.java` | セッションに格納される `Works`, `Work`, `SearchState`, `SourceState`, `Mcm0021uForm`, `MotoRowForm`, `Mcm0021uNonyusakiDto`, `Mcm0021uMotoRowDto`, `Mcm0021uSakiRowDto` の**いずれも `implements Serializable` を実装していない**。セッション永続化・レプリケーション・再起動復元で `NotSerializableException` となる。 |
| 4 | **R-WEB-04 / 競合・排他** | `Mcm0021uController.java:249-291,309-357,380-426,440-493,641-668,719-722,758-790` | `synchronized (session)` を取得しているのは `replace()`（L510）と `clearCompleted()`（L615）のみ。`index()`, `search()`, `setMoto()`, `setSaki()`, `checkKeiyaku()`, `kiki()`, および `addSessionDataToModel()` 内の `w.sakiRows = service.findSakiByPlantId(...)`（L721）は **`synchronized (session)` なしで可変の `Work` フィールドを読み書き**しており、同一 `wk` への同時操作（連打・Ajax並行）で状態不整合が起き得る。 |
| 5 | **R-SEC-02 / Mass Assignment・DoS** | `Mcm0021uController.java`（`@InitBinder` 未定義） / `BaseController.java:312,318-322` / `Mcm0021uService.java:416` | `Mcm0021uController` に `@InitBinder`（`setAllowedFields`）がなく、基底の `AUTO_GROW_COLLECTION_LIMIT = 100000` を継承。①`POST /search`・`POST /replace` で `motoRows[99999].*` 等を送ることで大量オブジェクト生成（メモリ圧迫）が可能。②`Mcm0021uService.java:416` の `MSG_0100E` 引数 `row.getBrandsyosaiNk()` に**クライアント送信値**を使用している（`liveRows` 由来の値を使うべき）。※`plantIdMoto`/`plantIdSaki` はサーバー保持値 `w.plantIdMoto`/`w.plantIdSaki` を採用しており改ざん不可。`th:text`/`textContent` のため XSS は非成立。 |
| 6 | **R-DB-02 / ソート順不整合** | `Mcm0021uRepository.java:235,303,342` (`ORDER BY ... MAD.HYOJIJUN ASC`) | DDL検証の結果、`tbl_004.sql:24` で **`MCM_MA_BRAND_KOSEI.HYOJIJUN` は `NUMBER(6) NULL`（NULL許容）**。Oracle は `ASC = NULLS LAST` だが SQL Server は `ASC = NULLS FIRST` となり並び順が逆転する。`CASE WHEN MAD.HYOJIJUN IS NULL THEN 1 ELSE 0 END ASC, MAD.HYOJIJUN ASC` が必要。 |
| 7 | **R-SEC-04 / 例外詳細露出（共通）** | `GlobalExceptionHandler.java:137` / `templates/error/500.html:23` | `handleGeneral` が生の `ex.getMessage()` を `errorDetail` として `error/500.html` に直接出力している。 |
| 8 | **R-DB-05（関連） / JPA Entity PK 不整合** | `KikikoseiEntity.java:18-27` vs `tbl_005.sql:16,35` | Oracle DDL は `PRIMARY KEY( KIKIKOSEI_ID )` のみで `PLANT_ID` は **NULL許容** だが、`KikikoseiEntity` は `@IdClass` で `plantId` と `kikikoseiId` の両方を `@Id` に指定している。`PLANT_ID IS NULL` の行を JPA 経由で扱うと例外要因となる（本画面の `executeReplace` は `WHERE PLANT_ID = ?` 経由のため通常非発生だが潜在不具合）。 |

### 🟠 入力チェック・権限・制御（5件）

| # | 規約 / 種別 | 箇所（ファイル:行） | 内容・根拠 |
|---|---|---|---|
| 9 | **R-SEC-01 / 認可 fail-open 経路** | `Mcm0021uController.java:248,308,611,639,756` / `ScreenAuthorityRegistry.java:77-83` / `ScreenAuthorityInterceptor.java:90-96` | `setMoto` (L389)・`setSaki` (L453)・`replace` (L519) は `service.findAuthorityDivision()`（DB直参照・fail-closed）で検証しているが、`index`, `search`, `clearCompleted`, `checkKeiyaku`, `kiki` にはコントローラ内の `canUpdate()` が無く、`ScreenAuthorityInterceptor` → `ScreenAuthorityRegistry.isInspectionFor()` に依存。`functionAuthorities` に `"MCM0021U"` キーが欠落（かつ `deniedFunctionIds` にも未登録）の場合、**全体権限 `authorityDivision` にフォールバックする fail-open 挙動**となり、VB で `AuthorityIsThrough=False` の検索ボタン・4テキストボックス（`Mcm0021uScreen.Designer.vb:208,222,236,250,300`）が実行可能になり得る。 |
| 10 | **R-SEC-04 / AJAX 権限エラー応答** | `ScreenAuthorityInterceptor.java:120` / `GlobalExceptionHandler.java:89-94` | AJAX エンドポイント（`GET /mcm0021u/kiki`, `POST /mcm0021u/checkKeiyaku`）で `AuthorityException` が発生すると `redirect:/menu`（HTML）が返る。フロント側は JSON 以外を汎用失敗として扱う（`/checkKeiyaku` は fail-closed で `'画面を開き直してください。'`、`/kiki` は空表示）。`X-Requested-With: XMLHttpRequest` 等に対する 403 JSON 応答が未統一。 |
| 11 | **R-IO-01 / 空白判定不整合** | `Mcm0021uController.java:800-807` / `Mcm0021uRepository.java:527-534` / `Mcm0021uController.java:162,223` | 独自実装の `isEmpty()` を重複定義しており、`SearchSqlUtils.isBlankVb()`（`SearchSqlUtils.java:21-37`）を使用していない。`Character.isWhitespace`/`isSpaceChar`/`0x85` では **`\uFEFF`（BOM）・`\u200B`（ゼロ幅スペース）を空白と判定できない**。また `parseId()` (L162) と `firstPlantIfBlank()` (L223) は `.isBlank()`/`.trim()` を使用（数値ID解釈用だが規約違反パターン）。※検索条件値そのものはトリムせず SQL に渡しており、非トリム要件には適合。 |
| 12 | **R-DB-01 / 空文字→NULL** | `Mcm0021uService.java:453-476` | 一部付替え時の新規 `INSERT`（`MCM_MA_KIKIKOSEI` / `MCM_MA_KIKIMEISAI`）で `BeanUtils.copyProperties` 後に `emptyToNull` を通していない。既存DB行に `""` が混在していた場合、`""` のまま複製される。※`detail.nounyuKbn` / `detail.mukoFlg` は VB `INSERT` 列欠落に合わせて明示的に `null` 設定済み（L469, L472）。 |
| 13 | **R-DB-05 / 付替え先・関連マスタ未検証** | `Mcm0021uRepository.java:538-560` (`sourceFingerprint`) / `Mcm0021uService.java:365-384` | `sourceFingerprint` は元プラントの `MCM_MA_KIKIKOSEI`・`MCM_MA_KIKIMEISAI`・`MCM_MA_KIKIKOTAIKANRI` 全列（`NULL` は長さを `-1`、空文字は `0` で区別）を `SERIALIZABLE` トランザクション内でハッシュ比較しており、**`LASTUPDATE_DT`/`LASTUPDATE_BY` 双方 NULL の排他抜けは発生しない**。ただし、`MCM_MA_PLANT`（付替え先の存在）、`MCM_MA_BRAND_KOSEI`・`MCM_MA_ATSUKAIKIKI`・`MCM_MA_KIKIBUNRUI` の変更はフィンガープリント対象外（`findBrandKoseiForCombo` と `findKotaimeisaiVDataMax` はトランザクション内で最新再取得はされる）。Oracle DDL には FK 制約が存在しないため、孤立した `MCM_MA_BRAND_KOSEI` が残存している場合の付替え先プラント存在チェックは無い。 |

### 🟡 UI・操作性・軽微（10件）

| # | 規約 / 種別 | 箇所（ファイル:行） | 内容・根拠 |
|---|---|---|---|
| 14 | **メッセージ / 共通定義不整合** | `mcm-notifications.js:112` vs `CPMessage.xml:123` / `index.html:1191-1200` | `CPMessage.xml:123` の `MSG_0100E` は半角 `"` だが、`mcm-notifications.js:112` は全角 `”`。そのため本画面では `index.html:1191-1200` の `MutationObserver` でタイトルを `'入力エラー'` に上書きする回避実装が入っている。 |
| 15 | **メッセージ / 見出しフォールバック** | `Mcm0021uConstants.java:197` (`MSG_TARGET_CHANGED`) | Web版追加メッセージ `"付替え対象が変更されています。再検索して付替え元を設定し直してください。"` が `mcm-notifications.js` に未登録のため、見出しが既定の `'エラー'` になる。 |
| 16 | **VB差分 / メッセージID** | `Mcm0021uController.java:460-463` vs `Mcm0021uScreen.vb:187` | VB `TsukekaesakiButton_Click` で `plantId = 0` の場合は `MSG_0046E`（`"指定されたデータのプラントIDが見つかりません"`）を出すが、Java は `MSG_0124E`（`MSG_NOT_SEARCHED`）に統合している。 |
| 17 | **未使用・スキーマ欠落** | `KikikotaikanriRepository.java:120,144` | Javadoc に「MCM0021U プラント付替え処理」と記載された `updateBrandkoseiIdAndKikikoseiId` / `updateBrandkoseiId` は現在未使用だが、**SQL に `MCM.` スキーマ接頭辞が欠落**している（`Mcm0021uService` は `Mcm0021uRepository.moveIndividuals` を使用中）。他画面から誤って呼ぶと障害になる。 |
| 18 | **DDL長不一致** | `KikimeisaiEntity.java:55,61` vs `tbl_006.sql:24,26` | Oracle DDL は `CREATED_BY` / `LASTUPDATE_BY` ともに `VARCHAR2(50)` だが、Entity は `length = 30`（JPA からの DDL 自動生成が無効であれば実害なし）。 |
| 19 | **認可戻り値表現** | `Mcm0021uService.java:82-84` | `loginId == null` 時に `AUTHORITY_DIVISION_NONE` ではなく `AUTHORITY_DIVISION_INSPECTION` を返している（`canUpdate` は `UPDATE.equals(...)` なので `false` となり実害なし）。 |
| 20 | **遷移URL再読込・異常ID** | `Mcm0021uController.java:262-271` | `GET /mcm0021u?plantId=...` のまま F5 更新すると毎回新規 `wk` を発行し設定済み付替え先等が消える。また存在しない `plantId` 指定でもエラーにならず空の付替え元が表示される。 |
| 21 | **未使用定数・タブ上限** | `Mcm0021uConstants.java:155` / `Mcm0021uController.java:76,201` | `MSG_NO_PLANT_SELECTED` は未使用。`MAX_WORKS = 10` 超過時は最も古いタブの作業状態が無言で破棄される。 |
| 22 | **SQL ORDER BY 追加** | `Mcm0021uRepository.java:361` | VB `MCM_MA_BRAND_KOSEI_FOR_COMBO`（`Mcm0021uDataSet.xsd:300-302`）には `ORDER BY` がないが、Java は `ORDER BY BRANDSYOSAI_NK ASC` を追加して順序を決定的にしている（改善差分。`BRANDSYOSAI_NK` は `tbl_004.sql:17` で `NOT NULL`）。 |
| 23 | **R-IO-02（軽微）** | `Mcm0021uService.java:414` | `DATA_MAX`（`COUNT(*)`）を `intValue()` 変換している。業務上 `Integer.MAX_VALUE` を超えることは通常ないが規約該当箇所（各種IDは `BigDecimal`）。 |

### 良好・改善確認済み（`MCM0021U`）
- `sourceFingerprint` が全列（`NULL` は長さ `-1`、空文字 `0` で区別）を `SERIALIZABLE` トランザクション内で比較しており、双方 NULL の排他抜けなし。
- 一部付替え時の `SET_NM = SET_NM - :decrementValue`（`Mcm0021uService.java:483`）は、複数ブランド一部移動時に最後の減算のみ残る VB 既存不具合（`Mcm0021uScreen.vb:611-614`）を是正済み。
- `MSG_0001E`/`0002E`/`0047E`/`0048E`/`0086E`/`0098G`/`0099G`/`0100E`/`0124E`/`0127E`/`0130E`/`0132G`/`0133E`、`FWM_0009E`/`0016G` は `CPMessage.xml` と文言一致。

### 未確認項目（`MCM0021U`）
1. SQL Server DB 既定照合順序、`CHARINDEX(UPPER(?), UPPER(...) COLLATE Japanese_BIN2)` の評価挙動。
2. `MCM_TK_KIKAN.SYURYO_DT` / `MCM_UK_KIKAN.SYURYO_DT` の実データ型。
3. 実データにおける `""` 混在件数、`MAD.HYOJIJUN IS NULL` 件数、`MAG.BRANDKOSEI_ID IS NULL` 件数、`MAE.PLANT_ID != MAD.PLANT_ID` 不整合件数。
4. `MCM_MA_KIKIKOSEI.PLANT_ID` / `MCM_MA_KIKIMEISAI.MUKO_FLG` / `CREATED_BY`・`LASTUPDATE_BY` の実長・FK・トリガー有無。
5. `SERIALIZABLE` 同時付替え時のデッドロック（SQL Server 1205）発生頻度・再試行挙動。
6. 本番 `MCM_MO_KENGENKOSEI` の `MCM0021U` 登録有無（#9 の到達可能性）。
7. セッション永続化・レプリケーション設定有無（#3 の実環境影響）。

---

## 3. `MCM0012U`（プラントマスタ）— 20件（🔴7 / 🟠7 / 🟡6）

VB文字コード確認: `MCM0012U/*.vb` 全5ファイル **UTF-8 BOM (`EF BB BF`)**  
参照DDL: `tbl_002.sql` (`MCM_MA_PLANT`), `tbl_004.sql` (`MCM_MA_BRAND_KOSEI`), `tbl_007.sql` (`MCM_MA_KIKIKOTAIKANRI`), `tbl_101.sql` (`MCM_TM_MITSUMORI`), `tbl_122.sql` (`MCM_TK_KIKAN`), `tbl_221.sql` (`MCM_UK_KEIYAKU`)

### 🔴 業務・セキュリティ・データ整合性（7件）

1. **生の `e.getMessage()` を画面へ返却（`R-SEC-04`）**
   - 箇所: `Mcm0012uController.java` **L210, L253, L311, L370**
     - L210 (`doUpdate`): `List.of("登録処理でエラーが発生しました: " + e.getMessage())`
     - L253 (`doPlantDelete`): `List.of("登録処理でエラーが発生しました: " + e.getMessage())`
     - L311 (`deleteRow`): `List.of("削除処理でエラーが発生しました: " + e.getMessage())`
     - L370 (`doAddEquipment`): `List.of("保存処理でエラーが発生しました: " + e.getMessage())`
   - 補足: L200・L359（`DuplicateDataException`）・L542（`ExclusiveControlException`）は固定文言のため許容。横断課題として `GlobalExceptionHandler.java:137` が `errorDetail` に `ex.getMessage()` を設定。`GET /mcm0012u/deletable` 等の AJAX 要求でも HTML/redirect を返す。
2. **`@InitBinder` 未定義による Mass Assignment・過大配列リスク（`R-SEC-02`）**
   - 箇所: `Mcm0012uController.java`（`@InitBinder` なし） / `BaseController.java:318-322`
   - 影響し得る項目（`Mcm0012uForm.java`）: `plantId`, `nonyusakiId`, `updateMode`, `plantNotFound`, `headerChanged`, `brandKoseiRows[*].rowChanged`（`false` 送信で更新・排他チェックをスキップ可能）, `brandKoseiRows[*].brandkoseiId`（下記IDOR直結）, `createdDt/By`, `lastupdateDt/By`, `brandKoseiRows[99999]`（`AUTO_GROW_COLLECTION_LIMIT=100000`）。
   - ※ `dtsrenkeiFlg`・`hasActiveContract` は送信値を信頼せず安全。
3. **サーバー側認可が fail-open ＆ `GET /mcm0012u/deletable` が無認可（`R-SEC-01`）**
   - `Mcm0012uController.java:154, 288, 325` → `BaseController.hasFunctionUpdateAuthority`（`BaseController.java:193-202`）は `SESSION_FUNCTION_AUTHORITIES` 未格納・`"MCM0012U"` 欠落時に **`true`（fail-open）** を返す（`index()` L105-107 は DB 取得済み）。
   - `Mcm0012uController.java:263-278`（`GET /mcm0012u/deletable`）はコントローラ内に権限チェックが存在しない。
4. **`brandkoseiId` の所属プラント／表示済みリスト照合欠落（IDOR / `R-SEC-03`）**
   - 箇所: `Mcm0012uController.java:263` (`GET /deletable`), `:285` (`POST /deleteRow`), `Mcm0012uService.java:1123, 1152` (`saveAll`), `:1551` (`deleteMarkedBrandKoseiRows`), `:1039-1046` (`checkBrandKoseiRowsDeletable`)
   - 内容: `findById(brandkoseiId)` で直接取得・更新・削除しており、**`entity.getPlantId().equals(form.getPlantId())` の検証やセッション表示リストとの照合がない**。別プラントのブランド構成行を更新・削除可能。
5. **契約マスタ使用中判定の `JOTAI` 条件誤り（VBとの業務ロジック乖離）**
   - 箇所: `BrandKoseiRepository.java:64-79`
   - VB根拠: `Mcm0012uScreen.vb:116, 519, 540` が呼ぶのは `Me.MCM_UK_KEIYAKUTableAdapter.keiyakuCount`（`Mcm0012uDataSet.xsd:1497` / `Designer.vb:15412`）＝ **`UKA.JOTAI IN (2, 4)`**（契約・解約）。
   - 差異: Java は未使用の `MCM_UK_BRANDTableAdapter.keiyakuCount`（`Designer.vb:13473`）の **`UKA.JOTAI = '2'`** を採用したため、**`JOTAI = '4'`（解約）の契約に紐づく行が UI・サーバー双方で ReadOnly 保護から外れる**。
6. **空文字 `""` が `NULL` へ変換されず保存される（`R-DB-01`）**
   - 箇所: `Mcm0012uService.java:1216-1232` (`copyHeaderToPlant`), `:1239-1260` (`copyRowToEntity`)
   - `emptyToNull` 未使用。対象13列: `MCM_MA_PLANT`（`SUPPORT_ID`, `PLANT_NK`, `TEHAISEIBAN`, `SYSTEMKADOYOUBI`, `NONYUBUSYO_NK`, `NONYUTANTOSYA_NK`, `NONYUTEL_NO`, `NONYUFAX_NO`, `BIKO`）、`MCM_MA_BRAND_KOSEI`（`BRANDSYOSAI_NK`, `NOUNYU_KBN`, `REMOTERENRAKUSAKI`, `BIKO`）。
7. **楽観排他・削除前チェックの不整合（`R-DB-05`, `R-WEB-03`）**
   - VB（`Mcm0012uDataSet.xsd:15, 116-154, 792, 879`）は全列比較だが、Java（`Mcm0012uService.java:1423, 1469, 1499, 1530`）は `LASTUPDATE_DT` のみ比較（双方 `NULL` は `ExclusiveLockKey.java:91-96` で一致判定）。
   - `checkPlantLock`/`checkBrandKoseiLock`/`deletePlant`/`deleteBrandKoseiWithLock`（L1424, 1470, 1500, 1531）は `LocalDateTime` の `null` を型指定なしでバインド（JDBC 挙動未確認）。
   - 削除前チェック（`doUpdate` L178→188, `doPlantDelete` L233/238→243, `deleteRow` L297→302）が **`@Transactional` の外** で実行（TOCTOU）。
   - `SELECT MAX(PLANT_ID)` / `MAX(BRANDKOSEI_ID)`（L1169, 1195）は `UPDLOCK, HOLDLOCK` なし（競合時は PK 重複→ロールバック→`FWM_0020E`）。`SUPPORT_ID` の一意制約・重複チェックは DDL/VB/Java すべてに存在しない。

### 🟠 入力チェック・権限・制御（7件）

8. **`ORDER BY HYOJIJUN` の NULL 並び順不整合（`R-DB-02`）**: `BrandKoseiRepository.java:24` (`findByPlantIdOrderByHyojijun`)。`tbl_004.sql:24` で **`HYOJIJUN NUMBER(6) NULL`**。SQL Server は NULLS FIRST となるため `CASE WHEN HYOJIJUN IS NULL THEN 1 ELSE 0 END ASC, HYOJIJUN ASC` が必要。
9. **タブ状態・二重送信トークンのセッションキー衝突（`R-WEB-02`）**: `Mcm0012uController.java:379` (`SUBMIT_TOKENS_ATTR = "MCM0012U_SUBMIT_TOKENS"`)。`MenuEntryResetInterceptor.java:54` により別タブで `/mcm0012u?menu=1` を開くと全タブのトークンが消去され二重送信防止が無効化。（`Serializable` / `getSessionMutex` は適切。）
10. **`nonyusakiId == null` 時のリダイレクトURL生成不具合**: `Mcm0012uController.java:502-518`（`mcm0012uUrl`, `mcm0013uUrl`）が `&nonyusakiId=null` を連結し500エラー。`safeReturnUrl`（L74-81）は基本オープンリダイレクトを防ぐが許可パスリスト制限・2文字目以降の `\` 検証なし。`MCM0010U` 側は単一セッションキー `mcm0010u_search_form` を使用。
11. **`AUTHORITY_DIVISION_NONE` 時の画面活性・`loginId == null` フォールバック（`R-SEC-01`）**: `Mcm0012uController.java:129` で `NONE` 権限到達時に `isInspection=false`（全活性）。`Mcm0012uService.java:679-680` で `loginId == null` 時に `INSPECTION` 返却。
12. **数値入力チェックの整合性（`R-IO-01`）**: 金額3列（L929-931, 982-990）は28桁まで許容するが `BrandKoseiEntity.java:33-39` は `precision=18, scale=0`。`DREMOS_NM`（L936-947）は `"-1000"` で桁数エラー先行（コメントと矛盾）、小数 `"1.5"` が丸めなしで通過（実DB挙動未確認）、`nm.overflow` が4桁上限に対して「28桁以下」と表示。
13. **`DataIntegrityViolationException` の誤案内**: `Mcm0012uController.java:201-206` で `DuplicateDataException` 以外の全制約違反を一律「数値が桁数上限超過」と表示。
14. **メッセージの `CPMessage.xml` 不一致・フロー差異**:
    - `Mcm0012uService.java:1379`: `MSG_0009E` プラント使用中文言の差異
    - `Mcm0012uController.java:303`: `行を削除しました`（即時DB削除 vs VBは登録時反映）
    - `index.html:2117`: `プラントを削除します。よろしいですか？`（VBにチェック時確認なし）
    - `index.html:1774`: `空行は削除できません。`（`CPMessage.xml` 未定義）
    - `Mcm0012uService.java:945`: `FWM_0004E` 原文どおりだが `CPValidate.xml:34` の `min="0"` と文言が曖昧

### 🟡 UI・操作性・軽微（6件）

1. `Mcm0012uService.java:610`: `!"0".equals(nm.trim())` が Java `trim()` 使用（`netTrim` 推奨）。
2. `Mcm0012uForm.java:24, 40, 42`: 未使用の `@Size(max = 50)`（有効化すると UTF-16 判定）。
3. `templates/mcm0012u/index.html:369, 442`: 備考欄 `maxlength="4000"`（UTF-16文字数 vs サーバー Shift_JIS 4000バイト）。
4. `Mcm0012uController.java:363-365` / `runOnce` (`L454-463`): `addEquipment` 二重送信2回目が 0012U に留まる場合あり。
5. `Mcm0012uService.java:1483-1486`: 未使用引数 `now`。`static/css/mcm0012u.css:95-97`: 旧実装コメント残存。
6. VB既存不具合・仕様差（移行判断事項）: `Mcm0012uScreen.vb:463`（`.Text = False` 誤記）、`L280-296`（到達不能ループ内削除バグ）、`L141-143`（コメントと `plantId = 1` 不一致）。

### 未確認項目（`MCM0012U`）
1. SQL Server 実DDL・列型・制約（`DECIMAL(18,0)` か `NUMERIC` か、`DREMOS_NM` 小数入力時挙動、`''`/`NULL` 件数）。
2. Oracle `TRG_MCM_MA_PLANT`（`MCM_COMMON_PAC.FUN_NEC_CONV` 機種依存文字変換）の移行有無。
3. `mssql-jdbc` で `LocalDateTime dbValue = null` を型指定なしで `(? IS NULL AND LASTUPDATE_DT IS NULL)` に渡した際の動作。
4. 本番/結合環境の `MCM_MO_KENGENKOSEI` における `MCM0012U` 権限設定網羅性。
5. 外部バッチ（`mcm_dtsmst_pac` 等）が `LASTUPDATE_DT` を更新するか。

---

## 4. `MCM0013U`（納入機器マスタ・`MCM0014U` 連携含む）— 21件（🔴7 / 🟠8 / 🟡6）

VB文字コード確認: `MCM0013U` 配下の全 `.vb` ファイル（6件）は **UTF-8 BOM**。  
参照DDL: `tbl_004`〜`011`。

### 🔴 業務・セキュリティ・データ整合性（7件）

1. **[R-SEC-04] 生の `e.getMessage()` 露出および `null` メッセージ時 NPE**
   - 箇所: `Mcm0013uController.java:310`（`catch(IllegalStateException e){errors=List.of(e.getMessage());}`）
   - 影響: 固定文言以外の `IllegalStateException` 露出、および `e.getMessage() == null` 時の `List.of(null)` NPE → `GlobalExceptionHandler.java:137` 経由で `errorDetail` 露出。なお `GlobalExceptionHandler.java:90-94` の `handleAuthority` は AJAX に対しても `redirect:/menu`（HTML）を返す。
2. **[R-SEC-04 / 保守性] `DataAccessException` の無ログ握り潰しと排他エラー誤認**
   - 箇所: `Mcm0013uController.java:311`
   - 影響: 接続障害・桁溢れ・NOT NULL 違反・デッドロック等の全 DB 例外を**ログ出力せず** `FWM_0009E`（排他エラー文言）として表示。
3. **[R-SEC-01] 更新・検証エンドポイントが fail-open の `hasFunctionUpdateAuthority` に依存**
   - 箇所: `Mcm0013uController.java:222, 275, 292, 346, 383` → `BaseController.java:193-202`
   - `ScreenAuthorityRegistry.java:35-37` に `MCM0013U` は未登録のため、キー欠落時に `ROLE_UPDATE` のみで `true`（fail-open）となる。
4. **[R-DB-02] NULL 許容列 `MCM_MA_BRAND_KOSEI.HYOJIJUN` の `ORDER BY`**
   - 箇所: `Mcm0013uService.java:319`（および未使用 `L245`）
   - DDL根拠: `tbl_004.sql:24` で `HYOJIJUN NUMBER(6) NULL`。Oracle（NULLS LAST）と SQL Server（NULLS FIRST）で逆転。（他テーブルの `ORDER BY` 列は `NOT NULL`。）
5. **[R-IO-01 / 整合性] `validateWorking` が選択中 `selectedKikikoseiId` の個体行しか検証しない**
   - 箇所: `Mcm0013uService.java:703-705`
   - 非選択構成の個体行にある不正日付（`DateTimeException` → 500）、`atsukaikikikoseiId = null`（`NOT NULL`）、桁数超過、`hyojijun` 不正が検証をすり抜ける。
6. **[整合性 / R-SEC-02] `koseiRows[*].controllerFlg` の許可値（`"0"`/`"1"`）未検証**
   - 箇所: `Mcm0013uController.java:93, 228`、`Mcm0013uService.java:734-735, 940-942`
   - 改ざん値 `"2"` は保存され、`"abc"` は `NumberFormatException` → 500 画面（`errorDetail` 露出）。
7. **[同時実行 / DB] `findMaxKikikoseiIdWithLock()` の `HOLDLOCK` 欠落**
   - 箇所: `KikikoseiRepository.java:146`（および `Mcm0013uService.java:819, 918`）
   - `nextId()`（L811）は `WITH (UPDLOCK,HOLDLOCK)` だが、`findMaxKikikoseiIdWithLock()` は **`WITH (UPDLOCK)` のみ**（L819 コメントと矛盾）。`READ COMMITTED` 下で範囲ロック保護が不足する恐れ。

### 🟠 入力チェック・権限・制御（8件）

8. **[R-SEC-01 / 整合性] `goToMcm0014u`・`acceptFromMcm0014u`・`returnFromMcm0014u` の権限・状態チェック不足**: `Mcm0013uController.java:397-415, 423-433, 440-455`。`goToMcm0014u` で `active(rowStatus)`・`setNm != null` 未確認（`&setNm=null` 付与）。`acceptFromMcm0014u`/`returnFromMcm0014u` に `hasScreenUpdateAuthority()` なし。
9. **[R-SEC / リダイレクト] `returnTo0012Url` の境界検証不足・既存タブ上書き・`MCM0010U` 未許可**: `Mcm0013uController.java:92, 124, 493`、`Mcm0010uController.java:382`。`startsWith("/mcm0012u")` は境界/`..`/`\` 検証不足、`fresh == false` でも上書き、`@InitBinder` に未使用 `"returnTo0012Url"` を含む、L124 許可一覧に `/mcm0010u` がない。
10. **[R-WEB-04 / R-WEB-01] `api/meisai`・`api/kotaikanri` の `synchronized(s)` 欠落および `wk` 省略時フォールバック**: `Mcm0013uController.java:470-487`。並列リクエスト競合および `workKey == null` 時の他タブ混線リスク。
11. **[R-WEB-04] コミット後の再検索失敗時に完了メッセージのみ表示**: `Mcm0013uController.java:314, 320-328`。`loadForm()` 失敗時に警告を付けずリダイレクトし、ユーザーが完了/失敗を判別不可。
12. **[R-IO-02 / 連携整合] `MCM0014U` 連携時の小数 `SET_NM` 検証・丸め方式の不整合**: `Mcm0014uController.java:315-322, 344-345`（`HALF_EVEN`・桁数検証なし） vs `Mcm0013uService.java:509-529, 644-650`（`HALF_UP`・4桁以下）。`"0.6"`・`"123.5"` は `0014U` 通過後に `0013U` でエラー、`"2.5"` は判定値（`2`）と保存値（`3`）が不一致。
13. **[R-IO-01] 連携先 `MCM0014U` の備考桁数チェックが UTF-16 `.length()`**: `Mcm0014uController.java:210`（全角4000文字＝Shift_JIS 8000バイトが通過）。
14. **[R-DB-05] 楽観排他が `LASTUPDATE_DT` 単一列のみ**: `Mcm0013uService.java:68-75, 891-907`（原子更新で双方 NULL 開始の同時画面更新は2人目が拒否されるが、バッチ等の `LASTUPDATE_DT` 未更新変更は検知不可）。
15. **[整合性 / 設計] 削除チェック時の `INNER JOIN` 混入と DI 迂回**: `Mcm0013uService.java:749-750, 755`。`findMeisaiByKikikoseiId()`（`INNER JOIN`）が孤立明細を事前 `/validate` で見逃す（最終 `saveWorking` L856 で捕捉）。`new Mcm0014uService(jdbc)` で DI 迂回。

### 🟡 UI・操作性・軽微（6件）

16. `messages_mcm0013u.properties` が参照0件かつ `CPMessage.xml` と大幅乖離（実使用の `Mcm0013uConstants.java` は `CPMessage.xml` と一致）。
17. `templates/mcm0013u/index.html:248` の `<td colspan="12">`（表示 `<th>` は13列）。
18. `Mcm0013uService.java:770` が `MS932` ではなく `Shift_JIS` 使用（機種依存文字を1バイト計測）。`mcm0013u.js:205-216` はサロゲートペアを1バイト計上。
19. デッドコード・不要パラメータ・過剰複製（`Mcm0013uController.java:308, 409, 413, 294, 348, 400, 426, 369, 392-394`、`Mcm0013uService.java:240-250, 803`）。
20. Entity アノテーション長と Oracle DDL 差異: `KikimeisaiEntity`/`KikikotaikanriEntity` の `CREATED_BY`/`LASTUPDATE_BY` が `length=30` vs DDL `VARCHAR2(50)`。`validateKotaiFields` が `brandkoseiId` 必須 vs `tbl_007.sql:17` NULL 許容。
21. 同一 `KIKIKOSEI_ID` 内に同一 `ATSUKAIKIKI_ID` 重複時の挙動差（VB `ORA-01427` vs Java `MIN(mf.KIKIMEISAI_ID)` 集約→2行目0件で `MSG_SETNUM_KOTAI_MISMATCH`）。

### 問題なし・準拠確認済み（`MCM0013U`）
- `R-DB-01`（`nullIfEmpty` 全適用）、`R-DB-03`（`N'...'` リテラル）、`R-DB-04`（`INNER JOIN` 維持）、`R-WEB-01`（`Mcm0014uWorks` `wk14` UUIDキー）、`R-WEB-02`（`FORM`/`ATTR` に画面ID非含有で `MenuEntryResetInterceptor` 回避）、`R-WEB-04`（全セッション保持クラス `Serializable` 実装）、`R-SEC-02`（`bindInput` `setAllowedFields` 定義済）、`R-IO-01`（`isVbNull` が `SearchSqlUtils.isBlankVb` 同等）。

### 未確認項目（`MCM0013U`）
1. SQL Server 実DB照合順序（`getTaniCombo()` の `GROUP BY TANI`）。
2. 実カラム型（`LASTUPDATE_DT`、`MUKO_FLG` 有無、`HYOJIJUN`/`SURYO_NM`/`SET_NM`、`CREATED_BY`/`LASTUPDATE_BY` 実長）。
3. 既存データの `NULL` / `''` 混在件数（特に `MCM_MA_BRAND_KOSEI.HYOJIJUN`、`LASTUPDATE_DT`）。
4. `spring.jpa.hibernate.ddl-auto` 設定、`MCM_MO_KENGENKOSEI` 上で `MCM0013U=参照` かつ `MCM0014U=作成` が許容されるか。
5. 実DB環境での実行時テスト。
