# Google Play Store Submission Guide — AndPilot (`play` Flavor)

This guide contains everything required to submit **AndPilot** (`com.yugahashimoto.andpilot`, `play` flavor) to the Google Play Console, including AccessibilityService declaration drafts, Prominent Disclosure verification, Data Safety responses, a reviewer demo video script, and release signing steps.

---

## 1. AccessibilityService Permission Declaration Draft (EN / JA)

In Google Play Console → **App content → Permissions → AccessibilityService API** (and in the app review notes), note that `isAccessibilityTool` is **deliberately omitted (`false`)** in `AndroidManifest.xml` because AndPilot is an automation utility, not a disability-focused accessibility tool.

### Q1. What is the core functionality of your app that requires the AccessibilityService API? / AccessibilityService API を必要とするアプリのコア機能は何ですか？

- **English:**
  > AndPilot is an on-device workflow automation app that lets users draft step-by-step Android UI automation scripts in natural language via a local OpenCode runtime, review and explicitly approve every step, and execute those approved deterministic scripts on demand or on a schedule. The AccessibilityService API (`AndPilotAccessibilityService`) is strictly required to locate target UI elements on-device and dispatch user-approved UI actions (tap, scroll, text entry into non-password fields, and navigation) across apps.
- **日本語:**
  > AndPilot は、端末内のローカル OpenCode ランタイムを使って自然言語から段階的な Android UI 自動化スクリプトを作成し、ユーザーが全ステップを確認・明示的に承認した決定的スクリプトを手動またはスケジュールで実行する自動化アプリです。AccessibilityService API（`AndPilotAccessibilityService`）は、端末内で対象 UI 要素を特定し、ユーザー承認済みの画面操作（タップ、スクロール、非パスワード欄へのテキスト入力、画面遷移）をアプリ横断で実行するために不可欠です。

### Q2. Why can't this functionality be achieved without the AccessibilityService API? / AccessibilityService API なしでこの機能を実現できない理由は？

- **English:**
  > Standard Android APIs (Intents, App Actions, or MediaProjection) cannot interact with arbitrary third-party UI controls, inspect non-sensitive view hierarchy nodes to locate buttons/labels, or perform cross-app gestures without root privileges. The AccessibilityService API is the only supported, non-root Android mechanism for executing user-approved cross-app UI automation steps reliably on-device.
- **日本語:**
  > 標準の Android API（Intent や MediaProjection 等）では、root 権限なしで任意のサードパーティアプリの UI 要素を特定したり、アプリをまたいだタップ・スクロール・入力操作を実行したりすることができません。AccessibilityService API は、非 root 環境でユーザー承認済みの画面操作自動化を端末内で安全に実行できる唯一の公式手段です。

### Q3. What user data is accessed via AccessibilityService, and is any of it collected or shared? / AccessibilityService を通じてアクセスするデータと、収集・共有の有無は？

- **English:**
  > In the Google Play edition (`play` flavor), `AndPilotAccessibilityService` temporarily reads non-sensitive UI hierarchy metadata (view text, content description, resource ID, and bounds) strictly in volatile on-device memory solely to match selectors defined in the user's approved deterministic script. **Zero screen data or AccessibilityService data is collected, logged remotely, shared with third parties, or sent to any external AI model.** Autonomous screen-reading agents are excluded at compile time (`ALLOW_AUTONOMOUS_AGENT = false`). Password fields (`isPassword`) and financial/banking apps are blocked by default (`SensitiveAppGuard`).
- **日本語:**
  > Google Play 版（`play` フレーバー）では、`AndPilotAccessibilityService` はユーザー承認済みの決定的スクリプトに定義されたセレクタを照合するためだけに、非機密の UI 階層メタデータ（テキスト、コンテンツ説明、リソース ID、座標）を端末内の揮発メモリ上で一時的に読み取ります。**画面データや AccessibilityService 経由の情報を収集、外部保存、第三者共有、または外部 AI モデルへ送信することは一切ありません。** 自律エージェント機能はビルド時に除外されており（`ALLOW_AUTONOMOUS_AGENT = false`）、パスワード欄や金融・銀行系アプリはデフォルトでブロックされます（`SensitiveAppGuard`）。

### Q4. How does the user stay in control and stop automation? / ユーザーはどのように操作を制御・停止できますか？

- **English:**
  > Every script requires explicit step-by-step user approval and is locked with a SHA-256 `WorkflowApprovalHash` before execution. While any workflow runs, a persistent floating **Emergency Stop** overlay (and a foreground notification action) allows instant one-tap cancellation. Users can also disable the AccessibilityService permission at any time in Android Settings.
- **日本語:**
  > すべてのスクリプトは実行前にステップ単位の明示的なユーザー承認と SHA-256 ハッシュ（`WorkflowApprovalHash`）による固定が必要です。実行中は常時表示の **非常停止オーバーレイ**（およびフォアグラウンド通知の停止ボタン）からワンタップで即座に中断でき、Android 設定からいつでも権限を無効化できます。

---

## 2. Prominent Disclosure Checklist (顕著な開示チェックリスト)

Before sending the user to Android's Accessibility Settings, verify every item below in the `play` build:

- [ ] **Dedicated In-App Disclosure Screen**: Shown as a dedicated modal/screen (`ui/disclosure`) **before** launching `Settings.ACTION_ACCESSIBILITY_SETTINGS`.
- [ ] **Clear Purpose Statement**: Explicitly states that AndPilot uses `AccessibilityService API` to perform user-approved UI automation (tap, scroll, text input, navigation).
- [ ] **On-Device & Non-Collection Statement**: Explicitly states that screen elements are processed strictly on-device and never collected or sent externally in the Google Play edition.
- [ ] **Safety Protections Mentioned**: Mentions password-field and financial-app blocking, plus the Emergency Stop overlay.
- [ ] **Explicit Affirmative Consent**: Requires an explicit user tap on an affirmative button (e.g., **"I Agree & Open Settings"**) paired with a clear decline option (**"Not Now"**)—never auto-redirects or pre-checks consent.
- [ ] **Manifest Compliance**: `android:isAccessibilityTool` is **not** set to `true` in `app/src/main/AndroidManifest.xml`.
- [ ] **Store Listing Alignment**: `fastlane/metadata/android/*/full_description.txt` includes the matching AccessibilityService API Disclosure section.
- [ ] **Privacy Policy Link**: Play Console Privacy Policy URL points to the published `PRIVACY.md` / `PRIVACY.ja.md` page.

---

## 3. Google Play Data Safety Form Matrix (データセーフティ回答表)

> **Context:** AndPilot's developer collects **no** user data and operates **no** backend servers, analytics, or ads. However, because the user can optionally connect their own external AI model API (or free OpenCode model) via the local OpenCode runtime, document external chat transmission transparently if Play review asks about user-initiated AI prompts.

| Play Console Question | Recommended Answer (`play` Flavor) | Notes / Rationale |
| :--- | :--- | :--- |
| Does your app collect or share any of the required user data types? | **No** (Developer collects/shares nothing; optional user-configured AI provider is direct user-to-third-party communication) | If you prefer maximum conservatism for user-initiated chat prompts sent to external LLM endpoints, declare **Messages / Other in-app messages** and **Audio (optional voice)** as *Processed ephemerally / User-initiated only* with *Not shared for advertising*. Keep AccessibilityService data strictly **Not collected / Not shared**. |
| Is all user data collected by your app encrypted in transit? | **Yes** | All external AI API calls use HTTPS/TLS; local runtime uses loopback `127.0.0.1:4098` with Basic Auth. |
| Do you provide a way for users to request that their data be deleted? | **Yes (On-device)** | All chats, scripts, and schedules are stored solely on-device (`allowBackup="false"`) and can be deleted in-app or by clearing app storage. |
| AccessibilityService screen content collected or shared? | **No** | Processed strictly in volatile on-device memory only (`ALLOW_AUTONOMOUS_AGENT = false`). |
| Device or other IDs / Analytics / Crash logs collected? | **No** | Zero analytics, crash-tracking, or advertising SDKs included. |
| Financial info / Passwords collected? | **No** | Blocked by `SensitiveAppGuard` and scanned locally by `PiiScanner`. |

---

## 4. Reviewer Demo Video Script (60–90 Seconds, 5 Required Cuts)

Record on a real Android device or emulator running the **`playRelease`** build in **English UI** (1080p vertical screen recording, clear on-screen touches enabled in Developer Options). Upload as an **Unlisted YouTube video** and paste the URL into the Play Console AccessibilityService declaration.

| Cut | Timecode | On-Screen Action | What the Reviewer Must Clearly See |
| :--- | :--- | :--- | :--- |
| **Cut 1: Prominent Disclosure** | `0:00–0:18` | Launch AndPilot fresh → tap **Enable Automation** → pause 5 seconds on the **AccessibilityService Prominent Disclosure** screen → scroll to show the on-device processing and non-collection statements → tap **I Agree & Open Settings**. | Prominent disclosure appears *before* Android Settings; user gives explicit affirmative consent; "Not Now" decline button is visible. |
| **Cut 2: Permission Grant** | `0:18–0:32` | Inside Android Settings → Accessibility → Downloaded apps → tap **AndPilot** → toggle **Use AndPilot** ON → confirm system dialog → return to AndPilot. | Standard Android AccessibilityService opt-in flow (`AndPilotAccessibilityService`). |
| **Cut 3: Draft & Approve Script** | `0:32–0:52` | In AndPilot Chat, request a harmless demo workflow (e.g., *"Open Settings and scroll to About phone"*). Show the generated deterministic step list → open the **Approval** sheet → highlight the steps and `WorkflowApprovalHash` lock → tap **Approve**. | Human-in-the-loop review before any screen action can occur; clear deterministic steps (no hidden autonomous behavior). |
| **Cut 4: Deterministic Execution & Emergency Stop** | `0:52–1:12` | Tap **Run Approved Script**. Show AndPilot executing the approved taps/scrolls while the floating **Emergency Stop** overlay stays visible. Tap **Emergency Stop** mid-run (or on a second run) to show instant cancellation. | Core AccessibilityService value working smoothly; floating Emergency Stop halts execution immediately. |
| **Cut 5: Safety Guards & Privacy** | `1:12–1:28` | Show (a) the **Free Model Privacy Warning** banner / `PiiScanner` alert when typing a fake email/password into chat, and (b) `SensitiveAppGuard` refusing a password field or protected app. | Proactive user privacy protection and compliance with financial/password restrictions. |

---

## 5. `bundlePlayRelease` Build & Signing Procedure

`app/build.gradle.kts` automatically configures V2/V3 release signing when the four signing variables are provided via environment variables or Gradle properties.

### Step 1: Generate an Upload Keystore (First Release Only)

```bash
keytool -genkeypair -v \
  -keystore andpilot-upload.jks \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias andpilot-upload
```

> Store `andpilot-upload.jks` securely outside the repository (never commit keystores or passwords to Git).

### Step 2: Export Signing Environment Variables

```bash
export AND_PILOT_STORE_FILE="/absolute/path/to/andpilot-upload.jks"
export AND_PILOT_STORE_PASSWORD="your-keystore-password"
export AND_PILOT_KEY_ALIAS="andpilot-upload"
export AND_PILOT_KEY_PASSWORD="your-key-password"
```

### Step 3: Run Unit Tests and Build the Signed Play Release Bundle

```bash
# 1. Verify unit tests pass for both flavors
./gradlew testPlayDebugUnitTest testDirectDebugUnitTest

# 2. Build the signed Google Play AAB (includes PRoot/Alpine runtime assets & R8 minification)
./gradlew bundlePlayRelease
```

The signed Android App Bundle is generated at:

```
app/build/outputs/bundle/playRelease/app-play-release.aab
```

### Step 4: Verify Binary Isolation & Signing Before Upload

```bash
# Verify bundle signature
jarsigner -verify -verbose -certs app/build/outputs/bundle/playRelease/app-play-release.aab

# Optional: verify Play flavor BuildConfig flag and that autonomous engine classes are absent
# (Requires bundletool or unzip + dex inspection)
```

### Step 5: Upload to Google Play Console

1. Upload `app-play-release.aab` to **Internal testing** or **Closed testing** track first.
2. Sync store listing text from `fastlane/metadata/android/en-US/` and `fastlane/metadata/android/ja-JP/` (either manually or via `fastlane supply`).
3. Complete the **AccessibilityService declaration** (Section 1), **Data Safety form** (Section 3), and attach the **Demo Video URL** (Section 4).
4. Submit for review.
