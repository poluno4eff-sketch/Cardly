package ru.cardly.mobile.business

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.cardly.core.model.BusinessCard
import ru.cardly.mobile.home.previewContactPhones

class BusinessPreviewAndReorderTest {
    @Test fun moveItemReordersPhonesSafely() {
        val phones = listOf("+7 495 111-11-11", "+7 999 222-22-22", "+7 999 333-33-33")
        assertEquals(listOf("+7 999 222-22-22", "+7 495 111-11-11", "+7 999 333-33-33"), phones.moveItem(1, 0))
        assertEquals(listOf("+7 495 111-11-11", "+7 999 333-33-33", "+7 999 222-22-22"), phones.moveItem(1, 2))
        assertEquals(phones, phones.moveItem(0, -1))
        assertEquals(phones, phones.moveItem(2, 3))
        assertEquals(phones, phones.moveItem(1, 1))
    }

    @Test fun previewContactPhonesShowsTwoInLargeAndAdaptsInCompact() {
        val fullCard = BusinessCard(
            id = "1",
            fullName = "Иван Петров",
            company = "ООО Ромашка",
            position = "Директор",
            phones = listOf(" +7 999 111-11-11 ", " ", "+7 495 222-22-22", "+7 999 333-33-33"),
            createdAt = 1L,
            updatedAt = 1L,
        )
        assertEquals(
            listOf("+7 999 111-11-11", "+7 495 222-22-22"),
            previewContactPhones(fullCard, compact = false),
        )
        assertEquals(
            listOf("+7 999 111-11-11"),
            previewContactPhones(fullCard, compact = true),
        )

        val simpleCard = fullCard.copy(company = "", position = "")
        assertEquals(
            listOf("+7 999 111-11-11", "+7 495 222-22-22"),
            previewContactPhones(simpleCard, compact = true),
        )

        val phoneOnlyCard = fullCard.copy(fullName = "", company = "", position = "")
        assertEquals(
            listOf("+7 495 222-22-22", "+7 999 333-33-33"),
            previewContactPhones(phoneOnlyCard, compact = false),
        )
    }
}
