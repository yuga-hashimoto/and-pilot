package com.yugahashimoto.andpilot.schedule

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.yugahashimoto.andpilot.data.AndPilotDatabase
import com.yugahashimoto.andpilot.data.ScheduleEntity
import com.yugahashimoto.andpilot.domain.workflow.AutomationWorkflow
import com.yugahashimoto.andpilot.domain.workflow.TriggerType
import com.yugahashimoto.andpilot.domain.workflow.WorkflowJsonParser
import kotlinx.coroutines.flow.Flow
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.TimeUnit

class ScheduleManager(context: Context) {

    private val appContext = context.applicationContext
    private val dao = AndPilotDatabase.getInstance(appContext).dao()
    private val workManager = WorkManager.getInstance(appContext)

    fun observeSchedules(): Flow<List<ScheduleEntity>> = dao.observeSchedules()

    suspend fun registerApprovedWorkflow(
        workflow: AutomationWorkflow,
        intervalMinutes: Long = workflow.trigger.intervalMinutes ?: DEFAULT_INTERVAL_MINUTES,
        hourOfDay: Int? = workflow.trigger.hourOfDay,
        minuteOfHour: Int? = workflow.trigger.minute,
    ): Result<ScheduleEntity> {
        val guardResult = ScheduleGuard.validate(workflow)
        if (guardResult is ScheduleGuardResult.Rejected) {
            return Result.failure(IllegalStateException(guardResult.message))
        }

        val scheduleId = "sched-${UUID.randomUUID().toString().take(8)}"
        val scheduleType = when (workflow.trigger.type) {
            TriggerType.DAILY -> TYPE_DAILY
            TriggerType.INTERVAL -> TYPE_PERIODIC
            TriggerType.MANUAL -> if (hourOfDay != null && minuteOfHour != null) TYPE_DAILY else TYPE_PERIODIC
        }
        val effectiveInterval = intervalMinutes.coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES)
        val nextRunAt = computeNextRunEpochMs(scheduleType, effectiveInterval, hourOfDay, minuteOfHour)

        val entity = ScheduleEntity(
            id = scheduleId,
            workflowId = workflow.id,
            workflowName = workflow.name,
            workflowJson = WorkflowJsonParser.encode(workflow),
            approvalHash = workflow.approvedHash,
            scheduleType = scheduleType,
            intervalMinutes = effectiveInterval,
            hourOfDay = hourOfDay,
            minuteOfHour = minuteOfHour,
            enabled = true,
            nextRunAtEpochMs = nextRunAt,
        )

        dao.upsertSchedule(entity)
        enqueueWorkForSchedule(entity)
        return Result.success(entity)
    }

    suspend fun setScheduleEnabled(scheduleId: String, enabled: Boolean) {
        val schedule = dao.getScheduleById(scheduleId) ?: return
        dao.updateScheduleEnabled(scheduleId, enabled)
        if (enabled) {
            enqueueWorkForSchedule(schedule.copy(enabled = true))
        } else {
            cancelWork(scheduleId)
        }
    }

    suspend fun deleteSchedule(scheduleId: String) {
        cancelWork(scheduleId)
        dao.deleteSchedule(scheduleId)
    }

    fun triggerImmediateRun(scheduleId: String) {
        val data = Data.Builder()
            .putString(ScheduleWorker.KEY_SCHEDULE_ID, scheduleId)
            .putBoolean(ScheduleWorker.KEY_MANUAL_RUN, true)
            .build()
        val request = OneTimeWorkRequestBuilder<ScheduleWorker>()
            .setInputData(data)
            .addTag(workTag(scheduleId))
            .build()
        workManager.enqueueUniqueWork(
            immediateWorkName(scheduleId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    suspend fun rescheduleAllEnabled() {
        val enabled = dao.getEnabledSchedules()
        enabled.forEach { schedule ->
            if (!ScheduleGuard.needsReapproval(schedule.workflowJson, schedule.approvalHash)) {
                enqueueWorkForSchedule(schedule)
            }
        }
    }

    fun enqueueWorkForSchedule(schedule: ScheduleEntity) {
        val data = Data.Builder()
            .putString(ScheduleWorker.KEY_SCHEDULE_ID, schedule.id)
            .build()

        when (schedule.scheduleType) {
            TYPE_ONE_TIME -> {
                val delayMs = ((schedule.nextRunAtEpochMs ?: System.currentTimeMillis()) - System.currentTimeMillis())
                    .coerceAtLeast(0L)
                val request = OneTimeWorkRequestBuilder<ScheduleWorker>()
                    .setInputData(data)
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .addTag(workTag(schedule.id))
                    .build()
                workManager.enqueueUniqueWork(
                    uniqueWorkName(schedule.id),
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            }
            TYPE_DAILY -> {
                val delayMs = computeInitialDelayToTime(
                    hour = schedule.hourOfDay ?: 9,
                    minute = schedule.minuteOfHour ?: 0,
                )
                val request = PeriodicWorkRequestBuilder<ScheduleWorker>(24L, TimeUnit.HOURS)
                    .setInputData(data)
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .addTag(workTag(schedule.id))
                    .build()
                workManager.enqueueUniquePeriodicWork(
                    uniqueWorkName(schedule.id),
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            }
            else -> {
                val minutes = schedule.intervalMinutes.coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES)
                val request = PeriodicWorkRequestBuilder<ScheduleWorker>(minutes, TimeUnit.MINUTES)
                    .setInputData(data)
                    .addTag(workTag(schedule.id))
                    .build()
                workManager.enqueueUniquePeriodicWork(
                    uniqueWorkName(schedule.id),
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            }
        }
    }

    fun cancelWork(scheduleId: String) {
        workManager.cancelUniqueWork(uniqueWorkName(scheduleId))
        workManager.cancelUniqueWork(immediateWorkName(scheduleId))
        workManager.cancelAllWorkByTag(workTag(scheduleId))
    }

    private fun computeNextRunEpochMs(
        scheduleType: String,
        intervalMinutes: Long,
        hourOfDay: Int?,
        minuteOfHour: Int?,
    ): Long {
        val now = System.currentTimeMillis()
        return when (scheduleType) {
            TYPE_DAILY -> now + computeInitialDelayToTime(hourOfDay ?: 9, minuteOfHour ?: 0)
            else -> now + TimeUnit.MINUTES.toMillis(intervalMinutes)
        }
    }

    private fun computeInitialDelayToTime(hour: Int, minute: Int): Long {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (target.timeInMillis <= now.timeInMillis) {
            target.add(Calendar.DAY_OF_YEAR, 1)
        }
        return (target.timeInMillis - now.timeInMillis).coerceAtLeast(0L)
    }

    companion object {
        const val TYPE_ONE_TIME = "ONE_TIME"
        const val TYPE_PERIODIC = "PERIODIC"
        const val TYPE_DAILY = "DAILY"

        const val DEFAULT_INTERVAL_MINUTES = 60L
        const val MIN_PERIODIC_INTERVAL_MINUTES = 15L

        private fun uniqueWorkName(scheduleId: String) = "andpilot_schedule_$scheduleId"
        private fun immediateWorkName(scheduleId: String) = "andpilot_schedule_now_$scheduleId"
        private fun workTag(scheduleId: String) = "andpilot_sched_tag_$scheduleId"
    }
}
