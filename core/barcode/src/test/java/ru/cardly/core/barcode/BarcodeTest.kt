package ru.cardly.core.barcode

import com.google.zxing.qrcode.decoder.Decoder
import org.junit.Assert.*
import org.junit.Test
import ru.cardly.core.model.BarcodeFormat.*

class BarcodeTest {
    @Test fun editedQrKeepsUnicode() {
        val matrix = encodeMatrix("Клуб-123", QR_CODE, 1, 1, 0)
        assertEquals("Клуб-123", Decoder().decode(matrix).text)
    }

    @Test fun neverInventAFormat() {
        assertFalse(canEncodeBarcode("Клуб-123", CODE_128))
        assertFalse(canEncodeBarcode("1234", UNKNOWN))
        assertFalse(canEncodeBarcode(" ", QR_CODE))
    }

    @Test fun eanCannotChangePrintedNumber() {
        assertFalse(canEncodeBarcode("400638133393", EAN_13))
        assertFalse(canEncodeBarcode("4006381333930", EAN_13))
        assertEquals(EAN_13, guessBarcodeFormat("4006381333931"))
        assertTrue(canEncodeBarcode("4006381333931", EAN_13))
    }

    @Test fun longCodeRetainsEveryBar() {
        val matrix = encodeMatrix("A".repeat(82), CODE_128, 900, 430, 0)
        assertTrue(matrix.width > 900)
        assertTrue(matrix[matrix.width - 1, 0])
        assertFalse(canEncodeBarcode("A".repeat(10000), CODE_128))
    }

    @Test fun recommendedAspectRatioCoversSquareAndPdf417() {
        assertEquals(1f, BarcodeBitmapRenderer.recommendedAspectRatio(QR_CODE), 0.001f)
        assertEquals(1f, BarcodeBitmapRenderer.recommendedAspectRatio(AZTEC), 0.001f)
        assertEquals(2.5f, BarcodeBitmapRenderer.recommendedAspectRatio(PDF_417), 0.001f)
        assertEquals(2.2f, BarcodeBitmapRenderer.recommendedAspectRatio(CODE_128), 0.001f)
    }

    @Test fun narrowWatchWidthStillEncodesDenseCode128() {
        val matrix = encodeMatrix("CARDLY-0123456789-ABCDEFGHIJK", CODE_128, 280, 120, 1)
        assertTrue(matrix.width > 0 && matrix.height >= 120)
    }
}
