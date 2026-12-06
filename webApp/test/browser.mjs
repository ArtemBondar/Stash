// Integration check against a built web bundle in a fresh Chrome profile.
import { spawn } from 'node:child_process';
import { mkdtemp, readFile, rm, unlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import http from 'node:http';
import assert from 'node:assert/strict';

const openLinkOnly = process.argv.includes('--open-link-only');
const dir = path.resolve('build/tasks/_webApp_buildWasmJsAppWasmJsDebug');
const profile = await mkdtemp(path.join(tmpdir(), 'stash-web-test-'));
const types = {'.html':'text/html', '.js':'text/javascript', '.mjs':'text/javascript', '.wasm':'application/wasm', '.css':'text/css', '.webmanifest':'application/manifest+json', '.png':'image/png'};
const server = http.createServer(async (req, res) => {
  if (req.url === '/seed') { res.setHeader('Content-Type', 'text/html'); res.end('<!doctype html><title>Seed</title>'); return; }
  try { const file = path.join(dir, decodeURIComponent(new URL(req.url, 'http://localhost').pathname === '/' ? '/index.html' : new URL(req.url, 'http://localhost').pathname));
    res.setHeader('Content-Type', types[path.extname(file)] || 'application/octet-stream'); res.end(await readFile(file));
  } catch { res.statusCode = 404; res.end(); }
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
const url = `http://127.0.0.1:${server.address().port}/`;
function startChrome(initialUrl = url) {
  const child = spawn(process.env.CHROME || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', ['--headless=new', '--use-angle=swiftshader', '--remote-debugging-port=0', `--user-data-dir=${profile}`, initialUrl], {stdio:'ignore'});
  const state = {child, error: null, exited: false};
  state.closed = new Promise(resolve => {
    child.on('error', error => { state.error = error; });
    child.on('close', (code, signal) => { state.exited = true; state.exitReason = state.error?.message || `exit ${code ?? signal}`; resolve(); });
  });
  return state;
}
let chrome = startChrome(`${url}seed`);
async function stopChrome() { if (!chrome.exited) chrome.child.kill(); await chrome.closed; }
async function until(fn, label) {
  const deadline = Date.now() + 30000;
  while (Date.now() < deadline) {
    if (chrome.exited || chrome.error) throw new Error(`Chrome stopped during ${label}: ${chrome.error?.message || chrome.exitReason}`);
    try { const value = await fn(); if (value) return value; } catch {}
    await new Promise(r => setTimeout(r, 100));
  }
  throw new Error(`Timed out: ${label}`);
}
let socket;
try {
  const port = await until(async () => (await readFile(path.join(profile, 'DevToolsActivePort'),'utf8')).split('\n')[0], 'Chrome startup');
  const target = await until(async () => (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(t => t.type === 'page' && t.url.startsWith(url)), 'page');
  socket = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { socket.onopen = resolve; socket.onerror = reject; });
  let next = 0; const pending = new Map();
  socket.onmessage = ({data}) => { const msg = JSON.parse(data); if (msg.method === 'Runtime.exceptionThrown') console.error('BROWSER ERROR', JSON.stringify(msg.params.exceptionDetails)); if (msg.id && pending.has(msg.id)) { const [resolve,reject] = pending.get(msg.id); pending.delete(msg.id); msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result); } };
  function send(method, params = {}) { return new Promise((resolve,reject) => { const id = ++next; pending.set(id,[resolve,reject]); socket.send(JSON.stringify({id,method,params})); }); }
  async function evaluate(expression) { const result = await send('Runtime.evaluate', {expression, awaitPromise:true, returnByValue:true}); if (result.exceptionDetails) throw new Error(result.exceptionDetails.text); return result.result.value; }
  await send('Runtime.enable'); await send('Log.enable');
  await until(() => evaluate("location.pathname === '/seed' && document.readyState === 'complete'"), 'seed page');
  await evaluate(`new Promise((resolve, reject) => { const request = indexedDB.open('stash', 1); request.onupgradeneeded = () => { const db = request.result; const items = db.createObjectStore('items', {keyPath:'id'}); const outbox = db.createObjectStore('outbox', {keyPath:'id'}); items.add({id:'legacy', text:'legacy item', kind:'NOTE', createdAt:1, profile:'local'}); if (${process.argv.includes('--sort-only')}) { items.add({id:'alpha', text:'alpha item', kind:'NOTE', createdAt:2, profile:'local'}); items.add({id:'zulu', text:'zulu item', kind:'NOTE', createdAt:3, profile:'local'}); } outbox.add({id:'legacy', itemId:'legacy', profile:'local'}); }; request.onsuccess = () => { request.result.close(); resolve(true); }; request.onerror = () => reject(request.error); })`);
  await send('Emulation.setDeviceMetricsOverride', process.argv.includes('--responsive-controls-only') ? {width:320, height:720, deviceScaleFactor:1, mobile:true} : {width:1000, height:1400, deviceScaleFactor:1, mobile:false}); await send('Page.navigate', {url}); await until(() => evaluate("!!document.body.querySelector('div')"), 'Compose root');
  await send('Accessibility.enable');
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Save to Inbox'), 'capture control');
  assert.equal(await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items', 'outbox', 'favoriteMutations']); const item = tx.objectStore('items').get('legacy'); const outbox = tx.objectStore('outbox').get('legacy'); tx.oncomplete = () => resolve(db.version === 11 && item.result.text === 'legacy item' && outbox.result.id === 'legacy'); tx.onabort = reject; }); })()`), true);
  assert.equal(await evaluate(`(async () => { await stashSetReadLater('legacy', true, 'later-1'); await stashSetReadLater('legacy', true, 'later-1'); const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items', 'readLaterMutations']); const item = tx.objectStore('items').get('legacy'); const mutations = tx.objectStore('readLaterMutations').getAll(); tx.oncomplete = () => resolve(item.result.readLater && mutations.result.length === 1); tx.onabort = reject; }); })()`), true);
  await evaluate(`stashSetReadLater('legacy', false, 'later-2')`);
  await until(() => evaluate("navigator.serviceWorker.getRegistration().then(r => !!r && !!r.active)"), 'service worker activation');
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Offline app ready.'), 'offline status');
  async function clickControl(predicate) {
    const node = (await send('Accessibility.getFullAXTree')).nodes.find(predicate);
    assert.ok(node, 'Expected accessible control');
    await send('DOM.scrollIntoViewIfNeeded', {backendNodeId: node.backendDOMNodeId});
    const {model} = await send('DOM.getBoxModel', {backendNodeId: node.backendDOMNodeId});
    const [left, top, right, , , bottom] = model.border;
    const x = (left + right) / 2, y = (top + bottom) / 2;
    await send('Input.dispatchMouseEvent', {type:'mousePressed', x, y, button:'left', clickCount:1});
    await send('Input.dispatchMouseEvent', {type:'mouseReleased', x, y, button:'left', clickCount:1});
  }
  if (process.argv.includes('--responsive-controls-only')) {
    for (const name of ['Save clipboard text', 'Protect storage', 'Check storage', 'Export JSON', 'Export Markdown']) {
      const node = await until(async () => (await send('Accessibility.getFullAXTree')).nodes.find(n => n.role?.value === 'button' && n.name?.value === name), `control ${name}`);
      const {model} = await send('DOM.getBoxModel', {backendNodeId:node.backendDOMNodeId});
      const xs = [model.border[0], model.border[2], model.border[4], model.border[6]];
      assert.ok(Math.min(...xs) >= 0 && Math.max(...xs) <= 320 && Math.max(...xs) - Math.min(...xs) >= 48, `${name} is clipped: ${xs}`);
    }
    await clickControl(n => n.name?.value === 'Check storage' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value?.includes('Persistent storage:')), 'storage check response');
    await clickControl(n => n.role?.value === 'textbox' && n.name?.value === 'Link or text');
    await send('Input.insertText', {text:'Narrow screen capture'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Narrow screen capture'), 'narrow screen draft');
    await clickControl(n => n.name?.value === 'Save to Inbox' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Undo last capture'), 'narrow screen capture saved');
    console.log('PASS: web capture and backup controls fit and work on a narrow viewport');
  } else if (process.argv.includes('--storage-health-only')) {
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await evaluate(`Object.defineProperty(navigator, 'storage', {configurable:true, value:{persisted:async () => false, estimate:async () => ({usage:1048576, quota:10485760})}})`);
    await clickControl(n => n.name?.value === 'Check storage' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value?.includes('Persistent storage: not granted. Storage estimate: 1.0 MiB used of approximately 10.0 MiB')), 'storage health');
    await evaluate(`Object.defineProperty(navigator, 'storage', {configurable:true, value:{persisted:async () => true, estimate:async () => {throw new Error('unavailable')}}})`);
    await clickControl(n => n.name?.value === 'Check storage' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value?.includes('Persistent storage: granted. Storage estimate: unavailable')), 'partial storage health');
    console.log('PASS: storage health is available offline and reports partial browser support');
  } else if (process.argv.includes('--installable-only')) {
    const manifest = await send('Page.getAppManifest');
    assert.equal(manifest.errors.length, 0, JSON.stringify(manifest.errors));
    assert.equal(JSON.parse(manifest.data).display, 'standalone');
    await send('Page.navigate', {url});
    await until(() => evaluate('!!navigator.serviceWorker.controller'), 'service worker control');
    const installability = await send('Page.getInstallabilityErrors');
    assert.deepEqual(installability.installabilityErrors, []);
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    for (const resource of ['manifest.webmanifest', 'icon-192.png', 'icon-512.png']) {
      assert.equal(await evaluate(`fetch('${resource}').then(response => response.ok)`), true, resource);
    }
    await send('Page.navigate', {url});
    await until(() => evaluate("typeof stashItems === 'function' && !!document.body.querySelector('div')"), 'offline installed start URL');
    console.log('PASS: browser recognizes the manifest and cached install assets support offline launch');
  } else if (process.argv.includes('--clipboard-only')) {
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await evaluate(`Object.defineProperty(navigator, 'clipboard', { configurable:true, value:{readText: async () => { throw new Error('denied'); }} });`);
    await clickControl(n => n.name?.value === 'Save clipboard text' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Clipboard text is empty or unavailable. Copy text and try again.'), 'clipboard denial');
    assert.ok(!(await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Undo clipboard capture'));
    await evaluate(`globalThis.clipboardReads = 0; Object.defineProperty(navigator, 'clipboard', { configurable:true, value:{readText: async () => { clipboardReads++; return 'Clipboard note'; }} }); globalThis.realCapture = stashCapture; globalThis.failClipboardSave = true; globalThis.stashCapture = async (...args) => { if (failClipboardSave) { failClipboardSave = false; throw new Error('unavailable'); } return realCapture(...args); };`);
    await clickControl(n => n.name?.value === 'Save clipboard text' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Retry clipboard save'), 'clipboard failure');
    assert.equal(await evaluate('clipboardReads'), 1);
    assert.ok((await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Clipboard note'));
    await clickControl(n => n.name?.value === 'Retry clipboard save');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Undo clipboard capture'), 'clipboard save');
    assert.equal(await evaluate('clipboardReads'), 1);
    await clickControl(n => n.name?.value === 'Undo clipboard capture');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Moved to Trash. You can restore it there.'), 'clipboard undo');
    assert.equal(await evaluate(`(async () => { const db = await openDatabase(); return new Promise((resolve, reject) => { const tx = db.transaction(['items', 'outbox']); const items = tx.objectStore('items').getAll(); const outbox = tx.objectStore('outbox').getAll(); tx.oncomplete = () => { const item = items.result.find(i => i.text === 'Clipboard note'); resolve(!!item?.trashed && outbox.result.filter(o => o.itemId === item.id).length === 1); }; tx.onabort = reject; }); })()`), true);
    console.log('PASS: explicit clipboard capture retains failed text, retries and offers undo');
  } else if (process.argv.includes('--undo-only')) {
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await clickControl(n => n.role?.value === 'textbox' && n.name?.value === 'Link or text');
    await send('Input.insertText', {text:'Undo this capture'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Undo this capture'), 'undo draft');
    await clickControl(n => n.name?.value === 'Save to Inbox' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Undo last capture'), 'durable save and undo control');
    await evaluate(`globalThis.realSetTrashed = stashSetTrashed; globalThis.failUndoOnce = true; globalThis.stashSetTrashed = async (...args) => { await realSetTrashed(...args); if (failUndoOnce) { failUndoOnce = false; throw new Error('uncertain result'); } };`);
    await clickControl(n => n.name?.value === 'Undo last capture');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Could not move capture to Trash. Please try again.'), 'uncertain undo result');
    await clickControl(n => n.name?.value === 'Undo last capture');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Capture moved to Trash. You can restore it there.'), 'undo retry');
    assert.equal(await evaluate(`(async () => { const db = await openDatabase(); return new Promise((resolve, reject) => { const tx = db.transaction(['items', 'trashedMutations']); const items = tx.objectStore('items').getAll(); const mutations = tx.objectStore('trashedMutations').getAll(); tx.oncomplete = () => { const item = items.result.find(i => i.text === 'Undo this capture'); resolve(!!item?.trashed && mutations.result.filter(m => m.itemId === item.id).length === 1); }; tx.onabort = reject; }); })()`), true);
    await clickControl(n => n.name?.value === 'Trash' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Undo this capture'), 'undo item in trash');
    await clickControl(n => n.name?.value === 'Undo this capture' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Restore from Trash'), 'restore action');
    await clickControl(n => n.name?.value === 'Restore from Trash');
    await until(() => evaluate(`(async () => { const db = await openDatabase(); return new Promise((resolve, reject) => { const tx = db.transaction('items'); const items = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(items.result.some(i => i.text === 'Undo this capture' && !i.trashed)); tx.onabort = reject; }); })()`), 'restored item');
    console.log('PASS: offline undo retries safely and remains restorable');
  } else if (process.argv.includes('--unfiled-only')) {
    await evaluate(`(async () => { await stashCreateCollection('reading', 'Reading'); await stashSetCollection('legacy', 'reading', 'filed'); })()`);
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Collection: Reading'), 'offline filed item');
    await clickControl(n => n.name?.value === 'Unfiled' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'No items in Unfiled.'), 'filed item excluded');
    await clickControl(n => n.name?.value === 'Inbox' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'filed item remains in inbox');
    console.log('PASS: unfiled excludes filed items offline');
  } else if (process.argv.includes('--sort-only')) {
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'zulu item'), 'seeded items');
    await clickControl(n => n.name?.value === 'Sort: Newest first');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Sort: Oldest first'), 'oldest sort');
    await clickControl(n => n.name?.value === 'Sort: Oldest first');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Sort: Text A–Z'), 'alphabetical sort');
    const nodes = (await send('Accessibility.getFullAXTree')).nodes;
    const positions = [];
    for (const name of ['alpha item', 'legacy item', 'zulu item']) {
      const node = nodes.find(n => n.name?.value === name);
      assert.ok(node, `Missing ${name}`);
      const {model} = await send('DOM.getBoxModel', {backendNodeId: node.backendDOMNodeId});
      positions.push(model.border[1]);
    }
    assert.ok(positions[0] < positions[1] && positions[1] < positions[2], `Unexpected alphabetical positions: ${positions}`);
    await clickControl(n => n.name?.value === 'Sort: Text A–Z');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Sort: Newest first'), 'sort cycle');
  } else if (process.argv.includes('--tags-only')) {
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'migrated item');
    await clickControl(n => n.role?.value === 'textbox' && n.name?.value === 'Tag name');
    await send('Input.insertText', {text:'Ideas'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Ideas'), 'tag name draft');
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Create tag');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Add tag: Ideas'), 'tag creation');
    await clickControl(n => n.name?.value === 'Add tag: Ideas');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Ideas'), 'tag assignment');
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Ideas'), 'offline tag assignment after reload');
    await clickControl(n => n.name?.value === 'Ideas' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'tag filter');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Rename Ideas'), 'tag rename action');
    await clickControl(n => n.name?.value === 'Rename Ideas');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'New tag name'), 'tag rename editor');
    await clickControl(n => n.name?.value === 'New tag name' && n.role?.value === 'textbox');
    await send('Input.dispatchKeyEvent', {type:'keyDown', key:'End', code:'End'});
    await send('Input.dispatchKeyEvent', {type:'keyUp', key:'End', code:'End'});
    for (let i = 0; i < 'Ideas'.length; i++) {
      await send('Input.dispatchKeyEvent', {type:'keyDown', key:'Backspace', code:'Backspace'});
      await send('Input.dispatchKeyEvent', {type:'keyUp', key:'Backspace', code:'Backspace'});
    }
    await send('Input.insertText', {text:'Work'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Work'), 'tag rename draft');
    await clickControl(n => n.name?.value === 'Save tag name');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Work'), 'renamed tag membership');
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Work'), 'offline rename after reload');
    await clickControl(n => n.name?.value === 'Work' && n.role?.value === 'button');
    await clickControl(n => n.name?.value === 'Remove tag: Work');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'No items in Work.'), 'tag removal');
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Add tag: Work'), 'offline removal after reload');
    assert.equal(await evaluate(`(async () => { let exported; URL.createObjectURL = blob => { exported = blob; return 'blob:test'; }; URL.revokeObjectURL = () => {}; HTMLAnchorElement.prototype.click = () => {}; await stashExport(); const data = JSON.parse(await exported.text()); return data.version === 11 && data.tags.length === 1 && data.tagMutations.length === 2 && data.tagRenames.length === 1; })()`), true);
    const tagId = await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('tags'); const all = tx.objectStore('tags').getAll(); tx.oncomplete = () => resolve(all.result[0].id); tx.onabort = reject; }); })()`);
    await evaluate(`stashRenameTag(${JSON.stringify(tagId)}, 'Work', 'rename-replay')`);
    await evaluate(`stashRenameTag(${JSON.stringify(tagId)}, 'Work', 'rename-replay')`);
    assert.equal(await evaluate(`stashRenameTag(${JSON.stringify(tagId)}, 'Other', 'rename-replay').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashRenameTag('missing', 'Other', 'missing-rename').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashRenameTag(${JSON.stringify(tagId)}, '  ', 'blank-rename').then(() => false, () => true)`), true);
    await evaluate(`stashSetTag('legacy', ${JSON.stringify(tagId)}, false, 'replay')`);
    await evaluate(`stashSetTag('legacy', ${JSON.stringify(tagId)}, false, 'replay')`);
    assert.equal(await evaluate(`stashSetTag('legacy', ${JSON.stringify(tagId)}, true, 'replay').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashSetTag('legacy', 'missing', true, 'invalid').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashCreateTag('blank', '  ').then(() => false, () => true)`), true);
    await evaluate(`stashCreateTag('kept-tag', 'Kept')`);
    await evaluate(`stashSetTag('legacy', 'kept-tag', true, 'kept-assignment')`);
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Kept'), 'second membership');
    await clickControl(n => n.name?.value === 'Add tag: Work');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Work'), 'restore membership');
    await clickControl(n => n.name?.value === 'Work' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Delete Work'), 'delete action');
    await clickControl(n => n.name?.value === 'Delete Work');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Delete tag'), 'delete confirmation');
    await clickControl(n => n.name?.value === 'Delete tag' && n.role?.value === 'button');
    await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('tagDeletions'), all = tx.objectStore('tagDeletions').getAll(); tx.oncomplete = () => resolve(all.result.length === 1); tx.onabort = reject; }); })()`), 'deletion transaction');
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove tag: Kept'), 'offline deletion after reload');
    assert.equal(await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items','tagDeletions']); const item = tx.objectStore('items').get('legacy'), all = tx.objectStore('tagDeletions').getAll(); tx.oncomplete = () => resolve(item.result.text === 'legacy item' && all.result.length === 1); tx.onabort = reject; }); })()`), true);
    const deletionId = await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('tagDeletions'), all = tx.objectStore('tagDeletions').getAll(); tx.oncomplete = () => resolve(all.result[0].id); tx.onabort = reject; }); })()`);
    await evaluate(`stashDeleteTag(${JSON.stringify(tagId)}, ${JSON.stringify(deletionId)})`);
    assert.equal(await evaluate(`stashDeleteTag(${JSON.stringify(tagId)}, 'another-delete').then(() => false, () => true)`), true);
    await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('tags', 'readwrite'); tx.objectStore('tags').add({id:'foreign-tag', name:'Foreign', profile:'other'}); tx.oncomplete = resolve; tx.onabort = reject; }); })()`);
    assert.equal(await evaluate(`stashDeleteTag('foreign-tag', 'foreign-delete').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashDeleteTag('foreign-tag', ${JSON.stringify(deletionId)}).then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashRenameTag(${JSON.stringify(tagId)}, 'No', 'after-delete').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashSetTag('legacy', ${JSON.stringify(tagId)}, true, 'after-delete').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`(async () => { let exported; URL.createObjectURL = blob => { exported = blob; return 'blob:test'; }; await stashExport(); const data = JSON.parse(await exported.text()); return data.tagDeletions.length === 1; })()`), true);
    console.log('PASS: offline tags persist creation, assignment, rename, deletion and export');
    process.exitCode = 0;
  } else if (process.argv.includes('--collections-only')) {
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'migrated item');
    await clickControl(n => n.role?.value === 'textbox' && n.name?.value === 'Collection name');
    await send('Input.insertText', {text:'Reading'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Reading'), 'collection name draft');
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Create collection');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Reading'), 'collection navigation');
    await clickControl(n => n.name?.value === 'Reading' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Rename Reading' && n.role?.value === 'button'), 'rename action');
    await clickControl(n => n.name?.value === 'Rename Reading' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'New collection name' && n.role?.value === 'textbox'), 'rename dialog');
    await clickControl(n => n.name?.value === 'New collection name' && n.role?.value === 'textbox');
    await send('Input.dispatchKeyEvent', {type:'keyDown', key:'End', code:'End'});
    await send('Input.dispatchKeyEvent', {type:'keyUp', key:'End', code:'End'});
    for (let i = 0; i < 'Reading'.length; i++) {
      await send('Input.dispatchKeyEvent', {type:'keyDown', key:'Backspace', code:'Backspace'});
      await send('Input.dispatchKeyEvent', {type:'keyUp', key:'Backspace', code:'Backspace'});
    }
    await send('Input.insertText', {text:'Books'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'New collection name' && n.value?.value === 'Books'), 'rename draft');
    await clickControl(n => n.name?.value === 'Save name' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Books' && n.role?.value === 'button'), 'renamed collection');
    await clickControl(n => n.name?.value === 'Inbox' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Add to collection'), 'assignment control');
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Add to collection');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Books' && n.role?.value === 'button') && !(await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Add to collection'), 'collection menu');
    await clickControl(n => n.name?.value === 'Books' && n.role?.value === 'button');
    await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items','collections','collectionMutations']); const item = tx.objectStore('items').get('legacy'), collections = tx.objectStore('collections').getAll(), mutations = tx.objectStore('collectionMutations').getAll(); tx.oncomplete = () => resolve(collections.result.length === 1 && item.result.collectionId === collections.result[0].id && mutations.result.length === 1); tx.onabort = reject; }); })()`), 'collection assignment');
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Collection: Books' && n.role?.value === 'button'), 'offline assignment after reload');
    await clickControl(n => n.name?.value === 'Books' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'collection items');
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Collection: Books');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Remove from collection' && n.role?.value === 'button'), 'removal menu');
    await clickControl(n => n.name?.value === 'Remove from collection' && n.role?.value === 'button');
    await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const item = tx.objectStore('items').get('legacy'); tx.oncomplete = () => resolve(item.result.collectionId === null); tx.onabort = reject; }); })()`), 'collection removal');
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Add to collection' && n.role?.value === 'button'), 'offline removal after reload');
    await clickControl(n => n.name?.value === 'Books' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'No items in Books.'), 'removed from collection view');
    const collectionId = await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('collections'); const all = tx.objectStore('collections').getAll(); tx.oncomplete = () => resolve(all.result[0].id); tx.onabort = reject; }); })()`);
    const renameId = await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('collectionRenames'); const all = tx.objectStore('collectionRenames').getAll(); tx.oncomplete = () => resolve(all.result[0].id); tx.onabort = reject; }); })()`);
    await evaluate(`stashRenameCollection(${JSON.stringify(collectionId)}, 'Books', ${JSON.stringify(renameId)})`);
    assert.equal(await evaluate(`stashRenameCollection(${JSON.stringify(collectionId)}, 'Other', ${JSON.stringify(renameId)}).then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashRenameCollection(${JSON.stringify(collectionId)}, '  ', 'blank').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`(async () => { let exported; URL.createObjectURL = blob => { exported = blob; return 'blob:test'; }; URL.revokeObjectURL = () => {}; HTMLAnchorElement.prototype.click = () => {}; await stashExport(); const data = JSON.parse(await exported.text()); return data.version === 11 && data.collectionRenames.length === 1 && data.collectionRenames[0].name === 'Books'; })()`), true);
    await evaluate(`stashSetCollection('legacy', ${JSON.stringify(collectionId)}, 'before-deletion')`);
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Collection: Books'), 'assigned before deletion');
    await clickControl(n => n.name?.value === 'Books' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Delete Books' && n.role?.value === 'button'), 'delete action');
    await clickControl(n => n.name?.value === 'Delete Books' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Delete collection' && n.role?.value === 'button'), 'delete confirmation');
    await clickControl(n => n.name?.value === 'Delete collection' && n.role?.value === 'button');
    await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items','collectionDeletions']); const item = tx.objectStore('items').get('legacy'), changes = tx.objectStore('collectionDeletions').getAll(); tx.oncomplete = () => resolve(item.result.collectionId === null && changes.result.length === 1); tx.onabort = reject; }); })()`), 'delete transaction');
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'item retained after deletion');
    assert.equal(await evaluate(`stashCollections()`), '');
    const deletionId = await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('collectionDeletions'); const all = tx.objectStore('collectionDeletions').getAll(); tx.oncomplete = () => resolve(all.result[0].id); tx.onabort = reject; }); })()`);
    await evaluate(`stashDeleteCollection(${JSON.stringify(collectionId)}, ${JSON.stringify(deletionId)})`);
    assert.equal(await evaluate(`stashDeleteCollection('other', ${JSON.stringify(deletionId)}).then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashSetCollection('legacy', ${JSON.stringify(collectionId)}, 'after-deletion').then(() => false, () => true)`), true);
    assert.equal(await evaluate(`stashRenameCollection(${JSON.stringify(collectionId)}, 'Other', 'after-delete').then(() => false, () => true)`), true);
    console.log('PASS: collection rename, membership and deletion survive offline reloads');
  } else if (process.argv.includes('--markdown-only')) {
    await send('Network.enable');
    await send('Network.emulateNetworkConditions', {offline:true, latency:0, downloadThroughput:-1, uploadThroughput:-1});
    await evaluate(`globalThis.exportedBlob = null; URL.createObjectURL = blob => { globalThis.exportedBlob = blob; return 'blob:test'; }; URL.revokeObjectURL = () => {}; HTMLAnchorElement.prototype.click = function() { globalThis.exportedFilename = this.download; };`);
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Export Markdown');
    await until(() => evaluate(`globalThis.exportedBlob !== null`), 'Markdown download');
    assert.equal(await evaluate(`globalThis.exportedFilename`), 'stash-export.md');
    assert.match(await evaluate(`globalThis.exportedBlob.text()`), /legacy item/);
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Markdown export downloaded.'), 'Markdown export status');
    console.log('PASS: Markdown export control downloads local items while offline');
  } else if (openLinkOnly) {
    await evaluate(`stashCapture('link', 'https://example.invalid/a?x=1', 'LINK', 9999999999999, 'local')`);
    await send('Page.navigate', {url});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Open link'), 'open link control');
    await evaluate(`window.open = () => { throw new Error('blocked'); };`);
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Open link');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Could not open link. Please try again.'), 'link failure guidance');
    await evaluate(`globalThis.openedLink = null; window.open = (url, target, features) => { globalThis.openedLink = {url, target, features}; return null; };`);
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Open link');
    await until(() => evaluate(`globalThis.openedLink?.url === 'https://example.invalid/a?x=1' && globalThis.openedLink.target === '_blank' && globalThis.openedLink.features === 'noopener,noreferrer'`), 'original URL opened');
    console.log('PASS: saved link opens the original URL');
  } else {
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'legacy item'), 'migrated inbox item');
  await clickControl(n => n.role?.value === 'textbox' && n.name?.value === 'Link or text');
  await send('Input.insertText', {text:'Captured via UI'});
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Captured via UI'), 'capture draft');
  const duplicatesOnly = process.argv.includes('--duplicates-only');
  async function checkForResult(message) {
    await until(async () => {
      const nodes = (await send('Accessibility.getFullAXTree')).nodes;
      if (nodes.some(n => n.name?.value === message)) return true;
      const button = nodes.find(n => n.role?.value === 'button' && n.name?.value === 'Check for duplicates');
      if (button) await clickControl(n => n.backendDOMNodeId === button.backendDOMNodeId);
      return false;
    }, message);
  }
  if (duplicatesOnly) await checkForResult('No exact match found.');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Save to Inbox');
  await until(() => evaluate("stashItems().then(s => s.includes('004300610070007400750072006500640020007600690061002000550049'))"), 'UI capture');
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Captured via UI'), 'captured inbox item');
  if (duplicatesOnly) {
    await clickControl(n => n.role?.value === 'textbox' && n.name?.value === 'Link or text');
    await send('Input.insertText', {text:'Captured via UI'});
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Captured via UI'), 'duplicate draft');
    await evaluate(`(async () => { await stashCapture('archived-copy', 'Captured via UI', 'NOTE', 3, 'local'); await stashSetArchived('archived-copy', true, 'archive-copy'); await stashCapture('trashed-copy', 'Captured via UI', 'NOTE', 4, 'local'); await stashSetTrashed('trashed-copy', true, 'trash-copy'); })()`);
    await checkForResult('An exact match already exists. You can still save.');
    for (const label of ['Search Inbox (1 exact match)', 'Search Archive (1 exact match)', 'Search Trash (1 exact match)']) {
      await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === label), label);
    }
    await clickControl(n => n.name?.value === 'Search Archive (1 exact match)');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Captured via UI' && n.role?.value === 'button'), 'archived duplicate result');
    await clickControl(n => n.name?.value === 'Captured via UI' && n.role?.value === 'button');
    await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Restore to Inbox'), 'review archived duplicate');
    assert.ok((await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'textbox' && n.value?.value === 'Captured via UI'), 'draft retained');
    await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Save to Inbox');
    await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.filter(i => i.text === 'Captured via UI').length === 4); tx.onabort = reject; }); })()`), 'duplicate capture');
    console.log('PASS: optional duplicate check and saving an exact duplicate');
  } else {
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Add to favorites'), 'favorite control');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Add to favorites');
  await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.some(i => i.text === 'Captured via UI' && i.favorite)); tx.onabort = reject; }); })()`), 'UI favorite save');
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Remove from favorites'), 'favorite refresh');
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Save to Read Later'), 'Read Later control');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Save to Read Later');
  await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.some(i => i.text === 'Captured via UI' && i.readLater)); tx.onabort = reject; }); })()`), 'UI Read Later save');
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Remove from Read Later'), 'Read Later refresh');
  await clickControl(n => n.name?.value === 'Read Later' && !!n.backendDOMNodeId);
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Captured via UI'), 'Read Later destination');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Archive');
  await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.some(i => i.text === 'Captured via UI' && i.archived && i.favorite && i.readLater)); tx.onabort = reject; }); })()`), 'UI archive save');
  await until(async () => !(await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Captured via UI'), 'archived item removed from Read Later');
  await clickControl(n => n.name?.value === 'Archive' && n.role?.value !== 'button' && !!n.backendDOMNodeId);
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Restore to Inbox'), 'Archive destination');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Move to Trash');
  await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.some(i => i.text === 'Captured via UI' && i.trashed && i.archived && i.favorite && i.readLater)); tx.onabort = reject; }); })()`), 'UI trash save');
  await until(async () => !(await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Captured via UI'), 'trashed item removed from Archive');
  await clickControl(n => n.name?.value === 'Trash' && !!n.backendDOMNodeId);
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Restore from Trash'), 'Trash destination');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Restore from Trash');
  await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.some(i => i.text === 'Captured via UI' && !i.trashed && i.archived && i.favorite && i.readLater)); tx.onabort = reject; }); })()`), 'UI trash restore');
  await until(async () => !(await send('Accessibility.getFullAXTree')).nodes.some(n => n.name?.value === 'Captured via UI'), 'restored item removed from Trash');
  await clickControl(n => n.name?.value === 'Archive' && !!n.backendDOMNodeId);
  await until(async () => (await send('Accessibility.getFullAXTree')).nodes.some(n => n.role?.value === 'button' && n.name?.value === 'Restore to Inbox'), 'restored item returns to Archive');
  await clickControl(n => n.role?.value === 'button' && n.name?.value === 'Restore to Inbox');
  await until(() => evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const all = tx.objectStore('items').getAll(); tx.oncomplete = () => resolve(all.result.some(i => i.text === 'Captured via UI' && !i.archived && i.favorite && i.readLater)); tx.onabort = reject; }); })()`), 'UI restore save');
  assert.equal(await evaluate(`(async () => { await stashSetArchived('legacy', true, 'archive-1'); await stashSetArchived('legacy', true, 'archive-1'); const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items', 'archivedMutations']); const item = tx.objectStore('items').get('legacy'); const mutations = tx.objectStore('archivedMutations').getAll(); tx.oncomplete = () => resolve(item.result.archived && mutations.result.filter(m => m.id === 'archive-1').length === 1); tx.onabort = reject; }); })()`), true);
  assert.equal(await evaluate(`(async () => { await stashSetTrashed('legacy', true, 'trash-1'); await stashSetTrashed('legacy', true, 'trash-1'); const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items', 'trashedMutations']); const item = tx.objectStore('items').get('legacy'); const mutations = tx.objectStore('trashedMutations').getAll(); tx.oncomplete = () => resolve(item.result.trashed && mutations.result.filter(m => m.id === 'trash-1').length === 1); tx.onabort = reject; }); })()`), true);
  assert.equal(await evaluate(`stashSetTrashed('legacy', false, 'trash-1').then(() => false, () => true)`), true);
  assert.equal(await evaluate(`stashSetArchived('legacy', false, 'archive-1').then(() => false, () => true)`), true);
  assert.equal(await evaluate(`stashSetReadLater('legacy', false, 'later-1').then(() => false, () => true)`), true);
  assert.equal(await evaluate(`(async () => { const db = await openDatabase(); const tx = db.transaction('items', 'readwrite', {durability:'strict'}); const strict = tx.durability === 'strict'; tx.abort(); return strict; })()`), true);
  assert.equal(await evaluate(`(async () => { const db = await openDatabase(); const original = db.transaction; let aborted = false, requested; db.transaction = (...args) => { requested = args[2]?.durability; return {abort() { aborted = true; }}; }; try { await stashCapture('unsupported', 'keep draft', 'NOTE', 123, 'local'); return false; } catch (e) { return requested === 'strict' && aborted && e.name === 'CaptureDurabilityUnavailable'; } finally { db.transaction = original; } })()`), true);
  assert.equal(await evaluate(`(async () => { const db = await openDatabase(); const original = db.transaction; db.transaction = () => { throw new TypeError('unsupported options'); }; try { await stashCapture('unsupported', 'keep draft', 'NOTE', 123, 'local'); return false; } catch (e) { return e.name === 'CaptureDurabilityUnavailable'; } finally { db.transaction = original; } })()`), true);
  assert.equal(await evaluate(`(async () => { await stashCapture('one', 'hello 世界', 'NOTE', 123, 'local'); await stashCapture('one', 'hello 世界', 'NOTE', 123, 'local'); return (await stashItems()).includes('00680065006c006c006f00204e16754c'); })()`), true);
  assert.equal(await evaluate(`(async () => { await stashSetFavorite('one', true, 'fav-1'); await stashSetFavorite('one', true, 'fav-1'); const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction(['items', 'favoriteMutations']); const item = tx.objectStore('items').get('one'); const changes = tx.objectStore('favoriteMutations').getAll(); tx.oncomplete = () => resolve(item.result.favorite && changes.result.filter(m => m.id === 'fav-1').length === 1 && changes.result.find(m => m.id === 'fav-1').favorite); tx.onabort = reject; }); })()`), true);
  assert.equal(await evaluate(`stashSetFavorite('one', false, 'fav-1').then(() => false, () => true)`), true);
  assert.equal(await evaluate(`stashCapture('one', 'changed', 'NOTE', 123, 'local').then(() => false, e => e.name === 'CaptureConflict')`), true);
  assert.equal(await evaluate(`(async () => { const db = await openDatabase(); await new Promise((resolve,reject) => { const tx = db.transaction('outbox','readwrite'); tx.objectStore('outbox').add({id:'rollback', itemId:'rollback', profile:'local'}); tx.oncomplete=resolve; tx.onabort=reject; }); await stashCapture('rollback','must roll back','NOTE',124,'local').catch(() => {}); return !(await stashItems()).includes('006d00750073007400200072006f006c006c0020006200610063006b'); })()`), true);
  await send('Network.enable'); await send('Network.emulateNetworkConditions',{offline:true, latency:0, downloadThroughput:0, uploadThroughput:0});
  await send('Page.navigate', {url: `${url}?source=offline-test`});
  await until(() => evaluate("location.search === '?source=offline-test' && typeof stashItems === 'function' && !!document.body.querySelector('div')"), 'offline app reload with query');
  assert.equal(await evaluate("stashItems().then(s => s.includes('00680065006c006c006f00204e16754c'))"), true);
  assert.equal(await evaluate("stashCapture('offline', 'offline capture', 'NOTE', 125, 'local').then(() => stashItems()).then(s => s.includes('006f00660066006c0069006e006500200063006100700074007500720065'))"), true);
  socket.close(); socket = undefined;
  await stopChrome();
  await unlink(path.join(profile, 'DevToolsActivePort'));
  server.closeAllConnections(); await new Promise(resolve => server.close(resolve));
  chrome = startChrome();
  const restartedPort = await until(async () => (await readFile(path.join(profile, 'DevToolsActivePort'),'utf8')).split('\n')[0], 'Chrome restart');
  const restartedTarget = await until(async () => (await (await fetch(`http://127.0.0.1:${restartedPort}/json`)).json()).find(t => t.type === 'page' && t.url.startsWith(url)), 'restarted page');
  socket = new WebSocket(restartedTarget.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { socket.onopen = resolve; socket.onerror = reject; });
  socket.onmessage = ({data}) => { const msg = JSON.parse(data); if (msg.id && pending.has(msg.id)) { const [resolve,reject] = pending.get(msg.id); pending.delete(msg.id); msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result); } };
  await until(() => evaluate("typeof stashItems === 'function' && !!document.body.querySelector('div')"), 'offline restart');
  assert.equal(await evaluate("stashItems().then(s => s.includes('006f00660066006c0069006e006500200063006100700074007500720065') && s.includes('004300610070007400750072006500640020007600690061002000550049'))"), true);
  assert.equal(await evaluate(`(async () => { const db = await openDatabase(); return await new Promise((resolve, reject) => { const tx = db.transaction('items'); const item = tx.objectStore('items').get('one'); tx.oncomplete = () => resolve(item.result.favorite === true); tx.onabort = reject; }); })()`), true);
  console.log('PASS: UI capture, favorite persistence, atomic rollback, retries, offline capture and browser restart without server');
  }
  }
} finally { if (socket) socket.close(); await stopChrome(); server.close(); await rm(profile,{recursive:true,force:true,maxRetries:5,retryDelay:100}); }
