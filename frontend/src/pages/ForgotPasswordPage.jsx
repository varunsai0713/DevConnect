import React, { useState } from 'react';
import { useNavigate, Link } from 'react-router-dom';
import {
  Shield,
  Mail,
  RefreshCw,
  CheckCircle,
  AlertTriangle,
  ArrowLeft,
} from 'lucide-react';
import { apiRequest } from '../api/client';
import { isValidEmail, normalizeEmail } from '../utils/authValidation';

export default function ForgotPasswordPage() {
  const navigate = useNavigate();
  const [email, setEmail] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState(false);
  const [successMessage, setSuccessMessage] = useState('');

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');
    setSuccess(false);
    setSuccessMessage('');

    const normalizedEmail = normalizeEmail(email);
    if (!normalizedEmail) {
      setError('Please enter your registered email address.');
      return;
    }
    if (!isValidEmail(normalizedEmail)) {
      setError('Please provide a valid email address.');
      return;
    }

    setIsSubmitting(true);
    try {
      const response = await apiRequest('/auth/forgot-password', {
        method: 'POST',
        body: { email: normalizedEmail },
      });
      setSuccess(true);
      setSuccessMessage(
        response?.message ||
          'If an account with that email exists, a password reset link has been sent.'
      );
    } catch (err) {
      setError(
        err?.message || 'Unable to process password reset request right now. Please try again.'
      );
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div id="forgot-root" className="min-h-screen bg-[#020617] text-slate-150 font-sans flex flex-col justify-center relative py-12 px-4 sm:px-6">
      {/* Absolute Geometric Grid Background Theme */}
      <div
        className="absolute inset-0 pointer-events-none opacity-[0.06] z-0"
        style={{
          backgroundImage: 'linear-gradient(#475569 1px, transparent 1px), linear-gradient(90deg, #475569 1px, transparent 1px)',
          backgroundSize: '40px 40px',
        }}
      />

      {/* Ambient Radial Glows */}
      <div className="absolute top-10 left-1/4 w-[400px] h-[400px] bg-indigo-500/10 blur-[120px] rounded-full pointer-events-none z-0" />
      <div className="absolute bottom-10 right-1/4 w-[350px] h-[350px] bg-blue-500/10 blur-[100px] rounded-full pointer-events-none z-0" />

      {/* Navigation Brand */}
      <div className="absolute top-4 left-6 flex items-center gap-2 z-10">
        <Link to="/" className="flex items-center gap-2 group">
          <div className="w-8 h-8 bg-indigo-600 rounded-sm flex items-center justify-center transform rotate-45 border border-indigo-400/30 group-hover:bg-indigo-500 transition shadow-md shadow-indigo-600/20">
            <Shield className="h-2.5 w-2.5 text-indigo-300 transform -rotate-45" />
          </div>
          <span className="text-sm font-black tracking-tighter text-white">DEVCONNECT</span>
        </Link>
      </div>

      <div className="w-full max-w-md mx-auto relative z-10 bg-slate-900/90 border border-slate-800/80 rounded-2xl p-7 sm:p-9 shadow-2xl backdrop-blur-sm">
        <div className="mb-6">
          <Link
            to="/login"
            className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white transition group mb-4"
          >
            <ArrowLeft className="w-3.5 h-3.5 transform group-hover:-translate-x-0.5 transition" />
            <span>Back to Sign In</span>
          </Link>
          <h1 className="text-2xl font-black text-white tracking-tight">Forgot Password</h1>
          <p className="text-xs text-slate-400 mt-1.5 leading-relaxed">
            Enter your registered email address and we will send you a secure link to reset your password.
          </p>
        </div>

        {error && (
          <div role="alert" className="mb-4 p-3.5 bg-rose-950/50 border border-rose-900/50 text-rose-400 text-xs rounded-lg flex items-start gap-2.5 leading-relaxed">
            <AlertTriangle className="w-4 h-4 text-rose-400 shrink-0 mt-0.5" />
            <span>{error}</span>
          </div>
        )}

        {!success ? (
          <form onSubmit={handleSubmit} noValidate className="space-y-4">
            <div>
              <label htmlFor="forgot-email" className="block text-xs font-medium text-slate-300 mb-1.5">
                Email Address
              </label>
              <div className="relative">
                <Mail className="absolute left-3.5 top-1/2 -translate-y-1/2 h-4 w-4 text-slate-500" />
                <input
                  id="forgot-email"
                  type="email"
                  name="email"
                  autoComplete="email"
                  required
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="Enter your registered email"
                  disabled={isSubmitting}
                  className="w-full bg-slate-950 border border-slate-800 rounded-lg pl-10 pr-3.5 py-2.5 text-sm text-slate-200 placeholder:text-slate-600 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500 transition disabled:opacity-50"
                />
              </div>
            </div>

            <button
              type="submit"
              disabled={isSubmitting}
              className="w-full mt-2 bg-indigo-600 hover:bg-indigo-500 active:bg-indigo-700 text-white font-semibold py-3 px-4 rounded-lg cursor-pointer transition duration-150 flex items-center justify-center gap-2 text-sm shadow-md shadow-indigo-600/20 disabled:opacity-60"
            >
              {isSubmitting ? (
                <>
                  <RefreshCw className="w-4 h-4 animate-spin text-white" />
                  <span>Sending Reset Link...</span>
                </>
              ) : (
                <span>Send Reset Link</span>
              )}
            </button>
          </form>
        ) : (
          <div role="status" className="p-4 bg-emerald-950/40 border border-emerald-900/60 rounded-xl space-y-3.5">
            <div className="flex items-center gap-2.5">
              <CheckCircle className="w-5 h-5 text-emerald-400 shrink-0" />
              <span className="text-xs font-bold text-emerald-300">Check Your Inbox</span>
            </div>
            <p className="text-xs text-slate-300 leading-relaxed">
              {successMessage}
            </p>
            <p className="text-[11px] text-slate-400 leading-relaxed">
              The reset link expires in 15 minutes and can only be used once. If you do not see the email, check your spam folder.
            </p>
            <div className="pt-1 flex flex-col sm:flex-row gap-2">
              <button
                type="button"
                onClick={() => navigate('/login')}
                className="flex-1 bg-indigo-600 hover:bg-indigo-500 text-xs text-white py-2.5 px-3 rounded-lg font-semibold cursor-pointer transition"
              >
                Back to Sign In
              </button>
              <button
                type="button"
                onClick={() => {
                  setSuccess(false);
                  setSuccessMessage('');
                  setError('');
                }}
                className="flex-1 bg-slate-950 hover:bg-slate-900 text-xs text-slate-300 hover:text-white border border-slate-800 py-2.5 px-3 rounded-lg font-semibold cursor-pointer transition"
              >
                Try Another Email
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
