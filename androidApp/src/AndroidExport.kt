package org.example.stash

import java.io.IOException
import java.io.OutputStream

internal enum class ExportFormat(val mimeType: String, val fileName: String, val successMessage: String) {
    JSON("application/json", "stash-backup.json", "JSON backup saved."),
    MARKDOWN("text/markdown", "stash-export.md", "Markdown export saved.");
}

internal suspend fun writeExport(
    format: ExportFormat,
    json: suspend () -> String,
    markdown: suspend () -> String,
    open: () -> OutputStream?,
) = writeRecoveryExport(if (format == ExportFormat.JSON) json else markdown, open)

// Read the snapshot before opening the chosen document, so a read failure cannot truncate it.
internal suspend fun writeRecoveryExport(snapshot: suspend () -> String, open: () -> OutputStream?) {
    val content = snapshot()
    val output = open() ?: throw IOException("Could not open export document")
    output.use { it.write(content.toByteArray(Charsets.UTF_8)) }
}
