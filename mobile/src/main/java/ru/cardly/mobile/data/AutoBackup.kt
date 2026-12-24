package ru.cardly.mobile.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.cardly.mobile.R
import ru.cardly.mobile.ui.CardlyPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Автоматическая резервная копия: раз в день или раз в неделю, хранятся последние [KEEP] файлов.
 * Папка — «Cardly» в корне памяти (выбирается один раз через системное окно).
 * Пока папка не выбрана, копии пишутся в «Загрузки/Cardly».
 * Копия не создаётся, если карты и визитки не менялись с прошлого раза.
 */
object AutoBackup {
    private val lock = Mutex()
    private val generatedName = Regex("""Cardly-auto-\d{4}-\d\d-\d\d_\d\d-\d\d(?:-\d\d-\d{3})?\.json""")
    internal fun isAutomatic(name: String) = generatedName.matches(name)
    internal fun isDue(days: Int, now: Long, last: Long, changed: Boolean) =
        days > 0 && (last == 0L || changed && (now < last || now - last >= days * DAY_MS))

    fun schedule(context: Context, days: Int) {
        val work = WorkManager.getInstance(context)
        val name = "cardly-periodic-backup"
        if (days <= 0) work.cancelUniqueWork(name)
        else work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BackupWorker>(6, TimeUnit.HOURS)
                .setInitialDelay(15, TimeUnit.MINUTES).build())
    }

    private const val KEEP = 10
    private const val PREFIX = "Cardly-auto-"
    private const val PREFS = "cardly_auto_backup"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    data class State(val lastTime: Long, val folderUri: String?, val failed: Boolean)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun state(context: Context) = prefs(context).let { State(it.getLong("last", 0L), it.getString("folder", null), it.getBoolean("failed", false)) }

    fun setFolder(context: Context, uri: Uri?) {
        prefs(context).edit().remove("last").remove("failed").putString("folder", uri?.toString()).putBoolean("asked", true).apply()
    }

    /** Нужно ли один раз предложить выбрать папку «Cardly» в корне памяти. */
    fun shouldAskFolder(context: Context): Boolean {
        val p = prefs(context)
        return Build.VERSION.SDK_INT >= 26 && p.getString("folder", null) == null && !p.getBoolean("asked", false)
    }

    fun markAsked(context: Context) { prefs(context).edit().putBoolean("asked", true).apply() }

    /** Окно выбора папки открывается сразу в корне внутренней памяти (или в «Cardly», если она уже есть). */
    fun initialFolderUri(): Uri =
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:")

    /** Название выбранной папки для показа в настройках. */
    fun folderTitle(context: Context): String {
        val folder = state(context).folderUri ?: return context.getString(
            if (Build.VERSION.SDK_INT >= 29) R.string.backup_folder_downloads else R.string.backup_folder_app,
        )
        return runCatching {
            val id = Uri.decode(DocumentsContract.getTreeDocumentId(Uri.parse(folder)))
            val path = id.substringAfter(':').trim('/').ifBlank { "Cardly" }.replace("/", " › ")
            if (id.startsWith("primary:")) context.getString(R.string.backup_folder_storage, path) else path
        }.getOrDefault(context.getString(R.string.backup_folder_selected))
    }

    /** Делает копию, если пора и данные менялись. Вызывать из фонового потока. */
    suspend fun runIfDue(context: Context, force: Boolean = false): Boolean = lock.withLock {
        val days = CardlyPreferences(context).load().autoBackupDays
        if (days <= 0 && !force) return false
        val content = Backup.snapshot(context)
        if (content.cards.isEmpty() && content.contacts.isEmpty()) return false
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val signature = (content.cards.sortedBy { it.id }.joinToString { "${it.id}:${it.updatedAt}" } + "|" +
            content.contacts.sortedBy { it.id }.joinToString { "${it.id}:${it.updatedAt}" }).hashCode()
        if (!force && !isDue(days, now, prefs.getLong("last", 0L), prefs.getInt("signature", 0) != signature)) return false
        val folder = prefs.getString("folder", null)
        val name = PREFIX + SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", Locale.US).format(Date(now)) + ".json"
        val ok = runCatching {
            when {
                folder != null -> writeToTree(context, Uri.parse(folder), name, content)
                Build.VERSION.SDK_INT >= 29 -> writeToDownloads(context, name, content)
                else -> writeToAppFolder(context, name, content)
            }
        }.getOrDefault(false)
        if (folder == prefs.getString("folder", null)) {
            val edit = prefs.edit().putBoolean("failed", !ok)
            if (ok) edit.putLong("last", now).putInt("signature", signature)
            edit.apply()
        }
        return ok
    }

    // ---------- Выбранная пользователем папка ----------

    private fun writeToTree(context: Context, tree: Uri, name: String, content: Backup.Content): Boolean {
        val resolver = context.contentResolver
        val parent = cardlyFolder(context, tree) ?: return false
        val file = DocumentsContract.createDocument(resolver, parent, "application/json", name) ?: return false
        if (!Backup.export(context, file, content)) {
            runCatching { DocumentsContract.deleteDocument(resolver, file) }
            return false
        }
        // Оставляем только последние KEEP автокопий.
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        val found = mutableListOf<Pair<String, String>>() // имя, id
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { c -> while (c.moveToNext()) if (c.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR) found += c.getString(0).orEmpty() to c.getString(1) }
        found.filter { isAutomatic(it.first) }.sortedByDescending { it.first }.drop(KEEP).forEach { (_, id) ->
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
        return true
    }

    /**
     * Если выбран корень памяти (можно на Android 8–10), сами создаём в нём папку «Cardly».
     * Иначе пишем прямо в выбранную папку.
     */
    private fun cardlyFolder(context: Context, tree: Uri): Uri? {
        val resolver = context.contentResolver
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
        if (!treeId.endsWith(":")) return root
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(0) == "Cardly" && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(1))
            }
        }
        return DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, "Cardly")
    }

    // ---------- «Загрузки/Cardly» (Android 10+) ----------

    @androidx.annotation.RequiresApi(29)
    private fun writeToDownloads(context: Context, name: String, content: Backup.Content): Boolean {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Cardly")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return false
        val ok = Backup.export(context, uri, content)
        if (!ok) { resolver.delete(uri, null, null); return false }
        if (resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) != 1) {
            resolver.delete(uri, null, null)
            return false
        }
        // Приложение видит только свои файлы — удаляем лишние старые автокопии.
        val old = mutableListOf<Long>()
        resolver.query(
            collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf("$PREFIX%", Environment.DIRECTORY_DOWNLOADS + "/Cardly/"),
            "${MediaStore.MediaColumns.DISPLAY_NAME} DESC",
        )?.use { c -> while (c.moveToNext()) if (isAutomatic(c.getString(1).orEmpty())) old += c.getLong(0) }
        old.drop(KEEP).forEach { id -> runCatching { resolver.delete(android.content.ContentUris.withAppendedId(collection, id), null, null) } }
        return true
    }

    // ---------- Android 8–9: папка приложения ----------

    private fun writeToAppFolder(context: Context, name: String, content: Backup.Content): Boolean {
        val dir = File(context.getExternalFilesDir(null), "Cardly").apply { mkdirs() }
        val file = File(dir, name)
        if (!Backup.export(context, Uri.fromFile(file), content)) { file.delete(); return false }
        dir.listFiles()?.filter { it.isFile && isAutomatic(it.name) }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        return true
    }
}

class BackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            AutoBackup.runIfDue(applicationContext)
            if (AutoBackup.state(applicationContext).failed && runAttemptCount < 2) Result.retry() else Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
