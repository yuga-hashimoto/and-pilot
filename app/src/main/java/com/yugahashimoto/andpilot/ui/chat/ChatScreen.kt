package com.yugahashimoto.andpilot.ui.chat

import android.Manifest
import com.yugahashimoto.andpilot.domain.privacy.PiiScanner
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.yugahashimoto.andpilot.R
import com.yugahashimoto.andpilot.data.ChatMessageEntity
import com.yugahashimoto.andpilot.domain.privacy.ModelPrivacyClassifier
import com.yugahashimoto.andpilot.domain.privacy.PrivacyTier
import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.RiskCategory
import com.yugahashimoto.andpilot.domain.workflow.WorkflowJsonParser
import com.yugahashimoto.andpilot.engine.ExecutionEngineProvider
import com.yugahashimoto.andpilot.runtime.RuntimeState
import com.yugahashimoto.andpilot.ui.approval.WorkflowApprovalSheet
import com.yugahashimoto.andpilot.ui.disclosure.AccessibilityDisclosureDialog
import com.yugahashimoto.andpilot.ui.runtime.OpenCodeStatusSheet
import com.yugahashimoto.andpilot.ui.settings.openAccessibilitySettings
import com.yugahashimoto.andpilot.ui.theme.DangerCrimson
import com.yugahashimoto.andpilot.ui.theme.SuccessEmerald
import com.yugahashimoto.andpilot.ui.theme.WarningAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
) {
    val context = LocalContext.current
    val messages by viewModel.messages.collectAsState()
    val selectedModelId by viewModel.selectedModelId.collectAsState()
    val autonomousModeEnabled by viewModel.autonomousModeEnabled.collectAsState()
    val runtimeStatus by viewModel.runtimeStatus.collectAsState()
    val isSending by viewModel.isSending.collectAsState()
    val attachments by viewModel.pendingAttachments.collectAsState()
    val pendingPiiBlock by viewModel.pendingPiiBlock.collectAsState()
    val reviewingWorkflow by viewModel.reviewingWorkflow.collectAsState()
    val executionBanner by viewModel.executionBanner.collectAsState()
    val needsAccessibilityDisclosure by viewModel.needsAccessibilityDisclosure.collectAsState()
    val isListeningVoice by viewModel.isListeningVoice.collectAsState()
    val partialVoiceText by viewModel.partialVoiceText.collectAsState()

    var inputText by rememberSaveable { mutableStateOf("") }
    var showRuntimeSheet by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val modelPrivacy = remember(selectedModelId) { ModelPrivacyClassifier.classify(selectedModelId) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) viewModel.addAttachmentFromUri(uri)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.addAttachmentFromUri(uri)
    }

    fun combineVoiceText(base: String, spoken: String): String = when {
        spoken.isBlank() -> base
        base.isBlank() -> spoken
        else -> "$base $spoken"
    }

    val startOrStopVoice = {
        val baseInputText = inputText.trimEnd()
        viewModel.toggleVoiceInput(
            onPartial = { partial ->
                inputText = combineVoiceText(baseInputText, partial)
            },
            onFinal = { finalText ->
                inputText = combineVoiceText(baseInputText, finalText)
            },
        )
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startOrStopVoice()
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    // Dialogs & Bottom Sheets
    pendingPiiBlock?.let { blocked ->
        PiiBlockedDialog(
            blocked = blocked,
            onMaskAndSend = {
                inputText = ""
                viewModel.confirmMaskedSend()
            },
            onCancel = { viewModel.dismissPiiDialog() },
        )
    }

    reviewingWorkflow?.let { wf ->
        WorkflowApprovalSheet(
            workflow = wf,
            onDismiss = { viewModel.dismissWorkflowReview() },
            onDryRun = { edited -> viewModel.runWorkflow(edited, dryRun = true) },
            onApproveAndRun = { approved -> viewModel.runWorkflow(approved, dryRun = false) },
            onApproveAndSchedule = { approved -> viewModel.scheduleWorkflow(approved) },
        )
    }

    if (showRuntimeSheet) {
        OpenCodeStatusSheet(
            runtimeStatus = runtimeStatus,
            selectedModelId = selectedModelId,
            onSelectModel = { modelId ->
                viewModel.selectModel(modelId)
                showRuntimeSheet = false
            },
            onStartServer = { viewModel.startLocalServer() },
            onStopServer = { viewModel.stopLocalServer() },
            onDismiss = { showRuntimeSheet = false },
        )
    }

    if (needsAccessibilityDisclosure) {
        AccessibilityDisclosureDialog(
            onAgreeAndOpenSettings = {
                viewModel.markAccessibilityDisclosureAccepted()
                openAccessibilitySettings(context)
            },
            onDecline = { viewModel.dismissAccessibilityDisclosure() },
        )
    }

    val statusDotColor = when (runtimeStatus.state) {
        RuntimeState.RUNNING -> SuccessEmerald
        RuntimeState.STARTING, RuntimeState.INSTALLING -> WarningAmber
        RuntimeState.ERROR -> DangerCrimson
        RuntimeState.STOPPED, RuntimeState.NOT_INSTALLED -> MaterialTheme.colorScheme.outline
    }

    val tierLabel = when (modelPrivacy.tier) {
        PrivacyTier.TIER_A_LOCAL_OR_ZDR -> "Local"
        PrivacyTier.TIER_B_COMMERCIAL_API -> "API"
        PrivacyTier.TIER_C_FREE_OR_TRAINING -> "Free⚠"
    }

    val tierBadgeColor = when (modelPrivacy.tier) {
        PrivacyTier.TIER_A_LOCAL_OR_ZDR -> SuccessEmerald
        PrivacyTier.TIER_B_COMMERCIAL_API -> MaterialTheme.colorScheme.primary
        PrivacyTier.TIER_C_FREE_OR_TRAINING -> WarningAmber
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        modifier = Modifier.clickable { showRuntimeSheet = true },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(statusDotColor),
                        )
                        Text(
                            text = modelPrivacy.displayName.substringAfterLast("/"),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = tierBadgeColor.copy(alpha = 0.2f),
                        ) {
                            Text(
                                text = tierLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = tierBadgeColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                },
                actions = {
                    if (ExecutionEngineProvider.supportsAutonomousMode) {
                        FilterChip(
                            selected = autonomousModeEnabled,
                            onClick = { viewModel.setAutonomousMode(!autonomousModeEnabled) },
                            label = {
                                Text(
                                    text = if (autonomousModeEnabled) {
                                        stringResource(R.string.chat_mode_autonomous)
                                    } else {
                                        stringResource(R.string.chat_mode_script)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            if (!executionBanner.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = executionBanner.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { viewModel.clearExecutionBanner() },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Message list
            if (messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.chat_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.chat_empty_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        ChatMessageBubble(
                            message = message,
                            onReviewWorkflow = { wf -> viewModel.openWorkflowReview(wf) },
                        )
                    }
                    if (isSending) {
                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(4.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = "Thinking…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Persistent Free Model Warning Banner (always shown for Tier C)
            if (modelPrivacy.tier == PrivacyTier.TIER_C_FREE_OR_TRAINING) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.chat_free_model_warning),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { showRuntimeSheet = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.chat_change_model),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            // Pending attachments preview chips
            if (attachments.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(attachments) { index, item ->
                        AssistChip(
                            onClick = { viewModel.removeAttachment(index) },
                            label = {
                                Text(
                                    text = item.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                        )
                    }
                }
            }

            // Listening indicator
            if (isListeningVoice) {
                Text(
                    text = if (partialVoiceText.isNotBlank()) {
                        partialVoiceText
                    } else {
                        stringResource(R.string.chat_voice_listening)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            // Multimodal Input Bar
            Surface(
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = {
                            imagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = stringResource(R.string.chat_attach_image),
                        )
                    }

                    IconButton(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                    ) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = stringResource(R.string.chat_attach_file),
                        )
                    }

                    val micTint by animateColorAsState(
                        targetValue = if (isListeningVoice) DangerCrimson else MaterialTheme.colorScheme.onSurfaceVariant,
                        label = "micTint",
                    )
                    IconButton(
                        onClick = {
                            val hasAudioPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasAudioPerm) {
                                startOrStopVoice()
                            } else {
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (isListeningVoice) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = stringResource(R.string.chat_voice_input),
                            tint = micTint,
                        )
                    }

                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.chat_input_placeholder),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        maxLines = 4,
                        modifier = Modifier.weight(1f),
                    )

                    IconButton(
                        onClick = {
                            val toSend = inputText
                            if (toSend.isNotBlank() || attachments.isNotEmpty()) {
                                val privacyTier = ModelPrivacyClassifier.classify(selectedModelId).tier
                                val willBlock = privacyTier == PrivacyTier.TIER_C_FREE_OR_TRAINING && (
                                    PiiScanner.scan(toSend).hasFindings ||
                                        attachments.any { att ->
                                            !att.textContent.isNullOrEmpty() &&
                                                PiiScanner.scan(att.textContent).hasFindings
                                        }
                                    )
                                if (!willBlock) {
                                    inputText = ""
                                }
                                viewModel.submitMessage(toSend)
                            }
                        },
                        enabled = !isSending && (inputText.isNotBlank() || attachments.isNotEmpty()),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.chat_send),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessageEntity,
    onReviewWorkflow: (AutomationWorkflow) -> Unit,
) {
    val isUser = message.role == "user"
    val isSystem = message.role == "system"
    val extractedWorkflow = remember(message.workflowJson) {
        message.workflowJson?.let { WorkflowJsonParser.parse(it).getOrNull() }
    }

    val displayText = remember(message.content, extractedWorkflow) {
        if (extractedWorkflow != null) {
            message.content.replace(Regex("""```(?:json|JSON)[\s\S]*?```"""), "").trim()
                .ifBlank { extractedWorkflow.description }
        } else {
            message.content
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = when {
            isUser -> Alignment.End
            isSystem -> Alignment.CenterHorizontally
            else -> Alignment.Start
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = when {
                isUser -> MaterialTheme.colorScheme.primaryContainer
                isSystem -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier.fillMaxWidth(if (isSystem) 0.95f else 0.88f),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!message.attachmentNames.isNullOrBlank()) {
                    Text(
                        text = "📎 ${message.attachmentNames}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (extractedWorkflow != null) {
            WorkflowPreviewCard(
                workflow = extractedWorkflow,
                onReviewClick = { onReviewWorkflow(extractedWorkflow) },
            )
        }
    }
}

@Composable
private fun WorkflowPreviewCard(
    workflow: AutomationWorkflow,
    onReviewClick: () -> Unit,
) {
    val maxRisk = remember(workflow.steps) {
        workflow.steps.maxByOrNull { riskSeverity(it.risk) }?.risk ?: RiskCategory.LOW
    }
    val riskColor = when (maxRisk) {
        RiskCategory.MONEY, RiskCategory.SECURITY, RiskCategory.DELETE, RiskCategory.SEND -> DangerCrimson
        RiskCategory.CHANGE -> WarningAmber
        RiskCategory.LOW -> SuccessEmerald
    }

    Card(
        modifier = Modifier.fillMaxWidth(0.92f),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = workflow.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = riskColor.copy(alpha = 0.2f),
                ) {
                    Text(
                        text = maxRisk.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = riskColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.chat_workflow_steps_count, workflow.steps.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Button(
                onClick = onReviewClick,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayCircleOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(text = stringResource(R.string.chat_workflow_review_run))
            }
        }
    }
}

@Composable
private fun PiiBlockedDialog(
    blocked: PendingPiiBlock,
    onMaskAndSend: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        icon = {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = DangerCrimson,
            )
        },
        title = { Text(text = stringResource(R.string.pii_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.pii_dialog_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
                blocked.scanResult.findings.forEach { finding ->
                    Text(
                        text = "• ${finding.type.name}: ${finding.matchedPreview}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onMaskAndSend) {
                Text(text = stringResource(R.string.pii_dialog_mask_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(text = stringResource(R.string.pii_dialog_cancel))
            }
        },
    )
}

private fun riskSeverity(risk: RiskCategory): Int = when (risk) {
    RiskCategory.LOW -> 0
    RiskCategory.CHANGE -> 1
    RiskCategory.SEND -> 2
    RiskCategory.DELETE -> 3
    RiskCategory.SECURITY -> 4
    RiskCategory.MONEY -> 5
}
