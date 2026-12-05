package org.example.stash

import kotlinx.coroutines.CancellationException

const val LOCAL_PROFILE = "local"

enum class CaptureKind { LINK, NOTE }

enum class InboxDestination(val label: String, private val kind: CaptureKind?) {
    INBOX("Inbox", null), LINKS("Links", CaptureKind.LINK), NOTES("Notes", CaptureKind.NOTE), UNFILED("Unfiled", null), FAVORITES("Favorites", null), READ_LATER("Read Later", null), ARCHIVE("Archive", null), TRASH("Trash", null);

    fun filter(items: List<Capture>): List<Capture> {
        val visible = items.filter { if (this == TRASH) it.trashed else !it.trashed && it.archived == (this == ARCHIVE) }
        return when (this) {
            UNFILED -> visible.filter { it.collectionId == null }
            FAVORITES -> visible.filter { it.favorite }
            READ_LATER -> visible.filter { it.readLater }
            else -> if (kind == null) visible else visible.filter { it.kind == kind }
        }
    }
}

enum class InboxSort(val label: String) {
    NEWEST("Newest first"), OLDEST("Oldest first"), ALPHABETICAL("Text A–Z");

    fun next(): InboxSort = when (this) {
        NEWEST -> OLDEST
        OLDEST -> ALPHABETICAL
        ALPHABETICAL -> NEWEST
    }

    fun order(items: List<Capture>): List<Capture> {
        val byDate = compareBy<Capture> { it.createdAt }.thenBy { it.id }
        val comparator = when (this) {
            NEWEST -> byDate.reversed()
            OLDEST -> byDate
            ALPHABETICAL -> Comparator<Capture> { first, second ->
                first.text.compareTo(second.text, ignoreCase = true).let { if (it != 0) it else first.id.compareTo(second.id) }
            }
        }
        return items.sortedWith(comparator)
    }
}

data class StashTag(val id: String, val name: String)
data class ItemTag(val itemId: String, val tagId: String)

data class StashCollection(val id: String, val name: String)

data class Capture(val id: String, val text: String, val kind: CaptureKind, val createdAt: Long, val profile: String = LOCAL_PROFILE, val favorite: Boolean = false, val readLater: Boolean = false, val archived: Boolean = false, val trashed: Boolean = false, val collectionId: String? = null)

class CaptureConflict : IllegalStateException("This capture ID already belongs to different content. Copy your text and try again.")
class CaptureDurabilityUnavailable : IllegalStateException()

fun browserCaptureFailure(name: String, message: String): Exception = when (name) {
    "CaptureConflict" -> CaptureConflict()
    "CaptureDurabilityUnavailable" -> CaptureDurabilityUnavailable()
    else -> IllegalStateException(message)
}

fun captureFailureMessage(error: Exception): String = when (error) {
    is CaptureConflict -> "This capture could not be saved. Copy your text and start a new capture."
    is CaptureDurabilityUnavailable -> "This browser cannot safely save captures. Copy your text and use a supported browser."
    else -> "Could not save. Please try again."
}

private val standaloneUrl = Regex("(?i)^https?://[^\\s/]+(?:/[^\\s]*)?$")

internal fun openableUrl(item: Capture): String? =
    item.text.takeIf { item.kind == CaptureKind.LINK && standaloneUrl.matches(it) }

fun classifyCapture(text: String): CaptureKind {
    require(text.isNotBlank()) { "Enter some text to save." }
    return if (standaloneUrl.matches(text)) CaptureKind.LINK else CaptureKind.NOTE
}

interface CaptureStore {
    suspend fun tags(): List<StashTag>
    suspend fun itemTags(): List<ItemTag>
    suspend fun deleteTag(id: String, mutationId: String)
    suspend fun renameTag(id: String, name: String, mutationId: String)
    suspend fun createTag(id: String, name: String)
    suspend fun setTag(itemId: String, tagId: String, present: Boolean, mutationId: String)
    suspend fun collections(): List<StashCollection>
    suspend fun renameCollection(id: String, name: String, mutationId: String)
    suspend fun deleteCollection(id: String, mutationId: String)
    suspend fun createCollection(id: String, name: String)
    suspend fun setCollection(itemId: String, collectionId: String?, mutationId: String)
    suspend fun items(query: String = ""): List<Capture>
    suspend fun capture(item: Capture)
    suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String)
    suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String)
    suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String)
    suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String)
}

internal suspend fun exactDuplicateCounts(store: CaptureStore, text: String): Map<InboxDestination, Int> =
    store.items(text).filter { it.text == text }.groupingBy {
        when {
            it.trashed -> InboxDestination.TRASH
            it.archived -> InboxDestination.ARCHIVE
            else -> InboxDestination.INBOX
        }
    }.eachCount()

// Reuse the mutation ID when a committed undo is reported as a failure.
internal data class CaptureUndo(val itemId: String, val mutationId: String) {
    suspend fun moveToTrash(store: CaptureStore) {
        store.setTrashed(itemId, true, mutationId)
        check(store.items().any { it.id == itemId && it.trashed }) { "Capture is no longer in Trash." }
    }
}

// Remembers an uncertain write so a retry uses the original ID and timestamp.
class CaptureDraft {
    var text: String = ""
        private set
    private var revision = 0L
    private var pending: Capture? = null

    fun edit(value: String) { text = value; revision++ }
    fun begin(newCapture: (String, CaptureKind) -> Capture): Pair<Capture, Long> {
        val kind = classifyCapture(text)
        val capture = pending?.takeIf { it.text == text } ?: newCapture(text, kind)
        pending = capture
        return capture to revision
    }
    fun committed(capture: Capture, savedRevision: Long): Boolean {
        if (pending == capture) pending = null
        val unchanged = revision == savedRevision
        if (unchanged) text = ""
        return unchanged
    }
}

// Invalidates in-flight reads as soon as the user changes the query or a save commits.
class InboxReadGeneration {
    private var current = 0
    fun invalidate() { current++ }
    fun snapshot(): Int = current
    fun isCurrent(snapshot: Int): Boolean = snapshot == current
    fun applyIfCurrent(snapshot: Int, update: () -> Unit) { if (isCurrent(snapshot)) update() }
}

internal enum class CaptureShortcutAction { PASS, CONSUME, SUBMIT }

internal fun captureShortcutAction(isEnter: Boolean, isKeyUp: Boolean, hasModifier: Boolean, isComposing: Boolean, isArmed: Boolean): CaptureShortcutAction = when {
    !isEnter || !hasModifier || isComposing -> CaptureShortcutAction.PASS
    isKeyUp && isArmed -> CaptureShortcutAction.SUBMIT
    isKeyUp -> CaptureShortcutAction.PASS
    else -> CaptureShortcutAction.CONSUME
}

// Acknowledgement follows each durable write; replay safely retries an interrupted batch.
suspend fun importHandoffCaptures(
    captures: List<Capture>,
    store: CaptureStore,
    acknowledge: (String) -> Unit,
) {
    for (capture in captures) {
        store.capture(capture)
        acknowledge(capture.id)
    }
}

// An undo carries the original capture: stale snapshots and interrupted imports can replay safely.
suspend fun importHandoffUndo(capture: Capture, mutationId: String, store: CaptureStore, acknowledge: (String) -> Unit) {
    store.capture(capture)
    store.setTrashed(capture.id, true, mutationId)
    acknowledge(mutationId)
}

// Keep a failed snapshot ahead of later snapshots until the user requests a retry.
suspend fun importHandoffCapturesWithRetry(
    captures: List<Capture>,
    store: CaptureStore,
    acknowledge: (String) -> Unit,
    awaitRetry: suspend () -> Unit,
) {
    while (true) {
        try {
            importHandoffCaptures(captures, store, acknowledge)
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            awaitRetry()
        }
    }
}
