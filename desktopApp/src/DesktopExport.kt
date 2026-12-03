package org.example.stash

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

// Never replace an existing backup; remove only the new file if writing it fails.
internal fun writeExport(path: Path, content: String) {
    val channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    try {
        channel.use {
            val bytes = ByteBuffer.wrap(content.toByteArray(Charsets.UTF_8))
            while (bytes.hasRemaining()) it.write(bytes)
            it.force(true)
        }
    } catch (failure: Throwable) {
        try { Files.deleteIfExists(path) } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
        throw failure
    }
}
