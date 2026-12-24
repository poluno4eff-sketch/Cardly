package ru.cardly.mobile.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import ru.cardly.mobile.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.cardly.mobile.data.CardImages
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Обрезка фото карты или визитки: четыре угла можно тянуть пальцем (с выравниванием перспективы),
 * поворот на 90°. При открытии рамка сама встаёт по краям карты, если их удалось найти.
 * Нужна, когда сканер документов Google на телефоне недоступен.
 */
@Composable
fun CropDialog(uri: Uri, onDone: (Uri) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var corners by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(uri) {
        val loaded = withContext(Dispatchers.IO) { CardImages.decodeUri(context, uri) }
        if (loaded == null) { onCancel(); return@LaunchedEffect }
        bitmap = loaded
        corners = withContext(Dispatchers.Default) { CardEdges.detect(loaded) } ?: CardEdges.inset(loaded)
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Text(
                stringResource(R.string.crop_hint),
                Modifier.fillMaxWidth().padding(16.dp), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                val image = bitmap
                if (image == null || corners.size != 4) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    val density = LocalDensity.current
                    val boxW = with(density) { maxWidth.toPx() }
                    val boxH = with(density) { maxHeight.toPx() }
                    val scale = min(boxW / image.width, boxH / image.height)
                    val shownW = image.width * scale
                    val shownH = image.height * scale
                    val left = (boxW - shownW) / 2f
                    val top = (boxH - shownH) / 2f
                    val touch = with(density) { 44.dp.toPx() }
                    Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    ComposeCanvas(
                        Modifier.fillMaxSize().pointerInput(image) {
                            var active = -1
                            detectDragGestures(
                                onDragStart = { start ->
                                    active = corners.indices.minByOrNull { i ->
                                        val p = corners[i]; hypot(left + p.x * scale - start.x, top + p.y * scale - start.y)
                                    }?.takeIf { i ->
                                        val p = corners[i]; hypot(left + p.x * scale - start.x, top + p.y * scale - start.y) < touch * 1.6f
                                    } ?: -1
                                },
                                onDragEnd = { active = -1 },
                                onDrag = { change, drag ->
                                    if (active >= 0) {
                                        change.consume()
                                        val p = corners[active]
                                        val moved = Offset(
                                            (p.x + drag.x / scale).coerceIn(0f, image.width.toFloat()),
                                            (p.y + drag.y / scale).coerceIn(0f, image.height.toFloat()),
                                        )
                                        val updated = corners.toMutableList().also { it[active] = moved }
                                        if (CardEdges.isConvexQuad(updated)) corners = updated
                                    }
                                },
                            )
                        },
                    ) {
                        val pts = corners.map { Offset(left + it.x * scale, top + it.y * scale) }
                        val quad = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                        // Затемняем всё, что будет обрезано.
                        val shade = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(androidx.compose.ui.geometry.Rect(left, top, left + shownW, top + shownH))
                            addPath(quad)
                        }
                        drawPath(shade, Color.Black.copy(alpha = 0.55f))
                        drawPath(quad, Color.White, style = Stroke(width = 2.dp.toPx()))
                        pts.forEach {
                            drawCircle(Color(0xFF2F80FF), radius = 13.dp.toPx(), center = it)
                            drawCircle(Color.White, radius = 13.dp.toPx(), center = it, style = Stroke(width = 2.5.dp.toPx()))
                        }
                    }
                }
                if (busy) CircularProgressIndicator(color = Color.White)
            }
            Row(
                Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel), color = Color.White, fontSize = 16.sp) }
                Row {
                    IconButton(onClick = {
                        bitmap?.let { image -> corners = CardEdges.inset(image, 0f) }
                    }) { Icon(Icons.Filled.CropFree, stringResource(R.string.crop_full_frame), tint = Color.White, modifier = Modifier.size(26.dp)) }
                    IconButton(
                        enabled = !busy && bitmap != null && corners.size == 4,
                        onClick = {
                            val image = bitmap ?: return@IconButton
                            val curCorners = corners
                            if (curCorners.size != 4) return@IconButton
                            busy = true
                            scope.launch {
                                val (rotated, nextCorners) = withContext(Dispatchers.Default) {
                                    val r = Bitmap.createBitmap(
                                        image, 0, 0, image.width, image.height,
                                        Matrix().apply { postRotate(90f) }, true,
                                    )
                                    val c = curCorners.map { Offset(image.height - it.y, it.x) }
                                        .let { listOf(it[3], it[0], it[1], it[2]) }
                                    r to c
                                }
                                corners = nextCorners
                                bitmap = rotated
                                busy = false
                            }
                        },
                    ) { Icon(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.crop_rotate), tint = if (!busy && corners.size == 4) Color.White else Color.White.copy(alpha = 0.4f), modifier = Modifier.size(26.dp)) }
                }
                TextButton(enabled = !busy && bitmap != null, onClick = {
                    val image = bitmap ?: return@TextButton
                    busy = true
                    scope.launch {
                        val out = withContext(Dispatchers.Default) {
                            runCatching {
                                val cropped = CardEdges.warp(image, corners)
                                try {
                                    val dir = File(context.cacheDir, "crop").apply { mkdirs() }
                                    dir.listFiles()?.forEach { it.delete() }
                                    val file = File(dir, "crop-${System.currentTimeMillis()}.jpg")
                                    file.outputStream().use { cropped.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                                    Uri.fromFile(file)
                                } finally {
                                    if (cropped !== image) cropped.recycle()
                                }
                            }.getOrNull()
                        }
                        busy = false
                        if (out != null) onDone(out) else onCancel()
                    }
                }) { Text(stringResource(R.string.common_done), color = Color(0xFF5AA9FF), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

/** Поиск краёв карты на фото и выравнивание перспективы — без сторонних библиотек. */
object CardEdges {
    /** Рамка с отступом [fraction] от краёв кадра (порядок углов: ЛВ, ПВ, ПН, ЛН). */
    fun inset(image: Bitmap, fraction: Float = 0.06f): List<Offset> {
        val dx = image.width * fraction; val dy = image.height * fraction
        return listOf(
            Offset(dx, dy), Offset(image.width - dx, dy),
            Offset(image.width - dx, image.height - dy), Offset(dx, image.height - dy),
        )
    }

    /**
     * Ищет карту, которая отличается по цвету от фона (фон — по краям кадра).
     * Берём самое большое связное пятно и его крайние точки как углы. null — если не уверены.
     */
    fun detect(image: Bitmap): List<Offset>? = runCatching {
        val k = 256f / max(image.width, image.height)
        val w = max(16, (image.width * k).toInt()); val h = max(16, (image.height * k).toInt())
        val small = Bitmap.createScaledBitmap(image, w, h, true)
        val px = IntArray(w * h)
        try {
            small.getPixels(px, 0, w, 0, 0, w, h)
        } finally {
            if (small !== image) small.recycle()
        }
        // Цвет фона — медиана по рамке шириной ~3% кадра.
        val band = max(2, min(w, h) / 30)
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (y in 0 until h) for (x in 0 until w) {
            if (x < band || y < band || x >= w - band || y >= h - band) {
                val c = px[y * w + x]; rs += (c shr 16) and 255; gs += (c shr 8) and 255; bs += c and 255
            }
        }
        rs.sort(); gs.sort(); bs.sort()
        val br = rs[rs.size / 2]; val bg = gs[gs.size / 2]; val bb = bs[bs.size / 2]
        // Разброс фона: на пёстром фоне порог выше.
        val spread = (abs(rs[rs.size * 4 / 5] - rs[rs.size / 5]) + abs(gs[gs.size * 4 / 5] - gs[gs.size / 5]) + abs(bs[bs.size * 4 / 5] - bs[bs.size / 5]))
        val threshold = max(60, spread + 40)
        val mask = BooleanArray(w * h) { i ->
            val c = px[i]
            abs(((c shr 16) and 255) - br) + abs(((c shr 8) and 255) - bg) + abs((c and 255) - bb) > threshold
        }
        // Самое большое связное пятно.
        val label = IntArray(w * h)
        var best = 0; var bestSize = 0; var next = 1
        val queue = IntArray(w * h)
        for (start in 0 until w * h) {
            if (!mask[start] || label[start] != 0) continue
            var head = 0; var tail = 0; queue[tail++] = start; label[start] = next; var size = 0
            while (head < tail) {
                val i = queue[head++]; size++
                val x = i % w; val y = i / w
                if (x > 0 && mask[i - 1] && label[i - 1] == 0) { label[i - 1] = next; queue[tail++] = i - 1 }
                if (x < w - 1 && mask[i + 1] && label[i + 1] == 0) { label[i + 1] = next; queue[tail++] = i + 1 }
                if (y > 0 && mask[i - w] && label[i - w] == 0) { label[i - w] = next; queue[tail++] = i - w }
                if (y < h - 1 && mask[i + w] && label[i + w] == 0) { label[i + w] = next; queue[tail++] = i + w }
            }
            if (size > bestSize) { bestSize = size; best = next }
            next++
        }
        val total = w * h
        if (bestSize < total * 0.12 || bestSize > total * 0.95) return@runCatching null
        // Углы — крайние точки пятна по диагоналям.
        var tl = Offset.Zero; var tr = Offset.Zero; var brc = Offset.Zero; var bl = Offset.Zero
        var minSum = Int.MAX_VALUE; var maxSum = Int.MIN_VALUE; var minDiff = Int.MAX_VALUE; var maxDiff = Int.MIN_VALUE
        for (i in 0 until total) {
            if (label[i] != best) continue
            val x = i % w; val y = i / w
            if (x + y < minSum) { minSum = x + y; tl = Offset(x.toFloat(), y.toFloat()) }
            if (x + y > maxSum) { maxSum = x + y; brc = Offset(x.toFloat(), y.toFloat()) }
            if (x - y > maxDiff) { maxDiff = x - y; tr = Offset(x.toFloat(), y.toFloat()) }
            if (x - y < minDiff) { minDiff = x - y; bl = Offset(x.toFloat(), y.toFloat()) }
        }
        val quad = listOf(tl, tr, brc, bl)
        // Пятно должно быть похоже на четырёхугольник: площадь углов ≈ площадь пятна.
        val area = abs((0 until 4).sumOf { j ->
            val a = quad[j]; val b = quad[(j + 1) % 4]; (a.x * b.y - b.x * a.y).toDouble()
        }) / 2.0
        if (area < bestSize * 0.75 || area > bestSize * 1.35) return@runCatching null
        quad.map { Offset((it.x + 0.5f) / k, (it.y + 0.5f) / k) }
    }.getOrNull()

    /** Проверяет, что 4 угла образуют строго выпуклый несамопересекающийся четырёхугольник. */
    fun isConvexQuad(pts: List<Offset>): Boolean {
        if (pts.size != 4) return false
        var sign = 0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1f) return false
            val curSign = if (cross > 0f) 1 else -1
            if (sign == 0) sign = curSign else if (sign != curSign) return false
        }
        return true
    }

    /** Вырезает четырёхугольник [corners] и выпрямляет его в прямоугольник. */
    fun warp(image: Bitmap, corners: List<Offset>): Bitmap {
        val (tl, tr, br, bl) = corners
        var w = max(dist(tl, tr), dist(bl, br))
        var h = max(dist(tl, bl), dist(tr, br))
        val limit = 2200f / max(w, h)
        if (limit < 1f) { w *= limit; h *= limit }
        val outW = max(1, w.toInt()); val outH = max(1, h.toInt())
        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(
            floatArrayOf(tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y), 0,
            floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat()), 0, 4,
        )
        if (!ok) return image.copy(Bitmap.Config.ARGB_8888, false)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(image, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    private fun dist(a: Offset, b: Offset) = hypot(a.x - b.x, a.y - b.y)
}
