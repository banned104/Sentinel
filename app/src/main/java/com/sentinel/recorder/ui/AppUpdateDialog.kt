package com.sentinel.recorder.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.BuildConfig
import com.sentinel.recorder.R
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelPalette
import com.sentinel.recorder.update.AppUpdateManager
import com.sentinel.recorder.update.AppUpdateState
import com.sentinel.recorder.update.DEFAULT_GITHUB_REPO
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppUpdateDialog(
    updateState: AppUpdateState,
    canInstallApk: () -> Boolean,
    onDismiss: () -> Unit,
    onRetryCheck: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onSkipVersion: () -> Unit,
    onInstallApk: (File) -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    onOpenUrlInBrowser: (String) -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val patina = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val installPermissionGranted = canInstallApk()
    var needsInstallPermissionNotice by remember(updateState, installPermissionGranted) {
        mutableStateOf(false)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            ProvideAppLocale {
                val titleText = when (updateState) {
                    is AppUpdateState.Checking,
                    is AppUpdateState.Idle -> stringResource(R.string.update_checking)
                    is AppUpdateState.UpToDate -> stringResource(R.string.settings_check_update_btn)
                    is AppUpdateState.Available,
                    is AppUpdateState.Downloading,
                    is AppUpdateState.Verifying,
                    is AppUpdateState.ReadyToInstall -> stringResource(R.string.update_found_title)
                    is AppUpdateState.Error -> stringResource(R.string.update_failed_title)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val iconVector = when (updateState) {
                        is AppUpdateState.Error -> SentinelIcons.AlertTriangle
                        is AppUpdateState.UpToDate,
                        is AppUpdateState.ReadyToInstall -> SentinelIcons.Check
                        else -> SentinelIcons.Refresh
                    }
                    val iconTint = when (updateState) {
                        is AppUpdateState.Error -> SentinelPalette.Vermilion
                        is AppUpdateState.UpToDate,
                        is AppUpdateState.ReadyToInstall -> patina
                        else -> MaterialTheme.colorScheme.primary
                    }
                    androidx.compose.material3.Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        text = {
            ProvideAppLocale {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                when (updateState) {
                    is AppUpdateState.Idle,
                    is AppUpdateState.Checking -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.4.dp,
                            )
                            Text(
                                text = stringResource(R.string.update_checking),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    is AppUpdateState.UpToDate -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = patina.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, patina.copy(alpha = 0.35f)),
                        ) {
                            Text(
                                text = stringResource(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    is AppUpdateState.Available -> {
                        val info = updateState.info
                        val targetVer = info.versionName.ifBlank {
                            AppUpdateManager.normalizeVersionName(info.tagName)
                        }
                        UpdateVersionHeader(
                            currentVersion = BuildConfig.VERSION_NAME,
                            targetVersion = targetVer,
                            apkSizeBytes = info.apkSizeBytes,
                            patina = patina,
                        )
                        Text(
                            text = stringResource(R.string.update_release_notes_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp, max = 220.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                            ),
                        ) {
                            Text(
                                text = info.releaseNotes.ifBlank {
                                    stringResource(R.string.update_release_notes_empty)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    is AppUpdateState.Downloading -> {
                        val info = updateState.info
                        val targetVer = info.versionName.ifBlank {
                            AppUpdateManager.normalizeVersionName(info.tagName)
                        }
                        UpdateVersionHeader(
                            currentVersion = BuildConfig.VERSION_NAME,
                            targetVersion = targetVer,
                            apkSizeBytes = info.apkSizeBytes,
                            patina = patina,
                        )
                        val total = updateState.totalBytes.takeIf { it > 0L } ?: info.apkSizeBytes
                        val fraction = if (total > 0L) {
                            (updateState.bytesDownloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val percent = (fraction * 100f).toInt().coerceIn(0, 100)
                        val animatedProgress by animateFloatAsState(
                            targetValue = fraction,
                            label = "app_update_progress",
                        )

                        Text(
                            text = stringResource(R.string.update_downloading, percent),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )

                        if (total > 0L) {
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.VerdigrisPatinaDeep,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.VerdigrisPatinaDeep,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        }

                        val speedAndEta = buildString {
                            append(formatUpdateSpeed(updateState.speedBytesPerSec))
                            val eta = updateState.etaSeconds
                            if (eta != null && eta > 0L) {
                                append(" · ETA ")
                                append(formatUpdateEta(eta))
                            }
                        }
                        Text(
                            text = stringResource(
                                R.string.update_download_speed,
                                StorageInspector.formatBytes(updateState.bytesDownloaded),
                                if (total > 0L) StorageInspector.formatBytes(total) else "--",
                                speedAndEta,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is AppUpdateState.Verifying -> {
                        val targetVer = updateState.info.versionName.ifBlank {
                            AppUpdateManager.normalizeVersionName(updateState.info.tagName)
                        }
                        UpdateVersionHeader(
                            currentVersion = BuildConfig.VERSION_NAME,
                            targetVersion = targetVer,
                            apkSizeBytes = updateState.info.apkSizeBytes,
                            patina = patina,
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = SentinelPalette.KinpakuGold,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.update_verifying_sha256),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is AppUpdateState.ReadyToInstall -> {
                        val targetVer = updateState.info.versionName.ifBlank {
                            AppUpdateManager.normalizeVersionName(updateState.info.tagName)
                        }
                        UpdateVersionHeader(
                            currentVersion = BuildConfig.VERSION_NAME,
                            targetVersion = targetVer,
                            apkSizeBytes = updateState.info.apkSizeBytes,
                            patina = patina,
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = patina.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, patina.copy(alpha = 0.35f)),
                        ) {
                            Text(
                                text = stringResource(R.string.update_ready_to_install),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (needsInstallPermissionNotice || !canInstallApk()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                border = BorderStroke(
                                    1.dp,
                                    SentinelPalette.KinpakuGoldDeep.copy(alpha = 0.45f),
                                ),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.update_perm_install_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                    Text(
                                        text = stringResource(R.string.update_perm_install_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                    OutlinedButton(
                                        onClick = onOpenUnknownSourcesSettings,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    ) {
                                        Text(stringResource(R.string.update_perm_install_btn))
                                    }
                                }
                            }
                        }
                    }

                    is AppUpdateState.Error -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                            border = BorderStroke(1.dp, SentinelPalette.Vermilion.copy(alpha = 0.45f)),
                        ) {
                            Text(
                                text = stringResource(R.string.update_failed_msg, updateState.message),
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }
            }
        },
        confirmButton = {
            ProvideAppLocale {
                when (updateState) {
                    is AppUpdateState.Available -> {
                        val hasDirectApk = updateState.info.apkUrl.isNotBlank()
                        val browserUrl = updateState.info.htmlUrl.ifBlank {
                            "https://github.com/$DEFAULT_GITHUB_REPO/releases"
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            TextButton(onClick = onSkipVersion) {
                                Text(stringResource(R.string.update_action_skip))
                            }
                            if (hasDirectApk) {
                                TextButton(
                                    onClick = {
                                        val targetUrl = updateState.info.htmlUrl.ifBlank {
                                            updateState.info.apkUrl
                                        }
                                        if (targetUrl.isNotBlank()) {
                                            onOpenUrlInBrowser(targetUrl)
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.update_action_browser))
                                }
                            }
                            TextButton(onClick = onDismiss) {
                                Text(stringResource(R.string.update_action_later))
                            }
                            if (hasDirectApk) {
                                Button(
                                    onClick = onDownloadUpdate,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SentinelPalette.KinpakuGold,
                                        contentColor = SentinelPalette.DarkInk,
                                    ),
                                ) {
                                    Text(
                                        text = stringResource(R.string.update_action_now),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            } else {
                                Button(
                                    onClick = { onOpenUrlInBrowser(browserUrl) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SentinelPalette.KinpakuGold,
                                        contentColor = SentinelPalette.DarkInk,
                                    ),
                                ) {
                                    Text(
                                        text = stringResource(R.string.update_action_browser),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    is AppUpdateState.ReadyToInstall -> {
                        Button(
                            onClick = {
                                if (canInstallApk()) {
                                    needsInstallPermissionNotice = false
                                    onInstallApk(updateState.apkFile)
                                } else {
                                    needsInstallPermissionNotice = true
                                    onOpenUnknownSourcesSettings()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SentinelPalette.KinpakuGold,
                                contentColor = SentinelPalette.DarkInk,
                            ),
                        ) {
                            Text(
                                text = stringResource(R.string.update_action_install),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    is AppUpdateState.Error -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val fallbackUrl = updateState.fallbackUrl
                                ?: "https://github.com/$DEFAULT_GITHUB_REPO/releases"
                            OutlinedButton(onClick = { onOpenUrlInBrowser(fallbackUrl) }) {
                                Text(stringResource(R.string.update_action_browser))
                            }
                            Button(
                                onClick = onRetryCheck,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SentinelPalette.KinpakuGold,
                                    contentColor = SentinelPalette.DarkInk,
                                ),
                            ) {
                                Text(stringResource(R.string.common_retry))
                            }
                        }
                    }

                    is AppUpdateState.UpToDate -> {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_ok))
                        }
                    }

                    is AppUpdateState.Downloading -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val browserUrl = updateState.info.htmlUrl.ifBlank { updateState.info.apkUrl }
                            if (browserUrl.isNotBlank()) {
                                TextButton(onClick = { onOpenUrlInBrowser(browserUrl) }) {
                                    Text(stringResource(R.string.update_action_browser))
                                }
                            }
                            TextButton(onClick = onDismiss) {
                                Text(stringResource(R.string.update_action_later))
                            }
                        }
                    }

                    is AppUpdateState.Checking,
                    is AppUpdateState.Verifying,
                    is AppUpdateState.Idle -> {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_close))
                        }
                    }
                }
            }
        },
        dismissButton = {
            ProvideAppLocale {
                when (updateState) {
                    is AppUpdateState.ReadyToInstall -> {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.update_action_later))
                        }
                    }
                    is AppUpdateState.Error -> {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_close))
                        }
                    }
                    else -> {}
                }
            }
        },
    )
}

@Composable
private fun UpdateVersionHeader(
    currentVersion: String,
    targetVersion: String,
    apkSizeBytes: Long,
    patina: androidx.compose.ui.graphics.Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(7.dp),
            color = patina.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, patina.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.update_version_compare, currentVersion, targetVersion),
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = patina,
            )
        }
        if (apkSizeBytes > 0L) {
            Surface(
                shape = RoundedCornerShape(7.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = StorageInspector.formatBytes(apkSizeBytes),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatUpdateSpeed(bytesPerSec: Long): String {
    return when {
        bytesPerSec <= 0L -> "--"
        bytesPerSec < 1024L -> "$bytesPerSec B/s"
        bytesPerSec < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", bytesPerSec / 1024.0)
        else -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
    }
}

private fun formatUpdateEta(etaSeconds: Long): String {
    return when {
        etaSeconds < 60L -> "${etaSeconds}s"
        etaSeconds < 3600L -> "${etaSeconds / 60L}m ${etaSeconds % 60L}s"
        else -> "${etaSeconds / 3600L}h ${(etaSeconds % 3600L) / 60L}m"
    }
}
