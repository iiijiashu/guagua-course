package com.example.npucourse.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.view.View
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.lifecycle.ViewModel
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import java.util.Locale

interface NwpuWebFileChooserHost {
    fun chooseWebFiles(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean
    fun cancelWebFileSelection(view: WebView)
}

/** The pooled WebView has an application context. Its attached container owns the window. */
internal fun attachedWebActivity(view: WebView): Activity? {
    if (!view.isAttachedToWindow) return null
    var ancestor = view.parent as? View
    while (ancestor != null) {
        var context = ancestor.context
        while (context is ContextWrapper) {
            if (context is Activity) return context
            context = context.baseContext
        }
        ancestor = ancestor.parent as? View
    }
    return null
}

/** One picker request per activity. Keep the callback across a configuration change. */
class NwpuWebFileChooser : ViewModel() {
    private data class Selection(
        val view: WebView,
        val pageUrl: String,
        val callback: ValueCallback<Array<Uri>>,
    )

    private var pending: Selection? = null
    private var awaitingResult = false

    fun open(
        launcher: ActivityResultLauncher<Intent>,
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        params: FileChooserParams,
    ): Boolean {
        val pageUrl = view.url
        // 不受理的请求必须显式回 null：返回 false 不等于取消，
        // WebView 会一直等 filePathCallback，页面流程从此挂起。
        fun decline(): Boolean {
            callback.onReceiveValue(null)
            return true
        }
        if (pageUrl == null || awaitingResult) return decline()
        if (!NwpuAuthPolicy.isOfficialPage(pageUrl)) return decline()
        if (params.mode != FileChooserParams.MODE_OPEN && params.mode != FileChooserParams.MODE_OPEN_MULTIPLE) {
            return decline()
        }
        return runCatching {
            pending = Selection(view, pageUrl, callback)
            awaitingResult = true
            launcher.launch(documentPicker(params))
            true
        }.getOrElse {
            pending = null
            awaitingResult = false
            Toast.makeText(view.context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun complete(activity: Activity, resultCode: Int, data: Intent?) {
        awaitingResult = false
        val selection = pending ?: return
        pending = null
        val uris = if (resultCode == Activity.RESULT_OK &&
            selection.view.url == selection.pageUrl && attachedWebActivity(selection.view) === activity
        ) {
            readSelectedDocuments(activity, data)
        } else {
            null
        }
        selection.callback.onReceiveValue(uris)
    }

    fun cancelFor(view: WebView) {
        if (pending?.view === view) cancel()
    }

    override fun onCleared() = cancel()

    private fun cancel() {
        val selection = pending
        pending = null
        selection?.callback?.onReceiveValue(null)
    }

    private fun readSelectedDocuments(context: Context, data: Intent?): Array<Uri>? = runCatching {
        val uris: List<Uri?> = data?.clipData?.let { clip ->
            List(clip.itemCount) { clip.getItemAt(it).uri }
        } ?: listOfNotNull(data?.data)
        val packageName = context.packageName
        if (uris.isEmpty() || uris.any { uri ->
                uri == null || uri.scheme != "content" || uri.authority.isNullOrEmpty() ||
                    uri.authority == "$packageName.fileprovider" ||
                    context.checkUriPermission(
                        uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    ) != PackageManager.PERMISSION_GRANTED
            }
        ) null else uris.filterNotNull().toTypedArray()
    }.getOrNull()

    private fun documentPicker(params: FileChooserParams): Intent {
        val mimeTypes = params.acceptTypes.flatMap { it.split(',') }.mapNotNull { accept ->
            val type = accept.trim().lowercase(Locale.ROOT)
            when {
                type.startsWith(".") -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(type.drop(1))
                '/' in type -> type
                else -> null
            }
        }.distinct()
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeTypes.singleOrNull() ?: "*/*"
            if (mimeTypes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
        }
    }
}
