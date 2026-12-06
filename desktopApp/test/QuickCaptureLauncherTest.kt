package org.example.stash

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class QuickCaptureLauncherTest {
    @Test fun reopeningPreservesDraftAndInFlightSaveAndActivatesWindow() = runBlocking {
        val directory = Files.createTempDirectory("stash-launcher")
        val db = Room.databaseBuilder<StashDatabase>(directory.resolve("stash.db").toString())
            .setDriver(BundledSQLiteDriver()).build()
        try {
            val release = CompletableDeferred<Unit>()
            val store = object : CaptureStore by RoomCaptureStore(db) {
                override suspend fun capture(item: Capture) { release.await() }
            }
            var activations = 0
            val launcher = QuickCaptureLauncher(
                createSession = { QuickCaptureSession(store) { text, kind -> Capture("id", text, kind, 42) } },
                activate = { activations++ },
            )
            launcher.open()
            val first = assertNotNull(launcher.session)
            first.edit("draft")
            launcher.open()
            assertSame(first, launcher.session)
            assertEquals("draft", first.text)
            val save = launch(start = CoroutineStart.UNDISPATCHED) { first.save() }
            launcher.open()
            assertSame(first, launcher.session)
            launcher.close()
            assertSame(first, launcher.session)
            assertEquals(3, activations)
            release.complete(Unit)
            save.join()
            launcher.open()
            assertNotSame(first, launcher.session)
            assertEquals(4, activations)
        } finally { db.close(); directory.toFile().deleteRecursively() }
    }
}
