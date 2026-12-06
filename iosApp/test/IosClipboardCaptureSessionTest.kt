package org.example.stash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosClipboardCaptureSessionTest {
    @Test fun blankTextIsRejectedWithoutWriting() = runBlocking {
        var writes = 0
        val session = IosClipboardCaptureSession(
            create = { text -> Capture("id", text, classifyCapture(text), 1) },
            persist = { writes++ }, trash = { _, _ -> }, isTrashed = { true }, newMutationId = { "undo" },
        )
        assertFailsWith<IllegalArgumentException> { session.save(" \n") }
        assertEquals(0, writes)
        assertNull(session.pending)
        assertNull(session.undo)
    }

    @Test fun retryKeepsOriginalTextAndIdentityAfterAnUncertainSave() = runBlocking {
        val attempts = mutableListOf<Capture>()
        val session = IosClipboardCaptureSession(
            create = { text -> Capture("id", text, classifyCapture(text), 123) },
            persist = { item -> attempts += item; if (attempts.size == 1) error("uncertain") },
            trash = { _, _ -> }, isTrashed = { true }, newMutationId = { "undo" },
        )
        assertFailsWith<IllegalStateException> { session.save("  text\nhttps://example.com\n") }
        assertEquals("  text\nhttps://example.com\n", session.pending?.text)
        assertNull(session.undo)
        assertFailsWith<IllegalStateException> { session.save("different text") }
        session.retry()
        assertEquals(attempts[0], attempts[1])
        assertNull(session.pending)
        assertEquals("id", session.undo?.itemId)
    }

    @Test fun successAndUndoAreNotReportedBeforeDurableOperationsFinish() = runBlocking {
        val committed = CompletableDeferred<Unit>()
        val trashed = CompletableDeferred<Unit>()
        var mutationId: String? = null
        val session = IosClipboardCaptureSession(
            create = { text -> Capture("id", text, classifyCapture(text), 1) },
            persist = { committed.await() },
            trash = { _, mutation -> mutationId = mutation; trashed.await() },
            isTrashed = { true }, newMutationId = { "mutation" },
        )
        val save = async { session.save("https://example.com") }
        kotlinx.coroutines.yield()
        assertNull(session.undo)
        committed.complete(Unit)
        save.await()
        val undo = async { session.undoLast() }
        kotlinx.coroutines.yield()
        assertEquals("id", session.undo?.itemId)
        trashed.complete(Unit)
        undo.await()
        assertEquals("mutation", mutationId)
        assertNull(session.undo)
    }

    @Test fun failedUndoKeepsMutationIdentityForRetry() = runBlocking {
        val mutations = mutableListOf<String>()
        val session = IosClipboardCaptureSession(
            create = { text -> Capture("id", text, classifyCapture(text), 1) },
            persist = {}, trash = { _, mutation -> mutations += mutation; if (mutations.size == 1) error("uncertain") },
            isTrashed = { true }, newMutationId = { "mutation" },
        )
        session.save("test")
        assertFailsWith<IllegalStateException> { session.undoLast() }
        assertTrue(session.undo != null)
        session.undoLast()
        assertEquals(listOf("mutation", "mutation"), mutations)
    }
}
