package com.yugahashimoto.andpilot.domain.workflow

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

object WorkflowJsonParser {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val markdownJsonBlockRegex =
        Regex("""```(?:json|JSON)\s*\r?\n([\s\S]*?)```""")

    fun parse(rawJson: String): Result<AutomationWorkflow> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Workflow JSON must not be blank"))
        }
        return runCatching {
            val decoded = json.decodeFromString(AutomationWorkflow.serializer(), trimmed)
            WorkflowApprovalHash.invalidateApproval(decoded)
        }
    }

    fun extractFromMarkdown(text: String): List<AutomationWorkflow> {
        if (text.isBlank()) return emptyList()
        val results = mutableListOf<AutomationWorkflow>()
        markdownJsonBlockRegex.findAll(text).forEach { match ->
            val block = match.groupValues[1].trim()
            if (block.isEmpty()) return@forEach
            val single = parse(block).getOrNull()
            if (single != null) {
                results.add(single)
            } else if (block.startsWith("[")) {
                runCatching {
                    json.decodeFromString(ListSerializer(AutomationWorkflow.serializer()), block)
                }.getOrNull()?.let { list ->
                    results.addAll(list.map(WorkflowApprovalHash::invalidateApproval))
                }
            }
        }
        return results
    }

    fun encode(workflow: AutomationWorkflow): String =
        json.encodeToString(AutomationWorkflow.serializer(), workflow)
}
