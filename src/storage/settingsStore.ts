import type { EmulatorSettings, NesButtonName } from '../types/emulator';

const SETTINGS_KEY = 'firenes_tv_settings_v1';

export const DEFAULT_SETTINGS: EmulatorSettings = {
  scalingMode: '4:3',
  videoFilter: 'crisp',
  audioEnabled: true,
  audioVolume: 0.78,
  autoSaveOnExit: true,
  showFps: false,
  fullscreenOnStart: false,
  keyMapping: {
    UP: 'ArrowUp',
    DOWN: 'ArrowDown',
    LEFT: 'ArrowLeft',
    RIGHT: 'ArrowRight',
    A: 'KeyZ',
    B: 'KeyX',
    START: 'Enter',
    SELECT: 'ShiftRight',
  },
  gamepadMapping: {
    UP: 12,
    DOWN: 13,
    LEFT: 14,
    RIGHT: 15,
    A: 0,
    B: 1,
    START: 9,
    SELECT: 8,
  },
};

export function loadSettings(): EmulatorSettings {
  try {
    const raw = localStorage.getItem(SETTINGS_KEY);
    if (!raw) return DEFAULT_SETTINGS;
    const parsed = JSON.parse(raw) as Partial<EmulatorSettings>;
    return {
      ...DEFAULT_SETTINGS,
      ...parsed,
      keyMapping: {
        ...DEFAULT_SETTINGS.keyMapping,
        ...(parsed.keyMapping ?? {}),
      },
      gamepadMapping: {
        ...DEFAULT_SETTINGS.gamepadMapping,
        ...(parsed.gamepadMapping ?? {}),
      },
    };
  } catch {
    return DEFAULT_SETTINGS;
  }
}

export function saveSettings(settings: EmulatorSettings): void {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
  } catch {
    // Ignore quota errors
  }
}

export const NES_BUTTON_LABELS: Record<NesButtonName, string> = {
  UP: 'D-Pad Oben',
  DOWN: 'D-Pad Unten',
  LEFT: 'D-Pad Links',
  RIGHT: 'D-Pad Rechts',
  A: 'Taste A (Bestätigen)',
  B: 'Taste B (Zurück)',
  START: 'Start',
  SELECT: 'Select',
};

export function formatKeyCode(code: string): string {
  const map: Record<string, string> = {
    ArrowUp: 'D-Pad ↑',
    ArrowDown: 'D-Pad ↓',
    ArrowLeft: 'D-Pad ←',
    ArrowRight: 'D-Pad →',
    Enter: 'Enter / OK',
    Space: 'Leertaste',
    ShiftLeft: 'Shift (L)',
    ShiftRight: 'Shift (R)',
    ControlLeft: 'Strg (L)',
    Backspace: 'Zurück',
  };
  if (map[code]) return map[code];
  if (code.startsWith('Key')) return code.slice(3);
  if (code.startsWith('Digit')) return code.slice(5);
  return code;
}

export function formatGamepadButton(idx: number): string {
  const map: Record<number, string> = {
    0: 'A / Kreuz (Btn 0)',
    1: 'B / Kreis (Btn 1)',
    2: 'X / Quadrat (Btn 2)',
    3: 'Y / Dreieck (Btn 3)',
    4: 'L1 / LB (Btn 4)',
    5: 'R1 / RB (Btn 5)',
    8: 'Select / Back (Btn 8)',
    9: 'Start / Menu (Btn 9)',
    12: 'D-Pad ↑ (Btn 12)',
    13: 'D-Pad ↓ (Btn 13)',
    14: 'D-Pad ← (Btn 14)',
    15: 'D-Pad → (Btn 15)',
  };
  return map[idx] ?? `Gamepad Taste ${idx}`;
}
