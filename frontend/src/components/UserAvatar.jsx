import React, { useEffect, useState } from 'react';

export default function UserAvatar({ src, name, username, sizeClass = 'w-10 h-10', textClass = 'text-xs' }) {
  const [imgFailed, setImgFailed] = useState(false);

  useEffect(() => {
    setImgFailed(false);
  }, [src]);

  const label = (name || username || '?').trim();
  const initials = label
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((part) => part[0]?.toUpperCase() || '')
    .join('') || '?';

  if (src && !imgFailed) {
    return (
      <img
        src={src}
        alt={label}
        onError={() => setImgFailed(true)}
        className={`${sizeClass} rounded-xl object-cover border border-slate-700/80 shrink-0 bg-slate-900`}
      />
    );
  }

  return (
    <div
      className={`${sizeClass} rounded-xl border border-indigo-500/30 bg-indigo-950/60 text-indigo-300 font-bold flex items-center justify-center shrink-0 select-none ${textClass}`}
      aria-label={label}
    >
      {initials}
    </div>
  );
}
