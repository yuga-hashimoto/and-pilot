package com.yugahashimoto.andpilot.domain.privacy

import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.StepAction
import com.yugahashimoto.andpilot.domain.workflow.UiSelector
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveAppGuardAndRiskGuardTest {

    // --- SensitiveAppGuard ---

    @Test
    fun sensitiveAppGuard_blocksDefaultJapaneseFinanceAuthAndIdApps() {
        val mustBlock = listOf(
            "jp.ne.paypay.android.app",
            "jp.co.rakuten_bank.rakutenbank",
            "jp.co.smbc.direct",
            "jp.mufg.bk.applisp.app",
            "jp.japanpost.jp_bank.YuchoTsuuchoApp",
            "com.google.android.apps.walletnfcrel",
            "com.onepassword.android",
            "com.x8bit.bitwarden",
            "com.google.android.apps.authenticator2",
            "jp.go.cas.mpa",
        )

        for (pkg in mustBlock) {
            assertTrue("Expected defaultBlockedPackages to include $pkg", pkg in SensitiveAppGuard.defaultBlockedPackages)
            assertTrue("Expected $pkg to be blocked", SensitiveAppGuard.isBlocked(pkg))
            assertTrue("Expected case-insensitive block for $pkg", SensitiveAppGuard.isBlocked("  ${pkg.uppercase()}  "))
        }
    }

    @Test
    fun sensitiveAppGuard_handlesCustomBlockedAndSecureFlagAndNormalApps() {
        assertFalse(SensitiveAppGuard.isBlocked("com.android.chrome"))
        assertFalse(SensitiveAppGuard.isBlocked(null))
        assertFalse(SensitiveAppGuard.isBlocked("   "))

        assertTrue(
            SensitiveAppGuard.isBlocked(
                packageName = "com.custom.secretapp",
                customBlocked = setOf("com.custom.secretapp"),
            ),
        )
        assertTrue(
            SensitiveAppGuard.isBlocked(
                packageName = "com.android.chrome",
                isSecureFlagSet = true,
            ),
        )
        assertTrue(
            SensitiveAppGuard.isBlocked(
                packageName = null,
                isSecureFlagSet = true,
            ),
        )
    }

    @Test
    fun sensitiveAppGuard_isPasswordNode_detectsSensitiveFieldsWithoutFalsePositives() {
        assertTrue(SensitiveAppGuard.isPasswordNode(isPassword = true))
        assertTrue(SensitiveAppGuard.isPasswordNode(hint = "パスワードを入力"))
        assertTrue(SensitiveAppGuard.isPasswordNode(text = "暗証番号"))
        assertTrue(SensitiveAppGuard.isPasswordNode(viewId = "com.app:id/input_password"))
        assertTrue(SensitiveAppGuard.isPasswordNode(hint = "Enter CVV"))
        assertTrue(SensitiveAppGuard.isPasswordNode(hint = "4-digit PIN"))
        assertTrue(SensitiveAppGuard.isPasswordNode(viewId = "com.app:id/otp_field"))

        // Benign words containing "pin" or normal UI labels must not false-positive
        assertFalse(SensitiveAppGuard.isPasswordNode(text = "Shopping cart", hint = "Shipping address", viewId = "id/spinner_country"))
        assertFalse(SensitiveAppGuard.isPasswordNode(isPassword = false, text = null, hint = null, viewId = null))
    }

    // --- RiskGuard ---

    private fun step(
        label: String,
        selectorText: String? = null,
        risk: RiskCategory = RiskCategory.LOW,
        enabled: Boolean = true,
    ): WorkflowStep = WorkflowStep(
        id = "s1",
        action = StepAction.TAP_NODE,
        label = label,
        selector = selectorText?.let { UiSelector(text = it) },
        risk = risk,
        enabled = enabled,
    )

    @Test
    fun riskGuard_escalatesMoneyAndSecurityKeywordsAndRequiresConfirmation() {
        val moneySteps = listOf(
            step("支払いを実行"),
            step("送金ボタンを押す"),
            step("購入確定", selectorText = "注文を確定する"),
            step("Tap button", selectorText = "Pay now"),
            step("Bank transfer"),
        )
        for (s in moneySteps) {
            val eval = RiskGuard.evaluateStep(s, tainted = false)
            assertEquals("Expected MONEY for ${s.label}", RiskCategory.MONEY, eval.category)
            assertTrue("MONEY must always require confirmation", eval.requiresExplicitConfirmation)
        }

        val securitySteps = listOf(
            step("アカウント削除"),
            step("端末の初期化"),
            step("Delete account"),
            step("Factory reset"),
        )
        for (s in securitySteps) {
            val eval = RiskGuard.evaluateStep(s, tainted = false)
            assertEquals("Expected SECURITY for ${s.label}", RiskCategory.SECURITY, eval.category)
            assertTrue("SECURITY must always require confirmation", eval.requiresExplicitConfirmation)
        }
    }

    @Test
    fun riskGuard_neverDowngradesModelProvidedRisk() {
        val highRiskStepWithBenignLabel = step(
            label = "ホーム画面を開く",
            risk = RiskCategory.MONEY,
        )
        val eval = RiskGuard.evaluateStep(highRiskStepWithBenignLabel, tainted = false)
        assertEquals(RiskCategory.MONEY, eval.category)
        assertTrue(eval.requiresExplicitConfirmation)

        val securityStepWithSendKeyword = step(
            label = "送信する",
            risk = RiskCategory.SECURITY,
        )
        val eval2 = RiskGuard.evaluateStep(securityStepWithSendKeyword, tainted = false)
        assertEquals(RiskCategory.SECURITY, eval2.category)
        assertTrue(eval2.requiresExplicitConfirmation)
    }

    @Test
    fun riskGuard_excludesBenignHistoryAndReviewWordsFromFalsePositives() {
        val benignSteps = listOf(
            step("購入履歴を見る"),
            step("注文履歴を確認"),
            step("支払い履歴"),
            step("レビューを読む"),
            step("Open order history"),
            step("Check payment history"),
            step("Read product reviews"),
            step("Display settings"), // "display" must not match "pay"
        )

        for (s in benignSteps) {
            val eval = RiskGuard.evaluateStep(s, tainted = false)
            assertEquals("Expected LOW for benign step '${s.label}'", RiskCategory.LOW, eval.category)
            assertFalse("Expected no confirmation for benign step '${s.label}'", eval.requiresExplicitConfirmation)
        }
    }

    @Test
    fun riskGuard_taintedContextForcesExplicitConfirmation() {
        val benign = step("検索ボタンをタップ", risk = RiskCategory.LOW)
        val untaintedEval = RiskGuard.evaluateStep(benign, tainted = false)
        assertFalse(untaintedEval.requiresExplicitConfirmation)

        val taintedEval = RiskGuard.evaluateStep(benign, tainted = true)
        assertEquals(RiskCategory.LOW, taintedEval.category)
        assertTrue(taintedEval.requiresExplicitConfirmation)
    }

    @Test
    fun riskGuard_evaluateWorkflow_aggregatesActiveStepsOnly() {
        val workflowWithDisabledMoneyStep = AutomationWorkflow(
            id = "wf-1",
            name = "閲覧のみ",
            steps = listOf(
                step("購入履歴を開く", risk = RiskCategory.LOW, enabled = true),
                step("支払いを確定する", risk = RiskCategory.MONEY, enabled = false),
            ),
        )
        val evalDisabled = RiskGuard.evaluateWorkflow(workflowWithDisabledMoneyStep, tainted = false)
        assertEquals(RiskCategory.LOW, evalDisabled.category)
        assertFalse(evalDisabled.requiresExplicitConfirmation)

        val workflowWithActiveMoneyStep = workflowWithDisabledMoneyStep.copy(
            steps = workflowWithDisabledMoneyStep.steps.map { it.copy(enabled = true) },
        )
        val evalActive = RiskGuard.evaluateWorkflow(workflowWithActiveMoneyStep, tainted = false)
        assertEquals(RiskCategory.MONEY, evalActive.category)
        assertTrue(evalActive.requiresExplicitConfirmation)

        val emptyWorkflow = AutomationWorkflow(id = "wf-empty", name = "空", steps = emptyList())
        assertEquals(RiskCategory.LOW, RiskGuard.evaluateWorkflow(emptyWorkflow, tainted = false).category)
        assertFalse(RiskGuard.evaluateWorkflow(emptyWorkflow, tainted = false).requiresExplicitConfirmation)
        assertTrue(RiskGuard.evaluateWorkflow(emptyWorkflow, tainted = true).requiresExplicitConfirmation)
    }
}
