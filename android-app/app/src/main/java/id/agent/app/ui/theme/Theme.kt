package id.agent.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// ---------------------------------------------------------------------------
// Palet gelap "midnight glass" dan terang "soft paper"
// ---------------------------------------------------------------------------

val Ink = Color(0xFF070B14)
val InkSurface = Color(0xFF0F1626)
val InkElevated = Color(0xFF151E33)
val InkOutline = Color(0xFF243050)
val AccentBlue = Color(0xFF4F7CFF)
val AccentTeal = Color(0xFF2DD4BF)
val AccentViolet = Color(0xFF9B7BFF)
val AccentAmber = Color(0xFFFBBF24)
val AccentRose = Color(0xFFFB7185)
val AccentGreen = Color(0xFF34D399)
val TextMuted = Color(0xFF94A3B8)

val Paper = Color(0xFFF6F8FC)
val PaperSurface = Color(0xFFFFFFFF)
val PaperElevated = Color(0xFFEEF2FA)
val PaperOutline = Color(0xFFD5DCEB)
val PaperText = Color(0xFF0F172A)
val PaperMuted = Color(0xFF5B6779)

private val DarkColors = darkColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E2B52),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = AccentTeal,
    onSecondary = Color(0xFF04201C),
    secondaryContainer = Color(0xFF123A38),
    onSecondaryContainer = Color(0xFFC5F5EE),
    tertiary = AccentViolet,
    onTertiary = Color(0xFF160A33),
    tertiaryContainer = Color(0xFF2B2152),
    onTertiaryContainer = Color(0xFFE8DEFF),
    background = Ink,
    onBackground = Color(0xFFE8ECF6),
    surface = InkSurface,
    onSurface = Color(0xFFE8ECF6),
    surfaceVariant = InkElevated,
    onSurfaceVariant = Color(0xFFB4BFD6),
    outline = InkOutline,
    outlineVariant = Color(0xFF1B2540),
    error = AccentRose,
    onError = Color(0xFF2B0710),
    errorContainer = Color(0xFF4A1420),
    onErrorContainer = Color(0xFFFFD9DF),
    surfaceContainer = InkSurface,
    surfaceContainerHigh = InkElevated,
    surfaceContainerHighest = Color(0xFF1A2540),
    surfaceContainerLow = Color(0xFF0C1220),
    surfaceContainerLowest = Color(0xFF080D18)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF355CE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE6FF),
    onPrimaryContainer = Color(0xFF0E1E52),
    secondary = Color(0xFF0E8F80),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8F3EC),
    onSecondaryContainer = Color(0xFF04302B),
    tertiary = Color(0xFF6B4FD8),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE7DFFF),
    onTertiaryContainer = Color(0xFF1E0F52),
    background = Paper,
    onBackground = PaperText,
    surface = PaperSurface,
    onSurface = PaperText,
    surfaceVariant = PaperElevated,
    onSurfaceVariant = PaperMuted,
    outline = PaperOutline,
    outlineVariant = Color(0xFFE3E8F2),
    error = Color(0xFFD23B52),
    onError = Color.White,
    errorContainer = Color(0xFFFFE0E5),
    onErrorContainer = Color(0xFF4A0A16),
    surfaceContainer = PaperSurface,
    surfaceContainerHigh = PaperElevated,
    surfaceContainerHighest = Color(0xFFE6ECF6),
    surfaceContainerLow = Color(0xFFF1F4FA),
    surfaceContainerLowest = Color.White
)

private val AgentTypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
)

/** Warna khusus komponen (glass, diff, chip) yang mengikuti mode gelap/terang. */
data class AgentPalette(
    val isDark: Boolean,
    val glass: Color,
    val glassBorder: Color,
    val codeBg: Color,
    val codeBorder: Color,
    val diffAddBg: Color,
    val diffAddText: Color,
    val diffDelBg: Color,
    val diffDelText: Color,
    val userBubble: Color,
    val userBubbleText: Color,
    val accent: Color,
    val accentSecond: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val muted: Color
)

val LocalAgentPalette = androidx.compose.runtime.staticCompositionLocalOf {
    AgentPalette(
        isDark = true, glass = Color(0xCC0F1626), glassBorder = Color(0x33FFFFFF), codeBg = Color(0xFF0A1120),
        codeBorder = Color(0xFF1E2B4A), diffAddBg = Color(0xFF0E2E22), diffAddText = Color(0xFF7DF0B8),
        diffDelBg = Color(0xFF3A1420), diffDelText = Color(0xFFFF9DB0), userBubble = Color(0xFF1C2B55),
        userBubbleText = Color(0xFFE8ECF6), accent = AccentBlue, accentSecond = AccentTeal, success = AccentGreen,
        warning = AccentAmber, danger = AccentRose, muted = TextMuted
    )
}

@Composable
fun AgentTheme(themeMode: String = "system", content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val useDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colors = when {
        useDynamic && dark -> dynamicDarkColorScheme(context)
        useDynamic -> dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    // Dynamic Material You tetap dihormati, tetapi aksen utama dipertahankan agar konsisten.
    val merged = colors.copy(
        primary = if (dark) AccentBlue else Color(0xFF355CE0),
        secondary = if (dark) AccentTeal else Color(0xFF0E8F80),
        background = if (dark) Ink else Paper,
        surface = if (dark) InkSurface else PaperSurface
    )
    val palette = if (dark) AgentPalette(
        isDark = true,
        glass = Color(0xCC0F1626),
        glassBorder = Color(0x26FFFFFF),
        codeBg = Color(0xFF0A1120),
        codeBorder = Color(0xFF1E2B4A),
        diffAddBg = Color(0xFF0E2E22),
        diffAddText = Color(0xFF7DF0B8),
        diffDelBg = Color(0xFF3A1420),
        diffDelText = Color(0xFFFF9DB0),
        userBubble = Color(0xFF1B2A54),
        userBubbleText = Color(0xFFE8ECF6),
        accent = AccentBlue,
        accentSecond = AccentTeal,
        success = AccentGreen,
        warning = AccentAmber,
        danger = AccentRose,
        muted = TextMuted
    ) else AgentPalette(
        isDark = false,
        glass = Color(0xE6FFFFFF),
        glassBorder = Color(0x1F0F172A),
        codeBg = Color(0xFFF1F4FA),
        codeBorder = Color(0xFFD5DCEB),
        diffAddBg = Color(0xFFE3F8EC),
        diffAddText = Color(0xFF0B6B3A),
        diffDelBg = Color(0xFFFDE7EB),
        diffDelText = Color(0xFFA3122B),
        userBubble = Color(0xFF355CE0),
        userBubbleText = Color.White,
        accent = Color(0xFF355CE0),
        accentSecond = Color(0xFF0E8F80),
        success = Color(0xFF0E9F6E),
        warning = Color(0xFFB7791F),
        danger = Color(0xFFD23B52),
        muted = PaperMuted
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalAgentPalette provides palette
    ) {
        MaterialTheme(
            colorScheme = merged,
            typography = AgentTypography,
            shapes = androidx.compose.material3.Shapes(
                extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                large = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
                extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
            ),
            content = content
        )
    }
}

/** Font monospace untuk blok kode. */
val MonoFont = FontFamily.Monospace
