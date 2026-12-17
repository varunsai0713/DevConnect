import { parseUtcTimestamp } from './dateTime.js';

export const IMAGE_EXTENSIONS = new Set(['jpg', 'jpeg', 'png', 'webp']);
export const VIDEO_EXTENSIONS = new Set(['mp4', 'webm']);
export const DOCUMENT_EXTENSIONS = new Set(['pdf', 'doc', 'docx', 'txt', 'xls', 'xlsx', 'pptx']);

export const MAX_IMAGE_BYTES = 10 * 1024 * 1024;
export const MAX_VIDEO_BYTES = 25 * 1024 * 1024;
export const MAX_DOCUMENT_BYTES = 15 * 1024 * 1024;

export function getFileExtension(filename) {
  if (!filename || typeof filename !== 'string') return '';
  const idx = filename.lastIndexOf('.');
  return idx >= 0 && idx < filename.length - 1 ? filename.slice(idx + 1).toLowerCase() : '';
}

export function validateFileClientSide(file) {
  if (!file) return 'Please choose a file.';
  if (file.size <= 0) return `"${file.name}" is empty.`;
  const ext = getFileExtension(file.name);
  if (IMAGE_EXTENSIONS.has(ext)) {
    if (file.size > MAX_IMAGE_BYTES) {
      return `"${file.name}" exceeds the 10 MB image limit.`;
    }
    return '';
  }
  if (VIDEO_EXTENSIONS.has(ext)) {
    if (file.size > MAX_VIDEO_BYTES) {
      return `"${file.name}" exceeds the 25 MB video limit.`;
    }
    return '';
  }
  if (DOCUMENT_EXTENSIONS.has(ext)) {
    if (file.size > MAX_DOCUMENT_BYTES) {
      return `"${file.name}" exceeds the 15 MB document limit.`;
    }
    return '';
  }
  return `Unsupported file ".${ext || 'unknown'}". Allowed: JPG, JPEG, PNG, WebP, MP4, WebM, PDF, DOC, DOCX, TXT, XLS, XLSX, PPTX.`;
}

export function mergeAndSortMessages(existingList, incomingList) {
  const map = new Map();
  for (const item of existingList || []) {
    if (!item) continue;
    const key = item.id ? `id:${item.id}` : `cid:${item.clientMessageId}`;
    map.set(key, item);
  }
  for (const item of incomingList || []) {
    if (!item) continue;
    const key = item.id ? `id:${item.id}` : `cid:${item.clientMessageId}`;
    if (item.clientMessageId) {
      const pendingKey = `cid:${item.clientMessageId}`;
      if (map.has(pendingKey) && item.id) {
        map.delete(pendingKey);
      }
    }
    map.set(key, item);
  }
  return Array.from(map.values()).sort((a, b) => {
    const ta = parseUtcTimestamp(a.createdAt)?.getTime() ?? 0;
    const tb = parseUtcTimestamp(b.createdAt)?.getTime() ?? 0;
    if (ta !== tb) return ta - tb;
    return (a.id || 0) - (b.id || 0);
  });
}

export function previewTextForMessage(msg) {
  if (msg?.content && msg.content.trim()) return msg.content;
  const firstAtt = msg?.attachments?.[0];
  if (!firstAtt) return '';
  if (firstAtt.category === 'IMAGE') return 'Photo';
  if (firstAtt.category === 'VIDEO') return 'Video';
  return `Document: ${firstAtt.originalFilename}`;
}

export const DEFAULT_NEAR_BOTTOM_THRESHOLD_PX = 120;

export function isScrolledNearBottom(metrics, thresholdPx = DEFAULT_NEAR_BOTTOM_THRESHOLD_PX) {
  if (!metrics) return true;
  const scrollHeight = Number(metrics.scrollHeight) || 0;
  const scrollTop = Number(metrics.scrollTop) || 0;
  const clientHeight = Number(metrics.clientHeight) || 0;
  if (scrollHeight <= clientHeight) return true;
  return scrollHeight - scrollTop - clientHeight <= thresholdPx;
}

export function shouldAutoScrollOnMessagesChange({ scrollIntent, isNearBottom }) {
  if (scrollIntent === 'none' || scrollIntent === 'preserve-prepend') {
    return false;
  }
  if (scrollIntent === 'force-bottom' || scrollIntent === 'open-bottom') {
    return true;
  }
  if (scrollIntent === 'if-near-bottom') {
    return Boolean(isNearBottom);
  }
  return false;
}
