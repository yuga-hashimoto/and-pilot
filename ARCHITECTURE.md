# AndPilot Architecture

This document describes the technical architecture of **AndPilot** (`com.yugahashimoto.andpilot`), focusing on compile-time two-flavor binary isolation, the embedded local OpenCode runtime, approval-locked deterministic execution, OpenPhoneUse-inspired UI perception (`direct` flavor), and multi-layer safety guards.

---

## 1. Two-Flavor Binary Isolation (`play` vs `direct`)

AndPilot uses Gradle `productFlavors` (`flavorDimensions += "distribution"`) to guarantee **compile-time binary separation** rather than runtime feature flags. Autonomous agent code is physically absent from the `play` APK/AAB.

```mermaid
flowchart TB
    subgraph Shared["app/src/main (Shared Core)"]
        UI["Compose UI (Chat, Approval, Schedule, Disclosure, Emergency Stop)"]
        RT["LocalOpenCodeService (PRoot + Alpine @ 127.0.0.1:4098)"]
        ACC["AndPilotAccessibilityService (On-Device UI Executor)"]
        DET["DeterministicScriptRunner + WorkflowApprovalHash"]
        SAFE["Safety Guards (ModelPrivacyClassifier, PiiScanner, SensitiveAppGuard, RiskGuard)"]
        SCHED["ScheduleAlarmReceiver + WorkManager"]
    end

    subgraph Play["app/src/play (ALLOW_AUTONOMOUS_AGENT = false)"]
        P_ENG["PlayAutomationEngine -> DeterministicScriptRunner ONLY"]
    end

    subgraph Direct["app/src/direct (ALLOW_AUTONOMOUS_AGENT = true)"]
        D_ENG["DirectAutomationEngine -> DeterministicScriptRunner + Autonomous SoM Agent"]
        SOM["Compressed UI Tree + Set-of-Mark (SoM) Annotator"]
    end

    Shared --> Play
    Shared --> Direct
    Play -->|"bundlePlayRelease"| GP["Google Play Store (AAB)"]
    Direct -->|"assembleDirectRelease"| GH["GitHub Releases / F-Droid (APK)"]
```

| Aspect | `play` Flavor | `direct` Flavor |
| :--- | :--- | :--- |
| Source sets | `app/src/main` + `app/src/play` | `app/src/main` + `app/src/direct` |
| `BuildConfig.ALLOW_AUTONOMOUS_AGENT` | `false` | `true` |
| `BuildConfig.DISTRIBUTION_CHANNEL` | `"play"` | `"direct"` |
| Autonomous SoM loop in DEX bytecode | **Excluded** | Included |
| Accessibility data egress | **None (on-device only)** | Opt-in during explicit Autonomous Mode |

---

## 2. Local On-Device OpenCode Runtime

AndPilot embeds an isolated Linux userland to run OpenCode locally inside the app's private data directory without root access.

### Packaging Pipeline (Build Time)
1. `prepareOpenCodeRuntimeAssets`: Invokes `scripts/prepare_android_runtime_assets.py` against `runtime_tools/termux_assets.lock.json` to fetch/verify pinned PRoot and Alpine/runtime archives (skippable during rapid Kotlin dev via `-Pandpilot.skipRuntimeDownload=true`).
2. `prepareOpenCodeRuntimeNativeLibs`: Invokes `scripts/prepare_android_runtime_native_libs.py` to stage ABI-specific executables (`arm64-v8a`, `x86_64`) into `jniLibs` (`useLegacyPackaging = true`, `android:extractNativeLibs="true"`).

### Runtime Isolation & Security Controls
- **Foreground Service (`LocalOpenCodeService`)**: Runs under `FOREGROUND_SERVICE_SPECIAL_USE` (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`), keeping the local server alive while chat or automation is active.
- **PRoot + Alpine Rootfs**: Extracts and launches the OpenCode server inside an isolated PRoot sandbox within app-private storage (`android:allowBackup="false"`).
- **Loopback-Only Binding**: The OpenCode HTTP/SSE server listens exclusively on `127.0.0.1:4098` (unreachable from Wi-Fi/LAN or external interfaces).
- **HTTP Basic Auth**: Every local session generates a per-installation/session credential stored securely (`EncryptedSharedPreferences`) and attached via `Authorization: Basic ...` headers by OkHttp.
- **Sharing Disabled**: The generated `opencode.json` explicitly enforces `"share": "disabled"` so OpenCode never uploads or publishes session transcripts to public share links.

```
[Compose Chat / Voice / File UI]
        │  OkHttp + SSE (HTTP Basic Auth)
        ▼
[127.0.0.1:4098 — OpenCode Server inside PRoot + Alpine]
        │  HTTPS (User-selected provider / BYOK / Local LLM)
        ▼
[External AI Model API or Private LLM]
```

---

## 3. Approval-First Deterministic Execution (`DeterministicScriptRunner` + `WorkflowApprovalHash`)

Both flavors support deterministic workflows, and the **`play` flavor executes only this path**.

1. **Drafting**: In chat (text, voice, image, or file input), OpenCode produces a structured, human-readable automation script (JSON/DSL of discrete steps: launch app, wait for selector, tap node, scroll, input text, back/home).
2. **Human Review**: The Approval UI renders every step in plain language, highlighting target package names, selectors, and text inputs.
3. **Cryptographic Locking (`WorkflowApprovalHash`)**:
   - When the user taps **Approve**, AndPilot canonicalizes the script payload and computes a deterministic **SHA-256 hash** (`WorkflowApprovalHash`), storing the hash alongside the approved script in Room.
   - Before every manual or scheduled execution, `DeterministicScriptRunner` recomputes the hash of the script to be executed and verifies exact equality against the stored `WorkflowApprovalHash`. Any tampering, unapproved edit, or mismatch aborts execution immediately.
4. **Deterministic Step Execution (`DeterministicScriptRunner`)**:
   - Dispatches each step sequentially to `AndPilotAccessibilityService`.
   - Uses on-device node matching (resource ID, content description, text, class, bounds) with bounded timeouts and retry rules—zero LLM calls occur during execution.
   - Evaluates `SensitiveAppGuard` and `RiskGuard` before **every** action.
   - Checks the Emergency Stop cancellation token between and during steps for sub-second abort.

---

## 4. Compressed UI Tree & Set-of-Mark (Inspired by OpenPhoneUse) — `direct` Flavor Only

In the `direct` flavor, users can opt into autonomous multi-step control inspired by **OpenPhoneUse**'s dual-representation perception pipeline:

- **Compressed Accessibility Tree**:
  - Walks the raw `AccessibilityNodeInfo` hierarchy on-device, pruning invisible containers, zero-area layout wrappers, and redundant non-interactive nodes.
  - Emits a compact indexed representation (`[id] class | text/desc | clickable/editable | bounds`) that dramatically reduces token count while preserving actionable semantics.
- **Set-of-Mark (SoM) Visual Grounding**:
  - Overlays high-contrast numeric badges matching the compressed tree IDs onto the target screen frame so vision-capable models can reference UI elements unambiguously by mark index (`tap(id=14)`) rather than fragile raw pixel coordinates.
- **Guardrail Enforcement**:
  - Even in autonomous mode, `SensitiveAppGuard` redacts/blocks protected apps and password fields before any frame or tree leaves the device, and `RiskGuard` intercepts high-risk actions for explicit user confirmation.

---

## 5. Multi-Layer Safety Guards

Safety is enforced across four independent layers spanning prompt composition, model selection, and UI actuation:

| Layer | Component | Trigger Point | Responsibility |
| :--- | :--- | :--- | :--- |
| **1. Model Privacy** | `ModelPrivacyClassifier` | Model selection & chat send | Classifies configured model IDs/providers (e.g., `big-pickle`, `:free` suffixes, known training-enabled free tiers) into privacy tiers and displays a prominent training-risk banner before dispatch. |
| **2. Outbound PII** | `PiiScanner` | Pre-send chat & attachment check | Scans user prompts locally with regex/heuristic detectors for emails, phone numbers, credit card numbers (Luhn-checked), SSN/national IDs, passwords, bearer tokens, and API keys; blocks or requires explicit confirmation before sending to external models. |
| **3. Sensitive Context** | `SensitiveAppGuard` | Every AccessibilityService event & step | Maintains a blocklist of financial/banking/payment/crypto package patterns and inspects `AccessibilityNodeInfo.isPassword` / sensitive input types. Immediately halts automation and refuses reads/writes on protected targets. |
| **4. Action Risk** | `RiskGuard` | Script approval & pre-step execution | Evaluates step semantics (e.g., purchase/checkout/transfer buttons, uninstall/permission dialogs, irreversible delete actions, excessive loop counts) and enforces hard blocks or mandatory interactive re-confirmation. |

### Emergency Stop Overlay
During any active automation run, AndPilot displays an always-accessible floating **Emergency Stop** control (plus a foreground notification stop action). Triggering it cancels the coroutine scope, clears pending accessibility gestures, and logs the interruption.

---

## 6. Scheduling & Persistence

- **Room Database**: Stores chat sessions, drafted/approved scripts, `WorkflowApprovalHash` records, and execution audit logs locally (`allowBackup="false"`).
- **Scheduled Execution**: `WorkManager` handles flexible recurring workflows, while `AlarmManager` + `ScheduleAlarmReceiver` (`SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`, `TIMEZONE_CHANGED`, `MY_PACKAGE_REPLACED`) ensures exact-time triggers survive reboots and app updates. Every scheduled run re-verifies `WorkflowApprovalHash` and all safety guards prior to execution.
