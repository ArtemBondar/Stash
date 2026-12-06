package org.example.stash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

internal data class ImportMessage(val text: String, val createdAt: Long)
internal data class ImportSkipped(val position: Int, val reason: String)
internal data class ImportPreview(val messages: List<ImportMessage>, val skipped: List<ImportSkipped>)

internal class ImportSession(
    export: ImportPreview,
    existing: List<Capture>,
    private val store: CaptureStore,
    makeCapture: (ImportMessage) -> Capture,
    private val onSaved: () -> Unit,
) {
    val skipped = export.skipped
    private val seen = existing.mapTo(mutableSetOf()) { it.text }
    val entries = export.messages.map { message -> ImportEntry(makeCapture(message), !seen.add(message.text)) }
    var includeDuplicates by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var started by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var saved by mutableStateOf(0); private set
    val duplicateCount get() = entries.count { it.duplicate }

    suspend fun run() {
        if (busy) return
        busy = true
        started = true
        error = null
        try {
            for (entry in entries) {
                if (entry.done || !entry.selected || (entry.duplicate && !includeDuplicates)) continue
                store.capture(entry.capture)
                entry.done = true
                saved++
            }
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            error = "Import paused. Retry to continue; already saved items will not be repeated."
        } finally {
            onSaved()
            busy = false
        }
    }
}

internal class ImportEntry(val capture: Capture, val duplicate: Boolean) {
    var selected by mutableStateOf(true)
    var done = false
}
