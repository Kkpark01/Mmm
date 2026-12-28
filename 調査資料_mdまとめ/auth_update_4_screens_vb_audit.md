# 権限・パスワード・更新系4画面（MCM0025U / 0026U / 3006U / 3005U）監査レポート

- **調査日**: 2026/12/26
- **対象規約**: `migration-rules.md`
- **対象画面**: `MCM0025U`（パスワード変更）、`MCM0026U`（パスワード初期化）、`MCM3006U`（担当者マスタ）、`MCM3005U`（作業予定登録＋`Mcm3005uAttachmentService`＋`Mcm3004uController:272`）
- **前提・制約**: 静的コード突合のみ。`git log`・実 SQL Server 照合順序/実カラム型/`NULL` 件数/`MCM_MO_KENGENKOSEI` 登録有無・`DATETIME` 精度は未確認。

---

## 1. サマリ（全67件）

| 区分 | 🔴 業務・セキュリティ・データ整合性 | 🟠 入力チェック・権限・制御 | 🟡 UI・操作性・軽微 | 合計 |
|---|---:|---:|---:|---:|
| **0025U / 0026U 共通** | 5 | 1 | 2 | **8** |
| **MCM0025U** 個別（パスワード変更） | 5 | 4 | 2 | **11** |
| **MCM0026U** 個別（パスワード初期化） | 4 | 4 | 4 | **12** |
| **MCM3006U**（担当者マスタ） | 5 | 6 | 6 | **17** |
| **MCM3005U**（作業予定登録＋添付） | 5 | 8 | 6 | **19** |
| **合計** | **24** | **23** | **20** | **67** |

---

## 2. 特に重大な検出ポイント（優先度順）

1. **ログイン不能バグ（`MCM0025U`）**: `Mcm0025uService` は `isEmpty()` しか弾かないため **半角空白のみのパスワード `"   "` が変更成功** するが、ログイン時の `McmUserDetailsService.java:104` が `trim().isEmpty()` で拒否し **ログイン不能** になる。
2. **全画面共通の認可・限度額・例外露出リスク（`MCM3006U` / 共通基盤）**:
   - `Mcm3006uService` は上限金額28桁を許容するが、ログイン時 `McmAuthenticationSuccessHandler.java:81-84,156-158` が **`intValue()`** でサイレント桁溢れ（負数・別金額化）。
   - `Mcm3006uRepository` の `SQL_DENIED_FUNCTION_IDS` / `SQL_FUNCTION_AUTHORITIES` は **`MCM_MO_KENGENBUNRUI` 結合欠落**＋fail-open コメント矛盾（VB `CPBaseForm.vb:427-434` は fail-closed）。また **`MCM3006U` は `RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT` 未登録**。
   - `GlobalExceptionHandler.java:137` が **`errorDetail` に生の `ex.getMessage()` を出力**し、AJAX にも HTML 500 / 302 `/menu` を返す（`3005U` / `3006U` / `0025U` / `0026U` 横断）。
3. **担当者マスタ同時登録・パスワード管理（`MCM3006U`）**:
   - `LOGIN_ID` の DB 重複チェック未実施（`countByLoginId` 未使用）＋ `MAX(TANTO_ID)+1` 同時採番衝突（先行行上書きリスク）。
   - 新規登録パスが `passwords` パラメータを受付（`PASSWORD_INI` 非強制・桁未検証・`trim()`）。
4. **作業予定の既存ファイル破壊・タブ衝突（`MCM3005U`）**:
   - 添付追加 `REPLACE_EXISTING` ＋ ロールバック `discard` により、同名既存ファイルがバックアップ無しで完全削除される。
   - `Mcm3004uController:272` `MCM3005U_DELIVERY` 単一スロット衝突（同期なし）＋ `MenuEntryResetInterceptor` が `MCM3005U_STATES` / `DELIVERY`（および `MCM3004U_FORMS`）を全タブ分削除。
   - `CommonUtils.getByteLength()` が空白のみを `0` バイト扱いし、4001空白がサーバーチェックを素通り（DB 桁溢れ 500）。
5. **パスワード画面のセキュリティ・排他（`MCM0025U` / `0026U`）**:
   - 両画面とも平文保存・平文比較（VB踏襲）、変更/初期化後のセッション無効化・再発行なし、生 `e.getMessage()` 露出（`0025U:353`, `0026U:222`）。
   - `TantoRepository.findByLoginId` / `OrderByLoginId` に `COLLATE Japanese_BIN2`・`NULLS LAST` 補正欠落。
   - `MCM0026U` `GET /lockKey` が利用停止中アカウントの `LASTUPDATE_DT` を返却（権限エラーも HTTP 200）。
   - `MCM0025U` `LocalDateTime.now()` 使用（秒精度排他抜け）＋ `isPasswordChangeAllowed()` fail-open。

---

## 3. 画面別 指摘一覧

### 3.1 MCM0025U / MCM0026U 共通（🔴5 / 🟠1 / 🟡2）
- 🔴 **1**: パスワード平文保存・平文比較（`McmUserDetailsService.java:122` が毎回 BCrypt 化。VB踏襲・要判断）
- 🔴 **2**: 生 `e.getMessage()` 画面露出（`Mcm0025uController:353`, `Mcm0026uController:222`, `GlobalExceptionHandler:137`）
- 🔴 **3**: `TantoRepository.findByLoginId` に `COLLATE Japanese_BIN2`・厳密 `equals` なし
- 🔴 **4**: 楽観排他 `LASTUPDATE_DT` 双方 NULL すり抜け・VB全8列→1列縮小・`datetime` 精度一致リスク（`Mcm3006uRepository` 通番127 未適用）
- 🔴 **5**: パスワード変更・初期化後のセッション無効化／再発行なし
- 🟠 **6**: 両Controllerとも `@InitBinder` `setAllowedFields` 未定義（現Formは String 3項目のみ）
- 🟡 **7**: `messages.properties` キー意味衝突（`FWM_0001E`/`MSG_0008E`）＋ `0025U` の `mcm0025u.msg.exclusive`
- 🟡 **8**: 未使用ヘルパー残存（`longToBd`/`bdToLong`/`isEmpty`）

### 3.2 MCM0025U 個別（🔴5 / 🟠4 / 🟡2）
- 🔴 **1**: 半角空白のみパスワード登録可 → ログイン時 `trim().isEmpty()` で**ログイン不能**（全角空白はログイン可で非対称）
- 🔴 **2**: 現行パスワードの入力・再認証なし（VB踏襲・要判断）
- 🔴 **3**: `LocalDateTime.now()` 使用（`ExclusiveLockKey.nextVersion` 未使用 → 同一秒内2回変更で排他抜け）
- 🔴 **4**: 更新失敗時もクライアント `oldPassword` を上書き（VB既存不具合踏襲）
- 🔴 **5**: ユーザー削除済みケースで `RuntimeException("...LOGIN_ID=" + loginId)` 生露出（`0026U` は `FWM_0009E`）
- 🟠 **6**: `isPasswordChangeAllowed()` fail-open（`Mcm0025uController:136-145`）
- 🟠 **7**: 桁数チェックが UTF-16 `.length`（`Shift_JIS` バイト数ではない）
- 🟠 **8**: 文字種・複雑度制限なし（VB踏襲）
- 🟠 **9**: `fetch` エラー時にエラー表示せず `window.location.reload()`（`index.html:418-422`）
- 🟡 **10**: `/check` 通信失敗を握りつぶし
- 🟡 **11**: 不要な `name` 属性重複

### 3.3 MCM0026U 個別（🔴4 / 🟠4 / 🟡4）
- 🔴 **1**: `ORDER BY LOGIN_ID` に NULL 並び順・`COLLATE Japanese_BIN2` 欠落（`tbl_301.sql:15` NULL許容）
- 🔴 **2**: `hasFunctionUpdateAuthority("MCM0026U")` fail-open（`Mcm0026uController:269`、`systemKengen` チェック併用あり）
- 🔴 **3**: 初期化対象範囲制限なし（他の管理者・自分も `"000000"` リセット可、VB踏襲）
- 🔴 **4**: `GET /lockKey` が `SYSTEMRIYO_FLG='0'` 停止ユーザーの `LASTUPDATE_DT` を返却＋権限エラー HTTP 200
- 🟠 **5**: `"000000"` / `"1"` の定数重複定義
- 🟠 **6**: `isEmpty` が `trim().isEmpty()`（`isBlankVb` 未使用）
- 🟠 **7**: 既定 `"000000"` 更新0件でも `MSG_0008G` 表示（通番1089・VB互換意図）
- 🟠 **8**: `SYSTEMRIYO_FLG` の型不整合リスク（Oracle `NUMBER(1)` vs Entity `String`）
- 🟡 **9**: `Tab` 順が VB と逆
- 🟡 **10**: エラー見出し判定が文言文字列のハードコード比較
- 🟡 **11**: `keepSelectedUser` が `selectedTantoNk` を無検証再表示（XSSはエスケープ済）
- 🟡 **12**: `readLockKey` 失敗をサイレントに空文字化

### 3.4 MCM3006U（🔴5 / 🟠6 / 🟡6）
- 🔴 **1**: 上限金額28桁保存 → ログイン時 `intValue()` サイレント桁溢れ
- 🔴 **2**: `SQL_DENIED_FUNCTION_IDS` / `SQL_FUNCTION_AUTHORITIES` の `MCM_MO_KENGENBUNRUI` 結合欠落・fail-open コメント矛盾＋`MCM3006U` が `RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT` 未登録
- 🔴 **3**: `LOGIN_ID` DB 重複チェック未実施（`countByLoginId` 未使用）＋ `MAX(TANTO_ID)+1` 同時採番衝突
- 🔴 **4**: `saveAjax` バインド失敗・リダイレクト版 `save` で `GlobalExceptionHandler:137` 生 `ex.getMessage()` 露出・HTML 500 返却
- 🔴 **5**: 新規登録パスが `passwords` パラメータ受付（`PASSWORD_INI` 非強制・桁未検証・`trim()`）＋ 平文保存
- 🟠 **6**: `LASTUPDATE_DT` 双方 NULL 時に排他無効
- 🟠 **7**: 権限行 INSERT 同時実行で PK 違反（500）
- 🟠 **8**: `Mcm3006uService:239,258` と JS `index.html:3963,3991` の `trim()`/`=== ''`（全角空白 `MSG_0039E` 誤判定）
- 🟠 **9**: 送信パラメータ配列件数整合不足・`deleteIds` の検証ループ未除外
- 🟠 **10**: `@InitBinder` `setAllowedFields` 未定義（現コードは個別 `@RequestParam`）
- 🟠 **11**: `findRiyokengenKbnByTantoIdAndKengenbunruiId` の空文字 `''` 未対応
- 🟡 **12〜17**: `FWM_0012E` 文言差・`TANTO_NK` 40文字/100B・JS制御文字バイト差・`mailaddresses` `pattern` 差・`index.html` 多重関数定義/`Mcm3006uForm`未使用・`OYALOGIN_ID` 循環/削除時使用中チェック（VB未実装）

### 3.5 MCM3005U（🔴5 / 🟠8 / 🟡6）
- 🔴 **1**: `MCM3005U_DELIVERY` 単一スロット衝突（`Mcm3004uController:272` 同期なし）
- 🔴 **2**: `MenuEntryResetInterceptor` が `MCM3005U_STATES` / `DELIVERY`（および `MCM3004U_FORMS`）を全タブ分削除
- 🔴 **3**: `Mcm3005uController:567,573-575` / `ScreenAuthorityInterceptor:100-102` 欠落時 fail-open
- 🔴 **4**: 添付 `REPLACE_EXISTING` ＋ ロールバック `discard` による既存ファイル破壊（＋シンボリックリンク未検証）
- 🔴 **5**: `GlobalExceptionHandler:137` 生 `ex.getMessage()` 露出・AJAX への HTML 500/302 返却
- 🟠 **6**: `CommonUtils.getByteLength()` が空白のみ `0` バイト扱い（4001空白すり抜け→DB 500）
- 🟠 **7**: `parseDate()` が `0000/01/01` 許容＋`YOTEI_DT` 型依存
- 🟠 **8**: `String.isBlank()` vs `isBlankVb()`
- 🟠 **9**: `GET /tenpu/check` のコントローラ認可欠落・`check`/`download` 表示リスト照合不足
- 🟠 **10**: 楽観排他が `LASTUPDATE_DT` のみ（双方 NULL・他列変更未検知）
- 🟠 **11**: ルート外/NULL/空 `directory` 時に無言で DB 行削除完了（`MSG_0073G`）＋ `deleteTenpu` 先行順序
- 🟠 **12**: `MaxUploadSizeExceededException` ハンドラ・事前サイズチェック欠落
- 🟠 **13**: 添付重複判定 `UPPER(TENPUFILE_NK)` の照合順序依存
- 🟡 **14〜19**: `baseName().trim()` 改変/死コード・`registerRollbackCleanup` 非活性Tx無言return・添付追加削除後の `initChangeStatus()` による `FWM_0010E`・重複 `tenpuIds`・未使用 `mode=new`/文言差・VB既存不具合（`MSG_0138` Return漏れ等）は適切に改善済

---

## 4. 未確認事項
- 実 SQL Server の照合順序・`MCM_MO_TANTO`（`PASSWORD`/`SYSTEMRIYO_FLG`/`LASTUPDATE_DT`）・`MCM_MO_SAGYOYOTEI`（`YOTEI_DT`/`LASTUPDATE_DT`）実型
- `MCM_MO_KENGENKOSEI` への `MCM0025U`/`0026U`/`3006U`/`3005U` 登録状況、および `LASTUPDATE_DT IS NULL`・`LOGIN_ID IS NULL`/大文字小文字重複・`Integer.MAX_VALUE`超上限金額の実データ有無
- `MCM_MO_TENPU.DIRECTORY` に旧VB共有パスが残る件数
