package com.yugahashimoto.andpilot.accessibility

import com.yugahashimoto.andpilot.domain.privacy.RiskEvaluation
import com.yugahashimoto.andpilot.domain.privacy.RiskGuard
import com.yugahashimoto.andpilot.domain.privacy.SensitiveAppGuard
import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection
import com.yugahashimoto.andpilot.domain.workflow.StepAction
import com.yugahashimoto.andpilot.domain.workflow.UiSelector
import com.yugahashimoto.andpilot.domain.workflow.WorkflowApprovalHash
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep
import kotlinx.coroutines.delay

sealed class StepExecutionEvent {
    data class StepStarted(
        val stepIndex: Int,
        val total: Int,
        val step: WorkflowStep,
        val riskEvaluation: RiskEvaluation = RiskGuard.evaluateStep(step),
    ) : StepExecutionEvent()
    data class StepSucceeded(val stepIndex: Int, val step: WorkflowStep) : StepExecutionEvent()
    data class HumanHandoffRequired(val reason: String, val step: WorkflowStep) : StepExecutionEvent()
    data class Blocked(val reason: String, val step: WorkflowStep?) : StepExecutionEvent()
    data class Completed(val executedSteps: Int) : StepExecutionEvent()
    data class Failed(val reason: String, val step: WorkflowStep?) : StepExecutionEvent()
}

class DeterministicScriptRunner(
    private val controller: DeviceController,
    private val customBlockedPackages: Set<String> = emptySet(),
    private val maxAllowedRisk: RiskCategory? = null,
    private val stopSignal: () -> Boolean = { false },
) {
    suspend fun runApprovedWorkflow(
        workflow: AutomationWorkflow,
        dryRun: Boolean = false,
        onEvent: (StepExecutionEvent) -> Unit = {},
    ): Result<Int> {
        if (!WorkflowApprovalHash.isApproved(workflow)) {
            val reason = "Workflow is not approved or its approval hash does not match."
            onEvent(StepExecutionEvent.Blocked(reason = reason, step = null))
            return Result.failure(SecurityException(reason))
        }

        val activeSteps = workflow.steps.filter { it.enabled }
        if (activeSteps.isEmpty()) {
            onEvent(StepExecutionEvent.Completed(executedSteps = 0))
            return Result.success(0)
        }

        var executedCount = 0

        for ((index, step) in activeSteps.withIndex()) {
            if (stopSignal()) {
                val reason = "Execution stopped by emergency stop signal."
                onEvent(StepExecutionEvent.Failed(reason = reason, step = step))
                return Result.failure(IllegalStateException(reason))
            }

            if (SensitiveAppGuard.isBlocked(
                    packageName = step.packageName,
                    customBlocked = customBlockedPackages,
                    isSecureFlagSet = false,
                )
            ) {
                val reason = "Target package '${step.packageName}' is blocked by SensitiveAppGuard."
                onEvent(StepExecutionEvent.Blocked(reason = reason, step = step))
                return Result.failure(SecurityException(reason))
            }

            val currentScreen = controller.getCurrentScreen()
            if (SensitiveAppGuard.isBlocked(
                    packageName = currentScreen.packageName,
                    customBlocked = customBlockedPackages,
                    isSecureFlagSet = currentScreen.isSecureWindow,
                )
            ) {
                val reason = if (currentScreen.isSecureWindow) {
                    "Active window has FLAG_SECURE enabled; automation is blocked."
                } else {
                    "Active app '${currentScreen.packageName}' is blocked by SensitiveAppGuard."
                }
                onEvent(StepExecutionEvent.Blocked(reason = reason, step = step))
                return Result.failure(SecurityException(reason))
            }

            val riskEvaluation = RiskGuard.evaluateStep(step)
            if (riskEvaluation.requiresExplicitConfirmation &&
                riskEvaluation.category.ordinal > step.risk.ordinal
            ) {
                val reason = "Step '${step.label}' risk mismatch (${step.risk} -> ${riskEvaluation.category}): ${riskEvaluation.reason}"
                onEvent(StepExecutionEvent.Blocked(reason = reason, step = step))
                return Result.failure(SecurityException(reason))
            }
            if (maxAllowedRisk != null && riskEvaluation.category.ordinal > maxAllowedRisk.ordinal) {
                val reason = "Step '${step.label}' risk (${riskEvaluation.category}) exceeds maxAllowedRisk ($maxAllowedRisk): ${riskEvaluation.reason}"
                onEvent(StepExecutionEvent.Blocked(reason = reason, step = step))
                return Result.failure(SecurityException(reason))
            }

            if (step.action == StepAction.OPEN_URL) {
                val rawUrl = step.inputText.orEmpty()
                if (!UrlSchemeValidator.isAllowedWebUrl(rawUrl)) {
                    val reason = "OPEN_URL step rejected due to disallowed URL scheme (only http:// and https:// are permitted): '$rawUrl'"
                    onEvent(StepExecutionEvent.Blocked(reason = reason, step = step))
                    return Result.failure(SecurityException(reason))
                }
            }

            onEvent(
                StepExecutionEvent.StepStarted(
                    stepIndex = index,
                    total = activeSteps.size,
                    step = step,
                    riskEvaluation = riskEvaluation,
                ),
            )

            if (step.action == StepAction.INPUT_TEXT) {
                val targetNode = resolveNode(currentScreen, step.selector)
                val selectorLooksLikePassword = SensitiveAppGuard.isPasswordNode(
                    isPassword = false,
                    text = step.selector?.text,
                    hint = step.selector?.contentDescription,
                    viewId = step.selector?.viewId,
                )
                val nodeLooksLikePassword = targetNode != null && SensitiveAppGuard.isPasswordNode(
                    isPassword = targetNode.isPassword,
                    text = targetNode.text,
                    hint = targetNode.contentDescription,
                    viewId = targetNode.viewId,
                )
                if (selectorLooksLikePassword || nodeLooksLikePassword) {
                    val reason = "Password or credential field detected; human handoff required."
                    onEvent(StepExecutionEvent.HumanHandoffRequired(reason = reason, step = step))
                    return Result.failure(SecurityException(reason))
                }
            }

            if (dryRun) {
                executedCount++
                onEvent(StepExecutionEvent.StepSucceeded(stepIndex = index, step = step))
                continue
            }

            val ok = executeStep(step, currentScreen)
            if (!ok) {
                val reason = "Step '${step.label}' (${step.action}) failed to execute."
                onEvent(StepExecutionEvent.Failed(reason = reason, step = step))
                return Result.failure(IllegalStateException(reason))
            }

            executedCount++
            onEvent(StepExecutionEvent.StepSucceeded(stepIndex = index, step = step))

            if (step.delayMs > 0L) {
                if (stopSignal()) {
                    val reason = "Execution stopped by emergency stop signal."
                    onEvent(StepExecutionEvent.Failed(reason = reason, step = step))
                    return Result.failure(IllegalStateException(reason))
                }
                delay(step.delayMs)
            }
        }

        onEvent(StepExecutionEvent.Completed(executedSteps = executedCount))
        return Result.success(executedCount)
    }

    private suspend fun executeStep(step: WorkflowStep, screen: ScreenSnapshot): Boolean {
        return when (step.action) {
            StepAction.OPEN_APP -> {
                val pkg = step.packageName ?: return false
                controller.openApp(pkg)
            }
            StepAction.OPEN_URL -> {
                val url = step.inputText ?: return false
                if (!UrlSchemeValidator.isAllowedWebUrl(url)) return false
                controller.openUrl(url)
            }
            StepAction.TAP_COORDINATES -> {
                val x = step.x ?: return false
                val y = step.y ?: return false
                controller.tap(x, y)
            }
            StepAction.TAP_NODE -> {
                val node = resolveNode(screen, step.selector) ?: return false
                controller.tap(node.boundsCenterX, node.boundsCenterY)
            }
            StepAction.INPUT_TEXT -> {
                val text = step.inputText ?: return false
                val node = resolveNode(screen, step.selector) ?: return false
                if (SensitiveAppGuard.isPasswordNode(
                        isPassword = node.isPassword,
                        text = node.text,
                        hint = node.contentDescription,
                        viewId = node.viewId,
                    )
                ) {
                    return false
                }
                controller.inputText(node.index, text)
            }
            StepAction.SCROLL -> {
                controller.scroll(step.direction ?: ScrollDirection.DOWN)
            }
            StepAction.WAIT -> {
                true
            }
            StepAction.PRESS_BACK -> {
                controller.pressBack()
            }
            StepAction.PRESS_HOME -> {
                controller.pressHome()
            }
        }
    }

    private fun resolveNode(screen: ScreenSnapshot, selector: UiSelector?): UiNodeSnapshot? {
        if (selector == null) return null
        val matches = screen.nodes.filter { node ->
            val textOk = selector.text == null ||
                node.text?.contains(selector.text, ignoreCase = true) == true
            val descOk = selector.contentDescription == null ||
                node.contentDescription?.contains(selector.contentDescription, ignoreCase = true) == true
            val idOk = selector.viewId == null ||
                node.viewId?.contains(selector.viewId, ignoreCase = true) == true
            val classOk = selector.className == null ||
                node.className?.contains(selector.className, ignoreCase = true) == true
            textOk && descOk && idOk && classOk
        }
        return matches.getOrNull(selector.index)
    }
}
