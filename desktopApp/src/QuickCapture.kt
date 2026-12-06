package org.example.stash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal class QuickCaptureSession(
    private val store: CaptureStore,
    private val newMutationId: () -> String = { java.util.UUID.randomUUID().toString() },
    private val newCapture: (String, CaptureKind) -> Capture,
) {
    private val draft = CaptureDraft()
    var text by mutableStateOf("")
        private set
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var duplicateChecking by mutableStateOf(false)
        private set
    var duplicateStatus by mutableStateOf<String?>(null)
        private set
    private var duplicateGeneration = 0
    var saved by mutableStateOf(false)
        private set
    var undoing by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var undoError by mutableStateOf<String?>(null)
        private set
    private var undoItem: Pair<String, String>? = null
    val canClose get() = !saving && !undoing
    val hasDraft get() = !saved && text.isNotEmpty()

    suspend fun undo(): Boolean {
        val (itemId, mutationId) = undoItem ?: return false
        if (undoing) return false
        undoing = true
        undoError = null
        return try {
            store.setTrashed(itemId, true, mutationId)
            check(store.items().any { it.id == itemId && it.trashed })
            undoItem = null
            canUndo = false
            true
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            undoError = "Could not move to Trash. Please retry undo."
            false
        } finally { undoing = false }
    }

    private fun clearDuplicateCheck() {
        duplicateGeneration++
        duplicateChecking = false
        duplicateStatus = null
    }

    suspend fun checkDuplicates() {
        if (text.isBlank() || saving || duplicateChecking) return
        val request = ++duplicateGeneration
        val input = text
        duplicateChecking = true
        duplicateStatus = null
        try {
            val counts = exactDuplicateCounts(store, input)
            if (request == duplicateGeneration) {
                duplicateStatus = if (counts.isEmpty()) {
                    "No exact match found."
                } else {
                    val locations = listOf(InboxDestination.INBOX, InboxDestination.ARCHIVE, InboxDestination.TRASH)
                        .mapNotNull { location -> counts[location]?.let { "${location.label} $it" } }
                        .joinToString(" · ")
                    "Exact matches: $locations. You can still save."
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (request == duplicateGeneration) duplicateStatus = "Could not check for duplicates. Please try again."
        } finally {
            if (request == duplicateGeneration) duplicateChecking = false
        }
    }

    fun edit(value: String) {
        if (saving) return
        if (value != text) clearDuplicateCheck()
        draft.edit(value)
        text = value
        error = null
    }

    suspend fun save(): Boolean {
        if (saving || saved) return false
        val (capture, revision) = try {
            draft.begin(newCapture)
        } catch (e: IllegalArgumentException) {
            error = e.message
            return false
        }
        clearDuplicateCheck()
        saving = true
        error = null
        return try {
            store.capture(capture)
            draft.committed(capture, revision)
            undoItem = capture.id to newMutationId()
            canUndo = true
            saved = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = captureFailureMessage(e)
            false
        } finally {
            saving = false
        }
    }
}

@Composable
internal fun QuickCapture(session: QuickCaptureSession, close: () -> Unit, onChanged: () -> Unit = {}) {
    var value by remember(session) { mutableStateOf(TextFieldValue(session.text)) }
    val focus = remember { FocusRequester() }
    val doneFocus = remember { FocusRequester() }
    var enterPressed by remember(session) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val save = { scope.launch(start = CoroutineStart.UNDISPATCHED) { if (session.save()) onChanged() }; Unit }
    StashTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp).onPreviewKeyEvent { event ->
                when {
                    event.key == Key.Escape && value.composition == null -> {
                        if (event.type == KeyEventType.KeyDown && session.canClose) close()
                        true
                    }
                    !session.saved && event.key == Key.Enter && event.type == KeyEventType.KeyUp && enterPressed -> {
                        enterPressed = false
                        true
                    }
                    !session.saved && event.key == Key.Enter && event.type == KeyEventType.KeyDown && !event.isShiftPressed && value.composition == null -> {
                        if (!enterPressed) { enterPressed = true; save() }
                        true
                    }
                    else -> false
                }
            }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (session.saved) {
                    LaunchedEffect(session.undoing) { if (!session.undoing) doneFocus.requestFocus() }
                    Text(
                        session.undoError ?: if (session.canUndo) "Saved to Inbox." else "Moved to Trash. You can restore it there.",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (session.canUndo) Button(
                        enabled = !session.undoing,
                        onClick = { scope.launch(start = CoroutineStart.UNDISPATCHED) { if (session.undo()) onChanged() } },
                    ) { Text(if (session.undoing) "Moving to Trash…" else "Undo capture") }
                    Button(enabled = session.canClose, onClick = close, modifier = Modifier.focusRequester(doneFocus)) { Text("Done") }
                } else {
                    LaunchedEffect(session.saving) { if (!session.saving) focus.requestFocus() }
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it; session.edit(it.text) },
                        label = { Text("Link or text") },
                        readOnly = session.saving,
                        modifier = Modifier.fillMaxWidth().weight(1f).focusRequester(focus),
                    )
                    val error = session.error
                    val colors = MaterialTheme.colorScheme
                    Text(
                        text = error ?: "Enter to save · Shift+Enter for a new line · Esc to close",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error == null) colors.onSurfaceVariant else colors.error,
                    )
                    session.duplicateStatus?.let { status ->
                        Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = save, enabled = !session.saving, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text(if (session.saving) "Saving…" else "Save to Inbox") }
                        Button(
                            onClick = { scope.launch(start = CoroutineStart.UNDISPATCHED) { session.checkDuplicates() } },
                            enabled = !session.saving && !session.duplicateChecking && session.text.isNotBlank(),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) { Text(if (session.duplicateChecking) "Checking…" else "Check for duplicates") }
                    }
                }
            }
        }
    }
}
