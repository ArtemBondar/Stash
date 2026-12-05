#!/usr/bin/env python3
"""Test explicit clipboard capture and undo on a disposable Android emulator."""
import pathlib
import re
import sqlite3
import subprocess
import sys
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET

serial = sys.argv[1]
if not serial.startswith('emulator-'):
    raise SystemExit('Use a disposable emulator, not a physical device')

def adb(*args):
    return subprocess.run(['adb', '-s', serial, *args], check=True, capture_output=True).stdout

def node_for(predicate):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        adb('shell', 'uiautomator', 'dump', '/sdcard/stash-clipboard-test.xml')
        root = ET.fromstring(adb('shell', 'cat', '/sdcard/stash-clipboard-test.xml'))
        node = next((node for node in root.iter('node') if predicate(node)), None)
        if node is not None:
            return node
    raise AssertionError('Expected control did not appear')

def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
    adb('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))

def text(label):
    return node_for(lambda node: node.get('text') == label)

value = 'clipboard-' + uuid.uuid4().hex
adb('shell', 'am', 'force-stop', 'org.example.stash')
adb('shell', 'am', 'start', '-W', '-n', 'org.example.stash/.MainActivity')
tap(node_for(lambda node: node.get('class') == 'android.widget.EditText'))
adb('shell', 'input', 'text', value)
adb('shell', 'input', 'keycombination', 'KEYCODE_CTRL_LEFT', 'KEYCODE_A')
adb('shell', 'input', 'keycombination', 'KEYCODE_CTRL_LEFT', 'KEYCODE_C')
adb('shell', 'input', 'keyevent', 'BACK')
# Copying alone must not trigger a capture.
with tempfile.TemporaryDirectory() as directory:
    db = pathlib.Path(directory) / 'stash.db'
    db.write_bytes(adb('exec-out', 'run-as', 'org.example.stash', 'cat', 'databases/stash.db'))
    wal = subprocess.run(['adb', '-s', serial, 'exec-out', 'run-as', 'org.example.stash', 'cat', 'databases/stash.db-wal'], capture_output=True)
    if wal.returncode == 0:
        pathlib.Path(str(db) + '-wal').write_bytes(wal.stdout)
    with sqlite3.connect(db) as connection:
        assert connection.execute('SELECT COUNT(*) FROM CaptureRow WHERE text = ?', (value,)).fetchone()[0] == 0
tap(text('Save clipboard text'))
text('Saved to Inbox.')
tap(text('Undo'))
text('Moved to Trash. You can restore it there.')
adb('shell', 'am', 'force-stop', 'org.example.stash')
with tempfile.TemporaryDirectory() as directory:
    db = pathlib.Path(directory) / 'stash.db'
    db.write_bytes(adb('exec-out', 'run-as', 'org.example.stash', 'cat', 'databases/stash.db'))
    wal = subprocess.run(['adb', '-s', serial, 'exec-out', 'run-as', 'org.example.stash', 'cat', 'databases/stash.db-wal'], capture_output=True)
    if wal.returncode == 0:
        pathlib.Path(str(db) + '-wal').write_bytes(wal.stdout)
    with sqlite3.connect(db) as connection:
        rows = connection.execute('SELECT id FROM CaptureRow WHERE text = ?', (value,)).fetchall()
        assert len(rows) == 1, rows
        item_id = rows[0][0]
        assert connection.execute('SELECT trashed FROM TrashedRow WHERE itemId = ?', (item_id,)).fetchall() == [(1,)]
        assert connection.execute('SELECT trashed FROM TrashedMutation WHERE itemId = ?', (item_id,)).fetchall() == [(1,)]
        assert connection.execute('SELECT COUNT(*) FROM OutboxEntry WHERE itemId = ?', (item_id,)).fetchone()[0] == 1
print('Clipboard capture and undo survived force-stop with one outbox entry and one trash mutation.')
