package com.yugahashimoto.andpilot.schedule

import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.StepAction
import com.yugahashimoto.andpilot.domain.workflow.UiSelector
import com.yugahashimoto.andpilot.domain.workflow.WorkflowApprovalHash
import com.yugahashimoto.andpilot.domain.workflow.WorkflowJsonParser
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleGuardTest {

    private fun sampleWorkflow(): AutomationWorkflow = AutomationWorkflow(
        id = "wf-morning-check",
        name = "Morning Weather Check",
        description = "Open weather app and scroll",
        steps = listOf(
            WorkflowStep(
                id = "s1",
                action = StepAction.OPEN_APP,
                label = "Open Weather",
                packageName = "com.example.weather",
                risk = RiskCategory.LOW,
            ),
            WorkflowStep(
                id = "s2",
                action = StepAction.TAP_NODE,
                label = "Tap Today",
                selector = UiSelector(text = "Today"),
                risk = RiskCategory.LOW,
            ),
        ),
    )

    @Test
    fun rejectsUnapprovedWorkflow() {
        val unapproved = sampleWorkflow()
        val result = ScheduleGuard.validate(unapproved)
        assertTrue(result is ScheduleGuardResult.Rejected)
        assertEquals(
            ScheduleRejectionReason.UNAPPROVED,
            (result as ScheduleGuardResult.Rejected).reason,
        )
    }

    @Test
    fun allowsApprovedWorkflow() {
        val approved = WorkflowApprovalHash.approve(sampleWorkflow())
        val result = ScheduleGuard.validate(approved)
        assertTrue(result is ScheduleGuardResult.Allowed)
        assertEquals(approved.id, (result as ScheduleGuardResult.Allowed).workflow.id)
    }

    @Test
    fun rejectsTamperedWorkflowAfterApproval() {
        val approved = WorkflowApprovalHash.approve(sampleWorkflow())
        val tampered = approved.copy(
            steps = approved.steps.mapIndexed { idx, step ->
                if (idx == 1) step.copy(selector = UiSelector(text = "Delete All")) else step
            },
        )
        val result = ScheduleGuard.validate(tampered)
        assertTrue(result is ScheduleGuardResult.Rejected)
        assertEquals(
            ScheduleRejectionReason.HASH_MISMATCH,
            (result as ScheduleGuardResult.Rejected).reason,
        )
    }

    @Test
    fun rejectsWorkflowWithMissingHash() {
        val missingHash = sampleWorkflow().copy(approvedByUser = true, approvedHash = null)
        val result = ScheduleGuard.validate(missingHash)
        assertTrue(result is ScheduleGuardResult.Rejected)
        assertEquals(
            ScheduleRejectionReason.HASH_MISMATCH,
            (result as ScheduleGuardResult.Rejected).reason,
        )
    }

    @Test
    fun rejectsWorkflowWithNoEnabledSteps() {
        val disabledSteps = sampleWorkflow().copy(
            steps = sampleWorkflow().steps.map { it.copy(enabled = false) },
        )
        val approved = WorkflowApprovalHash.approve(disabledSteps)
        val result = ScheduleGuard.validate(approved)
        assertTrue(result is ScheduleGuardResult.Rejected)
        assertEquals(
            ScheduleRejectionReason.NO_ENABLED_STEPS,
            (result as ScheduleGuardResult.Rejected).reason,
        )
    }

    @Test
    fun validateJsonDetectsInvalidJsonAndStoredHashMismatch() {
        val invalidResult = ScheduleGuard.validateJson("{not-valid-json")
        assertTrue(invalidResult is ScheduleGuardResult.Rejected)
        assertEquals(
            ScheduleRejectionReason.INVALID_JSON,
            (invalidResult as ScheduleGuardResult.Rejected).reason,
        )

        val approved = WorkflowApprovalHash.approve(sampleWorkflow())
        val json = WorkflowJsonParser.encode(approved)
        assertFalse(ScheduleGuard.needsReapproval(json, approved.approvedHash))

        val mismatchResult = ScheduleGuard.validateJson(json, storedApprovalHash = "deadbeef")
        assertTrue(mismatchResult is ScheduleGuardResult.Rejected)
        assertEquals(
            ScheduleRejectionReason.HASH_MISMATCH,
            (mismatchResult as ScheduleGuardResult.Rejected).reason,
        )
        assertTrue(ScheduleGuard.needsReapproval(json, storedApprovalHash = "deadbeef"))
    }
}
