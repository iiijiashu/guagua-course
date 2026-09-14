package com.example.npucourse.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.example.npucourse.data.preferences.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Decode at a bounded resolution, strip metadata and keep a private copy. */
internal suspend fun importBackground(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(output.size() + count <= 20 * 1024 * 1024) { "请选择小于 20 MB 的图片" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    } ?: error("无法打开图片")
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth > 0 && options.outHeight > 0) { "图片格式不支持" }
    var sample = 1
    while (options.outWidth / sample > 2048 || options.outHeight / sample > 2048) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("无法读取图片")
    val name = "background-${UUID.randomUUID()}.jpg"
    val file = File(context.filesDir, name)
    try {
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        name
    } catch (failure: Exception) {
        file.delete()
        throw failure
    } finally { bitmap.recycle() }
}

@Composable
internal fun TimetableBackground(settings: AppSettings, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, settings.backgroundImage) {
        value = withContext(Dispatchers.IO) {
            settings.backgroundImage.takeIf { it.matches(Regex("background-[a-f0-9-]+\\.jpg")) }
                ?.let { BitmapFactory.decodeFile(File(context.filesDir, it).absolutePath) }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.background)) {
        if (bitmap == null) ThemeMotif()
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment(settings.backgroundHorizontalPosition * 2f - 1f, settings.backgroundPosition * 2f - 1f))
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = settings.backgroundDim)))
        }
    }
}
