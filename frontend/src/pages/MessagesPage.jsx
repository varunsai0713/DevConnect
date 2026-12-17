import React, { useState, useEffect, useLayoutEffect, useRef, useCallback } from 'react';
import { useSearchParams, Link } from 'react-router-dom';
import { Client } from '@stomp/stompjs';
import {
  MessageSquare,
  Search,
  Send,
  ArrowLeft,
  RefreshCw,
  AlertTriangle,
  Check,
  CheckCheck,
  Users,
  Wifi,
  WifiOff,
  X,
  Plus,
  Image as ImageIcon,
  FileText,
  Film,
  Loader2,
  Download,
} from 'lucide-react';
import {
  apiRequest,
  isJwtTokenValid,
  uploadConversationAttachment,
  downloadAuthenticatedAttachment,
} from '../api/client';
import { getWsCandidates } from '../utils/wsClient';
import {
  parseUtcTimestamp,
  formatMessageTime,
  formatSidebarTime,
  getLocalDayKey,
  formatDateSeparator,
  formatFullTimestamp,
} from '../utils/dateTime';
import {
  IMAGE_EXTENSIONS,
  VIDEO_EXTENSIONS,
  getFileExtension,
  validateFileClientSide,
  mergeAndSortMessages,
  previewTextForMessage,
  isScrolledNearBottom,
  shouldAutoScrollOnMessagesChange,
} from '../utils/messagingHelpers';
import { useDevConnect } from '../context/DevConnectContext';
import UserAvatar from '../components/UserAvatar';
import ErrorBoundary from '../components/ErrorBoundary';
import AttachmentMessageItem, { formatFileSize } from '../components/AttachmentMessageItem';

function MessagesWorkspace() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { currentUser, refreshUnreadDmCount, setUnreadDmCount } = useDevConnect();

  const [conversations, setConversations] = useState([]);
  const [connections, setConnections] = useState([]);
  const [searchTerm, setSearchTerm] = useState('');
  const [isLoadingConversations, setIsLoadingConversations] = useState(true);
  const [sidebarError, setSidebarError] = useState('');

  const [activeConversationId, setActiveConversationId] = useState(() => {
    const fromUrl = Number(searchParams.get('conversationId'));
    return Number.isFinite(fromUrl) && fromUrl > 0 ? fromUrl : null;
  });

  const [messages, setMessages] = useState([]);
  const [isLoadingMessages, setIsLoadingMessages] = useState(false);
  const [historyError, setHistoryError] = useState('');
  const [isLoadingOlder, setIsLoadingOlder] = useState(false);
  const [hasMoreOlder, setHasMoreOlder] = useState(false);

  const [composerText, setComposerText] = useState('');
  const [stagedAttachments, setStagedAttachments] = useState([]);
  const [isAttachMenuOpen, setIsAttachMenuOpen] = useState(false);
  const [previewModal, setPreviewModal] = useState(null); // { attachment, objectUrl, revokeOnClose }

  const [isSending, setIsSending] = useState(false);
  const [error, setError] = useState('');
  const [typingPeerName, setTypingPeerName] = useState('');
  const [stompConnected, setStompConnected] = useState(false);

  const stompClientRef = useRef(null);
  const activeConvIdRef = useRef(activeConversationId);
  const searchParamsRef = useRef(searchParams);
  const messagesRef = useRef(messages);
  const historyFetchSeqRef = useRef(0);
  const historyAbortRef = useRef(null);
  const messagesContainerRef = useRef(null);
  const isNearBottomRef = useRef(true);
  const pendingScrollRef = useRef(null);
  const typingTimerRef = useRef(null);
  const lastTypingSentAtRef = useRef(0);
  const attachMenuContainerRef = useRef(null);
  const mediaInputRef = useRef(null);
  const docInputRef = useRef(null);
  const stagedAttachmentsRef = useRef(stagedAttachments);
  const pendingSendRef = useRef(null);

  activeConvIdRef.current = activeConversationId;
  searchParamsRef.current = searchParams;
  messagesRef.current = messages;
  stagedAttachmentsRef.current = stagedAttachments;

  const activeConversation = conversations.find((c) => c.id === activeConversationId) || null;

  // Cleanup preview object URLs when staged attachments unmount
  useEffect(() => {
    return () => {
      for (const item of stagedAttachmentsRef.current) {
        if (item.localPreviewUrl) {
          URL.revokeObjectURL(item.localPreviewUrl);
        }
        if (typeof item.cancelUpload === 'function') {
          item.cancelUpload();
        }
      }
    };
  }, []);

  const loadSidebarData = useCallback(async ({ preserveActive = true } = {}) => {
    setSidebarError('');
    try {
      const [convList, connList] = await Promise.all([
        apiRequest('/messages/conversations'),
        apiRequest('/connections'),
      ]);
      const normalizedConvs = Array.isArray(convList) ? convList : [];
      setConversations(normalizedConvs);
      setConnections(Array.isArray(connList) ? connList : []);

      const totalUnread = normalizedConvs.reduce((acc, c) => acc + (c.unreadCount || 0), 0);
      setUnreadDmCount(totalUnread);

      setActiveConversationId((prevId) => {
        if (preserveActive && prevId && normalizedConvs.some((c) => c.id === prevId)) {
          return prevId;
        }
        const urlId = Number(searchParamsRef.current.get('conversationId'));
        if (urlId && normalizedConvs.some((c) => c.id === urlId)) {
          return urlId;
        }
        if (preserveActive && prevId) {
          return prevId;
        }
        return normalizedConvs[0]?.id || null;
      });
    } catch (err) {
      setSidebarError(err?.message || 'Unable to load direct conversations.');
    } finally {
      setIsLoadingConversations(false);
    }
  }, [setUnreadDmCount]);

  useEffect(() => {
    loadSidebarData({ preserveActive: false });
  }, [loadSidebarData]);

  // Sync URL query param if navigated here with ?conversationId=...
  useEffect(() => {
    const paramId = Number(searchParams.get('conversationId'));
    if (Number.isFinite(paramId) && paramId > 0 && paramId !== activeConvIdRef.current) {
      setActiveConversationId(paramId);
    }
  }, [searchParams]);

  const markConversationRead = useCallback(
    async (convId) => {
      if (!convId) return;
      try {
        const res = await apiRequest(`/messages/conversations/${convId}/read`, { method: 'POST' });
        setConversations((prev) =>
          prev.map((c) => (c.id === convId ? { ...c, unreadCount: 0 } : c))
        );
        if (typeof res?.totalUnreadCount === 'number') {
          setUnreadDmCount(res.totalUnreadCount);
        } else {
          refreshUnreadDmCount();
        }
      } catch {
        // Non-blocking read receipt sync
      }
    },
    [refreshUnreadDmCount, setUnreadDmCount]
  );

  const loadConversationHistory = useCallback(
    async (convId) => {
      if (!convId) {
        setMessages([]);
        setHasMoreOlder(false);
        setHistoryError('');
        setIsLoadingMessages(false);
        return;
      }

      if (historyAbortRef.current) {
        historyAbortRef.current.abort();
      }
      const controller = new AbortController();
      historyAbortRef.current = controller;
      const requestSeq = ++historyFetchSeqRef.current;

      setIsLoadingMessages(true);
      setHistoryError('');
      setError('');
      setTypingPeerName('');
      isNearBottomRef.current = true;
      pendingScrollRef.current = null;
      setMessages([]);
      setHasMoreOlder(false);

      try {
        const data = await apiRequest(
          `/messages/conversations/${convId}/messages?limit=30`,
          { signal: controller.signal }
        );
        if (requestSeq !== historyFetchSeqRef.current || activeConvIdRef.current !== convId) {
          return;
        }
        const list = Array.isArray(data) ? data : [];
        isNearBottomRef.current = true;
        pendingScrollRef.current = { type: 'force-bottom', behavior: 'auto' };
        setMessages(mergeAndSortMessages([], list));
        setHasMoreOlder(list.length >= 30);
        markConversationRead(convId);
      } catch (err) {
        if (err?.name === 'AbortError' || requestSeq !== historyFetchSeqRef.current) {
          return;
        }
        setHistoryError(err?.message || 'Unable to load conversation messages.');
      } finally {
        if (requestSeq === historyFetchSeqRef.current && activeConvIdRef.current === convId) {
          setIsLoadingMessages(false);
        }
      }
    },
    [markConversationRead]
  );

  // Fetch initial history whenever activeConversationId changes
  useEffect(() => {
    loadConversationHistory(activeConversationId);
    return () => {
      if (historyAbortRef.current) {
        historyAbortRef.current.abort();
      }
    };
  }, [activeConversationId, loadConversationHistory]);

  // Missed-message delta sync after reconnect / window focus / visibility change
  const syncMissedMessages = useCallback(async () => {
    const convId = activeConvIdRef.current;
    if (!convId || !isJwtTokenValid(localStorage.getItem('dc_auth_token'))) {
      return;
    }

    try {
      const currentList = messagesRef.current || [];
      let lastServerId = 0;
      for (const item of currentList) {
        if (item?.id && item.id > lastServerId) {
          lastServerId = item.id;
        }
      }

      const endpoint = lastServerId > 0
        ? `/messages/conversations/${convId}/messages?after=${lastServerId}&limit=50`
        : `/messages/conversations/${convId}/messages?limit=30`;

      const missed = await apiRequest(endpoint);
      if (activeConvIdRef.current !== convId) return;

      const list = Array.isArray(missed) ? missed : [];
      if (list.length > 0) {
        const container = messagesContainerRef.current;
        const nearBottom = container ? isScrolledNearBottom(container) : isNearBottomRef.current;
        isNearBottomRef.current = nearBottom;
        pendingScrollRef.current = nearBottom
          ? { type: 'if-near-bottom', behavior: 'smooth' }
          : { type: 'none' };
        setMessages((prev) => mergeAndSortMessages(prev, list));
        const hasIncomingFromPeer = list.some(
          (m) => String(m.senderId) !== String(currentUser?.id)
        );
        if (hasIncomingFromPeer) {
          markConversationRead(convId);
        }
      }
    } catch {
      // Non-fatal sync attempt
    }
  }, [currentUser?.id, markConversationRead]);

  const handleMessagesScroll = () => {
    const container = messagesContainerRef.current;
    if (!container) return;
    isNearBottomRef.current = isScrolledNearBottom(container);
  };

  // Scroll only the message-history container based on user intent and current scroll position
  useLayoutEffect(() => {
    const container = messagesContainerRef.current;
    const intent = pendingScrollRef.current;
    pendingScrollRef.current = null;
    if (!container || !intent) return;

    if (intent.type === 'preserve-prepend') {
      const heightDiff = container.scrollHeight - intent.prevScrollHeight;
      if (heightDiff > 0) {
        container.scrollTop = intent.prevScrollTop + heightDiff;
      }
      isNearBottomRef.current = isScrolledNearBottom(container);
      return;
    }

    if (
      shouldAutoScrollOnMessagesChange({
        scrollIntent: intent.type,
        isNearBottom: isNearBottomRef.current,
      })
    ) {
      if (intent.behavior === 'smooth' && typeof container.scrollTo === 'function') {
        container.scrollTo({ top: container.scrollHeight, behavior: 'smooth' });
      } else {
        container.scrollTop = container.scrollHeight;
      }
      isNearBottomRef.current = true;
    }
  }, [messages, activeConversationId]);

  const appendMessageAndUpdateSidebar = useCallback(
    (incoming) => {
      if (!incoming?.id) return;

      const isActive = activeConvIdRef.current === incoming.conversationId;
      const isFromSelf = String(incoming.senderId) === String(currentUser?.id);

      if (isActive) {
        if (isFromSelf) {
          isNearBottomRef.current = true;
          pendingScrollRef.current = { type: 'force-bottom', behavior: 'smooth' };
        } else {
          const container = messagesContainerRef.current;
          const nearBottom = container ? isScrolledNearBottom(container) : isNearBottomRef.current;
          isNearBottomRef.current = nearBottom;
          pendingScrollRef.current = nearBottom
            ? { type: 'if-near-bottom', behavior: 'smooth' }
            : { type: 'none' };
        }
        setMessages((prev) => mergeAndSortMessages(prev, [incoming]));
        if (!isFromSelf) {
          markConversationRead(incoming.conversationId);
        }
      }

      setConversations((prev) => {
        const exists = prev.some((c) => c.id === incoming.conversationId);
        if (!exists) {
          loadSidebarData({ preserveActive: true });
          return prev;
        }
        const updated = prev.map((c) => {
          if (c.id !== incoming.conversationId) return c;
          const nextUnread = isActive || isFromSelf ? 0 : (c.unreadCount || 0) + 1;
          return {
            ...c,
            lastMessagePreview: previewTextForMessage(incoming),
            lastMessageAt: incoming.createdAt,
            lastMessageSenderId: incoming.senderId,
            unreadCount: nextUnread,
          };
        });
        updated.sort((a, b) => {
          const ta = parseUtcTimestamp(a.lastMessageAt || a.createdAt)?.getTime() ?? 0;
          const tb = parseUtcTimestamp(b.lastMessageAt || b.createdAt)?.getTime() ?? 0;
          return tb - ta;
        });
        const totalUnread = updated.reduce((acc, c) => acc + (c.unreadCount || 0), 0);
        setUnreadDmCount(totalUnread);
        return updated;
      });
    },
    [currentUser?.id, loadSidebarData, markConversationRead, setUnreadDmCount]
  );

  // Store callbacks in refs so STOMP WebSocket client stays rock-solid across conversation switches
  const callbacksRef = useRef({
    appendMessageAndUpdateSidebar,
    loadSidebarData,
    syncMissedMessages,
  });
  callbacksRef.current = {
    appendMessageAndUpdateSidebar,
    loadSidebarData,
    syncMissedMessages,
  };

  // Persistent STOMP WebSocket connection tied strictly to authenticated user lifecycle
  useEffect(() => {
    const token = localStorage.getItem('dc_auth_token');
    if (!currentUser?.id || !isJwtTokenValid(token)) {
      setStompConnected(false);
      return;
    }

    let stopped = false;
    let attemptIndex = 0;
    const wsCandidates = getWsCandidates();

    const client = new Client({
      brokerURL: wsCandidates[0],
      beforeConnect: () => {
        const latestToken = localStorage.getItem('dc_auth_token');
        if (!isJwtTokenValid(latestToken)) {
          stopped = true;
          setStompConnected(false);
          try {
            client.deactivate();
          } catch {
            // Ignore cleanup failure
          }
          return;
        }
        client.brokerURL = wsCandidates[attemptIndex % wsCandidates.length];
        attemptIndex += 1;
        client.connectHeaders = {
          Authorization: `Bearer ${latestToken}`,
        };
      },
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      reconnectDelay: 2500,
      onConnect: () => {
        if (stopped) return;
        setStompConnected(true);
        try {
          client.subscribe('/user/queue/dm', (frame) => {
            try {
              const msg = JSON.parse(frame.body);
              callbacksRef.current.appendMessageAndUpdateSidebar(msg);
            } catch {
              // Ignore malformed frame
            }
          });
          client.subscribe('/user/queue/errors', (frame) => {
            try {
              const errData = JSON.parse(frame.body);
              setError(errData?.message || 'Real-time message rejected.');
            } catch {
              setError(frame.body || 'Real-time message rejected.');
            }
          });
        } catch {
          // Guarded against transient disconnect during connect callback
        }
        // Reconcile any messages received while disconnected / switching
        callbacksRef.current.loadSidebarData({ preserveActive: true });
        callbacksRef.current.syncMissedMessages();
      },
      onDisconnect: () => {
        setStompConnected(false);
      },
      onWebSocketClose: () => {
        if (!stopped) setStompConnected(false);
      },
      onStompError: (frame) => {
        const msg = frame.headers?.message || '';
        if (/invalid or missing jwt|jwt|expired|unauthenticated/i.test(msg)) {
          stopped = true;
          setStompConnected(false);
          try {
            client.deactivate();
          } catch {
            // Ignore
          }
        }
      },
    });

    client.activate();
    stompClientRef.current = client;

    return () => {
      stopped = true;
      setStompConnected(false);
      if (stompClientRef.current === client) {
        stompClientRef.current = null;
      }
      try {
        client.deactivate();
      } catch {
        // Ignore teardown error
      }
    };
  }, [currentUser?.id]);

  // Active conversation STOMP subscriptions (guarded against transient disconnects)
  useEffect(() => {
    const client = stompClientRef.current;
    if (!client || !stompConnected || !client.connected || !activeConversationId) {
      return;
    }

    const subscriptions = [];
    try {
      subscriptions.push(
        client.subscribe(`/topic/dm/${activeConversationId}`, (frame) => {
          try {
            const msg = JSON.parse(frame.body);
            callbacksRef.current.appendMessageAndUpdateSidebar(msg);
          } catch {
            // Ignore parse failure
          }
        })
      );

      subscriptions.push(
        client.subscribe(`/topic/dm/${activeConversationId}/typing`, (frame) => {
          try {
            const event = JSON.parse(frame.body);
            if (String(event?.userId) === String(currentUser?.id)) return;
            if (event?.typing) {
              setTypingPeerName(event.fullName || event.username || 'User');
              clearTimeout(typingTimerRef.current);
              typingTimerRef.current = setTimeout(() => setTypingPeerName(''), 3000);
            } else {
              setTypingPeerName('');
            }
          } catch {
            // Ignore
          }
        })
      );

      subscriptions.push(
        client.subscribe(`/topic/dm/${activeConversationId}/read`, (frame) => {
          try {
            const evt = JSON.parse(frame.body);
            if (evt?.readerUsername && evt.readerUsername !== currentUser?.username) {
              setMessages((prev) =>
                prev.map((m) =>
                  String(m.senderId) === String(currentUser?.id) ? { ...m, read: true } : m
                )
              );
            }
          } catch {
            // Ignore
          }
        })
      );
    } catch {
      // If STOMP disconnected right as effect ran, reconnect handler will resubscribe cleanly
    }

    return () => {
      for (const sub of subscriptions) {
        try {
          if (client.connected) {
            sub.unsubscribe();
          }
        } catch {
          // Safely ignore unsubscribe on closing connection
        }
      }
      clearTimeout(typingTimerRef.current);
    };
  }, [stompConnected, activeConversationId, currentUser?.id, currentUser?.username]);

  // Handle browser visibility, focus, and network online recovery without refreshing page
  useEffect(() => {
    const handleSync = () => {
      if (document.visibilityState === 'visible') {
        callbacksRef.current.loadSidebarData({ preserveActive: true });
        callbacksRef.current.syncMissedMessages();
      }
    };

    window.addEventListener('focus', handleSync);
    window.addEventListener('online', handleSync);
    document.addEventListener('visibilitychange', handleSync);

    return () => {
      window.removeEventListener('focus', handleSync);
      window.removeEventListener('online', handleSync);
      document.removeEventListener('visibilitychange', handleSync);
    };
  }, []);

  // Attachment menu close on Escape and click-outside
  useEffect(() => {
    if (!isAttachMenuOpen) return;

    const handleKeyDown = (e) => {
      if (e.key === 'Escape') {
        setIsAttachMenuOpen(false);
      }
    };
    const handleClickOutside = (e) => {
      if (
        attachMenuContainerRef.current &&
        !attachMenuContainerRef.current.contains(e.target)
      ) {
        setIsAttachMenuOpen(false);
      }
    };

    document.addEventListener('keydown', handleKeyDown);
    document.addEventListener('mousedown', handleClickOutside);
    return () => {
      document.removeEventListener('keydown', handleKeyDown);
      document.removeEventListener('mousedown', handleClickOutside);
    };
  }, [isAttachMenuOpen]);

  const clearStagedAttachmentsForSwitch = useCallback(() => {
    for (const item of stagedAttachmentsRef.current) {
      if (typeof item.cancelUpload === 'function') {
        item.cancelUpload();
      }
      if (item.localPreviewUrl) {
        URL.revokeObjectURL(item.localPreviewUrl);
      }
    }
    setStagedAttachments([]);
    setIsAttachMenuOpen(false);
    pendingSendRef.current = null;
  }, []);

  const handleSelectConversation = (convId) => {
    if (convId === activeConversationId) return;
    clearStagedAttachmentsForSwitch();
    setActiveConversationId(convId);
    setSearchParams({ conversationId: String(convId) });
  };

  const handleStartConversationWithConnection = async (targetUserId) => {
    setError('');
    try {
      const conv = await apiRequest(`/messages/conversations/with/${targetUserId}`, {
        method: 'POST',
      });
      await loadSidebarData({ preserveActive: true });
      handleSelectConversation(conv.id);
    } catch (err) {
      setError(err?.message || 'Unable to start conversation.');
    }
  };

  const handleLoadOlderMessages = async () => {
    if (!activeConversationId || messages.length === 0 || isLoadingOlder) return;
    const oldestId = messages[0]?.id;
    if (!oldestId) return;
    setIsLoadingOlder(true);
    try {
      const older = await apiRequest(
        `/messages/conversations/${activeConversationId}/messages?before=${oldestId}&limit=30`
      );
      const list = Array.isArray(older) ? older : [];
      const container = messagesContainerRef.current;
      pendingScrollRef.current = container
        ? {
            type: 'preserve-prepend',
            prevScrollHeight: container.scrollHeight,
            prevScrollTop: container.scrollTop,
          }
        : { type: 'none' };
      setMessages((prev) => mergeAndSortMessages(list, prev));
      setHasMoreOlder(list.length >= 30);
    } catch (err) {
      setError(err?.message || 'Unable to load older messages.');
    } finally {
      setIsLoadingOlder(false);
    }
  };

  const handleComposerChange = (value) => {
    setComposerText(value);
    const now = Date.now();
    if (
      stompConnected &&
      stompClientRef.current?.connected &&
      activeConversationId &&
      now - lastTypingSentAtRef.current > 1500
    ) {
      lastTypingSentAtRef.current = now;
      try {
        stompClientRef.current.publish({
          destination: `/app/dm/${activeConversationId}/typing`,
          body: JSON.stringify({ typing: value.trim().length > 0 }),
        });
      } catch {
        // Ignore transient STOMP error
      }
    }
  };

  const startAttachmentUpload = useCallback(async (convId, localId, file) => {
    let cancelFn = null;
    try {
      const uploaded = await uploadConversationAttachment(convId, file, {
        onCancelReady: (abortFn) => {
          cancelFn = abortFn;
          setStagedAttachments((prev) =>
            prev.map((item) =>
              item.localId === localId ? { ...item, cancelUpload: abortFn } : item
            )
          );
        },
        onProgress: (percent) => {
          setStagedAttachments((prev) =>
            prev.map((item) =>
              item.localId === localId ? { ...item, progress: percent } : item
            )
          );
        },
      });

      setStagedAttachments((prev) =>
        prev.map((item) =>
          item.localId === localId
            ? {
                ...item,
                status: 'uploaded',
                progress: 100,
                attachment: uploaded,
                cancelUpload: null,
                error: '',
              }
            : item
        )
      );
    } catch (err) {
      if (err?.aborted) {
        return;
      }
      setStagedAttachments((prev) =>
        prev.map((item) =>
          item.localId === localId
            ? {
                ...item,
                status: 'error',
                progress: 0,
                cancelUpload: cancelFn ? null : item.cancelUpload,
                error: err?.message || 'Upload failed.',
              }
            : item
        )
      );
    }
  }, []);

  const handleFilesSelected = (fileList) => {
    setIsAttachMenuOpen(false);
    if (!activeConversationId || !fileList || fileList.length === 0) return;

    const files = Array.from(fileList);
    setError('');

    const availableSlots = Math.max(0, 10 - stagedAttachmentsRef.current.length);
    const chosenFiles = files.slice(0, availableSlots);
    if (files.length > availableSlots) {
      setError('You can attach up to 10 files per message.');
    }

    const convId = activeConversationId;
    for (const file of chosenFiles) {
      const localId = `att_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
      const validationError = validateFileClientSide(file);
      const ext = getFileExtension(file.name);
      const isMedia = IMAGE_EXTENSIONS.has(ext) || VIDEO_EXTENSIONS.has(ext);
      const localPreviewUrl =
        !validationError && isMedia ? URL.createObjectURL(file) : '';

      const newItem = {
        localId,
        file,
        name: file.name,
        extension: ext,
        size: file.size,
        isImage: IMAGE_EXTENSIONS.has(ext),
        isVideo: VIDEO_EXTENSIONS.has(ext),
        localPreviewUrl,
        status: validationError ? 'error' : 'uploading',
        progress: 0,
        attachment: null,
        cancelUpload: null,
        error: validationError,
      };

      setStagedAttachments((prev) => [...prev, newItem]);
      if (!validationError) {
        startAttachmentUpload(convId, localId, file);
      }
    }
  };

  const handleRemoveStagedAttachment = async (item) => {
    if (!item) return;
    if (item.status === 'uploading' && typeof item.cancelUpload === 'function') {
      item.cancelUpload();
    }
    if (item.localPreviewUrl) {
      URL.revokeObjectURL(item.localPreviewUrl);
    }
    setStagedAttachments((prev) => prev.filter((x) => x.localId !== item.localId));

    if (item.status === 'uploaded' && item.attachment?.id && activeConversationId) {
      try {
        await apiRequest(
          `/messages/conversations/${activeConversationId}/attachments/${item.attachment.id}`,
          { method: 'DELETE' }
        );
      } catch {
        // Best-effort cleanup of unattached server object
      }
    }
  };

  const handleSendMessage = async (e) => {
    e.preventDefault();
    if (!activeConversationId || isSending) return;

    const hasUploading = stagedAttachments.some((a) => a.status === 'uploading');
    if (hasUploading) {
      setError('Please wait for attachments to finish uploading or cancel them.');
      return;
    }
    const hasFailed = stagedAttachments.some((a) => a.status === 'error');
    if (hasFailed) {
      setError('Remove failed attachments before sending.');
      return;
    }

    const uploadedAttachments = stagedAttachments.filter(
      (a) => a.status === 'uploaded' && a.attachment?.id
    );
    const attachmentIds = uploadedAttachments.map((a) => a.attachment.id);
    const content = composerText.trim();

    if (!content && attachmentIds.length === 0) return;

    const signature = `${activeConversationId}|${content}|${attachmentIds.join(',')}`;
    let clientMessageId;
    if (pendingSendRef.current?.signature === signature) {
      clientMessageId = pendingSendRef.current.clientMessageId;
    } else {
      clientMessageId = `dm_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
      pendingSendRef.current = { signature, clientMessageId };
    }

    setError('');
    setIsSending(true);

    const finishSuccess = () => {
      pendingSendRef.current = null;
      setComposerText('');
      for (const item of stagedAttachments) {
        if (item.localPreviewUrl) {
          URL.revokeObjectURL(item.localPreviewUrl);
        }
      }
      setStagedAttachments([]);
      if (mediaInputRef.current) mediaInputRef.current.value = '';
      if (docInputRef.current) docInputRef.current.value = '';
    };

    // Always use REST when sending attachments OR when STOMP is disconnected so confirmation is deterministic
    if (attachmentIds.length === 0 && stompConnected && stompClientRef.current?.connected) {
      try {
        isNearBottomRef.current = true;
        pendingScrollRef.current = { type: 'force-bottom', behavior: 'smooth' };
        stompClientRef.current.publish({
          destination: `/app/dm/${activeConversationId}/send`,
          body: JSON.stringify({ content, clientMessageId, attachmentIds: [] }),
        });
        stompClientRef.current.publish({
          destination: `/app/dm/${activeConversationId}/typing`,
          body: JSON.stringify({ typing: false }),
        });
        finishSuccess();
        setIsSending(false);
        return;
      } catch {
        // Fall through cleanly to REST send
      }
    }

    try {
      const saved = await apiRequest(`/messages/conversations/${activeConversationId}/messages`, {
        method: 'POST',
        body: { content, clientMessageId, attachmentIds },
      });
      finishSuccess();
      isNearBottomRef.current = true;
      appendMessageAndUpdateSidebar(saved);
    } catch (err) {
      setError(err?.message || 'Failed to send message. Check your connection and try again.');
    } finally {
      setIsSending(false);
    }
  };

  const closePreviewModal = () => {
    if (previewModal?.revokeOnClose && previewModal?.objectUrl) {
      URL.revokeObjectURL(previewModal.objectUrl);
    }
    setPreviewModal(null);
  };

  const normalizedSearch = searchTerm.trim().toLowerCase();
  const filteredConversations = conversations.filter((conv) => {
    if (!normalizedSearch) return true;
    return (
      (conv.peer?.fullName || '').toLowerCase().includes(normalizedSearch) ||
      (conv.peer?.username || '').toLowerCase().includes(normalizedSearch) ||
      (conv.lastMessagePreview || '').toLowerCase().includes(normalizedSearch)
    );
  });

  const existingPeerIds = new Set(conversations.map((c) => c.peer?.id));
  const connectionsWithoutConv = connections.filter(
    (conn) =>
      !existingPeerIds.has(conn.id) &&
      (!normalizedSearch ||
        (conn.fullName || '').toLowerCase().includes(normalizedSearch) ||
        (conn.username || '').toLowerCase().includes(normalizedSearch))
  );

  const hasUploadingAttachment = stagedAttachments.some((a) => a.status === 'uploading');
  const hasUploadedAttachment = stagedAttachments.some((a) => a.status === 'uploaded');
  const canSubmitComposer =
    !isSending &&
    !hasUploadingAttachment &&
    (composerText.trim().length > 0 || hasUploadedAttachment);

  return (
    <div className="flex-1 h-full min-h-0 flex flex-col md:flex-row overflow-hidden bg-[#020617]">
      {/* LEFT PANEL: Conversations Sidebar */}
      <aside
        className={`${
          activeConversationId ? 'hidden md:flex' : 'flex'
        } w-full md:w-80 lg:w-96 border-r border-slate-800/80 bg-slate-950/70 flex-col shrink-0 h-full min-h-0 overflow-hidden`}
      >
        <div className="p-4 border-b border-slate-800/80 space-y-3">
          <div className="flex items-center justify-between">
            <h1 className="text-base font-black text-white flex items-center gap-2">
              <MessageSquare className="w-4 h-4 text-indigo-400" />
              <span>Messages</span>
            </h1>
            <Link
              to="/people"
              className="text-xs text-indigo-400 hover:text-indigo-300 font-medium inline-flex items-center gap-1"
            >
              <Users className="w-3.5 h-3.5" />
              <span>Find People</span>
            </Link>
          </div>

          <div className="relative">
            <Search className="w-3.5 h-3.5 text-slate-500 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={searchTerm}
              onChange={(e) => setSearchTerm(e.target.value)}
              placeholder="Search conversations..."
              aria-label="Search conversations"
              className="w-full pl-9 pr-8 py-2 bg-slate-900 border border-slate-800 rounded-lg text-xs text-slate-200 placeholder:text-slate-500 focus:outline-none focus:border-indigo-500"
            />
            {searchTerm && (
              <button
                type="button"
                onClick={() => setSearchTerm('')}
                className="absolute right-2.5 top-1/2 -translate-y-1/2 text-slate-500 hover:text-white cursor-pointer"
                aria-label="Clear search"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            )}
          </div>
        </div>

        <div className="flex-1 min-h-0 overflow-y-auto p-2 space-y-1">
          {sidebarError && (
            <div className="m-2 p-2.5 rounded-lg bg-rose-950/50 border border-rose-900/50 text-rose-300 text-xs flex items-center justify-between gap-2">
              <span className="truncate">{sidebarError}</span>
              <button
                type="button"
                onClick={() => loadSidebarData({ preserveActive: true })}
                className="px-2 py-1 rounded bg-rose-900/50 hover:bg-rose-800 text-[11px] font-semibold shrink-0 cursor-pointer"
              >
                Retry
              </button>
            </div>
          )}

          {isLoadingConversations ? (
            <div className="p-6 text-center text-xs text-slate-500 flex items-center justify-center gap-2">
              <RefreshCw className="w-3.5 h-3.5 animate-spin text-indigo-400" />
              <span>Loading conversations...</span>
            </div>
          ) : filteredConversations.length === 0 && connectionsWithoutConv.length === 0 ? (
            <div className="p-6 text-center space-y-2">
              <MessageSquare className="w-7 h-7 text-slate-600 mx-auto" />
              <p className="text-xs font-semibold text-slate-300">No conversations yet</p>
              <p className="text-[11px] text-slate-500">
                Connect with developers on the People page to start private 1-to-1 chats.
              </p>
              <Link
                to="/people"
                className="inline-flex items-center gap-1.5 mt-2 px-3.5 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-semibold transition"
              >
                <Users className="w-3.5 h-3.5" />
                Discover People
              </Link>
            </div>
          ) : (
            <>
              {filteredConversations.map((conv) => {
                const isSelected = conv.id === activeConversationId;
                return (
                  <button
                    key={`conv-${conv.id}`}
                    type="button"
                    onClick={() => handleSelectConversation(conv.id)}
                    className={`w-full p-3 rounded-xl flex items-start gap-3 text-left transition cursor-pointer ${
                      isSelected
                        ? 'bg-indigo-600/20 border border-indigo-500/40'
                        : 'hover:bg-slate-900/90 border border-transparent'
                    }`}
                  >
                    <UserAvatar
                      src={conv.peer?.avatar}
                      name={conv.peer?.fullName}
                      username={conv.peer?.username}
                      sizeClass="w-10 h-10"
                    />
                    <div className="flex-1 min-w-0">
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-xs font-bold text-white truncate">
                          {conv.peer?.fullName || conv.peer?.username || 'Developer'}
                        </span>
                        <span
                          className="text-[10px] text-slate-500 shrink-0"
                          title={formatFullTimestamp(conv.lastMessageAt || conv.createdAt)}
                        >
                          {formatSidebarTime(conv.lastMessageAt || conv.createdAt)}
                        </span>
                      </div>
                      <p className="text-[10px] font-mono text-indigo-400 truncate">
                        @{conv.peer?.username || 'user'}
                      </p>
                      <div className="flex items-center justify-between gap-2 mt-1">
                        <p className="text-[11px] text-slate-400 truncate">
                          {conv.lastMessagePreview || 'No messages yet — say hello!'}
                        </p>
                        {conv.unreadCount > 0 && (
                          <span className="min-w-4 h-4 px-1 rounded-full bg-indigo-600 text-white text-[10px] font-bold flex items-center justify-center shrink-0">
                            {conv.unreadCount > 99 ? '99+' : conv.unreadCount}
                          </span>
                        )}
                      </div>
                    </div>
                  </button>
                );
              })}

              {connectionsWithoutConv.length > 0 && (
                <div className="pt-3 mt-2 border-t border-slate-800/80">
                  <p className="px-2 pb-1.5 text-[10px] uppercase font-mono tracking-wider text-slate-500">
                    Connected — Start Chat
                  </p>
                  {connectionsWithoutConv.map((conn) => (
                    <button
                      key={`conn-${conn.id}`}
                      type="button"
                      onClick={() => handleStartConversationWithConnection(conn.id)}
                      className="w-full p-2.5 rounded-xl flex items-center gap-3 text-left hover:bg-slate-900/90 transition cursor-pointer"
                    >
                      <UserAvatar
                        src={conn.avatar}
                        name={conn.fullName}
                        username={conn.username}
                        sizeClass="w-9 h-9"
                      />
                      <div className="flex-1 min-w-0">
                        <div className="text-xs font-semibold text-slate-200 truncate">
                          {conn.fullName || conn.username}
                        </div>
                        <div className="text-[10px] font-mono text-indigo-400 truncate">
                          @{conn.username}
                        </div>
                      </div>
                      <span className="text-[10px] text-indigo-400 font-semibold shrink-0">
                        Chat
                      </span>
                    </button>
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      </aside>

      {/* RIGHT PANEL: Active Direct Chat */}
      <section
        className={`${
          activeConversationId ? 'flex' : 'hidden md:flex'
        } flex-1 flex-col h-full min-h-0 overflow-hidden bg-[#020617] min-w-0`}
      >
        {!activeConversationId ? (
          <div className="flex-1 flex flex-col items-center justify-center p-8 text-center">
            <div className="w-14 h-14 rounded-2xl bg-indigo-500/10 border border-indigo-500/20 flex items-center justify-center text-indigo-400 mb-4">
              <MessageSquare className="w-7 h-7" />
            </div>
            <h2 className="text-base font-bold text-white">Select a conversation</h2>
            <p className="text-xs text-slate-400 max-w-sm mt-1.5 leading-relaxed">
              Choose an existing conversation or any connected developer from the sidebar to exchange private, real-time messages.
            </p>
          </div>
        ) : (
          <>
            {/* Chat Header */}
            <header className="h-16 px-4 sm:px-6 border-b border-slate-800/80 bg-slate-950/60 flex items-center justify-between gap-3 shrink-0">
              <div className="flex items-center gap-3 min-w-0">
                <button
                  type="button"
                  onClick={() => {
                    clearStagedAttachmentsForSwitch();
                    setActiveConversationId(null);
                    setSearchParams({});
                  }}
                  className="md:hidden p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 cursor-pointer"
                  aria-label="Back to conversations"
                >
                  <ArrowLeft className="w-4 h-4" />
                </button>
                <UserAvatar
                  src={activeConversation?.peer?.avatar}
                  name={activeConversation?.peer?.fullName}
                  username={activeConversation?.peer?.username}
                  sizeClass="w-10 h-10"
                />
                <div className="min-w-0">
                  <h2 className="text-sm font-bold text-white truncate">
                    {activeConversation?.peer?.fullName ||
                      activeConversation?.peer?.username ||
                      'Direct Conversation'}
                  </h2>
                  <p className="text-[11px] font-mono text-indigo-400 truncate">
                    {activeConversation?.peer?.username
                      ? `@${activeConversation.peer.username}`
                      : 'Loading participant...'}
                    {typingPeerName && (
                      <span className="ml-2 text-emerald-400 font-sans italic">typing...</span>
                    )}
                  </p>
                </div>
              </div>

              <div className="flex items-center gap-2 shrink-0">
                <span
                  className={`inline-flex items-center gap-1 px-2 py-1 rounded-md text-[10px] font-mono border ${
                    stompConnected
                      ? 'bg-emerald-950/50 border-emerald-700/40 text-emerald-300'
                      : 'bg-amber-950/50 border-amber-700/40 text-amber-300'
                  }`}
                >
                  {stompConnected ? (
                    <>
                      <Wifi className="w-3 h-3" /> Live
                    </>
                  ) : (
                    <>
                      <WifiOff className="w-3 h-3" /> Syncing
                    </>
                  )}
                </span>
              </div>
            </header>

            {error && (
              <div className="mx-4 mt-3 p-3 bg-rose-950/50 border border-rose-900/50 text-rose-300 text-xs rounded-xl flex items-center justify-between gap-2 shrink-0">
                <div className="flex items-center gap-2 min-w-0">
                  <AlertTriangle className="w-4 h-4 text-rose-400 shrink-0" />
                  <span className="break-words">{error}</span>
                </div>
                <button
                  type="button"
                  onClick={() => setError('')}
                  className="text-rose-400 hover:text-white cursor-pointer shrink-0"
                  aria-label="Dismiss"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>
            )}

            {/* Message History */}
            <div
              ref={messagesContainerRef}
              onScroll={handleMessagesScroll}
              className="flex-1 min-h-0 overflow-y-auto p-4 sm:p-6 space-y-3"
            >
              {hasMoreOlder && (
                <div className="flex justify-center pb-2">
                  <button
                    type="button"
                    onClick={handleLoadOlderMessages}
                    disabled={isLoadingOlder}
                    className="px-3.5 py-1.5 rounded-lg bg-slate-900 hover:bg-slate-800 border border-slate-800 text-[11px] text-slate-300 font-medium transition cursor-pointer disabled:opacity-50"
                  >
                    {isLoadingOlder ? 'Loading older...' : 'Load older messages'}
                  </button>
                </div>
              )}

              {isLoadingMessages ? (
                <div className="py-12 text-center text-xs text-slate-500 flex items-center justify-center gap-2">
                  <RefreshCw className="w-4 h-4 animate-spin text-indigo-400" />
                  <span>Loading conversation...</span>
                </div>
              ) : historyError ? (
                <div className="py-12 text-center space-y-3">
                  <AlertTriangle className="w-8 h-8 text-rose-400 mx-auto" />
                  <p className="text-xs font-semibold text-rose-300">{historyError}</p>
                  <button
                    type="button"
                    onClick={() => loadConversationHistory(activeConversationId)}
                    className="px-4 py-2 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer transition"
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                    <span>Retry Loading Messages</span>
                  </button>
                </div>
              ) : messages.length === 0 ? (
                <div className="py-12 text-center space-y-2">
                  <p className="text-xs font-semibold text-slate-300">
                    Start of your private conversation with{' '}
                    {activeConversation?.peer?.fullName || activeConversation?.peer?.username || 'this developer'}
                  </p>
                  <p className="text-[11px] text-slate-500">
                    Messages and shared attachments are private to this conversation.
                  </p>
                </div>
              ) : (
                messages.map((msg, idx) => {
                  const isOwn = String(msg.senderId) === String(currentUser?.id);
                  const currentDayKey = getLocalDayKey(msg.createdAt);
                  const prevDayKey = idx > 0 ? getLocalDayKey(messages[idx - 1]?.createdAt) : '';
                  const showDaySeparator = currentDayKey && currentDayKey !== prevDayKey;
                  const attachments = Array.isArray(msg.attachments) ? msg.attachments : [];

                  return (
                    <React.Fragment key={`msg-${msg.id || msg.clientMessageId || idx}`}>
                      {showDaySeparator && (
                        <div className="flex items-center justify-center my-3">
                          <span className="px-3 py-1 rounded-full bg-slate-900/90 border border-slate-800 text-[10px] font-semibold text-slate-400 tracking-wide">
                            {formatDateSeparator(msg.createdAt)}
                          </span>
                        </div>
                      )}
                      <div className={`flex ${isOwn ? 'justify-end' : 'justify-start'}`}>
                        <div
                          className={`max-w-[80%] sm:max-w-[68%] rounded-2xl px-3.5 py-2.5 shadow-sm space-y-2 ${
                            isOwn
                              ? 'bg-indigo-600 text-white rounded-br-sm'
                              : 'bg-slate-900 border border-slate-800 text-slate-100 rounded-bl-sm'
                          }`}
                        >
                          {attachments.length > 0 && (
                            <div className="space-y-2">
                              {attachments.map((att) => (
                                <AttachmentMessageItem
                                  key={`msg-att-${att.id}`}
                                  attachment={att}
                                  isOwn={isOwn}
                                  onPreview={(attachment, objectUrl, revokeOnClose = false) =>
                                    setPreviewModal({ attachment, objectUrl, revokeOnClose })
                                  }
                                />
                              ))}
                            </div>
                          )}

                          {msg.content && msg.content.trim().length > 0 && (
                            <p className="text-xs sm:text-sm whitespace-pre-wrap break-words leading-relaxed">
                              {msg.content}
                            </p>
                          )}

                          <div
                            className={`flex items-center justify-end gap-1 text-[10px] ${
                              isOwn ? 'text-indigo-200/80' : 'text-slate-500'
                            }`}
                          >
                            <span title={formatFullTimestamp(msg.createdAt)}>
                              {formatMessageTime(msg.createdAt)}
                            </span>
                            {isOwn &&
                              (msg.read ? (
                                <CheckCheck className="w-3.5 h-3.5 text-emerald-300" aria-label="Read" />
                              ) : (
                                <Check className="w-3.5 h-3.5" aria-label="Sent" />
                              ))}
                          </div>
                        </div>
                      </div>
                    </React.Fragment>
                  );
                })
              )}
            </div>

            {/* Staged Attachment Previews & Upload Progress */}
            {stagedAttachments.length > 0 && (
              <div className="px-3 sm:px-4 pt-2.5 pb-1.5 border-t border-slate-800/80 bg-slate-950/90 flex flex-wrap gap-2.5 shrink-0">
                {stagedAttachments.map((item) => (
                  <div
                    key={item.localId}
                    className="relative flex items-center gap-2.5 px-2.5 py-2 rounded-xl bg-slate-900 border border-slate-700/80 max-w-xs"
                  >
                    {item.isImage && item.localPreviewUrl ? (
                      <img
                        src={item.localPreviewUrl}
                        alt={item.name}
                        className="w-11 h-11 rounded-lg object-cover border border-slate-700 shrink-0"
                      />
                    ) : item.isVideo ? (
                      <div className="w-11 h-11 rounded-lg bg-indigo-950/60 border border-indigo-700/40 flex items-center justify-center text-indigo-300 shrink-0">
                        <Film className="w-5 h-5" />
                      </div>
                    ) : (
                      <div className="w-11 h-11 rounded-lg bg-slate-800 border border-slate-700 flex items-center justify-center text-indigo-300 shrink-0">
                        <FileText className="w-5 h-5" />
                      </div>
                    )}

                    <div className="flex-1 min-w-0 pr-5">
                      <p className="text-xs font-semibold text-slate-100 truncate">{item.name}</p>
                      <p className="text-[10px] font-mono text-slate-400">
                        {item.extension ? item.extension.toUpperCase() : 'FILE'} ·{' '}
                        {formatFileSize(item.size)}
                      </p>
                      {item.status === 'uploading' && (
                        <div className="mt-1 space-y-0.5">
                          <div className="h-1.5 w-full bg-slate-800 rounded-full overflow-hidden">
                            <div
                              className="h-full bg-indigo-500 transition-all duration-150"
                              style={{ width: `${item.progress}%` }}
                            />
                          </div>
                          <p className="text-[10px] text-indigo-300 flex items-center gap-1">
                            <Loader2 className="w-2.5 h-2.5 animate-spin" />
                            Uploading {item.progress}%
                          </p>
                        </div>
                      )}
                      {item.status === 'uploaded' && (
                        <p className="text-[10px] text-emerald-400 font-medium">Ready to send</p>
                      )}
                      {item.status === 'error' && (
                        <p className="text-[10px] text-rose-400 truncate" title={item.error}>
                          {item.error}
                        </p>
                      )}
                    </div>

                    <button
                      type="button"
                      onClick={() => handleRemoveStagedAttachment(item)}
                      aria-label={`Remove ${item.name}`}
                      title={item.status === 'uploading' ? 'Cancel upload' : 'Remove attachment'}
                      className="absolute top-1.5 right-1.5 p-1 rounded-md text-slate-400 hover:text-white hover:bg-slate-800 cursor-pointer"
                    >
                      <X className="w-3.5 h-3.5" />
                    </button>
                  </div>
                ))}
              </div>
            )}

            {/* Message Composer */}
            <form
              onSubmit={handleSendMessage}
              className="p-3 sm:p-4 border-t border-slate-800/80 bg-slate-950/70 flex items-center gap-2 shrink-0 relative"
            >
              {/* Hidden file inputs */}
              <input
                ref={mediaInputRef}
                type="file"
                multiple
                accept=".jpg,.jpeg,.png,.webp,.mp4,.webm,image/jpeg,image/png,image/webp,video/mp4,video/webm"
                className="hidden"
                onChange={(e) => {
                  handleFilesSelected(e.target.files);
                  e.target.value = '';
                }}
              />
              <input
                ref={docInputRef}
                type="file"
                multiple
                accept=".pdf,.doc,.docx,.txt,.xls,.xlsx,.pptx,application/pdf,text/plain,application/msword,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.ms-excel,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/vnd.openxmlformats-officedocument.presentationml.presentation"
                className="hidden"
                onChange={(e) => {
                  handleFilesSelected(e.target.files);
                  e.target.value = '';
                }}
              />

              {/* WhatsApp-style Plus (+) Attachment Menu */}
              <div ref={attachMenuContainerRef} className="relative shrink-0">
                <button
                  type="button"
                  onClick={() => setIsAttachMenuOpen((prev) => !prev)}
                  disabled={isSending}
                  aria-label="Add attachment"
                  aria-expanded={isAttachMenuOpen}
                  title="Attach photos, videos, or documents"
                  className={`w-10 h-10 rounded-xl border flex items-center justify-center transition cursor-pointer disabled:opacity-50 ${
                    isAttachMenuOpen
                      ? 'bg-indigo-600 border-indigo-500 text-white rotate-45'
                      : 'bg-slate-900 border-slate-800 text-slate-300 hover:text-white hover:border-slate-700'
                  }`}
                >
                  <Plus className="w-5 h-5 transition-transform" />
                </button>

                {isAttachMenuOpen && (
                  <div
                    role="menu"
                    aria-label="Attachment options"
                    className="absolute bottom-12 left-0 w-56 rounded-2xl bg-slate-900 border border-slate-700/80 shadow-2xl p-1.5 z-50"
                  >
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => {
                        setIsAttachMenuOpen(false);
                        mediaInputRef.current?.click();
                      }}
                      className="w-full px-3 py-2.5 rounded-xl flex items-center gap-3 text-left text-xs font-semibold text-slate-100 hover:bg-indigo-600/20 hover:text-white transition cursor-pointer"
                    >
                      <span className="w-8 h-8 rounded-lg bg-emerald-500/15 border border-emerald-500/30 text-emerald-400 flex items-center justify-center shrink-0">
                        <ImageIcon className="w-4 h-4" />
                      </span>
                      <div>
                        <p className="text-xs font-semibold">Photos & Videos</p>
                        <p className="text-[10px] text-slate-400">JPG, PNG, WebP, MP4, WebM</p>
                      </div>
                    </button>

                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => {
                        setIsAttachMenuOpen(false);
                        docInputRef.current?.click();
                      }}
                      className="w-full px-3 py-2.5 rounded-xl flex items-center gap-3 text-left text-xs font-semibold text-slate-100 hover:bg-indigo-600/20 hover:text-white transition cursor-pointer"
                    >
                      <span className="w-8 h-8 rounded-lg bg-indigo-500/15 border border-indigo-500/30 text-indigo-400 flex items-center justify-center shrink-0">
                        <FileText className="w-4 h-4" />
                      </span>
                      <div>
                        <p className="text-xs font-semibold">Documents</p>
                        <p className="text-[10px] text-slate-400">PDF, DOC, DOCX, TXT, XLS, PPTX</p>
                      </div>
                    </button>
                  </div>
                )}
              </div>

              <input
                type="text"
                value={composerText}
                onChange={(e) => handleComposerChange(e.target.value)}
                placeholder={
                  stagedAttachments.length > 0
                    ? 'Add a caption (optional)...'
                    : `Message @${activeConversation?.peer?.username || 'user'}...`
                }
                maxLength={4000}
                disabled={isSending}
                className="flex-1 bg-slate-900 border border-slate-800 rounded-xl px-4 py-2.5 text-xs sm:text-sm text-slate-100 placeholder:text-slate-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500 transition min-w-0"
              />
              <button
                type="submit"
                disabled={!canSubmitComposer}
                aria-label="Send message"
                className="px-4 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 active:bg-indigo-700 text-white text-xs font-semibold inline-flex items-center gap-1.5 transition cursor-pointer disabled:opacity-50 shrink-0"
              >
                {isSending ? (
                  <Loader2 className="w-4 h-4 animate-spin" />
                ) : (
                  <Send className="w-4 h-4" />
                )}
                <span className="hidden sm:inline">{isSending ? 'Sending...' : 'Send'}</span>
              </button>
            </form>
          </>
        )}
      </section>

      {/* Attachment Lightbox / Document Preview Modal */}
      {previewModal && (
        <div
          className="fixed inset-0 z-50 bg-black/85 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={closePreviewModal}
        >
          <div
            className="max-w-4xl w-full max-h-[90vh] bg-slate-950 border border-slate-800 rounded-2xl overflow-hidden flex flex-col shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="px-4 py-3 border-b border-slate-800 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="text-xs font-bold text-white truncate">
                  {previewModal.attachment?.originalFilename}
                </p>
                <p className="text-[10px] font-mono text-slate-400">
                  {(previewModal.attachment?.fileExtension || '').toUpperCase()} ·{' '}
                  {formatFileSize(previewModal.attachment?.fileSize)}
                </p>
              </div>
              <div className="flex items-center gap-2 shrink-0">
                <button
                  type="button"
                  onClick={() =>
                    downloadAuthenticatedAttachment(
                      previewModal.attachment?.downloadUrl,
                      previewModal.attachment?.originalFilename
                    )
                  }
                  className="px-3 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>Download</span>
                </button>
                <button
                  type="button"
                  onClick={closePreviewModal}
                  aria-label="Close preview"
                  className="p-1.5 rounded-lg bg-slate-900 hover:bg-slate-800 text-slate-300 hover:text-white cursor-pointer"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>
            </div>
            <div className="flex-1 overflow-auto p-4 flex items-center justify-center bg-[#020617]">
              {previewModal.attachment?.category === 'IMAGE' ? (
                <img
                  src={previewModal.objectUrl}
                  alt={previewModal.attachment?.originalFilename}
                  className="max-h-[75vh] max-w-full object-contain rounded-lg"
                />
              ) : (
                <iframe
                  src={previewModal.objectUrl}
                  title={previewModal.attachment?.originalFilename}
                  className="w-full h-[72vh] rounded-lg border border-slate-800 bg-white"
                />
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

export default function MessagesPage() {
  return (
    <ErrorBoundary fallbackTitle="Messaging workspace hit an unexpected error">
      <MessagesWorkspace />
    </ErrorBoundary>
  );
}
