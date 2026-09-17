package com.example.npucourse.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.npucourse.domain.importer.SpreadsheetColumnMapping
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Reuse only mappings explicitly confirmed for the same header fingerprint. */
class SpreadsheetMappingStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(signature: String) = stringPreferencesKey("spreadsheet_mapping_$signature")

    suspend fun read(signature: String): SpreadsheetColumnMapping? {
        require(signature.matches(Regex("[a-fA-F0-9]{64}")))
        val stored = context.dataStore.data.first()[key(signature)] ?: return null
        return runCatching { json.decodeFromString<SpreadsheetColumnMapping>(stored) }.getOrNull()
    }

    suspend fun save(signature: String, mapping: SpreadsheetColumnMapping) {
        require(signature.matches(Regex("[a-fA-F0-9]{64}")))
        context.dataStore.edit { it[key(signature)] = json.encodeToString(mapping) }
    }
}
