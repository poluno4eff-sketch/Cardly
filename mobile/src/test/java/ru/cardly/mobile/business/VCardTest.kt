package ru.cardly.mobile.business

import org.junit.Assert.*
import org.junit.Test

class VCardTest {
    @Test fun urlDoesNotAbsorbPhone() {
        val value = VCardParser.parse("BEGIN:VCARD\r\nFN:Test\r\nURL:https://test.example/?a=\r\nTEL;VALUE=uri:tel:+70000000000;ext=31\r\nEND:VCARD")!!
        assertEquals(listOf("test.example/?a="), value.websites)
        assertEquals("70000000000", value.phones.single().filter(Char::isDigit))
        assertTrue(value.note.contains("доб. 31"))
    }
    @Test fun quotedPrintableAndFolded() {
        val value = VCardParser.parse("BEGIN:VCARD\nFN;ENCODING=QUOTED-PRINTABLE:=41=\n=42\nORG:Com\n pany\nEND:VCARD")!!
        assertEquals("AB", value.fullName)
        assertEquals("Company", value.company)
    }

    @Test fun vCardBuilderRoundTrips() {
        val contact = ru.cardly.core.model.BusinessCard(
            id = "vc1",
            fullName = "Анна Соколова",
            company = "Студия Свет",
            position = "Дизайнер",
            phones = listOf("+7 (999) 111-22-33"),
            emails = listOf("anna@svet.ru"),
            websites = listOf("svet.ru"),
            address = "Москва, Арбат 1",
            note = "VIP",
            createdAt = 1L,
            updatedAt = 1L,
        )
        val built = VCardBuilder.build(contact)
        assertTrue(built.contains("\r\n"))
        assertTrue(built.startsWith("BEGIN:VCARD\r\n"))
        assertTrue(built.endsWith("END:VCARD"))
        val reparsed = VCardParser.parse(built)!!
        assertEquals("Анна Соколова", reparsed.fullName)
        assertEquals("Студия Свет", reparsed.company)
        assertEquals(listOf("anna@svet.ru"), reparsed.emails)
        assertEquals("+79991112233", dialable(reparsed.phones.single()))
    }

    @Test fun vCardBuilderPreservesRussianPatronymicAndCapsLongNoteForQr() {
        val longNote = "Заметка строка 1\r\nСтрока 2 " + "А".repeat(1200)
        val contact = ru.cardly.core.model.BusinessCard(
            id = "vc2",
            fullName = "Иванов Алексей Петрович",
            phones = listOf("8 (999) 222-33-44"),
            note = longNote,
            createdAt = 1L,
            updatedAt = 1L,
        )
        val built = VCardBuilder.build(contact)
        assertTrue(ru.cardly.core.barcode.canEncodeBarcode(built, ru.cardly.core.model.BarcodeFormat.QR_CODE))
        val reparsed = VCardParser.parse(built)!!
        assertEquals("Иванов Алексей Петрович", reparsed.fullName)
    }

    @Test fun vCardEscapedBackslashesSemicolonsAndMultilineNoteRoundTrip() {
        val contact = ru.cardly.core.model.BusinessCard(
            id = "vc3",
            fullName = "Сергей; Петров",
            company = "ООО Свет\\Тень; Отдел, 1",
            address = "Москва; Тверская, 1\\2",
            note = "Строка 1\nСтрока 2\\конец",
            createdAt = 1L,
            updatedAt = 1L,
        )
        val reparsed = VCardParser.parse(VCardBuilder.build(contact))!!
        assertEquals("Сергей; Петров", reparsed.fullName)
        assertEquals("ООО Свет\\Тень; Отдел, 1", reparsed.company)
        assertEquals("Москва; Тверская, 1\\2", reparsed.address)
        assertEquals("Строка 1\nСтрока 2\\конец", reparsed.note)
    }

    @Test fun telegramUrlsDialablePhonesAndDraftContentHandleEdgeCases() {
        assertEquals("alex_cardly", extractTelegramHandle("t.me/alex_cardly"))
        assertEquals("Alex_Cardly", extractTelegramHandle("https://t.me/Alex_Cardly/"))
        assertEquals("User_1", extractTelegramHandle("HTTPS://T.ME/User_1?start=hi"))
        assertEquals("+Invite123", extractTelegramHandle("https://telegram.me/+Invite123"))
        assertEquals("cardly_bot", extractTelegramHandle("@cardly_bot"))
        assertNull(extractTelegramHandle("t.me/"))
        assertNull(extractTelegramHandle("https://cardly.ru"))

        val tgContact = ru.cardly.core.model.BusinessCard(
            id = "tg1",
            websites = listOf("HTTPS://T.ME/Cardly_Official/", "cardly.ru"),
            createdAt = 1L,
            updatedAt = 1L,
        )
        assertEquals("Cardly_Official", tgContact.telegram())
        assertEquals("HTTPS://T.ME/Cardly_Official/", tgContact.title)

        assertEquals("", dialable("нет"))
        assertEquals("", dialable("+"))
        assertEquals("+819012345678", dialable("+81 90-1234-5678"))
        assertEquals("+79991234567", normalizeMessengerPhone("8 (999) 123-45-67"))
        assertEquals("8 029 123-45-67", normalizeMessengerPhone("8 029 123-45-67"))
        assertEquals("+821012345678", normalizeMessengerPhone("+82 10-1234-5678"))

        assertTrue(ContactDraft(websites = listOf("https://t.me/cardly")).hasContent)
        assertTrue(ContactDraft(note = "Важный контакт").hasContent)
        assertFalse(ContactDraft().hasContent)
    }
}
