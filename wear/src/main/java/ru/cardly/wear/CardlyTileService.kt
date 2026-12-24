package ru.cardly.wear

import android.content.Context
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
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Плитка (Wear OS Tile) рядом с циферблатом, рассчитанная в том числе под малые круглые экраны 192 dp:
 * - если включён экран оплаты: кнопка «Оплата» + до 2 верхних карт (+ «Все карты», если их больше 2);
 * - если выключен: до 3 карт + кнопка «Все карты».
 */
class CardlyTileService : TileService() {
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture { completer ->
            val appCtx = applicationContext
            val job = tileScope.launch {
                val tile = runCatching { buildTile(appCtx) }
                    .getOrElse { buildFallbackTile(appCtx) }
                completer.set(tile)
            }
            completer.addCancellationListener({ job.cancel() }, Runnable::run)
            "cardly-tile"
        }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { completer ->
            val resources = ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .build()
            completer.set(resources)
            "cardly-tile-res"
        }

    private fun buildTile(context: Context): TileBuilders.Tile {
        // Читаем напрямую без PaySettings, чтобы не регистрировать слушатель SharedPreferences.
        val payEnabled = context.getSharedPreferences("pay_settings", Context.MODE_PRIVATE)
            .getBoolean("payScreenEnabled", true)
        // Сохраняем порядок из синхронизации телефона (Свой порядок / Избранные сверху).
        val cards = WearCardStore.load(context)
        val maxCards = if (payEnabled) 2 else 3
        val topCards = cards.take(maxCards)
        val showAllButton = topCards.isNotEmpty() && (!payEnabled || cards.size > maxCards)

        val column = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)

        if (payEnabled) {
            column.addContent(
                tileButton(
                    label = context.getString(R.string.pay_complication_short),
                    backgroundColor = 0xFF176BFF.toInt(),
                    textColor = 0xFFFFFFFF.toInt(),
                    action = launchAction(action = OPEN_PAYMENT),
                    id = "pay_btn",
                    heightDp = if (showAllButton) 32f else 34f,
                    horizontalInsetDp = 14f,
                ),
            )
            column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
        }

        if (topCards.isEmpty()) {
            column.addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText(context.getString(R.string.tile_no_cards))
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setSize(sp(13f))
                            .setColor(argb(0xFFB4B8C2.toInt()))
                            .build(),
                    )
                    .build(),
            )
            column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(6f)).build())
            column.addContent(
                tileButton(
                    label = context.getString(R.string.tile_open_app),
                    backgroundColor = 0xFF20232D.toInt(),
                    textColor = 0xFFFFFFFF.toInt(),
                    action = launchAction(action = OPEN_CARDS),
                    id = "open_app",
                    heightDp = 32f,
                    horizontalInsetDp = 10f,
                ),
            )
        } else {
            topCards.forEachIndexed { index, card ->
                if (index > 0) {
                    column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
                }
                val edgeRow = (!payEnabled && index == 0) || (!showAllButton && index == topCards.lastIndex)
                column.addContent(
                    tileButton(
                        label = card.name,
                        backgroundColor = cardAccentArgb(card.name),
                        textColor = 0xFFFFFFFF.toInt(),
                        action = launchAction(cardId = card.id),
                        id = "card_${card.id}",
                        heightDp = 30f,
                        horizontalInsetDp = if (edgeRow) 10f else 2f,
                    ),
                )
            }
            if (showAllButton) {
                column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
                column.addContent(
                    tileButton(
                        label = context.getString(R.string.tile_all_cards),
                        backgroundColor = 0xFF20232D.toInt(),
                        textColor = 0xFF8AB4FF.toInt(),
                        action = launchAction(action = OPEN_CARDS),
                        id = "all_cards",
                        heightDp = 26f,
                        horizontalInsetDp = 18f,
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
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(16f))
                            .setEnd(dp(16f))
                            .setTop(dp(16f))
                            .setBottom(dp(16f))
                            .build(),
                    )
                    .build(),
            )
            .addContent(column.build())
            .build()

        return TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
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

    private fun buildFallbackTile(context: Context): TileBuilders.Tile =
        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(
                                LayoutElementBuilders.Layout.Builder()
                                    .setRoot(
                                        tileButton(
                                            label = context.getString(R.string.tile_label),
                                            backgroundColor = 0xFF176BFF.toInt(),
                                            textColor = 0xFFFFFFFF.toInt(),
                                            action = launchAction(),
                                            id = "fallback",
                                            heightDp = 38f,
                                            horizontalInsetDp = 20f,
                                        ),
                                    )
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()

    @Suppress("DEPRECATION")
    private fun tileButton(
        label: String,
        backgroundColor: Int,
        textColor: Int,
        action: ActionBuilders.Action,
        id: String,
        heightDp: Float,
        horizontalInsetDp: Float = 0f,
    ): LayoutElementBuilders.LayoutElement {
        val pill = LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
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
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(backgroundColor))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(heightDp / 2f)).build())
                            .build(),
                    )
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
                            .setSize(sp(12.5f))
                            .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                            .setColor(argb(textColor))
                            .build(),
                    )
                    .build(),
            )
            .build()

        return if (horizontalInsetDp <= 0f) {
            pill
        } else {
            LayoutElementBuilders.Box.Builder()
                .setWidth(expand())
                .setModifiers(
                    ModifiersBuilders.Modifiers.Builder()
                        .setPadding(
                            ModifiersBuilders.Padding.Builder()
                                .setStart(dp(horizontalInsetDp))
                                .setEnd(dp(horizontalInsetDp))
                                .build(),
                        )
                        .build(),
                )
                .addContent(pill)
                .build()
        }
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

    private fun cardAccentArgb(name: String): Int = when (name.trim().lowercase()) {
        "лента" -> 0xFF075CAC.toInt()
        "магнит" -> 0xFFC60D1E.toInt()
        "пятёрочка", "пятерочка" -> 0xFF077E36.toInt()
        else -> {
            val palette = intArrayOf(
                0xFF1E3A6E.toInt(),
                0xFF4A1B7A.toInt(),
                0xFF00695C.toInt(),
                0xFF8C3500.toInt(),
                0xFF7B1540.toInt(),
                0xFF2B3740.toInt(),
            )
            palette[Math.floorMod(name.trim().lowercase().hashCode(), palette.size)]
        }
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
    }
}
