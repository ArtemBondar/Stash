package org.example.stash

import kotlinx.serialization.json.*

// The raw rows retain local state and ordered, retry-safe pending mutations.
data class NativeExportSnapshot(
    val captures: List<CaptureRow>,
    val outbox: List<OutboxEntry>,
    val favorites: List<FavoriteRow>,
    val favoriteMutations: List<FavoriteMutation>,
    val readLaters: List<ReadLaterRow>,
    val readLaterMutations: List<ReadLaterMutation>,
    val archivedStates: List<ArchivedRow>,
    val archivedMutations: List<ArchivedMutation>,
    val trashedStates: List<TrashedRow>,
    val trashedMutations: List<TrashedMutation>,
    val collections: List<CollectionRow>,
    val collectionAssignments: List<CollectionAssignment>,
    val collectionMutations: List<CollectionMutation>,
    val collectionDeletions: List<CollectionDeletion>,
    val collectionRenames: List<CollectionRename>,
    val tags: List<TagRow>,
    val tagMutations: List<TagMutation>,
    val tagRenames: List<TagRename>,
    val tagDeletions: List<TagDeletion>,
) {
    fun toJson(): String = buildJsonObject {
        put("format", "stash-native-export")
        put("version", 1)
        put("databaseVersion", 11)
        put("tables", buildJsonObject {
            put("CaptureRow", JsonArray(captures.map { row -> buildJsonObject {
                put("id", row.id)
                put("text", row.text)
                put("kind", row.kind.name)
                put("createdAt", row.createdAt)
                put("profile", row.profile)
            } }))
            put("OutboxEntry", JsonArray(outbox.map { row -> buildJsonObject {
                put("id", row.id)
                put("itemId", row.itemId)
                put("profile", row.profile)
            } }))
            put("FavoriteRow", JsonArray(favorites.map { row -> buildJsonObject {
                put("itemId", row.itemId)
                put("favorite", row.favorite)
            } }))
            put("FavoriteMutation", JsonArray(favoriteMutations.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("itemId", row.itemId)
                put("profile", row.profile)
                put("favorite", row.favorite)
            } }))
            put("ReadLaterRow", JsonArray(readLaters.map { row -> buildJsonObject {
                put("itemId", row.itemId)
                put("readLater", row.readLater)
            } }))
            put("ReadLaterMutation", JsonArray(readLaterMutations.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("itemId", row.itemId)
                put("profile", row.profile)
                put("readLater", row.readLater)
            } }))
            put("ArchivedRow", JsonArray(archivedStates.map { row -> buildJsonObject {
                put("itemId", row.itemId)
                put("archived", row.archived)
            } }))
            put("ArchivedMutation", JsonArray(archivedMutations.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("itemId", row.itemId)
                put("profile", row.profile)
                put("archived", row.archived)
            } }))
            put("TrashedRow", JsonArray(trashedStates.map { row -> buildJsonObject {
                put("itemId", row.itemId)
                put("trashed", row.trashed)
            } }))
            put("TrashedMutation", JsonArray(trashedMutations.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("itemId", row.itemId)
                put("profile", row.profile)
                put("trashed", row.trashed)
            } }))
            put("CollectionRow", JsonArray(collections.map { row -> buildJsonObject {
                put("id", row.id)
                put("name", row.name)
                put("profile", row.profile)
            } }))
            put("CollectionAssignment", JsonArray(collectionAssignments.map { row -> buildJsonObject {
                put("itemId", row.itemId)
                put("collectionId", row.collectionId)
            } }))
            put("CollectionMutation", JsonArray(collectionMutations.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("itemId", row.itemId)
                put("profile", row.profile)
                put("collectionId", row.collectionId)
            } }))
            put("CollectionDeletion", JsonArray(collectionDeletions.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("collectionId", row.collectionId)
                put("profile", row.profile)
            } }))
            put("CollectionRename", JsonArray(collectionRenames.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("collectionId", row.collectionId)
                put("profile", row.profile)
                put("name", row.name)
            } }))
            put("TagRow", JsonArray(tags.map { row -> buildJsonObject {
                put("id", row.id)
                put("name", row.name)
                put("profile", row.profile)
            } }))
            put("TagMutation", JsonArray(tagMutations.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("itemId", row.itemId)
                put("tagId", row.tagId)
                put("profile", row.profile)
                put("present", row.present)
            } }))
            put("TagRename", JsonArray(tagRenames.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("tagId", row.tagId)
                put("profile", row.profile)
                put("name", row.name)
            } }))
            put("TagDeletion", JsonArray(tagDeletions.map { row -> buildJsonObject {
                put("sequence", row.sequence)
                put("id", row.id)
                put("tagId", row.tagId)
                put("profile", row.profile)
            } }))
        })
    }.toString()
}
