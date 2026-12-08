export function getWsCandidates() {
  if (import.meta.env.VITE_WS_URL) {
    return [import.meta.env.VITE_WS_URL];
  }

  const apiBase = import.meta.env.VITE_API_BASE_URL;
  if (apiBase && /^https?:\/\//i.test(apiBase)) {
    try {
      const parsed = new URL(apiBase);
      const wsProto = parsed.protocol === 'https:' ? 'wss:' : 'ws:';
      return [`${wsProto}//${parsed.host}/ws`];
    } catch {
      // Fall through to current window origin
    }
  }

  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const proxyUrl = `${protocol}//${window.location.host}/ws`;
  const wsPort = import.meta.env.VITE_WS_PORT || '8080';
  if (window.location.hostname === 'localhost' || window.location.hostname === '127.0.0.1') {
    return [proxyUrl, `${protocol}//${window.location.hostname}:${wsPort}/ws`];
  }
  return [proxyUrl];
}
