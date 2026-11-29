package com.example.npucourse.widget

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal val todayWidgetRefresh = WidgetRefresh()
internal val nextWidgetRefresh = WidgetRefresh()
internal val parcelWidgetRefresh = WidgetRefresh()

/** Glance reuses active sessions when updateAll is called. Share each reload across responsive sizes. */
internal class WidgetRefresh {
    private val revision = MutableStateFlow(0L)

    fun requestReload() {
        revision.update { it + 1 }
    }

    suspend fun <T> provide(
        load: suspend () -> T,
        provideContent: suspend (StateFlow<T>) -> Nothing
    ): Nothing = coroutineScope {
        val initialRevision = revision.value
        val content = MutableStateFlow(load())
        launch {
            revision.dropWhile { it == initialRevision }.collectLatest {
                content.value = load()
            }
        }
        provideContent(content)
    }
}
