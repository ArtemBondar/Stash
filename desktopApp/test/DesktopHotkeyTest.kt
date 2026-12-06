package org.example.stash

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopHotkeyTest {
    @Test fun supportsPhysicalLetterAndNumberKeysWithOptionalShift() {
        assertEquals(0, hotkeyKeys["A"])
        assertEquals(12, hotkeyKeys["Q"])
        assertEquals(18, hotkeyKeys["1"])
        assertEquals(29, hotkeyKeys["0"])
        assertEquals(48, hotkeyKeys.size)
        assertEquals(hotkeyKeys.size, hotkeyKeys.values.toSet().size)
        hotkeyKeys.values.forEach { code ->
            assertEquals(HotkeyConfig(768, code), HotkeyConfig.parse("768:$code"))
        }
        assertEquals(HotkeyConfig(768, 0), HotkeyConfig.parse("768:0"))
        assertEquals(HotkeyConfig(4608, 18), HotkeyConfig.parse("4608:18"))
        assertEquals(null, HotkeyConfig.parse("512:0"))
    }
    @Test fun distinctShortcutsDispatchTheirOwnActionsAndRejectCollision() {
        val callbacks = mutableMapOf<HotkeyConfig, () -> Unit>()
        val register: (HotkeyConfig, () -> Unit) -> AutoCloseable = { config, activate ->
            check(config !in callbacks) { "conflict" }
            callbacks[config] = activate
            AutoCloseable { callbacks.remove(config) }
        }
        var quick = 0
        var clipboard = 0
        val first = DesktopHotkeyManager(register, { quick++ }, {})
        val second = DesktopHotkeyManager(register, { clipboard++ }, {})
        val quickKey = HotkeyConfig(768, 0)
        val clipboardKey = HotkeyConfig(4608, 18)
        assertTrue(first.change(quickKey).isSuccess)
        assertTrue(second.change(quickKey).isFailure)
        assertTrue(second.change(clipboardKey).isSuccess)
        callbacks.getValue(quickKey)()
        callbacks.getValue(clipboardKey)()
        assertEquals(1, quick)
        assertEquals(1, clipboard)
        first.close()
        second.close()
        assertTrue(callbacks.isEmpty())
    }

    @Test fun rejectsUnmodifiedOrUnknownKeys() {
        assertEquals(null, HotkeyConfig.parse("0:103"))
        assertEquals(null, HotkeyConfig.parse("4352:999"))
        assertEquals(null, HotkeyConfig.parse("bad"))
        assertEquals(HotkeyConfig(4352, 103), HotkeyConfig.parse("4352:103"))
    }

    @Test fun configurationSurvivesReopenAndCanBeDisabled() {
        val dir = java.nio.file.Files.createTempDirectory("stash-hotkey-test").toFile()
        try {
            val file = java.io.File(dir, "shortcut")
            assertEquals(null, HotkeyFile(file).read())
            val config = HotkeyConfig(4352, 103)
            HotkeyFile(file).write(config)
            assertEquals(config, HotkeyFile(file).read())
            val shiftedLetter = HotkeyConfig(768, 0)
            HotkeyFile(file).write(shiftedLetter)
            assertEquals(shiftedLetter, HotkeyFile(file).read())
            HotkeyFile(file).write(null)
            assertEquals(null, HotkeyFile(file).read())
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedReplacementKeepsPreviousRegistrationAndSetting() {
        val active = mutableListOf<HotkeyConfig>()
        var saved: HotkeyConfig? = null
        val old = HotkeyConfig(4352, 103)
        val next = HotkeyConfig(4352, 111)
        val manager = DesktopHotkeyManager(
            register = { config, _ -> if (config == next) error("conflict") else { active.add(config); AutoCloseable { active.remove(config) } } },
            activate = {},
            save = { saved = it },
        )
        assertTrue(manager.change(old).isSuccess)
        assertTrue(manager.change(next).isFailure)
        assertEquals(old, saved)
        assertEquals(listOf(old), active)
        manager.close()
        assertTrue(active.isEmpty())
    }

    @Test fun failedPersistenceClosesCandidateAndKeepsPrevious() {
        val active = mutableListOf<HotkeyConfig>()
        val old = HotkeyConfig(4352, 103)
        val next = HotkeyConfig(4352, 111)
        val manager = DesktopHotkeyManager(
            register = { config, _ -> active.add(config); AutoCloseable { active.remove(config) } },
            activate = {},
            save = { if (it == next) error("disk full") },
        )
        assertTrue(manager.change(old).isSuccess)
        assertTrue(manager.change(next).isFailure)
        assertEquals(listOf(old), active)
        manager.close()
        assertFalse(active.isNotEmpty())
    }
}
