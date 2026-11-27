package com.ramanar.nuero.health

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.PasskeyBar
import com.ramanar.nuero.ui.Icons24
import com.ramanar.nuero.ui.LineIcon
import com.ramanar.nuero.ui.LiveOrb
import com.ramanar.nuero.ui.Look
import com.ramanar.nuero.ui.keepTaps
import com.ramanar.nuero.voice.PasskeyPrompt
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Nuero Health's food scanner (design B2): the back camera, a frame and scan line, and the orb with the
 * short answer in a curved black panel. One small picture a second goes to the conversation until the
 * answer is in. Pictures stay in memory only; nothing is saved.
 */
@Composable
fun ScanScreen(
    owner: LifecycleOwner,
    listening: Boolean,
    answer: MealReport?,
    onAnswerTap: () -> Unit,
    onTalk: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var allowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        if (!granted) onClose()
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var dark by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black).keepTaps()) {
        if (allowed) CameraPreview(owner, sending = answer == null, onCamera = { camera = it }, onDark = { dark = it })
        Column(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (allowed) {
                    ScanOverlay(moving = answer == null)
                    // Low light: the torch.
                    Box(
                        Modifier.align(Alignment.TopStart).padding(start = 20.dp, top = 24.dp).height(48.dp)
                            .clip(CircleShape).background(Color.Black).border(1.dp, Look.ScanLine, CircleShape)
                            .clickable(role = Role.Button) {
                                torch = !torch
                                camera?.cameraControl?.enableTorch(torch)
                            }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(if (torch) "Torch off" else "Torch", color = Color.White, fontSize = 15.sp) }
                } else {
                    Text("Nuero needs the camera to see your food. Pictures are never saved.",
                        color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center).padding(32.dp))
                }
                Box(
                    Modifier.align(Alignment.TopEnd).padding(end = 20.dp, top = 24.dp).size(48.dp)
                        .clip(CircleShape).background(Color.Black).border(1.dp, Look.ScanLine, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Close scanner", onClick = onClose)
                        .semantics { contentDescription = "Close scanner" },
                    contentAlignment = Alignment.Center,
                ) { LineIcon(Icons24.CLOSE, Color.White, 20.dp) }
            }
            AnswerPanel(answer, listening, tooDark = dark && !torch, onAnswerTap = onAnswerTap, onTalk = onTalk)
        }
    }
}

/** The curved black panel: the orb, then what to do, or the answer. */
@Composable
private fun AnswerPanel(answer: MealReport?, listening: Boolean, tooDark: Boolean, onAnswerTap: () -> Unit, onTalk: () -> Unit) {
    val askingPasskey by PasskeyPrompt.showing.collectAsState()
    val tap = when {
        askingPasskey -> null
        answer != null -> onAnswerTap
        !listening -> onTalk
        else -> null
    }
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 254.dp)
            .drawBehind {
                // Half an ellipse on top, straight sides below, and a thin line of light along the curve.
                val curve = Rect(0f, 0f, size.width, 88.dp.toPx())
                val panel = Path().apply {
                    arcTo(curve, 180f, 180f, true)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(panel, Color.Black)
                drawArc(Look.Glow, 180f, 180f, false, curve.topLeft, curve.size, style = Stroke(1.dp.toPx()))
            }
            .clickable(enabled = tap != null, interactionSource = remember { MutableInteractionSource() },
                indication = null) { tap?.invoke() }
            .padding(start = 28.dp, end = 28.dp, top = 19.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LiveOrb(90.dp)
        if (askingPasskey) PasskeyBar() else PanelText(answer, listening, tooDark)
    }
}

@Composable
private fun PanelText(answer: MealReport?, listening: Boolean, tooDark: Boolean) {
    Text(
        answer?.shortLine ?: if (tooDark) "It's too dark, ${com.ramanar.nuero.Address.inside}. Tap the torch." else "Show me your food, ${com.ramanar.nuero.Address.inside}",
        color = if (answer == null && tooDark) Look.Warn else Color.White,
        fontSize = 21.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Light,
        textAlign = TextAlign.Center,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 16.dp),
    )
    val small = when {
        answer != null -> if (answer.tomorrow.isEmpty()) "" else "Tomorrow's plan is on your screen."
        !listening -> "Tap here to talk to Nuero"
        else -> ""
    }
    if (small.isNotEmpty()) {
        Text(small, color = if (answer == null) Look.Glow else Look.Grey, fontSize = 13.sp,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun CameraPreview(owner: LifecycleOwner, sending: Boolean, onCamera: (Camera) -> Unit, onDark: (Boolean) -> Unit) {
    val context = LocalContext.current
    val analyzer = remember { Executors.newSingleThreadExecutor { Thread(it, "nuero-scan") } }
    val gate = remember { FrameGate() }
    val send by rememberUpdatedState(sending)  // no more pictures once the answer is in
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
        val view = PreviewView(ctx)
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            runCatching {
                val provider = future.get()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(analyzer) { image ->
                    image.use {
                        if (!send || !gate.ready()) return@use
                        runCatching {
                            val (jpeg, isDark) = toJpeg(it)
                            onDark(isDark)
                            com.ramanar.nuero.Nuero.sendFrame?.invoke(jpeg)
                        }
                    }
                }
                provider.unbindAll()
                onCamera(provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis))
                NueroLog.info("Food scanner camera on")
            }.onFailure { NueroLog.info("Food scanner camera failed: ${it.javaClass.simpleName}") }
        }, ContextCompat.getMainExecutor(ctx))
        view
    })
    DisposableEffect(Unit) {
        onDispose {
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            analyzer.shutdown()
        }
    }
}

/** One camera picture, upright, about 640 px, JPEG quality 70 (in memory only), and whether it's too dark. */
private fun toJpeg(image: ImageProxy): Pair<ByteArray, Boolean> {
    val bitmap = image.toBitmap()
    val (w, h) = ScanFrames.fitWithin(bitmap.width, bitmap.height)
    val matrix = Matrix().apply {
        postScale(w / bitmap.width.toFloat(), h / bitmap.height.toFloat())
        postRotate(image.imageInfo.rotationDegrees.toFloat())
    }
    val small = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    val tiny = Bitmap.createScaledBitmap(small, 32, 32, true)
    val pixels = IntArray(32 * 32).also { tiny.getPixels(it, 0, 32, 0, 0, 32, 32) }
    val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, ScanFrames.JPEG_QUALITY, it) }.toByteArray()
    return jpeg to ScanFrames.isDark(pixels)
}

/** B2's thin frame, with a line of light moving over it until the answer is in. */
@Composable
private fun ScanOverlay(moving: Boolean) {
    val sweep by rememberInfiniteTransition(label = "scan").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Reverse), label = "line")
    Canvas(Modifier.fillMaxSize()) {
        val top = 84.dp.toPx()  // below the Torch and close buttons
        val room = size.height - top - 8.dp.toPx()
        val side = minOf(304.dp.toPx(), size.width - 56.dp.toPx(), room)
        if (side <= 0f) return@Canvas
        val left = (size.width - side) / 2
        val frameTop = top + (room - side) / 2
        drawRoundRect(Color.White.copy(alpha = 0.45f), Offset(left, frameTop), Size(side, side),
            CornerRadius(32.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        if (!moving) return@Canvas
        val y = frameTop + side * sweep
        val band = 10.dp.toPx()
        drawRect(Look.Glow.copy(alpha = 0.18f), Offset(left, y - band), Size(side, band * 2))
        drawLine(Color(0xFFE5FAFF), Offset(left, y), Offset(left + side, y), strokeWidth = 2.5.dp.toPx())
    }
}
