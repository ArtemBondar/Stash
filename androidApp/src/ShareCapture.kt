package org.example.stash

internal fun shareCapture(text: String, id: String, createdAt: Long): Capture =
    Capture(id, text, classifyCapture(text), createdAt)
