package ru.cardly.mobile.data

import org.junit.Assert.*
import org.junit.Test
import ru.cardly.core.model.BarcodeFormat

class BackupTest {
    private val row = """{"id":"a","name":"Клуб","barcodeValue":"Клуб-12","barcodeFormat":"QR_CODE"}"""
    private fun parse(rows: String, version: Int = 3) = Backup.parse(
        """{"format":"cardly-backup","version":$version,"cards":[$rows],"businessCards":[{"id":"contact","fullName":"Иван","phones":["123"]}]}""".reader()
    )

    @Test fun preservesBothKinds() {
        val data = parse(row)
        assertEquals("Клуб-12", data.cards.single().barcodeValue)
        assertEquals(listOf("123"), data.contacts.single().phones)
    }

    @Test fun refusesUnrecognizedOrBrokenFiles() {
        assertThrows(IllegalArgumentException::class.java) { parse(row, 4) }
        assertThrows(IllegalArgumentException::class.java) { parse("$row,$row") }
        assertThrows(IllegalArgumentException::class.java) { parse(row.replace("\"a\"", "\"../a\"")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row.replace("QR_CODE", "OTHER")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row.replace("Клуб-12", "")) }
    }

    @Test fun mergeKeepsBothExistingRecords() {
        val data = parse(row)
        val merge = Backup.onlyNew(parse("$row," + row.replace("\"a\"", "\"b\"")), data)
        assertEquals("b", merge.cards.single().id)
        assertTrue(merge.contacts.isEmpty())
    }

    @Test fun firstBackupAndRetries() {
        val day = 86_400_000L
        assertTrue(AutoBackup.isDue(7, day, 0, true))
        assertFalse(AutoBackup.isDue(0, day, 0, true))
        assertFalse(AutoBackup.isDue(7, 7 * day, day, true))
        assertTrue(AutoBackup.isDue(7, 8 * day, day, true))
        assertFalse(AutoBackup.isDue(7, 8 * day, day, false))
    }

    @Test fun rotationMatchesOnlyGeneratedNames() {
        assertTrue(AutoBackup.isAutomatic("Cardly-auto-2026-12-10_10-01.json"))
        assertTrue(AutoBackup.isAutomatic("Cardly-auto-2026-12-10_10-01-30-123.json"))
        assertFalse(AutoBackup.isAutomatic("Cardly-auto-важное.json"))
        assertFalse(AutoBackup.isAutomatic("Cardly-auto-2026-12-10_10-01.json.bak"))
    }

    @Test fun handlesExplicitNullBooleanGracefully() {
        val json = """{"format":"cardly-backup","version":3,"cards":[{"id":"x","name":"Тест","barcodeValue":"1234","barcodeFormat":"CODE_128","showName":null,"favorite":null,"archived":null}]}"""
        val parsed = Backup.parse(json.reader())
        val card = parsed.cards.single()
        assertTrue(card.showName)
        assertFalse(card.favorite)
        assertFalse(card.archived)
    }

    @Test fun parsesPrettyPrintedBomEscapesNumbersAndUnknownLegacyFields() {
        val pretty = "\uFEFF" + """
            {
              "preventLock": true,
              "unknownNested": { "arr": [1, 2.5, true, null, "skip\"me\\now"] },
              "version": 3.0,
              "format": "cardly-backup",
              "cards": [
                {
                  "id": "card_1",
                  "name": "Лента \u00ABVIP\u00BB \uD83D\uDCB3 \/ Тест",
                  "barcodeValue": "4607001234567",
                  "barcodeFormat": "EAN_13",
                  "createdAt": 1798111497609,
                  "updatedAt": 1.798111497609e12,
                  "useCount": 12.0,
                  "sortOrder": 0,
                  "preventLock": false
                }
              ],
              "businessCards": null
            }
        """.trimIndent()
        val parsed = Backup.parse(pretty.reader())
        val card = parsed.cards.single()
        assertEquals("Лента «VIP» \uD83D\uDCB3 / Тест", card.name)
        assertEquals(1798111497609L, card.createdAt)
        assertEquals(1798111497609L, card.updatedAt)
        assertEquals(12L, card.useCount)
    }

    @Test fun rejectsDuplicateKeysFractionalLongsInvalidEscapesAndTrailingGarbage() {
        // Duplicate key
        assertThrows(IllegalArgumentException::class.java) {
            Backup.parse("""{"format":"cardly-backup","format":"cardly-backup","version":3,"cards":[$row]}""".reader())
        }
        // Fractional integer field
        assertThrows(IllegalArgumentException::class.java) {
            Backup.parse("""{"format":"cardly-backup","version":3,"cards":[{"id":"a","name":"A","barcodeValue":"1","barcodeFormat":"CODE_128","useCount":1.5}]}""".reader())
        }
        // Signed hex in \u escape
        assertThrows(IllegalArgumentException::class.java) {
            Backup.parse("""{"format":"cardly-backup","version":3,"cards":[{"id":"a","name":"A\u-001","barcodeValue":"1","barcodeFormat":"CODE_128"}]}""".reader())
        }
        // Trailing garbage after root object (e.g. non-truncated file tail)
        assertThrows(IllegalArgumentException::class.java) {
            Backup.parse("""{"format":"cardly-backup","version":3,"cards":[$row]}EXTRA""".reader())
        }
        // Trailing comma
        assertThrows(IllegalArgumentException::class.java) {
            Backup.parse("""{"format":"cardly-backup","version":3,"cards":[$row,]}""".reader())
        }
    }

    @Test fun streamsLargePhotoPayloadsAcrossBufferBoundariesIncrementally() {
        val fakeBase64 = "A".repeat(20_000) // > 2 × 8192 buffer size per card
        val decodedOrder = mutableListOf<Int>()
        val cardsJson = (1..25).joinToString(",") { i ->
            """{"id":"c_$i","name":"Карта $i","barcodeValue":"10000$i","barcodeFormat":"${BarcodeFormat.CODE_128.name}","frontImage":"$fakeBase64$i"}"""
        }
        val json = """{"format":"cardly-backup","version":3,"cards":[$cardsJson],"businessCards":[]}"""
        val parsed = Backup.parse(json.reader()) { b64 ->
            val idx = b64.removePrefix(fakeBase64).toInt()
            decodedOrder += idx
            "/tmp/restored_$idx.jpg"
        }
        assertEquals(25, parsed.cards.size)
        assertEquals((1..25).toList(), decodedOrder)
        assertEquals("/tmp/restored_25.jpg", parsed.cards.last().frontImagePath)
    }

    @Test fun parsesOptionalColorArgbField() {
        val color = 0xFFD9162B.toInt()
        val json = """{"format":"cardly-backup","version":3,"cards":[
            {"id":"c1","name":"Цветная","barcodeValue":"1111","barcodeFormat":"CODE_128","colorArgb":$color},
            {"id":"c2","name":"Авто","barcodeValue":"2222","barcodeFormat":"CODE_128","colorArgb":null},
            {"id":"c3","name":"Старая","barcodeValue":"3333","barcodeFormat":"CODE_128"}
        ]}"""
        val parsed = Backup.parse(json.reader())
        assertEquals(color, parsed.cards[0].colorArgb)
        assertNull(parsed.cards[1].colorArgb)
        assertNull(parsed.cards[2].colorArgb)
    }
}
