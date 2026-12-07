package com.yugahashimoto.andpilot.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

enum class RuntimeState {
    NOT_INSTALLED,
    INSTALLING,
    STARTING,
    RUNNING,
    STOPPED,
    ERROR,
}

data class RuntimeStatus(
    val state: RuntimeState,
    val port: Int = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
    val openCodeVersion: String = LocalOpenCodeRuntimeConfig.DEFAULT_OPENCODE_VERSION,
    val authEnabled: Boolean = true,
    val shareDisabled: Boolean = true,
    val lastError: String? = null,
)

object LocalOpenCodeRuntimeConfig {
    const val DEFAULT_PORT: Int = 4098
    const val DEFAULT_HOST: String = "127.0.0.1"
    const val DEFAULT_USERNAME: String = "andpilot"
    const val DEFAULT_OPENCODE_VERSION: String = "1.19.6"
    const val PROOT_LIB_NAME: String = "libopencode_android_proot.so"

    private const val PREFS_NAME = "andpilot_runtime_secrets"
    private const val KEY_BASIC_AUTH_PASSWORD = "opencode_basic_auth_password"

    fun generateOpenCodeJson(mcpScriptPath: String): String {
        val mcpServer = JSONObject().apply {
            put("type", "local")
            put("command", JSONArray().apply {
                put("python3")
                put(mcpScriptPath)
            })
            put("enabled", true)
        }

        val mcp = JSONObject().apply {
            put("andpilot-workflow", mcpServer)
        }

        val root = JSONObject().apply {
            put("\$schema", "https://opencode.ai/config.json")
            put("share", "disabled")
            put("autoupdate", false)
            put("instructions", JSONArray().apply {
                put("andpilot-agent-context.md")
            })
            put("mcp", mcp)
        }
        return root.toString(2)
    }

    fun getOrCreateBasicAuthPassword(context: Context): String {
        val prefs = runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        val existing = prefs.getString(KEY_BASIC_AUTH_PASSWORD, null)
        if (!existing.isNullOrBlank()) {
            return existing
        }

        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        prefs.edit().putString(KEY_BASIC_AUTH_PASSWORD, generated).apply()
        return generated
    }

    fun resolveProotBinary(context: Context): File? {
        val nativeLibDir = context.applicationInfo?.nativeLibraryDir ?: return null
        val candidate = File(nativeLibDir, PROOT_LIB_NAME)
        return candidate.takeIf { it.isFile && it.canExecute() }
    }
}

class LocalOpenCodeService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverProcess: Process? = null
    private var monitorJob: Job? = null

    private val healthClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRuntimeInternal()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundCompat()
                startRuntimeIfNeeded()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopRuntimeInternal()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        ensureNotificationChannel()
        val notification = buildNotification("Local OpenCode runtime is active")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startRuntimeIfNeeded() {
        if (serverProcess?.isAlive == true && _status.value.state == RuntimeState.RUNNING) {
            return
        }

        val prootBinary = LocalOpenCodeRuntimeConfig.resolveProotBinary(applicationContext)
        if (prootBinary == null) {
            _status.value = RuntimeStatus(
                state = RuntimeState.NOT_INSTALLED,
                port = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
                lastError = "PRoot binary (${LocalOpenCodeRuntimeConfig.PROOT_LIB_NAME}) is not bundled in this build.",
            )
            return
        }

        val rootfsDir = File(filesDir, "opencode_rootfs")
        val openCodeBin = File(rootfsDir, "usr/local/bin/opencode")
        if (!rootfsDir.isDirectory || !openCodeBin.isFile) {
            _status.value = RuntimeStatus(
                state = RuntimeState.NOT_INSTALLED,
                port = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
                lastError = "Local OpenCode rootfs is not installed yet.",
            )
            return
        }

        _status.value = RuntimeStatus(
            state = RuntimeState.STARTING,
            port = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
            authEnabled = true,
            shareDisabled = true,
        )

        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            runCatching {
                val workspaceDir = File(filesDir, "opencode_workspace").apply { mkdirs() }
                val mcpScriptFile = prepareRuntimeWorkspaceAssets(workspaceDir)
                val configFile = File(workspaceDir, "opencode.json")
                configFile.writeText(
                    LocalOpenCodeRuntimeConfig.generateOpenCodeJson(mcpScriptFile.absolutePath),
                )

                val password = LocalOpenCodeRuntimeConfig.getOrCreateBasicAuthPassword(applicationContext)
                val port = LocalOpenCodeRuntimeConfig.DEFAULT_PORT

                val pb = ProcessBuilder(
                    prootBinary.absolutePath,
                    "-r", rootfsDir.absolutePath,
                    "-b", "${workspaceDir.absolutePath}:/workspace",
                    "-w", "/workspace",
                    "/usr/local/bin/opencode",
                    "serve",
                    "--hostname", LocalOpenCodeRuntimeConfig.DEFAULT_HOST,
                    "--port", port.toString(),
                ).apply {
                    directory(workspaceDir)
                    redirectErrorStream(true)
                    environment()["OPENCODE_SERVER_USERNAME"] = LocalOpenCodeRuntimeConfig.DEFAULT_USERNAME
                    environment()["OPENCODE_SERVER_PASSWORD"] = password
                    environment()["OPENCODE_CONFIG"] = "/workspace/opencode.json"
                    environment()["HOME"] = "/workspace"
                }

                val process = pb.start()
                serverProcess = process

                val becameHealthy = waitForHealth(port, timeoutMs = 15_000L)
                if (becameHealthy && process.isAlive) {
                    _status.value = RuntimeStatus(
                        state = RuntimeState.RUNNING,
                        port = port,
                        authEnabled = true,
                        shareDisabled = true,
                    )
                    updateNotification("OpenCode running on 127.0.0.1:$port")
                    monitorProcessLoop(process, port)
                } else {
                    val exitCode = if (!process.isAlive) process.exitValue() else -1
                    process.destroy()
                    _status.value = RuntimeStatus(
                        state = RuntimeState.ERROR,
                        port = port,
                        lastError = "OpenCode failed health check (exit=$exitCode)",
                    )
                }
            }.onFailure { error ->
                _status.value = RuntimeStatus(
                    state = RuntimeState.ERROR,
                    port = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
                    lastError = error.message ?: "Failed to start OpenCode runtime",
                )
            }
        }
    }

    private fun prepareRuntimeWorkspaceAssets(workspaceDir: File): File {
        val contextTarget = File(workspaceDir, "andpilot-agent-context.md")
        runCatching {
            assets.open("andpilot-agent-context.md").use { input ->
                contextTarget.outputStream().use { output -> input.copyTo(output) }
            }
        }

        val scriptsDir = File(workspaceDir, "scripts").apply { mkdirs() }
        val mcpTarget = File(scriptsDir, "andpilot-workflow-mcp.py")
        runCatching {
            assets.open("scripts/andpilot-workflow-mcp.py").use { input ->
                mcpTarget.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return mcpTarget
    }

    private suspend fun waitForHealth(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isHealthy(port)) return true
            delay(500L)
        }
        return false
    }

    private suspend fun monitorProcessLoop(process: Process, port: Int) {
        while (serviceScope.isActive && process.isAlive) {
            delay(5_000L)
            if (!isHealthy(port) && !process.isAlive) {
                break
            }
        }
        if (_status.value.state == RuntimeState.RUNNING) {
            _status.value = RuntimeStatus(
                state = RuntimeState.STOPPED,
                port = port,
                lastError = "OpenCode process exited unexpectedly.",
            )
        }
    }

    private fun isHealthy(port: Int): Boolean {
        val request = Request.Builder()
            .url("http://${LocalOpenCodeRuntimeConfig.DEFAULT_HOST}:$port/global/health")
            .get()
            .build()
        return runCatching {
            healthClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        }.getOrDefault(false)
    }

    private fun stopRuntimeInternal() {
        monitorJob?.cancel()
        monitorJob = null
        serverProcess?.let { process ->
            runCatching {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                }
            }
        }
        serverProcess = null
        _status.value = _status.value.copy(
            state = RuntimeState.STOPPED,
            lastError = null,
        )
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AndPilot Local Runtime",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Runs the local on-device OpenCode server for AndPilot."
            }
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AndPilot Runtime")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        private const val CHANNEL_ID = "andpilot_local_runtime"
        private const val NOTIFICATION_ID = 4098
        private const val ACTION_START = "com.yugahashimoto.andpilot.runtime.START"
        private const val ACTION_STOP = "com.yugahashimoto.andpilot.runtime.STOP"

        private val _status = MutableStateFlow(
            RuntimeStatus(state = RuntimeState.STOPPED),
        )
        val status: StateFlow<RuntimeStatus> = _status.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, LocalOpenCodeService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocalOpenCodeService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
