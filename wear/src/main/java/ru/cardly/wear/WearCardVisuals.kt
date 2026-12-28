package ru.cardly.wear

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import ru.cardly.core.model.Card
import ru.cardly.core.model.CardColors
import ru.cardly.core.model.CardGradientArgb

/**
 * Единая логика извлечения доминирующего цвета из фото обложки и расчёта градиента карты
 * для списка карт на часах и плитки (Wear OS Tile).
 */
internal object WearCardVisuals {
    fun extractPhotoGradient(image: Bitmap): CardGradientArgb? = runCatching {
        val small = Bitmap.createScaledBitmap(image, 24, 16, true)
        try {
            val buckets = IntArray(12)
            val sums = Array(12) { FloatArray(3) }
            val hsv = FloatArray(3)
            for (y in 0 until small.height) {
                for (x in 0 until small.width) {
                    val c = small.getPixel(x, y)
                    AndroidColor.colorToHSV(c, hsv)
                    if (hsv[1] < 0.25f || hsv[2] < 0.2f) continue
                    val b = (hsv[0] / 30f).toInt().coerceIn(0, 11)
                    buckets[b]++
                    sums[b][0] += hsv[0]
                    sums[b][1] += hsv[1]
                    sums[b][2] += hsv[2]
                }
            }
            val best = buckets.indices.maxByOrNull { buckets[it] } ?: return@runCatching null
            if (buckets[best] < 12) return@runCatching null
            val n = buckets[best].toFloat()
            val hue = sums[best][0] / n
            val sat = (sums[best][1] / n).coerceIn(0.45f, 0.9f)
            val top = AndroidColor.HSVToColor(floatArrayOf(hue, sat, 0.64f))
            val bottom = AndroidColor.HSVToColor(floatArrayOf(hue, sat, 0.32f))
            CardGradientArgb(startArgb = top, endArgb = bottom)
        } finally {
            if (small !== image) small.recycle()
        }
    }.getOrNull()

    fun resolveGradient(
        card: Card,
        bitmap: Bitmap? = null,
        cachedPhotoGradient: CardGradientArgb? = null,
    ): CardGradientArgb {
        val photoGrad = if (card.colorArgb != null) null else (cachedPhotoGradient ?: bitmap?.let(::extractPhotoGradient))
        return CardColors.resolveGradient(
            name = card.name,
            customColorArgb = card.colorArgb,
            photoGradient = photoGrad,
        )
    }
}
