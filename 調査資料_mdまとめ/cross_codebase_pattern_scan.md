# `src/main` 全体 横断パターン検索レポート

- **実施日**: 2026/12/26
- **規約ファイル**: [migration-rules.md](file:///C:/Users/teras/Desktop/MCM案件/migration-rules.md)
- **目的**: ここまでの監査で見つかった頻出不整合パターンを機械的に全 `src/main` へ横断検索し、**未監査画面（納入機器情報・システム・その他）の漏れ**も含めて一括可視化する。

---

## 1. 検出サマリ

| パターン | 規約ID | 検出規模 | 未監査画面での主な新規ヒット |
|---|---|---|---|
| **単一スロットセッション遷移キー** | `R-WEB-01` | 多数（`1005U`/`2003U`/`2004U`/`2005U`/`2006U`/`2007U`/`3005U` 向け） | **`Mcm3004uController:272` (`MCM3005U_DELIVERY`)**, **`Mcm2001uController:614` (`MCM1005U_TENPO_ID`)** |
| **`MenuEntryResetInterceptor` 衝突キー** | `R-WEB-02` | **4画面**（`_` なし） | **`Mcm1003uController:43` (`MCM1003U_TAB_STATES`)**（既知：`1009U`/`1010U`/`2008U`） |
| **fail-open 権限ヘルパー呼出** | `R-SEC-01` | `hasFunctionUpdateAuthority`: **4画面** / `kbn!=null ? ... : hasUpdateAuthority()`: **2画面** | **`Mcm0026uController:269`（パスワード初期化）**, **`Mcm3005uController:567`**, `Mcm1008uController:166`, `Mcm0023uController:66,95` |
| **`@InitBinder` 未設定の `@PostMapping` + Form** | `R-SEC-02` | **31画面**（`ModelAttr/Form=True`） | `Mcm0010u`〜`0026u`, `1001u`〜`1005u`, `1009u`/`1010u`, `2001u`〜`2003u`, `2006u`〜`2008u`, `3001u`, `3008u`（※実際にセッション保存→信頼する悪用経路の有無は個別精査要） |
| **生 `e.getMessage()` 画面露出候補** | `R-SEC-04` | **20画面以上**（業務例外以外も含む） | **`Mcm0011u:257`, `Mcm0012u:210,253,311,370`, `Mcm0024u:102`, `Mcm0025u:353`, `Mcm0026u:222`, `Mcm1002u:595,909`, `Mcm3006u:331`** |
| **Repository `.trim()` / `.isBlank()`（`isBlankVb` 未使用）** | `R-IO-01` | **14 Repository** | **`Mcm3004uRepository` (trim=1, isBlank=2)**, **`Mcm3006uRepository` (trim=5)**, `Mcm1001uRepository` (trim=5) |
| **`ATOMIC_MOVE` / `Files.write` / `registerRestore`** | `R-IO-03` | **3 Service のみ** | 新規ヒットなし（`Mcm1011uNatsuinService`, `Mcm2008uNatsuinService`, `Mcm3001uTenpoNatsuinService` のみ） |
| **`ORDER BY` あり（`CASE WHEN ... IS NULL` 0件）** | `R-DB-02` | **27 Repository** | `Mcm0021uRepository`(9), `Mcm1002uRepository`(12), `Mcm1001uRepository`(3), `Mcm3002uRepository`(1), `Mcm3003uRepository`(1), `Mcm3005uRepository`(1) 等（※DDL で NULL 許容確認が別途必要） |

---

## 2. 優先対応の候補（未監査画面からの新規発見を含む）

1. **【最優先・認可】`Mcm0026uController:269`（パスワード初期化）・`Mcm3005uController:567`・`Mcm1008uController:166`・`Mcm0023uController:66,95`**
   - `hasFunctionUpdateAuthority` の fail-open（`BaseController.java:193-202`）に依存している全呼出元。**特に `MCM0026U`（パスワード初期化）は共通化・fail-closed 化の優先度が高い**。
2. **【最優先・複数タブ】`Mcm1003uController:43` (`MCM1003U_TAB_STATES`)・`Mcm3004uController:272` (`MCM3005U_DELIVERY`)・`Mcm2001uController:614` (`MCM1005U_TENPO_ID`)**
   - `MCM1003U_TAB_STATES` は `MenuEntryResetInterceptor` で2タブ目オープン時に全削除される恐れあり（メニューURLが `/open` か `?menu=1` かは要確認）。
   - `Mcm3004uController` → `Mcm3005uController` も `MCM1006U` と同じ単一スロット受け渡し。
3. **【高・例外情報露出】`Mcm0012uController`（4箇所）・`Mcm0024uController:102`・`Mcm0025uController:353`・`Mcm0026uController:222`・`Mcm1002uController:595,909`・`Mcm2008u`/`3001u`/`3002u`/`3008u`**
   - `Mcm0019uController:158`（通番248）のように「例外の英文は画面に出さない」修正が既に他画面で入っているため、横展開漏れ箇所を統一できる。
4. **【高・横展開完了の容易さ】捺印サービス3本のみ**
   - `ATOMIC_MOVE` / `registerRestore` の問題は `Mcm1011uNatsuinService`, `Mcm2008uNatsuinService`, `Mcm3001uTenpoNatsuinService` の3ファイルに完全局所化されている（他画面への波及なし）。

---

## 3. Repository `.trim()` / `.isBlank()` 検出全14件
`Mcm1001uRepository` (5/0), `Mcm1005uRepository` (0/1), `Mcm1009uJdbcRepository` (3/0), `Mcm1011uRepository` (4/4), `Mcm2003uRepository` (1/1), `Mcm2004uJdbcRepository` (0/1), `Mcm2005uRepository` (1/3), `Mcm2006uRepository` (1/3), `Mcm2008uRepository` (5/4), `Mcm3001uRepository` (2/4), `Mcm3004uRepository` (1/2), `Mcm3006uRepository` (5/0), `Mcm3007uRepository` (6/6), `Mcm3008uRepository` (1/0)。

※ 業務ロジック上の正当な `trim()` や DB ID 以外の空白判定も含まれ得るため、改修時は「検索条件値かどうか」を個別確認すること。

---

## 4. `ORDER BY` あり・`CASE WHEN ... IS NULL` 0件（27 Repository）
`BrandRepository`(1), `KikibunruiRepository`(1), `KikimeisaiRepository`(1), `Mcm0021uRepository`(9), `Mcm1001uRepository`(3), `Mcm1002uRepository`(12), `Mcm1003uJdbcRepository`(1), `Mcm1003uViewRepository`(1), `Mcm1008uJdbcRepository`(2), `Mcm1009uJdbcRepository`(5), `Mcm1010uJdbcRepository`(5), `Mcm1011uRepository`(3), `Mcm2001uJdbcRepository`(4), `Mcm2008uRepository`(4), `Mcm3001uRepository`(6), `Mcm3002uRepository`(1), `Mcm3003uRepository`(1), `Mcm3005uRepository`(1), `McmTmKikanRepository`(2), `McmTmKikikoseiRepository`(2), `McmTmTankaRepository`(1), `McmTmTenkenRepository`(1), `NonyusakiRepository`(1), `PlantRepository`(2), `SeizomakerkoseiRepository`(1), `TantoRepository`(1), `TenpoRepository`(1)。
（※ 一部のみ補正済で `NULL_CASE > 0` の13 Repositoryは除外。列ごとの DDL NULL 許容判定は未実施。）
