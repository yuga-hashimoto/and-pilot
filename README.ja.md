# AndPilot

> **[English README is available here (README.md)](./README.md)**

**AndPilot** は、端末内で動作する **ローカル OpenCode ランタイム** をバックエンドに備え、無料モデルや BYOK（API キー持ち込み）、承認制スクリプトを使って Android の画面操作を **チャット＆スケジュール自動化** できるオープンソースアプリです。

---

> [!CAUTION]
> ### 無料モデル（`big-pickle` / `:free` 等）利用時のプライバシーに関する重要警告
> OpenCode の無料モデル（`big-pickle` 等）や OpenRouter の `:free` エンドポイントなど、多くの無料 AI モデルは **送信されたプロンプト・添付ファイルをログ記録し、モデルの学習や改善に利用する場合があります**。
> - パスワード、ワンタイムパスワード（2FA/OTP）、銀行・決済情報、マイナンバー等の公的 ID、API キー、社外秘・機密個人情報は **絶対に無料モデルへ送信しないでください**。
> - AndPilot は送信前に **モデルプライバシー警告**（`ModelPrivacyClassifier`）と端末内 **PII 自動スキャン**（`PiiScanner`）を実行し、金融アプリやパスワード入力欄の操作もデフォルトでブロックします（`SensitiveAppGuard`）。
> - 機密性の高い用途では **ゼロデータ保持（Zero Data Retention）対応の有料 API** または **ローカル／プライベート LLM** へ切り替えてください。オプトアウト手順の詳細は [PRIVACY.ja.md](./PRIVACY.ja.md) を参照してください。

---

## 主な特徴

- **ローカル OpenCode ランタイム内蔵**：PRoot + Alpine Linux 環境を端末内で起動し、`127.0.0.1:4098`（HTTP Basic 認証・`"share": "disabled"`）のみで安全にローカル実行します。
- **マルチモーダルチャット**：テキストだけでなく、**画像（スクリーンショット等）**・**ファイル添付**・**音声入力** を使って自然な会話で自動化スクリプトを作成・修正できます。
- **決定的スクリプト承認ワークフロー**：AI が生成した操作手順を人間が読みやすいステップ一覧で提示し、明示的に承認したスクリプトのみをハッシュ固定（`WorkflowApprovalHash`）して `DeterministicScriptRunner` で決定的に実行します。
- **スケジュール実行**：承認済みスクリプトを定期スケジュールや正確な時刻指定（`WorkManager` / `AlarmManager`）で自動実行でき、端末再起動後も再登録されます。
- **無料モデルの学習データ警告＆PII 自動スキャン**：無料・学習利用ありのモデル選択時に警告を表示し、チャット送信前にメールアドレス・電話番号・クレジットカード番号・API トークン等の PII を自動検知します。
- **金融アプリ・パスワード欄保護**：`SensitiveAppGuard` および `RiskGuard` により、銀行・決済・暗号資産アプリやパスワード入力フィールドでの自動操作を保護・ブロックします。
- **非常停止オーバーレイ**：自動化実行中は常に画面上に非常停止ボタンを表示し、ワンタップで即座にすべての操作を中断できます。

## 2フレーバー構成の比較（`play` vs `direct`）

AndPilot はソースセットとバイナリレベルで明確に分離された **2つのプロダクトフレーバー**（`BuildConfig.ALLOW_AUTONOMOUS_AGENT`）を提供します。

| 項目 / ポリシー領域 | `play` フレーバー（Google Play 版） | `direct` フレーバー（GitHub Releases / F-Droid 版） |
| :--- | :--- | :--- |
| **配布チャネル** | Google Play ストア | GitHub Releases / F-Droid / セルフビルド |
| **実行エンジン** | `DeterministicScriptRunner` のみ（承認制スクリプト専用） | `DeterministicScriptRunner` ＋ フル自律 **Set-of-Mark (SoM)** エージェント |
| **`ALLOW_AUTONOMOUS_AGENT`** | `false`（自律エージェントコード自体をバイナリから除外） | `true`（自律エージェントループを同梱） |
| **AccessibilityService の用途** | 端末内での UI 要素特定および承認済みスクリプト実行のみ | 端末内 UI ツリー圧縮 ＋ 自律モード時の SoM 画面解析ループ |
| **画面情報の外部送信** | **一切なし**（画面階層・スクリーンショットを外部送信しない） | ユーザーが自律モードを明示的に有効化・承認したセッションのみ |
| **ユーザー承認** | スクリプトごとに **必須**（`WorkflowApprovalHash` 検証） | スクリプト実行は必須／自律モードは安全ガード付きで動作 |
| **金融アプリ・パスワード保護** | 有効（`SensitiveAppGuard` + `RiskGuard`） | 有効（`SensitiveAppGuard` + `RiskGuard`） |
| **非常停止オーバーレイ** | 実行中常時表示 | 実行中常時表示 |
| **Google Play ポリシー準拠** | Google Play の AccessibilityService / Data Safety 要件に準拠 | ストア制限外のパワーユーザー・研究用途向け |

## ビルド・テスト方法

### 前提環境

- **JDK 17**（Temurin / OpenJDK 17）
- **Android SDK**（`compileSdk 35`, `minSdk 26`, `targetSdk 35`）
- **Python 3**（Gradle ビルド時に PRoot/Alpine ランタイムアセットおよびネイティブライブラリを準備するために使用）

### 通常ビルド（端末内 OpenCode ランタイム同梱）

```bash
# Google Play 版（デバッグ APK）のビルド
./gradlew assemblePlayDebug

# Direct 版（GitHub Releases / F-Droid 用デバッグ APK）のビルド
./gradlew assembleDirectDebug

# 両フレーバーのユニットテスト実行
./gradlew testPlayDebugUnitTest testDirectDebugUnitTest
```

### 高速開発ビルド（ランタイムアセットのダウンロードをスキップ）

Kotlin コードのコンパイルやユニットテストのみを高速に回したい場合は `-Pandpilot.skipRuntimeDownload=true` を指定します。

```bash
./gradlew -Pandpilot.skipRuntimeDownload=true \
  testPlayDebugUnitTest testDirectDebugUnitTest \
  assemblePlayDebug assembleDirectDebug
```

### Google Play リリース用 App Bundle（AAB）

署名用環境変数（`AND_PILOT_STORE_FILE`, `AND_PILOT_STORE_PASSWORD`, `AND_PILOT_KEY_ALIAS`, `AND_PILOT_KEY_PASSWORD`）の設定および `./gradlew bundlePlayRelease` の手順は [docs/PLAY_STORE_SUBMISSION.md](./docs/PLAY_STORE_SUBMISSION.md) を参照してください。

## ドキュメント一覧

- [ARCHITECTURE.md](./ARCHITECTURE.md) — 2フレーバーのバイナリ分離、ローカル OpenCode ランタイム、決定的スクリプト実行、圧縮ツリー＆Set-of-Mark、多層安全ガードの詳細設計。
- [PRIVACY.ja.md](./PRIVACY.ja.md) / [PRIVACY.md](./PRIVACY.md) — AccessibilityService の端末内処理および無料モデルの学習リスク・オプトアウト案内を含むプライバシーポリシー。
- [TERMS.md](./TERMS.md) — OSS（MIT ライセンス）利用規約および免責事項。
- [docs/PLAY_STORE_SUBMISSION.md](./docs/PLAY_STORE_SUBMISSION.md) — Google Play Console 提出ガイド（権限申告ドラフト、顕著な開示、データセーフティ、審査用デモ動画台本、リリース署名手順）。

## ライセンス

AndPilot は [MIT ライセンス](./LICENSE) の下で公開されています。
