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
            body: 'You received a new notification.'
        };
    }

    const title = data.title || 'DevConnect';
    const options = {
        body: data.body || 'You received a new notification.',
        data: {
            url: data.url || '/messages'
        },
        tag: 'devconnect-direct-message'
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
            if (new URL(client.url).origin === self.location.origin) {
                if ('navigate' in client) {
                    await client.navigate(targetUrl.href);
                }
                return client.focus();
            }
        }

        return self.clients.openWindow(targetUrl.href);
    })());
});