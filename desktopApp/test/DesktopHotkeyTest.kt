package org.example.stash

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopHotkeyTest {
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
            register = { config -> if (config == next) error("conflict") else { active.add(config); AutoCloseable { active.remove(config) } } },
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
            register = { config -> active.add(config); AutoCloseable { active.remove(config) } },
            save = { if (it == next) error("disk full") },
        )
        assertTrue(manager.change(old).isSuccess)
        assertTrue(manager.change(next).isFailure)
        assertEquals(listOf(old), active)
        manager.close()
        assertFalse(active.isNotEmpty())
    }
}
