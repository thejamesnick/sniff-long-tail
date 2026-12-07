package app.sniff.ui

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Sniff brand kit v1 (brand/Sniff-Brand-Kit/03-Brand-System): charcoal surfaces, one orange for the main
 * action, cream for text and Sell. Safety colours are reserved for safety states only.
 */
object Sniff {
    val Ink = Color(0xFF0A0F14)
    val S1 = Color(0xFF111821)
    val S2 = Color(0xFF17212C)
    val S3 = Color(0xFF1D2935)
    val Line = Color(0xFF223040)
    val Divider = Color(0xFF16202A)
    val Edge = Color(0xFF34465A)
    val Cream = Color(0xFFF6F1E8)
    val Text = Color(0xFFE9EEF2)
    val Slate = Color(0xFF8F959D)     // 6.5:1 on Ink
    val Dim = Color(0xFF6B7480)
    val Orange = Color(0xFFFF873C)
    val OnOrange = Color(0xFF1A0D04)
    val OrangeTint = Color(0x24FF873C)

    // Safety states: never decoration
    val Ok = Color(0xFF2EE6B6)
    val Careful = Color(0xFFFFD447)
    val Danger = Color(0xFFFF526C)
    val Unknown = Color(0xFF9AA1AB)

    // Price movement: softer, text only, so it can't be mistaken for a safety badge
    val Up = Color(0xFF7FD1AE)
    val Down = Color(0xFFF2919E)
}

// Variable fonts: each weight needs its own explicit axis setting.
@OptIn(ExperimentalTextApi::class)
private fun vf(res: Int, w: FontWeight) = Font(res, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))

val Manrope = FontFamily(vf(R.font.manrope, FontWeight.Bold), vf(R.font.manrope, FontWeight.ExtraBold))
val Inter = FontFamily(
    vf(R.font.inter, FontWeight.Normal), vf(R.font.inter, FontWeight.Medium),
    vf(R.font.inter, FontWeight.SemiBold), vf(R.font.inter, FontWeight.Bold),
)
val PlexMono = FontFamily(Font(R.font.plexmono, FontWeight.Normal))

/** Tabular digits so prices and amounts line up. */
const val TNUM = "tnum"

private fun inter(size: Int, weight: FontWeight, line: Int = (size * 1.4).toInt()) =
    TextStyle(fontFamily = Inter, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

private fun manrope(size: Int, line: Int = (size * 1.15).toInt(), weight: FontWeight = FontWeight.ExtraBold) =
    TextStyle(fontFamily = Manrope, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.02 * size).sp)

val SniffType = Typography(
    displayMedium = manrope(44),
    displaySmall = manrope(38),
    headlineMedium = manrope(30),
    headlineSmall = manrope(22),
    titleLarge = manrope(22, weight = FontWeight.Bold),
    titleMedium = inter(16, FontWeight.SemiBold),
    titleSmall = inter(15, FontWeight.SemiBold),
    bodyLarge = inter(16, FontWeight.Normal),
    bodyMedium = inter(14, FontWeight.Normal),
    bodySmall = inter(13, FontWeight.Normal, 18),
    labelLarge = inter(15, FontWeight.SemiBold),
    labelMedium = inter(12, FontWeight.Medium),
    labelSmall = inter(12, FontWeight.SemiBold),
)

val MonoStyle = TextStyle(fontFamily = PlexMono, fontSize = 12.5.sp, lineHeight = 16.sp)

private val SniffColors = darkColorScheme(
    primary = Sniff.Orange,
    onPrimary = Sniff.OnOrange,
    primaryContainer = Sniff.OrangeTint,
    onPrimaryContainer = Sniff.Orange,
    secondaryContainer = Sniff.OrangeTint,
    onSecondaryContainer = Sniff.Orange,
    background = Sniff.Ink,
    onBackground = Sniff.Text,
    surface = Sniff.Ink,
    onSurface = Sniff.Text,
    surfaceVariant = Sniff.S2,
    onSurfaceVariant = Sniff.Slate,
    surfaceContainerLowest = Sniff.Ink,
    surfaceContainerLow = Sniff.S1,
    surfaceContainer = Sniff.S1,
    surfaceContainerHigh = Sniff.S2,
    surfaceContainerHighest = Sniff.S3,
    outline = Sniff.Edge,
    outlineVariant = Sniff.Line,
    inverseSurface = Sniff.Cream,
    inverseOnSurface = Sniff.Ink,
    error = Sniff.Danger,
    onError = Sniff.Ink,
    scrim = Color(0xB8030609),
)

@Composable
fun SniffTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SniffColors, typography = SniffType, content = content)
}
