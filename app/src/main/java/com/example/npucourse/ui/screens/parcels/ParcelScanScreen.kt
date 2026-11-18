package com.example.npucourse.ui.screens.parcels

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.example.npucourse.domain.campus.ParcelScanResult
import com.example.npucourse.domain.campus.parseParcelScan
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelScanScreen(onResult: (String) -> Unit, onBack: () -> Unit, onManualEntry: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    fun permissionGranted() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    var hasPermission by remember { mutableStateOf(permissionGranted()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }
    LaunchedEffect(Unit) {
        if (!hasPermission && !requested) {
            requested = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasPermission = permissionGranted()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("扫描快递条码") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!hasPermission) {
                Column(
                    Modifier.weight(1f).padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("相机权限未授权，可去系统设置开启", textAlign = TextAlign.Center)
                    Button(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", context.packageName, null))
                        )
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("打开系统设置") }
                }
            } else {
                key(attempt) {
                    ParcelCamera(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        onResult = onResult,
                        onRetry = { attempt++ },
                    )
                }
            }
            TextButton(onClick = onManualEntry, modifier = Modifier.heightIn(min = 48.dp)) { Text("手动输入运单号") }
        }
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable
private fun ParcelCamera(modifier: Modifier, onResult: (String) -> Unit, onRetry: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val complete by rememberUpdatedState(onResult)
    val preview = remember(context) { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var frames by remember { mutableStateOf(false) }
    var streaming by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var timedOut by remember { mutableStateOf(false) }
    var decodeMessage by remember { mutableStateOf<String?>(null) }

    val previewReady = streaming && frames
    LaunchedEffect(previewReady, cameraError) {
        timedOut = false
        if (!previewReady && cameraError == null) {
            delay(8_000)
            timedOut = true
        }
    }

    DisposableEffect(preview, owner) {
        val executor = ContextCompat.getMainExecutor(context)
        val scanner = BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(
                Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39,
                Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX,
            ).build()
        )
        val previewUseCase = Preview.Builder().build().apply { surfaceProvider = preview.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        var active = true
        var completed = false
        var boundProvider: ProcessCameraProvider? = null
        var cameraStates: LiveData<CameraState>? = null
        val stateObserver = Observer<CameraState> { state ->
            if (state.error != null) cameraError = "无法打开相机，请重试或手动输入"
            else if (state.type == CameraState.Type.OPEN) cameraError = null
        }
        val streamObserver = Observer<PreviewView.StreamState> { state ->
            streaming = state == PreviewView.StreamState.STREAMING
        }
        preview.previewStreamState.observe(owner, streamObserver)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (active) {
                try {
                    val provider = future.get()
                    val camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, previewUseCase, analysis)
                    boundProvider = provider
                    cameraStates = camera.cameraInfo.cameraState.also { it.observe(owner, stateObserver) }
                    analysis.setAnalyzer(executor) { proxy ->
                        val media = proxy.image
                        if (!active || completed || media == null) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        frames = true
                        try {
                            scanner.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                                .addOnCompleteListener(executor) { task ->
                                    proxy.close()
                                    if (!active || completed) return@addOnCompleteListener
                                    if (!task.isSuccessful) {
                                        decodeMessage = "条码识别失败，请重试或手动输入"
                                        return@addOnCompleteListener
                                    }
                                    for (raw in task.result.mapNotNull { it.rawValue }) {
                                        when (val result = parseParcelScan(raw)) {
                                            is ParcelScanResult.Invalid -> decodeMessage = result.reason
                                            else -> {
                                                completed = true
                                                complete(raw)
                                                break
                                            }
                                        }
                                    }
                                }
                        } catch (_: RuntimeException) {
                            proxy.close()
                            decodeMessage = "无法分析画面，请重试或手动输入"
                        }
                    }
                } catch (_: Exception) {
                    cameraError = "无法启动相机，请重试或手动输入"
                }
            }
        }, executor)
        onDispose {
            active = false
            analysis.clearAnalyzer()
            boundProvider?.unbind(previewUseCase, analysis)
            cameraStates?.removeObserver(stateObserver)
            preview.previewStreamState.removeObserver(streamObserver)
            scanner.close()
        }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
            if (streaming && cameraError == null) {
                Box(Modifier.sizeIn(minWidth = 210.dp, minHeight = 155.dp).border(2.dp, Color.White, RoundedCornerShape(12.dp)))
            }
        }
        val previewProblem = cameraError ?: "相机预览未启动，可以重试或手动输入".takeIf { timedOut }
        val message = previewProblem ?: if (previewReady) {
            decodeMessage ?: "请靠近条码、避开反光，将条码放在框内"
        } else "正在启动相机…"
        Text(message, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), textAlign = TextAlign.Center)
        if (previewProblem != null || decodeMessage?.contains("重试") == true) {
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("重试相机") }
        }
    }
}
