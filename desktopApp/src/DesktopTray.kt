package org.example.stash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.Color
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage

/** Keeps a usable main window when the platform cannot register a tray icon. */
internal class DesktopTrayState {
    var installed by mutableStateOf(false)
        private set
    var mainVisible by mutableStateOf(true)
        private set
    var mainActivation by mutableStateOf(0)
        private set
    var quickActivation by mutableStateOf(0)
        private set
    private var registration: AutoCloseable? = null

    fun install(register: () -> AutoCloseable) {
        registration = try { register() } catch (_: Exception) { null }
        installed = registration != null
    }

    fun closeMain(): Boolean {
        if (!installed) return false
        mainVisible = false
        return true
    }

    fun showMain() { mainVisible = true; mainActivation++ }

    fun showQuickCapture() { quickActivation++ }

    fun close() {
        registration?.close()
        registration = null
        installed = false
    }
}

internal fun registerDesktopTray(showMain: () -> Unit, quickCapture: () -> Unit, saveClipboard: () -> Unit, quit: () -> Unit): AutoCloseable {
    check(SystemTray.isSupported())
    val image = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.color = Color(57, 72, 171)
        graphics.fillRoundRect(2, 2, 28, 28, 8, 8)
        graphics.color = Color.WHITE
        graphics.fillRect(9, 9, 14, 3)
        graphics.fillRect(9, 15, 14, 3)
        graphics.fillRect(9, 21, 10, 3)
    } finally { graphics.dispose() }
    val menu = PopupMenu().apply {
        add(MenuItem("Quick capture").apply { addActionListener { quickCapture() } })
        add(MenuItem("Save clipboard text").apply { addActionListener { saveClipboard() } })
        add(MenuItem("Open Stash").apply { addActionListener { showMain() } })
        addSeparator()
        add(MenuItem("Quit").apply { addActionListener { quit() } })
    }
    val icon = TrayIcon(image, "Stash", menu).apply {
        isImageAutoSize = true
        addActionListener { showMain() }
    }
    val tray = SystemTray.getSystemTray()
    tray.add(icon)
    return AutoCloseable { tray.remove(icon) }
}

internal fun canExitDesktop(busy: Boolean, hasUnsavedInput: Boolean, confirmQuit: () -> Boolean): Boolean =
    !busy && (!hasUnsavedInput || confirmQuit())

/** Called after Compose has made the window visible. */
internal fun activateDesktopWindow(window: java.awt.Frame, state: androidx.compose.ui.window.WindowState) {
    state.isMinimized = false
    window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
    window.toFront()
    window.requestFocus()
}
