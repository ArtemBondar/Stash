package org.example.stash

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HandoffImportTest {
    @Test fun failedBatchCanBeReplayedWithoutAcknowledgingFailedEntry() = runBlocking {
        val first = Capture("first", "first", CaptureKind.NOTE, 1)
        val second = Capture("second", "second", CaptureKind.NOTE, 2)
        val saved = mutableMapOf<String, Capture>()
        val acknowledged = mutableListOf<String>()
        var fail = true
        val store = object : CaptureStore {
            override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = error("Not used")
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
