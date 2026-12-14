package com.sentinel.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.service.HealthMonitor
import com.sentinel.recorder.service.SentinelRuntime
import com.sentinel.recorder.ui.MainScreen
import com.sentinel.recorder.ui.MainViewModel
import com.sentinel.recorder.ui.theme.LocalSystemLocaleEpoch
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelTheme
import com.sentinel.recorder.update.AppUpdateManager
import com.sentinel.recorder.update.AppUpdateState
import com.sentinel.recorder.update.AppUpdateWorker
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var isIgnoringBatteryOptimizations by mutableStateOf(true)
    private var hasNotificationPermission by mutableStateOf(true)
    private var isBackgroundRestricted by mutableStateOf(false)
    private var canInstallApkState by mutableStateOf(true)
    private var showMicPermissionSettingsDialog by mutableStateOf(false)
    private var systemLocaleEpoch by mutableIntStateOf(0)
    private var dateChangeReceiverRegistered = false

    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
                viewModel.refreshTimeZone()
            }
            viewModel.syncTodayIfNeeded()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val savedMode = AppLocaleManager.readSavedLanguageMode(newBase)
        val baseContext = if (savedMode == AppLocaleManager.LANGUAGE_SYSTEM) {
            newBase
        } else {
            AppLocaleManager.wrapContext(newBase, savedMode)
        }
        super.attachBaseContext(baseContext)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        systemLocaleEpoch++
    }

    private fun localizedCtx(): Context =
        AppLocaleManager.wrapContextFromApplication(this, viewModel.config.value.languageMode)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        refreshSystemHealthStates()
        val recordGranted = results[Manifest.permission.RECORD_AUDIO] == true || hasRecordAudioPermission()
        if (recordGranted) {
            viewModel.startCapture()
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            showMicPermissionSettingsDialog = true
        } else {
            Toast.makeText(
                this,
                localizedCtx().getString(R.string.perm_mic_toast_required),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshSystemHealthStates()

        setContent {
            val config by viewModel.config.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (config.themeMode) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }

            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
            }

            CompositionLocalProvider(LocalSystemLocaleEpoch provides systemLocaleEpoch) {
                ProvideAppLocale(languageMode = config.languageMode) {
                    SentinelTheme(darkTheme = darkTheme) {
                        MainScreen(
                            viewModel = viewModel,
                            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                            hasNotificationPermission = hasNotificationPermission,
                            isBackgroundRestricted = isBackgroundRestricted,
                            onRequestStartCapture = ::requestPermissionsAndStartCapture,
                            onRequestBatteryOptimization = ::openBatteryOptimizationSettings,
                            onOpenNotificationSettings = ::openNotificationSettings,
                            onOpenAppDetailsSettings = ::openAppDetailsSettings,
                            onShareFile = ::shareTranscriptFile,
                            onOpenFileExternal = ::openFileExternally,
                            onShareMergedText = ::shareMergedText,
                            canInstallApk = { canInstallApkState },
                            onOpenUnknownSourcesSettings = {
                                val ctx = localizedCtx()
                                runCatching {
                                    startActivity(AppUpdateManager.createUnknownSourcesSettingsIntent(this))
                                }.onFailure { err ->
                                    val detail = err.message ?: ctx.getString(R.string.common_unknown_error)
                                    Toast.makeText(
                                        this,
                                        ctx.getString(R.string.update_failed_msg, detail),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onInstallApk = { apkFile ->
                                val ctx = localizedCtx()
                                runCatching {
                                    startActivity(AppUpdateManager.createInstallIntent(this, apkFile))
                                }.onFailure { err ->
                                    val detail = err.message ?: ctx.getString(R.string.common_unknown_error)
                                    Toast.makeText(
                                        this,
                                        ctx.getString(R.string.update_failed_msg, detail),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onOpenUrlInBrowser = { url ->
                                val ctx = localizedCtx()
                                runCatching {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }.onFailure { err ->
                                    val detail = err.message ?: ctx.getString(R.string.common_unknown_error)
                                    Toast.makeText(
                                        this,
                                        ctx.getString(R.string.perm_toast_no_app_found, detail),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )

                        if (showMicPermissionSettingsDialog) {
                            AlertDialog(
                                onDismissRequest = { showMicPermissionSettingsDialog = false },
                                title = {
                                    ProvideAppLocale {
                                        Text(stringResource(R.string.perm_mic_denied_title))
                                    }
                                },
                                text = {
                                    ProvideAppLocale {
                                        Text(stringResource(R.string.perm_mic_denied_msg))
                                    }
                                },
                                confirmButton = {
                                    ProvideAppLocale {
                                        TextButton(
                                            onClick = {
                                                showMicPermissionSettingsDialog = false
                                                openAppDetailsSettings()
                                            },
                                        ) {
                                            Text(stringResource(R.string.perm_go_to_settings))
                                        }
                                    }
                                },
                                dismissButton = {
                                    ProvideAppLocale {
                                        TextButton(onClick = { showMicPermissionSettingsDialog = false }) {
                                            Text(stringResource(R.string.common_cancel))
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        handleAutoStartIntent(intent)
        handleUpdateIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoStartIntent(intent)
        handleUpdateIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (!dateChangeReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            ContextCompat.registerReceiver(
                this,
                dateChangeReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            dateChangeReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (dateChangeReceiverRegistered) {
            runCatching { unregisterReceiver(dateChangeReceiver) }
            dateChangeReceiverRegistered = false
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshSystemHealthStates()
        viewModel.refreshTimeZone()
        viewModel.syncTodayIfNeeded()
        viewModel.refreshModelsAndFiles()
    }

    private fun handleAutoStartIntent(targetIntent: Intent?) {
        if (targetIntent?.getBooleanExtra(HealthMonitor.EXTRA_AUTO_START_CAPTURE, false) == true) {
            targetIntent.removeExtra(HealthMonitor.EXTRA_AUTO_START_CAPTURE)
            requestPermissionsAndStartCapture()
        }
    }

    private fun handleUpdateIntent(targetIntent: Intent?) {
        if (targetIntent?.getBooleanExtra(AppUpdateWorker.EXTRA_OPEN_UPDATE_DIALOG, false) == true) {
            targetIntent.removeExtra(AppUpdateWorker.EXTRA_OPEN_UPDATE_DIALOG)
            viewModel.openUpdateDialog()
            val currentState = AppUpdateManager.state.value
            if (currentState !is AppUpdateState.Available &&
                currentState !is AppUpdateState.Downloading &&
                currentState !is AppUpdateState.Verifying &&
                currentState !is AppUpdateState.ReadyToInstall
            ) {
                viewModel.checkForAppUpdate(manual = false)
            }
        }
    }

    private fun requestPermissionsAndStartCapture() {
        val missing = mutableListOf<String>()
        if (!hasRecordAudioPermission()) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (missing.isEmpty()) {
            viewModel.startCapture()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun refreshSystemHealthStates() {
        val powerManager = getSystemService(PowerManager::class.java)
        isIgnoringBatteryOptimizations =
            powerManager?.isIgnoringBatteryOptimizations(packageName) ?: true

        hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val activityManager = getSystemService(ActivityManager::class.java)
        val restricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activityManager?.isBackgroundRestricted ?: false
        } else {
            false
        }
        isBackgroundRestricted = restricted
        canInstallApkState = AppUpdateManager.canRequestPackageInstalls(this)
        SentinelRuntime.update { it.copy(backgroundRestricted = restricted) }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        runCatching {
            startActivity(directIntent)
        }.onFailure {
            val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            runCatching {
                startActivity(fallbackIntent)
            }.onFailure {
                Toast.makeText(
                    this,
                    localizedCtx().getString(R.string.perm_toast_battery_settings_error),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        runCatching {
            startActivity(intent)
        }.onFailure {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        runCatching {
            startActivity(intent)
        }.onFailure {
            Toast.makeText(
                this,
                localizedCtx().getString(R.string.perm_toast_app_details_error),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun shareTranscriptFile(file: File) {
        val ctx = localizedCtx()
        runCatching {
            val sendIntent = viewModel.exportFileIntent(file)
            startActivity(Intent.createChooser(sendIntent, ctx.getString(R.string.perm_chooser_export_file)))
        }.onFailure { err ->
            val errMsg = err.message ?: ctx.getString(R.string.common_unknown_error)
            Toast.makeText(
                this,
                ctx.getString(R.string.perm_toast_export_failed, errMsg),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun openFileExternally(file: File) {
        val ctx = localizedCtx()
        runCatching {
            val viewIntent = viewModel.openFileExternallyIntent(file)
            startActivity(Intent.createChooser(viewIntent, ctx.getString(R.string.perm_chooser_open_external)))
        }.onFailure { err ->
            Toast.makeText(
                this,
                ctx.getString(R.string.perm_toast_no_app_found, err.message ?: ""),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun shareMergedText(title: String, mergedText: String) {
        val ctx = localizedCtx()
        runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, mergedText)
            }
            startActivity(Intent.createChooser(sendIntent, ctx.getString(R.string.perm_chooser_share_merged)))
        }.onFailure { err ->
            val errMsg = err.message ?: ctx.getString(R.string.common_unknown_error)
            Toast.makeText(
                this,
                ctx.getString(R.string.perm_toast_share_failed, errMsg),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
