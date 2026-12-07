package com.yugahashimoto.andpilot.domain.workflow

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object WorkflowApprovalHash {

    @OptIn(ExperimentalSerializationApi::class)
    private val canonicalJson = Json {
        encodeDefaults = true
        explicitNulls = true
        prettyPrint = false
    }

    @Serializable
    private data class CanonicalWorkflow(
        val schemaVersion: Int,
        val id: String,
        val name: String,
        val steps: List<CanonicalStep>,
        val trigger: CanonicalTrigger,
    )

    @Serializable
    private data class CanonicalTrigger(
        val type: TriggerType,
        val intervalMinutes: Long?,
        val hourOfDay: Int?,
        val minute: Int?,
        val daysOfWeek: List<Int>,
    )

    @Serializable
    private data class CanonicalStep(
        val id: String,
        val action: StepAction,
        val label: String,
        val packageName: String?,
        val selector: CanonicalSelector?,
        val inputText: String?,
        val x: Int?,
        val y: Int?,
        val direction: ScrollDirection?,
        val delayMs: Long,
        val timeoutMs: Long,
        val risk: RiskCategory,
        val enabled: Boolean,
    )

    @Serializable
    private data class CanonicalSelector(
        val text: String?,
        val contentDescription: String?,
        val viewId: String?,
        val className: String?,
        val index: Int,
    )

    fun compute(workflow: AutomationWorkflow): String {
        val canonical = CanonicalWorkflow(
            schemaVersion = workflow.schemaVersion,
            id = workflow.id,
            name = workflow.name,
            steps = workflow.steps.map { step ->
                CanonicalStep(
                    id = step.id,
                    action = step.action,
                    label = step.label,
                    packageName = step.packageName,
                    selector = step.selector?.let { sel ->
                        CanonicalSelector(
                            text = sel.text,
                            contentDescription = sel.contentDescription,
                            viewId = sel.viewId,
                            className = sel.className,
                            index = sel.index,
                        )
                    },
                    inputText = step.inputText,
                    x = step.x,
                    y = step.y,
                    direction = step.direction,
                    delayMs = step.delayMs,
                    timeoutMs = step.timeoutMs,
                    risk = step.risk,
                    enabled = step.enabled,
                )
            },
            trigger = CanonicalTrigger(
                type = workflow.trigger.type,
                intervalMinutes = workflow.trigger.intervalMinutes,
                hourOfDay = workflow.trigger.hourOfDay,
                minute = workflow.trigger.minute,
                daysOfWeek = workflow.trigger.daysOfWeek,
            ),
        )
        val payload = canonicalJson.encodeToString(CanonicalWorkflow.serializer(), canonical)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    fun isApproved(workflow: AutomationWorkflow): Boolean {
        if (!workflow.approvedByUser) return false
        val storedHash = workflow.approvedHash?.takeIf { it.isNotBlank() } ?: return false
        val expectedHash = compute(workflow)
        return MessageDigest.isEqual(
            storedHash.lowercase().toByteArray(StandardCharsets.UTF_8),
            expectedHash.toByteArray(StandardCharsets.UTF_8),
        )
    }

    fun approve(workflow: AutomationWorkflow): AutomationWorkflow =
        workflow.copy(
            approvedByUser = true,
            approvedHash = compute(workflow),
        )

    fun invalidateApproval(workflow: AutomationWorkflow): AutomationWorkflow =
        workflow.copy(
            approvedByUser = false,
            approvedHash = null,
        )
}
