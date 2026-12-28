# 見積関連 差分一覧（No.1〜67）独立ファクトチェック結果

- **検証日**: 2026/12/25
- **検証方式**: 独立した4つの検証サブエージェント（`research`）が VB ソース・Oracle DDL（`database/10_tbl`, `40_view`）・現行 `mcm-web` ソース・実配備 `.xls` テンプレート（BIFF8直接解析）を再確認。
- **注意**: 列の NULL 許容性・PK は Oracle DDL 定義に基づく。実稼働 SQL Server DB 上の DDL 差異や実データ分布は未確認。

---

## 1. 検証結果サマリ（全67件）

| 判定 | 件数 | 対象No |
|---|---:|---|
| **✅ 事実（完全一致）** | **43件** | 2〜10, 13, 14, 16〜18, 21〜23, 26〜30, 32〜34, 37, 39, 40, 42, 44〜49, 52, 53, 55〜58, 60, 61 |
| **⚠️ 一部相違・補足（要訂正/再評価）** | **20件** | 1, 11, 12, 15, 19, 20, 24, 25, 31, 35, 36, 38, 41, 43, 50, 51, 54, 59, 66, 67 |
| **❌ 誤り・該当なし（誤検知）** | **4件** | **62, 63, 64, 65** |

---

## 2. 重要な訂正・再評価ポイント

### 2.1 ❌ 誤検知だったもの（4件）
すべて Oracle DDL 上で **NOT NULL / PK**、または直前で `WHERE ... IS NOT NULL` 除外済みのため、NULL 順逆転は起きない。
- **No.62（MCM1001U）**: `Mcm1001uRepository.java:134,164,240` — `NONYUSAKI_CD`, `SUPPORT_ID` とも NOT NULL（INNER JOIN）。
- **No.63（MCM1008U）**: `Mcm1008uJdbcRepository.java:71` — `SUPPORT_ID` NOT NULL、`PLANT_ID` PK。
- **No.64（MCM1002U1/U2）**: `Mcm1002uRepository.java:62,121,139,210,306,316,326,367` — 全8箇所とも NOT NULL または PK（L121 はスカラ副問合せ内 PK）。
- **No.65（MCM1003U）**: `Mcm1003uJdbcRepository.java:181-182` — 直前で `WHERE IRAITANTOSYA IS NOT NULL`。

### 2.2 ⚠️ 重要度が過大だったもの・反証が出たもの
- **No.11（MCM2005U→2003U 期間行消失）**: `mitsumoriRows` を DB 値で置換するのは事実だが、登録済み見積ではチェックボックスが `disabled` で編集不可、下書きからは MCM2005U を開けないため **実害なし**（🔴は過大）。なお `koseiRows` も復元済み。
- **No.25（MCM1005U 期間直接編集）**: **VB 側も Designer（`Mcm1005uTabControl.Designer.vb:995,1017`）で常時 `ReadOnly=True`** であり、連動処理は到達不能デッドコード。VB からの劣化ではない（🟠は過大）。
- **No.1（MCM2003U `CHOSEI_KIN` 未再計算）**: **VB 側も** `UpdateButtonShusei` では再計算せず差額加算するのみ（未再計算は新旧共通）。Java 固有差は負数時の `remainder(1000)`（負の剰余）と VB `Math.Floor`（0〜999）の差。
- **No.15（MCM2001P `shiftRows`）**: **原価表（52行）はループ後に Java（L1632-1644）で `SUM` 式を上書きしており非該当**。`shiftRows` 依存リスクは **総括原価（41行）・見積（34行）** のみ。
- **No.35（MCM1001P 明細0件時間帯の混入）**: 誤出力ロジック自体は事実だが、**VB 版にも全く同じバグあり**（新旧差分ではない）。また現行 `Mcm1002uService.java:2040-2044` は通常 `selectedKeiyakujikanId` で1件に絞られる。
- **No.38（MCM1001P 出力ソート順）**: VB の `SORT_JOKEN` が効いているのは `MCM_TM_MITSUMORI`（取引先別ファイル順）のみで、1取引先内の契約時間帯ループは VB でもソート未指定。
- **No.50（MCM1004U `TENKEN_SQL`）**: `MAE_HYOJIJUN`, `MAF_HYOJIJUN` とも Oracle DDL 上 NOT NULL（`INNER JOIN`）のため実質影響なし（L98 `HYOJIJUN` も NOT NULL）。

### 2.3 ⚠️ 件数・範囲の過小／過大（要修正）
- **No.24（MCM1005U 空文字 `""` 保存）**: 「ヘッダ `keiyakuNo` 以外の7項目」→ 正しくは **計8項目**（ヘッダ3＋期間3＋点検1＋支払1、＋条件付き `hosyuhoho`）。
- **No.31（MCM1006U セッション競合）**: `MCM1006U_RESULT` は既存契約変更時（`parentTabId` あり）はタブ別キー。単一スロットなのは起動時 `MCM1006U_DELIVERY` 等と新規契約時のみ（他呼出元 `1009U/1010U/3007U` も同様）。
- **No.51（MCM1004U `kaisu()`）**: すべての小数・2桁以上負数は先の `length() > 2`（`FWM_0002E`）で止まる。`FWM_0004E` が出るのは **1桁負数（`-1`〜`-9`）のみ**。
- **No.54（MCM2006U `ORDER BY` NULL順）**: 記載5箇所中、実質該当は **L206 の1箇所のみ**。一方 **見落とし2箇所**（**L164** `KAISI_DT DESC` の逆転、**L406** `BRANDKOSEI_ID, KIKIKOSEI_ID`）あり。
- **No.59（MCM2007U `ORDER BY` NULL順）**: 記載2箇所 → **実際は計8箇所**（**L39, L46, L67, L96, L113, L141, L149, L162**。`MCM_MA_BRAND_KOSEI.HYOJIJUN` が唯一の NULL 許容 `HYOJIJUN`、`G.KAISI_DT`・`UM_MITSUMORI_NO` も NULL 許容）。
- **No.66（MCM2001U `ORDER BY` NULL順）**: 4箇所 → **実質2箇所（L363, L455 のみ）**。
- **No.67（MCM2002U `ORDER BY` NULL順）**: 18箇所 → **実質7箇所（L579, L1018, L1081, L1111, L1274, L1302, L1401 のみ）**。

### 2.4 軽微な記述訂正（No.12, 19, 20, 36, 41, 43）
- **No.12**: `touchHeader` 本体は L307-310、`updateHeader` 本体は L414-428。
- **No.19**: `@Service` が付いているのは `McmCustomerReportService` のみ（`McmCustomerReportLayout` にはなし）。
- **No.20**: L22 はロール判定のみだが、L23 で `wk` ワンタイム取得＋ユーザーID一致検証あり。
- **No.36**: `screenRow != null` では `boolean` 型のため NULL は起きず、差異は `screenRow == null`（参照権限等）で DB 値が NULL/空文字のときのみ。
- **No.41**: `ScreenAuthorityRegistry` に `MCM1002P` 登録はないが、`MCM_MO_KENGENKOSEI` DB登録有無は未確認（No.49 の `MCM1003P` も同様）。
- **No.43**: `Mcm1003pExcelService.java` の該当行は L293-359 全体ではなく **L293-296（契約金額）と L356-359（解約金額）**。

---

## 3. 再評価後の「確定している重大な計算・データ不整合」要点

独立検証を経ても、**本当に新旧差・実害がある重要項目**として残った代表例：
1. **MCM2005U / 共通集計（No.10）**: `CONTROLLER_FLG` 参照元不一致（`McmCustomerTotalsService` L28, L64）。
2. **MCM2001P（No.14）**: 5クエリで `HYOJIJUN IS NULL` が先頭に来る（VB 逆転）。
3. **MCM2001P（No.15）**: 総括原価（41行）・見積（34行）超過時の `shiftRows` 数式範囲リスク（原価表は除外）。
4. **MCM1005U（No.21, 22, 23, 24）**: `SP_TK` 未実装、期間変更時の旧 `SYURYO_DT` 短縮＆前有効タブ無効化欠落、添付 `NAME_NONE` 到達不能・契約NO参照元差異、8項目（＋条件付き1）の空文字 `""` 保存。
5. **MCM2005U（No.9）**: 空文字 `""` 保存（特にヘッダ店舗未選択時の明示 `""`）。
6. **MCM1006U（No.31）**: `MCM1006U_DELIVERY` 等と新規契約完了時の単一スロットセッション競合。
7. **MCM1001P（No.34, 36）**: 余分なシート名プレフィックス `見積依頼書_`、参照権限時の NULL→「点検なし/夜間対応なし」。
8. **MCM1003P（No.43）**: 金額セルの `\` なし文字列書込みによる `"\"#,##0` 書式不適用。
9. **MCM2006U / 2007U / 2001U / 2002U（No.54, 59, 66, 67）**: 実在する NULL 許容列の `ORDER BY` 逆転（2006U: 3箇所、2007U: 8箇所、2001U: 2箇所、2002U: 7箇所）。
