package org.example.stash

import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.window.ComposeUIViewController
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

class SharedCapture(val id: String, val text: String, val createdAt: Long)

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
fun ViewController(pending: List<SharedCapture>, acknowledge: (String) -> Unit) = ComposeUIViewController {
    val directory = NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)!!.path!!
    val database = remember { Room.databaseBuilder<StashDatabase>("$directory/stash.db").setDriver(BundledSQLiteDriver()).build() }
    DisposableEffect(database) { onDispose { database.close() } }
    val store = remember(database) { RoomCaptureStore(database) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(store) {
        try {
            for (entry in pending) {
                store.capture(Capture(entry.id, entry.text, classifyCapture(entry.text), entry.createdAt))
                acknowledge(entry.id)
            }
            ready = true
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
    }
    when {
        failed -> Column {
            Text("Could not import shared captures. Reopen Stash to retry.")
            Button(onClick = { failed = false; ready = true }) { Text("Open Stash without importing") }
        }
        ready -> App(store)
        else -> Text("Importing shared captures…")
    }
}
