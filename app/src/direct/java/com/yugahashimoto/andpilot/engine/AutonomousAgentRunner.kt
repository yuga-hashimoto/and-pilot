package com.yugahashimoto.andpilot.engine

import com.yugahashimoto.andpilot.accessibility.DeviceController
import com.yugahashimoto.andpilot.accessibility.ScreenSnapshot
import com.yugahashimoto.andpilot.accessibility.TreeCompressor
import com.yugahashimoto.andpilot.domain.privacy.SensitiveAppGuard
import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection
import kotlinx.coroutines.delay

sealed class AutonomousAction {
    data class TapTag(val tagId: Int) : AutonomousAction()
    data class InputTextOnTag(val tagId: Int, val text: String) : AutonomousAction()
    data class Scroll(val direction: ScrollDirection) : AutonomousAction()
    data object PressBack : AutonomousAction()
    data object PressHome : AutonomousAction()
    data class Finish(val summary: String) : AutonomousAction()
    data class HandoffToHuman(val reason: String) : AutonomousAction()
}

data class AutonomousObservation(
    val stepNumber: Int,
    val compressedTree: String,
    val markTags: List<MarkTag>,
    val packageName: String?,
)

fun interface AutonomousStepDecider {
    suspend fun decideNextAction(goal: String, observation: AutonomousObservation): AutonomousAction
}

sealed class AutonomousRunResult {
    data class Completed(val stepsExecuted: Int, val summary: String) : AutonomousRunResult()
    data class Blocked(val reason: String, val stepsExecuted: Int) : AutonomousRunResult()
    data class HumanHandoffRequired(val reason: String, val stepsExecuted: Int) : AutonomousRunResult()
    data class Stopped(val reason: String, val stepsExecuted: Int) : AutonomousRunResult()
    data class MaxStepsReached(val maxSteps: Int) : AutonomousRunResult()
}

/**
 * Direct-flavor-only autonomous exploration loop.
 * Combines TreeCompressor + SetOfMarkLayout with hard SensitiveAppGuard, password handoff,
 * step cap, and emergency stop enforcement.
 */
class AutonomousAgentRunner(
    private val controller: DeviceController,
    private val decider: AutonomousStepDecider,
    private val customBlockedPackages: Set<String> = emptySet(),
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    private val stepDelayMs: Long = 500L,
    private val stopSignal: () -> Boolean = { false },
) {
    suspend fun run(
        goal: String,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400,
    ): AutonomousRunResult {
        var executed = 0

        for (stepNumber in 1..maxSteps) {
            if (stopSignal()) {
                return AutonomousRunResult.Stopped(
                    reason = "Emergency stop requested.",
                    stepsExecuted = executed,
                )
            }

            val snapshot: ScreenSnapshot = controller.getCurrentScreen()
            if (SensitiveAppGuard.isBlocked(
                    packageName = snapshot.packageName,
                    customBlocked = customBlockedPackages,
                    isSecureFlagSet = snapshot.isSecureWindow,
                )
            ) {
                val reason = if (snapshot.isSecureWindow) {
                    "FLAG_SECURE window detected; autonomous agent halted."
                } else {
                    "Sensitive app '${snapshot.packageName}' detected; autonomous agent halted."
                }
                return AutonomousRunResult.Blocked(reason = reason, stepsExecuted = executed)
            }

            val compressedTree = TreeCompressor.compress(snapshot)
            val tags = SetOfMarkLayout.computeTags(
                nodes = snapshot.nodes,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
            )

            val observation = AutonomousObservation(
                stepNumber = stepNumber,
                compressedTree = compressedTree,
                markTags = tags,
                packageName = snapshot.packageName,
            )

            val action = decider.decideNextAction(goal, observation)
            if (stopSignal()) {
                return AutonomousRunResult.Stopped(
                    reason = "Emergency stop requested.",
                    stepsExecuted = executed,
                )
            }

            when (action) {
                is AutonomousAction.Finish -> {
                    return AutonomousRunResult.Completed(
                        stepsExecuted = executed,
                        summary = action.summary,
                    )
                }
                is AutonomousAction.HandoffToHuman -> {
                    return AutonomousRunResult.HumanHandoffRequired(
                        reason = action.reason,
                        stepsExecuted = executed,
                    )
                }
                is AutonomousAction.TapTag -> {
                    val tag = tags.firstOrNull { it.id == action.tagId }
                        ?: return AutonomousRunResult.Stopped(
                            reason = "Tag #${action.tagId} not found on current screen.",
                            stepsExecuted = executed,
                        )
                    if (!controller.tap(tag.targetX, tag.targetY)) {
                        return AutonomousRunResult.Stopped(
                            reason = "Failed to tap tag #${action.tagId}.",
                            stepsExecuted = executed,
                        )
                    }
                    executed++
                }
                is AutonomousAction.InputTextOnTag -> {
                    val tag = tags.firstOrNull { it.id == action.tagId }
                        ?: return AutonomousRunResult.Stopped(
                            reason = "Tag #${action.tagId} not found on current screen.",
                            stepsExecuted = executed,
                        )
                    val targetNode = snapshot.nodes.firstOrNull { it.index == tag.nodeIndex }
                    if (targetNode != null && SensitiveAppGuard.isPasswordNode(
                            isPassword = targetNode.isPassword,
                            text = targetNode.text,
                            hint = targetNode.contentDescription,
                            viewId = targetNode.viewId,
                        )
                    ) {
                        return AutonomousRunResult.HumanHandoffRequired(
                            reason = "Password input detected; handing off to human.",
                            stepsExecuted = executed,
                        )
                    }
                    if (!controller.inputText(tag.nodeIndex, action.text)) {
                        return AutonomousRunResult.Stopped(
                            reason = "Failed to input text into tag #${action.tagId}.",
                            stepsExecuted = executed,
                        )
                    }
                    executed++
                }
                is AutonomousAction.Scroll -> {
                    controller.scroll(action.direction)
                    executed++
                }
                AutonomousAction.PressBack -> {
                    controller.pressBack()
                    executed++
                }
                AutonomousAction.PressHome -> {
                    controller.pressHome()
                    executed++
                }
            }

            if (stepDelayMs > 0L) {
                delay(stepDelayMs)
            }
        }

        return AutonomousRunResult.MaxStepsReached(maxSteps = maxSteps)
    }

    companion object {
        const val DEFAULT_MAX_STEPS: Int = 20
    }
}
