package org.example.stash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Shares one quick-capture window across the main window, tray, and global shortcut. */
internal class QuickCaptureLauncher(
    private val createSession: () -> QuickCaptureSession,
    private val activate: () -> Unit,
) {
    var session by mutableStateOf<QuickCaptureSession?>(null)
        private set

    fun open() {
        val current = session
        if (current == null || (current.saved && current.canClose)) session = createSession()
        activate()
    }

    fun close() {
        if (session?.canClose == true) session = null
    }
}
