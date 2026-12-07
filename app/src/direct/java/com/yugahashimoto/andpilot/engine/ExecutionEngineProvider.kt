package com.yugahashimoto.andpilot.engine

/**
 * Direct distribution flavor engine provider.
 * Supports both deterministic user-approved scripts and the direct-only autonomous agent loop.
 */
object ExecutionEngineProvider {
    val supportsAutonomousMode: Boolean = true

    fun modeLabel(): String = "Scripts + Autonomous Agent (Direct)"
}
