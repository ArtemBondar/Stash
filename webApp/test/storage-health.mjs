import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import vm from 'node:vm';
const source = await readFile(new URL('../resources/storage.js', import.meta.url), 'utf8');
async function health(storage) {
  const context = vm.createContext({navigator: {storage}});
  vm.runInContext(source, context);
  return await new Promise(resolve => context.stashStorageHealth(resolve));
}
assert.match(await health({persisted: async () => true, estimate: async () => ({usage: 1048576, quota: 10485760})}), /Persistent storage: granted.*1\.0 MiB.*10\.0 MiB/);
assert.match(await health({persisted: async () => false, estimate: async () => ({usage: 0, quota: 0})}), /Persistent storage: not granted.*0\.0 MiB/);
assert.match(await health({persisted: async () => {throw Error();}, estimate: async () => ({usage: 1024})}), /Persistent storage: unavailable.*Storage estimate: unavailable/);
assert.match(await health(undefined), /Persistent storage: unavailable.*Storage estimate: unavailable/);
assert.match(await health({persisted: () => {throw Error();}, estimate: async () => ({usage: -1, quota: Infinity})}), /Persistent storage: unavailable.*Storage estimate: unavailable/);
console.log('PASS: storage health reports persistence and estimates independently');
