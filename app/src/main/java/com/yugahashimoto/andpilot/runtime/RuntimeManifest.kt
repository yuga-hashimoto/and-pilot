package com.yugahashimoto.andpilot.runtime

import android.content.Context
import org.json.JSONObject

data class RuntimeArchitectureArtifacts(
    val abi: String,
    val alpineUrl: String,
    val alpineSha256: String,
    val alpineSizeBytes: Long? = null,
    val openCodeUrl: String,
    val openCodeSha256: String,
    val openCodeSizeBytes: Long? = null,
)

data class RuntimeManifest(
    val schemaVersion: Int,
    val runtimeVersion: String,
    val openCodeVersion: String,
    val alpineVersion: String,
    val port: Int,
    val architectures: Map<String, RuntimeArchitectureArtifacts>,
) {
    fun resolveForAbi(abi: String): RuntimeArchitectureArtifacts {
        return architectures[abi]
            ?: throw IllegalArgumentException(
                "Unsupported ABI '$abi'. Supported ABIs: ${architectures.keys.sorted().joinToString()}",
            )
    }
}

object RuntimeManifestParser {
    const val DEFAULT_ASSET_PATH: String = "local-runtime-manifest.json"
    val SUPPORTED_ABIS: Set<String> = setOf("arm64-v8a", "x86_64")

    fun loadFromAssets(
        context: Context,
        assetPath: String = DEFAULT_ASSET_PATH,
    ): RuntimeManifest {
        val raw = context.assets.open(assetPath).bufferedReader().use { it.readText() }
        return parse(raw)
    }

    fun selectSupportedAbi(deviceAbis: Array<String>): String {
        return deviceAbis.firstOrNull { it in SUPPORTED_ABIS }
            ?: throw IllegalArgumentException(
                "No supported ABI found in device ABIs: ${deviceAbis.joinToString()}",
            )
    }

    fun parse(jsonText: String): RuntimeManifest {
        val root = JSONObject(jsonText)
        val schemaVersion = root.optInt("schemaVersion", -1)
        require(schemaVersion >= 1) { "Invalid or missing schemaVersion" }

        val runtimeVersion = root.requireNonBlankString("runtimeVersion")
        val openCodeVersion = root.requireNonBlankString("openCodeVersion")
        val alpineVersion = root.requireNonBlankString("alpineVersion")
        val port = root.optInt("port", LocalOpenCodeRuntimeConfig.DEFAULT_PORT)
        require(port in 1..65535) { "Invalid port: $port" }

        val archObject = root.optJSONObject("architectures")
            ?: throw IllegalArgumentException("Missing 'architectures' object in runtime manifest")

        val architectures = linkedMapOf<String, RuntimeArchitectureArtifacts>()
        val keys = archObject.keys()
        while (keys.hasNext()) {
            val abi = keys.next()
            val entry = archObject.getJSONObject(abi)
            architectures[abi] = RuntimeArchitectureArtifacts(
                abi = abi,
                alpineUrl = entry.requireNonBlankString("alpineUrl"),
                alpineSha256 = entry.requireSha256("alpineSha256"),
                alpineSizeBytes = entry.optNullablePositiveLong("alpineSizeBytes", "alpineSize"),
                openCodeUrl = entry.requireNonBlankString("openCodeUrl"),
                openCodeSha256 = entry.requireSha256("openCodeSha256"),
                openCodeSizeBytes = entry.optNullablePositiveLong("openCodeSizeBytes", "openCodeSize"),
            )
        }

        require(architectures.isNotEmpty()) { "Runtime manifest defines no architectures" }

        return RuntimeManifest(
            schemaVersion = schemaVersion,
            runtimeVersion = runtimeVersion,
            openCodeVersion = openCodeVersion,
            alpineVersion = alpineVersion,
            port = port,
            architectures = architectures,
        )
    }

    private fun JSONObject.requireNonBlankString(key: String): String {
        val value = optString(key, "").trim()
        require(value.isNotEmpty()) { "Missing or blank '$key' in runtime manifest" }
        return value
    }

    private fun JSONObject.requireSha256(key: String): String {
        val value = requireNonBlankString(key).lowercase()
        require(SHA256_REGEX.matches(value)) { "Invalid SHA-256 format for '$key': $value" }
        return value
    }

    private fun JSONObject.optNullablePositiveLong(vararg keys: String): Long? {
        for (key in keys) {
            if (has(key) && !isNull(key)) {
                val value = getLong(key)
                require(value > 0L) { "Expected positive size for '$key', got $value" }
                return value
            }
        }
        return null
    }

    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
}
