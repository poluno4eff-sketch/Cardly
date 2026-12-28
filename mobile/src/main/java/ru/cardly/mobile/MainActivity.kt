package ru.cardly.mobile

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.Saver
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.TimeUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.cardly.core.data.BusinessCardRepository
import ru.cardly.core.data.CardDatabase
import ru.cardly.core.data.CardRepository
import ru.cardly.core.data.RoomBusinessCardRepository
import ru.cardly.core.data.RoomCardRepository
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.BusinessCard
import ru.cardly.core.model.Card
import ru.cardly.core.sync.WearCardCatalogPublisher
import ru.cardly.core.sync.WearDisplaySettings
import ru.cardly.mobile.business.BusinessEditorScreen
import ru.cardly.mobile.business.BusinessViewScreen
import ru.cardly.mobile.business.ContactDraft
import ru.cardly.mobile.business.VCardParser
import ru.cardly.mobile.cards.CardDraft
import ru.cardly.mobile.cards.CardEditorScreen
import ru.cardly.mobile.cards.CardViewScreen
import ru.cardly.mobile.data.AutoBackup
import ru.cardly.mobile.data.Backup
import ru.cardly.mobile.data.CardImages
import ru.cardly.mobile.data.CardShortcuts
import ru.cardly.mobile.home.filteredSorted
import ru.cardly.mobile.home.sortedForWear
import ru.cardly.mobile.home.AddAction
import ru.cardly.mobile.home.HomeScreen
import ru.cardly.mobile.home.HomeTab
import ru.cardly.mobile.scan.decodeBarcode
import ru.cardly.mobile.scan.rememberBarcodeScanner
import ru.cardly.mobile.scan.rememberDocumentScanner
import ru.cardly.mobile.scan.rememberImagePicker
import ru.cardly.mobile.scan.rememberPhotoPicker
import ru.cardly.mobile.settings.SettingsScreen
import ru.cardly.mobile.ui.AppSettings
import ru.cardly.mobile.ui.Brand
import ru.cardly.mobile.ui.CardlyPreferences
import ru.cardly.mobile.ui.CardlyTheme

class MainActivity : ComponentActivity() {
    /** Когда приложение ушло в фон. Если отсутствовали дольше минуты — открываем снова карты. */
    private var stoppedAt = 0L
    private val returnSignal: MutableIntState = mutableIntStateOf(0)
    /** Карта, которую попросили открыть ярлыком с иконки приложения. */
    private val openCardRequest = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openCardRequest.value = intent?.getStringExtra(CardShortcuts.EXTRA_CARD_ID)
        val database = CardDatabase.get(applicationContext)
        val cards = RoomCardRepository(database.cardDao())
        val contacts = RoomBusinessCardRepository(database.businessCardDao())
        val publisher = runCatching { WearCardCatalogPublisher(applicationContext) }.getOrNull()
        val packageInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val version = packageInfo?.versionName.orEmpty()
        val versionCode = packageInfo?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 0
        setContent {
            val preferences = remember { CardlyPreferences(applicationContext) }
            var settings by remember { mutableStateOf(preferences.load()) }
            LaunchedEffect(settings.lockPortrait) {
                requestedOrientation = if (settings.lockPortrait) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            CardlyTheme(settings) {
                CardlyApp(
                    cardRepository = cards,
                    contactRepository = contacts,
                    publisher = publisher,
                    settings = settings,
                    version = version,
                    returnSignal = returnSignal.intValue,
                    openCardId = openCardRequest.value,
                    onOpenCardHandled = { openCardRequest.value = null },
                    onSettingsChange = { settings = it; preferences.save(it) },
                )
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(CardShortcuts.EXTRA_CARD_ID)?.let { openCardRequest.value = it }
    }

    override fun onStart() {
        super.onStart()
        if (stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > 60_000) returnSignal.intValue++
        stoppedAt = 0
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = System.currentTimeMillis()
    }
}

/** Экраны приложения (простой стек без библиотеки навигации). */
private sealed interface Route {
    data object Home : Route
    data class CardView(val ids: List<String>, val startId: String) : Route
    data class CardEdit(val draft: CardDraft, val sourceId: String? = draft.source?.id) : Route
    data class ContactView(val id: String) : Route
    data class ContactEdit(val draft: ContactDraft, val sourceId: String? = draft.source?.id) : Route
    data object Settings : Route
}

/** Фоновая область для записи в базу и синхронизации, не прерывается при закрытии экрана. */
private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private var wearSyncJob: kotlinx.coroutines.Job? = null
@Volatile private var lastWearPublishedSignature: String? = null
@Volatile private var lastWearSyncAt: Long = 0L

private fun routeContentKey(route: Route): String = when (route) {
    Route.Home -> "home"
    Route.Settings -> "settings"
    is Route.CardView -> "cardview:${route.startId}"
    is Route.ContactView -> "contactview:${route.id}"
    is Route.CardEdit -> "cardedit:${route.sourceId.orEmpty()}"
    is Route.ContactEdit -> "contactedit:${route.sourceId.orEmpty()}"
}

private fun routeStackSaver(): Saver<List<Route>, ArrayList<String>> = Saver(
    save = { list ->
        ArrayList(list.mapNotNull { r ->
            when (r) {
                Route.Home -> "home"
                Route.Settings -> "settings"
                is Route.CardView -> "cardview|${r.startId}|${r.ids.joinToString(",")}"
                is Route.ContactView -> "contactview|${r.id}"
                is Route.CardEdit -> "cardedit|${r.sourceId.orEmpty()}"
                is Route.ContactEdit -> "contactedit|${r.sourceId.orEmpty()}"
            }
        })
    },
    restore = { saved ->
        saved.mapNotNull { raw ->
            when {
                raw == "home" -> Route.Home
                raw == "settings" -> Route.Settings
                raw.startsWith("cardview|") -> {
                    val parts = raw.split('|')
                    val start = parts.getOrNull(1).orEmpty()
                    val ids = parts.getOrNull(2).orEmpty().split(',').filter(String::isNotBlank)
                    if (ids.isEmpty()) null else Route.CardView(ids, start)
                }
                raw.startsWith("contactview|") -> {
                    val id = raw.removePrefix("contactview|")
                    if (id.isBlank()) null else Route.ContactView(id)
                }
                raw.startsWith("cardedit|") -> {
                    val id = raw.removePrefix("cardedit|").ifBlank { null }
                    Route.CardEdit(CardDraft(), sourceId = id)
                }
                raw.startsWith("contactedit|") -> {
                    val id = raw.removePrefix("contactedit|").ifBlank { null }
                    Route.ContactEdit(ContactDraft(), sourceId = id)
                }
                else -> null
            }
        }.ifEmpty { listOf(Route.Home) }
    },
)

@Composable
private fun CardlyApp(
    cardRepository: CardRepository,
    contactRepository: BusinessCardRepository,
    publisher: WearCardCatalogPublisher?,
    settings: AppSettings,
    version: String,
    returnSignal: Int,
    openCardId: String?,
    onOpenCardHandled: () -> Unit,
    onSettingsChange: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cardsFlow = remember { cardRepository.observeActiveCards() }
    val contactsFlow = remember { contactRepository.observeAll() }
    val cards by cardsFlow.collectAsState(initial = null)
    val contacts by contactsFlow.collectAsState(initial = null)

    var tab by rememberSaveable { mutableStateOf(HomeTab.CARDS) }
    var stack by rememberSaveable(stateSaver = remember { routeStackSaver() }) { mutableStateOf(listOf<Route>(Route.Home)) }
    var deleteCard by remember { mutableStateOf<Card?>(null) }
    var deleteContact by remember { mutableStateOf<BusinessCard?>(null) }
    var deleteStagedPaths by remember { mutableStateOf<List<String?>>(emptyList()) }
    var progressLabel by remember { mutableStateOf<String?>(null) }
    var watchStatus by remember { mutableStateOf<String?>(null) }
    fun push(route: Route) { stack = stack + route }
    fun pop() { stack = if (stack.size > 1) stack.dropLast(1) else listOf(Route.Home) }
    fun replaceTop(route: Route) { stack = stack.dropLast(1) + route }

    // Вернулись в приложение после перерыва — показываем карты (например, в магазине).
    LaunchedEffect(returnSignal) {
        if (returnSignal == 0) return@LaunchedEffect
        when (stack.last()) {
            Route.Home, is Route.ContactView, Route.Settings -> { stack = listOf(Route.Home); tab = HomeTab.CARDS }
            else -> Unit
        }
    }

    // Открытие карты ярлыком с иконки приложения.
    LaunchedEffect(openCardId, cards) {
        val id = openCardId ?: return@LaunchedEffect
        val list = cards ?: return@LaunchedEffect
        onOpenCardHandled()
        if (list.any { it.id == id }) {
            tab = HomeTab.CARDS
            stack = listOf(Route.Home, Route.CardView(list.filteredSorted("", settings.cardsSort).map { it.id }, id))
        }
    }

    // Ярлыки самых нужных карт на иконке приложения.
    LaunchedEffect(cards) {
        val list = cards ?: return@LaunchedEffect
        withContext(Dispatchers.IO) { CardShortcuts.update(context, list) }
    }

    // Старые демо-карты из первых версий и уборка осиротевших временных фото.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            CardImages.pruneStagingCache(context)
            val prefs = context.getSharedPreferences("cardly", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("demo_cards_removed", false)) {
                listOf("demo-lenta", "demo-magnit", "demo-five").forEach { cardRepository.delete(it) }
                prefs.edit().putBoolean("demo_cards_removed", true).apply()
            }
        }
    }

    // ---------- Синхронизация с часами (в фоновом ioScope, не отменяется при закрытии) ----------
    var syncRequest by remember { mutableIntStateOf(0) }
    var handledSync by remember { mutableIntStateOf(0) }
    LaunchedEffect(cards, settings.cardsSort, settings.amoled, settings.maximumBrightness, settings.keepScreenOn, settings.keepScreenMinutes, syncRequest) {
        val list = cards ?: return@LaunchedEffect
        val wearList = list.sortedForWear(settings.cardsSort)
        val manual = syncRequest > handledSync
        val wear = publisher ?: run {
            if (manual) {
                handledSync = syncRequest
                Toast.makeText(context, context.getString(R.string.sync_service_unavailable), Toast.LENGTH_SHORT).show()
            }
            return@LaunchedEffect
        }
        val signature = wearSignature(wearList, settings)
        if (!manual && signature == lastWearPublishedSignature) return@LaunchedEffect
        if (manual) handledSync = syncRequest
        val appCtx = context.applicationContext
        val displaySettings = WearDisplaySettings(
            amoled = settings.amoled,
            maximumBrightness = settings.maximumBrightness,
            keepScreenOn = settings.keepScreenOn,
            autoCloseSeconds = if (settings.keepScreenMinutes <= 0) 0 else (settings.keepScreenMinutes * 60).coerceIn(15, 120),
        )
        wearSyncJob?.cancel()
        wearSyncJob = ioScope.launch {
            if (!manual) delay(350)
            var sent = wear.publish(wearList, displaySettings)
            if (!sent && !manual) {
                delay(2_000)
                sent = wear.publish(wearList, displaySettings)
            }
            if (sent) {
                lastWearPublishedSignature = signature
                lastWearSyncAt = System.currentTimeMillis()
            }
            if (manual) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appCtx,
                        appCtx.getString(if (sent) R.string.sync_sent else R.string.sync_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    // Проверка статуса подключённых часов при открытии Настроек.
    LaunchedEffect(stack.last(), syncRequest) {
        if (stack.last() === Route.Settings) {
            watchStatus = withContext(Dispatchers.IO) {
                runCatching {
                    val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes, 4, TimeUnit.SECONDS)
                    val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
                    val link = if (node != null) context.getString(R.string.settings_watch_connected, node.displayName) else context.getString(R.string.settings_watch_disconnected)
                    val stamp = if (lastWearSyncAt > 0L) " · ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastWearSyncAt))}" else ""
                    "$link$stamp"
                }.getOrDefault(context.getString(R.string.settings_sync_only_loyalty))
            }
        }
    }

    // ---------- Добавление ----------
    val scanCard = rememberBarcodeScanner { scan ->
        push(Route.CardEdit(CardDraft(number = scan.value, format = scan.format)))
    }
    val cardCodeFromImage = rememberImagePicker { uri ->
        scope.launch {
            val found = withContext(Dispatchers.Default) { CardImages.decodeUri(context, uri)?.let { decodeBarcode(context, it) } }
            if (found == null) Toast.makeText(context, context.getString(R.string.card_code_not_found_toast), Toast.LENGTH_LONG).show()
            push(Route.CardEdit(CardDraft(number = found?.value.orEmpty(), format = found?.format)))
        }
    }
    fun openContactDraft(uris: List<android.net.Uri>) {
        scope.launch {
            val staged = withContext(Dispatchers.IO) { uris.take(2).mapNotNull { CardImages.stage(context, it, 2200) } }
            if (staged.isEmpty()) { Toast.makeText(context, context.getString(R.string.contact_photo_open_failed), Toast.LENGTH_SHORT).show(); return@launch }
            push(Route.ContactEdit(ContactDraft(stagedFront = staged[0], stagedBack = staged.getOrNull(1), recognize = true)))
        }
    }
    val scanContact = rememberDocumentScanner(pages = 2) { openContactDraft(it) }
    val contactFromGallery = rememberPhotoPicker { openContactDraft(listOf(it)) }
    val contactQr = rememberBarcodeScanner { scan ->
        val parsed = VCardParser.parse(scan.value)
        if (parsed == null) Toast.makeText(context, context.getString(R.string.contact_qr_no_vcard), Toast.LENGTH_LONG).show()
        else push(Route.ContactEdit(ContactDraft().applying(parsed, "")))
    }

    // ---------- Резервная копия ----------
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            progressLabel = context.getString(R.string.backup_saving_progress)
            val res = withContext(Dispatchers.IO) {
                Backup.exportDetailed(context, uri, Backup.snapshot(context))
            }
            progressLabel = null
            val msg = when {
                !res.success -> context.getString(R.string.backup_save_failed)
                res.skippedImages > 0 -> context.getString(R.string.backup_saved_skipped, res.skippedImages)
                else -> context.getString(R.string.backup_saved)
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    var preview by remember { mutableStateOf<Backup.Preview?>(null) }
    var replacing by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) scope.launch {
            importing = true
            progressLabel = context.getString(R.string.backup_checking_progress)
            val result = withContext(Dispatchers.IO) { Backup.preview(context, uri) }
            importing = false
            progressLabel = null
            result.onSuccess { preview = it; replacing = false }
                .onFailure { Toast.makeText(context, context.getString(R.string.backup_read_failed), Toast.LENGTH_LONG).show() }
        }
    }
    preview?.let { plan ->
        fun cancel() {
            if (replacing) { replacing = false; return }
            preview = null
            ioScope.launch { plan.discard() }
        }
        fun restore(replace: Boolean) {
            preview = null
            importing = true
            progressLabel = context.getString(R.string.backup_restoring_progress)
            scope.launch {
                val result = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    Backup.restore(context, plan, replace)
                }
                importing = false
                progressLabel = null
                val message = result.fold(
                    { context.getString(R.string.backup_restored, it.cards.size, it.contacts.size) },
                    { context.getString(R.string.backup_restore_failed) },
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
        val added = plan.content.cards.size + plan.content.contacts.size - plan.conflicts
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(stringResource(if (replacing) R.string.backup_dialog_replace_title else R.string.backup_dialog_restore_title)) },
            text = { Text(buildString {
                append(context.getString(R.string.backup_dialog_counts, plan.content.cards.size, plan.content.contacts.size))
                if (plan.conflicts > 0) append("\n").append(context.getString(R.string.backup_dialog_conflicts, plan.conflicts, added))
                if (plan.invalidCodes > 0) append("\n").append(context.getString(R.string.backup_dialog_invalid_codes, plan.invalidCodes))
                if (replacing) append("\n").append(context.getString(R.string.backup_dialog_replace_warning))
            }) },
            confirmButton = {
                if (replacing) {
                    TextButton(onClick = { restore(true) }) { Text(stringResource(R.string.backup_dialog_replace_confirm), color = Brand.danger) }
                } else {
                    androidx.compose.foundation.layout.Column {
                        if (added > 0) TextButton(onClick = { restore(false) }) {
                            Text(stringResource(if (plan.conflicts == 0) R.string.backup_dialog_restore_confirm else R.string.backup_dialog_only_new))
                        }
                        if (plan.conflicts > 0) TextButton(onClick = { replacing = true }) { Text(stringResource(R.string.backup_dialog_with_replace)) }
                    }
                }
            },
            dismissButton = { TextButton(onClick = ::cancel) { Text(stringResource(if (replacing) R.string.common_back else R.string.common_cancel)) } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    // ---------- Автокопия ----------
    var backupFolder by remember { mutableStateOf("") }
    var backupState by remember { mutableStateOf(AutoBackup.State(0L, null, false)) }
    LaunchedEffect(Unit) {
        val (title, state) = withContext(Dispatchers.IO) {
            AutoBackup.folderTitle(context) to AutoBackup.state(context)
        }
        backupFolder = title
        backupState = state
    }
    LaunchedEffect(settings.autoBackupDays) {
        AutoBackup.schedule(context.applicationContext, settings.autoBackupDays)
    }
    LaunchedEffect(cards, contacts, settings.autoBackupDays) {
        if (cards == null || contacts == null || settings.autoBackupDays <= 0) return@LaunchedEffect
        delay(3_000)
        val nextState = withContext(Dispatchers.IO) {
            runCatching { AutoBackup.runIfDue(context) }
            AutoBackup.state(context)
        }
        backupState = nextState
    }
    var askFolder by remember { mutableStateOf(false) }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) AutoBackup.markAsked(context)
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.backup_folder_no_permission), Toast.LENGTH_LONG).show()
                return@rememberLauncherForActivityResult
            }
            AutoBackup.setFolder(context, uri)
            backupState = AutoBackup.state(context)
            backupFolder = AutoBackup.folderTitle(context)
            // Сразу кладём первую копию в новую папку.
            val c = cards.orEmpty(); val b = contacts.orEmpty()
            if (c.isEmpty() && b.isEmpty()) Toast.makeText(context, context.getString(R.string.backup_folder_chosen), Toast.LENGTH_SHORT).show()
            else scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { AutoBackup.runIfDue(context, force = true) }.getOrDefault(false) }
                backupState = AutoBackup.state(context)
                Toast.makeText(context, context.getString(if (ok) R.string.backup_folder_saved else R.string.backup_folder_write_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- Своя карта оплаты для часов ----------
    val payImages = remember { ru.cardly.mobile.data.PayImages(context.applicationContext) }
    var payCardPath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        payCardPath = withContext(Dispatchers.IO) { payImages.current()?.absolutePath }
    }
    LaunchedEffect(syncRequest, returnSignal) {
        withContext(Dispatchers.IO) { payImages.retry() }
    }
    fun updatePayImage(bytes: ByteArray?) {
        scope.launch {
            val (result, updatedPath) = withContext(Dispatchers.IO) {
                runCatching { payImages.update(bytes) } to payImages.current()?.absolutePath
            }
            payCardPath = updatedPath
            val message = when (result.getOrNull()) {
                true -> context.getString(R.string.pay_image_sent)
                false -> context.getString(R.string.pay_image_queued)
                null -> context.getString(R.string.pay_image_failed)
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    fun usePayCard(uri: android.net.Uri) {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                CardImages.decodeUri(context, uri)?.let { bitmap ->
                    // Под экран часов: обрезаем по центру до пропорций карты и уменьшаем до 512×323
                    // (как встроенные дизайны) — на часах файл занимает ~30–50 КБ.
                    val targetW = 512; val targetH = 323
                    val scale = maxOf(targetW.toFloat() / bitmap.width, targetH.toFloat() / bitmap.height)
                    val cropW = (targetW / scale).toInt().coerceIn(1, bitmap.width)
                    val cropH = (targetH / scale).toInt().coerceIn(1, bitmap.height)
                    val cropped = android.graphics.Bitmap.createBitmap(bitmap, (bitmap.width - cropW) / 2, (bitmap.height - cropH) / 2, cropW, cropH)
                    val fitted = android.graphics.Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
                    java.io.ByteArrayOutputStream().use { out ->
                        fitted.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out); out.toByteArray()
                    }
                }
            }
            if (bytes == null) { Toast.makeText(context, context.getString(R.string.card_image_open_failed), Toast.LENGTH_SHORT).show(); return@launch }
            updatePayImage(bytes)
        }
    }
    val payCardCamera = rememberDocumentScanner(pages = 1) { uris -> uris.firstOrNull()?.let(::usePayCard) }
    val payCardGallery = rememberPhotoPicker { usePayCard(it) }
    fun removePayCard() = updatePayImage(null)

    // ---------- Действия ----------
    val appContext = context.applicationContext
    fun backgroundChange(operation: suspend () -> Unit) {
        ioScope.launch {
            runCatching { operation() }.onFailure {
                withContext(Dispatchers.Main) { Toast.makeText(appContext, appContext.getString(R.string.common_save_failed), Toast.LENGTH_SHORT).show() }
            }
        }
    }
    fun toggleCardFavorite(card: Card) = backgroundChange { cardRepository.toggleFavorite(card.id) }
    fun toggleContactFavorite(contact: BusinessCard) = backgroundChange { contactRepository.toggleFavorite(contact.id) }

    fun removeCard(card: Card) = backgroundChange {
        cardRepository.delete(card.id)
        CardImages.delete(card.frontImagePath)
        CardImages.delete(card.backImagePath)
    }
    fun removeContact(contact: BusinessCard) = backgroundChange {
        contactRepository.delete(contact.id)
        CardImages.delete(contact.frontImagePath)
        CardImages.delete(contact.backImagePath)
    }

    var saving by remember { mutableStateOf(false) }
    fun saveDraft(folder: String, onSaved: () -> Unit, write: suspend (CardImages.Pending) -> Unit) {
        if (saving) return
        val route = stack.last()
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                val photos = CardImages.Pending(context, folder)
                runCatching { write(photos) }.also { photos.finish(it.isSuccess) }
            }
            saving = false
            if (result.isFailure) {
                Toast.makeText(context, context.getString(R.string.common_save_failed_space), Toast.LENGTH_LONG).show()
            } else if (stack.last() === route) {
                onSaved()
                if (settings.autoBackupDays > 0 && AutoBackup.shouldAskFolder(context)) askFolder = true
            }
        }
    }
    fun saveCard(draft: CardDraft, format: BarcodeFormat) {
        val source = draft.source
        val id = source?.id ?: UUID.randomUUID().toString()
        saveDraft("card_images", { tab = HomeTab.CARDS; pop() }) { photos ->
            val image = photos.side(draft.stagedImage, draft.removeImage, source?.frontImagePath)
            val back = photos.side(draft.stagedBack, draft.removeBack, source?.backImagePath)
            val now = System.currentTimeMillis()
            val showName = if (image != null) draft.showName else true
            cardRepository.save(
                source?.copy(
                    name = draft.name, barcodeValue = draft.number, barcodeFormat = format, cardNumber = draft.number,
                    note = draft.note, frontImagePath = image, backImagePath = back, favorite = draft.favorite, showName = showName,
                    colorArgb = draft.colorArgb,
                    updatedAt = now, revision = source.revision + 1,
                ) ?: Card(
                    id = id, name = draft.name, barcodeValue = draft.number, barcodeFormat = format, cardNumber = draft.number,
                    note = draft.note, frontImagePath = image, backImagePath = back, favorite = draft.favorite, showName = showName,
                    colorArgb = draft.colorArgb,
                    createdAt = now, updatedAt = now, sortOrder = now,
                ),
            )
        }
    }
    fun saveContact(draft: ContactDraft) {
        val source = draft.source
        val id = source?.id ?: UUID.randomUUID().toString()
        saveDraft("contact_images", {
            tab = HomeTab.CONTACTS
            if (source == null) replaceTop(Route.ContactView(id)) else pop()
        }) { photos ->
            val front = photos.side(draft.stagedFront, draft.removeFront, source?.frontImagePath)
            val back = photos.side(draft.stagedBack, draft.removeBack, source?.backImagePath)
            val now = System.currentTimeMillis()
            contactRepository.save(
                BusinessCard(
                    id = id, fullName = draft.fullName.trim(), company = draft.company.trim(), position = draft.position.trim(),
                    phones = draft.phones, emails = draft.emails, websites = draft.websites,
                    address = draft.address.trim(), note = draft.note.trim(), rawText = draft.rawText,
                    frontImagePath = front, backImagePath = back, favorite = draft.favorite,
                    createdAt = source?.createdAt ?: now, updatedAt = now, lastUsedAt = source?.lastUsedAt,
                ),
            )
        }
    }

    // ---------- Экраны ----------
    val top = stack.last()
    AnimatedContent(
        targetState = top,
        transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(110)) },
        contentKey = ::routeContentKey,
        label = "screens",
    ) { route ->
        when (route) {
            Route.Home -> HomeScreen(
                tab = tab, onTab = { tab = it },
                cards = cards, contacts = contacts,
                settings = settings, onSettingsChange = onSettingsChange,
                onOpenCard = { card, visible -> push(Route.CardView(visible.map { it.id }, card.id)) },
                onEditCard = { push(Route.CardEdit(CardDraft(source = it))) },
                onToggleFavoriteCard = { toggleCardFavorite(it) },
                onDeleteCard = { deleteCard = it },
                onOpenContact = { push(Route.ContactView(it.id)) },
                onEditContact = { push(Route.ContactEdit(ContactDraft(source = it))) },
                onToggleFavoriteContact = { toggleContactFavorite(it) },
                onDeleteContact = { deleteContact = it },
                onAdd = { action ->
                    when (action) {
                        AddAction.SCAN_CODE -> scanCard()
                        AddAction.CODE_FROM_IMAGE -> cardCodeFromImage()
                        AddAction.MANUAL_CARD -> push(Route.CardEdit(CardDraft()))
                        AddAction.SCAN_CONTACT -> scanContact()
                        AddAction.CONTACT_FROM_GALLERY -> contactFromGallery()
                        AddAction.CONTACT_QR -> contactQr()
                        AddAction.MANUAL_CONTACT -> push(Route.ContactEdit(ContactDraft()))
                    }
                },
                onOpenSettings = { push(Route.Settings) },
                onSync = { syncRequest += 1 },
                onReorderCards = { orderedIds -> backgroundChange { cardRepository.reorder(orderedIds) } },
            )

            is Route.CardView -> {
                val loadedCards = cards
                if (loadedCards == null) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.padding(top = 80.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                } else {
                    val byId = loadedCards.associateBy { it.id }
                    val list = route.ids.mapNotNull { byId[it] }
                    CardViewScreen(
                        cards = list, startId = route.startId, settings = settings,
                        onBack = { pop() },
                        onEdit = { push(Route.CardEdit(CardDraft(source = it))) },
                        onToggleFavorite = { toggleCardFavorite(it) },
                        onDelete = { card -> removeCard(card); if (list.size <= 1) pop() },
                        onShown = { card -> backgroundChange { cardRepository.markUsed(card.id) } },
                    )
                }
            }

            is Route.CardEdit -> {
                val resolvedSource = route.draft.source ?: route.sourceId?.let { id -> cards?.firstOrNull { it.id == id } }
                val sourceLoading = route.sourceId != null && resolvedSource == null && cards == null
                if (route.sourceId != null && cards != null && resolvedSource == null) {
                    LaunchedEffect(route.sourceId) { pop() }
                }
                val excludeId = resolvedSource?.id ?: route.sourceId
                CardEditorScreen(
                    initial = route.draft,
                    resolvedSource = resolvedSource,
                    sourceLoading = sourceLoading,
                    saving = saving,
                    otherCards = cards.orEmpty().filter { it.id != excludeId },
                    onClose = { pop() },
                    onSave = { draft, format -> saveCard(draft, format) },
                    onDelete = { card, staged ->
                        deleteStagedPaths = staged
                        deleteCard = card
                    },
                )
            }

            is Route.ContactView -> {
                val contact = contacts?.firstOrNull { it.id == route.id }
                if (contact == null) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.padding(top = 80.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                    if (contacts != null) LaunchedEffect(route.id) { delay(1500); pop() }
                } else {
                    LaunchedEffect(route.id) {
                        backgroundChange { contactRepository.markUsed(contact.id) }
                    }
                    BusinessViewScreen(
                        contact = contact,
                        onBack = { pop() },
                        onEdit = { push(Route.ContactEdit(ContactDraft(source = contact))) },
                        onToggleFavorite = { toggleContactFavorite(contact) },
                        onDelete = { removeContact(contact); pop() },
                    )
                }
            }

            is Route.ContactEdit -> {
                val resolvedSource = route.draft.source ?: route.sourceId?.let { id -> contacts?.firstOrNull { it.id == id } }
                val sourceLoading = route.sourceId != null && resolvedSource == null && contacts == null
                if (route.sourceId != null && contacts != null && resolvedSource == null) {
                    LaunchedEffect(route.sourceId) { pop() }
                }
                BusinessEditorScreen(
                    initial = route.draft,
                    resolvedSource = resolvedSource,
                    sourceLoading = sourceLoading,
                    saving = saving,
                    onClose = { pop() },
                    onSave = { saveContact(it) },
                    onDelete = { contact, staged ->
                        deleteStagedPaths = staged
                        deleteContact = contact
                    },
                )
            }

            Route.Settings -> SettingsScreen(
                settings = settings, version = version, onChange = onSettingsChange, onBack = { pop() },
                onSync = { syncRequest += 1 },
                onExport = {
                    if (cards.orEmpty().isEmpty() && contacts.orEmpty().isEmpty()) {
                        Toast.makeText(context, context.getString(R.string.backup_empty_toast), Toast.LENGTH_SHORT).show()
                    } else {
                        exportLauncher.launch("Cardly-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
                    }
                },
                onImport = { if (!importing) importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                backupFolder = backupFolder,
                backupStatus = when {
                    settings.autoBackupDays == 0 -> null
                    backupState.failed -> stringResource(R.string.settings_backup_write_error)
                    backupState.lastTime == 0L -> stringResource(R.string.settings_backup_none_yet)
                    else -> SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(backupState.lastTime))
                },
                onPickBackupFolder = { folderLauncher.launch(AutoBackup.initialFolderUri()) },
                payCardPath = payCardPath,
                watchStatus = watchStatus,
                onPayCardCamera = { payCardCamera() },
                onPayCardGallery = { payCardGallery() },
                onPayCardRemove = { removePayCard() },
            )
        }
    }

    if (askFolder) {
        AlertDialog(
            onDismissRequest = { askFolder = false; AutoBackup.markAsked(context) },
            title = { Text(stringResource(R.string.backup_ask_folder_title)) },
            text = { Text(stringResource(R.string.backup_ask_folder_text)) },
            confirmButton = {
                TextButton(onClick = { askFolder = false; folderLauncher.launch(AutoBackup.initialFolderUri()) }) { Text(stringResource(R.string.common_choose)) }
            },
            dismissButton = {
                TextButton(onClick = { askFolder = false; AutoBackup.markAsked(context) }) { Text(stringResource(R.string.common_later)) }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
    deleteCard?.let { card ->
        AlertDialog(
            onDismissRequest = { deleteCard = null; deleteStagedPaths = emptyList() },
            title = { Text(stringResource(R.string.card_delete_title)) },
            text = { Text(stringResource(R.string.card_delete_message, card.name)) },
            confirmButton = {
                TextButton(onClick = {
                    val toClean = deleteStagedPaths
                    deleteCard = null
                    deleteStagedPaths = emptyList()
                    val current = stack.last()
                    ioScope.launch {
                        toClean.forEach(CardImages::delete)
                        if (current is Route.CardEdit) {
                            CardImages.delete(current.draft.stagedImage)
                            CardImages.delete(current.draft.stagedBack)
                        }
                    }
                    removeCard(card)
                    stack = listOf(Route.Home)
                }) { Text(stringResource(R.string.common_delete), color = Brand.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteCard = null; deleteStagedPaths = emptyList() }) { Text(stringResource(R.string.common_cancel)) } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
    deleteContact?.let { contact ->
        AlertDialog(
            onDismissRequest = { deleteContact = null; deleteStagedPaths = emptyList() },
            title = { Text(stringResource(R.string.contact_delete_title)) },
            text = { Text(stringResource(R.string.contact_delete_message, contact.title)) },
            confirmButton = {
                TextButton(onClick = {
                    val toClean = deleteStagedPaths
                    deleteContact = null
                    deleteStagedPaths = emptyList()
                    val current = stack.last()
                    ioScope.launch {
                        toClean.forEach(CardImages::delete)
                        if (current is Route.ContactEdit) {
                            CardImages.delete(current.draft.stagedFront)
                            CardImages.delete(current.draft.stagedBack)
                        }
                    }
                    removeContact(contact)
                    stack = listOf(Route.Home)
                }) { Text(stringResource(R.string.common_delete), color = Brand.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteContact = null; deleteStagedPaths = emptyList() }) { Text(stringResource(R.string.common_cancel)) } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
    progressLabel?.let { label ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.common_wait)) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(label)
                }
            },
            confirmButton = {},
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

/**
 * Что действительно нужно часам. Открытие карты (lastUsedAt, useCount) сюда не входит,
 * чтобы просмотр карты не запускал синхронизацию.
 */
private fun wearSignature(cards: List<Card>, settings: AppSettings): String = buildString {
    append(settings.amoled).append(settings.maximumBrightness).append(settings.keepScreenOn).append(settings.keepScreenMinutes)
    cards.forEach { card ->
        append('|').append(card.id).append('§').append(card.name).append('§').append(card.barcodeValue)
            .append('§').append(card.barcodeFormat).append('§').append(card.cardNumber).append('§').append(card.note)
            .append('§').append(card.showName).append('§').append(card.colorArgb ?: 0).append('§').append(card.favorite).append('§').append(card.sortOrder)
            .append('§').append(card.frontImagePath).append('§').append(card.backImagePath).append('§').append(card.updatedAt)
    }
}
