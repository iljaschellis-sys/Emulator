import React, { useCallback, useEffect, useMemo, useState } from 'react';
import type {
  EmulatorSettings,
  ImportReport,
  NavSection,
  RomRecord,
  RomWithData,
} from './types/emulator';
import {
  deleteRom,
  getRomWithData,
  listRoms,
  putRom,
  updateRomMeta,
} from './storage/romDb';
import { loadSettings, saveSettings } from './storage/settingsStore';
import { buildAndImportHomebrewZip, importFilesToLibrary } from './emulator/romParser';
import { useTvNavigation } from './hooks/useTvNavigation';
import { TvSidebar } from './components/TvSidebar';
import { LibraryView } from './components/LibraryView';
import { ImportView } from './components/ImportView';
import { SettingsView } from './components/SettingsView';
import { AboutView } from './components/AboutView';
import { EmulatorPlayer } from './components/EmulatorPlayer';

export function App() {
  const [activeSection, setActiveSection] = useState<NavSection>('library');
  const [roms, setRoms] = useState<RomRecord[]>([]);
  const [loadingRoms, setLoadingRoms] = useState(true);
  const [settings, setSettings] = useState<EmulatorSettings>(() => loadSettings());
  const [activeRom, setActiveRom] = useState<RomWithData | null>(null);
  const [connectedGamepad, setConnectedGamepad] = useState<string | null>(null);
  const [isImportingHomebrew, setIsImportingHomebrew] = useState(false);
  const [bannerNotice, setBannerNotice] = useState<string | null>(null);

  const showNotice = useCallback((msg: string) => {
    setBannerNotice(msg);
    window.setTimeout(() => {
      setBannerNotice((cur) => (cur === msg ? null : cur));
    }, 3200);
  }, []);

  const refreshLibrary = useCallback(async () => {
    try {
      const items = await listRoms();
      setRoms(items);
    } catch (err) {
      console.error('Fehler beim Laden der ROM-Bibliothek:', err);
    } finally {
      setLoadingRoms(false);
    }
  }, []);

  useEffect(() => {
    void refreshLibrary();
  }, [refreshLibrary]);

  // Listen for USB / Bluetooth Gamepad connect/disconnect
  useEffect(() => {
    const syncPad = () => {
      if (!navigator.getGamepads) return;
      const active = navigator.getGamepads().find((p) => p && p.connected);
      setConnectedGamepad(active ? active.id : null);
    };
    syncPad();
    window.addEventListener('gamepadconnected', syncPad);
    window.addEventListener('gamepaddisconnected', syncPad);
    return () => {
      window.removeEventListener('gamepadconnected', syncPad);
      window.removeEventListener('gamepaddisconnected', syncPad);
    };
  }, []);

  // Enable Fire TV D-Pad & Gamepad navigation whenever in the TV launcher
  useTvNavigation(!activeRom, () => {
    const navBtn = document.querySelector<HTMLElement>(`[data-tv-nav="${activeSection}"]`);
    if (navBtn && document.activeElement !== navBtn) {
      navBtn.focus();
    } else if (activeSection !== 'library') {
      setActiveSection('library');
    }
  });

  const handleUpdateSettings = useCallback((next: EmulatorSettings) => {
    setSettings(next);
    saveSettings(next);
  }, []);

  const handlePlayRom = useCallback(
    async (rom: RomRecord) => {
      const full = await getRomWithData(rom.id);
      if (!full) {
        showNotice('ROM-Datei konnte nicht aus dem Speicher geladen werden.');
        return;
      }
      await updateRomMeta(rom.id, {
        lastPlayedAt: Date.now(),
        playCount: rom.playCount + 1,
      });
      await refreshLibrary();
      setActiveRom(full);
    },
    [refreshLibrary, showNotice]
  );

  const handleToggleFavorite = useCallback(
    async (rom: RomRecord) => {
      await updateRomMeta(rom.id, { isFavorite: !rom.isFavorite });
      await refreshLibrary();
    },
    [refreshLibrary]
  );

  const handleDeleteRom = useCallback(
    async (rom: RomRecord) => {
      await deleteRom(rom.id);
      await refreshLibrary();
      showNotice(`„${rom.title}“ aus der Bibliothek entfernt.`);
    },
    [refreshLibrary, showNotice]
  );

  const handleImportFiles = useCallback(
    async (files: FileList | File[]): Promise<ImportReport> => {
      const existingHashes = new Set(roms.map((r) => r.hash));
      const report = await importFilesToLibrary(files, existingHashes, putRom);
      await refreshLibrary();
      if (report.imported.length > 0) {
        showNotice(`${report.imported.length} NES-ROM(s) erfolgreich importiert.`);
      } else if (report.duplicates.length > 0) {
        showNotice('Alle ausgewählten ROMs sind bereits vorhanden (Duplikate übersprungen).');
      }
      return report;
    },
    [roms, refreshLibrary, showNotice]
  );

  const handleImportHomebrew = useCallback(async (): Promise<ImportReport> => {
    setIsImportingHomebrew(true);
    try {
      const existingHashes = new Set(roms.map((r) => r.hash));
      const report = await buildAndImportHomebrewZip(existingHashes, putRom);
      await refreshLibrary();
      if (report.imported.length > 0) {
        showNotice(`${report.imported.length} legale 6502-Homebrew-ROMs aus ZIP importiert.`);
      } else if (report.duplicates.length > 0) {
        showNotice('Homebrew-Test-ROMs sind bereits in deiner Bibliothek.');
      }
      return report;
    } finally {
      setIsImportingHomebrew(false);
    }
  }, [roms, refreshLibrary, showNotice]);

  const counts = useMemo(
    () => ({
      library: roms.length,
      recent: roms.filter((r) => r.lastPlayedAt !== null).length,
      favorites: roms.filter((r) => r.isFavorite).length,
    }),
    [roms]
  );

  return (
    <div className="flex h-screen w-screen overflow-hidden bg-[#0B0D11] text-[#F1F5F9]">
      {/* Fire TV Left Navigation Rail */}
      <TvSidebar
        activeSection={activeSection}
        onSelectSection={setActiveSection}
        counts={counts}
        connectedGamepad={connectedGamepad}
      />

      {/* Primary TV Content Stage */}
      <main className="relative flex-1 overflow-y-auto px-6 py-8 lg:px-10 lg:py-9">
        {bannerNotice && (
          <div
            role="status"
            className="mb-6 rounded-xl border border-white/[0.12] bg-[#18202D] px-5 py-3 text-sm font-medium text-white shadow-sm"
          >
            {bannerNotice}
          </div>
        )}

        {loadingRoms ? (
          <div className="flex h-64 items-center justify-center text-sm text-slate-400">
            Lade Spielebibliothek…
          </div>
        ) : activeSection === 'library' ||
          activeSection === 'recent' ||
          activeSection === 'favorites' ? (
          <LibraryView
            mode={activeSection}
            roms={roms}
            onPlay={(rom) => void handlePlayRom(rom)}
            onToggleFavorite={(rom) => void handleToggleFavorite(rom)}
            onDelete={(rom) => void handleDeleteRom(rom)}
            onOpenImport={() => setActiveSection('import')}
            onImportHomebrew={() => void handleImportHomebrew()}
            isImportingHomebrew={isImportingHomebrew}
          />
        ) : activeSection === 'import' ? (
          <ImportView
            onImportFiles={handleImportFiles}
            onImportHomebrew={handleImportHomebrew}
            onPlayRom={(rom) => void handlePlayRom(rom)}
          />
        ) : activeSection === 'settings' ? (
          <SettingsView
            settings={settings}
            onUpdateSettings={handleUpdateSettings}
            connectedGamepad={connectedGamepad}
          />
        ) : (
          <AboutView />
        )}
      </main>

      {/* Active Full-Screen NES Emulator */}
      {activeRom && (
        <EmulatorPlayer
          rom={activeRom}
          settings={settings}
          onUpdateSettings={handleUpdateSettings}
          onExit={() => setActiveRom(null)}
        />
      )}
    </div>
  );
}

export default App;
