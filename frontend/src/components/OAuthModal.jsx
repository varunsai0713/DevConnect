import React, { useState } from 'react';
import { X, RefreshCw } from 'lucide-react';

export default function OAuthModal({
  isOpen,
  provider,
  onClose,
  onAuthenticate,
  isSubmitting,
}) {
  const [selectedEmail, setSelectedEmail] = useState('');

  if (!isOpen) return null;

  const handleSelectAccount = (accountData) => {
    setSelectedEmail(accountData.email);
    onAuthenticate(accountData);
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-sm transition-opacity animate-in fade-in">
      <div 
        className="w-full max-w-[420px] bg-slate-900 border border-slate-800/90 rounded-2xl shadow-2xl overflow-hidden relative font-sans text-slate-100"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Top Close Button */}
        <button
          onClick={onClose}
          disabled={isSubmitting}
          className="absolute top-4 right-4 text-slate-400 hover:text-white p-1.5 rounded-full hover:bg-slate-800 transition cursor-pointer disabled:opacity-50"
          aria-label="Close"
        >
          <X className="w-4 h-4" />
        </button>

        {isSubmitting ? (
          /* Loading / Connecting state */
          <div className="p-10 text-center flex flex-col items-center justify-center min-h-[300px]">
            <RefreshCw className="w-8 h-8 text-indigo-400 animate-spin mb-4" />
            <h3 className="text-base font-semibold text-white">
              Connecting with {provider}...
            </h3>
            <p className="text-xs text-slate-400 mt-1.5">
              Authenticating as {selectedEmail || 'selected account'} and preparing your workspace.
            </p>
          </div>
        ) : provider === 'LinkedIn' ? (
          /* LINKEDIN OAUTH DIALOG */
          <div className="p-6 sm:p-7">
            <div className="flex items-center gap-2.5 mb-1.5">
              <svg className="w-6 h-6 shrink-0" viewBox="0 0 24 24" fill="#0A66C2">
                <path d="M19 3a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h14m-.5 15.5v-5.3a3.26 3.26 0 0 0-3.26-3.26c-.85 0-1.84.52-2.28 1.3v-1.11h-2.79v8.37h2.79v-4.93c0-.77.62-1.4 1.39-1.4a1.4 1.4 0 0 1 1.4 1.4v4.93h2.75M6.88 8.56a1.68 1.68 0 0 0 1.68-1.68c0-.93-.75-1.69-1.68-1.69a1.69 1.69 0 0 0-1.69 1.69c0 .93.76 1.68 1.69 1.68m1.39 9.94v-8.37H5.5v8.37h2.77z"/>
              </svg>
              <h2 className="text-lg font-bold text-white tracking-tight">Sign in with LinkedIn</h2>
            </div>
            <p className="text-xs text-slate-400 mb-5">
              Authorize <span className="font-semibold text-slate-200">DevConnect</span> to access your LinkedIn identity.
            </p>

            <div className="p-4 rounded-xl border border-slate-800 bg-slate-950 mb-5">
              <div className="flex items-center gap-3">
                <img
                  src="https://images.unsplash.com/photo-1507003211169-0a1dd7228f2d?auto=format&fit=crop&q=80&w=150"
                  alt="LinkedIn User"
                  className="w-11 h-11 rounded-full object-cover border border-slate-700"
                />
                <div>
                  <div className="text-sm font-semibold text-white">Alex Rivera</div>
                  <div className="text-xs text-slate-400">alex.rivera@linkedin.com</div>
                  <div className="text-[10px] text-indigo-400 font-medium mt-0.5">Full Stack Engineer</div>
                </div>
              </div>
            </div>

            <button
              type="button"
              onClick={() => handleSelectAccount({
                email: 'alex.rivera@linkedin.com',
                fullName: 'Alex Rivera',
                username: 'alex_linkedin',
                avatar: 'https://images.unsplash.com/photo-1507003211169-0a1dd7228f2d?auto=format&fit=crop&q=80&w=150'
              })}
              className="w-full bg-[#0A66C2] hover:bg-[#084e96] text-white font-medium py-3 px-4 rounded-lg transition duration-150 text-sm shadow-xs cursor-pointer flex items-center justify-center gap-2"
            >
              Continue as Alex Rivera
            </button>
          </div>
        ) : (
          /* GITHUB OAUTH DIALOG */
          <div className="p-6 sm:p-7">
            <div className="flex items-center gap-2.5 mb-1.5">
              <svg className="w-6 h-6 shrink-0" viewBox="0 0 24 24" fill="#FFFFFF">
                <path fillRule="evenodd" clipRule="evenodd" d="M12 2C6.477 2 2 6.484 2 12.017c0 4.425 2.865 8.18 6.839 9.504.5.092.682-.217.682-.483 0-.237-.008-.868-.013-1.703-2.782.605-3.369-1.343-3.369-1.343-.454-1.158-1.11-1.466-1.11-1.466-.908-.62.069-.608.069-.608 1.003.07 1.53 1.032 1.53 1.032.892 1.53 2.341 1.088 2.91.832.092-.647.35-1.088.636-1.338-2.22-.253-4.555-1.113-4.555-4.951 0-1.093.39-1.988 1.029-2.688-.103-.253-.446-1.272.098-2.65 0 0 .84-.27 2.75 1.026A9.564 9.564 0 0112 6.844c.85.004 1.705.115 2.504.337 1.909-1.296 2.747-1.027 2.747-1.027.546 1.379.202 2.398.1 2.651.64.7 1.028 1.595 1.028 2.688 0 3.848-2.339 4.695-4.566 4.943.359.309.678.92.678 1.855 0 1.338-.012 2.419-.012 2.747 0 .268.18.58.688.482A10.019 10.019 0 0022 12.017C22 6.484 17.522 2 12 2z"/>
              </svg>
              <h2 className="text-lg font-bold text-white tracking-tight">Authorize DevConnect</h2>
            </div>
            <p className="text-xs text-slate-400 mb-5">
              Sign in using your <span className="font-semibold text-slate-200">GitHub</span> credentials.
            </p>

            <div className="p-4 rounded-xl border border-slate-800 bg-slate-950 mb-5">
              <div className="flex items-center gap-3">
                <img
                  src="https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&q=80&w=150"
                  alt="GitHub Developer"
                  className="w-11 h-11 rounded-full object-cover border border-slate-700"
                />
                <div>
                  <div className="text-sm font-semibold text-white">octodev</div>
                  <div className="text-xs text-slate-400">octodev@github.com</div>
                  <div className="text-[10px] text-emerald-400 font-medium mt-0.5">Verified GitHub Account</div>
                </div>
              </div>
            </div>

            <button
              type="button"
              onClick={() => handleSelectAccount({
                email: 'octodev@github.com',
                fullName: 'Octo Developer',
                username: 'octodev',
                avatar: 'https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&q=80&w=150'
              })}
              className="w-full bg-emerald-600 hover:bg-emerald-500 text-white font-medium py-3 px-4 rounded-lg transition duration-150 text-sm shadow-xs cursor-pointer flex items-center justify-center gap-2"
            >
              Authorize with GitHub
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
