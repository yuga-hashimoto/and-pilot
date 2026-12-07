package com.yugahashimoto.andpilot.ui.chat

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yugahashimoto.andpilot.accessibility.AndPilotAccessibilityService
import com.yugahashimoto.andpilot.accessibility.DeterministicScriptRunner
import com.yugahashimoto.andpilot.accessibility.StepExecutionEvent
import com.yugahashimoto.andpilot.data.AndPilotDatabase
import com.yugahashimoto.andpilot.data.AppPreferences
import com.yugahashimoto.andpilot.data.ChatMessageEntity
import com.yugahashimoto.andpilot.data.ExecutionLogEntity
import com.yugahashimoto.andpilot.data.SavedWorkflowEntity
import com.yugahashimoto.andpilot.domain.privacy.ModelPrivacyClassifier
import com.yugahashimoto.andpilot.domain.privacy.PiiFinding
import com.yugahashimoto.andpilot.domain.privacy.PiiScanResult
import com.yugahashimoto.andpilot.domain.privacy.PiiScanner
import com.yugahashimoto.andpilot.domain.privacy.PrivacyTier
import java.io.ByteArrayOutputStream
import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.WorkflowApprovalHash
import com.yugahashimoto.andpilot.domain.workflow.WorkflowJsonParser
import com.yugahashimoto.andpilot.engine.ExecutionEngineProvider
import com.yugahashimoto.andpilot.runtime.ChatAttachment
import com.yugahashimoto.andpilot.runtime.LocalOpenCodeRuntimeConfig
import com.yugahashimoto.andpilot.runtime.LocalOpenCodeService
import com.yugahashimoto.andpilot.runtime.OpenCodeApiClient
import com.yugahashimoto.andpilot.runtime.RuntimeStatus
import com.yugahashimoto.andpilot.schedule.ScheduleManager
import com.yugahashimoto.andpilot.voice.VoiceInputManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PendingPiiBlock(
    val originalText: String,
    val scanResult: PiiScanResult,
    val maskedAttachments: List<ChatAttachment> = emptyList(),
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val dao = AndPilotDatabase.getInstance(appContext).dao()
    val preferences = AppPreferences(appContext)
    private val scheduleManager = ScheduleManager(appContext)
    private val voiceInputManager = VoiceInputManager(appContext)

    val messages: StateFlow<List<ChatMessageEntity>> = dao.observeMessages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val selectedModelId: StateFlow<String> = preferences.selectedModelIdFlow
    val autonomousModeEnabled: StateFlow<Boolean> = preferences.autonomousModeEnabledFlow
    val runtimeStatus: StateFlow<RuntimeStatus> = LocalOpenCodeService.status

    val isListeningVoice: StateFlow<Boolean> = voiceInputManager.isListening
    val partialVoiceText: StateFlow<String> = voiceInputManager.partialText

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<ChatAttachment>> = _pendingAttachments.asStateFlow()

    private val _pendingPiiBlock = MutableStateFlow<PendingPiiBlock?>(null)
    val pendingPiiBlock: StateFlow<PendingPiiBlock?> = _pendingPiiBlock.asStateFlow()

    private val _reviewingWorkflow = MutableStateFlow<AutomationWorkflow?>(null)
    val reviewingWorkflow: StateFlow<AutomationWorkflow?> = _reviewingWorkflow.asStateFlow()

    private val _executionBanner = MutableStateFlow<String?>(null)
    val executionBanner: StateFlow<String?> = _executionBanner.asStateFlow()

    private val _needsAccessibilityDisclosure = MutableStateFlow(false)
    val needsAccessibilityDisclosure: StateFlow<Boolean> = _needsAccessibilityDisclosure.asStateFlow()

    fun selectModel(modelId: String) {
        preferences.selectedModelId = modelId
    }

    fun setAutonomousMode(enabled: Boolean) {
        preferences.autonomousModeEnabled = enabled
    }

    fun startLocalServer() {
        LocalOpenCodeService.start(appContext)
    }

    fun stopLocalServer() {
        LocalOpenCodeService.stop(appContext)
    }

    fun addAttachmentFromUri(uri: Uri) {
        viewModelScope.launch {
            val attachment = withContext(Dispatchers.IO) { readAttachment(uri) } ?: return@launch
            _pendingAttachments.value = _pendingAttachments.value + attachment
        }
    }

    fun removeAttachment(index: Int) {
        val current = _pendingAttachments.value
        if (index in current.indices) {
            _pendingAttachments.value = current.toMutableList().also { it.removeAt(index) }
        }
    }

    fun toggleVoiceInput(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
    ) {
        if (voiceInputManager.isListening.value) {
            voiceInputManager.stopListening()
        } else {
            voiceInputManager.startListening(
                onPartialResult = onPartial,
                onFinalResult = onFinal,
                onError = { err -> _executionBanner.value = err },
            )
        }
    }

    fun submitMessage(rawText: String, bypassPiiCheck: Boolean = false) {
        val trimmed = rawText.trim()
        val attachments = _pendingAttachments.value
        if (trimmed.isEmpty() && attachments.isEmpty()) return
        if (_isSending.value) return

        val currentModel = selectedModelId.value
        val privacyInfo = ModelPrivacyClassifier.classify(currentModel)
        if (!bypassPiiCheck && privacyInfo.tier == PrivacyTier.TIER_C_FREE_OR_TRAINING) {
            val bodyScan = if (trimmed.isNotEmpty()) {
                PiiScanner.scan(trimmed)
            } else {
                PiiScanResult(findings = emptyList(), redactedText = trimmed)
            }
            val allFindings = mutableListOf<PiiFinding>()
            allFindings += bodyScan.findings

            val maskedAttachments = attachments.map { attachment ->
                val text = attachment.textContent
                if (!text.isNullOrEmpty()) {
                    val attScan = PiiScanner.scan(text)
                    if (attScan.hasFindings) {
                        allFindings += attScan.findings
                        attachment.copy(textContent = attScan.redactedText)
                    } else {
                        attachment
                    }
                } else {
                    attachment
                }
            }

            if (allFindings.isNotEmpty()) {
                _pendingPiiBlock.value = PendingPiiBlock(
                    originalText = trimmed,
                    scanResult = PiiScanResult(
                        findings = allFindings,
                        redactedText = bodyScan.redactedText,
                    ),
                    maskedAttachments = maskedAttachments,
                )
                return
            }
        }

        _pendingPiiBlock.value = null
        _pendingAttachments.value = emptyList()
        _isSending.value = true

        viewModelScope.launch {
            try {
                dao.insertMessage(
                    ChatMessageEntity(
                        role = "user",
                        content = trimmed.ifEmpty { "(Attached ${attachments.size} file(s))" },
                        attachmentNames = attachments.takeIf { it.isNotEmpty() }
                            ?.joinToString(", ") { it.name },
                        modelId = currentModel,
                    ),
                )

                val password = LocalOpenCodeRuntimeConfig.getOrCreateBasicAuthPassword(appContext)
                val client = OpenCodeApiClient(password = password)

                if (ExecutionEngineProvider.supportsAutonomousMode && autonomousModeEnabled.value) {
                    val service = AndPilotAccessibilityService.instance.value
                    if (service == null) {
                        _needsAccessibilityDisclosure.value = true
                        val guidance = "自律モードを実行するには、Android のユーザー補助（Accessibility）サービスで AndPilot を有効にしてください。"
                        _executionBanner.value = guidance
                        dao.insertMessage(
                            ChatMessageEntity(
                                role = "system",
                                content = guidance,
                                modelId = currentModel,
                            ),
                        )
                        return@launch
                    }

                    val stepLogs = mutableListOf<String>()
                    AndPilotAccessibilityService.clearEmergencyStop()
                    service.showExecutionOverlay("自律実行中: ${trimmed.take(24)}")

                    val autonomousResult = try {
                        ExecutionEngineProvider.runAutonomousIfSupported(
                            goal = trimmed,
                            modelId = currentModel,
                            controller = service,
                            apiClient = client,
                            customBlockedPackages = preferences.customBlockedPackages,
                            stopSignal = { AndPilotAccessibilityService.emergencyStopRequested },
                            onStepLog = { log ->
                                stepLogs += log
                                _executionBanner.value = log
                                service.updateExecutionOverlay(log)
                            },
                        )
                    } finally {
                        service.hideExecutionOverlay()
                    }

                    if (stepLogs.isNotEmpty()) {
                        dao.insertMessage(
                            ChatMessageEntity(
                                role = "system",
                                content = stepLogs.joinToString("\n"),
                                modelId = currentModel,
                            ),
                        )
                    }

                    val finalMessage = autonomousResult.fold(
                        onSuccess = { summary -> summary },
                        onFailure = { err -> err.message ?: "自律実行に失敗しました。" },
                    )
                    _executionBanner.value = finalMessage
                    dao.insertMessage(
                        ChatMessageEntity(
                            role = if (autonomousResult.isSuccess) "assistant" else "system",
                            content = finalMessage,
                            modelId = currentModel,
                        ),
                    )
                    return@launch
                }

                val response = client.sendPrompt(
                    prompt = trimmed,
                    modelId = currentModel,
                    attachments = attachments,
                )

                val firstWorkflow = response.extractedWorkflows.firstOrNull()
                val encodedWorkflow = firstWorkflow?.let { WorkflowJsonParser.encode(it) }

                dao.insertMessage(
                    ChatMessageEntity(
                        role = "assistant",
                        content = response.text,
                        workflowJson = encodedWorkflow,
                        modelId = currentModel,
                    ),
                )
            } catch (e: Exception) {
                dao.insertMessage(
                    ChatMessageEntity(
                        role = "system",
                        content = "Failed to send prompt: ${e.message ?: "Unknown error"}",
                    ),
                )
            } finally {
                _isSending.value = false
            }
        }
    }

    fun confirmMaskedSend() {
        val blocked = _pendingPiiBlock.value ?: return
        _pendingPiiBlock.value = null
        _pendingAttachments.value = blocked.maskedAttachments
        submitMessage(blocked.scanResult.redactedText, bypassPiiCheck = true)
    }

    fun dismissPiiDialog() {
        _pendingPiiBlock.value = null
    }

    fun openWorkflowReview(workflow: AutomationWorkflow) {
        _reviewingWorkflow.value = workflow
    }

    fun dismissWorkflowReview() {
        _reviewingWorkflow.value = null
    }

    fun dismissAccessibilityDisclosure() {
        _needsAccessibilityDisclosure.value = false
    }

    fun markAccessibilityDisclosureAccepted() {
        preferences.hasAcceptedAccessibilityDisclosure = true
        _needsAccessibilityDisclosure.value = false
    }

    fun clearExecutionBanner() {
        _executionBanner.value = null
    }

    fun runWorkflow(workflow: AutomationWorkflow, dryRun: Boolean) {
        _reviewingWorkflow.value = null
        val service = AndPilotAccessibilityService.currentInstance()

        if (!dryRun && service == null) {
            _needsAccessibilityDisclosure.value = true
            return
        }

        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val executableWorkflow = if (dryRun && !WorkflowApprovalHash.isApproved(workflow)) {
                WorkflowApprovalHash.approve(workflow)
            } else {
                workflow
            }
            val totalSteps = executableWorkflow.steps.count { it.enabled }

            if (!dryRun) {
                dao.upsertWorkflow(
                    SavedWorkflowEntity(
                        id = executableWorkflow.id,
                        name = executableWorkflow.name,
                        description = executableWorkflow.description,
                        workflowJson = WorkflowJsonParser.encode(executableWorkflow),
                        approvalHash = executableWorkflow.approvedHash,
                        approvedAtEpochMs = startedAt,
                        updatedAtEpochMs = startedAt,
                    ),
                )
            }

            if (dryRun && service == null) {
                val preview = "Dry run simulated (${totalSteps} steps ready): ${executableWorkflow.name}"
                _executionBanner.value = preview
                dao.insertLog(
                    ExecutionLogEntity(
                        workflowId = executableWorkflow.id,
                        workflowName = executableWorkflow.name,
                        triggerSource = "DRY_RUN",
                        status = "SUCCESS",
                        summary = preview,
                        stepsCompleted = totalSteps,
                        totalSteps = totalSteps,
                        startedAtEpochMs = startedAt,
                        finishedAtEpochMs = System.currentTimeMillis(),
                    ),
                )
                dao.insertMessage(ChatMessageEntity(role = "system", content = preview))
                return@launch
            }

            val connectedService = service ?: return@launch
            AndPilotAccessibilityService.clearEmergencyStop()
            if (!dryRun) {
                connectedService.showExecutionOverlay("Running: ${executableWorkflow.name}")
            }

            var completedSteps = 0
            var blocked = false
            val result = try {
                val runner = DeterministicScriptRunner(
                    controller = connectedService,
                    customBlockedPackages = preferences.customBlockedPackages,
                    stopSignal = { AndPilotAccessibilityService.emergencyStopRequested },
                )
                runner.runApprovedWorkflow(executableWorkflow, dryRun = dryRun) { event ->
                    when (event) {
                        is StepExecutionEvent.StepStarted -> {
                            val msg = "${executableWorkflow.name} (${event.stepIndex + 1}/${event.total}): ${event.step.label}"
                            _executionBanner.value = msg
                            if (!dryRun) connectedService.updateExecutionOverlay(msg)
                        }
                        is StepExecutionEvent.StepSucceeded -> {
                            completedSteps = event.stepIndex + 1
                        }
                        is StepExecutionEvent.Blocked -> {
                            blocked = true
                            _executionBanner.value = event.reason
                        }
                        is StepExecutionEvent.HumanHandoffRequired -> {
                            blocked = true
                            _executionBanner.value = event.reason
                        }
                        is StepExecutionEvent.Failed -> {
                            _executionBanner.value = event.reason
                        }
                        is StepExecutionEvent.Completed -> {
                            completedSteps = event.executedSteps
                            _executionBanner.value = if (dryRun) {
                                "Dry run passed (${event.executedSteps} steps)."
                            } else {
                                "Workflow completed (${event.executedSteps} steps)."
                            }
                        }
                    }
                }
            } finally {
                if (!dryRun) connectedService.hideExecutionOverlay()
            }

            val status = when {
                result.isSuccess -> "SUCCESS"
                blocked -> "BLOCKED"
                else -> "FAILED"
            }
            val summary = result.fold(
                onSuccess = { count ->
                    if (dryRun) {
                        "Dry run passed ($count/$totalSteps steps)."
                    } else {
                        "Workflow '${executableWorkflow.name}' completed ($count/$totalSteps steps)."
                    }
                },
                onFailure = { err -> err.message ?: "Execution failed" },
            )

            dao.insertLog(
                ExecutionLogEntity(
                    workflowId = executableWorkflow.id,
                    workflowName = executableWorkflow.name,
                    triggerSource = if (dryRun) "DRY_RUN" else "MANUAL",
                    status = status,
                    summary = summary,
                    stepsCompleted = completedSteps,
                    totalSteps = totalSteps,
                    startedAtEpochMs = startedAt,
                    finishedAtEpochMs = System.currentTimeMillis(),
                ),
            )
            dao.insertMessage(ChatMessageEntity(role = "system", content = summary))
        }
    }

    fun scheduleWorkflow(workflow: AutomationWorkflow) {
        _reviewingWorkflow.value = null
        viewModelScope.launch {
            val result = scheduleManager.registerApprovedWorkflow(workflow)
            val message = result.fold(
                onSuccess = { sched ->
                    "Scheduled '${sched.workflowName}' (${sched.scheduleType})."
                },
                onFailure = { err ->
                    "Could not schedule workflow: ${err.message}"
                },
            )
            _executionBanner.value = message
            dao.insertMessage(ChatMessageEntity(role = "system", content = message))
        }
    }

    private fun readAttachment(uri: Uri): ChatAttachment? {
        val resolver = appContext.contentResolver
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val displayName = resolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIdx >= 0) cursor.getString(nameIdx) else null
        } ?: uri.lastPathSegment ?: "attachment"

        var truncated = false
        val bytes = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(ATTACHMENT_BUFFER_BYTES)
                var totalRead = 0
                val maxReadLimit = MAX_ATTACHMENT_BYTES + 1
                while (totalRead < maxReadLimit) {
                    val toRead = minOf(buffer.size, maxReadLimit - totalRead)
                    val read = input.read(buffer, 0, toRead)
                    if (read <= 0) break
                    if (totalRead + read > MAX_ATTACHMENT_BYTES) {
                        val allowed = MAX_ATTACHMENT_BYTES - totalRead
                        if (allowed > 0) {
                            out.write(buffer, 0, allowed)
                        }
                        truncated = true
                        break
                    }
                    out.write(buffer, 0, read)
                    totalRead += read
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return null

        if (truncated) {
            _executionBanner.value = "添付ファイル「$displayName」は上限（2MB）を超えたため先頭 2MB のみ読み込みました。"
        }

        return if (mimeType.startsWith("text/") || mimeType == "application/json") {
            ChatAttachment(
                name = displayName,
                mimeType = mimeType,
                textContent = bytes.toString(Charsets.UTF_8),
            )
        } else {
            ChatAttachment(
                name = displayName,
                mimeType = mimeType,
                base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP),
            )
        }
    }

    override fun onCleared() {
        voiceInputManager.destroy()
        super.onCleared()
    }

    companion object {
        private const val MAX_ATTACHMENT_BYTES = 2 * 1024 * 1024 // 2 MB cap
        private const val ATTACHMENT_BUFFER_BYTES = 8 * 1024 // 8 KB streaming buffer
    }
}
