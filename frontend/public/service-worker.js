self.addEventListener('install', (event) => {
    event.waitUntil(self.skipWaiting());
});

self.addEventListener('activate', (event) => {
    event.waitUntil(self.clients.claim());
});

self.addEventListener('push', (event) => {
    let data = {};

    try {
        data = event.data ? event.data.json() : {};
    } catch {
        data = {
            title: 'DevConnect',
            body: 'You received a new direct message.'
        };
    }

    const title = data.title || 'DevConnect';
    const targetUrl = typeof data.url === 'string' && data.url ? data.url : '/messages';
    const tag = typeof data.tag === 'string' && data.tag
        ? data.tag
        : 'devconnect-direct-message';

    const options = {
        body: data.body || 'You received a new direct message.',
        icon: '/favicon.svg',
        badge: '/favicon.svg',
        tag,
        renotify: true,
        vibrate: [200, 100, 200],
        data: {
            url: targetUrl
        }
    };

    event.waitUntil(
        self.registration.showNotification(title, options)
    );
});

self.addEventListener('notificationclick', (event) => {
    event.notification.close();

    event.waitUntil((async () => {
        let targetUrl;

        try {
            targetUrl = new URL(
                event.notification.data?.url || '/messages',
                self.location.origin
            );

            if (targetUrl.origin !== self.location.origin) {
                targetUrl = new URL('/messages', self.location.origin);
            }
        } catch {
            targetUrl = new URL('/messages', self.location.origin);
        }

        const windows = await self.clients.matchAll({
            type: 'window',
            includeUncontrolled: true
        });

        for (const client of windows) {
            try {
                if (new URL(client.url).origin === self.location.origin) {
                    if ('navigate' in client && typeof client.navigate === 'function') {
                        await client.navigate(targetUrl.href);
                    }
                    if ('focus' in client && typeof client.focus === 'function') {
                        return client.focus();
                    }
                    return;
                }
            } catch {
                // Continue checking remaining window clients
            }
        }

        return self.clients.openWindow(targetUrl.href);
    })());
});
