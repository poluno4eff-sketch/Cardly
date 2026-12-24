package ru.cardly.mobile.business

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.cardly.core.model.Card
import ru.cardly.mobile.home.filteredSorted
import ru.cardly.mobile.home.sortedForWear
import ru.cardly.mobile.ui.SortMode

class BusinessCardParserTest {
    @Test fun parsesRussianBusinessCard() {
        val raw = """
            Иванов Алексей Петрович
            Технический директор
            ООО «Ромашка»
            +7 (900) 123-45-67 (WhatsApp)
            alex@romashka.ru
            https://www.romashka-shop.ru
            г. Москва, ул. Ленина, д. 10
        """.trimIndent()
        val parsed = BusinessCardParser.parse(raw)
        assertTrue(parsed.fullName.contains("Иванов"))
        assertTrue(parsed.phones.any { it.contains("123-45-67") })
        assertEquals(listOf("alex@romashka.ru"), parsed.emails)
        assertTrue(parsed.websites.any { it.contains("romashka-shop.ru") })
    }

    @Test fun parsesEnglishBusinessCard() {
        val raw = """
            John Smith
            Senior Product Manager
            Acme Corp.
            +1 555 234 5678
            john.smith@acme.org
            www.acme.com
        """.trimIndent()
        val parsed = BusinessCardParser.parse(raw)
        assertTrue(parsed.phones.isNotEmpty())
        assertEquals(listOf("john.smith@acme.org"), parsed.emails)
        assertTrue(parsed.websites.any { it.contains("acme.com") })
    }

    @Test fun safeHttpUrlAndMessengerNormalization() {
        assertEquals("https://example.com", safeHttpUrl("example.com"))
        assertEquals("HTTPS://example.com", safeHttpUrl("HTTPS://example.com"))
        assertEquals("http://example.com", safeHttpUrl("http://example.com"))
        assertEquals("+79991234567", normalizeMessengerPhone("89991234567"))
        assertEquals("+79991234567", normalizeMessengerPhone("8 (999) 123-45-67"))
        assertEquals("+79991234567", normalizeMessengerPhone("79991234567"))
        assertEquals("+79991234567", normalizeMessengerPhone("+7 (999) 123-45-67"))
        // Не портим международные номера с кодами +81 / +82 / +84 и белорусский внутренний 8 029 …
        assertEquals("+81312345678", normalizeMessengerPhone("+81 3-1234-5678"))
        assertEquals("+82101234567", normalizeMessengerPhone("+82 10-1234-567"))
        assertEquals("+84912345678", normalizeMessengerPhone("+84 91-234-5678"))
        assertEquals("8 029 123-45-67", normalizeMessengerPhone("8 029 123-45-67"))
    }

    @Test fun manualSortPreservesNonFavoriteAboveFavoriteAndMatchesWearOrder() {
        val cFav = Card(
            id = "fav", name = "Лента", barcodeValue = "1", favorite = true, sortOrder = 1, createdAt = 1L, updatedAt = 1L,
        )
        val cNormalTop = Card(
            id = "top", name = "Азбука", barcodeValue = "2", favorite = false, sortOrder = 0, createdAt = 2L, updatedAt = 2L,
        )
        val list = listOf(cFav, cNormalTop)
        val manualUi = list.filteredSorted("", SortMode.MANUAL)
        val manualWear = list.sortedForWear(SortMode.MANUAL)
        val favUi = list.filteredSorted("", SortMode.FAVORITES)
        assertEquals(listOf("top", "fav"), manualUi.map { it.id })
        assertEquals(listOf("top", "fav"), manualWear.map { it.id })
        assertEquals(listOf("fav", "top"), favUi.map { it.id })
    }
}
