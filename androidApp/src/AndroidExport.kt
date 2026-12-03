package org.example.stash

import java.io.IOException
import java.io.OutputStream

// Read the snapshot before opening the chosen document, so a read failure cannot truncate it.
internal suspend fun writeRecoveryExport(snapshot: suspend () -> String, open: () -> OutputStream?) {
    val json = snapshot()
    val output = open() ?: throw IOException("Could not open export document")
    output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
}
