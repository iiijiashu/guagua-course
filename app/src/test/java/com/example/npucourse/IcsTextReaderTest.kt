package com.example.npucourse

import com.example.npucourse.domain.importer.IcsInputTooLargeException
import com.example.npucourse.domain.importer.IcsTextReader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.charset.CharacterCodingException
import org.junit.Assert.assertEquals
import org.junit.Test

class IcsTextReaderTest {

    @Test
    fun `reads utf8 and removes a leading byte order mark`() {
        val bytes = "\uFEFFBEGIN:VCALENDAR\r\nSUMMARY:飞行力学".toByteArray(StandardCharsets.UTF_8)

        val result = IcsTextReader.read(ByteArrayInputStream(bytes), maxChars = 100)

        assertEquals("BEGIN:VCALENDAR\r\nSUMMARY:飞行力学", result)
    }

    @Test(expected = IcsInputTooLargeException::class)
    fun `rejects before retaining content beyond the configured bound`() {
        val bytes = "123456789".toByteArray(StandardCharsets.UTF_8)

        IcsTextReader.read(ByteArrayInputStream(bytes), maxChars = 8)
    }

    @Test(expected = IOException::class)
    fun `propagates provider read failures for visible handling`() {
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("provider disconnected")
        }

        IcsTextReader.read(failing, maxChars = 100)
    }

    @Test(expected = CharacterCodingException::class)
    fun `rejects malformed utf8 instead of replacing course text`() {
        val malformed = byteArrayOf(0x43, 0x3A, 0xC3.toByte(), 0x28)

        IcsTextReader.read(ByteArrayInputStream(malformed), maxChars = 100)
    }
}
