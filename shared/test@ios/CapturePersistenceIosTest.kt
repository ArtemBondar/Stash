package org.example.stash

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CapturePersistenceIosTest {
    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
    @Test fun persistsAndRetriesAfterReopen() = runBlocking {
        val path = NSTemporaryDirectory() + NSUUID().UUIDString + ".db"
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val item = Capture("id", "Café 100%_ https://example.org/Path", CaptureKind.NOTE, 1)
        val first = open()
        RoomCaptureStore(first).capture(item)
        RoomCaptureStore(first).capture(item.copy(id = "hidden", profile = "other"))
        assertEquals(listOf(item), RoomCaptureStore(first).items("CAFÉ"))
        RoomCaptureStore(first).setFavorite(item.id, true, "favorite-id")
        RoomCaptureStore(first).createTag("ideas", "Ideas")
        RoomCaptureStore(first).renameTag("ideas", "Work", "rename-tag")
        RoomCaptureStore(first).setTag(item.id, "ideas", true, "tag-id")
        RoomCaptureStore(first).createTag("deleted", "Deleted")
        RoomCaptureStore(first).setTag(item.id, "deleted", true, "deleted-assignment")
        RoomCaptureStore(first).deleteTag("deleted", "tag-deletion")
        RoomCaptureStore(first).createCollection("reading", "Reading")
        RoomCaptureStore(first).setCollection(item.id, "reading", "assign-id")
        RoomCaptureStore(first).renameCollection("reading", "Books", "rename-id")
        assertEquals(listOf(StashCollection("reading", "Books")), RoomCaptureStore(first).collections())
        RoomCaptureStore(first).deleteCollection("reading", "delete-id")
        first.close()
        val reopened = open()
        try {
            RoomCaptureStore(reopened).capture(item)
            assertFailsWith<CaptureConflict> { RoomCaptureStore(reopened).capture(item.copy(text = "different")) }
            assertEquals(listOf(item.copy(favorite = true)), RoomCaptureStore(reopened).items())
            for (query in listOf("CAFÉ", "%_", "example.org/path", "")) {
                assertEquals(listOf(item.copy(favorite = true)), RoomCaptureStore(reopened).items(query))
            }
            assertEquals(emptyList(), RoomCaptureStore(reopened).items("%missing_"))
            assertEquals(2, reopened.dao().outboxCount())
            assertEquals(listOf(StashTag("ideas", "Work")), RoomCaptureStore(reopened).tags())
            assertEquals(listOf(ItemTag(item.id, "ideas")), RoomCaptureStore(reopened).itemTags())
            assertEquals(1, reopened.dao().tagDeletions().size)
            RoomCaptureStore(reopened).deleteTag("deleted", "tag-deletion")
            assertFailsWith<IllegalArgumentException> { RoomCaptureStore(reopened).renameTag("deleted", "New", "deleted-rename") }
            assertEquals(emptyList(), RoomCaptureStore(reopened).collections())
            assertEquals(1, reopened.dao().collectionDeletions().size)
            assertEquals(1, reopened.dao().collectionRenames().size)
            val exported = Json.parseToJsonElement(RoomCaptureStore(reopened).exportJson()).jsonObject
            val tables = exported.getValue("tables").jsonObject
            assertEquals(listOf("id"), tables.getValue("CaptureRow").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
            assertEquals(listOf("tag-deletion"), tables.getValue("TagDeletion").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
            assertEquals(listOf("delete-id"), tables.getValue("CollectionDeletion").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
            assertEquals(1, tables.getValue("OutboxEntry").jsonArray.size)
            RoomCaptureStore(reopened).deleteCollection("reading", "delete-id")
        } finally {
            reopened.close()
            NSFileManager.defaultManager.removeItemAtPath(path, null)
        }
    }
}
