#!/usr/bin/env python3
"""Run against a disposable emulator with the debug APK already installed.

This creates three inbox items and force-stops the app to verify their persistence.
Usage: python3 androidApp/test/share_capture_emulator.py emulator-5554
"""
import pathlib
import sqlite3
import subprocess
import sys
import tempfile
import time
import uuid

serial = sys.argv[1]
if not serial.startswith("emulator-"):
    raise SystemExit("Use a disposable emulator, not a physical device")

def adb(*args):
    return subprocess.run(["adb", "-s", serial, *args], check=True, capture_output=True).stdout

def share(value, expected_activities, single_top=False):
    flags = ["--activity-single-top"] if single_top else []
    adb("shell", "am", "start", "-W", *flags, "-n", "org.example.stash/.ShareActivity",
        "-a", "android.intent.action.SEND", "-t", "text/plain",
        "--es", "android.intent.extra.TEXT", value)
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        if expected_activities > 1:
            activities = adb("shell", "dumpsys", "activity", "activities").decode()
            if sum("Hist  #" in line and "org.example.stash/.ShareActivity" in line for line in activities.splitlines()) < expected_activities:
                continue
        adb("shell", "uiautomator", "dump", "/sdcard/stash-share-test.xml")
        ui = adb("shell", "cat", "/sdcard/stash-share-test.xml").decode()
        if "Saved to Inbox." in ui:
            return
        if "Could not save" in ui:
            raise AssertionError("Share activity reported a save failure")
    raise AssertionError("Share activity did not report success")

values = [f"https://example.com/stash-test-{uuid.uuid4()}" for _ in range(3)]
adb("shell", "am", "force-stop", "org.example.stash")
share(values[0], 1)
share(values[1], 2)
share(values[2], 3, single_top=True)
adb("shell", "am", "force-stop", "org.example.stash")
with tempfile.TemporaryDirectory() as directory:
    db = pathlib.Path(directory) / "stash.db"
    db.write_bytes(adb("exec-out", "run-as", "org.example.stash", "cat", "databases/stash.db"))
    wal = subprocess.run(["adb", "-s", serial, "exec-out", "run-as", "org.example.stash", "cat", "databases/stash.db-wal"], capture_output=True)
    if wal.returncode == 0:
        pathlib.Path(str(db) + "-wal").write_bytes(wal.stdout)
    with sqlite3.connect(db) as connection:
        for value in values:
            rows = connection.execute("SELECT id, kind FROM CaptureRow WHERE text = ?", (value,)).fetchall()
            assert len(rows) == 1 and rows[0][1] == "LINK", f"Expected one saved link for {value}: {rows}"
            count = connection.execute("SELECT COUNT(*) FROM OutboxEntry WHERE itemId = ?", (rows[0][0],)).fetchone()[0]
            assert count == 1, f"Expected one outbox entry for {value}, got {count}"
print("Three consecutive shares survived force-stop with one outbox entry each.")
