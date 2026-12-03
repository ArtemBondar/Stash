package org.example.stash

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class DesktopExportTest {
    @Test fun writesUtf8SnapshotWithoutOverwritingAnExistingFile() {
        val directory = Files.createTempDirectory("stash-export-test")
        try {
            val target = directory.resolve("backup.json")
            writeExport(target, "{\"text\":\"Привіт\"}")
            assertEquals("{\"text\":\"Привіт\"}", Files.readString(target))
            assertFailsWith<java.nio.file.FileAlreadyExistsException> { writeExport(target, "replacement") }
            assertEquals("{\"text\":\"Привіт\"}", Files.readString(target))
            assertFalse(Files.exists(directory.resolve("other.json")))
        } finally { directory.toFile().deleteRecursively() }
    }
}
