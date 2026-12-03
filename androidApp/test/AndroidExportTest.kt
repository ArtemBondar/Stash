package org.example.stash

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AndroidExportTest {
    @Test fun snapshotIsWrittenAsUtf8AndClosed() = runBlocking {
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true; super.close() }
        }
        writeRecoveryExport({ "{\"text\":\"Привіт\"}" }, { output })
        assertEquals("{\"text\":\"Привіт\"}", output.toString("UTF-8"))
        assertTrue(closed)
    }

    @Test fun markdownUsesMarkdownSnapshotAndWritesExactUtf8() = runBlocking {
        val output = ByteArrayOutputStream()
        writeExport(ExportFormat.MARKDOWN, { error("JSON must not be read") }, { "# Stash export\nПривіт\n```" }, { output })
        assertEquals("# Stash export\nПривіт\n```", output.toString("UTF-8"))
    }

    @Test fun jsonStillUsesJsonSnapshot() = runBlocking {
        val output = ByteArrayOutputStream()
        writeExport(ExportFormat.JSON, { "{\"text\":\"saved\"}" }, { error("Markdown must not be read") }, { output })
        assertEquals("{\"text\":\"saved\"}", output.toString("UTF-8"))
    }

    @Test fun markdownSnapshotFailureDoesNotOpenDestination() = runBlocking {
        var opened = false
        assertFailsWith<IllegalStateException> {
            writeExport(ExportFormat.MARKDOWN, { "{}" }, { error("snapshot failed") }, { opened = true; ByteArrayOutputStream() })
        }
        assertEquals(false, opened)
    }

    @Test fun unavailableOrFailingDestinationDoesNotReportSuccess() = runBlocking {
        assertFailsWith<IOException> { writeRecoveryExport({ "{}" }, { null }) }
        assertFailsWith<IOException> {
            writeRecoveryExport({ "{}" }, { object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) { throw IOException("failed") }
            } })
        }
        Unit
    }

    @Test fun snapshotFailureDoesNotOpenDestination() = runBlocking {
        var opened = false
        assertFailsWith<IllegalStateException> {
            writeRecoveryExport({ error("snapshot failed") }, { opened = true; ByteArrayOutputStream() })
        }
        assertEquals(false, opened)
    }
}
