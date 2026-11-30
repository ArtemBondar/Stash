import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import vm from 'node:vm';

const source = await readFile(new URL('../resources/storage.js', import.meta.url), 'utf8');
function worker(initialState) {
  const listeners = new Set();
  return {
    state: initialState,
    addEventListener: (_, listener) => listeners.add(listener),
    removeEventListener: (_, listener) => listeners.delete(listener),
    transition(state) { this.state = state; for (const listener of listeners) listener(); },
  };
}
async function status(registration) {
  const context = vm.createContext({navigator: {serviceWorker: {register: async () => registration}}});
  vm.runInContext(source, context);
  let result;
  context.stashOfflineStatus(message => { result = ['ok', message]; }, message => { result = ['fail', message]; });
  await Promise.resolve();
  return () => result;
}

const failedWorker = worker('installing');
const failed = await status({installing: failedWorker});
assert.equal(failed(), undefined);
failedWorker.transition('redundant');
assert.match(failed()[1], /could not be cached/);
assert.equal(failed()[0], 'fail');

const installingWorker = worker('installing');
const installed = await status({installing: installingWorker});
installingWorker.transition('installed');
assert.equal(installed(), undefined);
installingWorker.transition('activated');
assert.equal(installed()[0], 'ok');
assert.equal((await status({active: worker('activated')}))()[0], 'ok');
assert.equal((await status({installing: worker('redundant')}))()[0], 'fail');
console.log('PASS: offline status reports installation failure and activation');
