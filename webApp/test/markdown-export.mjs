import { readFile } from 'node:fs/promises';
import { runInNewContext } from 'node:vm';
import assert from 'node:assert/strict';

const source = await readFile('webApp/resources/storage.js', 'utf8');
const items = [
  {id:'a', text:'line one\n```\nline two\n', kind:'NOTE', createdAt:1, profile:'local', favorite:true, archived:true},
  {id:'b', text:'https://example.test/😀', kind:'LINK', createdAt:2, profile:'local', trashed:true, readLater:true},
  {id:'c', text:'other profile', kind:'NOTE', createdAt:3, profile:'other'},
  {id:'d', text:'unpaired \ud800', kind:'NOTE', createdAt:4, profile:'local'},
];
const mutations = [
  {itemId:'a', tagId:'kept', profile:'local', present:true},
  {itemId:'a', tagId:'removed', profile:'local', present:true},
  {itemId:'a', tagId:'removed', profile:'local', present:false},
  {itemId:'a', tagId:'deleted', profile:'local', present:true},
  {itemId:'a', tagId:'other', profile:'other', present:true},
  {itemId:'b', tagId:'second', profile:'local', present:true},
];
const deletions = [{tagId:'deleted', profile:'local'}, {tagId:'second', profile:'other'}];
let downloaded;
let filename;
let abort = false;
const db = { transaction() {
  const tx = { objectStore(name) { return { getAll() { return {result: {items, tagMutations: mutations, tagDeletions: deletions}[name]}; } }; } };
  queueMicrotask(() => abort ? tx.onabort() : tx.oncomplete());
  return tx;
} };
const context = { indexedDB: { open() { const request = {result:db}; queueMicrotask(() => request.onsuccess()); return request; } }, Blob, queueMicrotask,
  URL: {createObjectURL(blob) { downloaded = blob; return 'blob:test'; }, revokeObjectURL() {}},
  document: {createElement() { return { click() { filename = this.download; } }; }} };
runInNewContext(source, context);
await context.stashExportMarkdown();
const markdown = await downloaded.text();
assert.equal(filename, 'stash-export.md');
const records = markdown.split('\n').filter(line => line.startsWith('{\"id\":')).map(JSON.parse);
assert.deepEqual(records.map(record => record.text), items.filter(item => item.profile === 'local').map(item => item.text));
assert.deepEqual(records[0].tagIds, ['kept']);
assert.deepEqual(records[1].tagIds, ['second']);
assert.deepEqual(records[2].tagIds, []);
assert.match(markdown, /line one\n```\nline two/);
assert.match(markdown, /"text":"line one\\n```\\nline two\\n"/);
assert.match(markdown, /"trashed":true/);
assert.match(markdown, /"readLater":true/);
assert.match(markdown, /unpaired \\ud800/);
assert.doesNotMatch(markdown, /other profile/);
abort = true;
await assert.rejects(context.stashExportMarkdown(), /Export was aborted/);
console.log('PASS: Markdown export retains local originals and states and reports aborted reads');
