# 支払い・保守点検2画面（MCM3002U / MCM3003U）独立ファクトチェック＆修正仕分け

- **検証日**: 2026/12/26
- **検証方式**: 画面ごとに独立した2つのサブエージェント（`research`）が旧VBソース・Oracle DDL・`search_tenken.sql`・実 `.xls` テンプレート（`MCM3005P`/`3001P` POI実測）・現行 `mcm-web` ソースを直接再確認
- **元レポート**: `参考_元レポート/payment_maint_2_screens_vb_audit.md`

---

## 1. 全体サマリ（全35件）

| 画面ID | ✅ 事実 | ⚠️ 一部相違・補足 | ❌ 誤り | ①直す(優先) | ②直す(あとで) | ③要判断 | ④直さない | 計 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **MCM3002U**（`3001P`/`3005P`） | 19 | 3 | 0 | **3** | 8 | 2 | 9 | **22** |
| **MCM3003U**（`3002P`/`3003P`） | 8 | 5 | 0 | **1** | 7 | 1 | 4 | **13** |
| **合計** | **27** | **8** | **0** | **4** | **15** | **3** | **13** | **35** |

※ 両画面とも DB 更新なし（参照・Excel出力専用）。支払額計算（`mcm_fn_siharai.sql` vs `Mcm3002uService`）と点検抽出26列・帳票マッピングは VB と一致しており、致命的な計算ミスや認可バイパスは確認されていない。

---

## 2. 横断的な追加発見（重要）
- `Mcm3006uRepository.java:427-428` のコメントは「`MCM_MO_KENGENKOSEI` 未登録は常時アクセス可（VBと同じ）」とあるが、実際の **VB `CPBaseForm.vb:427-434` は `GetAuthorityDivision` が null/空なら `FWM_0012` で拒否（fail-closed）** している。

---

## 3. ① 直す（優先）— 計4件
- **MCM3002U R-1**: `ORDER BY` NULL並び順不一致（`Mcm3002uRepository.java:103`。`KEIYAKU_NO`/`NONYUSAKI_CD`/`SUPPORT_ID` が DDL/LEFT JOIN 上 NULL許容）
- **MCM3002U R-2**: `MCM3005P` テンプレート `fitH=1` 未上書き（`Mcm3002uExcelService.java:99-100`。POI実測で `fitToPage=true, fitW=1, fitH=1, repeatingRows=null` → `fitHeight((short)0)` で解消）
- **MCM3002U O-3**: 残存 `/mcm3002u/search` の `catch (Exception)` 生 `e.getMessage()` 露出（`Mcm3002uController.java:98`。`L95,125,168` の業務 `IAE` 文言自体は安全）
- **MCM3003U #1**: `search_tenken.sql` の `DISTINCT` / `BRAND_NK` 結合 / `MAX(IRAIMEISHO4_NK)` が DB既定照合順序・空文字 `''` に依存（`L58-62, 347, 361-388`）

---

## 4. ② 直す（あとで）— 計15件
- **MCM3002U（8件）**:
  - `R-3`: 異常期間例外化は安全側。`9999-12-31` は `Repository:173`（`Date.valueOf(10000-01-01)`）で溢れ懸念（Oracleも同様）
  - `R-5`: N+1 金額算出の読取一貫性・性能（`READ_COMMITTED_SNAPSHOT` 要確認）
  - `O-2`: `fetch /output` 権限不足で `redirect:/menu` HTML（CSRF 403は Spring Security 既定 HTML）→汎用エラー文言
  - `O-4`: 単一セッションキー `MCM3002U_FORM`（通常 `fetch` 非干渉）
  - `O-5`: 非AJAX `/output` 時に全明細行を `HttpSession` へ格納（`Controller:142,145`）
  - `Y-1`: `MCM3005P` 合計行 `E:G` にテンプレート由来の上罫線 `THIN`（POI実測済）
  - `Y-7`: 初期年月 `YearMonth.now()`（AP時刻）vs VB DB日付（※`3003U` #10 と同パターン）
  - `Y-8`: `Controller`/`Repository`/`3005P` 印刷設定・罫線のテスト不足
- **MCM3003U（7件）**:
  - `#2`: `TENKENKANOYOBI` 空文字 `''` ソート（`search_tenken.sql:500`）・`MCM3002P` 行折返し（`ExcelService:131`）
  - `#3`: `fromTsuki=0001/01〜0002/01` は `DATEADD(MONTH,-13,@F)` で SQL Server 固有エラー（`9999/12` は VB も例外）
  - `#4`: 汎用 `IllegalArgumentException` 直接返却（現行7箇所は固定日本語文言）
  - `#5`: `fetch` 権限不足で `redirect:/menu` HTML（通常導線はGETで遮断済・直接POST時のみ）
  - `#8`: 0件時挙動に関する Java コメント誤記（`Controller:143,180-181`。実挙動は VB と一致）
  - `#9`: `MCM3003P` 11〜15列目見出しのコメント矛盾（`Mcm3003pConstants.java:32-34` vs `51-58`）
  - `#12`: `SXSSFWorkbook` `dispose()` → `close()` 順、`MCM3002P` 52列目の個別セル書式未コピー

---

## 5. ③ 要判断 — 計3件
- **MCM3002U R-6**: SQL Server 側 `MCM.MCM_TU_KEIYAKU_V` 定義がリポジトリ不在（実DB等価性確認要）
- **MCM3002U O-1**: `MCM_MO_KENGENKOSEI` 未登録/セッション欠落時 fail-open（全画面共通設計）
- **MCM3003U #6**: `SESSION_DENIED_FUNCTION_IDS` 欠落時 fail-open（VB `CPBaseForm.vb:427-434` は fail-closed）

---

## 6. ④ 直さない — 計13件
- **MCM3002U（9件）**: `R-4`（`.xls` ZIP・65,520件上限）、`R-7`（`3001P`無丸め vs `3005P` `HALF_EVEN`、VB継承）、`O-6`（`X-Requested-With` 他値）、`Y-2`（`3001P` 合計行 `B:J` 右寄せ）、`Y-3`（`TITLE_ROWS $9:$9`、`R-2` 修正で機能）、`Y-4`（シート名サニタイズ）、`Y-5`（`TORISYUTANTOSYA_NK` `TOP(1)` VB継承）、`Y-6`（`messages.properties` 直書き回避で VB 一致）、`Y-9`（`HARD_SEIBAN` `ISNULL` 防御）
- **MCM3003U（4件）**: `#7`（非JS経路のみ単一セッション）、`#10`（初期年月 `YearMonth.now()`）、`#11`（制御文字・特殊Unicode空白差のみ）、`#13`（`X-Requested-With` 隙間・旧Oracle `mcm_tk_tenken_v.sql` 外側 `BIKO` 漏れ）

---

## 7. 未確認事項
1. 実 SQL Server の照合順序、`MCM_TU_KEIYAKU_V` 定義、`READ_COMMITTED_SNAPSHOT` 設定
2. `MCM_MO_KENGENKOSEI` / `MCM_MO_KINO` における `MCM3002U` / `MCM3003U` 登録状況
3. 旧 VB 用 `.xlsx` 原紙における `MCM3005P` `fitH=1` 有無
4. `MCM3002P_定期点検DB登録データテンプレート.xls` / `MCM3003P_定期点検リストテンプレート.xls` のバイナリ実体（見出し・52列目2行目個別書式）
5. 実データの `SYURYO_DT=9999-12-31`・`TENKENKANOYOBI=''`・`BRANDSYOSAI_NK=''`・`KEIYAKU_NO IS NULL` 有無
