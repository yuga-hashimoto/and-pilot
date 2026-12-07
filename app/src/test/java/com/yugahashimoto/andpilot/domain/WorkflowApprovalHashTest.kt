package com.yugahashimoto.andpilot.domain.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowApprovalHashTest {

    private fun sampleWorkflow(): AutomationWorkflow = AutomationWorkflow(
        schemaVersion = 1,
        id = "wf-morning-check",
        name = "朝の天気チェック",
        description = "天気アプリを開いて確認する",
        steps = listOf(
            WorkflowStep(
                id = "step-1",
                action = StepAction.OPEN_APP,
                label = "天気アプリを開く",
                packageName = "com.example.weather",
                delayMs = 500L,
                timeoutMs = 3000L,
                risk = RiskCategory.LOW,
                enabled = true,
            ),
            WorkflowStep(
                id = "step-2",
                action = StepAction.TAP_NODE,
                label = "更新ボタンをタップ",
                selector = UiSelector(
                    text = "更新",
                    contentDescription = "最新の天気を取得",
                    viewId = "com.example.weather:id/refresh",
                    className = "android.widget.Button",
                    index = 0,
                ),
                inputText = null,
                delayMs = 300L,
                timeoutMs = 2000L,
                risk = RiskCategory.LOW,
                enabled = true,
            ),
            WorkflowStep(
                id = "step-3",
                action = StepAction.INPUT_TEXT,
                label = "地域名を入力",
                selector = UiSelector(viewId = "com.example.weather:id/search"),
                inputText = "福岡",
                delayMs = 200L,
                timeoutMs = 3000L,
                risk = RiskCategory.CHANGE,
                enabled = true,
            ),
        ),
        trigger = WorkflowTrigger(type = TriggerType.DAILY, hourOfDay = 7, minute = 30),
        approvedByUser = false,
        approvedHash = null,
        createdAtEpochMs = 1_700_000_000_000L,
    )

    @Test
    fun compute_isDeterministicAndValidSha256Hex() {
        val workflow = sampleWorkflow()
        val hash1 = WorkflowApprovalHash.compute(workflow)
        val hash2 = WorkflowApprovalHash.compute(workflow.copy())

        assertEquals(64, hash1.length)
        assertTrue(hash1.matches(Regex("^[0-9a-f]{64}$")))
        assertEquals(hash1, hash2)
    }

    @Test
    fun approve_and_invalidateApproval_toggleApprovalState() {
        val unapproved = sampleWorkflow()
        assertFalse(WorkflowApprovalHash.isApproved(unapproved))

        val approved = WorkflowApprovalHash.approve(unapproved)
        assertTrue(approved.approvedByUser)
        assertEquals(WorkflowApprovalHash.compute(unapproved), approved.approvedHash)
        assertTrue(WorkflowApprovalHash.isApproved(approved))

        val invalidated = WorkflowApprovalHash.invalidateApproval(approved)
        assertFalse(invalidated.approvedByUser)
        assertNull(invalidated.approvedHash)
        assertFalse(WorkflowApprovalHash.isApproved(invalidated))
    }

    @Test
    fun isApproved_ignoresApprovalMetadataChangesOnly() {
        val approved = WorkflowApprovalHash.approve(sampleWorkflow())
        val withDifferentTimestamp = approved.copy(
            createdAtEpochMs = 1_800_000_000_000L,
            description = "説明だけ更新",
        )
        assertTrue(WorkflowApprovalHash.isApproved(withDifferentTimestamp))
    }

    @Test
    fun isApproved_returnsFalseWhenAnyProtectedFieldChangesByOneChar() {
        val approved = WorkflowApprovalHash.approve(sampleWorkflow())

        val mutations: List<Pair<String, AutomationWorkflow>> = listOf(
            "schemaVersion" to approved.copy(schemaVersion = 2),
            "id" to approved.copy(id = "wf-morning-checK"),
            "name" to approved.copy(name = "朝の天気チェック!"),
            "trigger type" to approved.copy(trigger = approved.trigger.copy(type = TriggerType.INTERVAL, intervalMinutes = 60)),
            "trigger hourOfDay" to approved.copy(trigger = approved.trigger.copy(hourOfDay = 8)),
            "trigger minute" to approved.copy(trigger = approved.trigger.copy(minute = 31)),
            "trigger daysOfWeek" to approved.copy(trigger = approved.trigger.copy(daysOfWeek = listOf(1, 2))),
            "step order" to approved.copy(steps = approved.steps.reversed()),
            "step added" to approved.copy(
                steps = approved.steps + WorkflowStep(id = "step-4", action = StepAction.PRESS_HOME, label = "ホーム"),
            ),
            "step removed" to approved.copy(steps = approved.steps.dropLast(1)),
            "step id" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(id = "step-1x") else s }),
            "step action" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(action = StepAction.WAIT) else s }),
            "step label" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(label = "天気アプリを開く ") else s }),
            "step packageName" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(packageName = "com.example.weatheR") else s }),
            "selector text" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 1) s.copy(selector = s.selector?.copy(text = "更新 ")) else s }),
            "selector contentDescription" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 1) s.copy(selector = s.selector?.copy(contentDescription = "最新の天気を取得!")) else s }),
            "selector viewId" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 1) s.copy(selector = s.selector?.copy(viewId = "com.example.weather:id/refresH")) else s }),
            "selector className" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 1) s.copy(selector = s.selector?.copy(className = "android.view.View")) else s }),
            "selector index" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 1) s.copy(selector = s.selector?.copy(index = 1)) else s }),
            "inputText" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 2) s.copy(inputText = "福岡市") else s }),
            "coordinates x" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(x = 100) else s }),
            "coordinates y" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(y = 200) else s }),
            "direction" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(direction = ScrollDirection.DOWN) else s }),
            "delayMs" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(delayMs = 501L) else s }),
            "timeoutMs" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(timeoutMs = 3001L) else s }),
            "risk" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(risk = RiskCategory.MONEY) else s }),
            "enabled" to approved.copy(steps = approved.steps.mapIndexed { i, s -> if (i == 0) s.copy(enabled = false) else s }),
        )

        for ((fieldName, mutated) in mutations) {
            assertFalse("Expected unapproved after mutating $fieldName", WorkflowApprovalHash.isApproved(mutated))
            assertNotEquals("Expected different hash after mutating $fieldName", approved.approvedHash, WorkflowApprovalHash.compute(mutated))
        }
    }

    @Test
    fun isApproved_handlesInvalidFlagOrHashCombinations() {
        val workflow = sampleWorkflow()
        val validHash = WorkflowApprovalHash.compute(workflow)

        assertFalse(WorkflowApprovalHash.isApproved(workflow.copy(approvedByUser = true, approvedHash = null)))
        assertFalse(WorkflowApprovalHash.isApproved(workflow.copy(approvedByUser = true, approvedHash = "")))
        assertFalse(WorkflowApprovalHash.isApproved(workflow.copy(approvedByUser = true, approvedHash = "   ")))
        assertFalse(WorkflowApprovalHash.isApproved(workflow.copy(approvedByUser = true, approvedHash = "deadbeef")))
        assertFalse(WorkflowApprovalHash.isApproved(workflow.copy(approvedByUser = false, approvedHash = validHash)))
        assertTrue(WorkflowApprovalHash.isApproved(workflow.copy(approvedByUser = true, approvedHash = validHash.uppercase())))
    }
}
