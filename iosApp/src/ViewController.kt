package org.example.stash

import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.window.ComposeUIViewController
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

class SharedCapture(val id: String, val text: String, val createdAt: Long)

private class HandoffBatch(val entries: List<SharedCapture>, val acknowledge: (String) -> Unit)

// Swift submits snapshots on the main thread. The controller consumes them in order.
class HandoffImports {
    private val batches = Channel<HandoffBatch>(Channel.UNLIMITED)
    fun submit(entries: List<SharedCapture>, acknowledge: (String) -> Unit) {
        batches.trySend(HandoffBatch(entries, acknowledge))
    }
    internal suspend fun next(): Pair<List<SharedCapture>, (String) -> Unit> {
        val batch = batches.receive()
        return batch.entries to batch.acknowledge
    }
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
fun ViewController(imports: HandoffImports) = ComposeUIViewController {
    val directory = NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)!!.path!!
    val database = remember { Room.databaseBuilder<StashDatabase>("$directory/stash.db").setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2).build() }
    DisposableEffect(database) { onDispose { database.close() } }
    val store = remember(database) { RoomCaptureStore(database) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(store, imports) {
        while (true) {
            val (entries, acknowledge) = imports.next()
            retry = null
            try {
                val captures = entries.map { Capture(it.id, it.text, classifyCapture(it.text), it.createdAt) }
                importHandoffCaptures(captures, store) { id ->
                    refresh++
                    acknowledge(id)
                }
                failed = false
                ready = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                failed = true
                retry = { imports.submit(entries, acknowledge) }
            }
        }
    }
    when {
        ready -> Column {
            if (failed) {
                Text("Could not import shared captures.")
                Button(onClick = { retry?.invoke() }) { Text("Retry") }
            }
            App(store, externalRefresh = refresh)
        }
        failed -> Column {
            Text("Could not import shared captures.")
            Button(onClick = { retry?.invoke() }) { Text("Retry") }
            Button(onClick = { ready = true }) { Text("Open Stash without importing") }
        }
        else -> Text("Importing shared captures…")
    }
}
