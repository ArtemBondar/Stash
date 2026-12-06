# Stash

Stash is an offline-first personal inbox. This first slice saves text or a standalone HTTP(S) link locally, preserving the input exactly. Each save commits the item and a pending synchronization record in one database transaction. Identical deliberate saves are kept; retrying the same capture ID is idempotent. There is no network access or metadata fetch.

The application uses a fixed `local` database partition, not an account. Synchronization, external sharing and the rest of the product specification are not implemented yet. Room with bundled SQLite stores data in the app's local storage; on desktop it is `~/.stash/stash.db`. Deleting application data deletes the local inbox. The iOS simulator app is not a signed device release.

On desktop, **Export JSON** saves the local database recovery snapshot, including archived and trashed items, organization state, and pending offline mutations. Choose a new file name: existing files are never replaced. The snapshot is readable by anyone with the file; keep it private. Export runs locally without network access; restoring Stash backups is not yet implemented.

Desktop **Import → Telegram JSON** previews a single Saved Messages chat exported as JSON by Telegram Desktop. Review the text and skipped-record positions before importing. Exact text duplicates against the current library (including Archive and Trash) and earlier export messages are skipped by default; choose **Import exact duplicates too** to keep them. Duplicate results are a snapshot and can become stale while another window saves. Each item is saved locally with its original message timestamp; if a save fails, retry in the same window to resume without repeating acknowledged saves. After closing or restarting, select the file again and review duplicates before importing. Files are limited to 8 MiB and 2,000 records. Attachments, hidden link destinations, formatting and Telegram message metadata are not imported; messages containing supported attachment or hidden-link markers are skipped and listed in the preview. Full-account exports, other chats and source provenance are not supported. This does not restore Stash JSON backups.

On Android, **Save clipboard text** reads one plain-text clipboard item only when tapped and opens the same save and undo flow. Empty or unsupported clipboard contents are not saved. Android can receive plain text and URLs from another app’s Share menu using **Save to Stash**. The share screen confirms only after the local item and outbox entry are committed; if saving fails, select and copy the text or retry. Retrying after activity recreation uses the same capture ID. After saving, **Undo** moves the item to Trash and records the change locally; you can restore it from Trash. An interrupted undo retries with the same mutation ID after activity recreation. File and image shares are not supported, and a share containing a file is rejected instead of silently dropping it. Each incoming share gets an independent activity so another share cannot reuse an earlier success screen. Android can still terminate the share activity before it saves; share again if no confirmation appears. Capture latency on a physical device has not been measured.

After a quick capture is saved locally, **Undo last capture** moves it to Trash, where it can be restored. The undo control lasts for the current app session and refers to the latest successful quick capture.

Desktop Quick capture shows **Undo capture** after a successful save; undo moves the item to Trash, where it can be restored. Close the confirmation with **Done** or Escape. Starting another quick capture dismisses the previous undo opportunity. The standalone Quick capture window remains open for this confirmation.

Quick capture’s optional duplicate check counts exact matches in Inbox, Archive and Trash and offers a search in each location. Searching may also return partial or case-insensitive matches; the draft remains available to save.

On desktop, **Import → Browser bookmarks** previews a Netscape-format bookmarks HTML export. HTTP and HTTPS links are imported as links; titles, folders and other bookmark metadata are not imported. Unsupported URLs are reported and skipped. Exact duplicates are skipped by default, with an option to include them. The preview is a snapshot; failed imports can be retried in the same window. The file limit is 8 MiB and 2,000 bookmarks. Missing or invalid bookmark dates use the import time. Import runs locally and does not open or fetch links.

The library’s Unfiled view shows active items without a collection, including items with tags. Archived and trashed items remain in their respective views.

In the library, the Sort control cycles through newest, oldest and text A–Z. Text ordering uses the original content without changing it; the selection resets when the app restarts.

On Android, **Export JSON** opens the system save picker for a local database recovery snapshot, including archived and trashed items, organization state, and pending offline mutations. **Export Markdown** uses the same picker and includes saved items, state, collection IDs and active tag IDs. Markdown omits pending mutations and organization names; use JSON for recovery data. The destination may use the network. The file contains readable private content; choose a trusted destination. A failed or interrupted write can leave an incomplete file at the selected destination; choose a new file and retry. Import is not implemented.

On iPhone, **Export JSON** opens the iOS share sheet so you can save a local recovery snapshot or choose a destination. The export contains your saved content, including archived and trashed items, organization state, pending offline mutations, and raw share-extension queue files. **Export Markdown** shares locally stored items with their state, collection IDs and active tag IDs. It excludes pending share-extension files, pending mutations, and organization names; use JSON for recovery data. Treat exports as sensitive: anyone with the file can read your saved content. Creating it requires no network; the selected share destination may use one. Import/restore is not implemented yet. The desktop app also offers JSON backup and Markdown export through a save dialog. Markdown includes local items, state, collection and tag IDs; use JSON for pending mutations and recovery data. Markdown import is not implemented. The web app has its own JSON export. iOS removes its temporary copy after the share sheet finishes; an interrupted app may leave that copy in its private temporary storage until iOS clears it.


The checked-in launchers pin Kotlin Toolchain 0.14.0. First use may download dependencies. Android needs an Android SDK; iOS needs macOS, Xcode and a simulator. From the project root:

```sh
./kotlin run -m desktopApp --no-compose-hot-reload
./kotlin run -m desktopApp --no-compose-hot-reload -- --quick-capture
./kotlin run -m androidApp
./kotlin run -m iosApp -p iosSimulatorArm64
```

On Windows use `kotlin.bat` for supported targets. Run the available checks with:

```sh
./kotlin test -p jvm
./kotlin test -p iosSimulatorArm64
./kotlin build -p android
./kotlin build -p iosSimulatorArm64
```

See [PRODUCT_SPEC.md](PRODUCT_SPEC.md) for the intended product and [docs/architecture.md](docs/architecture.md) for architectural decisions and limitations.

Use **Add to favorites** or **Remove from favorites** on an item, and select **Favorites** to see saved favorites. Changes are committed locally before the list updates and work offline. Favorite changes are queued locally for a future sync implementation; they do not currently synchronize between devices.

Inbox sorting defaults to newest first; use the sort button to switch to oldest first for the current session. Ties use the capture ID for a consistent order.

Saved standalone HTTP and HTTPS links have an **Open link** action that hands the original URL to your device’s browser. Opening a link can require a network connection; mixed text and notes remain unchanged. On the web, a browser may block the new tab; allow pop-ups for Stash if needed.

Inbox search runs entirely offline over original text, including URLs. It uses case-insensitive literal substring matching; `%` and `_` have no special meaning. It does not normalize accents or rank results. The current implementation loads the local inbox and filters it in Kotlin, which is simple but will need a scalable index for large inboxes.

Use **Check for duplicates** in quick capture to look for an exact, case-sensitive match in local items. The result is advisory and reflects the items at the time of the check; you can still save another copy. This check is also available in the desktop Quick capture window, including when opened from the tray or global shortcut. It shows the number of matches in Inbox, Archive and Trash. Checking is optional and works offline.

In narrow windows, quick capture and Inbox share one scrolling view. Wider windows show quick capture, Inbox, and item details side by side. Select an Inbox row to read or copy its full original text. Use **Save to Inbox** or press **Ctrl+Enter** (**Command+Enter** on macOS) in the capture editor. Enter on its own can add a line to a note.

Use **Open Quick capture** in the desktop main window to open the independent capture window, including when the system tray or a global shortcut is unavailable. Reopening it returns to any current draft or in-progress save. When supported, Stash also adds a system tray or menu bar icon. Choose **Quick capture** to open the capture window from another application, or **Open Stash** to return to the Inbox. Closing the main window keeps Stash running in the tray; choose **Quit** from the tray menu to exit. Stash asks for confirmation before quitting if capture text has not been saved. If the system tray is unavailable, closing the main window exits, with the same confirmation if needed. Availability depends on the desktop environment.

The standalone desktop window opens with the editor focused. Paste or type a link or note, use **Shift+Enter** for a new line, and press **Enter** to save locally and close. **Escape** cancels. If a save fails, the window keeps the draft available to retry.

## Web quick capture

Build with `./kotlin build -m webApp`, then serve `build/tasks/_webApp_buildWasmJsAppWasmJsDebug` over HTTPS or localhost (for example, `python3 -m http.server --directory build/tasks/_webApp_buildWasmJsAppWasmJsDebug 8000`). Open the served page while online once and allow its service worker to finish installing before relying on offline reopening. Supported browsers can also install Stash from their browser menu as a standalone app. Installation and offline launch require HTTPS (or localhost); availability and install steps depend on the browser. The installed app uses the same local browser storage and does not enable sync. The page saves captures and outbox entries in one IndexedDB transaction and supports the same Inbox search and keyboard shortcut as the native UI.

Use **Save clipboard text** for an explicit one-time clipboard capture. The browser may require permission and a secure context; if access is denied, paste into the capture editor instead. A failed save retains the text for copying or retrying without rereading the clipboard. After a successful local save, **Undo clipboard capture** moves the item to Trash. Clipboard contents are never monitored in the background. Retry text and undo are available only while the page remains open.

Browser data belongs to that origin and can be deleted, evicted or unavailable in private browsing. Capture requests strict IndexedDB transaction durability and refuses to save if the browser cannot report support; strict is a browser durability hint, not a backup or a guarantee against hardware failure. **Protect storage** requests persistent storage and reports the browser's decision. **Check storage** reports the current persistence status and the browser's approximate usage and quota for this origin, when available; this estimate can include other data for the origin and is not a guarantee of free space. Use **Export** to download a JSON backup. Import and sync are not implemented. A failed save leaves the draft available to copy or retry. The service worker caches the app shell; hosting changes must update its cache version and asset list together.

After building, `node webApp/test/browser.mjs` runs a headless Chrome integration check. Set `CHROME` to the Chrome executable on other systems. This check covers a UI save, atomic rollback and retry, offline capture, query-string navigation, and browser restart with the server stopped. `node webApp/test/offline-status.mjs` checks service worker activation and installation failure reporting; `node webApp/test/service-worker.mjs` checks navigation routing. Firefox, Safari, private browsing, quota exhaustion, cross-tab concurrency, interruption during commit, and production deployment remain unverified.

## Pull requests and release candidates

GitHub Actions selects checks based on changed paths when a pull request opens, reopens, or receives new commits. Shared code, build configuration, workflow changes, and unknown paths run every check; documentation-only changes skip platform jobs. The **CI result** check summarizes the selected jobs and should be required in branch protection. Release candidates always run all checks.

Once the release workflow reaches `main`, use **Actions → Release → Run workflow**, select `main`, and enter a new version such as `v0.1.0`. The workflow reruns the checks and creates a draft GitHub release for that commit with the Android debug APK and the iOS simulator app archive. Release maintainers can review the draft and publish it manually. Signed device builds, desktop installers, web deployment, and app store uploads require future packaging work.

The headless iPhone export and keyboard smoke test uses an already booted simulator. It installs the debug app without erasing existing simulator data, opens and dismisses the JSON and Markdown share sheets, and enters an unsaved draft (it does not save or export test data to a destination):

```sh
./kotlin build -m iosApp -p iosSimulatorArm64
xcrun simctl install booted build/tasks/_iosApp_buildIosAppIosSimulatorArm64Debug/bin/Debug-iphonesimulator/Stash.app
xcodebuild test -project iosApp/UITests/ExportUITests.xcodeproj -scheme ExportUITests \
  -destination 'platform=iOS Simulator,id=SIMULATOR_UDID' \
  -derivedDataPath /tmp/stash-export-ui-derived CODE_SIGN_IDENTITY=-
```

Replace `SIMULATOR_UDID` with the booted iPhone's identifier from `xcrun simctl list devices booted`. The test checks the system sharing service's accessibility hierarchy and may need updating for a future iOS release. It does not verify the destination or exported file contents; recovery serialization and storage snapshots have separate automated tests.

On desktop, **Save clipboard text** reads the clipboard only when selected and saves supported text to the local Inbox. After saving, **Undo clipboard capture** moves it to Trash. If saving fails, retry uses the original text even if the clipboard changes. The tray or menu bar also offers **Save clipboard text**, with a small window for the result, retry and undo. On macOS, **Configure quick capture shortcut** and **Configure clipboard capture shortcut** let you opt into separate global shortcuts using a function, letter or number key with Command, Option and/or Control; Shift is optional. Neither shortcut is enabled by default. The clipboard shortcut uses the same result, retry and undo window as the tray action, and preserves a failed capture for retry. Stash saves each selection locally and reports registration conflicts or errors; choose **Disable** to remove it. Keys identify physical positions: letter and number labels use the US keyboard layout and may differ on other layouts. Some keyboards require Fn for function keys. macOS may reserve shortcuts that cannot be detected reliably. The global shortcut is not available on Windows or Linux; the tray and standalone capture remain available there.
