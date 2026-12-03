package org.example.stash

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CapturePersistenceTest {
    @Test fun undoCaptureIsDurableAndRetriesWithoutRepeatingTheMutation() = runBlocking {
        val directory = Files.createTempDirectory("stash-capture-undo")
        val db = Room.databaseBuilder<StashDatabase>(directory.resolve("stash.db").toString()).setDriver(BundledSQLiteDriver()).build()
        try {
            val store = RoomCaptureStore(db)
            val item = Capture("item", "keep original\n", CaptureKind.NOTE, 1)
            store.capture(item)
            val undo = CaptureUndo(item.id, "undo")
            undo.moveToTrash(store)
            undo.moveToTrash(store)
            assertEquals(item.copy(trashed = true), store.items().single())
            assertEquals(listOf("undo"), db.dao().trashedMutations().map { it.id })
            store.setTrashed(item.id, false, "restore")
            assertFailsWith<IllegalStateException> { undo.moveToTrash(store) }
            assertEquals(item, store.items().single())
        } finally { db.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun exportIncludesOfflineChangesAndAllItemsButNotOtherProfiles() = runBlocking {
        val directory = Files.createTempDirectory("stash-export")
        val db = Room.databaseBuilder<StashDatabase>(directory.resolve("stash.db").toString()).setDriver(BundledSQLiteDriver()).build()
        try {
            val store = RoomCaptureStore(db)
            store.capture(Capture("archived", "quote \" and newline\n🌍", CaptureKind.NOTE, 1))
            store.capture(Capture("trashed", "saved", CaptureKind.NOTE, 2))
            store.setArchived("archived", true, "archive-mutation")
            store.setTrashed("trashed", true, "trash-mutation")
            store.createTag("tag", "Work")
            store.setTag("archived", "tag", true, "tag-mutation")
            store.renameTag("tag", "Renamed", "tag-rename")
            store.deleteTag("tag", "tag-delete")
            store.createCollection("collection", "Ideas")
            store.setCollection("archived", "collection", "collection-assign")
            store.renameCollection("collection", "Ideas 2", "collection-rename")
            store.deleteCollection("collection", "collection-delete")
            db.dao().insertTag(TagRow("foreign", "private foreign", "other"))
            val snapshot = db.dao().exportSnapshot()
            assertEquals(setOf("archived", "trashed"), snapshot.captures.map { it.id }.toSet())
            assertEquals(2, snapshot.outbox.size)
            assertEquals(listOf("archive-mutation"), snapshot.archivedMutations.map { it.id })
            assertEquals(listOf("trash-mutation"), snapshot.trashedMutations.map { it.id })
            assertEquals(listOf("tag-mutation"), snapshot.tagMutations.map { it.id })
            assertEquals(listOf("tag"), snapshot.tags.map { it.id })
            assertEquals(listOf("tag-rename"), snapshot.tagRenames.map { it.id })
            assertEquals(listOf("tag-delete"), snapshot.tagDeletions.map { it.id })
            assertEquals(listOf("collection-assign"), snapshot.collectionMutations.map { it.id })
            assertEquals(listOf("collection-rename"), snapshot.collectionRenames.map { it.id })
            assertEquals(listOf("collection-delete"), snapshot.collectionDeletions.map { it.id })
            val tables = Json.parseToJsonElement(store.exportJson()).jsonObject.getValue("tables").jsonObject
            val captures = tables.getValue("CaptureRow").jsonArray
            assertEquals("quote \" and newline\n🌍", captures.single { it.jsonObject.getValue("id").jsonPrimitive.content == "archived" }.jsonObject.getValue("text").jsonPrimitive.content)
            assertEquals(2, tables.getValue("OutboxEntry").jsonArray.size)
            assertEquals("tag-mutation", tables.getValue("TagMutation").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
        } finally { db.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun markdownExportsAllLocalItemsAndCurrentState() = runBlocking {
        val directory = Files.createTempDirectory("stash-markdown")
        val db = Room.databaseBuilder<StashDatabase>(directory.resolve("stash.db").toString()).setDriver(BundledSQLiteDriver()).build()
        try {
            val store = RoomCaptureStore(db)
            val original = "quote \" and newline\n````\n🌍"
            store.capture(Capture("item", original, CaptureKind.NOTE, 42))
            store.capture(Capture("trash", "other", CaptureKind.NOTE, 43))
            db.dao().insert(CaptureRow("foreign", "private", CaptureKind.NOTE, 44, "other"))
            store.setFavorite("item", true, "favorite")
            store.setReadLater("item", true, "later")
            store.setArchived("item", true, "archive")
            store.setTrashed("trash", true, "trash-mutation")
            store.createCollection("collection", "Ideas")
            store.setCollection("item", "collection", "assignment")
            store.createTag("tag", "Work")
            store.setTag("item", "tag", true, "tag-assignment")
            val markdown = store.exportMarkdown()
            val records = Regex("(?m)^\\{.*\\}$").findAll(markdown).map { Json.parseToJsonElement(it.value).jsonObject }.toList()
            assertEquals(2, records.size)
            val item = records.single { it.getValue("id").jsonPrimitive.content == "item" }
            assertEquals(original, item.getValue("text").jsonPrimitive.content)
            assertEquals(true, item.getValue("favorite").jsonPrimitive.boolean)
            assertEquals(true, item.getValue("readLater").jsonPrimitive.boolean)
            assertEquals(true, item.getValue("archived").jsonPrimitive.boolean)
            assertEquals("collection", item.getValue("collectionId").jsonPrimitive.content)
            assertEquals("tag", item.getValue("tagIds").jsonArray.single().jsonPrimitive.content)
            assertEquals(true, records.single { it.getValue("id").jsonPrimitive.content == "trash" }.getValue("trashed").jsonPrimitive.boolean)
            kotlin.test.assertTrue(markdown.contains("`````text\n$original\n`````"))
        } finally { db.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun deletingTagPreservesItemsAndOtherTagsAcrossReopen() = runBlocking {
        val directory = Files.createTempDirectory("stash-tag-delete")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val db = open()
        val store = RoomCaptureStore(db)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createTag("gone", "Gone")
        store.createTag("kept", "Kept")
        store.setTag("item", "gone", true, "assign1")
        store.setTag("item", "kept", true, "assign2")
        db.dao().insertTag(TagRow("foreign", "Foreign", "another-profile"))
        assertFailsWith<IllegalArgumentException> { store.deleteTag("foreign", "foreign-delete") }
        store.deleteTag("gone", "delete1")
        store.deleteTag("gone", "delete1")
        assertFailsWith<IllegalStateException> { store.deleteTag("kept", "delete1") }
        assertFailsWith<IllegalArgumentException> { store.deleteTag("gone", "delete2") }
        assertFailsWith<IllegalArgumentException> { store.renameTag("gone", "New", "rename") }
        assertFailsWith<IllegalArgumentException> { store.setTag("item", "gone", true, "assign3") }
        db.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertEquals(listOf(StashTag("kept", "Kept")), next.tags())
            assertEquals(listOf(ItemTag("item", "kept")), next.itemTags())
            assertEquals("saved", reopened.dao().find("item")?.text)
            assertEquals(1, reopened.dao().tagDeletions().size)
            next.deleteTag("gone", "delete1")
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migrationFromVersionTenPreservesTags() = runBlocking {
        val directory = Files.createTempDirectory("stash-v10-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val db = open()
        val store = RoomCaptureStore(db)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createTag("tag", "Ideas")
        store.setTag("item", "tag", true, "assign")
        store.renameTag("tag", "Work", "rename")
        db.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE TagDeletion")
        connection.execSQL("UPDATE room_master_table SET identity_hash = '71e45f1aafc76702ce09e5bc2947eaef' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 10")
        connection.close()
        val migrated = open()
        try {
            val next = RoomCaptureStore(migrated)
            assertEquals(listOf(StashTag("tag", "Work")), next.tags())
            assertEquals(listOf(ItemTag("item", "tag")), next.itemTags())
            next.deleteTag("tag", "delete")
            assertEquals(emptyList(), next.tags())
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun renamingTagsPreservesMembershipAndRetries() = runBlocking {
        val directory = Files.createTempDirectory("stash-tag-rename")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createTag("tag", "Ideas")
        store.setTag("item", "tag", true, "assign")
        store.renameTag("tag", "Draft", "rename1")
        store.renameTag("tag", "Work", "rename2")
        store.renameTag("tag", "Draft", "rename1")
        assertFailsWith<IllegalStateException> { store.renameTag("tag", "Other", "rename1") }
        assertFailsWith<IllegalArgumentException> { store.renameTag("tag", "  ", "blank") }
        assertFailsWith<IllegalArgumentException> { store.renameTag("missing", "Other", "missing") }
        first.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertEquals(listOf(StashTag("tag", "Work")), next.tags())
            assertEquals(listOf(ItemTag("item", "tag")), next.itemTags())
            assertEquals("Ideas", reopened.dao().tagRow("tag")?.name)
            assertEquals(2, reopened.dao().tagRenames().size)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migrationFromVersionNinePreservesTagMembership() = runBlocking {
        val directory = Files.createTempDirectory("stash-v9-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createTag("tag", "Ideas")
        store.setTag("item", "tag", true, "assign")
        first.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE TagRename")
        connection.execSQL("UPDATE room_master_table SET identity_hash = 'e89aca487b6d90d4cc3c7da314b55f30' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 9")
        connection.close()
        val migrated = open()
        try {
            val next = RoomCaptureStore(migrated)
            assertEquals(listOf(ItemTag("item", "tag")), next.itemTags())
            next.renameTag("tag", "Work", "rename")
            assertEquals(listOf(StashTag("tag", "Work")), next.tags())
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun tagsPersistAcrossReopenAndMutationsAreIdempotent() = runBlocking {
        val directory = Files.createTempDirectory("stash-tags")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "original", CaptureKind.NOTE, 1))
        store.createTag("tag1", "Work")
        store.createTag("tag2", "Reading")
        store.setTag("item", "tag1", true, "m1")
        store.setTag("item", "tag2", true, "m2")
        store.setTag("item", "tag1", false, "m3")
        store.setTag("item", "tag1", true, "m1")
        assertFailsWith<IllegalStateException> { store.setTag("item", "tag1", false, "m1") }
        assertFailsWith<IllegalArgumentException> { store.createTag("blank", "  ") }
        assertFailsWith<IllegalArgumentException> { store.setTag("item", "missing", true, "m4") }
        first.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertEquals(listOf(StashTag("tag2", "Reading"), StashTag("tag1", "Work")), next.tags())
            assertEquals(listOf(ItemTag("item", "tag2")), next.itemTags())
            assertEquals("original", next.items().single().text)
            assertEquals(3, reopened.dao().tagMutations().size)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migrationFromVersionEightPreservesItemsAndAllowsTags() = runBlocking {
        val directory = Files.createTempDirectory("stash-v8-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        RoomCaptureStore(first).capture(Capture("item", "preserved", CaptureKind.NOTE, 1))
        first.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE TagMutation")
        connection.execSQL("DROP TABLE TagRow")
        connection.execSQL("UPDATE room_master_table SET identity_hash = '4179dfd6b72a95cbcd34ea1835bc09ee' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 8")
        connection.close()
        val migrated = open()
        try {
            val store = RoomCaptureStore(migrated)
            assertEquals("preserved", store.items().single().text)
            assertEquals(emptyList(), store.tags())
            store.createTag("tag", "Ideas")
            store.setTag("item", "tag", true, "mutation")
            assertEquals(listOf(ItemTag("item", "tag")), store.itemTags())
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun renamingCollectionPersistsAndRejectsInvalidChanges() = runBlocking {
        val directory = Files.createTempDirectory("stash-rename")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createCollection("reading", "Reading")
        store.setCollection("item", "reading", "assign")
        store.renameCollection("reading", "Draft", "first-rename")
        store.renameCollection("reading", "Books", "rename")
        store.renameCollection("reading", "Draft", "first-rename")
        store.renameCollection("reading", "Books", "rename")
        assertFailsWith<IllegalStateException> { store.renameCollection("reading", "Other", "rename") }
        assertFailsWith<IllegalArgumentException> { store.renameCollection("reading", "   ", "blank") }
        first.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertEquals(listOf(StashCollection("reading", "Books")), next.collections())
            assertEquals("reading", next.items().single().collectionId)
            assertEquals("Reading", reopened.dao().collection("reading")?.name)
            assertEquals(2, reopened.dao().collectionRenames().size)
            next.deleteCollection("reading", "delete")
            assertFailsWith<IllegalArgumentException> { next.renameCollection("reading", "Other", "after-delete") }
            Unit
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migrationFromVersionSevenPreservesCollections() = runBlocking {
        val directory = Files.createTempDirectory("stash-v7-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        RoomCaptureStore(first).createCollection("reading", "Reading")
        first.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE CollectionRename")
        connection.execSQL("UPDATE room_master_table SET identity_hash = 'e79e65d763ca29b01bf148af86c84eb1' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 7")
        connection.close()
        val migrated = open()
        try {
            val next = RoomCaptureStore(migrated)
            assertEquals(listOf(StashCollection("reading", "Reading")), next.collections())
            next.renameCollection("reading", "Books", "rename")
            assertEquals(listOf(StashCollection("reading", "Books")), next.collections())
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun deletingCollectionPreservesItemsAndPersistsTombstone() = runBlocking {
        val directory = Files.createTempDirectory("stash-delete-collection")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createCollection("collection", "Reading")
        store.setCollection("item", "collection", "assign")
        store.setTrashed("item", true, "trash")
        store.deleteCollection("collection", "delete")
        store.deleteCollection("collection", "delete")
        first.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertEquals(emptyList(), next.collections())
            assertEquals(null, next.items().single().collectionId)
            assertEquals("saved", next.items().single().text)
            assertEquals(true, next.items().single().trashed)
            assertEquals(1, reopened.dao().collectionDeletions().size)
            assertFailsWith<IllegalArgumentException> { next.setCollection("item", "collection", "after-delete") }
            assertFailsWith<IllegalStateException> { next.deleteCollection("other", "delete") }
            Unit
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migrationFromVersionSixRetainsMembership() = runBlocking {
        val directory = Files.createTempDirectory("stash-v6-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createCollection("collection", "Reading")
        store.setCollection("item", "collection", "assign")
        first.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE CollectionRename")
        connection.execSQL("DROP TABLE CollectionDeletion")
        connection.execSQL("UPDATE room_master_table SET identity_hash = '5571ed430cdbca3b49fddbeaa6acc700' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 6")
        connection.close()
        val migrated = open()
        try {
            val next = RoomCaptureStore(migrated)
            assertEquals("collection", next.items().single().collectionId)
            assertEquals(listOf(StashCollection("collection", "Reading")), next.collections())
            next.deleteCollection("collection", "delete")
            assertEquals(null, next.items().single().collectionId)
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun collectionDeletionFailureRollsBackMembership() = runBlocking {
        val directory = Files.createTempDirectory("stash-delete-rollback")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createCollection("collection", "Reading")
        store.setCollection("item", "collection", "assign")
        first.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TRIGGER reject_deletion BEFORE INSERT ON CollectionDeletion BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        connection.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertFailsWith<Exception> { next.deleteCollection("collection", "delete") }
            assertEquals("collection", next.items().single().collectionId)
            assertEquals(listOf(StashCollection("collection", "Reading")), next.collections())
            assertEquals(emptyList(), reopened.dao().collectionDeletions())
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun trashedPersistsAndRetriesWithoutDuplicatingMutation() = runBlocking {
        val directory = Files.createTempDirectory("stash-trash")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val item = Capture("one", "saved", CaptureKind.NOTE, 1)
        val first = open()
        RoomCaptureStore(first).capture(item)
        RoomCaptureStore(first).setTrashed(item.id, true, "mutation-1")
        RoomCaptureStore(first).setTrashed(item.id, true, "mutation-1")
        first.close()
        val reopened = open()
        try {
            val store = RoomCaptureStore(reopened)
            assertEquals(true, store.items().single().trashed)
            assertEquals(1, reopened.dao().trashedMutations().size)
            assertFailsWith<IllegalStateException> { store.setTrashed(item.id, false, "mutation-1") }
            store.setTrashed(item.id, false, "mutation-2")
            assertEquals(false, store.items().single().trashed)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun collectionsAndAssignmentsSurviveReopenAndRetry() = runBlocking {
        val directory = Files.createTempDirectory("stash-collections")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(Capture("item", "saved", CaptureKind.NOTE, 1))
        store.createCollection("collection", "Reading")
        store.createCollection("collection", "Reading")
        store.setCollection("item", "collection", "assign")
        store.setCollection("item", "collection", "assign")
        first.close()
        val reopened = open()
        try {
            val next = RoomCaptureStore(reopened)
            assertEquals(listOf(StashCollection("collection", "Reading")), next.collections())
            assertEquals("collection", next.items().single().collectionId)
            assertFailsWith<IllegalStateException> { next.setCollection("item", null, "assign") }
            assertFailsWith<IllegalArgumentException> { next.setCollection("item", "missing", "bad") }
            next.setCollection("item", null, "remove")
            assertEquals(null, next.items().single().collectionId)
            assertEquals("saved", next.items().single().text)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun migrationFromVersionFivePreservesItemsAndTrash() = runBlocking {
        val directory = Files.createTempDirectory("stash-v5-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val original = open()
        val store = RoomCaptureStore(original)
        store.capture(Capture("old", "saved", CaptureKind.NOTE, 1))
        store.setTrashed("old", true, "trash")
        original.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE CollectionRow")
        connection.execSQL("DROP TABLE CollectionAssignment")
        connection.execSQL("DROP TABLE CollectionMutation")
        connection.execSQL("UPDATE room_master_table SET identity_hash = '9364643e1665abaa8f1aab392ee84e8f' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 5")
        connection.close()
        val migrated = open()
        try {
            val next = RoomCaptureStore(migrated)
            assertEquals("saved", next.items().single().text)
            assertEquals(true, next.items().single().trashed)
            assertEquals(null, next.items().single().collectionId)
            assertEquals(emptyList(), next.collections())
            assertEquals(1, migrated.dao().trashedMutations().size)
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun archivedPersistsAndRetriesWithoutDuplicatingMutation() = runBlocking {
        val directory = Files.createTempDirectory("stash-archive")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val item = Capture("one", "saved", CaptureKind.NOTE, 1)
        val first = open()
        RoomCaptureStore(first).capture(item)
        RoomCaptureStore(first).setArchived(item.id, true, "mutation-1")
        RoomCaptureStore(first).setArchived(item.id, true, "mutation-1")
        first.close()
        val reopened = open()
        try {
            val store = RoomCaptureStore(reopened)
            assertEquals(true, store.items().single().archived)
            assertEquals(1, reopened.dao().archivedMutations().size)
            assertFailsWith<IllegalStateException> { store.setArchived(item.id, false, "mutation-1") }
            store.setArchived(item.id, false, "mutation-2")
            assertEquals(false, store.items().single().archived)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun migrationFromVersionFourPreservesArchiveAndPendingMutations() = runBlocking {
        val directory = Files.createTempDirectory("stash-v4-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val original = open()
        val store = RoomCaptureStore(original)
        store.capture(Capture("old", "saved", CaptureKind.NOTE, 1))
        store.setFavorite("old", true, "favorite")
        store.setReadLater("old", true, "later")
        store.setArchived("old", true, "archive")
        original.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE TrashedRow")
        connection.execSQL("DROP TABLE TrashedMutation")
        connection.execSQL("UPDATE room_master_table SET identity_hash = '21cd9700117627a480c2a0c66e08611f' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 4")
        connection.close()
        val migrated = open()
        try {
            val item = RoomCaptureStore(migrated).items().single()
            assertEquals(true, item.favorite)
            assertEquals(true, item.readLater)
            assertEquals(true, item.archived)
            assertEquals(false, item.trashed)
            assertEquals(1, migrated.dao().archivedMutations().size)
            assertEquals(0, migrated.dao().trashedMutations().size)
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migrationFromVersionThreePreservesExistingStateAndMutations() = runBlocking {
        val directory = Files.createTempDirectory("stash-v3-migration")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val original = open()
        val store = RoomCaptureStore(original)
        store.capture(Capture("old", "saved", CaptureKind.NOTE, 1))
        store.setFavorite("old", true, "favorite")
        store.setReadLater("old", true, "later")
        original.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("DROP TABLE ArchivedRow")
        connection.execSQL("DROP TABLE ArchivedMutation")
        connection.execSQL("UPDATE room_master_table SET identity_hash = '40e57885a6381b15af0ee5f93b0e90f7' WHERE id = 42")
        connection.execSQL("PRAGMA user_version = 3")
        connection.close()
        val migrated = open()
        try {
            val item = RoomCaptureStore(migrated).items().single()
            assertEquals(true, item.favorite)
            assertEquals(true, item.readLater)
            assertEquals(false, item.archived)
            assertEquals(1, migrated.dao().favoriteMutations().size)
            assertEquals(1, migrated.dao().readLaterMutations().size)
            assertEquals(0, migrated.dao().archivedMutations().size)
        } finally { migrated.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun readLaterPersistsAndRetriesWithoutDuplicatingMutation() = runBlocking {
        val directory = Files.createTempDirectory("stash-read-later")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val item = Capture("one", "saved", CaptureKind.NOTE, 1)
        val first = open()
        RoomCaptureStore(first).capture(item)
        RoomCaptureStore(first).setReadLater(item.id, true, "mutation-1")
        RoomCaptureStore(first).setReadLater(item.id, true, "mutation-1")
        first.close()
        val reopened = open()
        try {
            val store = RoomCaptureStore(reopened)
            assertEquals(true, store.items().single().readLater)
            assertEquals(1, reopened.dao().readLaterMutations().size)
            assertFailsWith<IllegalStateException> { store.setReadLater(item.id, false, "mutation-1") }
            store.setReadLater(item.id, false, "mutation-2")
            assertEquals(false, store.items().single().readLater)
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun transactionSurvivesReopenAndRetriesAreIdempotent() = runBlocking {
        val directory = Files.createTempDirectory("stash-capture")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val input = Capture("id", "original https://example.com", CaptureKind.NOTE, 1)
        val first = open()
        RoomCaptureStore(first).capture(input)
        RoomCaptureStore(first).capture(input)
        assertFailsWith<CaptureConflict> { RoomCaptureStore(first).capture(input.copy(text = "different")) }
        RoomCaptureStore(first).capture(input.copy(id = "second"))
        first.close()
        val reopened = open()
        try {
            assertEquals(setOf(input, input.copy(id = "second")), RoomCaptureStore(reopened).items().toSet())
            assertEquals(2, reopened.dao().outboxCount())
        } finally {
            reopened.close()
            directory.toFile().deleteRecursively()
        }
    }
    @Test fun searchUsesLiteralUnicodeSubstringAndLocalPartitionAfterReopen() = runBlocking {
        val directory = Files.createTempDirectory("stash-search")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val items = listOf(
            Capture("1", "Café 100%_done https://example.org/Path", CaptureKind.NOTE, 1),
            Capture("2", "other", CaptureKind.NOTE, 2),
            Capture("3", "Café hidden", CaptureKind.NOTE, 3, "another")
        )
        fun check(store: CaptureStore) = runBlocking {
            assertEquals(listOf(items[1], items[0]), store.items(""))
            for (query in listOf("CAFÉ", "%_", "example.org/path")) assertEquals(listOf(items[0]), store.items(query))
            assertEquals(emptyList(), store.items("%missing_"))
        }
        val first = open()
        items.forEach { RoomCaptureStore(first).capture(it) }
        check(RoomCaptureStore(first))
        first.close()
        val reopened = open()
        try { check(RoomCaptureStore(reopened)) } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }
    @Test fun failedOutboxInsertRollsBackItem() = runBlocking {
        val directory = Files.createTempDirectory("stash-rollback")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val initial = open()
        initial.dao().rows()
        initial.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TRIGGER reject_outbox BEFORE INSERT ON OutboxEntry BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        connection.close()
        val database = open()
        try {
            assertFailsWith<Exception> { RoomCaptureStore(database).capture(Capture("failed", "text", CaptureKind.NOTE, 1)) }
            assertNull(database.dao().find("failed"))
            assertEquals(0, database.dao().outboxCount())
        } finally {
            database.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test fun favoriteSurvivesReopenAndRetryAndKeepsCaptureIdempotent() = runBlocking {
        val directory = Files.createTempDirectory("stash-favorite")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val item = Capture("one", "saved", CaptureKind.NOTE, 1)
        val first = open()
        val store = RoomCaptureStore(first)
        store.capture(item)
        store.setFavorite(item.id, true, "mutation-1")
        store.setFavorite(item.id, true, "mutation-1")
        store.capture(item)
        assertEquals(1, first.dao().favoriteMutations().size)
        first.close()
        val reopened = open()
        try {
            val reopenedStore = RoomCaptureStore(reopened)
            assertEquals(true, reopenedStore.items().single().favorite)
            reopenedStore.setFavorite(item.id, false, "mutation-2")
            assertEquals(false, reopenedStore.items().single().favorite)
            assertEquals(listOf(true, false), reopened.dao().favoriteMutations().map { it.favorite })
            reopenedStore.setFavorite(item.id, true, "mutation-1")
            assertEquals(false, reopenedStore.items().single().favorite)
            assertFailsWith<IllegalStateException> { reopenedStore.setFavorite(item.id, false, "mutation-1") }
            Unit
        } finally { reopened.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun migratesVersionOneWithoutLosingItemsOrOutbox() = runBlocking {
        val directory = Files.createTempDirectory("stash-migration")
        val path = directory.resolve("stash.db").toString()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TABLE CaptureRow (id TEXT NOT NULL PRIMARY KEY, text TEXT NOT NULL, kind TEXT NOT NULL, createdAt INTEGER NOT NULL, profile TEXT NOT NULL)")
        connection.execSQL("CREATE TABLE OutboxEntry (id TEXT NOT NULL PRIMARY KEY, itemId TEXT NOT NULL, profile TEXT NOT NULL)")
        connection.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        connection.execSQL("INSERT INTO room_master_table VALUES (42, 'e53a789730a9459a754ae3b010d38e83')")
        connection.execSQL("INSERT INTO CaptureRow VALUES ('old', 'original', 'NOTE', 1, 'local')")
        connection.execSQL("INSERT INTO OutboxEntry VALUES ('old', 'old', 'local')")
        connection.execSQL("PRAGMA user_version = 1")
        connection.close()
        val database = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        try {
            val store = RoomCaptureStore(database)
            assertEquals(Capture("old", "original", CaptureKind.NOTE, 1), store.items().single())
            assertEquals(1, database.dao().outboxCount())
            store.setFavorite("old", true, "migrated")
            assertEquals(true, store.items().single().favorite)
        } finally { database.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun favoriteMutationFailureRollsBackAndCannotChangeAnotherProfile() = runBlocking {
        val directory = Files.createTempDirectory("stash-favorite-rollback")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val initial = open()
        val store = RoomCaptureStore(initial)
        store.capture(Capture("local", "text", CaptureKind.NOTE, 1))
        store.capture(Capture("other", "private", CaptureKind.NOTE, 1, "other"))
        assertFailsWith<IllegalArgumentException> { store.setFavorite("other", true, "bad") }
        initial.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TRIGGER reject_favorite BEFORE INSERT ON FavoriteMutation BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        connection.close()
        val database = open()
        try {
            assertFailsWith<Exception> { RoomCaptureStore(database).setFavorite("local", true, "failure") }
            assertEquals(false, RoomCaptureStore(database).items().single().favorite)
            assertEquals(emptyList(), database.dao().favoriteMutations())
        } finally { database.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun readLaterMutationFailureRollsBackAndCannotChangeAnotherProfile() = runBlocking {
        val directory = Files.createTempDirectory("stash-readLater-rollback")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val initial = open()
        val store = RoomCaptureStore(initial)
        store.capture(Capture("local", "text", CaptureKind.NOTE, 1))
        store.capture(Capture("other", "private", CaptureKind.NOTE, 1, "other"))
        assertFailsWith<IllegalArgumentException> { store.setReadLater("other", true, "bad") }
        initial.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TRIGGER reject_readLater BEFORE INSERT ON ReadLaterMutation BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        connection.close()
        val database = open()
        try {
            assertFailsWith<Exception> { RoomCaptureStore(database).setReadLater("local", true, "failure") }
            assertEquals(false, RoomCaptureStore(database).items().single().readLater)
            assertEquals(emptyList(), database.dao().readLaterMutations())
        } finally { database.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun archivedMutationFailureRollsBackAndCannotChangeAnotherProfile() = runBlocking {
        val directory = Files.createTempDirectory("stash-archived-rollback")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val initial = open()
        val store = RoomCaptureStore(initial)
        store.capture(Capture("local", "text", CaptureKind.NOTE, 1))
        store.capture(Capture("other", "private", CaptureKind.NOTE, 1, "other"))
        assertFailsWith<IllegalArgumentException> { store.setArchived("other", true, "bad") }
        initial.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TRIGGER reject_archived BEFORE INSERT ON ArchivedMutation BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        connection.close()
        val database = open()
        try {
            assertFailsWith<Exception> { RoomCaptureStore(database).setArchived("local", true, "failure") }
            assertEquals(false, RoomCaptureStore(database).items().single().archived)
            assertEquals(emptyList(), database.dao().archivedMutations())
        } finally { database.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun trashedMutationFailureRollsBackAndCannotChangeAnotherProfile() = runBlocking {
        val directory = Files.createTempDirectory("stash-trashed-rollback")
        val path = directory.resolve("stash.db").toString()
        fun open() = Room.databaseBuilder<StashDatabase>(path).setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
        val initial = open()
        val store = RoomCaptureStore(initial)
        store.capture(Capture("local", "text", CaptureKind.NOTE, 1))
        store.capture(Capture("other", "private", CaptureKind.NOTE, 1, "other"))
        assertFailsWith<IllegalArgumentException> { store.setTrashed("other", true, "bad") }
        initial.close()
        val connection = BundledSQLiteDriver().open(path)
        connection.execSQL("CREATE TRIGGER reject_trashed BEFORE INSERT ON TrashedMutation BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        connection.close()
        val database = open()
        try {
            assertFailsWith<Exception> { RoomCaptureStore(database).setTrashed("local", true, "failure") }
            assertEquals(false, RoomCaptureStore(database).items().single().trashed)
            assertEquals(emptyList(), database.dao().trashedMutations())
        } finally { database.close(); directory.toFile().deleteRecursively() }
    }

}
