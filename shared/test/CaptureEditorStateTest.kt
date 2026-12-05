package org.example.stash

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureEditorStateTest {
    @Test fun tracksDraftAndPendingSaveIndependently() {
        val state = CaptureEditorState()
        assertFalse(state.hasDraft)
        assertFalse(state.saving)
        state.updateDraft("draft")
        state.savingState.value = true
        assertTrue(state.hasDraft)
        assertTrue(state.saving)
        state.savingState.value = false
        assertTrue(state.hasDraft)
        state.updateDraft("")
        assertFalse(state.hasDraft)
    }
}
