package com.yugahashimoto.andpilot.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AndPilotDao {

    // --- Chat Messages ---

    @Query("SELECT * FROM chat_messages ORDER BY createdAtEpochMs ASC, id ASC")
    fun observeMessages(): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clearMessages()

    // --- Saved Workflows ---

    @Query("SELECT * FROM saved_workflows ORDER BY updatedAtEpochMs DESC")
    fun observeWorkflows(): Flow<List<SavedWorkflowEntity>>

    @Query("SELECT * FROM saved_workflows WHERE id = :id LIMIT 1")
    suspend fun getWorkflowById(id: String): SavedWorkflowEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflow(workflow: SavedWorkflowEntity)

    @Query("DELETE FROM saved_workflows WHERE id = :id")
    suspend fun deleteWorkflow(id: String)

    // --- Schedules ---

    @Query("SELECT * FROM schedules ORDER BY createdAtEpochMs DESC")
    fun observeSchedules(): Flow<List<ScheduleEntity>>

    @Query("SELECT * FROM schedules ORDER BY createdAtEpochMs DESC")
    suspend fun getAllSchedules(): List<ScheduleEntity>

    @Query("SELECT * FROM schedules WHERE enabled = 1 ORDER BY createdAtEpochMs DESC")
    suspend fun getEnabledSchedules(): List<ScheduleEntity>

    @Query("SELECT * FROM schedules WHERE id = :id LIMIT 1")
    suspend fun getScheduleById(id: String): ScheduleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSchedule(schedule: ScheduleEntity)

    @Query("UPDATE schedules SET enabled = :enabled WHERE id = :id")
    suspend fun updateScheduleEnabled(id: String, enabled: Boolean)

    @Query(
        "UPDATE schedules SET lastRunAtEpochMs = :lastRunAtEpochMs, lastRunStatus = :lastRunStatus, nextRunAtEpochMs = :nextRunAtEpochMs WHERE id = :id",
    )
    suspend fun updateScheduleRunStatus(
        id: String,
        lastRunAtEpochMs: Long,
        lastRunStatus: String,
        nextRunAtEpochMs: Long?,
    )

    @Query("UPDATE schedules SET workflowJson = :workflowJson, approvalHash = :approvalHash WHERE id = :id")
    suspend fun updateScheduleApproval(id: String, workflowJson: String, approvalHash: String?)

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun deleteSchedule(id: String)

    // --- Execution Logs ---

    @Query("SELECT * FROM execution_logs ORDER BY startedAtEpochMs DESC, id DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 50): Flow<List<ExecutionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ExecutionLogEntity): Long

    @Query("DELETE FROM execution_logs")
    suspend fun clearLogs()
}
