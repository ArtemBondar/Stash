package org.example.stash

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ShareCaptureTest {
    @Test fun preservesMixedTextAndClassifiesStandaloneLink() {
        assertEquals("Read https://example.com\nmore", shareCapture("Read https://example.com\nmore", "id", 12).text)
        assertEquals(CaptureKind.NOTE, shareCapture("Read https://example.com\nmore", "id", 12).kind)
        assertEquals(CaptureKind.LINK, shareCapture("https://example.com", "id", 12).kind)
    }

    @Test fun rejectsBlankInputAndKeepsIdentityForRetry() {
        assertFailsWith<IllegalArgumentException> { shareCapture("  ", "id", 12) }
        assertEquals(shareCapture("hello", "id", 12), shareCapture("hello", "id", 12))
    }
}
