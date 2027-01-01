'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const files = [
  'app/src/main/assets/kinetic/index.html',
  'index.html',
];

const requiredDirectives = new Map([
  ['width', 'device-width'],
  ['initial-scale', '1'],
  ['maximum-scale', '1'],
  ['user-scalable', 'no'],
  ['viewport-fit', 'cover'],
]);

function readViewport(file) {
  const html = fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
  const tags = [...html.matchAll(/<meta\b(?=[^>]*\bname\s*=\s*["']viewport["'])[^>]*>/gi)];

  assert.equal(
    tags.length,
    1,
    file + ': expected exactly one viewport meta tag, found ' + tags.length
  );

  const contentMatch = tags[0][0].match(/\bcontent\s*=\s*(["'])(.*?)\1/i);
  assert.ok(contentMatch, file + ': viewport meta tag is missing its content attribute');

  const directives = new Map(
    contentMatch[2]
      .split(',')
      .map(part => part.trim())
      .filter(Boolean)
      .map(part => {
        const separator = part.indexOf('=');
        if (separator < 0) return [part.toLowerCase(), ''];
        return [
          part.slice(0, separator).trim().toLowerCase(),
          part.slice(separator + 1).trim().toLowerCase(),
        ];
      })
  );

  for (const [key, expected] of requiredDirectives) {
    assert.equal(
      directives.get(key),
      expected,
      file + ': viewport directive "' + key + '" must be "' + expected + '"'
    );
  }

  return [...directives.entries()].sort(([a], [b]) => a.localeCompare(b));
}

const [packagedViewport, rootViewport] = files.map(readViewport);
assert.deepEqual(
  packagedViewport,
  rootViewport,
  'Packaged Android HTML and root HTML must use identical viewport directives'
);

console.log('ok WebView zoom viewport policy is consistent in both HTML entry points');
