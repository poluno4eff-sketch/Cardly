package ru.cardly.wear

import android.content.Context
import android.content.Intent
import androidx.wear.tiles.TileService
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.Card

object WearCardStore {
    const val ACTION_CARDS_UPDATED = "ru.cardly.wear.CARDS_UPDATED"
    private const val PREFS = "wear_cards"
    private const val KEY_CARDS = "cards"
    private const val KEY_CATALOG_TIME = "catalogTime"
    private const val KEY_CONTENT_HASH = "contentHash"
    private const val KEY_LAST_SYNCED_AT = "lastSyncedAt"

    fun revision(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_CATALOG_TIME, -1L)

    fun contentHash(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CONTENT_HASH, "").orEmpty()

    fun lastSyncedAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_SYNCED_AT, 0L)

    fun display(context: Context) = context.getSharedPreferences(
        if (revision(context) >= 0) PREFS else "wear_display", Context.MODE_PRIVATE,
    )

    fun save(context: Context, cards: List<Card>, catalog: ru.cardly.core.sync.DecodedCatalog) {
        val hashById = catalog.cards.associate { it.card.id to it.imageHash }
        val array = JSONArray()
        cards.forEach { card ->
            array.put(JSONObject().apply {
                put("id", card.id)
                put("name", card.name)
                put("barcodeValue", card.barcodeValue)
                put("barcodeFormat", card.barcodeFormat.name)
                put("cardNumber", card.cardNumber)
                put("note", card.note)
                put("frontImagePath", card.frontImagePath ?: JSONObject.NULL)
                put("imageHash", hashById[card.id] ?: JSONObject.NULL)
                put("showName", card.showName)
                put("colorArgb", card.colorArgb ?: JSONObject.NULL)
                put("favorite", card.favorite)
                put("createdAt", card.createdAt)
                put("updatedAt", card.updatedAt)
                put("lastUsedAt", card.lastUsedAt ?: JSONObject.NULL)
                put("useCount", card.useCount)
                put("sortOrder", card.sortOrder)
                put("revision", card.revision)
            })
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.all
        val now = System.currentTimeMillis()
        val success = prefs.edit()
            .putLong(KEY_CATALOG_TIME, catalog.updatedAt)
            .putString(KEY_CONTENT_HASH, catalog.contentHash)
            .putLong(KEY_LAST_SYNCED_AT, now)
            .putBoolean("amoled", catalog.settings.amoled)
            .putBoolean("maximumBrightness", catalog.settings.maximumBrightness)
            .putBoolean("keepScreenOn", catalog.settings.keepScreenOn)
            .putInt("autoCloseSeconds", catalog.settings.autoCloseSeconds)
            .putString(KEY_CARDS, array.toString())
            .commit()
        if (!success) {
            // commit() меняет кеш SharedPreferences даже при ошибке записи.
            val rollback = prefs.edit().clear()
            previous.forEach { (key, value) ->
                when (value) {
                    is Long -> rollback.putLong(key, value)
                    is Boolean -> rollback.putBoolean(key, value)
                    is Int -> rollback.putInt(key, value)
                    is String -> rollback.putString(key, value)
                }
            }
            rollback.apply()
            error("Catalog write failed")
        }
        WearThumbCache.clear()
        runCatching { context.sendBroadcast(Intent(ACTION_CARDS_UPDATED).setPackage(context.packageName)) }
        runCatching { TileService.getUpdater(context).requestUpdate(CardlyTileService::class.java) }
    }

    fun load(context: Context): List<Card> = runCatching {
        val source = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CARDS, "[]").orEmpty()
        val imagesDir = File(context.filesDir, "card_images")
        val array = JSONArray(source)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val createdAt = item.optLong("createdAt", System.currentTimeMillis())
                val lastUsedRaw = item.opt("lastUsedAt")
                val lastUsed = if (lastUsedRaw is Number) lastUsedRaw.toLong() else null
                val storedPath = item.optString("frontImagePath").takeIf { it.isNotBlank() && it != "null" }
                val imageHash = item.optString("imageHash").takeIf { it.isNotBlank() && it != "null" }
                val resolvedPath = when {
                    storedPath != null && File(storedPath).let { it.isFile && it.length() > 0L } -> storedPath
                    imageHash != null -> File(imagesDir, "img_$imageHash.jpg")
                        .takeIf { it.isFile && it.length() > 0L }?.absolutePath
                    else -> null
                }
                val colorRaw = item.opt("colorArgb")
                val colorArgb = if (colorRaw is Number) colorRaw.toInt() else null
                add(
                    Card(
                        id = item.getString("id"),
                        name = item.getString("name"),
                        barcodeValue = item.getString("barcodeValue"),
                        barcodeFormat = runCatching {
                            BarcodeFormat.valueOf(item.optString("barcodeFormat"))
                        }.getOrDefault(BarcodeFormat.CODE_128),
                        cardNumber = item.optString("cardNumber"),
                        note = item.optString("note"),
                        frontImagePath = resolvedPath,
                        showName = item.optBoolean("showName", true),
                        colorArgb = colorArgb,
                        favorite = item.optBoolean("favorite"),
                        createdAt = createdAt,
                        updatedAt = item.optLong("updatedAt", createdAt),
                        lastUsedAt = lastUsed,
                        useCount = item.optLong("useCount", 0L),
                        sortOrder = item.optLong("sortOrder", createdAt),
                        revision = item.optLong("revision", 1L),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}
