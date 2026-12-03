import { apiRequest } from '../api/client';

const GSI_SCRIPT_SRC = 'https://accounts.google.com/gsi/client';
let gsiScriptPromise = null;

export function loadGoogleIdentityScript() {
  if (typeof window === 'undefined') {
    return Promise.reject(new Error('Google Sign-In is only available in the browser.'));
  }

  if (window.google?.accounts?.id) {
    return Promise.resolve();
  }

  if (gsiScriptPromise) {
    return gsiScriptPromise;
  }

  gsiScriptPromise = new Promise((resolve, reject) => {
    const existing = document.querySelector(`script[src="${GSI_SCRIPT_SRC}"]`);
    if (existing) {
      if (window.google?.accounts?.id) {
        resolve();
        return;
      }
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener(
        'error',
        () => {
          gsiScriptPromise = null;
          reject(new Error('Failed to load Google Sign-In script.'));
        },
        { once: true }
      );
      return;
    }

    const script = document.createElement('script');
    script.src = GSI_SCRIPT_SRC;
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () => {
      gsiScriptPromise = null;
      reject(new Error('Unable to load Google Sign-In script. Check your internet connection.'));
    };
    document.head.appendChild(script);
  });

  return gsiScriptPromise;
}

export async function resolveGoogleClientId() {
  const buildTimeId = (import.meta.env.VITE_GOOGLE_CLIENT_ID || '').trim();
  if (buildTimeId) {
    return buildTimeId;
  }

  const config = await apiRequest('/auth/google/config');
  const runtimeId = (config?.clientId || '').trim();
  if (!runtimeId) {
    throw new Error(
      'Google Sign-In is not configured yet. Set VITE_GOOGLE_CLIENT_ID and GOOGLE_CLIENT_ID from Google Cloud Console.'
    );
  }
  return runtimeId;
}

/**
 * Initializes Google Identity Services Sign in with Google (ID token flow)
 * and renders Google's official account-chooser button into containerElement.
 */
export async function mountGoogleIdButton(containerElement, { onCredential, onError, text = 'continue_with' }) {
  const clientId = await resolveGoogleClientId();
  await loadGoogleIdentityScript();

  if (!window.google?.accounts?.id) {
    throw new Error('Google Identity Services failed to initialize.');
  }

  window.google.accounts.id.initialize({
    client_id: clientId,
    ux_mode: 'popup',
    callback: (response) => {
      if (response?.credential) {
        onCredential(response.credential);
      } else {
        onError?.(new Error('Google Sign-In did not return a valid ID token credential.'));
      }
    },
  });

  if (containerElement) {
    containerElement.innerHTML = '';
    const buttonWidth = Math.min(Math.max(containerElement.clientWidth || 360, 220), 400);
    window.google.accounts.id.renderButton(containerElement, {
      type: 'standard',
      theme: 'filled_black',
      size: 'large',
      text,
      shape: 'rectangular',
      width: buttonWidth,
      logo_alignment: 'left',
    });
  }
}
