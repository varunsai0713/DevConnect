import React, { useEffect, useState } from 'react';
import {
  FileText,
  Download,
  Eye,
  Film,
  Image as ImageIcon,
  AlertCircle,
  Loader2,
} from 'lucide-react';
import {
  fetchAuthenticatedBlobUrl,
  downloadAuthenticatedAttachment,
} from '../api/client';

export function formatFileSize(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export default function AttachmentMessageItem({ attachment, isOwn, onPreview }) {
  const [blobUrl, setBlobUrl] = useState('');
  const [loadingMedia, setLoadingMedia] = useState(
    attachment?.category === 'IMAGE' || attachment?.category === 'VIDEO'
  );
  const [mediaError, setMediaError] = useState('');
  const [downloading, setDownloading] = useState(false);

  const isImage = attachment?.category === 'IMAGE';
  const isVideo = attachment?.category === 'VIDEO';
  const extUpper = (attachment?.fileExtension || 'FILE').toUpperCase();
  const canPreviewDoc =
    attachment?.category === 'DOCUMENT' &&
    ['pdf', 'txt'].includes((attachment?.fileExtension || '').toLowerCase());

  useEffect(() => {
    if (!attachment?.downloadUrl || (!isImage && !isVideo)) {
      setLoadingMedia(false);
      return;
    }

    let cancelled = false;
    let createdUrl = '';
    const controller = new AbortController();
    setLoadingMedia(true);
    setMediaError('');

    fetchAuthenticatedBlobUrl(attachment.downloadUrl, true, controller.signal)
      .then(({ objectUrl }) => {
        if (cancelled) {
          URL.revokeObjectURL(objectUrl);
          return;
        }
        createdUrl = objectUrl;
        setBlobUrl(objectUrl);
      })
      .catch((err) => {
        if (!cancelled && err?.name !== 'AbortError') {
          setMediaError(err?.message || 'Unable to load media');
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoadingMedia(false);
        }
      });

    return () => {
      cancelled = true;
      controller.abort();
      if (createdUrl) {
        URL.revokeObjectURL(createdUrl);
      }
    };
  }, [attachment?.id, attachment?.downloadUrl, isImage, isVideo]);

  const handleDownload = async (e) => {
    e.stopPropagation();
    if (!attachment?.downloadUrl || downloading) return;
    setDownloading(true);
    try {
      await downloadAuthenticatedAttachment(attachment.downloadUrl, attachment.originalFilename);
    } catch (err) {
      setMediaError(err?.message || 'Download failed');
    } finally {
      setDownloading(false);
    }
  };

  const handlePreviewClick = async (e) => {
    e.stopPropagation();
    if (typeof onPreview !== 'function') return;
    if (blobUrl) {
      onPreview(attachment, blobUrl);
      return;
    }
    try {
      const { objectUrl } = await fetchAuthenticatedBlobUrl(attachment.downloadUrl, true);
      onPreview(attachment, objectUrl, true);
    } catch (err) {
      setMediaError(err?.message || 'Unable to open preview');
    }
  };

  if (isImage) {
    return (
      <div className="rounded-xl overflow-hidden border border-white/10 bg-slate-950/50">
        {loadingMedia ? (
          <div className="w-56 h-40 flex items-center justify-center gap-2 text-xs text-slate-400">
            <Loader2 className="w-4 h-4 animate-spin" />
            <span>Loading photo...</span>
          </div>
        ) : mediaError || !blobUrl ? (
          <div className="p-3 flex items-center justify-between gap-3 text-xs text-rose-300">
            <span className="inline-flex items-center gap-1.5 truncate">
              <ImageIcon className="w-4 h-4 shrink-0" />
              {attachment.originalFilename}
            </span>
            <button
              type="button"
              onClick={handleDownload}
              className="px-2 py-1 rounded bg-slate-800 hover:bg-slate-700 text-slate-200 text-[11px] shrink-0 cursor-pointer"
            >
              Download
            </button>
          </div>
        ) : (
          <div className="relative group">
            <img
              src={blobUrl}
              alt={attachment.originalFilename}
              onClick={handlePreviewClick}
              className="max-h-64 max-w-full w-auto object-cover cursor-pointer hover:opacity-95 transition block"
            />
            <button
              type="button"
              onClick={handleDownload}
              title={`Download ${attachment.originalFilename}`}
              className="absolute bottom-2 right-2 p-1.5 rounded-lg bg-slate-950/80 hover:bg-slate-900 text-white border border-white/15 opacity-90 sm:opacity-0 sm:group-hover:opacity-100 transition cursor-pointer"
            >
              <Download className="w-3.5 h-3.5" />
            </button>
          </div>
        )}
        <div
          className={`px-2.5 py-1 flex items-center justify-between gap-2 text-[10px] ${
            isOwn ? 'bg-indigo-700/40 text-indigo-100' : 'bg-slate-950/70 text-slate-400'
          }`}
        >
          <span className="truncate">{attachment.originalFilename}</span>
          <span className="shrink-0">{formatFileSize(attachment.fileSize)}</span>
        </div>
      </div>
    );
  }

  if (isVideo) {
    return (
      <div className="rounded-xl overflow-hidden border border-white/10 bg-slate-950/60 max-w-xs sm:max-w-sm">
        {loadingMedia ? (
          <div className="w-64 h-40 flex items-center justify-center gap-2 text-xs text-slate-400">
            <Loader2 className="w-4 h-4 animate-spin" />
            <span>Loading video...</span>
          </div>
        ) : mediaError || !blobUrl ? (
          <div className="p-3 flex items-center justify-between gap-2 text-xs text-rose-300">
            <span className="inline-flex items-center gap-1.5 truncate">
              <Film className="w-4 h-4 shrink-0" />
              {attachment.originalFilename}
            </span>
            <button
              type="button"
              onClick={handleDownload}
              className="px-2 py-1 rounded bg-slate-800 hover:bg-slate-700 text-slate-200 text-[11px] shrink-0 cursor-pointer"
            >
              Download
            </button>
          </div>
        ) : (
          <video
            src={blobUrl}
            controls
            preload="metadata"
            className="max-h-64 w-full bg-black block"
          />
        )}
        <div
          className={`px-2.5 py-1.5 flex items-center justify-between gap-2 text-[10px] ${
            isOwn ? 'bg-indigo-700/40 text-indigo-100' : 'bg-slate-950/70 text-slate-400'
          }`}
        >
          <span className="truncate">{attachment.originalFilename}</span>
          <div className="flex items-center gap-2 shrink-0">
            <span>{formatFileSize(attachment.fileSize)}</span>
            <button
              type="button"
              onClick={handleDownload}
              title="Download video"
              className="hover:text-white cursor-pointer"
            >
              <Download className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
      </div>
    );
  }

  // Document card
  return (
    <div
      className={`rounded-xl border px-3 py-2.5 flex items-center gap-3 min-w-[210px] max-w-full ${
        isOwn
          ? 'bg-indigo-700/45 border-indigo-400/30 text-white'
          : 'bg-slate-950/80 border-slate-700/70 text-slate-100'
      }`}
    >
      <div
        className={`w-9 h-9 rounded-lg flex items-center justify-center shrink-0 ${
          isOwn ? 'bg-indigo-500/40 text-white' : 'bg-indigo-500/15 text-indigo-400'
        }`}
      >
        <FileText className="w-4 h-4" />
      </div>
      <div className="flex-1 min-w-0">
        <p className="text-xs font-semibold truncate">{attachment.originalFilename}</p>
        <p className={`text-[10px] font-mono ${isOwn ? 'text-indigo-200/90' : 'text-slate-400'}`}>
          {extUpper} · {formatFileSize(attachment.fileSize)}
        </p>
        {mediaError && (
          <p className="text-[10px] text-rose-300 mt-0.5 flex items-center gap-1">
            <AlertCircle className="w-3 h-3 shrink-0" />
            <span className="truncate">{mediaError}</span>
          </p>
        )}
      </div>
      <div className="flex items-center gap-1 shrink-0">
        {canPreviewDoc && (
          <button
            type="button"
            onClick={handlePreviewClick}
            title="Preview document"
            className={`p-1.5 rounded-lg transition cursor-pointer ${
              isOwn ? 'hover:bg-indigo-500/50 text-white' : 'hover:bg-slate-800 text-slate-300'
            }`}
          >
            <Eye className="w-3.5 h-3.5" />
          </button>
        )}
        <button
          type="button"
          onClick={handleDownload}
          disabled={downloading}
          title={`Download ${attachment.originalFilename}`}
          className={`p-1.5 rounded-lg transition cursor-pointer disabled:opacity-50 ${
            isOwn ? 'hover:bg-indigo-500/50 text-white' : 'hover:bg-slate-800 text-slate-300'
          }`}
        >
          {downloading ? (
            <Loader2 className="w-3.5 h-3.5 animate-spin" />
          ) : (
            <Download className="w-3.5 h-3.5" />
          )}
        </button>
      </div>
    </div>
  );
}
