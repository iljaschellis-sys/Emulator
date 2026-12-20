import React, { useState } from 'react';
import { Code2, Cpu, Download, ShieldCheck, Tv } from 'lucide-react';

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
    role: 'GitHub Actions Pipeline: Kompiliert Debug- & Release-APK und veröffentlicht GitHub Releases',
  },
];

export const AboutView: React.FC = () => {
  const [selectedGuide, setSelectedGuide] = useState<'downloader' | 'adb' | 'github'>('downloader');

  return (
    <div className="mx-auto max-w-[1040px] space-y-8 pb-8">
      <div>
        <h1 className="font-display text-3xl font-bold text-white">Über die App</h1>
        <p className="mt-1.5 text-sm text-slate-400">
          FireNES TV — NES-Emulator für Amazon Fire TV und Android TV mit vollständigem Kotlin-Quellcode
          und GitHub-Actions-APK-Release-Pipeline.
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

      {/* Native Android Kotlin Project & GitHub Actions APK Build */}
      <section className="space-y-6 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <Code2 className="h-5 w-5 text-red-400" />
            <h2 className="font-display text-xl font-semibold text-white">
              Natives Android-TV-Projekt &amp; APK-Auslieferung
            </h2>
          </div>
          <span className="font-mono-tabular text-xs text-slate-400">
            Kotlin · Jetpack Compose TV · Gradle · GitHub Actions
          </span>
        </div>

        <p className="text-sm leading-relaxed text-slate-300">
          Der vollständige native Android-TV-/Fire-TV-Quellcode liegt im Repository unter{' '}
          <code className="font-mono-tabular rounded bg-[#0B0D11] px-1.5 py-0.5 text-xs text-slate-200">
            /android/
          </code>{' '}
          zusammen mit dem GitHub-Actions-Workflow{' '}
          <code className="font-mono-tabular rounded bg-[#0B0D11] px-1.5 py-0.5 text-xs text-slate-200">
            .github/workflows/android-release.yml
          </code>{' '}
          und der ausführlichen{' '}
          <code className="font-mono-tabular rounded bg-[#0B0D11] px-1.5 py-0.5 text-xs text-slate-200">
            README.md
          </code>
          . Sobald das Projekt mit deinem GitHub-Repository synchronisiert und ein Release-Tag (z. B.{' '}
          <code className="font-mono-tabular text-xs text-slate-200">v1.0.0</code>) erstellt wird, baut GitHub
          Actions automatisch die installierbare Release-APK und Debug-APK und hängt sie direkt an das GitHub Release an.
        </p>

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
          <div className="flex items-center gap-2 text-sm font-semibold text-white">
            <Download className="h-4 w-4 text-red-400" />
            <span>Installationsanleitung für Amazon Fire TV</span>
          </div>

          <div className="flex flex-wrap gap-2">
            {(
              [
                { id: 'downloader', label: '1. Downloader-App (ohne PC)' },
                { id: 'adb', label: '2. Installation per ADB' },
                { id: 'github', label: '3. GitHub Release auslösen' },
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
                  In der Downloader-App die direkte GitHub-Release-URL eingeben:{' '}
                  <code className="font-mono-tabular text-xs text-red-300">
                    https://github.com/&lt;USER&gt;/&lt;REPO&gt;/releases/latest/download/FireNES-TV-release.apk
                  </code>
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
                <li>Projekt mit deinem GitHub-Repository synchronisieren.</li>
                <li>
                  Einen Versions-Tag erstellen und pushen (oder den Workflow manuell unter{' '}
                  <strong>GitHub → Actions → Android TV APK Release</strong> starten):
                  <pre className="font-mono-tabular mt-2 overflow-x-auto rounded-lg bg-[#0B0D11] p-3 text-xs text-slate-200">
                    {`git tag v1.0.0\ngit push origin v1.0.0`}
                  </pre>
                </li>
                <li>
                  GitHub Actions prüft den Kotlin-Code, kompiliert <code className="font-mono-tabular text-xs">FireNES-TV-release.apk</code> und{' '}
                  <code className="font-mono-tabular text-xs">FireNES-TV-debug.apk</code> und veröffentlicht beide
                  automatisch als Download im GitHub Release.
                </li>
              </ol>
            )}
          </div>
        </div>
      </section>
    </div>
  );
};
