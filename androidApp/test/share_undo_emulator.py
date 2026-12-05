#!/usr/bin/env python3
"""Verify share undo on a disposable emulator with the debug APK installed."""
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

def wait_for(label):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        adb('shell', 'uiautomator', 'dump', '/sdcard/stash-undo-test.xml')
        root = ET.fromstring(adb('shell', 'cat', '/sdcard/stash-undo-test.xml'))
        for node in root.iter('node'):
            if node.get('text') == label:
                return node
    raise AssertionError(f'Missing UI: {label}')

value = f'https://example.com/undo-test-{uuid.uuid4()}'
adb('shell', 'am', 'force-stop', 'org.example.stash')
adb('shell', 'am', 'start', '-W', '-n', 'org.example.stash/.ShareActivity',
    '-a', 'android.intent.action.SEND', '-t', 'text/plain', '--es', 'android.intent.extra.TEXT', value)
wait_for('Saved to Inbox.')
button = wait_for('Undo')
x1, y1, x2, y2 = map(int, re.findall(r'\d+', button.get('bounds')))
adb('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))
wait_for('Moved to Trash. You can restore it there.')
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
print('Share undo survived force-stop with one capture and one trash mutation.')
