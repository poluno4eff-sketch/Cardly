package ru.cardly.mobile.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import java.io.File
import java.io.Reader
import java.math.BigDecimal
import java.util.UUID
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import ru.cardly.core.barcode.canEncodeBarcode
import ru.cardly.core.data.CardDatabase
import ru.cardly.core.data.toEntity
import ru.cardly.core.data.toModel
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.BusinessCard
import ru.cardly.core.model.Card

/** Резервная копия Cardly: потоковый экспорт и потоковый строгий импорт одного JSON-файла (без OOM на больших коллекциях фото). */
object Backup {
    data class Content(val cards: List<Card>, val contacts: List<BusinessCard>)
    data class ExportResult(val success: Boolean, val skippedImages: Int = 0)

    private const val MAX_PHOTO = 12L * 1024 * 1024
    private val idPattern = Regex("[A-Za-z0-9_-]{1,128}")

    private fun encodeImage(path: String?, onSkipped: () -> Unit): String? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile || file.length() !in 1..MAX_PHOTO) {
            onSkipped()
            return null
        }
        return runCatching { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }
            .onFailure { onSkipped() }
            .getOrNull()
    }

    /** Совместимый обёрточный вызов для AutoBackup. */
    fun export(context: Context, uri: Uri, content: Content): Boolean =
        exportDetailed(context, uri, content).success

    /**
     * Потоковый экспорт: отсутствующие/битые файлы фото пропускаются вместо срыва всего бэкапа.
     * Сначала открывает `"wt"` (чтобы обрезать хвост при перезаписи существующего файла), с фолбэком на `"w"`.
     */
    fun exportDetailed(context: Context, uri: Uri, content: Content): ExportResult {
        var skipped = 0
        val ok = runCatching {
            val stream = runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                ?: checkNotNull(context.contentResolver.openOutputStream(uri, "w"))
            stream.bufferedWriter().use { out ->
                out.write("""{"format":"cardly-backup","version":3,"cards":[""")
                var first = true
                fun writeItem(item: JSONObject) {
                    if (!first) out.write(",")
                    out.write(item.toString())
                    first = false
                }
                content.cards.forEach { card ->
                    writeItem(JSONObject().apply {
                        put("id", card.id); put("name", card.name); put("barcodeValue", card.barcodeValue)
                        put("barcodeFormat", card.barcodeFormat.name); put("cardNumber", card.cardNumber); put("note", card.note)
                        put("showName", card.showName); put("groupId", card.groupId); put("favorite", card.favorite)
                        card.colorArgb?.let { put("colorArgb", it) }
                        put("archived", card.archived); put("createdAt", card.createdAt); put("updatedAt", card.updatedAt)
                        put("lastUsedAt", card.lastUsedAt); put("useCount", card.useCount)
                        put("validFrom", card.validFrom); put("validUntil", card.validUntil)
                        put("sortOrder", card.sortOrder); put("revision", card.revision)
                        encodeImage(card.frontImagePath) { skipped++ }?.let { put("frontImage", it) }
                        encodeImage(card.backImagePath) { skipped++ }?.let { put("backImage", it) }
                    })
                }
                out.write("""],"businessCards":[""")
                first = true
                content.contacts.forEach { c ->
                    writeItem(JSONObject().apply {
                        put("id", c.id); put("fullName", c.fullName); put("company", c.company); put("position", c.position)
                        put("phones", JSONArray(c.phones)); put("emails", JSONArray(c.emails)); put("websites", JSONArray(c.websites))
                        put("address", c.address); put("note", c.note); put("rawText", c.rawText); put("favorite", c.favorite)
                        put("createdAt", c.createdAt); put("updatedAt", c.updatedAt); put("lastUsedAt", c.lastUsedAt)
                        encodeImage(c.frontImagePath) { skipped++ }?.let { put("frontImage", it) }
                        encodeImage(c.backImagePath) { skipped++ }?.let { put("backImage", it) }
                    })
                }
                out.write("]}")
            }
        }.isSuccess
        return ExportResult(success = ok, skippedImages = skipped)
    }

    /**
     * Потоковый разбор резервной копии: в памяти одновременно находится не более одной base64-фотографии,
     * которая сразу декодируется на диск через [image] и освобождается сборщиком мусора.
     */
    internal fun parse(reader: Reader, image: (String) -> String = { error("Unexpected photo") }): Content {
        val now = System.currentTimeMillis()
        val cards = mutableListOf<Card>()
        val contacts = mutableListOf<BusinessCard>()
        val seenCardIds = HashSet<String>()
        val seenContactIds = HashSet<String>()

        var format: String? = null
        var version: Long? = null
        var hasCards = false

        val jr = StrictJsonReader(reader)
        jr.readObject { key ->
            when (key) {
                "format" -> format = jr.nextString()
                "version" -> version = jr.nextLongOrNull()
                "cards" -> {
                    hasCards = true
                    jr.readArray {
                        cards += parseCardRow(jr, now, seenCardIds, image)
                    }
                }
                "businessCards" -> {
                    if (!jr.tryConsumeNull()) {
                        jr.readArray {
                            contacts += parseContactRow(jr, now, seenContactIds, image)
                        }
                    }
                }
                else -> jr.skipValue()
            }
        }
        jr.expectEof()

        require(format == "cardly-backup") { "Invalid or missing format" }
        require(version != null && version in 1L..3L) { "Invalid or missing version" }
        require(hasCards) { "Missing cards" }
        require(cards.isNotEmpty() || contacts.isNotEmpty()) { "Empty backup" }
        return Content(cards, contacts)
    }

    private fun parseCardRow(
        jr: StrictJsonReader,
        now: Long,
        seenIds: MutableSet<String>,
        image: (String) -> String,
    ): Card {
        var id = ""
        var name = ""
        var code = ""
        var formatRaw: String? = null
        var cardNumber: String? = null
        var note = ""
        var frontImagePath: String? = null
        var backImagePath: String? = null
        var showName = true
        var colorArgb: Int? = null
        var groupId: String? = null
        var favorite = false
        var archived = false
        var createdAt: Long? = null
        var updatedAt: Long? = null
        var lastUsedAt: Long? = null
        var useCount: Long? = null
        var validFrom: Long? = null
        var validUntil: Long? = null
        var sortOrder: Long? = null
        var revision: Long? = null

        jr.readObject { key ->
            when (key) {
                "id" -> id = jr.nextStringOrNull().orEmpty()
                "name" -> name = jr.nextStringOrNull().orEmpty()
                "barcodeValue" -> code = jr.nextStringOrNull().orEmpty()
                "barcodeFormat" -> formatRaw = jr.nextStringOrNull()
                "cardNumber" -> cardNumber = jr.nextStringOrNull()
                "note" -> note = jr.nextStringOrNull().orEmpty()
                "frontImage" -> frontImagePath = jr.nextStringOrNull()?.takeIf(String::isNotBlank)?.let(image)
                "backImage" -> backImagePath = jr.nextStringOrNull()?.takeIf(String::isNotBlank)?.let(image)
                "showName" -> showName = jr.nextBooleanOrNull() ?: true
                "colorArgb" -> colorArgb = jr.nextLongOrNull()?.toInt()
                "groupId" -> groupId = jr.nextStringOrNull()?.ifBlank { null }
                "favorite" -> favorite = jr.nextBooleanOrNull() ?: false
                "archived" -> archived = jr.nextBooleanOrNull() ?: false
                "createdAt" -> createdAt = jr.nextLongOrNull()
                "updatedAt" -> updatedAt = jr.nextLongOrNull()
                "lastUsedAt" -> lastUsedAt = jr.nextLongOrNull()
                "useCount" -> useCount = jr.nextLongOrNull()
                "validFrom" -> validFrom = jr.nextLongOrNull()
                "validUntil" -> validUntil = jr.nextLongOrNull()
                "sortOrder" -> sortOrder = jr.nextLongOrNull()
                "revision" -> revision = jr.nextLongOrNull()
                else -> jr.skipValue()
            }
        }

        require(id.matches(idPattern) && seenIds.add(id)) { "Invalid or duplicate id: $id" }
        require(name.isNotBlank() && code.isNotBlank()) { "Card name and barcodeValue required" }
        val fmtName = formatRaw ?: throw IllegalArgumentException("Missing barcodeFormat")
        val barcodeFormat = BarcodeFormat.valueOf(fmtName)
        return Card(
            id = id,
            name = name,
            barcodeValue = code,
            barcodeFormat = barcodeFormat,
            cardNumber = cardNumber ?: code,
            note = note,
            frontImagePath = frontImagePath,
            backImagePath = backImagePath,
            showName = showName,
            colorArgb = colorArgb,
            groupId = groupId,
            favorite = favorite,
            archived = archived,
            createdAt = createdAt ?: now,
            updatedAt = updatedAt ?: now,
            lastUsedAt = lastUsedAt,
            useCount = useCount ?: 0L,
            validFrom = validFrom,
            validUntil = validUntil,
            sortOrder = sortOrder ?: now,
            revision = revision ?: 1L,
        )
    }

    private fun parseContactRow(
        jr: StrictJsonReader,
        now: Long,
        seenIds: MutableSet<String>,
        image: (String) -> String,
    ): BusinessCard {
        var id = ""
        var fullName = ""
        var company = ""
        var position = ""
        var phones: List<String> = emptyList()
        var emails: List<String> = emptyList()
        var websites: List<String> = emptyList()
        var address = ""
        var note = ""
        var rawText = ""
        var frontImagePath: String? = null
        var backImagePath: String? = null
        var favorite = false
        var createdAt: Long? = null
        var updatedAt: Long? = null
        var lastUsedAt: Long? = null

        jr.readObject { key ->
            when (key) {
                "id" -> id = jr.nextStringOrNull().orEmpty()
                "fullName" -> fullName = jr.nextStringOrNull().orEmpty()
                "company" -> company = jr.nextStringOrNull().orEmpty()
                "position" -> position = jr.nextStringOrNull().orEmpty()
                "phones" -> phones = jr.nextStringList()
                "emails" -> emails = jr.nextStringList()
                "websites" -> websites = jr.nextStringList()
                "address" -> address = jr.nextStringOrNull().orEmpty()
                "note" -> note = jr.nextStringOrNull().orEmpty()
                "rawText" -> rawText = jr.nextStringOrNull().orEmpty()
                "frontImage" -> frontImagePath = jr.nextStringOrNull()?.takeIf(String::isNotBlank)?.let(image)
                "backImage" -> backImagePath = jr.nextStringOrNull()?.takeIf(String::isNotBlank)?.let(image)
                "favorite" -> favorite = jr.nextBooleanOrNull() ?: false
                "createdAt" -> createdAt = jr.nextLongOrNull()
                "updatedAt" -> updatedAt = jr.nextLongOrNull()
                "lastUsedAt" -> lastUsedAt = jr.nextLongOrNull()
                else -> jr.skipValue()
            }
        }

        require(id.matches(idPattern) && seenIds.add(id)) { "Invalid or duplicate contact id: $id" }
        val contact = BusinessCard(
            id = id,
            fullName = fullName,
            company = company,
            position = position,
            phones = phones,
            emails = emails,
            websites = websites,
            address = address,
            note = note,
            rawText = rawText,
            frontImagePath = frontImagePath,
            backImagePath = backImagePath,
            favorite = favorite,
            createdAt = createdAt ?: now,
            updatedAt = updatedAt ?: now,
            lastUsedAt = lastUsedAt,
        )
        require(
            listOf(
                contact.fullName, contact.company, contact.position, contact.address,
                contact.note, contact.rawText, contact.frontImagePath, contact.backImagePath,
            ).any { !it.isNullOrBlank() } ||
                (contact.phones + contact.emails + contact.websites).any { it.isNotBlank() },
        ) { "Empty business card" }
        return contact
    }

    /**
     * Потоковый строгий JSON-парсер по RFC 8259 поверх [Reader] на чистом Kotlin
     * (фиксированный буфер 8 КБ, без загрузки всего файла в память, работает в JVM-тестах).
     */
    private class StrictJsonReader(private val reader: Reader) {
        private val buf = CharArray(8192)
        private var pos = 0
        private var limit = 0
        private var eof = false
        private var checkedBom = false

        private fun fill(): Boolean {
            if (pos < limit) return true
            if (eof) return false
            while (true) {
                val n = reader.read(buf, 0, buf.size)
                if (n < 0) {
                    eof = true
                    return false
                }
                if (n == 0) continue
                pos = 0
                limit = n
                if (!checkedBom) {
                    checkedBom = true
                    if (buf[0] == '\uFEFF') {
                        pos = 1
                        if (pos >= limit) continue
                    }
                }
                return true
            }
        }

        private fun peekChar(): Int = if (pos < limit || fill()) buf[pos].code else -1
        private fun nextChar(): Int = if (pos < limit || fill()) buf[pos++].code else -1

        private fun skipWs() {
            while (true) {
                when (peekChar()) {
                    ' '.code, '\n'.code, '\r'.code, '\t'.code -> pos++
                    else -> return
                }
            }
        }

        private fun expectLiteral(lit: String) {
            for (expected in lit) {
                require(nextChar() == expected.code) { "Expected '$lit'" }
            }
        }

        fun expectEof() {
            skipWs()
            require(peekChar() == -1) { "Trailing content after JSON root" }
        }

        fun tryConsumeNull(): Boolean {
            skipWs()
            if (peekChar() != 'n'.code) return false
            expectLiteral("null")
            return true
        }

        fun readObject(onField: (String) -> Unit) {
            skipWs()
            require(nextChar() == '{'.code) { "Expected '{'" }
            skipWs()
            if (peekChar() == '}'.code) {
                nextChar()
                return
            }
            val seenKeys = HashSet<String>()
            while (true) {
                skipWs()
                require(peekChar() == '"'.code) { "Expected string key" }
                val key = nextString()
                require(seenKeys.add(key)) { "Duplicate key: $key" }
                skipWs()
                require(nextChar() == ':'.code) { "Expected ':'" }
                onField(key)
                skipWs()
                when (nextChar()) {
                    ','.code -> {
                        skipWs()
                        require(peekChar() == '"'.code) { "Trailing comma in object" }
                    }
                    '}'.code -> return
                    else -> throw IllegalArgumentException("Expected ',' or '}'")
                }
            }
        }

        fun readArray(onElement: () -> Unit) {
            skipWs()
            require(nextChar() == '['.code) { "Expected '['" }
            skipWs()
            if (peekChar() == ']'.code) {
                nextChar()
                return
            }
            while (true) {
                skipWs()
                val p = peekChar()
                require(p != -1 && p != ']'.code && p != ','.code) { "Invalid array element" }
                onElement()
                skipWs()
                when (nextChar()) {
                    ','.code -> {
                        skipWs()
                        require(peekChar() != ']'.code) { "Trailing comma in array" }
                    }
                    ']'.code -> return
                    else -> throw IllegalArgumentException("Expected ',' or ']'")
                }
            }
        }

        fun nextString(): String {
            skipWs()
            require(nextChar() == '"'.code) { "Expected '\"'" }
            val sb = StringBuilder()
            while (true) {
                val c = nextChar()
                require(c >= 0) { "Unterminated string" }
                when {
                    c == '"'.code -> return sb.toString()
                    c == '\\'.code -> sb.append(readEscapeChar())
                    c < 0x20 -> throw IllegalArgumentException("Unescaped control char in string")
                    else -> sb.append(c.toChar())
                }
            }
        }

        private fun skipString() {
            skipWs()
            require(nextChar() == '"'.code) { "Expected '\"'" }
            while (true) {
                val c = nextChar()
                require(c >= 0) { "Unterminated string" }
                when {
                    c == '"'.code -> return
                    c == '\\'.code -> readEscapeChar()
                    c < 0x20 -> throw IllegalArgumentException("Unescaped control char in string")
                }
            }
        }

        private fun readEscapeChar(): Char {
            val esc = nextChar()
            require(esc >= 0) { "Unterminated escape" }
            return when (esc.toChar()) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    var code = 0
                    repeat(4) {
                        val h = nextChar()
                        require(h >= 0) { "Incomplete unicode escape" }
                        val digit = Character.digit(h.toChar(), 16)
                        require(digit >= 0) { "Invalid hex digit in unicode escape" }
                        code = (code shl 4) or digit
                    }
                    code.toChar()
                }
                else -> throw IllegalArgumentException("Invalid escape \\${esc.toChar()}")
            }
        }

        fun nextStringOrNull(): String? = if (tryConsumeNull()) null else nextString()

        fun nextBooleanOrNull(): Boolean? {
            skipWs()
            return when (peekChar()) {
                'n'.code -> { expectLiteral("null"); null }
                't'.code -> { expectLiteral("true"); true }
                'f'.code -> { expectLiteral("false"); false }
                else -> throw IllegalArgumentException("Expected boolean")
            }
        }

        fun nextStringList(): List<String> {
            if (tryConsumeNull()) return emptyList()
            val out = ArrayList<String>()
            readArray { out += nextString() }
            return out
        }

        private fun nextNumberToken(): String {
            skipWs()
            val sb = StringBuilder(24)
            fun appendNext() {
                val ch = nextChar()
                require(ch >= 0 && sb.length < 64) { "Invalid number length" }
                sb.append(ch.toChar())
            }
            if (peekChar() == '-'.code) appendNext()
            val firstDigit = peekChar()
            require(firstDigit in '0'.code..'9'.code) { "Expected digit in number" }
            appendNext()
            if (firstDigit == '0'.code) {
                require(peekChar() !in '0'.code..'9'.code) { "Leading zero not allowed" }
            } else {
                while (peekChar() in '0'.code..'9'.code) appendNext()
            }
            if (peekChar() == '.'.code) {
                appendNext()
                require(peekChar() in '0'.code..'9'.code) { "Expected fraction digit" }
                while (peekChar() in '0'.code..'9'.code) appendNext()
            }
            if (peekChar() == 'e'.code || peekChar() == 'E'.code) {
                appendNext()
                if (peekChar() == '+'.code || peekChar() == '-'.code) appendNext()
                require(peekChar() in '0'.code..'9'.code) { "Expected exponent digit" }
                while (peekChar() in '0'.code..'9'.code) appendNext()
            }
            return sb.toString()
        }

        fun nextLongOrNull(): Long? {
            skipWs()
            return when (peekChar()) {
                'n'.code -> {
                    expectLiteral("null")
                    null
                }
                '"'.code -> {
                    val str = nextString()
                    str.toLongOrNull() ?: throw IllegalArgumentException("Expected integer string: $str")
                }
                else -> {
                    val token = nextNumberToken()
                    if (!token.contains('.') && !token.contains('e', ignoreCase = true)) {
                        token.toLongOrNull() ?: throw IllegalArgumentException("Integer overflow: $token")
                    } else {
                        try {
                            val bd = BigDecimal(token)
                            require(abs(bd.scale()) <= 30) { "Exponent out of range: $token" }
                            bd.longValueExact()
                        } catch (e: ArithmeticException) {
                            throw IllegalArgumentException("Non-integer number: $token", e)
                        }
                    }
                }
            }
        }

        fun skipValue() {
            skipWs()
            when (peekChar()) {
                '{'.code -> readObject { skipValue() }
                '['.code -> readArray { skipValue() }
                '"'.code -> skipString()
                't'.code -> expectLiteral("true")
                'f'.code -> expectLiteral("false")
                'n'.code -> expectLiteral("null")
                '-'.code, in '0'.code..'9'.code -> nextNumberToken()
                else -> throw IllegalArgumentException("Unexpected token while skipping")
            }
        }
    }

    data class Preview(val content: Content, val current: Content, val invalidCodes: Int, val directory: File) {
        val conflicts = content.cards.size + content.contacts.size - onlyNew(content, current).let { it.cards.size + it.contacts.size }
        fun discard() { directory.deleteRecursively() }
    }

    internal fun onlyNew(content: Content, current: Content): Content {
        val ids = current.cards.mapTo(hashSetOf()) { it.id }
        val contactIds = current.contacts.mapTo(hashSetOf()) { it.id }
        return Content(content.cards.filterNot { it.id in ids }, content.contacts.filterNot { it.id in contactIds })
    }

    private suspend fun snapshot(db: CardDatabase) = Content(
        db.cardDao().getAll().map { it.toModel() },
        db.businessCardDao().getAll().map { it.toModel() },
    )

    suspend fun snapshot(context: Context): Content {
        val db = CardDatabase.get(context)
        return db.withTransaction { snapshot(db) }
    }

    suspend fun preview(context: Context, uri: Uri): Result<Preview> = runCatching {
        val directory = File(context.cacheDir, "restore-${UUID.randomUUID()}").apply { check(mkdir()) }
        try {
            val content = checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                parse(reader) { data ->
                    require(data.length <= MAX_PHOTO * 4 / 3 + 4)
                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096)
                    val probe = BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = 4 },
                    )
                    checkNotNull(probe).recycle()
                    File.createTempFile("photo", ".jpg", directory).apply { writeBytes(bytes) }.absolutePath
                }
            }
            Preview(content, snapshot(context), content.cards.count { !canEncodeBarcode(it.barcodeValue, it.barcodeFormat) }, directory)
        } catch (failure: Throwable) {
            directory.deleteRecursively()
            throw failure
        }
    }

    // Пока транзакция не завершена, исходные файлы и записи остаются целыми.
    suspend fun restore(context: Context, preview: Preview, replace: Boolean): Result<Content> = runCatching {
        val db = CardDatabase.get(context)
        val newFiles = mutableListOf<File>()
        val oldFiles = mutableListOf<String?>()
        fun persist(path: String?, folder: String): String? = path?.let {
            val source = File(it)
            val dir = File(context.filesDir, folder).apply { mkdirs() }
            val file = File.createTempFile("restore-", ".jpg", dir)
            newFiles.add(file)
            if (!source.renameTo(file)) {
                source.copyTo(file, overwrite = true)
                runCatching { source.delete() }
            }
            CardImages.invalidate(file.absolutePath)
            file.absolutePath
        }
        try {
            val restored = db.withTransaction {
                val current = snapshot(db)
                val incoming = if (replace) preview.content else onlyNew(preview.content, current)
                val cards = incoming.cards.map { card ->
                    card.copy(
                        frontImagePath = persist(card.frontImagePath, "card_images"),
                        backImagePath = persist(card.backImagePath, "card_images"),
                    )
                }
                val contacts = incoming.contacts.map { contact ->
                    contact.copy(
                        frontImagePath = persist(contact.frontImagePath, "contact_images"),
                        backImagePath = persist(contact.backImagePath, "contact_images"),
                    )
                }
                if (replace) {
                    val ids = cards.mapTo(hashSetOf()) { it.id }
                    val others = contacts.mapTo(hashSetOf()) { it.id }
                    current.cards.filter { it.id in ids }.forEach { oldFiles.addAll(listOf(it.frontImagePath, it.backImagePath)) }
                    current.contacts.filter { it.id in others }.forEach { oldFiles.addAll(listOf(it.frontImagePath, it.backImagePath)) }
                }
                db.cardDao().upsertAll(cards.map { it.toEntity() })
                db.businessCardDao().upsertAll(contacts.map { it.toEntity() })
                Content(cards, contacts)
            }
            oldFiles.forEach(CardImages::delete)
            restored
        } catch (failure: Throwable) {
            newFiles.forEach { it.delete() }
            throw failure
        } finally {
            preview.discard()
        }
    }
}
