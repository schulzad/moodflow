import {
  collection,
  deleteDoc,
  deleteField,
  doc,
  getDocs,
  onSnapshot,
  query,
  setDoc,
  updateDoc,
  where,
  writeBatch,
  type Unsubscribe,
} from 'firebase/firestore';
import { db, handleFirestoreError, OperationType } from './firebase';
import {
  type BaseMood,
  type ObservationEntry,
  apply_weather_offset,
  calculate_base_score,
  name_the_weather,
} from './weather';

export const STORAGE_KEY = 'mood_history';
const SYNC_LEDGER_KEY = 'mood_flow_synced_ids';
export const OBSERVATIONS_COLLECTION = 'observations';
export const WHISPER_MAX_CHARS = 140;
const NUANCE_MAX_CHARS = 100;
const DESCRIPTOR_MAX_CHARS = 40;

export interface PersistResult {
  success: boolean;
  entry: ObservationEntry;
}

export interface TideSummary {
  headline: string;
  dominant_weather: string;
  count: number;
}

export interface ExportArtifact {
  filename: string;
  mime_type: string;
  payload: string;
}

export const IMPORT_MAX_BYTES = 10 * 1024 * 1024;

export interface ParsedImport {
  ok: boolean;
  entries: ObservationEntry[];
  invalidCount: number;
  error?: string;
}

export interface ImportResult {
  added: number;
  skippedDuplicates: number;
  skippedInvalid: number;
  newestTimestampMs?: number;
  error?: string;
}

interface LegacyV1Entry {
  id?: string;
  timestamp?: string;
  score?: number;
  mood?: 'sad' | 'neutral' | 'fine' | 'happy';
}

function safeId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `entry-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

function ensureIsoTimestamp(value: unknown): string {
  if (typeof value === 'string') {
    const parsed = new Date(value);
    if (!Number.isNaN(parsed.getTime())) {
      return parsed.toISOString();
    }
  }
  return new Date().toISOString();
}

function readRawLocalStorage(): unknown[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function writeRawLocalStorage(entries: ObservationEntry[]): boolean {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(entries));
    return true;
  } catch {
    return false;
  }
}

function readSyncedLedger(ownerId: string): Set<string> {
  try {
    const raw = localStorage.getItem(`${SYNC_LEDGER_KEY}:${ownerId}`);
    if (!raw) return new Set();
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? new Set(parsed.map(String)) : new Set();
  } catch {
    return new Set();
  }
}

function writeSyncedLedger(ownerId: string, ids: Set<string>): void {
  try {
    localStorage.setItem(`${SYNC_LEDGER_KEY}:${ownerId}`, JSON.stringify([...ids]));
  } catch {
    // Ignore quota errors on private browsing
  }
}

function addToSyncedLedger(ownerId: string, ids: string[]): void {
  writeSyncedLedger(ownerId, new Set([...readSyncedLedger(ownerId), ...ids]));
}

function normalizeEntry(raw: unknown, fallbackId?: string): ObservationEntry | null {
  if (!raw || typeof raw !== 'object') return null;
  const rec = raw as Record<string, unknown>;

  if (rec.schema_version === 2 && typeof rec.base_mood === 'string') {
    const base_mood: BaseMood =
      rec.base_mood === 'sad' || rec.base_mood === 'happy' ? rec.base_mood : 'fine';
    const valence_offset = typeof rec.valence_offset === 'number' ? rec.valence_offset : 0;
    const energy_offset = typeof rec.energy_offset === 'number' ? rec.energy_offset : 0;
    const coord = apply_weather_offset(base_mood, valence_offset, energy_offset);
    const naming = name_the_weather(coord.base_mood, coord.valence_offset, coord.energy_offset);
    const isPlainTap = coord.valence_offset === 0 && coord.energy_offset === 0;

    const entry: ObservationEntry = {
      id: typeof rec.id === 'string' && rec.id ? rec.id : fallbackId || safeId(),
      schema_version: 2,
      timestamp: ensureIsoTimestamp(rec.timestamp),
      base_mood: coord.base_mood,
      valence_offset: coord.valence_offset,
      valence_score: coord.valence_score,
      energy_offset: coord.energy_offset,
      descriptor:
        typeof rec.descriptor === 'string' && rec.descriptor && !isPlainTap
          ? rec.descriptor.slice(0, DESCRIPTOR_MAX_CHARS)
          : naming.descriptor.slice(0, DESCRIPTOR_MAX_CHARS),
      nuance:
        typeof rec.nuance === 'string'
          ? rec.nuance.slice(0, NUANCE_MAX_CHARS)
          : naming.nuance.slice(0, NUANCE_MAX_CHARS),
    };

    if (typeof rec.whisper === 'string' && rec.whisper.trim().length > 0) {
      entry.whisper = rec.whisper.trim().slice(0, WHISPER_MAX_CHARS);
    }

    return entry;
  }

  // Transparent migration from v1 records ({ id, timestamp, score, mood })
  const v1 = rec as LegacyV1Entry;
  if (typeof v1.score === 'number' || typeof v1.mood === 'string') {
    const base_mood: BaseMood =
      v1.mood === 'sad' ? 'sad' : v1.mood === 'happy' ? 'happy' : 'fine';
    const baseScore = calculate_base_score(base_mood);
    const rawScore = typeof v1.score === 'number' ? v1.score : baseScore;
    const inferredOffset = Math.max(-3, Math.min(3, Math.round(rawScore - baseScore)));
    const coord = apply_weather_offset(base_mood, inferredOffset, 0);
    const naming = name_the_weather(coord.base_mood, coord.valence_offset, 0);

    return {
      id: typeof v1.id === 'string' && v1.id ? v1.id : fallbackId || safeId(),
      schema_version: 2,
      timestamp: ensureIsoTimestamp(v1.timestamp),
      base_mood: coord.base_mood,
      valence_offset: coord.valence_offset,
      valence_score: coord.valence_score,
      energy_offset: 0,
      descriptor: naming.descriptor.slice(0, DESCRIPTOR_MAX_CHARS),
      nuance: naming.nuance.slice(0, NUANCE_MAX_CHARS),
    };
  }

  return null;
}

/**
 * Reads all entries stored locally in this browser, sorted oldest-to-newest.
 */
export function read_local_history(): ObservationEntry[] {
  return readRawLocalStorage()
    .map((item) => normalizeEntry(item))
    .filter((item): item is ObservationEntry => item !== null)
    .sort((a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime());
}

function removeLocalEntry(entryId: string): boolean {
  const current = read_local_history();
  const next = current.filter((item) => item.id !== entryId);
  return next.length !== current.length && writeRawLocalStorage(next);
}

/**
 * Mirrors cloud entries into local browser storage so entries remain accessible
 * offline or if the user later signs out while keeping their browser copy.
 * An entry counts as synced only once Firestore confirms it; until then the browser copy is
 * kept. A synced entry missing from the snapshot was deleted, but only if the server has
 * answered: before that, the snapshot comes from an empty cache.
 */
export function mirror_entries_to_local(
  ownerId: string,
  cloudEntries: ObservationEntry[],
  pendingIds: Set<string>,
  serverAnswered: boolean,
): ObservationEntry[] {
  const ledger = readSyncedLedger(ownerId);
  const cloudIds = new Set(cloudEntries.map((e) => e.id));
  const cloudSignatures = new Set(cloudEntries.map(entrySignature));
  const localOnly = read_local_history().filter(
    (e) =>
      (!serverAnswered || !ledger.has(e.id)) &&
      !cloudIds.has(e.id) &&
      !cloudIds.has(cloudDocIdForLocalEntry(ownerId, e.id)) &&
      !cloudSignatures.has(entrySignature(e)),
  );
  const merged = [...cloudEntries, ...localOnly].sort(
    (a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime(),
  );
  writeRawLocalStorage(merged);
  addToSyncedLedger(ownerId, [...cloudIds].filter((id) => !pendingIds.has(id)));
  return merged;
}

/**
 * Clears all local browser entries (and optional sync ledgers).
 */
export function clear_local_history(): void {
  try {
    localStorage.removeItem(STORAGE_KEY);
    const toRemove: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k && k.startsWith(`${SYNC_LEDGER_KEY}:`)) {
        toRemove.push(k);
      }
    }
    for (const k of toRemove) {
      localStorage.removeItem(k);
    }
  } catch {
    // Ignore storage errors
  }
}

/**
 * Filters chronological observations to an optional trailing window of days.
 */
export function read_history(
  allEntries: ObservationEntry[],
  window_days?: number | null,
): ObservationEntry[] {
  if (window_days == null || window_days <= 0) {
    return allEntries;
  }
  const cutoff = Date.now() - window_days * 24 * 60 * 60 * 1000;
  return allEntries.filter((item) => new Date(item.timestamp).getTime() >= cutoff);
}

function buildValidatedFirestoreRecord(
  ownerId: string,
  entry: ObservationEntry,
): Record<string, unknown> {
  const coord = apply_weather_offset(
    entry.base_mood,
    entry.valence_offset,
    entry.energy_offset,
  );
  const naming = name_the_weather(
    coord.base_mood,
    coord.valence_offset,
    coord.energy_offset,
  );
  const cleanDescriptor = (entry.descriptor || naming.descriptor).slice(
    0,
    DESCRIPTOR_MAX_CHARS,
  );
  const cleanNuance = (entry.nuance ?? naming.nuance).slice(0, NUANCE_MAX_CHARS);
  const trimmedWhisper = entry.whisper?.trim().slice(0, WHISPER_MAX_CHARS);

  const payload: Record<string, unknown> = {
    ownerId,
    schema_version: 2,
    timestamp: ensureIsoTimestamp(entry.timestamp),
    base_mood: coord.base_mood,
    valence_offset: coord.valence_offset,
    valence_score: coord.valence_score,
    energy_offset: coord.energy_offset,
    descriptor: cleanDescriptor,
  };

  if (cleanNuance) {
    payload.nuance = cleanNuance;
  }
  if (trimmedWhisper) {
    payload.whisper = trimmedWhisper;
  }
  return payload;
}

export function cloudDocIdForLocalEntry(ownerId: string, localId: string): string {
  const prefix = `${ownerId.slice(0, 12)}_`;
  const cleaned = localId.replace(/[^a-zA-Z0-9_-]/g, '');
  if (cleaned.startsWith(prefix) && cleaned.length > prefix.length) return cleaned.slice(0, 64);
  return `${prefix}${cleaned.slice(0, 48) || safeId()}`;
}

/**
 * Uploads any unsynced browser-local entries to Firestore when the user turns on Cloud Sync,
 * avoiding duplicates across sign-ins.
 */
export async function sync_local_entries_to_cloud(ownerId: string): Promise<number> {
  const localEntries = read_local_history();
  if (localEntries.length === 0) return 0;

  const ledger = readSyncedLedger(ownerId);

  let existingCloudIds = new Set<string>();
  let existingSignatures = new Set<string>();
  try {
    const snap = await getDocs(
      query(collection(db, OBSERVATIONS_COLLECTION), where('ownerId', '==', ownerId)),
    );
    existingCloudIds = new Set(snap.docs.map((d) => d.id));
    existingSignatures = new Set(
      snap.docs.map((d) => {
        const data = d.data();
        return `${String(data.timestamp)}|${String(data.base_mood)}|${String(data.valence_offset)}|${String(data.energy_offset)}`;
      }),
    );
  } catch (err) {
    handleFirestoreError(err, OperationType.LIST, OBSERVATIONS_COLLECTION);
  }

  const unsynced = localEntries.filter((entry) => {
    if (ledger.has(entry.id) || existingCloudIds.has(entry.id)) return false;
    const candidateId = cloudDocIdForLocalEntry(ownerId, entry.id);
    if (existingCloudIds.has(candidateId)) return false;
    const sig = `${entry.timestamp}|${entry.base_mood}|${entry.valence_offset}|${entry.energy_offset}`;
    if (existingSignatures.has(sig)) return false;
    return true;
  });

  if (unsynced.length === 0) return 0;

  // Commit in batches of up to 400
  for (let i = 0; i < unsynced.length; i += 400) {
    const slice = unsynced.slice(i, i + 400);
    const batch = writeBatch(db);
    const uploadedIds: string[] = [];
    for (const entry of slice) {
      const docId = cloudDocIdForLocalEntry(ownerId, entry.id);
      const ref = doc(db, OBSERVATIONS_COLLECTION, docId);
      batch.set(ref, buildValidatedFirestoreRecord(ownerId, entry));
      uploadedIds.push(entry.id, docId);
    }
    try {
      await batch.commit();
    } catch (err) {
      handleFirestoreError(err, OperationType.WRITE, OBSERVATIONS_COLLECTION);
    }
    addToSyncedLedger(ownerId, uploadedIds);
  }

  return unsynced.length;
}

/**
 * Subscribes to the authenticated user's private observations in Firestore.
 * Must be called only after auth.currentUser resolves inside onAuthStateChanged.
 */
export function subscribe_history(
  ownerId: string,
  onEntries: (entries: ObservationEntry[]) => void,
  onError?: (err: Error) => void,
): Unsubscribe {
  const q = query(
    collection(db, OBSERVATIONS_COLLECTION),
    where('ownerId', '==', ownerId),
  );

  let serverAnswered = false;
  return onSnapshot(
    q,
    { includeMetadataChanges: true },
    (snapshot) => {
      serverAnswered ||= !snapshot.metadata.fromCache;
      const entries = snapshot.docs
        .map((d) => normalizeEntry({ ...d.data(), id: d.id }, d.id))
        .filter((item): item is ObservationEntry => item !== null);
      const pendingIds = new Set(
        snapshot.docs.filter((d) => d.metadata.hasPendingWrites).map((d) => d.id),
      );
      onEntries(mirror_entries_to_local(ownerId, entries, pendingIds, serverAnswered));
    },
    (err) => {
      try {
        handleFirestoreError(err, OperationType.LIST, OBSERVATIONS_COLLECTION);
      } catch (wrapped) {
        onError?.(wrapped instanceof Error ? wrapped : new Error(String(wrapped)));
      }
    },
  );
}

/**
 * Saves an observation locally in browser storage immediately, and when ownerId
 * is provided (Cloud Sync enabled), persists it to Firestore.
 */
export async function persist_entry(
  ownerId: string | null,
  base_mood: BaseMood,
  valence_offset: number,
  valence_score: number,
  energy_offset: number,
  descriptor: string,
  timestamp: string,
  whisper?: string,
): Promise<PersistResult> {
  const coord = apply_weather_offset(base_mood, valence_offset, energy_offset);
  const naming = name_the_weather(
    coord.base_mood,
    coord.valence_offset,
    coord.energy_offset,
  );
  const cleanDescriptor = (descriptor || naming.descriptor).slice(0, DESCRIPTOR_MAX_CHARS);
  const cleanNuance = naming.nuance.slice(0, NUANCE_MAX_CHARS);
  const trimmedWhisper = whisper?.trim().slice(0, WHISPER_MAX_CHARS);
  const isoTimestamp = ensureIsoTimestamp(timestamp);

  if (!ownerId) {
    const entry: ObservationEntry = {
      id: safeId(),
      schema_version: 2,
      timestamp: isoTimestamp,
      base_mood: coord.base_mood,
      valence_offset: coord.valence_offset,
      valence_score: Math.max(-3, Math.min(13, Math.round(valence_score))),
      energy_offset: coord.energy_offset,
      descriptor: cleanDescriptor,
      ...(cleanNuance ? { nuance: cleanNuance } : {}),
      ...(trimmedWhisper ? { whisper: trimmedWhisper } : {}),
    };
    const current = read_local_history();
    const success = writeRawLocalStorage([...current, entry]);
    return { success, entry };
  }

  const draftEntry: ObservationEntry = {
    id: cloudDocIdForLocalEntry(ownerId, safeId()),
    schema_version: 2,
    timestamp: isoTimestamp,
    base_mood: coord.base_mood,
    valence_offset: coord.valence_offset,
    valence_score: coord.valence_score,
    energy_offset: coord.energy_offset,
    descriptor: cleanDescriptor,
    ...(cleanNuance ? { nuance: cleanNuance } : {}),
    ...(trimmedWhisper ? { whisper: trimmedWhisper } : {}),
  };

  try {
    await setDoc(
      doc(db, OBSERVATIONS_COLLECTION, draftEntry.id),
      buildValidatedFirestoreRecord(ownerId, draftEntry),
    );
    return { success: true, entry: draftEntry };
  } catch (err) {
    removeLocalEntry(draftEntry.id);
    handleFirestoreError(err, OperationType.CREATE, OBSERVATIONS_COLLECTION);
  }
}

/**
 * Removes a specific observation from browser storage or Firestore (when synced).
 */
export async function undo_entry(
  ownerId: string | null,
  entry_id: string,
): Promise<boolean> {
  const removedLocally = removeLocalEntry(entry_id);
  if (!ownerId) return removedLocally;

  const path = `${OBSERVATIONS_COLLECTION}/${entry_id}`;
  try {
    await deleteDoc(doc(db, OBSERVATIONS_COLLECTION, entry_id));
    return true;
  } catch (err) {
    handleFirestoreError(err, OperationType.DELETE, path);
  }
}

/**
 * Adds, updates, or clears the optional note on an observation in browser storage or Firestore.
 */
export async function attach_whisper(
  ownerId: string | null,
  entry_id: string,
  whisper: string,
): Promise<{ updated: boolean }> {
  const trimmed = whisper.trim().slice(0, WHISPER_MAX_CHARS);

  if (!ownerId) {
    const current = read_local_history();
    let found = false;
    const next = current.map((item) => {
      if (item.id !== entry_id) return item;
      found = true;
      const copy: ObservationEntry = { ...item };
      if (trimmed) {
        copy.whisper = trimmed;
      } else {
        delete copy.whisper;
      }
      return copy;
    });
    if (!found) return { updated: false };
    return { updated: writeRawLocalStorage(next) };
  }

  const path = `${OBSERVATIONS_COLLECTION}/${entry_id}`;
  try {
    await updateDoc(doc(db, OBSERVATIONS_COLLECTION, entry_id), {
      whisper: trimmed ? trimmed : deleteField(),
    });
    return { updated: true };
  } catch (err) {
    handleFirestoreError(err, OperationType.UPDATE, path);
  }
}

/**
 * Permanently deletes all local browser entries and (when ownerId is passed)
 * all synced cloud entries owned by the user.
 */
export async function delete_all_entries(ownerId: string | null): Promise<void> {
  clear_local_history();
  if (!ownerId) return;

  try {
    const snap = await getDocs(
      query(collection(db, OBSERVATIONS_COLLECTION), where('ownerId', '==', ownerId)),
    );
    const docs = snap.docs;
    for (let i = 0; i < docs.length; i += 400) {
      const slice = docs.slice(i, i + 400);
      const batch = writeBatch(db);
      for (const d of slice) {
        batch.delete(d.ref);
      }
      await batch.commit();
    }
  } catch (err) {
    handleFirestoreError(err, OperationType.DELETE, OBSERVATIONS_COLLECTION);
  }
}

function dayPart(iso: string): string {
  const date = new Date(iso);
  const weekday = date.toLocaleDateString(undefined, { weekday: 'long' });
  const hour = date.getHours();
  const part =
    hour < 12 ? 'morning' : hour < 17 ? 'afternoon' : hour < 21 ? 'evening' : 'night';
  return `${weekday} ${part}`;
}

/**
 * Composes a brief, observational, non-evaluative summary over a slice of entries.
 * Speaks in cadence and texture—never numeric averages, streaks, or prescriptions.
 */
export function summarize_tide(entries: ObservationEntry[]): TideSummary {
  if (entries.length === 0) {
    return {
      headline: 'No entries in this window yet.',
      dominant_weather: 'Unlogged',
      count: 0,
    };
  }

  if (entries.length === 1) {
    const only = entries[0];
    return {
      headline: `One moment logged—${only.descriptor.toLowerCase()} on ${dayPart(only.timestamp)}.`,
      dominant_weather: only.descriptor,
      count: 1,
    };
  }

  const valenceBands = { low: 0, fine: 0, bright: 0 };
  const energyBands = { low: 0, calm: 0, stirred: 0 };
  const descriptorCounts = new Map<string, number>();

  for (const e of entries) {
    if (e.valence_score <= 3) valenceBands.low++;
    else if (e.valence_score <= 7) valenceBands.fine++;
    else valenceBands.bright++;

    if (e.energy_offset <= -2) energyBands.low++;
    else if (e.energy_offset >= 2) energyBands.stirred++;
    else energyBands.calm++;

    descriptorCounts.set(e.descriptor, (descriptorCounts.get(e.descriptor) ?? 0) + 1);
  }

  let dominant_weather = entries[entries.length - 1].descriptor;
  let maxCount = 0;
  for (const [desc, count] of descriptorCounts.entries()) {
    if (count > maxCount) {
      maxCount = count;
      dominant_weather = desc;
    }
  }

  const total = entries.length;
  let basePhrase: string;
  if (valenceBands.fine >= total * 0.5) {
    basePhrase =
      energyBands.calm >= total * 0.5
        ? 'Mostly calm and fine'
        : energyBands.stirred > energyBands.low
          ? 'Mostly steady, with higher-energy stretches'
          : 'Mostly steady and low-key';
  } else if (valenceBands.bright >= total * 0.5) {
    basePhrase =
      energyBands.stirred >= total * 0.4
        ? 'Mostly bright and energized'
        : 'Mostly clear and warm';
  } else if (valenceBands.low >= total * 0.5) {
    basePhrase =
      energyBands.low >= total * 0.4
        ? 'Mostly heavy and low-energy'
        : 'Mostly heavier moods';
  } else {
    basePhrase = 'Varied moods across this stretch';
  }

  const squall = [...entries]
    .reverse()
    .find((e) => e.valence_score <= 2 && e.energy_offset >= 2);
  const brightSpell = [...entries].reverse().find((e) => e.valence_score >= 9);
  const heavySpell = [...entries].reverse().find((e) => e.valence_score <= 2);
  const latest = entries[entries.length - 1];

  let detail = '';
  if (squall && valenceBands.low < total * 0.5) {
    detail = `, with a tense stretch ${dayPart(squall.timestamp)}`;
  } else if (
    heavySpell &&
    latest.valence_score >= 5 &&
    heavySpell.id !== latest.id &&
    valenceBands.low < total * 0.5
  ) {
    detail = `, returning to ${latest.descriptor.toLowerCase()} after a heavier ${dayPart(heavySpell.timestamp)}`;
  } else if (brightSpell && valenceBands.bright < total * 0.5) {
    detail = `, with a bright lift ${dayPart(brightSpell.timestamp)}`;
  } else if (energyBands.stirred > 0 && energyBands.low > 0) {
    detail = ', moving between high-energy moments and quiet stillness';
  }

  return {
    headline: `${basePhrase}${detail}.`,
    dominant_weather,
    count: entries.length,
  };
}

function csvEscape(value: string): string {
  if (/[",\r\n]/.test(value)) {
    return `"${value.replace(/"/g, '""')}"`;
  }
  return value;
}

/**
 * Serializes observations into a portable JSON or CSV file payload.
 */
export function export_memory(
  entries: ObservationEntry[],
  format: 'json' | 'csv',
): ExportArtifact {
  const dateStamp = new Date().toISOString().slice(0, 10);

  if (format === 'json') {
    const payload = JSON.stringify(
      {
        app: 'Pond Weather',
        schema_version: 2,
        exported_at: new Date().toISOString(),
        entries,
      },
      null,
      2,
    );
    return {
      filename: `pond-weather-entries-${dateStamp}.json`,
      mime_type: 'application/json;charset=utf-8',
      payload,
    };
  }

  const header = [
    'id',
    'timestamp',
    'base_mood',
    'valence_offset',
    'valence_score',
    'energy_offset',
    'descriptor',
    'note',
  ].join(',');

  const rows = entries.map((e) =>
    [
      e.id,
      e.timestamp,
      e.base_mood,
      String(e.valence_offset),
      String(e.valence_score),
      String(e.energy_offset),
      e.descriptor,
      e.whisper ?? '',
    ]
      .map(csvEscape)
      .join(','),
  );

  return {
    filename: `pond-weather-entries-${dateStamp}.csv`,
    mime_type: 'text/csv;charset=utf-8',
    payload: [header, ...rows].join('\n'),
  };
}

function parseStrictIsoTimestamp(value: unknown): string | null {
  if (typeof value !== 'string') return null;
  const trimmed = value.trim();
  if (!/^\d{4}-\d{2}-\d{2}/.test(trimmed)) return null;
  const parsed = new Date(trimmed);
  if (Number.isNaN(parsed.getTime())) return null;
  return parsed.toISOString();
}

function parseFiniteOffset(value: unknown, defaultZero = false): number | null {
  if (value === undefined || value === null || value === '') {
    return defaultZero ? 0 : null;
  }
  const num = typeof value === 'number' ? value : Number(String(value).trim());
  return Number.isFinite(num) ? num : null;
}

function entrySignature(entry: {
  timestamp: string;
  base_mood: string;
  valence_offset: number;
  energy_offset: number;
}): string {
  const epochMs = new Date(entry.timestamp).getTime();
  return `${epochMs}|${entry.base_mood}|${entry.valence_offset}|${entry.energy_offset}`;
}

function normalizeImportedRecord(raw: unknown): ObservationEntry | null {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const rec = raw as Record<string, unknown>;

  const timestamp = parseStrictIsoTimestamp(rec.timestamp);
  if (!timestamp) return null;

  const rawMood =
    typeof rec.base_mood === 'string'
      ? rec.base_mood.trim().toLowerCase()
      : typeof rec.mood === 'string'
        ? rec.mood.trim().toLowerCase()
        : null;

  let base_mood: BaseMood;
  if (rawMood === 'sad' || rawMood === 'fine' || rawMood === 'happy') {
    base_mood = rawMood;
  } else if (rawMood === 'neutral') {
    base_mood = 'fine';
  } else {
    return null;
  }

  let valenceOffset: number;
  let energyOffset: number;
  if (rec.valence_offset !== undefined || rec.energy_offset !== undefined) {
    const v = parseFiniteOffset(rec.valence_offset, true);
    const e = parseFiniteOffset(rec.energy_offset, true);
    if (v === null || e === null) return null;
    valenceOffset = v;
    energyOffset = e;
  } else if (rec.score !== undefined) {
    const rawScore = parseFiniteOffset(rec.score, false);
    if (rawScore === null) return null;
    valenceOffset = rawScore - calculate_base_score(base_mood);
    energyOffset = 0;
  } else {
    valenceOffset = 0;
    energyOffset = 0;
  }

  const coord = apply_weather_offset(base_mood, valenceOffset, energyOffset);
  const naming = name_the_weather(coord.base_mood, coord.valence_offset, coord.energy_offset);

  const rawDescriptor = typeof rec.descriptor === 'string' ? rec.descriptor.trim() : '';
  const rawNuance = typeof rec.nuance === 'string' ? rec.nuance.trim() : '';
  const rawWhisper =
    typeof rec.whisper === 'string'
      ? rec.whisper.trim()
      : typeof rec.note === 'string'
        ? rec.note.trim()
        : '';
  const rawId = typeof rec.id === 'string' ? rec.id.trim() : '';

  const entry: ObservationEntry = {
    id: rawId || safeId(),
    schema_version: 2,
    timestamp,
    base_mood: coord.base_mood,
    valence_offset: coord.valence_offset,
    valence_score: coord.valence_score,
    energy_offset: coord.energy_offset,
    descriptor: (rawDescriptor || naming.descriptor).slice(0, DESCRIPTOR_MAX_CHARS),
    nuance: (rawNuance || naming.nuance).slice(0, NUANCE_MAX_CHARS),
  };

  if (rawWhisper) {
    entry.whisper = rawWhisper.slice(0, WHISPER_MAX_CHARS);
  }
  return entry;
}

function parseCsvRows(input: string): string[][] | null {
  const rows: string[][] = [];
  let row: string[] = [];
  let field = '';
  let inQuotes = false;

  for (let i = 0; i < input.length; i++) {
    const ch = input[i];
    if (inQuotes) {
      if (ch === '"') {
        if (input[i + 1] === '"') {
          field += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        field += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === ',') {
      row.push(field);
      field = '';
    } else if (ch === '\r' || ch === '\n') {
      if (ch === '\r' && input[i + 1] === '\n') i++;
      row.push(field);
      rows.push(row);
      row = [];
      field = '';
    } else {
      field += ch;
    }
  }

  if (inQuotes) {
    return null;
  }

  if (field.length > 0 || row.length > 0) {
    row.push(field);
    rows.push(row);
  }
  return rows;
}

/**
 * Parses and validates a MoodFlow JSON or CSV export file without mutating storage.
 */
export function parse_import_memory(payload: string): ParsedImport {
  const unrecognizedError = "That file doesn't look like a Pond Weather export.";
  if (payload.includes('\u0000')) {
    return { ok: false, entries: [], invalidCount: 0, error: unrecognizedError };
  }
  const cleaned = payload.replace(/^\uFEFF/, '').trim();
  if (!cleaned) {
    return { ok: false, entries: [], invalidCount: 0, error: 'That file is empty.' };
  }

  if (cleaned.startsWith('{') || cleaned.startsWith('[')) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(cleaned);
    } catch {
      return { ok: false, entries: [], invalidCount: 0, error: unrecognizedError };
    }

    let rawItems: unknown[] | null = null;
    if (Array.isArray(parsed)) {
      rawItems = parsed;
    } else if (
      parsed &&
      typeof parsed === 'object' &&
      Array.isArray((parsed as Record<string, unknown>).entries)
    ) {
      rawItems = (parsed as { entries: unknown[] }).entries;
    }

    if (!rawItems) {
      return { ok: false, entries: [], invalidCount: 0, error: unrecognizedError };
    }

    const entries: ObservationEntry[] = [];
    let invalidCount = 0;
    for (const item of rawItems) {
      const normalized = normalizeImportedRecord(item);
      if (normalized) entries.push(normalized);
      else invalidCount++;
    }

    if (entries.length === 0 && invalidCount > 0) {
      return { ok: false, entries: [], invalidCount, error: unrecognizedError };
    }
    return { ok: true, entries, invalidCount };
  }

  const headerPrefix = cleaned.slice(0, 4096).toLowerCase();
  if (!headerPrefix.includes('timestamp') || !headerPrefix.includes('base_mood')) {
    return { ok: false, entries: [], invalidCount: 0, error: unrecognizedError };
  }

  const rawRows = parseCsvRows(cleaned);
  if (!rawRows) {
    return { ok: false, entries: [], invalidCount: 0, error: unrecognizedError };
  }
  const rows = rawRows.filter((r) => r.some((cell) => cell.trim() !== ''));
  if (rows.length === 0) {
    return { ok: false, entries: [], invalidCount: 0, error: 'That file is empty.' };
  }

  const header = rows[0].map((h) => h.trim().toLowerCase());
  const idx = (name: string) => header.indexOf(name);
  const tsIdx = idx('timestamp');
  const moodIdx = idx('base_mood');
  if (tsIdx === -1 || moodIdx === -1) {
    return { ok: false, entries: [], invalidCount: 0, error: unrecognizedError };
  }

  const idIdx = idx('id');
  const voIdx = idx('valence_offset');
  const eoIdx = idx('energy_offset');
  const descIdx = idx('descriptor');
  const nuanceIdx = idx('nuance');
  const noteIdx = idx('note') !== -1 ? idx('note') : idx('whisper');

  const entries: ObservationEntry[] = [];
  let invalidCount = 0;
  for (let i = 1; i < rows.length; i++) {
    const r = rows[i];
    const cell = (col: number) => (col >= 0 && col < r.length ? r[col] : undefined);
    const normalized = normalizeImportedRecord({
      id: cell(idIdx),
      timestamp: cell(tsIdx),
      base_mood: cell(moodIdx),
      valence_offset: cell(voIdx),
      energy_offset: cell(eoIdx),
      descriptor: cell(descIdx),
      nuance: cell(nuanceIdx),
      note: cell(noteIdx),
    });
    if (normalized) entries.push(normalized);
    else invalidCount++;
  }

  if (entries.length === 0 && invalidCount > 0) {
    return { ok: false, entries: [], invalidCount, error: unrecognizedError };
  }
  return { ok: true, entries, invalidCount };
}

/**
 * Merges entries from a MoodFlow JSON or CSV export into browser storage (and Firestore
 * when Cloud Sync is active), skipping duplicates by id or timestamp+coordinates.
 */
export async function import_entries(
  ownerId: string | null,
  payload: string,
): Promise<ImportResult> {
  const parsed = parse_import_memory(payload);
  if (!parsed.ok) {
    return {
      added: 0,
      skippedDuplicates: 0,
      skippedInvalid: parsed.invalidCount,
      error: parsed.error,
    };
  }

  if (parsed.entries.length === 0) {
    return { added: 0, skippedDuplicates: 0, skippedInvalid: parsed.invalidCount };
  }

  if (!ownerId) {
    const existing = read_local_history();
    const seenIds = new Set(existing.map((e) => e.id));
    const seenSigs = new Set(existing.map((e) => entrySignature(e)));

    const toAdd: ObservationEntry[] = [];
    let skippedDuplicates = 0;
    for (const entry of parsed.entries) {
      const sig = entrySignature(entry);
      if (seenIds.has(entry.id) || seenSigs.has(sig)) {
        skippedDuplicates++;
        continue;
      }
      seenIds.add(entry.id);
      seenSigs.add(sig);
      toAdd.push(entry);
    }

    if (toAdd.length > 0) {
      const merged = [...existing, ...toAdd].sort(
        (a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime(),
      );
      if (!writeRawLocalStorage(merged)) {
        return {
          added: 0,
          skippedDuplicates,
          skippedInvalid: parsed.invalidCount,
          error: 'Could not save imported entries in this browser.',
        };
      }
    }

    let newestTimestampMs: number | undefined;
    for (const entry of toAdd) {
      const ts = new Date(entry.timestamp).getTime();
      if (newestTimestampMs === undefined || ts > newestTimestampMs) {
        newestTimestampMs = ts;
      }
    }

    return {
      added: toAdd.length,
      skippedDuplicates,
      skippedInvalid: parsed.invalidCount,
      newestTimestampMs,
    };
  }

  let existingIds = new Set<string>();
  let existingSigs = new Set<string>();
  try {
    const snap = await getDocs(
      query(collection(db, OBSERVATIONS_COLLECTION), where('ownerId', '==', ownerId)),
    );
    existingIds = new Set(snap.docs.map((d) => d.id));
    existingSigs = new Set(
      snap.docs.map((d) => {
        const data = d.data();
        return entrySignature({
          timestamp: ensureIsoTimestamp(data.timestamp),
          base_mood: String(data.base_mood),
          valence_offset: Number(data.valence_offset ?? 0),
          energy_offset: Number(data.energy_offset ?? 0),
        });
      }),
    );
  } catch (err) {
    handleFirestoreError(err, OperationType.LIST, OBSERVATIONS_COLLECTION);
  }

  const toAdd: Array<{ entry: ObservationEntry; docId: string }> = [];
  let skippedDuplicates = 0;
  for (const entry of parsed.entries) {
    const sig = entrySignature(entry);
    if (existingIds.has(entry.id) || existingSigs.has(sig)) {
      skippedDuplicates++;
      continue;
    }
    const preferredDocId = cloudDocIdForLocalEntry(ownerId, entry.id);
    const docId = existingIds.has(preferredDocId)
      ? doc(collection(db, OBSERVATIONS_COLLECTION)).id
      : preferredDocId;
    existingIds.add(entry.id);
    existingIds.add(docId);
    existingSigs.add(sig);
    toAdd.push({ entry, docId });
  }

  for (let i = 0; i < toAdd.length; i += 400) {
    const slice = toAdd.slice(i, i + 400);
    const batch = writeBatch(db);
    const uploadedIds: string[] = [];
    for (const { entry, docId } of slice) {
      const ref = doc(db, OBSERVATIONS_COLLECTION, docId);
      batch.set(ref, buildValidatedFirestoreRecord(ownerId, entry));
      uploadedIds.push(entry.id, docId);
    }
    try {
      await batch.commit();
    } catch (err) {
      handleFirestoreError(err, OperationType.WRITE, OBSERVATIONS_COLLECTION);
    }
    addToSyncedLedger(ownerId, uploadedIds);
  }

  let newestTimestampMs: number | undefined;
  for (const { entry } of toAdd) {
    const ts = new Date(entry.timestamp).getTime();
    if (newestTimestampMs === undefined || ts > newestTimestampMs) {
      newestTimestampMs = ts;
    }
  }

  return {
    added: toAdd.length,
    skippedDuplicates,
    skippedInvalid: parsed.invalidCount,
    newestTimestampMs,
  };
}

export function formatImportSummary(result: ImportResult): string {
  if (result.error) return result.error;
  if (result.added === 0) {
    if (result.skippedDuplicates === 1) return 'That entry was already saved.';
    if (result.skippedDuplicates > 1) {
      return `All ${result.skippedDuplicates} entries were already saved.`;
    }
    return 'No entries found in that file.';
  }
  const base = `Imported ${result.added} ${result.added === 1 ? 'entry' : 'entries'}`;
  const notes: string[] = [];
  if (result.skippedDuplicates > 0) {
    notes.push(`${result.skippedDuplicates} already saved`);
  }
  if (result.skippedInvalid > 0) {
    notes.push(`${result.skippedInvalid} skipped`);
  }
  return notes.length > 0 ? `${base} (${notes.join(', ')}).` : `${base}.`;
}

/**
 * Seeds a gentle sample week either into browser storage (when local)
 * or into Firestore (when Cloud Sync is active).
 */
export async function seedSampleWeek(ownerId: string | null): Promise<void> {
  const now = Date.now();
  const hour = 3600 * 1000;
  const day = 24 * hour;

  const samples: Array<{
    agoMs: number;
    base: BaseMood;
    vo: number;
    eo: number;
    whisper?: string;
  }> = [
    { agoMs: 6 * day + 4 * hour, base: 'fine', vo: 0, eo: 0, whisper: 'Quiet coffee before anyone woke up' },
    { agoMs: 5 * day + 8 * hour, base: 'happy', vo: -1, eo: -2, whisper: 'Long walk by the trees' },
    { agoMs: 4 * day + 2 * hour, base: 'fine', vo: -2, eo: 2, whisper: 'Back-to-back afternoon calls' },
    { agoMs: 3 * day + 9 * hour, base: 'sad', vo: 1, eo: -2, whisper: 'Rain all afternoon, low battery' },
    { agoMs: 3 * day + 1 * hour, base: 'sad', vo: 3, eo: 0, whisper: 'Cooked soup and felt things soften' },
    { agoMs: 2 * day + 6 * hour, base: 'fine', vo: 1, eo: 0 },
    { agoMs: 1 * day + 11 * hour, base: 'happy', vo: 1, eo: 2, whisper: 'Good rhythm on a new sketch' },
    { agoMs: 1 * day + 2 * hour, base: 'fine', vo: 0, eo: -1, whisper: 'Settled evening' },
    { agoMs: 7 * hour, base: 'fine', vo: 2, eo: 0 },
  ];

  if (!ownerId) {
    const created: ObservationEntry[] = samples.map((s) => {
      const coord = apply_weather_offset(s.base, s.vo, s.eo);
      const naming = name_the_weather(
        coord.base_mood,
        coord.valence_offset,
        coord.energy_offset,
      );
      return {
        id: safeId(),
        schema_version: 2,
        timestamp: new Date(now - s.agoMs).toISOString(),
        base_mood: coord.base_mood,
        valence_offset: coord.valence_offset,
        valence_score: coord.valence_score,
        energy_offset: coord.energy_offset,
        descriptor: naming.descriptor.slice(0, DESCRIPTOR_MAX_CHARS),
        nuance: naming.nuance.slice(0, NUANCE_MAX_CHARS),
        ...(s.whisper ? { whisper: s.whisper.slice(0, WHISPER_MAX_CHARS) } : {}),
      };
    });

    const merged = [...read_local_history(), ...created].sort(
      (a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime(),
    );
    writeRawLocalStorage(merged);
    return;
  }

  const batch = writeBatch(db);
  for (const s of samples) {
    const coord = apply_weather_offset(s.base, s.vo, s.eo);
    const naming = name_the_weather(coord.base_mood, coord.valence_offset, coord.energy_offset);
    const ref = doc(collection(db, OBSERVATIONS_COLLECTION));
    const draft: ObservationEntry = {
      id: ref.id,
      schema_version: 2,
      timestamp: new Date(now - s.agoMs).toISOString(),
      base_mood: coord.base_mood,
      valence_offset: coord.valence_offset,
      valence_score: coord.valence_score,
      energy_offset: coord.energy_offset,
      descriptor: naming.descriptor.slice(0, DESCRIPTOR_MAX_CHARS),
      nuance: naming.nuance.slice(0, NUANCE_MAX_CHARS),
      ...(s.whisper ? { whisper: s.whisper.slice(0, WHISPER_MAX_CHARS) } : {}),
    };
    batch.set(ref, buildValidatedFirestoreRecord(ownerId, draft));
  }

  try {
    await batch.commit();
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, OBSERVATIONS_COLLECTION);
  }
}
