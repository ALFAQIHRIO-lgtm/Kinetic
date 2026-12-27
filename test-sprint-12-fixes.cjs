const fs = require('fs');
const vm = require('vm');
const assert = require('assert');
const crypto = require('crypto').webcrypto;
const html = fs.readFileSync(__dirname + '/index.html', 'utf8');
const manifest = JSON.parse(fs.readFileSync(__dirname + '/manifest.webmanifest', 'utf8'));

// Parse every inline script without executing the app DOM.
const scripts = [...html.matchAll(/<script(?:\s[^>]*)?>([\s\S]*?)<\/script>/gi)].map(m => m[1]);
assert(scripts.length >= 2, 'expected app and PWA scripts');
for (const script of scripts) new Function(script);

// Run only the isolated crypto + encrypted-vault modules in a browser-like VM.
const moduleSource = scripts[0];
const context = {
  crypto, TextEncoder, TextDecoder, Uint8Array, ArrayBuffer, DataView,
  structuredClone, btoa, atob, setTimeout, clearTimeout,
  console, module: { exports: {} }
};
context.globalThis = context;
vm.runInNewContext(moduleSource, context, { timeout: 10000 });
const encryption = context.KCEncryption;
const vaultApi = context.KCEncryptedLocalVault;
assert(encryption && vaultApi, 'crypto and vault modules exposed');

class MemoryStorage {
  constructor() { this.map = new Map(); }
  getItem(k) { return this.map.has(k) ? this.map.get(k) : null; }
  setItem(k,v) { this.map.set(k, String(v)); }
  removeItem(k) { this.map.delete(k); }
}

(async () => {
  const storage = new MemoryStorage();
  const legacy = JSON.stringify({ version: '5.2.2', savedAt: 123, vehicles: [{ id: 'dummy-vehicle-01', make: 'TEST', model: 'FAKE' }] });
  storage.setItem('kia-garage-pro', legacy);
  const vault = new vaultApi.EncryptedLocalVault(storage, encryption);
  const password = 'Fake-Test-Password-Only-123!';
  const migrated = await vault.migrateLegacy(password, 'MIGRATE_LEGACY_DATA');
  assert.strictEqual(migrated.snapshotEncrypted, true);
  assert.strictEqual(storage.getItem('kia-garage-pro'), legacy, 'legacy source retained byte-for-byte');
  const snapshotRaw = storage.getItem(vaultApi.SNAPSHOT_KEY);
  assert(snapshotRaw && !snapshotRaw.includes('dummy-vehicle-01'), 'snapshot contains no plaintext legacy payload');
  const recoveredRaw = await vault.readLegacyRollbackSnapshot(password);
  assert.strictEqual(recoveredRaw, legacy, 'encrypted snapshot decrypts to exact source bytes');
  let refused = false;
  try { await vault.restoreLegacyRollbackSnapshot(password); } catch (e) { refused = /already exists/.test(e.message); }
  assert(refused, 'rollback restore refuses to overwrite an existing legacy key');
  assert.strictEqual(storage.getItem('kia-garage-pro'), legacy);
  const rollbackStorage = new MemoryStorage();
  rollbackStorage.setItem(vaultApi.SNAPSHOT_KEY, snapshotRaw);
  const rollbackVault = new vaultApi.EncryptedLocalVault(rollbackStorage, encryption);
  const restored = await rollbackVault.restoreLegacyRollbackSnapshot(password);
  assert.strictEqual(restored.restored, true);
  assert.strictEqual(rollbackStorage.getItem('kia-garage-pro'), legacy, 'rollback restore reproduces exact legacy bytes when destination is empty');
  let wrongPasswordRejected = false;
  try { await rollbackVault.readLegacyRollbackSnapshot('Wrong-Fake-Password-123!'); } catch { wrongPasswordRejected = true; }
  assert(wrongPasswordRejected, 'wrong password cannot decrypt rollback snapshot');

  // Static guards for the redundant local account and release targeting.
  assert(!html.includes('function authScreen()'), 'separate local account screen removed');
  assert(!html.includes('function cloudAuthScreen('), 'obsolete auth flow removed from this local review build');
  assert(html.includes("const APP_VERSION = '5.6.4 beta — Sprint 12.2';"));
  assert(html.includes('href="./apple-touch-icon-180.png"'));
  assert(html.includes('href="./icon-192.png"'));
  assert(manifest.icons.some(i => i.src === './icon-192.png'));
  assert(manifest.icons.some(i => i.src === './icon-512.png'));
  for (const icon of ['icon-192.png','icon-512.png','apple-touch-icon-180.png']) assert(fs.existsSync(__dirname + '/' + icon));
  console.log('PASS: inline JavaScript syntax');
  console.log('PASS: encrypted migration rollback round-trip and byte equality');
  console.log('PASS: legacy source retained; rollback restore is exact and refuses overwrite');
  console.log('PASS: rollback snapshot rejects wrong password');
  console.log('PASS: redundant local account screen removed');
  console.log('PASS: manifest/icon paths and version');
})().catch(e => { console.error(e); process.exit(1); });
