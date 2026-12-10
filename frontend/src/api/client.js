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

export function resizeImageFileToDataUrl(file, maxDim = 200) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Failed to read image file.'));
    reader.onload = (event) => {
      const img = new Image();
      img.onerror = () => reject(new Error('Invalid image file.'));
      img.onload = () => {
        const canvas = document.createElement('canvas');
        let { width, height } = img;
        if (width > height) {
          if (width > maxDim) {
            height = Math.round((height * maxDim) / width);
            width = maxDim;
          }
        } else if (height > maxDim) {
          width = Math.round((width * maxDim) / height);
          height = maxDim;
        }
        canvas.width = width;
        canvas.height = height;
        const ctx = canvas.getContext('2d');
        ctx.drawImage(img, 0, 0, width, height);
        resolve(canvas.toDataURL('image/jpeg', 0.85));
      };
      img.src = event.target.result;
    };
    reader.readAsDataURL(file);
  });
}

export async function apiRequest(path, { method = 'GET', body, signal } = {}) {
  const isAuthEndpoint = path.startsWith('/auth/');
  const token = isAuthEndpoint ? null : localStorage.getItem('dc_auth_token');
  const response = await fetch(`${API_BASE_URL}${path}`, {
    method,
    signal,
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
    error.data = payload;
    throw error;
  }

  return payload;
}

export function buildAttachmentEndpoint(downloadUrl, inline = false) {
  if (!downloadUrl) return '';
  const suffix = inline ? (downloadUrl.includes('?') ? '&inline=true' : '?inline=true') : '';
  if (/^https?:\/\//i.test(downloadUrl)) {
    return `${downloadUrl}${suffix}`;
  }
  const normalizedPath = downloadUrl.startsWith('/api/')
    ? downloadUrl.slice(4)
    : downloadUrl.startsWith('/')
      ? downloadUrl
      : `/${downloadUrl}`;
  return `${API_BASE_URL}${normalizedPath}${suffix}`;
}

export function uploadConversationAttachment(conversationId, file, { onProgress, onCancelReady } = {}) {
  return new Promise((resolve, reject) => {
    const token = localStorage.getItem('dc_auth_token');
    const xhr = new XMLHttpRequest();
    const formData = new FormData();
    formData.append('file', file);

    xhr.open('POST', `${API_BASE_URL}/messages/conversations/${conversationId}/attachments`);
    if (token) {
      xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    }

    if (typeof onCancelReady === 'function') {
      onCancelReady(() => xhr.abort());
    }

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && typeof onProgress === 'function') {
        const percent = Math.min(99, Math.round((event.loaded / event.total) * 100));
        onProgress(percent);
      }
    };

    xhr.onload = () => {
      let payload = null;
      try {
        payload = xhr.responseText ? JSON.parse(xhr.responseText) : null;
      } catch {
        payload = null;
      }

      if (xhr.status >= 200 && xhr.status < 300) {
        if (typeof onProgress === 'function') onProgress(100);
        resolve(payload);
      } else {
        const message = payload?.message || payload?.error || `Upload failed (${xhr.status})`;
        const error = new Error(message);
        error.status = xhr.status;
        reject(error);
      }
    };

    xhr.onerror = () => {
      reject(new Error('Network error while uploading attachment.'));
    };

    xhr.onabort = () => {
      const error = new Error('Upload cancelled.');
      error.aborted = true;
      reject(error);
    };

    xhr.send(formData);
  });
}

export async function fetchAuthenticatedBlobUrl(downloadUrl, inline = true, signal) {
  const token = localStorage.getItem('dc_auth_token');
  const url = buildAttachmentEndpoint(downloadUrl, inline);
  const response = await fetch(url, {
    method: 'GET',
    signal,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
  });

  if (!response.ok) {
    throw new Error(`Unable to load attachment (${response.status})`);
  }

  const blob = await response.blob();
  return {
    objectUrl: URL.createObjectURL(blob),
    contentType: blob.type || response.headers.get('content-type') || 'application/octet-stream',
  };
}

export async function downloadAuthenticatedAttachment(downloadUrl, filename) {
  const { objectUrl } = await fetchAuthenticatedBlobUrl(downloadUrl, false);
  try {
    const link = document.createElement('a');
    link.href = objectUrl;
    link.download = filename || 'attachment';
    document.body.appendChild(link);
    link.click();
    link.remove();
  } finally {
    setTimeout(() => URL.revokeObjectURL(objectUrl), 1500);
  }
}
