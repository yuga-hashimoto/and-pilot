package com.yugahashimoto.andpilot.ui.runtime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yugahashimoto.andpilot.R
import com.yugahashimoto.andpilot.domain.privacy.ModelPrivacyClassifier
import com.yugahashimoto.andpilot.domain.privacy.ModelPrivacyInfo
import com.yugahashimoto.andpilot.domain.privacy.PrivacyTier
import com.yugahashimoto.andpilot.runtime.RuntimeState
import com.yugahashimoto.andpilot.runtime.RuntimeStatus
import com.yugahashimoto.andpilot.ui.theme.DangerCrimson
import com.yugahashimoto.andpilot.ui.theme.SuccessEmerald
import com.yugahashimoto.andpilot.ui.theme.WarningAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenCodeStatusSheet(
    runtimeStatus: RuntimeStatus,
    selectedModelId: String,
    onSelectModel: (String) -> Unit,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val models = ModelPrivacyClassifier.defaultCatalog()
    val statusColor = when (runtimeStatus.state) {
        RuntimeState.RUNNING -> SuccessEmerald
        RuntimeState.STARTING, RuntimeState.INSTALLING -> WarningAmber
        RuntimeState.ERROR -> DangerCrimson
        RuntimeState.STOPPED, RuntimeState.NOT_INSTALLED -> MaterialTheme.colorScheme.outline
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Column {
                    Text(
                        text = stringResource(R.string.runtime_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "${runtimeStatus.state.name} • 127.0.0.1:${runtimeStatus.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (runtimeStatus.authEnabled) {
                    SecurityBadge(
                        icon = Icons.Default.Lock,
                        label = stringResource(R.string.runtime_basic_auth_badge),
                    )
                }
                if (runtimeStatus.shareDisabled) {
                    SecurityBadge(
                        icon = Icons.Default.Shield,
                        label = stringResource(R.string.runtime_share_disabled_badge),
                    )
                }
            }

            if (runtimeStatus.state == RuntimeState.INSTALLING &&
                (runtimeStatus.installProgress != null || !runtimeStatus.installStage.isNullOrBlank())
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val progress = runtimeStatus.installProgress
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (!runtimeStatus.installStage.isNullOrBlank()) {
                        Text(
                            text = runtimeStatus.installStage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!runtimeStatus.lastError.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        text = runtimeStatus.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                    )
                }
            }

            val isActiveOrInstalling = runtimeStatus.state == RuntimeState.RUNNING ||
                runtimeStatus.state == RuntimeState.STARTING ||
                runtimeStatus.state == RuntimeState.INSTALLING

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onStartServer,
                    enabled = !isActiveOrInstalling,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(text = stringResource(R.string.runtime_start_server))
                }
                OutlinedButton(
                    onClick = onStopServer,
                    enabled = isActiveOrInstalling,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(text = stringResource(R.string.runtime_stop_server))
                }
            }

            Text(
                text = stringResource(R.string.runtime_model_list_title),
                style = MaterialTheme.typography.titleMedium,
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(models, key = { it.modelId }) { model ->
                    ModelRowItem(
                        model = model,
                        selected = model.modelId == selectedModelId,
                        onClick = { onSelectModel(model.modelId) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SecurityBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun ModelRowItem(
    model: ModelPrivacyInfo,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tierBadge = when (model.tier) {
        PrivacyTier.TIER_A_LOCAL_OR_ZDR -> "Local"
        PrivacyTier.TIER_B_COMMERCIAL_API -> "API"
        PrivacyTier.TIER_C_FREE_OR_TRAINING -> "Free⚠"
    }
    val tierColor = when (model.tier) {
        PrivacyTier.TIER_A_LOCAL_OR_ZDR -> SuccessEmerald
        PrivacyTier.TIER_B_COMMERCIAL_API -> MaterialTheme.colorScheme.primary
        PrivacyTier.TIER_C_FREE_OR_TRAINING -> WarningAmber
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
                color = tierColor.copy(alpha = 0.2f),
            ) {
                Text(
                    text = tierBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = tierColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
