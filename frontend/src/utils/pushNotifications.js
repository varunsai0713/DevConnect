import { apiRequest, isJwtTokenValid } from '../api/client';

const VAPID_PUBLIC_KEY = import.meta.env.VITE_VAPID_PUBLIC_KEY;

function getApplicationServerKey(base64String) {
    const padding = '='.repeat((4 - base64String.length % 4) % 4);
    const base64 = (base64String + padding)
        .replace(/-/g, '+')
        .replace(/_/g, '/');

    const rawData = window.atob(base64);

    return Uint8Array.from(
        Array.from(rawData, character => character.charCodeAt(0))
    );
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

export async function enablePushNotifications() {
    checkBrowserSupport();

    const token = localStorage.getItem('dc_auth_token');

    if (!isJwtTokenValid(token)) {
        throw new Error('Please sign in with your account before enabling notifications.');
    }

    if (!VAPID_PUBLIC_KEY) {
        throw new Error('VAPID public key is missing from the frontend configuration.');
    }

    // Request permission directly from the user's button click.
    const permission = Notification.permission === 'granted'
        ? 'granted'
        : await Notification.requestPermission();

    if (permission !== 'granted') {
        throw new Error('Notification permission was not granted.');
    }

    const registration = await navigator.serviceWorker.register(
        '/service-worker.js',
        { scope: '/' }
    );

    await navigator.serviceWorker.ready;

    let subscription = await registration.pushManager.getSubscription();

    if (!subscription) {
        subscription = await registration.pushManager.subscribe({
            userVisibleOnly: true,
            applicationServerKey: getApplicationServerKey(VAPID_PUBLIC_KEY)
        });
    }

    const subscriptionData = subscription.toJSON();

    if (!subscriptionData.keys?.p256dh || !subscriptionData.keys?.auth) {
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

    return subscription;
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

    // Remove the server record before unsubscribing in the browser.
    await apiRequest('/push/unsubscribe', {
        method: 'POST',
        body: {
            endpoint: subscription.endpoint
        }
    });

    await subscription.unsubscribe();
}

export async function hasActivePushSubscription() {
    if (!('serviceWorker' in navigator)) {
        return false;
    }

    const registration = await navigator.serviceWorker.getRegistration('/');
    if (!registration) {
        return false;
    }

    const subscription = await registration.pushManager.getSubscription();
    return Boolean(subscription);
}