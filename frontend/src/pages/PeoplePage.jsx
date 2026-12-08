import React, { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Search,
  Users,
  UserPlus,
  UserCheck,
  Clock,
  Check,
  X,
  MessageSquare,
  MapPin,
  Github,
  Linkedin,
  Globe,
  RefreshCw,
  AlertTriangle,
  ExternalLink,
} from 'lucide-react';
import { apiRequest } from '../api/client';
import { useDevConnect } from '../context/DevConnectContext';
import UserAvatar from '../components/UserAvatar';

export default function PeoplePage() {
  const navigate = useNavigate();
  const { refreshPendingIncomingCount } = useDevConnect();

  const [activeTab, setActiveTab] = useState('discover'); // 'discover' | 'incoming' | 'outgoing' | 'connections'
  const [searchInput, setSearchInput] = useState('');
  const [debouncedQuery, setDebouncedQuery] = useState('');

  const [discoverResults, setDiscoverResults] = useState([]);
  const [discoverPage, setDiscoverPage] = useState(0);
  const [discoverHasMore, setDiscoverHasMore] = useState(false);
  const [discoverTotal, setDiscoverTotal] = useState(0);
  const [isSearching, setIsSearching] = useState(false);

  const [incomingRequests, setIncomingRequests] = useState([]);
  const [outgoingRequests, setOutgoingRequests] = useState([]);
  const [connections, setConnections] = useState([]);
  const [isLoadingLists, setIsLoadingLists] = useState(false);

  const [busyUserId, setBusyUserId] = useState(null);
  const [busyRequestId, setBusyRequestId] = useState(null);
  const [error, setError] = useState('');

  // Public profile modal
  const [selectedProfile, setSelectedProfile] = useState(null);
  const [isLoadingProfile, setIsLoadingProfile] = useState(false);

  // Debounce username search (300ms)
  useEffect(() => {
    const timer = setTimeout(() => {
      setDebouncedQuery(searchInput.trim());
    }, 300);
    return () => clearTimeout(timer);
  }, [searchInput]);

  const fetchConnectionsAndRequests = useCallback(async () => {
    setIsLoadingLists(true);
    try {
      const [incoming, outgoing, conns] = await Promise.all([
        apiRequest('/connections/requests/incoming'),
        apiRequest('/connections/requests/outgoing'),
        apiRequest('/connections'),
      ]);
      setIncomingRequests(Array.isArray(incoming) ? incoming : []);
      setOutgoingRequests(Array.isArray(outgoing) ? outgoing : []);
      setConnections(Array.isArray(conns) ? conns : []);
      refreshPendingIncomingCount();
    } catch (err) {
      setError(err?.message || 'Unable to load connections and requests.');
    } finally {
      setIsLoadingLists(false);
    }
  }, [refreshPendingIncomingCount]);

  const fetchSearchResults = useCallback(async (query, pageNum = 0, append = false) => {
    setIsSearching(true);
    setError('');
    try {
      const data = await apiRequest(
        `/people/search?query=${encodeURIComponent(query)}&page=${pageNum}&size=20`
      );
      const list = Array.isArray(data?.content) ? data.content : [];
      setDiscoverResults((prev) => (append ? [...prev, ...list] : list));
      setDiscoverPage(data?.page ?? pageNum);
      setDiscoverHasMore(data?.last === false);
      setDiscoverTotal(data?.totalElements ?? list.length);
    } catch (err) {
      setError(err?.message || 'Failed to search users.');
    } finally {
      setIsSearching(false);
    }
  }, []);

  useEffect(() => {
    fetchConnectionsAndRequests();
  }, [fetchConnectionsAndRequests]);

  useEffect(() => {
    fetchSearchResults(debouncedQuery, 0, false);
  }, [debouncedQuery, fetchSearchResults]);

  const syncUserStatusInLists = async () => {
    await Promise.all([
      fetchConnectionsAndRequests(),
      fetchSearchResults(debouncedQuery, 0, false),
    ]);
  };

  const handleOpenProfile = async (userId) => {
    setIsLoadingProfile(true);
    setError('');
    try {
      const profile = await apiRequest(`/people/${userId}`);
      setSelectedProfile(profile);
    } catch (err) {
      setError(err?.message || 'Unable to load user profile.');
    } finally {
      setIsLoadingProfile(false);
    }
  };

  const handleSendRequest = async (targetUserId) => {
    setBusyUserId(targetUserId);
    setError('');
    try {
      const req = await apiRequest(`/connections/requests/${targetUserId}`, { method: 'POST' });
      setDiscoverResults((prev) =>
        prev.map((u) =>
          u.id === targetUserId
            ? { ...u, connectionStatus: 'PENDING_SENT', connectionRequestId: req.id }
            : u
        )
      );
      if (selectedProfile?.id === targetUserId) {
        setSelectedProfile((prev) =>
          prev ? { ...prev, connectionStatus: 'PENDING_SENT', connectionRequestId: req.id } : prev
        );
      }
      await fetchConnectionsAndRequests();
    } catch (err) {
      setError(err?.message || 'Could not send connection request.');
    } finally {
      setBusyUserId(null);
    }
  };

  const handleAcceptRequest = async (requestId) => {
    setBusyRequestId(requestId);
    setError('');
    try {
      const updated = await apiRequest(`/connections/requests/${requestId}/accept`, { method: 'POST' });
      await syncUserStatusInLists();
      if (selectedProfile && selectedProfile.id === updated?.user?.id) {
        setSelectedProfile(updated.user);
      }
    } catch (err) {
      setError(err?.message || 'Could not accept connection request.');
    } finally {
      setBusyRequestId(null);
    }
  };

  const handleRejectRequest = async (requestId) => {
    setBusyRequestId(requestId);
    setError('');
    try {
      const updated = await apiRequest(`/connections/requests/${requestId}/reject`, { method: 'POST' });
      await syncUserStatusInLists();
      if (selectedProfile && selectedProfile.id === updated?.user?.id) {
        setSelectedProfile(updated.user);
      }
    } catch (err) {
      setError(err?.message || 'Could not reject connection request.');
    } finally {
      setBusyRequestId(null);
    }
  };

  const handleCancelRequest = async (requestId) => {
    setBusyRequestId(requestId);
    setError('');
    try {
      const updated = await apiRequest(`/connections/requests/${requestId}/cancel`, { method: 'POST' });
      await syncUserStatusInLists();
      if (selectedProfile && selectedProfile.id === updated?.user?.id) {
        setSelectedProfile(updated.user);
      }
    } catch (err) {
      setError(err?.message || 'Could not cancel connection request.');
    } finally {
      setBusyRequestId(null);
    }
  };

  const handleOpenConversation = async (targetUserId) => {
    setBusyUserId(targetUserId);
    setError('');
    try {
      const conv = await apiRequest(`/messages/conversations/with/${targetUserId}`, {
        method: 'POST',
      });
      navigate(`/messages?conversationId=${conv.id}`);
    } catch (err) {
      setError(err?.message || 'Unable to open direct conversation.');
    } finally {
      setBusyUserId(null);
    }
  };

  const renderConnectionActions = (user) => {
    const isUserBusy = busyUserId === user.id;
    const isReqBusy = user.connectionRequestId && busyRequestId === user.connectionRequestId;

    switch (user.connectionStatus) {
      case 'CONNECTED':
        return (
          <div className="flex items-center gap-2">
            <span className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg bg-emerald-950/60 border border-emerald-700/40 text-emerald-300 text-xs font-medium">
              <UserCheck className="w-3.5 h-3.5" />
              Connected
            </span>
            <button
              type="button"
              disabled={isUserBusy}
              onClick={() => handleOpenConversation(user.id)}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-semibold transition cursor-pointer disabled:opacity-50"
            >
              <MessageSquare className="w-3.5 h-3.5" />
              Message
            </button>
          </div>
        );

      case 'PENDING_SENT':
        return (
          <div className="flex items-center gap-2">
            <span className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg bg-slate-800 border border-slate-700 text-slate-300 text-xs font-medium">
              <Clock className="w-3.5 h-3.5 text-amber-400" />
              Request Sent
            </span>
            {user.connectionRequestId && (
              <button
                type="button"
                disabled={isReqBusy}
                onClick={() => handleCancelRequest(user.connectionRequestId)}
                className="px-2.5 py-1.5 rounded-lg border border-slate-700 hover:border-rose-500/60 text-xs text-slate-300 hover:text-rose-300 transition cursor-pointer disabled:opacity-50"
              >
                Cancel
              </button>
            )}
          </div>
        );

      case 'PENDING_RECEIVED':
        return (
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={isReqBusy}
              onClick={() => handleAcceptRequest(user.connectionRequestId)}
              className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold transition cursor-pointer disabled:opacity-50"
            >
              <Check className="w-3.5 h-3.5" />
              Accept
            </button>
            <button
              type="button"
              disabled={isReqBusy}
              onClick={() => handleRejectRequest(user.connectionRequestId)}
              className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-slate-700 hover:border-rose-500/60 text-slate-300 hover:text-rose-300 text-xs transition cursor-pointer disabled:opacity-50"
            >
              <X className="w-3.5 h-3.5" />
              Reject
            </button>
          </div>
        );

      default:
        return (
          <button
            type="button"
            disabled={isUserBusy}
            onClick={() => handleSendRequest(user.id)}
            className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-semibold transition cursor-pointer disabled:opacity-50"
          >
            <UserPlus className="w-3.5 h-3.5" />
            {isUserBusy ? 'Sending...' : 'Connect'}
          </button>
        );
    }
  };

  const renderUserCard = (user) => (
    <div
      key={user.id}
      className="bg-slate-900/90 border border-slate-800 hover:border-slate-700 rounded-xl p-4 sm:p-5 flex flex-col justify-between gap-4 transition shadow-lg"
    >
      <div className="flex items-start gap-3.5">
        <button
          type="button"
          onClick={() => handleOpenProfile(user.id)}
          className="cursor-pointer focus:outline-none"
          title={`View ${user.fullName}'s profile`}
        >
          <UserAvatar
            src={user.avatar}
            name={user.fullName}
            username={user.username}
            sizeClass="w-12 h-12"
            textClass="text-sm"
          />
        </button>

        <div className="flex-1 min-w-0">
          <div className="flex items-center justify-between gap-2">
            <button
              type="button"
              onClick={() => handleOpenProfile(user.id)}
              className="text-left group cursor-pointer min-w-0"
            >
              <h3 className="text-sm font-bold text-white group-hover:text-indigo-400 transition truncate">
                {user.fullName || user.username}
              </h3>
              <p className="text-xs font-mono text-indigo-400 truncate">@{user.username}</p>
            </button>
          </div>

          {user.role && (
            <p className="text-[11px] text-slate-400 mt-1 truncate">{user.role}</p>
          )}
          {user.bio && (
            <p className="text-xs text-slate-300 mt-2 line-clamp-2 leading-relaxed">{user.bio}</p>
          )}
          {user.skills?.length > 0 && (
            <div className="flex flex-wrap gap-1.5 mt-2.5">
              {user.skills.slice(0, 4).map((skill) => (
                <span
                  key={skill}
                  className="px-2 py-0.5 rounded bg-slate-950 border border-slate-800 text-[10px] font-mono text-indigo-300"
                >
                  {skill}
                </span>
              ))}
              {user.skills.length > 4 && (
                <span className="text-[10px] text-slate-500 font-mono self-center">
                  +{user.skills.length - 4}
                </span>
              )}
            </div>
          )}
        </div>
      </div>

      <div className="pt-3 border-t border-slate-800/80 flex items-center justify-between gap-2 flex-wrap">
        <button
          type="button"
          onClick={() => handleOpenProfile(user.id)}
          className="text-xs text-slate-400 hover:text-white inline-flex items-center gap-1 transition cursor-pointer"
        >
          <span>View Profile</span>
          <ExternalLink className="w-3 h-3" />
        </button>
        {renderConnectionActions(user)}
      </div>
    </div>
  );

  return (
    <div className="flex-1 p-4 sm:p-8 max-w-6xl mx-auto w-full space-y-6">
      {/* Page Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 pb-4 border-b border-slate-800/80">
        <div>
          <h1 className="text-xl font-black text-white flex items-center gap-2.5">
            <Users className="w-5 h-5 text-indigo-400" />
            <span>People &amp; Connections</span>
          </h1>
          <p className="text-xs text-slate-400 mt-1">
            Discover registered developers by username, manage requests, and start private conversations.
          </p>
        </div>

        {/* Section Tabs */}
        <div className="flex flex-wrap items-center gap-1.5 bg-slate-900 border border-slate-800 p-1 rounded-xl">
          {[
            { id: 'discover', label: 'Discover', count: null },
            { id: 'incoming', label: 'Incoming', count: incomingRequests.length },
            { id: 'outgoing', label: 'Sent', count: outgoingRequests.length },
            { id: 'connections', label: 'Connections', count: connections.length },
          ].map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => setActiveTab(tab.id)}
              className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition cursor-pointer flex items-center gap-1.5 ${
                activeTab === tab.id
                  ? 'bg-indigo-600 text-white shadow-sm'
                  : 'text-slate-400 hover:text-white'
              }`}
            >
              <span>{tab.label}</span>
              {tab.count !== null && tab.count > 0 && (
                <span
                  className={`px-1.5 py-0.2 rounded-full text-[10px] font-mono ${
                    activeTab === tab.id ? 'bg-indigo-500 text-white' : 'bg-slate-800 text-indigo-300'
                  }`}
                >
                  {tab.count}
                </span>
              )}
            </button>
          ))}
        </div>
      </div>

      {error && (
        <div className="p-3.5 bg-rose-950/50 border border-rose-900/50 text-rose-300 text-xs rounded-xl flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <AlertTriangle className="w-4 h-4 text-rose-400 shrink-0" />
            <span>{error}</span>
          </div>
          <button
            type="button"
            onClick={() => setError('')}
            className="text-rose-400 hover:text-white cursor-pointer"
            aria-label="Dismiss error"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
      )}

      {/* Discover Tab */}
      {activeTab === 'discover' && (
        <div className="space-y-5">
          <div className="relative max-w-xl">
            <Search className="w-4 h-4 text-slate-500 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
              placeholder="Search registered users by username (e.g. varun, alex)..."
              aria-label="Search users by username"
              className="w-full pl-10 pr-10 py-3 bg-slate-900 border border-slate-800 rounded-xl text-sm text-slate-100 placeholder:text-slate-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500 transition"
            />
            {searchInput && (
              <button
                type="button"
                onClick={() => setSearchInput('')}
                className="absolute right-3.5 top-1/2 -translate-y-1/2 text-slate-500 hover:text-white cursor-pointer"
                aria-label="Clear username search"
              >
                <X className="w-4 h-4" />
              </button>
            )}
          </div>

          <div className="flex items-center justify-between text-xs text-slate-400">
            <span>
              {debouncedQuery
                ? `Matching "@${debouncedQuery}" (${discoverTotal})`
                : `Discover developers (${discoverTotal})`}
            </span>
            {isSearching && (
              <span className="inline-flex items-center gap-1.5 text-indigo-400">
                <RefreshCw className="w-3.5 h-3.5 animate-spin" />
                Searching...
              </span>
            )}
          </div>

          {!isSearching && discoverResults.length === 0 ? (
            <div className="bg-slate-900/60 border border-slate-800 rounded-2xl p-10 text-center">
              <Users className="w-8 h-8 text-slate-600 mx-auto mb-3" />
              <h3 className="text-sm font-bold text-slate-200">No users found</h3>
              <p className="text-xs text-slate-500 mt-1">
                {debouncedQuery
                  ? `No registered developers matched username "${debouncedQuery}".`
                  : 'No other registered users are available to discover yet.'}
              </p>
            </div>
          ) : (
            <>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                {discoverResults.map(renderUserCard)}
              </div>

              {discoverHasMore && (
                <div className="flex justify-center pt-2">
                  <button
                    type="button"
                    disabled={isSearching}
                    onClick={() => fetchSearchResults(debouncedQuery, discoverPage + 1, true)}
                    className="px-5 py-2 rounded-xl bg-slate-900 hover:bg-slate-800 border border-slate-700 text-xs font-semibold text-slate-200 transition cursor-pointer disabled:opacity-50"
                  >
                    {isSearching ? 'Loading...' : 'Load More People'}
                  </button>
                </div>
              )}
            </>
          )}
        </div>
      )}

      {/* Incoming Requests Tab */}
      {activeTab === 'incoming' && (
        <div className="space-y-4">
          {isLoadingLists ? (
            <div className="p-8 text-center text-xs text-slate-400">Loading incoming requests...</div>
          ) : incomingRequests.length === 0 ? (
            <div className="bg-slate-900/60 border border-slate-800 rounded-2xl p-10 text-center">
              <UserPlus className="w-8 h-8 text-slate-600 mx-auto mb-3" />
              <h3 className="text-sm font-bold text-slate-200">No incoming connection requests</h3>
              <p className="text-xs text-slate-500 mt-1">
                When someone sends you a connection request, it will appear here.
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              {incomingRequests.map((req) => renderUserCard(req.user))}
            </div>
          )}
        </div>
      )}

      {/* Sent Requests Tab */}
      {activeTab === 'outgoing' && (
        <div className="space-y-4">
          {isLoadingLists ? (
            <div className="p-8 text-center text-xs text-slate-400">Loading outgoing requests...</div>
          ) : outgoingRequests.length === 0 ? (
            <div className="bg-slate-900/60 border border-slate-800 rounded-2xl p-10 text-center">
              <Clock className="w-8 h-8 text-slate-600 mx-auto mb-3" />
              <h3 className="text-sm font-bold text-slate-200">No pending outgoing requests</h3>
              <p className="text-xs text-slate-500 mt-1">
                Search for developers under Discover to send a connection request.
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              {outgoingRequests.map((req) => renderUserCard(req.user))}
            </div>
          )}
        </div>
      )}

      {/* Connections Tab */}
      {activeTab === 'connections' && (
        <div className="space-y-4">
          {isLoadingLists ? (
            <div className="p-8 text-center text-xs text-slate-400">Loading connections...</div>
          ) : connections.length === 0 ? (
            <div className="bg-slate-900/60 border border-slate-800 rounded-2xl p-10 text-center">
              <UserCheck className="w-8 h-8 text-slate-600 mx-auto mb-3" />
              <h3 className="text-sm font-bold text-slate-200">No connections yet</h3>
              <p className="text-xs text-slate-500 mt-1">
                Accept an incoming request or connect with a developer to start private messaging.
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              {connections.map(renderUserCard)}
            </div>
          )}
        </div>
      )}

      {/* Public Profile Modal */}
      {(selectedProfile || isLoadingProfile) && (
        <div
          className="fixed inset-0 z-50 bg-black/75 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={() => !isLoadingProfile && setSelectedProfile(null)}
        >
          <div
            className="w-full max-w-lg bg-slate-900 border border-slate-800 rounded-2xl p-6 shadow-2xl relative text-slate-100"
            onClick={(e) => e.stopPropagation()}
          >
            {isLoadingProfile && !selectedProfile ? (
              <div className="py-10 text-center text-xs text-slate-400 flex items-center justify-center gap-2">
                <RefreshCw className="w-4 h-4 animate-spin text-indigo-400" />
                <span>Loading public profile...</span>
              </div>
            ) : (
              selectedProfile && (
                <div className="space-y-5">
                  <button
                    type="button"
                    onClick={() => setSelectedProfile(null)}
                    className="absolute top-4 right-4 text-slate-400 hover:text-white p-1.5 rounded-lg hover:bg-slate-800 transition cursor-pointer"
                    aria-label="Close profile"
                  >
                    <X className="w-4 h-4" />
                  </button>

                  <div className="flex items-start gap-4">
                    <UserAvatar
                      src={selectedProfile.avatar}
                      name={selectedProfile.fullName}
                      username={selectedProfile.username}
                      sizeClass="w-16 h-16"
                      textClass="text-lg"
                    />
                    <div className="min-w-0 flex-1 pr-6">
                      <h2 className="text-lg font-black text-white truncate">
                        {selectedProfile.fullName || selectedProfile.username}
                      </h2>
                      <p className="text-xs font-mono text-indigo-400">@{selectedProfile.username}</p>
                      {selectedProfile.role && (
                        <p className="text-xs text-slate-300 mt-1">{selectedProfile.role}</p>
                      )}
                      <div className="flex flex-wrap items-center gap-3 mt-2 text-[11px] text-slate-400">
                        {selectedProfile.location && (
                          <span className="inline-flex items-center gap-1">
                            <MapPin className="w-3.5 h-3.5 text-indigo-400" />
                            {selectedProfile.location}
                          </span>
                        )}
                        {selectedProfile.experience && (
                          <span className="px-2 py-0.5 rounded bg-slate-950 border border-slate-800 font-mono">
                            {selectedProfile.experience}
                          </span>
                        )}
                      </div>
                    </div>
                  </div>

                  {selectedProfile.bio && (
                    <div className="p-3.5 rounded-xl bg-slate-950/70 border border-slate-800/80 text-xs text-slate-300 leading-relaxed">
                      {selectedProfile.bio}
                    </div>
                  )}

                  {selectedProfile.skills?.length > 0 && (
                    <div>
                      <h4 className="text-[11px] uppercase font-mono text-slate-400 mb-2">Skills</h4>
                      <div className="flex flex-wrap gap-1.5">
                        {selectedProfile.skills.map((skill) => (
                          <span
                            key={skill}
                            className="px-2.5 py-1 rounded-lg bg-slate-950 border border-slate-800 text-xs font-mono text-indigo-300"
                          >
                            {skill}
                          </span>
                        ))}
                      </div>
                    </div>
                  )}

                  {(selectedProfile.githubUrl ||
                    selectedProfile.linkedinUrl ||
                    selectedProfile.portfolioUrl) && (
                    <div className="flex items-center gap-3 pt-1">
                      {selectedProfile.githubUrl && (
                        <a
                          href={selectedProfile.githubUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white"
                        >
                          <Github className="w-4 h-4" /> GitHub
                        </a>
                      )}
                      {selectedProfile.linkedinUrl && (
                        <a
                          href={selectedProfile.linkedinUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white"
                        >
                          <Linkedin className="w-4 h-4" /> LinkedIn
                        </a>
                      )}
                      {selectedProfile.portfolioUrl && (
                        <a
                          href={selectedProfile.portfolioUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white"
                        >
                          <Globe className="w-4 h-4" /> Portfolio
                        </a>
                      )}
                    </div>
                  )}

                  <div className="pt-4 border-t border-slate-800 flex items-center justify-end gap-2">
                    {selectedProfile.connectionStatus !== 'SELF' &&
                      renderConnectionActions(selectedProfile)}
                  </div>
                </div>
              )
            )}
          </div>
        </div>
      )}
    </div>
  );
}
