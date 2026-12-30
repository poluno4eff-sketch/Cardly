package ru.cardly.mobile.business

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ru.cardly.mobile.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.cardly.core.model.BusinessCard
import ru.cardly.mobile.data.CardImages
import ru.cardly.mobile.data.rememberImage
import ru.cardly.mobile.home.CARD_RATIO
import ru.cardly.mobile.scan.rememberDocumentScanner
import ru.cardly.mobile.scan.rememberPhotoPicker
import ru.cardly.mobile.ui.Brand
import ru.cardly.mobile.ui.CardlyField
import ru.cardly.mobile.ui.CardlyMenu
import ru.cardly.mobile.ui.ChipButton
import ru.cardly.mobile.ui.GradientPill
import ru.cardly.mobile.ui.MenuRow
import ru.cardly.mobile.ui.photoFrame
import ru.cardly.mobile.ui.safeTopPadding

data class ContactDraft(
    val source: BusinessCard? = null,
    val fullName: String = source?.fullName.orEmpty(),
    val company: String = source?.company.orEmpty(),
    val position: String = source?.position.orEmpty(),
    val phones: List<String> = source?.phones.orEmpty(),
    val emails: List<String> = source?.emails.orEmpty(),
    val websites: List<String> = source?.websites.orEmpty(),
    val address: String = source?.address.orEmpty(),
    val note: String = source?.note.orEmpty(),
    val rawText: String = source?.rawText.orEmpty(),
    val favorite: Boolean = source?.favorite ?: false,
    val stagedFront: String? = null,
    val stagedBack: String? = null,
    val removeFront: Boolean = false,
    val removeBack: Boolean = false,
    val recognize: Boolean = false,
) {
    fun applying(contact: ParsedContact, raw: String): ContactDraft = copy(
        fullName = fullName.ifBlank { contact.fullName },
        company = company.ifBlank { contact.company },
        position = position.ifBlank { contact.position },
        phones = (phones + contact.phones).distinctBy { it.filter(Char::isDigit) },
        emails = (emails + contact.emails).distinctBy(String::lowercase),
        websites = (websites + contact.websites).distinctBy(String::lowercase),
        address = address.ifBlank { contact.address },
        note = note.ifBlank { contact.note },
        rawText = raw.ifBlank { rawText },
    )

    val hasContent: Boolean
        get() = listOf(fullName, company, position, address, note).any(String::isNotBlank) ||
            phones.any(String::isNotBlank) || emails.any(String::isNotBlank) ||
            websites.any(String::isNotBlank) || frontPath != null || backPath != null

    val frontPath: String? get() = stagedFront ?: source?.frontImagePath?.takeUnless { removeFront }
    val backPath: String? get() = stagedBack ?: source?.backImagePath?.takeUnless { removeBack }
}

/** Проверка и правка распознанной визитки. */
@Composable
fun BusinessEditorScreen(
    saving: Boolean,
    initial: ContactDraft,
    onClose: () -> Unit,
    onSave: (ContactDraft) -> Unit,
    onDelete: ((BusinessCard, List<String?>) -> Unit)?,
    resolvedSource: BusinessCard? = initial.source,
    sourceLoading: Boolean = false,
) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val latestSource by rememberUpdatedState(resolvedSource)
    val restoredFlag = remember { booleanArrayOf(false) }
    val saver = remember {
        Saver<ContactDraft, List<Any?>>(
            save = { d ->
                listOf(
                    d.fullName, d.company, d.position, ArrayList(d.phones), ArrayList(d.emails),
                    ArrayList(d.websites), d.address, d.note, d.rawText, d.favorite,
                    d.stagedFront, d.stagedBack, d.removeFront, d.removeBack,
                )
            },
            restore = { l ->
                restoredFlag[0] = true
                @Suppress("UNCHECKED_CAST")
                ContactDraft(
                    source = latestSource,
                    fullName = l[0] as String,
                    company = l[1] as String,
                    position = l[2] as String,
                    phones = (l[3] as ArrayList<String>).toList(),
                    emails = (l[4] as ArrayList<String>).toList(),
                    websites = (l[5] as ArrayList<String>).toList(),
                    address = l[6] as String,
                    note = l[7] as String,
                    rawText = l[8] as String,
                    favorite = l[9] as Boolean,
                    stagedFront = l[10] as String?,
                    stagedBack = l[11] as String?,
                    removeFront = l[12] as Boolean,
                    removeBack = l[13] as Boolean,
                    recognize = false,
                )
            },
        )
    }
    var draft by rememberSaveable(stateSaver = saver) { mutableStateOf(initial) }
    var recognizing by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    // Подхватываем исходную визитку из Room после пересоздания процесса.
    LaunchedEffect(resolvedSource) {
        if (resolvedSource != null && draft.source?.id != resolvedSource.id) {
            draft = if (!restoredFlag[0] && initial.source == null) {
                ContactDraft(source = resolvedSource)
            } else {
                draft.copy(source = resolvedSource)
            }
        }
    }
    LaunchedEffect(Unit) {
        val checkFront = draft.stagedFront
        val checkBack = draft.stagedBack
        if (checkFront != null || checkBack != null) {
            val (frontOk, backOk) = withContext(Dispatchers.IO) {
                (checkFront == null || File(checkFront).isFile) to (checkBack == null || File(checkBack).isFile)
            }
            if (!frontOk || !backOk) {
                draft = draft.copy(
                    stagedFront = if (frontOk) draft.stagedFront else null,
                    stagedBack = if (backOk) draft.stagedBack else null,
                )
            }
        }
    }

    val baseline = remember(initial, resolvedSource) {
        if (initial.source == null && resolvedSource != null) ContactDraft(source = resolvedSource) else initial
    }
    val dirty = draft.copy(recognize = false) != baseline.copy(recognize = false)

    fun discardAndClose() {
        val f = draft.stagedFront
        val b = draft.stagedBack
        scope.launch(Dispatchers.IO) {
            CardImages.delete(f)
            CardImages.delete(b)
        }
        onClose()
    }

    fun requestClose() {
        if (saving) return
        if (dirty) confirmDiscard = true else discardAndClose()
    }
    BackHandler(onBack = ::requestClose)

    fun recognize(paths: List<String>) {
        if (paths.isEmpty()) return
        recognizing = true
        scope.launch {
            val result = runCatching { BusinessCardOcr.recognize(context, paths) }.getOrNull()
            recognizing = false
            if (result == null || (result.contact.isEmpty && result.rawText.isBlank())) {
                Toast.makeText(context, resources.getString(R.string.contact_ocr_failed), Toast.LENGTH_LONG).show()
            } else {
                draft = draft.applying(result.contact, result.rawText)
            }
        }
    }

    LaunchedEffect(Unit) {
        if (initial.recognize) {
            listOfNotNull(initial.stagedFront, initial.stagedBack).takeIf { it.isNotEmpty() }?.let(::recognize)
        }
    }

    val sides = rememberPagerState { 2 }
    var addBackMenu by remember { mutableStateOf(false) }
    var target by rememberSaveable { mutableIntStateOf(0) }

    fun setImages(uris: List<Uri>) {
        val side = target
        scope.launch {
            val staged = withContext(Dispatchers.IO) { uris.take(2).mapNotNull { CardImages.stage(context, it, 2200) } }
            if (staged.isEmpty()) return@launch
            val oldFront = draft.stagedFront
            val oldBack = draft.stagedBack
            draft = if (side == 1) {
                if (oldBack != null) launch(Dispatchers.IO) { CardImages.delete(oldBack) }
                draft.copy(stagedBack = staged[0], removeBack = false)
            } else {
                if (oldFront != null) launch(Dispatchers.IO) { CardImages.delete(oldFront) }
                if (staged.size >= 2) {
                    if (oldBack != null) launch(Dispatchers.IO) { CardImages.delete(oldBack) }
                    draft.copy(stagedFront = staged[0], removeFront = false, stagedBack = staged[1], removeBack = false)
                } else draft.copy(stagedFront = staged[0], removeFront = false)
            }
            if (side == 1 || staged.size >= 2) sides.animateScrollToPage(if (side == 1) 1 else 0)
            recognize(staged)
        }
    }
    val camera = rememberDocumentScanner(pages = 2) { setImages(it) }
    val gallery = rememberPhotoPicker { setImages(listOf(it)) }
    fun takePhoto(side: Int, fromCamera: Boolean) { target = side; if (fromCamera) camera() else gallery() }

    /** Убрать открытую сторону (работает и для единственного лицевого фото). */
    fun removeSide(side: Int) {
        scope.launch {
            if (side == 1) {
                val oldBack = draft.stagedBack
                if (oldBack != null) withContext(Dispatchers.IO) { CardImages.delete(oldBack) }
                draft = draft.copy(stagedBack = null, removeBack = true)
            } else {
                val back = draft.backPath
                val oldFront = draft.stagedFront
                if (oldFront != null) withContext(Dispatchers.IO) { CardImages.delete(oldFront) }
                if (back != null) {
                    val moved = if (draft.stagedBack != null) draft.stagedBack else withContext(Dispatchers.IO) {
                        File(back).takeIf { it.isFile }?.let { CardImages.stage(context, Uri.fromFile(it), 2200) }
                    }
                    draft = draft.copy(stagedFront = moved, removeFront = moved == null, stagedBack = null, removeBack = true)
                } else {
                    draft = draft.copy(stagedFront = null, removeFront = true)
                }
            }
            sides.scrollToPage(0)
        }
    }

    val front by rememberImage(draft.frontPath, 1080)
    val back by rememberImage(draft.backPath, 1080)
    val twoSides = front != null && back != null
    val hasAnyPhoto = draft.frontPath != null || draft.backPath != null

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeTopPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::requestClose) { Icon(Icons.Filled.Close, stringResource(R.string.common_close)) }
            Text(stringResource(if (draft.source == null) R.string.contact_new_title else R.string.contact_edit_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            GradientPill(stringResource(R.string.common_save), enabled = !saving && !sourceLoading && draft.hasContent && !recognizing, modifier = Modifier.padding(end = 8.dp)) {
                onSave(
                    draft.copy(
                        phones = draft.phones.map(String::trim).filter(String::isNotEmpty),
                        emails = draft.emails.map(String::trim).filter(String::isNotEmpty),
                        websites = draft.websites.map(String::trim).filter(String::isNotEmpty),
                    ),
                )
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HorizontalPager(state = sides, userScrollEnabled = twoSides, pageSpacing = 12.dp, modifier = Modifier.fillMaxWidth()) { page ->
                val bitmap = if (page == 0) front else back
                Box(
                    Modifier.fillMaxWidth().aspectRatio(CARD_RATIO).clip(RoundedCornerShape(18.dp)).photoFrame(18.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) Image(bitmap.asImageBitmap(), stringResource(if (page == 0) R.string.card_front_side else R.string.card_back_side), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.DocumentScanner, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.contact_photo_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (recognizing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White)
                            Text(stringResource(R.string.contact_recognizing), color = Color.White, modifier = Modifier.padding(top = 10.dp), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (twoSides) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                repeat(2) { index ->
                    Box(
                        Modifier.padding(horizontal = 4.dp).size(32.dp).clip(RoundedCornerShape(16.dp))
                            .clickable { scope.launch { sides.animateScrollToPage(index) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(if (sides.currentPage == index) 9.dp else 7.dp).clip(RoundedCornerShape(50))
                                .background(
                                    if (sides.currentPage == index) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                ),
                        )
                    }
                }
                Text(
                    stringResource(if (sides.currentPage == 0) R.string.card_front_side else R.string.card_back_side),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val side = if (twoSides) sides.currentPage else 0
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ChipButton(Icons.Filled.DocumentScanner, stringResource(R.string.common_camera), Modifier.weight(1f)) { takePhoto(side, fromCamera = true) }
                ChipButton(Icons.Filled.Image, stringResource(R.string.common_gallery), Modifier.weight(1f)) { takePhoto(side, fromCamera = false) }
                if (if (side == 0) front != null else back != null) {
                    IconButton(onClick = { removeSide(side) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.contact_remove_side), tint = Brand.danger)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (front != null && back == null) Box {
                    Row(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable { addBackMenu = true }.padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.contact_add_back), Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                    CardlyMenu(addBackMenu, { addBackMenu = false }) {
                        MenuRow(stringResource(R.string.common_camera), Icons.Filled.DocumentScanner) { addBackMenu = false; takePhoto(1, fromCamera = true) }
                        MenuRow(stringResource(R.string.common_gallery), Icons.Filled.Image) { addBackMenu = false; takePhoto(1, fromCamera = false) }
                    }
                } else Spacer(Modifier.height(1.dp))

                if (hasAnyPhoto && !recognizing) {
                    Row(
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .clickable { recognize(listOfNotNull(draft.frontPath, draft.backPath)) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.contact_recognize), Modifier.padding(start = 5.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
            if (!recognizing && draft.rawText.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp), tint = Brand.cyan)
                Text(stringResource(R.string.contact_auto_filled), Modifier.padding(start = 6.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            CardlyField(draft.fullName, { draft = draft.copy(fullName = it) }, stringResource(R.string.contact_full_name), leadingIcon = Icons.Filled.Person, capitalization = KeyboardCapitalization.Words)
            CardlyField(draft.position, { draft = draft.copy(position = it) }, stringResource(R.string.contact_position), leadingIcon = Icons.Filled.Work)
            CardlyField(draft.company, { draft = draft.copy(company = it) }, stringResource(R.string.contact_company), leadingIcon = Icons.Filled.Business)

            ListFields(stringResource(R.string.contact_phone), Icons.Filled.Call, draft.phones, KeyboardType.Phone) { draft = draft.copy(phones = it) }
            ListFields(stringResource(R.string.contact_email), Icons.Filled.Email, draft.emails, KeyboardType.Email) { draft = draft.copy(emails = it) }
            ListFields(stringResource(R.string.contact_website), Icons.Filled.Language, draft.websites, KeyboardType.Uri) { draft = draft.copy(websites = it) }

            CardlyField(draft.address, { draft = draft.copy(address = it) }, stringResource(R.string.contact_address), leadingIcon = Icons.Filled.LocationOn, singleLine = false)
            CardlyField(draft.note, { draft = draft.copy(note = it) }, stringResource(R.string.card_note), singleLine = false)

            if (draft.source != null && onDelete != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .clickable { onDelete(draft.source!!, listOf(draft.stagedFront, draft.stagedBack)) }
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Delete, null, tint = Brand.danger)
                    Text(stringResource(R.string.contact_delete_button), Modifier.padding(start = 8.dp), color = Brand.danger, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false },
        title = { Text(stringResource(R.string.common_unsaved_title)) },
        text = { Text(stringResource(R.string.common_unsaved_message)) },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; discardAndClose() }) { Text(stringResource(R.string.common_close), color = Brand.danger) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.common_stay)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

internal fun <T> List<T>.moveItem(from: Int, to: Int): List<T> {
    if (from == to || from !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

@Composable
private fun ListFields(label: String, icon: ImageVector, values: List<String>, keyboard: KeyboardType, onChange: (List<String>) -> Unit) {
    val items = values.ifEmpty { listOf("") }
    val showReorder = items.size > 1
    items.forEachIndexed { index, value ->
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CardlyField(
                value, { text -> onChange(items.toMutableList().also { it[index] = text }) }, label,
                modifier = Modifier.weight(1f),
                leadingIcon = icon, keyboardType = keyboard, capitalization = KeyboardCapitalization.None,
                trailing = if (items.size > 1 || value.isNotBlank()) ({
                    IconButton(onClick = { onChange(items.toMutableList().also { it.removeAt(index) }) }) {
                        Icon(Icons.Filled.Close, stringResource(R.string.common_remove))
                    }
                }) else null,
            )
            if (showReorder) {
                Column(
                    Modifier.padding(top = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val canMoveUp = index > 0
                    val canMoveDown = index < items.lastIndex
                    Box(
                        Modifier.width(36.dp).height(28.dp)
                            .clickable(enabled = canMoveUp) { onChange(items.moveItem(index, index - 1)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            stringResource(R.string.home_move_up),
                            Modifier.size(20.dp),
                            tint = if (canMoveUp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                        )
                    }
                    Box(
                        Modifier.width(36.dp).height(28.dp)
                            .clickable(enabled = canMoveDown) { onChange(items.moveItem(index, index + 1)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            stringResource(R.string.home_move_down),
                            Modifier.size(20.dp),
                            tint = if (canMoveDown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                        )
                    }
                }
            }
        }
    }
    if (items.last().isNotBlank()) Row(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable { onChange(items + "") }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Add, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.contact_add_more, label.lowercase()), Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    }
}
