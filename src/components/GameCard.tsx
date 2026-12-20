import React, { useState } from 'react';
import { Play, Star, Trash2 } from 'lucide-react';
import type { RomRecord } from '../types/emulator';

const COVER_URLS: Record<RomRecord['coverVariant'], string> = {
  starfield: '/src/assets/images/cartridge_art_starfield_1797771302065.jpg',
  citadel: '/src/assets/images/cartridge_art_citadel_1797771301899.jpg',
  hardware: '/src/assets/images/firenes_hero_backdrop_1797771301338.jpg',
};

interface GameCardProps {
  rom: RomRecord;
  onPlay: (rom: RomRecord) => void;
  onToggleFavorite: (rom: RomRecord) => void;
  onDelete: (rom: RomRecord) => void;
}

function formatSize(bytes: number): string {
  const kb = Math.round(bytes / 1024);
  return `${kb} KB`;
}

function formatRelativeTime(ts: number | null): string {
  if (!ts) return 'Noch nicht gespielt';
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return 'Gerade eben';
  const mins = Math.floor(diffSec / 60);
  if (mins < 60) return `Vor ${mins} Min.`;
  const hours = Math.floor(mins / 60);
  if (hours < 24) return `Vor ${hours} Std.`;
  const days = Math.floor(hours / 24);
  return `Vor ${days} Tg.`;
}

export const GameCard: React.FC<GameCardProps> = ({
  rom,
  onPlay,
  onToggleFavorite,
  onDelete,
}) => {
  const [imgError, setImgError] = useState(false);

  return (
    <article className="group flex flex-col overflow-hidden rounded-2xl border border-white/[0.08] bg-[#141923] transition-colors hover:border-white/[0.16]">
      {/* Large 10-Foot Focusable Cartridge Cover Button */}
      <button
        type="button"
        data-tv-focus="true"
        onClick={() => onPlay(rom)}
        className="tv-focusable relative aspect-[4/3] w-full overflow-hidden bg-[#0F131B] text-left focus-visible:z-10"
      >
        {!imgError ? (
          <img
            src={COVER_URLS[rom.coverVariant]}
            alt={rom.title}
            referrerPolicy="no-referrer"
            onError={() => setImgError(true)}
            className="h-full w-full object-cover transition-transform duration-200 group-hover:scale-[1.03]"
          />
        ) : (
          <div className="flex h-full w-full items-center justify-center bg-gradient-to-br from-[#1A202D] to-[#0D1017] p-6">
            <span className="font-display text-center text-xl font-bold text-slate-300">
              {rom.title}
            </span>
          </div>
        )}

        {/* Measured Contrast Scrim */}
        <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/85 via-black/25 to-transparent" />

        {/* Play Affordance on Hover/Focus */}
        <div className="absolute right-4 bottom-4 flex h-11 w-11 items-center justify-center rounded-full bg-red-600 text-white opacity-90 shadow-md transition-transform duration-150 group-hover:scale-105">
          <Play className="ml-0.5 h-5 w-5 fill-current" />
        </div>

        {/* Title Over Scrim */}
        <div className="absolute right-16 bottom-4 left-4">
          <h3 className="font-display truncate text-lg font-semibold text-white">
            {rom.title}
          </h3>
          <p className="mt-0.5 truncate text-xs text-slate-300">
            {rom.mapperName}
            <span aria-hidden="true"> · </span>
            <span className="font-mono-tabular">{formatSize(rom.sizeBytes)}</span>
          </p>
        </div>
      </button>

      {/* Clean Unboxed Metadata & TV-Accessible Actions */}
      <div className="flex items-center justify-between gap-3 px-4 py-3.5">
        <div className="min-w-0 text-xs text-slate-400">
          <p className="truncate">{formatRelativeTime(rom.lastPlayedAt)}</p>
          {rom.sourceArchive && (
            <p className="mt-0.5 truncate text-slate-500">ZIP: {rom.sourceArchive}</p>
          )}
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            data-tv-focus="true"
            aria-label={rom.isFavorite ? 'Aus Favoriten entfernen' : 'Zu Favoriten hinzufügen'}
            onClick={() => onToggleFavorite(rom)}
            className={`tv-focusable flex h-10 w-10 items-center justify-center rounded-lg border transition-colors ${
              rom.isFavorite
                ? 'border-amber-500/40 bg-amber-500/15 text-amber-400'
                : 'border-white/[0.08] bg-white/[0.03] text-slate-400 hover:text-white'
            }`}
          >
            <Star className={`h-4 w-4 ${rom.isFavorite ? 'fill-current' : ''}`} />
          </button>

          <button
            type="button"
            data-tv-focus="true"
            aria-label={`${rom.title} entfernen`}
            onClick={() => onDelete(rom)}
            className="tv-focusable flex h-10 w-10 items-center justify-center rounded-lg border border-white/[0.08] bg-white/[0.03] text-slate-400 transition-colors hover:border-red-500/40 hover:bg-red-500/10 hover:text-red-400"
          >
            <Trash2 className="h-4 w-4" />
          </button>
        </div>
      </div>
    </article>
  );
};
