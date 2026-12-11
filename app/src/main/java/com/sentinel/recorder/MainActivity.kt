package com.sentinel.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.sentinel.recorder.service.HealthMonitor
import com.sentinel.recorder.service.SentinelRuntime
import com.sentinel.recorder.ui.MainScreen
import com.sentinel.recorder.ui.MainViewModel
import com.sentinel.recorder.ui.theme.SentinelTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var isIgnoringBatteryOptimizations by mutableStateOf(true)
    private var hasNotificationPermission by mutableStateOf(true)
    private var isBackgroundRestricted by mutableStateOf(false)
    private var showMicPermissionSettingsDialog by mutableStateOf(false)
    private var dateChangeReceiverRegistered = false

    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
                viewModel.refreshTimeZone()
            }
            viewModel.syncTodayIfNeeded()
        }
    }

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
                "需要麦克风权限才能开始本地录音转写",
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
                )

                if (showMicPermissionSettingsDialog) {
                    AlertDialog(
                        onDismissRequest = { showMicPermissionSettingsDialog = false },
                        title = { Text("需要麦克风权限") },
                        text = {
                            Text("录音权限已被拒绝且不再提示，无法开启本地监听。请前往系统「应用详情 → 权限 → 麦克风」手动授予权限。")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showMicPermissionSettingsDialog = false
                                    openAppDetailsSettings()
                                },
                            ) {
                                Text("前往系统设置")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showMicPermissionSettingsDialog = false }) {
                                Text("取消")
                            }
                        },
                    )
                }
            }
        }

        handleAutoStartIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoStartIntent(intent)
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
                Toast.makeText(this, "无法打开电池优化设置页面", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, "无法打开应用详情设置页面", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareTranscriptFile(file: File) {
        runCatching {
            val sendIntent = viewModel.exportFileIntent(file)
            startActivity(Intent.createChooser(sendIntent, "导出文件"))
        }.onFailure { err ->
            Toast.makeText(
                this,
                "导出失败: ${err.message ?: "未知错误"}",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun openFileExternally(file: File) {
        runCatching {
            val viewIntent = viewModel.openFileExternallyIntent(file)
            startActivity(Intent.createChooser(viewIntent, "选择本地应用打开"))
        }.onFailure { err ->
            Toast.makeText(
                this,
                "未找到可打开该文件的本地应用: ${err.message ?: ""}",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun shareMergedText(title: String, mergedText: String) {
        runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, mergedText)
            }
            startActivity(Intent.createChooser(sendIntent, "分享合并转写文本"))
        }.onFailure { err ->
            Toast.makeText(
                this,
                "分享失败: ${err.message ?: "未知错误"}",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
