'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const file = 'app/src/main/assets/kinetic/index.html';
const html = fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
const styleStart = html.indexOf('<style>');
const styleEnd = html.indexOf('</style>', styleStart + 7);
assert.ok(styleStart >= 0 && styleEnd > styleStart, file + ': expected one complete inline style block');
const css = html.slice(styleStart + 7, styleEnd);
const lightStart = css.lastIndexOf('/* Release acceptance fix — make every screen honor the selected light theme. */');
assert.ok(lightStart >= 0, 'Missing complete light-theme coverage block');
const lightCss = css.slice(lightStart);

const requiredSelectors = [
  'html[data-theme="light"] body',
  'html[data-theme="light"] main:not(.home-layout) > .topbar',
  'html[data-theme="light"] main:not(.home-layout) .card',
  'html[data-theme="light"] main:not(.home-layout) .menu-row',
  'html[data-theme="light"] main:not(.home-layout) .btn.secondary',
  'html[data-theme="light"] main:not(.home-layout) input',
  'html[data-theme="light"] main:not(.home-layout) .tab',
  'html[data-theme="light"] main:not(.home-layout) .empty-state',
  'html[data-theme="light"] main:not(.home-layout) .kc-obd-hero',
  'html[data-theme="light"] main.home-layout',
  'html[data-theme="light"] main.home-layout .kc-home-modern-tile',
  'html[data-theme="light"] main.home-layout .kc-home-bottom-nav',
];
for (const selector of requiredSelectors) {
  assert.ok(lightCss.includes(selector + ' {'), 'Light theme is missing coverage for ' + selector);
}

assert.match(html, /document\.documentElement\.dataset\.theme\s*=\s*THEME;/,
  'Theme selection must be applied to the document root');
assert.match(html, /localStorage\.setItem\(THEME_KEY,\s*THEME\)/,
  'Theme selection must remain persistent across app restarts');

console.log('ok light theme covers homepage, subpages, navigation, forms, and OBD2 screens');
