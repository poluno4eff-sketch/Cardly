package ru.cardly.core.model

/**
 * Пара цветов градиента и акцент для оформления дисконтной карты
 * (единая схема для телефона, списка карт на часах и плитки Wear OS Tile).
 */
data class CardGradientArgb(
    val startArgb: Int,
    val endArgb: Int,
    val accentArgb: Int = 0xE6FFFFFF.toInt(),
)

object CardColors {
    /** Подобранные цвета карт: хорошо контрастируют с белым текстом и на телефоне, и на AMOLED-часах. */
    val PRESETS: List<Int> = listOf(
        0xFF174EA6.toInt(), // Королевский синий
        0xFF075CAC.toInt(), // Синий (Лента)
        0xFF0277BD.toInt(), // Лазурный
        0xFF00897B.toInt(), // Бирюзовый
        0xFF07933F.toInt(), // Изумрудный (Пятёрочка)
        0xFF2E7D32.toInt(), // Лесной зелёный
        0xFFC67C00.toInt(), // Янтарный
        0xFFE65100.toInt(), // Оранжевый
        0xFFD9162B.toInt(), // Алый (Магнит)
        0xFFC2185B.toInt(), // Малиновый
        0xFF6A1B9A.toInt(), // Фиолетовый
        0xFF3949AB.toInt(), // Индиго
        0xFF37474F.toInt(), // Графитовый
        0xFF23262E.toInt(), // Угольный
    )

    private val defaultPalette: List<CardGradientArgb> = listOf(
        CardGradientArgb(0xFF174EA6.toInt(), 0xFF101D45.toInt()),
        CardGradientArgb(0xFF6A1B9A.toInt(), 0xFF2A0B45.toInt()),
        CardGradientArgb(0xFF00897B.toInt(), 0xFF00423A.toInt()),
        CardGradientArgb(0xFFE65100.toInt(), 0xFF7A2A00.toInt()),
        CardGradientArgb(0xFFC2185B.toInt(), 0xFF5E0B2C.toInt()),
        CardGradientArgb(0xFF37474F.toInt(), 0xFF151B1F.toInt()),
    )

    /** Строит глубокий двухцветный градиент на основе выбранного пользователем цвета. */
    fun gradientForCustomColor(colorArgb: Int): CardGradientArgb {
        val opaque = colorArgb or (0xFF shl 24)
        val r = (opaque ushr 16) and 0xFF
        val g = (opaque ushr 8) and 0xFF
        val b = opaque and 0xFF
        val dr = (r * 0.50f).toInt().coerceIn(0, 255)
        val dg = (g * 0.48f).toInt().coerceIn(0, 255)
        val db = (b * 0.54f).toInt().coerceIn(0, 255)
        val end = (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db
        return CardGradientArgb(startArgb = opaque, endArgb = end)
    }

    /**
     * Единое правило выбора цвета карты:
     * 1. Явно выбранный пользователем цвет ([customColorArgb]).
     * 2. Известные бренды по названию (если цвет в режиме «Авто»).
     * 3. Автоцвет из обложки фото ([photoGradient]), если передан (на часах).
     * 4. Детерминированная палитра по хэшу названия.
     */
    fun resolveGradient(
        name: String,
        customColorArgb: Int?,
        photoGradient: CardGradientArgb? = null,
    ): CardGradientArgb {
        if (customColorArgb != null) return gradientForCustomColor(customColorArgb)
        val key = name.trim().lowercase()
        return when (key) {
            "лента" -> CardGradientArgb(0xFF075CAC.toInt(), 0xFF073B86.toInt(), 0xFFFFC21A.toInt())
            "магнит" -> CardGradientArgb(0xFFF20B21.toInt(), 0xFFB60013.toInt(), 0xFFFFFFFF.toInt())
            "пятёрочка", "пятерочка" -> CardGradientArgb(0xFF07933F.toInt(), 0xFF005B2D.toInt(), 0xFFE72B31.toInt())
            else -> photoGradient ?: defaultPalette[Math.floorMod(key.hashCode(), defaultPalette.size)]
        }
    }
}
