package ru.cardly.core.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.Card

object CardlyDataPaths {
    const val CARD_CATALOG = "/cardly/cards/catalog"
    const val CARD_IMAGE_PREFIX = "/cardly/card/img/"
    /** Своя картинка для экрана оплаты на часах. */
    const val PAY_CARD = "/cardly/pay/card"
    /** Запрос часов к телефону прислать свежий каталог и карту оплаты. */
    const val SYNC_REQUEST = "/cardly/sync/request"

    fun cardImagePath(hash: String): String = "$CARD_IMAGE_PREFIX$hash"
}

data class WearDisplaySettings(
    val amoled: Boolean = true,
    val maximumBrightness: Boolean = true,
    val keepScreenOn: Boolean = true,
    val autoCloseSeconds: Int = 15,
)

data class DecodedCatalog(
    val schema: Int,
    val updatedAt: Long,
    val contentHash: String,
    val cards: List<SyncedCard>,
    val settings: WearDisplaySettings,
)

data class SyncedCard(
    val card: Card,
    val imageAsset: Asset?,
    val imageHash: String? = null,
)

object CardCatalogCodec {
    private const val KEY_SCHEMA = "schema"
    private const val KEY_IMAGE_MODE = "imageMode"
    private const val IMAGE_MODE_SEPARATE = "separate"
    private const val IMAGE_MODE_EMBEDDED = "embedded"
    private const val KEY_UPDATED_AT = "catalogUpdatedAt"
    private const val KEY_CONTENT_HASH = "contentHash"
    private const val KEY_CARDS = "cards"
    private const val KEY_SETTINGS = "settings"
    private const val MAX_WIRE_NOTE_CHARS = 256
    /** На проводе всегда пишем schema=3, чтобы старые часы 0.3.x продолжали принимать каталог без ошибок. */
    const val WIRE_SCHEMA_VERSION = 3
    const val SCHEMA_VERSION = 4

    private data class CachedFileHash(val length: Long, val lastModified: Long, val hash: String)
    private val fileHashCache = ConcurrentHashMap<String, CachedFileHash>()

    /**
     * Вычисляет компактный SHA-256 хэш (первые 16 hex-символов) файла картинки.
     * Кеширует результат по `(length, lastModified)`, чтобы не перечитывать фото при каждом чихе.
     */
    fun computeFileHash(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        val len = file.length()
        if (!file.isFile || len <= 0L) return null
        val mtime = file.lastModified()
        val key = file.absolutePath
        fileHashCache[key]?.let { cached ->
            if (cached.length == len && cached.lastModified == mtime) return cached.hash
        }
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().take(8).joinToString("") { "%02x".format(it) }
        }.getOrNull()?.also { computed ->
            if (fileHashCache.size > 512) fileHashCache.clear()
            fileHashCache[key] = CachedFileHash(len, mtime, computed)
        }
    }

    fun computeCatalogHash(
        cards: List<Pair<Card, String?>>,
        settings: WearDisplaySettings,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val sb = StringBuilder()
        sb.append(settings.amoled).append('|')
            .append(settings.maximumBrightness).append('|')
            .append(settings.keepScreenOn).append('|')
            .append(settings.autoCloseSeconds).append('\n')
        cards.forEach { (c, hash) ->
            sb.append(c.id).append('|')
                .append(c.name).append('|')
                .append(c.barcodeValue).append('|')
                .append(c.barcodeFormat.name).append('|')
                .append(c.cardNumber).append('|')
                .append(c.note.take(MAX_WIRE_NOTE_CHARS)).append('|')
                .append(c.showName).append('|')
                .append(c.colorArgb ?: 0).append('|')
                .append(c.favorite).append('|')
                .append(c.archived).append('|')
                .append(c.sortOrder).append('|')
                .append(c.useCount).append('|')
                .append(c.lastUsedAt ?: 0L).append('|')
                .append(hash.orEmpty()).append('\n')
        }
        digest.update(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    fun encode(
        cards: List<Card>,
        settings: WearDisplaySettings,
        imageHashes: Map<String, String?> = emptyMap(),
        embedAssets: Boolean = true,
    ): DataMap = DataMap().apply {
        val cardPairs = cards.map { card ->
            val resolvedHash = if (imageHashes.containsKey(card.id)) {
                imageHashes[card.id]
            } else if (embedAssets) {
                null
            } else {
                computeFileHash(card.frontImagePath ?: card.backImagePath)
            }
            card to resolvedHash
        }
        val contentHash = computeCatalogHash(cardPairs, settings)
        putInt(KEY_SCHEMA, WIRE_SCHEMA_VERSION)
        putString(KEY_IMAGE_MODE, if (embedAssets) IMAGE_MODE_EMBEDDED else IMAGE_MODE_SEPARATE)
        putLong(KEY_UPDATED_AT, System.currentTimeMillis())
        putString(KEY_CONTENT_HASH, contentHash)
        putDataMapArrayList(
            KEY_CARDS,
            ArrayList(cardPairs.map { (card, hash) -> encodeCard(card, hash, embedAssets) }),
        )
        putDataMap(KEY_SETTINGS, DataMap().apply {
            putBoolean("amoled", settings.amoled)
            putBoolean("maximumBrightness", settings.maximumBrightness)
            putBoolean("keepScreenOn", settings.keepScreenOn)
            putInt("autoCloseSeconds", settings.autoCloseSeconds)
        })
    }

    internal fun validate(schema: Int, updatedAt: Long, ids: List<String>?) {
        require(schema in 1..SCHEMA_VERSION)
        require(updatedAt > 0 || (schema < 3 && updatedAt == 0L))
        require(ids != null && ids.none(String::isBlank) && ids.toSet().size == ids.size)
    }

    fun safeBarcodeFormat(raw: String?): BarcodeFormat {
        if (raw.isNullOrBlank()) return BarcodeFormat.CODE_128
        return BarcodeFormat.entries.firstOrNull { it.name == raw } ?: BarcodeFormat.CODE_128
    }

    fun decode(dataItem: DataItem): DecodedCatalog {
        val root = DataMapItem.fromDataItem(dataItem).dataMap
        val rawSchema = root.getInt(KEY_SCHEMA, 0)
        val imageMode = root.getString(KEY_IMAGE_MODE).orEmpty()
        val updatedAt = root.getLong(KEY_UPDATED_AT, 0)
        val rows = root.getDataMapArrayList(KEY_CARDS)
        validate(rawSchema, updatedAt, rows?.map { it.getString("id").orEmpty() })
        val cards = requireNotNull(rows).mapNotNull(::decodeCard)
        val settingsMap = root.getDataMap(KEY_SETTINGS)
        val settings = if (settingsMap == null) WearDisplaySettings() else WearDisplaySettings(
            amoled = settingsMap.getBoolean("amoled", true),
            maximumBrightness = settingsMap.getBoolean("maximumBrightness", true),
            keepScreenOn = settingsMap.getBoolean("keepScreenOn", true),
            autoCloseSeconds = settingsMap.getInt("autoCloseSeconds", 15).coerceIn(0, 120),
        )
        val contentHash = root.getString(KEY_CONTENT_HASH)
            ?.takeIf(String::isNotBlank)
            ?: computeCatalogHash(cards.map { it.card to it.imageHash }, settings)
        val effectiveSchema = if (rawSchema >= SCHEMA_VERSION || imageMode == IMAGE_MODE_SEPARATE) SCHEMA_VERSION else rawSchema
        return DecodedCatalog(effectiveSchema, updatedAt, contentHash, cards, settings)
    }

    private fun encodeCard(card: Card, imageHash: String?, embedAsset: Boolean): DataMap = DataMap().apply {
        putString("id", card.id)
        putString("name", card.name)
        putString("barcodeValue", card.barcodeValue)
        putString("barcodeFormat", card.barcodeFormat.name)
        putString("cardNumber", card.cardNumber)
        putString("note", card.note.take(MAX_WIRE_NOTE_CHARS))
        putBoolean("showName", card.showName)
        card.colorArgb?.let { putInt("colorArgb", it) }
        card.groupId?.let { putString("groupId", it) }
        putBoolean("favorite", card.favorite)
        putBoolean("archived", card.archived)
        putLong("createdAt", card.createdAt)
        putLong("updatedAt", card.updatedAt)
        card.lastUsedAt?.let { putLong("lastUsedAt", it) }
        putLong("useCount", card.useCount)
        card.validFrom?.let { putLong("validFrom", it) }
        card.validUntil?.let { putLong("validUntil", it) }
        putLong("sortOrder", card.sortOrder)
        putLong("revision", card.revision)
        if (!imageHash.isNullOrBlank()) putString("imageHash", imageHash)
        if (embedAsset) {
            encodeWearThumbnail(card.frontImagePath ?: card.backImagePath)
                ?.let { putAsset("frontImageAsset", Asset.createFromBytes(it)) }
        }
    }

    private fun decodeCard(map: DataMap): SyncedCard? {
        val id = map.getString("id")?.takeIf(String::isNotBlank) ?: return null
        val name = map.getString("name")?.takeIf(String::isNotBlank) ?: return null
        val barcodeValue = map.getString("barcodeValue")?.takeIf(String::isNotBlank) ?: return null
        val format = safeBarcodeFormat(map.getString("barcodeFormat"))
        val card = Card(
            id = id, name = name, barcodeValue = barcodeValue, barcodeFormat = format,
            cardNumber = map.getString("cardNumber").orEmpty(), note = map.getString("note").orEmpty(),
            frontImagePath = null, showName = map.getBoolean("showName", true),
            colorArgb = map.optionalInt("colorArgb"), groupId = map.optionalString("groupId"),
            favorite = map.getBoolean("favorite", false), archived = map.getBoolean("archived", false),
            createdAt = map.getLong("createdAt", 0L), updatedAt = map.getLong("updatedAt", 0L),
            lastUsedAt = map.optionalLong("lastUsedAt"), useCount = map.getLong("useCount", 0L),
            validFrom = map.optionalLong("validFrom"), validUntil = map.optionalLong("validUntil"),
            sortOrder = map.getLong("sortOrder", 0L), revision = map.getLong("revision", 1L),
        )
        val imageHash = map.optionalString("imageHash")?.takeIf { it.isNotBlank() && it.all { ch -> ch.isLetterOrDigit() } }
        return SyncedCard(card, map.getAsset("frontImageAsset"), imageHash)
    }

    internal fun encodeWearThumbnail(path: String?): ByteArray? = runCatching {
        if (path.isNullOrBlank()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) {
            sample *= 2
        }
        val source = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        var scaled: Bitmap? = null
        try {
            val width = minOf(320, (320L * source.width / source.height).toInt().coerceAtLeast(1))
            val height = (source.height * (width.toFloat() / source.width)).toInt().coerceAtLeast(1)
            scaled = if (source.width == width && source.height == height) source
            else Bitmap.createScaledBitmap(source, width, height, true)
            ByteArrayOutputStream().use { output ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, output)
                output.toByteArray().takeIf { it.size <= 90_000 }
                    ?: ByteArrayOutputStream().use { smaller ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 50, smaller)
                        smaller.toByteArray()
                    }
            }
        } finally {
            if (scaled != null && scaled !== source) scaled.recycle()
            source.recycle()
        }
    }.getOrNull()

    private fun DataMap.optionalString(key: String): String? = if (containsKey(key)) getString(key) else null
    private fun DataMap.optionalInt(key: String): Int? = if (containsKey(key)) getInt(key) else null
    private fun DataMap.optionalLong(key: String): Long? = if (containsKey(key)) getLong(key) else null
}

class WearCardCatalogPublisher(context: Context) {
    private val dataClient = Wearable.getDataClient(context.applicationContext)

    /**
     * Инкрементально публикует каталог (schema=3 + imageMode=separate):
     * 1. Вычисляет хэши картинок карт и сравнивает с уже размещёнными `/cardly/card/img/<hash>`.
     * 2. Перекодирует и отправляет ТОЛЬКО отсутствующие картинки.
     * 3. Публикует лёгкий каталог `/cardly/cards/catalog` с метаданными и хэшами.
     * 4. Удаляет осиротевшие картинки, больше не используемые ни одной картой.
     *
     * Сериализовано процессным замком [publishLock], чтобы фоновый сервис запроса с часов
     * и основной экран никогда не удаляли только что загруженные картинки друг у друга.
     */
    fun publish(cards: List<Card>, settings: WearDisplaySettings = WearDisplaySettings()): Boolean =
        synchronized(publishLock) {
            runCatching {
                val activeHashes = LinkedHashMap<String, String>() // hash -> source file path
                val cardImageHashes = HashMap<String, String?>(cards.size)
                for (card in cards) {
                    val path = card.frontImagePath ?: card.backImagePath
                    val hash = CardCatalogCodec.computeFileHash(path)
                    cardImageHashes[card.id] = hash
                    if (hash != null && path != null) activeHashes.putIfAbsent(hash, path)
                }

                // Узнаём, какие картинки уже лежат в Data Layer.
                val existingHashes = HashSet<String>()
                val existingUrisToDelete = ArrayList<Uri>()
                val prefixUri = Uri.Builder()
                    .scheme(PutDataRequest.WEAR_URI_SCHEME)
                    .path(CardlyDataPaths.CARD_IMAGE_PREFIX)
                    .build()
                val buffer = Tasks.await(
                    dataClient.getDataItems(prefixUri, DataClient.FILTER_PREFIX),
                    10,
                    TimeUnit.SECONDS,
                )
                try {
                    for (i in 0 until buffer.count) {
                        val item = buffer[i]
                        val path = item.uri.path ?: continue
                        if (path.startsWith(CardlyDataPaths.CARD_IMAGE_PREFIX)) {
                            val hash = path.removePrefix(CardlyDataPaths.CARD_IMAGE_PREFIX)
                            if (hash in activeHashes) existingHashes.add(hash)
                            else existingUrisToDelete.add(item.uri)
                        }
                    }
                } finally {
                    buffer.release()
                }

                // Загружаем только новые/изменённые миниатюры.
                val failedHashes = HashSet<String>()
                for ((hash, sourcePath) in activeHashes) {
                    if (hash in existingHashes) continue
                    val bytes = CardCatalogCodec.encodeWearThumbnail(sourcePath)
                    if (bytes == null) {
                        failedHashes.add(hash)
                        continue
                    }
                    val imgReq = PutDataMapRequest.create(CardlyDataPaths.cardImagePath(hash)).apply {
                        dataMap.putString("hash", hash)
                        dataMap.putAsset("image", Asset.createFromBytes(bytes))
                    }.asPutDataRequest().setUrgent()
                    val uploaded = runCatching {
                        Tasks.await(dataClient.putDataItem(imgReq), 10, TimeUnit.SECONDS)
                    }.isSuccess
                    if (!uploaded) failedHashes.add(hash)
                }

                if (failedHashes.isNotEmpty()) {
                    for (entry in cardImageHashes.entries) {
                        if (entry.value in failedHashes) entry.setValue(null)
                    }
                }

                // Публикуем компактный каталог с хэшами (без встроенных Asset).
                val request = PutDataMapRequest.create(CardlyDataPaths.CARD_CATALOG).apply {
                    dataMap.putAll(
                        CardCatalogCodec.encode(
                            cards = cards,
                            settings = settings,
                            imageHashes = cardImageHashes,
                            embedAssets = false,
                        ),
                    )
                }.asPutDataRequest().setUrgent()
                Tasks.await(dataClient.putDataItem(request), 10, TimeUnit.SECONDS)

                // Подчищаем устаревшие картинки (best-effort).
                for (uri in existingUrisToDelete) {
                    runCatching { Tasks.await(dataClient.deleteDataItems(uri), 5, TimeUnit.SECONDS) }
                }
                true
            }.getOrDefault(false)
        }

    private companion object {
        val publishLock = Any()
    }
}

/** Отправляет на часы свою картинку карты оплаты (или убирает её, если [jpeg] = null). */
class WearPayCardPublisher(context: Context) {
    private val dataClient = Wearable.getDataClient(context.applicationContext)

    fun publish(
        jpeg: ByteArray?,
        updatedAt: Long = System.currentTimeMillis(),
        autoSelect: Boolean = true,
    ): Boolean = synchronized(payPublishLock) {
        runCatching {
            val request = PutDataMapRequest.create(CardlyDataPaths.PAY_CARD).apply {
                dataMap.putLong("updatedAt", updatedAt)
                dataMap.putBoolean("autoSelect", autoSelect)
                if (jpeg != null) dataMap.putAsset("image", Asset.createFromBytes(jpeg))
            }.asPutDataRequest().setUrgent()
            Tasks.await(dataClient.putDataItem(request), 10, TimeUnit.SECONDS)
            true
        }.getOrDefault(false)
    }

    private companion object {
        val payPublishLock = Any()
    }
}
