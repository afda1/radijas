package lt.radijas.tv

import androidx.test.core.app.ApplicationProvider
import lt.radijas.tv.data.repository.RadioRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** T-018: alphabetical catalog with sequential 1..11 channels, neighbors, lookup, search. */
@RunWith(RobolectricTestRunner::class)
class RadioRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val repo = RadioRepository(context)

    @Test
    fun `stations are alphabetical by name with sequential unique channels`() {
        assertEquals(
            listOf("ehr", "goldfm", "lietus", "m1", "plus", "powerhit", "powerhitgold", "rc", "relax", "rock", "zip"),
            repo.stations.map { it.id }
        )
        assertEquals(
            repo.stations.map { it.name }.sortedBy { it.lowercase(java.util.Locale.ROOT) },
            repo.stations.map { it.name }
        )
        assertEquals((1..11).toList(), repo.stations.map { it.channelNumber })
        assertEquals(11, repo.stations.map { it.channelNumber }.toSet().size)
        assertEquals(11, repo.stations.map { it.id }.toSet().size)
    }

    @Test
    fun `all streams stay https with no expiring tokens`() {
        repo.stations.forEach { station ->
            assertTrue(station.id + ": " + station.streamUrl, station.streamUrl.startsWith("https://"))
            assertTrue(station.id, !station.streamUrl.contains("rj-tok"))
        }
    }

    @Test
    fun `gains match the locked tuner table`() {
        val expected = mapOf(
            "lietus" to 1.0f, "m1" to -1.5f, "rc" to -1.0f, "relax" to 1.5f,
            "goldfm" to 0.0f, "plus" to -1.0f, "zip" to -2.5f, "powerhit" to -3.0f,
            "ehr" to -2.5f, "rock" to -1.5f, "powerhitgold" to -2.5f
        )
        repo.stations.forEach { station ->
            assertEquals("gainDb for ${station.id}", expected[station.id]!!, station.gainDb, 0.0001f)
        }
    }

    @Test
    fun `stationByChannel resolves channels and rejects out of range`() {
        // Alphabetical channels: 1=European Hit Radio, 3=Lietus, 5=M-1 Plius, 11=ZIP FM.
        assertEquals("ehr", repo.stationByChannel(1)?.id)
        assertEquals("lietus", repo.stationByChannel(3)?.id)
        assertEquals("plus", repo.stationByChannel(5)?.id)
        assertEquals("zip", repo.stationByChannel(11)?.id)
        assertNull(repo.stationByChannel(0))
        assertNull(repo.stationByChannel(12))
    }

    @Test
    fun `next and previous wrap around the alphabetical dial`() {
        assertEquals("m1", repo.nextStation("lietus").id)
        assertEquals("ehr", repo.nextStation("zip").id)
        assertEquals("zip", repo.previousStation("ehr").id)
        assertEquals("lietus", repo.previousStation("m1").id)
        // Unknown ids fall back to the dial ends instead of crashing voice/remote paths.
        assertEquals("ehr", repo.nextStation("nope").id)
        assertEquals("zip", repo.previousStation("nope").id)
    }

    @Test
    fun `searchStations matches name id and channel case-insensitively`() {
        assertEquals(listOf("lietus"), repo.searchStations("LIETUS").map { it.id })
        assertEquals(listOf("plus"), repo.searchStations("5").map { it.id })
        assertEquals(listOf("powerhit", "powerhitgold"), repo.searchStations("power").map { it.id })
        assertEquals(listOf("zip"), repo.searchStations("zip").map { it.id })
        assertTrue(repo.searchStations("no-such-station").isEmpty())
        assertEquals(repo.stations, repo.searchStations("  "))
    }

    @Test
    fun `searchStations is diacritic tolerant`() {
        // Lithuanian diacritics fold away; name/id tokens match regardless of diacritics.
        assertEquals(listOf("plus"), repo.searchStations("plius").map { it.id })
        assertEquals(listOf("rc"), repo.searchStations("radiocentras").map { it.id })
        assertEquals(listOf("relax"), repo.searchStations("RELAX").map { it.id })
    }
}
