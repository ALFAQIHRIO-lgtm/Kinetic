'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const manifest = JSON.parse(fs.readFileSync(path.join(root, 'manifest.webmanifest'), 'utf8'));
const worker = fs.readFileSync(path.join(root, 'sw.js'), 'utf8');
const web = fs.readFileSync(path.join(root, 'index.html'), 'utf8');
const android = fs.readFileSync(path.join(root, 'app/src/main/assets/kinetic/index.html'), 'utf8');

assert.equal(manifest.name, 'Kinetic Car');
assert.equal(manifest.start_url, './');
assert.equal(manifest.scope, './');
assert.equal(manifest.display, 'standalone');
assert.equal(manifest.icons.length, 2);
for (const icon of manifest.icons) {
  assert.ok(fs.existsSync(path.join(root, icon.src.replace(/^\.\//, ''))), 'PWA icon must exist: ' + icon.src);
}
assert.match(worker, /request\.mode === 'navigate'/);
assert.match(worker, /caches\.match\('\.\/index\.html'\)/);
assert.match(worker, /request\.method !== 'GET'/);
assert.match(worker, /url\.origin !== self\.location\.origin/);
assert.match(worker, /url\.pathname\.includes\('\/auth\/'\)/);
assert.match(web, /rel="manifest"/);
assert.match(web, /serviceWorker\.register/);
assert.doesNotMatch(android, /manifest\.webmanifest|serviceWorker\.register/);

console.log('ok PWA manifest, icons, static-shell worker and Android isolation');
