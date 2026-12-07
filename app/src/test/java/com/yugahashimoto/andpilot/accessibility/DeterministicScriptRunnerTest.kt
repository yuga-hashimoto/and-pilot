package com.yugahashimoto.andpilot.accessibility

import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection
import com.yugahashimoto.andpilot.domain.workflow.StepAction
import com.yugahashimoto.andpilot.domain.workflow.UiSelector
import com.yugahashimoto.andpilot.domain.workflow.WorkflowApprovalHash
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeterministicScriptRunnerTest {

    private class FakeDeviceController(
        var currentScreen: ScreenSnapshot = ScreenSnapshot(
            packageName = "com.example.safeapp",
            isSecureWindow = false,
            nodes = listOf(
                UiNodeSnapshot(
                    index = 1,
                    text = "Search",
                    contentDescription = "Search box",
                    viewId = "com.example.safeapp:id/search_input",
                    className = "android.widget.EditText",
                    clickable = true,
                    editable = true,
                    scrollable = false,
                    isPassword = false,
                    boundsCenterX = 500,
                    boundsCenterY = 200,
                ),
                UiNodeSnapshot(
                    index = 2,
                    text = "Go",
                    contentDescription = "Submit search",
                    viewId = "com.example.safeapp:id/btn_go",
                    className = "android.widget.Button",
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                    boundsCenterX = 900,
                    boundsCenterY = 200,
                ),
            ),
        ),
    ) : DeviceController {
        val actions = mutableListOf<String>()

        override suspend fun getCurrentScreen(): ScreenSnapshot = currentScreen

        override suspend fun openApp(packageName: String): Boolean {
            actions += "openApp:$packageName"
            return true
        }

        override suspend fun openUrl(url: String): Boolean {
            actions += "openUrl:$url"
            return true
        }

        override suspend fun tap(x: Int, y: Int): Boolean {
            actions += "tap:$x,$y"
            return true
        }

        override suspend fun inputText(nodeIndex: Int, text: String): Boolean {
            actions += "input:$nodeIndex:$text"
            return true
        }

        override suspend fun scroll(direction: ScrollDirection): Boolean {
            actions += "scroll:$direction"
            return true
        }

        override suspend fun pressBack(): Boolean {
            actions += "back"
            return true
        }

        override suspend fun pressHome(): Boolean {
            actions += "home"
            return true
        }

        override fun isAccessibilityEnabled(): Boolean = true
    }

    @Test
    fun rejectsUnapprovedWorkflowImmediately() = runTest {
        val controller = FakeDeviceController()
        val runner = DeterministicScriptRunner(controller)
        val unapproved = AutomationWorkflow(
            id = "wf-unapproved",
            name = "Unapproved",
            steps = listOf(
                WorkflowStep(
                    id = "s1",
                    action = StepAction.OPEN_APP,
                    label = "Open Settings",
                    packageName = "com.android.settings",
                    delayMs = 0L,
                ),
            ),
            approvedByUser = false,
            approvedHash = null,
        )

        val events = mutableListOf<StepExecutionEvent>()
        val result = runner.runApprovedWorkflow(unapproved) { events += it }

        assertTrue(result.isFailure)
        assertTrue(events.any { it is StepExecutionEvent.Blocked })
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun blocksFinancialSensitiveApp() = runTest {
        val controller = FakeDeviceController(
            currentScreen = ScreenSnapshot(
                packageName = "jp.ne.paypay.android.app",
                isSecureWindow = false,
                nodes = emptyList(),
            ),
        )
        val runner = DeterministicScriptRunner(controller)
        val approved = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-paypay",
                name = "Sensitive App Test",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.TAP_COORDINATES,
                        label = "Tap center",
                        x = 500,
                        y = 500,
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val events = mutableListOf<StepExecutionEvent>()
        val result = runner.runApprovedWorkflow(approved) { events += it }

        assertTrue(result.isFailure)
        assertTrue(events.any { it is StepExecutionEvent.Blocked })
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun triggersHumanHandoffOnPasswordNode() = runTest {
        val controller = FakeDeviceController(
            currentScreen = ScreenSnapshot(
                packageName = "com.example.safeapp",
                isSecureWindow = false,
                nodes = listOf(
                    UiNodeSnapshot(
                        index = 1,
                        text = "",
                        contentDescription = "Password",
                        viewId = "com.example.safeapp:id/password_field",
                        className = "android.widget.EditText",
                        clickable = true,
                        editable = true,
                        scrollable = false,
                        isPassword = true,
                        boundsCenterX = 500,
                        boundsCenterY = 400,
                    ),
                ),
            ),
        )
        val runner = DeterministicScriptRunner(controller)
        val approved = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-password",
                name = "Login attempt",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.INPUT_TEXT,
                        label = "Enter password",
                        selector = UiSelector(viewId = "password_field"),
                        inputText = "super-secret",
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val events = mutableListOf<StepExecutionEvent>()
        val result = runner.runApprovedWorkflow(approved) { events += it }

        assertTrue(result.isFailure)
        assertTrue(events.any { it is StepExecutionEvent.HumanHandoffRequired })
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun executesApprovedSafeWorkflowSuccessfully() = runTest {
        val controller = FakeDeviceController()
        val runner = DeterministicScriptRunner(controller)
        val approved = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-safe",
                name = "Search Safe App",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.OPEN_APP,
                        label = "Open safe app",
                        packageName = "com.example.safeapp",
                        delayMs = 0L,
                    ),
                    WorkflowStep(
                        id = "s2",
                        action = StepAction.INPUT_TEXT,
                        label = "Type query",
                        selector = UiSelector(viewId = "search_input"),
                        inputText = "AndPilot",
                        delayMs = 0L,
                    ),
                    WorkflowStep(
                        id = "s3",
                        action = StepAction.TAP_NODE,
                        label = "Tap Go",
                        selector = UiSelector(text = "Go"),
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val events = mutableListOf<StepExecutionEvent>()
        val result = runner.runApprovedWorkflow(approved) { events += it }

        assertTrue(result.isSuccess)
        assertEquals(3, result.getOrNull())
        assertEquals(
            listOf("openApp:com.example.safeapp", "input:1:AndPilot", "tap:900,200"),
            controller.actions,
        )
        assertTrue(events.last() is StepExecutionEvent.Completed)
    }

    @Test
    fun stopsImmediatelyWhenEmergencyStopSignalIsActive() = runTest {
        val controller = FakeDeviceController()
        var stopFlag = false
        val runner = DeterministicScriptRunner(
            controller = controller,
            stopSignal = { stopFlag },
        )
        val approved = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-stop",
                name = "Multi-step stop test",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.PRESS_HOME,
                        label = "Go home",
                        delayMs = 0L,
                    ),
                    WorkflowStep(
                        id = "s2",
                        action = StepAction.PRESS_BACK,
                        label = "Press back",
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val events = mutableListOf<StepExecutionEvent>()
        val result = runner.runApprovedWorkflow(approved) { event ->
            events += event
            if (event is StepExecutionEvent.StepSucceeded && event.stepIndex == 0) {
                stopFlag = true
            }
        }

        assertTrue(result.isFailure)
        assertEquals(listOf("home"), controller.actions)
        assertTrue(events.any { it is StepExecutionEvent.Failed })
    }

    @Test
    fun rejectsDisallowedUrlSchemesInOpenUrlStep() = runTest {
        val disallowedUrls = listOf(
            "tel:09012345678",
            "intent://scan/#Intent;scheme=zxing;end",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "content://settings/secure",
        )

        for (badUrl in disallowedUrls) {
            val controller = FakeDeviceController()
            val runner = DeterministicScriptRunner(controller)
            val approved = WorkflowApprovalHash.approve(
                AutomationWorkflow(
                    id = "wf-bad-url",
                    name = "Disallowed URL scheme test",
                    steps = listOf(
                        WorkflowStep(
                            id = "s1",
                            action = StepAction.OPEN_URL,
                            label = "Open external link",
                            inputText = badUrl,
                            delayMs = 0L,
                        ),
                    ),
                ),
            )

            val events = mutableListOf<StepExecutionEvent>()
            val result = runner.runApprovedWorkflow(approved) { events += it }

            assertTrue("Expected failure for $badUrl", result.isFailure)
            assertTrue("Expected Blocked event for $badUrl", events.any { it is StepExecutionEvent.Blocked })
            assertTrue("Expected no controller actions for $badUrl", controller.actions.isEmpty())
        }
    }

    @Test
    fun allowsHttpAndHttpsUrlsInOpenUrlStep() = runTest {
        val controller = FakeDeviceController()
        val runner = DeterministicScriptRunner(controller)
        val approved = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-good-urls",
                name = "Allowed web URLs",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.OPEN_URL,
                        label = "Open https",
                        inputText = "https://example.com/search?q=andpilot",
                        delayMs = 0L,
                    ),
                    WorkflowStep(
                        id = "s2",
                        action = StepAction.OPEN_URL,
                        label = "Open http",
                        inputText = "http://example.org/docs",
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val result = runner.runApprovedWorkflow(approved)

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrNull())
        assertEquals(
            listOf(
                "openUrl:https://example.com/search?q=andpilot",
                "openUrl:http://example.org/docs",
            ),
            controller.actions,
        )
    }

    @Test
    fun blocksStepWhenRiskGuardDetectsUnderdeclaredHighRisk() = runTest {
        val controller = FakeDeviceController()
        val runner = DeterministicScriptRunner(controller)
        val approved = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-risk-mismatch",
                name = "Underdeclared payment step",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.TAP_COORDINATES,
                        label = "購入確定ボタンをタップ",
                        x = 500,
                        y = 500,
                        risk = RiskCategory.LOW,
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val events = mutableListOf<StepExecutionEvent>()
        val result = runner.runApprovedWorkflow(approved) { events += it }

        assertTrue(result.isFailure)
        assertTrue(events.any { it is StepExecutionEvent.Blocked })
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun attachesRiskEvaluationToStepStartedAndRespectsMaxAllowedRisk() = runTest {
        val controller = FakeDeviceController()
        val declaredMoneyWorkflow = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-risk-declared",
                name = "Declared payment step",
                steps = listOf(
                    WorkflowStep(
                        id = "s1",
                        action = StepAction.TAP_COORDINATES,
                        label = "購入確定ボタンをタップ",
                        x = 500,
                        y = 500,
                        risk = RiskCategory.MONEY,
                        delayMs = 0L,
                    ),
                ),
            ),
        )

        val events = mutableListOf<StepExecutionEvent>()
        val allowedResult = DeterministicScriptRunner(controller).runApprovedWorkflow(declaredMoneyWorkflow) {
            events += it
        }
        assertTrue(allowedResult.isSuccess)
        val started = events.filterIsInstance<StepExecutionEvent.StepStarted>().single()
        assertEquals(RiskCategory.MONEY, started.riskEvaluation.category)

        val restrictedController = FakeDeviceController()
        val restrictedEvents = mutableListOf<StepExecutionEvent>()
        val restrictedResult = DeterministicScriptRunner(
            controller = restrictedController,
            maxAllowedRisk = RiskCategory.LOW,
        ).runApprovedWorkflow(declaredMoneyWorkflow) { restrictedEvents += it }

        assertTrue(restrictedResult.isFailure)
        assertTrue(restrictedEvents.any { it is StepExecutionEvent.Blocked })
        assertTrue(restrictedController.actions.isEmpty())
    }
}
