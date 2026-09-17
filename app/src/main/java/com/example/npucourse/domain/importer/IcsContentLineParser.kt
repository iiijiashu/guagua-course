package com.example.npucourse.domain.importer

import java.util.Locale

/** Quote-aware RFC 5545 content-line splitter used before semantic validation. */
internal object IcsContentLineParser {
    fun parse(line: String): IcsProperty? {
        val colon = findDelimiterOutsideQuotes(line, ':')
        if (colon <= 0) return null
        val parts = splitOutsideQuotes(line.substring(0, colon), ';') ?: return null
        val name = parts.first().trim().uppercase(Locale.ROOT)
        if (name.isEmpty()) return null

        val parameters = linkedMapOf<String, String>()
        for (raw in parts.drop(1)) {
            val equals = findDelimiterOutsideQuotes(raw, '=')
            if (equals <= 0) return null
            val key = raw.substring(0, equals).trim().uppercase(Locale.ROOT)
            val encodedValue = raw.substring(equals + 1).trim()
            val value = if (encodedValue.length >= 2 &&
                encodedValue.first() == '"' && encodedValue.last() == '"'
            ) {
                encodedValue.substring(1, encodedValue.lastIndex)
            } else {
                encodedValue
            }
            if (key.isEmpty() || value.isEmpty() || parameters.put(key, value) != null) return null
        }
        return IcsProperty(name, parameters, line.substring(colon + 1).trim())
    }

    private fun findDelimiterOutsideQuotes(value: String, delimiter: Char): Int {
        var quoted = false
        value.forEachIndexed { index, char ->
            if (char == '"' && (index == 0 || value[index - 1] != '\\')) quoted = !quoted
            if (char == delimiter && !quoted) return index
        }
        return -1
    }

    private fun splitOutsideQuotes(value: String, delimiter: Char): List<String>? {
        val result = mutableListOf<String>()
        var quoted = false
        var start = 0
        value.forEachIndexed { index, char ->
            if (char == '"' && (index == 0 || value[index - 1] != '\\')) quoted = !quoted
            if (char == delimiter && !quoted) {
                result += value.substring(start, index)
                start = index + 1
            }
        }
        if (quoted) return null
        result += value.substring(start)
        return result
    }
}
