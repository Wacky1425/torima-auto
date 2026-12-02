# Windows + ADB 実機テスト（Torima QA）

完成状況：PC上のローカルエージェント向けランナー・起動スクリプト・QA診断出口を実装。
クラウドのこのチャットとWindowsのシェルは接続されていない。ADBがWindowsで接続済みでもクラウドからは見えない。
初回のWindows実行、Codexサインイン、OPPO上の動作は未確認。これはリモート操作サーバーや常駐無人エージェントではない。

## 最初の一度

Windows PowerShellで専用フォルダーへcloneする。既存cloneがある場合はそちらの未保存変更を保護して使う。

```powershell
git clone --branch dev/torima https://github.com/Wacky1425/torima-auto.git "$env:USERPROFILE\source\torima-auto-lab"
cd "$env:USERPROFILE\source\torima-auto-lab"
powershell -ExecutionPolicy Bypass -File .\app\device-lab\Start-DeviceLab.ps1 -InstallCodex
```

必要：Git、Python 3.10以上（pythonコマンド）、既存adbのPATH、Codex（なければNode.js LTSのnpmで導入）。
管理者権限は不要。ExecutionPolicyはこのプロセスだけで、PC全体の設定変更はしない。
Codexの認証画面とAndroidの確認画面は本人が操作する。API鍵をGitへ保存しない。
スクリプトは端末が1台だけならそれを選ぶ。複数の場合は `-Serial 'adb devicesに表示された値'` を指定。
シリアルはGit無視のlocal.jsonだけへ保存する。
CodexのサンドボックスがADBホストへ接続できない場合は通常の権限確認でADB操作を許可する。全権限の無効化フラグは使わない。

ワイヤレスは既存のペアリングを使う。切断時は本人のWindowsで `adb devices` を確認し、Androidが示す接続先へ `adb connect IP:PORT`。
接続ポートとペアリングポートを混同しない。自動でネットワーク走査、再ペアリング、`adb tcpip`、ADBサーバーの外部公開をしない。
Wi-Fi変更・ロック・バッテリー節約により切断することがあるので無人で常時つながるとは保証しない。

## ローカルエージェントが実行するもの

```powershell
python app/device-lab/lab.py doctor
python app/device-lab/lab.py update
python app/device-lab/lab.py smoke --seconds 10
```

- update：公開QA manifestのアプリID/配布経路/サイズ/SHA256を確認→ADB install -r。署名はAndroidでも検証。アンインストール・ダウングレード・権限一括付与はしない。
- smoke：QA起動→複数画面PNG/UI階層/QA PIDログ→診断ZIP→QA停止。回収開始ボタンは押さない。
- capture：現在の許可アプリの画面とUI階層を取得。
- diagnostics：QA専用ContentProviderから既存の診断ZIPを取得。QA100030以前には出口がない。
- tap --x N --y N：明示端末、前面アプリ、画面内、時間/回数制限を検査して1タップ。文字入力・任意shell・任意パッケージ起動は提供しない。
- observe --seconds 30：現在の許可アプリを2秒間隔で観測し、終了/失敗時にQAを停止。これはAIによる判断・テスト成功判定とは別。
- scenario --plan app/device-lab/local-plan.json：ローカルJSONの有限手順を実行。許可stepはlaunch/capture/tap/wait/diagnosticsのみ。終了時QA停止。
- stop：QAのみforce-stop。正式版/トリマ/データを削除しない。以降の操作はSTOPファイルで止める。

出力：`app/device-lab/artifacts/<日時-PID>/`。raw画像・UI・ZIPには個人情報が含まれ得る。
QA PIDログはURL/メール/Bearerを伏せるが、完全な匿名化を保証しない。外部へ自動送信しない。public Gitには追加しない。
前面は撮影の前後にも確認し、変化を検出した画像は破棄する。ただし他アプリの一瞬の重なりまで完全に防げるものではない。
緊急停止：`python app/device-lab/lab.py stop`、またはSTOPという空ファイルをこのフォルダーに作る。
再開は本人が停止理由を確認してSTOPを削除。プロセス強制終了後に残った.device-lockは、実行中プロセスがないことを確認して削除。

設定scopeの初期値qaはQAアプリだけ。実トリマのテストを本人が許可した後に限りqa-torimaへ変更。
Play/ブラウザ/設定/認証/ロック画面は許可しない。テスト以外に端末を使いたい場合はテストを停止する。
既存の自動回収を開始して観測する場合、終了時にQAを停止して3時間ループの継続を防ぐ。

## ローカルビルドと署名

同じQAの鍵はGitHub Secretsから読み出せない。最初はActionsでテスト/ビルドした公開QAを自動インストールする。
既存の正規QA鍵をWindowsに別途安全に配置できた場合だけ環境変数を設定し、Start-DeviceLab.ps1 -BuildQaを使える。
必要変数：JAVA_HOME（JDK21）、ANDROID_HOME（SDK35/build-tools35）、TORIMA_KEYSTORE、TORIMA_STORE_PASSWORD、TORIMA_KEY_ALIAS、TORIMA_KEY_PASSWORD、QA_VERSION_CODE。
秘密はプロセス環境に限り、リポジトリ/コマンド履歴へ平文で残さない。共有プロジェクト設定やCIは変更しない。
install-local --apk <APK> --build-tools <SDK/build-tools/35.0.0>は、aaptでQA ID/版を検証し、apksignerで候補と現在インストール済みQAの証明書を比較してからinstall -rする。公開QAが未導入なら先にupdateで導入する。署名不一致やダウングレード拒否では停止し、アンインストールしない。

## 反復の担当

Start-DeviceLab.ps1はAGENT_TASK.mdをローカルCodexへ渡す。
Codexがartifactを直接読み、原因分析・修正・単体テスト・QA更新・再実行を最大3サイクルで行う。
ランナー単体はAI判断をしない。タイマー終了やクリック完了は報酬回収成功を意味しない。
ユーザーの開始指示はローカルCodexに届く必要がある。このチャットの指示が自動転送される仕組みは未実装。

参照：OpenAI CLI https://developers.openai.com/codex/cli 、Windows https://developers.openai.com/codex/windows
Android ADB https://developer.android.com/tools/adb
