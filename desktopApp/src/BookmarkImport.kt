package org.example.stash

import java.io.StringReader
import java.net.URI
import javax.swing.text.MutableAttributeSet
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLEditorKit
import javax.swing.text.html.parser.ParserDelegator

/** Parses browser Netscape bookmark HTML without loading links or external resources. */
internal fun parseBookmarkExport(input: String, importedAt: Long = System.currentTimeMillis()): ImportPreview {
    require(Regex("(?i)<!DOCTYPE\\s+NETSCAPE-Bookmark-file-1\\s*>").containsMatchIn(input)) {
        "Choose a browser bookmarks HTML export."
    }
    val messages = mutableListOf<ImportMessage>()
    val skipped = mutableListOf<ImportSkipped>()
    var position = 0
    val callback = object : HTMLEditorKit.ParserCallback() {
        override fun handleStartTag(tag: HTML.Tag, attrs: MutableAttributeSet, pos: Int) {
            if (tag != HTML.Tag.A) return
            position++
            if (position > 2_000) return
            val url = attrs.getAttribute(HTML.Attribute.HREF)?.toString()
            val uri = try { url?.let(::URI) } catch (_: Exception) { null }
            if (url == null || uri == null || uri.scheme?.lowercase() !in listOf("http", "https") || uri.host.isNullOrBlank() || url.any { it.isWhitespace() }) {
                skipped += ImportSkipped(position, "Unsupported or invalid URL")
                return
            }
            val dateKey = attrs.attributeNames.toList().firstOrNull { it.toString().equals("add_date", ignoreCase = true) }
            val seconds = dateKey?.let { attrs.getAttribute(it)?.toString()?.toLongOrNull() }
            val createdAt = seconds?.takeIf { it >= 0 && it <= Long.MAX_VALUE / 1000 }?.times(1000) ?: importedAt
            messages += ImportMessage(url, createdAt)
        }
    }
    ParserDelegator().parse(StringReader(input), callback, true)
    require(position <= 2_000) { "This export exceeds the 2,000-bookmark limit." }
    return ImportPreview(messages, skipped)
}
