package app.mynotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mynotes.R
import app.mynotes.data.ThemeMode

// White and soft neutral greys; colour is kept for things that can be tapped or that matter.
private val Light = lightColorScheme(
    primary = Color(0xFF1B6E5A), onPrimary = Color.White, primaryContainer = Color(0xFFDDEFE9), onPrimaryContainer = Color(0xFF0B3E31),
    secondary = Color(0xFF5B5F63), onSecondary = Color.White, secondaryContainer = Color(0xFFEDEEF0), onSecondaryContainer = Color(0xFF1C1E20),
    tertiary = Color(0xFF8F6200), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFEDC2), onTertiaryContainer = Color(0xFF3A2700),
    background = Color(0xFFF6F6F7), onBackground = Color(0xFF1B1C1E), surface = Color(0xFFF6F6F7), onSurface = Color(0xFF1B1C1E),
    surfaceVariant = Color(0xFFECEDEF), onSurfaceVariant = Color(0xFF64676C), outline = Color(0xFF8D9095), outlineVariant = Color(0xFFE3E4E7),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFFBFBFC), surfaceContainerHigh = Color(0xFFECEDEF), surfaceContainerHighest = Color(0xFFE6E7EA),
    error = Color(0xFFBA2A20), errorContainer = Color(0xFFFBE4E1), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7FD1B9), onPrimary = Color(0xFF00382B), primaryContainer = Color(0xFF1D4A3D), onPrimaryContainer = Color(0xFFC2EDDF),
    secondary = Color(0xFFC3C6CA), onSecondary = Color(0xFF2B2D30), secondaryContainer = Color(0xFF34363A), onSecondaryContainer = Color(0xFFE4E5E8),
    tertiary = Color(0xFFF0C264), onTertiary = Color(0xFF402D00), tertiaryContainer = Color(0xFF54400F), onTertiaryContainer = Color(0xFFFFE5AE),
    background = Color(0xFF121314), onBackground = Color(0xFFE9EAEC), surface = Color(0xFF121314), onSurface = Color(0xFFE9EAEC),
    surfaceVariant = Color(0xFF2A2C2F), onSurfaceVariant = Color(0xFFA5A8AD), outline = Color(0xFF7E8186), outlineVariant = Color(0xFF2E3033),
    surfaceContainerLowest = Color(0xFF0E0F10), surfaceContainerLow = Color(0xFF1D1E20), surfaceContainer = Color(0xFF1A1B1D), surfaceContainerHigh = Color(0xFF26282B), surfaceContainerHighest = Color(0xFF303236),
    error = Color(0xFFF2A9A2), errorContainer = Color(0xFF7A221B), onErrorContainer = Color(0xFFFBE0DD),
)

/** The page one writes on. */
val ColorScheme.page: Color @Composable get() = if (LocalDark.current) Color(0xFF121314) else Color.White

/** Text colours and highlighters. A note stores only their number, so both themes stay readable. */
private val InkLight = intArrayOf(0, 0xFFC0291F.toInt(), 0xFFAD5700.toInt(), 0xFF1D7440.toInt(), 0xFF1D5FBE.toInt(), 0xFF7A3FB8.toInt(), 0xFF71757A.toInt())
private val InkDark = intArrayOf(0, 0xFFFF9A91.toInt(), 0xFFFFB76B.toInt(), 0xFF86D9A2.toInt(), 0xFF97BEFF.toInt(), 0xFFD3AEFA.toInt(), 0xFF9FA3A9.toInt())
private val MarkLight = intArrayOf(0, 0xFFFFF0A3.toInt(), 0xFFFFD5DC.toInt(), 0xFFCDEFD3.toInt(), 0xFFCFE4FF.toInt(), 0xFFE7D8FB.toInt())
private val MarkDark = intArrayOf(0, 0xFF5E5210.toInt(), 0xFF6B2D3A.toInt(), 0xFF24542F.toInt(), 0xFF21476E.toInt(), 0xFF4B3569.toInt())
fun textColors(dark: Boolean) = if (dark) InkDark else InkLight
fun markColors(dark: Boolean) = if (dark) MarkDark else MarkLight

/** Folder colours, chosen to stay apart from each other in both themes. The database stores the index. */
private val FolderLight = listOf(0xFF1F6F5C, 0xFF2F62B5, 0xFF7A4BB0, 0xFFB43A6B, 0xFFC2491D, 0xFF9A6A00, 0xFF56761B, 0xFF5C6A66).map { Color(it) }
private val FolderDark = listOf(0xFF86D3BB, 0xFF9DBDF7, 0xFFCDADF5, 0xFFF5A3C1, 0xFFF8AE8D, 0xFFF2C25C, 0xFFB7D27C, 0xFFB4C1BC).map { Color(it) }
const val FOLDER_COLORS = 8

val LocalDark = staticCompositionLocalOf { false }

@Composable fun folderColor(index: Int): Color = (if (LocalDark.current) FolderDark else FolderLight)[index.mod(FOLDER_COLORS)]

@OptIn(ExperimentalTextApi::class)
private fun face(w: Int) = Font(R.font.kantumruy, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private val Kantumruy = FontFamily(face(400), face(500), face(600), face(700))

// Khmer stacks marks above and below the line, so lines are taller than usual for Latin text.
private fun style(size: Int, line: Int, w: Int) = TextStyle(
    fontFamily = Kantumruy, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(w),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private val Type = Typography(
    headlineLarge = style(30, 44, 700), headlineMedium = style(25, 38, 700), headlineSmall = style(21, 33, 600),
    titleLarge = style(20, 32, 600), titleMedium = style(16, 26, 600), titleSmall = style(14, 23, 600),
    bodyLarge = style(16, 26, 400), bodyMedium = style(14, 23, 400), bodySmall = style(12, 20, 400),
    labelLarge = style(14, 22, 600), labelMedium = style(12, 19, 500), labelSmall = style(11, 18, 500),
)

private val Corners = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(22.dp))

@Composable
fun MyNotesTheme(mode: ThemeMode = ThemeMode.SYSTEM, fontScale: Float = 1f, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDark provides dark, LocalDensity provides Density(d.density, d.fontScale * fontScale)) {
        MaterialTheme(if (dark) Dark else Light, Corners, Type, content)
    }
}

val ColorScheme.pin: Color get() = tertiary
