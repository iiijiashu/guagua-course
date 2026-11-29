package com.example.npucourse.data.preferences

import android.content.Context
import android.content.SharedPreferences
import com.example.npucourse.domain.academic.AcademicGradesSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class GradeCacheStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("grade_cache", Context.MODE_PRIVATE))

    fun read(): AcademicGradesSnapshot? = prefs.getString("snapshot", null)?.let {
        runCatching { json.decodeFromString<AcademicGradesSnapshot>(it) }.getOrNull()
    }

    /** Capture revision before a request. A late response after an account change is discarded. */
    val revision: Long get() = synchronized(lock) { generation }

    fun save(value: AcademicGradesSnapshot, expectedRevision: Long = revision): Boolean {
        val encoded = json.encodeToString(value)
        return synchronized(lock) {
            if (expectedRevision != generation) return@synchronized false
            prefs.edit().putString("snapshot", encoded).apply()
            changes.update { it + 1 }
            true
        }
    }

    fun clear() = synchronized(lock) {
        generation++
        prefs.edit().clear().apply()
        changes.update { it + 1 }
    }

    companion object {
        private val lock = Any()
        private var generation = 0L
        private val json = Json { ignoreUnknownKeys = true }
        private val changes = MutableStateFlow(0L)
        val updates = changes.asStateFlow()
    }
}
