package lt.radijas.tv.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Tiny white radial alpha mask bitmaps created once per process and tinted on the GPU via
 * [androidx.compose.ui.graphics.ColorFilter.tint].
 *
 * Drawing a single 128×128 textured quad with bilinear filtering eliminates two overlapping
 * full-screen 1920×1080 `Brush.radialGradient` fragment shaders on low-end TV GPUs (Mali-G31).
 */
internal object CachedGlowBitmaps {
    private const val SIZE_PX = 128

    /** Full-bleed Tuner Light hero glow mask: 0.42 -> 0.16 -> 0.00 alpha. */
    val heroGlow: ImageBitmap by lazy { createRadialMask(centerAlpha = 0.42f, midAlpha = 0.16f) }

    /** Subtle top-right backdrop wash mask: 0.14 -> 0.05 -> 0.00 alpha. */
    val backdropWash: ImageBitmap by lazy { createRadialMask(centerAlpha = 0.14f, midAlpha = 0.05f) }

    private fun createRadialMask(centerAlpha: Float, midAlpha: Float): ImageBitmap {
        val bitmap = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)
        val center = SIZE_PX / 2f
        val c0 = ((centerAlpha.coerceIn(0f, 1f) * 255f).toInt() shl 24) or 0x00FFFFFF
        val c1 = ((midAlpha.coerceIn(0f, 1f) * 255f).toInt() shl 24) or 0x00FFFFFF
        val c2 = 0x00FFFFFF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isDither = true
            shader = RadialGradient(
                center,
                center,
                center,
                intArrayOf(c0, c1, c2),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, SIZE_PX.toFloat(), SIZE_PX.toFloat(), paint)
        return bitmap.asImageBitmap()
    }
}
