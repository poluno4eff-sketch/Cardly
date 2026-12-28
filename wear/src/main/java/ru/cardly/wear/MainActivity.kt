package ru.cardly.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import android.util.LruCache
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.cardly.core.barcode.BarcodeBitmapRenderer
import ru.cardly.core.barcode.isSquare
import ru.cardly.core.model.Card
import ru.cardly.core.model.CardGradientArgb

internal const val OPEN_PAYMENT = "ru.cardly.wear.OPEN_PAYMENT"
internal const val OPEN_CARDS = "ru.cardly.wear.OPEN_CARDS"
internal const val EXTRA_CARD_ID = "ru.cardly.wear.EXTRA_CARD_ID"
internal const val EXTRA_TILE_ACTION = "ru.cardly.wear.EXTRA_TILE_ACTION"

internal enum class WearPage { CARDS, PAY, SETTINGS }

internal fun wearPages(payEnabled: Boolean): List<WearPage> =
    if (payEnabled) listOf(WearPage.CARDS, WearPage.PAY, WearPage.SETTINGS)
    else listOf(WearPage.CARDS, WearPage.SETTINGS)

internal fun launchPage(action: String?, preferred: Int, payEnabled: Boolean = true): Int =
    when {
        !payEnabled -> 0
        action == OPEN_CARDS -> 0
        action == OPEN_PAYMENT -> 1
        else -> preferred.coerceIn(0, wearPages(payEnabled).lastIndex)
    }

internal fun shouldPulse(secondsLeft: Int, total: Int, edges: Boolean, every: Boolean) =
    (edges && (secondsLeft == total || secondsLeft == 0)) || (every && secondsLeft < total)

internal fun shouldRunTimer(
    resumed: Boolean,
    currentPage: WearPage,
    cardOpen: Boolean,
    barcodeTimerSeconds: Int,
): Boolean = resumed && (currentPage == WearPage.PAY || (cardOpen && currentPage == WearPage.CARDS && barcodeTimerSeconds > 0))

internal fun remainingSeconds(deadlineElapsedMs: Long, nowElapsedMs: Long): Int {
    val remMs = deadlineElapsedMs - nowElapsedMs
    if (remMs <= 0L) return 0
    return ((remMs + 999L) / 1000L).toInt()
}

internal fun shouldCloseAppAfterBarcodeTimer(
    closeAppSetting: Boolean,
    openedFromTile: Boolean,
): Boolean = closeAppSetting || openedFromTile

internal fun rotaryDelta(vertical: Float, horizontal: Float): Float =
    if (vertical != 0f) vertical else horizontal

internal fun shouldDismissByHorizontalSwipe(dx: Float, dy: Float, minDragPx: Float): Boolean =
    abs(dx) >= minDragPx && abs(dx) > abs(dy) * 1.35f

internal data class CachedWearThumb(
    val bitmap: Bitmap,
    val photoGradient: CardGradientArgb?,
)

internal object WearThumbCache {
    private val cache = LruCache<String, CachedWearThumb>(24)

    fun load(path: String, updatedAt: Long): CachedWearThumb? {
        val key = "$path:$updatedAt"
        synchronized(cache) { cache.get(key) }?.let { return it }
        val bitmap = runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 })
        }.getOrNull() ?: return null
        val entry = CachedWearThumb(bitmap, WearCardVisuals.extractPhotoGradient(bitmap))
        synchronized(cache) { cache.put(key, entry) }
        return entry
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }
}

private data class LaunchRequest(
    val action: String? = null,
    val cardId: String? = null,
    val nonce: Int = 0,
)

class MainActivity : ComponentActivity() {
    private var launchRequest by mutableStateOf(LaunchRequest())
    private var resumed by mutableStateOf(false)
    private var nonceCounter = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchRequest = parseIntent(intent, fromHistory = true)
        setContent {
            WearRoot(
                request = launchRequest,
                resumed = resumed,
                onTimerEnd = ::exitToWatchFace,
            )
        }
    }

    private fun exitToWatchFace() {
        if (isFinishing || isDestroyed || !resumed) return
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finish()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchRequest = parseIntent(intent, fromHistory = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            WearThumbCache.clear()
            CustomPayCard.clearCache()
        }
    }

    private fun parseIntent(intent: Intent?, fromHistory: Boolean): LaunchRequest {
        if (intent == null) return LaunchRequest(nonce = ++nonceCounter)
        val launchedFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (fromHistory && launchedFromHistory) return LaunchRequest(nonce = ++nonceCounter)
        val tileAction = intent.getStringExtra(EXTRA_TILE_ACTION)
        val action = tileAction ?: intent.action
        val cardId = intent.getStringExtra(EXTRA_CARD_ID)
        return LaunchRequest(action = action, cardId = cardId, nonce = ++nonceCounter)
    }
}

@Composable
private fun WearRoot(request: LaunchRequest, resumed: Boolean, onTimerEnd: () -> Unit) {
    val context = LocalContext.current
    val version by produceState("") {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
        }
    }
    val pay = remember { PaySettings(context) }
    DisposableEffect(pay) { onDispose { pay.release() } }
    val payState by pay.state.collectAsState()
    val pages = remember(payState.payScreenEnabled) { wearPages(payState.payScreenEnabled) }
    val scope = rememberCoroutineScope()

    val pager = rememberPagerState(
        initialPage = when {
            !request.cardId.isNullOrBlank() -> 0
            else -> launchPage(request.action, payState.startPage, payState.payScreenEnabled)
        },
        pageCount = { pages.size },
    )
    var cardOpen by remember { mutableStateOf(false) }
    var openedFromTile by remember { mutableStateOf(false) }
    var settingsSubOpen by remember { mutableStateOf(false) }
    var openCardIdRequest by remember { mutableStateOf<String?>(null) }
    var openCardNonce by remember { mutableIntStateOf(0) }
    var closeCardNonce by remember { mutableIntStateOf(0) }
    var restartKey by remember { mutableIntStateOf(0) }
    var handledRequestNonce by remember { mutableIntStateOf(0) }
    var suppressTapRestartUntilMs by remember { mutableLongStateOf(0L) }

    // Фоновое дотягивание уже опубликованного каталога и обложки оплаты сразу при запуске приложения
    // (в том числе когда стартовой страницей выбрана «Оплата»).
    LaunchedEffect(Unit) {
        val appCtx = context.applicationContext
        withContext(Dispatchers.IO) {
            CatalogImporter.fetchExisting(appCtx)
            PayCardImporter.fetchExisting(appCtx)
        }
    }

    // Реагируем на новый Intent (ярлык, компликация, кнопка оплаты, плитка Tile).
    LaunchedEffect(request.nonce) {
        val isSubsequentIntent = handledRequestNonce != 0
        handledRequestNonce = request.nonce
        if (!request.cardId.isNullOrBlank()) {
            openedFromTile = true
            openCardIdRequest = request.cardId
            openCardNonce++
            if (pager.currentPage != 0) pager.scrollToPage(0)
        } else {
            openedFromTile = false
            cardOpen = false
            openCardIdRequest = null
            val target = launchPage(request.action, payState.startPage, payState.payScreenEnabled)
            if (pager.currentPage != target) pager.scrollToPage(target)
        }
        if (isSubsequentIntent) restartKey++
    }

    // Если экран оплаты выключили, корректируем текущий индекс пейджера.
    LaunchedEffect(pages.size) {
        if (pager.currentPage > pages.lastIndex) pager.scrollToPage(pages.lastIndex)
    }

    // «Назад» с других экранов возвращает на стартовый.
    val safeStart = payState.startPage.coerceIn(0, pages.lastIndex)
    BackHandler(enabled = pager.currentPage != safeStart && !cardOpen && !settingsSubOpen) {
        scope.launch { pager.animateScrollToPage(safeStart) }
    }

    // Раздельные таймеры для экрана оплаты и для экрана штрихкода.
    // Храним дедлайн по elapsedRealtime(), чтобы краткий уход в фон (например, всплытие Mir Pay при NFC-оплате)
    // не сбрасывал таймер заново на полный срок.
    val currentPage = pages.getOrElse(pager.settledPage) { WearPage.CARDS }
    val activeTotal = when {
        currentPage == WearPage.PAY -> payState.timerSeconds
        cardOpen && currentPage == WearPage.CARDS -> payState.barcodeTimerSeconds
        else -> 0
    }
    val timerSessionKey = remember(currentPage, cardOpen, activeTotal, restartKey) {
        if (activeTotal > 0 && (currentPage == WearPage.PAY || (cardOpen && currentPage == WearPage.CARDS))) {
            "${currentPage.name}:$cardOpen:$activeTotal:$restartKey"
        } else {
            null
        }
    }
    var lastTimerSessionKey by remember { mutableStateOf<String?>(null) }
    var timerDeadlineMs by remember { mutableLongStateOf(0L) }
    var total by remember { mutableIntStateOf(activeTotal.coerceAtLeast(1)) }
    var left by remember { mutableIntStateOf(activeTotal.coerceAtLeast(1)) }
    val timed = shouldRunTimer(resumed, currentPage, cardOpen, payState.barcodeTimerSeconds)
    val timedState by rememberUpdatedState(timed)

    LaunchedEffect(resumed, timerSessionKey) {
        if (timerSessionKey == null) {
            lastTimerSessionKey = null
            timerDeadlineMs = 0L
            return@LaunchedEffect
        }
        val onPay = currentPage == WearPage.PAY
        val freshSession = timerSessionKey != lastTimerSessionKey
        if (freshSession) {
            lastTimerSessionKey = timerSessionKey
            total = activeTotal.coerceAtLeast(1)
            timerDeadlineMs = SystemClock.elapsedRealtime() + total * 1000L
            left = total
        }
        if (!resumed) return@LaunchedEffect

        val vibrator = context.vibrator()
        val edges = payState.haptic && onPay
        val every = payState.everySecond && onPay
        val ms = payState.vibrationMs

        var currentLeft = remainingSeconds(timerDeadlineMs, SystemClock.elapsedRealtime()).coerceAtMost(total)
        left = currentLeft
        if (freshSession && currentLeft > 0 && shouldPulse(currentLeft, total, edges, every)) {
            vibrator?.pulse(ms)
        }

        while (currentLeft > 0) {
            val now = SystemClock.elapsedRealtime()
            val remMs = (timerDeadlineMs - now).coerceAtLeast(0L)
            if (remMs <= 0L) {
                currentLeft = 0
                left = 0
                break
            }
            val nextBoundaryMs = ((currentLeft - 1).coerceAtLeast(0)) * 1000L
            val sleepMs = (remMs - nextBoundaryMs).coerceIn(50L, 1000L)
            delay(sleepMs)
            currentLeft = remainingSeconds(timerDeadlineMs, SystemClock.elapsedRealtime()).coerceAtMost(total)
            left = currentLeft
            if (shouldPulse(currentLeft, total, edges, every)) {
                vibrator?.pulse(ms)
            }
        }

        if (onPay) {
            onTimerEnd()
        } else if (shouldCloseAppAfterBarcodeTimer(payState.barcodeTimerClosesApp, openedFromTile)) {
            onTimerEnd()
        } else {
            // На экране штрихкода по истечении таймера возвращаемся к списку карт.
            cardOpen = false
            openedFromTile = false
            openCardIdRequest = null
            closeCardNonce++
        }
    }

    // Пока идёт отсчёт оплаты или открыта карта со штрихкодом, экран не гаснет.
    val activity = LocalActivity.current
    val keepScreenOn = resumed && (currentPage == WearPage.PAY || (cardOpen && currentPage == WearPage.CARDS))
    DisposableEffect(activity, keepScreenOn) {
        if (keepScreenOn) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // Перезапуск таймера ТОЛЬКО при осознанном тапе (а не на Press перед горизонтальным свайпом и не при запуске кошелька).
    // На первой странице (CARDS без открытой карты) свайп от левого края закрывает приложение (для часов без кнопки «Назад»).
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .wearEdgeSwipeBack(enabled = pager.currentPage == 0 && !cardOpen) {
                activity?.finish()
            }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                val initialPass = androidx.compose.ui.input.pointer.PointerEventPass.Initial
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = initialPass)
                    val up = waitForUpOrCancellation(pass = initialPass)
                    if (up != null && timedState && SystemClock.elapsedRealtime() >= suppressTapRestartUntilMs) {
                        val moved = (up.position - down.position).getDistance()
                        if (moved < slop) restartKey++
                    }
                }
            },
    ) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = !cardOpen && !settingsSubOpen,
            key = { pages.getOrElse(it) { WearPage.SETTINGS }.name },
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            when (pages.getOrElse(pageIndex) { WearPage.CARDS }) {
                WearPage.CARDS -> WearHome(
                    active = currentPage == WearPage.CARDS,
                    resetSignal = request.nonce,
                    openCardId = openCardIdRequest,
                    openCardNonce = openCardNonce,
                    closeCardNonce = closeCardNonce,
                    onOpenCardConsumed = { openCardIdRequest = null },
                    onDetailChanged = { isOpen ->
                        if (cardOpen && !isOpen) openedFromTile = false
                        cardOpen = isOpen
                    },
                    onActivity = { if (timedState) restartKey++ },
                    barcodeSecondsLeft = if (cardOpen && payState.barcodeTimerSeconds > 0) left else null,
                )
                WearPage.PAY -> PayScreen(
                    state = payState,
                    left = left,
                    total = total,
                    active = currentPage == WearPage.PAY,
                    onRotaryPage = { step ->
                        scope.launch {
                            val target = (pager.currentPage + step).coerceIn(0, pages.lastIndex)
                            if (target != pager.currentPage) pager.animateScrollToPage(target)
                        }
                    },
                    onLaunchWallet = {
                        suppressTapRestartUntilMs = SystemClock.elapsedRealtime() + 800L
                    },
                )
                WearPage.SETTINGS -> PaySettingsScreen(
                    settings = pay,
                    version = version,
                    active = currentPage == WearPage.SETTINGS,
                    resetSignal = request.nonce,
                    onSubScreenChanged = { settingsSubOpen = it },
                )
            }
        }
        // Точки страниц подняты внутрь (bottom = 12.dp), чтобы не пересекать кольцо таймера (3..7.dp).
        if (!cardOpen) {
            PageDots(
                count = pages.size,
                current = pager.currentPage.coerceIn(0, pages.lastIndex),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            )
        }
    }
}

private data class WearUiSettings(
    val amoled: Boolean,
    val maximumBrightness: Boolean,
    val keepScreenOn: Boolean,
    val autoCloseSeconds: Int,
)

@Composable
private fun WearHome(
    active: Boolean,
    resetSignal: Int,
    openCardId: String?,
    openCardNonce: Int,
    closeCardNonce: Int,
    onOpenCardConsumed: () -> Unit,
    onDetailChanged: (Boolean) -> Unit,
    onActivity: () -> Unit,
    barcodeSecondsLeft: Int?,
) {
    val context = LocalContext.current
    val isRound = LocalConfiguration.current.isScreenRound
    val scope = rememberCoroutineScope()
    var cards by remember { mutableStateOf<List<Card>?>(null) }
    var settings by remember { mutableStateOf(WearUiSettings(amoled = true, maximumBrightness = true, keepScreenOn = true, autoCloseSeconds = 15)) }
    var selected by remember { mutableStateOf<Card?>(null) }
    var catalogSignal by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(resetSignal) {
        if (openCardId.isNullOrBlank()) selected = null
    }
    LaunchedEffect(closeCardNonce) {
        if (closeCardNonce > 0) selected = null
    }
    LaunchedEffect(openCardNonce, cards) {
        if (!openCardId.isNullOrBlank()) {
            val match = cards?.firstOrNull { it.id == openCardId }
            if (match != null) {
                selected = match
                onOpenCardConsumed()
            }
        }
    }
    LaunchedEffect(selected) { onDetailChanged(selected != null) }

    LaunchedEffect(catalogSignal) {
        val (loadedCards, loadedSettings) = withContext(Dispatchers.IO) {
            val prefs = WearCardStore.display(context)
            WearCardStore.load(context) to WearUiSettings(
                amoled = prefs.getBoolean("amoled", true),
                maximumBrightness = prefs.getBoolean("maximumBrightness", true),
                keepScreenOn = prefs.getBoolean("keepScreenOn", true),
                autoCloseSeconds = prefs.getInt("autoCloseSeconds", 15),
            )
        }
        cards = loadedCards
        settings = loadedSettings
        selected = selected?.let { current -> loadedCards.firstOrNull { it.id == current.id } }
    }

    // Дотягиваем и каталог, и обложку карты оплаты при активации экрана.
    LaunchedEffect(active) {
        if (active) withContext(Dispatchers.IO) {
            CatalogImporter.fetchExisting(context.applicationContext)
            PayCardImporter.fetchExisting(context.applicationContext)
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                catalogSignal++
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WearCardStore.ACTION_CARDS_UPDATED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val background = if (settings.amoled) Color.Black else Color(0xFF11131A)
    val loaded = cards
    val listState = rememberLazyListState()

    if (selected == null) {
        if (loaded == null) {
            Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
                BasicText(
                    stringResource(R.string.wear_loading),
                    style = TextStyle(color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp),
                )
            }
        } else if (loaded.isEmpty()) {
            Box(Modifier.fillMaxSize().background(background).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BasicText(
                        stringResource(R.string.wear_empty_cards),
                        style = TextStyle(color = Color.White.copy(alpha = 0.78f), textAlign = TextAlign.Center, fontSize = 13.sp),
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF176BFF))
                            .clickable(enabled = !refreshing) {
                                refreshing = true
                                scope.launch {
                                    withContext(Dispatchers.IO) { WatchSyncHelper.requestPhoneSync(context) }
                                    catalogSignal++
                                    refreshing = false
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        BasicText(
                            stringResource(if (refreshing) R.string.wear_searching else R.string.wear_refresh),
                            style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        } else {
            val haptics = LocalHapticFeedback.current
            val density = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
                val rowsHeight = (58.dp * loaded.size) + (4.dp * (loaded.size - 1).coerceAtLeast(0))
                val fits = rowsHeight < maxHeight * 0.74f
                val topPadding = if (fits) ((maxHeight - rowsHeight) / 2).coerceAtLeast(22.dp) else (maxHeight * 0.20f).coerceAtLeast(30.dp)
                val bottomPadding = if (fits) ((maxHeight - rowsHeight) / 2).coerceAtLeast(22.dp) else (maxHeight * 0.20f).coerceAtLeast(30.dp)
                val viewportPx = with(density) { maxHeight.toPx() }
                val horizontalPad = if (isRound) 16.dp else 8.dp
                val focus = remember { FocusRequester() }
                LaunchedEffect(active, loaded.size) {
                    if (active) repeat(10) {
                        if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
                        delay(50)
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize()
                        .onRotaryScrollEvent { event ->
                            val delta = rotaryDelta(event.verticalScrollPixels, event.horizontalScrollPixels)
                            if (delta != 0f) {
                                onActivity()
                                listState.dispatchRawDelta(delta)
                                true
                            } else false
                        }
                        .focusRequester(focus).focusable(),
                    state = listState,
                    contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = topPadding, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(items = loaded, key = { it.id }) { card ->
                        WearCardRow(
                            card = card,
                            modifier = Modifier.wearRoundEdge(listState, card.id, viewportPx, isRound),
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            selected = card
                        }
                    }
                }
                WearEdgeVignette()
                WearTimeText()
                WearScrollIndicator(listState)
            }
        }
    } else {
        WearCardDetail(
            card = selected!!,
            settings = settings,
            secondsLeft = barcodeSecondsLeft,
            onClose = {
                selected = null
                onOpenCardConsumed()
            },
        )
    }
}

/**
 * Свайп вправо от левого края экрана («Назад» на часах без аппаратной кнопки, например Pixel Watch),
 * не мешающий прокрутке списков и горизонтальному пейджеру между страницами.
 */
internal fun Modifier.wearEdgeSwipeBack(enabled: Boolean, onBack: () -> Unit): Modifier {
    if (!enabled) return this
    return this.pointerInput(onBack) {
        val edgePx = 28.dp.toPx()
        val minDragPx = 44.dp.toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.x > edgePx) return@awaitEachGesture
            var capturing = false
            var triggered = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!capturing && (abs(dy) > slop * 1.5f && abs(dy) > dx)) break
                if (!capturing && dx > slop && dx > abs(dy) * 1.35f) {
                    capturing = true
                }
                if (capturing) {
                    change.consume()
                }
                if (!triggered && dx >= minDragPx && dx > abs(dy) * 1.35f) {
                    triggered = true
                    onBack()
                }
                if (!change.pressed) break
            }
        }
    }
}

/**
 * Закрытие открытого штрихкода горизонтальным свайпом в обе стороны (← и →) из любой точки экрана карты,
 * без необходимости целиться в узкую кромку под безелем и без закрытия по одиночному тапу.
 */
internal fun Modifier.wearHorizontalSwipeDismiss(enabled: Boolean = true, onDismiss: () -> Unit): Modifier {
    if (!enabled) return this
    return this.pointerInput(onDismiss) {
        val minDragPx = 48.dp.toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var capturing = false
            var triggered = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!capturing && abs(dy) > slop * 1.5f && abs(dy) > abs(dx)) break
                if (!capturing && abs(dx) > slop && abs(dx) > abs(dy) * 1.35f) {
                    capturing = true
                }
                if (capturing) {
                    change.consume()
                }
                if (!triggered && shouldDismissByHorizontalSwipe(dx, dy, minDragPx)) {
                    triggered = true
                    onDismiss()
                }
                if (!change.pressed) break
            }
        }
    }
}

/** Плавное масштабирование и прозрачность у краёв круглого безеля (читается только в draw-фазе!). */
internal fun Modifier.wearRoundEdge(
    listState: LazyListState,
    itemKey: Any,
    viewportPx: Float,
    isRound: Boolean,
): Modifier {
    if (!isRound || viewportPx <= 0f) return this
    return this.graphicsLayer {
        val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey } ?: return@graphicsLayer
        val center = viewportPx / 2f
        val itemCenter = info.offset + info.size / 2f
        val dist = abs(itemCenter - center) / center // 0 в центре, ~1 у края
        val t = ((dist - 0.50f) / 0.55f).coerceIn(0f, 1f)
        val scale = 1f - 0.16f * t * t
        scaleX = scale
        scaleY = scale
        alpha = 1f - 0.42f * t
    }
}

/** Лёгкая тёмная виньетка сверху и снизу — строки мягко уходят под время и точки страниц. */
@Composable
internal fun WearEdgeVignette() {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(34.dp).background(
                Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 0f))),
            ),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp).background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0f), Color.Black)),
            ),
        )
    }
}

/** Компактные системные часы сверху экрана (обновляются раз в 30 сек). */
@Composable
internal fun WearTimeText() {
    val timeText by produceState("") {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            value = fmt.format(Date())
            delay(30_000L)
        }
    }
    if (timeText.isNotEmpty()) {
        Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.TopCenter) {
            BasicText(
                timeText,
                style = TextStyle(color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp, fontWeight = FontWeight.Medium),
            )
        }
    }
}

/** Индикатор прокрутки: читает layoutInfo строго внутри Canvas (0 лишних рекомпозиций!). */
@Composable
internal fun WearScrollIndicator(listState: LazyListState) {
    val isRound = LocalConfiguration.current.isScreenRound
    Canvas(Modifier.fillMaxSize().padding(3.dp)) {
        val layoutInfo = listState.layoutInfo
        val totalItems = layoutInfo.totalItemsCount
        val visibleItems = layoutInfo.visibleItemsInfo
        if (totalItems <= 0 || visibleItems.isEmpty()) return@Canvas
        val visibleCount = visibleItems.size
        if (totalItems <= visibleCount && !listState.canScrollForward && !listState.canScrollBackward) return@Canvas
        val maxIndex = (totalItems - visibleCount).coerceAtLeast(1)
        val first = listState.firstVisibleItemIndex
        val firstHeight = visibleItems.first().size.coerceAtLeast(1)
        val fraction = ((first + listState.firstVisibleItemScrollOffset.toFloat() / firstHeight) / maxIndex).coerceIn(0f, 1f)
        val stroke = 2.5.dp.toPx()
        if (isRound) {
            val diameter = minOf(size.width, size.height) - stroke
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            val trackSweep = 48f
            val startAngle = -trackSweep / 2f
            val thumbSweep = (trackSweep * visibleCount / totalItems.toFloat()).coerceIn(10f, trackSweep * 0.7f)
            val thumbStart = startAngle + (trackSweep - thumbSweep) * fraction
            drawArc(
                Color.White.copy(alpha = 0.22f), startAngle, trackSweep, false, topLeft, Size(diameter, diameter),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            drawArc(
                Color.White.copy(alpha = 0.88f), thumbStart, thumbSweep, false, topLeft, Size(diameter, diameter),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        } else {
            val trackH = size.height * 0.36f
            val top = (size.height - trackH) / 2f
            val x = size.width - stroke
            val thumbH = (trackH * visibleCount / totalItems.toFloat()).coerceIn(12.dp.toPx(), trackH * 0.7f)
            val thumbTop = top + (trackH - thumbH) * fraction
            drawRoundRect(
                Color.White.copy(alpha = 0.22f), Offset(x - stroke / 2, top), Size(stroke, trackH),
                CornerRadius(stroke / 2),
            )
            drawRoundRect(
                Color.White.copy(alpha = 0.88f), Offset(x - stroke / 2, thumbTop), Size(stroke, thumbH),
                CornerRadius(stroke / 2),
            )
        }
    }
}

@Composable
private fun WearCardRow(card: Card, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val thumb by produceState<CachedWearThumb?>(null, card.frontImagePath, card.updatedAt) {
        val path = card.frontImagePath
        value = if (path == null) null else withContext(Dispatchers.IO) { WearThumbCache.load(path, card.updatedAt) }
    }
    val image = thumb?.bitmap
    val colors = remember(card.name, card.colorArgb, thumb) {
        val gradient = WearCardVisuals.resolveGradient(card, cachedPhotoGradient = thumb?.photoGradient)
        listOf(Color(gradient.startArgb), Color(gradient.endArgb))
    }
    Row(
        modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(colors)).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (image != null) {
            Image(
                image.asImageBitmap(), stringResource(R.string.wear_card_image_desc, card.name),
                Modifier.size(width = 44.dp, height = 28.dp).clip(RoundedCornerShape(7.dp))
                    .border(1.2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(7.dp)),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) { CodeGlyph(square = card.barcodeFormat.isSquare()) }
        }
        BasicText(
            card.name, Modifier.padding(start = 9.dp).weight(1f),
            style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (card.favorite) {
            BasicText(
                "★",
                Modifier.padding(start = 4.dp),
                style = TextStyle(color = Color(0xFFFFD24A), fontSize = 13.sp),
            )
        }
    }
}

@Composable
private fun WearCardDetail(
    card: Card,
    settings: WearUiSettings,
    secondsLeft: Int?,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    WearDisplayPolicy(settings)
    val square = card.barcodeFormat.isSquare()
    val aspect = BarcodeBitmapRenderer.recommendedAspectRatio(card.barcodeFormat)

    // Закрытие: кнопка «Назад», горизонтальный свайп влево/вправо из любой точки или двойной тап (не одиночный случайный тап!).
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.White)
            .wearHorizontalSwipeDismiss(onDismiss = onClose)
            .combinedClickable(
                onClick = {},
                onDoubleClick = onClose,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val screen = if (maxWidth < maxHeight) maxWidth else maxHeight
        val density = LocalDensity.current
        // Безопасные размеры внутри вписанного круга с полями (quiet zone), расширенные для плотных 1D/PDF417-кодов.
        val denseLinear = !square && (card.barcodeValue.length > 16 || card.barcodeFormat == ru.cardly.core.model.BarcodeFormat.PDF_417)
        val codeWidth = screen * (when {
            square -> 0.58f
            denseLinear -> 0.84f
            else -> 0.76f
        })
        val codeHeight = if (square) codeWidth else (codeWidth / aspect)
        val widthPx = with(density) { codeWidth.roundToPx().coerceAtLeast(1) }
        val heightPx = with(density) { codeHeight.roundToPx().coerceAtLeast(1) }

        val rendered by key(card.barcodeValue, card.barcodeFormat, widthPx, heightPx) {
            produceState<Result<Bitmap>?>(null) {
                value = withContext(Dispatchers.Default) {
                    runCatching {
                        BarcodeBitmapRenderer.render(
                            value = card.barcodeValue,
                            format = card.barcodeFormat,
                            width = widthPx,
                            height = heightPx,
                            margin = 2,
                        )
                    }
                }
            }
        }
        val bitmap = rendered?.getOrNull()

        if (bitmap == null) {
            if (rendered != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    card.cardNumber.ifBlank { card.barcodeValue }, Modifier.widthIn(max = screen * 0.68f),
                    style = TextStyle(color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    stringResource(R.string.wear_open_on_phone), Modifier.widthIn(max = screen * 0.66f).padding(top = 5.dp),
                    style = TextStyle(color = Color.DarkGray, fontSize = 12.sp, textAlign = TextAlign.Center),
                )
            }
        } else {
            // Строго симметричная компоновка: штрихкод визуально отцентрирован в круге.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize().padding(vertical = 24.dp),
            ) {
                val thumb by produceState<CachedWearThumb?>(null, card.frontImagePath, card.updatedAt) {
                    val path = card.frontImagePath
                    value = if (path == null) null else withContext(Dispatchers.IO) { WearThumbCache.load(path, card.updatedAt) }
                }
                if (!square && !denseLinear && screen >= 210.dp && thumb != null) {
                    Image(
                        thumb!!.bitmap.asImageBitmap(), stringResource(R.string.wear_card_desc, card.name),
                        Modifier.padding(bottom = 2.dp).size(width = 36.dp, height = 22.dp).clip(RoundedCornerShape(5.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
                BasicText(
                    card.name,
                    Modifier.widthIn(max = screen * 0.64f).padding(bottom = 4.dp),
                    style = TextStyle(color = Color.Black, fontSize = if (square) 13.sp else 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Image(
                    bitmap.asImageBitmap(), stringResource(R.string.wear_card_code_desc, card.name),
                    Modifier.size(width = codeWidth, height = codeHeight),
                    contentScale = ContentScale.Fit,
                    filterQuality = if (bitmap.width > widthPx || bitmap.height > heightPx) FilterQuality.Low else FilterQuality.None,
                )
                if (!square) {
                    BasicText(
                        card.cardNumber.ifBlank { card.barcodeValue },
                        Modifier.widthIn(max = screen * 0.64f).padding(top = 4.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    )
                }
            }
        }

        // Таймер штрихкода показывается только если он включён.
        if (secondsLeft != null) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) {
                Counter(secondsLeft, color = Color(0xFF777777), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun WearDisplayPolicy(settings: WearUiSettings) {
    val activity = LocalActivity.current
    DisposableEffect(activity, settings) {
        if (activity == null) return@DisposableEffect onDispose { }
        val window = activity.window
        val previous = window.attributes.screenBrightness
        if (settings.maximumBrightness) window.attributes = window.attributes.apply { screenBrightness = 1f }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = previous } }
    }
}

@Composable
private fun CodeGlyph(square: Boolean) {
    Canvas(Modifier.size(19.dp)) {
        val white = Color.White
        if (square) {
            val cell = size.minDimension / 7f
            listOf(Offset(0f, 0f), Offset(4f * cell, 0f), Offset(0f, 4f * cell)).forEach { o ->
                drawRect(white, o, Size(3f * cell, 3f * cell), style = Stroke(width = cell * 0.9f))
            }
            drawRect(white, Offset(4.6f * cell, 4.6f * cell), Size(cell * 1.4f, cell * 1.4f))
        } else {
            val widths = listOf(2f, 1f, 3f, 1f, 2f, 1f, 1f, 3f, 1f, 2f)
            val unit = size.width / (widths.sum() + widths.size - 1)
            var x = 0f
            widths.forEach { w ->
                drawRect(white, Offset(x, 0f), Size(w * unit, size.height))
                x += (w + 1f) * unit
            }
        }
    }
}
