package ru.cardly.wear

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.wear.tiles.TileService
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.io.File
import java.util.concurrent.TimeUnit
import ru.cardly.core.sync.CardCatalogCodec
import ru.cardly.core.sync.CardlyDataPaths

/** Получает каталог карт, отдельные миниатюры и обложку оплаты с телефона. */
class CardSyncListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val payEvents = dataEvents
            .filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == CardlyDataPaths.PAY_CARD }
            .map { it.dataItem.freeze() }
        payEvents.lastOrNull()?.let { PayCardImporter.import(applicationContext, it) }

        val imgEvents = dataEvents
            .filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith(CardlyDataPaths.CARD_IMAGE_PREFIX) == true }
            .map { it.dataItem.freeze() }
        if (imgEvents.isNotEmpty()) {
            CatalogImporter.importImages(applicationContext, imgEvents)
        }

        val catalogItems = dataEvents
            .filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == CardlyDataPaths.CARD_CATALOG }
            .map { it.dataItem.freeze() }
        if (catalogItems.isNotEmpty()) {
            CatalogImporter.importLatest(applicationContext, catalogItems)
        }
    }
}

private fun download(context: Context, asset: Asset, target: File) {
    val response = Tasks.await(Wearable.getDataClient(context).getFdForAsset(asset), 10, TimeUnit.SECONDS)
    try {
        response.inputStream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
    } finally {
        runCatching { response.release() }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(target.path, bounds)
    check(bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024)
    val probe = BitmapFactory.decodeFile(target.path, BitmapFactory.Options().apply { inSampleSize = 2 })
    checkNotNull(probe).recycle()
}

/**
 * Инкрементальный и отказоустойчивый импорт каталога:
 * - поддерживает v4 (отдельные DataItem `/cardly/card/img/<hash>`) и v3 (встроенные Asset);
 * - уже скачанные картинки с тем же хэшем переиспользуются без повторной загрузки;
 * - сбой загрузки одной картинки не срывает обновление всего каталога.
 */
object CatalogImporter {
    private fun imagesDir(context: Context) = File(context.filesDir, "card_images").apply { mkdirs() }
    private fun imageFile(dir: File, hash: String) = File(dir, "img_$hash.jpg")

    @Synchronized
    fun importImages(context: Context, items: List<DataItem>) {
        val dir = imagesDir(context)
        var anySaved = false
        for (item in items) {
            runCatching {
                val path = item.uri.path ?: return@runCatching
                val hash = path.removePrefix(CardlyDataPaths.CARD_IMAGE_PREFIX)
                if (hash.isBlank() || !hash.all(Char::isLetterOrDigit)) return@runCatching
                val target = imageFile(dir, hash)
                if (target.isFile && target.length() > 0L) return@runCatching
                val asset = DataMapItem.fromDataItem(item).dataMap.getAsset("image") ?: return@runCatching
                val tmp = File.createTempFile("img-", ".tmp", dir)
                try {
                    download(context, asset, tmp)
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                    }
                    anySaved = true
                } finally {
                    tmp.delete()
                }
            }
        }
        if (anySaved) {
            WearThumbCache.clear()
            runCatching {
                context.sendBroadcast(Intent(WearCardStore.ACTION_CARDS_UPDATED).setPackage(context.packageName))
            }
            runCatching {
                TileService.getUpdater(context).requestUpdate(CardlyTileService::class.java)
            }
        }
    }

    @Synchronized
    fun importLatest(context: Context, items: List<DataItem>): Boolean = runCatching {
        val catalog = items.mapNotNull { runCatching { CardCatalogCodec.decode(it) }.getOrNull() }
            .maxByOrNull { it.updatedAt } ?: return false
        val storedRevision = WearCardStore.revision(context)
        val storedHash = WearCardStore.contentHash(context)
        val dir = imagesDir(context)
        val allImagesPresent = catalog.cards.all { synced ->
            val h = synced.imageHash
            h.isNullOrBlank() || imageFile(dir, h).let { it.isFile && it.length() > 0L }
        }
        // Пропускаем только если метка времени не новее, содержимое совпадает и все хэшированные картинки уже на диске.
        if (catalog.updatedAt <= storedRevision && catalog.contentHash == storedHash && storedHash.isNotEmpty() && allImagesPresent) {
            return false
        }
        val activeFiles = HashSet<String>()
        val cards = catalog.cards.map { synced ->
            val path: String? = when {
                // Отдельная картинка по хэшу (v4 / imageMode=separate).
                !synced.imageHash.isNullOrBlank() -> {
                    val target = imageFile(dir, synced.imageHash!!)
                    // Сохраняем ожидаемое имя в activeFiles, даже если ассет ещё в пути.
                    activeFiles.add(target.name)
                    if (target.isFile && target.length() > 0L) {
                        target.absolutePath
                    } else {
                        val fetched = fetchImageByHash(context, synced.imageHash!!, target, dir)
                        if (fetched) target.absolutePath else null
                    }
                }
                // Schema v3 fallback: встроенный Asset.
                synced.imageAsset != null -> {
                    val safeId = synced.card.id.filter(Char::isLetterOrDigit).take(24).ifEmpty { "card" }
                    val target = File(dir, "card_${safeId}_${synced.card.revision}.jpg")
                    if (target.isFile && target.length() > 0L) {
                        activeFiles.add(target.name)
                        target.absolutePath
                    } else {
                        val tmp = File.createTempFile("card-", ".tmp", dir)
                        try {
                            download(context, synced.imageAsset!!, tmp)
                            if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
                            activeFiles.add(target.name)
                            target.absolutePath
                        } catch (_: Exception) {
                            null
                        } finally {
                            tmp.delete()
                        }
                    }
                }
                else -> null
            }
            synced.card.copy(frontImagePath = path)
        }
        WearCardStore.save(context, cards, catalog)
        // Подчищаем устаревшие картинки и осиротевшие *.tmp только после успешного сохранения каталога.
        val staleTmpCutoff = System.currentTimeMillis() - 10 * 60_000L
        dir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val removeOldJpg = f.extension == "jpg" && f.name !in activeFiles
            val removeStaleTmp = f.extension == "tmp" && f.lastModified() < staleTmpCutoff
            if (removeOldJpg || removeStaleTmp) {
                runCatching { f.delete() }
            }
        }
        true
    }.getOrDefault(false)

    private fun fetchImageByHash(context: Context, hash: String, target: File, dir: File): Boolean = runCatching {
        val uri = Uri.Builder()
            .scheme(PutDataRequest.WEAR_URI_SCHEME)
            .path(CardlyDataPaths.cardImagePath(hash))
            .build()
        val buffer = Tasks.await(Wearable.getDataClient(context).getDataItems(uri), 10, TimeUnit.SECONDS)
        val item = try {
            buffer.firstOrNull()?.freeze()
        } finally {
            buffer.release()
        } ?: return false
        val asset = DataMapItem.fromDataItem(item).dataMap.getAsset("image") ?: return false
        val tmp = File.createTempFile("img-", ".tmp", dir)
        try {
            download(context, asset, tmp)
            if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
            true
        } finally {
            tmp.delete()
        }
    }.getOrDefault(false)

    fun fetchExisting(context: Context): Boolean = runCatching {
        val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(CardlyDataPaths.CARD_CATALOG).build()
        val buffer = Tasks.await(Wearable.getDataClient(context).getDataItems(uri), 15, TimeUnit.SECONDS)
        val items = try { buffer.map { it.freeze() } } finally { buffer.release() }
        importLatest(context, items)
    }.getOrDefault(false)
}

/** Своя картинка карты оплаты с телефона: сохраняем файл, а выбор дизайна переключаем только при реальном обновлении с телефона. */
object PayCardImporter {
    @Synchronized
    fun import(context: Context, item: DataItem) {
        runCatching {
            val map = DataMapItem.fromDataItem(item).dataMap
            val prefs = context.getSharedPreferences("pay_settings", Context.MODE_PRIVATE)
            val stamp = map.getLong("updatedAt", 0L)
            val autoSelect = map.getBoolean("autoSelect", true)
            val file = CustomPayCard.file(context)
            val storedStamp = prefs.getLong("imageUpdatedAt", 0L)
            val hasAsset = map.containsKey("image")
            val missingFile = hasAsset && (!file.isFile || file.length() <= 0L)
            if (stamp <= storedStamp && !missingFile) return

            val editor = prefs.edit()
            if (!hasAsset) {
                check(!file.exists() || file.delete())
                if (prefs.getString("card", null) == PayCard.CUSTOM.name) {
                    editor.putString("card", PayCard.SECRET_GARDEN.name)
                }
            } else {
                val tmp = File.createTempFile("pay", ".tmp", context.filesDir)
                try {
                    download(context, requireNotNull(map.getAsset("image")), tmp)
                    if (!tmp.renameTo(file)) tmp.copyTo(file, overwrite = true)
                    if (stamp > storedStamp && autoSelect) {
                        editor.putString("card", PayCard.CUSTOM.name)
                    }
                } finally {
                    tmp.delete()
                }
            }
            CustomPayCard.clearCache()
            editor.putLong("imageUpdatedAt", maxOf(stamp, storedStamp)).apply()
            context.sendBroadcast(Intent(CustomPayCard.ACTION_UPDATED).setPackage(context.packageName))
            runCatching { TileService.getUpdater(context).requestUpdate(CardlyTileService::class.java) }
        }
    }

    /** Дотягивает уже опубликованную обложку оплаты из Data Layer (например, после переустановки часов). */
    fun fetchExisting(context: Context): Boolean = runCatching {
        val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(CardlyDataPaths.PAY_CARD).build()
        val buffer = Tasks.await(Wearable.getDataClient(context).getDataItems(uri), 10, TimeUnit.SECONDS)
        val item = try {
            buffer.firstOrNull()?.freeze()
        } finally {
            buffer.release()
        } ?: return false
        import(context, item)
        true
    }.getOrDefault(false)
}

/** Диагностика связи с телефоном и ручной запрос свежей синхронизации. */
object WatchSyncHelper {
    data class PhoneStatus(val connected: Boolean, val nodeName: String?)

    fun phoneStatus(context: Context): PhoneStatus = runCatching {
        val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes, 5, TimeUnit.SECONDS)
        val nearby = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
        PhoneStatus(connected = nearby != null, nodeName = nearby?.displayName)
    }.getOrDefault(PhoneStatus(connected = false, nodeName = null))

    /**
     * Просит телефон немедленно прислать свежий каталог и обложку оплаты,
     * а также пытается дотянуть всё уже лежащее в Data Layer.
     */
    fun requestPhoneSync(context: Context): Boolean {
        val appCtx = context.applicationContext
        var requested = false
        runCatching {
            val nodes = Tasks.await(Wearable.getNodeClient(appCtx).connectedNodes, 5, TimeUnit.SECONDS)
            val msgClient = Wearable.getMessageClient(appCtx)
            nodes.forEach { node ->
                runCatching {
                    Tasks.await(msgClient.sendMessage(node.id, CardlyDataPaths.SYNC_REQUEST, ByteArray(0)), 5, TimeUnit.SECONDS)
                    requested = true
                }
            }
        }
        val fetchedCatalog = CatalogImporter.fetchExisting(appCtx)
        val fetchedPay = PayCardImporter.fetchExisting(appCtx)
        return requested || fetchedCatalog || fetchedPay
    }
}
