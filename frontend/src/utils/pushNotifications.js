import { apiRequest, isJwtTokenValid } from '../api/client';

const ENV_VAPID_PUBLIC_KEY = (import.meta.env.VITE_VAPID_PUBLIC_KEY || '').trim();

export function getApplicationServerKey(base64String) {
    const cleaned = (base64String || '').trim();
    const padding = '='.repeat((4 - (cleaned.length % 4)) % 4);
    const base64 = (cleaned + padding)
        .replace(/-/g, '+')
        .replace(/_/g, '/');

    const rawData = window.atob(base64);

    return Uint8Array.from(
        Array.from(rawData, (character) => character.charCodeAt(0))
    );
}

export function applicationServerKeysMatch(existingKeyBuffer, expectedBytes) {
    if (!existingKeyBuffer || !expectedBytes) {
        return false;
    }
    const existingBytes = new Uint8Array(existingKeyBuffer);
    if (existingBytes.length !== expectedBytes.length) {
        return false;
    }
    for (let i = 0; i < existingBytes.length; i += 1) {
        if (existingBytes[i] !== expectedBytes[i]) {
            return false;
        }
    }
    return true;
}

async function resolveVapidPublicKey() {
    if (ENV_VAPID_PUBLIC_KEY) {
        return ENV_VAPID_PUBLIC_KEY;
    }
    try {
        const config = await apiRequest('/push/public-key');
        if (config?.publicKey && typeof config.publicKey === 'string' && config.publicKey.trim()) {
            return config.publicKey.trim();
        }
    } catch {
        // Fall through to missing key error
    }
    return '';
}

function checkBrowserSupport() {
    if (!window.isSecureContext) {
        throw new Error('Notifications require HTTPS or localhost.');
    }

    if (
        !('serviceWorker' in navigator) ||
        !('PushManager' in window) ||
        !('Notification' in window)
    ) {
        throw new Error('Your browser does not support Web Push notifications.');
    }
}

async function persistSubscriptionOnServer(subscription) {
    const subscriptionData = subscription.toJSON();

    if (!subscriptionData.endpoint || !subscriptionData.keys?.p256dh || !subscriptionData.keys?.auth) {
        throw new Error('Browser returned an incomplete push subscription.');
    }

    await apiRequest('/push/subscribe', {
        method: 'POST',
        body: {
            endpoint: subscriptionData.endpoint,
            keys: {
                p256dh: subscriptionData.keys.p256dh,
                auth: subscriptionData.keys.auth
            }
        }
    });
}

export async function enablePushNotifications() {
    checkBrowserSupport();

    const token = localStorage.getItem('dc_auth_token');
    if (!isJwtTokenValid(token)) {
        throw new Error('Please sign in with your account before enabling notifications.');
    }

    if (Notification.permission === 'denied') {
        throw new Error('Notifications are blocked in your browser site settings. Please allow notifications and try again.');
    }

    const vapidPublicKey = await resolveVapidPublicKey();
    if (!vapidPublicKey) {
        throw new Error('VAPID public key is not configured on the server.');
    }

    // Request permission directly from the user's click gesture only if not already granted
    const permission = Notification.permission === 'granted'
        ? 'granted'
        : await Notification.requestPermission();

    if (permission !== 'granted') {
        throw new Error('Notification permission was not granted.');
    }

    const registration = await navigator.serviceWorker.register('/service-worker.js', {
        scope: '/',
        updateViaCache: 'none'
    });
    registration.update().catch(() => {});

    await navigator.serviceWorker.ready;

    const expectedKeyBytes = getApplicationServerKey(vapidPublicKey);
    let subscription = await registration.pushManager.getSubscription();

    // If an existing subscription uses a different VAPID key, replace it cleanly
    if (subscription) {
        const currentKeyBuffer = subscription.options?.applicationServerKey;
        if (currentKeyBuffer && !applicationServerKeysMatch(currentKeyBuffer, expectedKeyBytes)) {
            try {
                await apiRequest('/push/unsubscribe', {
                    method: 'POST',
                    body: { endpoint: subscription.endpoint }
                });
            } catch {
                // Ignore stale backend record removal error
            }
            await subscription.unsubscribe();
            subscription = null;
        }
    }

    if (!subscription) {
        subscription = await registration.pushManager.subscribe({
            userVisibleOnly: true,
            applicationServerKey: expectedKeyBytes
        });
    }

    await persistSubscriptionOnServer(subscription);
    return subscription;
}

export async function syncActivePushSubscription() {
    try {
        if (!window.isSecureContext
                || !('serviceWorker' in navigator)
                || !('PushManager' in window)
                || !('Notification' in window)) {
            return false;
        }
        if (Notification.permission !== 'granted') {
            return false;
        }
        const token = localStorage.getItem('dc_auth_token');
        if (!isJwtTokenValid(token)) {
            return false;
        }

        const registration = await navigator.serviceWorker.getRegistration('/');
        if (!registration) {
            return false;
        }

        const subscription = await registration.pushManager.getSubscription();
        if (!subscription) {
            return false;
        }

        const vapidPublicKey = await resolveVapidPublicKey();
        if (vapidPublicKey) {
            const expectedKeyBytes = getApplicationServerKey(vapidPublicKey);
            const currentKeyBuffer = subscription.options?.applicationServerKey;
            if (currentKeyBuffer && !applicationServerKeysMatch(currentKeyBuffer, expectedKeyBytes)) {
                await subscription.unsubscribe();
                const refreshed = await registration.pushManager.subscribe({
                    userVisibleOnly: true,
                    applicationServerKey: expectedKeyBytes
                });
                await persistSubscriptionOnServer(refreshed);
                return true;
            }
        }

        await persistSubscriptionOnServer(subscription);
        return true;
    } catch {
        return false;
    }
}

export async function disablePushNotifications() {
    checkBrowserSupport();

    const registration = await navigator.serviceWorker.getRegistration('/');
    if (!registration) {
        return;
    }

    const subscription = await registration.pushManager.getSubscription();
    if (!subscription) {
        return;
    }

    // Best-effort server cleanup even if token expired or row was already purged
    try {
        await apiRequest('/push/unsubscribe', {
            method: 'POST',
            body: {
                endpoint: subscription.endpoint
            }
        });
    } catch {
        // Proceed with browser unsubscribe regardless
    }

    await subscription.unsubscribe();
}

export async function hasActivePushSubscription() {
    if (!('serviceWorker' in navigator) || !('Notification' in window)) {
        return false;
    }
    if (Notification.permission !== 'granted') {
        return false;
    }

    const registration = await navigator.serviceWorker.getRegistration('/');
    if (!registration) {
        return false;
    }

    const subscription = await registration.pushManager.getSubscription();
    return Boolean(subscription);
}
