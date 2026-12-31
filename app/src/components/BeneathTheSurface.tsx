import { useMemo, useRef, useState, useEffect } from 'react';
import type { User } from 'firebase/auth';
import {
  type ObservationEntry,
  derive_pond_surface,
  type PondTheme,
  getEnergyLabel,
  MOOD_LABELS,
} from '../lib/weather';
import {
  WHISPER_MAX_CHARS,
  export_memory,
  formatImportSummary,
  summarize_tide,
  type ImportResult,
} from '../lib/memory';
import { useDialogFocus } from '../lib/use-dialog-focus';
import type { TrustTab } from './PrivacyAndDataModal';

interface BeneathTheSurfaceProps {
  theme: PondTheme;
  open: boolean;
  user: User | null;
  authLoading: boolean;
  entries: ObservationEntry[];
  windowDays: number | null;
  onWindowChange: (days: number | null) => void;
  onClose: () => void;
  onSignIn: () => Promise<void>;
  onOpenTrustModal: (tab: TrustTab) => void;
  onAttachWhisper: (entryId: string, whisper: string) => Promise<void>;
  onRemoveEntry: (entryId: string) => Promise<void>;
  onSeedSample: () => Promise<void>;
  onImportFile: (file: File) => Promise<ImportResult>;
  seeding?: boolean;
  externalBrowserUrl?: string | null;
}

const WINDOWS: Array<{ label: string; days: number | null }> = [
  { label: '7 days', days: 7 },
  { label: '14 days', days: 14 },
  { label: '30 days', days: 30 },
  { label: 'All', days: null },
];

function formatMoment(iso: string): string {
  const d = new Date(iso);
  return d.toLocaleString(undefined, {
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
  });
}

function formatDayRange(firstIso: string, lastIso: string): string[] {
  const first = new Date(firstIso);
  const last = new Date(lastIso);
  const options: Intl.DateTimeFormatOptions = { month: 'short', day: 'numeric' };
  if (first.getFullYear() !== last.getFullYear()) options.year = 'numeric';
  const labels = [first, last].map((d) => d.toLocaleDateString(undefined, options));
  return first.toDateString() === last.toDateString() ? [labels[0]] : labels;
}

function downloadArtifact(filename: string, mime_type: string, payload: string) {
  const blob = new Blob([payload], { type: mime_type });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/**
 * Mood history & reflection drawer — works immediately with local browser entries
 * as well as optional Google Cloud Sync, with clear copy and >= 36px touch targets.
 */
export function BeneathTheSurface({
  theme,
  open,
  user,
  authLoading,
  entries,
  windowDays,
  onWindowChange,
  onClose,
  onSignIn,
  onOpenTrustModal,
  onAttachWhisper,
  onRemoveEntry,
  onSeedSample,
  onImportFile,
  seeding = false,
  externalBrowserUrl = null,
}: BeneathTheSurfaceProps) {
  const dialogRef = useRef<HTMLDivElement | null>(null);
  const importInputRef = useRef<HTMLInputElement | null>(null);
  useDialogFocus(dialogRef, open);

  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draftsById, setDraftsById] = useState<Record<string, string>>({});
  const [savedToastId, setSavedToastId] = useState<string | null>(null);
  const [busyAction, setBusyAction] = useState(false);
  const [importStatus, setImportStatus] = useState<string | null>(null);

  const summary = useMemo(() => summarize_tide(entries), [entries]);

  const effectiveSelectedId = useMemo(() => {
    if (entries.length === 0) return null;
    if (selectedId && entries.some((e) => e.id === selectedId)) return selectedId;
    return entries[entries.length - 1].id;
  }, [entries, selectedId]);

  const selectedEntry = useMemo(
    () => entries.find((e) => e.id === effectiveSelectedId) ?? null,
    [entries, effectiveSelectedId],
  );

  const draftWhisper = selectedEntry
    ? (draftsById[selectedEntry.id] ?? selectedEntry.whisper ?? '')
    : '';
  const whisperSavedToast = selectedEntry !== null && savedToastId === selectedEntry.id;

  useEffect(() => {
    if (!open) return;
    setImportStatus(null);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  const tidePoints = useMemo(() => {
    if (entries.length === 0) return [];
    const svgWidth = 640;
    const padX = 28;
    const midY = 74;
    const spanX = svgWidth - padX * 2;

    const times = entries.map((e) => new Date(e.timestamp).getTime());
    const minT = times[0];
    const maxT = times[times.length - 1];
    const rangeT = maxT - minT;

    return entries.map((entry, idx) => {
      let x: number;
      if (entries.length === 1) {
        x = svgWidth / 2;
      } else if (rangeT < 60_000) {
        x = padX + (idx / (entries.length - 1)) * spanX;
      } else {
        const timeRatio = (times[idx] - minT) / rangeT;
        const idxRatio = idx / (entries.length - 1);
        x = padX + (timeRatio * 0.72 + idxRatio * 0.28) * spanX;
      }

      const y = midY - entry.energy_offset * 12;
      const surface = derive_pond_surface(entry.valence_score, entry.energy_offset, theme);

      return { entry, x, y, surface };
    });
  }, [entries, theme]);

  const smoothPath = useMemo(() => {
    if (tidePoints.length === 0) return '';
    if (tidePoints.length === 1) {
      const p = tidePoints[0];
      return `M 20 ${p.y} L 620 ${p.y}`;
    }
    let d = `M ${tidePoints[0].x.toFixed(1)} ${tidePoints[0].y.toFixed(1)}`;
    for (let i = 0; i < tidePoints.length - 1; i++) {
      const p0 = tidePoints[i];
      const p1 = tidePoints[i + 1];
      const cx = (p0.x + p1.x) / 2;
      d += ` C ${cx.toFixed(1)} ${p0.y.toFixed(1)}, ${cx.toFixed(1)} ${p1.y.toFixed(1)}, ${p1.x.toFixed(1)} ${p1.y.toFixed(1)}`;
    }
    return d;
  }, [tidePoints]);

  const areaPath = useMemo(() => {
    if (!smoothPath || tidePoints.length === 0) return '';
    const first = tidePoints[0];
    const last = tidePoints[tidePoints.length - 1];
    if (tidePoints.length === 1) {
      return `${smoothPath} L 620 132 L 20 132 Z`;
    }
    return `${smoothPath} L ${last.x.toFixed(1)} 132 L ${first.x.toFixed(1)} 132 Z`;
  }, [smoothPath, tidePoints]);

  if (!open) return null;

  const dayLabels =
    entries.length > 0
      ? formatDayRange(entries[0].timestamp, entries[entries.length - 1].timestamp)
      : [];

  const handleSaveWhisper = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedEntry || busyAction) return;
    setBusyAction(true);
    try {
      await onAttachWhisper(selectedEntry.id, draftWhisper);
      setDraftsById((prev) => {
        const copy = { ...prev };
        delete copy[selectedEntry.id];
        return copy;
      });
      setSavedToastId(selectedEntry.id);
      setTimeout(
        () => setSavedToastId((curr) => (curr === selectedEntry.id ? null : curr)),
        1800,
      );
    } finally {
      setBusyAction(false);
    }
  };

  const handleRemove = async (id: string) => {
    if (busyAction) return;
    setBusyAction(true);
    try {
      await onRemoveEntry(id);
    } finally {
      setBusyAction(false);
    }
  };

  const handleExport = (format: 'json' | 'csv') => {
    const artifact = export_memory(entries, format);
    downloadArtifact(artifact.filename, artifact.mime_type, artifact.payload);
  };

  const handleImportChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file || busyAction) return;
    setBusyAction(true);
    try {
      const result = await onImportFile(file);
      setImportStatus(formatImportSummary(result));
    } finally {
      setBusyAction(false);
    }
  };

  const reversedEntries = [...entries].reverse();

  return (
    <div
      ref={dialogRef}
      tabIndex={-1}
      role="dialog"
      aria-modal="true"
      aria-label="Mood history"
      className="focus:outline-none fixed inset-0 z-40 flex flex-col justify-end"
    >
      <button
        type="button"
        aria-label="Close mood history"
        tabIndex={-1}
        onClick={onClose}
        className="absolute inset-0 bg-scrim/50 cursor-default"
      />

      <section className="pond-glass-deep animate-sheet-rise relative z-10 w-full max-w-2xl mx-auto rounded-t-[28px] max-h-[88vh] flex flex-col overflow-hidden">
        <div className="px-6 pt-4 pb-4 border-b border-tint/12 flex flex-col gap-3">
          <div className="w-10 h-1 rounded-full bg-tint/25 mx-auto" />
          <div className="flex items-center justify-between gap-4">
            <div>
              <h2 className="font-serif-pond text-2xl font-normal text-ink tracking-tight">
                Mood history
              </h2>
              <p className="text-xs text-ink-soft/75 mt-0.5">
                {entries.length === 0
                  ? 'No entries logged yet'
                  : `${entries.length} ${entries.length === 1 ? 'entry' : 'entries'} logged`}
                {' · '}
                {user ? 'Synced across devices' : 'Saved in this browser'}
              </p>
            </div>

            <button
              id="close-reflection"
              type="button"
              onClick={onClose}
              className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-ink/90 hover:text-ink-strong bg-tint/10 hover:bg-tint/18 border border-tint/16 transition-colors"
            >
              Done
            </button>
          </div>

          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-1.5 flex-wrap">
              {WINDOWS.map((w) => {
                const active = windowDays === w.days;
                return (
                  <button
                    key={w.label}
                    type="button"
                    onClick={() => onWindowChange(w.days)}
                    className={`min-h-[36px] px-3.5 py-1.5 rounded-full text-xs font-medium transition-colors ${
                      active
                        ? 'bg-tint/20 text-ink-strong border border-tint/30'
                        : 'text-ink-soft/75 hover:text-ink-strong border border-transparent hover:bg-tint/[0.06]'
                    }`}
                  >
                    {w.label}
                  </button>
                );
              })}
            </div>
          </div>
        </div>

        <div className="pond-scroll flex-1 overflow-y-auto px-6 py-5 space-y-6">
          {/* Calm Optional Cloud Sync Banner when in Browser-Only mode */}
          {!user && (
            <div className="rounded-2xl border border-tint/14 bg-tint/[0.045] px-4 py-3.5 flex flex-wrap items-center justify-between gap-3">
              <div className="min-w-0 flex-1">
                <p className="text-xs font-medium text-ink">
                  Saved locally in this browser
                </p>
                <p className="text-xs text-ink-soft/75 mt-0.5">
                  Optional: sign in with Google anytime to back up and sync across devices.
                </p>
              </div>
              <div className="flex items-center gap-2 shrink-0">
                <button
                  id="reflection-signin-btn"
                  type="button"
                  disabled={authLoading}
                  onClick={() => void onSignIn()}
                  className="min-h-[38px] px-3.5 py-1.5 rounded-full text-xs font-medium text-ink bg-tint/14 hover:bg-tint/22 border border-tint/24 transition-colors disabled:opacity-50"
                >
                  Sync with Google
                </button>
                {externalBrowserUrl && (
                  <a
                    href={externalBrowserUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="min-h-[38px] inline-flex items-center text-xs text-link underline underline-offset-4 hover:text-ink-strong"
                  >
                    Open tab
                  </a>
                )}
              </div>
            </div>
          )}

          {importStatus && (
            <div
              role="status"
              className="rounded-xl border border-link/25 bg-tint/10 px-4 py-2.5 text-xs text-ink flex items-center justify-between gap-3"
            >
              <span>{importStatus}</span>
              <button
                type="button"
                onClick={() => setImportStatus(null)}
                className="min-h-[32px] px-2 text-ink-soft/80 hover:text-ink-strong"
              >
                Dismiss
              </button>
            </div>
          )}

          {/* Observational Summary */}
          <div className="space-y-1.5">
            <p className="font-serif-pond text-xl sm:text-[22px] leading-snug text-ink">
              {summary.headline}
            </p>
            {entries.length > 0 && (
              <p className="text-xs text-ink-soft/75">
                Most common mood:{' '}
                <span className="text-ink font-medium">{summary.dominant_weather}</span>
              </p>
            )}
          </div>

          {entries.length === 0 ? (
            <div className="rounded-2xl border border-tint/12 bg-tint/[0.035] px-5 py-8 text-center space-y-4">
              <p className="text-sm text-ink-soft/80 max-w-sm mx-auto leading-relaxed">
                Tap {MOOD_LABELS.sad}, {MOOD_LABELS.fine}, or {MOOD_LABELS.happy} on the main
                screen to log a moment—no account needed, and no streaks or grades.
              </p>
              <input
                ref={importInputRef}
                id="empty-import-input"
                type="file"
                accept=".json,.csv,application/json,text/csv,text/plain"
                onChange={(e) => void handleImportChange(e)}
                className="hidden"
              />
              <div className="flex flex-wrap items-center justify-center gap-2.5">
                <button
                  id="seed-sample-week"
                  type="button"
                  disabled={seeding || busyAction}
                  onClick={() => void onSeedSample()}
                  className="min-h-[40px] px-4 py-2 rounded-full text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/22 transition-colors disabled:opacity-50"
                >
                  {seeding ? 'Adding sample week…' : 'Preview with a sample week'}
                </button>
                <button
                  id="empty-import-btn"
                  type="button"
                  disabled={seeding || busyAction}
                  onClick={() => importInputRef.current?.click()}
                  className="min-h-[40px] px-4 py-2 rounded-full text-xs font-medium text-ink-soft/85 hover:text-ink-strong bg-tint/[0.06] hover:bg-tint/15 border border-tint/18 transition-colors disabled:opacity-50"
                >
                  {busyAction ? 'Importing…' : 'Import a backup'}
                </button>
              </div>
            </div>
          ) : (
            <>
              {/* Mood & Energy Timeline */}
              <div className="rounded-2xl border border-tint/12 bg-well/40 px-3 pt-4 pb-3 space-y-2">
                <div
                  className={`flex items-center gap-2 px-2 text-xs text-ink-soft/70 ${
                    dayLabels.length === 1 ? 'justify-center' : 'justify-between'
                  }`}
                >
                  {dayLabels.map((label) => (
                    <span key={label}>{label}</span>
                  ))}
                </div>

                <svg
                  viewBox="0 0 640 144"
                  className="w-full h-36 overflow-visible"
                  role="img"
                  aria-label="Mood and energy timeline of logged entries"
                >
                  <defs>
                    <linearGradient id="tide-stroke-grad" x1="0%" y1="0%" x2="100%" y2="0%">
                      {tidePoints.map((pt, i) => {
                        const pct =
                          tidePoints.length === 1
                            ? 50
                            : (i / (tidePoints.length - 1)) * 100;
                        return (
                          <stop
                            key={pt.entry.id}
                            offset={`${pct.toFixed(1)}%`}
                            stopColor={pt.surface.shimmer_tone}
                          />
                        );
                      })}
                    </linearGradient>
                    <linearGradient id="tide-fill-grad" x1="0%" y1="0%" x2="0%" y2="100%">
                      <stop offset="0%" stopColor="rgb(var(--tide-fill) / 0.24)" />
                      <stop offset="100%" stopColor="rgb(var(--tide-fill) / 0)" />
                    </linearGradient>
                  </defs>

                  <line
                    x1="20"
                    y1="74"
                    x2="620"
                    y2="74"
                    stroke="rgb(var(--tint) / 0.16)"
                    strokeDasharray="3 5"
                  />

                  <path d={areaPath} fill="url(#tide-fill-grad)" />

                  <path
                    d={smoothPath}
                    fill="none"
                    stroke="url(#tide-stroke-grad)"
                    strokeWidth="2.2"
                    strokeLinecap="round"
                  />

                  {tidePoints.map((pt) => {
                    const isSelected = pt.entry.id === effectiveSelectedId;
                    const hasWhisper = Boolean(pt.entry.whisper);

                    return (
                      <g
                        key={pt.entry.id}
                        transform={`translate(${pt.x}, ${pt.y})`}
                        onClick={() => setSelectedId(pt.entry.id)}
                        className="cursor-pointer"
                      >
                        {/* Generous invisible hit circle for mobile taps */}
                        <circle r="18" fill="transparent" />
                        {isSelected && (
                          <circle
                            r="14"
                            fill="none"
                            stroke={pt.surface.shimmer_tone}
                            strokeOpacity="0.55"
                            strokeWidth="1.3"
                          />
                        )}
                        {hasWhisper && (
                          <circle
                            r="9.5"
                            fill={pt.surface.sky_tone}
                            fillOpacity="0.32"
                          />
                        )}
                        <circle
                          r={isSelected ? 6 : 4.8}
                          fill={pt.surface.shimmer_tone}
                          stroke="rgb(var(--page))"
                          strokeWidth="1.5"
                        />
                        <title>
                          {pt.entry.descriptor} — {formatMoment(pt.entry.timestamp)}
                        </title>
                      </g>
                    );
                  })}
                </svg>

                <p className="text-center text-xs text-ink-soft/70">
                  Color shows mood · height shows energy
                </p>
              </div>

              {/* Selected Entry Detail & Note Editor */}
              {selectedEntry && (
                <div className="rounded-2xl border border-tint/14 bg-tint/[0.05] p-4 space-y-3">
                  <div className="flex items-start justify-between gap-3">
                    <div className="flex items-center gap-3">
                      <span
                        className="w-3.5 h-3.5 rounded-full shrink-0 border border-ink-strong/30"
                        style={{
                          backgroundColor: derive_pond_surface(
                            selectedEntry.valence_score,
                            selectedEntry.energy_offset,
                            theme,
                          ).shimmer_tone,
                        }}
                      />
                      <div>
                        <div className="flex items-baseline gap-2 flex-wrap">
                          <span className="font-serif-pond text-lg text-ink">
                            {selectedEntry.descriptor}
                          </span>
                        </div>
                        <p className="text-xs text-ink-soft/70 mt-0.5">
                          {formatMoment(selectedEntry.timestamp)} · Energy:{' '}
                          {getEnergyLabel(selectedEntry.energy_offset)}
                        </p>
                      </div>
                    </div>

                    <button
                      type="button"
                      disabled={busyAction}
                      onClick={() => void handleRemove(selectedEntry.id)}
                      className="min-h-[36px] px-3 py-1 rounded-full text-xs text-ink-soft/75 hover:text-ink-strong hover:bg-tint/10 transition-colors disabled:opacity-50"
                    >
                      Delete
                    </button>
                  </div>

                  <form
                    onSubmit={(e) => void handleSaveWhisper(e)}
                    className="flex items-center gap-2"
                  >
                    <input
                      type="text"
                      aria-label="Note for selected mood entry"
                      value={draftWhisper}
                      maxLength={WHISPER_MAX_CHARS}
                      onChange={(e) => {
                        const val = e.target.value;
                        setDraftsById((prev) => ({
                          ...prev,
                          [selectedEntry.id]: val,
                        }));
                      }}
                      placeholder="Add a short note about this moment…"
                      className="flex-1 min-w-0 min-h-[38px] bg-well/50 border border-tint/16 rounded-xl px-3 py-2 text-xs text-ink placeholder:text-ink-soft/50 focus:outline-none focus:border-tint/40"
                    />
                    <button
                      type="submit"
                      disabled={busyAction}
                      className="min-h-[38px] px-3.5 py-2 rounded-xl text-xs font-medium text-ink bg-tint/14 hover:bg-tint/22 border border-tint/20 transition-colors shrink-0 disabled:opacity-50"
                    >
                      {whisperSavedToast ? 'Saved' : 'Save note'}
                    </button>
                  </form>
                </div>
              )}

              {/* Chronological Entries */}
              <div className="space-y-1.5">
                <h3 className="text-xs font-medium tracking-[0.12em] uppercase text-ink-soft/70 px-1">
                  Entries
                </h3>
                <ul className="divide-y divide-tint/[0.08]">
                  {reversedEntries.map((entry) => {
                    const surf = derive_pond_surface(
                      entry.valence_score,
                      entry.energy_offset,
                      theme,
                    );
                    const active = entry.id === effectiveSelectedId;
                    return (
                      <li key={entry.id}>
                        <button
                          type="button"
                          onClick={() => setSelectedId(entry.id)}
                          className={`w-full min-h-[44px] text-left px-3 py-2.5 rounded-xl flex items-center justify-between gap-3 transition-colors ${
                            active ? 'bg-tint/[0.10]' : 'hover:bg-tint/[0.05]'
                          }`}
                        >
                          <div className="flex items-center gap-3 min-w-0">
                            <span
                              className="w-2.5 h-2.5 rounded-full shrink-0"
                              style={{ backgroundColor: surf.shimmer_tone }}
                            />
                            <div className="min-w-0">
                              <div className="flex items-baseline gap-2">
                                <span className="text-sm text-ink font-medium">
                                  {entry.descriptor}
                                </span>
                                <span className="text-xs text-ink-soft/70">
                                  Energy: {getEnergyLabel(entry.energy_offset)}
                                </span>
                              </div>
                              {entry.whisper && (
                                <p className="text-xs text-ink-soft/80 truncate mt-0.5">
                                  “{entry.whisper}”
                                </p>
                              )}
                            </div>
                          </div>
                          <span className="text-xs text-ink-soft/70 shrink-0">
                            {formatMoment(entry.timestamp)}
                          </span>
                        </button>
                      </li>
                    );
                  })}
                </ul>
              </div>
            </>
          )}
        </div>

        {/* Footer with Export, Data Management, and Privacy/Terms */}
        <div className="px-6 py-3 border-t border-tint/12 flex flex-wrap items-center justify-between gap-2 text-xs text-ink-soft/75">
          <div className="flex items-center gap-1 flex-wrap">
            <button
              type="button"
              onClick={() => onOpenTrustModal('data')}
              className="min-h-[36px] px-2 hover:text-ink-strong transition-colors"
            >
              Data &amp; Sync
            </button>
            <span aria-hidden="true" className="text-ink-soft/30">
              ·
            </span>
            <button
              type="button"
              onClick={() => onOpenTrustModal('privacy')}
              className="min-h-[36px] px-2 hover:text-ink-strong transition-colors"
            >
              Privacy
            </button>
            <span aria-hidden="true" className="text-ink-soft/30">
              ·
            </span>
            <button
              type="button"
              onClick={() => onOpenTrustModal('terms')}
              className="min-h-[36px] px-2 hover:text-ink-strong transition-colors"
            >
              Terms
            </button>
          </div>

          {entries.length > 0 && (
            <div className="flex items-center gap-1">
              <button
                type="button"
                onClick={() => handleExport('json')}
                className="min-h-[36px] px-2 hover:text-ink-strong transition-colors font-medium"
              >
                Export JSON
              </button>
              <span aria-hidden="true" className="text-ink-soft/30">
                ·
              </span>
              <button
                type="button"
                onClick={() => handleExport('csv')}
                className="min-h-[36px] px-2 hover:text-ink-strong transition-colors font-medium"
              >
                Export CSV
              </button>
            </div>
          )}
        </div>
      </section>
    </div>
  );
}
