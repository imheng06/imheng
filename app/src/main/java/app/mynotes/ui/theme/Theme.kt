package app.mynotes.ui.theme

import androidx.compose.foundation.LocalIndication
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
import androidx.compose.runtime.remember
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

private val Black = Dark.copy(
    background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF18191B), surfaceContainer = Color(0xFF141517), surfaceContainerHigh = Color(0xFF212326), outlineVariant = Color(0xFF292B2E),
)

// The colours of glass: only black, white and the greys between them. Places that lie on the water or on a pane are
// clear or shaded a little; menus and messages, which open above everything, are not clear, so that they can be read.
private val Clear = lightColorScheme(
    primary = Color(0xFF17181A), onPrimary = Color.White, primaryContainer = Color(0x1F000000), onPrimaryContainer = Color(0xFF111214), inversePrimary = Color.White,
    secondary = Color(0xFF3A3C40), onSecondary = Color.White, secondaryContainer = Color(0x24000000), onSecondaryContainer = Color(0xFF111214),
    tertiary = Color(0xFF17181A), onTertiary = Color.White, tertiaryContainer = Color(0x17000000), onTertiaryContainer = Color(0xFF111214),
    background = Color.Transparent, onBackground = Color(0xFF111214), surface = Color(0xFFEBEBEC), onSurface = Color(0xFF111214),
    surfaceVariant = Color(0x12000000), onSurfaceVariant = Color(0xFF3F4145), outline = Color(0xFF6C6E72), outlineVariant = Color(0x21000000),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F1F2), surfaceContainer = Color(0xFFF0F0F1), surfaceContainerHigh = Color(0xFFEDEDEE), surfaceContainerHighest = Color(0x1C000000),
    inverseSurface = Color(0xFF26272A), inverseOnSurface = Color.White,
    error = Color(0xFFA32A21), errorContainer = Color(0x1F000000), onErrorContainer = Color(0xFF111214),
)

private val ClearDark = darkColorScheme(
    primary = Color(0xFFF2F2F3), onPrimary = Color(0xFF151617), primaryContainer = Color(0x2EFFFFFF), onPrimaryContainer = Color(0xFFF7F7F8), inversePrimary = Color(0xFF151617),
    secondary = Color(0xFFC9CBCF), onSecondary = Color(0xFF1C1D1F), secondaryContainer = Color(0x33FFFFFF), onSecondaryContainer = Color(0xFFF7F7F8),
    tertiary = Color(0xFFF2F2F3), onTertiary = Color(0xFF151617), tertiaryContainer = Color(0x24FFFFFF), onTertiaryContainer = Color(0xFFF7F7F8),
    background = Color.Transparent, onBackground = Color(0xFFF1F1F2), surface = Color(0xFF1D1E20), onSurface = Color(0xFFF1F1F2),
    surfaceVariant = Color(0x1FFFFFFF), onSurfaceVariant = Color(0xFFBFC1C5), outline = Color(0xFF8C8E93), outlineVariant = Color(0x29FFFFFF),
    surfaceContainerLowest = Color(0xFF101112), surfaceContainerLow = Color(0xFF232427), surfaceContainer = Color(0xFF26272A), surfaceContainerHigh = Color(0xFF282A2D), surfaceContainerHighest = Color(0x2EFFFFFF),
    inverseSurface = Color(0xFFE9E9EA), inverseOnSurface = Color(0xFF17181A),
    error = Color(0xFFF0A59E), errorContainer = Color(0x2EFFFFFF), onErrorContainer = Color(0xFFF7F7F8),
)

/** A theme colour: for text and symbols on light, soft areas on light, the same two on dark, and [dot] to show it. */
class Accent(val name: Int, val dot: Color, val light: Color, val lightSoft: Color, val dark: Color, val darkSoft: Color)

// The light tones are darker than their names suggest, so that small text in them stays readable on white.
val Accents = listOf(
    Accent(R.string.accent_yellow, Color(0xFFE5AF00), Color(0xFF8A6100), Color(0xFFFFE89E), Color(0xFFF5C542), Color(0xFF4F3D08)),
    Accent(R.string.accent_green, Color(0xFF1B8A6E), Color(0xFF1B6E5A), Color(0xFFDDEFE9), Color(0xFF7FD1B9), Color(0xFF1D4A3D)),
    Accent(R.string.accent_blue, Color(0xFF2F7BE8), Color(0xFF1F5FBF), Color(0xFFDCE8FC), Color(0xFF9CC2FF), Color(0xFF1F416F)),
    Accent(R.string.accent_purple, Color(0xFF8A5CD6), Color(0xFF6D42B8), Color(0xFFEBE1FB), Color(0xFFCDB2FA), Color(0xFF47316E)),
    Accent(R.string.accent_pink, Color(0xFFE05A93), Color(0xFFAD2F66), Color(0xFFFCE0EB), Color(0xFFF8A9C8), Color(0xFF66293F)),
    Accent(R.string.accent_red, Color(0xFFE0523F), Color(0xFFB03426), Color(0xFFFBE3DF), Color(0xFFFFAB9E), Color(0xFF6B2A21)),
    Accent(R.string.accent_grey, Color(0xFF6B6F75), Color(0xFF4A4E53), Color(0xFFE4E6E9), Color(0xFFC9CCD1), Color(0xFF3B3E42)),
)
private fun ColorScheme.with(a: Accent, d: Boolean) = if (d) copy(inversePrimary = a.light, primary = a.dark, onPrimary = Color(0xFF1C1B1A), primaryContainer = a.darkSoft, onPrimaryContainer = Color(0xFFF7F4EE)) else copy(inversePrimary = a.dark, primary = a.light, onPrimary = Color.White, primaryContainer = a.lightSoft, onPrimaryContainer = Color(0xFF26221A))

/** The page one writes on. Glass has none: there the page is a pane. */
val ColorScheme.page: Color @Composable get() = if (LocalGlass.current != null) Color.Transparent else if (LocalDark.current) background else Color.White

/** For words that delete something. Real problems keep their red in glass too, so that nobody overlooks them. */
val ColorScheme.danger: Color @Composable get() = if (LocalGlass.current != null) onSurface else error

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
/** The same colours for glass, where a thin line has to be told apart on grey water. */
private val FolderGlass = listOf(0xFF0B8457, 0xFF1A62DB, 0xFF8636CC, 0xFFD0266F, 0xFFC94A08, 0xFF9C6700, 0xFF4F7A08, 0xFF68747C).map { Color(it) }
private val FolderGlassDark = listOf(0xFF5FDDAE, 0xFF8AB6FF, 0xFFCF9EFF, 0xFFFF94BD, 0xFFFF9F73, 0xFFFFCB52, 0xFFB9E064, 0xFFAEBBC2).map { Color(it) }

/** In glass a folder is clear until somebody chooses a colour for it. Chosen ones are stored from [FOLDER_COLORS] on, and a Smart Folder starts with number 6. */
fun folderTint(index: Int, smart: Boolean, dark: Boolean): Color? = if (index >= FOLDER_COLORS || index > 0 && !smart) (if (dark) FolderGlassDark else FolderGlass)[index.mod(FOLDER_COLORS)] else null
/** What is stored for the colour [i] of the palette, or for none. */
fun chosenColor(i: Int?, smart: Boolean): Int = if (i != null) i + FOLDER_COLORS else if (smart) 6 else 0

val LocalDark = staticCompositionLocalOf { false }
/** For large filled areas such as the button for a new note: the full theme colour, and what is drawn on it. */
val LocalFill = staticCompositionLocalOf { Color.Black to Color.White }
/** Whether text uses the font of the phone. */
val LocalPhoneFont = staticCompositionLocalOf { false }

@Composable fun folderColor(index: Int, smart: Boolean = false): Color = if (LocalGlass.current != null) folderTint(index, smart, LocalDark.current) ?: MaterialTheme.colorScheme.onSurface else folderPaint(index)
/** The colour itself, where one is chosen. */
@Composable fun folderPaint(index: Int): Color = (if (LocalGlass.current != null) { if (LocalDark.current) FolderGlassDark else FolderGlass } else if (LocalDark.current) FolderDark else FolderLight)[index.mod(FOLDER_COLORS)]
/** Parts of a chart: the folder colours, or steps of grey in glass. */
@Composable fun chartColor(index: Int): Color = if (LocalGlass.current == null) folderPaint(index) else MaterialTheme.colorScheme.onSurface.copy(alpha = floatArrayOf(0.92f, 0.5f, 0.74f, 0.34f, 0.84f, 0.42f, 0.62f, 0.26f)[index.mod(8)])

@OptIn(ExperimentalTextApi::class)
private fun face(w: Int) = Font(R.font.kantumruy, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private val Kantumruy = FontFamily(face(400), face(500), face(600), face(700))

// Khmer stacks marks above and below the line, so lines are taller than usual for Latin text.
private fun style(size: Int, line: Int, w: Int, font: FontFamily) = TextStyle(
    fontFamily = font, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(w),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private fun type(f: FontFamily) = Typography(
    headlineLarge = style(30, 44, 700, f), headlineMedium = style(25, 38, 700, f), headlineSmall = style(21, 33, 600, f),
    titleLarge = style(20, 32, 600, f), titleMedium = style(16, 26, 600, f), titleSmall = style(14, 23, 600, f),
    bodyLarge = style(16, 26, 400, f), bodyMedium = style(14, 23, 400, f), bodySmall = style(12, 20, 400, f),
    labelLarge = style(14, 22, 600, f), labelMedium = style(12, 19, 500, f), labelSmall = style(11, 18, 500, f),
)

private val AppType = type(Kantumruy)
private val PhoneType = type(FontFamily.Default)

// Water has no sharp corners.
private val Round = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(22.dp), large = RoundedCornerShape(25.dp), extraLarge = RoundedCornerShape(30.dp))
private val Corners = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(22.dp))

@Composable
fun MyNotesTheme(mode: ThemeMode = ThemeMode.SYSTEM, fontScale: Float = 1f, phoneFont: Boolean = false, black: Boolean = false, accent: Int = 0, glass: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDark provides dark, LocalPhoneFont provides phoneFont, LocalDensity provides Density(d.density, d.fontScale * fontScale)) {
        val colors = remember(dark, black, accent, glass) { if (glass) (if (dark) ClearDark else Clear) else (if (!dark) Light else if (black) Black else Dark).with(Accents[accent.coerceIn(Accents.indices)], dark) }
        val a = Accents[accent.coerceIn(Accents.indices)]
        val fill = remember(dark, a, glass) { if (glass) (if (dark) ClearDark else Clear).run { primary to onPrimary } else if (dark) a.dark to Color(0xFF1C1B1A) else if (accent == 0) a.dot to Color(0xFF2B2100) else a.light to Color.White }
        val water = remember(dark, glass) { if (glass) Glass(if (dark) 1f else 0f) else null }
        CompositionLocalProvider(LocalFill provides fill, LocalGlass provides water) {
            MaterialTheme(colors, if (glass) Round else Corners, if (phoneFont) PhoneType else AppType) {
                // Always the same structure, so that a change of the look leaves everybody on the page where they are.
                CompositionLocalProvider(LocalIndication provides if (glass) remember(dark) { WaterRing(dark) } else LocalIndication.current, content = content)
            }
        }
    }
}

val ColorScheme.pin: Color get() = tertiary
