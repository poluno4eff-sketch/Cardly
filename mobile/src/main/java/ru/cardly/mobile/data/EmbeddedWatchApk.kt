package ru.cardly.mobile.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.cardly.mobile.R

/**
 * Извлечение встроенного APK для часов Wear OS (из assets/cardly-watch.apk) в публичной сборке.
 * Сохраняет файл в папку «Загрузки» без сторонних ссылок и без доступа в сеть.
 */
object EmbeddedWatchApk {
    const val ASSET_NAME = "cardly-watch.apk"
    const val APK_MIME = "application/vnd.android.package-archive"

    sealed interface SaveResult {
        data class Saved(val fileName: String) : SaveResult
        data class NeedsDocumentPicker(val fileName: String) : SaveResult
        data class Error(val message: String) : SaveResult
    }

    fun fileName(version: String): String {
        val clean = version.trim().replace(Regex("[^0-9A-Za-z._-]"), "")
        return if (clean.isNotEmpty()) "Cardly-$clean-watch.apk" else "Cardly-watch.apk"
    }

    private fun openAsset(context: Context): InputStream = context.assets.open(ASSET_NAME)

    suspend fun saveToDownloads(context: Context, version: String): SaveResult = withContext(Dispatchers.IO) {
        val name = fileName(version)
        val hasAsset = runCatching { openAsset(context).use { true } }.getOrDefault(false)
        if (!hasAsset) {
            return@withContext SaveResult.Error(context.getString(R.string.watch_apk_not_found))
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext SaveResult.NeedsDocumentPicker(name)
        }
        runCatching {
            val resolver = context.contentResolver
            runCatching {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(name),
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, APK_MIME)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching SaveResult.Error(context.getString(R.string.watch_apk_create_failed))
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    openAsset(context).use { input -> input.copyTo(out) }
                    out.flush()
                } ?: run {
                    resolver.delete(uri, null, null)
                    return@runCatching SaveResult.Error(context.getString(R.string.watch_apk_write_failed))
                }
                val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, ready, null, null)
                SaveResult.Saved(name)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        }.getOrElse { err ->
            SaveResult.Error(err.localizedMessage ?: context.getString(R.string.settings_save_watch_apk_toast_failed))
        }
    }

    suspend fun saveToUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val out = context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri, "w")
                ?: return@runCatching false
            out.use { stream ->
                openAsset(context).use { input -> input.copyTo(stream) }
                stream.flush()
            }
            true
        }.getOrDefault(false)
    }
}
