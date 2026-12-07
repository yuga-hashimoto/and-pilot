package com.yugahashimoto.andpilot.accessibility

import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection

data class UiNodeSnapshot(
    val index: Int,
    val text: String?,
    val contentDescription: String?,
    val viewId: String?,
    val className: String?,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val isPassword: Boolean,
    val boundsCenterX: Int,
    val boundsCenterY: Int,
)

data class ScreenSnapshot(
    val packageName: String?,
    val isSecureWindow: Boolean,
    val nodes: List<UiNodeSnapshot>,
    val hasMoreAbove: Boolean = false,
    val hasMoreBelow: Boolean = false,
    val screenWidthPx: Int = 1080,
    val screenHeightPx: Int = 2400,
)

object UrlSchemeValidator {
    private val ALLOWED_SCHEMES = setOf("http", "https")

    fun isAllowedWebUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return false
        val schemeSeparator = trimmed.indexOf("://")
        if (schemeSeparator <= 0) return false
        val scheme = trimmed.substring(0, schemeSeparator).lowercase()
        if (scheme !in ALLOWED_SCHEMES) return false
        val afterScheme = trimmed.substring(schemeSeparator + 3)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfter('@').substringBefore(':')
        return host.isNotBlank()
    }
}

interface DeviceController {
    suspend fun getCurrentScreen(): ScreenSnapshot
    suspend fun openApp(packageName: String): Boolean
    suspend fun openUrl(url: String): Boolean
    suspend fun tap(x: Int, y: Int): Boolean
    suspend fun inputText(nodeIndex: Int, text: String): Boolean
    suspend fun scroll(direction: ScrollDirection): Boolean
    suspend fun pressBack(): Boolean
    suspend fun pressHome(): Boolean
    fun isAccessibilityEnabled(): Boolean
}

object TreeCompressor {
    fun compress(snapshot: ScreenSnapshot): String {
        val lines = mutableListOf<String>()
        if (!snapshot.packageName.isNullOrBlank()) {
            lines += "package=${snapshot.packageName}"
        }
        if (snapshot.isSecureWindow) {
            lines += "[SECURE_WINDOW]"
        }
        if (snapshot.hasMoreAbove) {
            lines += "more-above"
        }

        for (node in snapshot.nodes) {
            val shortClass = node.className
                ?.substringAfterLast('.')
                ?.ifBlank { "View" }
                ?: "View"
            val label = when {
                node.isPassword -> "***"
                !node.text.isNullOrBlank() -> node.text.replace("\n", " ").trim()
                !node.contentDescription.isNullOrBlank() -> node.contentDescription.replace("\n", " ").trim()
                else -> ""
            }
            val flags = buildList {
                if (node.clickable) add("clickable")
                if (node.editable) add("editable")
                if (node.scrollable) add("scrollable")
                if (node.isPassword) add("password")
            }
            val sb = StringBuilder()
            sb.append("[${node.index}] $shortClass")
            if (label.isNotEmpty()) {
                sb.append(" \"$label\"")
            }
            if (!node.viewId.isNullOrBlank()) {
                val shortId = node.viewId.substringAfterLast('/')
                sb.append(" id=$shortId")
            }
            if (flags.isNotEmpty()) {
                sb.append(" ${flags.joinToString(" ")}")
            }
            sb.append(" (${node.boundsCenterX},${node.boundsCenterY})")
            lines += sb.toString()
        }

        if (snapshot.hasMoreBelow) {
            lines += "more-below"
        }
        return lines.joinToString("\n")
    }
}
