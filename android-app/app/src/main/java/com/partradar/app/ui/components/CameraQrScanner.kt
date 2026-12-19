package com.partradar.app.ui.components

import android.util.Log
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class CameraScanOutput(
    val barcodeRaw: String? = null,
    val ocrText: String? = null,
    val fromManualCapture: Boolean = false
)

@OptIn(ExperimentalGetImage::class)
@Composable
fun CameraQrScanner(
    paused: Boolean,
    torchEnabled: Boolean,
    captureNonce: Int,
    resetCooldownNonce: Int = 0,
    ignore1DBarcode: Boolean = false,
    reticleColor: Color,
    onScanResult: (CameraScanOutput) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentPaused by rememberUpdatedState(paused)
    val currentIgnore1D by rememberUpdatedState(ignore1DBarcode)
    val currentOnResult by rememberUpdatedState(onScanResult)

    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    val lastScanTime = remember { AtomicLong(0L) }
    val lastScanKey = remember { AtomicReference("") }
    val unpauseGraceUntil = remember { AtomicLong(0L) }
    var wasPaused by remember { mutableStateOf(paused) }
    var handledCaptureNonce by remember { mutableIntStateOf(captureNonce) }
    var handledResetNonce by remember { mutableIntStateOf(resetCooldownNonce) }
    val pendingManualCapture = remember { AtomicBoolean(false) }

    LaunchedEffect(paused) {
        // 弹窗关闭（刚入库）时给 1.2 秒移开袋子的缓冲，并刷新同码冷却计时
        if (wasPaused && !paused) {
            val now = System.currentTimeMillis()
            unpauseGraceUntil.set(now + 1200L)
            lastScanTime.set(now)
        }
        wasPaused = paused
    }

    LaunchedEffect(resetCooldownNonce) {
        if (resetCooldownNonce != handledResetNonce) {
            handledResetNonce = resetCooldownNonce
            lastScanKey.set("")
            lastScanTime.set(0L)
            unpauseGraceUntil.set(System.currentTimeMillis() + 300L)
        }
    }

    LaunchedEffect(captureNonce) {
        if (captureNonce != handledCaptureNonce) {
            handledCaptureNonce = captureNonce
            pendingManualCapture.set(true)
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScanner = remember {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_DATA_MATRIX,
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_CODE_39,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_PDF417
            )
            .build()
        BarcodeScanning.getClient(options)
    }
    val textRecognizer = remember {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    LaunchedEffect(boundCamera, torchEnabled) {
        try {
            boundCamera?.cameraControl?.enableTorch(torchEnabled)
        } catch (_: Exception) {
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                barcodeScanner.close()
                textRecognizer.close()
                analysisExecutor.shutdown()
            } catch (_: Exception) {
            }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }

                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener({
                    try {
                        val cameraProvider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                            val isManual = pendingManualCapture.getAndSet(false)
                            if (currentPaused && !isManual) {
                                imageProxy.close()
                                return@setAnalyzer
                            }
                            val mediaImage = imageProxy.image
                            if (mediaImage == null) {
                                imageProxy.close()
                                return@setAnalyzer
                            }
                            val inputImage = InputImage.fromMediaImage(
                                mediaImage,
                                imageProxy.imageInfo.rotationDegrees
                            )

                            barcodeScanner.process(inputImage)
                                .addOnSuccessListener { barcodes ->
                                    // 优先取二维码 / DataMatrix；焊接定位模式下自动扫码忽略干扰一维条码
                                    val bestBarcode = pickPreferredBarcode(
                                        barcodes = barcodes,
                                        allow1D = isManual || !currentIgnore1D
                                    )
                                    val rawCode = bestBarcode?.rawValue?.trim().takeIf { !it.isNullOrEmpty() }

                                    val now = System.currentTimeMillis()
                                    val prevTime = lastScanTime.get()
                                    val gracePassed = now >= unpauseGraceUntil.get()
                                    val globalCooldownPassed = now - prevTime > 1200L
                                    val sameCodeCooldownPassed = rawCode != lastScanKey.get() || now - prevTime > 6000L
                                    val shouldRunOcr = isManual || (
                                        rawCode != null && gracePassed && globalCooldownPassed && sameCodeCooldownPassed
                                    )

                                    if (!shouldRunOcr) {
                                        imageProxy.close()
                                        return@addOnSuccessListener
                                    }

                                    // 配对码或标准立创商城结构化二维码无需跑 OCR（避免 OCR 干扰并大幅提速）
                                    val isStructuredLcscQr = rawCode != null && (
                                        rawCode.contains("pc:", ignoreCase = true) ||
                                            rawCode.contains("\"pc\"", ignoreCase = true)
                                        )
                                    if (!isManual && rawCode != null && (
                                            rawCode.contains("partradar", ignoreCase = true) ||
                                                isStructuredLcscQr
                                            )
                                    ) {
                                        lastScanKey.set(rawCode)
                                        lastScanTime.set(now)
                                        imageProxy.close()
                                        currentOnResult(CameraScanOutput(barcodeRaw = rawCode, ocrText = null))
                                        return@addOnSuccessListener
                                    }

                                    // 同步对同一帧运行离线中文 OCR，提取阻值/容值/封装/数量
                                    textRecognizer.process(inputImage)
                                        .addOnSuccessListener { visionText ->
                                            val ocr = visionText.text.trim().takeIf { it.isNotEmpty() }
                                            if (rawCode != null || ocr != null || isManual) {
                                                lastScanKey.set(rawCode ?: ocr?.take(24).orEmpty())
                                                lastScanTime.set(System.currentTimeMillis())
                                                currentOnResult(
                                                    CameraScanOutput(
                                                        barcodeRaw = rawCode,
                                                        ocrText = ocr,
                                                        fromManualCapture = isManual
                                                    )
                                                )
                                            }
                                        }
                                        .addOnFailureListener { e ->
                                            Log.w("CameraQrScanner", "OCR failed, falling back to barcode", e)
                                            if (rawCode != null) {
                                                lastScanKey.set(rawCode)
                                                lastScanTime.set(System.currentTimeMillis())
                                                currentOnResult(CameraScanOutput(barcodeRaw = rawCode, ocrText = null))
                                            }
                                        }
                                        .addOnCompleteListener {
                                            imageProxy.close()
                                        }
                                }
                                .addOnFailureListener { e ->
                                    Log.w("CameraQrScanner", "Barcode process failed", e)
                                    imageProxy.close()
                                }
                        }

                        cameraProvider.unbindAll()
                        boundCamera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    } catch (e: Exception) {
                        Log.e("CameraQrScanner", "Camera bind failed", e)
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            }
        )

        // Wide sticker-shaped scanning frame (fits both QR code and printed label text)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val boxW = size.width * 0.84f
            val boxH = (boxW * 0.68f).coerceAtMost(size.height * 0.42f)
            val left = (size.width - boxW) / 2f
            val top = (size.height - boxH) / 2.25f
            drawRoundRect(
                color = reticleColor,
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
                style = Stroke(width = 3.dp.toPx())
            )
        }
    }
}

private fun pickPreferredBarcode(barcodes: List<Barcode>, allow1D: Boolean): Barcode? {
    if (barcodes.isEmpty()) return null
    val valid = barcodes.filter { !it.rawValue.isNullOrBlank() }
    if (valid.isEmpty()) return null
    // 1. 优先二维码 / DataMatrix / PDF417
    valid.firstOrNull {
        it.format == Barcode.FORMAT_QR_CODE ||
            it.format == Barcode.FORMAT_DATA_MATRIX ||
            it.format == Barcode.FORMAT_PDF417
    }?.let { return it }
    // 2. 否则仅在允许时回退到一维条形码（如淘宝标签或手动拍标签）
    return if (allow1D) valid.first() else null
}
