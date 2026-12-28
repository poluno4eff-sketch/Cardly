package ru.cardly.wear

/*
 * Экран оплаты Cardly на часах.
 * Идея, настройки и дизайны карт — из проекта Mir Pay Wallet (https://github.com/the-dise/Mir-Pay-Wallet,
 * автор the-dise, GPL-3.0). Пока идёт отсчёт, экран не гаснет — платёжное приложение успевает провести оплату по NFC.
 */

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Дизайны карт оплаты ----------

enum class PayCard(@param:DrawableRes val image: Int, @param:StringRes val titleRes: Int, val color: Long) {
    SECRET_GARDEN(R.drawable.pay_card_secret_garden, R.string.wear_card_secret_garden, 0xFF0F9F5A),
    SWISS_PLUM(R.drawable.pay_card_swiss_plum, R.string.wear_card_swiss_plum, 0xFF594FB2),
    LIGHT_CORAL(R.drawable.pay_card_light_coral, R.string.wear_card_light_coral, 0xFFF08080),
    SPICED_NECTARINE(R.drawable.pay_card_spiced_nectarine, R.string.wear_card_spiced_nectarine, 0xFFFFB872),
    STARGATE_SHIMMER(R.drawable.pay_card_stargate_shimmer, R.string.wear_card_stargate_shimmer, 0xFF6F7DFF),
    VEGA_VIOLET(R.drawable.pay_card_vega_violet, R.string.wear_card_vega_violet, 0xFF8F5BD6),
    WANDERLUST(R.drawable.pay_card_wounder_list, R.string.wear_card_wanderlust, 0xFF3E7BD9),
    /** Своя картинка, присланная с телефона (фото своей карты). */
    CUSTOM(R.drawable.pay_card_secret_garden, R.string.wear_card_custom, 0xFF3D4A66),
}

/** Своя картинка карты оплаты, присланная с телефона (с кешем в памяти). */
object CustomPayCard {
    const val ACTION_UPDATED = "ru.cardly.wear.PAY_CARD_UPDATED"
    @Volatile private var cachedBitmap: Bitmap? = null
    @Volatile private var cachedStamp: Long = -1L

    fun file(context: Context) = File(context.filesDir, "pay_card_custom.jpg")
    fun exists(context: Context) = file(context).let { it.isFile && it.length() > 0 }

    fun clearCache() {
        cachedBitmap = null
        cachedStamp = -1L
    }

    fun load(context: Context): Bitmap? {
        val target = file(context)
        if (!target.isFile || target.length() <= 0L) {
            clearCache()
            return null
        }
        val stamp = target.lastModified()
        cachedBitmap?.let { if (!it.isRecycled && cachedStamp == stamp) return it }
        val decoded = runCatching { BitmapFactory.decodeFile(target.absolutePath) }.getOrNull()
        cachedBitmap = decoded
        cachedStamp = stamp
        return decoded
    }
}

/** Картинка выбранной карты: своя (если есть) или встроенный дизайн. */
@Composable
private fun PayCardImage(card: PayCard, modifier: Modifier, revision: Int = 0) {
    val context = LocalContext.current
    val custom by produceState<Bitmap?>(null, card, revision) {
        value = if (card == PayCard.CUSTOM) withContext(Dispatchers.IO) { CustomPayCard.load(context) } else null
    }
    val cardDesc = stringResource(card.titleRes)
    if (custom != null) Image(
        custom!!.asImageBitmap(), cardDesc, modifier, contentScale = ContentScale.Crop,
    ) else Image(
        painterResource(if (card == PayCard.CUSTOM) PayCard.SECRET_GARDEN.image else card.image),
        cardDesc, modifier, contentScale = ContentScale.Crop,
    )
}

/** Силы вибрации — длительность импульса в миллисекундах. */
val VIBRATION_LEVELS = listOf(
    25 to R.string.wear_vib_25, 50 to R.string.wear_vib_50, 75 to R.string.wear_vib_75, 100 to R.string.wear_vib_100,
    150 to R.string.wear_vib_150, 200 to R.string.wear_vib_200, 300 to R.string.wear_vib_300,
)
val TIMER_PRESETS = listOf(10, 15, 20, 30, 45, 60, 90)
/** Таймер штрихкода дисконтной карты (0 — Выкл, карта остаётся открытой вручную). */
val BARCODE_TIMER_PRESETS = listOf(10, 15, 20, 30, 45, 60, 0)

data class PaymentAppOption(
    val packageName: String,
    val label: String,
)

data class PaySettingsState(
    val payScreenEnabled: Boolean = true,
    val timerSeconds: Int = 15,
    val barcodeTimerSeconds: Int = 15,
    val barcodeTimerClosesApp: Boolean = false,
    val card: PayCard = PayCard.SECRET_GARDEN,
    val haptic: Boolean = true,
    val everySecond: Boolean = false,
    val vibrationMs: Int = 75,
    val ring: Boolean = true,
    val startOnCards: Boolean = false,
    val interceptSamsungWallet: Boolean = false,
    val payTapAppPackage: String = "",
) {
    /** Индекс стартовой страницы в текущем наборе страниц. */
    val startPage: Int get() = if (!payScreenEnabled || startOnCards) 0 else 1
}

/** Реактивные настройки часов (хранятся прямо на часах). */
class PaySettings(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("pay_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(readState())
    val state: StateFlow<PaySettingsState> = _state.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _state.value = readState()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun release() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun readState() = PaySettingsState(
        payScreenEnabled = prefs.getBoolean("payScreenEnabled", true),
        timerSeconds = prefs.getInt("timer", 15).coerceIn(10, 90),
        barcodeTimerSeconds = if (prefs.contains("barcodeTimer")) {
            prefs.getInt("barcodeTimer", 15)
        } else {
            prefs.getInt("timer", 15)
        },
        barcodeTimerClosesApp = prefs.getBoolean("barcodeTimerClosesApp", false),
        card = runCatching {
            PayCard.valueOf(prefs.getString("card", PayCard.SECRET_GARDEN.name).orEmpty())
        }.getOrDefault(PayCard.SECRET_GARDEN),
        haptic = prefs.getBoolean("haptic", true),
        everySecond = prefs.getBoolean("everySecond", false),
        vibrationMs = prefs.getInt("vibrationMs", 75),
        ring = prefs.getBoolean("ring", true),
        startOnCards = prefs.getBoolean("startOnCards", false),
        interceptSamsungWallet = prefs.getBoolean("interceptSamsungWallet", false),
        payTapAppPackage = prefs.getString("payTapAppPackage", "").orEmpty(),
    )

    private fun update(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _state.value = readState()
    }

    var payScreenEnabled: Boolean
        get() = _state.value.payScreenEnabled
        set(value) {
            update { putBoolean("payScreenEnabled", value) }
            runCatching { TileService.getUpdater(appContext).requestUpdate(CardlyTileService::class.java) }
        }

    var timerSeconds: Int
        get() = _state.value.timerSeconds
        set(value) = update { putInt("timer", value) }

    var barcodeTimerSeconds: Int
        get() = _state.value.barcodeTimerSeconds
        set(value) = update { putInt("barcodeTimer", value) }

    var barcodeTimerClosesApp: Boolean
        get() = _state.value.barcodeTimerClosesApp
        set(value) = update { putBoolean("barcodeTimerClosesApp", value) }

    var card: PayCard
        get() = _state.value.card
        set(value) {
            update { putString("card", value.name) }
            runCatching { TileService.getUpdater(appContext).requestUpdate(CardlyTileService::class.java) }
        }

    var haptic: Boolean
        get() = _state.value.haptic
        set(value) = update { putBoolean("haptic", value) }

    var everySecond: Boolean
        get() = _state.value.everySecond
        set(value) = update { putBoolean("everySecond", value) }

    var vibrationMs: Int
        get() = _state.value.vibrationMs
        set(value) = update { putInt("vibrationMs", value) }

    var ring: Boolean
        get() = _state.value.ring
        set(value) = update { putBoolean("ring", value) }

    /** Стартовый экран: true — скидочные карты, false — оплата. */
    var startOnCards: Boolean
        get() = _state.value.startOnCards
        set(value) = update { putBoolean("startOnCards", value) }

    var interceptSamsungWallet: Boolean
        get() = _state.value.interceptSamsungWallet
        set(value) = update { putBoolean("interceptSamsungWallet", value) }

    var payTapAppPackage: String
        get() = _state.value.payTapAppPackage
        set(value) = update { putString("payTapAppPackage", value) }

    /** Номер страницы стартового экрана в WearRoot. */
    val startPage: Int get() = _state.value.startPage
}

internal fun Context.vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
    (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
} else {
    @Suppress("DEPRECATION")
    getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
}

internal fun Vibrator.pulse(ms: Int) = runCatching {
    vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
}

internal fun isPayAccessibilityEnabled(context: Context): Boolean = runCatching {
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
    val expected = ComponentName(context, PayAccessibilityService::class.java)
    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
        info.resolveInfo?.serviceInfo?.let { si ->
            si.packageName == expected.packageName && si.name == expected.className
        } == true
    }
}.getOrDefault(false)

private fun isNfcEnabled(context: Context): Boolean? = runCatching {
    val adapter = NfcAdapter.getDefaultAdapter(context) ?: return@runCatching null
    adapter.isEnabled
}.getOrNull()

private const val ACTION_HCE_SERVICE = "android.nfc.cardemulation.action.HOST_APDU_SERVICE"
private val KNOWN_WALLET_PACKAGES = listOf(
    "ru.nspk.mirpay",
    WALLET_PACKAGE,
    SAMSUNG_WALLET_PACKAGE,
)
private val EXCLUDED_WALLET_PACKAGES = setOf(
    "com.google.android.gms",
    "com.google.android.gsf",
    "com.android.nfc",
    "com.android.systemui",
)

/** Находит установленные на часах NFC-кошельки (через HCE-сервисы и известные пакеты). */
internal fun installedPaymentApps(context: Context): List<PaymentAppOption> = runCatching {
    val pm = context.packageManager
    val candidates = LinkedHashSet<String>()
    val services = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentServices(Intent(ACTION_HCE_SERVICE), PackageManager.ResolveInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentServices(Intent(ACTION_HCE_SERVICE), 0)
    }
    services.forEach { info ->
        val pkg = info.serviceInfo?.packageName
        if (!pkg.isNullOrBlank()) candidates.add(pkg)
    }
    candidates.addAll(KNOWN_WALLET_PACKAGES)
    candidates.remove(context.packageName)
    candidates.removeAll(EXCLUDED_WALLET_PACKAGES)

    candidates.mapNotNull { pkg ->
        val launcherIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(pkg)
        val activities = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }
        if (activities.isEmpty()) return@mapNotNull null
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
        }.getOrNull() ?: return@mapNotNull null
        val label = pm.getApplicationLabel(appInfo).toString().trim().ifEmpty { pkg }
        PaymentAppOption(packageName = pkg, label = label)
    }.sortedBy { it.label.lowercase(Locale.getDefault()) }
}.getOrDefault(emptyList())

internal fun resolvePaymentAppLabel(context: Context, packageName: String): String? {
    if (packageName.isBlank()) return null
    return runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(packageName, 0)
        }
        pm.getApplicationLabel(info).toString().trim().ifEmpty { packageName }
    }.getOrNull()
}

internal fun launchPaymentApp(context: Context, packageName: String): Boolean {
    if (packageName.isBlank()) return false
    return runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        PayAccessibilityService.suppressInterceptFor(5_000L)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

internal fun rotaryPageStep(accumulatedDelta: Float, threshold: Float = 20f): Int = when {
    accumulatedDelta <= -threshold -> -1
    accumulatedDelta >= threshold -> 1
    else -> 0
}

// ---------- Экран оплаты ----------

/**
 * Карта и обратный отсчёт. Сам таймер общий и живёт в WearRoot:
 * сюда приходит только остаток [left] из [total] секунд.
 */
@Composable
fun PayScreen(
    state: PaySettingsState,
    left: Int,
    total: Int,
    active: Boolean = true,
    onRotaryPage: (Int) -> Unit = {},
    onLaunchWallet: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isRound = LocalConfiguration.current.isScreenRound
    var revision by remember { mutableIntStateOf(0) }
    var nfcEnabled by remember { mutableStateOf(isNfcEnabled(context)) }
    val focus = remember { FocusRequester() }
    var rotaryAccum by remember { mutableStateOf(0f) }
    var lastRotarySwitchMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(active) {
        rotaryAccum = 0f
        if (active) repeat(10) {
            if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(50)
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { revision++ }
        }
        val filter = IntentFilter(CustomPayCard.ACTION_UPDATED)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) nfcEnabled = isNfcEnabled(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val card = state.card
    val targetFraction = (left.toFloat() / total.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val smoothFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = if (left == total) 180 else 950, easing = LinearEasing),
        label = "payRing",
    )

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(card.color), Color.Black)))
            .onRotaryScrollEvent { event ->
                val delta = rotaryDelta(event.verticalScrollPixels, event.horizontalScrollPixels)
                if (delta == 0f) return@onRotaryScrollEvent false
                val now = SystemClock.elapsedRealtime()
                if (now - lastRotarySwitchMs < 350L) return@onRotaryScrollEvent true
                rotaryAccum = if ((rotaryAccum > 0f && delta < 0f) || (rotaryAccum < 0f && delta > 0f)) {
                    delta
                } else {
                    rotaryAccum + delta
                }
                val step = rotaryPageStep(rotaryAccum)
                if (step != 0) {
                    rotaryAccum = 0f
                    lastRotarySwitchMs = now
                    onRotaryPage(step)
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        val size = if (maxWidth < maxHeight) maxWidth else maxHeight
        // Кольцо оставшегося времени (на квадратном экране — рамка со скруглёнными углами).
        if (state.ring) Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2f
            val drawSize = Size(this.size.width - stroke, this.size.height - stroke)
            if (isRound) {
                val diameter = minOf(this.size.width, this.size.height) - stroke
                val topLeft = Offset((this.size.width - diameter) / 2f, (this.size.height - diameter) / 2f)
                drawArc(Color.White.copy(alpha = 0.15f), 0f, 360f, false, topLeft, Size(diameter, diameter), style = Stroke(stroke))
                drawArc(
                    Color.White, -90f, 360f * smoothFraction, false, topLeft, Size(diameter, diameter),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            } else {
                val radius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
                drawRoundRect(
                    Color.White.copy(alpha = 0.15f), Offset(inset, inset), drawSize, radius, style = Stroke(stroke),
                )
                drawLine(
                    Color.White,
                    start = Offset(inset, inset),
                    end = Offset(inset + drawSize.width * smoothFraction, inset),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = size * 0.11f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_pay_wallet), null, Modifier.size(16.dp))
                BasicText(" ${stringResource(R.string.wear_pay_title)}", style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
            }
            if (nfcEnabled == false) {
                BasicText(
                    stringResource(R.string.wear_nfc_off),
                    Modifier.padding(top = 3.dp).clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF4A2B00).copy(alpha = 0.9f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = TextStyle(color = Color(0xFFFFB84D), fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                )
            }
        }
        val canTapWallet = state.payTapAppPackage.isNotBlank()
        PayCardImage(
            card, revision = revision,
            modifier = Modifier.align(Alignment.Center).width(size * 0.72f).aspectRatio(512f / 323f)
                .shadow(16.dp, RoundedCornerShape(8.dp), clip = true, spotColor = Color.Black)
                .then(
                    if (canTapWallet) Modifier.clickable {
                        onLaunchWallet()
                        launchPaymentApp(context, state.payTapAppPackage)
                    } else Modifier,
                ),
        )
        // Поднято выше PageDots (которые сидят в bottom = 12.dp), чтобы точки никогда не перекрывали кольцо.
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = size * 0.115f)) { Counter(left) }
    }
}

/** Двузначный счётчик с анимацией смены цифр. */
@Composable
fun Counter(value: Int, color: Color = Color.White, fontSize: androidx.compose.ui.unit.TextUnit = 22.sp) {
    val text = String.format(Locale.ROOT, "%02d", value.coerceIn(0, 99))
    Row {
        text.forEachIndexed { index, char ->
            AnimatedContent(
                targetState = char,
                transitionSpec = { (slideInVertically { it } + fadeIn()).togetherWith(slideOutVertically { -it } + fadeOut()) },
                label = "digit$index",
            ) { digit ->
                BasicText(digit.toString(), style = TextStyle(color = color, fontSize = fontSize, fontWeight = FontWeight.Bold))
            }
        }
    }
}

// ---------- Настройки часов ----------

@Composable
fun PaySettingsScreen(
    settings: PaySettings,
    version: String,
    active: Boolean,
    resetSignal: Int = 0,
    onSubScreenChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isRound = LocalConfiguration.current.isScreenRound
    val state by settings.state.collectAsState()
    val scope = rememberCoroutineScope()

    var cardRevision by remember { mutableIntStateOf(0) }
    var customExists by remember { mutableStateOf(false) }
    var accessibilityEnabled by remember { mutableStateOf(false) }
    var phoneStatus by remember { mutableStateOf<WatchSyncHelper.PhoneStatus?>(null) }
    var lastSyncMs by remember { mutableLongStateOf(0L) }
    var cardsCount by remember { mutableIntStateOf(0) }
    var syncing by remember { mutableStateOf(false) }
    var syncNoteRes by remember { mutableStateOf<Int?>(null) }

    var choosingCard by remember { mutableStateOf(false) }
    var choosingPayApp by remember { mutableStateOf(false) }
    var paymentApps by remember { mutableStateOf<List<PaymentAppOption>>(emptyList()) }
    var payAppLabel by remember { mutableStateOf<String?>(null) }
    var showAbout by remember { mutableStateOf(false) }
    LaunchedEffect(choosingCard, choosingPayApp, showAbout) {
        onSubScreenChanged(choosingCard || choosingPayApp || showAbout)
    }
    DisposableEffect(Unit) { onDispose { onSubScreenChanged(false) } }

    // Отдельные LazyListState для главного списка, выбора карты, кошелька и «О приложении».
    val mainListState = rememberLazyListState()
    val pickerListState = rememberLazyListState()
    val payAppListState = rememberLazyListState()
    val aboutListState = rememberLazyListState()
    val activeListState = when {
        showAbout -> aboutListState
        choosingCard -> pickerListState
        choosingPayApp -> payAppListState
        else -> mainListState
    }

    suspend fun refreshStatus() {
        val loadedCustom = withContext(Dispatchers.IO) { CustomPayCard.exists(context) }
        val loadedAcc = isPayAccessibilityEnabled(context)
        val loadedCount = withContext(Dispatchers.IO) { WearCardStore.load(context).size }
        val loadedSync = withContext(Dispatchers.IO) { WearCardStore.lastSyncedAt(context) }
        val loadedPhone = withContext(Dispatchers.IO) { WatchSyncHelper.phoneStatus(context) }
        val loadedApps = withContext(Dispatchers.IO) { installedPaymentApps(context) }
        val resolvedLabel = withContext(Dispatchers.IO) { resolvePaymentAppLabel(context, state.payTapAppPackage) }
        customExists = loadedCustom
        accessibilityEnabled = loadedAcc
        cardsCount = loadedCount
        lastSyncMs = loadedSync
        phoneStatus = loadedPhone
        paymentApps = loadedApps
        payAppLabel = resolvedLabel
    }

    LaunchedEffect(state.payTapAppPackage) {
        payAppLabel = withContext(Dispatchers.IO) { resolvePaymentAppLabel(context, state.payTapAppPackage) }
    }

    LaunchedEffect(active, cardRevision) {
        if (active) refreshStatus()
    }
    DisposableEffect(context) {
        val payReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { cardRevision++ }
        }
        val cardsReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                scope.launch { refreshStatus() }
            }
        }
        ContextCompat.registerReceiver(context, payReceiver, IntentFilter(CustomPayCard.ACTION_UPDATED), ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(context, cardsReceiver, IntentFilter(WearCardStore.ACTION_CARDS_UPDATED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            runCatching { context.unregisterReceiver(payReceiver) }
            runCatching { context.unregisterReceiver(cardsReceiver) }
        }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityEnabled = isPayAccessibilityEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = active && (showAbout || choosingCard || choosingPayApp)) {
        showAbout = false
        choosingCard = false
        choosingPayApp = false
    }
    LaunchedEffect(active) { if (!active) { showAbout = false; choosingCard = false; choosingPayApp = false } }
    LaunchedEffect(resetSignal) { showAbout = false; choosingCard = false; choosingPayApp = false }

    val focus = remember { FocusRequester() }
    val locale = LocalLocale.current.platformLocale
    val syncSubtitle = when {
        syncing -> stringResource(R.string.wear_sync_requesting)
        syncNoteRes != null -> stringResource(syncNoteRes!!)
        else -> {
            val link = when (phoneStatus?.connected) {
                true -> stringResource(R.string.wear_phone_nearby)
                false -> stringResource(R.string.wear_phone_offline)
                null -> stringResource(R.string.wear_phone_checking)
            }
            val whenText = if (lastSyncMs > 0L) {
                SimpleDateFormat("dd.MM HH:mm", locale).format(Date(lastSyncMs))
            } else stringResource(R.string.wear_sync_never)
            stringResource(R.string.wear_sync_summary, link, cardsCount, whenText)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black)
            .wearEdgeSwipeBack(enabled = active && (showAbout || choosingCard || choosingPayApp)) {
                showAbout = false
                choosingCard = false
                choosingPayApp = false
            },
    ) {
        LaunchedEffect(choosingCard, choosingPayApp, showAbout, active) {
            if (active) repeat(10) {
                if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
                delay(50)
            }
        }
        val vertical = (maxHeight * 0.19f).coerceAtLeast(24.dp)
        val horizontal = if (isRound) 18.dp else 10.dp
        val viewportPx = with(androidx.compose.ui.platform.LocalDensity.current) { maxHeight.toPx() }
        LazyColumn(
            Modifier.fillMaxSize()
                .onRotaryScrollEvent { event ->
                    val delta = rotaryDelta(event.verticalScrollPixels, event.horizontalScrollPixels)
                    if (delta != 0f) {
                        activeListState.dispatchRawDelta(delta)
                        true
                    } else false
                }
                .focusRequester(focus).focusable(),
            state = activeListState,
            contentPadding = PaddingValues(start = horizontal, end = horizontal, top = vertical, bottom = vertical),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showAbout) {
                item(key = "about_hdr") { Header("Cardly $version") }
                item(key = "about_body") {
                    BasicText(
                        stringResource(R.string.wear_about_body),
                        Modifier.padding(horizontal = 8.dp).clickable { showAbout = false },
                        style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, textAlign = TextAlign.Center),
                    )
                }
            } else if (choosingPayApp) {
                item(key = "pay_app_hdr") { Header(stringResource(R.string.wear_pay_tap_app)) }
                item(key = "pay_app_off") {
                    Row(
                        Modifier.fillMaxWidth()
                            .wearRoundEdge(payAppListState, "pay_app_off", viewportPx, isRound)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (state.payTapAppPackage.isBlank()) Color(0xFF2A3350) else Color(0xFF1C1C20))
                            .clickable { settings.payTapAppPackage = ""; choosingPayApp = false }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            stringResource(R.string.wear_pay_tap_app_off),
                            style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
                if (paymentApps.isEmpty()) {
                    item(key = "pay_app_empty") {
                        BasicText(
                            stringResource(R.string.wear_pay_tap_app_empty),
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = TextStyle(color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, textAlign = TextAlign.Center),
                        )
                    }
                } else {
                    items(paymentApps, key = { it.packageName }) { option ->
                        val selected = option.packageName == state.payTapAppPackage
                        Row(
                            Modifier.fillMaxWidth()
                                .wearRoundEdge(payAppListState, option.packageName, viewportPx, isRound)
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (selected) Color(0xFF2A3350) else Color(0xFF1C1C20))
                                .clickable { settings.payTapAppPackage = option.packageName; choosingPayApp = false }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(
                                option.label,
                                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else if (choosingCard) {
                item(key = "pick_hdr") { Header(stringResource(R.string.wear_choose_card)) }
                val options = PayCard.entries.filter { it != PayCard.CUSTOM || customExists }
                items(options, key = { it.name }) { option ->
                    Row(
                        Modifier.fillMaxWidth()
                            .wearRoundEdge(pickerListState, option.name, viewportPx, isRound)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (option == state.card) Color(0xFF2A3350) else Color(0xFF1C1C20))
                            .clickable { settings.card = option; choosingCard = false }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PayCardImage(option, Modifier.width(46.dp).aspectRatio(512f / 323f).clip(RoundedCornerShape(5.dp)), revision = cardRevision)
                        BasicText(stringResource(option.titleRes), Modifier.padding(start = 10.dp), style = TextStyle(color = Color.White, fontSize = 15.sp))
                    }
                }
            } else {
                item(key = "hdr_main") { Header(stringResource(R.string.wear_settings_title)) }
                item(key = "pay_enabled") {
                    ToggleChip(
                        stringResource(R.string.wear_pay_screen),
                        stringResource(if (state.payScreenEnabled) R.string.wear_pay_screen_on else R.string.wear_pay_screen_off),
                        state.payScreenEnabled,
                        Modifier.wearRoundEdge(mainListState, "pay_enabled", viewportPx, isRound),
                    ) { settings.payScreenEnabled = it }
                }
                if (state.payScreenEnabled) {
                    item(key = "start_page") {
                        SettingChip(
                            stringResource(R.string.wear_start_screen),
                            stringResource(if (state.startOnCards) R.string.wear_start_cards else R.string.wear_start_pay),
                            modifier = Modifier.wearRoundEdge(mainListState, "start_page", viewportPx, isRound),
                        ) { settings.startOnCards = !state.startOnCards }
                    }
                    item(key = "pay_timer") {
                        SettingChip(
                            stringResource(R.string.wear_pay_timer),
                            stringResource(R.string.wear_sec_fmt, state.timerSeconds),
                            modifier = Modifier.wearRoundEdge(mainListState, "pay_timer", viewportPx, isRound),
                        ) {
                            val next = TIMER_PRESETS.firstOrNull { it > state.timerSeconds } ?: TIMER_PRESETS.first()
                            settings.timerSeconds = next
                        }
                    }
                    item(key = "pay_ring") {
                        ToggleChip(
                            stringResource(R.string.wear_timer_ring),
                            null,
                            state.ring,
                            Modifier.wearRoundEdge(mainListState, "pay_ring", viewportPx, isRound),
                        ) { settings.ring = it }
                    }
                    item(key = "pay_card") {
                        SettingChip(
                            stringResource(R.string.wear_pay_card),
                            stringResource(state.card.titleRes),
                            previewCard = state.card,
                            cardRevision = cardRevision,
                            modifier = Modifier.wearRoundEdge(mainListState, "pay_card", viewportPx, isRound),
                        ) { choosingCard = true }
                    }
                    item(key = "pay_tap_app") {
                        val tapAppValue = if (state.payTapAppPackage.isBlank()) {
                            stringResource(R.string.wear_pay_tap_app_off)
                        } else {
                            payAppLabel ?: state.payTapAppPackage
                        }
                        SettingChip(
                            stringResource(R.string.wear_pay_tap_app),
                            tapAppValue,
                            modifier = Modifier.wearRoundEdge(mainListState, "pay_tap_app", viewportPx, isRound),
                        ) {
                            scope.launch {
                                paymentApps = withContext(Dispatchers.IO) { installedPaymentApps(context) }
                                choosingPayApp = true
                            }
                        }
                    }
                }
                item(key = "barcode_timer") {
                    val label = if (state.barcodeTimerSeconds <= 0) stringResource(R.string.wear_barcode_timer_off) else stringResource(R.string.wear_sec_fmt, state.barcodeTimerSeconds)
                    SettingChip(
                        stringResource(R.string.wear_barcode_timer),
                        label,
                        modifier = Modifier.wearRoundEdge(mainListState, "barcode_timer", viewportPx, isRound),
                    ) {
                        val idx = BARCODE_TIMER_PRESETS.indexOf(state.barcodeTimerSeconds)
                        val next = BARCODE_TIMER_PRESETS[(idx + 1) % BARCODE_TIMER_PRESETS.size]
                        settings.barcodeTimerSeconds = next
                    }
                }
                if (state.barcodeTimerSeconds > 0) {
                    item(key = "barcode_after") {
                        SettingChip(
                            stringResource(R.string.wear_barcode_after),
                            stringResource(if (state.barcodeTimerClosesApp) R.string.wear_barcode_after_close else R.string.wear_barcode_after_list),
                            modifier = Modifier.wearRoundEdge(mainListState, "barcode_after", viewportPx, isRound),
                        ) { settings.barcodeTimerClosesApp = !state.barcodeTimerClosesApp }
                    }
                }
                if (state.payScreenEnabled) {
                    item(key = "hdr_vib") { Header(stringResource(R.string.wear_hdr_vibration)) }
                    item(key = "vib_edges") {
                        ToggleChip(
                            stringResource(R.string.wear_vib_edges),
                            null,
                            state.haptic,
                            Modifier.wearRoundEdge(mainListState, "vib_edges", viewportPx, isRound),
                        ) { settings.haptic = it }
                    }
                    item(key = "vib_every") {
                        ToggleChip(
                            stringResource(R.string.wear_vib_every),
                            null,
                            state.everySecond,
                            Modifier.wearRoundEdge(mainListState, "vib_every", viewportPx, isRound),
                        ) { settings.everySecond = it }
                    }
                    item(key = "vib_power") {
                        val levelRes = VIBRATION_LEVELS.firstOrNull { it.first == state.vibrationMs }?.second
                        val title = if (levelRes != null) stringResource(levelRes) else stringResource(R.string.wear_ms_fmt, state.vibrationMs)
                        SettingChip(
                            stringResource(R.string.wear_vib_intensity),
                            title,
                            modifier = Modifier.wearRoundEdge(mainListState, "vib_power", viewportPx, isRound),
                        ) {
                            val index = VIBRATION_LEVELS.indexOfFirst { it.first == state.vibrationMs }
                            val next = VIBRATION_LEVELS[(index + 1) % VIBRATION_LEVELS.size].first
                            settings.vibrationMs = next
                            context.vibrator()?.pulse(next)
                        }
                    }
                    item(key = "hdr_acc") { Header(stringResource(R.string.wear_hdr_pay_button)) }
                    item(key = "acc_status") {
                        SettingChip(
                            stringResource(R.string.wear_intercept),
                            stringResource(if (accessibilityEnabled) R.string.wear_intercept_on else R.string.wear_intercept_off),
                            modifier = Modifier.wearRoundEdge(mainListState, "acc_status", viewportPx, isRound),
                        ) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                    }
                    item(key = "acc_samsung") {
                        ToggleChip(
                            "Samsung Wallet",
                            stringResource(R.string.wear_samsung_wallet_sub),
                            state.interceptSamsungWallet,
                            Modifier.wearRoundEdge(mainListState, "acc_samsung", viewportPx, isRound),
                        ) { settings.interceptSamsungWallet = it }
                    }
                } else if (accessibilityEnabled) {
                    item(key = "hdr_acc_off") { Header(stringResource(R.string.wear_hdr_pay_button)) }
                    item(key = "acc_status_off") {
                        SettingChip(
                            stringResource(R.string.wear_intercept),
                            stringResource(R.string.wear_intercept_paused),
                            modifier = Modifier.wearRoundEdge(mainListState, "acc_status_off", viewportPx, isRound),
                        ) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                    }
                }
                item(key = "hdr_sync") { Header(stringResource(R.string.wear_hdr_sync)) }
                item(key = "sync_now") {
                    SettingChip(
                        stringResource(R.string.wear_sync_now),
                        syncSubtitle,
                        modifier = Modifier.wearRoundEdge(mainListState, "sync_now", viewportPx, isRound),
                    ) {
                        if (!syncing) scope.launch {
                            syncing = true
                            syncNoteRes = null
                            val ok = withContext(Dispatchers.IO) { WatchSyncHelper.requestPhoneSync(context) }
                            syncNoteRes = if (ok) R.string.wear_sync_sent else R.string.wear_sync_no_phone
                            syncing = false
                            refreshStatus()
                            delay(2500)
                            syncNoteRes = null
                        }
                    }
                }
                item(key = "about") {
                    SettingChip(
                        stringResource(R.string.wear_about),
                        "Cardly $version",
                        modifier = Modifier.wearRoundEdge(mainListState, "about", viewportPx, isRound),
                    ) { showAbout = true }
                }
            }
        }
        WearEdgeVignette()
        WearTimeText()
        WearScrollIndicator(activeListState)
    }
}

@Composable
private fun Header(text: String) {
    BasicText(
        text, Modifier.padding(top = 6.dp, bottom = 2.dp),
        style = TextStyle(color = Color.White.copy(alpha = 0.86f), fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
    )
}

@Composable
private fun SettingChip(
    title: String,
    value: String,
    previewCard: PayCard? = null,
    cardRevision: Int = 0,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(25.dp)).background(Color(0xFF202128))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(value, style = TextStyle(color = Color(0xFF8AB4FF), fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (previewCard != null) PayCardImage(previewCard, Modifier.padding(start = 6.dp).width(34.dp).aspectRatio(512f / 323f).clip(RoundedCornerShape(4.dp)), revision = cardRevision)
    }
}

@Composable
private fun ToggleChip(
    title: String,
    subtitle: String?,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(25.dp)).background(Color(0xFF202128))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) BasicText(subtitle, style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.padding(start = 6.dp).width(34.dp).height(20.dp).clip(RoundedCornerShape(10.dp))
                .background(if (checked) Color(0xFF3D7BFF) else Color(0xFF45464F)),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.padding(2.dp).size(16.dp).clip(CircleShape).background(Color.White)) }
    }
}

/** Точки внизу: на какой странице находимся. */
@Composable
fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { index ->
            Box(
                Modifier.size(if (index == current) 6.dp else 4.dp).clip(CircleShape)
                    .background(Color.White.copy(alpha = if (index == current) 0.95f else 0.38f)),
            )
        }
    }
}

// ---------- Кнопка оплаты на часах и компликация ----------

internal const val WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"
internal const val SAMSUNG_WALLET_PACKAGE = "com.samsung.android.samsungpay.gear"
internal const val WALLET_INTERCEPT_COOLDOWN_MS = 1500L

internal fun shouldInterceptWallet(
    packageName: String?,
    nowMs: Long,
    lastLaunchMs: Long,
    interceptSamsung: Boolean = false,
    payScreenEnabled: Boolean = true,
    cooldownMs: Long = WALLET_INTERCEPT_COOLDOWN_MS,
    suppressedUntilMs: Long = 0L,
): Boolean {
    if (!payScreenEnabled) return false
    if (suppressedUntilMs > 0L && nowMs < suppressedUntilMs) return false
    val matchesPackage = packageName == WALLET_PACKAGE || (interceptSamsung && packageName == SAMSUNG_WALLET_PACKAGE)
    return matchesPackage && (lastLaunchMs == 0L || nowMs - lastLaunchMs >= cooldownMs)
}

/**
 * Когда открывается Google Wallet (или Samsung Wallet при включённой опции),
 * закрываем его и открываем экран оплаты Cardly. Включается в «Спец. возможностях».
 */
class PayAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastLaunchAt = 0L
    private var pendingLaunch: Runnable? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()
        val now = SystemClock.elapsedRealtime()
        val prefs = applicationContext.getSharedPreferences("pay_settings", Context.MODE_PRIVATE)
        val payEnabled = prefs.getBoolean("payScreenEnabled", true)
        val interceptSamsung = prefs.getBoolean("interceptSamsungWallet", false)
        if (
            !shouldInterceptWallet(
                packageName = pkg,
                nowMs = now,
                lastLaunchMs = lastLaunchAt,
                interceptSamsung = interceptSamsung,
                payScreenEnabled = payEnabled,
                suppressedUntilMs = suppressUntilElapsedMs,
            )
        ) return
        lastLaunchAt = now
        runCatching { performGlobalAction(GLOBAL_ACTION_BACK) }
        pendingLaunch?.let(handler::removeCallbacks)
        val launch = Runnable {
            pendingLaunch = null
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .setAction(OPEN_PAYMENT)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
        }
        pendingLaunch = launch
        handler.postDelayed(launch, 120L)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        pendingLaunch?.let(handler::removeCallbacks)
        pendingLaunch = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        pendingLaunch?.let(handler::removeCallbacks)
        pendingLaunch = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var suppressUntilElapsedMs: Long = 0L

        fun suppressInterceptFor(durationMs: Long) {
            suppressUntilElapsedMs = SystemClock.elapsedRealtime() + durationMs.coerceAtLeast(0L)
        }
    }
}

/** Компликация на циферблат: поддерживает ICON, SHORT_TEXT и SMALL_IMAGE. */
class PayComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? = buildData(type, null)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val intent = PendingIntent.getActivity(
            this, 0,
            Intent(applicationContext, MainActivity::class.java)
                .setAction(OPEN_PAYMENT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return buildData(request.complicationType, intent)
    }

    private fun buildData(type: ComplicationType, tap: PendingIntent?): ComplicationData? {
        val icon = Icon.createWithResource(applicationContext, R.drawable.ic_pay_wallet)
        val desc = PlainComplicationText.Builder(getText(R.string.pay_complication_label)).build()
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(
                MonochromaticImage.Builder(icon).build(),
                desc,
            ).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                PlainComplicationText.Builder(getText(R.string.pay_complication_short)).build(),
                desc,
            ).setMonochromaticImage(MonochromaticImage.Builder(icon).build())
                .setTapAction(tap)
                .build()
            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                SmallImage.Builder(icon, SmallImageType.ICON).build(),
                desc,
            ).setTapAction(tap).build()
            else -> null
        }
    }
}
