import { useEffect, useState, useRef } from 'react';
import { useDialogFocus } from '../lib/use-dialog-focus';
import type { User } from 'firebase/auth';
import type { ObservationEntry, PondTheme } from '../lib/weather';
import type { ThemePreference } from '../lib/theme';
import { AppearancePicker } from './ThemeControls';
import { export_memory, formatImportSummary, type ImportResult } from '../lib/memory';

export type TrustTab = 'data' | 'privacy' | 'terms';

interface PrivacyAndDataModalProps {
  theme: PondTheme;
  themePreference: ThemePreference;
  onSelectTheme: (preference: ThemePreference) => void;
  open: boolean;
  initialTab?: TrustTab;
  user: User | null;
  authLoading: boolean;
  entries: ObservationEntry[];
  onClose: () => void;
  onSignIn: () => Promise<void>;
  onSignOutKeepLocal: () => Promise<void>;
  onSignOutClearLocal: () => Promise<void>;
  onDeleteAllData: () => Promise<void>;
  onImportFile: (file: File) => Promise<ImportResult>;
  externalBrowserUrl?: string | null;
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
 * Accessible dialog for Cloud Sync controls, data export/deletion,
 * plain-language Privacy Policy, Terms of Use, and contact links.
 */
export function PrivacyAndDataModal({
  theme,
  themePreference,
  onSelectTheme,
  open,
  initialTab = 'data',
  user,
  authLoading,
  entries,
  onClose,
  onSignIn,
  onSignOutKeepLocal,
  onSignOutClearLocal,
  onDeleteAllData,
  onImportFile,
  externalBrowserUrl = null,
}: PrivacyAndDataModalProps) {
  const dialogRef = useRef<HTMLDivElement | null>(null);
  const importInputRef = useRef<HTMLInputElement | null>(null);
  useDialogFocus(dialogRef, open);

  const [tab, setTab] = useState<TrustTab>(initialTab);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [busy, setBusy] = useState(false);
  const [actionDoneMsg, setActionDoneMsg] = useState<string | null>(null);

  useEffect(() => {
    if (open) {
      setTab(initialTab);
      setConfirmDelete(false);
      setActionDoneMsg(null);
    }
  }, [open, initialTab]);

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;

  const handleExport = (format: 'json' | 'csv') => {
    const artifact = export_memory(entries, format);
    downloadArtifact(artifact.filename, artifact.mime_type, artifact.payload);
    setActionDoneMsg(`Downloaded ${artifact.filename}`);
  };

  const handleImportChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file || busy) return;
    setBusy(true);
    try {
      const result = await onImportFile(file);
      setActionDoneMsg(formatImportSummary(result));
    } finally {
      setBusy(false);
    }
  };

  const handleConfirmedDelete = async () => {
    if (busy) return;
    setBusy(true);
    try {
      await onDeleteAllData();
      setConfirmDelete(false);
      setActionDoneMsg(
        user
          ? 'Deleted all entries from your synced account and this browser.'
          : 'Cleared all entries from this browser.',
      );
    } finally {
      setBusy(false);
    }
  };

  const TABS: Array<{ id: TrustTab; label: string }> = [
    { id: 'data', label: 'Data & Sync' },
    { id: 'privacy', label: 'Privacy Policy' },
    { id: 'terms', label: 'Terms & Contact' },
  ];

  return (
    <div
      ref={dialogRef}
      tabIndex={-1}
      role="dialog"
      aria-modal="true"
      aria-labelledby="trust-modal-title"
      className="focus:outline-none fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4"
    >
      <button
        type="button"
        aria-label="Close dialog"
        tabIndex={-1}
        onClick={onClose}
        className="absolute inset-0 bg-scrim/60 cursor-default"
      />

      <section className="pond-glass-deep animate-sheet-rise relative z-10 w-full max-w-xl rounded-t-[28px] sm:rounded-[26px] sm:border sm:border-tint/15 max-h-[88vh] flex flex-col overflow-hidden">
        {/* Header */}
        <div className="px-6 pt-5 pb-3 border-b border-tint/12 flex flex-col gap-3">
          <div className="flex items-center justify-between gap-4">
            <h2
              id="trust-modal-title"
              className="font-serif-pond text-2xl font-normal text-ink tracking-tight"
            >
              Privacy, Terms &amp; Your Data
            </h2>
            <button
              id="close-trust-modal"
              type="button"
              onClick={onClose}
              className="min-h-[38px] px-3.5 py-1.5 rounded-full text-xs font-medium text-ink/90 hover:text-ink-strong bg-tint/10 hover:bg-tint/18 border border-tint/18 transition-colors"
            >
              Close
            </button>
          </div>

          {/* Section Tabs */}
          <div role="tablist" aria-label="Privacy and data sections" className="flex items-center gap-1.5 flex-wrap">
            {TABS.map((t) => {
              const active = tab === t.id;
              return (
                <button
                  key={t.id}
                  id={`trust-tab-${t.id}`}
                  role="tab"
                  aria-selected={active}
                  type="button"
                  onClick={() => {
                    setTab(t.id);
                    setConfirmDelete(false);
                  }}
                  className={`min-h-[36px] px-3.5 py-1.5 rounded-full text-xs font-medium transition-colors ${
                    active
                      ? 'bg-tint/20 text-ink-strong border border-tint/30'
                      : 'text-ink-soft/75 hover:text-ink-strong border border-transparent hover:bg-tint/[0.07]'
                  }`}
                >
                  {t.label}
                </button>
              );
            })}
          </div>
        </div>

        {/* Body */}
        <div className="pond-scroll flex-1 overflow-y-auto px-6 py-5 space-y-5 text-sm text-ink/88 leading-relaxed">
          {actionDoneMsg && (
            <div
              role="status"
              className="rounded-xl border border-link/25 bg-tint/10 px-4 py-2.5 text-xs text-ink flex items-center justify-between gap-3"
            >
              <span>{actionDoneMsg}</span>
              <button
                type="button"
                onClick={() => setActionDoneMsg(null)}
                className="min-h-[32px] px-2 text-ink-soft/80 hover:text-ink-strong"
              >
                Dismiss
              </button>
            </div>
          )}

          {tab === 'data' && (
            <div className="space-y-5">
              <AppearancePicker
                preference={themePreference}
                theme={theme}
                onSelect={onSelectTheme}
              />

              {/* Storage & Optional Cloud Sync Card */}
              <div className="rounded-2xl border border-tint/14 bg-tint/[0.045] p-4 space-y-3">
                <div className="flex items-start justify-between gap-3">
                  <div>
                    <h3 className="text-sm font-semibold text-ink">
                      {user ? 'Cloud Sync is active' : 'Saved locally in this browser'}
                    </h3>
                    <p className="text-xs text-ink-soft/75 mt-1 leading-relaxed">
                      {user
                        ? `Signed in as ${user.email || 'your Google account'}. New entries sync across your devices and keep a local copy in this browser.`
                        : 'Pond Weather works completely without an account. Entries live in this browser unless you choose to sync across devices.'}
                    </p>
                  </div>
                </div>

                {!user ? (
                  <div className="pt-1 flex flex-wrap items-center gap-3">
                    <button
                      id="enable-cloud-sync-btn"
                      type="button"
                      disabled={authLoading}
                      onClick={() => void onSignIn()}
                      className="min-h-[40px] px-4 py-2 rounded-full text-xs font-medium text-well bg-tint hover:bg-ink-strong transition-colors disabled:opacity-50"
                    >
                      Sign in with Google to sync
                    </button>
                    {externalBrowserUrl && (
                      <a
                        href={externalBrowserUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="min-h-[38px] inline-flex items-center text-xs text-link underline underline-offset-4 hover:text-ink-strong"
                      >
                        Open in full browser tab
                      </a>
                    )}
                  </div>
                ) : (
                  <div className="pt-1 flex flex-wrap items-center gap-2.5">
                    <button
                      type="button"
                      onClick={() => void onSignOutKeepLocal()}
                      className="min-h-[38px] px-3.5 py-1.5 rounded-full text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/20 transition-colors"
                    >
                      Sign out (keep browser copy)
                    </button>
                    <button
                      type="button"
                      onClick={() => void onSignOutClearLocal()}
                      className="min-h-[38px] px-3.5 py-1.5 rounded-full text-xs text-ink-soft/80 hover:text-ink-strong bg-well/40 hover:bg-well/65 border border-tint/14 transition-colors"
                    >
                      Sign out &amp; clear this browser
                    </button>
                  </div>
                )}
              </div>

              {/* Export & Import Card */}
              <div className="rounded-2xl border border-tint/14 bg-tint/[0.045] p-4 space-y-3">
                <div>
                  <h3 className="text-sm font-semibold text-ink">
                    Export &amp; import{entries.length > 0 ? ` (${entries.length})` : ''}
                  </h3>
                  <p className="text-xs text-ink-soft/75 mt-1">
                    Download a copy of your entries or import a JSON or CSV backup. Duplicates are
                    skipped automatically.
                  </p>
                </div>
                <input
                  ref={importInputRef}
                  id="modal-import-input"
                  type="file"
                  accept=".json,.csv,application/json,text/csv,text/plain"
                  onChange={(e) => void handleImportChange(e)}
                  className="hidden"
                />
                <div className="flex flex-wrap items-center gap-2.5">
                  <button
                    id="modal-export-json"
                    type="button"
                    onClick={() => handleExport('json')}
                    className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/20 transition-colors"
                  >
                    Download JSON
                  </button>
                  <button
                    id="modal-export-csv"
                    type="button"
                    onClick={() => handleExport('csv')}
                    className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/20 transition-colors"
                  >
                    Download CSV
                  </button>
                  <button
                    id="modal-import-btn"
                    type="button"
                    disabled={busy}
                    onClick={() => importInputRef.current?.click()}
                    className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/20 transition-colors disabled:opacity-50"
                  >
                    {busy ? 'Importing…' : 'Import JSON / CSV'}
                  </button>
                </div>
              </div>

              {/* Delete Card */}
              <div className="rounded-2xl border border-danger-line/18 bg-danger-well/20 p-4 space-y-3">
                <div>
                  <h3 className="text-sm font-semibold text-ink">
                    Delete your data
                  </h3>
                  <p className="text-xs text-ink-soft/75 mt-1">
                    {user
                      ? 'Permanently delete all synced entries from your account as well as the local copy stored in this browser.'
                      : 'Permanently clear all entries stored locally in this browser.'}
                  </p>
                </div>

                {!confirmDelete ? (
                  <button
                    id="delete-all-trigger"
                    type="button"
                    onClick={() => setConfirmDelete(true)}
                    className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-danger-ink bg-rose-500/20 hover:bg-rose-500/30 border border-danger-line/28 transition-colors"
                  >
                    {user ? 'Delete all cloud & browser entries…' : 'Clear all browser entries…'}
                  </button>
                ) : (
                  <div className="flex flex-wrap items-center gap-2.5 pt-1">
                    <button
                      id="confirm-delete-all"
                      type="button"
                      disabled={busy}
                      onClick={() => void handleConfirmedDelete()}
                      className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-semibold text-white bg-rose-600 hover:bg-rose-500 transition-colors disabled:opacity-50"
                    >
                      {busy ? 'Deleting…' : 'Yes, permanently delete'}
                    </button>
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => setConfirmDelete(false)}
                      className="min-h-[38px] px-3.5 py-1.5 rounded-full text-xs text-ink-soft/80 hover:text-ink-strong border border-tint/20 transition-colors"
                    >
                      Cancel
                    </button>
                  </div>
                )}
              </div>
            </div>
          )}

          {tab === 'privacy' && (
            <div className="space-y-4 text-xs sm:text-sm text-ink-soft/85">
              <p className="text-xs text-ink-soft/65">Last updated: December 22, 2026</p>

              <div className="space-y-1.5">
                <h3 className="text-sm font-semibold text-ink">
                  1. Local-first by default
                </h3>
                <p>
                  You can use Pond Weather without creating an account. By default, your mood
                  selections, mood/energy adjustments, timestamps, and optional short notes are
                  saved only in your browser&apos;s <code className="text-link">localStorage</code>{' '}
                  on your device. Nothing is sent over the network unless you turn on Cloud Sync.
                </p>
              </div>

              <div className="space-y-1.5">
                <h3 className="text-sm font-semibold text-ink">
                  2. Optional Cloud Sync
                </h3>
                <p>
                  If you choose to sign in with Google, your basic account identifier (user ID,
                  display name, and email for your session badge) is used solely to sync your
                  entries across your devices. Synced entries are stored over encrypted HTTPS in
                  a private database collection where security rules restrict read, write, and
                  delete access strictly to your own authenticated user ID.
                </p>
              </div>

              <div className="space-y-1.5">
                <h3 className="text-sm font-semibold text-ink">
                  3. No ads, analytics trackers, or data sales
                </h3>
                <p>
                  Pond Weather does not run ad networks, third-party analytics pixels, or behavioral
                  profiling scripts. Your mood entries and notes are never sold, shared with
                  advertisers, or used to train external models.
                </p>
              </div>

              <div className="space-y-1.5">
                <h3 className="text-sm font-semibold text-ink">
                  4. Export &amp; deletion rights
                </h3>
                <p>
                  You can download all of your entries in portable JSON or CSV format or
                  permanently delete your browser and cloud entries at any time from the{' '}
                  <button
                    type="button"
                    onClick={() => setTab('data')}
                    className="text-link underline underline-offset-4 hover:text-ink-strong font-medium"
                  >
                    Data &amp; Sync
                  </button>{' '}
                  tab.
                </p>
              </div>
            </div>
          )}

          {tab === 'terms' && (
            <div className="space-y-4 text-xs sm:text-sm text-ink-soft/85">
              <div className="space-y-1.5">
                <h3 className="text-sm font-semibold text-ink">
                  Personal reflection, not medical care
                </h3>
                <p>
                  Pond Weather is a personal self-reflection journal designed for noticing everyday
                  moods without judgment, scores, or streaks. It is not a medical device,
                  clinical diagnostic tool, or substitute for professional mental health care.
                </p>
                <p className="rounded-xl border border-tint/14 bg-tint/[0.05] px-3.5 py-2.5 text-xs text-ink-soft/85">
                  If you are going through a crisis or need immediate support, call or text{' '}
                  <strong className="text-ink-strong">988</strong> in the US &amp; Canada (Suicide
                  &amp; Crisis Lifeline), or reach local emergency services in your area.
                </p>
              </div>

              <div className="space-y-1.5">
                <h3 className="text-sm font-semibold text-ink">
                  Your content &amp; warranty
                </h3>
                <p>
                  You retain full ownership of every entry and note you record. Pond Weather is
                  provided &ldquo;as is&rdquo; without warranties of uninterrupted availability—we
                  recommend exporting periodic JSON or CSV backups of entries you want to keep
                  long-term.
                </p>
              </div>

              <div className="space-y-2">
                <h3 className="text-sm font-semibold text-ink">
                  Source code &amp; contact
                </h3>
                <p>
                  Questions, privacy requests, or bug reports can be submitted directly through
                  the project repository:
                </p>
                <div className="flex flex-wrap items-center gap-3 pt-1">
                  <a
                    href="https://github.com/schulzad/moodflow"
                    target="_blank"
                    rel="noopener noreferrer"
                    className="min-h-[38px] px-3.5 py-1.5 rounded-full inline-flex items-center text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/20 transition-colors"
                  >
                    Source on GitHub
                  </a>
                  <a
                    href="https://github.com/schulzad/moodflow/issues"
                    target="_blank"
                    rel="noopener noreferrer"
                    className="min-h-[38px] px-3.5 py-1.5 rounded-full inline-flex items-center text-xs font-medium text-ink bg-tint/12 hover:bg-tint/20 border border-tint/20 transition-colors"
                  >
                    Contact &amp; Support
                  </a>
                </div>
              </div>
            </div>
          )}
        </div>
      </section>
    </div>
  );
}
