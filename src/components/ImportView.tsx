import React, { useRef, useState } from 'react';
import {
  AlertCircle,
  CheckCircle2,
  Download,
  FolderArchive,
  Play,
  ShieldCheck,
  Sparkles,
  Upload,
} from 'lucide-react';
import JSZip from 'jszip';
import type { ImportReport, RomRecord } from '../types/emulator';
import { HOMEBREW_CARTRIDGES } from '../emulator/homebrewRoms';

interface ImportViewProps {
  onImportFiles: (files: FileList | File[]) => Promise<ImportReport>;
  onImportHomebrew: () => Promise<ImportReport>;
  onPlayRom: (rom: RomRecord) => void;
}

export const ImportView: React.FC<ImportViewProps> = ({
  onImportFiles,
  onImportHomebrew,
  onPlayRom,
}) => {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [dragging, setDragging] = useState(false);
  const [busy, setBusy] = useState(false);
  const [report, setReport] = useState<ImportReport | null>(null);

  const handleFiles = async (files: FileList | File[]) => {
    if (!files || files.length === 0) return;
    setBusy(true);
    try {
      const result = await onImportFiles(files);
      setReport(result);
    } finally {
      setBusy(false);
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  };

  const handleHomebrewImport = async () => {
    setBusy(true);
    try {
      const result = await onImportHomebrew();
      setReport(result);
    } finally {
      setBusy(false);
    }
  };

  const handleDownloadSampleZip = async () => {
    const zip = new JSZip();
    for (const spec of HOMEBREW_CARTRIDGES) {
      zip.file(spec.fileName, spec.build());
    }
    const blob = await zip.generateAsync({ type: 'blob' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'FireNES_Homebrew_Test_ROMs.zip';
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="mx-auto max-w-[1040px] space-y-8">
      <div>
        <h1 className="font-display text-3xl font-bold text-white">ZIP-ROM importieren</h1>
        <p className="mt-1.5 text-sm text-slate-400">
          Lade einzelne <span className="font-mono-tabular text-slate-200">.nes</span>-Dateien oder{' '}
          <span className="font-mono-tabular text-slate-200">.zip</span>-Archive mit einem oder mehreren NES-ROMs.
          Doppelte ROMs werden per SHA-256-Prüfsumme automatisch erkannt.
        </p>
      </div>

      {/* Primary Dropzone & Storage Picker */}
      <div
        onDragOver={(e) => {
          e.preventDefault();
          setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={(e) => {
          e.preventDefault();
          setDragging(false);
          if (e.dataTransfer.files.length > 0) {
            void handleFiles(e.dataTransfer.files);
          }
        }}
        className={`flex flex-col items-center justify-center rounded-2xl border-2 border-dashed px-8 py-14 text-center transition-colors ${
          dragging
            ? 'border-red-500 bg-red-600/10'
            : 'border-white/[0.14] bg-[#141923]'
        }`}
      >
        <div className="flex h-14 w-14 items-center justify-center rounded-2xl bg-red-600/15 text-red-400">
          <FolderArchive className="h-7 w-7" />
        </div>

        <h2 className="font-display mt-5 text-xl font-semibold text-white">
          NES-ROMs oder ZIP-Archive auswählen
        </h2>
        <p className="mt-2 max-w-lg text-sm text-slate-400">
          Unterstützt unkomprimierte .nes-Dateien sowie ZIP-Archive mit mehreren Spielen. Auf Android TV und Fire TV
          wird der System-Dateiauswahldialog (Storage Access Framework) verwendet — ohne Beschränkung auf einen festen Ordner.
        </p>

        <input
          ref={fileInputRef}
          type="file"
          accept=".nes,.zip"
          multiple
          className="hidden"
          onChange={(e) => {
            if (e.target.files) {
              void handleFiles(e.target.files);
            }
          }}
        />

        <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
          <button
            type="button"
            data-tv-focus="true"
            disabled={busy}
            onClick={() => fileInputRef.current?.click()}
            className="tv-focusable inline-flex items-center gap-2.5 rounded-xl bg-red-600 px-6 py-3.5 text-sm font-semibold text-white hover:bg-red-500 disabled:opacity-60 whitespace-nowrap"
          >
            <Upload className="h-4 w-4" />
            {busy ? 'Verarbeite Dateien…' : 'Dateien / ZIP-Archiv öffnen'}
          </button>
        </div>
      </div>

      {/* Import Result Summary */}
      {report && (
        <section className="rounded-2xl border border-white/[0.1] bg-[#141923] p-6">
          <div className="flex flex-wrap items-center justify-between gap-4 border-b border-white/[0.07] pb-4">
            <h3 className="font-display text-lg font-semibold text-white">Import-Ergebnis</h3>
            <p className="font-mono-tabular text-xs text-slate-400">
              {report.imported.length} importiert · {report.duplicates.length} Duplikate übersprungen ·{' '}
              {report.invalid.length} ungültig
            </p>
          </div>

          <div className="mt-4 space-y-4">
            {report.imported.length > 0 && (
              <div className="space-y-2.5">
                {report.imported.map((rom) => (
                  <div
                    key={rom.id}
                    className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-white/[0.04] px-4 py-3"
                  >
                    <div className="flex items-center gap-3">
                      <CheckCircle2 className="h-5 w-5 shrink-0 text-emerald-400" />
                      <div>
                        <p className="text-sm font-semibold text-white">{rom.title}</p>
                        <p className="text-xs text-slate-400">
                          {rom.mapperName} · {Math.round(rom.sizeBytes / 1024)} KB
                          {rom.sourceArchive ? ` · aus ${rom.sourceArchive}` : ''}
                        </p>
                      </div>
                    </div>

                    <button
                      type="button"
                      data-tv-focus="true"
                      onClick={() => onPlayRom(rom)}
                      className="tv-focusable inline-flex items-center gap-2 rounded-lg bg-red-600 px-4 py-2 text-xs font-semibold text-white hover:bg-red-500 whitespace-nowrap"
                    >
                      <Play className="h-3.5 w-3.5 fill-current" />
                      Starten
                    </button>
                  </div>
                ))}
              </div>
            )}

            {report.duplicates.length > 0 && (
              <div className="rounded-xl bg-amber-500/10 px-4 py-3 text-sm text-amber-200">
                <p className="font-medium">Automatisch erkannte Duplikate übersprungen:</p>
                <p className="mt-1 text-xs text-amber-200/80">{report.duplicates.join(', ')}</p>
              </div>
            )}

            {report.invalid.length > 0 && (
              <div className="rounded-xl bg-red-500/10 px-4 py-3 text-sm text-red-200">
                <div className="flex items-center gap-2 font-medium">
                  <AlertCircle className="h-4 w-4 shrink-0" />
                  <span>Nicht importierte Dateien:</span>
                </div>
                <ul className="mt-1.5 list-disc space-y-1 pl-5 text-xs text-red-200/80">
                  {report.invalid.map((item, idx) => (
                    <li key={idx}>{item}</li>
                  ))}
                </ul>
              </div>
            )}
          </div>
        </section>
      )}

      {/* Legal Self-Authored Homebrew Test Suite */}
      <section className="grid grid-cols-1 gap-6 md:grid-cols-2">
        <div className="flex flex-col justify-between rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <div>
            <h3 className="font-display text-lg font-semibold text-white">
              Legale 6502-Homebrew-Test-ROMs
            </h3>
            <p className="mt-2 text-sm leading-relaxed text-slate-400">
              Zum sofortigen Testen von Emulation, Multi-ROM-ZIP-Entpackung, CRT-Filtern, Audio und Gamepad-Belegung
              kannst du ein selbst erstelltes, urheberrechtsfreies ZIP-Archiv mit 2 echten 6502-NES-Cartridges
              generieren und direkt importieren.
            </p>
            <ul className="mt-4 space-y-2 text-xs text-slate-300">
              {HOMEBREW_CARTRIDGES.map((c) => (
                <li key={c.fileName}>
                  <span className="font-semibold text-white">{c.title}:</span> {c.description}
                </li>
              ))}
            </ul>
          </div>

          <div className="mt-6 flex flex-wrap gap-3">
            <button
              type="button"
              data-tv-focus="true"
              disabled={busy}
              onClick={handleHomebrewImport}
              className="tv-focusable inline-flex items-center gap-2 rounded-xl bg-white/[0.1] px-4 py-2.5 text-sm font-semibold text-white hover:bg-white/[0.16] whitespace-nowrap"
            >
              <Sparkles className="h-4 w-4 text-red-400" />
              Homebrew-ZIP direkt importieren
            </button>
            <button
              type="button"
              data-tv-focus="true"
              onClick={handleDownloadSampleZip}
              className="tv-focusable inline-flex items-center gap-2 rounded-xl border border-white/[0.1] px-4 py-2.5 text-sm font-medium text-slate-300 hover:bg-white/[0.06] hover:text-white whitespace-nowrap"
            >
              <Download className="h-4 w-4" />
              Als .zip herunterladen
            </button>
          </div>
        </div>

        <div className="flex flex-col justify-between rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <div>
            <div className="flex items-center gap-2.5 text-white">
              <ShieldCheck className="h-5 w-5 text-emerald-400" />
              <h3 className="font-display text-lg font-semibold">Rechtlicher Hinweis zu ROMs</h3>
            </div>
            <p className="mt-3 text-sm leading-relaxed text-slate-400">
              FireNES TV liefert keine urheberrechtlich geschützten kommerziellen Spiele mit und lädt keine
              externen ROM-Dateien herunter. Nutzer importieren ausschließlich ihre eigenen, legal erworbenen
              Sicherheitskopien oder selbst erstellten Homebrew-ROMs.
            </p>
          </div>
          <p className="mt-5 border-t border-white/[0.07] pt-4 text-xs text-slate-500">
            Alle importierten ROMs und Save States verbleiben ausschließlich lokal auf deinem Gerät (IndexedDB /
            Android-App-Speicher).
          </p>
        </div>
      </section>
    </div>
  );
};
