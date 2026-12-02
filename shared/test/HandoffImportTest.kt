package org.example.stash

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class HandoffImportTest {
    @Test fun cancellationIsNotTreatedAsAnImportFailure() = runBlocking {
        val capture = Capture("first", "first", CaptureKind.NOTE, 1)
        var retryOffered = false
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
            override suspend fun capture(item: Capture) { throw CancellationException() }
        }
        assertFailsWith<CancellationException> {
            importHandoffCapturesWithRetry(listOf(capture), store, {}) { retryOffered = true }
        }
        assertFalse(retryOffered)
    }

    @Test fun pendingRetryBlocksLaterBatchesAndCanBeCancelled() = runBlocking {
        val capture = Capture("first", "first", CaptureKind.NOTE, 1)
        val waiting = CompletableDeferred<Unit>()
        val retry = CompletableDeferred<Unit>()
        var laterBatchStarted = false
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
            override suspend fun capture(item: Capture) { throw IllegalStateException() }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            importHandoffCapturesWithRetry(listOf(capture), store, {}) {
                waiting.complete(Unit)
                retry.await()
            }
            laterBatchStarted = true
        }
        waiting.await()
        assertFalse(laterBatchStarted)
        job.cancel()
        job.join()
        assertFalse(laterBatchStarted)
    }

    @Test fun failedImportIsRetriedBeforeProcessingTheNextBatch() = runBlocking {
        val first = Capture("first", "first", CaptureKind.NOTE, 1)
        val second = Capture("second", "second", CaptureKind.NOTE, 2)
        val events = mutableListOf<String>()
        var fail = true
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
                events += "read ${item.id}"
                if (item == first && fail) throw IllegalStateException()
            }
        }
        importHandoffCapturesWithRetry(listOf(first), store, { events += "ack $it" }) {
            events += "retry"
            fail = false
        }
        importHandoffCapturesWithRetry(listOf(second), store, { events += "ack $it" }) { error("Unexpected failure") }
        assertEquals(listOf("read first", "retry", "read first", "ack first", "read second", "ack second"), events)
    }

    @Test fun failedBatchCanBeReplayedWithoutAcknowledgingFailedEntry() = runBlocking {
        val first = Capture("first", "first", CaptureKind.NOTE, 1)
        val second = Capture("second", "second", CaptureKind.NOTE, 2)
        val saved = mutableMapOf<String, Capture>()
        val acknowledged = mutableListOf<String>()
        var fail = true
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
            override suspend fun items(query: String) = saved.values.toList()
            override suspend fun capture(item: Capture) {
                if (item == second && fail) throw IllegalStateException()
                saved[item.id] = item
            }
        }
        assertFailsWith<IllegalStateException> {
            importHandoffCaptures(listOf(first, second), store) { acknowledged += it }
        }
        assertEquals(listOf("first"), acknowledged)
        fail = false
        importHandoffCaptures(listOf(first, second), store) { acknowledged += it }
        assertEquals(listOf(first, second), saved.values.toList())
        assertEquals(listOf("first", "first", "second"), acknowledged)
    }
}
