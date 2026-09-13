package com.example.npucourse.domain.importer

import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.charset.CodingErrorAction

class IcsInputTooLargeException(
    val maxChars: Int
) : IllegalArgumentException("ICS input exceeds $maxChars characters")

/** Reads a provider stream without ever allocating an unbounded String. */
object IcsTextReader {
    const val MAX_CHARS = 2_000_000
    private const val BUFFER_CHARS = 8_192

    fun read(
        input: InputStream,
        maxChars: Int = MAX_CHARS
    ): String {
        require(maxChars > 0) { "maxChars must be positive" }
        val output = StringBuilder(minOf(maxChars, BUFFER_CHARS))
        val buffer = CharArray(BUFFER_CHARS)
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        InputStreamReader(input, decoder).use { reader ->
            while (true) {
                val read = reader.read(buffer)
                if (read < 0) break
                if (output.length > maxChars - read) {
                    throw IcsInputTooLargeException(maxChars)
                }
                output.append(buffer, 0, read)
            }
        }
        if (output.isNotEmpty() && output[0] == '\uFEFF') {
            output.deleteCharAt(0)
        }
        return output.toString()
    }
}
