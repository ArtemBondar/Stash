# iPhone clipboard capture

In the open iPhone app, **Save clipboard text** reads text only when tapped and saves it to the local Inbox. iOS may ask for paste permission. Empty, denied, or unavailable clipboard text is not saved. There is no continuous clipboard monitoring.

Success and Undo appear only after the local write completes. Undo moves the capture to Trash. If a save cannot be confirmed, the app retains the original text and capture identity in memory for retry, and offers selectable text to copy. The write may already have succeeded; retry uses the same identity. A failed undo likewise retries its original mutation identity. Dismissing the error or terminating the app ends the in-memory retry opportunity.

This is an in-app action for text, not an iOS system shortcut or background clipboard capture. Clipboard content without a text representation is not supported. Undo is available for the most recent clipboard capture during the current app session. Paste-permission behavior and the interaction with other apps still need physical-device verification.

Run `./kotlin test -m iosApp -p iosSimulatorArm64` for the capture-session tests. They cover retained input and stable identities on retry, delayed success and undo, and blank input.

The Share Extension can request undo after it confirms a shared capture. The request is stored in the App Group with the original capture and a stable mutation ID. Opening Stash imports the capture if necessary and commits a Trash mutation before acknowledging the request; retries are idempotent, including after an interruption or a later restore. The extension reports that undo was requested, not that it has completed. Pending commands and staged files are included in the JSON recovery export.
