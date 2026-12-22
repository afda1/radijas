package lt.radijas.tv

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone
import lt.radijas.tv.data.repository.RadioRepository
import lt.radijas.tv.player.AudioLevelState
import lt.radijas.tv.ui.NowPlayingScreen
import lt.radijas.tv.ui.NowPlayingUiState
import lt.radijas.tv.ui.PlayerStatus
import lt.radijas.tv.ui.ScreenOffOverlay
import lt.radijas.tv.ui.theme.RadijasTheme
import org.junit.Assert.assertEquals
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi", sdk = [36])
class ScreenshotCaptureTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val stations by lazy {
        RadioRepository(ApplicationProvider.getApplicationContext<Context>()).stations
    }

    private fun fixedNowMs(): Long =
        Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.NOVEMBER, 21, 14, 38, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun assumeCapture() {
        Assume.assumeTrue(
            System.getProperty("radijas.captureScreenshots") == "true" ||
                System.getenv("RADIJAS_CAPTURE") == "true"
        )
    }

    private fun save(name: String, bitmap: Bitmap) {
        assertEquals("$name must be 1920x1080", 1920, bitmap.width)
        assertEquals("$name must be 1920x1080", 1080, bitmap.height)
        val candidates = listOf(
            File("docs/screenshots/current/$name"),
            File("app/docs/screenshots/current/$name"),
        )
        var out = candidates.firstOrNull {
            it.absoluteFile.parentFile?.parentFile?.exists() == true
        } ?: candidates.first()
        if (out.absolutePath.contains("/app/docs/")) {
            out = File(out.absolutePath.replace("/app/docs/", "/docs/"))
        }
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("CAPTURED $name ${bitmap.width}x${bitmap.height} bytes=${out.length()} -> ${out.absolutePath}")
    }

    private fun publishLiveBands() {
        val now = android.os.SystemClock.elapsedRealtime()
        AudioLevelState.publishBands(bass = 0.85f, mid = 0.65f, treble = 0.45f, now = now)
    }

    @Test
    fun captureLietus() {
        assumeCapture()
        val fixed = fixedNowMs()
        val lietus = stations.first { it.id == "lietus" }
        publishLiveBands()
        composeTestRule.setContent {
            RadijasTheme(stationId = lietus.id) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    NowPlayingScreen(
                        uiState = NowPlayingUiState(
                            station = lietus,
                            status = PlayerStatus.PLAYING,
                            trackTitle = "Donny Montell – Leisk mylėt",
                        ),
                        stations = stations,
                        onSelect = {},
                        nowMs = { fixed },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        publishLiveBands()
        composeTestRule.mainClock.advanceTimeBy(150L)
        composeTestRule.waitForIdle()
        save("lietus.png", composeTestRule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun captureGoldFm() {
        assumeCapture()
        val fixed = fixedNowMs()
        val goldFm = stations.first { it.id == "goldfm" }
        publishLiveBands()
        composeTestRule.setContent {
            RadijasTheme(stationId = goldFm.id) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    NowPlayingScreen(
                        uiState = NowPlayingUiState(
                            station = goldFm,
                            status = PlayerStatus.PLAYING,
                            trackTitle = "Queen – Bohemian Rhapsody",
                        ),
                        stations = stations,
                        onSelect = {},
                        nowMs = { fixed },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        publishLiveBands()
        composeTestRule.mainClock.advanceTimeBy(150L)
        composeTestRule.waitForIdle()
        save("gold-fm.png", composeTestRule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun captureScreenControl() {
        assumeCapture()
        val fixed = fixedNowMs()
        val lietus = stations.first { it.id == "lietus" }
        publishLiveBands()
        composeTestRule.setContent {
            RadijasTheme(stationId = lietus.id) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    NowPlayingScreen(
                        uiState = NowPlayingUiState(
                            station = lietus,
                            status = PlayerStatus.PLAYING,
                            trackTitle = "Donny Montell – Leisk mylėt",
                        ),
                        stations = stations,
                        onSelect = {},
                        nowMs = { fixed },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("station-tile-lietus")
            .performKeyInput { pressKey(Key.DirectionUp) }
        composeTestRule.waitForIdle()
        publishLiveBands()
        composeTestRule.mainClock.advanceTimeBy(150L)
        composeTestRule.waitForIdle()
        save("screen-control.png", composeTestRule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun captureScreenOff() {
        assumeCapture()
        val fixed = fixedNowMs()
        val lietus = stations.first { it.id == "lietus" }
        publishLiveBands()
        composeTestRule.setContent {
            RadijasTheme(stationId = lietus.id) {
                Box(Modifier.requiredSize(960.dp, 540.dp)) {
                    ScreenOffOverlay(
                        hintVisible = false,
                        trackTitle = "Donny Montell – Leisk mylėt",
                        stationName = "Lietus",
                        nowMs = { fixed },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        publishLiveBands()
        composeTestRule.waitForIdle()
        save("screen-off.png", composeTestRule.onRoot().captureToImage().asAndroidBitmap())
    }
}
