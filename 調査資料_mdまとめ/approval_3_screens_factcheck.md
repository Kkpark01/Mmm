# 審査・承認3画面 監査指摘（全62件）独立ファクトチェック＆修正仕分け

- **検証日**: 2026/12/25
- **検証方式**: 画面ごとに独立した3つのサブエージェント（`research`）が旧VBソース・Oracle DDL・移行SQL・現行 `mcm-web` ソースを直接再確認
- **元レポート**: [approval_3_screens_vb_audit.md](file:///C:/Users/teras/.gemini/antigravity/brain/a55eadd6-2185-49fc-8d2e-941e86da574e/approval_3_screens_vb_audit.md)

---

## 1. 全体サマリ（全62件）

| 画面ID | ✅ 事実 | ⚠️ 一部相違・補足 | ❌ 誤り | ①直す(優先) | ②直す(あとで) | ③要判断 | ④直さない | 計 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **MCM2008U** | 15 | 5 | 0 | **5** | 9 | 3 | 3 | **20** |
| **MCM1011U** | 10 | 6 | 0 | **3** | 5 | 3 | 5 | **16** |
| **MCM3001U** | 20 | 6 | 0 | **8** | 10 | 4 | 4 | **26** |
| **合計** | **45** | **17** | **0** | **16** | **24** | **10** | **12** | **62** |

（※ `MCM3001U` はサブエージェントのテーブル実件数基準で集計：`①`8件 `R1,R3,R4,R5,R7,O1,O2,O3` / `②`10件 `R6,R8,O4,O6,O7,O8,Y3,Y4,Y5,Y7`。）

---

## 2. 主な訂正・補足ポイント

- **`MCM1011U` #1（`TKB.NONYUSAKI_NK` 欠落）**: **→ `④直さない`**。VB の `TKB` 絞込自体が主検索（`MAA.NONYUSAKI_NK`）と不整合な既存不具合（VBは非表示・未捺印のままDB状態のみ更新）。再現すると退行になる。
- **`MCM1011U` #2（`intValue()` 桁溢れ）**: **→ `②直す(あとで)`**。Java のサイレント切り捨ては事実だが、VB（`CPUserInfo.vb:42,48`）も32bit `Integer`（ログイン時 `OverflowException`）。
- **`MCM1011U` #14（捺印時 `MSG_0109E`）**: **→ `④直さない`**。VBで `MSG_0109E` が出るのはリンク押下時のみで、捺印時は COM 例外。
- **`MCM2008U` #18 / `MCM3001U` Y5（`KEIYAKUJIKANTAI` の `N2` 書式）**: どちらも DDL/`DataSet.xsd` 上は文字列型であり、WinForms `DataGridView` では `N2` 無視のため実質差異なし（負数金額 `¥-1,000` のみ事実）。
- **`MCM3001U` R9 / Y8**: R9 は意図的改善（`🔴` 過大 → `④直さない`）、Y8 の VB 誤定数は値が同一（`"1"`/`"2"`）で実害なし。
- **`MCM3001U` O2（`@InitBinder`）**: 基底 `BaseController.java:318-322` に `@InitBinder` はあるが `setAllowedFields`/`setDisallowedFields` が未設定で、`POST /search` の例外経路で偽造 `rows[*]` がセッション保存され得る。
- **`MCM3001U` R6（NULL 状態差戻し）**: UM 検索は `<> '0'` で NULL 除外済みだが、TK 検索は添付側で絞るため `TKA.SHONINJOTAI IS NULL` なら通常操作でも毎回失敗する。
- **`MCM3001U` Y1（追加エッジケース）**: UM 承認で常に `-1` を返すため、更新0件でも `"審査・承認を完了しました。"` になる。

---

## 3. ① 直す（優先）— 計16件

| # | 画面 | 元No | 内容・要点 |
|---:|---|---|---|
| 1 | MCM2008U | #1 | `MCM_UM_MITSUMORI` が `LEFT JOIN` 化＋`KINGAKU=NULL` で限度額素通り（`INNER JOIN` 化＋`null` 防御） |
| 2 | MCM2008U | #6 | `reject` 0件更新でも「差戻しを完了しました。」表示（処理件数判定・`MSG_0126E`） |
| 3 | MCM2008U | #7 | `reject` にサーバー側金額限度額チェックなし（`approve` と共通化） |
| 4 | MCM2008U | #8 | `approve` がセッション保持の古い `jotai`/`kingaku` を参照＋`syouninJotai` 非トリム比較 |
| 5 | MCM2008U | #11 | 生 `e.getMessage()` の画面露出（`open`/`search`/`approve`/`reject`） |
| 6 | MCM1011U | #4 | `Mcm1011uNatsuinService` の `ATOMIC_MOVE` フォールバックなし（非対応FSで承認全面停止） |
| 7 | MCM1011U | #5 | `MCM1005U` 遷移の単一スロット `mcm1005u.*` 競合＋`clearForwardAttributes` 漏れ |
| 8 | MCM1011U | #8 | 参照系（画面・検索・添付DL）の機能ID単位権限 fail-open 余地 |
| 9 | MCM3001U | R1 | `searchTenpo` の `MCM_UM_MITSUMORI` が `LEFT JOIN` 化（明細0件混入＋限度額素通り） |
| 10 | MCM3001U | R3 | `Mcm3001uTenpoNatsuinService`（`.xls`/`.xlsm`）図形欠落の無言スキップ（未捺印承認確定） |
| 11 | MCM3001U | R4 | 捺印時の同一実ファイル重複復元バグ・非原子書込み・Tx非活性時無言スキップ（`Mcm2008uNatsuinService` 同構造） |
| 12 | MCM3001U | R5 | 承認時の限度額チェックがセッション保持金額を参照（`lockTk`/`lockUm` でDB再取得要） |
| 13 | MCM3001U | R7 | 差戻し時に処理0件でも「差戻しを完了しました。」表示 |
| 14 | MCM3001U | O1 | `search`/`approve`/`reject` の `MCM1005U`/`MCM2003U` 権限未チェック＋両ラジオ無効時のTKフォールバック |
| 15 | MCM3001U | O2 | `setAllowedFields` 欠如による Mass Assignment（`search` 例外経路での `rows[*]` 保存） |
| 16 | MCM3001U | O3 | `GET /mcm3001u/attachment` が `tenpuId` の画面表示所属を未検証 |

---

## 4. ② 直す（あとで）— 計24件

- **MCM2008U（9件）**: #2 `ORDER BY LASTUPDATE_DT ASC` NULL順、#3 楽観排他・`SYOUNIN_JOTAI IS NULL` 時 `WHERE` 不整合、#4 `MCM_MO_TANTO` `LEFT JOIN` 重複リスク、#9 `.trim()` / `isBlank()` → `isBlankVb()`、#12 `checkedIds` `null` 要素 NPE、#13 2段階リダイレクトで Flash `"error"` 消失、#15 添付不存在文言差（`MSG_0109E`）、#16 捺印 `extractLastName` 全角空白事前トリム漏れ（`strip()`）、#19 `TANTO_NK` 100桁 vs 50桁列長差
- **MCM1011U（5件）**: #2 限度額 `intValue()` 切り捨て、#6 検索 `.trim()`、#9 自画面複数タブ未分離、#10 `ORDER BY LASTUPDATE_DT ASC` NULL順、#16 検索失敗時 `markFresh` 未呼出（二重実行）・未使用定数
- **MCM3001U（10件）**: R6 差戻し `SHONINJOTAI`/`SYOUNIN_JOTAI` NULL 時失敗、R8 `mcm1005u.*` 衝突＋`clearForwardAttributes` 漏れ（※契約・解約監査と同時改修推奨）、O4 `link/mcm1005u` クエリ値無検証、O6 `isBlank()` → `isBlankVb()`、O7 生 `e.getMessage()` 露出・再検索失敗誤エラー、O8 `>5` タブ無排他再検索・`tabId` 未検証・`getSessionMutex` 未使用、Y3 `stampXssf` 図形ID/印刷属性未継承、Y4 `doReject` 事前確認条件差、Y5 負数金額 `¥-1,000` 表記、Y7 `MSG_0002E` 属性種別・捺印時 `"該当ファイルがありません。"` 文言差

---

## 5. ③ 要判断 — 計10件

- **MCM2008U（3件）**: #5 `search()` 並列クエリの Tx 外実行、#10 限度額 `null` 時 fail-open（VBはログイン例外）、#14 0件メッセージ（VB無表示 vs 現行文言 vs `MSG_0002E`）
- **MCM1011U（3件）**: #3 捺印対象拡張子（`.xls`/`.xlsm` 対象要否・判定元統一）、#7 UI（`TKG`）とサーバー（`TKA`）状態基準差（VBも同ねじれ）、#15 差戻し自動再検索・混在時全体エラー
- **MCM3001U（4件）**: R2 `ORDER BY` NULL逆転（TK/UM実データ有無確認後）、O5 権限・限度額 `null` の fail-open 共通方針、O9 自己承認・審査/承認フラグ制限（VB未実装）、Y1 UM 承認 `MSG_0090G`（更新0件時の `-1` 判定含む）

---

## 6. ④ 直さない — 計12件

- **MCM2008U（3件）**: #17 括弧正規化・拡張子判定元、#18 `N2`（文字列列）・`doReject`再検索・軽微ラベル/コメント、#20 メール省略
- **MCM1011U（5件）**: #1 `TKB.NONYUSAKI_NK`（VB側既存不具合）、#11 履歴キー24h化（改善）、#12 特殊Unicode空白のみ、#13 捺印対象 `IN ('1','2')`（改善）、#14 捺印時ファイル不存在文言（VBはCOM例外）
- **MCM3001U（4件）**: R9 履歴キー24h化・捺印対象 `IN ('1','2')`（改善）、Y2 メール省略、Y6 添付 `ORDER BY` 決定化（改善）、Y8 VB誤定数（同値で実害なし）
