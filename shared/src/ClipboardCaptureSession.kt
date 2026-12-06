package org.example.stash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

class ClipboardCaptureSession(
    private val readClipboard: suspend () -> String?,
    private val newCapture: (String, CaptureKind) -> Capture,
    private val newMutationId: () -> String,
    private val saveCapture: suspend (Capture) -> Unit,
    private val moveToTrash: suspend (String, String) -> Unit,
    private val onChanged: () -> Unit = {},
) {
    private var pending: Capture? = null
    private var undoItem: Pair<String, String>? = null
    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRetry by mutableStateOf(false)
        private set
    val failedText: String? get() = if (canRetry) pending?.text else null

    suspend fun saveClipboard() {
        if (busy || canRetry) return
        busy = true
        val text = try { readClipboard() } catch (e: CancellationException) { throw e
        } catch (_: Exception) { null
        } finally { busy = false }
        if (text.isNullOrBlank()) {
            status = "Clipboard text is empty or unavailable. Copy text and try again."
            return
        }
        pending = newCapture(text, classifyCapture(text))
        retry()
    }

    suspend fun retry() {
        val capture = pending ?: return
        if (busy) return
        busy = true
        status = "Saving to Inbox…"
        try {
            saveCapture(capture)
            pending = null
            canRetry = false
            undoItem = capture.id to newMutationId()
            canUndo = true
            status = "Saved to Inbox."
            onChanged()
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            canRetry = true
            status = "Could not save. Retry or copy the text below."
        } finally { busy = false }
    }

    suspend fun undo() {
        val (id, mutation) = undoItem ?: return
        if (busy) return
        busy = true
        status = "Moving to Trash…"
        try {
            moveToTrash(id, mutation)
            undoItem = null
            canUndo = false
            status = "Moved to Trash. You can restore it there."
            onChanged()
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            status = "Could not move to Trash. Please retry undo."
        } finally { busy = false }
    }
}
