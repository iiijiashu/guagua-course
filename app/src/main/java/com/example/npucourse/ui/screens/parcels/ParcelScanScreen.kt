package com.example.npucourse.ui.screens.parcels

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

/**
 * 快递面单/柜机二维码扫描页：手动触发、扫到首个可用结果即返回并停相机。
 * Bundled ML Kit（离线、无 GMS 依赖）；权限被拒时给引导而不是反复弹窗。
 */
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelScanScreen(
    onResult: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
        permissionDenied = !it
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39,
                    Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX,
                )
                .build()
        )
    }
    DisposableEffect(Unit) { onDispose { scanner.close() } }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("扫描快递条码") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            }
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when {
                !hasPermission && permissionDenied -> {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "需要相机权限才能扫描快递条码",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "扫描仅在本机完成，不会上传画面。你也可以返回后手动输入运单号。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Button(
                            onClick = {
                                val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(android.net.Uri.fromParts("package", context.packageName, null))
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.padding(top = 20.dp),
                        ) { Text("打开系统设置") }
                        OutlinedButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Text("返回手动录入") }
                    }
                }
                !hasPermission -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在请求相机权限…", style = MaterialTheme.typography.bodyMedium)
                }
                else -> Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val providerFuture = ProcessCameraProvider.getInstance(ctx)
                            providerFuture.addListener({
                                val provider = providerFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val analysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                fun analyzeFrames() {
                                    analysis.setAnalyzer(ContextCompat.getMainExecutor(ctx)) { proxy ->
                                        if (scanned) { proxy.close(); return@setAnalyzer }
                                        val media = proxy.image
                                        if (media == null) { proxy.close(); return@setAnalyzer }
                                        val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                                        scanner.process(input)
                                            .addOnSuccessListener { barcodes ->
                                                val value = barcodes.firstNotNullOfOrNull { it.rawValue }
                                                if (value != null && !scanned) {
                                                    scanned = true
                                                    onResult(value)
                                                }
                                            }
                                            .addOnCompleteListener { proxy.close() }
                                    }
                                }
                                analyzeFrames()
                                runCatching {
                                    provider.unbindAll()
                                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        }
                    )
                    // 扫描取景框提示
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(240.dp)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.08f))
                    )
                    Text(
                        "对准快递面单条码或柜机二维码",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(24.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
