import JSZip from 'jszip';
import type { ImportReport, RomRecord, RomWithData } from '../types/emulator';
import { HOMEBREW_CARTRIDGES } from './homebrewRoms';

const MAPPER_NAMES: Record<number, string> = {
  0: 'NROM',
  1: 'MMC1 (SxROM)',
  2: 'UxROM',
  3: 'CNROM',
  4: 'MMC3 (TxROM)',
  5: 'MMC5 (ExROM)',
  7: 'AxROM',
  9: 'MMC2 (PxROM)',
  10: 'MMC4 (FxROM)',
  11: 'Color Dreams',
  34: 'BNROM / NINA-001',
  66: 'GxROM',
  71: 'Camerica',
  140: 'Jaleco JF-11',
};

export interface ParsedInesHeader {
  prgBanks: number;
  chrBanks: number;
  mapperId: number;
  mapperName: string;
  mirroring: 'Horizontal' | 'Vertikal' | 'Vier-Screen';
  hasBattery: boolean;
  isNes2: boolean;
  isChrRam: boolean;
}

export function parseInesHeader(bytes: Uint8Array): ParsedInesHeader | null {
  if (bytes.length < 16) return null;
  // iNES magic bytes: 'N' 'E' 'S' 0x1A
  if (
    bytes[0] !== 0x4e ||
    bytes[1] !== 0x45 ||
    bytes[2] !== 0x53 ||
    bytes[3] !== 0x1a
  ) {
    return null;
  }

  const prgLsb = bytes[4];
  const chrLsb = bytes[5];
  const flags6 = bytes[6];
  const flags7 = bytes[7];
  const flags8 = bytes[8];
  const flags9 = bytes[9];

  const isNes2 = (flags7 & 0x0c) === 0x08;
  const mapperLo = (flags6 >> 4) & 0x0f;
  const mapperHi = flags7 & 0xf0;
  const mapperId = isNes2
    ? ((flags8 & 0x0f) << 8) | mapperHi | mapperLo
    : mapperHi | mapperLo;

  let prgBytes = prgLsb * 16 * 1024;
  let chrBytes = chrLsb * 8 * 1024;

  if (isNes2) {
    const prgMsb = flags9 & 0x0f;
    const chrMsb = (flags9 >> 4) & 0x0f;
    if (prgMsb === 0x0f) {
      const exp = (prgLsb >> 2) & 0x3f;
      const mul = (prgLsb & 0x03) * 2 + 1;
      if (exp > 22) return null;
      prgBytes = (1 << exp) * mul;
    } else {
      prgBytes = ((prgMsb << 8) | prgLsb) * 16 * 1024;
    }
    if (chrMsb === 0x0f) {
      const exp = (chrLsb >> 2) & 0x3f;
      const mul = (chrLsb & 0x03) * 2 + 1;
      if (exp > 22) return null;
      chrBytes = (1 << exp) * mul;
    } else {
      chrBytes = ((chrMsb << 8) | chrLsb) * 8 * 1024;
    }
  }

  if (prgBytes <= 0) return null;

  const hasTrainer = (flags6 & 0x04) !== 0;
  const hasBattery = (flags6 & 0x02) !== 0;
  const expectedMinSize = 16 + (hasTrainer ? 512 : 0) + prgBytes + chrBytes;
  if (bytes.length < expectedMinSize) return null;

  let mirroring: 'Horizontal' | 'Vertikal' | 'Vier-Screen' = 'Horizontal';
  if ((flags6 & 0x08) !== 0) {
    mirroring = 'Vier-Screen';
  } else if ((flags6 & 0x01) !== 0) {
    mirroring = 'Vertikal';
  }

  return {
    prgBanks: Math.max(1, Math.round(prgBytes / (16 * 1024))),
    chrBanks: Math.round(chrBytes / (8 * 1024)),
    mapperId,
    mapperName: MAPPER_NAMES[mapperId] ?? `Mapper ${mapperId}`,
    mirroring,
    hasBattery,
    isNes2,
    isChrRam: chrBytes === 0,
  };
}

export async function computeRomHash(bytes: Uint8Array): Promise<string> {
  if (typeof crypto !== 'undefined' && crypto.subtle) {
    try {
      const digest = await crypto.subtle.digest('SHA-256', bytes as BufferSource);
      return Array.from(new Uint8Array(digest))
        .map((b) => b.toString(16).padStart(2, '0'))
        .join('');
    } catch {
      // Fallback below
    }
  }

  // Deterministic 64-bit FNV-1a fallback
  let h1 = 0x811c9dc5;
  let h2 = 0x9e3779b9;
  for (let i = 0; i < bytes.length; i++) {
    h1 ^= bytes[i];
    h1 = Math.imul(h1, 0x01000193);
    h2 ^= bytes[i] ^ (i & 0xff);
    h2 = Math.imul(h2, 0x85ebca6b);
  }
  return `${(h1 >>> 0).toString(16).padStart(8, '0')}${(h2 >>> 0).toString(16).padStart(8, '0')}`;
}

export function cleanRomTitle(fileName: string): string {
  const base = fileName.split('/').pop() ?? fileName;
  return base
    .replace(/\.nes$/i, '')
    .replace(/\[[^\]]*\]/g, '')
    .replace(/\([^)]*\)/g, '')
    .replace(/[_-]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim() || base.replace(/\.nes$/i, '');
}

function pickCoverVariant(title: string, isHomebrew?: boolean): 'starfield' | 'citadel' | 'hardware' {
  const lower = title.toLowerCase();
  if (lower.includes('star') || lower.includes('space') || lower.includes('galax')) {
    return 'starfield';
  }
  if (lower.includes('citadel') || lower.includes('castle') || lower.includes('quest') || lower.includes('kalibrier')) {
    return 'citadel';
  }
  if (isHomebrew) return 'starfield';
  let sum = 0;
  for (let i = 0; i < title.length; i++) sum += title.charCodeAt(i);
  const variants: Array<'starfield' | 'citadel' | 'hardware'> = ['starfield', 'citadel', 'hardware'];
  return variants[sum % variants.length];
}

export async function createRomRecordFromBytes(
  fileName: string,
  bytes: Uint8Array,
  options?: {
    sourceArchive?: string;
    customTitle?: string;
    coverVariant?: 'starfield' | 'citadel' | 'hardware';
    isHomebrew?: boolean;
  }
): Promise<RomWithData | null> {
  const header = parseInesHeader(bytes);
  if (!header) return null;

  const hash = await computeRomHash(bytes);
  const title = options?.customTitle ?? cleanRomTitle(fileName);

  return {
    id: `rom_${hash.slice(0, 16)}`,
    title,
    fileName: fileName.split('/').pop() ?? fileName,
    hash,
    sizeBytes: bytes.length,
    mapperId: header.mapperId,
    mapperName: header.mapperName,
    prgBanks: header.prgBanks,
    chrBanks: header.chrBanks,
    mirroring: header.mirroring,
    hasBattery: header.hasBattery,
    sourceArchive: options?.sourceArchive,
    addedAt: Date.now(),
    lastPlayedAt: null,
    playCount: 0,
    isFavorite: false,
    coverVariant: options?.coverVariant ?? pickCoverVariant(title, options?.isHomebrew),
    isHomebrew: options?.isHomebrew,
    isNes2: header.isNes2,
    isChrRam: header.isChrRam,
    data: bytes,
  };
}

export async function importFilesToLibrary(
  files: FileList | File[],
  existingHashes: Set<string>,
  saveRom: (rom: RomWithData) => Promise<void>
): Promise<ImportReport> {
  const report: ImportReport = {
    imported: [],
    duplicates: [],
    invalid: [],
    archivesProcessed: 0,
  };

  const seenHashes = new Set(existingHashes);
  const fileArray = Array.from(files);

  for (const file of fileArray) {
    const lower = file.name.toLowerCase();

    if (lower.endsWith('.zip')) {
      report.archivesProcessed++;
      try {
        const buffer = await file.arrayBuffer();
        const zip = await JSZip.loadAsync(buffer);
        const nesEntries = Object.values(zip.files).filter(
          (entry) =>
            !entry.dir &&
            !entry.name.startsWith('__MACOSX/') &&
            entry.name.toLowerCase().endsWith('.nes')
        );

        if (nesEntries.length === 0) {
          report.invalid.push(`${file.name} (keine .nes-Dateien im ZIP gefunden)`);
          continue;
        }

        for (const entry of nesEntries) {
          const bytes = await entry.async('uint8array');
          const parsed = await createRomRecordFromBytes(entry.name, bytes, {
            sourceArchive: file.name,
          });
          if (!parsed) {
            report.invalid.push(`${entry.name} (ungültiger iNES-Header)`);
            continue;
          }
          if (seenHashes.has(parsed.hash)) {
            report.duplicates.push(parsed.title);
            continue;
          }
          seenHashes.add(parsed.hash);
          await saveRom(parsed);
          const { data: _omit, ...meta } = parsed;
          void _omit;
          report.imported.push(meta);
        }
      } catch {
        report.invalid.push(`${file.name} (ZIP-Archiv konnte nicht gelesen werden)`);
      }
    } else if (lower.endsWith('.nes')) {
      try {
        const bytes = new Uint8Array(await file.arrayBuffer());
        const parsed = await createRomRecordFromBytes(file.name, bytes);
        if (!parsed) {
          report.invalid.push(`${file.name} (ungültiges NES-ROM-Format)`);
          continue;
        }
        if (seenHashes.has(parsed.hash)) {
          report.duplicates.push(parsed.title);
          continue;
        }
        seenHashes.add(parsed.hash);
        await saveRom(parsed);
        const { data: _omit, ...meta } = parsed;
        void _omit;
        report.imported.push(meta);
      } catch {
        report.invalid.push(`${file.name} (Lesefehler)`);
      }
    } else {
      report.invalid.push(`${file.name} (nur .nes und .zip unterstützt)`);
    }
  }

  return report;
}

/**
 * Generates a real multi-ROM ZIP archive containing the 2 original legal
 * self-authored 6502 homebrew ROMs, then imports it through the exact same
 * ZIP extraction & duplicate detection pipeline.
 */
export async function buildAndImportHomebrewZip(
  existingHashes: Set<string>,
  saveRom: (rom: RomWithData) => Promise<void>
): Promise<ImportReport> {
  const zip = new JSZip();
  for (const spec of HOMEBREW_CARTRIDGES) {
    zip.file(spec.fileName, spec.build());
  }
  const zipBlob = await zip.generateAsync({ type: 'blob' });
  const zipFile = new File([zipBlob], 'FireNES_Homebrew_Collection.zip', {
    type: 'application/zip',
  });

  const report = await importFilesToLibrary([zipFile], existingHashes, async (rom) => {
    const matched = HOMEBREW_CARTRIDGES.find((c) => c.fileName === rom.fileName);
    if (matched) {
      rom.title = matched.title;
      rom.coverVariant = matched.coverVariant;
      rom.isHomebrew = true;
    }
    await saveRom(rom);
  });

  // Update titles in returned report to match homebrew specs
  report.imported = report.imported.map((item: RomRecord) => {
    const matched = HOMEBREW_CARTRIDGES.find((c) => c.fileName === item.fileName);
    return matched
      ? { ...item, title: matched.title, coverVariant: matched.coverVariant, isHomebrew: true }
      : item;
  });

  return report;
}
