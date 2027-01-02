'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/kinetic/index.html'), 'utf8');
const gradle = fs.readFileSync(path.join(__dirname, '..', 'app/build.gradle.kts'), 'utf8');

const appVersion = html.match(/const APP_VERSION = '([^']+)';/);
const gradleVersion = gradle.match(/versionName = "([^"]+)"/);
assert.ok(appVersion && gradleVersion, 'Android and WebView version metadata must exist');
assert.equal(appVersion[1], gradleVersion[1], 'Android and WebView versions must match');

assert.doesNotMatch(html, /KineticNative\.connectClassic\s*\(/,
  'The legacy raw-address Classic Bluetooth bridge must not be exposed');
assert.match(html, /KineticNative\.connectPairedClassic\s*\(/,
  'The opaque paired-device handle path must remain available');
assert.doesNotMatch(html, /manifest\.webmanifest|apple-touch-icon-180\.png|icon-192\.png|serviceWorker\.register\s*\(/,
  'Native Android assets must not request missing PWA-only resources');

assert.match(html, /Distance \(' \+ u\(v\) \+ '\)/,
  'Custom maintenance intervals must use the selected odometer unit');
assert.match(html, /monthlyDistance/,
  'Distance-based due dates must use the vehicle reading history');
assert.match(html, /expiredDocuments[\s\S]*soonDocuments/,
  'Health score must distinguish expired documents from upcoming documents');
assert.match(html, /explicitOdo/,
  'Voice odometer parsing must support explicitly labeled readings below 1000');
assert.match(html, /previousOil[\s\S]*history:/,
  'Voice oil-change records must update the maintenance history');

assert.match(html, /scheduleLocalReminderDiagnosticTest\(AR \? 'ar' : 'en'\)/,
  'The local reminder diagnostic test must follow the selected language');
assert.match(html, /KineticBiometric\.authenticate\(AR \? 'ar' : 'en'\)/,
  'Native biometric prompts must follow the selected language');

assert.doesNotMatch(html, /function servicesScreen\s*\(/,
  'The redundant Services screen must be removed');
assert.doesNotMatch(html, /key:'services'[\s\S]{0,160}label:L\('الخدمات','Services'\)/,
  'The redundant Services destination must not appear in primary navigation');
assert.match(html, /function addMainNavigation\(activeKey\)[\s\S]*?\{key:'vehicles'[\s\S]*?\{key:'home'[\s\S]*?\{key:'notifications'[\s\S]*?\{key:'reports'/,
  'Primary navigation must retain vehicles, home, notifications, and reports');
for (const feature of ['function preTrip(', 'function docsScreen(', 'function partsScreen(', 'function maintGate(', 'function obd2Screen(']) {
  assert.ok(html.includes(feature), `Removing Services must preserve ${feature}`);
}

console.log('ok Android asset regression guards cover version, Bluetooth, maintenance, voice, and localization');
