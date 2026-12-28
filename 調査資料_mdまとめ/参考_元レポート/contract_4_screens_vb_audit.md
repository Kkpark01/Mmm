# 契約・解約グループ4画面 VB vs Java 監査レポート

- **調査日**: 2026/12/25
- **対象画面**: `MCM3007U`（契約・解約）、`MCM1009U`（パック契約・解約）、`MCM1010U`（店舗直契約・解約）、`MCM3008U`（製番確認）
- **突合根拠**: 旧VBソース（`MCM_作業用/30_APPLICATION/`・`10_FRAMEWORK/CPMessage.xml`）、Oracle DDL（`database/10_tbl/`・`40_view/`）、現行 `mcm-web` 実ソース
- **前提・制約**: 静的コード突合のみ。実稼働 SQL Server の照合順序・実カラム型（`TSUKI`, `LASTUPDATE_DT` 等）・実データ分布（NULL有無）は未確認。

---

## 1. サマリ（4画面・全69件）

| 画面ID | 画面名 | 🔴 業務・データ整合性 | 🟠 入力チェック・権限・制御 | 🟡 UI・操作性・軽微 | 合計 |
|---|---|---:|---:|---:|---:|
| **MCM3007U** | 契約・解約 | 3 | 4 | 14 | **21** |
| **MCM1009U** | パック契約・解約 | 6 | 5 | 4 | **15** |
| **MCM1010U** | 店舗直契約・解約 | 6 | 6 | 3 | **15** |
| **MCM3008U** | 製番確認 | 4 | 6 | 8 | **18** |
| **合計** | — | **19** | **21** | **29** | **69** |

---

## 2. 横断的に優先度の高い主要不整合

| 優先 | 対象 | 概要 | 根拠（Java/Web） |
|---|---|---|---|
| **最優先** | `MCM1009U` | `hasFunctionUpdateAuthority("MCM1005U")` がセッションマップ未登録時に `ROLE_UPDATE` へ **`true` フォールバック**（権限昇格・`MCM1010U`と不整合） | `Mcm1009uController.java:46-48` → `BaseController.java:193-202` |
| **最優先** | `MCM3007U` | `MCM2006U`/`MCM2007U` 起動ハンドオフがトップレベル共有セッション属性のまま（2タブ同時押下で上書き・誤遷移・`EXPIRED`） | `Mcm3007uController.java:210-211` |
| **最優先** | `MCM1009U` / `1010U` | `MCM1005U` 遷移が単一フラットセッションキー `mcm1005u.*`（2タブ競合）、および `MenuEntryResetInterceptor` が2タブ目オープン時に `MCM1009U_TAB_STATES` / `MCM1010U_TAB_STATES` を全削除 | `Mcm1009uController.java:68,364-376`, `Mcm1010uController.java:46,257-271`, `MenuEntryResetInterceptor.java:53-57` |
| **最優先** | `MCM3007U` | 取引先一覧 `KEIYAKU_NO` に不正フラグ `' ※'` が連結されない | `Mcm3007uRepository.java:167,182,261` vs `Mcm3007u_UVATableAdapter.xml:11` |
| **高** | `MCM1009U` | `Mcm1009uJdbcRepository` が `isBlankVb` / 非トリム未反映（`MCM1010U` は修正済みの横展開漏れ） | `Mcm1009uJdbcRepository.java:286-297` |
| **高** | `MCM1010U` | 契約破棄後の再検索に現在入力欄の変更値が反映されない（通番1526漏れ） | `Mcm1010uController.java:117-163,198-201` |
| **高** | `3007U` / `1009U` / `1010U` / `3008U` | NULL許容列の `ORDER BY` 逆転（`TM_IRAI_NO DESC`, `KEIYAKUJIKANTAI_SORT ASC`, `KAISI_DT ASC`） | 各Repository + Oracle DDL `tbl_101/102/229.sql` |
| **高** | `MCM3008U` | 楽観排他の比較列が3列のみ（VBは全14列）、再検索失敗時も `MSG_0148` 完了表示 | `Mcm3008uRepository.java:185-200`, `Mcm3008uController.java:285-298` |
| **中** | `MCM1009U` / `1010U` | `forwardMcm1005u` / `forwardMcm1006u1` で NULL 許容列 `TORIHIKISAKI_ID` / `PLANT_ID` が `required=true`（NULL行で400） | `Mcm1009uController.java:350-359,386-394`, `Mcm1010uController.java:241-250,281-290` |
| **中** | `MCM3007U` | 破棄時に元見積/契約時間の `JOTAI IS NULL` が `isBlank()` で競合扱いになり破棄不能 | `Mcm3007uRepository.java:276,294` |
| **中** | `MCM1010U` | `existsSearchTarget` に `MCM_MA_DTSPLANT` / `MCM_MA_TENPO` の内部結合が欠落 | `Mcm1010uJdbcRepository.java:201-214` |
| **中** | `MCM3008U` | 本人依頼行のみ選択時に `MSG_0146` より先に `MSG_0147` 確認ダイアログが表示される | `templates/mcm3008u/index.html:649-657`, `Mcm3008uService.java:75-85` |

---

## 3. 画面別 監査詳細

### 3.1 MCM3007U（契約・解約）— 🔴3 / 🟠4 / 🟡14

#### 🔴 業務・データ整合性
1. **取引先一覧 `KEIYAKU_NO` の不正フラグ `' ※'` 欠落**: `Mcm3007u_UVATableAdapter.xml:11` は `FUSEI IS NOT NULL` 時に `' ' || FUSEI` を連結するが、`Mcm3007uRepository.java:167,182,261` は `V.KEIYAKU_NO` のまま表示（別列「不正」にのみ `※`）。
2. **`ORDER BY SORT_IRAI_NO DESC` NULL 逆転**: `tbl_101.sql` で `TM_IRAI_NO` は NULL 許容。Oracle `DESC`（先頭）と SQL Server `DESC`（末尾）で逆転（`KEIYAKU_NO ASC` と `SORT_HOURS` は補正済み）。
3. **`MCM2006U` / `MCM2007U` 起動ハンドオフの共有セッション競合**: `Mcm3007uController.java:210-211` が `MCM2006U_FORM`, `mcm2006u.returnTo`, `mcm2007u.from2004`, `mcm2007u.from2004Cancel`, `mcm2007u.cancelTo` を共有属性で書き込み。2タブ同時操作で上書き・誤遷移・`EXPIRED`。

#### 🟠 入力チェック・権限・制御
4. **検索語 `value.trim()` 適用**: `Mcm3007uRepository.java:23,24,34,40`。VB（`CPDBUtility.vb:927-935`）は非空白値の前後の空白を保持。半角・全角で非対称。
5. **`String.isBlank()` 使用（`isBlankVb` 未使用）**: `Mcm3007uService.java:31`, `Mcm3007uRepository.java:21,27,37`。`U+00A0` / `U+FEFF` / `U+200B` 等が空白扱いされない。
6. **破棄時の `JOTAI IS NULL` 競合扱い**: `Mcm3007uRepository.java:276,294`（DDL上 `JOTAI` は NULL 許容）。`checkLocked()` が `isBlank()` で弾くため NULL 分岐が到達不能。
7. **`mcm3007u.pendingNotice` 単一キー**: `Mcm3007uController.java:88-99`。`tabId` なし復帰時の通知が2タブで競合。

#### 🟡 UI・操作性・軽微（14件）
- `Mcm3007uRepository.java:226`: `'※'` に `N` プレフィックス欠落（L96 は `N'※'`）
- `Mcm3007uRepository.java:151`: 第2ソートキー `P.PLANT_ID` 追加（順序安定化）
- `Mcm3007uRepository.java:298`: `MinTsuki` に `MIN()` を適用（VBは順序不定1行の `ExecuteScalar` → 改善）
- `Mcm3007uRepository.java:297`: 基準日時が DB `CURRENT_TIMESTAMP`（VBは `CPSettingInfo.GetSystemDate`）
- `Mcm3007uService.java:93` / `Repository:266-296`: `SERIALIZABLE` + 排他強化（改善）
- `Mcm3007uController.java:119` / `mcm3007u.js:208`: `MCM0013U` 権限なし時はセル空表示（VBはリンク文字表示後に抑止）
- `Mcm3007uController.java:224-228`: `/brand-check` 権限不足が HTTP 409（403 ではない）
- `Mcm3007uController.java:139,232`: Controller 内での自画面閲覧権限チェックは `ScreenAuthorityInterceptor` 依存
- `Mcm3007uController.java:215` / `Mcm1006uController.java:258-275`: `MCM1006U` 初回表示直後に F5 すると `takeDelivery` 消費済みで `returnUrl` 消失
- `Mcm3007uController.java:214,217`: `MCM1005U`/`MCM0013U` 遷移URLで一部引数を省略（遷移先のDB再取得有無は未確認）
- `index.html:4`: `PACK_FLG` の `title` ツールチップが生コード `0`/`1`
- `index.html:4`: 見出し括弧が半角 `<< >>` → 全角 `≪ ≫`
- `index.html:4`: 取引先 `KEIYAKU_KEIYAKU` 内の冗長 `th:unless`
- `mcm3007u.js:283`: 日付ソートが文字列比較（ゼロ埋め前提）

---

### 3.2 MCM1009U（パック契約・解約）— 🔴6 / 🟠5 / 🟡4

#### 🔴 業務・データ整合性
1. **`ORDER BY` NULL 並び順不一致**: `Mcm1009uJdbcRepository.java:147`（`TM_IRAI_NO DESC, KEIYAKUJIKANTAI_SORT ASC` とも DDL 上 NULL 許容）。
2. **`isBlankVb` / 非トリム未反映**: `Mcm1009uJdbcRepository.java:286-297`（`s.trim().isEmpty()` と `value.trim()` が残存。`MCM1010U` では修正済み）。
3. **`MCM1005U` 遷移フラットセッション競合**: `Mcm1009uController.java:364-376`、`Mcm1005uController.java:207-216`（`mcm1005u.*` 全削除）。
4. **`MenuEntryResetInterceptor` による別タブ状態全削除**: `MenuEntryResetInterceptor.java:53-57` が2タブ目オープン時に `MCM1009U_TAB_STATES` を全削除。
5. **支払発生チェック（`MinTsuki`）**: `Mcm1009uJdbcRepository.java:268-278`、`Mcm1009uService.java:138-145,237-258`（`MIN()`改善、型/書式依存、想定外書式は無視、ロック前参照のTOCTOU窓）。
6. **楽観排他・メッセージ・完了通知差**: `Mcm1009uService.java:133-135,156-191,218-221`、`Mcm1009uController.java:202,212-215`（`LASTUPDATE_BY` 未比較・双方NULL時非機能、独自文言 `"契約を破棄しました。"`・`MSG_TARGET_CHANGED`）。

#### 🟠 入力チェック・権限・制御
7. **`hasFunctionUpdateAuthority("MCM1005U")` の `true` フォールバック**: `Mcm1009uController.java:46-48` → `BaseController.java:193-202`（権限マップ未登録時に `ROLE_UPDATE` へフォールバック。`MCM1010U` の DB 直照会と不整合）。
8. **NULL 許容列が `required=true`**: `Mcm1009uController.java:350-359,386-394`（`TORIHIKISAKI_ID` / `PLANT_ID` NULL行で 400 Bad Request）。
9. **破棄失敗時の再検索実行・`reSearch` 同期漏れ**: `Mcm1009uController.java:222,244-255,270`（`reuseOnReturn` が `synchronized (session)` 外）。
10. **`tabId` 未サニタイズ・非 `Serializable`**: `Mcm1009uController.java:77-83` ほか。
11. **破棄フォーム二重送信防止・`data-mcm-no-progress` 欠落**: `templates/mcm1009u/index.html:260-269,279-321`。

#### 🟡 UI・操作性・軽微（4件）
- `mcm1009u.js:339-340`: 日付空欄ソートのコメントと実装不一致（昇順先頭）＋比較方法が `mcm1010u.js` と不統一
- `templates/mcm1009u/index.html:312-317`: 送信中キー抑止リスナ未解除
- `Mcm1009uController.java:366-374`: `forwardMcm1005u` の未使用セッション属性
- `Mcm1009uConstants.java` 未使用定数、`LocalDateTime.now()` 比較、プラント名幅 `300px`（`1010U` は `150px`）

---

### 3.3 MCM1010U（店舗直契約・解約）— 🔴6 / 🟠6 / 🟡3

#### 🔴 業務・データ整合性
1. **`ORDER BY` NULL 並び順不一致**: `Mcm1010uJdbcRepository.java:186`（`TM_IRAI_NO DESC, KEIYAKUJIKANTAI_SORT ASC` とも DDL 上 NULL 許容）。
2. **破棄後の再検索で現在の検索条件欄が反映されない（通番1526漏れ）**: `Mcm1010uController.java:117-163,198-201`、`templates/mcm1010u/index.html:325-336,351-387`（`1009U` の `condSent=1` 相当なし）。
3. **`MCM1005U` 遷移フラットセッション競合**: `Mcm1010uController.java:257-271`、`Mcm1005uController.java:207-216`。
4. **`MenuEntryResetInterceptor` による別タブ状態全削除**: `MenuEntryResetInterceptor.java:53-57`、`Mcm1010uController.java:46`。
5. **支払発生チェック（`MinTsuki`）**: `Mcm1010uJdbcRepository.java:295-305`、`Mcm1010uService.java:157-164,256-277`（`1009U` と同様）。
6. **楽観排他・エラーメッセージ差**: `Mcm1010uService.java:175-210`、`Mcm1010uController.java:149-152`（`LASTUPDATE_BY` 未比較・双方NULL非機能・`MSG_TARGET_CHANGED`）。

#### 🟠 入力チェック・権限・制御
7. **NULL 許容列が `required=true`**: `Mcm1010uController.java:241-250,281-290`（`TORIHIKISAKI_ID` / `PLANT_ID` NULL行で 400）。
8. **`existsSearchTarget` の `MAP` / `MAR` 内部結合漏れ**: `Mcm1010uJdbcRepository.java:201-214`。
9. **破棄失敗時の再検索実行・`reSearch` 同期漏れ**: `Mcm1010uController.java:162,189-195,214`。
10. **権限判定方式の `MCM1009U` との不整合（参考）**: `MCM1010U` は毎回 DB 照会（安全だが毎描画DB負荷）。
11. **`Mcm1010uForm` / `Mcm1010uRowDto` 非 `Serializable`**: `Mcm1010uController.java:56`。
12. **非仮想スクロール（全件 `th:each`）**: `templates/mcm1010u/index.html:251-338`（大量件数時の描画負荷）。

#### 🟡 UI・操作性・軽微（3件）
- `templates/mcm1010u/index.html:371-376`: 送信中キー抑止リスナ未解除
- `Mcm1010uController.java:259-267`: `forwardMcm1005u` の未使用セッション属性
- `Mcm1010uConstants.java:57` コメントコピー残り、数値/文字ソート規則差（`1009U`比）、`updatedBy` 空チェックなし

---

### 3.4 MCM3008U（製番確認）— 🔴4 / 🟠6 / 🟡8

#### 🔴 業務・データ整合性
1. **楽観排他の比較列が3列のみ（VBは全14列）**: `Mcm3008uRepository.java:185-200` vs `Mcm3008uDataSet.xsd:93`。`LASTUPDATE_DT` 未更新のまま他列変更された競合を検知不可。
2. **`ORDER BY KAISI_DT, UK_SEIBAN_ID` の追加と NULL 先頭**: `Mcm3008uRepository.java:100`、`tbl_229.sql:18`（`KAISI_DT` は NULL 許容）。VBは `ORDER BY` なし。
3. **確認後再検索失敗時も `MSG_0148`（完了）を追加**: `Mcm3008uController.java:285-298`（VBは例外時に非到達）。
4. **`UPPER()` 照合順序・`fromPage` 時の本人判定参照先**: `Mcm3008uRepository.java:89`、`Mcm3008uController.java:259-263,346`（実DB照合順序は未確認）。

#### 🟠 入力チェック・権限・制御
5. **`MSG_0147` 確認ダイアログの順序逆転**: `templates/mcm3008u/index.html:649-657`、`Mcm3008uService.java:75-85`（本人依頼行のみでも確認ダイアログが先に出る／キャンセル時にチェック解除されない）。
6. **`fromPage=true` 停止時に再検索で一覧置換**: `Mcm3008uController.java:306-321`（設計上のフォールバック）。
7. **`iraitenpoId` 非数値時にエラーにせず条件無視**: `Mcm3008uRepository.java:67-74`。
8. **特殊空白（`U+00A0` / `U+2007` / `U+202F`）未除外**: `Mcm3008uRepository.java:67,84,88,92,96`。
9. **`LoginUserNames` による `trim()` と `isSameTanto` 境界差**: `LoginUserNames.java:40-53`, `Mcm3008uService.java:116-158`。
10. **`canUpdate` が `ROLE_UPDATE` 非参照 / 例外生メッセージ露出**: `Mcm3008uController.java:123,150,199,282,292,462-465`。

#### 🟡 UI・操作性・軽微（8件）
- 依頼日付（`KAKUNINIRAI_DT`）の秒省略（`Mcm3008uRepository.java:244-245`）
- 負数金額の表示符号位置（`¥-1,000` vs `-¥1,000`、`index.html:462-463`）
- 店舗名コンボの空白のみ行除外・`IRAITENPO_ID IS NULL` 時の空欄重複（`Mcm3008uRepository.java:150-169`）
- `errorTitle` が未使用（`mcm-notifications.js` の文言マッチ依存）
- 「確認」列ソートが表示順（`再 < 未`）でコード順と逆（`index.html:825-838`）
- データセル上の Space キー動作拡張（`index.html:570-578`）
- タイトル表記・閉じるボタン・読取専用背景・列幅 `200px` 等（共通デザイン差）
- `checkedIds` 非数値改ざん時は 500

---

## 4. 未確認事項
1. 実稼働 SQL Server の DB 既定照合順序（`Mcm3007uRepository.java:226` の非 `N` `'※'`、`Mcm3008uRepository.java:89` の `UPPER()`）
2. 実稼働 SQL Server の `MCM_TK_SIHARAIMEISAI.TSUKI` 型・`MCM_UK_SEIBAN.LASTUPDATE_DT` 型および `org=null` 時 JDBC バインド挙動
3. `Mcm1005uController` / `Mcm0013uController` で `MCM3007U` 省略引数が DB 再取得されているか
4. `CPSettingInfo.GetSystemDate` の取得元（AP日付かDB日付か）および `McmLoginForm.vb` の `UserName` `Trim()` 有無
5. `MCM3007U` の `JOTAI IS NULL`、`MCM3008U` の小数 `HOSYU_GKIN`・`KAISI_DT IS NULL` の実データ存在有無
