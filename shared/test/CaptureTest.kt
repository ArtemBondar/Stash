package org.example.stash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureTest {
    @Test fun openableLinksKeepTheOriginalUrlAndRejectUnsafeOrMixedContent() {
        fun capture(text: String, kind: CaptureKind = CaptureKind.LINK) = Capture("id", text, kind, 1)
        assertEquals("https://example.com/a?x=1&y=two", openableUrl(capture("https://example.com/a?x=1&y=two")))
        assertEquals("HTTP://example.com", openableUrl(capture("HTTP://example.com")))
        assertEquals(null, openableUrl(capture("javascript:alert(1)")))
        assertEquals(null, openableUrl(capture("https://example.com extra")))
        assertEquals(null, openableUrl(capture("https://example.com", CaptureKind.NOTE)))
        assertEquals(null, openableUrl(capture("")))
    }

    @Test fun duplicateCheckRequiresExactContentAndNeverChangesStoredItems() = runBlocking {
        val stored = mutableListOf(Capture("1", "Hello\n", CaptureKind.NOTE, 1))
        val store = object : CaptureStore {
            override suspend fun items(query: String) = stored.filter { it.text.contains(query, ignoreCase = true) }
            override suspend fun capture(item: Capture) { stored.add(item) }
            override suspend fun setFavorite(itemId: String, favorite: Boolean, mutationId: String) = Unit
            override suspend fun setReadLater(itemId: String, readLater: Boolean, mutationId: String) = Unit
            override suspend fun setArchived(itemId: String, archived: Boolean, mutationId: String) = Unit
            override suspend fun setTrashed(itemId: String, trashed: Boolean, mutationId: String) = Unit
            override suspend fun collections(): List<StashCollection> = emptyList()
            override suspend fun tags(): List<StashTag> = emptyList()
            override suspend fun itemTags(): List<ItemTag> = emptyList()
            override suspend fun deleteTag(id: String, mutationId: String) = Unit
            override suspend fun renameTag(id: String, name: String, mutationId: String) = Unit
            override suspend fun createTag(id: String, name: String) = Unit
            override suspend fun setTag(itemId: String, tagId: String, present: Boolean, mutationId: String) = Unit
            override suspend fun renameCollection(id: String, name: String, mutationId: String) = Unit
            override suspend fun deleteCollection(id: String, mutationId: String) = Unit
            override suspend fun createCollection(id: String, name: String) = Unit
            override suspend fun setCollection(itemId: String, collectionId: String?, mutationId: String) = Unit
        }
        val archived = Capture("archived", "Hello\n", CaptureKind.NOTE, 2, archived = true)
        val trashed = archived.copy(id = "trashed", trashed = true)
        stored.addAll(listOf(archived, trashed, Capture("other", "Hello\nmore", CaptureKind.NOTE, 3)))
        assertEquals(mapOf(InboxDestination.INBOX to 1, InboxDestination.ARCHIVE to 1, InboxDestination.TRASH to 1), exactDuplicateCounts(store, "Hello\n"))
        assertEquals(3, exactDuplicateCounts(store, "Hello\n").values.sum())
        assertTrue(exactDuplicateCounts(store, "hello\n").isEmpty())
        assertTrue(exactDuplicateCounts(store, "Hello").isEmpty())
        assertEquals(4, stored.size)
        store.capture(Capture("2", "Hello\n", CaptureKind.NOTE, 2))
        assertEquals(5, stored.size)
    }

    @Test fun preservesInputAndClassifiesConservatively() {
        assertEquals(CaptureKind.LINK, classifyCapture("https://example.com/a"))
        assertEquals(CaptureKind.LINK, classifyCapture("https://stash.example/path"))
        assertEquals(CaptureKind.NOTE, classifyCapture("https://example.com/a b"))
        assertEquals(CaptureKind.NOTE, classifyCapture("look https://example.com"))
        val markdown = "# Heading\nA [link](https://example.com)\n"
        assertEquals(CaptureKind.NOTE, classifyCapture(markdown))
        val preserved = CaptureDraft().apply { edit(markdown) }.begin { text, kind -> Capture("id", text, kind, 1) }.first
        assertEquals(markdown, preserved.text)
        assertEquals(CaptureKind.NOTE, classifyCapture(" https://example.com "))
        assertFailsWith<IllegalArgumentException> { classifyCapture(" \n\t") }
    }
    @Test fun failedSaveRetriesSameIdAndEditsSurviveCommit() {
        val draft = CaptureDraft()
        var nextId = 0
        fun make(text: String, kind: CaptureKind) = Capture((++nextId).toString(), text, kind, 42)
        draft.edit("first")
        val (first, revision) = draft.begin(::make)
        assertEquals(first, draft.begin(::make).first)
        draft.edit("edited")
        draft.edit("first")
        assertFalse(draft.committed(first, revision))
        assertEquals("first", draft.text)
        val (second, secondRevision) = draft.begin(::make)
        assertEquals("2", second.id)
        assertTrue(draft.committed(second, secondRevision))
        assertEquals("", draft.text)
    }

    @Test fun unsupportedBrowserKeepsDraftAndProvidesActionableGuidance() {
        val draft = CaptureDraft().apply { edit("Keep this draft") }
        val (capture, revision) = draft.begin { text, kind -> Capture("id", text, kind, 42) }
        val failure = browserCaptureFailure("CaptureDurabilityUnavailable", "private storage details")
        assertEquals("This browser cannot safely save captures. Copy your text and use a supported browser.", captureFailureMessage(failure))
        assertEquals("Keep this draft", draft.text)
        assertEquals(capture, draft.begin { _, _ -> error("Retry must reuse capture") }.first)
        assertTrue(draft.committed(capture, revision))
        assertEquals("", draft.text)
    }

    @Test fun newerInboxReadWinsWhenOlderReadCompletesLast() = runBlocking {
        val generation = InboxReadGeneration()
        val oldResult = CompletableDeferred<String>()
        val newResult = CompletableDeferred<String>()
        var displayed = ""
        val oldRequest = generation.snapshot()
        val oldRead = launch {
            val result = oldResult.await()
            generation.applyIfCurrent(oldRequest) { displayed = result }
        }
        generation.invalidate()
        val newRequest = generation.snapshot()
        val newRead = launch {
            val result = newResult.await()
            generation.applyIfCurrent(newRequest) { displayed = result }
        }
        newResult.complete("new")
        newRead.join()
        oldResult.complete("old")
        oldRead.join()
        assertEquals("new", displayed)
    }
}

class CaptureFeedbackTest {
    @Test fun failureGuidanceDoesNotExposeStorageDetails() {
        val error = IllegalStateException("private/path and captured content")
        assertEquals("Could not save. Please try again.", captureFailureMessage(error))
        assertEquals("This capture could not be saved. Copy your text and start a new capture.", captureFailureMessage(CaptureConflict()))
        assertEquals("This browser cannot safely save captures. Copy your text and use a supported browser.", captureFailureMessage(CaptureDurabilityUnavailable()))
    }
}

class CaptureShortcutTest {
    @Test fun shortcutDoesNotSubmitDuringTextComposition() {
        assertEquals(CaptureShortcutAction.PASS, captureShortcutAction(true, true, true, true, true))
        assertEquals(CaptureShortcutAction.SUBMIT, captureShortcutAction(true, true, true, false, true))
        assertEquals(CaptureShortcutAction.CONSUME, captureShortcutAction(true, false, true, false, false))
        assertEquals(CaptureShortcutAction.PASS, captureShortcutAction(true, true, false, false, true))
        assertEquals(CaptureShortcutAction.PASS, captureShortcutAction(false, true, true, false, true))
        // A key-up that ended composition must not submit without a matching shortcut key-down.
        assertEquals(CaptureShortcutAction.PASS, captureShortcutAction(true, true, true, false, false))
    }
}

class InboxDestinationTest {
    @Test fun unfiledShowsActiveItemsWithoutACollection() {
        val note = Capture("note", "unfiled", CaptureKind.NOTE, 1)
        val link = Capture("link", "https://example.com", CaptureKind.LINK, 2)
        val filed = note.copy(id = "filed", collectionId = "collection")
        val archived = note.copy(id = "archived", archived = true)
        val trashed = note.copy(id = "trashed", trashed = true)
        assertEquals(listOf(note, link), InboxDestination.UNFILED.filter(listOf(note, filed, archived, link, trashed)))
        assertEquals(listOf(filed.copy(collectionId = null)), InboxDestination.UNFILED.filter(listOf(filed.copy(collectionId = null))))
    }

    @Test fun trashHidesItemsAndRestorePreservesTheirPreviousDestination() {
        val archived = Capture("a", "saved", CaptureKind.NOTE, 1, favorite = true, readLater = true, archived = true)
        val trashed = archived.copy(trashed = true)
        for (destination in InboxDestination.entries.filter { it != InboxDestination.TRASH }) {
            assertEquals(emptyList(), destination.filter(listOf(trashed)))
        }
        assertEquals(listOf(trashed), InboxDestination.TRASH.filter(listOf(trashed, archived)))
        assertEquals(listOf(archived), InboxDestination.ARCHIVE.filter(listOf(trashed.copy(trashed = false))))
    }

    @Test fun destinationsFilterSearchResultsByStoredKind() {
        val link = Capture("link", "https://example.com", CaptureKind.LINK, 2)
        val note = Capture("note", "See https://example.com", CaptureKind.NOTE, 1)
        val searchResults = listOf(link, note)
        assertEquals(searchResults, InboxDestination.INBOX.filter(searchResults))
        assertEquals(listOf(link), InboxDestination.LINKS.filter(searchResults))
        assertEquals(listOf(note), InboxDestination.NOTES.filter(searchResults))
        assertEquals(emptyList(), InboxDestination.LINKS.filter(listOf(note)))
        assertEquals(listOf(note.copy(favorite = true)), InboxDestination.FAVORITES.filter(listOf(link, note.copy(favorite = true))))
        assertEquals(listOf(link.copy(readLater = true)), InboxDestination.READ_LATER.filter(listOf(link.copy(readLater = true), note)))
        val archived = link.copy(favorite = true, readLater = true, archived = true)
        for (destination in InboxDestination.entries.filter { it != InboxDestination.ARCHIVE }) {
            assertEquals(emptyList(), destination.filter(listOf(archived)))
        }
        assertEquals(listOf(archived), InboxDestination.ARCHIVE.filter(listOf(archived, note)))
    }
}

class InboxSortTest {
    @Test fun alphabeticalSortUsesOriginalTextIgnoringCaseAndBreaksTiesById() {
        val first = Capture("a", "APPLE\nsecond line", CaptureKind.NOTE, 5)
        val second = Capture("b", "apple\nsecond line", CaptureKind.NOTE, 1)
        val link = Capture("c", "https://example.com", CaptureKind.LINK, 2)
        val last = Capture("d", "zebra", CaptureKind.NOTE, 3)
        assertEquals(listOf(first, second, link, last), InboxSort.ALPHABETICAL.order(listOf(last, link, second, first)))
        assertEquals(emptyList(), InboxSort.ALPHABETICAL.order(emptyList()))
        assertEquals(InboxSort.OLDEST, InboxSort.NEWEST.next())
        assertEquals(InboxSort.ALPHABETICAL, InboxSort.OLDEST.next())
        assertEquals(InboxSort.NEWEST, InboxSort.ALPHABETICAL.next())
    }

    @Test fun sortsByCreationTimeAndIdConsistently() {
        val older = Capture("a", "older", CaptureKind.NOTE, 1)
        val first = Capture("a", "same time", CaptureKind.NOTE, 2)
        val second = Capture("b", "same time", CaptureKind.LINK, 2)
        val entries = listOf(first, older, second)
        assertEquals(listOf(second, first, older), InboxSort.NEWEST.order(entries))
        assertEquals(listOf(older, first, second), InboxSort.OLDEST.order(entries))
        assertEquals(emptyList(), InboxSort.OLDEST.order(emptyList()))
    }
}
