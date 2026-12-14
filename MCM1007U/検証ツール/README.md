# MCM1007U（単価精査）修正確認ツール

起動中の `mcm-web` を Chrome（CDP）で自動操作し、修正した **通番 1335・1336・1339** を確認して判定レポート（`report.md`）と通番入りスクリーンショットを出力します（**DB 更新なし・読み取り専用**）。

## 事前準備
1. `mcm-web` を起動しておく（既定 URL：`http://localhost:8080/mcm`、変更時は環境変数 `MCM_BASE_URL`）。
2. `%USERPROFILE%\.mcm-verify\credentials.json` に `update` ユーザー情報を配置済みであること（既存ツールと共通）。

## 実行方法
```powershell
cd 検証ツール
node run.js
```

### オプション・環境変数
- `node run.js --headed`：ブラウザ画面を表示しながら実行
- `node run.js --only R01,R02`：指定シナリオのみ実行
- `MCM1004U_TM_KEIYAKUJIKAN_ID`：任意。未指定時は `/mcm1003u` 検索から自動で見積依頼を取得し、`MCM1004U` の「照会」経由で `MCM1007U` を開きます。

## 出力証跡（`evidence\{日時}\`）
- `report.md`：**通番ごとの判定と該当スクリーンショットの対応表**を出力します。
- スクリーンショット（ファイル名に通番を明記）：
  - `通番1335_01_初期フォーカスと選択.png`
  - `通番1335_02_Tab移動_閉じる.png`
  - `通番1336_01_EndとCtrlEnd移動.png`
  - `通番1336_02_ShiftSpace行選択.png`
  - `通番1336_03_PageDown移動.png`
  - `通番1339_01_初期並び順確認.png`
