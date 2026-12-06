package org.example.stash

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickCaptureDuplicateTest {
    private class Store : CaptureStore {
        var read: suspend (String) -> List<Capture> = { emptyList() }
        val saved = mutableListOf<Capture>()
        override suspend fun items(query: String) = read(query)
        override suspend fun capture(item: Capture) { saved += item }
        override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = Unit
        override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String) = Unit
        override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String) = Unit
        override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) = Unit
        override suspend fun collections(): List<StashCollection> = emptyList()
        override suspend fun tags(): List<StashTag> = emptyList()
        override suspend fun itemTags(): List<ItemTag> = emptyList()
        override suspend fun deleteTag(id: String, mutationId: String) = Unit
        override suspend fun renameTag(id: String, name: String, mutationId: String) = Unit
        override suspend fun createTag(id: String, name: String) = Unit
        override suspend fun setTag(itemId: String, tagId: String, present: Boolean, mutationId: String) = Unit
        override suspend fun renameCollection(id: String, name: String, mutationId: String) = Unit
        override suspend fun deleteCollection(id: String, mutationId: String) = Unit
        override suspend fun createCollection(id: String, name: String) = Unit
        override suspend fun setCollection(itemId: String, collectionId: String?, mutationId: String) = Unit
    }
    private fun session(store: Store) = QuickCaptureSession(store) { text, kind -> Capture("new", text, kind, 42) }

    @Test fun checksRealPersistedItemsAndStillSavesAnotherCopy() = runBlocking {
        val directory = Files.createTempDirectory("stash-quick-duplicate")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).build()
        val initial = open()
        try { RoomCaptureStore(initial).capture(Capture("first", "persisted note", CaptureKind.NOTE, 1)) } finally { initial.close() }
        val reopened = open()
        try {
            val store = RoomCaptureStore(reopened)
            val session = QuickCaptureSession(store) { text, kind -> Capture("second", text, kind, 2) }
            session.edit("persisted note")
            session.checkDuplicates()
            assertEquals("Exact matches: Inbox 1. You can still save.", session.duplicateStatus)
            assertTrue(session.save())
            assertEquals(setOf("first", "second"), store.items().map { it.id }.toSet())
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun checkIsExactAdvisoryAndIncludesTrash() = runBlocking {
        val store = Store().apply { read = { listOf(Capture("1", "same", CaptureKind.NOTE, 1, trashed = true), Capture("2", "SAME", CaptureKind.NOTE, 2)) } }
        val session = session(store)
        session.edit("same")
        session.checkDuplicates()
        assertEquals("Exact matches: Trash 1. You can still save.", session.duplicateStatus)
        assertTrue(session.save())
        assertEquals("same", store.saved.single().text)
    }

    @Test fun reportsExactMatchCountsByLocation() = runBlocking {
        val store = Store().apply { read = { listOf(
            Capture("1", "same", CaptureKind.NOTE, 1),
            Capture("2", "same", CaptureKind.NOTE, 2, archived = true),
            Capture("3", "same", CaptureKind.NOTE, 3, archived = true),
            Capture("4", "same", CaptureKind.NOTE, 4, trashed = true),
            Capture("5", "same more", CaptureKind.NOTE, 5),
            Capture("6", "SAME", CaptureKind.NOTE, 6),
        ) } }
        val session = session(store)
        session.edit("same")
        session.checkDuplicates()
        assertEquals("Exact matches: Inbox 1 · Archive 2 · Trash 1. You can still save.", session.duplicateStatus)
        assertTrue(session.save())
        assertEquals("same", store.saved.single().text)
    }

    @Test fun editedDraftIgnoresStaleResultAndAllowsNewCheck() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val store = Store().apply { read = { release.await(); listOf(Capture("1", "old", CaptureKind.NOTE, 1)) } }
        val session = session(store)
        session.edit("old")
        val check = launch(start = CoroutineStart.UNDISPATCHED) { session.checkDuplicates() }
        assertTrue(session.duplicateChecking)
        session.edit("new")
        assertFalse(session.duplicateChecking)
        release.complete(Unit)
        check.join()
        assertNull(session.duplicateStatus)
        session.checkDuplicates()
        assertEquals("No exact match found.", session.duplicateStatus)
    }

    @Test fun saveDoesNotWaitForTheDuplicateCheck() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val store = Store().apply { read = { release.await(); listOf(Capture("1", "draft", CaptureKind.NOTE, 1)) } }
        val session = session(store)
        session.edit("draft")
        val check = launch(start = CoroutineStart.UNDISPATCHED) { session.checkDuplicates() }
        assertTrue(session.duplicateChecking)
        assertTrue(session.save())
        assertEquals("draft", store.saved.single().text)
        release.complete(Unit)
        check.join()
        assertNull(session.duplicateStatus)
        assertFalse(session.duplicateChecking)
    }

    @Test fun failureOffersRetryWithoutChangingDraft() = runBlocking {
        val store = Store().apply { read = { error("unavailable") } }
        val session = session(store)
        session.edit("draft")
        session.checkDuplicates()
        assertEquals("Could not check for duplicates. Please try again.", session.duplicateStatus)
        assertEquals("draft", session.text)
        assertFalse(session.duplicateChecking)
        store.read = { emptyList() }
        session.checkDuplicates()
        assertEquals("No exact match found.", session.duplicateStatus)
    }
}
