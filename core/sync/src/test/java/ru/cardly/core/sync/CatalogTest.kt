package ru.cardly.core.sync

import org.junit.Assert.*
import org.junit.Test
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.Card
import ru.cardly.core.model.CardColors
import ru.cardly.core.model.CardGradientArgb

class CatalogTest {
    @Test fun onlyExplicitEmptyListCanClearCatalog() {
        CardCatalogCodec.validate(3, 10L, emptyList())
        CardCatalogCodec.validate(4, 10L, emptyList())
        assertThrows(IllegalArgumentException::class.java) { CardCatalogCodec.validate(4, 10L, null) }
    }

    @Test fun rejectUnexpectedVersionsAndMissingTimestamp() {
        assertThrows(IllegalArgumentException::class.java) { CardCatalogCodec.validate(5, 10L, emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { CardCatalogCodec.validate(4, 0L, emptyList()) }
    }

    @Test fun rejectIncompleteCatalog() {
        for (ids in listOf(listOf("a", ""), listOf("a", "a"))) {
            assertThrows(IllegalArgumentException::class.java) { CardCatalogCodec.validate(4, 10L, ids) }
        }
    }

    @Test fun safeBarcodeFormatFallsBackToCode128() {
        assertEquals(BarcodeFormat.EAN_13, CardCatalogCodec.safeBarcodeFormat("EAN_13"))
        assertEquals(BarcodeFormat.CODE_128, CardCatalogCodec.safeBarcodeFormat("FUTURE_FORMAT_XYZ"))
        assertEquals(BarcodeFormat.CODE_128, CardCatalogCodec.safeBarcodeFormat(null))
        assertEquals(BarcodeFormat.CODE_128, CardCatalogCodec.safeBarcodeFormat(""))
    }

    @Test fun catalogHashChangesWhenImageHashOrOrderChanges() {
        val c1 = Card("1", "Lenta", "123456", BarcodeFormat.CODE_128, "123456", sortOrder = 0, createdAt = 1L, updatedAt = 1L)
        val c2 = Card("2", "Magnit", "654321", BarcodeFormat.CODE_128, "654321", sortOrder = 1, createdAt = 2L, updatedAt = 2L)
        val settings = WearDisplaySettings()
        val hBase = CardCatalogCodec.computeCatalogHash(listOf(c1 to "aaa", c2 to null), settings)
        val hSame = CardCatalogCodec.computeCatalogHash(listOf(c1 to "aaa", c2 to null), settings)
        val hImg = CardCatalogCodec.computeCatalogHash(listOf(c1 to "bbb", c2 to null), settings)
        val hOrder = CardCatalogCodec.computeCatalogHash(listOf(c1.copy(sortOrder = 2) to "aaa", c2 to null), settings)
        val hColor = CardCatalogCodec.computeCatalogHash(listOf(c1.copy(colorArgb = 0xFFD9162B.toInt()) to "aaa", c2 to null), settings)
        assertEquals(hBase, hSame)
        assertNotEquals(hBase, hImg)
        assertNotEquals(hBase, hOrder)
        assertNotEquals(hBase, hColor)
    }

    @Test fun cardColorResolutionPrioritizesCustomColorOverBrandAndPhoto() {
        val custom = 0xFF6A1B9A.toInt()
        val photo = CardGradientArgb(0xFF112233.toInt(), 0xFF010203.toInt())
        val customGrad = CardColors.resolveGradient("Лента", customColorArgb = custom, photoGradient = photo)
        assertEquals(custom, customGrad.startArgb)

        val brandGrad = CardColors.resolveGradient("Лента", customColorArgb = null, photoGradient = photo)
        assertEquals(0xFF075CAC.toInt(), brandGrad.startArgb)

        val photoGrad = CardColors.resolveGradient("Кофейня", customColorArgb = null, photoGradient = photo)
        assertEquals(photo, photoGrad)

        val fallback1 = CardColors.resolveGradient("Кофейня", customColorArgb = null, photoGradient = null)
        val fallback2 = CardColors.resolveGradient("кофейня ", customColorArgb = null, photoGradient = null)
        assertEquals(fallback1, fallback2)
    }

    @Test fun cardImagePathUsesPrefix() {
        assertEquals("/cardly/card/img/abc123", CardlyDataPaths.cardImagePath("abc123"))
    }

    @Test fun wireSchemaStaysBackwardsCompatibleWithV3Watches() {
        assertEquals(3, CardCatalogCodec.WIRE_SCHEMA_VERSION)
        CardCatalogCodec.validate(CardCatalogCodec.WIRE_SCHEMA_VERSION, 100L, listOf("c1"))
    }

    @Test fun computeFileHashCachesAndUpdatesOnFileChange() {
        val tmp = java.io.File.createTempFile("cardly-hash-", ".jpg")
        try {
            tmp.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            val h1 = CardCatalogCodec.computeFileHash(tmp.absolutePath)
            val h2 = CardCatalogCodec.computeFileHash(tmp.absolutePath)
            assertNotNull(h1)
            assertEquals(h1, h2)

            tmp.writeBytes(byteArrayOf(9, 8, 7, 6, 5, 4))
            tmp.setLastModified(tmp.lastModified() + 2000L)
            val h3 = CardCatalogCodec.computeFileHash(tmp.absolutePath)
            assertNotEquals(h1, h3)
        } finally {
            tmp.delete()
        }
    }
}
