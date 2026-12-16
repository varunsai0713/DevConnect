import React, { useEffect, useState } from 'react';
import {
    enablePushNotifications,
    disablePushNotifications,
    hasActivePushSubscription
} from '../utils/pushNotifications';

export default function PushNotificationSettings() {
    const [enabled, setEnabled] = useState(false);
    const [loading, setLoading] = useState(false);
    const [message, setMessage] = useState('');

    useEffect(() => {
        let active = true;

        hasActivePushSubscription()
            .then((value) => {
                if (active) setEnabled(value);
            })
            .catch(() => {
                if (active) setEnabled(false);
            });

        return () => {
            active = false;
        };
    }, []);

    const handleToggle = async () => {
        setLoading(true);
        setMessage('');

        try {
            if (enabled) {
                await disablePushNotifications();
                setEnabled(false);
                setMessage('Notifications disabled on this device.');
            } else {
                await enablePushNotifications();
                setEnabled(true);
                setMessage('Notifications enabled on this device.');
            }
        } catch (error) {
            setMessage(error.message || 'Unable to update notification settings.');
        } finally {
            setLoading(false);
        }
    };

    return (
        <div className="px-1 py-1">
            <button
                type="button"
                onClick={handleToggle}
                disabled={loading}
                className="w-full flex items-center gap-2.5 px-3 py-2 text-xs text-indigo-300 hover:text-white hover:bg-slate-800/70 rounded-lg transition text-left disabled:opacity-50"
            >
                <span aria-hidden="true">{enabled ? '🔔' : '🔕'}</span>
                <span>
                    {loading
                        ? 'Updating notifications...'
                        : enabled
                            ? 'Disable Notifications'
                            : 'Enable Notifications'}
                </span>
            </button>

            {message && (
                <p
                    role="status"
                    aria-live="polite"
                    className="px-3 py-1 text-[10px] text-slate-400 break-words"
                >
                    {message}
                </p>
            )}
        </div>
    );
}