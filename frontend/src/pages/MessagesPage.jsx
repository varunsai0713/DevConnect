import React, { useState, useEffect, useRef, useCallback } from 'react';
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
} from 'lucide-react';
import { apiRequest, isJwtTokenValid } from '../api/client';
import { getWsCandidates } from '../utils/wsClient';
import { useDevConnect } from '../context/DevConnectContext';
import UserAvatar from '../components/UserAvatar';

function formatShortTime(isoString) {
  if (!isoString) return '';
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) return '';
  const now = new Date();
  const isSameDay =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate();

  if (isSameDay) {
    return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  }
  return date.toLocaleDateString([], { month: 'short', day: 'numeric' });
}

export default function MessagesPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { currentUser, refreshUnreadDmCount, setUnreadDmCount } = useDevConnect();

  const [conversations, setConversations] = useState([]);
  const [connections, setConnections] = useState([]);
  const [searchTerm, setSearchTerm] = useState('');
  const [isLoadingConversations, setIsLoadingConversations] = useState(true);

  const [activeConversationId, setActiveConversationId] = useState(() => {
    const fromUrl = Number(searchParams.get('conversationId'));
    return Number.isFinite(fromUrl) && fromUrl > 0 ? fromUrl : null;
  });

  const [messages, setMessages] = useState([]);
  const [isLoadingMessages, setIsLoadingMessages] = useState(false);
  const [isLoadingOlder, setIsLoadingOlder] = useState(false);
  const [hasMoreOlder, setHasMoreOlder] = useState(false);

  const [composerText, setComposerText] = useState('');
  const [isSending, setIsSending] = useState(false);
  const [error, setError] = useState('');
  const [typingPeerName, setTypingPeerName] = useState('');

  const [stompConnected, setStompConnected] = useState(false);
  const stompClientRef = useRef(null);
  const activeConvIdRef = useRef(activeConversationId);
  const messagesEndRef = useRef(null);
  const skipNextAutoScrollRef = useRef(false);
  const typingTimerRef = useRef(null);
  const lastTypingSentAtRef = useRef(0);

  activeConvIdRef.current = activeConversationId;

  const activeConversation = conversations.find((c) => c.id === activeConversationId) || null;

  const loadSidebarData = useCallback(async () => {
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
        if (prevId && normalizedConvs.some((c) => c.id === prevId)) {
          return prevId;
        }
        const urlId = Number(searchParams.get('conversationId'));
        if (urlId && normalizedConvs.some((c) => c.id === urlId)) {
          return urlId;
        }
        return normalizedConvs[0]?.id || null;
      });
    } catch (err) {
      setError(err?.message || 'Unable to load direct conversations.');
    } finally {
      setIsLoadingConversations(false);
    }
  }, [searchParams, setUnreadDmCount]);

  useEffect(() => {
    loadSidebarData();
  }, [loadSidebarData]);

  // Sync URL conversationId param if user navigates here from PeoplePage
  useEffect(() => {
    const paramId = Number(searchParams.get('conversationId'));
    if (Number.isFinite(paramId) && paramId > 0 && paramId !== activeConversationId) {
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

  // Load initial message history when selecting a conversation
  useEffect(() => {
    if (!activeConversationId) {
      setMessages([]);
      setHasMoreOlder(false);
      return;
    }

    let cancelled = false;
    setIsLoadingMessages(true);
    setError('');
    setTypingPeerName('');

    apiRequest(`/messages/conversations/${activeConversationId}/messages?limit=30`)
      .then((data) => {
        if (cancelled) return;
        const list = Array.isArray(data) ? data : [];
        skipNextAutoScrollRef.current = false;
        setMessages(list);
        setHasMoreOlder(list.length >= 30);
        markConversationRead(activeConversationId);
      })
      .catch((err) => {
        if (!cancelled) {
          setError(err?.message || 'Unable to load conversation messages.');
        }
      })
      .finally(() => {
        if (!cancelled) {
          setIsLoadingMessages(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, [activeConversationId, markConversationRead]);

  // Auto-scroll to newest message
  useEffect(() => {
    if (skipNextAutoScrollRef.current) {
      skipNextAutoScrollRef.current = false;
      return;
    }
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages.length, activeConversationId]);

  const appendMessageAndUpdateSidebar = useCallback(
    (incoming) => {
      if (!incoming?.id) return;

      const isActive = activeConvIdRef.current === incoming.conversationId;
      const isFromSelf = String(incoming.senderId) === String(currentUser?.id);

      if (isActive) {
        setMessages((prev) => {
          if (prev.some((m) => m.id === incoming.id || m.clientMessageId === incoming.clientMessageId)) {
            return prev;
          }
          return [...prev, incoming];
        });
        if (!isFromSelf) {
          markConversationRead(incoming.conversationId);
        }
      }

      setConversations((prev) => {
        const exists = prev.some((c) => c.id === incoming.conversationId);
        if (!exists) {
          loadSidebarData();
          return prev;
        }
        const updated = prev.map((c) => {
          if (c.id !== incoming.conversationId) return c;
          const nextUnread =
            isActive || isFromSelf ? 0 : (c.unreadCount || 0) + 1;
          return {
            ...c,
            lastMessagePreview: incoming.content,
            lastMessageAt: incoming.createdAt,
            lastMessageSenderId: incoming.senderId,
            unreadCount: nextUnread,
          };
        });
        updated.sort((a, b) => {
          const ta = new Date(a.lastMessageAt || a.createdAt || 0).getTime();
          const tb = new Date(b.lastMessageAt || b.createdAt || 0).getTime();
          return tb - ta;
        });
        const totalUnread = updated.reduce((acc, c) => acc + (c.unreadCount || 0), 0);
        setUnreadDmCount(totalUnread);
        return updated;
      });
    },
    [currentUser?.id, loadSidebarData, markConversationRead, setUnreadDmCount]
  );

  // STOMP WebSocket connection lifecycle
  useEffect(() => {
    const token = localStorage.getItem('dc_auth_token');
    if (!isJwtTokenValid(token)) {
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
          client.deactivate();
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
      reconnectDelay: 3000,
      onConnect: () => {
        setStompConnected(true);
        client.subscribe('/user/queue/dm', (frame) => {
          try {
            const msg = JSON.parse(frame.body);
            appendMessageAndUpdateSidebar(msg);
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
      },
      onDisconnect: () => setStompConnected(false),
      onWebSocketClose: () => {
        if (!stopped) setStompConnected(false);
      },
      onStompError: (frame) => {
        const msg = frame.headers?.message || '';
        if (/invalid or missing jwt|jwt|expired|unauthenticated/i.test(msg)) {
          stopped = true;
          setStompConnected(false);
          client.deactivate();
        }
      },
    });

    client.activate();
    stompClientRef.current = client;

    return () => {
      stopped = true;
      client.deactivate();
    };
  }, [currentUser?.id, appendMessageAndUpdateSidebar]);

  // Active conversation WebSocket subscriptions (typing + read receipts + direct topic)
  useEffect(() => {
    const client = stompClientRef.current;
    if (!client || !stompConnected || !activeConversationId) return;

    const msgSub = client.subscribe(`/topic/dm/${activeConversationId}`, (frame) => {
      try {
        const msg = JSON.parse(frame.body);
        appendMessageAndUpdateSidebar(msg);
      } catch {
        // Ignore parse failure
      }
    });

    const typingSub = client.subscribe(`/topic/dm/${activeConversationId}/typing`, (frame) => {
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
    });

    const readSub = client.subscribe(`/topic/dm/${activeConversationId}/read`, (frame) => {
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
    });

    return () => {
      msgSub.unsubscribe();
      typingSub.unsubscribe();
      readSub.unsubscribe();
      clearTimeout(typingTimerRef.current);
    };
  }, [stompConnected, activeConversationId, currentUser?.id, currentUser?.username, appendMessageAndUpdateSidebar]);

  const handleSelectConversation = (convId) => {
    setActiveConversationId(convId);
    setSearchParams({ conversationId: String(convId) });
  };

  const handleStartConversationWithConnection = async (targetUserId) => {
    setError('');
    try {
      const conv = await apiRequest(`/messages/conversations/with/${targetUserId}`, {
        method: 'POST',
      });
      await loadSidebarData();
      handleSelectConversation(conv.id);
    } catch (err) {
      setError(err?.message || 'Unable to start conversation.');
    }
  };

  const handleLoadOlderMessages = async () => {
    if (!activeConversationId || messages.length === 0 || isLoadingOlder) return;
    const oldestId = messages[0].id;
    setIsLoadingOlder(true);
    try {
      const older = await apiRequest(
        `/messages/conversations/${activeConversationId}/messages?before=${oldestId}&limit=30`
      );
      const list = Array.isArray(older) ? older : [];
      skipNextAutoScrollRef.current = true;
      setMessages((prev) => {
        const existingIds = new Set(prev.map((m) => m.id));
        const uniqueOlder = list.filter((m) => !existingIds.has(m.id));
        return [...uniqueOlder, ...prev];
      });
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
      stompClientRef.current &&
      activeConversationId &&
      now - lastTypingSentAtRef.current > 1500
    ) {
      lastTypingSentAtRef.current = now;
      stompClientRef.current.publish({
        destination: `/app/dm/${activeConversationId}/typing`,
        body: JSON.stringify({ typing: value.trim().length > 0 }),
      });
    }
  };

  const handleSendMessage = async (e) => {
    e.preventDefault();
    const content = composerText.trim();
    if (!content || !activeConversationId || isSending) return;

    const clientMessageId = `dm_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
    setComposerText('');
    setError('');

    if (stompConnected && stompClientRef.current) {
      try {
        stompClientRef.current.publish({
          destination: `/app/dm/${activeConversationId}/send`,
          body: JSON.stringify({ content, clientMessageId }),
        });
        stompClientRef.current.publish({
          destination: `/app/dm/${activeConversationId}/typing`,
          body: JSON.stringify({ typing: false }),
        });
        return;
      } catch {
        // Fall back to REST below
      }
    }

    setIsSending(true);
    try {
      const saved = await apiRequest(`/messages/conversations/${activeConversationId}/messages`, {
        method: 'POST',
        body: { content, clientMessageId },
      });
      appendMessageAndUpdateSidebar(saved);
    } catch (err) {
      setComposerText(content);
      setError(err?.message || 'Failed to send message. Check your connection and try again.');
    } finally {
      setIsSending(false);
    }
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

  return (
    <div className="flex-1 flex flex-col md:flex-row h-[calc(100vh-3.5rem)] overflow-hidden bg-[#020617]">
      {/* LEFT PANEL: Conversations Sidebar */}
      <aside
        className={`${
          activeConversationId ? 'hidden md:flex' : 'flex'
        } w-full md:w-80 lg:w-96 border-r border-slate-800/80 bg-slate-950/70 flex-col shrink-0 h-full`}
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

        <div className="flex-1 overflow-y-auto p-2 space-y-1">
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
                    key={conv.id}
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
                          {conv.peer?.fullName || conv.peer?.username}
                        </span>
                        <span className="text-[10px] text-slate-500 shrink-0">
                          {formatShortTime(conv.lastMessageAt || conv.createdAt)}
                        </span>
                      </div>
                      <p className="text-[10px] font-mono text-indigo-400 truncate">
                        @{conv.peer?.username}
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
                      key={conn.id}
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
        } flex-1 flex-col h-full bg-[#020617] min-w-0`}
      >
        {!activeConversation ? (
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
                    setActiveConversationId(null);
                    setSearchParams({});
                  }}
                  className="md:hidden p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 cursor-pointer"
                  aria-label="Back to conversations"
                >
                  <ArrowLeft className="w-4 h-4" />
                </button>
                <UserAvatar
                  src={activeConversation.peer?.avatar}
                  name={activeConversation.peer?.fullName}
                  username={activeConversation.peer?.username}
                  sizeClass="w-10 h-10"
                />
                <div className="min-w-0">
                  <h2 className="text-sm font-bold text-white truncate">
                    {activeConversation.peer?.fullName || activeConversation.peer?.username}
                  </h2>
                  <p className="text-[11px] font-mono text-indigo-400 truncate">
                    @{activeConversation.peer?.username}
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
                      <WifiOff className="w-3 h-3" /> REST Fallback
                    </>
                  )}
                </span>
              </div>
            </header>

            {error && (
              <div className="mx-4 mt-3 p-3 bg-rose-950/50 border border-rose-900/50 text-rose-300 text-xs rounded-xl flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <AlertTriangle className="w-4 h-4 text-rose-400 shrink-0" />
                  <span>{error}</span>
                </div>
                <button
                  type="button"
                  onClick={() => setError('')}
                  className="text-rose-400 hover:text-white cursor-pointer"
                  aria-label="Dismiss"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>
            )}

            {/* Message History */}
            <div className="flex-1 overflow-y-auto p-4 sm:p-6 space-y-3">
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
                  <span>Loading messages...</span>
                </div>
              ) : messages.length === 0 ? (
                <div className="py-12 text-center space-y-2">
                  <p className="text-xs font-semibold text-slate-300">
                    Start of your private conversation with {activeConversation.peer?.fullName}
                  </p>
                  <p className="text-[11px] text-slate-500">
                    Messages are private between you and @{activeConversation.peer?.username}.
                  </p>
                </div>
              ) : (
                messages.map((msg) => {
                  const isOwn = String(msg.senderId) === String(currentUser?.id);
                  return (
                    <div
                      key={msg.id || msg.clientMessageId}
                      className={`flex ${isOwn ? 'justify-end' : 'justify-start'}`}
                    >
                      <div
                        className={`max-w-[78%] sm:max-w-[68%] rounded-2xl px-4 py-2.5 shadow-sm ${
                          isOwn
                            ? 'bg-indigo-600 text-white rounded-br-sm'
                            : 'bg-slate-900 border border-slate-800 text-slate-100 rounded-bl-sm'
                        }`}
                      >
                        <p className="text-xs sm:text-sm whitespace-pre-wrap break-words leading-relaxed">
                          {msg.content}
                        </p>
                        <div
                          className={`mt-1 flex items-center justify-end gap-1 text-[10px] ${
                            isOwn ? 'text-indigo-200/80' : 'text-slate-500'
                          }`}
                        >
                          <span>{formatShortTime(msg.createdAt)}</span>
                          {isOwn &&
                            (msg.read ? (
                              <CheckCheck className="w-3.5 h-3.5 text-emerald-300" title="Read" />
                            ) : (
                              <Check className="w-3.5 h-3.5" title="Sent" />
                            ))}
                        </div>
                      </div>
                    </div>
                  );
                })
              )}
              <div ref={messagesEndRef} />
            </div>

            {/* Message Composer */}
            <form
              onSubmit={handleSendMessage}
              className="p-3 sm:p-4 border-t border-slate-800/80 bg-slate-950/70 flex items-center gap-2.5 shrink-0"
            >
              <input
                type="text"
                value={composerText}
                onChange={(e) => handleComposerChange(e.target.value)}
                placeholder={`Message @${activeConversation.peer?.username}...`}
                maxLength={4000}
                disabled={isSending}
                className="flex-1 bg-slate-900 border border-slate-800 rounded-xl px-4 py-2.5 text-xs sm:text-sm text-slate-100 placeholder:text-slate-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500 transition"
              />
              <button
                type="submit"
                disabled={!composerText.trim() || isSending}
                className="px-4 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 active:bg-indigo-700 text-white text-xs font-semibold inline-flex items-center gap-1.5 transition cursor-pointer disabled:opacity-50"
              >
                <Send className="w-4 h-4" />
                <span className="hidden sm:inline">{isSending ? 'Sending...' : 'Send'}</span>
              </button>
            </form>
          </>
        )}
      </section>
    </div>
  );
}
