package com.yugahashimoto.andpilot.data

import android.content.Context
import android.content.SharedPreferences
import com.yugahashimoto.andpilot.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _hasAcceptedPrivacyConsent = MutableStateFlow(
        prefs.getBoolean(KEY_PRIVACY_CONSENT, false),
    )
    val hasAcceptedPrivacyConsentFlow: StateFlow<Boolean> = _hasAcceptedPrivacyConsent.asStateFlow()

    private val _hasAcceptedAccessibilityDisclosure = MutableStateFlow(
        prefs.getBoolean(KEY_ACCESSIBILITY_DISCLOSURE, false),
    )
    val hasAcceptedAccessibilityDisclosureFlow: StateFlow<Boolean> =
        _hasAcceptedAccessibilityDisclosure.asStateFlow()

    private val _selectedModelId = MutableStateFlow(
        prefs.getString(KEY_SELECTED_MODEL_ID, DEFAULT_MODEL_ID) ?: DEFAULT_MODEL_ID,
    )
    val selectedModelIdFlow: StateFlow<String> = _selectedModelId.asStateFlow()

    private val _autonomousModeEnabled = MutableStateFlow(
        if (BuildConfig.ALLOW_AUTONOMOUS_AGENT) {
            prefs.getBoolean(KEY_AUTONOMOUS_MODE_ENABLED, false)
        } else {
            false
        },
    )
    val autonomousModeEnabledFlow: StateFlow<Boolean> = _autonomousModeEnabled.asStateFlow()

    private val _customBlockedPackages = MutableStateFlow(
        prefs.getStringSet(KEY_CUSTOM_BLOCKED_PACKAGES, emptySet())?.toSet() ?: emptySet(),
    )
    val customBlockedPackagesFlow: StateFlow<Set<String>> = _customBlockedPackages.asStateFlow()

    var hasAcceptedPrivacyConsent: Boolean
        get() = _hasAcceptedPrivacyConsent.value
        set(value) {
            prefs.edit().putBoolean(KEY_PRIVACY_CONSENT, value).apply()
            _hasAcceptedPrivacyConsent.value = value
        }

    var hasAcceptedAccessibilityDisclosure: Boolean
        get() = _hasAcceptedAccessibilityDisclosure.value
        set(value) {
            prefs.edit().putBoolean(KEY_ACCESSIBILITY_DISCLOSURE, value).apply()
            _hasAcceptedAccessibilityDisclosure.value = value
        }

    var selectedModelId: String
        get() = _selectedModelId.value
        set(value) {
            val normalized = value.trim().ifEmpty { DEFAULT_MODEL_ID }
            prefs.edit().putString(KEY_SELECTED_MODEL_ID, normalized).apply()
            _selectedModelId.value = normalized
        }

    var autonomousModeEnabled: Boolean
        get() = if (BuildConfig.ALLOW_AUTONOMOUS_AGENT) _autonomousModeEnabled.value else false
        set(value) {
            val effective = BuildConfig.ALLOW_AUTONOMOUS_AGENT && value
            prefs.edit().putBoolean(KEY_AUTONOMOUS_MODE_ENABLED, effective).apply()
            _autonomousModeEnabled.value = effective
        }

    var customBlockedPackages: Set<String>
        get() = _customBlockedPackages.value
        set(value) {
            val cleaned = value.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            prefs.edit().putStringSet(KEY_CUSTOM_BLOCKED_PACKAGES, cleaned).apply()
            _customBlockedPackages.value = cleaned
        }

    fun addCustomBlockedPackage(packageName: String) {
        val cleaned = packageName.trim()
        if (cleaned.isNotEmpty()) {
            customBlockedPackages = customBlockedPackages + cleaned
        }
    }

    fun removeCustomBlockedPackage(packageName: String) {
        customBlockedPackages = customBlockedPackages - packageName
    }

    companion object {
        const val PREFS_NAME = "andpilot_preferences"
        const val DEFAULT_MODEL_ID = "opencode/big-pickle"

        private const val KEY_PRIVACY_CONSENT = "has_accepted_privacy_consent"
        private const val KEY_ACCESSIBILITY_DISCLOSURE = "has_accepted_accessibility_disclosure"
        private const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        private const val KEY_AUTONOMOUS_MODE_ENABLED = "autonomous_mode_enabled"
        private const val KEY_CUSTOM_BLOCKED_PACKAGES = "custom_blocked_packages"
    }
}
