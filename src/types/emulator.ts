export type NavSection =
  | 'library'
  | 'import'
  | 'recent'
  | 'favorites'
  | 'settings'
  | 'about';

export type ScalingMode = '4:3' | 'pixel-perfect' | 'integer' | '16:9';

export type VideoFilter = 'crisp' | 'crt' | 'smooth' | 'phosphor';

export type SortMode = 'name' | 'recent' | 'added';

export type NesButtonName =
  | 'UP'
  | 'DOWN'
  | 'LEFT'
  | 'RIGHT'
  | 'A'
  | 'B'
  | 'START'
  | 'SELECT';

export interface KeyMapping {
  UP: string;
  DOWN: string;
  LEFT: string;
  RIGHT: string;
  A: string;
  B: string;
  START: string;
  SELECT: string;
}

export interface GamepadMapping {
  UP: number;
  DOWN: number;
  LEFT: number;
  RIGHT: number;
  A: number;
  B: number;
  START: number;
  SELECT: number;
}

export interface EmulatorSettings {
  scalingMode: ScalingMode;
  videoFilter: VideoFilter;
  audioEnabled: boolean;
  audioVolume: number;
  autoSaveOnExit: boolean;
  showFps: boolean;
  fullscreenOnStart: boolean;
  keyMapping: KeyMapping;
  gamepadMapping: GamepadMapping;
}

export interface RomRecord {
  id: string;
  title: string;
  fileName: string;
  hash: string;
  sizeBytes: number;
  mapperId: number;
  mapperName: string;
  prgBanks: number;
  chrBanks: number;
  mirroring: 'Horizontal' | 'Vertikal' | 'Vier-Screen';
  hasBattery: boolean;
  sourceArchive?: string;
  addedAt: number;
  lastPlayedAt: number | null;
  playCount: number;
  isFavorite: boolean;
  coverVariant: 'starfield' | 'citadel' | 'hardware';
  isHomebrew?: boolean;
  isNes2?: boolean;
  isChrRam?: boolean;
  playTimeMs?: number;
}

export interface RomWithData extends RomRecord {
  data: Uint8Array;
}

export interface SaveStateRecord {
  id: string; // `${romId}_slot_${slot}`
  romId: string;
  slot: number; // 0 = Auto-Save, 1..4 = Manual Slots
  savedAt: number;
  thumbnail: string; // data URL
  stateJson: string;
  romHash?: string;
}

export interface ImportReport {
  imported: RomRecord[];
  duplicates: string[];
  invalid: string[];
  archivesProcessed: number;
}
