package com.yugahashimoto.andpilot.domain.privacy

enum class PrivacyTier {
    TIER_A_LOCAL_OR_ZDR,
    TIER_B_COMMERCIAL_API,
    TIER_C_FREE_OR_TRAINING,
}

data class ModelPrivacyInfo(
    val modelId: String,
    val displayName: String,
    val tier: PrivacyTier,
    val warningMessage: String,
    val isFreeModel: Boolean,
    val mayTrainOnData: Boolean,
)

object ModelPrivacyClassifier {

    private val localPrefixes = listOf(
        "ollama/",
        "local/",
        "lmstudio/",
        "vllm/",
        "llamacpp/",
        "llama.cpp/",
    )

    private val localUrlPrefixes = listOf(
        "http://127.0.0.1:",
        "http://127.0.0.1/",
        "https://127.0.0.1:",
        "https://127.0.0.1/",
        "http://localhost:",
        "http://localhost/",
        "https://localhost:",
        "https://localhost/",
        "http://[::1]:",
        "http://[::1]/",
        "https://[::1]:",
        "https://[::1]/",
    )

    private val localUrlExact = setOf(
        "http://127.0.0.1",
        "https://127.0.0.1",
        "http://localhost",
        "https://localhost",
        "http://[::1]",
        "https://[::1]",
    )

    private val commercialPrefixes = listOf(
        "openai/",
        "anthropic/",
        "google/",
    )

    fun classify(modelId: String, displayName: String = modelId): ModelPrivacyInfo {
        val trimmedId = modelId.trim()
        val normalized = trimmedId.lowercase()
        val resolvedName = displayName.ifBlank { trimmedId }

        if (normalized.isEmpty()) {
            return ModelPrivacyInfo(
                modelId = trimmedId,
                displayName = resolvedName,
                tier = PrivacyTier.TIER_C_FREE_OR_TRAINING,
                warningMessage = "未分類のモデルです。データの取り扱いや学習利用の有無が確認できないため、機密情報や個人情報を送信しないでください。",
                isFreeModel = false,
                mayTrainOnData = true,
            )
        }

        if (isFreeOrTrainingModel(normalized)) {
            return ModelPrivacyInfo(
                modelId = trimmedId,
                displayName = resolvedName,
                tier = PrivacyTier.TIER_C_FREE_OR_TRAINING,
                warningMessage = "無料またはテスト提供モデルのため、入力データや画面情報がモデルの学習・改善に使われる可能性があります。機密情報や個人情報を送信しないでください。",
                isFreeModel = true,
                mayTrainOnData = true,
            )
        }

        if (isLocalOrZdr(normalized)) {
            return ModelPrivacyInfo(
                modelId = trimmedId,
                displayName = resolvedName,
                tier = PrivacyTier.TIER_A_LOCAL_OR_ZDR,
                warningMessage = "",
                isFreeModel = false,
                mayTrainOnData = false,
            )
        }

        if (isCommercialApiModel(normalized)) {
            return ModelPrivacyInfo(
                modelId = trimmedId,
                displayName = resolvedName,
                tier = PrivacyTier.TIER_B_COMMERCIAL_API,
                warningMessage = "商用APIモデルです。通常API経由のデータは学習に使われませんが、プロバイダの保持ポリシーと送信内容に注意してください。",
                isFreeModel = false,
                mayTrainOnData = false,
            )
        }

        return ModelPrivacyInfo(
            modelId = trimmedId,
            displayName = resolvedName,
            tier = PrivacyTier.TIER_C_FREE_OR_TRAINING,
            warningMessage = "未分類のモデルです。データの取り扱いや学習利用の有無が確認できないため、機密情報や個人情報を送信しないでください。",
            isFreeModel = false,
            mayTrainOnData = true,
        )
    }

    fun defaultCatalog(): List<ModelPrivacyInfo> = listOf(
        classify("ollama/qwen2.5:7b", "Ollama Qwen 2.5 7B (Local)"),
        classify("local/llama-3.2-3b", "Local Llama 3.2 3B"),
        classify("http://127.0.0.1:11434/llama3", "Local Endpoint (127.0.0.1)"),
        classify("openai/gpt-4.1-mini", "OpenAI GPT-4.1 mini"),
        classify("anthropic/claude-sonnet-4-5", "Anthropic Claude Sonnet 4.5"),
        classify("google/gemini-2.5-flash", "Google Gemini 2.5 Flash"),
        classify("opencode/big-pickle", "OpenCode Big Pickle (Free)"),
        classify("google/gemini-2.5-flash:free", "Gemini 2.5 Flash (Free)"),
    )

    private fun isLocalOrZdr(normalized: String): Boolean {
        if (localPrefixes.any { normalized.startsWith(it) }) return true
        if (normalized in localUrlExact) return true
        if (localUrlPrefixes.any { normalized.startsWith(it) }) return true
        return false
    }

    private fun isFreeOrTrainingModel(normalized: String): Boolean {
        if (normalized == "opencode/big-pickle") return true
        if (normalized.endsWith("-free") || normalized.contains("-free/") || normalized.contains("-free:")) return true
        if (normalized.endsWith(":free") || normalized.contains(":free")) return true
        if (normalized.contains("contributor")) return true
        if (normalized.contains("alpha")) return true
        if (normalized.contains("stealth")) return true
        return false
    }

    private fun isCommercialApiModel(normalized: String): Boolean =
        commercialPrefixes.any { normalized.startsWith(it) }
}
