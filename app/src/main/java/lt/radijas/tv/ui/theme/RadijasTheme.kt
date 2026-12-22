package lt.radijas.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Shapes
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import lt.radijas.tv.StartupStation
import lt.radijas.tv.R

/** Page colours from the design spec. They are the same for every station. */
internal val PageBackground = Color(0xFF141218)
internal val PageContent = Color(0xFFF2EDF2)

/** M3 shape scale; the tile and the hero use [Shapes.extraLarge] (28 dp). */
internal val RadijasShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

internal val PlusJakartaSansFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_light, FontWeight.Light),
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold)
)

private val NoFontPadding = PlatformTextStyle(includeFontPadding = false)

/**
 * The TV type scale. Sizes are not M3's: a 3 m viewing distance needs them, and they are
 * pinned by the design spec. The hero clock is deliberately demoted below the station name.
 */
internal val RadijasTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 64.sp,
        lineHeight = 70.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-1.2).sp,
        platformStyle = NoFontPadding,
    ),
    displayMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 44.sp,
        lineHeight = 48.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = (-1.2).sp,
        fontFeatureSettings = "tnum",
        platformStyle = NoFontPadding,
    ),
    headlineSmall = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        fontWeight = FontWeight.Normal,
    ),
    titleMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelLarge = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    ),
)

/** [labelLarge] metrics at Regular weight, for dates that must stay quieter than labels. */
internal val RadijasDateTextStyle = TextStyle(
    fontFamily = PlusJakartaSansFontFamily,
    fontSize = 18.sp,
    lineHeight = 24.sp,
    fontWeight = FontWeight.Normal,
    letterSpacing = 0.1.sp,
)

/** Night-clock styles for the screen-off overlay; kept out of the day [Typography] slots. */
internal object RadijasNightTypography {
    val clock = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 64.sp,
        lineHeight = 68.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum",
        platformStyle = NoFontPadding,
    )
    val track = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Normal,
    )
}

/**
 * Alpha for the demoted hero clock over the peak top-right glow. Pinned by
 * `StationPaletteTest` (>= 4.5:1 on every station); 0.80f passes all eleven.
 */
internal const val HeroClockAlpha = 0.80f

/**
 * The blackout frame. Deliberately absolute black: the point of the control is the least light
 * the panel can emit, so this is one surface that is not tinted towards the station hue.
 */
internal val ScreenOffBlack = Color(0xFF000000)

private fun buildStationScheme(c: StationColors): ColorScheme = darkColorScheme(
    primary = Color(c.primary),
    onPrimary = Color(c.onPrimary),
    primaryContainer = Color(c.primaryContainer),
    onPrimaryContainer = Color(c.onPrimaryContainer),
    background = PageBackground,
    onBackground = PageContent,
    surface = Color(c.surface),
    onSurface = Color(c.onSurface),
    surfaceVariant = Color(c.surfaceVariant),
    onSurfaceVariant = Color(c.onSurfaceVariant),
    // M3's surfaceTint: what surfaces are lifted towards. The tiles use it for the resting
    // elevation tint, which is why they are not flat grey.
    surfaceTint = Color(c.primary),
    border = Color(c.border),
    borderVariant = Color(0xFF49454F),
    error = Color(0xFFFFB4AB),
    scrim = Color.Black
)

private val cachedStationSchemes: Map<String, ColorScheme> =
    stationColors.mapValues { (_, c) -> buildStationScheme(c) }

private val defaultStationScheme: ColorScheme =
    cachedStationSchemes.getValue(StartupStation.DEFAULT_ID)

/**
 * The cached M3 colour scheme for one station. Unknown ids fall back to the first-run station,
 * so a station removed from the generated table cannot crash the screen. Returning the same
 * instance prevents `staticCompositionLocalOf` from recomposing the whole subtree.
 */
internal fun stationScheme(stationId: String): ColorScheme =
    cachedStationSchemes[stationId] ?: defaultStationScheme

@Composable
fun RadijasTheme(
    stationId: String = StartupStation.DEFAULT_ID,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = stationScheme(stationId),
        shapes = RadijasShapes,
        typography = RadijasTypography,
        content = content
    )
}
