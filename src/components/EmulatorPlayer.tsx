import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  Gamepad2,
  Maximize2,
  Minimize2,
  Pause,
  Play,
  RotateCcw,
  Save,
  Upload,
  Volume2,
  VolumeX,
} from 'lucide-react';
import type {
  EmulatorSettings,
  NesButtonName,
  RomWithData,
  SaveStateRecord,
  ScalingMode,
  VideoFilter,
} from '../types/emulator';
import { NES_HEIGHT, NES_WIDTH, NesEmulatorEngine } from '../emulator/nesEngine';
import { listSaveStates, putSaveState } from '../storage/romDb';
import { formatKeyCode } from '../storage/settingsStore';
import { useTvNavigation } from '../hooks/useTvNavigation';

interface EmulatorPlayerProps {
  rom: RomWithData;
  settings: EmulatorSettings;
  onUpdateSettings: (next: EmulatorSettings) => void;
  onExit: () => void;
}

const SLOTS = [0, 1, 2, 3, 4]; // 0 = Auto-Save, 1..4 = Manual

function formatSlotTime(ts: number): string {
  return new Date(ts).toLocaleString('de-DE', {
    day: '2-digit',
    month: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const EmulatorPlayer: React.FC<EmulatorPlayerProps> = ({
  rom,
  settings,
  onUpdateSettings,
  onExit,
}) => {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const engineRef = useRef<NesEmulatorEngine | null>(null);
  const exitingRef = useRef(false);

  const [paused, setPaused] = useState(false);
  const [fps, setFps] = useState(60);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [saveStates, setSaveStates] = useState<SaveStateRecord[]>([]);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [showOnScreenPad, setShowOnScreenPad] = useState(false);
  const [viewportSize, setViewportSize] = useState({
    w: typeof window !== 'undefined' ? window.innerWidth : 1280,
    h: typeof window !== 'undefined' ? window.innerHeight : 720,
  });

  // Enable TV D-Pad navigation only while Pause Overlay is open
  useTvNavigation(paused, () => {
    setPaused(false);
    engineRef.current?.setPaused(false);
  });

  const showToast = useCallback((msg: string) => {
    setStatusMessage(msg);
    window.setTimeout(() => {
      setStatusMessage((cur) => (cur === msg ? null : cur));
    }, 2200);
  }, []);

  const refreshSaveStates = useCallback(async () => {
    const list = await listSaveStates(rom.id);
    setSaveStates(list);
  }, [rom.id]);

  // Track viewport size for true Integer Scaling math
  useEffect(() => {
    const onResize = () => {
      setViewportSize({ w: window.innerWidth, h: window.innerHeight });
    };
    const onFsChange = () => {
      setIsFullscreen(Boolean(document.fullscreenElement));
      onResize();
    };
    window.addEventListener('resize', onResize);
    document.addEventListener('fullscreenchange', onFsChange);
    return () => {
      window.removeEventListener('resize', onResize);
      document.removeEventListener('fullscreenchange', onFsChange);
    };
  }, []);

  // Boot real jsnes engine
  useEffect(() => {
    const engine = new NesEmulatorEngine(settings.keyMapping, settings.gamepadMapping, {
      onFpsUpdate: (nextFps) => setFps(nextFps),
    });
    engineRef.current = engine;

    if (canvasRef.current) {
      engine.attachCanvas(canvasRef.current);
    }
    engine.setAudioConfig(settings.audioEnabled, settings.audioVolume);

    try {
      engine.loadRomBytes(rom.data);
    } catch (err) {
      console.error('ROM load error:', err);
      showToast('Fehler beim Laden des ROM-Mappers.');
    }

    void refreshSaveStates();

    if (settings.fullscreenOnStart && containerRef.current?.requestFullscreen) {
      void containerRef.current.requestFullscreen().catch(() => {});
    }

    return () => {
      engine.destroy();
      engineRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rom.id]);

  // Keep live audio and control mappings synced with settings
  useEffect(() => {
    engineRef.current?.setAudioConfig(settings.audioEnabled, settings.audioVolume);
    engineRef.current?.updateMappings(settings.keyMapping, settings.gamepadMapping);
  }, [settings]);

  const performSaveSlot = useCallback(
    async (slot: number, silent = false) => {
      const engine = engineRef.current;
      if (!engine) return;
      try {
        const { stateJson, thumbnail } = engine.serializeState();
        const record: SaveStateRecord = {
          id: `${rom.id}_slot_${slot}`,
          romId: rom.id,
          slot,
          savedAt: Date.now(),
          thumbnail,
          stateJson,
          romHash: rom.hash,
        };
        await putSaveState(record);
        await refreshSaveStates();
        if (!silent) {
          showToast(slot === 0 ? 'Auto-Save aktualisiert' : `Slot ${slot} gespeichert`);
        }
      } catch {
        if (!silent) showToast('Speichern fehlgeschlagen');
      }
    },
    [rom.id, rom.hash, refreshSaveStates, showToast]
  );

  const performLoadSlot = useCallback(
    (record: SaveStateRecord) => {
      const engine = engineRef.current;
      if (!engine) return;
      if (record.romHash && record.romHash !== rom.hash) {
        showToast('Spielstand gehört zu einer anderen ROM-Version');
        return;
      }
      try {
        engine.loadState(record.stateJson);
        setPaused(false);
        engine.setPaused(false);
        showToast(record.slot === 0 ? 'Auto-Save geladen' : `Slot ${record.slot} geladen`);
      } catch {
        showToast('Spielstand konnte nicht geladen werden');
      }
    },
    [rom.hash, showToast]
  );

  const togglePause = useCallback(() => {
    if (exitingRef.current) return;
    setPaused((prev) => {
      const next = !prev;
      engineRef.current?.setPaused(next);
      return next;
    });
  }, []);

  const handleExit = useCallback(async () => {
    if (exitingRef.current) return;
    exitingRef.current = true;
    if (settings.autoSaveOnExit) {
      await performSaveSlot(0, true);
    }
    if (document.fullscreenElement) {
      await document.exitFullscreen().catch(() => {});
    }
    onExit();
  }, [settings.autoSaveOnExit, performSaveSlot, onExit]);

  const toggleFullscreen = useCallback(() => {
    if (!containerRef.current) return;
    if (document.fullscreenElement) {
      void document.exitFullscreen().catch(() => {});
    } else if (containerRef.current.requestFullscreen) {
      void containerRef.current.requestFullscreen().catch(() => {});
    }
  }, []);

  // Gameplay Keyboard Listener (when not paused)
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' || e.key === 'F1') {
        e.preventDefault();
        togglePause();
        return;
      }
      if (paused) return;
      const handled = engineRef.current?.handleKeyDown(e.code);
      if (handled) {
        e.preventDefault();
      }
    };

    const onKeyUp = (e: KeyboardEvent) => {
      const handled = engineRef.current?.handleKeyUp(e.code);
      if (handled) {
        e.preventDefault();
      }
    };

    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('keyup', onKeyUp);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      window.removeEventListener('keyup', onKeyUp);
    };
  }, [paused, togglePause]);

  // Compute exact display geometry for 4:3, Pixel Perfect (8:7), Integer Scaling, or 16:9
  const canvasBoxStyle = useMemo<React.CSSProperties>(() => {
    const availW = Math.max(320, viewportSize.w);
    const availH = Math.max(240, viewportSize.h - (showOnScreenPad ? 160 : 56));

    if (settings.scalingMode === '16:9') {
      const ratio = 16 / 9;
      let w = availW;
      let h = w / ratio;
      if (h > availH) {
        h = availH;
        w = h * ratio;
      }
      return { width: `${Math.floor(w)}px`, height: `${Math.floor(h)}px` };
    }

    if (settings.scalingMode === 'integer') {
      const scale = Math.max(
        1,
        Math.min(Math.floor(availW / NES_WIDTH), Math.floor(availH / NES_HEIGHT))
      );
      return {
        width: `${NES_WIDTH * scale}px`,
        height: `${NES_HEIGHT * scale}px`,
      };
    }

    // 4:3 standard CRT vs Pixel Perfect (256:240 = 16:15)
    const targetAspect = settings.scalingMode === 'pixel-perfect' ? NES_WIDTH / NES_HEIGHT : 4 / 3;
    let h = availH;
    let w = h * targetAspect;
    if (w > availW) {
      w = availW;
      h = w / targetAspect;
    }
    return { width: `${Math.floor(w)}px`, height: `${Math.floor(h)}px` };
  }, [settings.scalingMode, viewportSize, showOnScreenPad]);

  const filterOverlayClass =
    settings.videoFilter === 'crt'
      ? 'nes-filter-crt'
      : settings.videoFilter === 'phosphor'
      ? 'nes-filter-phosphor'
      : '';

  const canvasRenderClass =
    settings.videoFilter === 'smooth' ? 'nes-canvas-smooth' : 'nes-canvas-crisp';

  const saveMap = useMemo(() => {
    const m = new Map<number, SaveStateRecord>();
    for (const s of saveStates) m.set(s.slot, s);
    return m;
  }, [saveStates]);

  const bindTouchButton = (btn: NesButtonName) => ({
    onPointerDown: (e: React.PointerEvent) => {
      e.preventDefault();
      engineRef.current?.setButton(btn, true);
    },
    onPointerUp: (e: React.PointerEvent) => {
      e.preventDefault();
      engineRef.current?.setButton(btn, false);
    },
    onPointerLeave: () => {
      engineRef.current?.setButton(btn, false);
    },
  });

  return (
    <div
      ref={containerRef}
      className="fixed inset-0 z-50 flex flex-col bg-black text-white select-none"
    >
      {/* Clean Minimal Top Control Bar */}
      <header className="flex h-14 shrink-0 items-center justify-between gap-4 border-b border-white/[0.08] bg-[#0B0D11]/95 px-5">
        <div className="flex min-w-0 items-center gap-3">
          <button
            type="button"
            onClick={togglePause}
            className="inline-flex items-center gap-2 rounded-lg bg-white/[0.08] px-3.5 py-2 text-xs font-semibold text-white hover:bg-white/[0.15] whitespace-nowrap"
          >
            {paused ? <Play className="h-3.5 w-3.5 fill-current" /> : <Pause className="h-3.5 w-3.5" />}
            {paused ? 'Fortsetzen' : 'Menü / Pause'}
          </button>
          <span className="font-display truncate text-sm font-semibold text-white">
            {rom.title}
          </span>
          <span className="hidden text-xs text-slate-400 md:inline">
            {settings.scalingMode} · {rom.mapperName}
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-2">
          {settings.showFps && (
            <span className="font-mono-tabular mr-2 text-xs font-semibold text-emerald-400">
              {fps} FPS
            </span>
          )}

          <button
            type="button"
            onClick={() => setShowOnScreenPad((v) => !v)}
            className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-2 text-xs font-medium whitespace-nowrap ${
              showOnScreenPad
                ? 'bg-red-600 text-white'
                : 'bg-white/[0.06] text-slate-300 hover:bg-white/[0.12] hover:text-white'
            }`}
          >
            <Gamepad2 className="h-3.5 w-3.5" />
            <span className="hidden sm:inline">On-Screen Pad</span>
          </button>

          <button
            type="button"
            aria-label={settings.audioEnabled ? 'Audio stummschalten' : 'Audio einschalten'}
            onClick={() =>
              onUpdateSettings({ ...settings, audioEnabled: !settings.audioEnabled })
            }
            className="flex h-9 w-9 items-center justify-center rounded-lg bg-white/[0.06] text-slate-200 hover:bg-white/[0.14]"
          >
            {settings.audioEnabled ? (
              <Volume2 className="h-4 w-4" />
            ) : (
              <VolumeX className="h-4 w-4 text-slate-500" />
            )}
          </button>

          <button
            type="button"
            aria-label={isFullscreen ? 'Vollbild beenden' : 'Vollbildmodus'}
            onClick={toggleFullscreen}
            className="flex h-9 w-9 items-center justify-center rounded-lg bg-white/[0.06] text-slate-200 hover:bg-white/[0.14]"
          >
            {isFullscreen ? (
              <Minimize2 className="h-4 w-4" />
            ) : (
              <Maximize2 className="h-4 w-4" />
            )}
          </button>
        </div>
      </header>

      {/* Main NES Video Viewport */}
      <div className="relative flex flex-1 items-center justify-center overflow-hidden bg-black">
        <div
          style={canvasBoxStyle}
          className="relative overflow-hidden bg-black shadow-2xl"
        >
          <canvas
            ref={canvasRef}
            width={NES_WIDTH}
            height={NES_HEIGHT}
            className={`h-full w-full ${canvasRenderClass}`}
          />
          {filterOverlayClass && (
            <div className={`pointer-events-none absolute inset-0 ${filterOverlayClass}`} />
          )}
        </div>

        {/* Toast Feedback */}
        {statusMessage && (
          <div className="pointer-events-none absolute top-4 left-1/2 -translate-x-1/2 rounded-xl border border-white/15 bg-[#141923]/95 px-5 py-2.5 text-sm font-medium text-white shadow-lg">
            {statusMessage}
          </div>
        )}

        {/* Quiet Controls Hint (Bottom Right when not paused) */}
        {!paused && !showOnScreenPad && (
          <div className="pointer-events-none absolute right-5 bottom-3 hidden text-xs text-slate-400/80 md:block">
            Steuerung: {formatKeyCode(settings.keyMapping.UP)}/{formatKeyCode(settings.keyMapping.DOWN)}/
            {formatKeyCode(settings.keyMapping.LEFT)}/{formatKeyCode(settings.keyMapping.RIGHT)} · A:{' '}
            {formatKeyCode(settings.keyMapping.A)} · B: {formatKeyCode(settings.keyMapping.B)} · Start:{' '}
            {formatKeyCode(settings.keyMapping.START)} · Pause: Esc
          </div>
        )}
      </div>

      {/* Optional Interactive On-Screen Gamepad (for mouse/touch testing) */}
      {showOnScreenPad && !paused && (
        <div className="flex h-28 shrink-0 items-center justify-between border-t border-white/[0.08] bg-[#0F131B] px-6 sm:px-12">
          {/* D-Pad */}
          <div className="grid grid-cols-3 gap-1.5">
            <div />
            <button
              type="button"
              {...bindTouchButton('UP')}
              className="flex h-8 w-10 items-center justify-center rounded-lg bg-white/10 text-xs font-bold active:bg-red-600"
            >
              ↑
            </button>
            <div />
            <button
              type="button"
              {...bindTouchButton('LEFT')}
              className="flex h-8 w-10 items-center justify-center rounded-lg bg-white/10 text-xs font-bold active:bg-red-600"
            >
              ←
            </button>
            <button
              type="button"
              {...bindTouchButton('DOWN')}
              className="flex h-8 w-10 items-center justify-center rounded-lg bg-white/10 text-xs font-bold active:bg-red-600"
            >
              ↓
            </button>
            <button
              type="button"
              {...bindTouchButton('RIGHT')}
              className="flex h-8 w-10 items-center justify-center rounded-lg bg-white/10 text-xs font-bold active:bg-red-600"
            >
              →
            </button>
          </div>

          {/* Select / Start */}
          <div className="flex items-center gap-3">
            <button
              type="button"
              {...bindTouchButton('SELECT')}
              className="rounded-lg border border-white/15 bg-white/[0.06] px-4 py-2 text-xs font-semibold active:bg-red-600"
            >
              Select
            </button>
            <button
              type="button"
              {...bindTouchButton('START')}
              className="rounded-lg border border-white/15 bg-white/[0.06] px-4 py-2 text-xs font-semibold active:bg-red-600"
            >
              Start
            </button>
          </div>

          {/* B / A */}
          <div className="flex items-center gap-3">
            <button
              type="button"
              {...bindTouchButton('B')}
              className="flex h-12 w-12 items-center justify-center rounded-full bg-red-700 text-sm font-bold shadow active:bg-red-500"
            >
              B
            </button>
            <button
              type="button"
              {...bindTouchButton('A')}
              className="flex h-12 w-12 items-center justify-center rounded-full bg-red-600 text-sm font-bold shadow active:bg-red-400"
            >
              A
            </button>
          </div>
        </div>
      )}

      {/* Fire TV Pause & Save-State Overlay */}
      {paused && (
        <div className="absolute inset-0 z-20 flex items-center justify-center overflow-y-auto bg-black/82 p-6 backdrop-blur-sm">
          <div className="w-full max-w-4xl space-y-6 rounded-2xl border border-white/[0.12] bg-[#141923] p-6 shadow-2xl lg:p-8">
            <div className="flex flex-wrap items-center justify-between gap-4 border-b border-white/[0.08] pb-4">
              <div>
                <h2 className="font-display text-2xl font-bold text-white">{rom.title}</h2>
                <p className="text-xs text-slate-400">
                  Spiel pausiert · {rom.mapperName} · D-Pad &amp; OK zur Steuerung
                </p>
              </div>
              <div className="flex flex-wrap items-center gap-2.5">
                <button
                  type="button"
                  data-tv-focus="true"
                  onClick={togglePause}
                  className="tv-focusable inline-flex items-center gap-2 rounded-xl bg-red-600 px-5 py-2.5 text-sm font-semibold text-white hover:bg-red-500 whitespace-nowrap"
                >
                  <Play className="h-4 w-4 fill-current" />
                  Fortsetzen
                </button>
                <button
                  type="button"
                  data-tv-focus="true"
                  onClick={() => {
                    engineRef.current?.reset();
                    setPaused(false);
                    showToast('Spiel neu gestartet');
                  }}
                  className="tv-focusable inline-flex items-center gap-2 rounded-xl border border-white/15 bg-white/[0.06] px-4 py-2.5 text-sm font-medium text-white hover:bg-white/[0.12] whitespace-nowrap"
                >
                  <RotateCcw className="h-4 w-4" />
                  Neustart
                </button>
                <button
                  type="button"
                  data-tv-focus="true"
                  onClick={() => void handleExit()}
                  className="tv-focusable inline-flex items-center gap-2 rounded-xl border border-red-500/35 bg-red-600/15 px-4 py-2.5 text-sm font-medium text-red-200 hover:bg-red-600/25 whitespace-nowrap"
                >
                  <ArrowLeft className="h-4 w-4" />
                  Beenden
                </button>
              </div>
            </div>

            {/* Save State Slots (Auto-Save + Slots 1..4) */}
            <div className="space-y-3">
              <h3 className="font-display text-base font-semibold text-white">
                Save States (Spielstände)
              </h3>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-5">
                {SLOTS.map((slot) => {
                  const rec = saveMap.get(slot);
                  return (
                    <div
                      key={slot}
                      className="flex flex-col justify-between overflow-hidden rounded-xl border border-white/[0.08] bg-[#0F131B] p-3"
                    >
                      <div>
                        <div className="flex items-center justify-between text-xs font-semibold text-white">
                          <span>{slot === 0 ? 'Auto-Save' : `Slot ${slot}`}</span>
                          <span className="font-mono-tabular text-[11px] font-normal text-slate-400">
                            {rec ? formatSlotTime(rec.savedAt) : 'Leer'}
                          </span>
                        </div>
                        <div className="mt-2 aspect-[4/3] w-full overflow-hidden rounded-lg bg-black/60">
                          {rec?.thumbnail ? (
                            <img
                              src={rec.thumbnail}
                              alt={`Vorschau Slot ${slot}`}
                              className="nes-canvas-crisp h-full w-full object-cover"
                            />
                          ) : (
                            <div className="flex h-full items-center justify-center text-xs text-slate-600">
                              Kein Spielstand
                            </div>
                          )}
                        </div>
                      </div>

                      <div className="mt-3 flex gap-1.5">
                        <button
                          type="button"
                          data-tv-focus="true"
                          onClick={() => void performSaveSlot(slot)}
                          className="tv-focusable inline-flex flex-1 items-center justify-center gap-1 rounded-lg bg-white/[0.08] py-2 text-xs font-medium text-white hover:bg-white/[0.16]"
                        >
                          <Save className="h-3.5 w-3.5" />
                          Speichern
                        </button>
                        <button
                          type="button"
                          data-tv-focus="true"
                          disabled={!rec}
                          onClick={() => rec && performLoadSlot(rec)}
                          className="tv-focusable inline-flex flex-1 items-center justify-center gap-1 rounded-lg bg-red-600/85 py-2 text-xs font-semibold text-white hover:bg-red-500 disabled:cursor-not-allowed disabled:opacity-35"
                        >
                          <Upload className="h-3.5 w-3.5" />
                          Laden
                        </button>
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>

            {/* Quick In-Game Video & Audio Controls */}
            <div className="grid grid-cols-1 gap-4 border-t border-white/[0.08] pt-4 md:grid-cols-2">
              <div>
                <p className="mb-2 text-xs font-medium text-slate-400">Bildformat</p>
                <div className="flex flex-wrap gap-1.5">
                  {(['4:3', 'pixel-perfect', 'integer', '16:9'] as ScalingMode[]).map((m) => (
                    <button
                      key={m}
                      type="button"
                      data-tv-focus="true"
                      onClick={() => onUpdateSettings({ ...settings, scalingMode: m })}
                      className={`tv-focusable rounded-lg px-3 py-2 text-xs font-semibold whitespace-nowrap ${
                        settings.scalingMode === m
                          ? 'bg-red-600 text-white'
                          : 'bg-[#0F131B] text-slate-300 hover:text-white'
                      }`}
                    >
                      {m === 'pixel-perfect'
                        ? 'Pixel Perfect'
                        : m === 'integer'
                        ? 'Integer'
                        : m}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <p className="mb-2 text-xs font-medium text-slate-400">Bildschirmfilter</p>
                <div className="flex flex-wrap gap-1.5">
                  {(
                    [
                      { id: 'crisp', label: 'Scharf' },
                      { id: 'crt', label: 'CRT' },
                      { id: 'smooth', label: 'Sanft' },
                      { id: 'phosphor', label: 'Phosphor' },
                    ] as Array<{ id: VideoFilter; label: string }>
                  ).map((f) => (
                    <button
                      key={f.id}
                      type="button"
                      data-tv-focus="true"
                      onClick={() => onUpdateSettings({ ...settings, videoFilter: f.id })}
                      className={`tv-focusable rounded-lg px-3 py-2 text-xs font-semibold whitespace-nowrap ${
                        settings.videoFilter === f.id
                          ? 'bg-red-600 text-white'
                          : 'bg-[#0F131B] text-slate-300 hover:text-white'
                      }`}
                    >
                      {f.label}
                    </button>
                  ))}
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
