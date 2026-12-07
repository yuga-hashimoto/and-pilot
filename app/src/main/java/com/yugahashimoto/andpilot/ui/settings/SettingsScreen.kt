package com.yugahashimoto.andpilot.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yugahashimoto.andpilot.R
import com.yugahashimoto.andpilot.accessibility.AndPilotAccessibilityService
import com.yugahashimoto.andpilot.data.AppPreferences
import com.yugahashimoto.andpilot.domain.privacy.ModelPrivacyClassifier
import com.yugahashimoto.andpilot.domain.privacy.PrivacyTier
import com.yugahashimoto.andpilot.domain.privacy.SensitiveAppGuard
import com.yugahashimoto.andpilot.ui.disclosure.AccessibilityDisclosureDialog
import com.yugahashimoto.andpilot.ui.theme.SuccessEmerald
import com.yugahashimoto.andpilot.ui.theme.WarningAmber

private const val PRIVACY_POLICY_URL = "https://github.com/yuga-hashimoto/and-pilot/blob/main/PRIVACY.md"
private const val TERMS_OF_USE_URL = "https://github.com/yuga-hashimoto/and-pilot/blob/main/TERMS.md"
private const val OPENROUTER_PRIVACY_URL = "https://openrouter.ai/settings/privacy"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferences,
) {
    val context = LocalContext.current
    val selectedModelId by preferences.selectedModelIdFlow.collectAsState()
    val customBlocked by preferences.customBlockedPackagesFlow.collectAsState()
    val accessibilityInstance by AndPilotAccessibilityService.instance.collectAsState()
    val accessibilityConnected = accessibilityInstance != null
    var showDisclosureDialog by remember { mutableStateOf(false) }

    val models = remember { ModelPrivacyClassifier.defaultCatalog() }
    val allBlockedPackages = remember(customBlocked) {
        (SensitiveAppGuard.defaultBlockedPackages + customBlocked).sorted()
    }

    if (showDisclosureDialog) {
        AccessibilityDisclosureDialog(
            onAgreeAndOpenSettings = {
                preferences.hasAcceptedAccessibilityDisclosure = true
                showDisclosureDialog = false
                openAccessibilitySettings(context)
            },
            onDecline = {
                showDisclosureDialog = false
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.settings_title)) },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Accessibility Permission Card
            item {
                SectionHeader(title = stringResource(R.string.settings_accessibility_section))
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (accessibilityConnected) {
                                openAccessibilitySettings(context)
                            } else {
                                // Always go through Prominent Disclosure before enabling
                                showDisclosureDialog = true
                            }
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = if (accessibilityConnected) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = if (accessibilityConnected) {
                                Icons.Default.CheckCircle
                            } else {
                                Icons.Default.AccessibilityNew
                            },
                            contentDescription = null,
                            tint = if (accessibilityConnected) SuccessEmerald else WarningAmber,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.accessibility_service_label),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = if (accessibilityConnected) {
                                    stringResource(R.string.settings_accessibility_enabled)
                                } else {
                                    stringResource(R.string.settings_accessibility_disabled)
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            // Model Selection
            item {
                SectionHeader(title = stringResource(R.string.settings_model_section))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        models.forEach { model ->
                            val tierLabel = when (model.tier) {
                                PrivacyTier.TIER_A_LOCAL_OR_ZDR -> "Local"
                                PrivacyTier.TIER_B_COMMERCIAL_API -> "API"
                                PrivacyTier.TIER_C_FREE_OR_TRAINING -> "Free⚠"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { preferences.selectedModelId = model.modelId }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selectedModelId == model.modelId,
                                    onClick = { preferences.selectedModelId = model.modelId },
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 6.dp),
                                ) {
                                    Text(
                                        text = model.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = model.modelId,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = if (model.tier == PrivacyTier.TIER_C_FREE_OR_TRAINING) {
                                        WarningAmber.copy(alpha = 0.2f)
                                    } else {
                                        MaterialTheme.colorScheme.primaryContainer
                                    },
                                ) {
                                    Text(
                                        text = tierLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // OpenRouter Privacy Guide
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { openExternalUrl(context, OPENROUTER_PRIVACY_URL) },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Default.SmartToy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.settings_openrouter_guide_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.settings_openrouter_guide_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Sensitive App Blocklist
            item {
                SectionHeader(title = stringResource(R.string.settings_blocked_apps_section))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "${allBlockedPackages.size} protected packages",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        allBlockedPackages.take(12).forEach { pkg ->
                            Text(
                                text = "• $pkg",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (allBlockedPackages.size > 12) {
                            Text(
                                text = "+${allBlockedPackages.size - 12} more",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            // Legal links
            item {
                SectionHeader(title = stringResource(R.string.settings_legal_section))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column {
                        LegalLinkRow(
                            label = stringResource(R.string.settings_privacy_policy),
                            onClick = { openExternalUrl(context, PRIVACY_POLICY_URL) },
                        )
                        LegalLinkRow(
                            label = stringResource(R.string.settings_terms_of_use),
                            onClick = { openExternalUrl(context, TERMS_OF_USE_URL) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun LegalLinkRow(
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openExternalUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
