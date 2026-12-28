# 契約・解約4画面 監査指摘（全69件）独立ファクトチェック＆修正仕分け

- **検証日**: 2026/12/25
- **検証方式**: 画面ごとに独立した4つのサブエージェント（`research`）が旧VBソース・Oracle DDL・移行SQL・現行 `mcm-web` ソースを直接再確認
- **元レポート**: [contract_4_screens_vb_audit.md](file:///C:/Users/teras/.gemini/antigravity/brain/a55eadd6-2185-49fc-8d2e-941e86da574e/contract_4_screens_vb_audit.md)

---

## 1. 全体サマリ

| 画面ID | ✅ 事実 | ⚠️ 一部相違・補足 | ❌ 誤り | ①直す(優先) | ②直す(あとで) | ③要判断 | ④直さない | 計 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **MCM3007U** | 14 | 7 | 0 | **2** | 7 | 5 | 7 | **21** |
| **MCM1009U** | 11 | 4 | 0 | **4** | 7 | 2 | 2 | **15** |
| **MCM1010U** | 9 | 6 | 0 | **3** | 5 | 3 | 4 | **15** |
| **MCM3008U** | 15 | 3 | 0 | **3** | 7 | 4 | 4 | **18** |
| **合計** | **49** | **20** | **0** | **12** | **26** | **14** | **17** | **69** |

---

## 2. 監査レポートに対する主な訂正・解消事項

1. **過大評価の引き下げ**:
   - **`MCM1009U` No.7（権限フォールバック）**: 「最優先」→ **`②直す(あとで)`**。`ROLE_UPDATE` 非保持者は常に `false`、通常ログイン時は `SESSION_FUNCTION_AUTHORITIES` が構築済み。fail-open は別分類で `ROLE_UPDATE` 保持かつ `MCM1005U` 行欠落／未登録／古いセッション時のみ。
   - **`MCM1009U` No.8（`required=true`）**: → **`④直さない`**。旧VBも `Integer` 非NULL前提で `DBNull` 時に例外。
   - **`MCM1009U` No.11（`data-mcm-no-progress`）**: `mcm-notifications.js:308` が確認ダイアログ表示時に `hideProgress(true)` を呼ぶため、オーバーレイ残留は発生しない。
   - **`MCM1010U` No.15（`updatedBy` 空チェック）**: `LoginUserNames.current()` が常に非null・非空を返すため実質不要。
   - **`MCM3008U` No.2（`ORDER BY`）**: 元レポートの「NULL逆転」は不正確（VBは `ORDER BY` 自体なし）→ **`③要判断`**。
   - **`MCM3008U` No.13（店舗名コンボ `IRAITENPO_ID IS NULL`）**: VBでも同じ空欄重複が起きる（Java固有の退行ではない）。
2. **追加で解消した未確認事項**:
   - **`MCM3007U` 省略引数**: `Mcm1005uController`・`Mcm0013uController` とも遷移先で DB 再取得しているため **`④直さない`**（実害なし）。
   - **`CPSettingInfo.GetSystemDate()`**: `SELECT SYSDATE FROM DUAL` のDB日付（ただしVBは静的キャッシュ残留あり → Java改善、`④直さない`）。
   - **`McmLoginForm.vb:91`**: `userInfo.UserName` は `Trim()` していない（Javaは `trim()` 実施）。
   - **`Mcm2006uRepository.java:586` / `Mcm2006uFields.java:328`**: `MCM_UK_SEIBAN` 更新時は `LASTUPDATE_DT = GETDATE()` を実行済み。
3. **引用誤りの訂正**:
   - `MCM1010U` No.9: `L214` はフラッシュ属性優先ガードであり同期漏れではない（該当は `L189-190,195,198`）。
   - `MCM1010U` No.14: `torihikisakiNk`（L262）・`nonyusakiNk`（L264）は `Mcm1005uController.java:210-211` で読取利用済み（未使用は残り7属性）。
   - `MCM3007U` No.1 / No.2: `Mcm3007uRepository.java:167`（`searchTka`）は未使用デッドコード。通常経路は L261-262（と L182）。
4. **追加発見のリスク**:
   - `MCM1009U` / `MCM1010U` No.5: 移行SQL上 `TSUKI` は `datetime2(0)`。ただし `normalizeToYyyyMm` は `"2026/4/1"` のような1桁月書式が来た場合に `"202641"` となり誤判定する恐れあり。
   - `MCM3008U` No.18: `GlobalExceptionHandler.handleGeneral` には `@ResponseStatus` / `setStatus` がなく、`error/500` 画面を HTTP 200 で返す可能性が高い。

---

## 3. ① 直す（優先）— 計12件

| # | 画面 | 項目 | 修正対象・要点 |
|---:|---|---|---|
| 1 | MCM3007U | No.1 取引先 `KEIYAKU_NO` `' ※'` 欠落 | `Mcm3007uRepository.java:182,261` で `FUSEI IS NOT NULL` 時に `' ' + FUSEI` を連結 |
| 2 | MCM3007U | No.3 `MCM2006U`/`2007U` 起動ハンドオフ競合 | `Mcm3007uController.java:210-211` の共有属性渡しをハンドオフキー（`dk` 等）方式へ分離 |
| 3 | MCM1009U | No.1 `ORDER BY` NULL 並び順不一致 | `Mcm1009uJdbcRepository.java:147` で `TM_IRAI_NO DESC`（先頭）・`KEIYAKUJIKANTAI_SORT ASC`（末尾）補正（※`1010U` No.1・`3007U` No.2 も同根のため同時対応推奨） |
| 4 | MCM1009U | No.2 `isBlankVb` / 非トリム未反映 | `Mcm1009uJdbcRepository.java:286-297` を `SearchSqlUtils.isBlankVb`・非トリムへ修正（`1010U` 通番1570/1577 横展開） |
| 5 | MCM1009U | No.3 `MCM1005U` 遷移フラットセッション競合 | `Mcm1009uController.java:364-376` + `Mcm1005uController.java:207-216` の `mcm1005u.*` をトークン分離（※`1010U` No.3・`3001U` とも共通） |
| 6 | MCM1009U | No.4 `MenuEntryResetInterceptor` 別タブ全削除 | `MenuEntryResetInterceptor.java:53-57` が `MCM1009U_TAB_STATES` を消さないよう除外・見直し |
| 7 | MCM1010U | No.2 破棄後再検索の現在入力欄未反映 | `Mcm1010uController.java:117-163,198-201`・`templates/mcm1010u/index.html:325-387` に `condSent=1` 送信を追加（`1009U` 通番1526 横展開） |
| 8 | MCM1010U | No.3 `MCM1005U` 遷移フラットセッション競合 | `Mcm1010uController.java:257-271`（上記 #5 と同時修正） |
| 9 | MCM1010U | No.4 `MenuEntryResetInterceptor` 別タブ全削除 | `MenuEntryResetInterceptor.java:53-57` が `MCM1010U_TAB_STATES` を消さないよう除外・見直し（上記 #6 と同時修正） |
| 10 | MCM3008U | No.3 再検索失敗時の `MSG_0148` 完了表示 | `Mcm3008uController.java:286-298` で再検索例外時にエラーと完了が同時表示されないよう整理 |
| 11 | MCM3008U | No.5 `MSG_0147` 確認ダイアログ順序逆転 | `templates/mcm3008u/index.html:649-657` / `Mcm3008uService.java:75-85` で本人依頼・確認済除外を確認前に実施 |
| 12 | MCM3008U | No.10 `canUpdate` 共通化・例外生メッセージ露出 | `Mcm3008uController.java:123,150,199,282,292,462-465` で `e.getMessage()` 露出除去・`hasScreenUpdateAuthority()` 統一 |

---

## 4. ② 直す（あとで）— 計26件

- **MCM3007U（7件）**: No.2 `ORDER BY SORT_IRAI_NO DESC` NULL補正、No.4 `value.trim()` 除去、No.5 `isBlankVb` 置換、No.7 `pendingNotice` 単一キー分離、No.8 L226 `N'※'` 統一、No.14 `/brand-check` 403化（`mcm3007u.js:792` 同時修正）、No.18 `PACK_FLG` `title` ラベル化
- **MCM1009U（7件）**: No.7 `hasFunctionUpdateAuthority` fail-closed化（横断影響確認要）、No.9 破棄失敗時再検索と `reuseOnReturn` 同期漏れ、No.10 `tabId` サニタイズ＋`Serializable`、No.11 `data-mcm-no-progress` 統一、No.12 日付空欄ソートコメント・`1010U` 揃え、No.13 送信中キー抑止リスナ解除、No.14 未使用7セッション属性整理（`①`#5と同時清掃）
- **MCM1010U（5件）**: No.1 `ORDER BY` NULL補正（※`①`#3と同時にやると効率的）、No.7 `required=false` 化（遷移先確認要）、No.9 破棄失敗時再検索・`reSearch` 同期漏れ、No.11 `Serializable` 付与、No.12 仮想スクロール化（件数次第）
- **MCM3008U（7件）**: No.1 楽観排他14列比較、No.4 `UPPER()` 照合順序・`fromPage` 本人判定競合、No.7 `iraitenpoId` 非数値エラー化、No.8 特殊空白 `isBlankVb` 化、No.9 `LoginUserNames` trim/境界差、No.12 負数金額 `-¥1,000` 表記、No.18 `checkedIds` 型変換エラー400化

---

## 5. ③ 要判断 — 計14件

- **MCM3007U（5件）**: No.6 破棄時 `JOTAI IS NULL` 許容要否、No.13 `MCM0013U` 権限なしセル空表示 vs 平文表示、No.15 `ScreenAuthorityInterceptor` 集約前提の確認、No.16 `MCM1006U` 初回表示後F5の `returnUrl` 消失（PRG要否）、No.20 冗長 `th:unless` 清掃
- **MCM1009U（2件）**: No.5 `MinTsuki`（ロック後移動＋実DB型確認）、No.6 楽観排他 `LASTUPDATE_BY` / 双方NULL / `"契約を破棄しました。"`・`MSG_TARGET_CHANGED` 文言統一
- **MCM1010U（3件）**: No.5 `MinTsuki`（同上＋1桁月対策）、No.6 楽観排他・`MSG_TARGET_CHANGED` 統一、No.8 `existsSearchTarget` の `MAP`/`MAR` 内部結合追加要否
- **MCM3008U（4件）**: No.2 `KAISI_DT IS NULL` を末尾に揃えるか（VBは `ORDER BY` なし）、No.6 `fromPage=true` 停止時再検索＋失敗時無通知、No.11 依頼日付の秒表示有無（列幅110pxとの兼ね合い）、No.13 店舗名コンボ空白のみ行・`IRAITENPO_ID IS NULL` 重複（VBでも発生）

---

## 6. ④ 直さない — 計17件

- **MCM3007U（7件）**: No.9 `P.PLANT_ID` 副ソート（改善）、No.10 `MIN(D.TSUKI)`（改善）、No.11 DB `CURRENT_TIMESTAMP`（静的キャッシュなし＝改善）、No.12 `SERIALIZABLE` 排他強化（改善）、No.17 省略引数（DB再取得確認済）、No.19 見出し全角 `≪ ≫`（軽微デザイン差）、No.21 日付ソート文字列比較（ゼロ埋め保証済）
- **MCM1009U（2件）**: No.8 `required=true`（VBもDBNull時例外）、No.15 プラント名幅`300px`（要望対応済）・未使用定数・`LocalDateTime.now()`
- **MCM1010U（4件）**: No.10 DB直照会（安全側で正しい）、No.13 送信中キー抑止リスナ（意図的仕様）、No.14 遷移属性（2件は利用済・他は自動削除）、No.15 コメント誤記・ソート軽微差・`updatedBy`（実質誤検知）
- **MCM3008U（4件）**: No.14 `errorTitle` 未使用（共通JSで正常解決）、No.15 「確認」列表示順ソート（意図的仕様）、No.16 セルSpace切替拡張（共通仕様）、No.17 共通デザイン差

---

## 7. 未確認のまま残る事項
1. 実稼働 SQL Server の既定照合順序（`MCM3007U` No.8 `'※'`、`MCM3008U` No.4 `UPPER()`）
2. 実稼働 SQL Server の `MCM_TK_SIHARAIMEISAI.TSUKI` 型（移行SQLは `datetime2(0)`）と `MCM_UK_SEIBAN.LASTUPDATE_DT` 型
3. 実データにおける `TM_IRAI_NO IS NULL`・`KEIYAKUJIKANTAI IS NULL`・`JOTAI IS NULL`・`LASTUPDATE_DT IS NULL`・`KAISI_DT IS NULL`・`IRAITENPO_ID IS NULL` の有無
4. `MCM_MO_TANTOKENGEN` で別分類 `ROLE_UPDATE` 保持かつ `MCM1005U` 行欠落ユーザーの実在有無
5. `MCM1010U` の最大想定件数
