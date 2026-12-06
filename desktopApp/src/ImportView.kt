package org.example.stash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@Composable
internal fun ImportView(session: ImportSession, bookmarks: Boolean = false, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(16.dp)) {
        Text(if (bookmarks) "Review browser bookmarks" else "Review Telegram Saved Messages")
        Text("${session.entries.size} ${if (bookmarks) "bookmarks" else "text messages"} found; ${session.skipped.size} unsupported or invalid records skipped.")
        Text("${session.duplicateCount} exact text matches in Stash or earlier in this export. This is a snapshot.")
        Row {
            Checkbox(checked = session.includeDuplicates, onCheckedChange = { session.includeDuplicates = it }, enabled = !session.started)
            Text("Import exact duplicates too")
        }
        Text(if (bookmarks) "Bookmark titles, folders and other metadata are not imported." else "Attachments, hidden link destinations and message metadata are not imported.")
        Text("Choose items before importing. Selection is locked after import starts so retry is safe.")
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(session.entries) { index, entry ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row {
                        Checkbox(checked = entry.selected, onCheckedChange = { entry.selected = it }, enabled = !session.started,
                            modifier = Modifier.semantics { contentDescription = "Include item ${index + 1}" })
                        Column {
                            if (entry.duplicate) Text("Exact duplicate")
                            Text(entry.capture.text)
                        }
                    }
                    HorizontalDivider()
                }
            }
            items(session.skipped) { skipped -> Text("Record ${skipped.position}: ${skipped.reason}") }
        }
        Text("Saved: ${session.saved}")
        session.error?.let { Text(it) }
        Row {
            Button(enabled = !session.busy && session.entries.any { it.selected && !it.done && (!it.duplicate || session.includeDuplicates) }, onClick = {
                scope.launch(start = CoroutineStart.UNDISPATCHED) { session.run() }
            }) { Text(if (session.started) "Retry remaining" else "Import") }
            Button(enabled = !session.busy, onClick = close) { Text("Close") }
        }
    }
}
