'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const rootPath = path.join(__dirname, '..', 'index.html');
const androidPath = path.join(__dirname, '..', 'app/src/main/assets/kinetic/index.html');
const rootSource = fs.readFileSync(rootPath, 'utf8');
const androidSource = fs.readFileSync(androidPath, 'utf8');

function sharedApplicationSource(source) {
  return source.replace(
    /<!-- KINETIC_PWA_WEB_ONLY_START -->[\s\S]*?<!-- KINETIC_PWA_WEB_ONLY_END -->\s*/g,
    ''
  ).replace(/\n+<\/body>\n*<\/html>\s*$/, '\n</body>\n</html>');
}

assert.equal(
  sharedApplicationSource(rootSource),
  sharedApplicationSource(androidSource),
  'The shared application source must remain byte-identical after excluding explicitly marked web-only PWA integration.'
);
assert.match(rootSource, /<link rel="manifest" href="\.\/manifest\.webmanifest">/);
assert.match(rootSource, /navigator\.serviceWorker\.register\('\.\/sw\.js'/);
assert.doesNotMatch(androidSource, /manifest\.webmanifest|serviceWorker\.register/);

console.log('ok shared application source is identical; PWA integration is web-only');
