package org.example.stash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrayClipboardCaptureTest {
    @Test fun traySelectionReportsSuccessOnlyAfterSaveAndOffersUndo() = runBlocking {
        val pending = CompletableDeferred<Unit>()
        var reads = 0
        var shown = 0
        val session = ClipboardCaptureSession({ reads++; "text" },
            { text, kind -> Capture("id", text, kind, 42) }, { "mutation" },
            { pending.await() }, { _, _ -> })
        val action = TrayClipboardCapture(session) { shown++ }
        assertEquals(0, reads)
        val save = launch(start = CoroutineStart.UNDISPATCHED) { action.capture() }
        assertEquals(1, shown)
        assertTrue(session.busy)
        assertFalse(session.canUndo)
        assertEquals("Saving to Inbox…", session.status)
        action.capture()
        assertEquals(1, reads)
        pending.complete(Unit)
        save.join()
        assertEquals("Saved to Inbox.", session.status)
        assertTrue(session.canUndo)
    }

    @Test fun selectingAgainAfterFailureKeepsOriginalInputForRetry() = runBlocking {
        var reads = 0
        var attempts = 0
        val session = ClipboardCaptureSession({ reads++; "original" },
            { text, kind -> Capture("id", text, kind, 42) }, { "mutation" },
            { if (++attempts == 1) error("failed") }, { _, _ -> })
        val action = TrayClipboardCapture(session) {}
        action.capture()
        action.capture()
        assertEquals(1, reads)
        assertEquals(1, attempts)
        assertEquals("original", session.failedText)
        session.retry()
        assertEquals(2, attempts)
        assertTrue(session.canUndo)
    }
}
