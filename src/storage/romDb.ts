import type { RomRecord, RomWithData, SaveStateRecord } from '../types/emulator';

const DB_NAME = 'FireNesTvDatabase';
const DB_VERSION = 1;
const STORE_ROMS = 'roms';
const STORE_SAVES = 'saveStates';

function openDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, DB_VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      if (!db.objectStoreNames.contains(STORE_ROMS)) {
        const romStore = db.createObjectStore(STORE_ROMS, { keyPath: 'id' });
        romStore.createIndex('hash', 'hash', { unique: true });
      }
      if (!db.objectStoreNames.contains(STORE_SAVES)) {
        const saveStore = db.createObjectStore(STORE_SAVES, { keyPath: 'id' });
        saveStore.createIndex('romId', 'romId', { unique: false });
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

export async function listRoms(): Promise<RomRecord[]> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_ROMS, 'readonly');
    const req = tx.objectStore(STORE_ROMS).getAll();
    req.onsuccess = () => {
      const records = (req.result as RomWithData[]).map(({ data: _omit, ...meta }) => {
        void _omit;
        return meta;
      });
      resolve(records);
    };
    req.onerror = () => reject(req.error);
  });
}

export async function getRomWithData(id: string): Promise<RomWithData | null> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_ROMS, 'readonly');
    const req = tx.objectStore(STORE_ROMS).get(id);
    req.onsuccess = () => resolve((req.result as RomWithData | undefined) ?? null);
    req.onerror = () => reject(req.error);
  });
}

export async function putRom(rom: RomWithData): Promise<void> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_ROMS, 'readwrite');
    tx.objectStore(STORE_ROMS).put(rom);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function updateRomMeta(
  id: string,
  patch: Partial<Omit<RomRecord, 'id' | 'hash'>>
): Promise<RomRecord | null> {
  const existing = await getRomWithData(id);
  if (!existing) return null;
  const updated: RomWithData = { ...existing, ...patch };
  await putRom(updated);
  const { data: _omit, ...meta } = updated;
  void _omit;
  return meta;
}

export async function deleteRom(id: string): Promise<void> {
  const db = await openDb();
  const saves = await listSaveStates(id);
  return new Promise((resolve, reject) => {
    const tx = db.transaction([STORE_ROMS, STORE_SAVES], 'readwrite');
    tx.objectStore(STORE_ROMS).delete(id);
    const saveStore = tx.objectStore(STORE_SAVES);
    for (const s of saves) {
      saveStore.delete(s.id);
    }
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function listSaveStates(romId: string): Promise<SaveStateRecord[]> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_SAVES, 'readonly');
    const index = tx.objectStore(STORE_SAVES).index('romId');
    const req = index.getAll(IDBKeyRange.only(romId));
    req.onsuccess = () => {
      const list = (req.result as SaveStateRecord[]).sort((a, b) => a.slot - b.slot);
      resolve(list);
    };
    req.onerror = () => reject(req.error);
  });
}

export async function putSaveState(record: SaveStateRecord): Promise<void> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_SAVES, 'readwrite');
    tx.objectStore(STORE_SAVES).put(record);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function deleteSaveState(id: string): Promise<void> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_SAVES, 'readwrite');
    tx.objectStore(STORE_SAVES).delete(id);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}
