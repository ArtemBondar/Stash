#!/usr/bin/env python3
"""Verify a share appears in an already-open library on a disposable emulator.

Requires the debug app installed; creates one inbox item and force-stops the app.
Usage: python3 androidApp/test/share_refresh_emulator.py emulator-5554
"""
import re
import subprocess
import sys
import time
import uuid

serial = sys.argv[1]
if not serial.startswith("emulator-"):
    raise SystemExit("Use a disposable emulator, not a physical device")

def adb(*args):
    return subprocess.run(["adb", "-s", serial, *args], check=True, capture_output=True).stdout.decode()

def activity_id():
    state = adb("shell", "dumpsys", "activity", "activities")
    match = re.search(r"Hist\s+#\d+: ActivityRecord\{(\d+)\s+u\d+ org\.example\.stash/\.MainActivity", state)
    if not match:
        raise AssertionError("MainActivity is not running")
    return match.group(1)

def wait_for(text, scroll=False):
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        adb("shell", "uiautomator", "dump", "/sdcard/stash-refresh-test.xml")
        ui = adb("shell", "cat", "/sdcard/stash-refresh-test.xml")
        if text in ui:
            return
        if scroll:
            adb("shell", "input", "swipe", "500", "1900", "500", "600", "300")
    raise AssertionError(f"Timed out waiting for {text!r}")

value = "refresh-" + uuid.uuid4().hex
adb("shell", "am", "force-stop", "org.example.stash")
adb("shell", "am", "start", "-W", "-n", "org.example.stash/.MainActivity")
wait_for("Inbox")
original_activity = activity_id()
adb("shell", "am", "start", "-W", "-n", "org.example.stash/.ShareActivity",
    "-a", "android.intent.action.SEND", "-t", "text/plain", "--es", "android.intent.extra.TEXT", value)
wait_for("Saved to Inbox.")
adb("shell", "input", "keyevent", "BACK")
wait_for(value, scroll=True)
assert activity_id() == original_activity, "The library was recreated instead of resumed"
print("The existing library showed the shared item after resuming.")
