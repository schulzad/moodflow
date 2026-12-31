import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { flushSync } from 'react-dom';
import { onAuthStateChanged, type User } from 'firebase/auth';
import {
  auth,
  getStandaloneUrl,
  isEmbeddedPreview,
  signInWithGoogle,
  signOutObserver,
} from './lib/firebase';
import {
  type BaseMood,
  type ObservationEntry,
  type SettleResponse,
  apply_weather_offset,
  calculate_base_score,
  choose_settle_response,
  derive_pond_surface,
  getEnergyLabel,
  name_the_weather,
} from './lib/weather';
import {
  IMPORT_MAX_BYTES,
  WHISPER_MAX_CHARS,
  attach_whisper,
  clear_local_history,
  delete_all_entries,
  import_entries,
  persist_entry,
  read_history,
  read_local_history,
  seedSampleWeek,
  subscribe_history,
  cloudDocIdForLocalEntry,
  sync_local_entries_to_cloud,
  undo_entry,
  type ImportResult,
} from './lib/memory';
import { PondCanvas, type PondCanvasHandle } from './components/PondCanvas';
import {
  WeatherAnchors,
  type LiveRefinementState,
} from './components/WeatherAnchors';
import { ThemeCycleButton } from './components/ThemeControls';
import { usePondTheme } from './lib/theme';
import { BeneathTheSurface } from './components/BeneathTheSurface';
import { WeatherReplayOverlay } from './components/WeatherReplayOverlay';
import { type TimelineSample } from './lib/tide-timeline';
import {
  PrivacyAndDataModal,
  type TrustTab,
} from './components/PrivacyAndDataModal';

const BREATH_INHALE_MS = 4000;
const BREATH_EXHALE_MS = 4000;
const REST_RIPPLE_PACE = 0.55;

type BreathPhase = 'idle' | 'inhale' | 'exhale' | 'done';

interface SettledBanner {
  entry: ObservationEntry;
  refined: boolean;
  synced: boolean;
  response: SettleResponse;
}

interface AuthNotice {
  message: string;
  standaloneUrl?: string;
}

function formatOffsetSign(n: number): string {
  return n > 0 ? `+${n}` : `${n}`;
}

export function App() {
  const pondRef = useRef<PondCanvasHandle | null>(null);

  const [user, setUser] = useState<User | null>(null);
  const [authLoading, setAuthLoading] = useState(true);
  const [authNotice, setAuthNotice] = useState<AuthNotice | null>(null);
  const [statusError, setStatusError] = useState<string | null>(null);

  const [liveRefine, setLiveRefine] = useState<LiveRefinementState | null>(null);
  const { preference: themePreference, theme, selectTheme } = usePondTheme();
  const [hoveredMood, setHoveredMood] = useState<BaseMood | null>(null);
  const [anchorKeyFocused, setAnchorKeyFocused] = useState(false);
  const [settled, setSettled] = useState<SettledBanner | null>(null);
  const [whisperOpen, setWhisperOpen] = useState(false);
  const [whisperDraft, setWhisperDraft] = useState('');
  const [breathPhase, setBreathPhase] = useState<BreathPhase>('idle');
  const [reflectionOpen, setReflectionOpen] = useState(false);
  const [replayOpen, setReplayOpen] = useState(false);
  const [replayInitialEntryId, setReplayInitialEntryId] = useState<string | null>(null);
  const [replaySample, setReplaySample] = useState<TimelineSample | null>(null);
  const [trustModalOpen, setTrustModalOpen] = useState(false);
  const [trustModalTab, setTrustModalTab] = useState<TrustTab>('data');
  const [windowDays, setWindowDays] = useState<number | null>(14);
  const [allEntries, setAllEntries] = useState<ObservationEntry[]>(() =>
    read_local_history(),
  );
  const [seeding, setSeeding] = useState(false);

  const breathTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const localSyncRef = useRef<Promise<unknown>>(Promise.resolve());
  const settleStripRef = useRef<HTMLDivElement | null>(null);

  const refreshLocal = useCallback(() => {
    if (!auth.currentUser) {
      setAllEntries(read_local_history());
    }
  }, []);

  // Browser-first by default; when signed in, upload unsynced local entries and stream Firestore
  useEffect(() => {
    let unsubHistory: (() => void) | null = null;
    let cancelled = false;

    const unsubAuth = onAuthStateChanged(auth, (currentUser) => {
      unsubHistory?.();
      unsubHistory = null;

      setUser(currentUser);
      setAuthLoading(false);

      if (!currentUser) {
        setAllEntries(read_local_history());
        return;
      }

      setAuthNotice(null);
      setStatusError(null);

      // Upload any unsynced browser entries to the user's private Firestore collection
      localSyncRef.current = sync_local_entries_to_cloud(currentUser.uid).catch(() => {
        if (!cancelled) {
          setStatusError(
            'Signed in, though some earlier browser entries could not sync yet.',
          );
        }
      });

      unsubHistory = subscribe_history(
        currentUser.uid,
        (entries) => {
          if (!cancelled) {
            setAllEntries(entries);
          }
        },
        () => {
          if (!cancelled) {
            setStatusError(
              'Cloud Sync hit a snag loading entries. Your local browser copy is still available.',
            );
          }
        },
      );
    });

    return () => {
      cancelled = true;
      unsubHistory?.();
      unsubAuth();
    };
  }, []);

  const windowedEntries = useMemo(
    () => read_history(allEntries, windowDays),
    [allEntries, windowDays],
  );

  const stopBreath = useCallback(() => {
    if (breathTimerRef.current !== null) {
      clearTimeout(breathTimerRef.current);
      breathTimerRef.current = null;
    }
    pondRef.current?.stopBreath();
    setBreathPhase('idle');
  }, []);

  const dismissSettled = useCallback(() => {
    stopBreath();
    setSettled(null);
    setWhisperOpen(false);
    setWhisperDraft('');
  }, [stopBreath]);

  useEffect(() => {
    return () => {
      if (breathTimerRef.current !== null) clearTimeout(breathTimerRef.current);
    };
  }, []);

  const activeSurface = useMemo(() => {
    if (replayOpen && replaySample) {
      if (replaySample.kind === 'unobserved') {
        return derive_pond_surface(5, 0, theme);
      }
      return derive_pond_surface(
        replaySample.point.entry.valence_score,
        replaySample.point.entry.energy_offset,
        theme,
      );
    }

    if (liveRefine) {
      if (liveRefine.beyond_rim) {
        return derive_pond_surface(5, 0, theme);
      }
      const coord = apply_weather_offset(
        liveRefine.base_mood,
        liveRefine.valence_offset,
        liveRefine.energy_offset,
      );
      return derive_pond_surface(coord.valence_score, coord.energy_offset, theme);
    }

    if (settled) {
      return derive_pond_surface(
        settled.entry.valence_score,
        settled.entry.energy_offset,
        theme,
      );
    }

    if (hoveredMood) {
      const base = calculate_base_score(hoveredMood);
      const previewValence = Math.round(5 + (base - 5) * 0.45);
      return derive_pond_surface(previewValence, 0, theme);
    }

    return derive_pond_surface(5, 0, theme);
  }, [replayOpen, replaySample, liveRefine, settled, hoveredMood, theme]);

  const headerDisplay = useMemo(() => {
    if (liveRefine) {
      if (liveRefine.beyond_rim) {
        return {
          title: 'Let go to cancel',
          subtitle: 'Nothing will be saved',
        };
      }
      const naming = name_the_weather(
        liveRefine.base_mood,
        liveRefine.valence_offset,
        liveRefine.energy_offset,
      );
      const energyText = getEnergyLabel(liveRefine.energy_offset);

      return {
        title: naming.descriptor,
        subtitle: `Energy: ${energyText} — ${
          liveRefine.input === 'keyboard' ? 'Enter to save, Esc to cancel' : 'release to save'
        }`,
      };
    }

    if (settled) {
      const whereSaved = settled.synced ? 'Saved & synced' : 'Saved in this browser';
      return {
        title: settled.entry.descriptor,
        subtitle: settled.refined
          ? `${whereSaved} · Energy: ${getEnergyLabel(settled.entry.energy_offset)}`
          : whereSaved,
      };
    }

    return {
      title: 'How are you feeling right now?',
      subtitle: anchorKeyFocused
        ? 'Press Enter to log, or use the arrow keys to adjust mood and energy.'
        : 'Tap a mood to log instantly, or hold and drag to adjust mood and energy.',
    };
  }, [liveRefine, settled, anchorKeyFocused]);

  const handleSignIn = useCallback(async (): Promise<User | null> => {
    setAuthNotice(null);
    setStatusError(null);
    const outcome = await signInWithGoogle();
    if (outcome.user) {
      return outcome.user;
    }
    if (outcome.cancelled) {
      return null;
    }
    if (outcome.message) {
      setAuthNotice({
        message: outcome.message,
        standaloneUrl: outcome.needsExternalBrowser
          ? outcome.standaloneUrl || getStandaloneUrl()
          : undefined,
      });
    }
    return null;
  }, []);

  const handleSignOutKeepLocal = useCallback(async () => {
    dismissSettled();
    await signOutObserver();
    setAllEntries(read_local_history());
  }, [dismissSettled]);

  const handleSignOutClearLocal = useCallback(async () => {
    dismissSettled();
    await signOutObserver();
    clear_local_history();
    setAllEntries([]);
  }, [dismissSettled]);

  // Browser-first commit: NEVER forces a sign-in popup on tap or drag release!
  const handleCommit = useCallback(
    async (
      base_mood: BaseMood,
      valence_offset: number,
      energy_offset: number,
      point: { x: number; y: number },
      refined: boolean,
    ) => {
      if (breathTimerRef.current !== null) dismissSettled();

      const coord = apply_weather_offset(base_mood, valence_offset, energy_offset);
      const naming = name_the_weather(
        coord.base_mood,
        coord.valence_offset,
        coord.energy_offset,
      );
      const surf = derive_pond_surface(coord.valence_score, coord.energy_offset, theme);
      const response = choose_settle_response(
        coord.valence_score,
        coord.energy_offset,
        refined,
      );

      pondRef.current?.spawnRipple({
        x: point.x,
        y: point.y,
        strength: 'settle',
        color: surf.shimmer_tone,
        pace: response.tier === 'rest' ? REST_RIPPLE_PACE : 1,
      });

      const activeUid = auth.currentUser?.uid ?? null;

      try {
        setStatusError(null);
        const { entry } = await persist_entry(
          activeUid,
          coord.base_mood,
          coord.valence_offset,
          coord.valence_score,
          coord.energy_offset,
          naming.descriptor,
          new Date().toISOString(),
        );

        if (!activeUid) {
          refreshLocal();
        }

        dismissSettled();
        setSettled({
          entry,
          refined,
          synced: Boolean(activeUid),
          response,
        });
      } catch {
        setStatusError('Could not save that entry just now. Please try again.');
      }
    },
    [dismissSettled, refreshLocal, theme],
  );

  const handleWakeRipple = useCallback((x: number, y: number) => {
    pondRef.current?.spawnRipple({ x, y, strength: 'wake' });
  }, []);

  // An entry logged before signing in gets a new id once it is uploaded
  const resolveSettledId = async (banner: SettledBanner, activeUid: string | null) => {
    if (!activeUid || banner.synced) return banner.entry.id;
    await localSyncRef.current;
    return cloudDocIdForLocalEntry(activeUid, banner.entry.id);
  };

  const handleUndo = async () => {
    if (!settled) return;
    const activeUid = auth.currentUser?.uid ?? null;
    dismissSettled();
    try {
      const targetId = await resolveSettledId(settled, activeUid);
      await undo_entry(activeUid, targetId);
      if (!activeUid) refreshLocal();
    } catch {
      setStatusError('Could not undo that entry.');
    }
  };

  const handleCloseStrip = useCallback(() => {
    flushSync(dismissSettled);
    document.getElementById('open-reflection')?.focus({ preventScroll: true });
  }, [dismissSettled]);

  const handleTakeBreath = () => {
    if (!settled) return;
    const anchor = document
      .getElementById(`anchor-${settled.entry.base_mood}`)
      ?.getBoundingClientRect();
    pondRef.current?.startBreath({
      x: anchor ? anchor.left + anchor.width / 2 : window.innerWidth / 2,
      y: anchor ? anchor.top + anchor.height / 2 : window.innerHeight / 2,
      inhaleMs: BREATH_INHALE_MS,
      exhaleMs: BREATH_EXHALE_MS,
      still: window.matchMedia('(prefers-reduced-motion: reduce)').matches,
    });
    setBreathPhase('inhale');
    // The chip unmounts, so keep keyboard focus in the strip
    settleStripRef.current?.focus({ preventScroll: true });
    breathTimerRef.current = setTimeout(() => {
      setBreathPhase('exhale');
      breathTimerRef.current = setTimeout(() => {
        stopBreath();
        setBreathPhase('done');
      }, BREATH_EXHALE_MS);
    }, BREATH_INHALE_MS);
  };

  const handleOpenWhisper = () => {
    setWhisperOpen(true);
  };

  const handleSaveWhisper = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!settled) return;
    const text = whisperDraft.trim();
    const activeUid = auth.currentUser?.uid ?? null;
    setWhisperOpen(false);
    setWhisperDraft('');
    setSettled(null);

    if (text) {
      try {
        const targetId = await resolveSettledId(settled, activeUid);
        await attach_whisper(activeUid, targetId, text);
        if (!activeUid) refreshLocal();
        pondRef.current?.spawnRipple({
          x: window.innerWidth / 2,
          y: window.innerHeight * 0.6,
          strength: 'whisper',
        });
      } catch {
        setStatusError('Could not save your note.');
      }
    }
  };

  const handleAttachWhisperInSheet = async (entryId: string, whisper: string) => {
    const activeUid = auth.currentUser?.uid ?? null;
    try {
      setStatusError(null);
      await attach_whisper(activeUid, entryId, whisper);
      if (!activeUid) refreshLocal();
    } catch {
      setStatusError('Could not update your note.');
    }
  };

  const handleRemoveEntryInSheet = async (entryId: string) => {
    const activeUid = auth.currentUser?.uid ?? null;
    try {
      setStatusError(null);
      await undo_entry(activeUid, entryId);
      if (!activeUid) refreshLocal();
    } catch {
      setStatusError('Could not delete that entry.');
    }
  };

  const handleSeedSample = async () => {
    const activeUid = auth.currentUser?.uid ?? null;
    setSeeding(true);
    try {
      setStatusError(null);
      await seedSampleWeek(activeUid);
      if (!activeUid) refreshLocal();
    } catch {
      setStatusError('Could not add sample entries.');
    } finally {
      setSeeding(false);
    }
  };

  const handleDeleteAllData = async () => {
    const activeUid = auth.currentUser?.uid ?? null;
    dismissSettled();
    try {
      setStatusError(null);
      await delete_all_entries(activeUid);
      if (!activeUid) {
        setAllEntries([]);
      }
    } catch {
      setStatusError('Could not delete all entries. Please try again.');
    }
  };

  const handleImportFile = async (file: File): Promise<ImportResult> => {
    if (file.size > IMPORT_MAX_BYTES) {
      return {
        added: 0,
        skippedDuplicates: 0,
        skippedInvalid: 0,
        error: 'That file is too large to be a Pond Weather export.',
      };
    }
    const activeUid = auth.currentUser?.uid ?? null;
    try {
      setStatusError(null);
      const text = await file.text();
      const result = await import_entries(activeUid, text);
      if (!activeUid && result.added > 0) {
        refreshLocal();
      }
      if (result.added > 0 && windowDays !== null) {
        const cutoff = Date.now() - windowDays * 24 * 60 * 60 * 1000;
        const importedFitsWindow = (result.newestTimestampMs ?? 0) >= cutoff;
        if (windowedEntries.length === 0 && !importedFitsWindow) {
          setWindowDays(null);
        }
      }
      return result;
    } catch {
      return {
        added: 0,
        skippedDuplicates: 0,
        skippedInvalid: 0,
        error: 'Could not import that file. Please try again.',
      };
    }
  };

  const openTrustModal = (tab: TrustTab) => {
    setTrustModalTab(tab);
    setTrustModalOpen(true);
  };

  const externalFallbackUrl =
    authNotice?.standaloneUrl || (isEmbeddedPreview() ? getStandaloneUrl() : null);

  const modalsOpen = reflectionOpen || trustModalOpen || replayOpen;
  const pondDimmed =
    Boolean(liveRefine?.beyond_rim) ||
    reflectionOpen ||
    trustModalOpen ||
    (replayOpen && replaySample?.kind === 'unobserved');

  useEffect(() => {
    if (!settled || modalsOpen) return;
    const onKey = (e: KeyboardEvent) => {
      // Escape may instead be cancelling a refinement or an input method's composition,
      // or still be held down from closing a dialog
      if (e.key !== 'Escape' || e.repeat || e.defaultPrevented || e.isComposing) return;
      if (settleStripRef.current?.contains(document.activeElement)) {
        handleCloseStrip();
      } else {
        dismissSettled();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [settled, modalsOpen, handleCloseStrip, dismissSettled]);

  const firstVisit =
    allEntries.length === 0 &&
    !user &&
    !authLoading &&
    !settled &&
    !liveRefine &&
    !authNotice &&
    !statusError;

  const breathText =
    breathPhase === 'inhale'
      ? 'Breathe in'
      : breathPhase === 'exhale'
        ? 'Breathe out'
        : null;
  const stripMessage = breathText ?? settled?.response.message;

  const headingContent = (
    <div key={headerDisplay.title} className="animate-pond-fade flex flex-col items-center">
      <h1
        style={{ textWrap: 'balance' }}
        className={`font-serif-pond font-normal tracking-tight transition-colors duration-300 ${
          liveRefine?.beyond_rim
            ? 'text-3xl sm:text-4xl text-ink-soft/75 italic'
            : liveRefine || settled
              ? 'text-4xl sm:text-5xl text-ink-strong'
              : 'text-3xl sm:text-4xl text-ink'
        }`}
      >
        {headerDisplay.title}
      </h1>
      <p
        style={{ textWrap: 'balance' }}
        className="text-xs sm:text-sm text-ink-strong mt-2.5 leading-relaxed max-w-sm"
      >
        {headerDisplay.subtitle}
      </p>
    </div>
  );

  return (
    <div className="relative h-full w-full overflow-hidden flex flex-col justify-between text-ink">
      <PondCanvas
        ref={pondRef}
        surface={activeSurface}
        dimmed={pondDimmed}
      />

      {!replayOpen && (
      <>
      {/* Accessible Top Bar (WCAG >= 38px touch target & strong contrast) */}
      <header className="relative z-20 pt-5 sm:pt-7 [@media(max-height:480px)]:pt-3 px-5 sm:px-6 flex items-center justify-between gap-3">
        <span
          className={`text-xs font-semibold tracking-[0.2em] uppercase text-ink/90 pointer-events-none transition-opacity duration-200 ${
            liveRefine ? 'opacity-0' : 'opacity-100'
          }`}
        >
          Pond Weather
        </span>

        {!liveRefine ? (
          <div className="flex items-center gap-2 min-w-0">
            <ThemeCycleButton preference={themePreference} onSelect={selectTheme} />
            <button
              id="header-sync-btn"
              type="button"
              onClick={() => openTrustModal('data')}
              aria-label={
                user
                  ? 'Cloud Sync active — manage sync and data'
                  : 'Turn on sync — entries are saved only in this browser'
              }
              className="pond-glass min-h-[38px] px-3.5 py-1.5 rounded-full min-w-0 inline-flex items-center gap-2 text-xs font-medium text-ink-strong hover:border-tint/35 transition-colors"
            >
              <span
                aria-hidden="true"
                className={`w-2 h-2 shrink-0 rounded-full ${
                  user ? 'bg-synced' : 'bg-link/80'
                }`}
              />
              <span className="min-[360px]:hidden">{user ? 'Synced' : 'Sync'}</span>
              <span className="hidden min-[360px]:inline truncate">
                {authLoading
                  ? 'Local mode'
                  : user
                    ? `Synced · ${user.displayName?.split(' ')[0] || 'Account'}`
                    : 'Turn on sync'}
              </span>
            </button>
          </div>
        ) : (
          <span aria-hidden="true" className="min-h-[38px]" />
        )}
      </header>

      {/* Main Contemplative Centerpiece */}
      <main className="relative z-20 flex-1 flex flex-col items-center justify-center px-6 pb-6 [@media(max-height:480px)]:pb-2">
        <div
          className={`text-center max-w-md mb-12 sm:mb-14 h-[124px] [@media(max-height:480px)]:mb-2 [@media(max-height:480px)]:h-[88px] flex flex-col items-center justify-center ${
            liveRefine ? 'invisible' : ''
          }`}
        >
          {headingContent}
        </div>

        {liveRefine && (
          <div
            className="fixed inset-x-0 top-2 z-40 px-6 flex flex-col items-center text-center pointer-events-none"
            style={{
              bottom: window.innerHeight - liveRefine.ringTop + 12,
              justifyContent: 'safe flex-end',
            }}
          >
            <div className="max-w-md">{headingContent}</div>
          </div>
        )}

        <p role="status" className="sr-only">
          {liveRefine?.input === 'keyboard'
            ? // Names repeat between steps, so the numbers make every step audible
              `${headerDisplay.title}. Mood ${formatOffsetSign(liveRefine.valence_offset)}. Energy ${formatOffsetSign(liveRefine.energy_offset)}. ${headerDisplay.subtitle}`
            : ''}
        </p>

        <div className="relative">
          <WeatherAnchors
            onKeyboardFocusChange={setAnchorKeyFocused}
            disabled={modalsOpen}
            onRefineChange={(state) => {
              if (state && settled) {
                dismissSettled();
              }
              setLiveRefine(state);
            }}
            onCommit={(m, vo, eo, pt, refined) => {
              void handleCommit(m, vo, eo, pt, refined);
            }}
            onWakeRipple={handleWakeRipple}
            onAnchorHover={setHoveredMood}
          />
          {firstVisit && (
            <div
              id="first-visit-intro"
              className="absolute top-full left-1/2 -translate-x-1/2 w-[min(88vw,26rem)] mt-4 sm:mt-7 text-center text-xs text-ink-strong leading-relaxed [@media(max-height:480px)]:hidden"
            >
              <p style={{ textWrap: 'balance' }}>
                A private mood log. No account, no streaks.
              </p>
              <p style={{ textWrap: 'balance' }} className="hidden [@media(hover:hover)_and_(min-height:640px)]:block mt-1">
                On a keyboard, press Tab to reach a mood, then use the arrow keys.
              </p>
            </div>
          )}
        </div>

        {/* Dismissible notice banner */}
        {(authNotice || statusError) && !liveRefine && (
          <div
            role="alert"
            className="pond-glass animate-pond-fade mt-7 w-full max-w-md rounded-2xl pl-4 pr-2.5 py-2.5 flex items-start justify-between gap-3"
          >
            <div className="space-y-1.5 py-1 text-left">
              <p className="text-xs text-ink/92 leading-relaxed">
                {authNotice?.message || statusError}
              </p>
              {authNotice?.standaloneUrl && (
                <a
                  href={authNotice.standaloneUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="min-h-[32px] inline-flex items-center text-xs font-medium text-link underline underline-offset-4 hover:text-ink-strong"
                >
                  Open in full browser tab
                </a>
              )}
            </div>
            <button
              id="dismiss-alert-btn"
              type="button"
              aria-label="Dismiss message"
              onClick={() => {
                setAuthNotice(null);
                setStatusError(null);
              }}
              className="min-h-[36px] min-w-[36px] rounded-full inline-flex items-center justify-center text-sm text-ink-soft/80 hover:text-ink-strong hover:bg-tint/12 transition-colors shrink-0"
            >
              ✕
            </button>
          </div>
        )}
      </main>

      {/* Bottom Zone: Post-save Settle Strip OR History + Trust Footer */}
      <footer className="relative z-20 px-6 pb-5 sm:pb-7 flex flex-col items-center justify-end gap-2.5 min-h-[100px]">
        <p role="status" className="sr-only">
          {breathText}
        </p>
        <div className="self-stretch -mx-2 min-[360px]:mx-0 flex justify-center items-end h-[60px]">
          {settled ? (
            <div
              ref={settleStripRef}
              tabIndex={-1}
              className="pond-glass animate-pond-fade relative overflow-hidden w-full max-w-md rounded-2xl px-2 sm:px-4 py-2.5 focus:outline-none"
            >
              {!whisperOpen ? (
                <div className="flex items-center justify-between gap-1 sm:gap-2">
                  {stripMessage ? (
                    <p
                      aria-hidden={breathText ? true : undefined}
                      className="min-h-[38px] flex items-center text-xs font-medium text-ink/90 flex-1 px-1"
                    >
                      {stripMessage}
                    </p>
                  ) : (
                    <button
                      id="add-whisper-trigger"
                      type="button"
                      onClick={handleOpenWhisper}
                      className="min-h-[38px] text-xs font-medium text-ink/90 hover:text-ink-strong transition-colors text-left flex-1 px-1"
                    >
                      {settled.response.note_prompt}
                    </button>
                  )}
                  {settled.response.offer_breath && breathPhase === 'idle' && (
                    <button
                      id="take-breath-trigger"
                      type="button"
                      aria-label="Take one breath"
                      onClick={handleTakeBreath}
                      className="min-h-[38px] shrink-0 whitespace-nowrap px-1.5 min-[380px]:px-2.5 rounded-xl text-xs font-medium text-ink hover:text-ink-strong bg-tint/15 hover:bg-tint/24 transition-colors"
                    >
                      <span className="min-[380px]:hidden">One breath</span>
                      <span className="hidden min-[380px]:inline">Take one breath</span>
                    </button>
                  )}
                  <span aria-hidden="true" className="hidden sm:block h-4 w-px bg-tint/20" />
                  <button
                    id="undo-ripple-trigger"
                    type="button"
                    onClick={() => void handleUndo()}
                    className="min-h-[38px] min-w-[38px] shrink-0 px-1.5 min-[380px]:px-3 rounded-xl text-xs font-medium text-ink-soft/85 hover:text-ink-strong hover:bg-tint/10 transition-colors"
                  >
                    Undo
                  </button>
                  <button
                    type="button"
                    aria-label="Close"
                    onClick={handleCloseStrip}
                    className="min-h-[38px] min-w-[36px] shrink-0 rounded-xl inline-flex items-center justify-center text-sm text-ink-soft/85 hover:text-ink-strong hover:bg-tint/10 transition-colors"
                  >
                    ✕
                  </button>
                </div>
              ) : (
                <form
                  onSubmit={(e) => void handleSaveWhisper(e)}
                  className="flex items-center gap-1 sm:gap-2"
                >
                  <input
                    id="whisper-input"
                    type="text"
                    autoFocus
                    maxLength={WHISPER_MAX_CHARS}
                    value={whisperDraft}
                    onChange={(e) => setWhisperDraft(e.target.value)}
                    placeholder="Add a short note about this moment…"
                    className="flex-1 min-w-0 min-h-[38px] bg-transparent text-xs text-ink placeholder:text-ink-soft/55 focus:outline-none px-1"
                  />
                  <button
                    type="submit"
                    className="min-h-[38px] text-xs font-medium text-ink hover:text-ink-strong px-3 rounded-xl bg-tint/15 hover:bg-tint/24 transition-colors"
                  >
                    Save
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleUndo()}
                    className="min-h-[38px] text-xs text-ink-soft/80 hover:text-ink-strong px-2.5 rounded-xl hover:bg-tint/10 transition-colors"
                  >
                    Undo
                  </button>
                  <button
                    type="button"
                    aria-label="Close"
                    onClick={handleCloseStrip}
                    className="min-h-[38px] min-w-[36px] shrink-0 rounded-xl inline-flex items-center justify-center text-sm text-ink-soft/85 hover:text-ink-strong hover:bg-tint/10 transition-colors"
                  >
                    ✕
                  </button>
                </form>
              )}
            </div>
          ) : (
            <button
              id="open-reflection"
              type="button"
              onClick={() => setReflectionOpen(true)}
              className={`pond-glass min-h-[42px] px-5 py-2 rounded-full flex items-center gap-2.5 text-xs font-medium text-ink/92 hover:text-ink-strong hover:border-tint/35 transition-all duration-300 ${
                liveRefine ? 'opacity-0 pointer-events-none translate-y-2' : 'opacity-100'
              }`}
            >
              <svg
                viewBox="0 0 20 20"
                className="w-4 h-4 text-ink-soft/85"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.5"
                strokeLinecap="round"
                aria-hidden="true"
              >
                <path d="M2.5 9.5c2.2-1.8 4.4-1.8 6.6 0s4.4 1.8 8.4 0" />
                <path d="M4.5 14c1.8-1.2 3.6-1.2 5.4 0s3.6 1.2 5.6 0" opacity="0.7" />
              </svg>
              <span>Mood history</span>
              {allEntries.length > 0 && (
                <span className="text-ink-soft/75">· {allEntries.length}</span>
              )}
            </button>
          )}
        </div>

        {/* Visible Privacy, Terms, Data Export/Delete & Contact links on Screen 1 */}
        <nav
          aria-label="Privacy, terms, and data controls"
          className={`flex flex-wrap items-center justify-center gap-x-1 gap-y-0.5 text-xs text-ink-strong transition-opacity duration-200 ${
            liveRefine ? 'opacity-0 pointer-events-none' : 'opacity-100'
          }`}
        >
          <button
            id="footer-privacy-btn"
            type="button"
            onClick={() => openTrustModal('privacy')}
            className="min-h-[36px] px-2.5 inline-flex items-center underline-offset-4 hover:underline"
          >
            Privacy
          </button>
          <span aria-hidden="true" className="text-ink-soft/35">
            ·
          </span>
          <button
            id="footer-terms-btn"
            type="button"
            onClick={() => openTrustModal('terms')}
            className="min-h-[36px] px-2.5 inline-flex items-center underline-offset-4 hover:underline"
          >
            Terms
          </button>
          <span aria-hidden="true" className="text-ink-soft/35">
            ·
          </span>
          <button
            id="footer-data-btn"
            type="button"
            onClick={() => openTrustModal('data')}
            className="min-h-[36px] px-2.5 inline-flex items-center underline-offset-4 hover:underline"
          >
            Data &amp; Sync
          </button>
          <span aria-hidden="true" className="text-ink-soft/35">
            ·
          </span>
          <a
            id="footer-contact-link"
            href="https://github.com/schulzad/moodflow/issues"
            target="_blank"
            rel="noopener noreferrer"
            className="min-h-[36px] px-2.5 inline-flex items-center underline-offset-4 hover:underline"
          >
            Contact
          </a>
        </nav>
      </footer>
      </>
      )}

      {/* Mood History Drawer */}
      <BeneathTheSurface
        theme={theme}
        open={reflectionOpen}
        user={user}
        authLoading={authLoading}
        entries={windowedEntries}
        windowDays={windowDays}
        onWindowChange={setWindowDays}
        onClose={() => setReflectionOpen(false)}
        onStartReplay={(initialEntryId) => {
          setReflectionOpen(false);
          setReplayInitialEntryId(initialEntryId);
          setReplayOpen(true);
        }}
        onSignIn={async () => {
          await handleSignIn();
        }}
        onOpenTrustModal={(tab) => {
          setReflectionOpen(false);
          openTrustModal(tab);
        }}
        onAttachWhisper={handleAttachWhisperInSheet}
        onRemoveEntry={handleRemoveEntryInSheet}
        onSeedSample={handleSeedSample}
        onImportFile={handleImportFile}
        seeding={seeding}
        externalBrowserUrl={externalFallbackUrl}
      />

      {/* Full-Screen Pond Weather Replay */}
      <WeatherReplayOverlay
        open={replayOpen}
        theme={theme}
        entries={windowedEntries}
        windowLabel={windowDays == null ? 'All history' : `Last ${windowDays} days`}
        initialEntryId={replayInitialEntryId}
        onSampleChange={setReplaySample}
        onBackToHistory={() => {
          setReplayOpen(false);
          setReplaySample(null);
          setReflectionOpen(true);
        }}
        onClose={() => {
          setReplayOpen(false);
          setReplaySample(null);
        }}
      />

      {/* Privacy, Terms & Data Control Modal */}
      <PrivacyAndDataModal
        theme={theme}
        themePreference={themePreference}
        onSelectTheme={selectTheme}
        open={trustModalOpen}
        initialTab={trustModalTab}
        user={user}
        authLoading={authLoading}
        entries={allEntries}
        onClose={() => setTrustModalOpen(false)}
        onSignIn={async () => {
          await handleSignIn();
        }}
        onSignOutKeepLocal={handleSignOutKeepLocal}
        onSignOutClearLocal={handleSignOutClearLocal}
        onDeleteAllData={handleDeleteAllData}
        onImportFile={handleImportFile}
        externalBrowserUrl={externalFallbackUrl}
      />
    </div>
  );
}

export default App;
