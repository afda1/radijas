package lt.radijas.tv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import lt.radijas.tv.ui.theme.PlusJakartaSansFontFamily
import lt.radijas.tv.ui.theme.RadijasNightTypography
import lt.radijas.tv.ui.theme.RadijasTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@RunWith(RobolectricTestRunner::class)
class TypographyTest {
    @Test
    fun `all visible text styles use the bundled Plus Jakarta Sans family`() {
        listOf(
            RadijasTypography.displayLarge,
            RadijasTypography.displayMedium,
            RadijasTypography.headlineSmall,
            RadijasTypography.titleMedium,
            RadijasTypography.labelLarge,
            RadijasNightTypography.clock,
            RadijasNightTypography.track,
        ).forEach { assertEquals(PlusJakartaSansFontFamily, it.fontFamily) }
    }

    @Test
    fun `hero clock token is 44sp Light with tnum`() {
        val style = RadijasTypography.displayMedium
        assertEquals(44.sp, style.fontSize)
        assertEquals(FontWeight.Light, style.fontWeight)
        assertEquals("tnum", style.fontFeatureSettings)
        assertEquals((-1.2).sp, style.letterSpacing)
    }

    @Test
    fun `night clock token is 64sp Light with tnum and track is 20sp`() {
        val clock = RadijasNightTypography.clock
        assertEquals(64.sp, clock.fontSize)
        assertEquals(FontWeight.Light, clock.fontWeight)
        assertEquals("tnum", clock.fontFeatureSettings)
        assertEquals((-1.5).sp, clock.letterSpacing)
        assertEquals(20.sp, RadijasNightTypography.track.fontSize)
    }

    @Test
    fun `all four Plus Jakarta Sans font resources resolve`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf(
            R.font.plus_jakarta_sans_light,
            R.font.plus_jakarta_sans_regular,
            R.font.plus_jakarta_sans_medium,
            R.font.plus_jakarta_sans_semibold,
        ).forEach { resId ->
            assertTrue("font resource $resId must resolve", context.resources.getResourceName(resId).isNotBlank())
        }
    }
}
