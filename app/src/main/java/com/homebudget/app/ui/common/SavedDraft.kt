package com.homebudget.app.ui.common

import androidx.lifecycle.SavedStateHandle
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

private val savedDraftJson = Json { ignoreUnknownKeys = true }

/**
 * Reads one `@Serializable` draft kept as JSON text in Android's saved state; null when there is none or
 * it cannot be read (an older or damaged value is simply ignored).
 */
internal fun <T> SavedStateHandle.readDraft(key: String, serializer: KSerializer<T>): T? =
    get<String>(key)?.takeIf { it.isNotEmpty() }
        ?.let { text -> runCatching { savedDraftJson.decodeFromString(serializer, text) }.getOrNull() }

/** Writes [value] as the draft under [key]; null removes it. Only the saved state is used, nothing goes to disk. */
internal fun <T> SavedStateHandle.writeDraft(key: String, serializer: KSerializer<T>, value: T?) {
    if (value == null) remove<String>(key) else this[key] = savedDraftJson.encodeToString(serializer, value)
}
