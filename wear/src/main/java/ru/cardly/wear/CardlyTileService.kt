package ru.cardly.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ru.cardly.core.barcode.isSquare
import ru.cardly.core.model.Card
import ru.cardly.core.model.CardColors
import ru.cardly.core.model.CardGradientArgb

/**
 * Плитка (Wear OS Tile / «Карточка приложения» на Samsung Galaxy Watch):
 * - Полноценные объёмные карточки с обложками, градиентами, мягким бликом и тонкой рамкой;
 * - Единые цвета с телефоном и списком карт на часах;
 * - Динамическая версия ресурсов и автообновление при смене порядка, цветов или обложек.
 */
class CardlyTileService : TileService() {
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onTileEnterEvent(requestParams: EventBuilders.TileEnterEvent) {
        val appCtx = applicationContext
        tileScope.launch {
            runCatching {
                val snapshot = loadSnapshot(appCtx, screenDp = lastScreenDp(appCtx))
                val lastVersion = tileMetaPrefs(appCtx).getString(KEY_LAST_VERSION, "")
                if (snapshot.version != lastVersion) {
                    getUpdater(appCtx).requestUpdate(CardlyTileService::class.java)
                }
            }
        }
    }

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture { completer ->
            val appCtx = applicationContext
            val rawW = requestParams.deviceConfiguration.screenWidthDp
            val rawH = requestParams.deviceConfiguration.screenHeightDp
            val screenDp = resolveScreenDp(rawW, rawH, appCtx)
            val job = tileScope.launch {
                val tile = runCatching { buildTile(appCtx, screenDp) }
                    .getOrElse { buildFallbackTile(appCtx) }
                completer.set(tile)
            }
            completer.addCancellationListener({ job.cancel() }, Runnable::run)
            "cardly-tile"
        }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { completer ->
            val appCtx = applicationContext
            val rawW = requestParams.deviceConfiguration.screenWidthDp
            val rawH = requestParams.deviceConfiguration.screenHeightDp
            val screenDp = resolveScreenDp(rawW, rawH, appCtx)
            val density = requestParams.deviceConfiguration.screenDensity.takeIf { it > 0.5f }
                ?: appCtx.resources.displayMetrics.density.coerceAtLeast(1.5f)
            val job = tileScope.launch {
                val resources = runCatching { buildResources(appCtx, screenDp, density, requestParams.version) }
                    .getOrElse {
                        ResourceBuilders.Resources.Builder()
                            .setVersion(requestParams.version.ifBlank { FALLBACK_VERSION })
                            .build()
                    }
                completer.set(resources)
            }
            completer.addCancellationListener({ job.cancel() }, Runnable::run)
            "cardly-tile-res"
        }

    private data class TileCardSlot(
        val index: Int,
        val card: Card,
        val widthDp: Float,
        val heightDp: Float,
        val thumbWidthDp: Float,
        val thumbHeightDp: Float,
        val thumbLeftPadDp: Float,
        val resId: String,
    )

    private data class TileMetrics(
        val screenDp: Int,
        val scale: Float,
        val payWidthDp: Float,
        val payHeightDp: Float,
        val payThumbWidthDp: Float,
        val payThumbHeightDp: Float,
        val payThumbLeftPadDp: Float,
        val allWidthDp: Float,
        val allHeightDp: Float,
        val gapDp: Float,
        val slots: List<TileCardSlot>,
        val showAllButton: Boolean,
    )

    private data class TileSnapshot(
        val payEnabled: Boolean,
        val payCard: PayCard,
        val payImageUpdatedAt: Long,
        val cards: List<Card>,
        val metrics: TileMetrics,
        val version: String,
    )

    private fun resolveScreenDp(rawW: Int, rawH: Int, context: Context): Int {
        val detected = minOf(rawW, rawH)
        if (detected in 160..320) {
            tileMetaPrefs(context).edit().putInt(KEY_LAST_SCREEN_DP, detected).apply()
            return detected
        }
        return lastScreenDp(context)
    }

    private fun lastScreenDp(context: Context): Int {
        val saved = tileMetaPrefs(context).getInt(KEY_LAST_SCREEN_DP, 0)
        if (saved in 160..320) return saved
        val dm = context.resources.displayMetrics
        val fallback = (minOf(dm.widthPixels, dm.heightPixels) / dm.density.coerceAtLeast(1f)).toInt()
        return fallback.coerceIn(184, 260)
    }

    private fun loadSnapshot(context: Context, screenDp: Int): TileSnapshot {
        val payPrefs = context.getSharedPreferences("pay_settings", Context.MODE_PRIVATE)
        val payEnabled = payPrefs.getBoolean("payScreenEnabled", true)
        val payCard = runCatching {
            PayCard.valueOf(payPrefs.getString("card", PayCard.SECRET_GARDEN.name).orEmpty())
        }.getOrDefault(PayCard.SECRET_GARDEN)
        val payImageUpdatedAt = payPrefs.getLong("imageUpdatedAt", 0L)
        val cards = WearCardStore.load(context)
        val metrics = computeMetrics(screenDp, payEnabled, cards)
        val version = computeResourcesVersion(
            payEnabled = payEnabled,
            payCard = payCard,
            payImageUpdatedAt = payImageUpdatedAt,
            screenDp = screenDp,
            totalCards = cards.size,
            slots = metrics.slots,
        )
        return TileSnapshot(payEnabled, payCard, payImageUpdatedAt, cards, metrics, version)
    }

    private fun computeMetrics(screenDp: Int, payEnabled: Boolean, cards: List<Card>): TileMetrics {
        val clamped = screenDp.coerceIn(184, 256)
        val scale = (clamped / 225f).coerceIn(0.84f, 1.06f)
        val maxCards = if (payEnabled) 2 else 3
        val topCards = cards.take(maxCards)
        val showAllButton = topCards.isNotEmpty() && cards.size > maxCards

        val payWidthDp = clamped * 0.67f
        val payHeightDp = (if (showAllButton) 40f else 43f) * scale
        val payThumbH = (payHeightDp * 0.64f).coerceIn(20f, 28f)
        val payThumbW = (payThumbH * 1.56f).coerceIn(32f, 44f)
        val payThumbLeft = 7.5f * scale
        val allWidthDp = clamped * 0.48f
        val allHeightDp = 25f * scale
        val gapDp = if (payEnabled) 5f * scale else 4.5f * scale

        val slots = topCards.mapIndexed { idx, card ->
            val (widthFraction, baseHeight) = when {
                payEnabled -> {
                    val h = if (showAllButton) 46f else 50f
                    val wf = if (topCards.size == 1) 0.86f else 0.85f
                    wf to h
                }
                topCards.size == 1 -> 0.86f to 56f
                topCards.size == 2 -> 0.84f to 52f
                else -> {
                    if (showAllButton) {
                        when (idx) {
                            0 -> 0.69f to 42f
                            1 -> 0.86f to 46f
                            else -> 0.78f to 43f
                        }
                    } else {
                        when (idx) {
                            0 -> 0.74f to 46f
                            1 -> 0.86f to 50f
                            else -> 0.74f to 46f
                        }
                    }
                }
            }
            val heightDp = baseHeight * scale
            val widthDp = clamped * widthFraction
            val thumbH = (heightDp * 0.65f).coerceIn(22f, 34f)
            val thumbW = (thumbH * 1.54f).coerceIn(34f, 52f)
            val thumbLeft = 8f * scale
            TileCardSlot(
                index = idx,
                card = card,
                widthDp = widthDp,
                heightDp = heightDp,
                thumbWidthDp = thumbW,
                thumbHeightDp = thumbH,
                thumbLeftPadDp = thumbLeft,
                resId = "tile_card_$idx",
            )
        }

        return TileMetrics(
            screenDp = clamped,
            scale = scale,
            payWidthDp = payWidthDp,
            payHeightDp = payHeightDp,
            payThumbWidthDp = payThumbW,
            payThumbHeightDp = payThumbH,
            payThumbLeftPadDp = payThumbLeft,
            allWidthDp = allWidthDp,
            allHeightDp = allHeightDp,
            gapDp = gapDp,
            slots = slots,
            showAllButton = showAllButton,
        )
    }

    private fun buildTile(context: Context, screenDp: Int): TileBuilders.Tile {
        val snapshot = loadSnapshot(context, screenDp)
        tileMetaPrefs(context).edit().putString(KEY_LAST_VERSION, snapshot.version).apply()
        val m = snapshot.metrics

        val column = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)

        if (snapshot.payEnabled) {
            column.addContent(buildPayButton(context, m))
            column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(m.gapDp)).build())
        }

        if (m.slots.isEmpty()) {
            column.addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText(context.getString(R.string.tile_no_cards))
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setSize(sp(13f * m.scale))
                            .setColor(argb(0xFFB4B8C2.toInt()))
                            .build(),
                    )
                    .build(),
            )
            column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(8f * m.scale)).build())
            column.addContent(
                glassPillButton(
                    label = context.getString(R.string.tile_open_app),
                    widthDp = m.screenDp * 0.66f,
                    heightDp = 34f * m.scale,
                    textSizeSp = 13f * m.scale,
                    textColor = 0xFFFFFFFF.toInt(),
                    action = launchAction(action = OPEN_CARDS),
                    id = "open_app",
                    bgResId = RES_ALL_PILL_BG,
                ),
            )
        } else {
            m.slots.forEachIndexed { idx, slot ->
                if (idx > 0) {
                    column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(m.gapDp)).build())
                }
                column.addContent(buildRichCardRow(slot, m.scale))
            }
            if (m.showAllButton) {
                column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(m.gapDp)).build())
                column.addContent(
                    glassPillButton(
                        label = context.getString(R.string.tile_all_cards),
                        widthDp = m.allWidthDp,
                        heightDp = m.allHeightDp,
                        textSizeSp = 11.5f * m.scale,
                        textColor = 0xFF9AC0FF.toInt(),
                        action = launchAction(action = OPEN_CARDS),
                        id = "all_cards",
                        bgResId = RES_ALL_PILL_BG,
                    ),
                )
            }
        }

        val root = LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(0xFF000000.toInt()))
                            .build(),
                    )
                    .build(),
            )
            .addContent(column.build())
            .build()

        return TileBuilders.Tile.Builder()
            .setResourcesVersion(snapshot.version)
            .setFreshnessIntervalMillis(FRESHNESS_INTERVAL_MS)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(root).build())
                            .build(),
                    )
                    .build(),
            )
            .build()
    }

    @Suppress("DEPRECATION")
    private fun buildPayButton(context: Context, m: TileMetrics): LayoutElementBuilders.LayoutElement {
        val bgImage = LayoutElementBuilders.Image.Builder()
            .setResourceId(RES_PAY_BG)
            .setWidth(dp(m.payWidthDp))
            .setHeight(dp(m.payHeightDp))
            .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FIT)
            .build()

        val textStartDp = m.payThumbLeftPadDp + m.payThumbWidthDp + 8f * m.scale
        val textEndDp = 9f * m.scale
        val iconSize = 14f * m.scale

        val contentRow = LayoutElementBuilders.Row.Builder()
            .setWidth(expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(
                LayoutElementBuilders.Box.Builder()
                    .setWidth(expand())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
                    .addContent(
                        LayoutElementBuilders.Text.Builder()
                            .setText(context.getString(R.string.pay_complication_short))
                            .setMaxLines(1)
                            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
                            .setFontStyle(
                                LayoutElementBuilders.FontStyle.Builder()
                                    .setSize(sp(13.5f * m.scale))
                                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                                    .setColor(argb(0xFFFFFFFF.toInt()))
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(4f * m.scale)).build())
            .addContent(
                LayoutElementBuilders.Image.Builder()
                    .setResourceId(RES_PAY_WALLET_ICON)
                    .setWidth(dp(iconSize))
                    .setHeight(dp(iconSize))
                    .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FIT)
                    .build(),
            )
            .build()

        val label = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(m.payWidthDp))
            .setHeight(dp(m.payHeightDp))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(textStartDp))
                            .setEnd(dp(textEndDp))
                            .build(),
                    )
                    .build(),
            )
            .addContent(contentRow)
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(m.payWidthDp))
            .setHeight(dp(m.payHeightDp))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId("pay_btn")
                            .setOnClick(launchAction(action = OPEN_PAYMENT))
                            .build(),
                    )
                    .build(),
            )
            .addContent(bgImage)
            .addContent(label)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun buildRichCardRow(slot: TileCardSlot, scale: Float): LayoutElementBuilders.LayoutElement {
        val bgImage = LayoutElementBuilders.Image.Builder()
            .setResourceId(slot.resId)
            .setWidth(dp(slot.widthDp))
            .setHeight(dp(slot.heightDp))
            .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FIT)
            .build()

        val textStartDp = slot.thumbLeftPadDp + slot.thumbWidthDp + 9f * scale
        val textEndDp = 10f * scale

        val rowBuilder = LayoutElementBuilders.Row.Builder()
            .setWidth(expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(
                LayoutElementBuilders.Box.Builder()
                    .setWidth(expand())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
                    .addContent(
                        LayoutElementBuilders.Text.Builder()
                            .setText(slot.card.name)
                            .setMaxLines(1)
                            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
                            .setFontStyle(
                                LayoutElementBuilders.FontStyle.Builder()
                                    .setSize(sp(14.5f * scale))
                                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                                    .setColor(argb(0xFFFFFFFF.toInt()))
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )

        if (slot.card.favorite) {
            rowBuilder.addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(4f * scale)).build())
            rowBuilder.addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText("★")
                    .setMaxLines(1)
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setSize(sp(12.5f * scale))
                            .setColor(argb(0xFFFFD24A.toInt()))
                            .build(),
                    )
                    .build(),
            )
        }

        val textLayer = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(slot.widthDp))
            .setHeight(dp(slot.heightDp))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(textStartDp))
                            .setEnd(dp(textEndDp))
                            .build(),
                    )
                    .build(),
            )
            .addContent(rowBuilder.build())
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(slot.widthDp))
            .setHeight(dp(slot.heightDp))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId("card_${slot.card.id}")
                            .setOnClick(launchAction(cardId = slot.card.id))
                            .build(),
                    )
                    .build(),
            )
            .addContent(bgImage)
            .addContent(textLayer)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun glassPillButton(
        label: String,
        widthDp: Float,
        heightDp: Float,
        textSizeSp: Float,
        textColor: Int,
        action: ActionBuilders.Action,
        id: String,
        bgResId: String,
    ): LayoutElementBuilders.LayoutElement {
        val bgImage = LayoutElementBuilders.Image.Builder()
            .setResourceId(bgResId)
            .setWidth(dp(widthDp))
            .setHeight(dp(heightDp))
            .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FIT)
            .build()

        val textBox = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(widthDp))
            .setHeight(dp(heightDp))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(10f))
                            .setEnd(dp(10f))
                            .build(),
                    )
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText(label)
                    .setMaxLines(1)
                    .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setSize(sp(textSizeSp))
                            .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                            .setColor(argb(textColor))
                            .build(),
                    )
                    .build(),
            )
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(widthDp))
            .setHeight(dp(heightDp))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId(id)
                            .setOnClick(action)
                            .build(),
                    )
                    .build(),
            )
            .addContent(bgImage)
            .addContent(textBox)
            .build()
    }

    private fun buildResources(
        context: Context,
        screenDp: Int,
        density: Float,
        requestedVersion: String,
    ): ResourceBuilders.Resources {
        val snapshot = loadSnapshot(context, screenDp)
        val m = snapshot.metrics
        val responseVersion = requestedVersion.ifBlank { snapshot.version }
        if (requestedVersion.isNotBlank() && requestedVersion != snapshot.version) {
            runCatching { getUpdater(context).requestUpdate(CardlyTileService::class.java) }
        }
        // Ограничиваем плотность рендера до 1.65x, чтобы графика оставалась чёткой,
        // а суммарный размер ресурсов в Binder IPC был минимальным (< 180 КБ).
        val renderScale = density.coerceIn(1.35f, 1.65f)
        val builder = ResourceBuilders.Resources.Builder().setVersion(responseVersion)

        if (snapshot.payEnabled) {
            val (payCover, recycleCover) = loadPayCardCover(context, snapshot.payCard)
            val payGradient = resolvePayCardGradient(snapshot.payCard, payCover)
            val payBmp = renderPayCardBitmap(
                metrics = m,
                gradient = payGradient,
                cover = payCover,
                renderScale = renderScale,
            )
            if (recycleCover) payCover?.recycle()
            builder.addIdToImageMapping(RES_PAY_BG, bitmapToInlineResource(payBmp))
            payBmp.recycle()
            builder.addIdToImageMapping(
                RES_PAY_WALLET_ICON,
                ResourceBuilders.ImageResource.Builder()
                    .setAndroidResourceByResId(
                        ResourceBuilders.AndroidImageResourceByResId.Builder()
                            .setResourceId(R.drawable.ic_pay_wallet)
                            .build(),
                    )
                    .build(),
            )
        }

        if (m.slots.isEmpty() || m.showAllButton) {
            val wDp = if (m.slots.isEmpty()) m.screenDp * 0.66f else m.allWidthDp
            val hDp = if (m.slots.isEmpty()) 34f * m.scale else m.allHeightDp
            val pillBmp = renderGlassPillBitmap(
                widthPx = (wDp * renderScale).toInt().coerceAtLeast(16),
                heightPx = (hDp * renderScale).toInt().coerceAtLeast(16),
                scale = renderScale,
            )
            builder.addIdToImageMapping(RES_ALL_PILL_BG, bitmapToInlineResource(pillBmp))
            pillBmp.recycle()
        }

        for (slot in m.slots) {
            val cover = decodeCardCover(slot.card.frontImagePath)
            val gradient = WearCardVisuals.resolveGradient(slot.card, bitmap = cover)
            val cardBmp = renderRichCardBitmap(
                slot = slot,
                gradient = gradient,
                cover = cover,
                renderScale = renderScale,
                uiScale = m.scale,
            )
            cover?.recycle()
            builder.addIdToImageMapping(slot.resId, bitmapToInlineResource(cardBmp))
            cardBmp.recycle()
        }

        return builder.build()
    }

    private fun decodeCardCover(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 180 && bounds.outHeight / (sample * 2) >= 120) {
                sample *= 2
            }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private fun resolvePayCardGradient(payCard: PayCard, cover: Bitmap?): CardGradientArgb {
        if (payCard == PayCard.CUSTOM && cover != null) {
            WearCardVisuals.extractPhotoGradient(cover)?.let { return it }
        }
        val baseColor = when (payCard) {
            PayCard.LIGHT_CORAL -> 0xFFC94A52.toInt()
            PayCard.SPICED_NECTARINE -> 0xFFC6681C.toInt()
            else -> payCard.color.toInt()
        }
        return CardColors.gradientForCustomColor(baseColor)
    }

    private fun loadPayCardCover(context: Context, payCard: PayCard): Pair<Bitmap?, Boolean> {
        if (payCard == PayCard.CUSTOM) {
            val custom = CustomPayCard.load(context)
            if (custom != null) return custom to false
        }
        val resId = if (payCard == PayCard.CUSTOM) PayCard.SECRET_GARDEN.image else payCard.image
        val decoded = runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            BitmapFactory.decodeResource(context.resources, resId, opts)
        }.getOrNull()
        return decoded to (decoded != null)
    }

    private fun renderPayCardBitmap(
        metrics: TileMetrics,
        gradient: CardGradientArgb,
        cover: Bitmap?,
        renderScale: Float,
    ): Bitmap {
        val w = (metrics.payWidthDp * renderScale).toInt().coerceAtLeast(32)
        val h = (metrics.payHeightDp * renderScale).toInt().coerceAtLeast(24)
        val uiScale = metrics.scale
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFF000000.toInt())

        val rect = RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        val cornerRadius = (15f * uiScale * renderScale).coerceAtMost(h * 0.45f)
        val clipPath = Path().apply { addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW) }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                gradient.startArgb, gradient.endArgb,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bgPaint)

        canvas.save()
        canvas.clipPath(clipPath)
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.18f,
                -h * 0.12f,
                w * 0.72f,
                intArrayOf(0x38FFFFFF, 0x14FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, sheenPaint)

        val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.62f, 0f, h.toFloat(),
                0x00000000, 0x36000000,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, h * 0.62f, w.toFloat(), h.toFloat(), depthPaint)

        // Миниатюра выбранной карты оплаты в одном стиле с дисконтными картами ниже.
        if (cover != null) {
            val thumbLeft = metrics.payThumbLeftPadDp * renderScale
            val thumbW = metrics.payThumbWidthDp * renderScale
            val thumbH = metrics.payThumbHeightDp * renderScale
            val thumbTop = (h - thumbH) / 2f
            val thumbRect = RectF(thumbLeft, thumbTop, thumbLeft + thumbW, thumbTop + thumbH)
            val thumbRadius = 5.5f * uiScale * renderScale

            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5A000000 }
            val shadowRect = RectF(
                thumbRect.left,
                thumbRect.top + 1.5f * renderScale,
                thumbRect.right,
                thumbRect.bottom + 1.8f * renderScale,
            )
            canvas.drawRoundRect(shadowRect, thumbRadius, thumbRadius, shadowPaint)

            val thumbPath = Path().apply { addRoundRect(thumbRect, thumbRadius, thumbRadius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(thumbPath)
            drawBitmapCenterCrop(canvas, cover, thumbRect)
            canvas.restore()

            val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.1f * renderScale
                color = 0xDEFFFFFF.toInt()
            }
            canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, framePaint)
        }
        canvas.restore()

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * renderScale
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                0x48FFFFFF, 0x18FFFFFF,
                Shader.TileMode.CLAMP,
            )
        }
        val inset = rimPaint.strokeWidth / 2f + 0.5f
        canvas.drawRoundRect(
            RectF(inset, inset, w - inset, h - inset),
            (cornerRadius - inset).coerceAtLeast(2f),
            (cornerRadius - inset).coerceAtLeast(2f),
            rimPaint,
        )

        return bmp
    }

    private fun renderGlassPillBitmap(widthPx: Int, heightPx: Int, scale: Float): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFF000000.toInt())

        val rect = RectF(0.5f, 0.5f, widthPx - 0.5f, heightPx - 0.5f)
        val radius = heightPx / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, heightPx.toFloat(),
                0xFF282E3D.toInt(), 0xFF191D28.toInt(),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.0f * scale
            shader = LinearGradient(
                0f, 0f, 0f, heightPx.toFloat(),
                0x36FFFFFF, 0x14FFFFFF,
                Shader.TileMode.CLAMP,
            )
        }
        val inset = borderPaint.strokeWidth / 2f + 0.5f
        canvas.drawRoundRect(
            RectF(inset, inset, widthPx - inset, heightPx - inset),
            (radius - inset).coerceAtLeast(2f),
            (radius - inset).coerceAtLeast(2f),
            borderPaint,
        )
        return bmp
    }

    private fun renderRichCardBitmap(
        slot: TileCardSlot,
        gradient: CardGradientArgb,
        cover: Bitmap?,
        renderScale: Float,
        uiScale: Float,
    ): Bitmap {
        val w = (slot.widthDp * renderScale).toInt().coerceAtLeast(32)
        val h = (slot.heightDp * renderScale).toInt().coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFF000000.toInt())

        val rect = RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        val cornerRadius = (16.5f * uiScale * renderScale).coerceAtMost(h * 0.45f)
        val clipPath = Path().apply { addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW) }

        // 1. Насыщенный диагональный фирменный градиент.
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                gradient.startArgb, gradient.endArgb,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bgPaint)

        // 2. Мягкий стеклянный блик в верхней левой части + лёгкое затемнение снизу (убирает «плоскость»).
        canvas.save()
        canvas.clipPath(clipPath)
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.18f,
                -h * 0.12f,
                w * 0.72f,
                intArrayOf(0x36FFFFFF, 0x12FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, sheenPaint)

        val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.62f, 0f, h.toFloat(),
                0x00000000, 0x36000000,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, h * 0.62f, w.toFloat(), h.toFloat(), depthPaint)

        // 3. Миниатюра обложки карты с мягкой тенью и чёткой белой рамкой.
        val thumbLeft = slot.thumbLeftPadDp * renderScale
        val thumbW = slot.thumbWidthDp * renderScale
        val thumbH = slot.thumbHeightDp * renderScale
        val thumbTop = (h - thumbH) / 2f
        val thumbRect = RectF(thumbLeft, thumbTop, thumbLeft + thumbW, thumbTop + thumbH)
        val thumbRadius = 6.5f * uiScale * renderScale

        if (cover != null) {
            // Тень под мини-картой создаёт эффект «лежащей» физической карты.
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5A000000 }
            val shadowRect = RectF(
                thumbRect.left,
                thumbRect.top + 1.6f * renderScale,
                thumbRect.right,
                thumbRect.bottom + 2.0f * renderScale,
            )
            canvas.drawRoundRect(shadowRect, thumbRadius, thumbRadius, shadowPaint)

            val thumbPath = Path().apply { addRoundRect(thumbRect, thumbRadius, thumbRadius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(thumbPath)
            drawBitmapCenterCrop(canvas, cover, thumbRect)
            canvas.restore()

            val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.15f * renderScale
                color = 0xDEFFFFFF.toInt()
            }
            canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, framePaint)
        } else {
            // Стильная полупрозрачная «мини-карта» со штрихкодом или QR, если обложки нет.
            val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2CFFFFFF }
            val badgeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.0f * renderScale
                color = 0x4CFFFFFF
            }
            canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, badgeBg)
            canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, badgeBorder)
            drawCodeGlyph(canvas, thumbRect, square = slot.card.barcodeFormat.isSquare())
        }
        canvas.restore()

        // 4. Тонкий внутренний световой кант по периметру карточки (контрастно отделяет от чёрного AMOLED).
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * renderScale
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                0x46FFFFFF, 0x18FFFFFF,
                Shader.TileMode.CLAMP,
            )
        }
        val inset = rimPaint.strokeWidth / 2f + 0.5f
        canvas.drawRoundRect(
            RectF(inset, inset, w - inset, h - inset),
            (cornerRadius - inset).coerceAtLeast(2f),
            (cornerRadius - inset).coerceAtLeast(2f),
            rimPaint,
        )

        return bmp
    }

    private fun drawBitmapCenterCrop(canvas: Canvas, src: Bitmap, dst: RectF) {
        val srcW = src.width.toFloat().coerceAtLeast(1f)
        val srcH = src.height.toFloat().coerceAtLeast(1f)
        val dstRatio = dst.width() / dst.height().coerceAtLeast(1f)
        val srcRatio = srcW / srcH
        val cropRect = if (srcRatio > dstRatio) {
            val newW = (srcH * dstRatio).toInt().coerceIn(1, src.width)
            val left = (src.width - newW) / 2
            Rect(left, 0, left + newW, src.height)
        } else {
            val newH = (srcW / dstRatio).toInt().coerceIn(1, src.height)
            val top = (src.height - newH) / 2
            Rect(0, top, src.width, top + newH)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, cropRect, dst, paint)
    }

    private fun drawCodeGlyph(canvas: Canvas, bounds: RectF, square: Boolean) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        if (square) {
            val side = minOf(bounds.width(), bounds.height()) * 0.56f
            val left = cx - side / 2f
            val top = cy - side / 2f
            val cell = side / 7f
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xE6FFFFFF.toInt()
                style = Paint.Style.STROKE
                strokeWidth = cell * 0.9f
            }
            val sqSize = 2.6f * cell
            canvas.drawRect(left, top, left + sqSize, top + sqSize, strokePaint)
            canvas.drawRect(left + 4.2f * cell, top, left + 4.2f * cell + sqSize, top + sqSize, strokePaint)
            canvas.drawRect(left, top + 4.2f * cell, left + sqSize, top + 4.2f * cell + sqSize, strokePaint)
            canvas.drawRect(left + 4.6f * cell, top + 4.6f * cell, left + 6.4f * cell, top + 6.4f * cell, paint)
        } else {
            val barW = bounds.width() * 0.58f
            val barH = bounds.height() * 0.48f
            val widths = floatArrayOf(2f, 1f, 3f, 1f, 2f, 1f, 1f, 3f, 1f, 2f)
            val totalUnits = widths.sum() + (widths.size - 1)
            val unit = barW / totalUnits
            var x = cx - barW / 2f
            val top = cy - barH / 2f
            val bottom = cy + barH / 2f
            for (w in widths) {
                canvas.drawRect(x, top, x + w * unit, bottom, paint)
                x += (w + 1f) * unit
            }
        }
    }

    private fun bitmapToInlineResource(src: Bitmap): ResourceBuilders.ImageResource {
        val rgb565 = src.copy(Bitmap.Config.RGB_565, false)
        try {
            val buffer = ByteBuffer.allocate(rgb565.byteCount)
            rgb565.copyPixelsToBuffer(buffer)
            return ResourceBuilders.ImageResource.Builder()
                .setInlineResource(
                    ResourceBuilders.InlineImageResource.Builder()
                        .setData(buffer.array())
                        .setWidthPx(rgb565.width)
                        .setHeightPx(rgb565.height)
                        .setFormat(ResourceBuilders.IMAGE_FORMAT_RGB_565)
                        .build(),
                )
                .build()
        } finally {
            rgb565.recycle()
        }
    }

    private fun computeResourcesVersion(
        payEnabled: Boolean,
        payCard: PayCard,
        payImageUpdatedAt: Long,
        screenDp: Int,
        totalCards: Int,
        slots: List<TileCardSlot>,
    ): String {
        val sb = StringBuilder()
        sb.append("v3|").append(payEnabled)
            .append('|').append(payCard.name)
            .append(':').append(payImageUpdatedAt)
            .append('|').append(screenDp)
            .append('|').append(totalCards)
        for (slot in slots) {
            val c = slot.card
            val imgStamp = c.frontImagePath?.let { path ->
                val f = File(path)
                if (f.isFile) "${f.name}:${f.lastModified()}:${f.length()}" else "missing"
            } ?: "none"
            sb.append('|').append(c.id)
                .append(':').append(c.name)
                .append(':').append(c.colorArgb ?: 0)
                .append(':').append(c.favorite)
                .append(':').append(c.barcodeFormat.isSquare())
                .append(':').append(imgStamp)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun buildFallbackTile(context: Context): TileBuilders.Tile {
        val root = LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(0xFF000000.toInt())).build())
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Box.Builder()
                    .setWidth(dp(132f))
                    .setHeight(dp(40f))
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .setModifiers(
                        ModifiersBuilders.Modifiers.Builder()
                            .setClickable(
                                ModifiersBuilders.Clickable.Builder()
                                    .setId("fallback")
                                    .setOnClick(launchAction())
                                    .build(),
                            )
                            .setBackground(
                                ModifiersBuilders.Background.Builder()
                                    .setColor(argb(0xFF176BFF.toInt()))
                                    .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(20f)).build())
                                    .build(),
                            )
                            .build(),
                    )
                    .addContent(
                        LayoutElementBuilders.Text.Builder()
                            .setText(context.getString(R.string.tile_label))
                            .setFontStyle(
                                LayoutElementBuilders.FontStyle.Builder()
                                    .setSize(sp(14f))
                                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                                    .setColor(argb(0xFFFFFFFF.toInt()))
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()

        return TileBuilders.Tile.Builder()
            .setResourcesVersion(FALLBACK_VERSION)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(root).build())
                            .build(),
                    )
                    .build(),
            )
            .build()
    }

    private fun launchAction(action: String? = null, cardId: String? = null): ActionBuilders.LaunchAction {
        val activityBuilder = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(MainActivity::class.java.name)
        if (action != null) {
            activityBuilder.addKeyToExtraMapping(
                EXTRA_TILE_ACTION,
                ActionBuilders.stringExtra(action),
            )
        }
        if (cardId != null) {
            activityBuilder.addKeyToExtraMapping(
                EXTRA_CARD_ID,
                ActionBuilders.stringExtra(cardId),
            )
        }
        return ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(activityBuilder.build())
            .build()
    }

    private fun tileMetaPrefs(context: Context) =
        context.getSharedPreferences(PREFS_TILE_META, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_TILE_META = "cardly_tile_meta"
        private const val KEY_LAST_VERSION = "lastVersion"
        private const val KEY_LAST_SCREEN_DP = "lastScreenDp"
        private const val FALLBACK_VERSION = "fallback"
        private const val RES_PAY_BG = "tile_pay_bg"
        private const val RES_PAY_WALLET_ICON = "tile_pay_wallet"
        private const val RES_ALL_PILL_BG = "tile_all_pill_bg"
        private const val FRESHNESS_INTERVAL_MS = 15 * 60_000L
    }
}
