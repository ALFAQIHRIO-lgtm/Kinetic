'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const rootPath = path.join(__dirname, '..', 'index.html');
const androidPath = path.join(__dirname, '..', 'app/src/main/assets/kinetic/index.html');
const rootSource = fs.readFileSync(rootPath, 'utf8');
const androidSource = fs.readFileSync(androidPath, 'utf8');

assert.equal(
  rootSource,
  androidSource,
  'The web entry point and Android WebView asset must be byte-identical. Edit the Android asset as the canonical source, then sync index.html.'
);

console.log('ok web entry point and Android WebView asset use the same canonical source');
