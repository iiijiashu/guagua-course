package com.example.npucourse.data.auth

import com.example.npucourse.domain.auth.NwpuAuthPolicy
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

internal class NwpuDownloadTransport(
    private val cookieFor: (String) -> String?,
    private val openConnection: (URI) -> HttpsURLConnection = {
        it.toURL().openConnection() as HttpsURLConnection
    },
) {
    data class Document(val url: String, val contentDisposition: String?, val mimeType: String?)

    enum class Problem(val messageForUser: String) {
        UNSUPPORTED("此下载链接不在校园服务的安全范围内，请在学校网页中另存"),
        SESSION("下载需要有效的校园登录，请返回网页确认登录后重试"),
        TOO_LARGE("文件超过 64 MB，请在学校网页中另存"),
        INCOMPLETE("学校未返回完整文件，请重试"),
    }

    class Failure(val problem: Problem) : IOException()

    fun download(
        url: String,
        userAgent: String?,
        output: OutputStream,
        checkActive: () -> Unit = {},
    ): Document {
        var destination = trustedUrl(url)
        val startedAt = System.nanoTime()
        for (hop in 0..MAX_REDIRECTS) {
            checkActive()
            if (System.nanoTime() - startedAt > MAX_DURATION_NS) throw IOException()
            val address = destination.toString()
            if (NwpuAuthPolicy.isCasPasswordPage(address)) throw Failure(Problem.SESSION)

            val connection = openConnection(destination)
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.requestMethod = "GET"
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (!userAgent.isNullOrBlank()) connection.setRequestProperty("User-Agent", userAgent)
                // Resolve cookie scope for every hop. Never reuse an earlier request's header.
                cookieFor(address)?.takeIf { it.isNotBlank() }?.let {
                    connection.setRequestProperty("Cookie", it)
                }

                when (connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location")
                        if (hop == MAX_REDIRECTS || location.isNullOrBlank()) throw Failure(Problem.INCOMPLETE)
                        val next = runCatching { destination.resolve(location).toString() }.getOrNull()
                            ?: throw Failure(Problem.UNSUPPORTED)
                        destination = trustedUrl(next)
                    }
                    401, 403 -> throw Failure(Problem.SESSION)
                    200 -> {
                        val mimeType = connection.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
                        if (mimeType == "text/html" || mimeType == "application/xhtml+xml") {
                            throw Failure(Problem.SESSION)
                        }
                        val length = connection.contentLengthLong
                        if (length > MAX_BYTES) throw Failure(Problem.TOO_LARGE)
                        val encoding = connection.contentEncoding
                        if (encoding != null && !encoding.equals("identity", ignoreCase = true)) {
                            throw Failure(Problem.INCOMPLETE)
                        }
                        val size = connection.inputStream.buffered().use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var prefixSize = 0
                            while (prefixSize < HTML_PROBE_BYTES) {
                                checkActive()
                                if (System.nanoTime() - startedAt > MAX_DURATION_NS) throw IOException()
                                val count = input.read(buffer, prefixSize, HTML_PROBE_BYTES - prefixSize)
                                if (count == -1) break
                                prefixSize += count
                            }
                            if (looksLikeHtml(buffer, prefixSize)) throw Failure(Problem.SESSION)
                            output.write(buffer, 0, prefixSize)
                            var size = prefixSize.toLong()
                            while (true) {
                                checkActive()
                                if (System.nanoTime() - startedAt > MAX_DURATION_NS) throw IOException()
                                val count = input.read(buffer)
                                if (count == -1) break
                                size += count
                                if (size > MAX_BYTES) throw Failure(Problem.TOO_LARGE)
                                output.write(buffer, 0, count)
                            }
                            size
                        }
                        if (size == 0L || (length >= 0 && size != length)) throw Failure(Problem.INCOMPLETE)
                        return Document(address, connection.getHeaderField("Content-Disposition"), mimeType)
                    }
                    else -> throw Failure(Problem.INCOMPLETE)
                }
            } finally {
                connection.disconnect()
            }
        }
        throw Failure(Problem.INCOMPLETE)
    }

    private fun trustedUrl(url: String): URI {
        if (!NwpuAuthPolicy.isOfficialPage(url)) throw Failure(Problem.UNSUPPORTED)
        return URI(url)
    }

    private fun looksLikeHtml(buffer: ByteArray, count: Int): Boolean {
        val prefix = String(buffer, 0, count, Charsets.UTF_8)
            .trimStart { it.isWhitespace() || it == '\uFEFF' }.lowercase(Locale.ROOT)
        return prefix.startsWith("<!doctype html") || prefix.startsWith("<html")
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val MAX_BYTES = 64L * 1024 * 1024
        private const val MAX_DURATION_NS = 120_000_000_000L
        private const val HTML_PROBE_BYTES = 512
    }
}
