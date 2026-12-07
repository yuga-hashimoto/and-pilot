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
import android.util.Log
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
import okhttp3.Credentials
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
    val installProgress: Float? = null,
    val installStage: String? = null,
)

object LocalOpenCodeRuntimeConfig {
    const val DEFAULT_PORT: Int = 4098
    const val DEFAULT_HOST: String = "127.0.0.1"
    const val DEFAULT_USERNAME: String = "andpilot"
    const val DEFAULT_OPENCODE_VERSION: String = "1.19.6"
    const val PROOT_LIB_NAME: String = "libopencode_android_proot.so"

    private const val PREFS_NAME = "andpilot_runtime_secrets"
    private const val KEY_BASIC_AUTH_PASSWORD = "opencode_basic_auth_password"

    @Volatile
    private var ephemeralFallbackPassword: String? = null

    fun generateOpenCodeJson(mcpScriptPath: String): String {
        val mcpServer = JSONObject().apply {
            put("type", "local")
            put("command", JSONArray().apply {
                put("/bin/sh")
                put("-c")
                put("if command -v python3 >/dev/null 2>&1; then exec python3 \"\$1\"; else echo 'python3 not available in rootfs' >&2; exit 0; fi")
                put("andpilot-mcp")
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

    private fun generateRandomPassword(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun getOrCreateBasicAuthPassword(context: Context): String {
        val encryptedPrefs = runCatching {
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
        }.getOrNull()

        if (encryptedPrefs == null) {
            return ephemeralFallbackPassword ?: synchronized(this) {
                ephemeralFallbackPassword ?: generateRandomPassword().also {
                    ephemeralFallbackPassword = it
                }
            }
        }

        val existing = encryptedPrefs.getString(KEY_BASIC_AUTH_PASSWORD, null)
        if (!existing.isNullOrBlank()) {
            return existing
        }

        val generated = generateRandomPassword()
        encryptedPrefs.edit().putString(KEY_BASIC_AUTH_PASSWORD, generated).apply()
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
    private var logDrainJob: Job? = null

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
        val currentState = _status.value.state
        if (serverProcess?.isAlive == true && currentState == RuntimeState.RUNNING) {
            return
        }
        if (monitorJob?.isActive == true && (currentState == RuntimeState.INSTALLING || currentState == RuntimeState.STARTING)) {
            return
        }

        val prootBinary = LocalOpenCodeRuntimeConfig.resolveProotBinary(applicationContext)
        val nativeLibraryDir = applicationInfo?.nativeLibraryDir?.let(::File)
        if (prootBinary == null || nativeLibraryDir == null || !nativeLibraryDir.isDirectory) {
            _status.value = RuntimeStatus(
                state = RuntimeState.NOT_INSTALLED,
                port = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
                lastError = "PRoot binary (${LocalOpenCodeRuntimeConfig.PROOT_LIB_NAME}) is not bundled in this build.",
            )
            return
        }

        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            val runtimeDir = File(filesDir, "opencode_runtime")
            val installer = LocalRuntimeInstaller()
            val manifest = runCatching {
                RuntimeManifestParser.loadFromAssets(applicationContext)
            }.getOrNull()
            val port = manifest?.port ?: LocalOpenCodeRuntimeConfig.DEFAULT_PORT
            val openCodeVersion = manifest?.openCodeVersion ?: LocalOpenCodeRuntimeConfig.DEFAULT_OPENCODE_VERSION

            runCatching {
                val alreadyInstalled = if (manifest != null) {
                    installer.isInstalled(runtimeDir, manifest)
                } else {
                    installer.isInstalled(runtimeDir)
                }
                val rootfsDir = if (!alreadyInstalled) {
                    val resolvedManifest = manifest
                        ?: RuntimeManifestParser.loadFromAssets(applicationContext)
                    val abi = RuntimeManifestParser.selectSupportedAbi(Build.SUPPORTED_ABIS)

                    _status.value = RuntimeStatus(
                        state = RuntimeState.INSTALLING,
                        port = port,
                        openCodeVersion = resolvedManifest.openCodeVersion,
                        authEnabled = true,
                        shareDisabled = true,
                        installProgress = 0f,
                        installStage = "Preparing runtime installation",
                    )
                    updateNotification("Installing local OpenCode runtime...")

                    val installResult = installer.install(
                        manifest = resolvedManifest,
                        abi = abi,
                        runtimeDir = runtimeDir,
                    ) { stage, progress ->
                        val clamped = progress.coerceIn(0f, 1f)
                        _status.value = RuntimeStatus(
                            state = RuntimeState.INSTALLING,
                            port = port,
                            openCodeVersion = resolvedManifest.openCodeVersion,
                            authEnabled = true,
                            shareDisabled = true,
                            installProgress = clamped,
                            installStage = stage,
                        )
                        val percent = (clamped * 100).toInt()
                        updateNotification("$stage ($percent%)")
                    }
                    installResult.getOrThrow()
                } else {
                    LocalRuntimeInstaller.rootfsDir(runtimeDir)
                }

                _status.value = RuntimeStatus(
                    state = RuntimeState.STARTING,
                    port = port,
                    openCodeVersion = openCodeVersion,
                    authEnabled = true,
                    shareDisabled = true,
                )
                updateNotification("Starting local OpenCode runtime...")

                val workspaceDir = File(filesDir, "opencode_workspace").apply { mkdirs() }
                val prootTmpDir = File(runtimeDir, "proot-tmp").apply { mkdirs() }
                val mcpScriptFile = prepareRuntimeWorkspaceAssets(workspaceDir)
                val configFile = File(workspaceDir, "opencode.json")
                configFile.writeText(
                    LocalOpenCodeRuntimeConfig.generateOpenCodeJson("/workspace/scripts/${mcpScriptFile.name}"),
                )

                val password = LocalOpenCodeRuntimeConfig.getOrCreateBasicAuthPassword(applicationContext)
                val command = LocalRuntimeInstaller.buildProotCommand(
                    prootBinary = prootBinary,
                    rootfsDir = rootfsDir,
                    workspaceDir = workspaceDir,
                    port = port,
                    hostname = LocalOpenCodeRuntimeConfig.DEFAULT_HOST,
                )
                val prootEnv = LocalRuntimeInstaller.buildProotEnvironment(
                    nativeLibraryDir = nativeLibraryDir,
                    prootTmpDir = prootTmpDir,
                    username = LocalOpenCodeRuntimeConfig.DEFAULT_USERNAME,
                    password = password,
                    openCodeConfigPath = "/workspace/opencode.json",
                    homeDir = "/workspace",
                )

                val pb = ProcessBuilder(command).apply {
                    directory(workspaceDir)
                    redirectErrorStream(true)
                    environment().putAll(prootEnv)
                }

                val process = pb.start()
                serverProcess = process

                logDrainJob?.cancel()
                logDrainJob = serviceScope.launch(Dispatchers.IO) {
                    runCatching {
                        process.inputStream.bufferedReader().use { reader ->
                            reader.forEachLine { line ->
                                runCatching { Log.d(TAG, line) }
                            }
                        }
                    }
                }

                val becameHealthy = waitForHealth(port, password, timeoutMs = 15_000L)
                if (becameHealthy && process.isAlive) {
                    _status.value = RuntimeStatus(
                        state = RuntimeState.RUNNING,
                        port = port,
                        openCodeVersion = openCodeVersion,
                        authEnabled = true,
                        shareDisabled = true,
                    )
                    updateNotification("OpenCode running on 127.0.0.1:$port")
                    monitorProcessLoop(process, port, password)
                } else {
                    val exitCode = if (!process.isAlive) process.exitValue() else -1
                    process.destroy()
                    _status.value = RuntimeStatus(
                        state = RuntimeState.ERROR,
                        port = port,
                        openCodeVersion = openCodeVersion,
                        lastError = "OpenCode failed health check (exit=$exitCode)",
                    )
                }
            }.onFailure { error ->
                _status.value = RuntimeStatus(
                    state = RuntimeState.ERROR,
                    port = port,
                    openCodeVersion = openCodeVersion,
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

    private suspend fun waitForHealth(port: Int, password: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isHealthy(port, password)) return true
            delay(500L)
        }
        return false
    }

    private suspend fun monitorProcessLoop(process: Process, port: Int, password: String) {
        while (serviceScope.isActive && process.isAlive) {
            delay(5_000L)
            if (!isHealthy(port, password) && !process.isAlive) {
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

    private fun isHealthy(port: Int, password: String): Boolean {
        val requestBuilder = Request.Builder()
            .url("http://${LocalOpenCodeRuntimeConfig.DEFAULT_HOST}:$port/global/health")
            .get()
        if (password.isNotBlank()) {
            requestBuilder.header(
                "Authorization",
                Credentials.basic(LocalOpenCodeRuntimeConfig.DEFAULT_USERNAME, password),
            )
        }
        return runCatching {
            healthClient.newCall(requestBuilder.build()).execute().use { response ->
                response.isSuccessful
            }
        }.getOrDefault(false)
    }

    private fun stopRuntimeInternal() {
        monitorJob?.cancel()
        monitorJob = null
        logDrainJob?.cancel()
        logDrainJob = null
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
            installProgress = null,
            installStage = null,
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
        private const val TAG = "LocalOpenCodeService"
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
