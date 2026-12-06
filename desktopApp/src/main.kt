package org.example.stash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.awt.FileDialog
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.nio.file.FileAlreadyExistsException
import javax.swing.JOptionPane
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
fun main(args: Array<String>) {
    val directory = File(System.getProperty("user.home"), ".stash").apply { mkdirs() }
    val database = Room.databaseBuilder<StashDatabase>(File(directory, "stash.db").absolutePath)
        .setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
    val store = RoomCaptureStore(database)
    try {
        application {
            if ("--quick-capture" in args) {
                val session = remember { QuickCaptureSession(store) { text, kind ->
                    Capture(Uuid.random().toString(), text, kind, Clock.System.now().toEpochMilliseconds())
                } }
                Window(
                    onCloseRequest = { if (session.canClose) exitApplication() },
                    title = "Quick capture",
                    state = WindowState(width = 480.dp, height = 320.dp),
                ) { QuickCapture(session, ::exitApplication) }
            } else {
                var clipboardRefresh by remember { mutableIntStateOf(0) }
                val clipboard = remember { ClipboardCaptureSession(
                        readClipboard = { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String },
                        newCapture = { text, kind -> Capture(Uuid.random().toString(), text, kind, Clock.System.now().toEpochMilliseconds()) },
                        newMutationId = { Uuid.random().toString() },
                        saveCapture = { store.capture(it) },
                        moveToTrash = { id, mutation -> store.setTrashed(id, true, mutation) },
                        onChanged = { clipboardRefresh++ },
                    ) }
                var exporting by remember { mutableStateOf(false) }
                var loadingImport by remember { mutableStateOf(false) }
                var importSession by remember { mutableStateOf<ImportSession?>(null) }
                var importingBookmarks by remember { mutableStateOf(false) }
                val applicationScope = rememberCoroutineScope()
                var clipboardFeedbackVisible by remember { mutableStateOf(false) }
                var clipboardFeedbackActivation by remember { mutableIntStateOf(0) }
                val trayClipboard = remember { TrayClipboardCapture(clipboard) {
                    clipboardFeedbackVisible = true
                    clipboardFeedbackActivation++
                } }
                val mainCapture = remember { CaptureEditorState() }
                val tray = remember { DesktopTrayState() }
                val quickLauncher = remember { QuickCaptureLauncher(
                    createSession = { QuickCaptureSession(store) { text, kind ->
                        Capture(Uuid.random().toString(), text, kind, Clock.System.now().toEpochMilliseconds())
                    } },
                    activate = tray::showQuickCapture,
                ) }
                val quickSession = quickLauncher.session
                fun openQuickCapture() = quickLauncher.open()
                val isMac = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
                fun saveClipboardFromShortcut() {
                    applicationScope.launch(start = CoroutineStart.UNDISPATCHED) { trayClipboard.capture() }
                }
                val quickHotkeyFile = remember { HotkeyFile(File(directory, "quick-capture-hotkey")) }
                val clipboardHotkeyFile = remember { HotkeyFile(File(directory, "clipboard-capture-hotkey")) }
                val quickHotkey = remember {
                    DesktopHotkeyManager(::registerMacHotkey, ::openQuickCapture, quickHotkeyFile::write)
                }
                val clipboardHotkey = remember {
                    DesktopHotkeyManager(::registerMacHotkey, ::saveClipboardFromShortcut, clipboardHotkeyFile::write)
                }
                DisposableEffect(quickHotkey, clipboardHotkey) {
                    if (isMac) {
                        listOf(
                            Triple(quickHotkeyFile, quickHotkey, "Quick capture"),
                            Triple(clipboardHotkeyFile, clipboardHotkey, "Clipboard capture"),
                        ).forEach { (file, manager, name) ->
                            runCatching { file.read()?.let(manager::restore) }.exceptionOrNull()?.let {
                                JOptionPane.showMessageDialog(null, it.message ?: "Could not restore shortcut.", "$name shortcut unavailable", JOptionPane.ERROR_MESSAGE)
                            }
                        }
                    }
                    onDispose { quickHotkey.close(); clipboardHotkey.close() }
                }
                fun exitIfSafe() {
                    val quickSession = quickLauncher.session
                    if (canExitDesktop(
                        busy = clipboard.busy || exporting || loadingImport || importSession?.busy == true || mainCapture.saving || quickSession?.canClose == false,
                        hasUnsavedInput = mainCapture.hasDraft || clipboard.canRetry || quickSession?.hasDraft == true,
                    ) {
                        JOptionPane.showConfirmDialog(
                            null, "Quit Stash? Unsaved edits will be lost.", "Quit Stash",
                            JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
                        ) == JOptionPane.YES_OPTION
                    }) exitApplication()
                }
                DisposableEffect(tray) {
                    tray.install {
                        registerDesktopTray(
                            showMain = { tray.showMain() },
                            quickCapture = ::openQuickCapture,
                            saveClipboard = ::saveClipboardFromShortcut,
                            quit = { exitIfSafe() },
                        )
                    }
                    onDispose { tray.close() }
                }
                quickSession?.let { session ->
                    val quickState = remember { WindowState(width = 480.dp, height = 320.dp) }
                    Window(
                        onCloseRequest = quickLauncher::close,
                        title = "Quick capture",
                        state = quickState,
                    ) {
                        LaunchedEffect(tray.quickActivation) { activateDesktopWindow(window, quickState) }
                        QuickCapture(session, close = quickLauncher::close, onChanged = { clipboardRefresh++ })
                    }
                }
                importSession?.let { session ->
                    Window(
                        onCloseRequest = { if (!session.busy) importSession = null },
                        title = if (importingBookmarks) "Import browser bookmarks" else "Import Telegram Saved Messages",
                        state = remember { WindowState(width = 640.dp, height = 600.dp) },
                    ) { ImportView(session, importingBookmarks) { importSession = null } }
                }
                if (clipboardFeedbackVisible) {
                    val feedbackState = remember { WindowState(width = 420.dp, height = 260.dp) }
                    Window(
                        onCloseRequest = { if (!clipboard.busy) clipboardFeedbackVisible = false },
                        title = "Clipboard capture",
                        state = feedbackState,
                    ) {
                        LaunchedEffect(clipboardFeedbackActivation) { activateDesktopWindow(window, feedbackState) }
                        ClipboardCaptureFeedback(clipboard)
                    }
                }
                val mainState = remember { WindowState() }
                Window(visible = tray.mainVisible, state = mainState, onCloseRequest = {
                    if (!clipboard.busy && !exporting && !tray.closeMain()) exitIfSafe()
                }, title = "Stash") {
                    LaunchedEffect(tray.mainActivation) {
                        if (tray.mainActivation > 0) activateDesktopWindow(window, mainState)
                    }
                    val scope = rememberCoroutineScope()
                    var exportStatus by remember { mutableStateOf<String?>(null) }
                    var importStatus by remember { mutableStateOf<String?>(null) }
                    Column {
                        fun importFile(bookmarks: Boolean) {
                            if (importSession != null) return
                            val dialog = FileDialog(window, if (bookmarks) "Choose bookmarks HTML" else "Choose Telegram Saved Messages JSON", FileDialog.LOAD)
                            dialog.isVisible = true
                            val name = dialog.file
                            val folder = dialog.directory
                            dialog.dispose()
                            if (name != null && folder != null) {
                                loadingImport = true
                                importStatus = null
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    try {
                                        val input = withContext(Dispatchers.IO) {
                                            File(folder, name).inputStream().use { it.readNBytes(8 * 1024 * 1024 + 1) }
                                        }
                                        require(input.size <= 8 * 1024 * 1024) { "The export exceeds the 8 MiB limit." }
                                        val parsed = withContext(Dispatchers.Default) {
                                            val text = try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(input)).toString() }
                                                catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("The export is not valid UTF-8.") }
                                            if (bookmarks) parseBookmarkExport(text) else parseTelegramExport(text)
                                        }
                                        val existing = store.items()
                                        importingBookmarks = bookmarks
                                        importSession = ImportSession(parsed, existing, store, { message ->
                                            Capture(Uuid.random().toString(), message.text, classifyCapture(message.text), message.createdAt)
                                        }, { clipboardRefresh++ })
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                                    } catch (e: IllegalArgumentException) {
                                        importStatus = e.message ?: "Could not read this export."
                                    } catch (_: Exception) {
                                        importStatus = "Could not read this export. Please try again."
                                    } finally { loadingImport = false }
                                }
                            }
                        }
                        fun export(markdown: Boolean) {
                            val dialog = FileDialog(window, if (markdown) "Save Markdown export" else "Save JSON backup", FileDialog.SAVE).apply {
                                file = if (markdown) "stash-export.md" else "stash-backup.json"
                                isVisible = true
                            }
                            val name = dialog.file
                            val directory = dialog.directory
                            dialog.dispose()
                            if (name != null && directory != null) {
                                exporting = true
                                exportStatus = null
                                scope.launch {
                                    try {
                                        val content = if (markdown) store.exportMarkdown() else store.exportJson()
                                        withContext(Dispatchers.IO) { writeExport(File(directory, name).toPath(), content) }
                                        exportStatus = if (markdown) "Markdown export saved." else "JSON backup saved."
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                                    } catch (e: FileAlreadyExistsException) {
                                        exportStatus = "File already exists. Choose a different name."
                                    } catch (e: Exception) {
                                        exportStatus = "Could not save backup. Please try again."
                                    } finally { exporting = false }
                                }
                            }
                        }
                        Button(onClick = ::openQuickCapture) { Text("Open Quick capture") }
                        Button(enabled = !clipboard.busy && !clipboard.canRetry, onClick = { scope.launch { clipboard.saveClipboard() } }) { Text("Save clipboard text") }
                        if (clipboard.canRetry) {
                            Button(enabled = !clipboard.busy, onClick = { scope.launch { clipboard.retry() } }) { Text("Retry save") }
                            SelectionContainer { Text(clipboard.failedText.orEmpty(), Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) }
                        }
                        if (clipboard.canUndo) Button(enabled = !clipboard.busy, onClick = { scope.launch { clipboard.undo() } }) { Text("Undo clipboard capture") }
                        clipboard.status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                        if (isMac) {
                            Button(onClick = { configureDesktopHotkey(quickHotkey, "Quick capture shortcut") }) { Text("Configure quick capture shortcut") }
                            Button(onClick = { configureDesktopHotkey(clipboardHotkey, "Clipboard capture shortcut") }) { Text("Configure clipboard capture shortcut") }
                        }
                        Button(enabled = !exporting, onClick = { export(false) }) { Text("Export JSON") }
                        Button(enabled = !exporting, onClick = { export(true) }) { Text("Export Markdown") }
                        exportStatus?.let { Text(it) }
                        var importMenuOpen by remember { mutableStateOf(false) }
                        Box {
                            Button(enabled = !loadingImport && importSession == null, onClick = { importMenuOpen = true }) { Text("Import") }
                            DropdownMenu(expanded = importMenuOpen, onDismissRequest = { importMenuOpen = false }) {
                                DropdownMenuItem(text = { Text("Telegram JSON") }, onClick = { importMenuOpen = false; importFile(false) })
                                DropdownMenuItem(text = { Text("Browser bookmarks") }, onClick = { importMenuOpen = false; importFile(true) })
                            }
                        }
                        importStatus?.let { Text(it) }
                        App(store, externalRefresh = clipboardRefresh, captureEditorState = mainCapture)
                    }
                }
            }
        }
    } finally { database.close() }
}
