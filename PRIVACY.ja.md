# プライバシーポリシー — AndPilot

**発効日:** 2026年12月7日  
**アプリケーションパッケージ:** `com.yugahashimoto.andpilot`  
**開発者:** Yuga Hashimoto (`https://github.com/yuga-hashimoto/and-pilot`)

> **[English Privacy Policy is available here (PRIVACY.md)](./PRIVACY.md)**

AndPilot は **ローカルファースト・プライバシーバイデザイン** で設計されたオープンソースアプリです。開発者はテレメトリサーバー、解析基盤、広告 SDK、クラウドストレージを一切運用していません。

---

## 1. AccessibilityService API の利用開示と端末内完結処理

AndPilot は、ユーザーが明示的に指示・承認した画面操作（ボタンのタップ、スクロール、非パスワード欄へのテキスト入力、画面遷移など）を自動実行する目的でのみ Android の **AccessibilityService API**（`AndPilotAccessibilityService`）を使用します。

- **Google Play 版（`play` フレーバー）：**
  - AccessibilityService API を通じて取得する画面要素情報（ノードのテキスト、コンテンツ説明、View ID、座標範囲等）は、対象 UI 要素の特定および承認済み決定的スクリプトのステップ検証のために **端末内の揮発メモリ上でのみ処理** されます。
  - **収集・外部送信ゼロ：** `play` フレーバーでは、AccessibilityService で取得した画面情報を収集、リモート保存、第三者提供、または外部の AI モデルやクラウド API へ送信することは **一切ありません**。
  - 画面を自律的に読み取って外部送信する自律エージェント機能は、ビルド時にバイナリから完全に除外されています（`BuildConfig.ALLOW_AUTONOMOUS_AGENT = false`）。
- **Direct 版（`direct` フレーバー — GitHub Releases / F-Droid 配布のみ）：**
  - 決定的スクリプトに加え、オプションとして Set-of-Mark (SoM) 自律モードを備えています。ユーザーが自律モードを明示的に有効化・開始した場合に限り、保護対象外アプリの圧縮 UI ツリーや注釈付きスクリーンショットが、次の操作を決定するためにユーザー設定の AI プロバイダーへ送信されます。
- **共通の安全保護（両フレーバー）：**
  - パスワード入力欄（`isPassword`）および金融・銀行・決済系アプリはデフォルトでブロックされます（`SensitiveAppGuard`）。
  - 本アプリは障がい者支援向けのアクセシビリティツールとしては宣言していません（`isAccessibilityTool` は `false`）。
  - 実行中の操作は非常停止オーバーレイからいつでも即座に中断でき、AccessibilityService 権限も Android 設定からいつでも取り消せます。

## 2. 端末内に保存されるデータ

以下のデータは端末のアプリ専用プライベート領域（`android:allowBackup="false"`）にのみ保存されます。

- チャット履歴、作成した自動化スクリプト、承認ハッシュ（`WorkflowApprovalHash`）、実行ログ（Room データベース）。
- スケジュール実行の定義（`WorkManager` / `AlarmManager`）。
- ローカル OpenCode ランタイムの設定および認証情報（`EncryptedSharedPreferences` / Android Keystore 等で保護）。
- ローカル OpenCode サーバーはループバック `127.0.0.1:4098` のみにバインドし、自動生成された HTTP Basic 認証と `"share": "disabled"` を適用します。

端末内のデータは、アプリ内操作または Android のアプリデータ消去・アンインストールによっていつでも完全に削除できます。

## 3. 外部 AI プロバイダーと無料モデルの学習リスク・オプトアウト案内

AndPilot 自体はユーザーデータを収集しませんが、ローカル OpenCode ランタイム経由で外部 AI モデルとチャットする場合、**ユーザーがチャット欄で明示的に送信したテキスト・音声認識結果・添付画像・ファイル** は、選択した外部 AI プロバイダーへ端末から直接送信されます。

> **無料モデル（`big-pickle` / `:free` 等）利用時の重要事項：**
> - 無料エンドポイント（OpenCode の `big-pickle` や OpenRouter の `:free` モデルなど）は、**送信されたプロンプト・応答・添付ファイルをログ記録し、モデルの学習や改善に利用する場合があります**。
> - AndPilot は `ModelPrivacyClassifier` により無料／学習利用リスクのあるモデルを識別して警告を表示し、送信前には端末内 `PiiScanner` でメールアドレス・電話番号・クレジットカード番号・API キー・認証情報等の混入を自動チェックします。
> - **学習利用からオプトアウトする方法：**
>   1. 無料モデル（`big-pickle` / `:free`）の使用を止め、**ゼロデータ保持（Zero Data Retention）または学習不使用ポリシーを備えた有料 BYOK API プロバイダー**へ切り替えてください（各プロバイダーの管理画面でプロンプトログ／学習オプトアウト設定を有効にしてください）。
>   2. または OpenCode の接続先を **セルフホスト／ローカル LLM**（プライベートネットワーク上の Ollama / vLLM 等）に設定し、プロンプトが外部へ出ないように構成してください。
>   3. 無料モデル使用時は、パスワード、ワンタイムコード、金融情報、機密文書を絶対にチャットへ入力しないでください。

## 4. 使用する権限一覧

| 権限 | 利用目的 |
| :--- | :--- |
| `BIND_ACCESSIBILITY_SERVICE` | ユーザー承認済みの UI 自動操作を端末内で実行するため（第1項参照）。 |
| `INTERNET` | ローカル OpenCode ランタイム経由で、ユーザーが選択した外部 AI プロバイダー API と通信するため。 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 端末内 OpenCode サーバーおよび承認済みワークフローの実行を維持するため。 |
| `POST_NOTIFICATIONS` | ランタイム稼働状態、スケジュール実行通知、クイック停止操作を表示するため。 |
| `RECORD_AUDIO` | 任意の音声チャット入力用（ユーザーが音声入力を選択した場合のみ要求）。 |
| `SCHEDULE_EXACT_ALARM` / `RECEIVE_BOOT_COMPLETED` / `WAKE_LOCK` | スケジュール登録された自動化を正確な時刻に起動し、端末再起動後も再登録するため。 |

## 5. 第三者 SDK・トラッキング・子どものプライバシー

- **解析・広告 SDK ゼロ：** 第三者のアクセス解析 SDK、クラッシュ収集トラッカー、広告ライブラリは一切組み込んでいません。
- **データ販売なし：** 開発者が個人情報を収集・販売・共有することはありません。
- **子どものプライバシー：** 本アプリは 13 歳未満（または各法域で定められたデジタル同意年齢未満）の子どもを対象としておらず、意図的に個人情報を収集しません。

## 6. ポリシーの変更とお問い合わせ

本プライバシーポリシーの改定は、発効日を更新のうえ本リポジトリにて公開します。  
プライバシーやセキュリティに関するお問い合わせは GitHub Issues までご連絡ください：`https://github.com/yuga-hashimoto/and-pilot/issues`
