package ru.cardly.mobile.cards

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.TextFields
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.io.File
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ru.cardly.mobile.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.cardly.core.barcode.canEncodeBarcode
import ru.cardly.core.barcode.guessBarcodeFormat
import ru.cardly.core.model.BarcodeFormat
import ru.cardly.core.model.Card
import ru.cardly.core.model.CardColors
import ru.cardly.mobile.data.CardImages
import ru.cardly.mobile.data.rememberImage
import ru.cardly.mobile.home.CARD_RATIO
import ru.cardly.mobile.home.visual
import ru.cardly.mobile.scan.ScanValue
import ru.cardly.mobile.scan.decodeBarcode
import ru.cardly.mobile.scan.rememberBarcodeScanner
import ru.cardly.mobile.scan.rememberDocumentScanner
import ru.cardly.mobile.scan.rememberImagePicker
import ru.cardly.mobile.scan.rememberPhotoPicker
import ru.cardly.mobile.ui.Brand
import ru.cardly.mobile.ui.CardlyField
import ru.cardly.mobile.ui.CardlyMenu
import ru.cardly.mobile.ui.ChipButton
import ru.cardly.mobile.ui.GradientPill
import ru.cardly.mobile.ui.MenuRow
import ru.cardly.mobile.ui.Panel
import ru.cardly.mobile.ui.PanelDivider
import ru.cardly.mobile.ui.PanelRow
import ru.cardly.mobile.ui.PanelSwitch
import ru.cardly.mobile.ui.photoFrame
import ru.cardly.mobile.ui.safeTopPadding

/** Черновик карты для редактора. [stagedImage] — новое фото, ещё не сохранённое. */
data class CardDraft(
    val source: Card? = null,
    val name: String = source?.name.orEmpty(),
    val number: String = source?.barcodeValue.orEmpty(),
    val format: BarcodeFormat? = source?.barcodeFormat,
    val note: String = source?.note.orEmpty(),
    val favorite: Boolean = source?.favorite ?: false,
    val showName: Boolean = source?.showName ?: true,
    val colorArgb: Int? = source?.colorArgb,
    val stagedImage: String? = null,
    val removeImage: Boolean = false,
    val stagedBack: String? = null,
    val removeBack: Boolean = false,
)

private val selectableFormats = listOf(
    BarcodeFormat.CODE_128,
    BarcodeFormat.EAN_13,
    BarcodeFormat.EAN_8,
    BarcodeFormat.QR_CODE,
    BarcodeFormat.PDF_417,
    BarcodeFormat.AZTEC,
    BarcodeFormat.DATA_MATRIX,
    BarcodeFormat.CODE_39,
    BarcodeFormat.CODE_93,
    BarcodeFormat.UPC_A,
    BarcodeFormat.UPC_E,
    BarcodeFormat.ITF,
    BarcodeFormat.CODABAR,
)

fun formatTitle(context: android.content.Context, format: BarcodeFormat): String = when (format) {
    BarcodeFormat.CODE_128 -> "Code 128"; BarcodeFormat.CODE_39 -> "Code 39"; BarcodeFormat.CODE_93 -> "Code 93"
    BarcodeFormat.CODABAR -> "Codabar"; BarcodeFormat.EAN_13 -> "EAN-13"; BarcodeFormat.EAN_8 -> "EAN-8"
    BarcodeFormat.ITF -> "ITF"; BarcodeFormat.UPC_A -> "UPC-A"; BarcodeFormat.UPC_E -> "UPC-E"
    BarcodeFormat.QR_CODE -> context.getString(R.string.card_format_qr); BarcodeFormat.DATA_MATRIX -> "Data Matrix"; BarcodeFormat.PDF_417 -> "PDF417"
    BarcodeFormat.AZTEC -> "Aztec"; BarcodeFormat.UNKNOWN -> context.getString(R.string.card_format_unknown)
}

/**
 * Редактор карты. Поддерживает сохранение черновика при process death, выбор формата кода,
 * scrim под названием на превью и подтверждение выхода с несохранёнными правками.
 */
@Composable
fun CardEditorScreen(
    saving: Boolean,
    initial: CardDraft,
    otherCards: List<Card>,
    onClose: () -> Unit,
    onSave: (CardDraft, BarcodeFormat) -> Unit,
    onDelete: ((Card, List<String?>) -> Unit)?,
    resolvedSource: Card? = initial.source,
    sourceLoading: Boolean = false,
) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val latestSource by rememberUpdatedState(resolvedSource)
    val restoredFlag = remember { booleanArrayOf(false) }
    val saver = remember {
        Saver<CardDraft, List<Any?>>(
            save = { d ->
                listOf(
                    d.name, d.number, d.format?.name, d.note, d.favorite, d.showName,
                    d.stagedImage, d.removeImage, d.stagedBack, d.removeBack, d.colorArgb,
                )
            },
            restore = { l ->
                restoredFlag[0] = true
                CardDraft(
                    source = latestSource,
                    name = l[0] as String,
                    number = l[1] as String,
                    format = (l[2] as String?)?.let { name -> BarcodeFormat.entries.firstOrNull { it.name == name } },
                    note = l[3] as String,
                    favorite = l[4] as Boolean,
                    showName = l[5] as Boolean,
                    stagedImage = l[6] as String?,
                    removeImage = l[7] as Boolean,
                    stagedBack = l[8] as String?,
                    removeBack = l[9] as Boolean,
                    colorArgb = l.getOrNull(10) as Int?,
                )
            },
        )
    }
    var draft by rememberSaveable(stateSaver = saver) { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var formatMenu by remember { mutableStateOf(false) }

    // Подхватываем исходную карту из Room после пересоздания процесса, чтобы сохранение обновляло её, а не создавало дубликат.
    LaunchedEffect(resolvedSource) {
        if (resolvedSource != null && draft.source?.id != resolvedSource.id) {
            draft = if (!restoredFlag[0] && initial.source == null) {
                CardDraft(source = resolvedSource)
            } else {
                draft.copy(source = resolvedSource)
            }
        }
    }
    // Если временное фото в cacheDir исчезло за время выгрузки процесса — мягко сбрасываем ссылку.
    LaunchedEffect(Unit) {
        val checkFront = draft.stagedImage
        val checkBack = draft.stagedBack
        if (checkFront != null || checkBack != null) {
            val (frontOk, backOk) = withContext(Dispatchers.IO) {
                (checkFront == null || File(checkFront).isFile) to (checkBack == null || File(checkBack).isFile)
            }
            if (!frontOk || !backOk) {
                draft = draft.copy(
                    stagedImage = if (frontOk) draft.stagedImage else null,
                    stagedBack = if (backOk) draft.stagedBack else null,
                )
            }
        }
    }

    val baseline = remember(initial, resolvedSource) {
        if (initial.source == null && resolvedSource != null) CardDraft(source = resolvedSource) else initial
    }
    val dirty = draft != baseline

    fun discardAndClose() {
        val frontToDelete = draft.stagedImage
        val backToDelete = draft.stagedBack
        scope.launch(Dispatchers.IO) {
            CardImages.delete(frontToDelete)
            CardImages.delete(backToDelete)
        }
        onClose()
    }

    fun requestClose() {
        if (saving) return
        if (dirty) confirmDiscard = true else discardAndClose()
    }
    BackHandler(onBack = ::requestClose)

    val sides = rememberPagerState { 2 }

    fun applyScan(scan: ScanValue) {
        draft = draft.copy(number = scan.value, format = scan.format)
    }

    fun useImage(staged: String?, back: Boolean) {
        if (staged == null) {
            Toast.makeText(context, resources.getString(R.string.card_image_open_failed), Toast.LENGTH_SHORT).show(); return
        }
        val oldStaged = if (back) draft.stagedBack else draft.stagedImage
        if (oldStaged != null) scope.launch(Dispatchers.IO) { CardImages.delete(oldStaged) }
        draft = if (back) {
            draft.copy(stagedBack = staged, removeBack = false)
        } else {
            draft.copy(stagedImage = staged, removeImage = false)
        }
        if (draft.number.isBlank()) scope.launch {
            val found = withContext(Dispatchers.Default) { CardImages.load(staged, 2000)?.let { decodeBarcode(context, it) } }
            if (found != null && draft.number.isBlank()) {
                applyScan(found)
                Toast.makeText(context, resources.getString(R.string.card_number_found_toast), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val scanner = rememberBarcodeScanner(::applyScan)
    val codeFromImage = rememberImagePicker { uri ->
        busy = true
        scope.launch {
            val found = withContext(Dispatchers.Default) { CardImages.decodeUri(context, uri)?.let { decodeBarcode(context, it) } }
            busy = false
            if (found != null) applyScan(found) else Toast.makeText(context, resources.getString(R.string.card_code_not_found_toast), Toast.LENGTH_LONG).show()
        }
    }
    val photoCamera = rememberDocumentScanner(pages = 2) { uris ->
        scope.launch {
            val staged = withContext(Dispatchers.IO) { uris.take(2).map { CardImages.stage(context, it) } }
            if (staged.size >= 2) {
                useImage(staged[0], back = false); useImage(staged[1], back = true)
            } else useImage(staged.firstOrNull(), back = sides.currentPage == 1)
        }
    }
    val photoGallery = rememberPhotoPicker { uri ->
        scope.launch { useImage(withContext(Dispatchers.IO) { CardImages.stage(context, uri) }, back = sides.currentPage == 1) }
    }

    val autoFormat = remember(draft.number) { guessBarcodeFormat(draft.number) }
    val chosenFormat = draft.format ?: autoFormat
    val number = if (draft.format == null) draft.number.trim() else draft.number
    val fits = remember(number, chosenFormat) { canEncodeBarcode(number, chosenFormat) }
    val duplicate = remember(draft.number, otherCards) {
        draft.number.trim().takeIf { it.isNotEmpty() }?.let { n -> otherCards.firstOrNull { it.barcodeValue.equals(n, ignoreCase = true) } }
    }

    val imagePath = draft.stagedImage ?: draft.source?.frontImagePath?.takeUnless { draft.removeImage }
    val image by rememberImage(imagePath, 1080)
    val backPath = draft.stagedBack ?: draft.source?.backImagePath?.takeUnless { draft.removeBack }
    val backImage by rememberImage(backPath, 1080)
    val canSave = draft.name.isNotBlank() && fits && !busy && !sourceLoading

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeTopPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::requestClose) { Icon(Icons.Filled.Close, stringResource(R.string.common_close)) }
            Text(stringResource(if (draft.source == null) R.string.card_new_title else R.string.card_edit_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            GradientPill(stringResource(R.string.common_save), enabled = !saving && canSave, modifier = Modifier.padding(end = 8.dp)) {
                onSave(draft.copy(name = draft.name.trim(), number = number, note = draft.note.trim()), chosenFormat)
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val defaultCardName = stringResource(R.string.card_default_name)
            val visual = Card(
                id = "",
                name = draft.name.ifBlank { defaultCardName },
                barcodeValue = "",
                colorArgb = draft.colorArgb,
                createdAt = 0,
                updatedAt = 0,
            ).visual()
            HorizontalPager(state = sides, pageSpacing = 12.dp, modifier = Modifier.fillMaxWidth()) { page ->
                val bitmap = if (page == 0) image else backImage
                Box(
                    Modifier.fillMaxWidth().aspectRatio(CARD_RATIO).clip(RoundedCornerShape(22.dp)).photoFrame(22.dp)
                        .background(
                            if (page == 0) Brush.linearGradient(visual.colors)
                            else androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.surfaceContainerHigh),
                        ),
                ) {
                    if (bitmap != null) {
                        Image(bitmap.asImageBitmap(), stringResource(if (page == 0) R.string.card_front_side else R.string.card_back_side), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        if (page == 0 && draft.showName) Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.65f), 0.5f to Color.Transparent),
                            ),
                        )
                    } else {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.DocumentScanner, null, Modifier.size(40.dp), tint = if (page == 0) Color.White.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                stringResource(if (page == 0) R.string.card_add_photo_hint else R.string.card_back_photo_hint),
                                color = if (page == 0) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    if (page == 0 && (bitmap == null || draft.showName)) Text(
                        draft.name, Modifier.align(Alignment.TopStart).padding(18.dp),
                        color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ChipButton(Icons.Filled.DocumentScanner, stringResource(R.string.common_camera), Modifier.weight(1f)) { photoCamera() }
                ChipButton(Icons.Filled.Image, stringResource(R.string.common_gallery), Modifier.weight(1f)) { photoGallery() }
                val currentHasImage = if (sides.currentPage == 0) image != null else backImage != null
                if (currentHasImage) Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable {
                            if (sides.currentPage == 0) {
                                val old = draft.stagedImage
                                if (old != null) scope.launch(Dispatchers.IO) { CardImages.delete(old) }
                                draft = draft.copy(stagedImage = null, removeImage = true)
                            } else {
                                val old = draft.stagedBack
                                if (old != null) scope.launch(Dispatchers.IO) { CardImages.delete(old) }
                                draft = draft.copy(stagedBack = null, removeBack = true)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Delete, stringResource(R.string.card_remove_photo), tint = Brand.danger) }
            }

            CardlyField(
                draft.name, { draft = draft.copy(name = it) }, stringResource(R.string.card_store_name),
                capitalization = KeyboardCapitalization.Words,
            )
            CardlyField(
                draft.number, { draft = draft.copy(number = it) }, stringResource(R.string.card_number),
                keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters,
                isError = number.isNotBlank() && !fits,
                supportingText = when {
                    draft.number.isBlank() -> stringResource(R.string.card_number_hint)
                    !fits -> stringResource(R.string.card_number_mismatch, formatTitle(context, chosenFormat))
                    duplicate != null -> stringResource(R.string.card_duplicate_warning, duplicate.name)
                    else -> null
                },
                trailing = {
                    Row {
                        IconButton(onClick = { codeFromImage() }) {
                            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Filled.ImageSearch, stringResource(R.string.card_code_from_image))
                        }
                        IconButton(onClick = scanner) { Icon(Icons.Filled.QrCodeScanner, stringResource(R.string.card_scan), tint = MaterialTheme.colorScheme.primary) }
                    }
                },
            )

            // Селектор формата штрихкода: Авто + все поддерживаемые форматы.
            Panel {
                Box {
                    val autoTitle = stringResource(R.string.card_format_auto, formatTitle(context, autoFormat))
                    val subtitle = if (draft.format == null) autoTitle else formatTitle(context, draft.format!!)
                    PanelRow(Icons.Filled.QrCode2, Brand.violet, stringResource(R.string.card_barcode_format), subtitle, onClick = { formatMenu = true })
                    CardlyMenu(formatMenu, { formatMenu = false }) {
                        MenuRow(autoTitle, selected = draft.format == null) {
                            formatMenu = false
                            draft = draft.copy(format = null)
                        }
                        selectableFormats.forEach { fmt ->
                            MenuRow(formatTitle(context, fmt), selected = draft.format == fmt) {
                                formatMenu = false
                                draft = draft.copy(format = fmt)
                            }
                        }
                    }
                }
                if (image != null) {
                    PanelDivider()
                    PanelSwitch(Icons.Filled.TextFields, Brand.cyan, stringResource(R.string.card_show_name_over_photo), null, draft.showName) {
                        draft = draft.copy(showName = it)
                    }
                }
                PanelDivider()
                CardColorPicker(
                    selectedArgb = draft.colorArgb,
                    onSelect = { draft = draft.copy(colorArgb = it) },
                )
            }

            CardlyField(draft.note, { draft = draft.copy(note = it) }, stringResource(R.string.card_note), singleLine = false, minLines = 1)

            if (draft.source != null && onDelete != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .clickable { onDelete(draft.source!!, listOf(draft.stagedImage, draft.stagedBack)) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Filled.Delete, null, tint = Brand.danger)
                    Text(stringResource(R.string.card_delete_button), Modifier.padding(start = 8.dp), color = Brand.danger, fontWeight = FontWeight.SemiBold)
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

@Composable
private fun CardColorPicker(
    selectedArgb: Int?,
    onSelect: (Int?) -> Unit,
) {
    val accent = selectedArgb?.let(::Color) ?: Brand.cyan
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Palette, null, Modifier.size(19.dp), tint = accent) }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(stringResource(R.string.card_color_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (selectedArgb == null) R.string.card_color_auto else R.string.card_color_custom),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "auto") {
                val selected = selectedArgb == null
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape,
                        )
                        .clickable { onSelect(null) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        stringResource(R.string.card_color_auto),
                        Modifier.size(19.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(CardColors.PRESETS, key = { it }) { preset ->
                val selected = selectedArgb == preset
                val gradient = CardColors.gradientForCustomColor(preset)
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(gradient.startArgb), Color(gradient.endArgb))))
                        .then(
                            if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            else Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                        )
                        .clickable { onSelect(preset) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(Icons.Filled.Check, stringResource(R.string.card_color_custom), Modifier.size(20.dp), tint = Color.White)
                    }
                }
            }
        }
    }
}
