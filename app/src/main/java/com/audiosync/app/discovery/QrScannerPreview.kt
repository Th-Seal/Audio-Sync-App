package com.audiosync.app.discovery

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.audiosync.app.protocol.SessionJoinInfo
import java.util.concurrent.Executors

@Composable
fun QrScannerPreview(
    modifier: Modifier = Modifier,
    onJoinInfoDetected: (SessionJoinInfo) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(context) }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var boundProvider: ProcessCameraProvider? = null
        var handled = false

        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
            boundProvider = provider

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .apply {
                    setAnalyzer(executor) { imageProxy ->
                        try {
                            if (!handled && imageProxy.planes.isNotEmpty()) {
                                val yPlane = imageProxy.planes[0]
                                val buffer = yPlane.buffer
                                val rowStride = yPlane.rowStride
                                val width = imageProxy.width
                                val height = imageProxy.height
                                val yBytes = ByteArray(width * height)
                                if (rowStride == width) {
                                    buffer.get(yBytes, 0, yBytes.size)
                                } else {
                                    val rowData = ByteArray(rowStride)
                                    for (row in 0 until height) {
                                        buffer.position(row * rowStride)
                                        val copyLen = minOf(width, buffer.remaining())
                                        buffer.get(rowData, 0, copyLen)
                                        System.arraycopy(rowData, 0, yBytes, row * width, copyLen)
                                    }
                                }
                                val decoded = QrCodeCodec.decodeLuminance(yBytes, width, height)
                                val info = decoded?.let { SessionJoinInfo.fromUri(it) }
                                if (info != null) {
                                    handled = true
                                    ContextCompat.getMainExecutor(context).execute {
                                        onJoinInfoDetected(info)
                                    }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }
                }

            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            runCatching { boundProvider?.unbindAll() }
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}
