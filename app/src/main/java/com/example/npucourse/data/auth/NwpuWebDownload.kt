package com.example.npucourse.data.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.DocumentsContract
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URLDecoder

interface NwpuWebDownloadHost {
    fun downloadCampusDocument(
        view: WebView, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?,
    )
}

class NwpuWebDownload : ViewModel() {
    private data class Request(
        val view: WebView,
        val page: String,
        val url: String,
        val userAgent: String?,
        val disposition: String?,
        val mimeType: String?,
    )

    private var busy = false
    private var pending: Request? = null

    fun begin(
        activity: ComponentActivity,
        launcher: ActivityResultLauncher<Intent>,
        view: WebView,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !view.isShown) return
        val page = view.url.orEmpty()
        if (!NwpuAuthPolicy.isOfficialPage(page) || !NwpuAuthPolicy.isOfficialPage(url)) {
            notify(activity, NwpuDownloadTransport.Problem.UNSUPPORTED.messageForUser)
            return
        }
        if (busy || pending != null) {
            notify(activity, "请先完成当前下载")
            return
        }
        pending = Request(view, page, url, userAgent, contentDisposition, mimeType)
        try {
            // Require an explicit destination choice before making a new authenticated GET.
            notify(activity, "请选择校园文件的保存文件夹")
            launcher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))
        } catch (_: Exception) {
            pending = null
            notify(activity, "无法打开保存位置，请重试")
        }
    }

    fun complete(activity: Activity, resultCode: Int, data: Intent?) {
        val request = pending ?: return
        pending = null
        if (resultCode != Activity.RESULT_OK) return
        val app = activity.applicationContext
        if (attachedWebActivity(request.view) !== activity || request.view.url != request.page) {
            notify(app, "原下载页面已离开，请返回网页后重试")
            return
        }
        val tree = data?.data
        val requiredFlags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        val parent = if (tree?.scheme == "content" && ((data?.flags ?: 0) and requiredFlags) == requiredFlags) {
            runCatching {
                val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                folder.takeIf {
                    DocumentsContract.isDocumentUri(app, it) && app.checkUriPermission(
                        it, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }.getOrNull()
        } else null
        if (parent == null) {
            notify(app, "无法写入所选位置，请选择其他文件夹")
            return
        }
        busy = true
        notify(app, "正在下载校园文件…")
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val directory = app.cacheDir.resolve(CACHE_DIRECTORY)
                    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException()
                    val file = File.createTempFile("campus-", ".part", directory)
                    try {
                        val transport = NwpuDownloadTransport(CookieManager.getInstance()::getCookie)
                        val document = file.outputStream().buffered().use { output ->
                            transport.download(request.url, request.userAgent, output) { ensureActive() }
                        }
                        val type = document.mimeType ?: request.mimeType?.substringBefore(';') ?: "application/octet-stream"
                        val name = documentName(document.url, document.contentDisposition ?: request.disposition, type)
                        ensureActive()
                        file.inputStream().use { source ->
                            val uri = DocumentsContract.createDocument(app.contentResolver, parent, type, name)
                                ?: throw IOException()
                            if (uri.authority != parent.authority) throw IOException()
                            try {
                                val output = app.contentResolver.openOutputStream(uri, "w") ?: throw IOException()
                                output.use { target ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    while (true) {
                                        ensureActive()
                                        val count = source.read(buffer)
                                        if (count < 0) break
                                        target.write(buffer, 0, count)
                                    }
                                }
                            } catch (failure: Exception) {
                                // Only remove a document created by this save operation.
                                runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
                                throw failure
                            }
                        }
                    } finally {
                        file.delete()
                    }
                }
                notify(app, "校园文件已保存")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: NwpuDownloadTransport.Failure) {
                notify(app, failure.problem.messageForUser)
            } catch (_: Exception) {
                notify(app, "下载或保存失败，请检查网络和所选位置后重试")
            } finally {
                busy = false
            }
        }
    }

    private fun notify(context: Context, message: String) {
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val CACHE_DIRECTORY = "campus-downloads"

        internal fun discardInterruptedDownloads(context: Context) {
            context.cacheDir.resolve(CACHE_DIRECTORY).listFiles().orEmpty().forEach { it.delete() }
        }
    }
}

private val extendedFilename = Regex("""(?i)(?:^|;)\s*filename\*\s*=\s*UTF-8'[^']*'([^;]+)""")

internal fun documentName(url: String, disposition: String?, mimeType: String): String {
    val encoded = disposition?.let { extendedFilename.find(it)?.groupValues?.get(1) }
    val name = encoded?.let {
        runCatching { URLDecoder.decode(it.trim().replace("+", "%2B"), "UTF-8") }.getOrNull()
    } ?: URLUtil.guessFileName(url, disposition, mimeType)
    val safe = name.substringAfterLast('/').substringAfterLast('\\').map {
        if (it.isISOControl() || it.category == CharCategory.FORMAT || it in "<>:\"|?*") '_' else it
    }.joinToString("").trim(' ', '.').ifBlank { "校园文件" }
    if (safe.length <= 120) return safe
    val extension = safe.substringAfterLast('.', "").takeIf { it.length in 1..12 }
    return if (extension == null) safe.take(120) else safe.take(119 - extension.length) + "." + extension
}
