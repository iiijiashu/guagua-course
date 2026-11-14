package com.example.npucourse

import com.example.npucourse.data.auth.NwpuDownloadTransport
import com.example.npucourse.data.auth.NwpuDownloadTransport.Failure
import com.example.npucourse.data.auth.NwpuDownloadTransport.Problem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.net.URI
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class NwpuDownloadTransportTest {
    private val start = "https://portal.nwpu.edu.cn/files/report"

    @Test
    fun resolvesCookieAndFileMetadataAtEachOfficialHop() {
        val target = "https://files.nwpu.edu.cn/documents/report"
        val first = Response(start, 302, headers = mapOf("Location" to target))
        val final = Response(target, 200, "local report", mapOf(
            "Content-Type" to "application/pdf",
            "Content-Disposition" to "attachment; filename=report.pdf",
            "Content-Length" to "12",
        ))
        val visits = mutableListOf<String>()
        val transport = NwpuDownloadTransport({ visits.add(it); if (it == start) "portal=fixture" else "files=fixture" }) {
            if (it.toString() == start) first else final
        }
        val output = ByteArrayOutputStream()
        val result = transport.download(start, "Fixture WebView", output)

        assertEquals(listOf(start, target), visits)
        assertEquals("portal=fixture", first.getRequestProperty("Cookie"))
        assertEquals("files=fixture", final.getRequestProperty("Cookie"))
        assertEquals("Fixture WebView", final.getRequestProperty("User-Agent"))
        assertFalse(first.instanceFollowRedirects)
        assertTrue(first.disconnected && final.disconnected)
        assertEquals(target, result.url)
        assertEquals("attachment; filename=report.pdf", result.contentDisposition)
        assertEquals("application/pdf", result.mimeType)
        assertArrayEquals("local report".toByteArray(), output.toByteArray())
    }

    @Test
    fun neverOpensForeignCleartextOrUserInfoRedirects() {
        val invalid = listOf(
            "https://nwpu.edu.cn.example.test/report",
            "http://portal.nwpu.edu.cn/report",
            "https://other@portal.nwpu.edu.cn/report",
            "//portal.nwpu.edu.cn:8443/report",
        )
        for (location in invalid) {
            val opened = mutableListOf<String>()
            val cookies = mutableListOf<String>()
            val transport = NwpuDownloadTransport({ cookies.add(it); "sid=fixture" }) {
                opened.add(it.toString())
                Response(start, 302, headers = mapOf("Location" to location))
            }
            assertEquals(Problem.UNSUPPORTED, assertThrows(Failure::class.java) {
                transport.download(start, null, ByteArrayOutputStream())
            }.problem)
            assertEquals(listOf(start), opened)
            assertEquals(listOf(start), cookies)
        }
    }

    @Test
    fun rejectsLoginResponsesAndDoesNotWriteTheirBodies() {
        val responses = listOf(
            Response(start, 401),
            Response(start, 403),
            Response(start, 302, headers = mapOf("Location" to "https://uis.nwpu.edu.cn/cas/login")),
            Response(start, 200, "signed out", mapOf("Content-Type" to "text/html; charset=UTF-8")),
            Response(start, 200, " \n<!DOCTYPE html><html>sign in", mapOf("Content-Type" to "application/octet-stream"), maxRead = 3),
        )
        for (response in responses) {
            val output = ByteArrayOutputStream()
            val transport = NwpuDownloadTransport({ "sid=fixture" }) {
                assertEquals(start, it.toString())
                response
            }
            assertEquals(Problem.SESSION, assertThrows(Failure::class.java) {
                transport.download(start, null, output)
            }.problem)
            assertEquals(0, output.size())
        }
    }

    @Test
    fun boundsRedirectsAndRejectsTruncatedOrOversizedFiles() {
        val scenarios = listOf(
            Response(start, 302, headers = mapOf("Location" to "/files/report")) to Problem.INCOMPLETE,
            Response(start, 200, "partial", mapOf("Content-Length" to "10")) to Problem.INCOMPLETE,
            Response(start, 200, "", mapOf("Content-Length" to "67108865")) to Problem.TOO_LARGE,
        )
        for ((response, problem) in scenarios) {
            val transport = NwpuDownloadTransport({ null }) { response }
            assertEquals(problem, assertThrows(Failure::class.java) {
                transport.download(start, null, ByteArrayOutputStream())
            }.problem)
        }
    }

    private class Response(
        address: String,
        private val status: Int,
        private val body: String = "",
        private val headers: Map<String, String> = emptyMap(),
        private val maxRead: Int = Int.MAX_VALUE,
    ) : HttpsURLConnection(URI(address).toURL()) {
        var disconnected = false
            private set

        override fun getResponseCode() = status
        override fun getHeaderField(name: String?) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        override fun getInputStream() = object : FilterInputStream(body.byteInputStream()) {
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                super.read(bytes, offset, minOf(maxRead, length))
        }
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getCipherSuite() = "unused"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }
}
