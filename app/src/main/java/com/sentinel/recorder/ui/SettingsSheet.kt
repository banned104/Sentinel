package com.sentinel.recorder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.BuildConfig
import com.sentinel.recorder.R
import com.sentinel.recorder.asr.AvailableAsrModel
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.ScannedModels
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.config.CapturePreset
import com.sentinel.recorder.config.PresetStore
import com.sentinel.recorder.download.NetworkMirrorResolver
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.speaker.AvailableSpeakerEmbeddingModel
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    initialConfig: AppConfig,
    scannedModels: ScannedModels? = null,
    speakerModelStatus: SpeakerModelStatus? = null,
    customPresets: List<CapturePreset> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (AppConfig) -> Unit,
    onSaveCustomPreset: (name: String, note: String, draftConfig: AppConfig) -> Unit = { _, _, _ -> },
    onUpdateCustomPreset: (presetId: String, draftConfig: AppConfig) -> Unit = { _, _ -> },
    onOpenPresetManager: () -> Unit = {},
    activeDownloadCount: Int = 0,
    installedModelCount: Int = 0,
    totalCatalogModelCount: Int = 0,
    onSetLanguageMode: (String) -> Unit = {},
    onOpenModelHub: () -> Unit = {},
    onSetDownloadMirrorConfig: (mode: String, customUrl: String, wifiOnly: Boolean) -> Unit = { _, _, _ -> },
    onSetAutoCheckUpdate: (Boolean) -> Unit = {},
    onCheckForUpdate: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isDark = LocalIsDarkTheme.current
    val patina = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep

    var themeMode by remember { mutableStateOf(initialConfig.themeMode) }
    var languageMode by remember { mutableStateOf(AppLocaleManager.normalize(initialConfig.languageMode)) }
    var downloadMirrorMode by remember { mutableStateOf(initialConfig.downloadMirrorMode) }
    var customMirrorUrl by remember { mutableStateOf(initialConfig.customMirrorUrl) }
    var downloadWifiOnly by remember { mutableStateOf(initialConfig.downloadWifiOnly) }
    var autoCheckUpdate by remember { mutableStateOf(initialConfig.autoCheckUpdate) }

    LaunchedEffect(initialConfig.themeMode) {
        themeMode = initialConfig.themeMode
    }
    LaunchedEffect(initialConfig.languageMode) {
        languageMode = AppLocaleManager.normalize(initialConfig.languageMode)
    }
    LaunchedEffect(initialConfig.downloadMirrorMode) {
        downloadMirrorMode = initialConfig.downloadMirrorMode
    }
    LaunchedEffect(initialConfig.customMirrorUrl) {
        customMirrorUrl = initialConfig.customMirrorUrl
    }
    LaunchedEffect(initialConfig.downloadWifiOnly) {
        downloadWifiOnly = initialConfig.downloadWifiOnly
    }
    LaunchedEffect(initialConfig.autoCheckUpdate) {
        autoCheckUpdate = initialConfig.autoCheckUpdate
    }

    var asrModelDir by remember { mutableStateOf(initialConfig.asrModelDir) }
    var asrModelType by remember { mutableStateOf(initialConfig.asrModelType) }
    var vadModelType by remember { mutableStateOf(initialConfig.vadModelType) }
    var audioSource by remember { mutableStateOf(initialConfig.audioSource) }
    var vadThreshold by remember {
        mutableFloatStateOf(initialConfig.vadThreshold.coerceIn(0.30f, 0.85f))
    }
    var minSpeechMs by remember {
        mutableIntStateOf(initialConfig.minSpeechMs.coerceIn(0, 800))
    }
    var speakerMode by remember {
        mutableStateOf(
            when (initialConfig.speakerMode.lowercase()) {
                SpeakerModelFiles.MODE_LIGHTWEIGHT -> SpeakerModelFiles.MODE_LIGHTWEIGHT
                SpeakerModelFiles.MODE_DIARIZATION -> SpeakerModelFiles.MODE_DIARIZATION
                else -> SpeakerModelFiles.MODE_OFF
            },
        )
    }
    var speakerEmbeddingModel by remember {
        mutableStateOf(
            initialConfig.speakerEmbeddingModel.ifBlank {
                speakerModelStatus?.selectedEmbeddingFileName ?: SpeakerModelFiles.DEFAULT_EMBEDDING_FILE
            },
        )
    }
    var speakerSimilarityThreshold by remember {
        mutableFloatStateOf(initialConfig.speakerSimilarityThreshold.coerceIn(0.35f, 0.85f))
    }
    var shortSilenceMs by remember {
        mutableIntStateOf(initialConfig.shortSilenceMs.coerceIn(1500, 8000))
    }
    var softMinDurationMs by remember {
        mutableIntStateOf(initialConfig.softMinDurationMs.coerceIn(8000, 25000))
    }
    var hardMaxDurationMs by remember {
        mutableIntStateOf(initialConfig.hardMaxDurationMs.coerceIn(15000, 30000))
    }
    var asrNumThreads by remember {
        mutableIntStateOf(initialConfig.asrNumThreads.coerceIn(1, 4))
    }
    var keepAudio by remember { mutableStateOf(initialConfig.keepAudio) }
    var autoStartOnBoot by remember { mutableStateOf(initialConfig.autoStartOnBoot) }
    var maxAudioStorageMb by remember {
        mutableIntStateOf(initialConfig.maxAudioStorageMb.coerceIn(512, 8192))
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var selectedCustomPresetId by remember {
        mutableStateOf(customPresets.firstOrNull { it.matches(initialConfig) }?.id)
    }
    var syncActivePresetOnSave by remember { mutableStateOf(false) }

    fun buildDraftConfig(): AppConfig {
        val safeSoftMin = softMinDurationMs.coerceIn(8000, 25000)
        val safeHardMax = hardMaxDurationMs.coerceIn(safeSoftMin.coerceAtLeast(15000), 30000)
        return initialConfig.copy(
            themeMode = themeMode,
            languageMode = languageMode,
            downloadMirrorMode = downloadMirrorMode,
            customMirrorUrl = customMirrorUrl.trim(),
            downloadWifiOnly = downloadWifiOnly,
            autoCheckUpdate = autoCheckUpdate,
            asrModelDir = asrModelDir,
            asrModelType = asrModelType,
            vadModelType = vadModelType,
            audioSource = audioSource,
            vadThreshold = vadThreshold,
            minSpeechMs = minSpeechMs,
            speakerMode = speakerMode,
            speakerEmbeddingModel = speakerEmbeddingModel,
            speakerSimilarityThreshold = speakerSimilarityThreshold.coerceIn(0.35f, 0.85f),
            shortSilenceMs = shortSilenceMs,
            softMinDurationMs = safeSoftMin,
            hardMaxDurationMs = safeHardMax,
            asrNumThreads = asrNumThreads,
            keepAudio = keepAudio,
            autoStartOnBoot = autoStartOnBoot,
            maxAudioStorageMb = maxAudioStorageMb.coerceIn(512, 8192),
        )
    }

    val draftConfig = buildDraftConfig()
    val allPresets = remember(customPresets) { customPresets + PresetStore.BUILT_IN_PRESETS }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        ProvideAppLocale(languageMode = languageMode) {
            val sheetContext = LocalContext.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
            // Sheet header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Sliders,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.settings_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = SentinelIcons.Close,
                        contentDescription = stringResource(R.string.common_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )

            // Scrollable settings content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // a) Appearance
                SettingsSection(title = stringResource(R.string.settings_section_theme)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeOptionPill(
                            label = stringResource(R.string.settings_theme_system),
                            icon = SentinelIcons.Layers,
                            selected = themeMode != "dark" && themeMode != "light",
                            onClick = { themeMode = "system" },
                            modifier = Modifier.weight(1f),
                        )
                        ThemeOptionPill(
                            label = stringResource(R.string.settings_theme_dark),
                            icon = SentinelIcons.Moon,
                            selected = themeMode == "dark",
                            onClick = { themeMode = "dark" },
                            modifier = Modifier.weight(1f),
                        )
                        ThemeOptionPill(
                            label = stringResource(R.string.settings_theme_light),
                            icon = SentinelIcons.Sun,
                            selected = themeMode == "light",
                            onClick = { themeMode = "light" },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // a2) Language
                SettingsSection(title = stringResource(R.string.settings_section_language)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ModelTogglePill(
                                label = stringResource(R.string.lang_system),
                                selected = languageMode == AppLocaleManager.LANGUAGE_SYSTEM,
                                onClick = {
                                    languageMode = AppLocaleManager.LANGUAGE_SYSTEM
                                    onSetLanguageMode(AppLocaleManager.LANGUAGE_SYSTEM)
                                },
                                modifier = Modifier.weight(1f),
                            )
                            ModelTogglePill(
                                label = stringResource(R.string.lang_en),
                                selected = languageMode == AppLocaleManager.LANGUAGE_EN,
                                onClick = {
                                    languageMode = AppLocaleManager.LANGUAGE_EN
                                    onSetLanguageMode(AppLocaleManager.LANGUAGE_EN)
                                },
                                modifier = Modifier.weight(1f),
                            )
                            ModelTogglePill(
                                label = stringResource(R.string.lang_zh),
                                selected = languageMode == AppLocaleManager.LANGUAGE_ZH,
                                onClick = {
                                    languageMode = AppLocaleManager.LANGUAGE_ZH
                                    onSetLanguageMode(AppLocaleManager.LANGUAGE_ZH)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_language_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // a3) Models & App Updates
                SettingsSection(title = stringResource(R.string.settings_section_models_updates)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // Shortcut to Model Hub
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onOpenModelHub),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.settings_open_model_hub),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            if (activeDownloadCount > 0) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = SentinelPalette.KinpakuGold.copy(alpha = 0.2f),
                                                ) {
                                                    Text(
                                                        text = "${stringResource(R.string.model_hub_stage_downloading)} ($activeDownloadCount)",
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep,
                                                    )
                                                }
                                            } else if (totalCatalogModelCount > 0) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = patina.copy(alpha = 0.14f),
                                                ) {
                                                    Text(
                                                        text = "$installedModelCount/$totalCatalogModelCount",
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = patina,
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = stringResource(R.string.settings_open_model_hub_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = SentinelIcons.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            // Mirror Source Selector
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_mirror_source_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                val mirrorOptions = listOf(
                                    NetworkMirrorResolver.MODE_AUTO to stringResource(R.string.settings_mirror_auto),
                                    NetworkMirrorResolver.MODE_CN_MIRROR to stringResource(R.string.settings_mirror_cn),
                                    NetworkMirrorResolver.MODE_GLOBAL to stringResource(R.string.settings_mirror_global),
                                    NetworkMirrorResolver.MODE_CUSTOM to stringResource(R.string.settings_mirror_custom),
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    mirrorOptions.forEach { (modeKey, modeLabel) ->
                                        val selected = downloadMirrorMode.equals(modeKey, ignoreCase = true)
                                        Surface(
                                            modifier = Modifier.clickable {
                                                downloadMirrorMode = modeKey
                                                onSetDownloadMirrorConfig(
                                                    modeKey,
                                                    customMirrorUrl.trim(),
                                                    downloadWifiOnly,
                                                )
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                            border = BorderStroke(
                                                if (selected) 1.5.dp else 1.dp,
                                                if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                                },
                                            ),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                if (selected) {
                                                    Icon(
                                                        imageVector = SentinelIcons.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(13.dp),
                                                    )
                                                }
                                                Text(
                                                    text = modeLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = if (selected) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(
                                    visible = downloadMirrorMode.equals(
                                        NetworkMirrorResolver.MODE_CUSTOM,
                                        ignoreCase = true,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = customMirrorUrl,
                                            onValueChange = { customMirrorUrl = it },
                                            singleLine = true,
                                            label = { Text(stringResource(R.string.settings_mirror_custom_url_label)) },
                                            placeholder = { Text(stringResource(R.string.settings_mirror_custom_url_hint)) },
                                            modifier = Modifier.weight(1f),
                                        )
                                        Button(
                                            onClick = {
                                                onSetDownloadMirrorConfig(
                                                    NetworkMirrorResolver.MODE_CUSTOM,
                                                    customMirrorUrl.trim(),
                                                    downloadWifiOnly,
                                                )
                                            },
                                            enabled = NetworkMirrorResolver.isValidCustomMirrorUrl(customMirrorUrl),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = SentinelPalette.KinpakuGold,
                                                contentColor = SentinelPalette.DarkInk,
                                            ),
                                        ) {
                                            Text(stringResource(R.string.common_save))
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_wifi_only_title),
                                subtitle = stringResource(R.string.settings_wifi_only_desc),
                                checked = downloadWifiOnly,
                                onCheckedChange = { checked ->
                                    downloadWifiOnly = checked
                                    onSetDownloadMirrorConfig(
                                        downloadMirrorMode,
                                        customMirrorUrl.trim(),
                                        checked,
                                    )
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_auto_check_update_title),
                                subtitle = stringResource(R.string.settings_auto_check_update_desc),
                                checked = autoCheckUpdate,
                                onCheckedChange = { enabled ->
                                    autoCheckUpdate = enabled
                                    onSetAutoCheckUpdate(enabled)
                                },
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_current_version, BuildConfig.VERSION_NAME),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = onCheckForUpdate,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Icon(
                                        imageVector = SentinelIcons.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.settings_check_update_btn),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }

                            // Offline Privacy Guarantee Notice
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = patina.copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, patina.copy(alpha = 0.3f)),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_privacy_title),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = patina,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_privacy_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // b) Quick Scene Presets
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_section_presets),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { showSavePresetDialog = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_preset_save_btn),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            TextButton(
                                onClick = onOpenPresetManager,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_preset_manage_btn, customPresets.size),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Icon(
                                    imageVector = SentinelIcons.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        allPresets.chunked(2).forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowPresets.forEach { preset ->
                                    val isMatched = if (!preset.isBuiltIn && selectedCustomPresetId == preset.id) {
                                        true
                                    } else {
                                        preset.matches(draftConfig)
                                    }
                                    PresetChipCard(
                                        preset = preset,
                                        selected = isMatched,
                                        onClick = {
                                            if (!preset.isBuiltIn) {
                                                selectedCustomPresetId = preset.id
                                                vadModelType = preset.vadModelType
                                                audioSource = preset.audioSource
                                                shortSilenceMs = preset.shortSilenceMs.coerceIn(1500, 8000)
                                                softMinDurationMs = preset.softMinDurationMs.coerceIn(8000, 25000)
                                                hardMaxDurationMs = preset.hardMaxDurationMs.coerceIn(15000, 30000)
                                                speakerMode = preset.speakerMode
                                                speakerSimilarityThreshold =
                                                    preset.speakerSimilarityThreshold.coerceIn(0.35f, 0.85f)
                                            } else {
                                                selectedCustomPresetId = null
                                            }
                                            vadThreshold = preset.vadThreshold.coerceIn(0.30f, 0.85f)
                                            minSpeechMs = preset.minSpeechMs.coerceIn(0, 800)
                                            asrNumThreads = preset.asrNumThreads.coerceIn(1, 4)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowPresets.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // b2) ASR Offline Speech Recognition Model
                SettingsSection(title = stringResource(R.string.settings_section_asr)) {
                    val asrModels = scannedModels?.asrModels.orEmpty()
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_asr_guide),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (asrModels.isEmpty()) {
                                val modelsHintPath = scannedModels?.modelsDir?.absolutePath
                                    ?: stringResource(R.string.settings_asr_default_dir)
                                Text(
                                    text = stringResource(R.string.settings_asr_none_found, modelsHintPath),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else {
                                asrModels.forEach { model ->
                                    val selected = asrModelDir.equals(model.dirName, ignoreCase = true)
                                    SettingsAsrModelCard(
                                        model = model,
                                        selected = selected,
                                        onClick = {
                                            asrModelDir = model.dirName
                                            asrModelType = model.modelType
                                            validationError = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // c) VAD Engine & Sensitivity
                SettingsSection(title = stringResource(R.string.settings_section_vad)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ModelTogglePill(
                                    label = stringResource(R.string.settings_vad_silero),
                                    selected = vadModelType.equals("silero", ignoreCase = true),
                                    onClick = {
                                        vadModelType = "silero"
                                        validationError = null
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                ModelTogglePill(
                                    label = stringResource(R.string.settings_vad_ten),
                                    selected = vadModelType.equals("ten", ignoreCase = true),
                                    onClick = {
                                        vadModelType = "ten"
                                        validationError = null
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_audio_source_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ModelTogglePill(
                                        label = stringResource(R.string.settings_audio_source_mic),
                                        selected = !audioSource.equals("voice_recognition", ignoreCase = true) &&
                                            !audioSource.equals("unprocessed", ignoreCase = true),
                                        onClick = { audioSource = "mic" },
                                        modifier = Modifier.weight(1f),
                                    )
                                    ModelTogglePill(
                                        label = stringResource(R.string.settings_audio_source_voice_rec),
                                        selected = audioSource.equals("voice_recognition", ignoreCase = true),
                                        onClick = { audioSource = "voice_recognition" },
                                        modifier = Modifier.weight(1f),
                                    )
                                    ModelTogglePill(
                                        label = stringResource(R.string.settings_audio_source_unprocessed),
                                        selected = audioSource.equals("unprocessed", ignoreCase = true),
                                        onClick = { audioSource = "unprocessed" },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.settings_audio_source_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = stringResource(R.string.settings_vad_threshold_label),
                                valueBadge = String.format(Locale.US, "%.2f", vadThreshold),
                                caption = stringResource(R.string.settings_vad_threshold_caption),
                                value = vadThreshold,
                                valueRange = 0.30f..0.85f,
                                onValueChange = { raw ->
                                    vadThreshold = (raw * 100f).roundToInt() / 100f
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = stringResource(R.string.settings_min_speech_label),
                                valueBadge = stringResource(R.string.settings_min_speech_badge, minSpeechMs),
                                caption = stringResource(R.string.settings_min_speech_caption),
                                value = minSpeechMs.toFloat().coerceIn(0f, 800f),
                                valueRange = 0f..800f,
                                steps = 15,
                                onValueChange = { raw ->
                                    minSpeechMs = ((raw / 50f).roundToInt() * 50).coerceIn(0, 800)
                                },
                            )
                        }
                    }
                }

                // c2) Auto Speaker Diarization
                SettingsSection(title = stringResource(R.string.settings_section_speaker)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SpeakerModeOptionCard(
                                title = stringResource(R.string.settings_speaker_off_title),
                                description = stringResource(R.string.settings_speaker_off_desc),
                                selected = speakerMode == SpeakerModelFiles.MODE_OFF,
                                onClick = { speakerMode = SpeakerModelFiles.MODE_OFF },
                            )
                            SpeakerModeOptionCard(
                                title = stringResource(R.string.settings_speaker_lite_title),
                                description = stringResource(R.string.settings_speaker_lite_desc),
                                selected = speakerMode == SpeakerModelFiles.MODE_LIGHTWEIGHT,
                                onClick = { speakerMode = SpeakerModelFiles.MODE_LIGHTWEIGHT },
                            )
                            SpeakerModeOptionCard(
                                title = stringResource(R.string.settings_speaker_pro_title),
                                description = stringResource(R.string.settings_speaker_pro_desc),
                                selected = speakerMode == SpeakerModelFiles.MODE_DIARIZATION,
                                onClick = { speakerMode = SpeakerModelFiles.MODE_DIARIZATION },
                            )

                            if (speakerMode != SpeakerModelFiles.MODE_OFF && speakerModelStatus != null) {
                                val modeReady = SpeakerModelFiles.isReadyForMode(speakerModelStatus, speakerMode)
                                if (!modeReady) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(9.dp),
                                        color = SentinelPalette.Vermilion.copy(alpha = 0.12f),
                                        border = BorderStroke(
                                            1.dp,
                                            SentinelPalette.Vermilion.copy(alpha = 0.45f),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            Icon(
                                                imageVector = SentinelIcons.AlertTriangle,
                                                contentDescription = null,
                                                tint = SentinelPalette.Vermilion,
                                                modifier = Modifier
                                                    .padding(top = 1.dp)
                                                    .size(15.dp),
                                            )
                                            val speakerDirDisplay = if (speakerModelStatus.speakerDir.isAbsolute) {
                                                speakerModelStatus.speakerDir.absolutePath
                                            } else {
                                                stringResource(R.string.settings_speaker_default_dir)
                                            }
                                            Text(
                                                text = stringResource(
                                                    R.string.settings_speaker_missing_models,
                                                    speakerDirDisplay,
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SentinelPalette.Vermilion,
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(9.dp),
                                        color = SentinelPalette.VerdigrisPatina.copy(alpha = 0.10f),
                                        border = BorderStroke(
                                            1.dp,
                                            SentinelPalette.VerdigrisPatina.copy(alpha = 0.35f),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = SentinelIcons.Check,
                                                contentDescription = null,
                                                tint = SentinelPalette.VerdigrisPatina,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = stringResource(R.string.settings_speaker_models_ready),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SentinelPalette.VerdigrisPatina,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                            }

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                ),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_speaker_policy_note),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            if (speakerMode != SpeakerModelFiles.MODE_OFF) {
                                val availableEmbeddings = speakerModelStatus?.availableEmbeddings.orEmpty()
                                if (availableEmbeddings.isNotEmpty()) {
                                    HorizontalDivider(
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_speaker_embedding_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_speaker_embedding_switch_tip),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    availableEmbeddings.forEach { emb ->
                                        val selected = speakerEmbeddingModel.equals(emb.fileName, ignoreCase = true)
                                        SettingsSpeakerEmbeddingCard(
                                            model = emb,
                                            selected = selected,
                                            onClick = { speakerEmbeddingModel = emb.fileName },
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                )
                                LabeledSliderBlock(
                                    label = stringResource(R.string.settings_speaker_threshold_label),
                                    valueBadge = String.format(Locale.US, "%.2f", speakerSimilarityThreshold),
                                    caption = stringResource(R.string.settings_speaker_threshold_caption),
                                    value = speakerSimilarityThreshold.coerceIn(0.35f, 0.85f),
                                    valueRange = 0.35f..0.85f,
                                    onValueChange = { raw ->
                                        speakerSimilarityThreshold =
                                            ((raw * 100f).roundToInt() / 100f).coerceIn(0.35f, 0.85f)
                                    },
                                )
                            }
                        }
                    }
                }

                // d) Smart Segmentation & Inference
                SettingsSection(title = stringResource(R.string.settings_section_segmentation)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            LabeledSliderBlock(
                                label = stringResource(R.string.settings_short_silence_label),
                                valueBadge = stringResource(
                                    R.string.settings_seconds_float_badge,
                                    shortSilenceMs / 1000f,
                                ),
                                value = shortSilenceMs.toFloat().coerceIn(1500f, 8000f),
                                valueRange = 1500f..8000f,
                                onValueChange = { raw ->
                                    shortSilenceMs = ((raw / 100f).roundToInt() * 100).coerceIn(1500, 8000)
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = stringResource(R.string.settings_soft_min_label),
                                valueBadge = stringResource(
                                    R.string.settings_seconds_int_badge,
                                    softMinDurationMs / 1000,
                                ),
                                value = softMinDurationMs.toFloat().coerceIn(8000f, 25000f),
                                valueRange = 8000f..25000f,
                                steps = 16,
                                onValueChange = { raw ->
                                    val updated = ((raw / 1000f).roundToInt() * 1000).coerceIn(8000, 25000)
                                    softMinDurationMs = updated
                                    if (hardMaxDurationMs < updated) {
                                        hardMaxDurationMs = updated.coerceIn(15000, 30000)
                                    }
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = stringResource(R.string.settings_hard_max_label),
                                valueBadge = stringResource(
                                    R.string.settings_seconds_int_badge,
                                    hardMaxDurationMs / 1000,
                                ),
                                value = hardMaxDurationMs.toFloat().coerceIn(15000f, 30000f),
                                valueRange = 15000f..30000f,
                                steps = 14,
                                onValueChange = { raw ->
                                    val updated = ((raw / 1000f).roundToInt() * 1000).coerceIn(15000, 30000)
                                    hardMaxDurationMs = updated
                                    if (softMinDurationMs > updated) {
                                        softMinDurationMs = updated.coerceIn(8000, 25000)
                                    }
                                },
                            )
                            Text(
                                text = stringResource(R.string.settings_segmentation_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = stringResource(R.string.settings_threads_label),
                                valueBadge = stringResource(R.string.settings_threads_badge, asrNumThreads),
                                value = asrNumThreads.toFloat().coerceIn(1f, 4f),
                                valueRange = 1f..4f,
                                steps = 2,
                                onValueChange = { raw ->
                                    asrNumThreads = raw.roundToInt().coerceIn(1, 4)
                                },
                            )
                        }
                    }
                }

                // e) Storage & Keep-Alive
                SettingsSection(title = stringResource(R.string.settings_section_storage_keepalive)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_keep_audio_title),
                                subtitle = stringResource(R.string.settings_keep_audio_desc),
                                checked = keepAudio,
                                onCheckedChange = { keepAudio = it },
                            )
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                            Box(modifier = Modifier.padding(vertical = 10.dp)) {
                                val quotaLabel = if (maxAudioStorageMb >= 1024 && maxAudioStorageMb % 1024 == 0) {
                                    "${maxAudioStorageMb / 1024} GB"
                                } else {
                                    "$maxAudioStorageMb MB"
                                }
                                LabeledSliderBlock(
                                    label = stringResource(R.string.settings_audio_quota_label),
                                    valueBadge = quotaLabel,
                                    caption = stringResource(R.string.settings_audio_quota_caption),
                                    value = maxAudioStorageMb.toFloat().coerceIn(512f, 8192f),
                                    valueRange = 512f..8192f,
                                    steps = 14,
                                    onValueChange = { raw ->
                                        maxAudioStorageMb = ((raw / 512f).roundToInt() * 512).coerceIn(512, 8192)
                                    },
                                )
                            }
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_autostart_title),
                                subtitle = stringResource(R.string.settings_autostart_desc),
                                checked = autoStartOnBoot,
                                onCheckedChange = { autoStartOnBoot = it },
                            )
                        }
                    }
                }
            }

            // f) Sticky bottom row
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )
            validationError?.let { errorMsg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, SentinelPalette.Vermilion.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = SentinelIcons.AlertTriangle,
                            contentDescription = null,
                            tint = SentinelPalette.Vermilion,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(16.dp),
                        )
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
            val activeCustomPreset = customPresets.firstOrNull { it.id == selectedCustomPresetId }
            if (activeCustomPreset != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { syncActivePresetOnSave = !syncActivePresetOnSave }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = syncActivePresetOnSave,
                        onCheckedChange = { syncActivePresetOnSave = it },
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.settings_preset_sync_checkbox, activeCustomPreset.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.common_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Button(
                    onClick = {
                        val currentScanned = scannedModels
                        if (currentScanned != null) {
                            val missing = mutableListOf<String>()
                            val hasVad = currentScanned.vadModels.any {
                                it.type.equals(vadModelType, ignoreCase = true)
                            }
                            val hasAsr = currentScanned.asrModels.any {
                                it.dirName.equals(asrModelDir, ignoreCase = true)
                            }
                            if (!hasVad) {
                                missing += sheetContext.getString(
                                    R.string.settings_validation_missing_vad,
                                    ModelScanner.vadDisplayName(vadModelType),
                                )
                            }
                            if (!hasAsr) {
                                missing += sheetContext.getString(
                                    R.string.settings_validation_missing_asr,
                                    asrModelDir,
                                )
                            }
                            if (missing.isNotEmpty()) {
                                val joiner = sheetContext.getString(R.string.settings_validation_missing_joiner)
                                validationError = sheetContext.getString(
                                    R.string.settings_validation_error,
                                    missing.joinToString(joiner),
                                )
                                return@Button
                            }
                        }
                        validationError = null
                        val finalDraft = buildDraftConfig()
                        if (activeCustomPreset != null && syncActivePresetOnSave) {
                            onUpdateCustomPreset(activeCustomPreset.id, finalDraft)
                        }
                        onSave(finalDraft)
                    },
                    modifier = Modifier
                        .weight(1.6f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SentinelPalette.KinpakuGold,
                        contentColor = SentinelPalette.DarkInk,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_save_hot_reload),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        }
    }

    if (showSavePresetDialog) {
        ProvideAppLocale(languageMode = languageMode) {
            SavePresetDialog(
                title = stringResource(R.string.settings_preset_save_dialog_title),
                initialName = "",
                initialNote = "",
                confirmLabel = stringResource(R.string.settings_preset_save_btn),
                onDismiss = { showSavePresetDialog = false },
                onConfirm = { name, note ->
                    onSaveCustomPreset(name, note, buildDraftConfig())
                    showSavePresetDialog = false
                },
            )
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

@Composable
private fun ThemeOptionPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PresetChipCard(
    preset: CapturePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else if (!preset.isBuiltIn) {
        SentinelPalette.KinpakuGold.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }

    val displayName = if (preset.isBuiltIn) {
        when (preset.id) {
            "builtin_office" -> stringResource(R.string.preset_builtin_office_name)
            "builtin_cafe" -> stringResource(R.string.preset_builtin_cafe_name)
            "builtin_meeting" -> stringResource(R.string.preset_builtin_meeting_name)
            "builtin_battery" -> stringResource(R.string.preset_builtin_battery_name)
            else -> preset.name
        }
    } else {
        preset.name
    }

    val spkTag = when (preset.speakerMode.lowercase(Locale.US)) {
        SpeakerModelFiles.MODE_LIGHTWEIGHT -> stringResource(R.string.preset_compact_summary_spk_lite)
        SpeakerModelFiles.MODE_DIARIZATION -> stringResource(R.string.preset_compact_summary_spk_pro)
        else -> ""
    }
    val compactSummary = stringResource(
        R.string.preset_compact_summary_base,
        preset.vadThreshold,
        preset.minSpeechMs,
        preset.asrNumThreads,
        spkTag,
    )

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (selected) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                } else if (!preset.isBuiltIn) {
                    Text(
                        text = stringResource(R.string.settings_preset_custom_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = SentinelPalette.KinpakuGold,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Text(
                text = compactSummary,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModelTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    imageVector = SentinelIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LabeledSliderBlock(
    label: String,
    valueBadge: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    caption: String? = null,
    steps: Int = 0,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                ),
            ) {
                Text(
                    text = valueBadge,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                activeTickColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.45f),
                inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
            ),
        )
        if (!caption.isNullOrBlank()) {
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SentinelPalette.DarkInk,
                checkedTrackColor = SentinelPalette.KinpakuGold,
            ),
        )
    }
}

@Composable
private fun SpeakerModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private data class SettingsAsrProfile(
    val engineLabel: String,
    val tierLabel: String,
    val isFlagship: Boolean,
    val metricsLine: String,
    val description: String,
)

@Composable
private fun settingsAsrProfile(modelType: String): SettingsAsrProfile {
    return when {
        modelType.equals(ModelScanner.ASR_TYPE_FUNASR_NANO, ignoreCase = true) -> SettingsAsrProfile(
            engineLabel = "Fun-ASR-Nano",
            tierLabel = stringResource(R.string.settings_asr_funasr_tier),
            isFlagship = true,
            metricsLine = stringResource(R.string.settings_asr_funasr_metrics),
            description = stringResource(R.string.settings_asr_funasr_desc),
        )

        modelType.equals(ModelScanner.ASR_TYPE_QWEN3, ignoreCase = true) -> SettingsAsrProfile(
            engineLabel = "Qwen3-ASR",
            tierLabel = stringResource(R.string.settings_asr_qwen3_tier),
            isFlagship = true,
            metricsLine = stringResource(R.string.settings_asr_qwen3_metrics),
            description = stringResource(R.string.settings_asr_qwen3_desc),
        )

        modelType.equals(ModelScanner.ASR_TYPE_PARAFORMER, ignoreCase = true) -> SettingsAsrProfile(
            engineLabel = "Paraformer",
            tierLabel = stringResource(R.string.settings_asr_paraformer_tier),
            isFlagship = false,
            metricsLine = stringResource(R.string.settings_asr_paraformer_metrics),
            description = stringResource(R.string.settings_asr_paraformer_desc),
        )

        else -> SettingsAsrProfile(
            engineLabel = "SenseVoice",
            tierLabel = stringResource(R.string.settings_asr_sensevoice_tier),
            isFlagship = false,
            metricsLine = stringResource(R.string.settings_asr_sensevoice_metrics),
            description = stringResource(R.string.settings_asr_sensevoice_desc),
        )
    }
}

@Composable
private fun SettingsAsrModelCard(
    model: AvailableAsrModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val profile = settingsAsrProfile(model.modelType)
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(4.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = model.dirName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SettingsModelTierBadge(label = profile.tierLabel, isFlagship = profile.isFlagship)
                }
                Text(
                    text = "${profile.engineLabel} · ${StorageInspector.formatBytes(model.totalSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = profile.metricsLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (profile.isFlagship) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = profile.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsSpeakerEmbeddingCard(
    model: AvailableSpeakerEmbeddingModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val lower = model.fileName.lowercase(Locale.US)
    val (displayTitle, tierLabel, isFlagship, metricsLine, description) = when {
        lower.contains("eres2netv2") -> listOf(
            "3D-Speaker ERes2NetV2",
            stringResource(R.string.settings_emb_eres2netv2_tier),
            "true",
            stringResource(R.string.settings_emb_eres2netv2_metrics),
            stringResource(R.string.settings_emb_eres2netv2_desc),
        )

        lower.contains("campplus") -> listOf(
            "3D-Speaker CAM++",
            stringResource(R.string.settings_emb_campplus_tier),
            "true",
            stringResource(R.string.settings_emb_campplus_metrics),
            stringResource(R.string.settings_emb_campplus_desc),
        )

        else -> listOf(
            model.fileName.removeSuffix(".onnx"),
            stringResource(R.string.settings_emb_base_tier),
            "false",
            stringResource(R.string.settings_emb_base_metrics),
            stringResource(R.string.settings_emb_base_desc),
        )
    }

    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(4.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SettingsModelTierBadge(label = tierLabel, isFlagship = isFlagship == "true")
                }
                Text(
                    text = "${model.fileName} · ${StorageInspector.formatBytes(model.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = metricsLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (isFlagship == "true") {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsModelTierBadge(
    label: String,
    isFlagship: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (isFlagship) {
            SentinelPalette.KinpakuGold.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = BorderStroke(
            1.dp,
            if (isFlagship) {
                SentinelPalette.KinpakuGold.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (isFlagship) {
                if (LocalIsDarkTheme.current) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
        )
    }
}
