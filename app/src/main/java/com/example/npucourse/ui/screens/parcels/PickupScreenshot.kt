package com.example.npucourse.ui.screens.parcels

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.example.npucourse.BuildConfig
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun screenshotImportError(failure: Exception): String {
    if (BuildConfig.COMPACT_PARCEL_OCR && (failure as? MlKitException)?.errorCode == MlKitException.UNAVAILABLE) {
        return "截图识别需要 Google Play 服务。无 GMS 的手机可粘贴取件短信、手动填写，或使用离线识图版。"
    }
    return "无法读取截图，请换一张或手动填写"
}

internal suspend fun readPickupScreenshot(context: Context, uri: Uri): String {
    require(uri.scheme == "content")
    val bitmap = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val longestSide = maxOf(info.size.width, info.size.height)
                val sample = (longestSide - 1) / 2400 + 1
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            val options = BitmapFactory.Options()
            while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize.coerceAtLeast(1) > 2400) {
                options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
            }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                ?: error("Image could not be decoded")
        }
    }
    val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    return suspendCancellableCoroutine { continuation ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
            recognizer.close()
            bitmap.recycle()
            if (task.isSuccessful) continuation.resume(task.result.text)
            else continuation.resumeWithException(task.exception ?: IllegalStateException("OCR failed"))
        }
    }
}
