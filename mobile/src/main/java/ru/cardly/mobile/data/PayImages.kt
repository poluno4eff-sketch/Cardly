package ru.cardly.mobile.data

import android.content.Context
import java.io.File
import ru.cardly.core.sync.WearPayCardPublisher

/** Отметка о передаче остаётся до приёма изменения службой Data Layer, в том числе при удалении. */
class PayImages(private val context: Context) {
    private val dir = File(context.filesDir, "pay_card")
    private val prefs = context.getSharedPreferences("cardly_pay_image", Context.MODE_PRIVATE)

    fun current(): File? {
        val name = prefs.getString("file", null)
        if (name != null) {
            if (name.isBlank()) return null
            val candidate = File(dir, name)
            return candidate.takeIf { it.isFile && it.length() > 0L }
        }
        return dir.listFiles()?.filter { it.isFile && it.extension == "jpg" && it.length() > 0L }
            ?.maxByOrNull { it.lastModified() }
    }

    fun update(bytes: ByteArray?): Boolean = synchronized(lock) {
        dir.mkdirs()
        val target = bytes?.let {
            check(it.isNotEmpty())
            val temporary = File.createTempFile("card-", ".tmp", dir)
            val photo = File(dir, "${temporary.nameWithoutExtension}.jpg")
            try {
                temporary.writeBytes(it)
                if (!temporary.renameTo(photo)) temporary.copyTo(photo, overwrite = true)
            } finally { temporary.delete() }
            CardImages.invalidate(photo.absolutePath)
            photo
        }
        check(prefs.edit().putString("file", target?.name.orEmpty()).putBoolean("pending", true).commit())
        dir.listFiles()?.filter { it != target && it.extension == "jpg" }?.forEach { it.delete() }
        retry()
    }

    fun hasPending(): Boolean = prefs.getBoolean("pending", false)

    fun retry(): Boolean = synchronized(lock) {
        if (!prefs.getBoolean("pending", false)) return true
        val name = prefs.getString("file", null)
        val file = current()
        // Если ожидался файл, но он исчез с диска — очищаем запись и отправляем удаление на часы, чтобы там не висела старая обложка.
        if (!name.isNullOrBlank() && file == null) {
            prefs.edit().putString("file", "").apply()
        }
        val accepted = runCatching { WearPayCardPublisher(context).publish(file?.readBytes()) }.getOrDefault(false)
        if (accepted) prefs.edit().remove("pending").apply()
        accepted
    }

    companion object {
        private val lock = Any()
        fun current(context: Context): File? = PayImages(context).current()
    }
}
