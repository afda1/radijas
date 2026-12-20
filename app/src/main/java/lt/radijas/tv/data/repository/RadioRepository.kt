package lt.radijas.tv.data.repository

import android.content.Context
import androidx.core.content.edit
import java.text.Normalizer
import java.util.Locale
import lt.radijas.tv.R
import lt.radijas.tv.StartupStation
import lt.radijas.tv.data.model.RadioStation

class RadioRepository(context: Context) {
    private val prefs = context.getSharedPreferences("radijas_prefs", Context.MODE_PRIVATE)

    /**
     * Alphabetical order by station name (T-018: restored pre-2.0 `.sortedBy { it.name }`
     * order, case-insensitive), with `channelNumber` 1..11 assigned in that order.
     * All station ids, HTTPS URLs, logos and per-station `gainDb` values are preserved.
     */
    val stations: List<RadioStation> = listOf(
        RadioStation(
            id = "lietus",
            name = "Lietus",
            streamUrl = "https://stream.m-1.fm/lietus/aacp64",
            iconResId = R.drawable.ic_station_lietus,
            brandColor = 0xFF009A61L,
            channelNumber = 3,
            gainDb = 1.0f
        ),
        RadioStation(
            id = "m1",
            name = "M-1",
            streamUrl = "https://stream.m-1.fm/m1/aacp64",
            iconResId = R.drawable.ic_station_m1,
            brandColor = 0xFF1638C6L,
            channelNumber = 4,
            gainDb = -1.5f
        ),
        RadioStation(
            id = "rc",
            name = "Radiocentras",
            streamUrl = "https://stream1.rc.lt/rc128.mp3",
            iconResId = R.drawable.ic_station_rc,
            brandColor = 0xFFF05A28L,
            channelNumber = 8,
            gainDb = -1.0f
        ),
        RadioStation(
            id = "relax",
            name = "Relax FM",
            streamUrl = "https://stream4.radijas.lt/relaxfm",
            iconResId = R.drawable.ic_station_relaxfm,
            brandColor = 0xFF7C4DB3L,
            channelNumber = 9,
            gainDb = 1.5f
        ),
        RadioStation(
            id = "goldfm",
            name = "Gold FM",
            streamUrl = "https://stream.goldfm.lt/goldfm.aac",
            iconResId = R.drawable.ic_station_goldfm,
            brandColor = 0xFFC9A13AL,
            channelNumber = 2,
            gainDb = 0.0f
        ),
        RadioStation(
            id = "plus",
            name = "M-1 Plius",
            streamUrl = "https://radio.m-1.fm/m1plius/aacp64",
            iconResId = R.drawable.ic_station_m1plus,
            brandColor = 0xFFC92636L,
            channelNumber = 5,
            gainDb = -1.0f
        ),
        RadioStation(
            id = "zip",
            name = "ZIP FM",
            streamUrl = "https://stream4.radijas.lt/zipfm",
            iconResId = R.drawable.ic_station_zipfm,
            brandColor = 0xFF1717E8L,
            channelNumber = 11,
            gainDb = -2.5f
        ),
        RadioStation(
            id = "powerhit",
            name = "Power Hit Radio",
            // Stable revma entry point: it redirects to a fresh node URL with a short-lived token.
            streamUrl = "https://stream.rcs.revma.com/f31w7e0fveuvv",
            iconResId = R.drawable.ic_station_powerhit,
            brandColor = 0xFFED1C24L,
            channelNumber = 6,
            gainDb = -3.0f
        ),
        RadioStation(
            id = "ehr",
            name = "European Hit Radio",
            // The station's own Lithuanian stream (192 kbit/s MP3), not the Latvian EHR network feed.
            streamUrl = "https://stream.ehr.lt:8443/ehr",
            iconResId = R.drawable.ic_station_ehr,
            // Sampled from the red dot of the station's official logo (europeanhitradio.lt).
            brandColor = 0xFFE20E18L,
            channelNumber = 1,
            gainDb = -2.5f
        ),
        RadioStation(
            id = "rock",
            name = "Rock FM",
            streamUrl = "https://stream4.radijas.lt/rockfm",
            iconResId = R.drawable.ic_station_rockfm,
            brandColor = 0xFFD72828L,
            channelNumber = 10,
            gainDb = -1.5f
        ),
        RadioStation(
            id = "powerhitgold",
            name = "Power Hit Radio Gold",
            streamUrl = "https://stream.rcs.revma.com/asdpz3qfbhuvv",
            iconResId = R.drawable.ic_station_powerhitgold,
            brandColor = 0xFFC9A13DL,
            channelNumber = 7,
            gainDb = -2.5f
        )
    ).sortedBy { it.name.lowercase(Locale.ROOT) }

    fun stationByChannel(channelNumber: Int): RadioStation? =
        stations.firstOrNull { it.channelNumber == channelNumber }

    /** Next station in alphabetical/channel order, wrapping 11 → 1. Unknown id starts at channel 1. */
    fun nextStation(currentId: String): RadioStation {
        val current = stations.firstOrNull { it.id == currentId } ?: return stations.first()
        val index = stations.indexOf(current)
        return stations[(index + 1) % stations.size]
    }

    /** Previous station in alphabetical/channel order, wrapping 1 → 11. Unknown id starts at channel 11. */
    fun previousStation(currentId: String): RadioStation {
        val current = stations.firstOrNull { it.id == currentId } ?: return stations.last()
        val index = stations.indexOf(current)
        return stations[(index - 1 + stations.size) % stations.size]
    }

    /**
     * Voice-search matching: case-insensitive and diacritic-tolerant substring match on
     * station name, id, and channel number (so "šeši", "sesi" and "5" all find M-1 Plius).
     * Blank query returns the full alphabetical catalog.
     */
    fun searchStations(query: String): List<RadioStation> {
        val needle = normalize(query)
        if (needle.isBlank()) return stations
        return stations.filter { station ->
            normalize(station.name).contains(needle) ||
                normalize(station.id).contains(needle) ||
                station.channelNumber.toString() == needle
        }
    }

    fun lastStationId(): String =
        prefs.getString("last_station_id", null) ?: StartupStation.DEFAULT_ID

    fun setLastStationId(stationId: String) {
        prefs.edit { putString("last_station_id", stationId) }
    }

    private fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .trim()
    }
}
