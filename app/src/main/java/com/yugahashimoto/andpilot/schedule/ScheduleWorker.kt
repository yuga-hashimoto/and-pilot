package com.yugahashimoto.andpilot.schedule

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.yugahashimoto.andpilot.accessibility.AndPilotAccessibilityService
import com.yugahashimoto.andpilot.accessibility.DeterministicScriptRunner
import com.yugahashimoto.andpilot.accessibility.StepExecutionEvent
import com.yugahashimoto.andpilot.data.AndPilotDatabase
import com.yugahashimoto.andpilot.data.AppPreferences
import com.yugahashimoto.andpilot.data.ExecutionLogEntity
import com.yugahashimoto.andpilot.data.ScheduleEntity
import java.util.Calendar

class ScheduleWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val scheduleId = inputData.getString(KEY_SCHEDULE_ID) ?: return Result.failure()
        val isManualRun = inputData.getBoolean(KEY_MANUAL_RUN, false)
        val dao = AndPilotDatabase.getInstance(applicationContext).dao()
        val preferences = AppPreferences(applicationContext)
        val schedule = dao.getScheduleById(scheduleId) ?: return Result.failure()
        if (!isManualRun && !schedule.enabled) {
            return Result.success()
        }
        val startedAt = System.currentTimeMillis()

        val guardResult = ScheduleGuard.validateJson(
            workflowJson = schedule.workflowJson,
            storedApprovalHash = schedule.approvalHash,
        )
        if (guardResult is ScheduleGuardResult.Rejected) {
            dao.insertLog(
                ExecutionLogEntity(
                    workflowId = schedule.workflowId,
                    workflowName = schedule.workflowName,
                    scheduleId = schedule.id,
                    triggerSource = "SCHEDULE",
                    status = "BLOCKED",
                    summary = guardResult.message,
                    startedAtEpochMs = startedAt,
                    finishedAtEpochMs = System.currentTimeMillis(),
                ),
            )
            dao.updateScheduleRunStatus(
                id = schedule.id,
                lastRunAtEpochMs = System.currentTimeMillis(),
                lastRunStatus = "BLOCKED",
                nextRunAtEpochMs = schedule.nextRunAtEpochMs,
            )
            return Result.failure()
        }

        val workflow = (guardResult as ScheduleGuardResult.Allowed).workflow
        val totalEnabledSteps = workflow.steps.count { it.enabled }
        val service = AndPilotAccessibilityService.currentInstance()
        if (service == null) {
            val summary = "Accessibility service is not connected; scheduled workflow skipped."
            dao.insertLog(
                ExecutionLogEntity(
                    workflowId = workflow.id,
                    workflowName = workflow.name,
                    scheduleId = schedule.id,
                    triggerSource = "SCHEDULE",
                    status = "FAILED",
                    summary = summary,
                    stepsCompleted = 0,
                    totalSteps = totalEnabledSteps,
                    startedAtEpochMs = startedAt,
                    finishedAtEpochMs = System.currentTimeMillis(),
                ),
            )
            dao.updateScheduleRunStatus(
                id = schedule.id,
                lastRunAtEpochMs = System.currentTimeMillis(),
                lastRunStatus = "FAILED",
                nextRunAtEpochMs = schedule.nextRunAtEpochMs,
            )
            return Result.failure()
        }

        AndPilotAccessibilityService.clearEmergencyStop()
        service.showExecutionOverlay("Scheduled: ${workflow.name}")

        var stepsCompleted = 0
        var lastDetail = "Completed"
        var blocked = false

        val runResult = try {
            val runner = DeterministicScriptRunner(
                controller = service,
                customBlockedPackages = preferences.customBlockedPackages,
                stopSignal = { AndPilotAccessibilityService.emergencyStopRequested },
            )
            runner.runApprovedWorkflow(workflow, dryRun = false) { event ->
                when (event) {
                    is StepExecutionEvent.StepStarted -> {
                        service.updateExecutionOverlay(
                            "${workflow.name} (${event.stepIndex + 1}/${event.total}): ${event.step.label}",
                        )
                    }
                    is StepExecutionEvent.StepSucceeded -> {
                        stepsCompleted = event.stepIndex + 1
                    }
                    is StepExecutionEvent.Blocked -> {
                        blocked = true
                        lastDetail = event.reason
                    }
                    is StepExecutionEvent.HumanHandoffRequired -> {
                        blocked = true
                        lastDetail = event.reason
                    }
                    is StepExecutionEvent.Failed -> {
                        lastDetail = event.reason
                    }
                    is StepExecutionEvent.Completed -> {
                        stepsCompleted = event.executedSteps
                        lastDetail = "Completed ${event.executedSteps} steps."
                    }
                }
            }
        } finally {
            service.hideExecutionOverlay()
        }

        val status = when {
            runResult.isSuccess -> "SUCCESS"
            blocked -> "BLOCKED"
            else -> "FAILED"
        }
        val summary = runResult.fold(
            onSuccess = { count -> "Completed $count/$totalEnabledSteps steps." },
            onFailure = { err -> err.message ?: lastDetail },
        )
        val finishedAt = System.currentTimeMillis()
        val nextRunAt = computeNextRunAtEpochMs(schedule, finishedAt)

        dao.insertLog(
            ExecutionLogEntity(
                workflowId = workflow.id,
                workflowName = workflow.name,
                scheduleId = schedule.id,
                triggerSource = "SCHEDULE",
                status = status,
                summary = summary,
                stepsCompleted = stepsCompleted,
                totalSteps = totalEnabledSteps,
                startedAtEpochMs = startedAt,
                finishedAtEpochMs = finishedAt,
            ),
        )
        dao.updateScheduleRunStatus(
            id = schedule.id,
            lastRunAtEpochMs = finishedAt,
            lastRunStatus = status,
            nextRunAtEpochMs = nextRunAt,
        )

        return if (runResult.isSuccess) Result.success() else Result.failure()
    }

    private fun computeNextRunAtEpochMs(schedule: ScheduleEntity, nowEpochMs: Long): Long? {
        if (!schedule.enabled) return null
        return when (schedule.scheduleType) {
            ScheduleManager.TYPE_ONE_TIME -> null
            ScheduleManager.TYPE_DAILY -> {
                val now = Calendar.getInstance().apply { timeInMillis = nowEpochMs }
                val target = Calendar.getInstance().apply {
                    timeInMillis = nowEpochMs
                    set(Calendar.HOUR_OF_DAY, (schedule.hourOfDay ?: 9).coerceIn(0, 23))
                    set(Calendar.MINUTE, (schedule.minuteOfHour ?: 0).coerceIn(0, 59))
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (target.timeInMillis <= now.timeInMillis) {
                    target.add(Calendar.DAY_OF_YEAR, 1)
                }
                target.timeInMillis
            }
            else -> {
                val minutes = schedule.intervalMinutes.coerceAtLeast(ScheduleManager.MIN_PERIODIC_INTERVAL_MINUTES)
                nowEpochMs + minutes * 60_000L
            }
        }
    }

    companion object {
        const val KEY_SCHEDULE_ID = "schedule_id"
        const val KEY_MANUAL_RUN = "manual_run"
    }
}
