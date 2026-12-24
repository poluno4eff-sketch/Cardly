package ru.cardly.mobile.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Работа с картинками карт и визиток: уменьшенная загрузка с кешем и без
 * синхронного файлового I/O (`File.lastModified()`) в основном потоке.
 */
object CardImages {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(64L * 1024 * 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val versionCounter = AtomicLong(1L)
    private val pathVersions = ConcurrentHashMap<String, Long>()

    private fun key(path: String, width: Int): String = "$path:${pathVersions[path] ?: 0L}:$width"

    fun invalidate(path: String?) {
        if (!path.isNullOrBlank()) pathVersions[path] = versionCounter.incrementAndGet()
    }

    fun cached(path: String?, width: Int): Bitmap? = path?.let { cache.get(key(it, width)) }

    /** Загружает картинку не шире [width] пикселей (с запасом ×2 по степени двойки). */
    fun load(path: String?, width: Int = 1080): Bitmap? {
        if (path.isNullOrBlank()) return null
        val k = key(path, width)
        cache.get(k)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        val bitmap = runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull() ?: return null
        cache.put(k, bitmap)
        return bitmap
    }

    fun decodeUri(context: Context, uri: Uri): Bitmap? = if (Build.VERSION.SDK_INT >= 28) {
        runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longSide = maxOf(info.size.width, info.size.height)
                if (longSide > 2600) {
                    val scale = 2600f / longSide
                    decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                }
            }
        }.getOrNull()
    } else {
        decodeUriLegacy(context, uri)
    }

    @SuppressLint("ExifInterface")
    private fun decodeUriLegacy(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2600) sample *= 2
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return@runCatching raw
        }
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
            if (it !== raw) raw.recycle()
        }
    }.getOrNull()

    /** Сохраняет выбранную картинку во временную папку (JPEG, длинная сторона ≤ [maxSide]). */
    fun stage(context: Context, uri: Uri, maxSide: Int = 1600): String? = runCatching {
        val decoded = decodeUri(context, uri) ?: error("cannot decode")
        try {
            stageBitmap(context, decoded, maxSide)
        } finally {
            decoded.recycle()
        }
    }.getOrNull()

    fun stageBitmap(context: Context, source: Bitmap, maxSide: Int = 1600): String? = runCatching {
        val directory = File(context.cacheDir, "image_staging").apply { mkdirs() }
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height).coerceAtLeast(1))
        val output = if (scale < 1f) Bitmap.createScaledBitmap(
            source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true,
        ) else source
        try {
            val file = File(directory, "${UUID.randomUUID()}.jpg")
            FileOutputStream(file).use { check(output.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            invalidate(file.absolutePath)
            file.absolutePath
        } finally {
            if (output !== source) output.recycle()
        }
    }.getOrNull()

    /** Удаляет осиротевшие временные файлы старше [maxAgeMs] (по умолчанию 24 ч) из `cacheDir/image_staging`. */
    fun pruneStagingCache(context: Context, maxAgeMs: Long = 24L * 60 * 60 * 1000) {
        runCatching {
            val directory = File(context.cacheDir, "image_staging")
            if (!directory.isDirectory) return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            directory.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) file.delete()
            }
        }
    }

    /** Черновики храним до завершения записи обеих сторон и самой карты. */
    class Pending(private val context: Context, private val folder: String) {
        private val staged = mutableListOf<String>()
        private val created = mutableListOf<String>()
        private val old = mutableListOf<String>()

        fun side(path: String?, remove: Boolean, original: String?): String? {
            if (path == null && !remove) return original
            if (path == null) {
                original?.let(old::add)
                return null
            }
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) {
                // Если временный файл в cacheDir был очищен системой во время долгой паузы, не срываем сохранение текстовых полей.
                return if (remove) {
                    original?.let(old::add)
                    null
                } else {
                    original
                }
            }
            original?.let(old::add)
            val directory = File(context.filesDir, folder).apply { mkdirs() }
            val target = File.createTempFile("photo-", ".jpg", directory)
            created.add(target.absolutePath)
            staged.add(path)
            file.copyTo(target, overwrite = true)
            invalidate(target.absolutePath)
            return target.absolutePath
        }

        fun finish(saved: Boolean) {
            (if (saved) old + staged else created).forEach(CardImages::delete)
        }
    }

    fun delete(path: String?) {
        if (!path.isNullOrBlank()) {
            invalidate(path)
            runCatching { File(path).delete() }
        }
    }
}

/** Картинка для показа в интерфейсе: грузится в фоне, из кеша — сразу. */
@Composable
fun rememberImage(path: String?, width: Int = 1080): State<Bitmap?> =
    produceState(initialValue = CardImages.cached(path, width), path, width) {
        if (path.isNullOrBlank()) { value = null; return@produceState }
        value = CardImages.cached(path, width) ?: withContext(Dispatchers.IO) { CardImages.load(path, width) }
    }
