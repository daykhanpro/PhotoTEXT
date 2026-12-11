package com.oraz.phototext

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// ---------- Model ----------
data class TextLayer(
    val text: String = "Ýazgy",
    val x: Float = 0.5f, val y: Float = 0.5f,      // suratyň ölçegine görä (0..1)
    val size: Float = 0.08f,                        // surat giňligine görä
    val rot: Float = 0f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val font: Int = 0,
    val bold: Boolean = true,
    val stroke: Boolean = false,
    val shadow: Boolean = true,
    val bg: Boolean = false,
    val align: Int = 1,
    val alpha: Float = 1f
)

val FONTS = listOf(
    "Adaty" to Typeface.SANS_SERIF,
    "Serif" to Typeface.SERIF,
    "Mono" to Typeface.MONOSPACE,
    "Inçe" to Typeface.create("sans-serif-light", Typeface.NORMAL),
    "Dar" to Typeface.create("sans-serif-condensed", Typeface.NORMAL),
    "Agyr" to Typeface.create("sans-serif-black", Typeface.NORMAL),
    "Ýazuw" to Typeface.create("cursive", Typeface.NORMAL),
    "Oýun" to Typeface.create("casual", Typeface.NORMAL)
)

val PALETTE = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835,
    0xFF43A047, 0xFF00ACC1, 0xFF1E88E5, 0xFF8E24AA, 0xFFD81B60
).map { it.toInt() }

// ---------- Çyzmak (öňünden görmek we eksport üçin birmeňzeş) ----------
fun contrast(c: Int) =
    if (android.graphics.Color.luminance(c) > 0.5f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

fun linesOf(l: TextLayer) = l.text.ifEmpty { " " }.split("\n")

fun paintFor(l: TextLayer, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = l.size * w
    typeface = Typeface.create(FONTS[l.font].second, if (l.bold) Typeface.BOLD else Typeface.NORMAL)
    color = l.color
    alpha = (l.alpha * 255).toInt()
}

fun layerHalf(l: TextLayer, w: Float): Pair<Float, Float> {
    val p = paintFor(l, w)
    val fm = p.fontMetrics
    val lines = linesOf(l)
    val pad = p.textSize * 0.3f
    return (lines.maxOf { p.measureText(it) } / 2 + pad) to ((fm.descent - fm.ascent) * lines.size / 2 + pad / 2)
}

fun drawLayer(c: android.graphics.Canvas, l: TextLayer, w: Float, h: Float, selStroke: Float) {
    val p = paintFor(l, w)
    val fm = p.fontMetrics
    val lh = fm.descent - fm.ascent
    val lines = linesOf(l)
    val bw = lines.maxOf { p.measureText(it) }
    val bh = lh * lines.size
    val pad = p.textSize * 0.3f
    val a = (l.alpha * 255).toInt()
    val box = RectF(-bw / 2 - pad, -bh / 2 - pad / 2, bw / 2 + pad, bh / 2 + pad / 2)

    c.save()
    c.translate(l.x * w, l.y * h)
    c.rotate(l.rot)
    if (l.bg) {
        val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = contrast(l.color); alpha = (a * 0.65f).toInt() }
        c.drawRoundRect(box, pad, pad, bp)
    }
    val sp = if (l.stroke) Paint(p).apply {
        style = Paint.Style.STROKE; strokeWidth = p.textSize * 0.12f
        strokeJoin = Paint.Join.ROUND; color = contrast(l.color); alpha = a
    } else null
    if (l.shadow) (sp ?: p).setShadowLayer(p.textSize * 0.08f, 0f, p.textSize * 0.04f, 0x99000000.toInt())

    lines.forEachIndexed { i, s ->
        val lw = p.measureText(s)
        val x = when (l.align) { 0 -> -bw / 2; 2 -> bw / 2 - lw; else -> -lw / 2 }
        val y = -bh / 2 + i * lh - fm.ascent
        sp?.let { c.drawText(s, x, y, it) }
        c.drawText(s, x, y, p)
    }
    if (selStroke > 0f) {
        val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = selStroke; color = 0xFF7C9CFF.toInt()
            pathEffect = DashPathEffect(floatArrayOf(selStroke * 4, selStroke * 3), 0f)
        }
        c.drawRoundRect(box, pad / 2, pad / 2, dp)
    }
    c.restore()
}

fun hitTest(layers: List<TextLayer>, px: Float, py: Float, w: Float, h: Float): Int {
    for (i in layers.indices.reversed()) {
        val l = layers[i]
        val (hw, hh) = layerHalf(l, w)
        val a = Math.toRadians(-l.rot.toDouble())
        val dx = (px - l.x * w).toDouble()
        val dy = (py - l.y * h).toDouble()
        val rx = dx * cos(a) - dy * sin(a)
        val ry = dx * sin(a) + dy * cos(a)
        if (abs(rx) <= hw.toDouble() && abs(ry) <= hh.toDouble()) return i
    }
    return -1
}

// ---------- Faýl ----------
fun loadBitmap(ctx: Context, uri: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val m = max(info.size.width, info.size.height)
        if (m > 3000) {
            val s = 3000f / m
            d.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
        }
    }

suspend fun saveImage(ctx: Context, src: Bitmap, layers: List<TextLayer>): Uri? = withContext(Dispatchers.IO) {
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    val c = android.graphics.Canvas(out)
    layers.forEach { drawLayer(c, it, out.width.toFloat(), out.height.toFloat(), 0f) }
    val cv = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "PhotoText_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PhotoText")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val r = ctx.contentResolver
    val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return@withContext null
    r.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    cv.clear(); cv.put(MediaStore.Images.Media.IS_PENDING, 0)
    r.update(uri, cv, null, null)
    out.recycle()
    uri
}

fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

// ---------- UI ----------
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF7C9CFF), secondary = Color(0xFFFFB86B),
                    background = Color(0xFF101114), surface = Color(0xFF17181C)
                )
            ) { App() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    val img = remember(bmp) { bmp?.asImageBitmap() }
    val layers = remember { mutableStateListOf<TextLayer>() }
    var sel by remember { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }

    BackHandler(sel >= 0) { sel = -1 }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching { withContext(Dispatchers.IO) { loadBitmap(ctx, uri) } }
                .onSuccess { bmp = it; layers.clear(); sel = -1 }
                .onFailure { toast(ctx, "Surat açylmady") }
            busy = false
        }
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    fun export(share: Boolean) {
        val b = bmp ?: return
        val list = layers.toList()
        busy = true
        scope.launch {
            val uri = runCatching { saveImage(ctx, b, list) }.getOrNull()
            busy = false
            when {
                uri == null -> toast(ctx, "Ýatda saklanmady")
                share -> ctx.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("image/jpeg")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Paýlaş"
                    )
                )
                else -> toast(ctx, "Galereýa saklandy ✓")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Surata Ýazgy", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = pick) { Text("Surat") }
                    if (bmp != null) {
                        IconButton(onClick = { export(false) }) { Icon(Icons.Default.Done, "Sakla") }
                        IconButton(onClick = { export(true) }) { Icon(Icons.Default.Share, "Paýlaş") }
                    }
                }
            )
        },
        floatingActionButton = {
            if (bmp != null && sel < 0) ExtendedFloatingActionButton(
                onClick = { layers.add(TextLayer(y = 0.3f + (layers.size % 5) * 0.1f)); sel = layers.lastIndex },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Ýazgy") }
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                if (img == null) EmptyState(pick) else Editor(img, layers, sel) { sel = it }
                if (busy) CircularProgressIndicator()
            }
            if (sel in layers.indices) Panel(
                l = layers[sel],
                onChange = { layers[sel] = it },
                onDelete = { layers.removeAt(sel); sel = -1 },
                onDone = { sel = -1 }
            )
        }
    }
}

@Composable
fun EmptyState(onPick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Aa", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text("Surat saýlaň we üstüne owadan ýazgy goşuň",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onPick) {
            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Surat saýla")
        }
    }
}

@Composable
fun Editor(img: ImageBitmap, layers: SnapshotStateList<TextLayer>, sel: Int, onSel: (Int) -> Unit) {
    val selPx = with(LocalDensity.current) { 2.dp.toPx() }
    val curSel by rememberUpdatedState(sel)
    val select by rememberUpdatedState(onSel)

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val ratio = img.width.toFloat() / img.height
        val (w, h) = if (maxWidth / maxHeight > ratio) (maxHeight * ratio) to maxHeight
                     else maxWidth to (maxWidth / ratio)

        Canvas(
            Modifier.size(w, h).clip(RoundedCornerShape(4.dp)).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val cw = size.width.toFloat(); val ch = size.height.toFloat()
                    val hit = hitTest(layers, down.position.x, down.position.y, cw, ch)
                    if (hit >= 0) select(hit)
                    val target = if (hit >= 0) hit else curSel
                    var dist = 0f
                    var gestured = false
                    do {
                        val ev = awaitPointerEvent()
                        val zoom = ev.calculateZoom()
                        val rot = ev.calculateRotation()
                        val pan = ev.calculatePan()
                        dist += pan.getDistance()
                        if (zoom != 1f || rot != 0f) gestured = true
                        if (target in layers.indices && (zoom != 1f || rot != 0f || pan != Offset.Zero)) {
                            val l = layers[target]
                            layers[target] = l.copy(
                                x = (l.x + pan.x / cw).coerceIn(0f, 1f),
                                y = (l.y + pan.y / ch).coerceIn(0f, 1f),
                                size = (l.size * zoom).coerceIn(0.015f, 0.6f),
                                rot = l.rot + rot
                            )
                            ev.changes.forEach { it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (hit < 0 && !gestured && dist < viewConfiguration.touchSlop) select(-1)
                }
            }
        ) {
            drawImage(
                image = img,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                filterQuality = FilterQuality.High
            )
            drawIntoCanvas { cv ->
                layers.forEachIndexed { i, l ->
                    drawLayer(cv.nativeCanvas, l, size.width, size.height, if (i == sel) selPx else 0f)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Panel(l: TextLayer, onChange: (TextLayer) -> Unit, onDelete: () -> Unit, onDone: () -> Unit) {
    Surface(tonalElevation = 3.dp, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = l.text, onValueChange = { onChange(l.copy(text = it)) },
                    modifier = Modifier.weight(1f), label = { Text("Ýazgy") }, maxLines = 3
                )
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Poz") }
                IconButton(onClick = onDone) { Icon(Icons.Default.Check, "Taýýar") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PALETTE.forEach { c ->
                    val on = c == l.color
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                            .border(if (on) 3.dp else 1.dp,
                                if (on) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
                            .clickable { onChange(l.copy(color = c)) }
                    )
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FONTS.forEachIndexed { i, f ->
                    FilterChip(selected = l.font == i, onClick = { onChange(l.copy(font = i)) }, label = { Text(f.first) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = l.bold, onClick = { onChange(l.copy(bold = !l.bold)) }, label = { Text("Galyň") })
                FilterChip(selected = l.stroke, onClick = { onChange(l.copy(stroke = !l.stroke)) }, label = { Text("Gyra") })
                FilterChip(selected = l.shadow, onClick = { onChange(l.copy(shadow = !l.shadow)) }, label = { Text("Kölege") })
                FilterChip(selected = l.bg, onClick = { onChange(l.copy(bg = !l.bg)) }, label = { Text("Fon") })
                listOf("⇤", "≡", "⇥").forEachIndexed { i, s ->
                    FilterChip(selected = l.align == i, onClick = { onChange(l.copy(align = i)) }, label = { Text(s) })
                }
            }
            LabeledSlider("Ölçeg", l.size, 0.015f..0.3f) { onChange(l.copy(size = it)) }
            LabeledSlider("Aýlaw", ((l.rot % 360f) + 540f) % 360f - 180f, -180f..180f) { onChange(l.copy(rot = it)) }
            LabeledSlider("Aýdyňlyk", l.alpha, 0.1f..1f) { onChange(l.copy(alpha = it)) }
        }
    }
}

@Composable
fun LabeledSlider(name: String, v: Float, r: ClosedFloatingPointRange<Float>, on: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(84.dp), style = MaterialTheme.typography.labelLarge)
        Slider(value = v.coerceIn(r), onValueChange = on, modifier = Modifier.weight(1f), valueRange = r)
    }
}
