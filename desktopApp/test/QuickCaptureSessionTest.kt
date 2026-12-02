package org.example.stash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuickCaptureSessionTest {
    @Test fun writeFailureWithoutMessageOffersRetryAndRetainsDraft() = runBlocking {
        val store = object : CaptureStore {
            override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = error("Not used")
            override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String) = error("Not used")
            override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String) = error("Not used")
            override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) = error("Not used")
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
            override suspend fun items(query: String) = emptyList<Capture>()
            override suspend fun capture(item: Capture) { throw Exception() }
        }
        val session = QuickCaptureSession(store) { text, kind -> Capture("id", text, kind, 42) }
        session.edit("hello")

        assertFalse(session.save())
        assertEquals("hello", session.text)
        assertEquals("Could not save. Please try again.", session.error)
    }

    @Test fun failedWriteRetainsInputAndRetryUsesSameCapture() = runBlocking {
        val writes = mutableListOf<Capture>()
        val release = CompletableDeferred<Unit>()
        val store = object : CaptureStore {
            override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = error("Not used")
            override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String) = error("Not used")
            override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String) = error("Not used")
            override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) = error("Not used")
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
            override suspend fun items(query: String) = emptyList<Capture>()
            override suspend fun capture(item: Capture) {
                writes += item
                if (writes.size == 1) error("write failed")
                release.await()
            }
        }
        var issuedIds = 0
        val session = QuickCaptureSession(store) { text, kind -> Capture("id-${++issuedIds}", text, kind, 42) }
        assertFalse(session.save())
        assertTrue(writes.isEmpty())
        session.edit("hello")
        assertFalse(session.save())
        assertEquals("hello", session.text)
        assertTrue(session.error != null)
        val retry = launch(start = CoroutineStart.UNDISPATCHED) { assertTrue(session.save()) }
        assertTrue(session.saving)
        assertFalse(session.canClose)
        assertFalse(session.save())
        assertEquals(2, writes.size)
        release.complete(Unit)
        retry.join()
        assertEquals(writes[0], writes[1])
        assertTrue(session.canClose)
    }
}
