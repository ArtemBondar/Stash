package org.example.stash

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

class MainActivity : ComponentActivity() {
    private var externalRefresh by mutableIntStateOf(0)
    private val exportJob = SupervisorJob()
    private val exportScope = CoroutineScope(exportJob + Dispatchers.Main)
    private val database by lazy {
        Room.databaseBuilder<StashDatabase>(applicationContext, getDatabasePath("stash.db").absolutePath)
            .setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val store = remember(database) { RoomCaptureStore(database) }
            var exporting by remember { mutableStateOf(false) }
            var status by remember { mutableStateOf<String?>(null) }
            fun saveExport(uri: Uri?, format: ExportFormat) {
                if (uri != null && !exporting) {
                    exporting = true
                    status = null
                    exportScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                writeExport(format, { store.exportJson() }, { store.exportMarkdown() },
                                    { contentResolver.openOutputStream(uri, "w") })
                            }
                            status = format.successMessage
                        } catch (e: CancellationException) { throw e
                        } catch (e: Exception) {
                            status = "Could not save export. The selected file may be incomplete. Please try again."
                        } finally { exporting = false }
                    }
                }
            }
            val jsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.JSON.mimeType)) {
                saveExport(it, ExportFormat.JSON)
            }
            val markdownPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.MARKDOWN.mimeType)) {
                saveExport(it, ExportFormat.MARKDOWN)
            }
            Column(Modifier.safeDrawingPadding()) {
                Button(onClick = {
                    status = null
                    try {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = clipboard.primaryClip
                        val item = if (clip?.itemCount == 1) clip.getItemAt(0) else null
                        val text = if (item?.uri == null && item?.intent == null) item?.text?.toString() else null
                        if (text.isNullOrBlank()) {
                            status = "Clipboard text is empty or unavailable."
                        } else {
                            startActivity(Intent(this@MainActivity, ShareActivity::class.java).apply {
                                action = Intent.ACTION_SEND
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, text)
                            })
                        }
                    } catch (_: Exception) {
                        status = "Could not read or save clipboard text. Please try again."
                    }
                }) { Text("Save clipboard text") }
                Button(enabled = !exporting, onClick = {
                    status = null
                    try { jsonPicker.launch(ExportFormat.JSON.fileName) }
                    catch (e: Exception) { status = "Could not open the save picker. Please try again." }
                }) { Text(if (exporting) "Exporting…" else "Export JSON") }
                Button(enabled = !exporting, onClick = {
                    status = null
                    try { markdownPicker.launch(ExportFormat.MARKDOWN.fileName) }
                    catch (e: Exception) { status = "Could not open the save picker. Please try again." }
                }) { Text("Export Markdown") }
                Text("Exports contain your saved content. Choose a destination you trust.")
                status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                App(store, externalRefresh = externalRefresh)
            }
        }
    }
    override fun onResume() {
        super.onResume()
        // Another activity may have committed captures while the library was paused.
        externalRefresh++
    }

    override fun onDestroy() {
        super.onDestroy()
        exportScope.cancel()
        // A provider write can be blocking; wait for its coroutine before closing Room.
        exportJob.invokeOnCompletion { database.close() }
    }
}
