package com.sentinel.recorder.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sentinel.recorder.config.AppLocaleManager

/**
 * Neo Kinpaku color tokens translated from DESIGN.md.
 * Restraint in chrome, deliberate warmth in lacquer/paper surfaces,
 * kinpaku gold as primary brand anchor, and verdigris patina as secondary state signal.
 */
object SentinelPalette {
    // Brand anchors
    val KinpakuGold = Color(0xFFE8B84B)
    val KinpakuGoldDeep = Color(0xFFA87B1E)
    val DarkInk = Color(0xFF1C1B17)
    val VerdigrisPatina = Color(0xFF5DB3AA)
    val VerdigrisPatinaDeep = Color(0xFF2B7A72)
    val Vermilion = Color(0xFFD4623F)
    val VermilionLight = Color(0xFFC24A2A)
    val SuccessMoss = Color(0xFF4F9D69)

    // Dark lacquer surfaces
    val LacquerBlack = Color(0xFF11110F)
    val LacquerDeep = Color(0xFF0A0A09)
    val RaisedLacquer = Color(0xFF1B1A17)
    val Graphite = Color(0xFF24231F)
    val Graphite2 = Color(0xFF2E2D28)
    val Champagne = Color(0xFFEAEAE6)
    val TextWarm = Color(0xFFDCDCD7)
    val TextMuted = Color(0xFFA3A29C)
    val HairlineDark = Color(0x2ECCCCCC)

    // Light warm paper surfaces
    val LightPaper = Color(0xFFF7F5EF)
    val LightPaperRaised = Color(0xFFFCFBF8)
    val LightGraphite = Color(0xFFECE9E0)
    val LightInk = Color(0xFF22201C)
    val LightMuted = Color(0xFF66635B)
    val HairlineLight = Color(0x24292722)
}

private val DarkColorScheme = darkColorScheme(
    primary = SentinelPalette.KinpakuGold,
    onPrimary = SentinelPalette.DarkInk,
    primaryContainer = Color(0xFF332914),
    onPrimaryContainer = SentinelPalette.KinpakuGold,
    secondary = SentinelPalette.VerdigrisPatina,
    onSecondary = SentinelPalette.DarkInk,
    secondaryContainer = Color(0xFF162C29),
    onSecondaryContainer = SentinelPalette.VerdigrisPatina,
    tertiary = SentinelPalette.KinpakuGoldDeep,
    onTertiary = SentinelPalette.Champagne,
    tertiaryContainer = Color(0xFF2B2212),
    onTertiaryContainer = Color(0xFFEBD292),
    error = SentinelPalette.Vermilion,
    onError = SentinelPalette.LacquerDeep,
    errorContainer = Color(0xFF351911),
    onErrorContainer = Color(0xFFF2B6A3),
    background = SentinelPalette.LacquerBlack,
    onBackground = SentinelPalette.Champagne,
    surface = SentinelPalette.LacquerBlack,
    onSurface = SentinelPalette.TextWarm,
    surfaceVariant = SentinelPalette.Graphite,
    onSurfaceVariant = SentinelPalette.TextMuted,
    surfaceContainerLowest = SentinelPalette.LacquerDeep,
    surfaceContainerLow = SentinelPalette.RaisedLacquer,
    surfaceContainer = SentinelPalette.RaisedLacquer,
    surfaceContainerHigh = SentinelPalette.Graphite,
    surfaceContainerHighest = SentinelPalette.Graphite2,
    outline = SentinelPalette.TextMuted.copy(alpha = 0.45f),
    outlineVariant = SentinelPalette.HairlineDark,
)

private val LightColorScheme = lightColorScheme(
    // Gold-By-Size-On-Paper rule: small accent text/links on paper use VerdigrisPatinaDeep
    // for strong legibility, while brand-bearing CTA fills use KinpakuGold + DarkInk explicitly.
    primary = SentinelPalette.VerdigrisPatinaDeep,
    onPrimary = SentinelPalette.LightPaperRaised,
    primaryContainer = Color(0xFFD8EBE8),
    onPrimaryContainer = Color(0xFF133B37),
    secondary = SentinelPalette.KinpakuGoldDeep,
    onSecondary = SentinelPalette.LightPaperRaised,
    secondaryContainer = Color(0xFFF3E8CE),
    onSecondaryContainer = Color(0xFF3F2E0A),
    tertiary = SentinelPalette.KinpakuGoldDeep,
    onTertiary = SentinelPalette.LightPaperRaised,
    tertiaryContainer = Color(0xFFF5ECD6),
    onTertiaryContainer = Color(0xFF42300A),
    error = SentinelPalette.VermilionLight,
    onError = SentinelPalette.LightPaperRaised,
    errorContainer = Color(0xFFF9E2DB),
    onErrorContainer = Color(0xFF5A1D0D),
    background = SentinelPalette.LightPaper,
    onBackground = SentinelPalette.LightInk,
    surface = SentinelPalette.LightPaper,
    onSurface = SentinelPalette.LightInk,
    surfaceVariant = SentinelPalette.LightGraphite,
    onSurfaceVariant = SentinelPalette.LightMuted,
    surfaceContainerLowest = SentinelPalette.LightPaperRaised,
    surfaceContainerLow = SentinelPalette.LightPaperRaised,
    surfaceContainer = SentinelPalette.LightPaperRaised,
    surfaceContainerHigh = SentinelPalette.LightGraphite,
    surfaceContainerHighest = Color(0xFFE3DFD4),
    outline = SentinelPalette.LightMuted.copy(alpha = 0.45f),
    outlineVariant = SentinelPalette.HairlineLight,
)

val SentinelTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.15.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.4.sp,
    ),
)

val LocalIsDarkTheme = staticCompositionLocalOf { false }
val LocalAppLanguageMode = staticCompositionLocalOf { AppLocaleManager.LANGUAGE_SYSTEM }
val LocalSystemLocaleEpoch = staticCompositionLocalOf { 0 }

/**
 * Provides localized [LocalContext] and [LocalConfiguration] derived from the clean
 * Application context so runtime language changes apply immediately inside both
 * main screens and separate Dialog/BottomSheet windows.
 */
@Composable
fun ProvideAppLocale(
    languageMode: String = LocalAppLanguageMode.current,
    content: @Composable () -> Unit,
) {
    val normalizedMode = AppLocaleManager.normalize(languageMode)
    val baseContext = LocalContext.current
    val appCtx = baseContext.applicationContext ?: baseContext
    val epoch = LocalSystemLocaleEpoch.current
    val localizedContext = remember(appCtx, normalizedMode, epoch) {
        AppLocaleManager.wrapContextFromApplication(appCtx, normalizedMode)
    }
    CompositionLocalProvider(
        LocalAppLanguageMode provides normalizedMode,
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedContext.resources.configuration,
        content = content,
    )
}

@Composable
fun SentinelTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SentinelTypography,
            content = content,
        )
    }
}
