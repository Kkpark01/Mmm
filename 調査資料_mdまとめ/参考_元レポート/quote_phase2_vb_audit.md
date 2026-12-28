# 見積関連（2004U・1003U配下）VB運用突合 監査レポート【Phase 2：高優先】

- **調査日**: 2026/12/25（差し替え後の現行 `mcm-web/mcm-web/src` 実コード基準）
- **対象（Phase 2：高優先）**:
  - **取引先見積系**: `MCM1004U`（取引先見積内容）・`MCM1007U`（単価精査）
  - **ユーザー契約系**: `MCM2006U`（ユーザー契約内容）・`MCM2007U/U2`（ユーザ契約内容変更）
- **前提・制約**: 静的ソースコード突合による調査。実機DBの既存データ・ランタイム画面描画は未確認。

---

## 1. Phase 2 サマリ一覧

| 対象 | 種別 | 🔴 重大（整合性・データ欠落） | 🟠 中（計算・制御・順） | 🟡 軽微/保守 | 総評 |
|---|---|---:|---:|---:|---|
| **MCM1004U** | 見積内容登録 | 0 | 2 | 1 | **非常に高品質**（タブ分離・変更行のみ保存・`SP_TM` `REQUIRES_NEW`・空文字NULL・担当者名・Shift_JISすべて対応済） |
| **MCM1007U** | 単価精査（照会） | 0 | 0 | 1 | **VB完全準拠**（照会ごと識別子`k`で複数窓分離・0件時`MSG_0002E`＋見出し維持・`NULLS LAST`/`BIN`ソート対応済） |
| **MCM2006U** | 契約内容登録 | 0 | 4 | 1 | **高品質**（タブ分離`Works`・空文字NULL`blankToNull`・`LASTUPDATE_DT`排他・担当者名対応済。一部`ORDER BY`のNULL順・`SP_UK`範囲に差異） |
| **MCM2007U/U2** | 契約変更選定 | 0 | 2 | 1 | **高品質**（タブ分離`Works`・機能ID権限・`MSG_0038`/`0081`/`0123`・数量再計算すべて準拠。一部`ORDER BY`のNULL順等に差異） |

---

## 2. 対象別 詳細（確認済み差異・リスク）

### 2.1 MCM1004U（取引先見積内容）

- **🟠#1 `TENKEN_SQL` の `ORDER BY` に `NULLS LAST` 対応漏れ**
  - 新: [Mcm1004uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1004uService.java#L45) — `ORDER BY VMA.MAE_HYOJIJUN, VMA.MAF_HYOJIJUN`（直上の `TANKA_SQL` L44 は `CASE WHEN ... IS NULL THEN 1 ELSE 0 END` で対応済み）。`HYOJIJUN IS NULL` の行がある場合、VB（Oracle: `NULLS LAST`）と並び順が異なる。
- **🟠#2 `kaisu()` の桁数・エラーメッセージ境界差異**
  - 新: [Mcm1004uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm1004uService.java#L423-L428) — `n.toPlainString().length() > 2` で2桁超を弾く。小数（例 `1.5`＝3文字）や負数（例 `-1`＝2文字→`0より大きい値を入力してください`）は VB `FWM_0004E` の文言原文どおりだが、`0` は許容（`< 0` のみエラー）かつ `12` は許容（`> 12` のみエラー）。仕様コメント（通番304）どおりだが、境界値での文言と条件（`0`/`12` 含む）に留意。
- **🟡#1 タブ数上限（`MAX_TABS=10`）と `tabId` なし時のフォールバック**
  - 新: [Mcm1004uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1004uController.java#L50)・[L124](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1004uController.java#L124) — 11個目のタブを開くと最古のタブ状態が破棄される（意図的なセッション保護）。`tabId` なしアクセス時のみ `latestTab` にフォールバックする。
- **⚪ 確認済み一致点**:
  - `MCM1004U_TAB_STATES` によるタブ分離、変更行のみ更新（通番1318）、`applyPriceChanges`（読込時は保存値維持・変更タブのみ再計算：通番298/1311）、`addNewTab` の `"9999/12/31"` 停止（`MSG_0016E`：通番297）、`cleanBeforeSave()` の `REQUIRES_NEW` 別トランザクション実行（`SP_TM` 9テーブル：通番306）、`persist()` の空文字→`NULL`（通番1313）、`LoginUserNames.current()` 担当者名保存、`sjisBytes` による Shift_JIS＋CRLF バイト数判定（通番1295）、ロック解除時の欄値非受付（通番1271）、`revision` での親なし行除外排他、すべて実装確認済み。

---

### 2.2 MCM1007U（単価精査）

- **🔴/🟠 該当なし**
- **🟡#1 `k` パラメータなし（古い開き方）の互換フォールバック残存**
  - 新: [Mcm1007uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1007uController.java#L124-L127) — 通常の MCM1004U 照会（[Mcm1004uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm1004uController.java#L214)）は必ず照会ごと識別子 `?k=` を使うため複数ウィンドウ競合は解消済み。
- **⚪ 確認済み一致点**:
  - `findAtsukaikikiInfo` / `findMitsumoriList` の SQL 結合・条件が VB `DataSet` と完全一致。
  - `ORDER BY` で `MITSUMORI_DT DESC`（NULL先頭）、`SUPPORT_ID COLLATE Japanese_BIN2 ASC`（NULL末尾）、`KAISI_DT/SYURYO_DT ASC`（NULL末尾）まで Oracle 互換（[Mcm1007uJdbcRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm1007uJdbcRepository.java#L124-L127)）。
  - 0件時に見出し欄を維持したまま `MSG_0002E`「検索結果が1件も存在しません。」を表示（通番1323）。

---

### 2.3 MCM2006U（ユーザー契約内容）

- **🟠#1 `Mcm2006uRepository` の一部 `ORDER BY` に `NULLS LAST` 対応漏れ**
  - 新: [Mcm2006uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2006uRepository.java#L72)（`hours`: `ORDER BY H.HYOJIJUN, H.TORIHOSYUJIKAN_ID`）・[L206](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2006uRepository.java#L206)（`findSeibanList`: `ORDER BY KAISI_DT`）・[L237](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2006uRepository.java#L237)（`findKikanList`: `ORDER BY UK_KIKAN_ID, KAISI_DT, SYURYO_DT, YUKO_FLG DESC`）・[L325](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2006uRepository.java#L325)（`ORDER BY K.HYOJIJUN`）・[L362](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2006uRepository.java#L362)（`ORDER BY K.HYOJIJUN, M.HYOJIJUN`）。（`tenpoChoices` L61 と `findBrandRows` L295 は対応済み）。
- **🟠#2 `SP_UK` 孤立レコード削除のスコープ差異**
  - 新: [McmCustomerIntegrityService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/McmCustomerIntegrityService.java#L25-L30) — 既定 `sql` モードでは対象契約に `MCM_UK_KIKAN` が1件以上あるかの存在チェックのみで、全件孤児削除（`SP_UK`）は運用SQLに分離（`mcm.customer.integrity-mode=procedure` 時のみ `EXEC MCM.MCM_WEB_SP_UK`）。
- **🟠#3 `Mcm2006uFields.checked()` の桁数チェックが UTF-16 `v.length()`（最終防衛線）**
  - 新: [Mcm2006uFields.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/common/Mcm2006uFields.java#L302) — `Mcm2006uInputCheck`（L68, L226）側で `MS932` バイト数チェックを実施済みのため通常の画面入力では問題ないが、`Fields.checked()` 単体の最終チェックは文字数判定。
- **🟠#4 `Mcm2006uService.adjustPeriodDates()` の `MSG_0077` 文言が後タブ変更時も「終了日は」**
  - 新: [Mcm2006uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2006uService.java#L152-L153) — VB と同じく `MSG_0077`（「終了日は」のまま）を意図的に再現しているため、VB 準拠だが運用上分かりにくい文言。
- **🟡#1 `Works` のタブ上限 `MAX_WORKS=10` と旧 `/discard-check` エンドポイント残存**
  - 新: [Mcm2006uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm2006uController.java#L295-L312)（現在は画面側 `changeStatus` で判定のため未使用）。
- **⚪ 確認済み一致点**:
  - タブ別作業中データ `Works`＋`WorksFilter` による複数タブ・複数契約分離（通番397）、`blankToNull` による全文字列列の空文字→`NULL` 保存（通番1945）、`LASTUPDATE_DT`（ナノ秒保持）の `LOCK_CONDITION` 楽観排他＆子→親削除（`deleteDiscarded`）、`LoginUserNames.of(session)` 担当者名保存、`MS932` バイト数＋全角空白 `isBlank()` チェック（通番1900/1912）、`nextRenewal` の `9999/12/31` ガード（通番403/194）、最終タブのリモート・DREMOS フラグのブランド構成マスタ書き戻し（`syncBrandKoseiFlags` 通番122）。

---

### 2.4 MCM2007U / U2（ユーザ契約内容変更）

- **🟠#1 `Mcm2007uRepository` の `ORDER BY` に `NULLS LAST` 対応漏れ**
  - 新: [Mcm2007uRepository.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2007uRepository.java#L67)（`D.HYOJIJUN, K.HYOJIJUN, M.HYOJIJUN, U.UM_KIKIMEISAI_ID`）・[L162](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/repository/Mcm2007uRepository.java#L162)（`A.UM_MITSUMORI_NO, L.UM_MITSUMORI_ID`）。`HYOJIJUN` や `UM_MITSUMORI_NO` が NULL の場合の並び順が VB（Oracle）と逆転する可能性あり。
- **🟠#2 `Mcm2007uService.validatePeriod()` の終了日書式エラー文言差異**
  - 新: [Mcm2007uService.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/service/Mcm2007uService.java#L147) — `期間：終了日はYYYYMMDDの書式で入力してください。`（開始日 L139 は `YYYY/MM/DD`、VB ソースコメント L143 の原文に合わせた表記）。
- **🟡#1 `child-complete`（別タブ完了）と同一タブ遷移の混在**
  - 新: [Mcm2007uController.java](file:///C:/Users/teras/Desktop/MCM案件/mcm-web/mcm-web/src/main/java/com/daifuku/mcm/controller/Mcm2007uController.java#L238-L256) — 契約作成は同一タブ、変更ボタンは別タブ（VB 仕様どおりの再現）。
- **⚪ 確認済み一致点**:
  - `Works`＋`WorksFilter` によるタブ分離と `parentToken` 世代チェック（通番407）、機能ID単位権限（`viewOnly` 通番408）、重複個体チェック `MSG_0038`（止めずに2画面目へ遷移）、期間1年以内 `MSG_0123`・`0000` 年拒否（通番1950）、見積未含有行チェック `MSG_0081`（復元チェックは許可：通番409）、個体数からのセット数・数量再計算（`prepareDeliveryQuantities`）、`NULLIF(UM_MITSUMORI_NO,'')` による `'----'` 置き換え。

---

## 3. 次段階（Phase 3：中優先）

- **取引先系**: `MCM1001U`（見積依頼作成検索）・`MCM1008U`（プラント選択）・`MCM1002U1/U2`（見積依頼機器選定）・`MCM1003U`（取引先見積・契約一覧）
- **店舗系**: `MCM2001U`（保守見積作成検索）・`MCM2002U`（保守見積機器選定）・`MCM2004U`（保守見積・ユーザー契約検索）
