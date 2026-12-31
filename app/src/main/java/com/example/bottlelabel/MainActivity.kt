package com.example.bottlelabel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

@Serializable data class PointDto(val x: Float, val y: Float)
@Serializable data class StrokeDto(val points: List<PointDto>, val colorArgb: Int, val width: Float)
@Serializable data class TextDto(val text: String, val x: Float, val y: Float,
    val colorArgb: Int, val fontSize: Float, val rotation: Float, val scale: Float)
@Serializable data class ImageDto(val x: Float, val y: Float, val w: Float, val h: Float, val path: String)
@Serializable data class ProjectDto(
    val backgroundColorArgb: Int, val widthMm: Float, val heightMm: Float, val dpi: Int,
    val strokes: List<StrokeDto>, val texts: List<TextDto>, val images: List<ImageDto> = emptyList()
)

data class Stroke(val points: List<Offset>, val color: Color, val width: Float)
data class TextElement(val text: String, val position: Offset, val color: Color,
    val fontSize: Float, val rotation: Float = 0f, val scale: Float = 1f)
data class ImageElement(val bitmap: Bitmap, val position: Offset, val width: Float, val height: Float)

data class LabelTemplate(
    val name: String, val widthMm: Float, val heightMm: Float,
    val bg: Color, val accent: Color,
    val defaultTitle: String, val defaultSubtitle: String,
    val defaultStrength: String, val defaultVolume: String, val defaultYear: String
)

object Templates {
    val all = listOf(
        LabelTemplate("Вино", 100f, 70f, Color(0xFFFDF6E3), Color(0xFF7B1E1E), "ВИНО", "Домашнє", "12%", "0.75 л", "2024"),
        LabelTemplate("Пиво", 90f, 60f, Color(0xFFFFF8E1), Color(0xFFB07D2B), "ПИВО", "Світле", "4.5%", "0.5 л", "2024"),
        LabelTemplate("Самогон", 100f, 70f, Color(0xFFEFEBE9), Color(0xFF3E2723), "САМОГОН", "Домашній", "40%", "0.5 л", "2024"),
        LabelTemplate("Бурбон", 100f, 70f, Color(0xFFFFF3E0), Color(0xFF6D4C41), "BOURBON", "Straight Whiskey", "45%", "0.7 л", "2024"),
        LabelTemplate("Віскі", 100f, 70f, Color(0xFFF5E6CC), Color(0xFF4E342E), "WHISKY", "Single Malt", "40%", "0.7 л", "2024"),
        LabelTemplate("Ром", 100f, 70f, Color(0xFFFFF8E1), Color(0xFF8D6E63), "RUM", "Aged 7 Years", "40%", "0.7 л", "2024"),
        LabelTemplate("Джин", 100f, 70f, Color(0xFFE8F5E9), Color(0xFF2E7D32), "GIN", "London Dry", "43%", "0.7 л", "2024"),
        LabelTemplate("Текіла", 100f, 70f, Color(0xFFFFFDE7), Color(0xFF33691E), "TEQUILA", "Blanco", "38%", "0.7 л", "2024"),
        LabelTemplate("Коньяк", 100f, 70f, Color(0xFFFFF3E0), Color(0xFFBF360C), "COGNAC", "VSOP", "40%", "0.7 л", "2024"),
        LabelTemplate("Горілка", 100f, 70f, Color(0xFFF5F5F5), Color(0xFF263238), "VODKA", "Premium", "40%", "0.5 л", "2024"),
        LabelTemplate("Настоянка", 100f, 70f, Color(0xFFF3E5F5), Color(0xFF6A1B9A), "НАСТОЯНКА", "На травах", "25%", "0.5 л", "2024")
    )
}

class LabelViewModel : ViewModel() {
    val strokes = mutableStateListOf<Stroke>()
    val texts = mutableStateListOf<TextElement>()
    val images = mutableStateListOf<ImageElement>()

    var backgroundColor = Color.White
    var selectedColor = Color.Black
    var brushWidth = 12f
    var mode = Mode.DRAW
    var labelWidthMm = 100f
    var labelHeightMm = 70f
    var dpi = 300

    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()

    data class Snapshot(val strokes: List<Stroke>, val texts: List<TextElement>, val images: List<ImageElement>)
    enum class Mode { DRAW, TEXT, ERASE, BARCODE, QR }

    fun snapshot() {
        undoStack.addLast(Snapshot(strokes.toList(), texts.toList(), images.toList()))
        if (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val last = undoStack.removeLast()
        redoStack.addLast(Snapshot(strokes.toList(), texts.toList(), images.toList()))
        strokes.clear(); strokes.addAll(last.strokes)
        texts.clear(); texts.addAll(last.texts)
        images.clear(); images.addAll(last.images)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(Snapshot(strokes.toList(), texts.toList(), images.toList()))
        strokes.clear(); strokes.addAll(next.strokes)
        texts.clear(); texts.addAll(next.texts)
        images.clear(); images.addAll(next.images)
    }

    fun canvasWidthPx(): Int = (labelWidthMm / 25.4f * dpi).toInt().coerceIn(200, 4000)
    fun canvasHeightPx(): Int = (labelHeightMm / 25.4f * dpi).toInt().coerceIn(200, 4000)

    fun clearAll() {
        snapshot()
        strokes.clear(); texts.clear(); images.clear()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { LabelApp() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelApp(vm: LabelViewModel = viewModel()) {
    val context = LocalContext.current
    var textDialog by remember { mutableStateOf<Offset?>(null) }
    var barcodeDialog by remember { mutableStateOf<Pair<Offset, Boolean>?>(null) }
    var textInput by remember { mutableStateOf("") }
    var fontSizeInput by remember { mutableStateOf("48") }
    var rotationInput by remember { mutableStateOf("0") }
    var scaleInput by remember { mutableStateOf("1.0") }
    var barcodeInput by remember { mutableStateOf("") }
    var showTemplates by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<LabelTemplate?>(null) }
    var tTitle by remember { mutableStateOf("") }
    var tSubtitle by remember { mutableStateOf("") }
    var tStrength by remember { mutableStateOf("") }
    var tVolume by remember { mutableStateOf("") }
    var tYear by remember { mutableStateOf("") }
    var showSize by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    var sizeW by remember { mutableStateOf("") }
    var sizeH by remember { mutableStateOf("") }
    var sizeDpi by remember { mutableStateOf("") }
    var projectName by remember { mutableStateOf("project1") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            try {
                val bmp = context.contentResolver.openInputStream(it)?.use { s -> BitmapFactory.decodeStream(s) }
                if (bmp != null) {
                    vm.snapshot()
                    vm.images.add(ImageElement(bmp, Offset(0f, 0f), vm.canvasWidthPx().toFloat() * 0.5f, vm.canvasHeightPx().toFloat() * 0.5f))
                    Toast.makeText(context, "Зображення додано", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Помилка зображення", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val palette = listOf(Color.Black, Color.White, Color.Red, Color(0xFFE91E63),
        Color(0xFF9C27B0), Color(0xFF3F51B5), Color(0xFF2196F3), Color(0xFF00BCD4),
        Color(0xFF4CAF50), Color(0xFFFFC107), Color(0xFFFF9800), Color(0xFF795548))

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Етикетка v2.0") }, actions = {
            IconButton(onClick = { vm.undo() }) { Icon(Icons.Default.Undo, "Undo") }
            IconButton(onClick = { vm.redo() }) { Icon(Icons.Default.Redo, "Redo") }
            IconButton(onClick = {
                sizeW = vm.labelWidthMm.toString(); sizeH = vm.labelHeightMm.toString()
                sizeDpi = vm.dpi.toString(); showSize = true
            }) { Icon(Icons.Default.Straighten, "Розмір") }
            IconButton(onClick = { showTemplates = true }) { Icon(Icons.Default.Dashboard, "Шаблони") }
            IconButton(onClick = { imagePicker.launch("image/*") }) { Icon(Icons.Default.Image, "Фон") }
            IconButton(onClick = { showProjects = true }) { Icon(Icons.Default.Folder, "Проєкти") }
            IconButton(onClick = { printLabel(context, vm) }) { Icon(Icons.Default.Print, "Друк") }
            IconButton(onClick = {
                val f = exportPng(context, vm)
                Toast.makeText(context, "PNG: ${f.absolutePath}", Toast.LENGTH_LONG).show()
            }) { Icon(Icons.Default.Save, "PNG") }
            IconButton(onClick = {
                val f = exportPdf(context, vm)
                Toast.makeText(context, "PDF: ${f.absolutePath}", Toast.LENGTH_LONG).show()
            }) { Icon(Icons.Default.Share, "PDF") }
            IconButton(onClick = { vm.clearAll() }) { Icon(Icons.Default.Delete, "Очистити") }
        })

        Text("Розмір: ${vm.labelWidthMm}×${vm.labelHeightMm} мм @ ${vm.dpi} DPI",
            fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp).border(1.dp, Color.Gray)) {
            LabelCanvas(vm = vm,
                onRequestText = { textDialog = it },
                onRequestBarcode = { offset, isQr -> barcodeDialog = offset to isQr },
                modifier = Modifier.fillMaxSize())
        }

        LazyRow(modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { ToolButton("Олівець", Icons.Default.Edit, vm.mode == LabelViewModel.Mode.DRAW) { vm.mode = LabelViewModel.Mode.DRAW } }
            item { ToolButton("Текст", Icons.Default.TextFields, vm.mode == LabelViewModel.Mode.TEXT) { vm.mode = LabelViewModel.Mode.TEXT } }
            item { ToolButton("Гумка", Icons.Default.Clear, vm.mode == LabelViewModel.Mode.ERASE) { vm.mode = LabelViewModel.Mode.ERASE } }
            item { ToolButton("Штрих-код", Icons.Default.ViewWeek, vm.mode == LabelViewModel.Mode.BARCODE) { vm.mode = LabelViewModel.Mode.BARCODE } }
            item { ToolButton("QR", Icons.Default.QrCode, vm.mode == LabelViewModel.Mode.QR) { vm.mode = LabelViewModel.Mode.QR } }
        }

        LazyRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(palette) { c ->
                Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(c)
                    .border(if (vm.selectedColor == c) 3.dp else 1.dp,
                        if (vm.selectedColor == c) Color.Blue else Color.Gray, CircleShape)
                    .clickable { vm.selectedColor = c })
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Товщина: ${vm.brushWidth.toInt()}", fontSize = 12.sp)
            Slider(value = vm.brushWidth, onValueChange = { vm.brushWidth = it },
                valueRange = 2f..60f, modifier = Modifier.padding(start = 8.dp).weight(1f))
        }
    }

    if (textDialog != null) {
        AlertDialog(
            onDismissRequest = { textDialog = null },
            title = { Text("Текст") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(textInput, { textInput = it }, label = { Text("Текст") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(fontSizeInput, { fontSizeInput = it }, label = { Text("Розмір шрифту") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(rotationInput, { rotationInput = it }, label = { Text("Поворот (°)") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(scaleInput, { scaleInput = it }, label = { Text("Масштаб (1.0)") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (textInput.isNotBlank()) {
                        vm.snapshot()
                        vm.texts.add(TextElement(textInput, textDialog!!, vm.selectedColor,
                            fontSizeInput.toFloatOrNull() ?: 48f,
                            rotationInput.toFloatOrNull() ?: 0f,
                            scaleInput.toFloatOrNull() ?: 1f))
                    }
                    textDialog = null; textInput = ""
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { textDialog = null; textInput = "" }) { Text("Скасувати") } }
        )
    }

    if (barcodeDialog != null) {
        val (offset, isQr) = barcodeDialog!!
        AlertDialog(
            onDismissRequest = { barcodeDialog = null },
            title = { Text(if (isQr) "QR-код" else "Штрих-код EAN-13") },
            text = {
                OutlinedTextField(barcodeInput, { barcodeInput = it },
                    label = { Text(if (isQr) "Текст / URL" else "13 цифр") })
            },
            confirmButton = {
                TextButton(onClick = {
                    val content = barcodeInput.trim()
                    if (content.isNotEmpty()) {
                        val bmp = if (isQr) BarcodeGenerator.qr(content)
                                  else BarcodeGenerator.ean13(content)
                        if (bmp != null) {
                            vm.snapshot()
                            vm.images.add(ImageElement(bmp, offset, bmp.width.toFloat(), bmp.height.toFloat()))
                        } else Toast.makeText(context, "Некоректний код", Toast.LENGTH_SHORT).show()
                    }
                    barcodeDialog = null; barcodeInput = ""
                }) { Text("Додати") }
            },
            dismissButton = { TextButton(onClick = { barcodeDialog = null; barcodeInput = "" }) { Text("Скасувати") } }
        )
    }

    if (showSize) {
        AlertDialog(
            onDismissRequest = { showSize = false },
            title = { Text("Розмір етикетки") },
            text = {
                Column {
                    OutlinedTextField(sizeW, { sizeW = it }, label = { Text("Ширина (мм)") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(sizeH, { sizeH = it }, label = { Text("Висота (мм)") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(sizeDpi, { sizeDpi = it }, label = { Text("DPI (300)") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.labelWidthMm = sizeW.toFloatOrNull() ?: vm.labelWidthMm
                    vm.labelHeightMm = sizeH.toFloatOrNull() ?: vm.labelHeightMm
                    vm.dpi = sizeDpi.toIntOrNull() ?: vm.dpi
                    showSize = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showSize = false }) { Text("Скасувати") } }
        )
    }

    if (showTemplates && selectedTemplate == null) {
        AlertDialog(
            onDismissRequest = { showTemplates = false },
            title = { Text("Оберіть шаблон") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Templates.all.forEach { tpl ->
                        TextButton(onClick = {
                            selectedTemplate = tpl
                            tTitle = tpl.defaultTitle; tSubtitle = tpl.defaultSubtitle
                            tStrength = tpl.defaultStrength; tVolume = tpl.defaultVolume
                            tYear = tpl.defaultYear
                        }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(tpl.name, fontWeight = FontWeight.Bold)
                                Text("${tpl.defaultTitle} • ${tpl.defaultStrength} • ${tpl.defaultVolume}",
                                    fontSize = 12.sp, color = Color.Gray)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTemplates = false }) { Text("Закрити") } }
        )
    }

    if (selectedTemplate != null) {
        val tpl = selectedTemplate!!
        AlertDialog(
            onDismissRequest = { selectedTemplate = null; showTemplates = false },
            title = { Text("Налаштувати: ${tpl.name}") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(tTitle, { tTitle = it }, label = { Text("Назва") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(tSubtitle, { tSubtitle = it }, label = { Text("Підзаголовок") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(tStrength, { tStrength = it }, label = { Text("Міцність (%)") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(tVolume, { tVolume = it }, label = { Text("Об'єм (л)") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(tYear, { tYear = it }, label = { Text("Рік") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.snapshot()
                    vm.strokes.clear(); vm.texts.clear(); vm.images.clear()
                    vm.backgroundColor = tpl.bg
                    vm.labelWidthMm = tpl.widthMm; vm.labelHeightMm = tpl.heightMm
                    vm.selectedColor = tpl.accent
                    val w = vm.canvasWidthPx().toFloat(); val h = vm.canvasHeightPx().toFloat()
                    vm.texts.add(TextElement(tTitle, Offset(w * 0.5f - tTitle.length * 18f, h * 0.35f), tpl.accent, 72f))
                    vm.texts.add(TextElement(tSubtitle, Offset(w * 0.5f - tSubtitle.length * 8f, h * 0.50f), tpl.accent, 36f))
                    vm.texts.add(TextElement("Міцність: $tStrength", Offset(w * 0.10f, h * 0.78f), tpl.accent, 28f))
                    vm.texts.add(TextElement("Об'єм: $tVolume", Offset(w * 0.10f, h * 0.90f), tpl.accent, 28f))
                    vm.texts.add(TextElement(tYear, Offset(w * 0.78f, h * 0.90f), tpl.accent, 28f))
                    selectedTemplate = null; showTemplates = false
                    Toast.makeText(context, "Шаблон: ${tpl.name}", Toast.LENGTH_SHORT).show()
                }) { Text("Застосувати") }
            },
            dismissButton = { TextButton(onClick = { selectedTemplate = null }) { Text("Назад") } }
        )
    }

    if (showProjects) {
        var projects by remember { mutableStateOf(ProjectIO.list(context)) }
        AlertDialog(
            onDismissRequest = { showProjects = false },
            title = { Text("Проєкти") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(projectName, { projectName = it }, label = { Text("Назва файлу") })
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        ProjectIO.save(context, vm, projectName)
                        projects = ProjectIO.list(context)
                        Toast.makeText(context, "Збережено: $projectName", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.fillMaxWidth()) { Text("Зберегти") }
                    Spacer(Modifier.height(12.dp))
                    Text("Збережені:", fontWeight = FontWeight.Bold)
                    projects.forEach { name ->
                        TextButton(onClick = {
                            if (ProjectIO.load(context, vm, name)) {
                                Toast.makeText(context, "Завантажено: $name", Toast.LENGTH_SHORT).show()
                                showProjects = false
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text(name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showProjects = false }) { Text("Закрити") } }
        )
    }
}

@Composable
fun ToolButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(8.dp)) {
        Icon(icon, label)
        Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun LabelCanvas(vm: LabelViewModel, onRequestText: (Offset) -> Unit,
    onRequestBarcode: (Offset, Boolean) -> Unit, modifier: Modifier = Modifier) {
    var redraw by remember { mutableStateOf(0) }
    var currentPoints by remember { mutableStateOf(listOf<Offset>()) }

    Box(modifier = modifier.background(vm.backgroundColor)
        .pointerInput(vm.mode) {
            detectDragGestures(
                onDragStart = { if (vm.mode == LabelViewModel.Mode.DRAW || vm.mode == LabelViewModel.Mode.ERASE) currentPoints = listOf(it) },
                onDrag = { change, _ ->
                    if (vm.mode == LabelViewModel.Mode.DRAW || vm.mode == LabelViewModel.Mode.ERASE) {
                        change.consume(); currentPoints = currentPoints + change.position; redraw++
                    }
                },
                onDragEnd = {
                    if (currentPoints.size > 1) {
                        if (vm.mode == LabelViewModel.Mode.DRAW) {
                            vm.snapshot(); vm.strokes.add(Stroke(currentPoints, vm.selectedColor, vm.brushWidth))
                        } else if (vm.mode == LabelViewModel.Mode.ERASE) eraseAt(currentPoints, vm)
                        redraw++
                    }
                    currentPoints = emptyList()
                })
        }
        .pointerInput(vm.mode) {
            detectTapGestures { offset ->
                when (vm.mode) {
                    LabelViewModel.Mode.TEXT -> onRequestText(offset)
                    LabelViewModel.Mode.BARCODE -> onRequestBarcode(offset, false)
                    LabelViewModel.Mode.QR -> onRequestBarcode(offset, true)
                    else -> {}
                }
            }
        }) {
        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
            drawRect(color = vm.backgroundColor)
            vm.images.forEach { img ->
                drawImage(image = img.bitmap.asImageBitmap(),
                    dstOffset = androidx.compose.ui.unit.IntOffset(img.position.x.toInt(), img.position.y.toInt()),
                    dstSize = IntSize(img.width.toInt(), img.height.toInt()))
            }
            vm.strokes.forEach { s ->
                if (s.points.size > 1) {
                    val path = Path().apply {
                        moveTo(s.points.first().x, s.points.first().y)
                        s.points.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    drawPath(path, s.color, style = Stroke(s.width, cap = StrokeCap.Round))
                }
            }
            if (currentPoints.size > 1) {
                val path = Path().apply {
                    moveTo(currentPoints.first().x, currentPoints.first().y)
                    currentPoints.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(path, if (vm.mode == LabelViewModel.Mode.ERASE) vm.backgroundColor else vm.selectedColor,
                    style = Stroke(vm.brushWidth, cap = StrokeCap.Round))
            }
            vm.texts.forEach { t ->
                val paint = android.graphics.Paint().apply {
                    color = t.color.toArgbInt(); textSize = t.fontSize * t.scale
                    isAntiAlias = true; isFakeBoldText = true
                }
                drawContext.canvas.nativeCanvas.apply {
                    save(); rotate(t.rotation, t.position.x, t.position.y)
                    drawText(t.text, t.position.x, t.position.y, paint); restore()
                }
            }
        }
    }
}

private fun eraseAt(points: List<Offset>, vm: LabelViewModel) {
    val r = vm.brushWidth * 1.5f
    val toRemove = vm.strokes.filter { s ->
        s.points.any { p -> points.any { ep ->
            val dx = p.x - ep.x; val dy = p.y - ep.y; sqrt(dx * dx + dy * dy) < r
        } }
    }
    if (toRemove.isNotEmpty()) { vm.snapshot(); vm.strokes.removeAll(toRemove) }
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

object BarcodeGenerator {
    fun generate(content: String, format: BarcodeFormat, w: Int, h: Int): Bitmap? = try {
        val m: BitMatrix = MultiFormatWriter().encode(content, format, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (x in 0 until w) for (y in 0 until h)
            bmp.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        bmp
    } catch (e: Exception) { null }
    fun ean13(code: String, w: Int = 400, h: Int = 160) = generate(code, BarcodeFormat.EAN_13, w, h)
    fun qr(code: String, size: Int = 400) = generate(code, BarcodeFormat.QR_CODE, size, size)
}

fun renderToBitmap(vm: LabelViewModel, w: Int, h: Int): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(vm.backgroundColor.toArgbInt())
    vm.images.forEach { img ->
        c.drawBitmap(img.bitmap, null, android.graphics.Rect(
            img.position.x.toInt(), img.position.y.toInt(),
            (img.position.x + img.width).toInt(), (img.position.y + img.height).toInt()), null)
    }
    vm.strokes.forEach { s ->
        if (s.points.size > 1) {
            val p = Paint().apply { color = s.color.toArgbInt(); strokeWidth = s.width
                style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; isAntiAlias = true }
            val path = android.graphics.Path().apply {
                moveTo(s.points.first().x, s.points.first().y)
                s.points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            c.drawPath(path, p)
        }
    }
    vm.texts.forEach { t ->
        val p = Paint().apply { color = t.color.toArgbInt(); textSize = t.fontSize * t.scale
            isAntiAlias = true; isFakeBoldText = true }
        c.save(); c.rotate(t.rotation, t.position.x, t.position.y)
        c.drawText(t.text, t.position.x, t.position.y, p); c.restore()
    }
    return bmp
}

fun exportPng(context: Context, vm: LabelViewModel): File {
    val bmp = renderToBitmap(vm, vm.canvasWidthPx(), vm.canvasHeightPx())
    val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
    val file = File(dir, "label_${System.currentTimeMillis()}.png")
    FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file
}

fun exportPdf(context: Context, vm: LabelViewModel): File {
    val w = vm.canvasWidthPx(); val h = vm.canvasHeightPx()
    val bmp = renderToBitmap(vm, w, h)
    val pdf = PdfDocument()
    val page = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
    page.canvas.drawBitmap(bmp, 0f, 0f, null)
    pdf.finishPage(page)
    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
    val file = File(dir, "label_${System.currentTimeMillis()}.pdf")
    FileOutputStream(file).use { pdf.writeTo(it) }
    pdf.close()
    return file
}

fun printLabel(context: Context, vm: LabelViewModel) {
    val w = vm.canvasWidthPx(); val h = vm.canvasHeightPx()
    val bmp = renderToBitmap(vm, w, h)
    val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
    val jobName = "Етикетка_${System.currentTimeMillis()}"
    pm.print(jobName, object : PrintDocumentAdapter() {
        override fun onLayout(old: PrintAttributes?, new: PrintAttributes?,
            cancel: CancellationSignal?, cb: LayoutResultCallback, extras: Bundle?) {
            val info = PrintDocumentInfo.Builder(jobName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO).setPageCount(1).build()
            cb.onLayoutFinished(info, true)
        }
        override fun onWrite(pages: Array<out PageRange>?, dest: ParcelFileDescriptor,
            cancel: CancellationSignal?, cb: WriteResultCallback) {
            val pdf = PdfDocument()
            val pg = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
            pg.canvas.drawBitmap(bmp, 0f, 0f, null)
            pdf.finishPage(pg)
            FileOutputStream(dest.fileDescriptor).use { pdf.writeTo(it) }
            pdf.close()
            cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        }
    }, PrintAttributes.Builder().build())
}

object ProjectIO {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun save(context: Context, vm: LabelViewModel, name: String): File {
        val dto = ProjectDto(
            backgroundColorArgb = vm.backgroundColor.toArgbInt(),
            widthMm = vm.labelWidthMm, heightMm = vm.labelHeightMm, dpi = vm.dpi,
            strokes = vm.strokes.map { s ->
                StrokeDto(s.points.map { PointDto(it.x, it.y) }, s.color.toArgbInt(), s.width)
            },
            texts = vm.texts.map { t ->
                TextDto(t.text, t.position.x, t.position.y, t.color.toArgbInt(),
                    t.fontSize, t.rotation, t.scale)
            }
        )
        val file = File(context.filesDir, "$name.json")
        file.writeText(json.encodeToString(dto))
        return file
    }

    fun load(context: Context, vm: LabelViewModel, name: String): Boolean {
        val file = File(context.filesDir, "$name.json")
        if (!file.exists()) return false
        val dto = json.decodeFromString<ProjectDto>(file.readText())
        vm.strokes.clear(); vm.texts.clear(); vm.images.clear()
        vm.backgroundColor = Color(dto.backgroundColorArgb)
        vm.labelWidthMm = dto.widthMm; vm.labelHeightMm = dto.heightMm; vm.dpi = dto.dpi
        dto.strokes.forEach { s ->
            vm.strokes.add(Stroke(s.points.map { Offset(it.x, it.y) }, Color(s.colorArgb), s.width))
        }
        dto.texts.forEach { t ->
            vm.texts.add(TextElement(t.text, Offset(t.x, t.y), Color(t.colorArgb),
                t.fontSize, t.rotation, t.scale))
        }
        return true
    }

    fun list(context: Context): List<String> =
        context.filesDir.listFiles { f -> f.extension == "json" }?.map { it.nameWithoutExtension } ?: emptyList()
}
