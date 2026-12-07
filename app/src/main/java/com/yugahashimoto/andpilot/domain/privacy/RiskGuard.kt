package com.yugahashimoto.andpilot.domain.privacy

import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep

data class RiskEvaluation(
    val category: RiskCategory,
    val requiresExplicitConfirmation: Boolean,
    val reason: String,
)

object RiskGuard {

    private data class KeywordRule(
        val category: RiskCategory,
        val pattern: Regex,
        val description: String,
    )

    private val benignExclusions: List<Regex> = listOf(
        Regex("""購入履歴"""),
        Regex("""注文履歴"""),
        Regex("""支払(?:い)?履歴"""),
        Regex("""送金履歴"""),
        Regex("""取引履歴"""),
        Regex("""明細を見る"""),
        Regex("""領収書を見る"""),
        Regex("""レビュー"""),
        Regex("""口コミ"""),
        Regex("""評価を見る"""),
        Regex("""(?i)\border\s+history\b"""),
        Regex("""(?i)\bpurchase\s+history\b"""),
        Regex("""(?i)\bpayment\s+history\b"""),
        Regex("""(?i)\btransaction\s+history\b"""),
        Regex("""(?i)\breviews?\b"""),
        Regex("""(?i)\breceipts?\b"""),
    )

    private val strongRules: List<KeywordRule> = listOf(
        // MONEY
        KeywordRule(
            category = RiskCategory.MONEY,
            pattern = Regex(
                """支払|決済|送金|振込|購入確定|注文確定|注文を確定|購入する|課金|チャージ|出金|(?i)\b(?:pay|payment|checkout|place\s+order|confirm\s+purchase|buy\s+now|transfer|wire|remit|withdraw|deposit|subscribe)\b""",
            ),
            description = "金銭・決済・送金に関わる操作を検知しました",
        ),
        // SECURITY
        KeywordRule(
            category = RiskCategory.SECURITY,
            pattern = Regex(
                """アカウント削除|退会|初期化|ファクトリーリセット|工場出荷|パスワード変更|二段階認証|権限を許可|管理者権限|(?i)\b(?:delete\s+account|close\s+account|factory\s+reset|reset\s+device|change\s+password|disable\s+2fa|grant\s+permission|device\s+admin)\b""",
            ),
            description = "セキュリティ・アカウント・初期化に関わる操作を検知しました",
        ),
        // DELETE
        KeywordRule(
            category = RiskCategory.DELETE,
            pattern = Regex(
                """削除|消去|アンインストール|完全削除|ゴミ箱を空|(?i)\b(?:delete|remove|erase|uninstall|clear\s+all|wipe)\b""",
            ),
            description = "データやアプリの削除操作を検知しました",
        ),
        // SEND
        KeywordRule(
            category = RiskCategory.SEND,
            pattern = Regex(
                """送信|投稿|返信|共有|公開|(?i)\b(?:send|submit|post|publish|reply|share|tweet)\b""",
            ),
            description = "外部への送信・投稿操作を検知しました",
        ),
        // CHANGE
        KeywordRule(
            category = RiskCategory.CHANGE,
            pattern = Regex(
                """変更|更新|保存|編集|(?i)\b(?:update|save|edit|modify|apply)\b""",
            ),
            description = "設定やデータの変更操作を検知しました",
        ),
    )

    fun evaluateStep(step: WorkflowStep, tainted: Boolean = false): RiskEvaluation {
        val rawText = listOfNotNull(
            step.label,
            step.selector?.text,
            step.selector?.contentDescription,
            step.selector?.viewId,
            step.inputText,
        ).joinToString(separator = " ")

        val sanitizedText = stripBenignExclusions(rawText)

        var effectiveCategory = step.risk
        val reasons = mutableListOf<String>()

        for (rule in strongRules) {
            if (rule.pattern.containsMatchIn(sanitizedText)) {
                if (rule.category.ordinal > effectiveCategory.ordinal) {
                    effectiveCategory = rule.category
                    reasons.add(rule.description)
                } else if (rule.category == effectiveCategory && reasons.isEmpty()) {
                    reasons.add(rule.description)
                }
            }
        }

        val requiresConfirmation = when {
            effectiveCategory == RiskCategory.MONEY || effectiveCategory == RiskCategory.SECURITY -> true
            effectiveCategory == RiskCategory.DELETE || effectiveCategory == RiskCategory.SEND -> true
            tainted -> true
            else -> false
        }

        if (tainted) {
            reasons.add("外部コンテンツ由来の指示（tainted）のため明示的な確認が必要です")
        }

        val finalReason = when {
            reasons.isNotEmpty() -> reasons.joinToString(separator = " / ")
            effectiveCategory != RiskCategory.LOW -> "ステップに ${effectiveCategory.name} リスクが設定されています"
            else -> "低リスク操作です"
        }

        return RiskEvaluation(
            category = effectiveCategory,
            requiresExplicitConfirmation = requiresConfirmation,
            reason = finalReason,
        )
    }

    fun evaluateWorkflow(workflow: AutomationWorkflow, tainted: Boolean = false): RiskEvaluation {
        val activeSteps = workflow.steps.filter { it.enabled }
        if (activeSteps.isEmpty()) {
            return RiskEvaluation(
                category = RiskCategory.LOW,
                requiresExplicitConfirmation = tainted,
                reason = if (tainted) {
                    "外部コンテンツ由来の指示（tainted）のため明示的な確認が必要です"
                } else {
                    "有効なステップがありません"
                },
            )
        }

        val evaluations = activeSteps.map { evaluateStep(it, tainted) }
        val highest = evaluations.maxWith(
            compareBy<RiskEvaluation> { it.category.ordinal }
                .thenBy { if (it.requiresExplicitConfirmation) 1 else 0 },
        )
        return highest
    }

    private fun stripBenignExclusions(text: String): String {
        var result = text
        for (exclusion in benignExclusions) {
            result = exclusion.replace(result, " ")
        }
        return result
    }
}
