# 支払い関連・保守点検関連（MCM3002U / MCM3003U）VB vs Java 監査レポート

- **調査日**: 2026/12/26
- **対象画面・帳票**:
  - `MCM3002U`（支払い明細出力指示）＋ `MCM3001P`（発注確認書）・`MCM3005P`（支払い明細）
  - `MCM3003U`（保守点検出力指示）＋ `MCM3002P`（定期点検DB登録データ）・`MCM3003P`（定期点検リスト）
- **前提・確認結果**:
  - **両画面とも DB 更新なし（参照・Excel出力専用）**。
  - 支払額計算（`mcm_fn_siharai.sql` vs `Mcm3002uService.calculatePayment`）、点検抽出26列・5件折り返し/`●`・`formatSupportId`・必須/書式チェック・`CPMessage.xml` 文言はいずれも **VBと一致**。
  - `CPSettingInfo.GetSystemDate()` は `SELECT SYSDATE FROM DUAL` の DB 日付（静的キャッシュあり）であることを別調査で確認済み。
  - 実稼働 SQL Server の照合順序・`MCM_TU_KEIYAKU_V` 定義・`READ_COMMITTED_SNAPSHOT` 設定・`MCM_MO_KENGENKOSEI` 登録有無は未確認。

---

## 1. サマリ（2画面・全35件）

| 画面ID | 画面名 / 関連帳票 | 🔴 業務・データ整合性 | 🟠 入力チェック・権限・制御 | 🟡 UI・操作性・軽微 | 合計 |
|---|---|---:|---:|---:|---:|
| **MCM3002U** | 支払い明細出力指示（`3001P` / `3005P`） | 7 | 6 | 9 | **22** |
| **MCM3003U** | 保守点検出力指示（`3002P` / `3003P`） | 3 | 4 | 6 | **13** |
| **合計** | — | **10** | **10** | **15** | **35** |

---

## 2. 特に注意すべき主要ポイント

1. **`MCM3005P_支払い明細テンプレート.xls` の印刷設定 `fitH=1`（`MCM3002U` R-2）**: 実測で `fitToPage=true, fitW=1, fitH=1` が残っており、多数行でも縦1ページに強制縮小され、繰り返し行（9行目）が効かない。
2. **`MCM3002U` `ORDER BY` NULL 並び順不一致（R-1）**: `KEIYAKU_NO` / `NONYUSAKI_CD` / `SUPPORT_ID` が NULL 許容で、帳票の明細順・`No` 連番が VB/Oracle と逆転する。
3. **`MCM3003U` `search_tenken.sql` の照合順序・空文字 `''` 依存（#1, #2）**: `SELECT DISTINCT`・`BRAND_NK` 結合・`MAX(IRAIMEISHO4_NK)`・`TENKENKANOYOBI` ソート/グループ化で、CI/AI 照合順序や空文字 `''` により行統合・`'BRAND()'`・行分割が起き得る。
4. **年境界の `DATETIME2` オーバーフロー（`MCM3002U` R-3 / `MCM3003U` #3）**: `fromTsuki` `0001/01〜0002/01`、`toTsuki` `9999/12`、`SYURYO_DT=9999-12-31` で 500 エラー。
5. **共通制御（両画面共通）**:
   - `MCM_MO_KENGENKOSEI` 登録前提の fail-open 設計（`3002U` O-1 / `3003U` #6）
   - `fetch` 経由の権限不足時に `redirect:/menu` HTML が返り、FWM_0012E ではなく汎用エラー表示（`3002U` O-2 / `3003U` #5）
   - `IllegalArgumentException`（および `3002U` 残存 `/search` の `Exception`）の生 `e.getMessage()` 露出（`3002U` O-3 / `3003U` #4）

---

## 3. MCM3002U（支払い明細出力指示＋`MCM3001P` / `MCM3005P`）— 🔴7 / 🟠6 / 🟡9

### 🔴 業務・データ整合性
- **R-1**: `ORDER BY` NULL 並び順不一致（`Mcm3002uRepository.java:103`。`KEIYAKU_NO`/`NONYUSAKI_CD`/`SUPPORT_ID` が DDL/LEFT JOIN 上 NULL 許容。`TORIHIKISAKI_ID` NULL は例外拒否）
- **R-2**: `MCM3005P_支払い明細テンプレート.xls` の `fitH=1` 未上書き（縦1ページ強制縮小・9行目繰り返し無効。POI 実測確認済）
- **R-3**: 異常期間・境界値の扱い差（`SYURYO_DT < KAISI_DT` や `NULL` を例外化＝安全側、`SYURYO_DT=9999-12-31` は `plusDays(1)` でオーバーフロー懸念）
- **R-4**: 出力形式・配布方式差（`.xlsx` 個別保存 → `.xls` ZIP一括。HSSF 65,536行上限、`65,520` 件超でエラー）
- **R-5**: N+1 金額算出の読取一貫性リスク・性能（`Mcm3002uService.java:46-64`、`READ_COMMITTED_SNAPSHOT` 未確認）
- **R-6**: SQL Server 側 `MCM.MCM_TU_KEIYAKU_V` 定義がリポジトリ不在（等価性未確認）
- **R-7**: 2帳票間の端数丸め差（`3001P` 丸めなし vs `3005P` `HALF_EVEN`、VB継承）

### 🟠 入力チェック・権限・制御
- **O-1**: `MCM_MO_KENGENKOSEI` 登録前提の fail-open 設計（`ScreenAuthorityRegistry` 未登録）
- **O-2**: `fetch /output` 権限不足・CSRF 403 時に `/menu` HTML が返り汎用エラー表示（`GlobalExceptionHandler.java:89-94`）
- **O-3**: 残存 `/mcm3002u/search` の生 `e.getMessage()` 露出（`Controller:98`）および `IllegalArgumentException` 直接返却（`L95,125,168`）
- **O-4**: 単一セッションキー `MCM3002U_FORM`（通常 AJAX 経路は非干渉だが非 AJAX / 残存 `/search` で干渉）
- **O-5**: 非 AJAX `/output` 時に全明細行を `HttpSession` へ格納（肥大化リスク、`Controller:142,145`）
- **O-6**: `X-Requested-With` が `XMLHttpRequest` 以外の値でマッピング不一致

### 🟡 UI・操作性・軽微（9件）
- **Y-1**: `MCM3005P` 合計行にテンプレート `E10:G10` 由来の意図しない上罫線 `THIN`（POI 実測確認済）
- **Y-2**: `MCM3001P` 合計行 `B:J` 全列右寄せ（VBは `H` のみ）
- **Y-3**: `MCM3005P` `TITLE_ROWS` `$9:$9`（R-2 により現状未発揮）
- **Y-4**: シート名サニタイズ・重複連番（改善）
- **Y-5**: `TORISYUTANTOSYA_NK` サブクエリの `ORDER BY` なし非決定性（VB継承）
- **Y-6**: `messages.properties` キーずれを直書き回避（文言は `CPMessage.xml` 一致）
- **Y-7**: 初期年月 `YearMonth.now()`（AP時刻）vs VB DB日付
- **Y-8**: `Controller` / `Repository` / `MCM3005P` 印刷設定・罫線のテスト不足
- **Y-9**: `HARD_SEIBAN` `NULL` の空文字化（Excel出力時は実質差なし）

---

## 4. MCM3003U（保守点検出力指示＋`MCM3002P` / `MCM3003P`）— 🔴3 / 🟠4 / 🟡6

### 🔴 業務・データ整合性
- **#1**: `search_tenken.sql` L58-62 / L347 / L361-388 の `BRAND_NK` 結合・`MAX(IRAIMEISHO4_NK)`・`SELECT DISTINCT` が DB 既定照合順序・`''` vs `NULL` に依存（CI/AI 時や空文字混入時に行畳み込み・`'BRAND()'` の恐れ）
- **#2**: `TENKENKANOYOBI` 空文字 `''` のソート順（`search_tenken.sql:500`）および `MCM3002P` 行折り返し（`Objects.equals(null, "") == false`、`Mcm3003uExcelService.java:131`）
- **#3**: 許容年 `0001〜9999` の境界値（`fromTsuki=0001/01〜0002/01`、`toTsuki=9999/12`）で `DATETIME2` オーバーフロー（500 エラー）

### 🟠 入力チェック・権限・制御
- **#4**: 汎用 `IllegalArgumentException` の `e.getMessage()` 直接返却（`Mcm3003uController.java:157-158, 232-235`）
- **#5**: `fetch` 経由の権限不足時に `redirect:/menu` HTML が返り、FWM_0012E ではなく汎用エラー表示
- **#6**: `SESSION_DENIED_FUNCTION_IDS` 欠落時の fail-open 設計
- **#7**: 非 JS フォールバック経路のみ単一セッション属性 `MCM3003U_FORM`（通常 `fetch` 経路は非干渉）

### 🟡 UI・操作性・軽微（6件）
- **#8**: 0件時挙動に関する Java コメント誤記（実挙動は VB と一致）
- **#9**: `MCM3003P` 11〜15列目見出しのコメント矛盾（`Mcm3003pConstants.java:32-34` vs `51-58`、実装は見出し補完）
- **#10**: 初期年月 `YearMonth.now()`（AP時刻）vs VB DB日付
- **#11**: `isTrimChar` / `formatSupportId` の一部特殊 Unicode 空白差
- **#12**: `SXSSFWorkbook` の `dispose()` → `close()` 順序、`MCM3002P` 52列目の個別セル書式未コピー
- **#13**: `X-Requested-With` マッピング隙間・VB `mcm_tk_tenken_v.sql` 外側 `BIKO` 漏れ（Java/SQL Server側は取得済）

---

## 5. 未確認事項
1. 実 SQL Server 側 `MCM.MCM_TU_KEIYAKU_V` 定義、`READ_COMMITTED_SNAPSHOT` 設定、照合順序
2. `MCM_MO_KENGENKOSEI` / `MCM_MO_KINO` における `MCM3002U` / `MCM3003U` 登録状況
3. 旧 VB 用 `.xlsx` 原紙における `MCM3005P` `fitH=1` 有無
4. `MCM3002P_定期点検DB登録データテンプレート.xls` / `MCM3003P_定期点検リストテンプレート.xls` のバイナリ内部実体（Python `xlrd`/`olefile` 不在のため未直接解析。必要なら Java POI で確認可能）
5. 実データの `SYURYO_DT = 9999-12-31`・`TENKENKANOYOBI=''`・`BRANDSYOSAI_NK=''`・`KEIYAKU_NO IS NULL` 有無
