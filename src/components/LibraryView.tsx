import React, { useMemo, useState } from 'react';
import { FolderArchive, Play, Search, Sparkles } from 'lucide-react';
import type { RomRecord, SortMode } from '../types/emulator';
import { GameCard } from './GameCard';

interface LibraryViewProps {
  mode: 'library' | 'recent' | 'favorites';
  roms: RomRecord[];
  onPlay: (rom: RomRecord) => void;
  onToggleFavorite: (rom: RomRecord) => void;
  onDelete: (rom: RomRecord) => void;
  onOpenImport: () => void;
  onImportHomebrew: () => void;
  isImportingHomebrew: boolean;
}

const HEADINGS: Record<LibraryViewProps['mode'], { title: string; subtitle: string }> = {
  library: {
    title: 'Spielebibliothek',
    subtitle: 'Alle importierten NES-ROMs, optimiert für 1080p- und 4K-Fernseher.',
  },
  recent: {
    title: 'Letzte Spiele',
    subtitle: 'Direkt dort weiterspielen, wo du zuletzt aufgehört hast.',
  },
  favorites: {
    title: 'Favoriten',
    subtitle: 'Deine markierten Lieblingsspiele für den schnellen Zugriff per Fernbedienung.',
  },
};

export const LibraryView: React.FC<LibraryViewProps> = ({
  mode,
  roms,
  onPlay,
  onToggleFavorite,
  onDelete,
  onOpenImport,
  onImportHomebrew,
  isImportingHomebrew,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [sortMode, setSortMode] = useState<SortMode>(mode === 'recent' ? 'recent' : 'name');

  const lastPlayedRom = useMemo(() => {
    const played = roms.filter((r) => r.lastPlayedAt !== null);
    played.sort((a, b) => (b.lastPlayedAt ?? 0) - (a.lastPlayedAt ?? 0));
    return played[0] ?? roms[0] ?? null;
  }, [roms]);

  const filteredRoms = useMemo(() => {
    let list = [...roms];

    if (mode === 'recent') {
      list = list.filter((r) => r.lastPlayedAt !== null);
    } else if (mode === 'favorites') {
      list = list.filter((r) => r.isFavorite);
    }

    const q = searchQuery.trim().toLowerCase();
    if (q) {
      list = list.filter(
        (r) =>
          r.title.toLowerCase().includes(q) ||
          r.fileName.toLowerCase().includes(q) ||
          r.mapperName.toLowerCase().includes(q)
      );
    }

    if (sortMode === 'name') {
      list.sort((a, b) => a.title.localeCompare(b.title, 'de'));
    } else if (sortMode === 'recent') {
      list.sort((a, b) => (b.lastPlayedAt ?? 0) - (a.lastPlayedAt ?? 0));
    } else {
      list.sort((a, b) => b.addedAt - a.addedAt);
    }

    return list;
  }, [roms, mode, searchQuery, sortMode]);

  const headerInfo = HEADINGS[mode];

  return (
    <div className="mx-auto max-w-[1280px] space-y-8">
      {/* Cinematic TV Hero Banner on Primary Library View */}
      {mode === 'library' && (
        <section className="relative overflow-hidden rounded-2xl border border-white/[0.08] bg-[#141923]">
          <img
            src="/src/assets/images/firenes_hero_backdrop_1797771301338.jpg"
            alt="FireNES TV Konsolen-Hardware"
            referrerPolicy="no-referrer"
            className="h-56 w-full object-cover object-center lg:h-64"
          />
          <div className="absolute inset-0 bg-gradient-to-r from-[#0B0D11]/95 via-[#0B0D11]/75 to-transparent" />

          <div className="absolute inset-0 flex flex-col justify-center px-8 py-6 lg:px-10">
            <h1 className="font-display max-w-xl text-3xl font-bold tracking-tight text-white lg:text-4xl">
              {lastPlayedRom ? lastPlayedRom.title : 'Klassisches 8-Bit-Gaming am Fernseher'}
            </h1>
            <p className="mt-2 max-w-lg text-sm leading-relaxed text-slate-300 lg:text-base">
              {lastPlayedRom
                ? `${lastPlayedRom.mapperName} · ${Math.round(lastPlayedRom.sizeBytes / 1024)} KB · 60 FPS NTSC-Emulation mit Save States und Gamepad-Steuerung.`
                : 'Importiere deine eigenen legalen .nes- oder .zip-ROMs oder teste den Emulator direkt mit den enthaltenen Open-Source-Homebrew-Cartridges.'}
            </p>
            <div className="mt-5 flex flex-wrap items-center gap-3">
              {lastPlayedRom ? (
                <button
                  type="button"
                  data-tv-focus="true"
                  onClick={() => onPlay(lastPlayedRom)}
                  className="tv-focusable inline-flex items-center gap-2.5 rounded-xl bg-red-600 px-6 py-3 text-sm font-semibold text-white hover:bg-red-500 whitespace-nowrap"
                >
                  <Play className="h-4 w-4 fill-current" />
                  {lastPlayedRom.lastPlayedAt ? 'Weiterspielen' : 'Jetzt starten'}
                </button>
              ) : (
                <button
                  type="button"
                  data-tv-focus="true"
                  disabled={isImportingHomebrew}
                  onClick={onImportHomebrew}
                  className="tv-focusable inline-flex items-center gap-2.5 rounded-xl bg-red-600 px-6 py-3 text-sm font-semibold text-white hover:bg-red-500 disabled:opacity-60 whitespace-nowrap"
                >
                  <Sparkles className="h-4 w-4" />
                  {isImportingHomebrew ? 'Importiere Homebrew-ZIP…' : 'Homebrew-Test-ZIP laden'}
                </button>
              )}

              <button
                type="button"
                data-tv-focus="true"
                onClick={onOpenImport}
                className="tv-focusable inline-flex items-center gap-2 rounded-xl border border-white/15 bg-white/[0.06] px-5 py-3 text-sm font-medium text-white hover:bg-white/[0.12] whitespace-nowrap"
              >
                <FolderArchive className="h-4 w-4" />
                Eigene ROMs / ZIP importieren
              </button>
            </div>
          </div>
        </section>
      )}

      {/* Section Header + Search & Sort Controls */}
      <div className="flex flex-col gap-4 md:flex-row md:items-end md:justify-between">
        <div>
          <h2 className="font-display text-2xl font-bold text-white lg:text-3xl">
            {headerInfo.title}
          </h2>
          <p className="mt-1 text-sm text-slate-400">{headerInfo.subtitle}</p>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          {/* Search Input */}
          <div className="relative">
            <Search className="pointer-events-none absolute top-1/2 left-3.5 h-4 w-4 -translate-y-1/2 text-slate-400" />
            <input
              type="search"
              data-tv-focus="true"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Spiel oder Mapper suchen…"
              className="tv-focusable w-60 rounded-xl border border-white/[0.1] bg-[#141923] py-2.5 pr-4 pl-10 text-sm text-white placeholder:text-slate-500 focus:border-red-500"
            />
          </div>

          {/* Segmented Sort Control */}
          <div
            role="group"
            aria-label="Sortierung"
            className="flex items-center gap-1 rounded-xl border border-white/[0.08] bg-[#141923] p-1"
          >
            {(
              [
                { id: 'name', label: 'Name' },
                { id: 'recent', label: 'Zuletzt gespielt' },
                { id: 'added', label: 'Neueste' },
              ] as Array<{ id: SortMode; label: string }>
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                data-tv-focus="true"
                onClick={() => setSortMode(opt.id)}
                className={`tv-focusable rounded-lg px-3.5 py-2 text-xs font-medium whitespace-nowrap ${
                  sortMode === opt.id
                    ? 'bg-red-600 text-white'
                    : 'text-slate-400 hover:text-white'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* Game Tile Grid or Helpful Empty State */}
      {filteredRoms.length > 0 ? (
        <div className="grid grid-cols-1 gap-6 sm:grid-cols-2 xl:grid-cols-3">
          {filteredRoms.map((rom) => (
            <GameCard
              key={rom.id}
              rom={rom}
              onPlay={onPlay}
              onToggleFavorite={onToggleFavorite}
              onDelete={onDelete}
            />
          ))}
        </div>
      ) : (
        <div className="flex flex-col items-center justify-center rounded-2xl border border-white/[0.08] bg-[#141923] px-8 py-16 text-center">
          <h3 className="font-display text-xl font-semibold text-white">
            {searchQuery
              ? 'Keine passenden Spiele gefunden'
              : mode === 'favorites'
              ? 'Noch keine Favoriten markiert'
              : mode === 'recent'
              ? 'Noch keine Spiele gestartet'
              : 'Deine Spielebibliothek ist noch leer'}
          </h3>
          <p className="mt-2 max-w-md text-sm text-slate-400">
            {searchQuery
              ? 'Passe deinen Suchbegriff an oder leere das Suchfeld.'
              : mode === 'favorites'
              ? 'Markiere Spiele in deiner Bibliothek mit dem Stern-Symbol, um sie hier anzuzeigen.'
              : mode === 'recent'
              ? 'Starte ein Spiel aus der Bibliothek — es erscheint automatisch in dieser Liste.'
              : 'Importiere deine eigenen .nes-Dateien oder ZIP-Archive. Alternativ kannst du das legale Open-Source-Homebrew-Test-ZIP erzeugen und direkt losspielen.'}
          </p>
          {!searchQuery && mode === 'library' && (
            <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
              <button
                type="button"
                data-tv-focus="true"
                onClick={onOpenImport}
                className="tv-focusable rounded-xl bg-red-600 px-5 py-3 text-sm font-semibold text-white hover:bg-red-500 whitespace-nowrap"
              >
                ZIP-ROM importieren
              </button>
              <button
                type="button"
                data-tv-focus="true"
                disabled={isImportingHomebrew}
                onClick={onImportHomebrew}
                className="tv-focusable rounded-xl border border-white/15 bg-white/[0.05] px-5 py-3 text-sm font-medium text-white hover:bg-white/[0.1] whitespace-nowrap"
              >
                Homebrew-Test-ROMs erzeugen
              </button>
            </div>
          )}
        </div>
      )}
    </div>
  );
};
