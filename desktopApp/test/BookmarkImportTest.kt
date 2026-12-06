package org.example.stash

import kotlin.test.*

class BookmarkImportTest {
    @Test fun parsesHttpBookmarksAndReportsUnsupportedLinks() {
        val result = parseBookmarkExport("""<!DOCTYPE NETSCAPE-Bookmark-file-1>
          <DL><p><DT><H3>Folder</H3><DL><p>
          <DT><A HREF="https://example.org/?a=1&amp;b=2" ADD_DATE="1700000000">Example</A>
          <DT><A HREF="javascript:alert(1)">Unsafe</A>
          <DT><A HREF="https://other.example/">Other</A>
          </DL><p></DL><p>""")
        assertEquals(listOf("https://example.org/?a=1&b=2", "https://other.example/"), result.messages.map { it.text })
        assertEquals(1700000000000, result.messages.first().createdAt)
        assertEquals(listOf(2), result.skipped.map { it.position })
    }

    @Test fun handlesMissingOrInvalidDatesAndLimits() {
        val header = "<!DOCTYPE NETSCAPE-Bookmark-file-1>"
        val result = parseBookmarkExport(header + "<DL><DT><A HREF='https://example.com' ADD_DATE='-1'>A</A></DL>", importedAt = 42)
        assertEquals(42, result.messages.single().createdAt)
        assertFailsWith<IllegalArgumentException> {
            parseBookmarkExport(header + "<DL>" + "<DT><A HREF='https://example.com'>A</A>".repeat(2001) + "</DL>")
        }
    }

    @Test fun rejectsNonBookmarkFiles() {
        assertFailsWith<IllegalArgumentException> { parseBookmarkExport("<html><a href='https://example.org'>Example</a></html>") }
    }
}
