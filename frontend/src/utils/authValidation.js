export const EMAIL_REGEX = /^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/;

const REMEMBER_ENABLED_KEY = 'dc_remember_me_enabled';
const REMEMBER_EMAIL_KEY = 'dc_remembered_email';
const LEGACY_KEYS = ['dc_saved_logins', 'dc_last_saved_login'];

export function normalizeIdentifier(value) {
  const trimmed = (value || '').trim();
  if (!trimmed) return '';
  return trimmed.includes('@') ? trimmed.toLowerCase() : trimmed;
}

export function normalizeEmail(value) {
  return (value || '').trim().toLowerCase();
}

export function isValidEmail(value) {
  const normalized = normalizeEmail(value);
  return Boolean(normalized) && EMAIL_REGEX.test(normalized);
}

export function validateLoginInputs(identifier, password) {
  const trimmed = (identifier || '').trim();
  if (!trimmed) {
    return 'Please enter your username or email address.';
  }
  if (trimmed.includes('@') && !isValidEmail(trimmed)) {
    return 'Please enter a valid email address.';
  }
  if (!trimmed.includes('@') && trimmed.length < 3) {
    return 'Username must be at least 3 characters.';
  }
  if (!password || password.length < 6) {
    return 'Password must be at least 6 characters.';
  }
  return '';
}

export function purgeLegacyCredentials(
  storage = globalThis?.localStorage,
  sessionStorageRef = globalThis?.sessionStorage
) {
  for (const target of [storage, sessionStorageRef]) {
    if (!target) continue;
    try {
      for (const key of LEGACY_KEYS) {
        target.removeItem(key);
      }
    } catch {
      // Ignore storage access errors
    }
  }
}

export function readRememberedLogin(storage = globalThis?.localStorage) {
  if (!storage) {
    return { enabled: false, identifier: '' };
  }
  purgeLegacyCredentials(storage);
  try {
    const enabled = storage.getItem(REMEMBER_ENABLED_KEY) === 'true';
    if (!enabled) {
      storage.removeItem(REMEMBER_ENABLED_KEY);
      storage.removeItem(REMEMBER_EMAIL_KEY);
      return { enabled: false, identifier: '' };
    }
    const remembered = storage.getItem(REMEMBER_EMAIL_KEY) || '';
    const trimmed = remembered.trim();
    if (!trimmed) {
      storage.removeItem(REMEMBER_ENABLED_KEY);
      storage.removeItem(REMEMBER_EMAIL_KEY);
      return { enabled: false, identifier: '' };
    }
    return {
      enabled: true,
      identifier: trimmed,
    };
  } catch {
    return { enabled: false, identifier: '' };
  }
}

export function saveRememberedLogin(
  identifier,
  enabled,
  storage = globalThis?.localStorage,
  sessionStorageRef = globalThis?.sessionStorage
) {
  purgeLegacyCredentials(storage, sessionStorageRef);
  try {
    if (storage && enabled) {
      const normalized = normalizeIdentifier(identifier);
      if (normalized) {
        storage.setItem(REMEMBER_ENABLED_KEY, 'true');
        storage.setItem(REMEMBER_EMAIL_KEY, normalized);
        return;
      }
    }
    for (const target of [storage, sessionStorageRef]) {
      if (!target) continue;
      target.removeItem(REMEMBER_ENABLED_KEY);
      target.removeItem(REMEMBER_EMAIL_KEY);
    }
  } catch {
    // Ignore storage access errors
  }
}

export async function storeBrowserCredential(
  identifier,
  password,
  nav = globalThis?.navigator,
  PasswordCredCtor = globalThis?.PasswordCredential
) {
  const normalized = normalizeIdentifier(identifier);
  if (!normalized || !password || !nav?.credentials?.store || typeof PasswordCredCtor !== 'function') {
    return false;
  }
  try {
    const credential = new PasswordCredCtor({
      id: normalized,
      password,
      name: normalized,
    });
    await nav.credentials.store(credential);
    return true;
  } catch {
    return false;
  }
}

export async function getSilentBrowserCredential(
  expectedIdentifier = '',
  nav = globalThis?.navigator
) {
  if (!nav?.credentials?.get) {
    return null;
  }
  try {
    const credential = await nav.credentials.get({
      password: true,
      mediation: 'silent',
    });
    if (!credential || credential.type !== 'password' || !credential.password) {
      return null;
    }
    const normalizedExpected = normalizeIdentifier(expectedIdentifier);
    const normalizedCredId = normalizeIdentifier(credential.id || '');
    if (normalizedExpected && normalizedCredId && normalizedExpected !== normalizedCredId) {
      return null;
    }
    return {
      id: normalizedCredId || normalizedExpected,
      password: credential.password,
    };
  } catch {
    return null;
  }
}

export async function preventSilentCredentialAccess(nav = globalThis?.navigator) {
  if (!nav?.credentials?.preventSilentAccess) {
    return false;
  }
  try {
    await nav.credentials.preventSilentAccess();
    return true;
  } catch {
    return false;
  }
}
