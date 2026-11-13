@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.grappin.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.data.ThemeMode

/** Design tokens beyond what Material 3's colour scheme names. */
@Immutable
class GrappinColors(
    val dark: Boolean,
    val navy: Color,
    val amber: Color,
    val onAmber: Color,
    val ink: Color,
    val ground: Color,
    val card: Color,
    /** Secondary surface: buttons on cards, tracks, segmented controls. */
    val surface2: Color,
    val muted: Color,
    val success: Color,
    val successSoft: Color,
    val error: Color,
    val chip: Color,
    val onChip: Color,
    val chipSelected: Color,
    val onChipSelected: Color,
    val divider: Color,
    val bannerBg: Color,
    val bannerBorder: Color,
    val onBanner: Color,
    val onBannerMuted: Color,
    /** Filled controls (checkbox, primary button) and the text on them. */
    val accent: Color,
    val onAccent: Color,
    val field: Color,
    val fieldBorder: Color,
    /** Failed downloads: tinted card, the text on it (4.5:1) and a filled button that carries white text. */
    val errorSoft: Color,
    val onErrorSoft: Color,
    val errorStrong: Color,
    /** Text on [successSoft] (4.5:1). */
    val onSuccessSoft: Color,
    /** Quiet filled circle behind a primary row action (play), and the background of a selected row. */
    val accentSoft: Color,
    val selectedTint: Color,
)

val LightGrappin = GrappinColors(
    dark = false, navy = Color(0xFF1D2B6B), amber = Color(0xFFFFB547), onAmber = Color(0xFF3A2600), ink = Color(0xFF0E1220),
    ground = Color(0xFFF2F3F7), card = Color(0xFFFFFFFF), surface2 = Color(0xFFE9EBF1), muted = Color(0xFF5A6072),
    success = Color(0xFF46C77A), successSoft = Color(0xFFE4F4EC), error = Color(0xFFE5484D),
    chip = Color(0xFFECEEF4), onChip = Color(0xFF2A3042), chipSelected = Color(0xFF0E1220), onChipSelected = Color.White,
    divider = Color(0xFFF0F1F5), bannerBg = Color(0xFFFFF4E0), bannerBorder = Color(0xFFFFE1A8),
    onBanner = Color(0xFF3A2600), onBannerMuted = Color(0xFF6B5320),
    accent = Color(0xFF1D2B6B), onAccent = Color.White, field = Color(0xFFF7F8FB), fieldBorder = Color(0xFFE1E4EC),
    errorSoft = Color(0xFFFDECEC), onErrorSoft = Color(0xFF8F1D22), errorStrong = Color(0xFFB3262B), onSuccessSoft = Color(0xFF1E6B3A),
    accentSoft = Color(0xFFE3E8FF), selectedTint = Color(0xFFEEF1FD),
)

val DarkGrappin = GrappinColors(
    dark = true, navy = Color(0xFF1D2B6B), amber = Color(0xFFFFB547), onAmber = Color(0xFF1A1305), ink = Color(0xFFF2F3F7),
    ground = Color(0xFF000000), card = Color(0xFF14161E), surface2 = Color(0xFF262A38), muted = Color(0xFF9AA0B4),
    success = Color(0xFF46C77A), successSoft = Color(0xFF12341F), error = Color(0xFFE5484D),
    chip = Color(0xFF262A38), onChip = Color(0xFFF2F3F7), chipSelected = Color(0xFFFFB547), onChipSelected = Color(0xFF1A1305),
    divider = Color(0xFF1F222D), bannerBg = Color(0xFF2A2110), bannerBorder = Color(0xFF4A3A14),
    onBanner = Color(0xFFFFE1A8), onBannerMuted = Color(0xFFCDB27A),
    accent = Color(0xFFFFB547), onAccent = Color(0xFF1A1305), field = Color(0xFF0C0E14), fieldBorder = Color(0xFF2A2E3D),
    errorSoft = Color(0xFF2E1416), onErrorSoft = Color(0xFFFFB4B7), errorStrong = Color(0xFFB3262B), onSuccessSoft = Color(0xFF7FE0A5),
    accentSoft = Color(0xFF262A38), selectedTint = Color(0xFF1C2347),
)

val LocalGrappin = staticCompositionLocalOf { LightGrappin }

/** Shortcut: `grappin.card`, `grappin.muted`... */
val grappin: GrappinColors
    @Composable @ReadOnlyComposable get() = LocalGrappin.current

private fun figtree(w: Int) = Font(R.font.figtree, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Figtree = FontFamily(figtree(400), figtree(500), figtree(600), figtree(700), figtree(800))

/** Tabular numbers keep speeds, sizes and ETAs from jittering while they change. */
private fun TextStyle.fig() = copy(fontFamily = Figtree, fontFeatureSettings = "tnum")

private fun grappinTypography(): Typography {
    val t = Typography()
    return Typography(
        displayLarge = t.displayLarge.fig(), displayMedium = t.displayMedium.fig(), displaySmall = t.displaySmall.fig(),
        headlineLarge = t.headlineLarge.fig(), headlineMedium = t.headlineMedium.fig(), headlineSmall = t.headlineSmall.fig(),
        titleLarge = t.titleLarge.fig().copy(fontWeight = FontWeight.ExtraBold),
        titleMedium = t.titleMedium.fig().copy(fontWeight = FontWeight.Bold),
        titleSmall = t.titleSmall.fig().copy(fontWeight = FontWeight.Bold),
        bodyLarge = t.bodyLarge.fig(), bodyMedium = t.bodyMedium.fig(), bodySmall = t.bodySmall.fig(),
        labelLarge = t.labelLarge.fig().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = t.labelMedium.fig().copy(fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.fig(),
    )
}

object GrappinType {
    /** Large screen title: 34sp, weight 800. */
    val LargeTitle = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.02).em, fontFeatureSettings = "tnum")
    val Subtitle = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.02.em, fontFeatureSettings = "tnum")
    val SectionLabel = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 0.04.em)
    val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 21.sp)
}

@Composable
fun GrappinTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val g = if (dark) DarkGrappin else LightGrappin
    val scheme = if (dark) darkColorScheme(
        primary = g.amber, onPrimary = g.onAmber, primaryContainer = g.surface2, onPrimaryContainer = g.ink,
        secondary = g.muted, onSecondary = g.ground, tertiary = g.success,
        background = g.ground, onBackground = g.ink, surface = g.card, onSurface = g.ink,
        surfaceVariant = g.surface2, onSurfaceVariant = g.muted, surfaceContainer = g.card, surfaceContainerHigh = g.surface2,
        surfaceContainerHighest = g.surface2, surfaceContainerLow = g.card, surfaceContainerLowest = g.ground,
        outline = g.muted, outlineVariant = g.fieldBorder, error = g.error, onError = Color.White,
    ) else lightColorScheme(
        primary = g.navy, onPrimary = Color.White, primaryContainer = Color(0xFFE3E8FF), onPrimaryContainer = g.navy,
        secondary = g.muted, onSecondary = Color.White, tertiary = g.success,
        background = g.ground, onBackground = g.ink, surface = g.card, onSurface = g.ink,
        surfaceVariant = g.surface2, onSurfaceVariant = g.muted, surfaceContainer = g.card, surfaceContainerHigh = g.card,
        surfaceContainerHighest = g.surface2, surfaceContainerLow = g.card, surfaceContainerLowest = g.card,
        outline = Color(0xFF8A90A2), outlineVariant = g.fieldBorder, error = g.error, onError = Color.White,
    )
    CompositionLocalProvider(LocalGrappin provides g) {
        MaterialTheme(colorScheme = scheme, typography = grappinTypography()) {
            // Screens paint their own ground with Modifier.background instead of a Surface, so nothing sets the
            // content colour: Text without an explicit colour would fall back to black, invisible in dark mode.
            CompositionLocalProvider(LocalContentColor provides g.ink, content = content)
        }
    }
}
