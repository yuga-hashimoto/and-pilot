package com.yugahashimoto.andpilot.engine

import com.yugahashimoto.andpilot.accessibility.DeviceController
import com.yugahashimoto.andpilot.accessibility.ScreenSnapshot
import com.yugahashimoto.andpilot.accessibility.UiNodeSnapshot
import com.yugahashimoto.andpilot.domain.privacy.PrivacyTier
import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousAgentRunnerTest {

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
    fun blocksFinancialSensitiveApp() = runTest {
        val controller = FakeDeviceController(
            currentScreen = ScreenSnapshot(
                packageName = "jp.ne.paypay.android.app",
                isSecureWindow = false,
                nodes = emptyList(),
            ),
        )
        var deciderCalled = false
        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, _ ->
                deciderCalled = true
                AutonomousAction.Finish("should not run")
            },
            stepDelayMs = 0L,
        )

        val result = runner.run(goal = "残高を確認する")

        assertTrue("Expected Blocked but got $result", result is AutonomousRunResult.Blocked)
        val blocked = result as AutonomousRunResult.Blocked
        assertEquals(0, blocked.stepsExecuted)
        assertTrue(blocked.reason.contains("jp.ne.paypay.android.app"))
        assertTrue(!deciderCalled)
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun blocksFlagSecureWindow() = runTest {
        val controller = FakeDeviceController(
            currentScreen = ScreenSnapshot(
                packageName = "com.example.safeapp",
                isSecureWindow = true,
                nodes = emptyList(),
            ),
        )
        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, _ -> AutonomousAction.Finish("should not run") },
            stepDelayMs = 0L,
        )

        val result = runner.run(goal = "画面を操作する")

        assertTrue("Expected Blocked but got $result", result is AutonomousRunResult.Blocked)
        assertTrue((result as AutonomousRunResult.Blocked).reason.contains("FLAG_SECURE"))
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun triggersHumanHandoffOnPasswordField() = runTest {
        val controller = FakeDeviceController(
            currentScreen = ScreenSnapshot(
                packageName = "com.example.safeapp",
                isSecureWindow = false,
                nodes = listOf(
                    UiNodeSnapshot(
                        index = 1,
                        text = "",
                        contentDescription = "パスワード",
                        viewId = "com.example.safeapp:id/password_input",
                        className = "android.widget.EditText",
                        clickable = true,
                        editable = true,
                        scrollable = false,
                        isPassword = false,
                        boundsCenterX = 500,
                        boundsCenterY = 400,
                    ),
                ),
            ),
        )
        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, observation ->
                val tagId = observation.markTags.first().id
                AutonomousAction.InputTextOnTag(tagId = tagId, text = "super-secret")
            },
            stepDelayMs = 0L,
        )

        val result = runner.run(goal = "ログインする")

        assertTrue(
            "Expected HumanHandoffRequired but got $result",
            result is AutonomousRunResult.HumanHandoffRequired,
        )
        val handoff = result as AutonomousRunResult.HumanHandoffRequired
        assertEquals(0, handoff.stepsExecuted)
        assertTrue(handoff.reason.contains("Password"))
        assertTrue(controller.actions.isEmpty())
    }

    @Test
    fun stopsWhenMaxStepsReached() = runTest {
        val controller = FakeDeviceController()
        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, _ ->
                AutonomousAction.Scroll(ScrollDirection.DOWN)
            },
            maxSteps = 3,
            stepDelayMs = 0L,
        )

        val result = runner.run(goal = "一覧を下までスクロールする")

        assertTrue(
            "Expected MaxStepsReached but got $result",
            result is AutonomousRunResult.MaxStepsReached,
        )
        assertEquals(3, (result as AutonomousRunResult.MaxStepsReached).maxSteps)
        assertEquals(
            listOf("scroll:DOWN", "scroll:DOWN", "scroll:DOWN"),
            controller.actions,
        )
    }

    @Test
    fun stopsImmediatelyWhenEmergencyStopSignalIsActive() = runTest {
        val controller = FakeDeviceController()
        var stopRequested = false
        val logs = mutableListOf<String>()

        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, observation ->
                if (observation.stepNumber == 1) {
                    AutonomousAction.PressHome
                } else {
                    AutonomousAction.PressBack
                }
            },
            maxSteps = 5,
            stepDelayMs = 0L,
            stopSignal = { stopRequested },
            onStepLog = { log ->
                logs += log
                if (log.contains("ホーム")) {
                    stopRequested = true
                }
            },
        )

        val result = runner.run(goal = "ホームに戻ってからさらに操作する")

        assertTrue("Expected Stopped but got $result", result is AutonomousRunResult.Stopped)
        val stopped = result as AutonomousRunResult.Stopped
        assertEquals(1, stopped.stepsExecuted)
        assertEquals(listOf("home"), controller.actions)
        assertTrue(logs.any { it.contains("Emergency stop") })
    }

    @Test
    fun executesStepsAndCompletesOnFinishAction() = runTest {
        val controller = FakeDeviceController()
        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, observation ->
                when (observation.stepNumber) {
                    1 -> AutonomousAction.InputTextOnTag(tagId = 1, text = "AndPilot")
                    2 -> AutonomousAction.TapTag(tagId = 2)
                    else -> AutonomousAction.Finish("検索を実行しました")
                }
            },
            maxSteps = 5,
            stepDelayMs = 0L,
        )

        val result = runner.run(goal = "AndPilot を検索する")

        assertTrue("Expected Completed but got $result", result is AutonomousRunResult.Completed)
        val completed = result as AutonomousRunResult.Completed
        assertEquals(2, completed.stepsExecuted)
        assertEquals("検索を実行しました", completed.summary)
        assertEquals(listOf("input:1:AndPilot", "tap:900,200"), controller.actions)
    }

    @Test
    fun passesActualScreenResolutionFromSnapshotToSetOfMarkLayout() = runTest {
        val controller = FakeDeviceController(
            currentScreen = ScreenSnapshot(
                packageName = "com.example.tabletapp",
                isSecureWindow = false,
                screenWidthPx = 1440,
                screenHeightPx = 3120,
                nodes = listOf(
                    UiNodeSnapshot(
                        index = 1,
                        text = "BottomRight",
                        contentDescription = "Bottom right action",
                        viewId = "com.example.tabletapp:id/btn_corner",
                        className = "android.widget.Button",
                        clickable = true,
                        editable = false,
                        scrollable = false,
                        isPassword = false,
                        boundsCenterX = 1400,
                        boundsCenterY = 3050,
                    ),
                ),
            ),
        )

        var capturedObservation: AutonomousObservation? = null
        val runner = AutonomousAgentRunner(
            controller = controller,
            decider = AutonomousStepDecider { _, observation ->
                capturedObservation = observation
                AutonomousAction.Finish("解像度を確認しました")
            },
            stepDelayMs = 0L,
        )

        val result = runner.run(goal = "高解像度端末の画面を確認する")

        assertTrue(result is AutonomousRunResult.Completed)
        val obs = requireNotNull(capturedObservation)
        assertEquals(1440, obs.screenWidthPx)
        assertEquals(3120, obs.screenHeightPx)
        val tag = obs.markTags.single()
        // 1080x2400 にクランプされず実解像度 1440x3120 の座標範囲に配置されていること
        assertEquals(1400, tag.tagX)
        assertEquals(3050, tag.tagY)
    }

    @Test
    fun tierCModelAppliesPiiRedactionAndSuppressesScreenshotOnPiiDetection() {
        val rawTree = """
            package=com.example.mail
            [1] TextView "認証コードは 482913 です" (500,300)
        """.trimIndent()

        val tierCSanitized = ExecutionEngineProvider.sanitizeObservationForModel(
            modelId = "google/gemini-2.5-flash:free",
            compressedTree = rawTree,
        )

        assertEquals(PrivacyTier.TIER_C_FREE_OR_TRAINING, tierCSanitized.privacyTier)
        assertTrue(tierCSanitized.piiDetected)
        assertTrue(tierCSanitized.suppressScreenshot)
        assertFalse(tierCSanitized.treeText.contains("482913"))
        assertTrue(tierCSanitized.treeText.contains("[REDACTED:OTP_CODE]"))

        val tierASanitized = ExecutionEngineProvider.sanitizeObservationForModel(
            modelId = "ollama/qwen2.5:7b",
            compressedTree = rawTree,
        )

        assertEquals(PrivacyTier.TIER_A_LOCAL_OR_ZDR, tierASanitized.privacyTier)
        assertTrue(tierASanitized.piiDetected)
        assertFalse(tierASanitized.suppressScreenshot)
    }
}
