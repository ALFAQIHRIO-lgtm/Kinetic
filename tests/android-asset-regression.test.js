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
const mainNavigation = html.match(/function addMainNavigation\(activeKey\)[\s\S]*?\n\}/)?.[0] || '';
const navOrder = ['vehicles', 'notifications', 'home', 'reports', 'settings'].map(key => mainNavigation.indexOf(`{key:'${key}'`));
assert.ok(navOrder.every((position, index) => position >= 0 && (index === 0 || position > navOrder[index - 1])),
  'Primary navigation must place Home in the exact center between the other four destinations');
for (const feature of ['function preTrip(', 'function docsScreen(', 'function partsScreen(', 'function maintGate(', 'function obd2Screen(']) {
  assert.ok(html.includes(feature), `Removing Services must preserve ${feature}`);
}

assert.doesNotMatch(html, /(?:const|let)\s+(?:noticeAction|langAction|settingsAction)\s*=/,
  'Top-level home header must not duplicate notifications, language, or settings shortcuts');
assert.match(html, /\{key:'settings',icon:'⚙️',label:L\('الإعدادات','Settings'\),fn:\(\) => settings\(home\)\}/,
  'Settings must be available in the persistent main navigation');
assert.match(html, /function settingsGeneral\([\s\S]*?title:L\('اللغة','Language'\)/,
  'Language switching must remain inside General settings');
assert.doesNotMatch(html, /\{icon:'⚙️',title:L\('الإعدادات','Settings'\)/,
  'The duplicate Settings tile must not remain on the home screen');
assert.doesNotMatch(html, /settingsBtn = el\('button', '⚙️'/,
  'Secondary top bars must not show a duplicate Settings shortcut');


assert.match(html, /function renderVehicleNowCard\(v\)/, 'Home must render the live vehicle summary card');
assert.match(html, /renderVehicleNowCard\(primary\)/, 'The vehicle card must sit between greeting and pre-trip inspection');
assert.match(html, /title:L\('فحص ما قبل السفر','Pre-trip inspection'\)/, 'Pre-trip inspection must be a compact tile in the home grid');
assert.match(html, /main\.home-layout\{height:100dvh;max-height:100dvh;overflow:hidden/, 'Home dashboard must fit a single viewport without vertical scrolling');
assert.match(html, /main\.vehicle-now-layout\{height:100dvh;max-height:100dvh;overflow:hidden/, 'Vehicle detail screen must fit a single viewport without vertical scrolling');
assert.match(html, /function vehicleNowScreen\(v, back = home\)/, 'The vehicle card must open its interactive detail screen');
assert.match(html, /function vehicleNowAssistant\(v, back(?:, embedded = false)?\)/, 'The vehicle detail screen must provide contextual assistant prompts');
assert.ok(html.includes("['insurance',L('التأمين','Insurance')]") && html.includes("['inspection',L('الفحص الفني','Inspection')]") && html.includes("['registration',L('الرخصة','Registration')]"), 'The vehicle card must summarize insurance, inspection, and registration independently');
assert.match(html, /100 - oil\.pct/, 'Oil remaining percentage must be calculated as the inverse of used interval');
assert.match(html, /setActiveVehicle\(selected\)/, 'Changing the selected vehicle must persist the active vehicle');

assert.match(html, /body:has\(> main\.home-layout\)[\s\S]*?touch-action:none/,
  'Home must lock document panning and zoom gestures like a native app screen');
assert.match(html, /main\.home-layout\{[\s\S]*?position:fixed!important[\s\S]*?overflow:hidden!important/,
  'Home must remain fixed to the viewport instead of behaving like a scrolling web page');
assert.match(html, /grid-template-columns:repeat\(5,minmax\(0,1fr\)\)!important/,
  'The five bottom navigation destinations must occupy stable equal-width slots');
assert.match(html, /\.kc-home-nav-item:active[\s\S]*?transform:none!important/,
  'Bottom navigation items must not scale or shift when tapped');
assert.match(html, /0 0 12px rgba\(226,183,77,\.20\)/,
  'The vehicle card must have a visible but restrained gold glow');

assert.match(html, /main\.home-layout>\.kc-ref-obd\{[\s\S]*?flex:0 1 132px[\s\S]*?min-height:104px[\s\S]*?max-height:132px/,
  'The home OBD2 card must stay within a compact height and avoid overlapping the version line or bottom navigation');
assert.match(html, /main\.home-layout>\.kc-home-app-version\{[\s\S]*?flex:none/,
  'The small application version line must remain compact below the expanded OBD2 card');
assert.match(html, /main\.home-layout>\.kc-ref-obd \.kc-ref-obd-copy\{[\s\S]*?translateY\(-3px\)/,
  'The OBD2 copy must be shifted slightly upward without changing its font or icon size');
assert.match(html, /main\.home-layout>\.kc-home-app-version\{[\s\S]*?translateY\(3px\)/,
  'The home version line must sit slightly lower than the OBD2 copy');
assert.match(html, /main\.home-layout\{[\s\S]*?inset 0 0 0 1\.25px rgba\(240,207,117,\.78\)/,
  'The complete home viewport must have a visible thin gold edge glow');
assert.match(html, /main\.home-layout>\.kc-ref-trip,[\s\S]*?0 0 11px rgba\(226,183,77,\.19\)/,
  'Home panels and navigation must share the strengthened gold edge glow');


console.log('ok Android asset regression guards cover version, Bluetooth, maintenance, vehicle overview, and localization');

