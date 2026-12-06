package org.example.stash

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.Carbon
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.swing.SwingUtilities

// Carbon virtual key codes are physical keys and therefore independent of keyboard layout.
internal val hotkeyKeys = linkedMapOf("F1" to 122, "F2" to 120, "F3" to 99, "F4" to 118, "F5" to 96, "F6" to 97, "F7" to 98, "F8" to 100, "F9" to 101, "F10" to 109, "F11" to 103, "F12" to 111)
private const val allowedModifiers = 256 or 2048 or 4096 // Command, Option, Control

internal data class HotkeyConfig(val modifiers: Int, val keyCode: Int) {
    override fun toString() = "$modifiers:$keyCode"
    companion object {
        fun parse(value: String): HotkeyConfig? {
            val parts = value.split(':')
            if (parts.size != 2) return null
            val modifiers = parts[0].toIntOrNull() ?: return null
            val key = parts[1].toIntOrNull() ?: return null
            if (modifiers == 0 || modifiers and allowedModifiers != modifiers || key !in hotkeyKeys.values) return null
            return HotkeyConfig(modifiers, key)
        }
    }
}

internal class DesktopHotkeyManager(
    private val register: (HotkeyConfig, () -> Unit) -> AutoCloseable,
    private val activate: () -> Unit,
    private val save: (HotkeyConfig?) -> Unit,
) : AutoCloseable {
    var config: HotkeyConfig? = null
        private set
    private var registration: AutoCloseable? = null

    fun change(next: HotkeyConfig?): Result<Unit> = runCatching {
        if (next == config) { save(next); return@runCatching }
        val candidate = next?.let { register(it, activate) }
        try { save(next) } catch (failure: Exception) { candidate?.close(); throw failure }
        val previous = registration
        config = next
        registration = candidate
        previous?.close()
    }

    fun restore(next: HotkeyConfig) { registration = register(next, activate); config = next }
    override fun close() { registration?.close(); registration = null; config = null }
}

internal class HotkeyFile(private val file: File) {
    fun read(): HotkeyConfig? {
        if (!file.exists()) return null
        val text = file.readText().trim()
        if (text == "disabled") return null
        return HotkeyConfig.parse(text) ?: error("Invalid saved shortcut configuration")
    }
    fun write(config: HotkeyConfig?) {
        file.parentFile.mkdirs()
        val temporary = File.createTempFile("hotkey-", ".tmp", file.parentFile)
        try {
            temporary.writeText(config?.toString() ?: "disabled")
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }
}

private interface AppCarbon : Carbon {
    fun GetApplicationEventTarget(): Pointer
}

private var nextHotkeyId = 0
internal fun registerMacHotkey(config: HotkeyConfig, activate: () -> Unit): AutoCloseable {
    check(SwingUtilities.isEventDispatchThread())
    val carbon = Native.load("Carbon", AppCarbon::class.java)
    val target = carbon.GetApplicationEventTarget()
    val id = ++nextHotkeyId
    val callback = Carbon.EventHandlerProcPtr { _, event, _ ->
        val received = Carbon.EventHotKeyID()
        // kEventParamDirectObject / typeEventHotKeyID
        val status = carbon.GetEventParameter(event, 0x2d2d2d2d, 0x686b6964, null, received.size(), null, received)
        received.read()
        if (status == 0 && received.signature == 0x73746173 && received.id == id) {
            SwingUtilities.invokeLater(activate)
            0
        } else -9874 // eventNotHandledErr allows another handler to receive the event.
    }
    val spec = Carbon.EventTypeSpec().apply { eventClass = 0x6b657962; eventKind = 5; write() }
    val handler = PointerByReference()
    val install = carbon.InstallEventHandler(target, callback, 1, arrayOf(spec), null, handler)
    check(install == 0) { "Unable to install shortcut handler (macOS error $install)" }
    val key = Carbon.EventHotKeyID.ByValue().apply { signature = 0x73746173; this.id = id }
    val ref = PointerByReference()
    val status = carbon.RegisterEventHotKey(config.keyCode, config.modifiers, key, target, 1, ref)
    if (status != 0) {
        carbon.RemoveEventHandler(handler.value)
        error(if (status == -9878) "Shortcut is already in use" else "Unable to register shortcut (macOS error $status)")
    }
    return object : AutoCloseable {
        // Keep the JNA callback strongly reachable until its native handler is removed.
        @Suppress("unused") private val retainedCallback = callback
        override fun close() {
            check(SwingUtilities.isEventDispatchThread())
            carbon.UnregisterEventHotKey(ref.value)
            carbon.RemoveEventHandler(handler.value)
        }
    }
}

internal fun configureDesktopHotkey(manager: DesktopHotkeyManager, title: String) {
    val current = manager.config
    val key = javax.swing.JComboBox((listOf("Choose a function key") + hotkeyKeys.keys).toTypedArray())
    if (current != null) key.selectedItem = hotkeyKeys.entries.first { it.value == current.keyCode }.key
    val command = javax.swing.JCheckBox("Command", current?.modifiers?.and(256) != 0 && current != null)
    val option = javax.swing.JCheckBox("Option", current?.modifiers?.and(2048) != 0 && current != null)
    val control = javax.swing.JCheckBox("Control", current?.modifiers?.and(4096) != 0 && current != null)
    val panel = javax.swing.JPanel().apply {
        layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
        add(javax.swing.JLabel("Choose a function key and at least one modifier."))
        add(key); add(command); add(option); add(control)
    }
    val options = arrayOf("Save", "Disable", "Cancel")
    when (javax.swing.JOptionPane.showOptionDialog(null, panel, title, javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.PLAIN_MESSAGE, null, options, options[2])) {
        0 -> {
            val modifiers = (if (command.isSelected) 256 else 0) or (if (option.isSelected) 2048 else 0) or (if (control.isSelected) 4096 else 0)
            val keyCode = hotkeyKeys[key.selectedItem as String]
            if (modifiers == 0 || keyCode == null) {
                javax.swing.JOptionPane.showMessageDialog(null, "Choose a function key and at least one modifier.", "Shortcut not saved", javax.swing.JOptionPane.ERROR_MESSAGE)
                return
            }
            manager.change(HotkeyConfig(modifiers, keyCode)).exceptionOrNull()?.let {
                javax.swing.JOptionPane.showMessageDialog(null, it.message ?: "Could not save shortcut.", "Shortcut not saved", javax.swing.JOptionPane.ERROR_MESSAGE)
            }
        }
        1 -> manager.change(null).exceptionOrNull()?.let {
            javax.swing.JOptionPane.showMessageDialog(null, it.message ?: "Could not disable shortcut.", "Shortcut not saved", javax.swing.JOptionPane.ERROR_MESSAGE)
        }
    }
}
