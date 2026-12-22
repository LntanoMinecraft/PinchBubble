package com.lntano.pinchbubble.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.lntano.pinchbubble.data.ThemeMode
import com.lntano.pinchbubble.data.UiAppearance
import java.io.File

data class AccentPalette(
    val swatch: Color,
    val light: ColorScheme,
    val dark: ColorScheme,
)

/**
 * 7 色内置主题色盘（关闭动态取色或手动覆写时生效），全局阶梯色调表面无 1dp 描边。
 */
val BuiltInPalettes: List<AccentPalette> = listOf(
    // 0. Google Blue
    AccentPalette(
        swatch = Color(0xFF4285F4),
        light = lightColorScheme(
            primary = Color(0xFF1A5CC8),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFD8E5FF),
            onPrimaryContainer = Color(0xFF001B46),
            secondary = Color(0xFF4F5E7D),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFD9E3F8),
            onSecondaryContainer = Color(0xFF101C36),
            tertiary = Color(0xFF6A558E),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFECDCFF),
            onTertiaryContainer = Color(0xFF241146),
            surface = Color(0xFFF7F9FF),
            onSurface = Color(0xFF181C24),
            onSurfaceVariant = Color(0xFF444854),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF0F4FC),
            surfaceContainer = Color(0xFFE9EEF8),
            surfaceContainerHigh = Color(0xFFE2E8F4),
            surfaceContainerHighest = Color(0xFFDCE2EE),
        ),
        dark = darkColorScheme(
            primary = Color(0xFFADC7FF),
            onPrimary = Color(0xFF002E6E),
            primaryContainer = Color(0xFF00449B),
            onPrimaryContainer = Color(0xFFD8E5FF),
            secondary = Color(0xFFBCC7E2),
            onSecondary = Color(0xFF263149),
            secondaryContainer = Color(0xFF3C4761),
            onSecondaryContainer = Color(0xFFD9E3F8),
            tertiary = Color(0xFFD5BDFE),
            onTertiary = Color(0xFF3A275C),
            tertiaryContainer = Color(0xFF513D75),
            onTertiaryContainer = Color(0xFFECDCFF),
            surface = Color(0xFF111319),
            onSurface = Color(0xFFE2E5EE),
            onSurfaceVariant = Color(0xFFC3C6D2),
            surfaceContainerLowest = Color(0xFF0C0E13),
            surfaceContainerLow = Color(0xFF181B22),
            surfaceContainer = Color(0xFF1D2028),
            surfaceContainerHigh = Color(0xFF262A34),
            surfaceContainerHighest = Color(0xFF303540),
        ),
    ),
    // 1. Cyan / Teal
    AccentPalette(
        swatch = Color(0xFF00897B),
        light = lightColorScheme(
            primary = Color(0xFF006A60),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFF9DF2E5),
            onPrimaryContainer = Color(0xFF00201C),
            secondary = Color(0xFF4A635F),
            secondaryContainer = Color(0xFFCCE8E3),
            onSecondaryContainer = Color(0xFF05201D),
            surface = Color(0xFFF4FBF9),
            onSurface = Color(0xFF161D1C),
            onSurfaceVariant = Color(0xFF3F4947),
            surfaceContainerLow = Color(0xFFEEF5F3),
            surfaceContainer = Color(0xFFE8EFED),
            surfaceContainerHigh = Color(0xFFE2EAE7),
            surfaceContainerHighest = Color(0xFFDCE4E2),
        ),
        dark = darkColorScheme(
            primary = Color(0xFF81D5C9),
            onPrimary = Color(0xFF003731),
            primaryContainer = Color(0xFF005048),
            onPrimaryContainer = Color(0xFF9DF2E5),
            secondary = Color(0xFFB1CCC7),
            secondaryContainer = Color(0xFF334B47),
            onSecondaryContainer = Color(0xFFCCE8E3),
            surface = Color(0xFF0E1514),
            onSurface = Color(0xFFDDE4E2),
            onSurfaceVariant = Color(0xFFBEC9C6),
            surfaceContainerLow = Color(0xFF161D1C),
            surfaceContainer = Color(0xFF1B2221),
            surfaceContainerHigh = Color(0xFF252D2B),
            surfaceContainerHighest = Color(0xFF2F3736),
        ),
    ),
    // 2. Emerald
    AccentPalette(
        swatch = Color(0xFF2E7D32),
        light = lightColorScheme(
            primary = Color(0xFF2B6B30),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFAEF4AA),
            onPrimaryContainer = Color(0xFF002206),
            secondary = Color(0xFF526350),
            secondaryContainer = Color(0xFFD5E8D0),
            onSecondaryContainer = Color(0xFF101F10),
            surface = Color(0xFFF6FBF3),
            onSurface = Color(0xFF181D17),
            onSurfaceVariant = Color(0xFF424940),
            surfaceContainerLow = Color(0xFFF0F5ED),
            surfaceContainer = Color(0xFFEAEFE7),
            surfaceContainerHigh = Color(0xFFE4EAE1),
            surfaceContainerHighest = Color(0xFFDFE4DC),
        ),
        dark = darkColorScheme(
            primary = Color(0xFF93D790),
            onPrimary = Color(0xFF00390C),
            primaryContainer = Color(0xFF11521A),
            onPrimaryContainer = Color(0xFFAEF4AA),
            secondary = Color(0xFFB9CCB4),
            secondaryContainer = Color(0xFF3B4B39),
            onSecondaryContainer = Color(0xFFD5E8D0),
            surface = Color(0xFF10150F),
            onSurface = Color(0xFFE0E4DC),
            onSurfaceVariant = Color(0xFFC2C9BD),
            surfaceContainerLow = Color(0xFF181D17),
            surfaceContainer = Color(0xFF1C221B),
            surfaceContainerHigh = Color(0xFF262C25),
            surfaceContainerHighest = Color(0xFF313730),
        ),
    ),
    // 3. Amber Gold
    AccentPalette(
        swatch = Color(0xFFE69500),
        light = lightColorScheme(
            primary = Color(0xFF835400),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFFFDDB2),
            onPrimaryContainer = Color(0xFF2A1800),
            secondary = Color(0xFF705B40),
            secondaryContainer = Color(0xFFFBDDBC),
            onSecondaryContainer = Color(0xFF271905),
            surface = Color(0xFFFFF8F2),
            onSurface = Color(0xFF201B14),
            onSurfaceVariant = Color(0xFF504538),
            surfaceContainerLow = Color(0xFFFAF2E8),
            surfaceContainer = Color(0xFFF4ECE2),
            surfaceContainerHigh = Color(0xFFEEE6DC),
            surfaceContainerHighest = Color(0xFFE8E0D6),
        ),
        dark = darkColorScheme(
            primary = Color(0xFFFFB952),
            onPrimary = Color(0xFF462B00),
            primaryContainer = Color(0xFF633F00),
            onPrimaryContainer = Color(0xFFFFDDB2),
            secondary = Color(0xFFDEC2A1),
            secondaryContainer = Color(0xFF57432A),
            onSecondaryContainer = Color(0xFFFBDDBC),
            surface = Color(0xFF17130D),
            onSurface = Color(0xFFECE1D6),
            onSurfaceVariant = Color(0xFFD4C4B4),
            surfaceContainerLow = Color(0xFF201B14),
            surfaceContainer = Color(0xFF251F18),
            surfaceContainerHigh = Color(0xFF2F2921),
            surfaceContainerHighest = Color(0xFF3B342B),
        ),
    ),
    // 4. Coral Rose
    AccentPalette(
        swatch = Color(0xFFE05263),
        light = lightColorScheme(
            primary = Color(0xFFB32944),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFFFD9DD),
            onPrimaryContainer = Color(0xFF3F0012),
            secondary = Color(0xFF76565A),
            secondaryContainer = Color(0xFFFFD9DD),
            onSecondaryContainer = Color(0xFF2C1518),
            surface = Color(0xFFFFF8F7),
            onSurface = Color(0xFF22191A),
            onSurfaceVariant = Color(0xFF524345),
            surfaceContainerLow = Color(0xFFFDF1F1),
            surfaceContainer = Color(0xFFF7EBEB),
            surfaceContainerHigh = Color(0xFFF1E5E5),
            surfaceContainerHighest = Color(0xFFEBDEDF),
        ),
        dark = darkColorScheme(
            primary = Color(0xFFFFB2BC),
            onPrimary = Color(0xFF67001F),
            primaryContainer = Color(0xFF900D2E),
            onPrimaryContainer = Color(0xFFFFD9DD),
            secondary = Color(0xFFE5BDC1),
            secondaryContainer = Color(0xFF5C3F43),
            onSecondaryContainer = Color(0xFFFFD9DD),
            surface = Color(0xFF191112),
            onSurface = Color(0xFFEFDFDF),
            onSurfaceVariant = Color(0xFFD7C1C3),
            surfaceContainerLow = Color(0xFF22191A),
            surfaceContainer = Color(0xFF271D1E),
            surfaceContainerHigh = Color(0xFF322728),
            surfaceContainerHighest = Color(0xFF3D3233),
        ),
    ),
    // 5. Indigo Violet
    AccentPalette(
        swatch = Color(0xFF7C5CFF),
        light = lightColorScheme(
            primary = Color(0xFF583ED6),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE5DEFF),
            onPrimaryContainer = Color(0xFF170065),
            secondary = Color(0xFF5F5C71),
            secondaryContainer = Color(0xFFE5DFF9),
            onSecondaryContainer = Color(0xFF1C192B),
            surface = Color(0xFFFBF8FF),
            onSurface = Color(0xFF1C1B22),
            onSurfaceVariant = Color(0xFF474650),
            surfaceContainerLow = Color(0xFFF5F2FC),
            surfaceContainer = Color(0xFFEFECF6),
            surfaceContainerHigh = Color(0xFFE9E6F0),
            surfaceContainerHighest = Color(0xFFE4E0EB),
        ),
        dark = darkColorScheme(
            primary = Color(0xFFC8BFFF),
            onPrimary = Color(0xFF29009F),
            primaryContainer = Color(0xFF4020BD),
            onPrimaryContainer = Color(0xFFE5DEFF),
            secondary = Color(0xFFC9C3DC),
            secondaryContainer = Color(0xFF474459),
            onSecondaryContainer = Color(0xFFE5DFF9),
            surface = Color(0xFF13131A),
            onSurface = Color(0xFFE5E1EC),
            onSurfaceVariant = Color(0xFFC8C5D2),
            surfaceContainerLow = Color(0xFF1C1B22),
            surfaceContainer = Color(0xFF201F27),
            surfaceContainerHigh = Color(0xFF2A2932),
            surfaceContainerHighest = Color(0xFF35343D),
        ),
    ),
    // 6. Slate Neutral
    AccentPalette(
        swatch = Color(0xFF546E7A),
        light = lightColorScheme(
            primary = Color(0xFF3D5A68),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFC5E3F2),
            onPrimaryContainer = Color(0xFF001E2B),
            secondary = Color(0xFF506068),
            secondaryContainer = Color(0xFFD4E5EE),
            onSecondaryContainer = Color(0xFF0D1D24),
            surface = Color(0xFFF6FAFC),
            onSurface = Color(0xFF181C1E),
            onSurfaceVariant = Color(0xFF41484C),
            surfaceContainerLow = Color(0xFFF0F4F6),
            surfaceContainer = Color(0xFFEAEFF1),
            surfaceContainerHigh = Color(0xFFE4E9EC),
            surfaceContainerHighest = Color(0xFFDFE4E6),
        ),
        dark = darkColorScheme(
            primary = Color(0xFFA9C7D6),
            onPrimary = Color(0xFF0C2E3C),
            primaryContainer = Color(0xFF254350),
            onPrimaryContainer = Color(0xFFC5E3F2),
            secondary = Color(0xFFB8C9D2),
            secondaryContainer = Color(0xFF394951),
            onSecondaryContainer = Color(0xFFD4E5EE),
            surface = Color(0xFF101416),
            onSurface = Color(0xFFE0E3E5),
            onSurfaceVariant = Color(0xFFC1C7CB),
            surfaceContainerLow = Color(0xFF181C1E),
            surfaceContainer = Color(0xFF1C2023),
            surfaceContainerHigh = Color(0xFF262B2D),
            surfaceContainerHighest = Color(0xFF313538),
        ),
    ),
)

@OptIn(ExperimentalTextApi::class)
private fun resolveExpressiveFontFamily(): FontFamily {
    val candidates = listOf(
        "/system/fonts/GoogleSansFlex-Regular.ttf",
        "/system/fonts/GoogleSansFlex.ttf",
        "/product/fonts/GoogleSansFlex-Regular.ttf",
    )
    val fontFile = candidates.asSequence().map(::File).firstOrNull { it.exists() && it.canRead() }
        ?: return FontFamily.SansSerif

    return runCatching {
        FontFamily(
            Font(
                file = fontFile,
                weight = FontWeight.Normal,
                variationSettings = FontVariation.Settings(
                    FontVariation.weight(400),
                    FontVariation.Setting("ROND", 100f),
                ),
            ),
            Font(
                file = fontFile,
                weight = FontWeight.Medium,
                variationSettings = FontVariation.Settings(
                    FontVariation.weight(500),
                    FontVariation.Setting("ROND", 100f),
                ),
            ),
            Font(
                file = fontFile,
                weight = FontWeight.SemiBold,
                variationSettings = FontVariation.Settings(
                    FontVariation.weight(600),
                    FontVariation.Setting("ROND", 100f),
                ),
            ),
            Font(
                file = fontFile,
                weight = FontWeight.Bold,
                variationSettings = FontVariation.Settings(
                    FontVariation.weight(700),
                    FontVariation.Setting("ROND", 100f),
                ),
            ),
        )
    }.getOrDefault(FontFamily.SansSerif)
}

private fun buildExpressiveTypography(fontFamily: FontFamily): Typography {
    val base = Typography()
    return base.copy(
        headlineMedium = base.headlineMedium.copy(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        ),
        titleLarge = base.titleLarge.copy(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
        ),
        titleMedium = base.titleMedium.copy(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
        ),
        bodyLarge = base.bodyLarge.copy(fontFamily = fontFamily),
        bodyMedium = base.bodyMedium.copy(fontFamily = fontFamily),
        bodySmall = base.bodySmall.copy(fontFamily = fontFamily),
        labelLarge = base.labelLarge.copy(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
        ),
        labelMedium = base.labelMedium.copy(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
        ),
        labelSmall = base.labelSmall.copy(
            fontFamily = fontFamily,
            fontFeatureSettings = "tnum",
        ),
    )
}

fun TextStyle.tabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
fun PinchBubbleTheme(
    appearance: UiAppearance,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (appearance.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context: Context = LocalContext.current
    val colorScheme = if (appearance.dynamicColor) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val palette = BuiltInPalettes[appearance.paletteIndex.coerceIn(0, BuiltInPalettes.lastIndex)]
        if (darkTheme) palette.dark else palette.light
    }

    val fontFamily = remember { resolveExpressiveFontFamily() }
    val typography = remember(fontFamily) { buildExpressiveTypography(fontFamily) }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = content,
    )
}
