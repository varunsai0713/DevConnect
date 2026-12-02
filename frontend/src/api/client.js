const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '/api';

export async function apiRequest(path, { method = 'GET', body } = {}) {
  const isAuthEndpoint = path.startsWith('/auth/');
  const token = isAuthEndpoint ? null : localStorage.getItem('dc_auth_token');
  const response = await fetch(`${API_BASE_URL}${path}`, {
    method,
    headers: {
      ...(body ? { 'Content-Type': 'application/json' } : {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });

  const responseText = await response.text();
  let payload = null;
  if (responseText) {
    try {
      payload = JSON.parse(responseText);
    } catch {
      const isHtml = responseText.trim().startsWith('<');
      payload = { 
        message: isHtml 
          ? `Backend service returned an invalid response (HTTP ${response.status}).` 
          : responseText 
      };
    }
  }

  if (!response.ok) {
    throw new Error(payload?.message || payload?.error || `Request failed (${response.status})`);
  }

  return payload;
}
