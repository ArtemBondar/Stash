package org.example.stash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClipboardCaptureSessionTest {
    @Test fun pendingClipboardReadBlocksASecondRequest() = runBlocking {
        val clipboard = CompletableDeferred<String?>()
        var reads = 0
        val session = ClipboardCaptureSession({ reads++; clipboard.await() },
            { text, kind -> Capture("item", text, kind, 42) }, { "mutation" }, {}, { _, _ -> })
        val read = launch(start = CoroutineStart.UNDISPATCHED) { session.saveClipboard() }
        assertTrue(session.busy)
        session.saveClipboard()
        assertEquals(1, reads)
        clipboard.complete("hello")
        read.join()
        assertTrue(session.canUndo)
    }
    @Test fun savesOnlyAfterExplicitReadAndOffersUndoAfterCommit() = runBlocking {
        var reads = 0
        val saved = mutableListOf<Capture>()
        val trashed = mutableListOf<Pair<String, String>>()
        val session = ClipboardCaptureSession({ reads++; "https://example.com" },
            { text, kind -> Capture("item", text, kind, 42) }, { "mutation" },
            { saved += it }, { id, mutation -> trashed += id to mutation })
        assertEquals(0, reads)
        session.saveClipboard()
        assertEquals(1, reads)
        assertEquals(CaptureKind.LINK, saved.single().kind)
        assertTrue(session.canUndo)
        session.undo()
        assertEquals(listOf("item" to "mutation"), trashed)
        assertFalse(session.canUndo)
    }

    @Test fun pendingWriteDoesNotReportSuccessOrAllowAnotherCapture() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var reads = 0
        val session = ClipboardCaptureSession({ reads++; "hello" },
            { text, kind -> Capture("item", text, kind, 42) }, { "mutation" },
            { release.await() }, { _, _ -> })
        val save = launch(start = CoroutineStart.UNDISPATCHED) { session.saveClipboard() }
        assertTrue(session.busy)
        assertFalse(session.canUndo)
        session.saveClipboard()
        assertEquals(1, reads)
        release.complete(Unit)
        save.join()
        assertFalse(session.busy)
        assertTrue(session.canUndo)
    }

    @Test fun failedWriteRetainsCaptureForRetryWithoutRereadingClipboard() = runBlocking {
        var reads = 0
        val attempts = mutableListOf<Capture>()
        val session = ClipboardCaptureSession({ reads++; "original" },
            { text, kind -> Capture("item", text, kind, 42) }, { "mutation" },
            { attempts += it; if (attempts.size == 1) error("failed") }, { _, _ -> })
        session.saveClipboard()
        assertFalse(session.canUndo)
        assertTrue(session.canRetry)
        session.retry()
        assertEquals(1, reads)
        assertEquals(attempts[0], attempts[1])
        assertTrue(session.canUndo)
    }

    @Test fun emptyClipboardAndUndoFailureAreRecoverable() = runBlocking {
        var text = " "
        val mutationIds = mutableListOf<String>()
        val session = ClipboardCaptureSession({ text },
            { value, kind -> Capture("item", value, kind, 42) }, { "mutation" }, {},
            { _, mutation -> mutationIds += mutation; if (mutationIds.size == 1) error("failed") })
        session.saveClipboard()
        assertFalse(session.canUndo)
        assertEquals("Clipboard text is empty or unavailable. Copy text and try again.", session.status)
        text = "hello"
        session.saveClipboard()
        session.undo()
        assertTrue(session.canUndo)
        session.undo()
        assertEquals(listOf("mutation", "mutation"), mutationIds)
        assertFalse(session.canUndo)
    }
}
