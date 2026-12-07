package com.yugahashimoto.andpilot.domain.workflow

import kotlinx.serialization.Serializable

@Serializable
data class AutomationWorkflow(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val description: String = "",
    val steps: List<WorkflowStep>,
    val trigger: WorkflowTrigger = WorkflowTrigger(),
    val approvedByUser: Boolean = false,
    val approvedHash: String? = null,
    val createdAtEpochMs: Long = 0L,
)

@Serializable
data class WorkflowStep(
    val id: String,
    val action: StepAction,
    val label: String,
    val packageName: String? = null,
    val selector: UiSelector? = null,
    val inputText: String? = null,
    val x: Int? = null,
    val y: Int? = null,
    val direction: ScrollDirection? = null,
    val delayMs: Long = 500L,
    val timeoutMs: Long = 3000L,
    val risk: RiskCategory = RiskCategory.LOW,
    val enabled: Boolean = true,
)

@Serializable
enum class StepAction {
    OPEN_APP,
    TAP_NODE,
    TAP_COORDINATES,
    INPUT_TEXT,
    SCROLL,
    WAIT,
    PRESS_BACK,
    PRESS_HOME,
    OPEN_URL,
}

@Serializable
enum class ScrollDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

@Serializable
data class UiSelector(
    val text: String? = null,
    val contentDescription: String? = null,
    val viewId: String? = null,
    val className: String? = null,
    val index: Int = 0,
)

@Serializable
data class WorkflowTrigger(
    val type: TriggerType = TriggerType.MANUAL,
    val intervalMinutes: Long? = null,
    val hourOfDay: Int? = null,
    val minute: Int? = null,
    val daysOfWeek: List<Int> = emptyList(),
)

@Serializable
enum class TriggerType {
    MANUAL,
    DAILY,
    INTERVAL,
}

@Serializable
enum class RiskCategory {
    LOW,
    CHANGE,
    SEND,
    DELETE,
    SECURITY,
    MONEY,
}
