package com.yugahashimoto.andpilot.runtime

import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.StepAction
import com.yugahashimoto.andpilot.domain.workflow.UiSelector
import com.yugahashimoto.andpilot.domain.workflow.WorkflowJsonParser
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ChatAttachment(
    val name: String,
    val mimeType: String,
    val base64Data: String? = null,
    val textContent: String? = null,
)

data class OpenCodeResponse(
    val text: String,
    val extractedWorkflows: List<AutomationWorkflow> = emptyList(),
    val isMockFallback: Boolean = false,
)

class OpenCodeApiClient(
    private val baseUrl: String = "http://${LocalOpenCodeRuntimeConfig.DEFAULT_HOST}:${LocalOpenCodeRuntimeConfig.DEFAULT_PORT}",
    private val username: String = LocalOpenCodeRuntimeConfig.DEFAULT_USERNAME,
    private val password: String = "",
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    @Volatile
    private var cachedSessionId: String? = null

    private fun authHeader(): String? {
        if (password.isBlank()) return null
        return Credentials.basic(username, password)
    }

    private fun Request.Builder.applyAuth(): Request.Builder {
        authHeader()?.let { header("Authorization", it) }
        return this
    }

    suspend fun checkHealth(): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/global/health")
            .applyAuth()
            .get()
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        }.getOrDefault(false)
    }

    suspend fun createSession(title: String = "AndPilot Session"): String? = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("title", title)
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/session")
            .applyAuth()
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                json.optString("id").takeIf { it.isNotBlank() }
                    ?: json.optJSONObject("data")?.optString("id")?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private data class MessageAttemptResult(
        val isSuccess: Boolean,
        val statusCode: Int?,
        val text: String?,
        val errorDetail: String?,
    )

    suspend fun sendPrompt(
        prompt: String,
        modelId: String = "opencode/big-pickle",
        attachments: List<ChatAttachment> = emptyList(),
        sessionId: String? = null,
    ): OpenCodeResponse = withContext(Dispatchers.IO) {
        val healthy = checkHealth()
        if (!healthy) {
            return@withContext buildOfflineDemoResponse(prompt, attachments)
        }

        val initialSessionId = sessionId ?: cachedSessionId ?: createSession()?.also {
            cachedSessionId = it
        }
        if (initialSessionId.isNullOrBlank()) {
            return@withContext OpenCodeResponse(
                text = "OpenCode サーバーは稼働中ですが、セッションの作成に失敗しました。認証情報やサーバー状態を確認してください。",
                extractedWorkflows = emptyList(),
                isMockFallback = false,
            )
        }

        val payload = buildMessagePayload(prompt, modelId, attachments)

        val firstAttempt = executeMessageRequest(initialSessionId, payload)
        val finalAttempt = if (!firstAttempt.isSuccess && firstAttempt.statusCode == 404) {
            cachedSessionId = null
            val recreatedSessionId = createSession()?.also { cachedSessionId = it }
            if (recreatedSessionId.isNullOrBlank()) {
                MessageAttemptResult(
                    isSuccess = false,
                    statusCode = 404,
                    text = null,
                    errorDetail = "セッションの再作成に失敗しました。",
                )
            } else {
                executeMessageRequest(recreatedSessionId, payload)
            }
        } else {
            firstAttempt
        }

        if (!finalAttempt.isSuccess) {
            val codeLabel = finalAttempt.statusCode?.let { "HTTP $it" } ?: "通信エラー"
            val detail = finalAttempt.errorDetail?.takeIf { it.isNotBlank() } ?: "詳細不明"
            return@withContext OpenCodeResponse(
                text = "OpenCode サーバーへのリクエストに失敗しました（$codeLabel）: $detail",
                extractedWorkflows = emptyList(),
                isMockFallback = false,
            )
        }

        val remoteResult = finalAttempt.text.orEmpty()
        if (remoteResult.isBlank()) {
            return@withContext OpenCodeResponse(
                text = "OpenCode サーバーから空の応答が返されました。",
                extractedWorkflows = emptyList(),
                isMockFallback = false,
            )
        }

        val workflows = WorkflowJsonParser.extractFromMarkdown(remoteResult)
        OpenCodeResponse(
            text = remoteResult,
            extractedWorkflows = workflows,
            isMockFallback = false,
        )
    }

    private fun buildMessagePayload(
        prompt: String,
        modelId: String,
        attachments: List<ChatAttachment>,
    ): JSONObject {
        val parts = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("type", "text")
                    put("text", prompt)
                },
            )
            attachments.forEach { attachment ->
                if (!attachment.base64Data.isNullOrBlank()) {
                    put(
                        JSONObject().apply {
                            put("type", "file")
                            put("mime", attachment.mimeType)
                            put("filename", attachment.name)
                            put("url", "data:${attachment.mimeType};base64,${attachment.base64Data}")
                        },
                    )
                } else if (!attachment.textContent.isNullOrBlank()) {
                    put(
                        JSONObject().apply {
                            put("type", "text")
                            put("text", "[Attachment: ${attachment.name}]\n${attachment.textContent}")
                        },
                    )
                }
            }
        }

        return JSONObject().apply {
            put("parts", parts)
            val trimmedModel = modelId.trim()
            if (trimmedModel.isNotEmpty() && !trimmedModel.contains("://")) {
                val slashIndex = trimmedModel.indexOf('/')
                if (slashIndex > 0 && slashIndex < trimmedModel.length - 1) {
                    val provider = trimmedModel.substring(0, slashIndex).trim()
                    val model = trimmedModel.substring(slashIndex + 1).trim()
                    if (provider.isNotEmpty() && model.isNotEmpty()) {
                        put(
                            "model",
                            JSONObject().apply {
                                put("providerID", provider)
                                put("modelID", model)
                            },
                        )
                    }
                }
            }
        }
    }

    private fun executeMessageRequest(
        targetSessionId: String,
        payload: JSONObject,
    ): MessageAttemptResult {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/session/$targetSessionId/message")
            .applyAuth()
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    MessageAttemptResult(
                        isSuccess = false,
                        statusCode = response.code,
                        text = null,
                        errorDetail = raw.trim().take(200).ifBlank { response.message },
                    )
                } else {
                    MessageAttemptResult(
                        isSuccess = true,
                        statusCode = response.code,
                        text = extractAssistantText(raw),
                        errorDetail = null,
                    )
                }
            }
        }.getOrElse { error ->
            MessageAttemptResult(
                isSuccess = false,
                statusCode = null,
                text = null,
                errorDetail = error.message ?: error.javaClass.simpleName,
            )
        }
    }

    private fun extractAssistantText(rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val root = JSONObject(trimmed)
            val parts = root.optJSONArray("parts")
                ?: root.optJSONObject("message")?.optJSONArray("parts")
            if (parts != null) {
                buildString {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        if (part.optString("type") == "text") {
                            val t = part.optString("text")
                            if (t.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append(t)
                            }
                        }
                    }
                }
            } else {
                root.optString("text").ifBlank { trimmed }
            }
        }.getOrDefault(trimmed)
    }

    private fun buildOfflineDemoResponse(
        prompt: String,
        attachments: List<ChatAttachment>,
    ): OpenCodeResponse {
        val lower = prompt.lowercase()
        val workflow = when {
            lower.contains("ダーク") || lower.contains("dark") || lower.contains("設定") || lower.contains("setting") -> {
                AutomationWorkflow(
                    id = "wf-demo-dark-theme-${UUID.randomUUID().toString().take(8)}",
                    name = "設定を開いてダークテーマを切り替え",
                    description = "Androidの設定アプリからディスプレイ設定を開き、ダークテーマを切り替える決定的ワークフロー（オフラインデモ案）",
                    steps = listOf(
                        WorkflowStep(
                            id = "step-1",
                            action = StepAction.OPEN_APP,
                            label = "設定アプリを開く",
                            packageName = "com.android.settings",
                            delayMs = 800L,
                            risk = RiskCategory.LOW,
                        ),
                        WorkflowStep(
                            id = "step-2",
                            action = StepAction.TAP_NODE,
                            label = "「ディスプレイ」をタップ",
                            selector = UiSelector(text = "ディスプレイ"),
                            delayMs = 600L,
                            risk = RiskCategory.LOW,
                        ),
                        WorkflowStep(
                            id = "step-3",
                            action = StepAction.TAP_NODE,
                            label = "「ダークテーマ」を切り替え",
                            selector = UiSelector(text = "ダークテーマ"),
                            delayMs = 500L,
                            risk = RiskCategory.CHANGE,
                        ),
                    ),
                )
            }
            else -> {
                val query = prompt.trim().take(60).ifBlank { "Android automation" }
                AutomationWorkflow(
                    id = "wf-demo-search-${UUID.randomUUID().toString().take(8)}",
                    name = "ブラウザで検索を開く",
                    description = "指定されたキーワードでWeb検索を開く決定的ワークフロー（オフラインデモ案）",
                    steps = listOf(
                        WorkflowStep(
                            id = "step-1",
                            action = StepAction.OPEN_URL,
                            label = "検索ページを開く",
                            inputText = "https://www.google.com/search?q=${java.net.URLEncoder.encode(query, "UTF-8")}",
                            delayMs = 1000L,
                            risk = RiskCategory.LOW,
                        ),
                    ),
                )
            }
        }

        val attachmentNote = if (attachments.isNotEmpty()) {
            "\n（添付ファイル ${attachments.size} 件を確認しました: ${attachments.joinToString { it.name }}）"
        } else {
            ""
        }
        val encoded = WorkflowJsonParser.encode(workflow)
        val message = buildString {
            append("ローカル OpenCode サーバーが未起動のため、オフラインデモモードで決定的ワークフロー案を作成しました。$attachmentNote\n\n")
            append("承認画面で内容を確認・承認すると安全に実行できます：\n\n")
            append("```json\n")
            append(encoded)
            append("\n```")
        }

        return OpenCodeResponse(
            text = message,
            extractedWorkflows = listOf(workflow),
            isMockFallback = true,
        )
    }
}
