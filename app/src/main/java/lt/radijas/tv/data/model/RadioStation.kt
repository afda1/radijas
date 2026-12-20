package lt.radijas.tv.data.model

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable

@Immutable
data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    @param:DrawableRes val iconResId: Int,
    val brandColor: Long,
    /** Curated tuner channel, 1..11 (Radijas 2.0). */
    val channelNumber: Int,
    /** Per-station loudness offset in dB, applied by GainLimiterAudioProcessor. */
    val gainDb: Float = 0f
)
