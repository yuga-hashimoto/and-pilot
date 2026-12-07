package com.yugahashimoto.andpilot.engine

/**
 * Google Play distribution flavor engine provider.
 * Strictly supports deterministic, user-approved scripts only.
 * Autonomous exploration loops and screenshot uploads are intentionally excluded from this source set.
 */
object ExecutionEngineProvider {
    val supportsAutonomousMode: Boolean = false

    fun modeLabel(): String = "Approved Scripts Only (Google Play)"
}
