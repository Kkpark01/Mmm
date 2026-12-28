# 権限・パスワード・更新系4画面（MCM0025U / 0026U / 3006U / 3005U）独立ファクトチェック＆修正仕分け

- **検証日**: 2026/12/26
- **検証方式**: 独立した3つのサブエージェント（`research`）が旧VBソース・Oracle DDL・`migration-rules.md`・現行 `mcm-web` ソースを直接再確認
- **元レポート**: `auth_update_4_screens_vb_audit.md`

---

## 1. 全体サマリ（全67件）

| 区分 | ✅ 事実 | ⚠️ 一部相違・補足 | ❌ 誤り | ①直す(優先) | ②直す(あとで) | ③要判断 | ④直さない | 計 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **0025U/0026U 共通** | 5 | 3 | 0 | **3** | 2 | 2 | 1 | **8** |
| **MCM0025U 個別** | 9 | 2 | 0 | **4** | 3 | 3 | 1 | **11** |
| **MCM0026U 個別** | 10 | 2 | 0 | **2** | 5 | 2 | 3 | **12** |
| **MCM3006U** | 13 | 4 | 0 | **5** | 6 | 2 | 4 | **17** |
| **MCM3005U** | 14 | 5 | 0 | **5** | 4 | 4 | 6 | **19** |
| **合計** | **51** | **16** | **0** | **19** | **20** | **13** | **15** | **67** |

（※ サブエージェントのテーブル実件数基準で集計。）

---

## 2. 主な訂正・補足ポイント
- **`MCM0026U` #2（`hasFunctionUpdateAuthority`）**: `systemKengen="2"` 併用（fail-closed）があるため 🔴→**`②直す(あとで)`**。
- **`MCM3006U` #3（`MAX(TANTO_ID)+1` 衝突）**: 通常の同時新規登録では `LASTUPDATE_DT=GETDATE()` により排他エラー/PK違反（500）になり、先行行上書きが起きるのは衝突先の **`LASTUPDATE_DT IS NULL` 時のみ**。
- **`MCM3006U` #2**: `RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT` への `MCM3006U` 追加と `MCM_MO_KENGENBUNRUI` 結合復元は `①`、fail-open→fail-closed 全体変更は実DB登録確認前提で `③要判断`。
- **`MCM3005U` #2（`MenuEntryResetInterceptor`）**: `MCM3005U` は `?menu=1` のため実際に全タブ消去されるが、`MCM3004U` は `/mcm3004u/open` のため通常メニュー導線では発動しない（直打ち時のみ）。
- **`MCM3005U` #3**: `ScreenAuthorityInterceptor` は `functionAuthorities == null` 時のみ fail-open（キー不在時は fail-closed）。
- **`MCM3005U` #5（`GlobalExceptionHandler`）**: `handleGeneral` は `@ResponseStatus` 欠落のため **HTTP 200** で `error/500` HTML を返す。
- **`MCM0025U` #1（ログイン不能バグ）**: **事実確認済**（`"   "` が変更成功 → `McmUserDetailsService.java:104` でログイン不能）。
- **`MCM0025U` 共通#8**: `Mcm0026uService.isEmpty`（L199）は使用中のため削除不可。

---

## 3. ① 直す（優先）— 計19件

| # | 画面 | 元No | 内容・要点 |
|---:|---|---|---|
| 1 | 0025/0026 共通 | #2 | 生 `e.getMessage()` 画面露出（`0025U:353`, `0026U:222`, `GlobalExceptionHandler:137`） |
| 2 | 0025/0026 共通 | #3 | `TantoRepository.findByLoginId` に `COLLATE Japanese_BIN2`・厳密 `equals` なし |
| 3 | 0025/0026 共通 | #4 | `TantoRepository:113-121` の SQL WHERE `LASTUPDATE_DT` 比較（通番127 `UPDLOCK`+Java比較未適用） |
| 4 | MCM0025U | #1 | 半角空白のみPW登録可 → ログイン時 `trim().isEmpty()` で**ログイン不能** |
| 5 | MCM0025U | #3 | `LocalDateTime.now()` → `ExclusiveLockKey.nextVersion(...)` へ統一 |
| 6 | MCM0025U | #5 | ユーザー削除済時に `RuntimeException("...LOGIN_ID=" + ...)` 生露出（`ExclusiveControlException` + `FWM_0009E` 化） |
| 7 | MCM0025U | #6 | `isPasswordChangeAllowed()` fail-open（`"2"` 明示一致のみ許可へ） |
| 8 | MCM0026U | #1 | `ORDER BY LOGIN_ID` に NULL末尾＋`COLLATE Japanese_BIN2` 補正 |
| 9 | MCM0026U | #4 | `GET /lockKey` が `SYSTEMRIYO_FLG='0'` 停止ユーザーの `LASTUPDATE_DT` 返却 |
| 10 | MCM3006U | #1 | 上限金額28桁保存 → ログイン時 `intValue()` サイレント桁溢れ |
| 11 | MCM3006U | #2 | `RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT` への `MCM3006U` 追加＋`MCM_MO_KENGENBUNRUI` 結合復元（※全体fail-closedは③） |
| 12 | MCM3006U | #3 | `LOGIN_ID` DB重複チェック（`countByLoginId`）未実施＋`MAX(TANTO_ID)+1` 同時採番衝突 |
| 13 | MCM3006U | #4 | `GlobalExceptionHandler:137` 生 `ex.getMessage()` 露出・HTML 500（HTTP 200）返却 |
| 14 | MCM3006U | #5 | 新規登録時の `passwords` パラメータ受付廃止・`PASSWORD_INI` 強制（※ハッシュ化は③） |
| 15 | MCM3005U | #1 | `MCM3005U_DELIVERY` 単一スロット衝突（`Mcm3004uController:272` 同期なし） |
| 16 | MCM3005U | #2 | `MenuEntryResetInterceptor` が `MCM3005U_STATES` / `DELIVERY` 全タブ削除（`/open` 化等） |
| 17 | MCM3005U | #4 | 添付 `REPLACE_EXISTING`＋ロールバック `discard` による既存ファイル不可逆消失 |
| 18 | MCM3005U | #5 | `GlobalExceptionHandler:137` 生 `ex.getMessage()` 露出・HTTP 200 HTML・AJAX 非対応 |
| 19 | MCM3005U | #6 | `CommonUtils.getByteLength()` が空白のみ `0` バイト扱い（4001空白すり抜け→DB 500） |

---

## 4. ② 直す（あとで）— 計20件
- **0025/0026 共通（2件）**: #6 `@InitBinder` `setAllowedFields`、#7 `messages.properties` キー衝突/`mcm0025u.msg.exclusive`
- **MCM0025U（3件）**: #4 失敗時 `oldPassword` 上書き、#9 `fetch` 非JSON時 reload、#10 `/check` 通信失敗握りつぶし
- **MCM0026U（5件）**: #2 `hasFunctionUpdateAuthority` fail-open、#5 定数重複、#9 Tab順、#11 `keepSelectedUser` 無検証再表示、#12 `readLockKey` 失敗無言空文字
- **MCM3006U（6件）**: #6 `LASTUPDATE_DT` 双方NULL排他無効、#7 権限行同時INSERT PK違反、#8 `trim()`/`=== ''` 全角空白 `MSG_0039E`、#9 配列件数整合/`deleteIds` 未除外、#11 `findRiyokengenKbn...` 空文字 `''`、#16 `index.html` 多重定義/`Mcm3006uForm` 未使用
- **MCM3005U（4件）**: #7 `parseDate` `0000/01/01` 許容、#9 `/tenpu/check` `canView` 欠落・表示リスト照合、#10 楽観排他 `LASTUPDATE_DT` のみ、#12 `MaxUploadSizeExceededException` ハンドラ・事前サイズチェック

---

## 5. ③ 要判断 — 計13件
- **0025/0026 共通（2件）**: #1 パスワード平文保存、#5 変更/初期化後のセッション無効化・再発行
- **MCM0025U（3件）**: #2 現行PW再認証なし、#7 桁数 UTF-16 vs SJIS（`PASSWORD` 実型確認先決）、#8 文字種/複雑度制限
- **MCM0026U（2件）**: #3 初期化対象制限なし（管理者/自分）、#8 `SYSTEMRIYO_FLG` 実型（Oracle `NUMBER(1)` vs `String`）
- **MCM3006U（2件）**: #13 `TANTO_NK` 40文字 vs 100B、#17 `OYALOGIN_ID` 循環・削除時使用中チェック（VB未実装）
- **MCM3005U（4件）**: #3 `Mcm3005uController`/Interceptor fail-open（`MCM_MO_KENGENKOSEI` 確認前提）、#11 ルート外削除の無言完了（DB掃除許容か拒否か）、#13 `UPPER(TENPUFILE_NK)` 照合順序、#16 添付追加削除後の `initChangeStatus()`（VB同仕様）

---

## 6. ④ 直さない — 計15件
- **0025/0026 共通（1件）**: #8 未使用 `private` ヘルパー（※`0026U.isEmpty` は使用中）
- **MCM0025U（1件）**: #11 重複 `name` 属性
- **MCM0026U（3件）**: #6 `0026U.isEmpty` 全角空白（結果同一 `FWM_0009E`）、#7 通番1089 `"000000"` 更新0件時 `MSG_0008G`、#10 エラー見出し文言比較
- **MCM3006U（4件）**: #10 `@InitBinder`（現コードは個別 `@RequestParam`）、#12 `FWM_0012E` 文言差（実定義一致）、#14 JS制御文字バイト差、#15 `mailaddresses` `pattern` 差
- **MCM3005U（6件）**: #8 特殊Unicode空白のみ、#14 `baseName().trim()`、#15 `registerRollbackCleanup` 非活性Tx無言return、#17 重複 `tenpuIds`、#18 未使用 `mode`/軽微文言差、#19 VB既存不具合（改善済）
