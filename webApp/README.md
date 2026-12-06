# Web layout checks

The capture, storage and export controls wrap on narrow screens so their actions stay reachable. The capture form remains available below them.

After `./kotlin build -m webApp`, run `node webApp/test/browser.mjs --responsive-controls-only` with Chrome available (set `CHROME` to its executable if needed). The check exercises the controls and saves a capture at 320 × 720. Other screen sizes, browsers, touch and screen readers need separate testing.
