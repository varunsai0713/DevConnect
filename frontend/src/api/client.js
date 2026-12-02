const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '/api';

export function isJwtTokenValid(token) {
  if (!token || typeof token !== 'string') return false;
  if (token.startsWith('local_') || token.startsWith('oauth_') || token.startsWith('mock_')) {
    return false;
  }
  const parts = token.split('.');
  if (parts.length !== 3) return false;
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const payload = JSON.parse(atob(base64));
    if (payload?.exp && payload.exp * 1000 <= Date.now()) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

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
    const error = new Error(payload?.message || payload?.error || `Request failed (${response.status})`);
    error.status = response.status;
    throw error;
  }

  return payload;
}
