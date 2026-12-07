package com.yugahashimoto.andpilot.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val role: String, // "user" | "assistant" | "system"
    val content: String,
    val workflowJson: String? = null,
    val attachmentNames: String? = null,
    val modelId: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "saved_workflows")
data class SavedWorkflowEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val description: String = "",
    val workflowJson: String,
    val approvalHash: String? = null,
    val approvedAtEpochMs: Long? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey
    val id: String,
    val workflowId: String,
    val workflowName: String,
    val workflowJson: String,
    val approvalHash: String? = null,
    val scheduleType: String, // "ONE_TIME" | "PERIODIC" | "DAILY"
    val intervalMinutes: Long = 60L,
    val hourOfDay: Int? = null,
    val minuteOfHour: Int? = null,
    val enabled: Boolean = true,
    val nextRunAtEpochMs: Long? = null,
    val lastRunAtEpochMs: Long? = null,
    val lastRunStatus: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "execution_logs")
data class ExecutionLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val workflowId: String,
    val workflowName: String,
    val scheduleId: String? = null,
    val triggerSource: String, // "MANUAL" | "DRY_RUN" | "SCHEDULE"
    val status: String, // "SUCCESS" | "FAILED" | "BLOCKED" | "CANCELLED"
    val summary: String,
    val stepsCompleted: Int = 0,
    val totalSteps: Int = 0,
    val startedAtEpochMs: Long = System.currentTimeMillis(),
    val finishedAtEpochMs: Long? = null,
)
