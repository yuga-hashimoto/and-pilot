# AndPilot

> **[日本語版 README はこちら (README.ja.md)](./README.ja.md)**

**AndPilot** is an open-source Android automation app powered by a **local on-device OpenCode runtime**. Describe what you want in natural language—using text, images, files, or voice—and turn it into chat-driven or scheduled Android UI automation using free models, BYOK (Bring Your Own Key) providers, or deterministic scripts.

---

> [!CAUTION]
> ### Privacy Warning When Using Free Models (`big-pickle`, `:free`, etc.)
> Many zero-cost AI endpoints (such as OpenCode's free models like `big-pickle` or OpenRouter `:free` tiers) **log prompts and attachments and may use them for model training or product improvement**.
> - **Never** send passwords, one-time codes (2FA/OTP), banking details, government IDs, API keys, or confidential personal/work information to free models.
> - AndPilot automatically surfaces a **Model Privacy Warning** (`ModelPrivacyClassifier`) and runs an on-device **PII Scanner** (`PiiScanner`) before sending chat payloads, and blocks password fields and financial apps by default (`SensitiveAppGuard`).
> - For sensitive tasks, switch to a **zero-data-retention paid API provider** or a **local/private LLM**, and review [PRIVACY.md](./PRIVACY.md) for opt-out guidance.

---

## Key Features

- **Local On-Device OpenCode Runtime**: Runs OpenCode inside an isolated PRoot + Alpine Linux environment bound strictly to `127.0.0.1:4098` with HTTP Basic Auth and `"share": "disabled"`.
- **Multimodal Chat Interface**: Create, inspect, and refine automation workflows using text, **images/screenshots**, **attached files**, and **voice input**.
- **Approval-First Deterministic Workflow**: AI drafts a transparent, step-by-step script. You review every step and approve it; AndPilot locks the script with a cryptographic hash (`WorkflowApprovalHash`) before `DeterministicScriptRunner` executes it.
- **Scheduled Automation**: Run approved scripts automatically on recurring schedules or exact alarms (`WorkManager` / `AlarmManager`), surviving device reboots.
- **Free Model Training Warning & Automatic PII Scan**: `ModelPrivacyClassifier` flags free/logged models, and `PiiScanner` detects emails, phone numbers, credit cards, tokens, and secrets before dispatch.
- **Financial App & Password Field Protection**: `SensitiveAppGuard` and `RiskGuard` block automation inside banking, payment, and crypto apps as well as password input fields.
- **Emergency Stop Overlay**: A persistent floating Emergency Stop button lets you halt any running automation immediately with a single tap.

## Two-Flavor Distribution Architecture (`play` vs `direct`)

AndPilot compiles into **two distinct build flavors** separated at the source-set and binary level (`BuildConfig.ALLOW_AUTONOMOUS_AGENT`):

| Feature / Policy Area | `play` Flavor (Google Play Edition) | `direct` Flavor (GitHub Releases / F-Droid) |
| :--- | :--- | :--- |
| **Distribution Channel** | Google Play Store | GitHub Releases / F-Droid / Self-build |
| **Execution Engine** | `DeterministicScriptRunner` only (approval-gated) | `DeterministicScriptRunner` + Autonomous **Set-of-Mark (SoM)** agent |
| **`ALLOW_AUTONOMOUS_AGENT`** | `false` (autonomous engine excluded from binary) | `true` (autonomous loop compiled in) |
| **AccessibilityService Scope** | Strictly on-device UI element lookup & script execution | On-device UI tree compression + optional SoM screenshot/tree loop |
| **Screen Data Sent Externally?** | **Never** (0% screen hierarchy / screenshot transmission) | Only when the user explicitly enables Autonomous Mode & approves the session |
| **Human Approval Required?** | **Mandatory** per script (`WorkflowApprovalHash` verification) | Mandatory for deterministic scripts; configurable guardrails for autonomous runs |
| **Financial & Password Guard** | Enabled (`SensitiveAppGuard` + `RiskGuard`) | Enabled (`SensitiveAppGuard` + `RiskGuard`) |
| **Emergency Stop Overlay** | Always available during execution | Always available during execution |
| **Google Play Compliance** | Designed for Google Play AccessibilityService & Data Safety policies | Power-user / researcher edition outside Play Store restrictions |

## Build & Test Instructions

### Prerequisites

- **JDK 17** (Temurin / OpenJDK 17)
- **Android SDK** (`compileSdk 35`, `minSdk 26`, `targetSdk 35`)
- **Python 3** (used by Gradle tasks to prepare PRoot/Alpine OpenCode runtime assets and native libraries)

### Standard Builds (Includes On-Device Runtime Packaging)

```bash
# Build Google Play flavor (Debug APK)
./gradlew assemblePlayDebug

# Build Direct / GitHub Releases flavor (Debug APK)
./gradlew assembleDirectDebug

# Run unit tests for both flavors
./gradlew testPlayDebugUnitTest testDirectDebugUnitTest
```

### Fast Local Development Build (Skip Runtime Asset Download)

If you only want to compile Kotlin code or run unit tests quickly without downloading PRoot/Alpine runtime assets:

```bash
./gradlew -Pandpilot.skipRuntimeDownload=true \
  testPlayDebugUnitTest testDirectDebugUnitTest \
  assemblePlayDebug assembleDirectDebug
```

### Release Bundle (Google Play)

See [docs/PLAY_STORE_SUBMISSION.md](./docs/PLAY_STORE_SUBMISSION.md) for signing environment variables (`AND_PILOT_STORE_FILE`, `AND_PILOT_STORE_PASSWORD`, `AND_PILOT_KEY_ALIAS`, `AND_PILOT_KEY_PASSWORD`) and `./gradlew bundlePlayRelease` instructions.

## Documentation

- [ARCHITECTURE.md](./ARCHITECTURE.md) — Two-flavor binary isolation, local OpenCode runtime, deterministic runner, compressed UI tree & Set-of-Mark, and multi-layer safety guards.
- [PRIVACY.md](./PRIVACY.md) / [PRIVACY.ja.md](./PRIVACY.ja.md) — Privacy policy covering AccessibilityService on-device processing and free-model training risks.
- [TERMS.md](./TERMS.md) — MIT open-source terms of use and disclaimers.
- [docs/PLAY_STORE_SUBMISSION.md](./docs/PLAY_STORE_SUBMISSION.md) — Complete Google Play Console submission guide, AccessibilityService declaration drafts, Data Safety matrix, and reviewer video script.

## License

AndPilot is released under the [MIT License](./LICENSE).
