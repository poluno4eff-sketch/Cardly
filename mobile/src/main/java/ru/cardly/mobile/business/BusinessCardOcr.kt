package ru.cardly.mobile.business

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.mobile.scan.decodeBarcode

data class RecognizedCard(val contact: ParsedContact, val rawText: String)

/**
 * Распознавание визитки полностью на телефоне, без Интернета.
 * 1) Если на визитке есть QR с контактом (vCard/MeCard) — берём данные из него.
 * 2) Текст распознаём Tesseract (русский + английский) с ОДНОЙ инициализацией
 *    движка на все стороны визитки (вдвое быстрее на двусторонних визитках).
 */
object BusinessCardOcr {
    private const val LANGUAGES = "rus+eng"
    private val LOCK = Any()

    suspend fun recognize(context: Context, imagePaths: List<String>): RecognizedCard = withContext(Dispatchers.Default) {
        val validPaths = imagePaths.filter { it.isNotBlank() && File(it).isFile }
        if (validPaths.isEmpty()) return@withContext RecognizedCard(ParsedContact(), "")
        val dataPath = synchronized(LOCK) { prepareTessData(context) }
        var qrContact: ParsedContact? = null
        val bitmaps = mutableListOf<Bitmap>()
        try {
            for (path in validPaths) {
                coroutineContext.ensureActive()
                val bitmap = loadForOcr(path) ?: continue
                bitmaps += bitmap
                if (qrContact == null) {
                    decodeBarcode(context, bitmap)?.takeIf { it.format == BarcodeFormat.QR_CODE }?.let { qr ->
                        qrContact = VCardParser.parse(qr.value)
                    }
                }
            }
            val lines = mutableListOf<OcrLine>()
            val text = StringBuilder()
            if (dataPath != null && bitmaps.isNotEmpty()) {
                coroutineContext.ensureActive()
                synchronized(LOCK) {
                    val tess = TessBaseAPI()
                    try {
                        if (tess.init(dataPath, LANGUAGES)) {
                            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                            for (bitmap in bitmaps) {
                                tess.setImage(bitmap)
                                val fullText = tess.getUTF8Text().orEmpty()
                                val sideLines = mutableListOf<OcrLine>()
                                val iterator = tess.resultIterator
                                if (iterator != null) {
                                    iterator.begin()
                                    do {
                                        val lineText = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                                        val rect = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                                        if (!lineText.isNullOrBlank()) sideLines += OcrLine(lineText.trim(), rect?.height() ?: 0)
                                    } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
                                    iterator.delete()
                                }
                                if (sideLines.isEmpty()) sideLines += fullText.lines().map { OcrLine(it) }
                                lines += sideLines
                                if (fullText.isNotBlank()) text.append(fullText.trim()).append("\n\n")
                            }
                        }
                    } catch (_: Throwable) {
                        // Не срываем сохранение визитки при ошибке нативного движка.
                    } finally {
                        tess.recycle()
                    }
                }
            }
            val ocrContact = BusinessCardParser.parse(lines)
            val contact = qrContact?.mergedWith(ocrContact) ?: ocrContact
            RecognizedCard(contact, text.toString().trim())
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    /** Визитка ~90 мм: ширина около 2000 px даёт Tesseract нужные ~300 dpi. */
    private fun loadForOcr(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(path, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2000) sample *= 2
        val source = runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull() ?: return null
        val longSide = maxOf(source.width, source.height)
        val scale = 2000f / longSide
        if (scale in 0.85f..1.15f) return source
        val scaled = Bitmap.createScaledBitmap(
            source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true,
        )
        if (scaled !== source) source.recycle()
        return scaled
    }

    /** Копирует языковые модели из APK в папку приложения (один раз, внутри LOCK). */
    private fun prepareTessData(context: Context): String? = runCatching {
        val root = File(context.filesDir, "tesseract")
        val tessdata = File(root, "tessdata").apply { mkdirs() }
        for (lang in listOf("rus", "eng")) {
            val target = File(tessdata, "$lang.traineddata")
            if (target.isFile && target.length() > 0) continue
            val tmp = File(tessdata, "$lang.tmp")
            try {
                context.assets.open("tessdata/$lang.traineddata").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
            } finally {
                runCatching { tmp.delete() }
            }
        }
        root.absolutePath
    }.getOrNull()
}
