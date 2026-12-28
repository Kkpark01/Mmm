# 別PC検証シナリオ：全修正（見積9件＋Wave 1〜3）修正確認・デグレ確認ガイド

- **作成日**: 2026/12/27
- **対象修正パッチ（計4フォルダ・実ファイル重複込み86件）**:
  1. `..\見積関連_優先9件\`（14ファイル）
  2. `..\業務事故対策_Wave1\`（32ファイル）
  3. `..\セキュリティ対策_Wave2\`（24ファイル）
  4. `..\契約支払対策_Wave3\`（16ファイル）
- **使用ツール（別PC既設・[引継ぎ.md](引継ぎ.md) §2.3 / §2.5）**:
  - ブラウザ自動確認: `参照用\検証ツール\エビデンス取得用tools\run{画面}.py`（各画面フォルダの `run_evid.py` → Playwright / `%USERPROFILE%\.mcm-verify\credentials.json`）、旧 `run.js`（CDP）
  - 読み取り専用DB確認: `参照用\検証ツール\common\DbSelect.java`（**SELECT / WITH のみ**、`DECLARE` 不可、1文500行まで）
  - 構文・ビルド確認: Eclipse 再起動（Java 変更反映）、JS/HTML キャッシュ更新（`Ctrl+F5`）

> **運用上の注意（最重要）**
> - **同一ログインIDでブラウザとツールを同時に使わない**（`maximumSessions(1)` により片方が切断されます）。
> - **DB を汚さないテスト（参照・遮断・入力検証・権限拒否）を先に全件完了**してから、最後の §3.5（DB 更新あり最小確認）をテストデータで1回ずつ実施してください。
> - 本書は「最低限かつ事故リスクの高い経路を確実に押さえる」スモーク検証です。

---

## 1. 反映・事前チェック手順

1. **別PCで `git status` を確認**し、未コミット作業がない（または退避済み）ことを確認する。
2. **以下の順番を厳守して `src/` を上書きコピー**する（重複ファイルを最新版にするため）。
   1. `見積関連_優先9件\src\` → ワークスペース `mcm-web\src\`
   2. `業務事故対策_Wave1\src\` → 同上（Wave 1＋見積9件）
   3. `セキュリティ対策_Wave2\src\` → 同上（Wave 1 と重複する5ファイルは Wave 2 が最新：`Mcm2008uController`, `Mcm3001uController`, `Mcm0025uController`, `Mcm0025uService`, `Mcm3005uAttachmentService`）
   4. `契約支払対策_Wave3\src\` → 同上（`Mcm1005uController`, `Mcm1009uController`, `Mcm1010uController`, `Mcm3007uController`, `Mcm1011uController` は Wave 3 が最新）
3. **差分・ビルド確認**:
   - Eclipse でプロジェクトをリフレッシュし、コンパイルエラー 0 件を確認（必要なら `build_check.py` / `javac`）。
   - **必ずアプリを再起動**してから検証を開始する（JS/CSS/HTML のみでは再起動不要だが、初回は `Ctrl+F5` 強制再読込推奨）。
4. **事前ログイン確認**:
   - 検証用アカウント（`update` / `update2` / `readonly`）でログインできることを確認し、F12 Console / Network に JS 構文エラー・404（特に `common.js`・`mcm-maxlength.js?v=20261227`）がないことを確認する。

---

## 2. デグレ確認：既存ツールの再実行対象と「偽陽性」の見分け方

[引継ぎ.md](引継ぎ.md) §3 に記載のある既存ツールを、今回の修正対象画面中心に再実行します。

### 2.1 再実行リスト

| 画面 | 既存ツール（[引継ぎ.md](引継ぎ.md) 記載） | 主な確認目的 |
|---|---|---|
| `MCM0000U` ログイン | `mcm0000u\run_evid.py` | ログイン・セッション管理・JS デッドロック解消後の通常送信 |
| `MCM0012U` プラントマスタ | `エビデンス取得用tools\run0012add.py` | 入力検証・確認ダイアログ・`@InitBinder` 後の正常バインド |
| `MCM0013U` 納入機器マスタ | `エビデンス取得用tools\run0013add.py` | 構成・明細・個体操作、`MCM0014U` 往復 |
| `MCM0014U` 納入機器明細選定 | `mcm0014u\run_evid.py` | `SET_NM` 数値検証（`HALF_UP`・4桁）変更後の正常動作 |
| `MCM0021U` プラント付替え | `エビデンス取得用tools\run0021u.py` / `run0021u_vb.py` | `@InitBinder` 後の検索・付替え元/先設定・`fetch` 動作 |
| `MCM1003U` 取引先見積・契約一覧 | 既存 `mcm1003u\run.js`（または `run1003u.py`） | 一覧表示・`MCM1005U` 遷移 |
| `MCM1005U` 取引先契約内容 | `mcm1005u\run_add1217.js`（通常は `--allow-write` なし） | `dk` トークン分離後の通常表示・`MCM1006U` 遷移 |
| `MCM1009U` パック契約・解約 | `エビデンス取得用tools\run1009u.py` | `ORDER BY` 補正・`isBlankVb`・`dk` トークン遷移 |
| `MCM1010U` 店舗直契約・解約 | `mcm1010u\` 既存ツール（あれば） | `condSent=1`・`dk` トークン遷移 |
| `MCM2006U` / `MCM2007U` | `run2007u.py` / 既存 `mcm2006u` ツール | `MCM3007U` からの `dk` トークン遷移・`ExclusiveLockKey` |
| `MCM3006U` 担当者マスタ | `エビデンス取得用tools\run3006u.py`（`mcm3006u\run_evid.py`） | `PASSWORD_INI` 固定・`LOGIN_ID` 重複チェック後の正常操作 |
| `MCM0019U` / `MCM0024U` | `run0019u.py` / 既存 `mcm0024u` ツール | `#btnUpdate` `th:disabled` 付与後の更新権限／参照権限表示 |
| `MCM0025U` / `MCM0026U` | 既存 `mcm0025u` / `mcm0026u` ツール | パスワード画面遷移・`/lockKey` |
| `MCM3007U` / `MCM3008U` | 既存 `mcm3007u` ツール | `' ※'` 表示・`MSG_0147` 確認順序 |

### 2.2 既存ツールが × になったときに「仕様通りの正常変化（偽陽性）」か見分ける表

| 起き得る現象 | 原因（今回の意図的修正） | 判定 |
|---|---|---|
| ログアウトが `GET /menu/logout` で 405 / リダイレクトされない | **Wave 1 (`G1-08`)**: メニューログアウトを CSRF 付き `POST /menu/logout` フォーム化 | 画面の「閉じる」ボタン押下なら正常（ツール側URL直GETを修正） |
| 異常時の HTTP ステータスが 200 → **500**、AJAX 異常時が HTML → **JSON (`403`/`500`)** | **Wave 2 (`G1-04`/`G1-06`/`T-02`)**: 従来の誤った HTTP 200 HTML 返却を是正 | 正常（画面メッセージに例外生文言が出ていなければ OK） |
| `error/500` 画面に例外詳細 `errorDetail` が出ない | **Wave 2 (`T-01`)**: 生 `ex.getMessage()` の露出を廃止 | 正常 |
| `MCM1005U` / `MCM2006U` / `MCM2007U` / `MCM3005U` の遷移URLに **`?dk=...`** が付く／再読み込み（F5）で期限切れになる | **Wave 2/3**: 単一スロット競合防止の 1回消費 `dk` トークン化 | 正常（正規リンクから開き直す） |
| `MCM0014U` で `SET_NM` に `0.6` / `123.5` 等を入れるとエラーになる | **Wave 1 (`MCM0013U #12`)**: `MCM0013U` と同じく `HALF_UP`・4桁・1〜9999 に統一 | 正常 |
| `MCM0025U` で空白のみのパスワード登録がエラーになる | **Wave 1 (`MCM0025U #1`)**: ログイン不能になる空白PW登録を禁止 | 正常 |
| `MCM3006U` をシステム管理権限なしユーザーで開くと拒否される | **Wave 2 (`MCM3006U #2`)**: `RESTRICTED_FOR_NO_SYSTEM_MANAGEMENT` へ追加 | 正常（管理権限ユーザーで再確認） |
| `MCM0019U` / `MCM0024U` で参照ユーザーが `#btnUpdate` を初期状態から押せない | **Wave 2 (`G3-J-13`)**: `th:disabled="${isUpdateAuthority != true}"` 付与 | 正常 |
| `MCM0012U` で解約済（`JOTAI=4`）契約に紐づく行が編集不可になる | **Wave 1 (`MCM0012U 🔴5`)**: VB `UKA.JOTAI IN (2, 4)` へ是正 | 正常 |

---

## 3. 修正確認の最小テストシナリオ（Wave 別・全網羅）

### 3.1 共通基盤・認証・フロント（Wave 1 & 2）

| ID | 対象 | 方法 | 最小手順 | 合格条件（期待結果） |
|---|---|---|---|---|
| C-01 | ログアウト POST 化＋セッション解放 (`G1-08`/`09`) | ブラウザ | ログイン → メニュー「閉じる」押下 → ブラウザの「戻る」押下 → 再ログイン | 1) Network で `POST /menu/logout` が実行され `/login?logout` へ遷移（`JSESSIONID` 破棄）<br>2) 戻るで保護画面を開くと `/login` へ誘導<br>3) 再ログインが即座に通る |
| C-02 | `MCM1003P` 担当者印空欄解消 (`G1-07`) | ブラウザ + Excel目視 | `MCM1005U` 等から契約手続依頼書（`MCM1003P`）を出力 | 担当者印（姓）が**空欄にならず**ログインユーザーの姓が表示される |
| C-03 | `GlobalExceptionHandler` HTTP 500 / `errorDetail` 非露出 / AJAX JSON (`G1-04`/`T-01`/`T-02`) | PowerShell / ブラウザ | 存在しない数値ID等の異常URL（または一時的な異常リクエスト）を送信。<br>`X-Requested-With: XMLHttpRequest` 付きでも送信 | 1) 通常リクエスト: HTTP **500**、`errorDetail`（SQL/クラス名/パス）が HTML に出ない<br>2) AJAX: HTTP **403 または 500** の JSON `{status, error, message}` が返る |
| C-04 | Open Redirect 遮断 (`G1-05`) | PowerShell | `Referer: https://evil.example/` や `Referer: http://<検証ホスト>/mcm//evil.example` を付けて業務例外（例: `AuthorityException`）を起こす | `Location` ヘッダーが外部ドメインや `//evil.example` にならず **`/menu`** へ落ちる |
| C-05 | `AccessDeniedException` 捕捉 (`G1-06`) | ブラウザ / PowerShell | 参照専用ユーザー（`readonly`）で `MCM0023U` の更新系 API（`@PreAuthorize("hasRole('UPDATE')")`）へアクセス | HTTP 200 の 500 HTML にならず、通常は `/menu` リダイレクト＋固定文言、AJAX は **403 JSON**（生メッセージなし） |
| C-06 | `MenuEntryResetInterceptor` 多重タブ保護 (`G1-15`, `MCM0012U 🟠9`) | ブラウザ（2タブ） | タブAで `MCM1009U`（または `MCM1010U`/`MCM0012U`/`MCM3005U`）を検索・入力済状態にする → タブBでメニューから同画面（`?menu=1`）を開く → タブAを操作 | タブAの検索結果・作業状態・二重送信トークンが**消えない** |
| C-07 | `common.js` プログレスオーバーレイ非デッドロック (`J-01`/`J-02`) | ブラウザ | 1) `login.html` で空送信（`preventDefault` 発火）<br>2) `MCM0021U` や `MCM1004U` で入力エラー送信 | 画面全体の処理中オーバーレイが**残らず再操作できる** |
| C-08 | `mcm-maxlength.js` Shift_JIS バイト判定 (`J-04`) | ブラウザ | 任意画面の最大バイト数指定欄（例: 備考や名称、`data-keep-maxlength` 非付与欄）に上限超過の全角文字を入力してフォーカスアウト | UTF-16 文字数ではなく **Shift_JIS（CP932）バイト数**で超過検知される |
| C-09 | `MCM0019U` / `MCM0024U` `#btnUpdate` 初期非活性 (`J-13`) | ブラウザ | `readonly` ユーザーで `MCM0019U`・`MCM0024U` を開く（可能なら Network を Slow 3G に設定） | 読込直後の HTML 時点で「登録」ボタンに `disabled` が付いており、動的 JS 読込前でも押せない |

---

### 3.2 審査・承認・見積関連（見積9件 ＋ Wave 1 & 2）

| ID | 対象 | 方法 | 最小手順 | 合格条件（期待結果） |
|---|---|---|---|---|
| A-01 | 見積優先9件（`MCM2005U`/`1001P`/`1002U`/`1003P`/`1005U`） | ブラウザ + Excel目視 | 1) `MCM1001P`（見積依頼書）出力<br>2) `MCM1003P`（契約手続依頼書）出力<br>3) `MCM2005U` 等で任意項目を空欄にして挙動確認 | 1) シート名に余分な `見積依頼書_` がない<br>2) `MCM1003P` の契約/解約金額が通貨書式（数値セル）で表示<br>3) 合計値・`CONTROLLER_FLG` 集計に明らかなズレがない |
| A-02 | `MCM2008U` / `MCM3001U` 検索・限度額 (`#1,#7,#8` / `R1,R5`) | ブラウザ | 上限金額設定ユーザーで `MCM2008U`・`MCM3001U` を検索（`MCM_UM_MITSUMORI` 欠損レコードがある場合は対象に出ないことを確認）。上限超過の行は承認・差戻しとも不可を確認 | 1) 金額欠損・明細0件の行が誤って承認/差戻し対象にならない<br>2) **30億超上限**（`G1-02` 該当アカウントがある場合）が `int` 溢れで負数/小額扱いにならない |
| A-03 | `MCM2008U` / `MCM3001U` 差戻し0件誤表示 (`#6` / `R7`) | Playwright（`route` で状態不一致シミュレーション）or ブラウザ | 差戻し対象が審査中/承認中でない状態で差戻し実行 | 「差戻しを完了しました。」にならず **`MSG_0126E`**（`差戻し可能な申請が選択されていません。`）が表示される |
| A-04 | `MCM3001U` 複合画面権限・`tenpuId` 検証 (`O1`/`O2`/`O3`/`O7`) | ブラウザ / PowerShell | 1) `MCM1005U` のみ不可・`MCM2003U` 可（またはその逆）のユーザーで `MCM3001U` へ `kensakuKbn` を改ざん送信<br>2) `GET /mcm3001u/attachment?relationId=...&tenpuId=<別案件ID>` を送信<br>3) `POST /mcm3001u/search` に `rows[0].kingaku=1` を混ぜる | 1) 権限のない区分は拒否され、両ラジオ無効時に TK へフォールバックしない<br>2) 別案件 `tenpuId` は拒否される<br>3) `rows[*]` 偽造は無視される<br>4) 異常時に生 `e.getMessage()` が出ない |
| A-05 | `MCM1011U` 参照権限 fail-closed (`#8`) | ブラウザ | `MCM1011U` 権限が「なし」のユーザーで `/mcm1011u`・`/mcm1011u/search`・添付 DL へ直アクセス | すべて拒否される（`MCM1011U` 参照/更新ユーザーは正常表示） |
| A-06 | `MCM3001U` / `MCM2008U` / `MCM1011U` 捺印 (`#4`/`R3`/`R4`) | ※§3.5 DB更新あり | （テスト用案件がある場合のみ）1) 正常捺印 2) 図形欠落テンプレートでエラー停止を確認 | 図形欠落時に**未捺印のまま承認確定せず例外エラー**で止まる。ロールバック時は元ファイルが保全される |

---

### 3.3 権限・パスワード・担当者・添付（Wave 1 & 2）

| ID | 対象 | 方法 | 最小手順 | 合格条件（期待結果） |
|---|---|---|---|---|
| U-01 | `MCM0025U` 空白PW拒否・fail-closed (`#1,#6`) | ブラウザ / PowerShell | 1) 新PWに `"   "`（半角空白）や `"　　"`（全角空白）を入れて変更実行<br>2) `MCM0025U` 更新権限のないユーザーで POST | 1) 必須エラーで拒否される<br>2) 更新権限なしは拒否される（`"2"` 明示一致のみ許可） |
| U-02 | `MCM0026U` 停止ユーザー `/lockKey` 拒否 (`#4`) | ブラウザ / PowerShell | 利用停止中（`SYSTEMRIYO_FLG='0'`）ユーザーの `LOGIN_ID` で `GET /mcm0026u/lockKey` を呼出 | `LASTUPDATE_DT` が返らず拒否/空応答になる（有効ユーザーは取得可） |
| U-03 | `MCM3006U` システム管理制限・`PASSWORD_INI` 固定 (`#2,#5`) | ブラウザ / PowerShell | 1) システム管理権限「なし」ユーザーで `/mcm3006u` へ直アクセス<br>2) 権限ありユーザーで `POST` に偽の `passwords[0]=hacked` を混ぜて新規登録（§3.5 のテストユーザー使用時） | 1) 拒否される<br>2) `passwords` パラメータは無視され `PASSWORD_INI` が入る |
| U-04 | `MCM3005U` 遷移 `dk` トークン分離 (`#1`) | ブラウザ（2タブ） | `MCM3004U` からタブAで案件X、タブBで案件Yの `MCM3005U` を開く（両方ロード後にタブAをリロード/操作） | URL に `?dk=...&torokuId=...` が付き、案件Xと案件Yが**取り違えられない** |
| U-05 | `ExclusiveLockKey` 破損キー拒否 (`G2-C1`) | PowerShell | `LASTUPDATE_DT IS NULL` のテスト行（§4で確認）に対する更新 POST で、ロックキーに `"invalid"` を送る（**Playwright `route` 遮断か、検証用の不正値確認のみ**） | すり抜けず `ExclusiveControlException`（`FWM_0009E`）で拒否される |

---

### 3.4 マスタ更新系・契約・解約・支払・保守（Wave 1, 2, 3）

| ID | 対象 | 方法 | 最小手順 | 合格条件（期待結果） |
|---|---|---|---|---|
| M-01 | `MCM0012U` 解約済保護 (`🔴5`) | ブラウザ | §4 の SQL で抽出した `UKA.JOTAI = '4'`（解約）に紐づくプラントを `MCM0012U` で開く | 該当ブランド構成行が **ReadOnly（削除・変更不可）** になっている |
| M-02 | `MCM0012U` `/deletable` 認可・クロスプラント IDOR (`🔴3,#4`) | ブラウザ / PowerShell | 1) `readonly` ユーザーで `GET /mcm0012u/deletable?brandkoseiId=<id>` を呼出<br>2) `update` ユーザーでプラントA表示中に別プラントBの `brandkoseiId` を `/deletable`・`/deleteRow`・`/update` に送信 | 1) **HTTP 403 JSON** (`{deletable: false, ...}`)<br>2) 他プラント行は拒否され更新・削除されない |
| M-03 | `MCM0012U` / `MCM0021U` `@InitBinder` (`🔴2` / `#5`) | PowerShell | `POST /mcm0012u/update` に `plantNotFound=true` や `dtsrenkeiFlg=1`・`motoRows[5000]` 等を混ぜて送信 | 非許可項目は無視され、`1000` 超インデックスは大量メモリ確保されない |
| M-04 | `MCM0013U` `controllerFlg` 不正値・非選択編集行 (`#5,#6`) | Playwright / PowerShell | テスト用プラントで `controllerFlg=2` や `abc` を送信（`ctrl == false` の構成） | `NumberFormatException` 500 にならず、許可値検証エラーで拒否される |
| M-05 | `MCM0013U` `DataAccessException` ログ・誤認解消 (`#1,#2`) | ブラウザ + ログ | （意図的な制約エラー等を発生させた際）画面メッセージとアプリログを確認 | 1) 画面に生 `e.getMessage()` や NPE が出ない<br>2) ログにスタックトレースが記録され、整合性違反が「排他エラー」と誤表示されない |
| M-06 | `MCM0014U` ⇄ `MCM0013U` `SET_NM` 丸め統一 (`#12`) | ブラウザ | `MCM0014U` で `SET_NM` に `0.6` / `123.5` / `2.5` を入力して「設定」 | `0.6`・`123.5` はエラー拒否。`2.5` は **`HALF_UP`（`3`）** で `MCM0013U` と一致 |
| M-07 | `MCM1005U` / `MCM2006U` / `MCM2007U` `dk` トークン分離 (`Wave 3`) | ブラウザ（2タブ） | 1) `MCM1009U`/`1010U`/`1011U` から2タブで別案件の `MCM1005U` を開く<br>2) `MCM3007U` から2タブで別案件の `MCM2006U`・`MCM2007U` を開く | それぞれ URL に `?dk=...` が付き、2タブ間で対象案件が**混線しない** |
| M-08 | `MCM1010U` 破棄後再検索の条件反映 (`No.2`) | ブラウザ | 検索後に条件欄を別の値へ書き換えた状態で破棄（キャンセル可、Playwright `route` で ID=-1 置換でも可）→ Network で POST パラメータ確認 | 送信ペイロードに **`condSent=1`** と変更後の6テキスト・4チェックボックスが含まれる |
| M-09 | `MCM3007U` `' ※'` 表示 (`No.1`) | ブラウザ | §4 の SQL で抽出した `FUSEI IS NOT NULL` の取引先契約を `MCM3007U` で検索 | `KEIYAKU_NO` の末尾に **` ※`**（空白＋`FUSEI`）が表示される |
| M-10 | `MCM3008U` 確認順序 (`No.5`) | ブラウザ | 本人依頼行・確認済行のみチェックして「確認」押下 | `MSG_0147` 確認ダイアログが**出ず**、`MSG_0146G` で送信中止される |
| M-11 | `MCM3002U` `MCM3005P` 印刷設定 (`R-2`) | ブラウザ + **Excel目視** | 複数ページになる条件で `MCM3002U` から ZIP 出力 → `支払い明細.xls` を Excel で開き「ページ設定／印刷プレビュー」を確認 | 1ページに極端縮小されず、**横1ページ・縦自動（`fitHeight=0`）** かつ見出し行が各ページに繰返し表示される |
| M-12 | `MCM3003U` 保守点検検索 (`#1`) | ブラウザ | `MCM3003U` で通常検索・複数件検索を実行 | SQL エラー（特に **`error 468` 照合順序競合**）が発生せず、空文字 `''` 由来の `BRAND()` 等が出ない |

---

### 3.5 DB 更新が伴う最小確認（**必ずテストデータのみ・実施後ロールバック/原状復帰**）

1. **`MCM0012U` `emptyToNull` (`🔴6`)**: テスト用プラントで任意テキスト列（`BIKO` 等）を空欄にして登録 → §4 の SQL で DB 値が `''` ではなく **`NULL`** になっていることを確認。
2. **`MCM3006U` `LOGIN_ID` 重複・採番 (`#3`)**: 既存 `LOGIN_ID` と同一値で新規登録し、「重複したログインIDが存在します。」で拒否されることを確認。
3. **`MCM0025U` 楽観排他・`nextVersion` (`#3`, 共通 `#4`)**: テストユーザーで2タブ開き、タブAでPW変更後にタブBで変更 → タブBが排他エラー（`FWM_0009E`）で止まることを確認。
4. **`MCM3005U` 添付退避・復元 (`#4`)**: テスト案件で同名ファイルを上書きして正常終了 → `.bak` ファイルがフォルダに残っていないことを確認（可能なら意図的エラー時に元ファイルが消えていないことも確認）。
5. **`MCM0013U` 非選択構成の編集行検証 (`#5`)**: テスト用プラントで構成Aを編集中に構成Bへ切り替え、構成Aの編集行に不正値を入れて登録 → 検証で止まること（未変更の既存不正行は止めないこと）を確認。
6. **`MCM0021U` 付替え確認 (`#1`)**: テスト用プラントで `findMotoByPlantId`/`findSakiByPlantId` の一覧に別プラント行が混入せず、正常付替えできることを確認。

---

## 4. `DbSelect.java`（読み取り専用）で実行する最小 SQL チェック

`参照用\検証ツール\common` で以下を実行し、**テストデータの特定**と **据え置き3件の判断材料** を一度に取得します（すべて `SELECT` のみ・500行以内）。

### 4.1 `MCM0012U` / `MCM3007U` テストデータ抽出

```sql
-- 1) 解約済(JOTAI=4)に紐づくブランド構成行（M-01 用）
SELECT TOP 10 BK.PLANT_ID, BK.BRANDKOSEI_ID, BK.BRANDSYOSAI_NK, UKA.JOTAI
FROM MCM.MCM_MA_BRAND_KOSEI BK
INNER JOIN MCM.MCM_UK_BRAND UKC ON UKC.BRANDKOSEI_ID = BK.BRANDKOSEI_ID
INNER JOIN MCM.MCM_UK_KIKAN UKB ON UKB.UK_KIKAN_ID = UKC.UK_KIKAN_ID
INNER JOIN MCM.MCM_UK_KEIYAKU UKA ON UKA.UK_KEIYAKU_ID = UKB.UK_KEIYAKU_ID
WHERE UKA.JOTAI = 4;

-- 2) MCM3007U の FUSEI IS NOT NULL 確認用（M-09 用）
SELECT TOP 10 V.TK_KEIYAKU_ID, V.KEIYAKU_NO, V.FUSEI
FROM MCM.MCM_TM_KEIYAKU_NO_V V
WHERE V.FUSEI IS NOT NULL AND DATALENGTH(V.FUSEI) > 0;

-- 3) MCM0021U 不整合データ有無（MAE.PLANT_ID != MAD.PLANT_ID）
SELECT COUNT(*) AS MISMATCH_CNT
FROM MCM.MCM_MA_KIKIKOSEI MAE
INNER JOIN MCM.MCM_MA_KIKIKOTAIKANRI MAG ON MAG.KIKIKOSEI_ID = MAE.KIKIKOSEI_ID
INNER JOIN MCM.MCM_MA_BRAND_KOSEI MAD ON MAD.BRANDKOSEI_ID = MAG.BRANDKOSEI_ID
WHERE MAE.PLANT_ID IS NULL OR MAE.PLANT_ID <> MAD.PLANT_ID;
```

### 4.2 Wave 1〜3 未確認事項・据え置き判断用チェック

```sql
-- 4) MCM_MA_BRAND_KOSEI.HYOJIJUN NULL 件数 / LASTUPDATE_DT NULL 件数（代表的なテーブル）
SELECT
  (SELECT COUNT(*) FROM MCM.MCM_MA_BRAND_KOSEI WHERE HYOJIJUN IS NULL) AS BK_HYOJIJUN_NULL,
  (SELECT COUNT(*) FROM MCM.MCM_MA_PLANT WHERE LASTUPDATE_DT IS NULL) AS PLANT_LOCK_NULL,
  (SELECT COUNT(*) FROM MCM.MCM_MO_TANTO WHERE LASTUPDATE_DT IS NULL) AS TANTO_LOCK_NULL,
  (SELECT COUNT(*) FROM MCM.MCM_MO_TANTO WHERE DATALENGTH(TANTO_NK) > 50) AS TANTO_NK_OVER_50B,
  (SELECT COUNT(*) FROM MCM.MCM_MO_TANTO WHERE PASSWORD IS NOT NULL AND LEN(PASSWORD + N'.') - 1 = 0) AS TANTO_BLANK_PW;

-- 5) 主要カラムの実型・長さ・照合順序（VARCHAR vs NVARCHAR / datetime vs datetime2）
SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE, IS_NULLABLE, COLLATION_NAME
FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA = 'MCM'
  AND (
    (TABLE_NAME = 'MCM_MA_KIKIMEISAI' AND COLUMN_NAME IN ('BIKO', 'CREATED_BY', 'LASTUPDATE_BY'))
    OR (TABLE_NAME = 'MCM_MA_PLANT' AND COLUMN_NAME IN ('SUPPORT_ID', 'LASTUPDATE_DT', 'CREATED_BY', 'LASTUPDATE_BY'))
    OR (TABLE_NAME = 'MCM_MA_BRAND_KOSEI' AND COLUMN_NAME IN ('HYOJIJUN', 'DREMOS_NM', 'SYSTEMSEKKEI_KIN', 'KIHONSEKKEI_KIN', 'PROGRAMSAKUSEI_KIN'))
    OR (TABLE_NAME = 'MCM_MO_TANTO' AND COLUMN_NAME IN ('LOGIN_ID', 'PASSWORD', 'TANTO_NK', 'LASTUPDATE_DT'))
  )
ORDER BY TABLE_NAME, COLUMN_NAME;

-- 6) BaseController 一括 fail-closed 判断用：MCM_MO_KENGENKOSEI 未登録の画面/帳票ID確認
SELECT DISTINCT K.KINO_ID
FROM MCM.MCM_MO_KINO K
LEFT JOIN MCM.MCM_MO_KENGENKOSEI KK ON KK.KINO_ID = K.KINO_ID
WHERE KK.KINO_ID IS NULL
ORDER BY K.KINO_ID;

-- 7) MCM0012U emptyToNull 確認（M-01 実施後・任意）
SELECT TOP 5 PLANT_ID, BIKO, DATALENGTH(BIKO) AS BIKO_LEN
FROM MCM.MCM_MA_PLANT
WHERE BIKO = N'';
```

※ `search_tenken.sql` 自体は、`mcm-web\src\main\resources\sql\mcm3003u\search_tenken.sql` の `?`（4箇所）を対象期間等の実値へ置換した**一時コピー**を `DbSelect.java` に通して、`error 468`（照合順序競合）が出ないことを確認してください（元ファイルは編集しないこと）。

---

## 5. 検証記録テンプレート & 別PCのAIへ渡すプロンプト例

### 5.1 記録フォーマット（NG 切り分け用）

```text
| シナリオID | 結果(OK/NG/未実施) | 現象・スクショ・ログ要点 | 切り分け(既存ツール偽陽性 / 修正漏れ / デグレ / DB依存) |
|---|---|---|---|
| C-01 | | | |
| ... | | | |
```

### 5.2 別PCのAIに Playwright 最小検証スクリプトを作らせるプロンプト例
> `調査資料_mdまとめ\別PC検証シナリオ_全修正確認.md` と `引継ぎ.md` §2.5（雛形 `run1003u.py` / `run1009u.py`）を読んでください。  
> DB を更新しない範囲（`C-01`, `C-03`〜`C-09`, `A-02`〜`A-05`, `U-01`〜`U-04`, `M-01`〜`M-10`, `M-12`）の最小スモーク確認を行う `run_wave_smoke.py` を作成し、結果の ○/× 一覧と NG 原因の切り分けを報告してください。Excel 目視項目（`C-02`, `A-01`, `M-11`）と §3.5（DB 更新あり）は手動手順として残してください。
