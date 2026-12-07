package com.yugahashimoto.andpilot.engine

import com.yugahashimoto.andpilot.accessibility.AndPilotAccessibilityService
import com.yugahashimoto.andpilot.accessibility.DeviceController
import com.yugahashimoto.andpilot.domain.privacy.ModelPrivacyClassifier
import com.yugahashimoto.andpilot.domain.privacy.PiiScanner
import com.yugahashimoto.andpilot.domain.privacy.PrivacyTier
import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection
import com.yugahashimoto.andpilot.runtime.ChatAttachment
import com.yugahashimoto.andpilot.runtime.OpenCodeApiClient
import org.json.JSONObject

internal data class SanitizedAutonomousInput(
    val treeText: String,
    val suppressScreenshot: Boolean,
    val piiDetected: Boolean,
    val privacyTier: PrivacyTier,
)

/**
 * Direct distribution flavor engine provider.
 * Supports both deterministic user-approved scripts and the direct-only autonomous agent loop.
 */
object ExecutionEngineProvider {
    val supportsAutonomousMode: Boolean = true

    fun modeLabel(): String = "Scripts + Autonomous Agent (Direct)"

    internal fun sanitizeObservationForModel(
        modelId: String,
        compressedTree: String,
    ): SanitizedAutonomousInput {
        val privacyInfo = ModelPrivacyClassifier.classify(modelId)
        val piiScan = PiiScanner.scan(compressedTree)
        val isTierC = privacyInfo.tier == PrivacyTier.TIER_C_FREE_OR_TRAINING
        val isLocal = privacyInfo.tier == PrivacyTier.TIER_A_LOCAL_OR_ZDR
        val shouldRedact = isTierC || (piiScan.hasFindings && !isLocal)
        val suppressScreenshot = piiScan.hasFindings && !isLocal
        return SanitizedAutonomousInput(
            treeText = if (shouldRedact) piiScan.redactedText else compressedTree,
            suppressScreenshot = suppressScreenshot,
            piiDetected = piiScan.hasFindings,
            privacyTier = privacyInfo.tier,
        )
    }

    suspend fun runAutonomousIfSupported(
        goal: String,
        modelId: String,
        controller: DeviceController,
        apiClient: OpenCodeApiClient,
        customBlockedPackages: Set<String> = emptySet(),
        stopSignal: () -> Boolean = { false },
        onStepLog: (String) -> Unit = {},
    ): Result<String> {
        val actionHistory = mutableListOf<String>()

        val decider = AutonomousStepDecider { targetGoal, observation ->
            val sanitized = sanitizeObservationForModel(
                modelId = modelId,
                compressedTree = observation.compressedTree,
            )

            val attachments = if (sanitized.suppressScreenshot) {
                onStepLog(
                    "Step ${observation.stepNumber}: 機密情報を検知したためスクリーンショット送信を抑止し、マスク済みテキストのみで送信します。",
                )
                emptyList()
            } else {
                buildList {
                    val service = controller as? AndPilotAccessibilityService
                    val bitmap = runCatching { ScreenshotCapturer.capture(service) }.getOrNull()
                    if (bitmap != null) {
                        val encoded = try {
                            MarkPainter.paintAndEncodeJpegBase64(bitmap, observation.markTags)
                        } finally {
                            if (!bitmap.isRecycled) {
                                bitmap.recycle()
                            }
                        }
                        if (!encoded.isNullOrBlank()) {
                            add(
                                ChatAttachment(
                                    name = "step_${observation.stepNumber}_som.jpg",
                                    mimeType = "image/jpeg",
                                    base64Data = encoded,
                                ),
                            )
                        }
                    }
                }
            }

            val prompt = buildStepPrompt(
                goal = targetGoal,
                modelId = modelId,
                observation = observation.copy(compressedTree = sanitized.treeText),
                hasScreenshot = attachments.isNotEmpty(),
                actionHistory = actionHistory,
            )

            val response = apiClient.sendPrompt(
                prompt = prompt,
                modelId = modelId,
                attachments = attachments,
            )

            if (response.isMockFallback) {
                return@AutonomousStepDecider AutonomousAction.HandoffToHuman(
                    "ローカル OpenCode サーバーが未起動のため自律モードを実行できません。",
                )
            }

            val action = parseAutonomousAction(response.text)
            actionHistory += "Step ${observation.stepNumber}: ${describeAction(action)}"
            action
        }

        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = decider,
            customBlockedPackages = customBlockedPackages,
            stopSignal = stopSignal,
            onStepLog = onStepLog,
        )

        return when (val result = runner.run(goal = goal)) {
            is AutonomousRunResult.Completed -> {
                Result.success("自律実行完了 (${result.stepsExecuted} ステップ): ${result.summary}")
            }
            is AutonomousRunResult.HumanHandoffRequired -> {
                Result.success("手動操作への引き継ぎが必要です (${result.stepsExecuted} ステップ): ${result.reason}")
            }
            is AutonomousRunResult.Blocked -> {
                Result.failure(
                    SecurityException("安全ガードにより中断しました (${result.stepsExecuted} ステップ): ${result.reason}"),
                )
            }
            is AutonomousRunResult.Stopped -> {
                Result.failure(
                    IllegalStateException("自律実行を停止しました (${result.stepsExecuted} ステップ): ${result.reason}"),
                )
            }
            is AutonomousRunResult.MaxStepsReached -> {
                Result.failure(
                    IllegalStateException("最大ステップ数 (${result.maxSteps}) に達したため停止しました。"),
                )
            }
        }
    }

    private fun buildStepPrompt(
        goal: String,
        modelId: String,
        observation: AutonomousObservation,
        hasScreenshot: Boolean,
        actionHistory: List<String>,
    ): String {
        val tagSummary = if (observation.markTags.isEmpty()) {
            "(no interactive tags)"
        } else {
            observation.markTags.joinToString("\n") { tag ->
                "#${tag.id}: \"${tag.label}\" (${tag.targetX},${tag.targetY})"
            }
        }

        val historyText = if (actionHistory.isEmpty()) {
            "(none)"
        } else {
            actionHistory.takeLast(8).joinToString("\n")
        }

        return buildString {
            appendLine("You are AndPilot Autonomous Android Agent (model=$modelId).")
            appendLine("Goal: $goal")
            appendLine("Step: ${observation.stepNumber}")
            appendLine("Foreground package: ${observation.packageName ?: "unknown"}")
            appendLine("Screen resolution: ${observation.screenWidthPx}x${observation.screenHeightPx}")
            appendLine("Annotated Set-of-Mark screenshot attached: $hasScreenshot")
            appendLine()
            appendLine("Previous actions:")
            appendLine(historyText)
            appendLine()
            appendLine("Compressed UI tree:")
            appendLine(observation.compressedTree)
            appendLine()
            appendLine("Set-of-Mark tags:")
            appendLine(tagSummary)
            appendLine()
            appendLine("Respond with ONLY a single JSON object (no extra prose) matching one of:")
            appendLine("""{"action":"tap","tagId":1,"reason":"short reason"}""")
            appendLine("""{"action":"input_text","tagId":2,"text":"value","reason":"short reason"}""")
            appendLine("""{"action":"scroll","direction":"DOWN","reason":"short reason"}""")
            appendLine("""{"action":"press_back","reason":"short reason"}""")
            appendLine("""{"action":"press_home","reason":"short reason"}""")
            appendLine("""{"action":"finish","summary":"what was accomplished"}""")
            appendLine("""{"action":"handoff","reason":"why human intervention is needed"}""")
            appendLine("Never enter passwords, OTPs, PINs, or payment confirmations; use handoff instead.")
        }
    }

    internal fun parseAutonomousAction(rawResponse: String): AutonomousAction {
        val jsonText = extractJsonObject(rawResponse)
            ?: return AutonomousAction.HandoffToHuman(
                "モデル応答から次の操作JSONを抽出できませんでした: ${rawResponse.trim().take(120)}",
            )

        val json = runCatching { JSONObject(jsonText) }.getOrNull()
            ?: return AutonomousAction.HandoffToHuman(
                "モデル応答のJSON解析に失敗しました: ${jsonText.take(120)}",
            )

        val actionName = (json.optString("action").ifBlank { json.optString("type") })
            .trim()
            .lowercase()

        return when (actionName) {
            "tap", "tap_tag", "click" -> {
                val tagId = json.optInt("tagId", json.optInt("tag_id", -1))
                if (tagId > 0) {
                    AutonomousAction.TapTag(tagId)
                } else {
                    AutonomousAction.HandoffToHuman("tap アクションに有効な tagId がありません。")
                }
            }
            "input_text", "input", "type" -> {
                val tagId = json.optInt("tagId", json.optInt("tag_id", -1))
                val text = json.optString("text", "")
                if (tagId > 0) {
                    AutonomousAction.InputTextOnTag(tagId = tagId, text = text)
                } else {
                    AutonomousAction.HandoffToHuman("input_text アクションに有効な tagId がありません。")
                }
            }
            "scroll" -> {
                val dirRaw = json.optString("direction", "DOWN").trim().uppercase()
                val direction = runCatching { ScrollDirection.valueOf(dirRaw) }
                    .getOrDefault(ScrollDirection.DOWN)
                AutonomousAction.Scroll(direction)
            }
            "press_back", "back" -> AutonomousAction.PressBack
            "press_home", "home" -> AutonomousAction.PressHome
            "finish", "done", "complete" -> {
                val summary = json.optString("summary")
                    .ifBlank { json.optString("reason") }
                    .ifBlank { "目標を達成しました。" }
                AutonomousAction.Finish(summary)
            }
            "handoff", "handoff_to_human", "human_handoff" -> {
                val reason = json.optString("reason")
                    .ifBlank { json.optString("summary") }
                    .ifBlank { "ユーザーによる手動確認が必要です。" }
                AutonomousAction.HandoffToHuman(reason)
            }
            else -> AutonomousAction.HandoffToHuman(
                "未対応のアクション '$actionName' が返されました。",
            )
        }
    }

    private fun extractJsonObject(raw: String): String? {
        val fenced = Regex("""```(?:json|JSON)?\s*(\{[\s\S]*?})\s*```""")
            .find(raw)
            ?.groupValues
            ?.getOrNull(1)
        if (!fenced.isNullOrBlank()) return fenced.trim()

        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return raw.substring(start, end + 1).trim()
        }
        return null
    }

    private fun describeAction(action: AutonomousAction): String = when (action) {
        is AutonomousAction.TapTag -> "tap(#${action.tagId})"
        is AutonomousAction.InputTextOnTag -> "input_text(#${action.tagId})"
        is AutonomousAction.Scroll -> "scroll(${action.direction.name})"
        AutonomousAction.PressBack -> "press_back"
        AutonomousAction.PressHome -> "press_home"
        is AutonomousAction.Finish -> "finish(${action.summary.take(40)})"
        is AutonomousAction.HandoffToHuman -> "handoff(${action.reason.take(40)})"
    }
}
