package ru.cardly.mobile.business

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ru.cardly.mobile.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.cardly.core.barcode.BarcodeBitmapRenderer
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.BusinessCard
import ru.cardly.mobile.data.rememberImage
import ru.cardly.mobile.home.CARD_RATIO
import ru.cardly.mobile.ui.Brand
import ru.cardly.mobile.ui.CardlyMenu
import ru.cardly.mobile.ui.IconBadge
import ru.cardly.mobile.ui.MenuRow
import ru.cardly.mobile.ui.Panel
import ru.cardly.mobile.ui.PanelDivider
import ru.cardly.mobile.ui.photoFrame
import ru.cardly.mobile.ui.safeTopPadding

private val callGreen = Color(0xFF2ECC71)
private val whatsapp = Color(0xFF25D366)
private val telegram = Color(0xFF2AABEE)

/** Экран визитки: позвонить, написать, открыть сайт/адрес, QR-код vCard, сохранить в контакты. */
@Composable
fun BusinessViewScreen(
    contact: BusinessCard,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showBack by remember { mutableStateOf(false) }
    var rawOpen by remember { mutableStateOf(false) }
    var qrOpen by remember { mutableStateOf(false) }

    val primaryPath = if (showBack) (contact.backImagePath ?: contact.frontImagePath) else (contact.frontImagePath ?: contact.backImagePath)
    val hasBothSides = !contact.frontImagePath.isNullOrBlank() && !contact.backImagePath.isNullOrBlank()
    val image by rememberImage(primaryPath, 1440)

    val textTags = remember(contact.rawText) {
        if (contact.rawText.isBlank()) emptyMap()
        else BusinessCardParser.parse(contact.rawText).phones.mapNotNull { p ->
            BusinessCardParser.phoneTag(p)?.let { dialable(p).filter(Char::isDigit) to it }
        }.toMap()
    }
    fun tagOf(value: String) = BusinessCardParser.phoneTag(value) ?: textTags[dialable(value).filter(Char::isDigit)]
    val phone = (
        contact.phones.firstOrNull { tagOf(it)?.contains("факс") != true && dialable(it).isNotEmpty() }
            ?: contact.phones.firstOrNull { dialable(it).isNotEmpty() }
        )?.let(::dialable)
    fun tagged(name: String) = contact.phones.firstOrNull {
        tagOf(it)?.contains(name, ignoreCase = true) == true && dialable(it).isNotEmpty()
    }?.let(::dialable)
    val whatsappPhone = (tagged("WhatsApp") ?: phone)?.let(::normalizeMessengerPhone)
    val telegramPhone = (tagged("Telegram") ?: phone)?.let(::normalizeMessengerPhone)
    val telegramHandle = contact.telegram()
    val site = contact.websites.firstOrNull { it.isNotBlank() && extractTelegramHandle(it) == null }
    val compact = site != null

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeTopPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { qrOpen = true }) { Icon(Icons.Filled.QrCode2, stringResource(R.string.contact_qr_desc)) }
            IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, stringResource(R.string.common_edit)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.common_more)) }
                CardlyMenu(menu, { menu = false }) {
                    MenuRow(stringResource(R.string.contact_menu_qr), Icons.Filled.QrCode2) { menu = false; qrOpen = true }
                    MenuRow(stringResource(R.string.contact_menu_share), Icons.Filled.Share) { menu = false; share(context, contact) }
                    MenuRow(stringResource(if (contact.favorite) R.string.common_remove_favorite else R.string.common_add_favorite), if (contact.favorite) Icons.Filled.StarBorder else Icons.Filled.Star) {
                        menu = false; onToggleFavorite()
                    }
                    MenuRow(stringResource(R.string.common_delete), Icons.Filled.Delete, danger = true) { menu = false; confirmDelete = true }
                }
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            image?.let { bitmap ->
                Image(
                    bitmap.asImageBitmap(), stringResource(R.string.contact_edit_title),
                    Modifier.fillMaxWidth().aspectRatio(CARD_RATIO).clip(RoundedCornerShape(20.dp)).photoFrame(20.dp)
                        .clickable(enabled = hasBothSides) { showBack = !showBack },
                    contentScale = ContentScale.Crop,
                )
                if (hasBothSides) Text(
                    stringResource(if (showBack) R.string.contact_flip_back_hint else R.string.contact_flip_front_hint),
                    Modifier.fillMaxWidth().padding(top = 6.dp), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(contact.title, Modifier.padding(top = 18.dp), style = MaterialTheme.typography.headlineLarge)
            val sub = listOf(contact.position, contact.company.takeIf { contact.fullName.isNotBlank() }.orEmpty())
                .filter(String::isNotBlank).joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickAction(Icons.Filled.Call, stringResource(R.string.contact_action_call), callGreen, phone != null, compact) {
                    phone?.let { open(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", it, null))) }
                }
                QuickAction(Icons.AutoMirrored.Filled.Send, "Telegram", telegram, telegramHandle != null || telegramPhone != null, compact) {
                    val target = telegramHandle?.let { "https://t.me/$it" } ?: telegramPhone?.let { "https://t.me/$it" }
                    target?.let { open(context, Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
                }
                QuickAction(Icons.AutoMirrored.Filled.Chat, "WhatsApp", whatsapp, whatsappPhone != null, compact) {
                    whatsappPhone?.let { open(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${it.trimStart('+')}"))) }
                }
                QuickAction(Icons.Filled.Email, stringResource(R.string.contact_action_email), Brand.violet, contact.emails.isNotEmpty(), compact) {
                    open(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", contact.emails.first().trim(), null)))
                }
                site?.let { url ->
                    QuickAction(Icons.Filled.Language, stringResource(R.string.contact_action_site), Brand.cyan, true, compact) {
                        open(context, Intent(Intent.ACTION_VIEW, Uri.parse(safeHttpUrl(url))))
                    }
                }
            }

            Panel {
                val phoneLabel = stringResource(R.string.contact_label_phone)
                contact.phones.forEachIndexed { index, value ->
                    if (index > 0) PanelDivider()
                    val number = dialable(value)
                    val tag = tagOf(value)
                    ContactRow(
                        Icons.Filled.Call, callGreen, BusinessCardParser.phoneWithoutTag(value),
                        tag?.replaceFirstChar(Char::uppercaseChar) ?: phoneLabel,
                        onClick = { if (number.isNotEmpty()) open(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))) },
                        onLong = { copy(context, value) },
                    )
                }
                val rows = buildList {
                    contact.emails.forEach { add(Triple(Icons.Filled.Email, it, Uri.fromParts("mailto", it.trim(), null))) }
                    contact.websites.forEach { add(Triple(Icons.Filled.Language, it, Uri.parse(safeHttpUrl(it)))) }
                    if (contact.address.isNotBlank()) add(Triple(Icons.Filled.LocationOn, contact.address, Uri.parse("geo:0,0?q=" + Uri.encode(contact.address))))
                }
                val emailLabel = stringResource(R.string.contact_label_email)
                val addressLabel = stringResource(R.string.contact_label_address)
                val websiteLabel = stringResource(R.string.contact_label_website)
                rows.forEachIndexed { index, (icon, text, uri) ->
                    if (index > 0 || contact.phones.isNotEmpty()) PanelDivider()
                    val tint = when (icon) { Icons.Filled.Email -> Brand.violet; Icons.Filled.LocationOn -> Color(0xFFFF8A3D); else -> Brand.cyan }
                    val label = when (icon) { Icons.Filled.Email -> emailLabel; Icons.Filled.LocationOn -> addressLabel; else -> websiteLabel }
                    ContactRow(
                        icon, tint, text, label,
                        onClick = { open(context, Intent(if (icon == Icons.Filled.Email) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, uri)) },
                        onLong = { copy(context, text) },
                    )
                }
                if (contact.phones.isEmpty() && rows.isEmpty()) Text(
                    stringResource(R.string.contact_no_details), Modifier.padding(18.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(18.dp)).background(Brand.gradient)
                    .clickable { saveToContacts(context, contact) }.padding(vertical = 15.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PersonAdd, null, tint = Color.White)
                Text(stringResource(R.string.contact_save_to_contacts), Modifier.padding(start = 10.dp), color = Color.White, fontWeight = FontWeight.SemiBold)
            }

            if (contact.note.isNotBlank()) {
                Text(stringResource(R.string.card_note), Modifier.padding(top = 18.dp, start = 4.dp), fontWeight = FontWeight.SemiBold)
                Text(contact.note, Modifier.padding(top = 4.dp, start = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (contact.rawText.isNotBlank()) {
                Text(
                    stringResource(if (rawOpen) R.string.contact_hide_raw_text else R.string.contact_show_raw_text),
                    Modifier.padding(top = 16.dp).clip(RoundedCornerShape(10.dp)).clickable { rawOpen = !rawOpen }.padding(6.dp),
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                )
                if (rawOpen) Text(contact.rawText, Modifier.padding(6.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(28.dp))
        }
    }

    if (qrOpen) VCardQrDialog(contact = contact, onDismiss = { qrOpen = false })

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.contact_delete_title)) },
        text = { Text(stringResource(R.string.contact_delete_message, contact.title)) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.common_delete), color = Brand.danger) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@Composable
private fun VCardQrDialog(contact: BusinessCard, onDismiss: () -> Unit) {
    val qrBitmap by produceState<Result<Bitmap>?>(null, contact) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                BarcodeBitmapRenderer.render(
                    value = VCardBuilder.build(contact),
                    format = BarcodeFormat.QR_CODE,
                    width = 960,
                    height = 960,
                    margin = 2,
                )
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(contact.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val bmp = qrBitmap?.getOrNull()
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        bmp != null -> Image(
                            bmp.asImageBitmap(), stringResource(R.string.contact_qr_desc),
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.None,
                        )
                        qrBitmap == null -> CircularProgressIndicator(color = Brand.blue)
                        else -> Text(stringResource(R.string.contact_qr_failed), color = Color.Black, textAlign = TextAlign.Center)
                    }
                }
                Text(
                    stringResource(R.string.contact_qr_scan_hint),
                    Modifier.padding(top = 12.dp),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@Composable
private fun QuickAction(icon: ImageVector, title: String, tint: Color, enabled: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick).padding(if (compact) 3.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(if (compact) 52.dp else 58.dp).clip(CircleShape).background(
                if (enabled) Brush.linearGradient(listOf(tint.copy(alpha = 0.85f), tint))
                else SolidColor(MaterialTheme.colorScheme.surfaceContainerHigh),
            ),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, title, tint = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(if (compact) 25.dp else 27.dp)) }
        Text(title, Modifier.padding(top = 6.dp), fontSize = 12.sp, maxLines = 1, color = if (enabled) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ContactRow(
    icon: ImageVector, tint: Color, text: String, label: String,
    onClick: () -> Unit, onLong: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, tint)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onLong) { Icon(Icons.Filled.ContentCopy, stringResource(R.string.common_copy), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** «+7 (949) 123-45-67 (WhatsApp)» → «+79491234567». Для строк без цифр возвращает `""`. */
fun dialable(value: String): String {
    val core = BusinessCardParser.phoneWithoutTag(value)
    val digits = core.filter { it.isDigit() }
    if (digits.isEmpty()) return ""
    return if (core.trim().startsWith("+")) "+$digits" else digits
}

/**
 * Нормализует российские номера без `+` (`8XXXXXXXXXX` → `+7XXXXXXXXXX`, `7XXXXXXXXXX` → `+7XXXXXXXXXX`)
 * для ссылок `t.me` / `wa.me`, не портя международные номера с `+` (например `+81…`, `+82…`, `+84…`)
 * и белорусский внутренний формат `8 0XX …`.
 */
internal fun normalizeMessengerPhone(raw: String): String {
    val trimmed = raw.trim()
    val digits = trimmed.filter(Char::isDigit)
    if (digits.isEmpty()) return trimmed
    if (trimmed.startsWith("+")) return "+$digits"
    if (digits.length == 11 && digits.startsWith("8") && !digits.startsWith("80")) {
        return "+7${digits.substring(1)}"
    }
    if (digits.length == 11 && digits.startsWith("7")) {
        return "+$digits"
    }
    return trimmed
}

internal fun safeHttpUrl(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) trimmed
    else "https://$trimmed"
}

private val telegramUrlRegex = Regex(
    """^(?:https?://)?(?:www\.)?(?:t\.me|telegram\.me)/([A-Za-z0-9_+][A-Za-z0-9_/+-]*?)(?:[?#].*)?/*$""",
    RegexOption.IGNORE_CASE,
)

internal fun extractTelegramHandle(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.startsWith("@") && trimmed.length > 1 && trimmed.drop(1).all { it.isLetterOrDigit() || it == '_' }) {
        return trimmed.drop(1)
    }
    return telegramUrlRegex.matchEntire(trimmed)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
}

internal fun BusinessCard.telegram(): String? = websites.firstNotNullOfOrNull(::extractTelegramHandle)

private fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.common_no_app_for_action), Toast.LENGTH_SHORT).show()
    }
}

private fun copy(context: Context, value: String) {
    runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.contact_clipboard_label), value))
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, context.getString(R.string.common_copied), Toast.LENGTH_SHORT).show()
    }
}

/** Открывает системную форму нового контакта с заполненными полями (разрешения не нужны). */
private fun saveToContacts(context: Context, contact: BusinessCard) {
    val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        if (contact.fullName.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, contact.fullName)
        if (contact.company.isNotBlank()) putExtra(ContactsContract.Intents.Insert.COMPANY, contact.company)
        if (contact.position.isNotBlank()) putExtra(ContactsContract.Intents.Insert.JOB_TITLE, contact.position)
        if (contact.address.isNotBlank()) putExtra(ContactsContract.Intents.Insert.POSTAL, contact.address)
        if (contact.note.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NOTES, contact.note)
        val data = ArrayList<ContentValues>()
        contact.phones.forEach { phone ->
            val number = dialable(phone)
            if (number.isNotEmpty()) {
                data += ContentValues().apply {
                    put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    put(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    put(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        if (phone.contains("факс", ignoreCase = true)) ContactsContract.CommonDataKinds.Phone.TYPE_FAX_WORK else ContactsContract.CommonDataKinds.Phone.TYPE_WORK,
                    )
                }
            }
        }
        contact.emails.forEach { email ->
            data += ContentValues().apply {
                put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Email.ADDRESS, email)
                put(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_WORK)
            }
        }
        contact.websites.forEach { site ->
            data += ContentValues().apply {
                put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Website.URL, site)
            }
        }
        putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, data)
    }
    open(context, intent)
}

/** Делится визиткой обычным текстом — открывается в любом мессенджере. */
private fun share(context: Context, contact: BusinessCard) {
    val text = buildString {
        appendLine(contact.title)
        if (contact.position.isNotBlank()) appendLine(contact.position)
        if (contact.company.isNotBlank() && contact.fullName.isNotBlank()) appendLine(contact.company)
        contact.phones.forEach { appendLine(it) }
        contact.emails.forEach { appendLine(it) }
        contact.websites.forEach { appendLine(it) }
        if (contact.address.isNotBlank()) appendLine(contact.address)
    }.trim()
    open(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), context.getString(R.string.contact_share_title)))
}
