package com.yugahashimoto.andpilot.ui.approval

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yugahashimoto.andpilot.R
import com.yugahashimoto.andpilot.domain.privacy.RiskGuard
import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.StepAction
import com.yugahashimoto.andpilot.domain.workflow.WorkflowApprovalHash
import com.yugahashimoto.andpilot.domain.workflow.WorkflowStep

private val HIGH_RISK_CATEGORIES = setOf(
    RiskCategory.MONEY,
    RiskCategory.SECURITY,
    RiskCategory.DELETE,
    RiskCategory.SEND,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowApprovalSheet(
    workflow: AutomationWorkflow,
    onDismiss: () -> Unit,
    onDryRun: (AutomationWorkflow) -> Unit,
    onApproveAndRun: (AutomationWorkflow) -> Unit,
    onApproveAndSchedule: (AutomationWorkflow) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editableSteps by remember(workflow) { mutableStateOf(workflow.steps) }
    var highRiskConfirmed by remember(workflow) { mutableStateOf(false) }

    val workingWorkflow = remember(workflow, editableSteps) {
        workflow.copy(steps = editableSteps)
    }
    val workflowRisk = remember(workingWorkflow) {
        RiskGuard.evaluateWorkflow(workingWorkflow)
    }
    val hasHighRisk = workflowRisk.requiresExplicitConfirmation
    val hasEnabledSteps = remember(editableSteps) {
        editableSteps.any { it.enabled }
    }
    val canApprove = hasEnabledSteps && (!hasHighRisk || highRiskConfirmed)

    fun buildApprovedWorkflow(): AutomationWorkflow {
        return WorkflowApprovalHash.approve(workingWorkflow)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.approval_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = workflow.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (workflow.description.isNotBlank()) {
                Text(
                    text = workflow.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(editableSteps, key = { index, step -> "${step.id}_$index" }) { index, step ->
                    ApprovalStepCard(
                        stepNumber = index + 1,
                        step = step,
                        onToggleEnabled = { enabled ->
                            editableSteps = editableSteps.toMutableList().also { list ->
                                list[index] = step.copy(enabled = enabled)
                            }
                        },
                    )
                }
            }

            if (hasHighRisk) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.approval_high_risk_warning),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (workflowRisk.reason.isNotBlank()) {
                            Text(
                                text = workflowRisk.reason,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Checkbox(
                                checked = highRiskConfirmed,
                                onCheckedChange = { highRiskConfirmed = it },
                            )
                            Text(
                                text = stringResource(R.string.approval_high_risk_checkbox),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onDryRun(workingWorkflow) },
                    enabled = hasEnabledSteps,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.approval_dry_run))
                }
                Button(
                    onClick = { onApproveAndRun(buildApprovedWorkflow()) },
                    enabled = canApprove,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.approval_approve_run))
                }
            }

            OutlinedButton(
                onClick = { onApproveAndSchedule(buildApprovedWorkflow()) },
                enabled = canApprove,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(text = stringResource(R.string.approval_approve_schedule))
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ApprovalStepCard(
    stepNumber: Int,
    step: WorkflowStep,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val stepEvaluation = remember(step) { RiskGuard.evaluateStep(step) }
    val effectiveRisk = stepEvaluation.category
    val isHighRisk = stepEvaluation.requiresExplicitConfirmation || effectiveRisk in HIGH_RISK_CATEGORIES
    val containerColor = when {
        !step.enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        isHighRisk -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        effectiveRisk == RiskCategory.CHANGE -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = actionIcon(step.action),
                contentDescription = null,
                tint = if (isHighRisk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.approval_step_label, stepNumber),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (effectiveRisk != RiskCategory.LOW) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (isHighRisk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        ) {
                            Text(
                                text = effectiveRisk.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isHighRisk) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = step.label,
                    style = MaterialTheme.typography.bodyMedium,
                )
                val detail = buildStepDetail(step)
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = step.enabled,
                onCheckedChange = onToggleEnabled,
            )
        }
    }
}

private fun actionIcon(action: StepAction): ImageVector = when (action) {
    StepAction.OPEN_APP -> Icons.AutoMirrored.Filled.Launch
    StepAction.TAP_NODE, StepAction.TAP_COORDINATES -> Icons.Default.TouchApp
    StepAction.INPUT_TEXT -> Icons.Default.Keyboard
    StepAction.SCROLL -> Icons.Default.SwapVert
    StepAction.WAIT -> Icons.Default.Schedule
    StepAction.PRESS_BACK -> Icons.AutoMirrored.Filled.ArrowBack
    StepAction.PRESS_HOME -> Icons.Default.Home
    StepAction.OPEN_URL -> Icons.Default.OpenInBrowser
}

private fun buildStepDetail(step: WorkflowStep): String {
    val parts = mutableListOf<String>()
    step.packageName?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
    step.selector?.text?.takeIf { it.isNotBlank() }?.let { parts.add("text=\"$it\"") }
    step.selector?.contentDescription?.takeIf { it.isNotBlank() }?.let { parts.add("desc=\"$it\"") }
    step.selector?.viewId?.takeIf { it.isNotBlank() }?.let { parts.add("id=$it") }
    step.inputText?.takeIf { it.isNotBlank() }?.let { parts.add("input=\"$it\"") }
    if (step.x != null && step.y != null) {
        parts.add("(${step.x}, ${step.y})")
    }
    step.direction?.let { parts.add(it.name) }
    return parts.joinToString(" • ")
}
