package org.example.stash

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

/** A separate activity keeps incoming shares independent of the main library UI. */
class ShareActivity : ComponentActivity() {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main)
    private val databaseDelegate = lazy {
        Room.databaseBuilder<StashDatabase>(applicationContext, getDatabasePath("stash.db").absolutePath)
            .setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
    }
    private val database by databaseDelegate
    private var capture: Capture? = null
    private var state by mutableStateOf(ShareState.SAVING)
    private var undoMutationId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = savedInstanceState?.getString("text") ?: sharedText(intent)
        val id = savedInstanceState?.getString("id") ?: UUID.randomUUID().toString()
        val createdAt = savedInstanceState?.getLong("createdAt") ?: System.currentTimeMillis()
        capture = try { text?.let { shareCapture(it, id, createdAt) } } catch (_: IllegalArgumentException) { null }
        undoMutationId = savedInstanceState?.getString("undoMutationId")
        state = when {
            capture == null -> ShareState.UNSUPPORTED
            else -> ShareState.entries.firstOrNull { it.name == savedInstanceState?.getString("state") }
                ?: ShareState.SAVING
        }
        setContent {
            BackHandler(enabled = state == ShareState.SAVING || state == ShareState.UNDOING) {}
            Column(Modifier.safeDrawingPadding()) {
                Text(when (state) {
                    ShareState.SAVING -> "Saving to Inbox…"
                    ShareState.SAVED -> "Saved to Inbox."
                    ShareState.FAILED -> "Could not save. Retry or copy the text below."
                    ShareState.UNSUPPORTED -> "This share does not contain supported plain text."
                    ShareState.UNDOING -> "Moving to Trash…"
                    ShareState.UNDO_FAILED -> "Could not move to Trash. Retry undo."
                    ShareState.UNDONE -> "Moved to Trash. You can restore it there."
                }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (state == ShareState.FAILED) {
                    SelectionContainer { Text(capture?.text.orEmpty()) }
                    Button(onClick = { save() }) { Text("Retry") }
                }
                if (state == ShareState.SAVED || state == ShareState.UNDO_FAILED) {
                    Button(onClick = { undo() }) { Text(if (state == ShareState.UNDO_FAILED) "Retry undo" else "Undo") }
                }
                if (state != ShareState.SAVING && state != ShareState.UNDOING) Button(onClick = { finish() }) { Text("Done") }
            }
        }
        if (state == ShareState.SAVING) save()
        if (state == ShareState.UNDOING) undo()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A share can arrive while this activity is saving or showing its result.
        // Give it a separate activity and capture identity without cancelling the first save.
        startActivity(Intent(intent).setClass(this, ShareActivity::class.java).setFlags(0))
    }

    private fun save() {
        val item = capture ?: return
        state = ShareState.SAVING
        scope.launch {
            try {
                RoomCaptureStore(database).capture(item)
                state = ShareState.SAVED
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { state = ShareState.FAILED }
        }
    }

    private fun undo() {
        val item = capture ?: return
        val mutationId = undoMutationId ?: UUID.randomUUID().toString().also { undoMutationId = it }
        state = ShareState.UNDOING
        scope.launch {
            try {
                RoomCaptureStore(database).setTrashed(item.id, true, mutationId)
                state = ShareState.UNDONE
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { state = ShareState.UNDO_FAILED }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        capture?.let {
            outState.putString("text", it.text)
            outState.putString("id", it.id)
            outState.putLong("createdAt", it.createdAt)
        }
        outState.putString("state", state.name)
        outState.putString("undoMutationId", undoMutationId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        job.invokeOnCompletion { if (databaseDelegate.isInitialized()) database.close() }
    }

    private fun sharedText(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain" || intent.hasExtra(Intent.EXTRA_STREAM)) return null
        val clip = intent.clipData
        if (clip != null && (0 until clip.itemCount).any { clip.getItemAt(it).uri != null }) return null
        return try { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() } catch (_: RuntimeException) { null }
    }
}

private enum class ShareState { SAVING, SAVED, FAILED, UNSUPPORTED, UNDOING, UNDO_FAILED, UNDONE }
