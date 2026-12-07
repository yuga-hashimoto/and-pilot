package com.yugahashimoto.andpilot.engine

import com.yugahashimoto.andpilot.accessibility.DeviceController
import com.yugahashimoto.andpilot.runtime.OpenCodeApiClient

/**
 * Google Play distribution flavor engine provider.
 * Strictly supports deterministic, user-approved scripts only.
 * Autonomous exploration loops and screenshot uploads are intentionally excluded from this source set.
 */
object ExecutionEngineProvider {
    val supportsAutonomousMode: Boolean = false

    fun modeLabel(): String = "Approved Scripts Only (Google Play)"

    suspend fun runAutonomousIfSupported(
        goal: String,
        modelId: String,
        controller: DeviceController,
        apiClient: OpenCodeApiClient,
        customBlockedPackages: Set<String> = emptySet(),
        stopSignal: () -> Boolean = { false },
        onStepLog: (String) -> Unit = {},
    ): Result<String> {
        return Result.failure(
            UnsupportedOperationException("Autonomous mode is disabled in Google Play flavor"),
        )
    }
}
