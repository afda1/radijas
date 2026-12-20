package lt.radijas.tv

import androidx.media3.common.Player
import lt.radijas.tv.player.SessionCommandPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Radijas 2.0 platform citizenship: external/system/Assistant/notification controllers
 * are UNLOCKED for transport + tuning (play/pause, stop, set item, next/previous zapping)
 * plus all read-only GETs. Live-stream nonsense (seek within stream, shuffle, speed,
 * repeat, change-media-items batch edits) stays forbidden.
 *
 * Robolectric is needed because Media3's `FlagSet` is backed by `android.util.SparseBooleanArray`.
 */
@RunWith(RobolectricTestRunner::class)
class SessionCommandPolicyTest {

    private val external = SessionCommandPolicy.externalControllerCommands()

    @Test
    fun `external controllers receive transport and tuning commands`() {
        val granted = intArrayOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA
        )
        granted.forEach { command ->
            assertTrue("command $command must reach an external controller", external.contains(command))
        }
    }

    @Test
    fun `external controllers never receive live-stream seek shuffle speed or batch edits`() {
        val forbidden = intArrayOf(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_IN_CURRENT_WINDOW,
            Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_WINDOW,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_SET_REPEAT_MODE
        )
        forbidden.forEach { command ->
            assertFalse("command $command must not reach an external controller", external.contains(command))
        }
        // The exported forbidden list must match what is actually withheld.
        SessionCommandPolicy.FORBIDDEN_EXTERNAL_COMMANDS.forEach { command ->
            assertFalse("forbidden-listed command $command leaked", external.contains(command))
        }
    }

    @Test
    fun `the in app controller keeps full control`() {
        assertTrue(
            SessionCommandPolicy.allowsFullControl(
                controllerPackage = "lt.radijas.tv",
                appPackage = "lt.radijas.tv",
                isNotificationController = false
            )
        )
    }

    @Test
    fun `the notification controller is unlocked for platform surfaces`() {
        // Media3 copies this controller's command set into the platform session, so the
        // notification controller must carry the unlocked set for system cards/buttons.
        assertFalse(
            SessionCommandPolicy.allowsFullControl(
                controllerPackage = "lt.radijas.tv",
                appPackage = "lt.radijas.tv",
                isNotificationController = true
            )
        )
    }

    @Test
    fun `assistant system ui and other apps are not full control but unlocked`() {
        listOf(
            "com.google.android.googlequicksearchbox",
            "com.android.systemui",
            "com.android.shell",
            "lt.radijas.tv.other"
        ).forEach { packageName ->
            assertFalse(
                packageName,
                SessionCommandPolicy.allowsFullControl(
                    controllerPackage = packageName,
                    appPackage = "lt.radijas.tv",
                    isNotificationController = false
                )
            )
        }
        assertTrue(external.contains(Player.COMMAND_PLAY_PAUSE))
    }
}
