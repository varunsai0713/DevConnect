const ISO_NO_TZ_REGEX = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?$/;

/**
 * Parses an ISO-8601 timestamp string or epoch value into a Date object.
 * Backend timestamps are stored as UTC instants. If a legacy timestamp string
 * lacks a timezone indicator ('Z' or '+/-HH:MM'), it is explicitly treated as UTC
 * rather than local time to avoid browser timezone offset bugs.
 */
export function parseUtcTimestamp(value) {
  if (!value) return null;
  if (value instanceof Date) {
    return Number.isNaN(value.getTime()) ? null : value;
  }
  if (typeof value === 'number') {
    const d = new Date(value);
    return Number.isNaN(d.getTime()) ? null : d;
  }
  if (typeof value !== 'string') return null;

  const trimmed = value.trim();
  if (!trimmed) return null;

  const normalized = ISO_NO_TZ_REGEX.test(trimmed) ? `${trimmed}Z` : trimmed;
  const parsed = new Date(normalized);
  return Number.isNaN(parsed.getTime()) ? null : parsed;
}

/**
 * Returns local calendar day key (YYYY-MM-DD in the viewer's browser timezone)
 * for grouping messages with day separators.
 */
export function getLocalDayKey(value, timeZone = undefined) {
  const date = parseUtcTimestamp(value);
  if (!date) return '';

  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(date);

  const year = parts.find((p) => p.type === 'year')?.value;
  const month = parts.find((p) => p.type === 'month')?.value;
  const day = parts.find((p) => p.type === 'day')?.value;
  return `${year}-${month}-${day}`;
}

/**
 * Formats message bubble time in the viewer's browser local timezone (e.g. "03:45 PM").
 */
export function formatMessageTime(value, timeZone = undefined) {
  const date = parseUtcTimestamp(value);
  if (!date) return '';
  return new Intl.DateTimeFormat(undefined, {
    timeZone,
    hour: '2-digit',
    minute: '2-digit',
  }).format(date);
}

/**
 * Formats sidebar conversation preview timestamp:
 * - Today -> local HH:MM
 * - Yesterday -> "Yesterday"
 * - Earlier -> local "Dec 8" (or with year if different calendar year)
 */
export function formatSidebarTime(value, now = new Date(), timeZone = undefined) {
  const date = parseUtcTimestamp(value);
  if (!date) return '';

  const targetKey = getLocalDayKey(date, timeZone);
  const todayKey = getLocalDayKey(now, timeZone);
  const yesterdayRef = new Date(now.getTime() - 24 * 60 * 60 * 1000);
  const yesterdayKey = getLocalDayKey(yesterdayRef, timeZone);

  if (targetKey === todayKey) {
    return formatMessageTime(date, timeZone);
  }
  if (targetKey === yesterdayKey) {
    return 'Yesterday';
  }

  const sameYear = targetKey.slice(0, 4) === todayKey.slice(0, 4);
  return new Intl.DateTimeFormat(undefined, {
    timeZone,
    month: 'short',
    day: 'numeric',
    ...(sameYear ? {} : { year: 'numeric' }),
  }).format(date);
}

/**
 * Formats chat date-separator divider ("Today", "Yesterday", or full date).
 */
export function formatDateSeparator(value, now = new Date(), timeZone = undefined) {
  const date = parseUtcTimestamp(value);
  if (!date) return '';

  const targetKey = getLocalDayKey(date, timeZone);
  const todayKey = getLocalDayKey(now, timeZone);
  const yesterdayRef = new Date(now.getTime() - 24 * 60 * 60 * 1000);
  const yesterdayKey = getLocalDayKey(yesterdayRef, timeZone);

  if (targetKey === todayKey) return 'Today';
  if (targetKey === yesterdayKey) return 'Yesterday';

  const sameYear = targetKey.slice(0, 4) === todayKey.slice(0, 4);
  return new Intl.DateTimeFormat(undefined, {
    timeZone,
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    ...(sameYear ? {} : { year: 'numeric' }),
  }).format(date);
}

/**
 * Full localized timestamp for hover tooltips.
 */
export function formatFullTimestamp(value, timeZone = undefined) {
  const date = parseUtcTimestamp(value);
  if (!date) return '';
  return new Intl.DateTimeFormat(undefined, {
    timeZone,
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    timeZoneName: 'short',
  }).format(date);
}
