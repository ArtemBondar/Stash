package org.example.stash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Capture editor state exposed to hosts that need to guard application shutdown. */
class CaptureEditorState {
    internal val savingState = mutableStateOf(false)
    val saving: Boolean get() = savingState.value
    var hasDraft by mutableStateOf(false)
        private set

    internal fun updateDraft(text: String) { hasDraft = text.isNotEmpty() }
}
