# メニュー「マスタ」8画面 VB運用突合 監査レポート

- **調査日**: 2026/12/25
- **対象**: メニュー（[MenuService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/MenuService.java#L100-L109)・[Mcm0001uScreen.Designer.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/20_COMMON/MENU/Mcm0001uScreen.Designer.vb#L24-L54)）の「マスタ」グループ配下8画面
  - **MCM0015U** ブランドマスタ / **MCM0016U** 製造メーカーマスタ / **MCM0017U** 取引先マスタ / **MCM0018U** 取扱機器マスタ
  - **MCM0019U** 機器分類マスタ / **MCM0022U** 店舗マスタ / **MCM0023U** 保守会社マスタ / **MCM0024U** システム定義
- **突合元（正）**: 旧VBソース（`MCM_作業用/30_APPLICATION/10_MASTER/` および `MCM_作業用/10_FRAMEWORK/`・`20_COMMON/`）
- **突合先**: 差し替え後の現行 `mcm-web/mcm-web/src` 実コード（旧Excelやコメントではなく現行ソースを正として確認）
- **前提・制約**: 静的コード突合による調査。実機DBの既存データ分布やランタイム画面描画は未確認。

## 網羅チェック観点（A〜L）
- **(A)** 画面タイトル・列見出し・ラベル、機能ID権限（参照権限 `"1"` 時の画面制御・サーバー側権限チェック）
- **(B)** 初期表示SQL・並び順・担当者名解決（スレッドセーフ性）・初期フォーカス・初期表示スピナー
- **(C)** 新規行 `No (HYOJIJUN)` 初期値採番（`MAX+1`・削除行除外・ソート非依存・編集後値・Esc後）
- **(D)** グリッド並び替え（`SortMode`・値順 vs 表示順・親子切替時ソート解除・NULL順）
- **(E)** キー操作（`Space` / `Shift+Space`〈IMEオン含む〉/ `Ctrl+Space` / `Ctrl+A/C/V` / `Enter` / `Ctrl+Enter` / `Delete`無効 / `PageUp・Down` / `Home・End` / `Ctrl+矢印` / `Esc`行取消 / `F4・Alt+↓` / `Tab`順）
- **(F)** セル離脱・グリッド外クリック・行移動時のバリデーション（値復元＋移動 vs 移動阻止）
- **(G)** 入力チェック（JS & Java：必須〈全角空白 U+3000 含む Trim〉・Shift_JIS バイト数・数値/時刻パース・重複・相関・最初1件停止・エラーセル選択）
- **(H)** メッセージID・文言・ダイアログ見出し/アイコン（[CPMessage.xml](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/CPMessage.xml) 原文一致）
- **(I)** 変更検知（Dirty / `IsChangeStatus`）・値戻し・行追加のみ・変更なし登録（`FWM_0010E`）・閉じる確認（`FWM_0016G`）
- **(J)** 行削除・使用中チェック（参照テーブル一覧・チェック順・最初1件停止・`MSG_0009E`/`MSG_0022E`/`FWM_0013G`/`FWM_0019E`）
- **(K)** DB更新・空白Trim有無・空文字NULL保存・担当者名保存・楽観排他（`LASTUPDATE_DT`/`FWM_0009E`）・採番・後処理（`SP_UPDALL`等）・完了後状態
- **(L)** 親子グリッド連動・仮想スクロール（該当画面のみ）

---

## 1. 全8画面 サマリ一覧

| 画面ID | 画面名 | 🔴 業務/データ整合性 | 🟠 入力チェック/文言/制御 | 🟡 UI/操作性/表示 | 主な重点不整合（抜粋） |
|---|---|---:|---:|---:|---|
| **MCM0015U** | ブランドマスタ | 6 | 5 | 5 | 登録時削除チェックで誤文言＋`{0}`未展開、`BIKO`空文字保存、参照権限`Shift+Space→Space`編集突破、非No列のセル離脱検証欠落、削除後ラジオ残留 |
| **MCM0016U** | 製造メーカーマスタ | 4 | 5 | 3 | 新規行`No`採番が削除保留行を除外せず、保守会社コンボの記号`Ｘ`＆TRIM欠落、再読込時リスナー重複、必須文言が`FWM_0001E`不一致、コンボ列ソートが表示名順 |
| **MCM0017U** | 取引先マスタ | 6 | 6 | 2 | 桁数チェックがUTF-16文字数、末尾未確定行を削除できてしまい追加不能化（`FWM_0019E`欠落）、開始/終了曜日に不要ブランク、`getScreenTitle()`誤記「品目/単価マスタ」、削除確認文言不一致 |
| **MCM0018U** | 取扱機器マスタ | 6 | 7 | 4 | 親行往復で`originalMakerhosyuDt`上書き→`SP_UPDALL`相当スキップ、新規行`No`手入力が自動採番で上書き/消去、仮想スクロール復元漏れ、親/子削除チェック仕様・文言不整合、桁数UTF-16＆「メーカ保守日」脱字 |
| **MCM0019U** | 機器分類マスタ | 5 | 6 | 6 | `個体管理あり`拒否復元後もDirty/modified残存、参照権限`Shift+Space→Space`編集突破、末尾セル`Tab`→登録ボタン`Enter`無反応、`blank-row`の`Space`昇格漏れ、担当者名解決なし |
| **MCM0022U** | 店舗マスタ | 5 | 7 | 5 | 新規行「無効」のみチェック無視、行削除後ラジオ残留、テキスト編集中`beforeunload`打消し、`No<=0`サーバー空行スキップ、空白のみ`No`で`FWM_0003E`、キーボード操作多数未整備 |
| **MCM0023U** | 保守会社マスタ | 7 | 9 | 3 | 非JSON 200応答で登録完了誤表示＆入力破棄、行削除後選択残留、`SYSDATETIME()`ナノ秒排他抜け＋二重UPDATE、削除参照テーブル拡張、既存改行/フラグ消失、グリッド外セル離脱検証欠落、参照権限時グリッド操作全面停止 |
| **MCM0024U** | システム定義 | 2 | 3 | 3 | `BIKO`空文字保存、最終行不正値`Enter`→復元後にDirty残存（不要UPDATE実行）、サーバー全角空白未考慮・内部例外露出、16桁超数値ソート精度劣化 |

---

## 2. 8画面横断の共通不整合（共通原因・横展開漏れ）

> [!IMPORTANT]
> 個別画面の修正が他画面に横展開されていないケース、および共通JSの仕様が原因で複数画面同時に発生している不整合が多数あります。共通部から直すことで効率的に解消できます。

1. **参照権限時のキー操作・編集制御の不整合（全8画面）**
   - [mcm-readonly-grid.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm-readonly-grid.js#L135-L142):
     - **L135** が `.row-select` ラジオ上のキーを素通しするため、**MCM0015U / MCM0019U** では参照権限でも `Shift+Space` → `Space` でセル値 `" "` 上書き・チェック切替ができてしまう。
     - **L142** が `!e.altKey && k.length === 1` を一律遮断するため、**MCM0016U / MCM0017U / MCM0018U / MCM0022U / MCM0024U** では参照権限時に `Shift+Space` 行選択が動作しない。
     - **MCM0023U**（[mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L362)）は `!canUpdate` でイベント登録自体をスキップするため、参照権限時にセル選択・矢印移動・`Ctrl+C` コピーが全面的に使えない。
2. **既存行「行削除」後に選択状態が解除されず、連続押下で非表示の削除済み行が再対象になる（0015U / 0019U / 0022U / 0023U）**
   - 非表示（`display: none`）化時に `.row-select.checked = false` / `row-selected` 除去を行っていないため、直後に再度「行削除」を押しても `FWM_0017E` にならず、削除済み行に対して削除チェックと確認ダイアログが再実行される。
3. **セルエラー復元時に `rowStatus="modified"` / Dirty フラグが誤って残る（0015U / 0018U / 0019U / 0023U / 0024U）**
   - 値復元時に `input` イベントを発火して `markModified` を再実行している、または `markModified` 後の復元時にステータスを戻さないため、未変更行に不正値を打って元に戻っただけで閉じる確認（`FWM_0016G`）が出て、登録時に不要な DB UPDATE（更新日時/更新者上書き）が走る。
4. **文字列桁数チェックの Shift_JIS バイト数 vs UTF-16 文字数の不統一（0017U / 0018U）**
   - VB（[CPValidateUtilty.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/UTILITY/CPValidateUtilty.vb#L75-L84)）は全画面 Shift_JIS バイト数（`IsCheckMaxByte`）。0015U/0016U/0019U/0022U/0023U/0024U は Shift_JIS 化済みだが、**MCM0017U・MCM0018U** のみ JS/Java ともに UTF-16 `.length` のまま（全角で最大2倍の文字数が通る）。
5. **空文字 `""` → `NULL` 保存の欠落（0015U / 0016U / 0017U親 / 0024U）**
   - VB（Oracle）は空文字を `NULL` として保存。**MCM0015U・MCM0024U** の `BIKO` は JS・Java とも `""` のまま SQL Server へ保存され、**MCM0016U・MCM0017U親** も Java 層に `emptyToNull` 防御がない。
6. **補助エンドポイントのサーバー側「機能ID単位」更新権限チェック欠落（0015U / 0017U / 0022U / 0023U）**
   - 0015U `/deletable`、0017U `/validate`、0022U `/checkDelete`（および `/update` の `AuthorityException` HTMLリダイレクト）、0023U `/delete-check`（`ROLE_UPDATE` のみで機能ID判定なし）で、参照専用ユーザーがAPIを直接呼び出せる状態。
7. **グリッド外クリック・端Tab・セル離脱検証の抜けと移動制御の不統一（全8画面）**
   - **MCM0015U / MCM0023U** はグリッド外クリック時に `No` 以外のセル離脱検証が走らない。**MCM0018U** はグリッド外 `mousedown` リスナ自体がない。
   - **MCM0016U / MCM0017U / MCM0022U / MCM0023U** は単一セルエラー時に移動阻止する箇所があり、VB（`DataError`: `e.Cancel=False` で復元＋移動許可、`RowValidating`: `e.Cancel=True` で行移動阻止）と不一致。
8. **メッセージ文言・見出しの `CPMessage.xml` 不一致（0015U / 0016U / 0017U / 0018U）**
   - 0015U 登録時 `MSG_0009E`（`{0}`未展開＋旧文言）、0016U・0018U 必須チェック文言（`未入力の必須項目があります`）、0017U 行削除確認文言（`選択した〜を削除します`）、0018U 「メーカ保守日」脱字・削除チェック独自文言。
9. **UI・操作性の横展開ギャップ（複数画面）**
   - **Tab 順**: 8画面すべてで「閉じる」ボタンがヘッダ先頭にあり、VB（[CPBaseForm.Designer.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/CONTAINER/CPBaseForm.Designer.vb#L48-L85) の末尾配置）と逆。0015U/0019U/0022U/0023U では Tab で不可視ラジオにフォーカスが落ちる。
   - **担当者名解決**: 0017U・0019U に旧ログインID→担当者名解決が未実装。0016U・0024U の `ThreadLocal` は `remove()` 未呼び出し。
   - **初期表示スピナー**: 0015U・0017U・0023U にはあるが、0016U・0019U・0022U 等に未設置。

---

## 3. 画面別 詳細不整合一覧

### 3.1 MCM0015U（ブランドマスタ）

#### 🔴 業務 / データ整合性
1. **[J/H] 登録時の削除使用中チェックで誤文言＋未展開の `{0}` が返る**
   - VB: [Mcm0015uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/10_MASTER/MCM0015U/Mcm0015uScreen.vb#L162) / [CPMessage.xml](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/CPMessage.xml#L32) → `ブランド情報として、既に使用されている為、削除する事が出来ません。`
   - 新: [Mcm0015uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0015uService.java#L145) が `getMsg("mcm0015u.msg.0009", MSG_USED_IN_KOSEI)` を呼ぶが、[messages_mcm0015u.properties](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/messages_mcm0015u.properties#L10) が優先され `ブランド情報として、他のテーブルで使用されているため削除できません。（ブランドID={0}）` がそのまま表示される。
2. **[A/E] 参照権限時に `Shift+Space` → `Space` でセル値上書き・チェック反転が可能**
   - 新: [mcm-readonly-grid.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm-readonly-grid.js#L135) ＋ [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L2696-L2713)。
3. **[A/J] `GET /mcm0015u/deletable` にサーバー側更新権限チェックなし**
   - 新: [Mcm0015uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0015uController.java#L192-L209)。
4. **[K] `BIKO`（備考）の空欄が `NULL` ではなく空文字 `""` で保存される**
   - 新: [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1685) → [Mcm0015uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0015uService.java#L607)。
5. **[K] Ajax登録完了後に `defaultValue` / `defaultChecked` が更新されない**
   - 新: [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1601-L1643)（`applyRowData`）。リロードなしで続けて編集→エラー復元すると登録前の古い値に戻る。
6. **[G/I] サーバー側 `/update` に変更なしチェック（`FWM_0010E`）がなく、`unchanged` 行も未検証**
   - 新: [Mcm0015uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0015uController.java#L131-L171)・[Mcm0015uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0015uService.java#L429)。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[F/E] グリッド外クリック・`Ctrl+Enter`・最下行 `Enter` で `No` 以外の4列のセル離脱検証が走らない**
   - 新: [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L2264-L2270)（`stopEdit` が `revertInvalidNo` のみ。MCM0019U 通番941 相当が未適用）。
2. **[G/I] 登録ボタン押下時のチェック順が VB と逆（入力チェックが先、変更なし `FWM_0010E` が後）**
   - VB: [CPCoreUserControl.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/CONTAINER/CPCoreUserControl.vb#L1012-L1018) ／ 新: [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1506-L1566)。
3. **[I] セルエラー復元後も `rowStatus="modified"`・`isDirty=true` が残る**
   - 新: [mcm0015u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0015u.js#L100-L108) ＋ [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L873)。
4. **[J] 行削除後に非表示削除行の `.row-select` が `checked` のまま残る**
   - 新: [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1753-L1767)。
5. **[D] 数値列ソートが `parseVbDecimal` ではなく `parseFloat` 依存**
   - 新: [mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1957)。

#### 🟡 UI / 操作性 / 表示・残骸
- 非編集セルへの右クリック貼付・D&D が有効（[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L2632)）
- Tab 順が VB と逆（「閉じる」先頭）＆グリッド進入時に隠しラジオへフォーカス（[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L304-L432)）
- 未確定新規行で1文字入力した直後に `▶` 選択可（VBは `Detached` 中 `FWM_0019E`：[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1239-L1240)）
- 選択行削除→登録完了後に `▶` が消える（[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0015u/index.html#L1468)）
- 未使用残骸：[templates/templates/mcm0015u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/templates/mcm0015u/index.html)、[mcm0015u_add.css](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/css/mcm0015u_add.css)、[mcm0015u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0015u.js#L22-L182) のデッドコード、[messages_mcm0015u.properties](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/messages_mcm0015u.properties#L10-L28)。

---

### 3.2 MCM0016U（製造メーカーマスタ）

#### 🔴 業務 / データ整合性
1. **[C] 新規行 `No` 自動採番（`assignNoForRow`）が削除保留行を除外していない**
   - VB: [Mcm0016uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/10_MASTER/MCM0016U/Mcm0016uScreen.vb#L129)（`Compute("MAX(HYOJIJUN)")` は削除行除外）。
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L1639-L1646) が `row.style.display === "none"` / `row-deleted` を除外していないため、最大 No の行を削除直後に空行選択すると削除行の `MAX+1` になる。
2. **[B] 保守会社コンボ表示名の無効プレフィックス文字・`TRIM` の不一致**
   - VB: [McmHoshugaishaDataTable_Sql.xml](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/20_COMMON/DATATABLE/McmHoshugaishaDataTable_Sql.xml#L5) は `'× '`（U+00D7）＋ `TRIM(...)`。
   - 新: [Mcm0016uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0016uService.java#L168-L169) は `N'Ｘ '`（U+FF38）かつ `TRIM` なし（空文字事業所名時に末尾空白残留・NULL結合リスク）。
3. **[K] 登録後再読込で `setupYukoCheck` リスナーが重複蓄積＆削除済み親IDのフォールバック欠如**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L4379)（`#makerTable` に毎回バインド）、[Mcm0016uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0016uController.java#L130-L144)（存在しない `selectedSeizomakerId` でも採用）。
4. **[K] Java 層の `emptyToNull` 欠如**
   - 新: [Mcm0016uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0016uService.java#L515)（JS では変換済みだがサーバー側防御なし）。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[G/H] 必須チェック文言が VB（`FWM_0001E`）と不一致（JS・Java 両方）**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L3013)・[Mcm0016uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0016uService.java#L409-L427) → `未入力の必須項目があります。(...)`（VB は `{0}は必ず入力してください。`）。
2. **[H] 登録時 `/update` の `MSG_0009E` 表示見出し・アイコンが `"入力エラー"` / `i` になる**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L4285)（VB は `"削除エラー"` / 警告 `!`）。
3. **[G/I] 登録時のチェック順が VB と逆（必須チェックが先、変更なし `FWM_0010E` が後）**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L4165-L4170)。
4. **[D] 保守会社名コンボ列のソートが表示名順（VB はバインド値 `HOSHUGAISHA_ID` 順）**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L607)（`data-sort-type="code"` 未付与）。
5. **[G] `No` 負数入力時の文言が JS（`FWM_0003E`）と Java（`FWM_0002E`）で不整合**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L2958) vs [Mcm0016uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0016uService.java#L451-L452)。
6. **[F/H] 単一セル離脱エラーで移動阻止（VB は復元＋移動許可）、`messages.properties` の `FWM_0001E`/`FWM_0015E` 独自定義**
   - 新: [mcm0016u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0016u/index.html#L2096-L2128)・[Mcm0016uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0016uController.java#L257)。

#### 🟡 UI / 操作性 / 表示
- `ThreadLocal tantoNameCache` の `remove()` 未実施（[Mcm0016uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0016uController.java#L402-L426)）
- 初期表示スピナー未設置
- `SeizomakerkoseiEntity` に `schema = "MCM"` 省略（[SeizomakerkoseiEntity.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/entity/SeizomakerkoseiEntity.java#L21)）
- `F4`/`Alt+↓`・非編集 `Ctrl+C`・`Ctrl+Enter` 未実装、Tab 順「閉じる」先頭、参照権限時 `Shift+Space` ブロック（共通）。

---

### 3.3 MCM0017U（取引先マスタ）

#### 🔴 業務 / データ整合性
1. **[G] 文字列桁数チェックが UTF-16 文字数（Shift_JIS バイト数でない：JS・Java 両方）**
   - VB: [CPValidateUtilty.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/UTILITY/CPValidateUtilty.vb#L79)（Shift_JIS バイト数）。
   - 新: [mcm0017u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L2940)・[Mcm0017uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0017uService.java#L550) とも `.length` 判定。
2. **[J] 末尾の未確定新規行（空行）を行削除できてしまい、再読込まで新規追加不能になる（`FWM_0019E` 欠落）**
   - VB: [CPDataGridView.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/COMPONENT/CPDataGridView.vb#L1031-L1053)（`FWM_0019E`）＋ `CPButtonDataGridViewRemoveRows.vb:118`（`Not row.IsNewRow`）。
   - 新: [mcm0017u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L2427-L2440)・[L2574-L2602](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L2574-L2602) にガードなし。
3. **[G] `開始曜日`・`終了曜日` コンボに不要なブランク行が含まれる**
   - VB: [McmHosyujikanYobiDataTable.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/20_COMMON/DATATABLE/McmHosyujikanYobiDataTable.vb#L14)（開始/終了はブランクなし、例外曜日のみブランクあり）。
   - 新: [Mcm0017uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0017uController.java#L371-L380)・[mcm0017u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L727-L736) は3列すべて先頭ブランク付き。
4. **[A] `Mcm0017uController.getScreenTitle()` が `"品目/単価マスタ"` と誤記**
   - 新: [Mcm0017uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0017uController.java#L639-L641)（画面HTMLは直書きのため表示は取引先マスタだが Model 属性 `screenTitle` が別画面名）。
5. **[K] 親テーブル（取引先）の Java マッパーに `emptyToNull` が欠落**
   - 新: [Mcm0017uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0017uService.java#L1399-L1433)（子1・子2は適用済みなのに親のみ未適用）。
6. **[B] 監査列（登録者・更新者）の旧ログインID → 担当者名解決が未実装**
   - 新: [Mcm0017uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0017uService.java#L124-L243)。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[H/J] 行削除確認文言が3グリッドとも VB（`FWM_0013G`）と不一致**
   - 新: [mcm0017u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L2584-L2635) → `"選択した取引先/窓口行/保守時間行を削除します。よろしいですか？"`（VB は `"行を削除します。よろしいですか？"`）。
2. **[F] `<select>` 必須列のエラー復元で `defaultSelected` フォールバックが欠落**
   - 新: [mcm0017u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L4540-L4544)・[L4922-L4926](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L4922-L4926)・[L3218](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L3218)。
3. **[G] `HOSYUJIKAN_DT`（保守時間）の `mask="JIKAN"`（`FWM_0014E`）未実装**
   - VB: [CPValidate.xml](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/10_FRAMEWORK/CPValidate.xml#L72)（`-1` 等は `FWM_0014E`） ／ 新: JS は `FWM_0003E`、Java は `MSG_0012E`。
4. **[G] 子1・子2 の Java 空行判定 `isEmpty()` が全角空白（U+3000）を除去しない**
   - 新: [Mcm0017uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0017uService.java#L1540)（同 L536 `isBlankVb` は `strip()` で不一致）。
5. **[H] `showServerMessageOnce` の完了メッセージ見出しが `"入力エラー"` で上書きされるバグ**
   - 新: [mcm0017u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0017u/index.html#L3712-L3715)。
6. **[A] `/loadChildren` の `setCommonAttributes` 欠落、`/validate` の `requireUpdateAuthority` 欠落**
   - 新: [Mcm0017uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0017uController.java#L125-L140)・[L469-L495](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0017uController.java#L469-L495)。

#### 🟡 UI / 操作性 / 表示
- 必須列見出し（`th.col-required`）が太字でない（VB `CPDataGridView.vb:139-152` は Bold）
- 3 Entity の `@Table` に `schema = "MCM"` 省略
- 共通キー操作（`F4`/`Alt+↓`・非編集 `Ctrl+C`・`Ctrl+Enter`）、Tab 順「閉じる」先頭、参照権限時 `Shift+Space` ブロック。

---

### 3.4 MCM0018U（取扱機器マスタ）

#### 🔴 業務 / データ整合性
1. **[K/L] 親行切替往復で `originalMakerhosyuDt` が上書きされ、`SP_UPDALL` 相当処理がスキップされる**
   - VB: [Mcm0018uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/10_MASTER/MCM0018U/Mcm0018uScreen.vb#L252-L257)（`Original` 比較で `MakerHosyuUpdProcedure` 実行）。
   - 新: [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L746) の `k.originalMakerhosyuDt || k.makerhosyuDt` により、初期NULLの子行にメーカー保守日を入力→他親へ切替→元親へ戻ると `originalMakerhosyuDt` が入力値に書き換わり、[Mcm0018uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L711) の差分判定が偽になり `callMakerHosyuUpdProcedure`（`MCM_MA_KIKIKOTAIKANRI.KEIYAKUKIGEN_DT` 更新）が走らない。
2. **[C] 新規行の `No` 手動編集値が自動採番で上書き／離脱時に消去される**
   - 新: [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L876) が `.col-no` を除外するため `data-auto-no="1"` が解除されず、別列入力時に [L914](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L914) で上書き・行離脱時に [L1106](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1106) で消去される。
3. **[G/L] 仮想スクロール時、機器分類変更拒否（`MSG_0134E`）の復元値が仮想レコードに反映されない**
   - 新: [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L2241-L2251) ＋ [mcm0018u-virtual.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u-virtual.js#L173-L176)（`rowStatus="modified"`・`changeStatus="true"` も残存）。
4. **[J] 親・子行削除時の参照整合性チェック仕様・タイミング・文言の不整合**
   - VB: 親削除は `MCM_MA_ATSUKAIKIKI_KOSEI` のみ→`MSG_0022E`（[Mcm0018uScreen.vb](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/10_MASTER/MCM0018U/Mcm0018uScreen.vb#L374-L387)）、子削除は `MCM_MA_KIKIKOTAIKANRI` のみ→`MSG_0009E`（[L426-L438](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/10_MASTER/MCM0018U/Mcm0018uScreen.vb#L426-L438)）、最初1件で停止。
   - 新: 登録時 [Mcm0018uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L362-L419) は親に対し5つの `*_KIKIMEISAI` まで追加検査（行削除ボタン `/checkDeleteAtsukaikiki` と不一致）し、親・子とも VB にない独自文言 `MSG_ERR_DELETE_HAS_REFERENCE` を全件蓄積で返す。また `/api/kosei` 読込完了前の親削除で保留削除子IDの除外漏れリスク（[mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1962-L1972)）。
5. **[I/F] 入力エラー復元時に `input` 発火で `rowStatus="modified"`・Dirty が立つ**
   - 新: [mcm0018u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0018u/index.html#L2301) ＋ [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L338-L350)。
6. **[L] 仮想スクロールの `defaultValue` 未更新による他行値への誤復元リスク**
   - 新: [mcm0018u-virtual.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u-virtual.js#L120-L122)（`hyojijun` 以外の列がテンプレート先頭行の `defaultValue` のまま）。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[G/H] 文字列桁数チェックが UTF-16 文字数＆文言が「文字以内で」（JS・Java 両方）**
   - 新: [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1348-L1354)・[Mcm0018uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L482-L520)（VB は Shift_JIS バイト数・`{0}は{1}桁以下で入力してください。`）。
2. **[H] メーカー保守日エラー文言に長音「ー」脱字（`メーカ保守日は...`）**
   - 新: [Mcm0018uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L524)・[mcm0018u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0018u/index.html#L2090)・[mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1643)。
3. **[G/H] クライアント必須エラーが独自文言（`未入力の必須項目があります。（...）`）**
   - 新: [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1167-L1170)。
4. **[G] サーバー側 `isEmpty()` の全角空白（U+3000）未考慮・全エラー集約返却・退避子行のJS桁数チェック省略**
   - 新: [Mcm0018uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L320-L498)・[L1174](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L1174)・[mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1570-L1589)。
5. **[H] クライアント相関チェック（`MSG_0031E/0032E/0035E/0036E`）のダイアログアイコンが `i`（VB は警告 `!`）**
   - 新: [mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1606-L1651)。
6. **[F] グリッド外クリック時の `stopEdit`/`clearCellSel` 欠落＆`makerhosyuDt` blur 未検証**
   - 新: [mcm0018u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0018u/index.html#L2325-L2335)。
7. **[L] 仮想スクロール非表示行の必須エラー時、複数未入力の赤ハイライトが1列のみ**
   - 新: [mcm0018u-virtual.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u-virtual.js#L241-L251)・[mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L1550-L1554)。

#### 🟡 UI / 操作性 / 表示
- **キー操作**: グリッド内 `F4`/`Alt+↓` 不具合（`startEdit` 未呼出：[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0018u/index.html#L486-L488)）、検索欄 `F4`/`Alt+↓` 未実装、参照権限時の `Shift+Space` ブロック・2クリック `editing` 化・空行キー進入、非編集 `Ctrl+C`・`Ctrl+Enter`・既存行 `Esc` 取消・行選択時ナビキー・Tab順「閉じる」先頭＆グリッド進入時 `selectTd` なし。
- **ソート**: VB で `NotSortable` のコンボ4列・コントローラ列がソート可能。
- **記号・検索**: コンボ表示記号が `Ｘ`/`〇`/`　 `（VB は `×`/`○`/`　　`：[Mcm0018uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0018uService.java#L1143-L1158)）、検索候補の `％` ワイルドカード扱いとサーバーの不一致（[mcm0018u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0018u.js#L2469)）。
- **残骸**: [messages_mcm0018u_part1.properties](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/messages_mcm0018u_part1.properties)・[MCM_SP_MAKERHOSYU_UPD_stub.sql](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/db/MCM_SP_MAKERHOSYU_UPD_stub.sql)。

---

### 3.5 MCM0019U（機器分類マスタ）

#### 🔴 業務 / データ整合性
1. **[G/I] `個体管理あり` 変更が `MSG_0134E`/`MSG_0068E` で復元されても `rowStatus="modified"`・`isDirty=true` が残る**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L381-L383)・[L1995-L2032](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L1995-L2032)。未変更行で `FWM_0016G` や不要DB UPDATEが発生。
2. **[A/E] 参照権限時に `Shift+Space` → `Space` でセル値上書き・チェック反転が可能**
   - 新: [mcm-readonly-grid.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm-readonly-grid.js#L135) ＋ [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L2723-L2744)（既存行チェック反転時は `/kotaikanriCheck` 403）。
3. **[E] 末尾セルから `Tab` で「登録」ボタンへ移動すると `Enter` による登録が無反応になる**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L2897-L2914)（`clearSel()` せず `selTd` が残り、グリッド外フォーカスガードがないため `Enter`/矢印を奪う）。
4. **[G/I/C] `blank-row` の `個体管理あり` チェックの `Space` 昇格漏れ＆変更検知漏れ**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L1192-L1209)・[L1352](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L1352)・[L2922-L2923](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L2922-L2923)（`Space` は `change` のみ発火、かつ `isRowContentEmpty` がチェックを見ないため閉じる確認なしで破棄）。
5. **[B/K] 監査列（登録者・更新者）の旧ログインID → 担当者名解決が未実装**
   - 新: [Mcm0019uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0019uController.java#L95-L97)。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[I] `.row-select-label` に `data-mcm-ignore-dirty` がなく、`▶` 選択だけで `beforeunload` 発火（`syncDirtyFlag` も未実装）**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L345-L348)。
2. **[I] 既存行の `Esc` 取消・エラー復元後も `rowStatus="modified"` が残る、`data-auto-modified="1"` を `hasUnsavedChanges()` が除外しない**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L1351)・[L2856-L2865](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L2856-L2865)。
3. **[J] 行削除後に非表示削除行の `.row-select` が `checked` のまま残る**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L1363-L1420)。
4. **[F] 編集中キーボード移動時のセル検証エラーで移動が止まらず二重エラーになり得る**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L2892-L2893)。
5. **[G/E] 登録時エラーで `selTd` 更新せず `readonly` 欄へ直接 `focus()`（VB はセル選択＋登録ボタンフォーカス維持）**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L1972-L1975)。
6. **[D] No列ソートが `parseFloat` 依存**
   - 新: [mcm0019u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0019u/index.html#L2161)。

#### 🟡 UI / 操作性 / 表示
- 編集中 `PageUp`/`PageDown` 未実装、非編集・既存行 `Esc` 行取消未実装、新規行 `Esc` 取消直後の `No` 再採番なし、初期表示スピナーなし、Tab 順「閉じる」先頭＆隠しラジオ、新規登録時 `LocalDateTime.now()` の `.withNano(0)` 欠落（[Mcm0019uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0019uService.java#L401)）。

---

### 3.6 MCM0022U（店舗マスタ）

#### 🔴 業務 / データ整合性
1. **[C/I] 新規行で「無効」チェックのみ ON にした操作が完全に無視される**
   - 新: [mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L731-L764)（`isRowContentEmpty`/`isRowStarted` が `.yukou-check` を見ないため `FWM_0001E`/`FWM_0016G` とも発動せず）。
2. **[J] 既存行「行削除」後に選択解除されず、連続押下で削除済み行が再対象になる**
   - 新: [mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L1196-L1212)。
3. **[A] サーバー側権限チェックの不整合（`/update` の JSON 非返却・`/checkDelete` の無防備）**
   - 新: [Mcm0022uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0022uController.java#L100)（`try` 外で HTML リダイレクト化）、[L233-L244](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0022uController.java#L233-L244)（権限チェックなし）。
4. **[I] 既存行のテキスト編集中（blur前）に `syncDirtyFlag()` が `beforeunload` Dirty を打ち消す**
   - 新: [mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L2640)（`onchange` 前なので `hasUnsavedChanges()=false` → `markClean()` してしまう）。
5. **[C/G] サーバー側 `isRowEmpty()` が `No <= 0` の新規行を空行スキップする＆`unchanged` 行未検証**
   - 新: [Mcm0022uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0022uService.java#L87-L91)・[L345-L356](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0022uService.java#L345-L356)。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[F/G/H] `No` への半角/全角空白のみ入力で `FWM_0001E` ではなく `FWM_0003E` が出る**
   - 新: [Mcm0022uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0022uService.java#L118-L120)・[mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L1384-L1396)。
2. **[F/G] `No` に 7桁以上入力すると `__noLastValid` が不正値で汚染される**
   - 新: [mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L1348-L1381)。
3. **[F/H] 同行内別セル移動時の必須チェックで誤った列名が出る**
   - 新: [mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L898)（`buildRequiredMsg(tr)` に第2引数 `cur` 欠落）。
4. **[C/E] 末尾空行で `No` のみ手入力した場合、`blank-row` のまま昇格せず `Esc` 取消不可**
   - 新: [mcm0022u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L762-L1082)。
5. **[F] セル離脱時の移動阻止 vs 許可が列により不統一**（`No` は移動許可、他必須/桁数は阻止：[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L871-L908)）
6. **[G] 任意項目の全角空白のみ入力時のバイト数判定差**（[Mcm0022uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0022uService.java#L137)）
7. **[G] エラー後フォーカス復帰で `selTd`/`editing`/`armed` が未同期**（[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L887-L2043)）

#### 🟡 UI / 操作性 / 表示
- **キー操作未整備**: `Ctrl+C`・`Ctrl+A`・`Ctrl+Space`・`Ctrl+Enter`・編集中 `PageUp/Down`・`Shift+Space` 後列保持・`▶` 行選択中 `Space` 抑止が未実装、非編集 `Ctrl+V` が上書き開始、グリッド外クリック後の `rowSnapTr` 未リセット（[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0022u/index.html#L2335-L2562)）。
- **Tab 順・初期表示・参照権限**: Tab 順「閉じる」先頭＆隠しラジオ、初期表示スピナーなし、初期表示直後の先頭 `No` 1クリック即編集、参照権限時の2クリック `editing` 化＆`Shift+Space` ブロック、特殊表記 `No` のソート `NaN` ＆未完成新規行のソート混入。

---

### 3.7 MCM0023U（保守会社マスタ）

#### 🔴 業務 / データ整合性
1. **[K] セッション切れ等の非 JSON 200 HTML 応答時に「登録を完了しました。」を誤表示しリロードで入力破棄**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L693-L710)（`Content-Type` 未検査＋空JSONフォールバック）。
2. **[J] 既存行「行削除」後に `row-selected` 等が解除されず、連続押下で削除済み行が再対象になる**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L390-L393)。
3. **[K] 楽観排他：`SYSDATETIME()` ナノ秒保存による `datetime2(0)` 同一秒排他抜けリスク＋二重 UPDATE**
   - 新: [Mcm0023uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0023uService.java#L172-L216)・[HoshugaishaRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/HoshugaishaRepository.java#L47)（`ExclusiveLockKey.nextVersion` 未使用かつ `jdbcTemplate.update` 直後に `repository.save`）。
4. **[J] 削除使用中チェックの参照テーブル・列が VB より拡張されている（要方針確認）**
   - VB: [Mcm0023uDataSet.xsd](file:///C:/Users/teras/Desktop/MCM案件/MCM_作業用/30_APPLICATION/10_MASTER/MCM0023U/Mcm0023uDataSet.xsd#L209-L211) は `MCM_TK_TENKEN.HOSHUGAISHA_ID` のみ。
   - 新: [Mcm0023uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0023uService.java#L47-L58) は `MCM_MA_SEIZOMAKER_KOSEI.HOSHUGAISHA_ID` と `MCM_TK_TENKEN.YAKANHOSHUGAISHA_ID` も拒否対象に追加。
5. **[K] 既存行更新時に未編集列の改行文字および 0/1 以外の `YUKO_FLG` が消失する**
   - 新: [Mcm0023uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0023uService.java#L274-L283)（MCM0022U 通番1006/1007 相当の保護なし）。
6. **[G/H/K] 新規登録が JPA `save()`（`merge`）実行かつ `DuplicateKeyException` → `FWM_0020E` 未ハンドリング**
   - 新: [Mcm0023uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0023uService.java#L226-L238)・[Mcm0023uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0023uController.java#L106-L123)。
7. **[A] `GET /mcm0023u/delete-check` に機能ID単位の更新権限チェック欠落**
   - 新: [Mcm0023uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0023uController.java#L62-L65)（`@PreAuthorize("hasRole('UPDATE')")` のみ）。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[F] グリッド外クリック・端 `Tab` 時のセル離脱チェック欠落（`No` 以外が未検証放置）**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L1810-L1870)。
2. **[F/I] 不正 `No` 編集中に「登録/行削除/閉じる」をクリックするとエラーと確認ダイアログが二重表示**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L647-L737)・[L1867-L1870](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L1867-L1870)（`blockOutsideClick` 相当なし）。
3. **[C/G/I] 新規行に半角/全角空白のみ入力しても昇格せず必須エラーが出ない**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L197-L359)。
4. **[C/E] 新規行 `Esc` 取消直後に同行へ再入力すると `No` が空欄のまま新規行になる**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L312-L328)。
5. **[C] 末尾空行で `No` のみ手入力して他行へ移動すると無言で消去される**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L765-L776)。
6. **[E/H] 未確定新規行（`blank-row`）への `▶` クリック・`Shift+Space` で `FWM_0019E` が出ない**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L371-L375)。
7. **[I] 既存行の不正入力復元後も `rowStatus="modified"`・`dirty=true` が残る**
   - 新: [mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L341-L647)。
8. **[I] `common.js` の `beforeunload` Dirty と画面 `dirty` が非同期**（`▶` 選択で誤発火、Space無効切替・行削除で未発火：[mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L1208-L1214)）
9. **[F/G] セル離脱時の移動挙動不統一＆エラー後フォーカス内部状態未同期**（[mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L1305-L1373)）

#### 🟡 UI / 操作性 / 表示
- **参照権限（`"1"`）時にグリッド上の選択・キー移動・`Ctrl+C`・`▶` 行選択が全面的に動作しない**（[mcm0023u.js](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/static/js/mcm0023u.js#L362-L1888)）
- Tab 順「閉じる」先頭＆隠しラジオ、右クリック貼付有効、グリッド外後の `rowSnapTr` 未リセット、未完成新規行のソート混入。

---

### 3.8 MCM0024U（システム定義）

#### 🔴 業務 / データ整合性
1. **[K] `BIKO`（備考）を空欄にして更新すると `NULL` ではなく空文字 `""` が DB に保存される**
   - 新: [mcm0024u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0024u/index.html#L940) → [Mcm0024uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0024uService.java#L279)。
2. **[F/I] 最終行で不正値 `Enter` 確定→グリッド外復元しても `isModified`/`data-row-modified="1"` が残る**
   - 新: [mcm0024u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0024u/index.html#L1867-L1869)・[L1438-L1456](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0024u/index.html#L1438-L1456)。閉じる確認（`FWM_0016G`）や不要 DB UPDATE が走る。

#### 🟠 入力チェック / 文言 / エラー制御
1. **[G] サーバー側 `validate()` の全角空白（U+3000）未考慮、`toBd()` の未トリム、全エラー集約返却**
   - 新: [Mcm0024uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0024uService.java#L114-L124)・[L188-L216](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0024uService.java#L188-L216)。
2. **[H] サーバー予期せぬ例外時に `e.getMessage()` が画面ダイアログへ露出**
   - 新: [Mcm0024uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm0024uController.java#L102)。
3. **[F] 編集中セルから他セルクリック時、`guardRowLeave` が `stopEdit()` より先に走り `editing` が残留**
   - 新: [mcm0024u/index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0024u/index.html#L1460-L1462)。

#### 🟡 UI / 操作性 / 表示
- `SYSTEM_NM` 列ソートで `parseFloat` 使用のため 16〜18桁数値で精度劣化（[index.html](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/resources/templates/mcm0024u/index.html#L1154)）
- キー操作：参照権限時 `Shift+Space` ブロック・2クリック `editing` 化、非編集 `Ctrl+C`・`Ctrl+Enter`・既存行 `Esc` 行取消・行選択時ナビキー・Tab順「閉じる」先頭＆グリッド進入時 `selectTd` なし
- `Mcm0024uService.tantoNameCache`（ThreadLocal）の `remove()` 未呼び出し（[Mcm0024uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm0024uService.java#L78-L96)）。

---

## 4. ⚪ 意図的改善・確認済み一致点（抜粋）

- **画面基本・表示**: 画面見出し・列構成（0017Uのサーバー側 `getScreenTitle()` を除く）、初期表示 `ORDER BY HYOJIJUN`、担当者名（`TANTO_NK`）での `CREATED_BY`/`LASTUPDATE_BY` 保存は全8画面で概ね VB 準拠。
- **業務ロジックの主要一致**:
  - **MCM0017U**: `check_inputData`（24時時の例外非チェック含む）・ダイフク保守契約条件の曜日循環/包含判定（`McmHoshuJikanUtility` 移植）・時刻 `JIKAN_HUN` は VB 一致。さらに登録時の保守時間削除チェックで VB のバグ（`TORIHIKISAKI_ID` 誤渡し）を正しい `torihosyujikanId` へ改善済み。
  - **MCM0018U**: `callMakerHosyuUpdProcedure`（`MCM_MAEND_PAC.SP_UPDALL` 相当）自体は同一トランザクション内の直接 SQL として実装済み（ただし 3.4 🔴#1 のクライアント側 `originalMakerhosyuDt` 上書きバグで呼ばれない経路あり）。親付け替え禁止・採番重複 `FWM_0020E` も実装済み。
  - **MCM0019U**: `個体管理あり` 列のソート不可（通番930）・`COLLATE Japanese_BIN2` 厳密比較（通番942）・登録時の VB 完全準拠チェック順は一致。
  - **MCM0022U**: 削除チェックの参照テーブル2種（`MCM_UM_KIHON_MITSUMORI` → `MCM_UK_KIKAN`）順序・文言・改行/フラグ保護（通番1006/1007）は一致。

---

## 5. 判断・方針確認が必要な項目

1. **MCM0023U の削除時参照チェック拡張（3.7 🔴#4）**: VB は `MCM_TK_TENKEN.HOSHUGAISHA_ID` のみだが、新は `MCM_MA_SEIZOMAKER_KOSEI.HOSHUGAISHA_ID` と `MCM_TK_TENKEN.YAKANHOSHUGAISHA_ID` も削除不可にしている。データ整合性保護として新仕様を維持するか、VB 通りに合わせるか。
2. **MCM0018U の親削除時参照チェック範囲（3.4 🔴#4）**: VB は `MCM_MA_ATSUKAIKIKI_KOSEI` のみ（`MSG_0022E`）だが、新の登録時は5つの `*_KIKIMEISAI` まで追加チェック（独自文言）し、行削除ボタン側と食い違っている。VB 通り `KOSEI` のみ＋`MSG_0022E` に統一するか、5テーブルも含めて行削除ボタンと揃えるか。
3. **MCM0017U / MCM0018U の文字列桁数チェック（3.3 🔴#1 / 3.4 🟠#1）**: VB および他6画面に合わせて **Shift_JIS バイト数＋`FWM_0002E`（`桁以下で`）** に統一するか、SQL Server `nvarchar` 前提で UTF-16 文字数のままにするか。
4. **単一セル離脱エラー時のフォーカス移動（横断#7）**: VB（`DataError`: 値復元＋移動先へ移動。MCM0012U/0013U で採用済み）に統一するか、移動阻止（0016U/0017U/0022U/0023U の一部実装）を維持するか。
5. **修正範囲の優先度**: まずは 🔴（業務/データ整合性）と共通要因（`mcm-readonly-grid.js` 等）を優先修正し、🟠→🟡の順で進めるか。
