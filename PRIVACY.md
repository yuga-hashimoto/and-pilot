# Privacy Policy — AndPilot

**Effective Date:** December 7, 2026  
**Application Package:** `com.yugahashimoto.andpilot`  
**Developer:** Yuga Hashimoto (`https://github.com/yuga-hashimoto/and-pilot`)

> **[日本語版プライバシーポリシーはこちら (PRIVACY.ja.md)](./PRIVACY.ja.md)**

AndPilot is designed with a **local-first, privacy-by-design** architecture. The developer does **not** operate backend telemetry servers, analytics pipelines, advertising SDKs, or cloud storage for AndPilot.

---

## 1. AccessibilityService API Disclosure & Strict On-Device Processing

AndPilot uses the Android **AccessibilityService API** (`AndPilotAccessibilityService`) solely to perform UI automation actions explicitly requested and approved by the user (such as tapping UI controls, scrolling, entering text into non-password fields, and navigating between screens).

- **Google Play Edition (`play` flavor):**
  - All screen hierarchy information (node text, content descriptions, view IDs, and bounds) read via the AccessibilityService API is **processed strictly on-device in volatile memory** to match target selectors and verify deterministic script steps.
  - **Zero Collection / Zero External Transmission:** In the `play` flavor, AccessibilityService screen data is **never** collected, persisted to remote servers, shared with third parties, or transmitted to any external AI model or cloud API.
  - Autonomous screen-capturing agent loops are excluded at compile time (`BuildConfig.ALLOW_AUTONOMOUS_AGENT = false`).
- **Direct Edition (`direct` flavor — GitHub Releases / F-Droid only):**
  - In addition to deterministic scripts, the `direct` flavor includes an optional Set-of-Mark (SoM) autonomous mode. If and only if the user explicitly activates Autonomous Mode, compressed UI trees or annotated screenshots of non-protected apps are sent to the user's configured AI provider so the model can choose the next UI action.
- **Built-In Protections (Both Flavors):**
  - Password fields (`isPassword`) and protected financial/banking applications are blocked by default (`SensitiveAppGuard`).
  - AndPilot is **not** declared as a disability-focused accessibility tool (`isAccessibilityTool` is `false`).
  - Users can halt execution instantly via the Emergency Stop overlay or revoke AccessibilityService permission at any time in Android Settings.

## 2. Data Stored Locally on Your Device

The following data is stored exclusively in your device's private app storage (`android:allowBackup="false"`):

- Chat conversations, drafted automation scripts, approval hashes (`WorkflowApprovalHash`), and execution logs (Room database).
- Scheduled workflow definitions (`WorkManager` / `AlarmManager`).
- Local OpenCode runtime configuration and credentials (protected using `EncryptedSharedPreferences` / Android Keystore where applicable).
- The local OpenCode server binds exclusively to loopback `127.0.0.1:4098` with generated HTTP Basic Auth and `"share": "disabled"`.

You can delete all locally stored data at any time from within the app or by clearing app storage / uninstalling AndPilot.

## 3. External AI Providers & Free Model Training Risks

AndPilot itself does not collect your data. However, when you chat with an AI model through the local OpenCode runtime, **the messages, voice transcripts, images, or files you explicitly send in chat** are transmitted directly from your device to the AI provider you selected.

> **Important Notice Regarding Free Models (`big-pickle`, `:free`, etc.):**
> - Free or community-sponsored models (including OpenCode free endpoints such as `big-pickle` and OpenRouter `:free` models) **frequently retain prompts, responses, and attachments and may use them to train or improve AI models**.
> - AndPilot flags these models using `ModelPrivacyClassifier` and scans outgoing prompts locally with `PiiScanner` before submission to warn you if emails, phone numbers, credentials, payment numbers, or secrets are detected.
> - **How to Opt Out of Model Training:**
>   1. Switch from free endpoints (`big-pickle` / `:free`) to a **paid BYOK API provider** with a Zero Data Retention (ZDR) or non-training API policy (check your provider's dashboard settings to disable prompt logging and training).
>   2. Or configure OpenCode to point to a **self-hosted / local LLM** (e.g., Ollama / vLLM on your private network) so prompts never leave your infrastructure.
>   3. Never paste passwords, OTP codes, banking data, or confidential documents into chat when using free models.

## 4. Permissions Used

| Permission | Purpose |
| :--- | :--- |
| `BIND_ACCESSIBILITY_SERVICE` | Execute user-approved UI automation steps on-device (see Section 1). |
| `INTERNET` | Communicate with user-configured AI providers via the local OpenCode runtime (loopback `127.0.0.1:4098` and user-chosen model APIs). |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | Keep the local on-device OpenCode server and approved workflow runner alive while active. |
| `POST_NOTIFICATIONS` | Show persistent runtime status, schedule execution notifications, and quick-stop controls. |
| `RECORD_AUDIO` | Optional voice-to-text chat input, requested only when the user taps voice input. |
| `SCHEDULE_EXACT_ALARM` / `RECEIVE_BOOT_COMPLETED` / `WAKE_LOCK` | Trigger user-scheduled workflows accurately and restore schedules after reboot. |

## 5. Third-Party SDKs, Tracking & Children's Privacy

- **No Analytics or Ads:** AndPilot includes **no** third-party analytics SDKs, crash-reporting trackers, or advertising libraries.
- **No Data Sale:** The developer never collects, sells, or rents personal information.
- **Children's Privacy:** AndPilot is not directed to children under 13 (or the applicable age of digital consent in your jurisdiction), and the developer knowingly collects no personal data from children.

## 6. Changes & Contact

Updates to this Privacy Policy will be published in this repository with a revised Effective Date.  
For privacy questions or security reports, please open an issue on GitHub: `https://github.com/yuga-hashimoto/and-pilot/issues`
