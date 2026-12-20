import React, { useMemo, useState } from 'react';
import {
  Check,
  Code2,
  Copy,
  Cpu,
  Download,
  ExternalLink,
  ShieldCheck,
  Tv,
} from 'lucide-react';

const REPO_STORAGE_KEY = 'firenes_tv_github_repo_v1';
const DEFAULT_GITHUB_REPO = 'iljaschellis-sys/Emulator';

const ANDROID_FILES_OVERVIEW = [
  {
    path: 'android/app/build.gradle.kts',
    role: 'Gradle-Build für Debug- & Release-APK (Kotlin 2, Jetpack Compose TV, LibretroDroid, Room)',
  },
  {
    path: 'android/app/src/main/AndroidManifest.xml',
    role: 'Amazon Fire TV & Android TV Leanback Launcher-Konfiguration ohne Touchscreen-Zwang',
  },
  {
    path: 'android/app/src/main/java/com/firenestv/emulator/MainActivity.kt',
    role: 'Immersiver Vollbildmodus (1080p/4K) und Fire-TV-Fernbedienungs-Key-Dispatch',
  },
  {
    path: 'android/app/src/main/java/com/firenestv/emulator/rom/RomImporter.kt',
    role: 'Storage Access Framework (SAF), Multi-ROM-ZIP-Entpackung und SHA-256-Duplikaterkennung',
  },
  {
    path: 'android/app/src/main/java/com/firenestv/emulator/emulator/NesEmulatorScreen.kt',
    role: 'Native Libretro/FCEUmm NES-Emulation, Save States, Integer Scaling und CRT-Shader',
  },
  {
    path: '.github/workflows/android-release.yml',
    role: 'GitHub Actions: Baut automatisch bei jedem Push auf main/master Debug- & Release-APK als Release',
  },
];

function normalizeRepoSlug(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  // Accept full GitHub URLs or plain owner/repo
  const match = trimmed.match(/github\.com[/:]([^/]+)\/([^/\s#?]+)/i);
  if (match) {
    return `${match[1]}/${match[2].replace(/\.git$/i, '')}`;
  }
  const clean = trimmed.replace(/^\/+|\/+$/g, '').replace(/\.git$/i, '');
  return /^[^/\s]+\/[^/\s]+$/.test(clean) ? clean : '';
}

export const AboutView: React.FC = () => {
  const [selectedGuide, setSelectedGuide] = useState<'downloader' | 'adb' | 'github'>('downloader');
  const [repoInput, setRepoInput] = useState<string>(() => {
    try {
      const saved = localStorage.getItem(REPO_STORAGE_KEY);
      return saved && saved.trim() ? saved : DEFAULT_GITHUB_REPO;
    } catch {
      return DEFAULT_GITHUB_REPO;
    }
  });
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const repoSlug = useMemo(() => normalizeRepoSlug(repoInput), [repoInput]);

  const handleRepoChange = (value: string) => {
    setRepoInput(value);
    try {
      localStorage.setItem(REPO_STORAGE_KEY, value);
    } catch {
      // ignore storage errors
    }
  };

  const releaseApkUrl = repoSlug
    ? `https://github.com/${repoSlug}/releases/latest/download/FireNES-TV-release.apk`
    : 'https://github.com/<DEIN-USER>/<DEIN-REPO>/releases/latest/download/FireNES-TV-release.apk';

  const debugApkUrl = repoSlug
    ? `https://github.com/${repoSlug}/releases/latest/download/FireNES-TV-debug.apk`
    : 'https://github.com/<DEIN-USER>/<DEIN-REPO>/releases/latest/download/FireNES-TV-debug.apk';

  const releasesPageUrl = repoSlug ? `https://github.com/${repoSlug}/releases` : '';
  const actionsPageUrl = repoSlug ? `https://github.com/${repoSlug}/actions` : '';

  const copyText = (id: string, text: string) => {
    if (!navigator.clipboard) return;
    void navigator.clipboard.writeText(text).then(() => {
      setCopiedId(id);
      window.setTimeout(() => {
        setCopiedId((cur) => (cur === id ? null : cur));
      }, 1800);
    });
  };

  return (
    <div className="mx-auto max-w-[1040px] space-y-8 pb-8">
      <div>
        <h1 className="font-display text-3xl font-bold text-white">Über die App</h1>
        <p className="mt-1.5 text-sm text-slate-400">
          FireNES TV — NES-Emulator für Amazon Fire TV und Android TV mit vollständigem Kotlin-Quellcode
          und automatischer GitHub-Actions-APK-Release-Pipeline.
        </p>
      </div>

      {/* Technical Capabilities */}
      <div className="grid grid-cols-1 gap-6 md:grid-cols-3">
        <div className="rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <Cpu className="h-5 w-5 text-red-400" />
          <h2 className="font-display mt-3 text-lg font-semibold text-white">Emulationskern</h2>
          <p className="mt-2 text-sm leading-relaxed text-slate-400">
            Zyklusgenaue 6502-CPU-, PPU- und APU-Emulation mit 60 FPS NTSC-Timing und Unterstützung gängiger
            Mapper: NROM (0), MMC1 (1), UxROM (2), CNROM (3), MMC3 (4) und AxROM (7).
          </p>
        </div>

        <div className="rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <Tv className="h-5 w-5 text-red-400" />
          <h2 className="font-display mt-3 text-lg font-semibold text-white">Fire-TV-Optimierung</h2>
          <p className="mt-2 text-sm leading-relaxed text-slate-400">
            10-Foot-Oberfläche mit vollständiger D-Pad-Fokusnavigation, 4:3-, Pixel-Perfect- und
            Integer-Scaling für 1080p/4K-TVs sowie latenzfreier Audioausgabe.
          </p>
        </div>

        <div className="rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <ShieldCheck className="h-5 w-5 text-emerald-400" />
          <h2 className="font-display mt-3 text-lg font-semibold text-white">Recht &amp; Lizenzen</h2>
          <p className="mt-2 text-sm leading-relaxed text-slate-400">
            Keine geschützten ROMs enthalten. Open-Source-Kerne: <span className="text-slate-200">jsnes</span> (MIT)
            in der Web-TV-Vorschau sowie <span className="text-slate-200">LibretroDroid / FCEUmm</span> (GPLv2)
            im nativen Kotlin-Android-TV-Projekt.
          </p>
        </div>
      </div>

      {/* Live GitHub APK Download Generator */}
      <section className="space-y-5 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <Download className="h-5 w-5 text-red-400" />
            <h2 className="font-display text-xl font-semibold text-white">
              Direkter APK-Download-Link (GitHub Releases)
            </h2>
          </div>
          <span className="font-mono-tabular text-xs text-slate-400">
            Automatischer Build bei jedem Push auf main
          </span>
        </div>

        <div className="space-y-2">
          <label htmlFor="github-repo-input" className="block text-xs font-medium text-slate-300">
            Dein verknüpftes GitHub-Repository (z. B. <span className="font-mono-tabular text-slate-200">benutzername/firenes-tv</span> oder komplette URL)
          </label>
          <input
            id="github-repo-input"
            type="text"
            data-tv-focus="true"
            value={repoInput}
            onChange={(e) => handleRepoChange(e.target.value)}
            placeholder="https://github.com/dein-name/dein-repo"
            className="tv-focusable font-mono-tabular w-full rounded-xl border border-white/[0.12] bg-[#0F131B] px-4 py-3 text-sm text-white placeholder:text-slate-500 focus:border-red-500"
          />
          {repoInput.trim() && !repoSlug && (
            <p className="text-xs text-amber-300">
              Bitte im Format <span className="font-mono-tabular">benutzername/repository</span> oder als GitHub-URL eingeben.
            </p>
          )}
        </div>

        <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
          <div className="flex flex-col justify-between gap-3 rounded-xl border border-white/[0.08] bg-[#0F131B] p-4">
            <div>
              <p className="text-sm font-semibold text-white">Release-APK (empfohlen für Fire TV)</p>
              <p className="font-mono-tabular mt-1 break-all text-xs text-slate-400">{releaseApkUrl}</p>
            </div>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                data-tv-focus="true"
                onClick={() => copyText('release', releaseApkUrl)}
                className="tv-focusable inline-flex items-center gap-1.5 rounded-lg bg-white/[0.08] px-3.5 py-2 text-xs font-medium text-white hover:bg-white/[0.14]"
              >
                {copiedId === 'release' ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
                {copiedId === 'release' ? 'Kopiert' : 'Link kopieren'}
              </button>
              {repoSlug && (
                <a
                  href={releaseApkUrl}
                  target="_blank"
                  rel="noreferrer"
                  data-tv-focus="true"
                  className="tv-focusable inline-flex items-center gap-1.5 rounded-lg bg-red-600 px-3.5 py-2 text-xs font-semibold text-white hover:bg-red-500"
                >
                  <Download className="h-3.5 w-3.5" />
                  Release-APK laden
                </a>
              )}
            </div>
          </div>

          <div className="flex flex-col justify-between gap-3 rounded-xl border border-white/[0.08] bg-[#0F131B] p-4">
            <div>
              <p className="text-sm font-semibold text-white">Debug-APK (Tests &amp; Entwicklung)</p>
              <p className="font-mono-tabular mt-1 break-all text-xs text-slate-400">{debugApkUrl}</p>
            </div>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                data-tv-focus="true"
                onClick={() => copyText('debug', debugApkUrl)}
                className="tv-focusable inline-flex items-center gap-1.5 rounded-lg bg-white/[0.08] px-3.5 py-2 text-xs font-medium text-white hover:bg-white/[0.14]"
              >
                {copiedId === 'debug' ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
                {copiedId === 'debug' ? 'Kopiert' : 'Link kopieren'}
              </button>
              {repoSlug && (
                <a
                  href={debugApkUrl}
                  target="_blank"
                  rel="noreferrer"
                  data-tv-focus="true"
                  className="tv-focusable inline-flex items-center gap-1.5 rounded-lg border border-white/15 bg-white/[0.04] px-3.5 py-2 text-xs font-semibold text-white hover:bg-white/[0.1]"
                >
                  <Download className="h-3.5 w-3.5" />
                  Debug-APK laden
                </a>
              )}
            </div>
          </div>
        </div>

        {repoSlug && (
          <div className="flex flex-wrap gap-3 text-xs">
            <a
              href={actionsPageUrl}
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-1.5 text-slate-300 underline decoration-white/20 underline-offset-4 hover:text-white"
            >
              <ExternalLink className="h-3.5 w-3.5" />
              GitHub-Actions-Build-Status öffnen
            </a>
            <a
              href={releasesPageUrl}
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-1.5 text-slate-300 underline decoration-white/20 underline-offset-4 hover:text-white"
            >
              <ExternalLink className="h-3.5 w-3.5" />
              Alle GitHub Releases öffnen
            </a>
          </div>
        )}

        <p className="text-xs leading-relaxed text-slate-400">
          Falls ein Download 404 liefert: Synchronisiere zuerst die Änderungen mit GitHub, prüfe im Tab{' '}
          <strong className="text-slate-200">Actions</strong>, dass der Build grün durchgelaufen ist, und stelle
          sicher, dass das Repository für die Fire-TV-Downloader-App auf <strong className="text-slate-200">Public</strong> steht.
        </p>
      </section>

      {/* Native Android Kotlin Project Overview */}
      <section className="space-y-6 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <Code2 className="h-5 w-5 text-red-400" />
            <h2 className="font-display text-xl font-semibold text-white">
              Natives Android-TV-Projekt &amp; Installation
            </h2>
          </div>
          <span className="font-mono-tabular text-xs text-slate-400">
            Kotlin · Jetpack Compose TV · Gradle · GitHub Actions
          </span>
        </div>

        <div className="divide-y divide-white/[0.06] rounded-xl border border-white/[0.08] bg-[#0F131B]">
          {ANDROID_FILES_OVERVIEW.map((f) => (
            <div
              key={f.path}
              className="flex flex-col gap-1 px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:gap-4"
            >
              <code className="font-mono-tabular text-xs font-semibold text-red-300">{f.path}</code>
              <span className="text-xs text-slate-400 sm:text-right">{f.role}</span>
            </div>
          ))}
        </div>

        {/* Interactive Fire TV Installation Guide */}
        <div className="space-y-4 pt-2">
          <div className="flex flex-wrap gap-2">
            {(
              [
                { id: 'downloader', label: '1. Downloader-App (ohne PC)' },
                { id: 'adb', label: '2. Installation per ADB' },
                { id: 'github', label: '3. Build in GitHub prüfen' },
              ] as const
            ).map((tab) => (
              <button
                key={tab.id}
                type="button"
                data-tv-focus="true"
                onClick={() => setSelectedGuide(tab.id)}
                className={`tv-focusable rounded-lg px-4 py-2 text-xs font-semibold whitespace-nowrap ${
                  selectedGuide === tab.id
                    ? 'bg-red-600 text-white'
                    : 'border border-white/[0.1] bg-[#0F131B] text-slate-300 hover:text-white'
                }`}
              >
                {tab.label}
              </button>
            ))}
          </div>

          <div className="rounded-xl border border-white/[0.08] bg-[#0F131B] p-5 text-sm leading-relaxed text-slate-300">
            {selectedGuide === 'downloader' && (
              <ol className="list-decimal space-y-2 pl-5">
                <li>
                  Auf dem Fire TV unter <strong>Einstellungen → Mein Fire TV → Entwickleroptionen</strong> die
                  Option <strong>Apps unbekannter Herkunft</strong> für die Downloader-App aktivieren.
                </li>
                <li>
                  In der Downloader-App die URL eingeben:{' '}
                  <code className="font-mono-tabular break-all text-xs text-red-300">{releaseApkUrl}</code>
                </li>
                <li>
                  Nach dem Download auf <strong>Installieren</strong> klicken und FireNES TV direkt über das
                  Fire-TV-Startmenü öffnen.
                </li>
              </ol>
            )}

            {selectedGuide === 'adb' && (
              <ol className="list-decimal space-y-2 pl-5">
                <li>
                  Auf dem Fire TV unter <strong>Entwickleroptionen</strong> das <strong>ADB-Debugging</strong>{' '}
                  aktivieren und die IP-Adresse unter <strong>Info → Netzwerk</strong> ablesen.
                </li>
                <li>
                  Am PC die APK aus dem GitHub Release laden und per Konsole installieren:
                  <pre className="font-mono-tabular mt-2 overflow-x-auto rounded-lg bg-[#0B0D11] p-3 text-xs text-slate-200">
                    {`adb connect <FIRE_TV_IP>:5555\nadb install -r FireNES-TV-release.apk`}
                  </pre>
                </li>
              </ol>
            )}

            {selectedGuide === 'github' && (
              <ol className="list-decimal space-y-2 pl-5">
                <li>Änderungen über den GitHub-Sync-Button an dein Repository pushen.</li>
                <li>
                  Der Workflow <strong>Android TV APK Build &amp; Release</strong> startet automatisch auf{' '}
                  <code className="font-mono-tabular text-xs">main</code>/<code className="font-mono-tabular text-xs">master</code>{' '}
                  (oder manuell im Tab <strong>Actions</strong>) und baut beide APKs inklusive Libretro FCEUmm Core.
                </li>
                <li>
                  Sobald der Job grün ist, erscheinen <code className="font-mono-tabular text-xs">FireNES-TV-release.apk</code> und{' '}
                  <code className="font-mono-tabular text-xs">FireNES-TV-debug.apk</code> sofort unter{' '}
                  <strong>Releases → Latest</strong>.
                </li>
              </ol>
            )}
          </div>
        </div>
      </section>
    </div>
  );
};
