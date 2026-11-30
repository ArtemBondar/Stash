import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import vm from 'node:vm';

const handlers = {};
const matched = [];
const self = {location: {origin: 'https://example.test'}, registration: {scope: 'https://example.test/stash/'}, addEventListener: (type, handler) => { handlers[type] = handler; }};
const caches = {match: async key => { matched.push(key); return undefined; }};
vm.runInNewContext(await readFile(new URL('../resources/service-worker.js', import.meta.url), 'utf8'), {self, caches, URL, fetch: async () => 'network'});
async function request(url, mode = 'navigate') {
  let result;
  const request = {url, mode, method: 'GET'};
  handlers.fetch({request, respondWith: promise => { result = promise; }});
  if (result) await result;
  return matched.pop();
}
assert.equal(await request('https://example.test/stash/?source=share'), 'https://example.test/stash/index.html');
assert.equal(await request('https://example.test/stash/index.html?source=share'), 'https://example.test/stash/index.html');
const other = await request('https://example.test/stash/other?source=share');
assert.equal(other.url, 'https://example.test/stash/other?source=share');
const asset = await request('https://example.test/stash/storage.js?version=2', 'same-origin');
assert.equal(asset.url, 'https://example.test/stash/storage.js?version=2');
assert.equal(await request('https://other.test/stash/'), undefined);
console.log('PASS: only in-scope shell navigations ignore query parameters');
