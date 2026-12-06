package org.example.stash

/** Retains identity across uncertain writes, without reading the clipboard itself.
 * The iOS-specific name avoids colliding with the shared clipboard session at native link time.
 */
internal class IosClipboardCaptureSession(
    private val create: (String) -> Capture,
    private val persist: suspend (Capture) -> Unit,
    private val trash: suspend (String, String) -> Unit,
    private val isTrashed: suspend (String) -> Boolean,
    private val newMutationId: () -> String,
) {
    internal data class Undo(val itemId: String, val mutationId: String)

    var pending: Capture? = null
        private set
    var undo: Undo? = null
        private set

    suspend fun save(text: String) {
        check(pending == null) { "Retry or dismiss the pending capture first." }
        require(text.isNotBlank()) { "Clipboard text is empty." }
        pending = create(text)
        retry()
    }

    suspend fun retry() {
        val item = checkNotNull(pending)
        persist(item)
        pending = null
        undo = Undo(item.id, newMutationId())
    }

    fun dismissPending() { pending = null }

    suspend fun undoLast() {
        val action = checkNotNull(undo)
        trash(action.itemId, action.mutationId)
        check(isTrashed(action.itemId)) { "Capture is no longer in Trash." }
        undo = null
    }
}
