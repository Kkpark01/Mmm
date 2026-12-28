# 見積関連（2004U・1003U配下）VB運用突合 監査レポート【Phase 3：最終段階】

- **調査日**: 2026/12/25（差し替え後の現行 `mcm-web/mcm-web/src` 実コード基準）
- **対象（Phase 3：入口・機器選定・検索一覧 7画面）**:
  - **取引先系**: `MCM1001U`（見積依頼作成検索）・`MCM1008U`（プラント選択）・`MCM1002U1/U2`（見積依頼機器選定）・`MCM1003U`（取引先見積・契約一覧）
  - **店舗系**: `MCM2001U`（保守見積作成検索）・`MCM2002U`（保守見積機器選定）・`MCM2004U`（保守見積・ユーザー契約検索）
- **前提・制約**: 静的ソースコード横断スキャン（`ORDER BY` NULL 順・`LIKE`/`COLLATE`・全角空白・タブ分離・削除/破棄処理）による調査。実機DBの既存データ分布・画面目視は未実施。

---

## 1. Phase 3 サマリ一覧

| 画面ID | 画面名 | タブ分離 | 削除/破棄・主なDB処理 | 主な確認点（VB差異リスク） |
|---|---|---|---|---|
| **MCM1001U** | 見積依頼作成検索 | ―（検索のみ） | 検索のみ（`COLLATE BIN2`・`likeLiteralBracket` 対応済） | 🟠 `ORDER BY` 3箇所で `NULLS LAST` 未指定 |
| **MCM1008U** | 取引先見積プラント選択 | ― | 検索のみ | 🟠 `ORDER BY MAB.SUPPORT_ID, MAB.PLANT_ID` で `NULLS LAST` 未指定 |
| **MCM1002U1/U2** | 見積依頼機器選定 | `Mcm1002uWorks`（`wk`キー） | 依頼書発行・保存・状態更新 | 🟠 `ORDER BY` 7箇所で `NULLS LAST` 未指定（Phase 1 の MCM1001P 明細0件バグ・NULL点検表示も本画面 `Mcm1002uService` が原因） |
| **MCM1003U** | 取引先見積・契約一覧 | `TabState`（`tabId`キー） | `deleteTorihikisaki`（`SP_TM` 19テーブル削除） | 🟠 `ORDER BY IRAITANTOSYA` で `NULLS LAST` 未指定 |
| **MCM2001U** | 保守見積作成検索 | ―（`FLASH_RETURNED` あり） | 検索のみ（`COLLATE BIN2`・`likeLiteralBracket` 対応済） | 🟠 `ORDER BY` 4箇所で `NULLS LAST` 未指定 |
| **MCM2002U** | 保守見積機器選定 | `Mcm2002uWorks`（`wk`キー） | 選定・下書き受け渡し | 🟠 `ORDER BY` 16箇所で `NULLS LAST` 未指定 |
| **MCM2004U** | 保守見積・ユーザー契約検索 | `TabState`（`tabId`キー） | `deleteUser`（`SP_UM` 18文削除） | **良好**（`ORDER BY` `NULLS LAST`・`emptyToNull`・`wk`/`tabId` 分離すべて対応済） |

---

## 2. Phase 3 横断で確認された主な不整合・リスク

### 🟠 1. `ORDER BY` における Oracle（`NULLS LAST`） vs SQL Server（`NULLS FIRST`）の対応漏れ
Oracle は昇順ソートで `NULL` を末尾に並べるが、SQL Server は先頭に並べる。`MCM2004U` は対応済みだが、以下6画面の `ORDER BY` は `CASE WHEN col IS NULL THEN 1 ELSE 0 END` が付与されていない。

- [Mcm1001uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1001uRepository.java#L134)（L134, L164, L240）
- [Mcm1008uJdbcRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1008uJdbcRepository.java#L71)
- [Mcm1002uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1002uRepository.java#L62)（L62, L121, L139, L210, L306, L316, L326, L367）
- [Mcm1003uJdbcRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1003uJdbcRepository.java#L182)（`IRAITANTOSYA` コンボ）
- [Mcm2001uJdbcRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2001uJdbcRepository.java#L171)（L171, L261, L363, L455）
- [Mcm2002uJdbcRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2002uJdbcRepository.java#L211)（L211, L251, L306, L367, L418, L479, L544, L579, L732, L806, L869, L1018, L1081, L1111, L1274, L1302, L1352, L1401）

### ⚪ 2. 確認済み一致点（良好な実装）
- **タブ分離**: 複数タブ同時利用が問題になりやすい `MCM1002U`（`Mcm1002uWorks`）・`MCM1003U`（`TabState`）・`MCM2002U`（`Mcm2002uWorks`）・`MCM2004U`（`TabState`）はいずれもキー（`wk` / `tabId`）でセッション分離済み。
- **検索比較（LIKE / 照合順序）**: `MCM1001U`・`MCM2001U` は `COLLATE Japanese_BIN2` と `SearchSqlUtils.likeLiteralBracket()` を適用済み。
- **行削除ストアド移植**: `MCM1003U`（`deleteTorihikisaki`：19テーブル削除）・`MCM2004U`（`deleteUser`：18文削除）ともにトランザクション内での子→親削除を実装済み。

---

## 3. 全フェーズ（Phase 1〜3）完了まとめと優先修正候補

メール送信（不要）・Excel 拡張子 `.xls`（OK）を除外したうえで、**実害・データ整合性の影響が大きい順**の主な修正候補は以下のとおりです。

1. **【MCM2003U】** 下書きで補正ソフトウェア保守費を編集して登録した際の `CHOSEI_KIN`（1,000円未満端数）未再計算（[quote_phase1_vb_audit.md](file:///C:/Users/teras/.gemini/antigravity/brain/a55eadd6-2185-49fc-8d2e-941e86da574e/quote_phase1_vb_audit.md)）
2. **【MCM1001P / MCM1002U】** シート名への余分な `見積依頼書_` 付与、明細0件時間帯への他時間帯先頭明細混入バグ、NULL時の「点検なし」出力
3. **【MCM1003P / MCM1005U】** 金額セルの通貨記号 `\` 欠落＋文字列書込み（テンプレート書式が効かない）
4. **【MCM2005U / 共通集計】** `McmCustomerTotalsService` と `Mcm2005uService` の `CONTROLLER_FLG` 参照元不一致、MCM2005U 戻り時の MCM2003U 未保存期間編集の消失
5. **【MCM1005U】** `SP_TK` 孤立削除未実装、期間変更時の旧期間 `SYURYO_DT` 短縮＆前有効タブ無効化欠落、添付ファイル `NAME_NONE` 到達不能・契約NO参照元差異
6. **【MCM1006U】** 起動時・新規契約完了時の単一スロットセッション競合
7. **【空文字 `""` → `NULL`】** `MCM2005U` および `MCM1005U`（ヘッダ `keiyakuNo` 以外の7項目）
8. **【`ORDER BY` NULL 順】** Phase 1〜3 で特定した `NULLS LAST` 未対応箇所（`HYOJIJUN IS NULL` 等が先頭に出る問題）
