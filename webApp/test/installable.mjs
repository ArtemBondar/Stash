import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';

const resources = new URL('../resources/', import.meta.url);
const html = await readFile(new URL('index.html', resources), 'utf8');
assert.match(html, /<link\s+rel="manifest"\s+href="manifest.webmanifest"/);
const manifest = JSON.parse(await readFile(new URL('manifest.webmanifest', resources), 'utf8'));
assert.equal(manifest.name, 'Stash');
assert.equal(manifest.start_url, './');
assert.equal(manifest.scope, './');
assert.equal(manifest.display, 'standalone');
for (const size of ['192x192', '512x512']) {
  const icon = manifest.icons.find(icon => icon.sizes === size && icon.type === 'image/png');
  assert.ok(icon, `missing ${size} PNG icon`);
  const bytes = await readFile(new URL(icon.src, resources));
  assert.equal(bytes.readUInt32BE(16), Number(size.split('x')[0]));
  assert.equal(bytes.readUInt32BE(20), Number(size.split('x')[1]));
}
console.log('PASS: install manifest and icons');
