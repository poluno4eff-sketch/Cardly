package ru.cardly.mobile

import android.os.SystemClock
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import ru.cardly.core.data.CardDatabase
import ru.cardly.core.data.RoomCardRepository
import ru.cardly.core.sync.CardlyDataPaths
import ru.cardly.core.sync.WearCardCatalogPublisher
import ru.cardly.core.sync.WearDisplaySettings
import ru.cardly.core.sync.WearPayCardPublisher
import ru.cardly.mobile.data.PayImages
import ru.cardly.mobile.home.sortedForWear
import ru.cardly.mobile.ui.CardlyPreferences

/**
 * Принимает ручной запрос синхронизации от часов (`/cardly/sync/request`)
 * и синхронно (в рабочем потоке `WearableListenerService`) отправляет свежий каталог
 * в том же порядке карт, что и телефон, не сбрасывая выбранный на часах дизайн карты оплаты.
 */
class MobileSyncRequestListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != CardlyDataPaths.SYNC_REQUEST) return
        val now = SystemClock.elapsedRealtime()
        synchronized(debounceLock) {
            if (lastHandledRealtimeMs != 0L && now - lastHandledRealtimeMs < DEBOUNCE_MS) return
            lastHandledRealtimeMs = now
        }
        val appCtx = applicationContext
        runCatching {
            val prefs = CardlyPreferences(appCtx).load()
            val repo = RoomCardRepository(CardDatabase.get(appCtx).cardDao())
            val cards = runBlocking { repo.getAll() }
                .filter { !it.archived }
                .sortedForWear(prefs.cardsSort)
            WearCardCatalogPublisher(appCtx).publish(
                cards = cards,
                settings = WearDisplaySettings(
                    amoled = prefs.amoled,
                    maximumBrightness = prefs.maximumBrightness,
                    keepScreenOn = prefs.keepScreenOn,
                    autoCloseSeconds = if (prefs.keepScreenMinutes <= 0) 0 else (prefs.keepScreenMinutes * 60).coerceIn(15, 120),
                ),
            )
            val payImages = PayImages(appCtx)
            if (payImages.hasPending()) {
                payImages.retry()
            } else {
                val payFile = payImages.current()
                if (payFile != null && payFile.isFile && payFile.length() > 0L) {
                    WearPayCardPublisher(appCtx).publish(
                        jpeg = payFile.readBytes(),
                        updatedAt = payFile.lastModified(),
                        autoSelect = false,
                    )
                } else {
                    WearPayCardPublisher(appCtx).publish(
                        jpeg = null,
                        autoSelect = false,
                    )
                }
            }
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 1_500L
        val debounceLock = Any()
        var lastHandledRealtimeMs = 0L
    }
}
