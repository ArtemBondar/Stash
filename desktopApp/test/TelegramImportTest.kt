package org.example.stash

import kotlin.test.*
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import kotlinx.coroutines.runBlocking

class TelegramImportTest {
    @Test fun importOnlyIncludesSelectedEntries() = runBlocking {
        val directory = Files.createTempDirectory("stash-selective-import")
        val db = Room.databaseBuilder<StashDatabase>(directory.resolve("stash.db").toString())
            .setDriver(BundledSQLiteDriver()).build()
        try {
            val store = RoomCaptureStore(db)
            var id = 0
            val session = ImportSession(
                ImportPreview(listOf(ImportMessage("first", 1), ImportMessage("second", 2)), emptyList()),
                emptyList(), store, { message -> Capture("${++id}", message.text, classifyCapture(message.text), message.createdAt) }, {},
            )
            session.entries[0].selected = false
            session.run()
            assertEquals(listOf("second"), store.items().map { it.text })
            assertEquals(1, session.saved)
        } finally { db.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun parsesTextAndEntitiesAndReportsUnsupportedRecords() {
        val result = parseTelegramExport("""{
            "name":"Saved Messages", "type":"personal_chat", "messages":[
              {"id":1,"type":"message","date_unixtime":"1700000000","text":["Hello ",{"type":"bold","text":"world"}]},
              {"id":2,"type":"message","date_unixtime":"1700000001","text":"https://example.org"},
              {"id":3,"type":"message","date_unixtime":"1700000002","text":"caption","photo":"photo.jpg"},
              {"id":4,"type":"service","text":""},
              {"id":5,"type":"message","date_unixtime":"bad","text":"invalid"}
            ]}""")
        assertEquals(listOf("Hello world", "https://example.org"), result.messages.map { it.text })
        assertEquals(1700000000000, result.messages.first().createdAt)
        assertEquals(listOf(3, 4, 5), result.skipped.map { it.position })
    }

    @Test fun rejectsWrongChatAndMalformedRoot() {
        assertFailsWith<IllegalArgumentException> { parseTelegramExport("{}") }
        assertFailsWith<IllegalArgumentException> { parseTelegramExport("""{"name":"Someone else","type":"personal_chat","messages":[]}""") }
    }

    @Test fun supportsOfficialSavedMessagesChatTypeWithoutAssumingEnglishName() {
        val parsed = parseTelegramExport("""{"name":"Збережене","type":"saved_messages","messages":[]}""")
        assertTrue(parsed.messages.isEmpty())
    }

    @Test fun skipsHiddenLinksEvenWhenTextIsPlainString() {
        val parsed = parseTelegramExport("""{"name":"Saved Messages","type":"personal_chat","messages":[
            {"type":"message","date_unixtime":"1","text":"label","text_entities":[{"type":"text_link","text":"label","href":"https://example.org"}]}
        ]}""")
        assertTrue(parsed.messages.isEmpty())
        assertEquals(1, parsed.skipped.size)
    }

    @Test fun duplicateChoiceAndPartialFailureRetryUseSameIds() = runBlocking {
        val directory = Files.createTempDirectory("stash-telegram")
        val db = Room.databaseBuilder<StashDatabase>(directory.resolve("stash.db").toString())
            .setDriver(BundledSQLiteDriver()).build()
        try {
            val room = RoomCaptureStore(db)
            val attempts = mutableListOf<String>()
            val store = object : CaptureStore by room {
                override suspend fun capture(item: Capture) {
                    attempts += item.id
                    room.capture(item)
                    if (item.id == "2" && attempts.count { it == "2" } == 1) error("lost response")
                }
            }
            var id = 0
            val session = ImportSession(
                ImportPreview(listOf(ImportMessage("a", 1), ImportMessage("b", 2), ImportMessage("a", 3)), emptyList()),
                emptyList(), store, { message -> Capture("${++id}", message.text, classifyCapture(message.text), message.createdAt) }, {},
            )
            assertEquals(1, session.duplicateCount)
            session.run()
            assertNotNull(session.error)
            assertEquals(1, session.saved)
            session.run()
            assertNull(session.error)
            assertEquals(2, session.saved)
            assertEquals(listOf("1", "2", "2"), attempts)
            assertEquals(setOf("a", "b"), room.items().map { it.text }.toSet())
            val include = ImportSession(
                ImportPreview(listOf(ImportMessage("a", 4)), emptyList()), room.items(), store,
                { message -> Capture("3", message.text, classifyCapture(message.text), message.createdAt) }, {},
            )
            assertEquals(1, include.duplicateCount)
            include.includeDuplicates = true
            include.run()
            assertEquals(3, room.items().size)
        } finally { db.close(); directory.toFile().deleteRecursively() }
    }
}
