import React from 'react';
import {
  Clock,
  FolderArchive,
  Gamepad2,
  Info,
  Library,
  Settings,
  Star,
} from 'lucide-react';
import type { NavSection } from '../types/emulator';

interface TvSidebarProps {
  activeSection: NavSection;
  onSelectSection: (section: NavSection) => void;
  counts: {
    library: number;
    recent: number;
    favorites: number;
  };
  connectedGamepad: string | null;
}

const MENU_ITEMS: Array<{
  id: NavSection;
  label: string;
  icon: React.ComponentType<{ className?: string }>;
}> = [
  { id: 'library', label: 'Spielebibliothek', icon: Library },
  { id: 'import', label: 'ZIP-ROM importieren', icon: FolderArchive },
  { id: 'recent', label: 'Letzte Spiele', icon: Clock },
  { id: 'favorites', label: 'Favoriten', icon: Star },
  { id: 'settings', label: 'Einstellungen', icon: Settings },
  { id: 'about', label: 'Über die App', icon: Info },
];

export const TvSidebar: React.FC<TvSidebarProps> = ({
  activeSection,
  onSelectSection,
  counts,
  connectedGamepad,
}) => {
  const getCount = (id: NavSection): number | null => {
    if (id === 'library') return counts.library;
    if (id === 'recent') return counts.recent;
    if (id === 'favorites') return counts.favorites;
    return null;
  };

  return (
    <aside
      aria-label="Hauptmenü"
      className="flex w-64 shrink-0 flex-col justify-between border-r border-white/[0.07] bg-[#11151C] px-4 py-6 lg:w-72 lg:px-5"
    >
      <div>
        {/* Brand Wordmark */}
        <div className="mb-8 flex items-center gap-3 px-3">
          <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-red-600 text-white shadow-sm">
            <Gamepad2 className="h-5 w-5" />
          </div>
          <span className="font-display text-xl font-bold tracking-tight text-white whitespace-nowrap">
            FireNES TV
          </span>
        </div>

        {/* Exact 6-Item Main Menu */}
        <nav className="flex flex-col gap-1.5">
          {MENU_ITEMS.map((item) => {
            const Icon = item.icon;
            const isActive = activeSection === item.id;
            const count = getCount(item.id);

            return (
              <button
                key={item.id}
                type="button"
                data-tv-focus="true"
                data-tv-nav={item.id}
                onClick={() => onSelectSection(item.id)}
                className={`tv-focusable group flex w-full items-center justify-between rounded-xl px-4 py-3.5 text-left text-[15px] font-medium whitespace-nowrap ${
                  isActive
                    ? 'bg-red-600 text-white shadow-sm'
                    : 'text-slate-300 hover:bg-white/[0.06] hover:text-white'
                }`}
              >
                <span className="flex items-center gap-3.5 truncate">
                  <Icon
                    className={`h-5 w-5 shrink-0 ${
                      isActive ? 'text-white' : 'text-slate-400 group-hover:text-white'
                    }`}
                  />
                  <span className="truncate">{item.label}</span>
                </span>
                {count !== null && (
                  <span
                    className={`font-mono-tabular ml-2 text-xs font-semibold ${
                      isActive ? 'text-white/90' : 'text-slate-500'
                    }`}
                  >
                    {count}
                  </span>
                )}
              </button>
            );
          })}
        </nav>
      </div>

      {/* Quiet TV Remote & Gamepad Guidance */}
      <div className="space-y-2.5 border-t border-white/[0.07] px-3 pt-5 text-xs text-slate-400">
        <div className="flex items-center justify-between">
          <span>Fernbedienung</span>
          <span className="font-mono-tabular text-slate-300">D-Pad · OK · Esc</span>
        </div>
        <div className="flex items-center justify-between gap-2">
          <span className="shrink-0">Gamepad</span>
          <span className="truncate text-right text-slate-300">
            {connectedGamepad ? connectedGamepad : 'Bereit (BT / USB)'}
          </span>
        </div>
      </div>
    </aside>
  );
};
