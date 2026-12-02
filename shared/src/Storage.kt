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
    override suspend fun items(query: String): List<Capture> = withContext(Dispatchers.Default) {
        val dao = database.dao()
        val favorites = dao.favorites().associate { it.itemId to it.favorite }
        val readLater = dao.readLaters().associate { it.itemId to it.readLater }
        val archived = dao.archivedStates().associate { it.itemId to it.archived }
        val trashed = dao.trashedStates().associate { it.itemId to it.trashed }
        dao.rows().filter { it.text.contains(query, ignoreCase = true) }
            .map { it.toCapture().copy(favorite = favorites[it.id] ?: false, readLater = readLater[it.id] ?: false, archived = archived[it.id] ?: false, trashed = trashed[it.id] ?: false) }
    }
    override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setFavorite(itemId, favorite, mutationId) }
    override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setReadLater(itemId, readLater, mutationId) }
    override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setArchived(itemId, archived, mutationId) }
    override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) = withContext(Dispatchers.Default) { database.dao().setTrashed(itemId, trashed, mutationId) }
    override suspend fun capture(item: Capture) = withContext(Dispatchers.Default) {
        database.dao().capture(CaptureRow(item.id, item.text, item.kind, item.createdAt, item.profile))
    }
}

@Database(entities = [CaptureRow::class, OutboxEntry::class, FavoriteRow::class, FavoriteMutation::class, ReadLaterRow::class, ReadLaterMutation::class, ArchivedRow::class, ArchivedMutation::class, TrashedRow::class, TrashedMutation::class], version = 5)
@ConstructedBy(StashDatabaseConstructor::class)
abstract class StashDatabase : RoomDatabase() { abstract fun dao(): CaptureDao }

@Suppress("KotlinNoActualForExpect")
expect object StashDatabaseConstructor : RoomDatabaseConstructor<StashDatabase> { override fun initialize(): StashDatabase }
