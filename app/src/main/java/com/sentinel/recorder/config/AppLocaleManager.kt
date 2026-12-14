package com.sentinel.recorder.config

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Manages in-app language selection (`system` / `en` / `zh`) across Activity, Compose,
 * Foreground Service, WorkManager, and BroadcastReceiver contexts without AppCompat or process restart.
 */
object AppLocaleManager {

    const val LANGUAGE_SYSTEM = "system"
    const val LANGUAGE_EN = "en"
    const val LANGUAGE_ZH = "zh"

    private const val PREFS_NAME = "sentinel_locale_prefs"
    private const val KEY_LANGUAGE_MODE = "language_mode"

    fun normalize(mode: String?): String {
        return when (mode?.trim()?.lowercase(Locale.US)) {
            LANGUAGE_EN -> LANGUAGE_EN
            LANGUAGE_ZH -> LANGUAGE_ZH
            LANGUAGE_SYSTEM -> LANGUAGE_SYSTEM
            else -> LANGUAGE_SYSTEM
        }
    }

    fun resolveLocale(languageMode: String): Locale {
        return when (normalize(languageMode)) {
            LANGUAGE_EN -> Locale.ENGLISH
            LANGUAGE_ZH -> Locale.SIMPLIFIED_CHINESE
            else -> {
                val systemLocales = Resources.getSystem().configuration.locales
                if (!systemLocales.isEmpty) {
                    systemLocales.get(0) ?: Locale.getDefault()
                } else {
                    Locale.getDefault()
                }
            }
        }
    }

    fun wrapContext(base: Context, languageMode: String): Context {
        val locale = resolveLocale(languageMode)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    /**
     * Wraps [context] using its clean [Context.getApplicationContext] so Activity-level
     * `mOverrideConfiguration` never leaks across runtime language switches or dialogs.
     */
    fun wrapContextFromApplication(context: Context, languageMode: String): Context {
        val appContext = context.applicationContext ?: context
        return wrapContext(appContext, languageMode)
    }

    fun readSavedLanguageMode(context: Context): String {
        return normalize(prefs(context).getString(KEY_LANGUAGE_MODE, LANGUAGE_SYSTEM))
    }

    fun saveLanguageMode(context: Context, mode: String) {
        val normalized = normalize(mode)
        prefs(context).edit()
            .putString(KEY_LANGUAGE_MODE, normalized)
            .apply()
    }

    fun applyPlatformLocalesIfSupported(context: Context, languageMode: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val normalized = normalize(languageMode)
        runCatching {
            val targetContext = context.applicationContext ?: context
            val localeManager = targetContext.getSystemService(LocaleManager::class.java) ?: return
            val targetLocales = when (normalized) {
                LANGUAGE_EN -> LocaleList(Locale.ENGLISH)
                LANGUAGE_ZH -> LocaleList(Locale.SIMPLIFIED_CHINESE)
                else -> LocaleList.getEmptyLocaleList()
            }
            if (localeManager.applicationLocales != targetLocales) {
                localeManager.applicationLocales = targetLocales
            }
        }
    }

    private fun prefs(context: Context): SharedPreferences {
        val targetContext = context.applicationContext ?: context
        return targetContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
