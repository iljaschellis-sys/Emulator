import React, { useEffect, useState } from 'react';
import { Gamepad2, Monitor, RotateCcw, Save, Volume2 } from 'lucide-react';
import type {
  EmulatorSettings,
  NesButtonName,
  ScalingMode,
  VideoFilter,
} from '../types/emulator';
import {
  DEFAULT_SETTINGS,
  formatGamepadButton,
  formatKeyCode,
  NES_BUTTON_LABELS,
} from '../storage/settingsStore';

interface SettingsViewProps {
  settings: EmulatorSettings;
  onUpdateSettings: (next: EmulatorSettings) => void;
  connectedGamepad: string | null;
}

const SCALING_OPTIONS: Array<{ id: ScalingMode; label: string; desc: string }> = [
  { id: '4:3', label: '4:3 (Standard)', desc: 'Originales NES-Seitenverhältnis optimal für 16:9-TVs' },
  { id: 'pixel-perfect', label: 'Pixel Perfect', desc: 'Exaktes 8:7-Pixelverhältnis der NES-PPU' },
  { id: 'integer', label: 'Integer Scaling', desc: 'Ganzzahlige Skalierung (2×/3×/4×) ohne verzerrte Pixel' },
  { id: '16:9', label: '16:9 Vollbild', desc: 'Füllt den gesamten Fernseher ohne seitliche Ränder' },
];

const FILTER_OPTIONS: Array<{ id: VideoFilter; label: string; desc: string }> = [
  { id: 'crisp', label: 'Scharf (Pixel)', desc: 'Klare Pixelkanten ohne Weichzeichner' },
  { id: 'crt', label: 'CRT-Scanlines', desc: 'Klassische Röhren-Scanlines für Retro-Look' },
  { id: 'smooth', label: 'Sanft (Bilinear)', desc: 'Weiche Kantenglättung für große 4K-TVs' },
  { id: 'phosphor', label: 'Phosphor-Röhre', desc: 'Scanlines mit dezenter Röhren-Vignette' },
];

const ALL_BUTTONS: NesButtonName[] = [
  'UP',
  'DOWN',
  'LEFT',
  'RIGHT',
  'A',
  'B',
  'START',
  'SELECT',
];

export const SettingsView: React.FC<SettingsViewProps> = ({
  settings,
  onUpdateSettings,
  connectedGamepad,
}) => {
  const [capturing, setCapturing] = useState<{
    mode: 'keyboard' | 'gamepad';
    button: NesButtonName;
  } | null>(null);

  // Capture keyboard or gamepad input when remapping a button
  useEffect(() => {
    if (!capturing) return;

    if (capturing.mode === 'keyboard') {
      const onKey = (e: KeyboardEvent) => {
        e.preventDefault();
        e.stopPropagation();
        if (e.code === 'Escape') {
          setCapturing(null);
          return;
        }
        onUpdateSettings({
          ...settings,
          keyMapping: {
            ...settings.keyMapping,
            [capturing.button]: e.code,
          },
        });
        setCapturing(null);
      };
      window.addEventListener('keydown', onKey, true);
      return () => window.removeEventListener('keydown', onKey, true);
    }

    // Gamepad button capture loop
    let rafId = 0;
    const poll = () => {
      rafId = requestAnimationFrame(poll);
      if (!navigator.getGamepads) return;
      const pad = navigator.getGamepads().find((p) => p && p.connected);
      if (!pad) return;
      for (let i = 0; i < pad.buttons.length; i++) {
        if (pad.buttons[i]?.pressed) {
          onUpdateSettings({
            ...settings,
            gamepadMapping: {
              ...settings.gamepadMapping,
              [capturing.button]: i,
            },
          });
          setCapturing(null);
          return;
        }
      }
    };
    rafId = requestAnimationFrame(poll);
    return () => cancelAnimationFrame(rafId);
  }, [capturing, settings, onUpdateSettings]);

  const toggleSetting = (
    key: 'audioEnabled' | 'autoSaveOnExit' | 'showFps' | 'fullscreenOnStart'
  ) => {
    onUpdateSettings({
      ...settings,
      [key]: !settings[key],
    });
  };

  return (
    <div className="mx-auto max-w-[1080px] space-y-10 pb-8">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-display text-3xl font-bold text-white">Einstellungen</h1>
          <p className="mt-1.5 text-sm text-slate-400">
            Bildskalierung, Filter, Audio, Auto-Save und individuelle Tasten- &amp; Gamepad-Belegung für Fire TV.
          </p>
        </div>

        <button
          type="button"
          data-tv-focus="true"
          onClick={() => onUpdateSettings(DEFAULT_SETTINGS)}
          className="tv-focusable inline-flex items-center gap-2 rounded-xl border border-white/[0.1] bg-[#141923] px-4 py-2.5 text-xs font-medium text-slate-300 hover:bg-white/[0.06] hover:text-white whitespace-nowrap"
        >
          <RotateCcw className="h-3.5 w-3.5" />
          Standard wiederherstellen
        </button>
      </div>

      {/* Video & Fire TV Scaling */}
      <section className="space-y-5 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
        <div className="flex items-center gap-2.5 text-white">
          <Monitor className="h-5 w-5 text-red-400" />
          <h2 className="font-display text-xl font-semibold">Bildformat &amp; TV-Darstellung</h2>
        </div>

        <div>
          <p className="mb-3 text-sm font-medium text-slate-300">Bildskalierung (1080p / 4K)</p>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
            {SCALING_OPTIONS.map((opt) => {
              const active = settings.scalingMode === opt.id;
              return (
                <button
                  key={opt.id}
                  type="button"
                  data-tv-focus="true"
                  onClick={() => onUpdateSettings({ ...settings, scalingMode: opt.id })}
                  className={`tv-focusable flex flex-col items-start rounded-xl border p-4 text-left ${
                    active
                      ? 'border-red-500 bg-red-600/15 text-white'
                      : 'border-white/[0.08] bg-[#0F131B] text-slate-300 hover:border-white/[0.16]'
                  }`}
                >
                  <span className="text-sm font-semibold whitespace-nowrap">{opt.label}</span>
                  <span className="mt-1 text-xs leading-relaxed text-slate-400">{opt.desc}</span>
                </button>
              );
            })}
          </div>
        </div>

        <div>
          <p className="mb-3 text-sm font-medium text-slate-300">Bildschirmfilter</p>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
            {FILTER_OPTIONS.map((opt) => {
              const active = settings.videoFilter === opt.id;
              return (
                <button
                  key={opt.id}
                  type="button"
                  data-tv-focus="true"
                  onClick={() => onUpdateSettings({ ...settings, videoFilter: opt.id })}
                  className={`tv-focusable flex flex-col items-start rounded-xl border p-4 text-left ${
                    active
                      ? 'border-red-500 bg-red-600/15 text-white'
                      : 'border-white/[0.08] bg-[#0F131B] text-slate-300 hover:border-white/[0.16]'
                  }`}
                >
                  <span className="text-sm font-semibold whitespace-nowrap">{opt.label}</span>
                  <span className="mt-1 text-xs leading-relaxed text-slate-400">{opt.desc}</span>
                </button>
              );
            })}
          </div>
        </div>

        <div className="grid grid-cols-1 gap-3 pt-1 sm:grid-cols-2">
          <button
            type="button"
            data-tv-focus="true"
            onClick={() => toggleSetting('fullscreenOnStart')}
            className="tv-focusable flex items-center justify-between rounded-xl border border-white/[0.08] bg-[#0F131B] px-4 py-3.5 text-left"
          >
            <div>
              <p className="text-sm font-medium text-white">Vollbild beim Spielstart</p>
              <p className="text-xs text-slate-400">Systemleisten automatisch ausblenden</p>
            </div>
            <span
              className={`font-mono-tabular text-xs font-semibold ${
                settings.fullscreenOnStart ? 'text-emerald-400' : 'text-slate-500'
              }`}
            >
              {settings.fullscreenOnStart ? 'Aktiv' : 'Aus'}
            </span>
          </button>

          <button
            type="button"
            data-tv-focus="true"
            onClick={() => toggleSetting('showFps')}
            className="tv-focusable flex items-center justify-between rounded-xl border border-white/[0.08] bg-[#0F131B] px-4 py-3.5 text-left"
          >
            <div>
              <p className="text-sm font-medium text-white">FPS-Zähler im Spiel</p>
              <p className="text-xs text-slate-400">Aktuelle Bildrate (Ziel: 60 FPS NTSC)</p>
            </div>
            <span
              className={`font-mono-tabular text-xs font-semibold ${
                settings.showFps ? 'text-emerald-400' : 'text-slate-500'
              }`}
            >
              {settings.showFps ? 'Aktiv' : 'Aus'}
            </span>
          </button>
        </div>
      </section>

      {/* Audio & Save States */}
      <section className="grid grid-cols-1 gap-6 md:grid-cols-2">
        <div className="space-y-4 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <div className="flex items-center gap-2.5 text-white">
            <Volume2 className="h-5 w-5 text-red-400" />
            <h2 className="font-display text-xl font-semibold">Audioausgabe</h2>
          </div>

          <button
            type="button"
            data-tv-focus="true"
            onClick={() => toggleSetting('audioEnabled')}
            className="tv-focusable flex w-full items-center justify-between rounded-xl border border-white/[0.08] bg-[#0F131B] px-4 py-3.5 text-left"
          >
            <div>
              <p className="text-sm font-medium text-white">NES-Audio (APU 44,1 kHz)</p>
              <p className="text-xs text-slate-400">Latenzarme Tonausgabe ohne Verzögerung</p>
            </div>
            <span
              className={`font-mono-tabular text-xs font-semibold ${
                settings.audioEnabled ? 'text-emerald-400' : 'text-slate-500'
              }`}
            >
              {settings.audioEnabled ? 'Ein' : 'Stumm'}
            </span>
          </button>

          <div>
            <p className="mb-2 text-xs text-slate-400">Lautstärke</p>
            <div className="grid grid-cols-4 gap-2">
              {[0.25, 0.5, 0.78, 1].map((vol) => {
                const active = Math.abs(settings.audioVolume - vol) < 0.05;
                return (
                  <button
                    key={vol}
                    type="button"
                    data-tv-focus="true"
                    onClick={() => onUpdateSettings({ ...settings, audioVolume: vol })}
                    className={`tv-focusable font-mono-tabular rounded-lg py-2.5 text-xs font-semibold ${
                      active
                        ? 'bg-red-600 text-white'
                        : 'border border-white/[0.08] bg-[#0F131B] text-slate-300 hover:text-white'
                    }`}
                  >
                    {Math.round(vol * 100)} %
                  </button>
                );
              })}
            </div>
          </div>
        </div>

        <div className="space-y-4 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
          <div className="flex items-center gap-2.5 text-white">
            <Save className="h-5 w-5 text-red-400" />
            <h2 className="font-display text-xl font-semibold">Spielstände &amp; Speicher</h2>
          </div>

          <button
            type="button"
            data-tv-focus="true"
            onClick={() => toggleSetting('autoSaveOnExit')}
            className="tv-focusable flex w-full items-center justify-between rounded-xl border border-white/[0.08] bg-[#0F131B] px-4 py-3.5 text-left"
          >
            <div>
              <p className="text-sm font-medium text-white">Automatisches Speichern</p>
              <p className="text-xs text-slate-400">
                Speichert den Spielstand beim Verlassen in den Auto-Save-Slot
              </p>
            </div>
            <span
              className={`font-mono-tabular text-xs font-semibold ${
                settings.autoSaveOnExit ? 'text-emerald-400' : 'text-slate-500'
              }`}
            >
              {settings.autoSaveOnExit ? 'Aktiv' : 'Aus'}
            </span>
          </button>

          <p className="text-xs leading-relaxed text-slate-400">
            Pro Spiel stehen 1 automatischer Speicherplatz sowie 4 manuelle Save-State-Slots inklusive
            Vorschaubild direkt im Pausenmenü zur Verfügung.
          </p>
        </div>
      </section>

      {/* Fire TV Remote, Keyboard & Gamepad Remapping */}
      <section className="space-y-5 rounded-2xl border border-white/[0.08] bg-[#141923] p-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 text-white">
            <Gamepad2 className="h-5 w-5 text-red-400" />
            <h2 className="font-display text-xl font-semibold">
              Steuerung &amp; Gamepad-Belegung
            </h2>
          </div>
          <span className="text-xs text-slate-400">
            {connectedGamepad
              ? `Verbundenes Gamepad: ${connectedGamepad}`
              : 'Bluetooth- oder USB-Gamepad verbinden und beliebige Taste drücken'}
          </span>
        </div>

        {capturing && (
          <div className="rounded-xl border border-red-500/40 bg-red-600/15 px-4 py-3 text-sm text-white">
            Drücke jetzt die gewünschte{' '}
            {capturing.mode === 'keyboard' ? 'Taste auf Fernbedienung / Tastatur' : 'Gamepad-Taste'}{' '}
            für <strong>{NES_BUTTON_LABELS[capturing.button]}</strong> (Esc zum Abbrechen)…
          </div>
        )}

        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead>
              <tr className="border-b border-white/[0.08] text-xs text-slate-400">
                <th className="py-3 pr-4 font-medium">NES-Funktion</th>
                <th className="px-4 py-3 font-medium">Fire-TV-Fernbedienung / Tastatur</th>
                <th className="py-3 pl-4 font-medium">Bluetooth- / USB-Gamepad</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06]">
              {ALL_BUTTONS.map((btn) => {
                const capKey = capturing?.mode === 'keyboard' && capturing.button === btn;
                const capPad = capturing?.mode === 'gamepad' && capturing.button === btn;

                return (
                  <tr key={btn}>
                    <td className="py-3 pr-4 font-medium text-white">{NES_BUTTON_LABELS[btn]}</td>
                    <td className="px-4 py-3">
                      <button
                        type="button"
                        data-tv-focus="true"
                        onClick={() => setCapturing({ mode: 'keyboard', button: btn })}
                        className={`tv-focusable font-mono-tabular rounded-lg border px-3.5 py-2 text-xs font-medium whitespace-nowrap ${
                          capKey
                            ? 'border-red-500 bg-red-600 text-white'
                            : 'border-white/[0.1] bg-[#0F131B] text-slate-200 hover:border-white/25'
                        }`}
                      >
                        {capKey ? 'Taste drücken…' : formatKeyCode(settings.keyMapping[btn])}
                      </button>
                    </td>
                    <td className="py-3 pl-4">
                      <button
                        type="button"
                        data-tv-focus="true"
                        onClick={() => setCapturing({ mode: 'gamepad', button: btn })}
                        className={`tv-focusable font-mono-tabular rounded-lg border px-3.5 py-2 text-xs font-medium whitespace-nowrap ${
                          capPad
                            ? 'border-red-500 bg-red-600 text-white'
                            : 'border-white/[0.1] bg-[#0F131B] text-slate-200 hover:border-white/25'
                        }`}
                      >
                        {capPad ? 'Gamepad drücken…' : formatGamepadButton(settings.gamepadMapping[btn])}
                      </button>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
};
