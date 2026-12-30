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

private val Light = lightColorScheme(
    primary = Color(0xFF1F6F5C), onPrimary = Color.White, primaryContainer = Color(0xFFD3EBE2), onPrimaryContainer = Color(0xFF07382C),
    secondary = Color(0xFF4A635A), onSecondary = Color.White, secondaryContainer = Color(0xFFDDE8E3), onSecondaryContainer = Color(0xFF14231D),
    tertiary = Color(0xFF8A5F00), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFE6AE), onTertiaryContainer = Color(0xFF3A2700),
    background = Color(0xFFF5F8F6), onBackground = Color(0xFF14201C), surface = Color(0xFFF5F8F6), onSurface = Color(0xFF14201C),
    surfaceVariant = Color(0xFFE4EBE7), onSurfaceVariant = Color(0xFF52625B), outline = Color(0xFF7D8D86), outlineVariant = Color(0xFFD3DCD7),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFECF1EE), surfaceContainerHigh = Color(0xFFE6ECE9), surfaceContainerHighest = Color(0xFFDFE7E3),
    error = Color(0xFFB3261E), errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF86D3BB), onPrimary = Color(0xFF00382B), primaryContainer = Color(0xFF16513F), onPrimaryContainer = Color(0xFFBCEBDB),
    secondary = Color(0xFFB2CCC1), onSecondary = Color(0xFF1D352C), secondaryContainer = Color(0xFF2B3F37), onSecondaryContainer = Color(0xFFD3E5DD),
    tertiary = Color(0xFFF2C25C), onTertiary = Color(0xFF402D00), tertiaryContainer = Color(0xFF5A4200), onTertiaryContainer = Color(0xFFFFE1A0),
    background = Color(0xFF0E1412), onBackground = Color(0xFFE1E8E4), surface = Color(0xFF0E1412), onSurface = Color(0xFFE1E8E4),
    surfaceVariant = Color(0xFF26302C), onSurfaceVariant = Color(0xFFA6B5AE), outline = Color(0xFF7B8A83), outlineVariant = Color(0xFF2F3A35),
    surfaceContainerLowest = Color(0xFF0A0F0D), surfaceContainerLow = Color(0xFF18201D), surfaceContainer = Color(0xFF1B2421), surfaceContainerHigh = Color(0xFF232D29), surfaceContainerHighest = Color(0xFF2C3733),
    error = Color(0xFFF2B8B5), errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFF9DEDC),
)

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

private val Corners = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(26.dp))

@Composable
fun MyNotesTheme(mode: ThemeMode = ThemeMode.SYSTEM, fontScale: Float = 1f, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDark provides dark, LocalDensity provides Density(d.density, d.fontScale * fontScale)) {
        MaterialTheme(if (dark) Dark else Light, Corners, Type, content)
    }
}

val ColorScheme.pin: Color get() = tertiary
