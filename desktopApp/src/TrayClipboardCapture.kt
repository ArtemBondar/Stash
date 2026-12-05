package org.example.stash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal class TrayClipboardCapture(
    private val session: ClipboardCaptureSession,
    private val showFeedback: () -> Unit,
) {
    suspend fun capture() {
        showFeedback()
        if (!session.canRetry) session.saveClipboard()
    }
}

@Composable
internal fun ClipboardCaptureFeedback(session: ClipboardCaptureSession) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(session.status ?: "Preparing clipboard capture…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (session.canRetry) {
            SelectionContainer { Text(session.failedText.orEmpty(), Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) }
            Button(enabled = !session.busy, onClick = { scope.launch(start = CoroutineStart.UNDISPATCHED) { session.retry() } }) {
                Text("Retry save")
            }
        }
        if (session.canUndo) {
            Button(enabled = !session.busy, onClick = { scope.launch(start = CoroutineStart.UNDISPATCHED) { session.undo() } }) {
                Text("Undo clipboard capture")
            }
        }
    }
}
