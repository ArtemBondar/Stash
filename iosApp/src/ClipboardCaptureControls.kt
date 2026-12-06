package org.example.stash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import platform.UIKit.UIPasteboard
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
@Composable
internal fun ClipboardCaptureControls(store: CaptureStore, onChange: () -> Unit) {
    val session = remember(store) {
        IosClipboardCaptureSession(
            create = { text -> Capture(Uuid.random().toString(), text, classifyCapture(text), Clock.System.now().toEpochMilliseconds()) },
            persist = { store.capture(it) },
            trash = { id, mutation -> store.setTrashed(id, true, mutation) },
            isTrashed = { id -> store.items().any { it.id == id && it.trashed } },
            newMutationId = { Uuid.random().toString() },
        )
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failedSave by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var canUndo by remember { mutableStateOf(false) }

    fun save(text: String?) {
        if (busy) return
        if (text.isNullOrBlank()) {
            status = "Clipboard text is empty or unavailable."
            return
        }
        busy = true
        status = null
        scope.launch {
            try {
                session.save(text)
                canUndo = true
                status = "Saved to Stash"
                onChange()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (session.pending == null) status = captureFailureMessage(e) else failedSave = true
            } finally { busy = false }
        }
    }

    Column {
        Row {
            Button(enabled = !busy && !failedSave, onClick = { save(UIPasteboard.generalPasteboard.string) }) {
                Text("Save clipboard text")
            }
            if (canUndo) TextButton(enabled = !busy && !failedSave, onClick = {
                busy = true
                scope.launch {
                    try {
                        session.undoLast()
                        canUndo = false
                        status = "Moved to Trash"
                        onChange()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) {
                        status = "Could not confirm undo. Please retry."
                    } finally { busy = false }
                }
            }) { Text("Undo") }
        }
        status?.let { Text(it) }
    }
    if (failedSave) AlertDialog(
        onDismissRequest = {},
        title = { Text("Save could not be confirmed") },
        text = {
            Column {
                Text("This text may have been saved. Retry to confirm, or copy it before dismissing.")
                SelectionContainer { Text(session.pending?.text.orEmpty(), modifier = Modifier.verticalScroll(rememberScrollState())) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    session.retry()
                    failedSave = false
                    canUndo = true
                    status = "Saved to Stash"
                    onChange()
                } catch (e: CancellationException) { throw e } catch (_: Exception) {
                    // Keep the same pending capture and retry control.
                } finally { busy = false }
            }
        }) { Text("Retry") } },
        dismissButton = { TextButton(enabled = !busy, onClick = {
            session.dismissPending()
            failedSave = false
            status = "Save was not confirmed."
        }) { Text("Dismiss") } },
    )
}
