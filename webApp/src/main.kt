@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package org.example.stash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@JsFun("(id, text, kind, createdAt, profile, ok, fail) => globalThis.stashCapture(id, text, kind, createdAt, profile).then(() => ok(), e => fail(String(e), e && e.name || ''))")
private external fun save(id: String, text: String, kind: String, createdAt: Double, profile: String, ok: () -> Unit, fail: (String, String) -> Unit)
@JsFun("(id, favorite, mutationId, ok, fail) => globalThis.stashSetFavorite(id, favorite, mutationId).then(() => ok(), e => fail(String(e)))")
private external fun setFavorite(id: String, favorite: Boolean, mutationId: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, readLater, mutationId, ok, fail) => globalThis.stashSetReadLater(id, readLater, mutationId).then(() => ok(), e => fail(String(e)))")
private external fun setReadLater(id: String, readLater: Boolean, mutationId: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, archived, mutationId, ok, fail) => globalThis.stashSetArchived(id, archived, mutationId).then(() => ok(), e => fail(String(e)))")
private external fun setArchived(id: String, archived: Boolean, mutationId: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, trashed, mutationId, ok, fail) => globalThis.stashSetTrashed(id, trashed, mutationId).then(() => ok(), e => fail(String(e)))")
private external fun setTrashed(id: String, trashed: Boolean, mutationId: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, mutation, ok, fail) => globalThis.stashDeleteTag(id, mutation).then(() => ok(), e => fail(String(e)))")
private external fun deleteTag(id: String, mutation: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, name, mutation, ok, fail) => globalThis.stashRenameTag(id, name, mutation).then(() => ok(), e => fail(String(e)))")
private external fun renameTag(id: String, name: String, mutation: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, name, ok, fail) => globalThis.stashCreateTag(id, name).then(() => ok(), e => fail(String(e)))")
private external fun createTag(id: String, name: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(item, tag, present, mutation, ok, fail) => globalThis.stashSetTag(item, tag, present, mutation).then(() => ok(), e => fail(String(e)))")
private external fun setTag(item: String, tag: String, present: Boolean, mutation: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashTags().then(ok, e => fail(String(e)))")
private external fun readTags(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashItemTags().then(ok, e => fail(String(e)))")
private external fun readItemTags(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(id, name, mutation, ok, fail) => globalThis.stashRenameCollection(id, name, mutation).then(() => ok(), e => fail(String(e)))")
private external fun renameCollection(id: String, name: String, mutation: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, mutation, ok, fail) => globalThis.stashDeleteCollection(id, mutation).then(() => ok(), e => fail(String(e)))")
private external fun deleteCollection(id: String, mutation: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(id, name, ok, fail) => globalThis.stashCreateCollection(id, name).then(() => ok(), e => fail(String(e)))")
private external fun createCollection(id: String, name: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(item, collection, mutation, ok, fail) => globalThis.stashSetCollection(item, collection, mutation).then(() => ok(), e => fail(String(e)))")
private external fun setCollection(item: String, collection: String?, mutation: String, ok: () -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashCollections().then(ok, e => fail(String(e)))")
private external fun readCollections(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashItems().then(ok, e => fail(String(e)))")
private external fun read(ok: (String) -> Unit, fail: (String) -> Unit)
private fun decode(value: String): String = value.chunked(4).map { it.toInt(16).toChar() }.joinToString("")

private class BrowserStore : CaptureStore {
    override suspend fun tags(): List<StashTag> {
        val data = suspendCoroutine<String> { c -> readTags({ c.resume(it) }, { c.resumeWithException(IllegalStateException(it)) }) }
        return if (data.isEmpty()) emptyList() else data.split("\n").map { row -> row.split("\t").let { StashTag(decode(it[0]), decode(it[1])) } }
    }
    override suspend fun itemTags(): List<ItemTag> {
        val data = suspendCoroutine<String> { c -> readItemTags({ c.resume(it) }, { c.resumeWithException(IllegalStateException(it)) }) }
        return if (data.isEmpty()) emptyList() else data.split("\n").map { row -> row.split("\t").let { ItemTag(decode(it[0]), decode(it[1])) } }
    }
    override suspend fun deleteTag(id: String, mutationId: String): Unit = suspendCoroutine { c -> deleteTag(id, mutationId, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) }) }
    override suspend fun renameTag(id: String, name: String, mutationId: String): Unit = suspendCoroutine { c -> renameTag(id, name, mutationId, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) }) }
    override suspend fun createTag(id: String, name: String): Unit = suspendCoroutine { c -> createTag(id, name, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) }) }
    override suspend fun setTag(itemId: String, tagId: String, present: Boolean, mutationId: String): Unit = suspendCoroutine { c -> setTag(itemId, tagId, present, mutationId, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) }) }
    override suspend fun collections(): List<StashCollection> {
        val data = suspendCoroutine<String> { c -> readCollections({ c.resume(it) }, { c.resumeWithException(IllegalStateException(it)) }) }
        return if (data.isEmpty()) emptyList() else data.split("\n").map { row -> row.split("\t").let { StashCollection(decode(it[0]), decode(it[1])) } }
    }
    override suspend fun renameCollection(id: String, name: String, mutationId: String): Unit = suspendCoroutine { c ->
        renameCollection(id, name, mutationId, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun deleteCollection(id: String, mutationId: String): Unit = suspendCoroutine { c ->
        deleteCollection(id, mutationId, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun createCollection(id: String, name: String): Unit = suspendCoroutine { c ->
        createCollection(id, name, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun setCollection(itemId: String, collectionId: String?, mutationId: String): Unit = suspendCoroutine { c ->
        setCollection(itemId, collectionId, mutationId, { c.resume(Unit) }, { c.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String): Unit = suspendCoroutine { continuation ->
        setFavorite(itemId, favorite, mutationId, { continuation.resume(Unit) }, { continuation.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String): Unit = suspendCoroutine { continuation ->
        setReadLater(itemId, readLater, mutationId, { continuation.resume(Unit) }, { continuation.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String): Unit = suspendCoroutine { continuation ->
        setArchived(itemId, archived, mutationId, { continuation.resume(Unit) }, { continuation.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String): Unit = suspendCoroutine { continuation ->
        setTrashed(itemId, trashed, mutationId, { continuation.resume(Unit) }, { continuation.resumeWithException(IllegalStateException(it)) })
    }
    override suspend fun capture(item: Capture): Unit = suspendCoroutine { continuation ->
        save(item.id, item.text, item.kind.name, item.createdAt.toDouble(), item.profile,
            { continuation.resume(Unit) }, { message, name ->
                continuation.resumeWithException(browserCaptureFailure(name, message))
            })
    }
    override suspend fun items(query: String): List<Capture> {
        val data = suspendCoroutine<String> { continuation ->
            read({ continuation.resume(it) }, { continuation.resumeWithException(IllegalStateException(it)) })
        }
        if (data.isEmpty()) return emptyList()
        return data.split("\n").map { row ->
            val fields = row.split("\t")
            Capture(decode(fields[0]), decode(fields[1]), CaptureKind.valueOf(fields[2]), fields[3].toLong(), decode(fields[4]), fields[5] == "1", fields[6] == "1", fields[7] == "1", fields[8] == "1", decode(fields[9]).ifEmpty { null })
        }.filter { it.text.contains(query, ignoreCase = true) }
    }
}

@JsFun("(ok, fail) => globalThis.stashOfflineStatus(ok, fail)")
private external fun offlineStatus(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(report) => globalThis.stashStorageHealth(report)")
private external fun storageHealth(report: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashPersist(ok, fail)")
private external fun persist(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashExport().then(() => ok('Export downloaded.'), e => fail(String(e)))")
private external fun export(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => globalThis.stashExportMarkdown().then(() => ok('Markdown export downloaded.'), e => fail(String(e)))")
private external fun exportMarkdown(ok: (String) -> Unit, fail: (String) -> Unit)
@JsFun("(ok, fail) => { try { if (!navigator.clipboard || !navigator.clipboard.readText) { fail(); return; } navigator.clipboard.readText().then(ok, () => fail()); } catch (_) { fail(); } }")
private external fun readClipboard(ok: (String) -> Unit, fail: () -> Unit)

// JavaScript exceptions do not cross the Wasm boundary as Kotlin exceptions.
@JsFun("(url) => { try { window.open(url, '_blank', 'noopener,noreferrer'); return true; } catch (_) { return false; } }")
private external fun openLink(url: String): Boolean

@OptIn(ExperimentalComposeUiApi::class, ExperimentalTime::class, ExperimentalUuidApi::class, ExperimentalLayoutApi::class)
fun main() {
    val store = BrowserStore()
    ComposeViewport {
        var status by remember { mutableStateOf("Browser storage can be cleared or evicted. Export a backup regularly.") }
        var offline by remember { mutableStateOf("Preparing offline app…") }
        var clipboardRefresh by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        val clipboard = remember { ClipboardCaptureSession(
            readClipboard = { suspendCoroutine { c -> readClipboard({ c.resume(it) }, { c.resume(null) }) } },
            newCapture = { text, kind -> Capture(Uuid.random().toString(), text, kind, Clock.System.now().toEpochMilliseconds()) },
            newMutationId = { Uuid.random().toString() },
            saveCapture = { store.capture(it) },
            moveToTrash = { id, mutation -> store.setTrashed(id, true, mutation) },
            onChanged = { clipboardRefresh++ },
        ) }
        LaunchedEffect(Unit) { offlineStatus({ offline = it }, { offline = it }) }
        Column(Modifier.fillMaxSize()) {
            FlowRow {
                Button(enabled = !clipboard.busy && !clipboard.canRetry, onClick = {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { clipboard.saveClipboard() }
                }) { Text("Save clipboard text") }
                Button(onClick = { persist({ status = it }, { status = it }) }) { Text("Protect storage") }
                Button(onClick = { storageHealth { status = it } }) { Text("Check storage") }
            }
            clipboard.status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (clipboard.canRetry) {
                SelectionContainer { Text(clipboard.failedText.orEmpty(), Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) }
                Button(enabled = !clipboard.busy, onClick = { scope.launch { clipboard.retry() } }) { Text("Retry clipboard save") }
            }
            if (clipboard.canUndo) {
                Button(enabled = !clipboard.busy, onClick = { scope.launch { clipboard.undo() } }) { Text("Undo clipboard capture") }
            }
            FlowRow { Button(onClick = { export({ status = it }, { status = "Export failed: $it" }) }) { Text("Export JSON") }
                Button(onClick = { exportMarkdown({ status = it }, { status = "Export failed: $it" }) }) { Text("Export Markdown") } }
            Text("JSON includes pending changes; Markdown contains item state, tag IDs and original text.", Modifier.padding(horizontal = 16.dp))
            Text(status, Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
            Text(offline, Modifier.padding(horizontal = 16.dp))
            App(store, externalRefresh = clipboardRefresh, openLink = ::openLink)
        }
    }
}
