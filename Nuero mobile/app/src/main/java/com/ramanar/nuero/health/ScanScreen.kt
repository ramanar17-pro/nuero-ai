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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.ramanar.nuero.NueroLog
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

private val Glow = Color(0xFF8AE6FF)

/**
 * Nuero Health's food scanner: the back camera full screen, a frame and a moving scan line, and one
 * small picture a second sent to the conversation. Pictures stay in memory only; nothing is saved.
 */
@Composable
fun ScanScreen(owner: LifecycleOwner, listening: Boolean, onTalk: () -> Unit, onClose: () -> Unit) {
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
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) {
            CameraPreview(owner, onCamera = { camera = it }, onDark = { dark = it })
            ScanOverlay()
            // Low light: the torch, and a hint when the picture is too dark to see the food.
            Text(if (torch) "🔦 Torch off" else "🔦 Torch", color = Glow, fontSize = 16.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(20.dp).clickable {
                    torch = !torch
                    camera?.cameraControl?.enableTorch(torch)
                }.padding(8.dp))
            if (dark && !torch) {
                Text("It's too dark, sir. Tap the torch.", color = Color(0xFFFFC857), fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.Center).padding(top = 260.dp))
            }
        } else {
            Text("Nuero needs the camera to see your food. Pictures are never saved.",
                color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center).padding(32.dp))
        }
        Text("✕", color = Color.White, fontSize = 28.sp,
            modifier = Modifier.align(Alignment.TopEnd).padding(20.dp).clickable { onClose() }.padding(8.dp))
        Column(modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Show me your food, sir", color = Color.White, fontSize = 20.sp)
            if (!listening) {
                Text("Tap here to talk to Nuero", color = Glow, fontSize = 15.sp,
                    modifier = Modifier.padding(top = 12.dp).clickable { onTalk() }.padding(8.dp))
            }
        }
    }
}

@Composable
private fun CameraPreview(owner: LifecycleOwner, onCamera: (Camera) -> Unit, onDark: (Boolean) -> Unit) {
    val context = LocalContext.current
    val analyzer = remember { Executors.newSingleThreadExecutor { Thread(it, "nuero-scan") } }
    val gate = remember { FrameGate() }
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
                        if (!gate.ready()) return@use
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

/** A frame in the middle and a glowing line moving top to bottom over it. */
@Composable
private fun ScanOverlay() {
    val sweep by rememberInfiniteTransition(label = "scan").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Reverse), label = "line")
    Canvas(modifier = Modifier.fillMaxSize()) {
        val side = size.width * 0.78f
        val left = (size.width - side) / 2
        val top = (size.height - side) / 2.2f
        drawRoundRect(Glow.copy(alpha = 0.9f), Offset(left, top), Size(side, side), CornerRadius(28f), style = Stroke(5f))
        val y = top + side * sweep
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Glow.copy(alpha = 0.35f), Color.Transparent), y - 40f, y + 40f),
            Offset(left, y - 40f), Size(side, 80f))
        drawLine(Glow, Offset(left + 8f, y), Offset(left + side - 8f, y), strokeWidth = 4f)
    }
}
