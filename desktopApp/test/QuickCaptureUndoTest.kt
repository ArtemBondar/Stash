package org.example.stash

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class QuickCaptureUndoTest {
    @Test fun undoIsAvailableOnlyAfterCommitAndRetriedWithSameMutation() = runBlocking {
        val directory = Files.createTempDirectory("stash-quick-undo")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).build()
        val db = open()
        try {
            val room = RoomCaptureStore(db)
            val release = CompletableDeferred<Unit>()
            val mutations = mutableListOf<String>()
            val undoRelease = CompletableDeferred<Unit>()
            val store = object : CaptureStore by room {
                override suspend fun capture(item: Capture) { release.await(); room.capture(item) }
                override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) {
                    mutations += mutationId
                    undoRelease.await()
                    room.setTrashed(itemId, trashed, mutationId)
                    if (mutations.size == 1) error("response lost after commit")
                }
            }
            val session = QuickCaptureSession(store, newMutationId = { "undo-id" }) { text, kind -> Capture("item", text, kind, 42) }
            session.edit("test text")
            val save = launch(start = CoroutineStart.UNDISPATCHED) { assertTrue(session.save()) }
            assertFalse(session.canUndo)
            assertFalse(session.canClose)
            release.complete(Unit)
            save.join()
            assertTrue(session.canUndo)
            assertTrue(session.saved)
            val undo = launch(start = CoroutineStart.UNDISPATCHED) { session.undo() }
            assertFalse(session.canClose)
            assertFalse(session.undo())
            undoRelease.complete(Unit)
            undo.join()
            assertTrue(session.canUndo)
            assertNotNull(session.undoError)
            session.undo()
            assertFalse(session.canUndo)
            assertEquals(listOf("undo-id", "undo-id"), mutations)
        } finally { db.close() }
        val reopened = open()
        try {
            val item = RoomCaptureStore(reopened).items().single()
            assertEquals("test text", item.text)
            assertTrue(item.trashed)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
}
