package org.example.stash

import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.window.ComposeUIViewController
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

class SharedCapture(val id: String, val text: String, val createdAt: Long)
class SharedUndo(val id: String, val capture: SharedCapture)

internal class HandoffBatch(val entries: List<SharedCapture>, val undos: List<SharedUndo>, val acknowledge: (String) -> Unit, val acknowledgeUndo: (String) -> Unit)

// Swift submits snapshots on the main thread. The controller consumes them in order.
class HandoffImports {
    private val batches = Channel<HandoffBatch>(Channel.UNLIMITED)
    fun submit(entries: List<SharedCapture>, undos: List<SharedUndo>, acknowledge: (String) -> Unit, acknowledgeUndo: (String) -> Unit) {
        batches.trySend(HandoffBatch(entries, undos, acknowledge, acknowledgeUndo))
    }
    internal suspend fun next(): HandoffBatch = batches.receive()
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
fun ViewController(imports: HandoffImports, snapshotQueue: () -> String?, prepareExport: (String, String) -> String?, prepareMarkdown: (String) -> String?, shareExport: (String) -> Boolean) = ComposeUIViewController {
    val directory = NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)!!.path!!
    val database = remember { Room.databaseBuilder<StashDatabase>("$directory/stash.db").setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build() }
    DisposableEffect(database) { onDispose { database.close() } }
    val store = remember(database) { RoomCaptureStore(database) }
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(store, imports) {
        val retryRequests = Channel<Unit>()
        while (true) {
            val batch = imports.next()
            val captures = batch.entries.map { Capture(it.id, it.text, classifyCapture(it.text), it.createdAt) }
            importHandoffCapturesWithRetry(
                captures, store,
                acknowledge = { id ->
                    refresh++
                    batch.acknowledge(id)
                },
            ) {
                failed = true
                retry = { retryRequests.trySend(Unit) }
                retryRequests.receive()
                retry = null
            }
            while (true) {
                try {
                    for (undo in batch.undos) {
                        val item = undo.capture
                        importHandoffUndo(Capture(item.id, item.text, classifyCapture(item.text), item.createdAt), undo.id, store) {
                            refresh++
                            batch.acknowledgeUndo(it)
                        }
                    }
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                    retry = { retryRequests.trySend(Unit) }
                    retryRequests.receive()
                    retry = null
                }
            }
            failed = false
            ready = true
        }
    }
    when {
        ready -> Column {
            fun export(markdown: Boolean) {
                exporting = true
                exportError = false
                scope.launch {
                    try {
                        val file = if (markdown) {
                            val snapshot = store.exportMarkdown()
                            withContext(Dispatchers.Default) { prepareMarkdown(snapshot) }
                        } else {
                            // Queue first: an acknowledged capture is already committed to Room.
                            val queue = withContext(Dispatchers.Default) { snapshotQueue() }
                                ?: error("Queue snapshot unavailable")
                            val snapshot = store.exportJson()
                            withContext(Dispatchers.Default) { prepareExport(snapshot, queue) }
                        } ?: error("Export preparation failed")
                        exportError = !shareExport(file)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        exportError = true
                    } finally {
                        exporting = false
                    }
                }
            }
            ClipboardCaptureControls(store) { refresh++ }
            Row {
                Button(enabled = !exporting, onClick = { export(false) }) {
                    Text(if (exporting) "Preparing export…" else "Export JSON")
                }
                Button(enabled = !exporting, onClick = { export(true) }) { Text("Export Markdown") }
            }
            if (exportError) Text("Could not prepare export. Please try again.")
            if (failed) {
                Text("Could not import shared captures.")
                retry?.let { action -> Button(onClick = action) { Text("Retry") } }
            }
            App(store, externalRefresh = refresh)
        }
        failed -> Column {
            Text("Could not import shared captures.")
            retry?.let { action -> Button(onClick = action) { Text("Retry") } }
            Button(onClick = { ready = true }) { Text("Open Stash without importing") }
        }
        else -> Text("Importing shared captures…")
    }
}
