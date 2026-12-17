import test from 'node:test';
import assert from 'node:assert/strict';
import {
  normalizeEmail,
  normalizeIdentifier,
  isValidEmail,
  validateLoginInputs,
  readRememberedLogin,
  saveRememberedLogin,
  purgeLegacyCredentials,
  storeBrowserCredential,
  getSilentBrowserCredential,
  preventSilentCredentialAccess,
} from '../src/utils/authValidation.js';

function createMemoryStorage() {
  const store = new Map();
  return {
    getItem: (k) => (store.has(k) ? store.get(k) : null),
    setItem: (k, v) => store.set(k, String(v)),
    removeItem: (k) => store.delete(k),
    dump: () => Object.fromEntries(store.entries()),
  };
}

test('email validation and normalization trims whitespace and enforces valid structure', () => {
  assert.equal(normalizeEmail('  User.Name@Example.COM '), 'user.name@example.com');
  assert.equal(normalizeIdentifier('  AlexDev  '), 'AlexDev');
  assert.equal(normalizeIdentifier('  Alex@Dev.IO '), 'alex@dev.io');
  assert.equal(isValidEmail('valid.user+1@devconnect.io'), true);
  assert.equal(isValidEmail('invalid-email'), false);
  assert.equal(isValidEmail('missing@tld'), false);

  assert.equal(validateLoginInputs('  user@devconnect.io ', 'Secret@123'), '');
  assert.equal(validateLoginInputs('validuser', 'Secret@123'), '');
  assert.match(validateLoginInputs('bad@email', 'Secret@123'), /valid email/i);
  assert.match(validateLoginInputs('   ', 'Secret@123'), /username or email/i);
  assert.match(validateLoginInputs('user@dev.io', '123'), /at least 6/i);
});

test('Save password checkbox remembers only normalized email when checked and never stores passwords', () => {
  const storage = createMemoryStorage();
  storage.setItem('dc_saved_logins', '{"should":"be purged"}');

  // When unchecked: does not store email and cleans legacy keys
  saveRememberedLogin('Alice@Example.com', false, storage);
  assert.deepEqual(readRememberedLogin(storage), { enabled: false, identifier: '' });
  assert.equal(storage.getItem('dc_saved_logins'), null);

  // When checked: persists enabled flag and normalized email, never password
  saveRememberedLogin('  Alice@Example.com ', true, storage);
  assert.deepEqual(readRememberedLogin(storage), {
    enabled: true,
    identifier: 'alice@example.com',
  });
  const entries = storage.dump();
  assert.equal(Object.values(entries).some((v) => v.includes('Secret')), false);

  // Unchecking clears both flag and remembered email
  saveRememberedLogin('', false, storage);
  assert.deepEqual(readRememberedLogin(storage), { enabled: false, identifier: '' });

  // Legacy credentials purged directly
  storage.setItem('dc_last_saved_login', 'legacy');
  purgeLegacyCredentials(storage);
  assert.equal(storage.getItem('dc_last_saved_login'), null);
});

test('Remember Me cleans orphaned email, sessionStorage legacy keys, and wraps Credential Management API safely', async () => {
  const local = createMemoryStorage();
  const session = createMemoryStorage();
  local.setItem('dc_remembered_email', 'stale@example.com');
  session.setItem('dc_saved_logins', 'legacy-session');

  // Without enabled flag, orphaned email is removed and not returned
  assert.deepEqual(readRememberedLogin(local), { enabled: false, identifier: '' });
  assert.equal(local.getItem('dc_remembered_email'), null);

  // Saving unchecked clears sessionStorage legacy keys too
  saveRememberedLogin('', false, local, session);
  assert.equal(session.getItem('dc_saved_logins'), null);

  // Mock PasswordCredential + navigator.credentials
  let storedCred = null;
  let silentPrevented = false;
  class FakePasswordCredential {
    constructor(opts) {
      this.type = 'password';
      this.id = opts.id;
      this.password = opts.password;
      this.name = opts.name;
    }
  }
  const nav = {
    credentials: {
      store: async (cred) => {
        storedCred = cred;
      },
      get: async () => storedCred,
      preventSilentAccess: async () => {
        silentPrevented = true;
        storedCred = null;
      },
    },
  };

  assert.equal(await storeBrowserCredential('Alice@Example.com', 'MySecret@123', nav, FakePasswordCredential), true);
  assert.deepEqual(await getSilentBrowserCredential('alice@example.com', nav), {
    id: 'alice@example.com',
    password: 'MySecret@123',
  });
  // Mismatched account identifier is ignored
  assert.equal(await getSilentBrowserCredential('other@example.com', nav), null);

  // Disabling Remember Me prevents silent access and clears credential retrieval
  assert.equal(await preventSilentCredentialAccess(nav), true);
  assert.equal(silentPrevented, true);
  assert.equal(await getSilentBrowserCredential('alice@example.com', nav), null);
});
