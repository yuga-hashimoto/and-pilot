package com.yugahashimoto.andpilot.schedule

import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.WorkflowApprovalHash
import com.yugahashimoto.andpilot.domain.workflow.WorkflowJsonParser

enum class ScheduleRejectionReason {
    INVALID_JSON,
    UNAPPROVED,
    HASH_MISMATCH,
    NO_ENABLED_STEPS,
}

sealed interface ScheduleGuardResult {
    data class Allowed(val workflow: AutomationWorkflow) : ScheduleGuardResult
    data class Rejected(
        val reason: ScheduleRejectionReason,
        val message: String,
    ) : ScheduleGuardResult
}

/**
 * Pure Kotlin guard ensuring scheduled execution only runs workflows
 * explicitly approved by the user and unmodified since approval.
 */
object ScheduleGuard {

    fun validate(workflow: AutomationWorkflow): ScheduleGuardResult {
        if (!workflow.approvedByUser) {
            return ScheduleGuardResult.Rejected(
                reason = ScheduleRejectionReason.UNAPPROVED,
                message = "Workflow '${workflow.name}' has not been approved by the user.",
            )
        }
        if (!WorkflowApprovalHash.isApproved(workflow)) {
            return ScheduleGuardResult.Rejected(
                reason = ScheduleRejectionReason.HASH_MISMATCH,
                message = "Workflow '${workflow.name}' was modified after approval and requires re-approval.",
            )
        }
        if (workflow.steps.none { it.enabled }) {
            return ScheduleGuardResult.Rejected(
                reason = ScheduleRejectionReason.NO_ENABLED_STEPS,
                message = "Workflow '${workflow.name}' has no enabled steps to execute.",
            )
        }
        return ScheduleGuardResult.Allowed(workflow)
    }

    fun validateJson(
        workflowJson: String,
        storedApprovalHash: String? = null,
    ): ScheduleGuardResult {
        val parsed = WorkflowJsonParser.parse(workflowJson).getOrElse { err ->
            return ScheduleGuardResult.Rejected(
                reason = ScheduleRejectionReason.INVALID_JSON,
                message = "Invalid workflow JSON: ${err.message}",
            )
        }
        if (storedApprovalHash.isNullOrBlank()) {
            return ScheduleGuardResult.Rejected(
                reason = ScheduleRejectionReason.UNAPPROVED,
                message = "Workflow '${parsed.name}' has no stored approval hash and requires approval.",
            )
        }
        val expectedHash = WorkflowApprovalHash.compute(parsed)
        if (!storedApprovalHash.equals(expectedHash, ignoreCase = true)) {
            return ScheduleGuardResult.Rejected(
                reason = ScheduleRejectionReason.HASH_MISMATCH,
                message = "Stored schedule approval hash does not match workflow content.",
            )
        }
        val verifiedWorkflow = parsed.copy(
            approvedByUser = true,
            approvedHash = expectedHash,
        )
        return validate(verifiedWorkflow)
    }

    fun needsReapproval(
        workflowJson: String,
        storedApprovalHash: String? = null,
    ): Boolean = validateJson(workflowJson, storedApprovalHash) is ScheduleGuardResult.Rejected
}
