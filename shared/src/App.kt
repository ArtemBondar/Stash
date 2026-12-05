package org.example.stash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val WideInboxWidth = 720.dp
private val ContentPadding = 16.dp
private val ElementSpacing = 8.dp
private val MinimumTouchTarget = 48.dp
private val RowShape = RoundedCornerShape(8.dp)

@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
@Composable
fun App(
    store: CaptureStore,
    externalRefresh: Int = 0,
    openLink: ((String) -> Boolean)? = null,
    captureEditorState: CaptureEditorState = remember { CaptureEditorState() },
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue("")) }
    val text = fieldValue.text
    val draft = remember { CaptureDraft() }
    var query by remember { mutableStateOf("") }
    var collections by remember { mutableStateOf<List<StashCollection>>(emptyList()) }
    var tags by remember { mutableStateOf<List<StashTag>>(emptyList()) }
    var itemTags by remember { mutableStateOf<List<ItemTag>>(emptyList()) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var tagName by remember { mutableStateOf("") }
    var pendingTagId by remember { mutableStateOf<String?>(null) }
    var pendingTagMutation by remember { mutableStateOf<Pair<Triple<String, String, Boolean>, String>?>(null) }
    var pendingTagDeletion by remember { mutableStateOf<Pair<StashTag, String>?>(null) }
    var pendingTagRename by remember { mutableStateOf<StashTag?>(null) }
    var tagRenameName by remember { mutableStateOf("") }
    var tagRenameMutationId by remember { mutableStateOf<String?>(null) }
    var tagSaving by remember { mutableStateOf(false) }
    var tagError by remember { mutableStateOf<String?>(null) }
    var selectedCollection by remember { mutableStateOf<String?>(null) }
    var collectionName by remember { mutableStateOf("") }
    var pendingCollectionId by remember { mutableStateOf<String?>(null) }
    var collectionSaving by remember { mutableStateOf(false) }
    var pendingRename by remember { mutableStateOf<StashCollection?>(null) }
    var renameName by remember { mutableStateOf("") }
    var renameMutationId by remember { mutableStateOf<String?>(null) }
    var pendingDeletion by remember { mutableStateOf<Pair<StashCollection, String>?>(null) }
    var collectionError by remember { mutableStateOf<String?>(null) }
    var destination by remember { mutableStateOf(InboxDestination.INBOX) }
    var sort by remember { mutableStateOf(InboxSort.NEWEST) }
    var refreshVersion by remember { mutableStateOf(0) }
    val generation = remember { InboxReadGeneration() }
    var entries by remember { mutableStateOf<List<Capture>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var saving by captureEditorState.savingState
    var undoCapture by remember { mutableStateOf<CaptureUndo?>(null) }
    var undoError by remember { mutableStateOf(false) }
    var undoComplete by remember { mutableStateOf(false) }
    LaunchedEffect(store) { undoCapture = null; undoError = false; undoComplete = false }
    var favoriteSaving by remember { mutableStateOf(false) }
    var favoriteError by remember { mutableStateOf(false) }
    var readLaterSaving by remember { mutableStateOf(false) }
    var readLaterError by remember { mutableStateOf(false) }
    var archiveSaving by remember { mutableStateOf(false) }
    var archiveError by remember { mutableStateOf(false) }
    var trashSaving by remember { mutableStateOf(false) }
    var trashError by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val duplicateGeneration = remember { InboxReadGeneration() }
    var duplicateStatus by remember { mutableStateOf<String?>(null) }
    var duplicateChecking by remember { mutableStateOf(false) }
    var duplicateCounts by remember { mutableStateOf<Map<InboxDestination, Int>>(emptyMap()) }
    val clearDuplicateCheck: () -> Unit = {
        duplicateGeneration.invalidate()
        duplicateStatus = null
        duplicateCounts = emptyMap()
        duplicateChecking = false
    }
    LaunchedEffect(store, externalRefresh) { clearDuplicateCheck() }
    val checkDuplicate: () -> Unit = check@{
        if (text.isBlank() || duplicateChecking || saving) return@check
        val input = text
        val request = duplicateGeneration.snapshot()
        duplicateChecking = true
        duplicateStatus = null
        duplicateCounts = emptyMap()
        scope.launch {
            try {
                val counts = exactDuplicateCounts(store, input)
                duplicateGeneration.applyIfCurrent(request) {
                    duplicateCounts = counts
                    duplicateStatus = if (counts.isNotEmpty()) "An exact match already exists. You can still save." else "No exact match found."
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                duplicateGeneration.applyIfCurrent(request) { duplicateStatus = "Could not check for duplicates. Please try again." }
            } finally {
                if (duplicateGeneration.isCurrent(request)) duplicateChecking = false
            }
        }
    }
    LaunchedEffect(store, query, refreshVersion, externalRefresh) {
        generation.invalidate()
        val request = generation.snapshot()
        loading = true
        loadFailed = false
        try {
            val result = store.items(query)
            val loadedCollections = store.collections()
            val loadedTags = store.tags()
            val loadedItemTags = store.itemTags()
            generation.applyIfCurrent(request) {
                entries = result
                collections = loadedCollections
                tags = loadedTags
                itemTags = loadedItemTags
                if (selectedId != null && result.none { it.id == selectedId }) selectedId = null
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (generation.isCurrent(request)) loadFailed = true
        } finally {
            if (generation.isCurrent(request)) loading = false
        }
    }
    val save: () -> Unit = save@{
        if (saving) return@save
        val (capture, savedRevision) = try { draft.begin { input, kind ->
            Capture(Uuid.random().toString(), input, kind, Clock.System.now().toEpochMilliseconds())
        } } catch (e: IllegalArgumentException) {
            error = e.message
            return@save
        }
        clearDuplicateCheck()
        saving = true
        saved = false
        error = null
        scope.launch {
            try {
                store.capture(capture)
                undoCapture = CaptureUndo(capture.id, Uuid.random().toString())
                undoError = false
                undoComplete = false
                saved = draft.committed(capture, savedRevision)
                if (fieldValue.text != draft.text) fieldValue = TextFieldValue(draft.text)
                captureEditorState.updateDraft(fieldValue.text)
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = captureFailureMessage(e) }
            finally { saving = false }
        }
    }
    val edit: (TextFieldValue) -> Unit = { value ->
        fieldValue = value
        captureEditorState.updateDraft(value.text)
        if (value.text != draft.text) { clearDuplicateCheck(); draft.edit(value.text); saved = false }
    }
    val search: (String) -> Unit = {
        if (it != query) {
            query = it
            generation.invalidate()
            loading = true
            loadFailed = false
        }
    }
    val navigate: (InboxDestination) -> Unit = {
        if (destination != it || selectedCollection != null || selectedTag != null) { destination = it; selectedCollection = null; selectedTag = null; selectedId = null }
    }
    val reviewDuplicates: (InboxDestination) -> Unit = { target ->
        navigate(target)
        search(text)
    }
    val toggleFavorite: (Capture) -> Unit = toggle@{ item ->
        if (favoriteSaving) return@toggle
        favoriteSaving = true
        favoriteError = false
        scope.launch {
            try {
                store.setFavorite(item.id, !item.favorite, Uuid.random().toString())
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                favoriteError = true
            } finally { favoriteSaving = false }
        }
    }
    val toggleReadLater: (Capture) -> Unit = toggle@{ item ->
        if (readLaterSaving) return@toggle
        readLaterSaving = true
        readLaterError = false
        scope.launch {
            try {
                store.setReadLater(item.id, !item.readLater, Uuid.random().toString())
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                readLaterError = true
            } finally { readLaterSaving = false }
        }
    }
    val toggleArchive: (Capture) -> Unit = toggle@{ item ->
        if (archiveSaving) return@toggle
        archiveSaving = true
        archiveError = false
        scope.launch {
            try {
                store.setArchived(item.id, !item.archived, Uuid.random().toString())
                selectedId = null
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                archiveError = true
            } finally { archiveSaving = false }
        }
    }
    val toggleTrash: (Capture) -> Unit = toggle@{ item ->
        if (trashSaving) return@toggle
        trashSaving = true
        trashError = false
        scope.launch {
            try {
                store.setTrashed(item.id, !item.trashed, Uuid.random().toString())
                selectedId = null
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                trashError = true
            } finally { trashSaving = false }
        }
    }
    val undoLastCapture: () -> Unit = undo@{
        val pending = undoCapture ?: return@undo
        if (saving || trashSaving) return@undo
        trashSaving = true
        undoError = false
        scope.launch {
            try {
                pending.moveToTrash(store)
                if (undoCapture == pending) {
                    undoCapture = null
                    undoComplete = true
                    saved = false
                }
                if (selectedId == pending.itemId) selectedId = null
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (undoCapture == pending) undoError = true
            } finally { trashSaving = false }
        }
    }
    val createCollection: () -> Unit = create@{
        if (collectionSaving) return@create
        val name = collectionName.trim()
        if (name.isEmpty()) { collectionError = "Enter a collection name."; return@create }
        val id = pendingCollectionId ?: Uuid.random().toString().also { pendingCollectionId = it }
        collectionSaving = true
        collectionError = null
        scope.launch {
            try {
                store.createCollection(id, name)
                collectionName = ""
                pendingCollectionId = null
                generation.invalidate()
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                collectionError = "Could not create collection. Please try again."
            } finally { collectionSaving = false }
        }
    }
    val renameCollection: () -> Unit = rename@{
        val collection = pendingRename ?: return@rename
        if (collectionSaving) return@rename
        val name = renameName.trim()
        if (name.isEmpty()) { collectionError = "Enter a collection name."; return@rename }
        val mutation = renameMutationId ?: Uuid.random().toString().also { renameMutationId = it }
        collectionSaving = true
        collectionError = null
        scope.launch {
            try {
                store.renameCollection(collection.id, name, mutation)
                pendingRename = null
                generation.invalidate()
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                collectionError = "Could not rename collection. Please try again."
            } finally { collectionSaving = false }
        }
    }
    val deleteCollection: () -> Unit = delete@{
        val pending = pendingDeletion ?: return@delete
        if (collectionSaving) return@delete
        collectionSaving = true
        collectionError = null
        scope.launch {
            try {
                store.deleteCollection(pending.first.id, pending.second)
                if (pendingRename?.id == pending.first.id) pendingRename = null
                if (selectedCollection == pending.first.id) { selectedCollection = null; selectedId = null }
                pendingDeletion = null
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                collectionError = "Could not delete collection. Please try again."
            } finally { collectionSaving = false }
        }
    }
    val assignCollection: (Capture, String?) -> Unit = assign@{ item, id ->
        if (collectionSaving) return@assign
        collectionSaving = true
        collectionError = null
        scope.launch {
            try {
                store.setCollection(item.id, id, Uuid.random().toString())
                generation.invalidate()
                loading = true
                refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                collectionError = "Could not update collection. Please try again."
            } finally { collectionSaving = false }
        }
    }
    val createTag: () -> Unit = create@{
        if (tagSaving) return@create
        if (tagName.isBlank()) { tagError = "Enter a tag name."; return@create }
        val id = pendingTagId ?: Uuid.random().toString().also { pendingTagId = it }
        val name = tagName.trim()
        tagSaving = true; tagError = null
        scope.launch {
            try {
                store.createTag(id, name)
                tagName = ""; pendingTagId = null
                generation.invalidate(); loading = true; refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                tagError = "Could not create tag. Please try again."
            } finally { tagSaving = false }
        }
    }
    val deleteTag: () -> Unit = delete@{
        val pending = pendingTagDeletion ?: return@delete
        if (tagSaving) return@delete
        tagSaving = true
        tagError = null
        scope.launch {
            try {
                store.deleteTag(pending.first.id, pending.second)
                if (pendingTagRename?.id == pending.first.id) pendingTagRename = null
                if (selectedTag == pending.first.id) { selectedTag = null; selectedId = null }
                pendingTagDeletion = null
                generation.invalidate(); loading = true; refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                tagError = "Could not delete tag. Please try again."
            } finally { tagSaving = false }
        }
    }
    val renameTag: () -> Unit = rename@{
        val tag = pendingTagRename ?: return@rename
        if (tagSaving) return@rename
        val name = tagRenameName.trim()
        if (name.isEmpty()) { tagError = "Enter a tag name."; return@rename }
        val mutation = tagRenameMutationId ?: Uuid.random().toString().also { tagRenameMutationId = it }
        tagSaving = true; tagError = null
        scope.launch {
            try {
                store.renameTag(tag.id, name, mutation)
                pendingTagRename = null
                generation.invalidate(); loading = true; refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                tagError = "Could not rename tag. Please try again."
            } finally { tagSaving = false }
        }
    }
    val toggleTag: (Capture, StashTag) -> Unit = toggle@{ item, tag ->
        if (tagSaving) return@toggle
        val change = Triple(item.id, tag.id, itemTags.none { it.itemId == item.id && it.tagId == tag.id })
        val mutation = pendingTagMutation?.takeIf { it.first == change }?.second ?: Uuid.random().toString()
        pendingTagMutation = change to mutation
        tagSaving = true; tagError = null
        scope.launch {
            try {
                store.setTag(change.first, change.second, change.third, mutation)
                pendingTagMutation = null
                generation.invalidate(); loading = true; refreshVersion++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                tagError = "Could not update tag. Please try again."
            } finally { tagSaving = false }
        }
    }
    pendingTagDeletion?.let { pending ->
        AlertDialog(
            onDismissRequest = { if (!tagSaving) { pendingTagDeletion = null; tagError = null } },
            title = { Text("Delete ${pending.first.name}?") },
            text = { Text(tagError ?: "Items and their other tags will be kept.") },
            confirmButton = { Button(onClick = deleteTag, enabled = !tagSaving) { Text("Delete tag") } },
            dismissButton = { Button(onClick = { pendingTagDeletion = null; tagError = null }, enabled = !tagSaving) { Text("Cancel") } },
        )
    }
    pendingDeletion?.let { pending ->
        AlertDialog(
            onDismissRequest = { if (!collectionSaving) { pendingDeletion = null; collectionError = null } },
            title = { Text("Delete ${pending.first.name}?") },
            text = { Text(collectionError ?: "Items will be kept without a collection.") },
            confirmButton = { Button(onClick = deleteCollection, enabled = !collectionSaving) { Text("Delete collection") } },
            dismissButton = { Button(onClick = { pendingDeletion = null; collectionError = null }, enabled = !collectionSaving) { Text("Cancel") } },
        )
    }
    val visibleEntries = sort.order(if (selectedTag != null) entries.filter { item -> !item.trashed && !item.archived && itemTags.any { it.itemId == item.id && it.tagId == selectedTag } } else if (selectedCollection == null) destination.filter(entries) else entries.filter { !it.trashed && !it.archived && it.collectionId == selectedCollection })
    val collectionTitle = tags.find { it.id == selectedTag }?.name ?: collections.find { it.id == selectedCollection }?.name
    val toggleSort: () -> Unit = { sort = sort.next() }
    val retry: () -> Unit = {
        generation.invalidate()
        loading = true
        refreshVersion++
    }
    StashTheme {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                if (maxWidth >= WideInboxWidth) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()).padding(ContentPadding), verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
                            DestinationNavigation(destination, navigate, selectedCollection == null && selectedTag == null)
                            CollectionNavigation(collections, selectedCollection, { selectedCollection = it; selectedTag = null; selectedId = null }, collectionName, { collectionName = it; pendingCollectionId = null }, collectionSaving, collectionError, createCollection, { pendingRename = it; renameName = it.name; renameMutationId = null; collectionError = null }, pendingRename, renameName, { renameName = it; renameMutationId = null }, renameCollection, { pendingRename = null; collectionError = null }, { pendingDeletion = it to Uuid.random().toString() })
                            TagNavigation(tags, selectedTag, { selectedTag = it; selectedCollection = null; selectedId = null }, tagName, { tagName = it; pendingTagId = null }, tagSaving, tagError, createTag, { pendingTagRename = it; tagRenameName = it.name; tagRenameMutationId = null; tagError = null }, pendingTagRename, tagRenameName, { tagRenameName = it; tagRenameMutationId = null }, renameTag, { pendingTagRename = null; tagError = null }, { pendingTagDeletion = it to Uuid.random().toString(); tagError = null })
                            CaptureEditor(fieldValue, edit, saving, saved, error, save, duplicateChecking, duplicateStatus, checkDuplicate, duplicateCounts, reviewDuplicates, undoCapture != null, trashSaving, undoError, undoComplete, undoLastCapture)
                        }
                        LazyColumn(Modifier.weight(1.15f).fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(ContentPadding), verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
                            inboxContent(destination, query, search, visibleEntries, loading, loadFailed, retry, sort, toggleSort, favoriteSaving, favoriteError, toggleFavorite, readLaterSaving, readLaterError, toggleReadLater, archiveSaving, archiveError, toggleArchive, trashSaving, trashError, toggleTrash, collections, collectionTitle, collectionSaving, assignCollection, tags, itemTags, tagSaving, toggleTag, openLink, selectedId) { selectedId = it }
                        }
                        Column(Modifier.weight(1.15f).fillMaxSize().padding(ContentPadding), verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
                            Text("Item details", style = MaterialTheme.typography.titleLarge)
                            val selected = if (!loading && !loadFailed) visibleEntries.find { it.id == selectedId } else null
                            if (selected != null) {
                                key(selected.id) {
                                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                                        SelectionContainer {
                                            Text(selected.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
                                        }
                                    }
                                }
                            } else if (!loading && !loadFailed) {
                                Text("Select an item to view its details.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize().padding(ContentPadding), verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
                        item { Column(verticalArrangement = Arrangement.spacedBy(ElementSpacing)) { CaptureEditor(fieldValue, edit, saving, saved, error, save, duplicateChecking, duplicateStatus, checkDuplicate, duplicateCounts, reviewDuplicates, undoCapture != null, trashSaving, undoError, undoComplete, undoLastCapture) } }
                        item { DestinationNavigation(destination, navigate, selectedCollection == null && selectedTag == null) }
                        item { CollectionNavigation(collections, selectedCollection, { selectedCollection = it; selectedTag = null; selectedId = null }, collectionName, { collectionName = it; pendingCollectionId = null }, collectionSaving, collectionError, createCollection, { pendingRename = it; renameName = it.name; renameMutationId = null; collectionError = null }, pendingRename, renameName, { renameName = it; renameMutationId = null }, renameCollection, { pendingRename = null; collectionError = null }, { pendingDeletion = it to Uuid.random().toString() }) }
                        item { TagNavigation(tags, selectedTag, { selectedTag = it; selectedCollection = null; selectedId = null }, tagName, { tagName = it; pendingTagId = null }, tagSaving, tagError, createTag, { pendingTagRename = it; tagRenameName = it.name; tagRenameMutationId = null; tagError = null }, pendingTagRename, tagRenameName, { tagRenameName = it; tagRenameMutationId = null }, renameTag, { pendingTagRename = null; tagError = null }, { pendingTagDeletion = it to Uuid.random().toString(); tagError = null }) }
                        inboxContent(destination, query, search, visibleEntries, loading, loadFailed, retry, sort, toggleSort, favoriteSaving, favoriteError, toggleFavorite, readLaterSaving, readLaterError, toggleReadLater, archiveSaving, archiveError, toggleArchive, trashSaving, trashError, toggleTrash, collections, collectionTitle, collectionSaving, assignCollection, tags, itemTags, tagSaving, toggleTag, openLink)
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationNavigation(selected: InboxDestination, onSelect: (InboxDestination) -> Unit, active: Boolean) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
        Text("Library", style = MaterialTheme.typography.titleLarge)
        InboxDestination.entries.forEach { destination ->
            val isSelected = active && destination == selected
            val colors = MaterialTheme.colorScheme
            Text(
                destination.label,
                Modifier.fillMaxWidth().heightIn(min = MinimumTouchTarget).clip(RowShape)
                    .background(if (isSelected) colors.secondaryContainer else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(destination) })
                    .padding(ElementSpacing),
                color = if (isSelected) colors.onSecondaryContainer else colors.onSurface,
            )
        }
    }
}

@Composable
private fun TagNavigation(tags: List<StashTag>, selected: String?, onSelect: (String) -> Unit,
    name: String, onNameChange: (String) -> Unit, saving: Boolean, error: String?, onCreate: () -> Unit,
    onRename: (StashTag) -> Unit, pendingRename: StashTag?, renameName: String, onRenameName: (String) -> Unit,
    onSaveRename: () -> Unit, onCancelRename: () -> Unit, onDelete: (StashTag) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
        Text("Tags", style = MaterialTheme.typography.titleLarge)
        tags.forEach { tag ->
            Text(tag.name, Modifier.fillMaxWidth().heightIn(min = MinimumTouchTarget).clip(RowShape)
                .background(if (tag.id == selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .selectable(selected = tag.id == selected, role = Role.Tab, onClick = { onSelect(tag.id) })
                .padding(ElementSpacing))
        }
        tags.find { it.id == selected }?.let { tag ->
            Button(onClick = { onRename(tag) }, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Rename ${tag.name}") }
            Button(onClick = { onDelete(tag) }, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Delete ${tag.name}") }
        }
        if (pendingRename != null) {
            OutlinedTextField(value = renameName, onValueChange = onRenameName, label = { Text("New tag name") }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "New tag name" }, enabled = !saving)
            Button(onClick = onSaveRename, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Save tag name") }
            Button(onClick = onCancelRename, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Cancel tag rename") }
        }
        OutlinedTextField(value = name, onValueChange = onNameChange, label = { Text("Tag name") }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Tag name" }, enabled = !saving)
        Button(onClick = onCreate, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Create tag") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun CollectionNavigation(collections: List<StashCollection>, selected: String?, onSelect: (String) -> Unit,
    name: String, onNameChange: (String) -> Unit, saving: Boolean, error: String?, onCreate: () -> Unit, onRename: (StashCollection) -> Unit, pendingRename: StashCollection?, renameName: String, onRenameName: (String) -> Unit, onSaveRename: () -> Unit, onCancelRename: () -> Unit, onDelete: (StashCollection) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
        Text("Collections", style = MaterialTheme.typography.titleLarge)
        collections.forEach { collection ->
            Text(collection.name, Modifier.fillMaxWidth().heightIn(min = MinimumTouchTarget).clip(RowShape)
                .background(if (selected == collection.id) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .selectable(selected = selected == collection.id, role = Role.Tab, onClick = { onSelect(collection.id) }).padding(ElementSpacing))
        }
        collections.find { it.id == selected }?.let { collection ->
            Button(onClick = { onRename(collection) }, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Rename ${collection.name}") }
            Button(onClick = { onDelete(collection) }, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Delete ${collection.name}") }
        }
        if (pendingRename != null) {
            OutlinedTextField(value = renameName, onValueChange = onRenameName, label = { Text("New collection name") }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "New collection name" }, enabled = !saving)
            Button(onClick = onSaveRename, enabled = !saving) { Text("Save name") }
            Button(onClick = onCancelRename, enabled = !saving) { Text("Cancel rename") }
        }
        OutlinedTextField(value = name, onValueChange = onNameChange, label = { Text("Collection name") }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Collection name" }, enabled = !saving)
        Button(onClick = onCreate, enabled = !saving, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Create collection") }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun CaptureEditor(
    fieldValue: TextFieldValue, onTextChange: (TextFieldValue) -> Unit, saving: Boolean, saved: Boolean,
    error: String?, onSave: () -> Unit, duplicateChecking: Boolean, duplicateStatus: String?, onCheckDuplicate: () -> Unit,
    duplicateCounts: Map<InboxDestination, Int>, onReviewDuplicates: (InboxDestination) -> Unit,
    canUndo: Boolean, undoing: Boolean, undoError: Boolean, undoComplete: Boolean, onUndo: () -> Unit,
) {
    val text = fieldValue.text
    var shortcutArmed by remember { mutableStateOf(false) }
    Text("Quick capture", style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(
        value = fieldValue,
        onValueChange = onTextChange,
        label = { Text("Link or text") },
        maxLines = 5,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Link or text" }.onPreviewKeyEvent {
            val isEnter = it.key == Key.Enter
            val isKeyUp = it.type == KeyEventType.KeyUp
            val action = captureShortcutAction(isEnter, isKeyUp, it.isCtrlPressed || it.isMetaPressed, fieldValue.composition != null, shortcutArmed)
            if (isEnter) shortcutArmed = !isKeyUp && action == CaptureShortcutAction.CONSUME
            when (action) {
                CaptureShortcutAction.PASS -> false
                CaptureShortcutAction.CONSUME -> true
                CaptureShortcutAction.SUBMIT -> { onSave(); true }
            }
        },
    )
    Text("Use Ctrl+Enter or Command+Enter to save", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(enabled = !saving, onClick = onSave, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text(if (saving) "Saving…" else "Save to Inbox") }
    Button(enabled = text.isNotBlank() && !duplicateChecking && !saving, onClick = onCheckDuplicate, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
        Text(if (duplicateChecking) "Checking…" else "Check for duplicates")
    }
    duplicateStatus?.let { Text(it) }
    if (duplicateCounts.isNotEmpty()) {
        Text("Search results may also include partial or case-insensitive matches.")
        listOf(InboxDestination.INBOX, InboxDestination.ARCHIVE, InboxDestination.TRASH).forEach { destination ->
            duplicateCounts[destination]?.let { count ->
                Button(onClick = { onReviewDuplicates(destination) }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                    Text("Search ${destination.label} ($count exact ${if (count == 1) "match" else "matches"})")
                }
            }
        }
    }
    if (saved) Text("Saved locally")
    if (canUndo) Button(enabled = !saving && !undoing, onClick = onUndo, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Undo last capture") }
    if (undoError) Text("Could not move capture to Trash. Please try again.", color = MaterialTheme.colorScheme.error)
    if (undoComplete) Text("Capture moved to Trash. You can restore it there.")
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

private fun LazyListScope.inboxContent(
    destination: InboxDestination, query: String, onQueryChange: (String) -> Unit, entries: List<Capture>,
    loading: Boolean, loadFailed: Boolean, onRetry: () -> Unit,
    sort: InboxSort, onToggleSort: () -> Unit, favoriteSaving: Boolean, favoriteError: Boolean, onFavorite: (Capture) -> Unit,
    readLaterSaving: Boolean, readLaterError: Boolean, onReadLater: (Capture) -> Unit,
    archiveSaving: Boolean, archiveError: Boolean, onArchive: (Capture) -> Unit,
    trashSaving: Boolean, trashError: Boolean, onTrash: (Capture) -> Unit,
    collections: List<StashCollection>, collectionTitle: String?, collectionSaving: Boolean, onCollection: (Capture, String?) -> Unit,
    tags: List<StashTag>, itemTags: List<ItemTag>, tagSaving: Boolean, onTag: (Capture, StashTag) -> Unit,
    openLink: ((String) -> Boolean)?, selectedId: String? = null, onSelect: ((String) -> Unit)? = null,
) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
            Text(collectionTitle ?: destination.label, style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(value = query, onValueChange = onQueryChange, label = { Text("Search ${collectionTitle ?: destination.label}") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = onToggleSort, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Sort: ${sort.label}") }
            if (favoriteError) Text("Could not update favorite. Please try again.", color = MaterialTheme.colorScheme.error)
            if (readLaterError) Text("Could not update Read Later. Please try again.", color = MaterialTheme.colorScheme.error)
            if (archiveError) Text("Could not update Archive. Please try again.", color = MaterialTheme.colorScheme.error)
            if (trashError) Text("Could not update Trash. Please try again.", color = MaterialTheme.colorScheme.error)
        }
    }
    when {
        loading -> item { Text("Loading Inbox…") }
        loadFailed -> item {
            Column(verticalArrangement = Arrangement.spacedBy(ElementSpacing)) {
                Text("Could not load Inbox.")
                Button(onClick = onRetry, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Retry") }
            }
        }
        entries.isEmpty() -> item { Text(if (query.isEmpty()) "No items in ${collectionTitle ?: destination.label}." else "No matching items.") }
        else -> items(entries, key = { it.id }) { item ->
            Column {
                if (onSelect == null) {
                    Text(item.text, Modifier.fillMaxWidth().padding(vertical = ElementSpacing), style = MaterialTheme.typography.bodyLarge)
                } else {
                    val selected = item.id == selectedId
                    val colors = MaterialTheme.colorScheme
                    Text(
                        text = item.text,
                        modifier = Modifier.fillMaxWidth().heightIn(min = MinimumTouchTarget)
                            .clip(RowShape)
                            .background(if (selected) colors.secondaryContainer else Color.Transparent)
                            .selectable(selected = selected, role = Role.Button, onClick = { onSelect(item.id) })
                            .padding(horizontal = ElementSpacing, vertical = ElementSpacing),
                        color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!item.trashed) {
                    tags.forEach { tag ->
                        val present = itemTags.any { it.itemId == item.id && it.tagId == tag.id }
                        Button(enabled = !tagSaving, onClick = { onTag(item, tag) }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                            Text(if (present) "Remove tag: ${tag.name}" else "Add tag: ${tag.name}")
                        }
                    }
                    if (collections.isNotEmpty()) {
                        var expanded by remember(item.id) { mutableStateOf(false) }
                        Box {
                            Button(enabled = !collectionSaving, onClick = { expanded = true }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                                Text(collections.find { it.id == item.collectionId }?.let { "Collection: ${it.name}" } ?: "Add to collection")
                            }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                collections.forEach { collection ->
                                    DropdownMenuItem(text = { Text(collection.name) }, onClick = { expanded = false; onCollection(item, collection.id) })
                                }
                                if (item.collectionId != null) DropdownMenuItem(text = { Text("Remove from collection") }, onClick = { expanded = false; onCollection(item, null) })
                            }
                        }
                    }
                    Button(enabled = !favoriteSaving, onClick = { onFavorite(item) }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                        Text(if (item.favorite) "Remove from favorites" else "Add to favorites")
                    }
                    Button(enabled = !readLaterSaving, onClick = { onReadLater(item) }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                        Text(if (item.readLater) "Remove from Read Later" else "Save to Read Later")
                    }
                    Button(enabled = !archiveSaving, onClick = { onArchive(item) }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                        Text(if (item.archived) "Restore to Inbox" else "Archive")
                    }
                }
                Button(enabled = !trashSaving, onClick = { onTrash(item) }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) {
                    Text(if (item.trashed) "Restore from Trash" else "Move to Trash")
                }
                openableUrl(item)?.let { url -> OpenLinkButton(url, openLink) }
            }
        }
    }
}

@Composable
private fun OpenLinkButton(url: String, openLink: ((String) -> Boolean)?) {
    val uriHandler = LocalUriHandler.current
    var failed by remember(url) { mutableStateOf(false) }
    Button(onClick = {
        failed = false
        try {
            if (openLink != null) failed = !openLink(url) else uriHandler.openUri(url)
        } catch (e: Exception) { failed = true }
    }, modifier = Modifier.heightIn(min = MinimumTouchTarget)) { Text("Open link") }
    if (failed) Text("Could not open link. Please try again.", color = MaterialTheme.colorScheme.error)
}
