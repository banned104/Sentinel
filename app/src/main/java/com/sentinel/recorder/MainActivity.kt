package com.sentinel.recorder

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.sentinel.recorder.ui.MainScreen
import com.sentinel.recorder.ui.MainViewModel
import com.sentinel.recorder.ui.theme.SentinelTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var isIgnoringBatteryOptimizations by mutableStateOf(true)
    private var dateChangeReceiverRegistered = false

    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.syncTodayIfNeeded()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val recordGranted = results[Manifest.permission.RECORD_AUDIO] == true || hasRecordAudioPermission()
        if (recordGranted) {
            viewModel.startCapture()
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
        refreshBatteryOptimizationState()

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
                    onRequestStartCapture = ::requestPermissionsAndStartCapture,
                    onRequestBatteryOptimization = ::openBatteryOptimizationSettings,
                    onShareFile = ::shareTranscriptFile,
                    onOpenFileExternal = ::openFileExternally,
                    onShareMergedText = ::shareMergedText,
                )
            }
        }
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
        refreshBatteryOptimizationState()
        viewModel.syncTodayIfNeeded()
        viewModel.refreshModelsAndFiles()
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

    private fun refreshBatteryOptimizationState() {
        val powerManager = getSystemService(PowerManager::class.java)
        isIgnoringBatteryOptimizations =
            powerManager?.isIgnoringBatteryOptimizations(packageName) ?: true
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
