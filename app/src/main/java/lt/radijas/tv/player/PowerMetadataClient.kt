package lt.radijas.tv.player

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Power Hit current-song feed client.
 *
 * Task 5: [fetchPowerTitle] distinguishes a real track from stale/empty data and from a
 * network failure, so the service can retain a good title across brief network hiccups
 * ([PowerTitleRetryPolicy]) instead of blanking it on any transient error.
 */
internal class PowerMetadataClient {

    sealed interface FetchResult {
        data class Track(val title: String) : FetchResult

        /** Response arrived but is empty, malformed, or older than the freshness window. */
        data object EmptyOrStale : FetchResult

        /** No usable response (connect/read failure, non-200, oversized body). */
        data object NetworkError : FetchResult
    }

    suspend fun fetchPowerTitle(stationId: String): FetchResult {
        val suffix = when (stationId) {
            "powerhit" -> "?action=getsong"
            "powerhitgold" -> "?gold=1&action=getsong"
            else -> return FetchResult.EmptyOrStale
        }
        return try {
            val json = fetch("https://www.powerhitradio.lt/Pwr/lastSong/$suffix")
            val title = parsePowerTrack(json.toString(Charsets.UTF_8), System.currentTimeMillis())
            if (title != null) FetchResult.Track(title) else FetchResult.EmptyOrStale
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FetchResult.NetworkError
        }
    }

    /** Legacy nullable API kept for compatibility; prefer [fetchPowerTitle]. */
    suspend fun powerTitle(stationId: String): String? =
        (fetchPowerTitle(stationId) as? FetchResult.Track)?.title

    private suspend fun fetch(rawUrl: String): ByteArray = withContext(Dispatchers.IO) {
        val url = URL(rawUrl)
        require(url.protocol == "https" && url.userInfo == null && url.port == -1)
        require(url.host == "www.powerhitradio.lt")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty("User-Agent", "Radijas/0.1 (Android TV)")
            require(connection.responseCode == 200)
            require(connection.contentLengthLong <= MAX_BYTES)
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_BYTES)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_BYTES = 64 * 1024
    }
}

/**
 * Task 5 retention policy for Power Hit polling.
 *
 * - [PowerMetadataClient.FetchResult.Track]: show it, reset the error count.
 * - [PowerMetadataClient.FetchResult.NetworkError]: keep the previous title for up to
 *   [MAX_NETWORK_ERRORS_BEFORE_CLEAR] consecutive failures, then clear.
 * - [PowerMetadataClient.FetchResult.EmptyOrStale]: clear immediately (the station says
 *   there is no current song, or what it says is too old to trust).
 *
 * [isChange] is the notification dedup: only fire `triggerNotificationUpdate()` when the
 * title actually changed.
 */
internal class PowerTitleRetryPolicy {
    private var consecutiveNetworkErrors = 0

    fun apply(result: PowerMetadataClient.FetchResult, previousTitle: String?): String? =
        when (result) {
            is PowerMetadataClient.FetchResult.Track -> {
                consecutiveNetworkErrors = 0
                result.title
            }
            PowerMetadataClient.FetchResult.EmptyOrStale -> {
                consecutiveNetworkErrors = 0
                null
            }
            PowerMetadataClient.FetchResult.NetworkError -> {
                consecutiveNetworkErrors++
                if (consecutiveNetworkErrors > MAX_NETWORK_ERRORS_BEFORE_CLEAR) {
                    consecutiveNetworkErrors = 0
                    null
                } else {
                    previousTitle
                }
            }
        }

    fun isChange(newTitle: String?, shownTitle: String?): Boolean = newTitle != shownTitle

    fun reset() {
        consecutiveNetworkErrors = 0
    }

    companion object {
        /** Retain across this many consecutive NetworkErrors; the next one clears. */
        const val MAX_NETWORK_ERRORS_BEFORE_CLEAR = 2
    }
}
