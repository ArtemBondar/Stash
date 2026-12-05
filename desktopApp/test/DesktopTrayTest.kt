package org.example.stash

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopTrayTest {
    @Test fun failedInstallationLeavesMainWindowAvailable() {
        val state = DesktopTrayState()
        state.install { throw UnsupportedOperationException() }
        assertFalse(state.installed)
        assertTrue(state.mainVisible)
        assertFalse(state.closeMain())
    }

    @Test fun repeatedTrayRequestsTriggerWindowActivation() {
        val state = DesktopTrayState()
        state.showMain()
        state.showMain()
        state.showQuickCapture()
        state.showQuickCapture()
        assertEquals(2, state.mainActivation)
        assertEquals(2, state.quickActivation)
    }

    @Test fun installedTrayCanHideAndRestoreMainWindow() {
        val state = DesktopTrayState()
        state.install { AutoCloseable {} }
        assertTrue(state.closeMain())
        assertFalse(state.mainVisible)
        state.showMain()
        assertTrue(state.mainVisible)
        state.close()
        assertFalse(state.installed)
    }
}

class DesktopShutdownTest {
    @Test fun pendingWorkBlocksExitWithoutPrompting() {
        var prompted = false
        assertFalse(canExitDesktop(busy = true, hasUnsavedInput = true) { prompted = true; true })
        assertFalse(prompted)
    }

    @Test fun exitRequiresConfirmationToProtectMainWindowDraft() {
        assertFalse(canExitDesktop(busy = false, hasUnsavedInput = true) { false })
        assertTrue(canExitDesktop(busy = false, hasUnsavedInput = true) { true })
        assertTrue(canExitDesktop(busy = false, hasUnsavedInput = false) { error("Unexpected prompt") })
    }
}
