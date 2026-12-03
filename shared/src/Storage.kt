package org.example.stash

import androidx.room3.ConstructedBy
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.Index
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Entity
data class CaptureRow(@PrimaryKey val id: String, val text: String, val kind: CaptureKind, val createdAt: Long, val profile: String) {
    fun toCapture() = Capture(id, text, kind, createdAt, profile)
}
@Entity
data class OutboxEntry(@PrimaryKey val id: String, val itemId: String, val profile: String)

@Entity
data class FavoriteRow(@PrimaryKey val itemId: String, val favorite: Boolean)

@Entity(indices = [Index(value = ["id"], unique = true)])
data class FavoriteMutation(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val itemId: String, val profile: String, val favorite: Boolean)

@Entity
data class ReadLaterRow(@PrimaryKey val itemId: String, val readLater: Boolean)

@Entity(indices = [Index(value = ["id"], unique = true)])
data class ReadLaterMutation(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val itemId: String, val profile: String, val readLater: Boolean)

@Entity
data class ArchivedRow(@PrimaryKey val itemId: String, val archived: Boolean)

@Entity(indices = [Index(value = ["id"], unique = true)])
data class ArchivedMutation(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val itemId: String, val profile: String, val archived: Boolean)

@Entity
data class TrashedRow(@PrimaryKey val itemId: String, val trashed: Boolean)

@Entity(indices = [Index(value = ["id"], unique = true)])
data class TrashedMutation(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val itemId: String, val profile: String, val trashed: Boolean)

@Entity
data class CollectionRow(@PrimaryKey val id: String, val name: String, val profile: String)
@Entity
data class CollectionAssignment(@PrimaryKey val itemId: String, val collectionId: String?)
@Entity(indices = [Index(value = ["id"], unique = true)])
data class CollectionMutation(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val itemId: String, val profile: String, val collectionId: String?)

@Entity(indices = [Index(value = ["id"], unique = true), Index(value = ["collectionId"], unique = true)])
data class CollectionDeletion(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val collectionId: String, val profile: String)

@Entity(indices = [Index(value = ["id"], unique = true)])
data class CollectionRename(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val collectionId: String, val profile: String, val name: String)

@Entity
data class TagRow(@PrimaryKey val id: String, val name: String, val profile: String)
@Entity(indices = [Index(value = ["id"], unique = true), Index(value = ["profile", "itemId", "tagId", "sequence"])])
data class TagMutation(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val itemId: String, val tagId: String, val profile: String, val present: Boolean)

@Entity(indices = [Index(value = ["id"], unique = true), Index(value = ["profile", "tagId", "sequence"])])
data class TagRename(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val tagId: String, val profile: String, val name: String)

@Entity(indices = [Index(value = ["id"], unique = true), Index(value = ["profile", "tagId"], unique = true)])
data class TagDeletion(@PrimaryKey(autoGenerate = true) val sequence: Long = 0, val id: String, val tagId: String, val profile: String)

val MIGRATION_10_11 = object : Migration(10, 11) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `TagDeletion` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `tagId` TEXT NOT NULL, `profile` TEXT NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_TagDeletion_id` ON `TagDeletion` (`id`)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_TagDeletion_profile_tagId` ON `TagDeletion` (`profile`, `tagId`)")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `TagRename` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `tagId` TEXT NOT NULL, `profile` TEXT NOT NULL, `name` TEXT NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_TagRename_id` ON `TagRename` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_TagRename_profile_tagId_sequence` ON `TagRename` (`profile`, `tagId`, `sequence`)")
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `TagRow` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `profile` TEXT NOT NULL, PRIMARY KEY(`id`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `TagMutation` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `itemId` TEXT NOT NULL, `tagId` TEXT NOT NULL, `profile` TEXT NOT NULL, `present` INTEGER NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_TagMutation_id` ON `TagMutation` (`id`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_TagMutation_profile_itemId_tagId_sequence` ON `TagMutation` (`profile`, `itemId`, `tagId`, `sequence`)")
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `CollectionRename` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `collectionId` TEXT NOT NULL, `profile` TEXT NOT NULL, `name` TEXT NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_CollectionRename_id` ON `CollectionRename` (`id`)")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `CollectionDeletion` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `collectionId` TEXT NOT NULL, `profile` TEXT NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_CollectionDeletion_id` ON `CollectionDeletion` (`id`)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_CollectionDeletion_collectionId` ON `CollectionDeletion` (`collectionId`)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `CollectionRow` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `profile` TEXT NOT NULL, PRIMARY KEY(`id`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `CollectionAssignment` (`itemId` TEXT NOT NULL, `collectionId` TEXT, PRIMARY KEY(`itemId`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `CollectionMutation` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `itemId` TEXT NOT NULL, `profile` TEXT NOT NULL, `collectionId` TEXT)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_CollectionMutation_id` ON `CollectionMutation` (`id`)")
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `FavoriteRow` (`itemId` TEXT NOT NULL, `favorite` INTEGER NOT NULL, PRIMARY KEY(`itemId`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `FavoriteMutation` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `itemId` TEXT NOT NULL, `profile` TEXT NOT NULL, `favorite` INTEGER NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_FavoriteMutation_id` ON `FavoriteMutation` (`id`)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `ReadLaterRow` (`itemId` TEXT NOT NULL, `readLater` INTEGER NOT NULL, PRIMARY KEY(`itemId`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `ReadLaterMutation` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `itemId` TEXT NOT NULL, `profile` TEXT NOT NULL, `readLater` INTEGER NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ReadLaterMutation_id` ON `ReadLaterMutation` (`id`)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `ArchivedRow` (`itemId` TEXT NOT NULL, `archived` INTEGER NOT NULL, PRIMARY KEY(`itemId`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `ArchivedMutation` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `itemId` TEXT NOT NULL, `profile` TEXT NOT NULL, `archived` INTEGER NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ArchivedMutation_id` ON `ArchivedMutation` (`id`)")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `TrashedRow` (`itemId` TEXT NOT NULL, `trashed` INTEGER NOT NULL, PRIMARY KEY(`itemId`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `TrashedMutation` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `id` TEXT NOT NULL, `itemId` TEXT NOT NULL, `profile` TEXT NOT NULL, `trashed` INTEGER NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_TrashedMutation_id` ON `TrashedMutation` (`id`)")
    }
}

@Dao
abstract class CaptureDao {
    @Query("SELECT * FROM CaptureRow WHERE profile = :profile") abstract suspend fun exportCaptures(profile: String): List<CaptureRow>
    @Query("SELECT * FROM OutboxEntry WHERE profile = :profile") abstract suspend fun exportOutbox(profile: String): List<OutboxEntry>
    @Query("SELECT * FROM FavoriteRow WHERE itemId IN (SELECT id FROM CaptureRow WHERE profile = :profile)") abstract suspend fun exportFavorites(profile: String): List<FavoriteRow>
    @Query("SELECT * FROM FavoriteMutation WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportFavoriteMutations(profile: String): List<FavoriteMutation>
    @Query("SELECT * FROM ReadLaterRow WHERE itemId IN (SELECT id FROM CaptureRow WHERE profile = :profile)") abstract suspend fun exportReadLaters(profile: String): List<ReadLaterRow>
    @Query("SELECT * FROM ReadLaterMutation WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportReadLaterMutations(profile: String): List<ReadLaterMutation>
    @Query("SELECT * FROM ArchivedRow WHERE itemId IN (SELECT id FROM CaptureRow WHERE profile = :profile)") abstract suspend fun exportArchivedStates(profile: String): List<ArchivedRow>
    @Query("SELECT * FROM ArchivedMutation WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportArchivedMutations(profile: String): List<ArchivedMutation>
    @Query("SELECT * FROM TrashedRow WHERE itemId IN (SELECT id FROM CaptureRow WHERE profile = :profile)") abstract suspend fun exportTrashedStates(profile: String): List<TrashedRow>
    @Query("SELECT * FROM TrashedMutation WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportTrashedMutations(profile: String): List<TrashedMutation>
    @Query("SELECT * FROM CollectionRow WHERE profile = :profile") abstract suspend fun exportCollections(profile: String): List<CollectionRow>
    @Query("SELECT * FROM CollectionAssignment WHERE itemId IN (SELECT id FROM CaptureRow WHERE profile = :profile)") abstract suspend fun exportCollectionAssignments(profile: String): List<CollectionAssignment>
    @Query("SELECT * FROM CollectionMutation WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportCollectionMutations(profile: String): List<CollectionMutation>
    @Query("SELECT * FROM CollectionDeletion WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportCollectionDeletions(profile: String): List<CollectionDeletion>
    @Query("SELECT * FROM CollectionRename WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportCollectionRenames(profile: String): List<CollectionRename>
    @Query("SELECT * FROM TagRow WHERE profile = :profile") abstract suspend fun exportTags(profile: String): List<TagRow>
    @Query("SELECT * FROM TagMutation WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportTagMutations(profile: String): List<TagMutation>
    @Query("SELECT * FROM TagRename WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportTagRenames(profile: String): List<TagRename>
    @Query("SELECT * FROM TagDeletion WHERE profile = :profile ORDER BY sequence") abstract suspend fun exportTagDeletions(profile: String): List<TagDeletion>
    @Transaction
    open suspend fun exportSnapshot(profile: String = LOCAL_PROFILE) = NativeExportSnapshot(
        captures = exportCaptures(profile),
        outbox = exportOutbox(profile),
        favorites = exportFavorites(profile),
        favoriteMutations = exportFavoriteMutations(profile),
        readLaters = exportReadLaters(profile),
        readLaterMutations = exportReadLaterMutations(profile),
        archivedStates = exportArchivedStates(profile),
        archivedMutations = exportArchivedMutations(profile),
        trashedStates = exportTrashedStates(profile),
        trashedMutations = exportTrashedMutations(profile),
        collections = exportCollections(profile),
        collectionAssignments = exportCollectionAssignments(profile),
        collectionMutations = exportCollectionMutations(profile),
        collectionDeletions = exportCollectionDeletions(profile),
        collectionRenames = exportCollectionRenames(profile),
        tags = exportTags(profile),
        tagMutations = exportTagMutations(profile),
        tagRenames = exportTagRenames(profile),
        tagDeletions = exportTagDeletions(profile),
    )
    @Query("SELECT * FROM CaptureRow WHERE profile = :profile ORDER BY createdAt DESC, id DESC")
    abstract suspend fun rows(profile: String = LOCAL_PROFILE): List<CaptureRow>
    @Query("SELECT * FROM CaptureRow WHERE id = :id")
    abstract suspend fun find(id: String): CaptureRow?
    @Query("SELECT COUNT(*) FROM OutboxEntry")
    abstract suspend fun outboxCount(): Int
    @Query("SELECT * FROM FavoriteRow")
    abstract suspend fun favorites(): List<FavoriteRow>
    @Query("SELECT * FROM FavoriteMutation ORDER BY sequence")
    abstract suspend fun favoriteMutations(): List<FavoriteMutation>
    @Query("SELECT * FROM FavoriteMutation WHERE id = :id")
    abstract suspend fun favoriteMutation(id: String): FavoriteMutation?
    @Upsert abstract suspend fun putFavorite(favorite: FavoriteRow)
    @Insert abstract suspend fun insertFavoriteMutation(mutation: FavoriteMutation)
    @Query("SELECT * FROM ReadLaterRow")
    abstract suspend fun readLaters(): List<ReadLaterRow>
    @Query("SELECT * FROM ReadLaterMutation ORDER BY sequence")
    abstract suspend fun readLaterMutations(): List<ReadLaterMutation>
    @Query("SELECT * FROM ReadLaterMutation WHERE id = :id")
    abstract suspend fun readLaterMutation(id: String): ReadLaterMutation?
    @Upsert abstract suspend fun putReadLater(readLater: ReadLaterRow)
    @Insert abstract suspend fun insertReadLaterMutation(mutation: ReadLaterMutation)
    @Query("SELECT * FROM ArchivedRow")
    abstract suspend fun archivedStates(): List<ArchivedRow>
    @Query("SELECT * FROM ArchivedMutation ORDER BY sequence")
    abstract suspend fun archivedMutations(): List<ArchivedMutation>
    @Query("SELECT * FROM ArchivedMutation WHERE id = :id")
    abstract suspend fun archivedMutation(id: String): ArchivedMutation?
    @Upsert abstract suspend fun putArchived(archived: ArchivedRow)
    @Insert abstract suspend fun insertArchivedMutation(mutation: ArchivedMutation)
    @Query("SELECT * FROM TrashedRow")
    abstract suspend fun trashedStates(): List<TrashedRow>
    @Query("SELECT * FROM TrashedMutation ORDER BY sequence")
    abstract suspend fun trashedMutations(): List<TrashedMutation>
    @Query("SELECT * FROM TrashedMutation WHERE id = :id")
    abstract suspend fun trashedMutation(id: String): TrashedMutation?
    @Upsert abstract suspend fun putTrashed(trashed: TrashedRow)
    @Insert abstract suspend fun insertTrashedMutation(mutation: TrashedMutation)
    @Query("SELECT id, COALESCE((SELECT name FROM CollectionRename WHERE collectionId = CollectionRow.id ORDER BY sequence DESC LIMIT 1), name) AS name, profile FROM CollectionRow WHERE profile = :profile AND id NOT IN (SELECT collectionId FROM CollectionDeletion) ORDER BY name, id") abstract suspend fun collectionRows(profile: String = LOCAL_PROFILE): List<CollectionRow>
    @Query("SELECT * FROM CollectionRow WHERE id = :id") abstract suspend fun collection(id: String): CollectionRow?
    @Insert abstract suspend fun insertCollection(collection: CollectionRow)
    @Query("SELECT * FROM CollectionAssignment") abstract suspend fun collectionAssignments(): List<CollectionAssignment>
    @Upsert abstract suspend fun putCollectionAssignment(assignment: CollectionAssignment)
    @Query("SELECT * FROM CollectionMutation WHERE id = :id") abstract suspend fun collectionMutation(id: String): CollectionMutation?
    @Insert abstract suspend fun insertCollectionMutation(mutation: CollectionMutation)

    @Query("SELECT * FROM CollectionDeletion ORDER BY sequence") abstract suspend fun collectionDeletions(): List<CollectionDeletion>
    @Query("SELECT * FROM CollectionDeletion WHERE id = :id") abstract suspend fun collectionDeletion(id: String): CollectionDeletion?
    @Query("SELECT * FROM CollectionDeletion WHERE collectionId = :id") abstract suspend fun deletedCollection(id: String): CollectionDeletion?
    @Insert abstract suspend fun insertCollectionDeletion(deletion: CollectionDeletion)
    @Query("DELETE FROM CollectionAssignment WHERE collectionId = :id AND itemId IN (SELECT id FROM CaptureRow WHERE profile = :profile)") abstract suspend fun clearCollectionAssignments(id: String, profile: String = LOCAL_PROFILE)

    @Query("SELECT id, COALESCE((SELECT name FROM TagRename WHERE tagId = TagRow.id AND profile = TagRow.profile ORDER BY sequence DESC LIMIT 1), name) AS name, profile FROM TagRow WHERE profile = :profile AND NOT EXISTS (SELECT 1 FROM TagDeletion WHERE tagId = TagRow.id AND profile = TagRow.profile) ORDER BY name, id") abstract suspend fun tagRows(profile: String = LOCAL_PROFILE): List<TagRow>
    @Query("SELECT * FROM TagRow WHERE id = :id") abstract suspend fun tagRow(id: String): TagRow?
    @Insert abstract suspend fun insertTag(tag: TagRow)
    @Query("SELECT * FROM TagMutation ORDER BY sequence") abstract suspend fun tagMutations(): List<TagMutation>
    @Query("SELECT * FROM TagMutation WHERE id = :id") abstract suspend fun tagMutation(id: String): TagMutation?
    @Insert abstract suspend fun insertTagMutation(mutation: TagMutation)
    @Query("SELECT * FROM TagMutation t WHERE t.profile = :profile AND t.present = 1 AND NOT EXISTS (SELECT 1 FROM TagDeletion d WHERE d.tagId = t.tagId AND d.profile = t.profile) AND t.sequence = (SELECT MAX(sequence) FROM TagMutation WHERE itemId = t.itemId AND tagId = t.tagId AND profile = t.profile) ORDER BY t.itemId, t.tagId") abstract suspend fun activeTags(profile: String = LOCAL_PROFILE): List<TagMutation>

    @Query("SELECT * FROM TagDeletion ORDER BY sequence") abstract suspend fun tagDeletions(): List<TagDeletion>
    @Query("SELECT * FROM TagDeletion WHERE id = :id") abstract suspend fun tagDeletion(id: String): TagDeletion?
    @Query("SELECT * FROM TagDeletion WHERE tagId = :id AND profile = :profile") abstract suspend fun deletedTag(id: String, profile: String = LOCAL_PROFILE): TagDeletion?
    @Insert abstract suspend fun insertTagDeletion(deletion: TagDeletion)
    @Transaction
    open suspend fun deleteTag(id: String, mutationId: String) {
        val previous = tagDeletion(mutationId)
        if (previous != null) { check(previous.tagId == id && previous.profile == LOCAL_PROFILE); return }
        require(tagRow(id)?.profile == LOCAL_PROFILE && deletedTag(id) == null) { "Tag not found" }
        insertTagDeletion(TagDeletion(id = mutationId, tagId = id, profile = LOCAL_PROFILE))
    }

    @Query("SELECT * FROM TagRename ORDER BY sequence") abstract suspend fun tagRenames(): List<TagRename>
    @Query("SELECT * FROM TagRename WHERE id = :id") abstract suspend fun tagRename(id: String): TagRename?
    @Insert abstract suspend fun insertTagRename(rename: TagRename)
    @Transaction
    open suspend fun renameTag(id: String, name: String, mutationId: String) {
        require(name.isNotBlank()) { "Enter a tag name" }
        val previous = tagRename(mutationId)
        if (previous != null) { check(previous.tagId == id && previous.name == name && previous.profile == LOCAL_PROFILE); return }
        require(tagRow(id)?.profile == LOCAL_PROFILE && deletedTag(id) == null) { "Tag not found" }
        insertTagRename(TagRename(id = mutationId, tagId = id, profile = LOCAL_PROFILE, name = name))
    }

    @Transaction
    open suspend fun createTag(id: String, name: String) {
        require(name.isNotBlank()) { "Enter a tag name" }
        val existing = tagRow(id)
        if (existing != null) { check(existing.name == name && existing.profile == LOCAL_PROFILE); return }
        insertTag(TagRow(id, name, LOCAL_PROFILE))
    }
    @Transaction
    open suspend fun setTag(itemId: String, tagId: String, present: Boolean, mutationId: String) {
        val previous = tagMutation(mutationId)
        if (previous != null) { check(previous.itemId == itemId && previous.tagId == tagId && previous.present == present && previous.profile == LOCAL_PROFILE); return }
        require(find(itemId)?.profile == LOCAL_PROFILE && tagRow(tagId)?.profile == LOCAL_PROFILE && deletedTag(tagId) == null) { "Item or tag not found" }
        insertTagMutation(TagMutation(id = mutationId, itemId = itemId, tagId = tagId, profile = LOCAL_PROFILE, present = present))
    }

    @Query("SELECT * FROM CollectionRename ORDER BY sequence") abstract suspend fun collectionRenames(): List<CollectionRename>
    @Query("SELECT * FROM CollectionRename WHERE id = :id") abstract suspend fun collectionRename(id: String): CollectionRename?
    @Insert abstract suspend fun insertCollectionRename(rename: CollectionRename)

    @Transaction
    open suspend fun renameCollection(id: String, name: String, mutationId: String) {
        require(name.isNotBlank()) { "Enter a collection name" }
        val previous = collectionRename(mutationId)
        if (previous != null) { check(previous.collectionId == id && previous.name == name && previous.profile == LOCAL_PROFILE); return }
        require(collection(id)?.profile == LOCAL_PROFILE && deletedCollection(id) == null) { "Collection not found" }
        insertCollectionRename(CollectionRename(id = mutationId, collectionId = id, profile = LOCAL_PROFILE, name = name))
    }

    @Transaction
    open suspend fun deleteCollection(id: String, mutationId: String) {
        val previous = collectionDeletion(mutationId)
        if (previous != null) { check(previous.collectionId == id && previous.profile == LOCAL_PROFILE); return }
        require(collection(id)?.profile == LOCAL_PROFILE && deletedCollection(id) == null) { "Collection not found" }
        clearCollectionAssignments(id)
        insertCollectionDeletion(CollectionDeletion(id = mutationId, collectionId = id, profile = LOCAL_PROFILE))
    }
    @Transaction
    open suspend fun createCollection(id: String, name: String) {
        require(name.isNotBlank()) { "Enter a collection name" }
        val old = collection(id)
        if (old != null) { check(old.name == name && old.profile == LOCAL_PROFILE); return }
        insertCollection(CollectionRow(id, name, LOCAL_PROFILE))
    }
    @Transaction
    open suspend fun setCollection(itemId: String, collectionId: String?, mutationId: String) {
        val previous = collectionMutation(mutationId)
        if (previous != null) {
            check(previous.itemId == itemId && previous.profile == LOCAL_PROFILE && previous.collectionId == collectionId)
            return
        }
        require(find(itemId)?.profile == LOCAL_PROFILE) { "Item not found" }
        if (collectionId != null) require(collection(collectionId)?.profile == LOCAL_PROFILE && deletedCollection(collectionId) == null) { "Collection not found" }
        putCollectionAssignment(CollectionAssignment(itemId, collectionId))
        insertCollectionMutation(CollectionMutation(id = mutationId, itemId = itemId, profile = LOCAL_PROFILE, collectionId = collectionId))
    }
    @Insert abstract suspend fun insert(item: CaptureRow)
    @Insert abstract suspend fun insertOutbox(entry: OutboxEntry)

    @Transaction
    open suspend fun setFavorite(itemId: String, value: Boolean, mutationId: String) {
        val existingMutation = favoriteMutation(mutationId)
        if (existingMutation != null) {
            check(existingMutation.itemId == itemId && existingMutation.profile == LOCAL_PROFILE && existingMutation.favorite == value)
            return
        }
        val item = find(itemId)
        require(item != null && item.profile == LOCAL_PROFILE) { "Item not found" }
        putFavorite(FavoriteRow(itemId, value))
        insertFavoriteMutation(FavoriteMutation(id = mutationId, itemId = itemId, profile = LOCAL_PROFILE, favorite = value))
    }

    @Transaction
    open suspend fun setReadLater(itemId: String, value: Boolean, mutationId: String) {
        val existingMutation = readLaterMutation(mutationId)
        if (existingMutation != null) {
            check(existingMutation.itemId == itemId && existingMutation.profile == LOCAL_PROFILE && existingMutation.readLater == value)
            return
        }
        val item = find(itemId)
        require(item != null && item.profile == LOCAL_PROFILE) { "Item not found" }
        putReadLater(ReadLaterRow(itemId, value))
        insertReadLaterMutation(ReadLaterMutation(id = mutationId, itemId = itemId, profile = LOCAL_PROFILE, readLater = value))
    }

    @Transaction
    open suspend fun setArchived(itemId: String, value: Boolean, mutationId: String) {
        val existingMutation = archivedMutation(mutationId)
        if (existingMutation != null) {
            check(existingMutation.itemId == itemId && existingMutation.profile == LOCAL_PROFILE && existingMutation.archived == value)
            return
        }
        val item = find(itemId)
        require(item != null && item.profile == LOCAL_PROFILE) { "Item not found" }
        putArchived(ArchivedRow(itemId, value))
        insertArchivedMutation(ArchivedMutation(id = mutationId, itemId = itemId, profile = LOCAL_PROFILE, archived = value))
    }

    @Transaction
    open suspend fun setTrashed(itemId: String, value: Boolean, mutationId: String) {
        val existingMutation = trashedMutation(mutationId)
        if (existingMutation != null) {
            check(existingMutation.itemId == itemId && existingMutation.profile == LOCAL_PROFILE && existingMutation.trashed == value)
            return
        }
        val item = find(itemId)
        require(item != null && item.profile == LOCAL_PROFILE) { "Item not found" }
        putTrashed(TrashedRow(itemId, value))
        insertTrashedMutation(TrashedMutation(id = mutationId, itemId = itemId, profile = LOCAL_PROFILE, trashed = value))
    }

    @Transaction
    open suspend fun capture(item: CaptureRow) {
        val existing = find(item.id)
        if (existing != null) {
            if (existing != item) throw CaptureConflict()
            return
        }
        insert(item)
        insertOutbox(OutboxEntry(item.id, item.id, item.profile))
    }
}

class RoomCaptureStore(private val database: StashDatabase) : CaptureStore {
    suspend fun exportJson(): String = withContext(Dispatchers.Default) { database.dao().exportSnapshot().toJson() }
    suspend fun exportMarkdown(): String = withContext(Dispatchers.Default) { database.dao().exportSnapshot().toMarkdown() }
    override suspend fun items(query: String): List<Capture> = withContext(Dispatchers.Default) {
        val dao = database.dao()
        val favorites = dao.favorites().associate { it.itemId to it.favorite }
        val readLater = dao.readLaters().associate { it.itemId to it.readLater }
        val archived = dao.archivedStates().associate { it.itemId to it.archived }
        val assignments = dao.collectionAssignments().associate { it.itemId to it.collectionId }
        val trashed = dao.trashedStates().associate { it.itemId to it.trashed }
        dao.rows().filter { it.text.contains(query, ignoreCase = true) }
            .map { it.toCapture().copy(favorite = favorites[it.id] ?: false, readLater = readLater[it.id] ?: false, archived = archived[it.id] ?: false, trashed = trashed[it.id] ?: false, collectionId = assignments[it.id]) }
    }
    override suspend fun tags(): List<StashTag> = withContext(Dispatchers.Default) { database.dao().tagRows().map { StashTag(it.id, it.name) } }
    override suspend fun itemTags(): List<ItemTag> = withContext(Dispatchers.Default) { database.dao().activeTags().map { ItemTag(it.itemId, it.tagId) } }
    override suspend fun deleteTag(id: String, mutationId: String) = withContext(Dispatchers.Default) { database.dao().deleteTag(id, mutationId) }
    override suspend fun renameTag(id: String, name: String, mutationId: String) = withContext(Dispatchers.Default) { database.dao().renameTag(id, name, mutationId) }
    override suspend fun createTag(id: String, name: String) = withContext(Dispatchers.Default) { database.dao().createTag(id, name) }
    override suspend fun setTag(itemId: String, tagId: String, present: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setTag(itemId, tagId, present, mutationId) }
    override suspend fun collections(): List<StashCollection> = withContext(Dispatchers.Default) { database.dao().collectionRows().map { StashCollection(it.id, it.name) } }
    override suspend fun renameCollection(id: String, name: String, mutationId: String) = withContext(Dispatchers.Default) { database.dao().renameCollection(id, name, mutationId) }
    override suspend fun deleteCollection(id: String, mutationId: String) = withContext(Dispatchers.Default) { database.dao().deleteCollection(id, mutationId) }
    override suspend fun createCollection(id: String, name: String) = withContext(Dispatchers.Default) { database.dao().createCollection(id, name) }
    override suspend fun setCollection(itemId: String, collectionId: String?, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setCollection(itemId, collectionId, mutationId) }
    override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setFavorite(itemId, favorite, mutationId) }
    override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setReadLater(itemId, readLater, mutationId) }
    override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setArchived(itemId, archived, mutationId) }
    override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setTrashed(itemId, trashed, mutationId) }
    override suspend fun capture(item: Capture) = withContext(Dispatchers.Default) {
        database.dao().capture(CaptureRow(item.id, item.text, item.kind, item.createdAt, item.profile))
    }
}

@Database(entities = [CaptureRow::class, OutboxEntry::class, FavoriteRow::class, FavoriteMutation::class, ReadLaterRow::class, ReadLaterMutation::class, ArchivedRow::class, ArchivedMutation::class, TrashedRow::class, TrashedMutation::class, CollectionRow::class, CollectionAssignment::class, CollectionMutation::class, CollectionDeletion::class, CollectionRename::class, TagRow::class, TagMutation::class, TagRename::class, TagDeletion::class], version = 11)
@ConstructedBy(StashDatabaseConstructor::class)
abstract class StashDatabase : RoomDatabase() { abstract fun dao(): CaptureDao }

@Suppress("KotlinNoActualForExpect")
expect object StashDatabaseConstructor : RoomDatabaseConstructor<StashDatabase> { override fun initialize(): StashDatabase }
