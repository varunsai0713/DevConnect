import test from 'node:test';
import assert from 'node:assert/strict';
import {
  parseUtcTimestamp,
  formatMessageTime,
  formatSidebarTime,
  getLocalDayKey,
  formatDateSeparator,
} from '../src/utils/dateTime.js';
import {
  validateFileClientSide,
  mergeAndSortMessages,
  previewTextForMessage,
  isScrolledNearBottom,
  shouldAutoScrollOnMessagesChange,
} from '../src/utils/messagingHelpers.js';

test('parseUtcTimestamp interprets both Z-suffixed and naive ISO timestamps as UTC instants', () => {
  const withZ = parseUtcTimestamp('2026-12-08T10:15:30Z');
  const withoutZ = parseUtcTimestamp('2026-12-08T10:15:30');
  assert.ok(withZ instanceof Date);
  assert.ok(withoutZ instanceof Date);
  assert.equal(withZ.getTime(), withoutZ.getTime());
  assert.equal(withZ.toISOString(), '2026-12-08T10:15:30.000Z');
});

test('timezone formatting converts UTC instant accurately to arbitrary local timezones without fixed offsets', () => {
  const utc = '2026-12-08T18:30:00Z';
  assert.equal(getLocalDayKey(utc, 'Asia/Kolkata'), '2026-12-09');
  assert.equal(getLocalDayKey(utc, 'America/New_York'), '2026-12-08');

  const istTime = formatMessageTime(utc, 'Asia/Kolkata');
  const nyTime = formatMessageTime(utc, 'America/New_York');
  assert.notEqual(istTime, nyTime);
});

test('date separators show Today, Yesterday, and calendar day changes in viewer timezone', () => {
  const now = new Date('2026-12-08T12:00:00Z');
  assert.equal(formatDateSeparator('2026-12-08T08:00:00Z', now, 'UTC'), 'Today');
  assert.equal(formatDateSeparator('2026-12-07T23:55:00Z', now, 'UTC'), 'Yesterday');
  assert.equal(formatSidebarTime('2026-12-07T15:00:00Z', now, 'UTC'), 'Yesterday');
});

test('mergeAndSortMessages deduplicates WS + REST overlaps and keeps chronological ordering', () => {
  const merged = mergeAndSortMessages(
    [
      { id: 10, clientMessageId: 'c1', content: 'First', createdAt: '2026-12-08T10:00:00Z' },
      { id: null, clientMessageId: 'c2', content: 'Second', createdAt: '2026-12-08T10:01:00Z' },
    ],
    [
      { id: 11, clientMessageId: 'c2', content: 'Second', createdAt: '2026-12-08T10:01:00Z' },
      { id: 10, clientMessageId: 'c1', content: 'First', createdAt: '2026-12-08T10:00:00Z' },
      { id: 12, clientMessageId: 'c3', content: 'Third', createdAt: '2026-12-08T10:02:00Z' },
    ]
  );

  assert.equal(merged.length, 3);
  assert.deepEqual(
    merged.map((m) => m.id),
    [10, 11, 12]
  );
});

test('validateFileClientSide enforces allowed image, video, document types and limits', () => {
  assert.equal(validateFileClientSide({ name: 'photo.png', size: 1024 }), '');
  assert.equal(validateFileClientSide({ name: 'clip.mp4', size: 1024 * 1024 }), '');
  assert.equal(validateFileClientSide({ name: 'spec.pdf', size: 2048 }), '');
  assert.match(validateFileClientSide({ name: 'malware.exe', size: 512 }), /Unsupported file/i);
  assert.match(validateFileClientSide({ name: 'huge.png', size: 11 * 1024 * 1024 }), /10 MB/);
});

test('previewTextForMessage shows attachment label when text is empty', () => {
  assert.equal(
    previewTextForMessage({ content: '', attachments: [{ category: 'IMAGE', originalFilename: 'a.png' }] }),
    'Photo'
  );
  assert.equal(
    previewTextForMessage({ content: '', attachments: [{ category: 'DOCUMENT', originalFilename: 'design.pdf' }] }),
    'Document: design.pdf'
  );
  assert.equal(
    previewTextForMessage({ content: 'Caption here', attachments: [{ category: 'IMAGE' }] }),
    'Caption here'
  );
});

test('isScrolledNearBottom detects when viewer is near latest messages vs reading older history', () => {
  assert.equal(isScrolledNearBottom({ scrollHeight: 500, scrollTop: 0, clientHeight: 600 }), true);
  assert.equal(isScrolledNearBottom({ scrollHeight: 2000, scrollTop: 1400, clientHeight: 500 }), true);
  assert.equal(isScrolledNearBottom({ scrollHeight: 2000, scrollTop: 1200, clientHeight: 500 }), false);
});

test('shouldAutoScrollOnMessagesChange preserves scroll position for older history and incoming messages when scrolled up', () => {
  assert.equal(shouldAutoScrollOnMessagesChange({ scrollIntent: 'force-bottom', isNearBottom: false }), true);
  assert.equal(shouldAutoScrollOnMessagesChange({ scrollIntent: 'if-near-bottom', isNearBottom: true }), true);
  assert.equal(shouldAutoScrollOnMessagesChange({ scrollIntent: 'if-near-bottom', isNearBottom: false }), false);
  assert.equal(shouldAutoScrollOnMessagesChange({ scrollIntent: 'preserve-prepend', isNearBottom: false }), false);
  assert.equal(shouldAutoScrollOnMessagesChange({ scrollIntent: 'none', isNearBottom: true }), false);
});
