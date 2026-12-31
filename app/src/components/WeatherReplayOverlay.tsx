import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  type ObservationEntry,
  type PondTheme,
  derive_pond_surface,
  getEnergyLabel,
} from '../lib/weather';
import {
  type ReplayStop,
  type TimelineSample,
  buildReplayStops,
  buildSegmentSvgPaths,
  buildTideTimeline,
  formatGapRange,
  sampleTimelineAt,
} from '../lib/tide-timeline';

interface WeatherReplayOverlayProps {
  open: boolean;
  theme: PondTheme;
  entries: ObservationEntry[];
  windowLabel: string;
  initialEntryId: string | null;
  onSampleChange: (sample: TimelineSample | null) => void;
  onBackToHistory: () => void;
  onClose: () => void;
}

const SVG_WIDTH = 640;
const PAD_X = 28;
const MID_Y = 58;
const BOTTOM_Y = 104;
const SPAN_X = SVG_WIDTH - PAD_X * 2;
const ENERGY_STEP_Y = 10.5;

const OBSERVED_PLAY_MS = 2100;
const UNOBSERVED_PLAY_MS = 1450;

function formatMoment(iso: string): string {
  return new Date(iso).toLocaleString(undefined, {
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
  });
}

function stopToSample(stop: ReplayStop): TimelineSample {
  return stop.kind === 'observed'
    ? { kind: 'observed', point: stop.point, scrubNormX: stop.normX }
    : { kind: 'unobserved', gap: stop.gap, scrubNormX: stop.normX };
}

/**
 * Full-screen pond Weather Replay dock.
 * Lives strictly inside Mood history so primary capture stays a single continuous beat.
 */
export function WeatherReplayOverlay(props: WeatherReplayOverlayProps) {
  if (!props.open || props.entries.length === 0) return null;
  return (
    <WeatherReplaySession
      key={`${props.initialEntryId ?? ''}-${props.windowLabel}`}
      theme={props.theme}
      entries={props.entries}
      windowLabel={props.windowLabel}
      initialEntryId={props.initialEntryId}
      onSampleChange={props.onSampleChange}
      onBackToHistory={props.onBackToHistory}
      onClose={props.onClose}
    />
  );
}

type WeatherReplaySessionProps = Omit<WeatherReplayOverlayProps, 'open'>;

function WeatherReplaySession({
  theme,
  entries,
  windowLabel,
  initialEntryId,
  onSampleChange,
  onBackToHistory,
  onClose,
}: WeatherReplaySessionProps) {
  const timeline = useMemo(() => buildTideTimeline(entries), [entries]);
  const stops = useMemo(() => buildReplayStops(timeline), [timeline]);

  const initialStopIndex = useMemo(() => {
    if (stops.length === 0) return 0;
    if (initialEntryId) {
      const found = stops.findIndex(
        (s) => s.kind === 'observed' && s.point.entry.id === initialEntryId,
      );
      if (found >= 0) return found;
    }
    return 0;
  }, [stops, initialEntryId]);

  const [stopIndex, setStopIndex] = useState(initialStopIndex);
  const [scrubSample, setScrubSample] = useState<TimelineSample | null>(null);
  const [playing, setPlaying] = useState(false);

  const svgRef = useRef<SVGSVGElement | null>(null);
  const draggingRef = useRef(false);

  const clampedStopIndex = stops.length === 0 ? 0 : Math.max(0, Math.min(stops.length - 1, stopIndex));
  const isPlaying = playing && stops.length >= 2 && clampedStopIndex < stops.length - 1;

  const activeSample: TimelineSample | null = useMemo(() => {
    if (stops.length === 0) return null;
    if (scrubSample) return scrubSample;
    return stopToSample(stops[clampedStopIndex]);
  }, [stops, scrubSample, clampedStopIndex]);

  useEffect(() => {
    onSampleChange(activeSample);
  }, [activeSample, onSampleChange]);

  useEffect(() => {
    return () => {
      onSampleChange(null);
    };
  }, [onSampleChange]);

  // Gentle auto-playback through observed moments and explicit unobserved gaps
  useEffect(() => {
    if (!isPlaying) return;
    const current = stops[clampedStopIndex];
    const reduced =
      typeof window !== 'undefined' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const delayMs =
      (current?.kind === 'unobserved' ? UNOBSERVED_PLAY_MS : OBSERVED_PLAY_MS) *
      (reduced ? 1.3 : 1);
    const id = window.setTimeout(() => {
      const nextIndex = Math.min(stops.length - 1, clampedStopIndex + 1);
      setScrubSample(null);
      setStopIndex(nextIndex);
      if (nextIndex >= stops.length - 1) {
        setPlaying(false);
      }
    }, delayMs);
    return () => window.clearTimeout(id);
  }, [isPlaying, clampedStopIndex, stops]);

  const stepTo = useCallback(
    (delta: number) => {
      if (stops.length === 0) return;
      setPlaying(false);
      setScrubSample(null);
      setStopIndex((prev) => Math.max(0, Math.min(stops.length - 1, prev + delta)));
    },
    [stops.length],
  );

  const togglePlay = useCallback(() => {
    if (stops.length < 2) return;
    setScrubSample(null);
    if (isPlaying) {
      setPlaying(false);
    } else {
      if (clampedStopIndex >= stops.length - 1) {
        setStopIndex(0);
      }
      setPlaying(true);
    }
  }, [stops.length, isPlaying, clampedStopIndex]);

  // Keyboard controls: Escape exits, Left/Right steps, Space toggles Play/Pause
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onClose();
      } else if (e.key === 'ArrowLeft') {
        e.preventDefault();
        stepTo(-1);
      } else if (e.key === 'ArrowRight') {
        e.preventDefault();
        stepTo(1);
      } else if (e.key === ' ') {
        const tag = (e.target as HTMLElement | null)?.tagName;
        if (tag !== 'BUTTON') {
          e.preventDefault();
          togglePlay();
        }
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose, stepTo, togglePlay]);

  const scrubFromClientX = useCallback(
    (clientX: number) => {
      const svg = svgRef.current;
      if (!svg || timeline.points.length === 0) return;
      const rect = svg.getBoundingClientRect();
      if (rect.width <= 0) return;
      const svgX = ((clientX - rect.left) / rect.width) * SVG_WIDTH;
      const normX = Math.max(0, Math.min(1, (svgX - PAD_X) / SPAN_X));
      const sampled = sampleTimelineAt(timeline, normX);
      if (!sampled) return;
      setPlaying(false);
      setScrubSample(sampled);

      const matchedIdx = stops.findIndex((s) =>
        sampled.kind === 'observed'
          ? s.kind === 'observed' && s.point.entry.id === sampled.point.entry.id
          : s.kind === 'unobserved' && s.gap.index === sampled.gap.index,
      );
      if (matchedIdx >= 0) {
        setStopIndex(matchedIdx);
      }
    },
    [timeline, stops],
  );

  const toX = useCallback((normX: number) => PAD_X + normX * SPAN_X, []);
  const toY = useCallback(
    (energyOffset: number) => MID_Y - energyOffset * ENERGY_STEP_Y,
    [],
  );

  const renderedSegments = useMemo(
    () =>
      timeline.segments.map((seg, idx) => ({
        idx,
        points: seg,
        paths: buildSegmentSvgPaths(seg, toX, toY, BOTTOM_Y),
      })),
    [timeline.segments, toX, toY],
  );

  if (!activeSample) return null;

  const isUnobserved = activeSample.kind === 'unobserved';
  const activeEntry = activeSample.kind === 'observed' ? activeSample.point.entry : null;
  const playheadX = toX(activeSample.scrubNormX);
  const playheadY =
    activeSample.kind === 'observed' ? toY(activeSample.point.entry.energy_offset) : MID_Y;

  const firstDate = formatGapRange(entries[0].timestamp, entries[0].timestamp);
  const lastDate = formatGapRange(
    entries[entries.length - 1].timestamp,
    entries[entries.length - 1].timestamp,
  );

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Weather replay"
      className="fixed inset-0 z-40 flex flex-col justify-between pointer-events-none"
    >
      {/* Top quiet header */}
      <header className="pointer-events-auto pt-5 sm:pt-7 px-5 sm:px-6 flex items-center justify-between gap-3">
        <div className="flex items-center gap-2 min-w-0">
          <span className="text-xs font-semibold tracking-[0.2em] uppercase text-ink-strong/90">
            Weather replay
          </span>
          <span className="hidden sm:inline text-xs text-ink-soft/75">· {windowLabel}</span>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={onBackToHistory}
            className="pond-glass min-h-[38px] px-3.5 py-1.5 rounded-full text-xs font-medium text-ink hover:text-ink-strong transition-colors"
          >
            History
          </button>
          <button
            type="button"
            onClick={onClose}
            className="pond-glass min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-ink-strong hover:border-tint/40 transition-colors"
          >
            Done
          </button>
        </div>
      </header>

      {/* Center floating weather readout over the live unobstructed pond */}
      <div className="flex-1 flex flex-col items-center justify-center px-6 text-center">
        <div
          role="status"
          aria-live="polite"
          className="pond-glass rounded-3xl px-6 py-5 max-w-md space-y-2 transition-all duration-300"
        >
          {isUnobserved ? (
            <>
              <h2 className="font-serif-pond italic text-3xl sm:text-4xl font-normal text-ink-soft/90 tracking-tight">
                Unobserved
              </h2>
              <p className="text-xs sm:text-sm text-ink-strong/85">
                Unknown weather · {formatGapRange(activeSample.gap.startIso, activeSample.gap.endIso)}
              </p>
              <p className="text-xs text-ink-soft/75 leading-relaxed">
                No entries recorded during this stretch — nothing assumed.
              </p>
            </>
          ) : (
            activeEntry && (
              <>
                <h2 className="font-serif-pond text-3xl sm:text-4xl font-normal text-ink-strong tracking-tight">
                  {activeEntry.descriptor}
                </h2>
                <p className="text-xs sm:text-sm text-ink-strong/85">
                  {formatMoment(activeEntry.timestamp)} · Energy:{' '}
                  {getEnergyLabel(activeEntry.energy_offset)}
                </p>
                {activeEntry.whisper && (
                  <p className="text-xs sm:text-sm italic text-ink/90 pt-1 leading-relaxed">
                    “{activeEntry.whisper}”
                  </p>
                )}
              </>
            )
          )}
        </div>
      </div>

      {/* Bottom translucent scrubber dock */}
      <div className="pointer-events-auto px-4 sm:px-6 pb-5 sm:pb-7">
        <div className="pond-glass-deep w-full max-w-2xl mx-auto rounded-3xl px-4 sm:px-5 py-4 space-y-3 border border-tint/16">
          <div className="flex items-center justify-between text-xs text-ink-soft/75 px-1">
            <span>{firstDate}</span>
            <span>{firstDate === lastDate ? '' : lastDate}</span>
          </div>

          <svg
            ref={svgRef}
            viewBox={`0 0 ${SVG_WIDTH} 116`}
            className="w-full h-28 overflow-visible touch-none select-none cursor-ew-resize"
            role="slider"
            tabIndex={0}
            aria-label="Scrub recorded weather timeline"
            aria-valuemin={1}
            aria-valuemax={Math.max(1, stops.length)}
            aria-valuenow={stopIndex + 1}
            aria-valuetext={
              isUnobserved
                ? `Unobserved period, ${formatGapRange(activeSample.gap.startIso, activeSample.gap.endIso)}`
                : activeEntry
                  ? `${activeEntry.descriptor}, ${formatMoment(activeEntry.timestamp)}`
                  : ''
            }
            onPointerDown={(e) => {
              draggingRef.current = true;
              e.currentTarget.setPointerCapture(e.pointerId);
              scrubFromClientX(e.clientX);
            }}
            onPointerMove={(e) => {
              if (!draggingRef.current) return;
              scrubFromClientX(e.clientX);
            }}
            onPointerUp={(e) => {
              draggingRef.current = false;
              if (e.currentTarget.hasPointerCapture(e.pointerId)) {
                e.currentTarget.releasePointerCapture(e.pointerId);
              }
            }}
            onPointerCancel={() => {
              draggingRef.current = false;
            }}
          >
            <defs>
              <linearGradient id="replay-fill-grad" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stopColor="rgb(var(--tide-fill) / 0.28)" />
                <stop offset="100%" stopColor="rgb(var(--tide-fill) / 0)" />
              </linearGradient>
              {renderedSegments.map(({ idx, points }) =>
                points.length >= 2 ? (
                  <linearGradient
                    key={`seg-grad-${idx}`}
                    id={`replay-seg-grad-${idx}`}
                    gradientUnits="userSpaceOnUse"
                    x1={toX(points[0].normX)}
                    y1="0"
                    x2={toX(points[points.length - 1].normX)}
                    y2="0"
                  >
                    {points.map((pt, i) => {
                      const surf = derive_pond_surface(
                        pt.entry.valence_score,
                        pt.entry.energy_offset,
                        theme,
                      );
                      const pct = (i / (points.length - 1)) * 100;
                      return (
                        <stop
                          key={pt.entry.id}
                          offset={`${pct.toFixed(1)}%`}
                          stopColor={surf.shimmer_tone}
                        />
                      );
                    })}
                  </linearGradient>
                ) : null,
              )}
            </defs>

            {/* Quiet horizon reference */}
            <line
              x1="20"
              y1={MID_Y}
              x2={SVG_WIDTH - 20}
              y2={MID_Y}
              stroke="rgb(var(--tint) / 0.14)"
              strokeDasharray="3 6"
            />

            {/* Unobserved gap mist bands (> 18h with no recorded observations) */}
            {timeline.gaps.map((gap) => {
              const x1 = toX(gap.startNormX);
              const x2 = toX(gap.endNormX);
              const activeGap =
                activeSample.kind === 'unobserved' && activeSample.gap.index === gap.index;
              return (
                <g key={`gap-${gap.index}`}>
                  <rect
                    x={x1}
                    y="12"
                    width={Math.max(0, x2 - x1)}
                    height={BOTTOM_Y - 12}
                    rx="6"
                    fill={
                      activeGap
                        ? 'rgb(var(--tint) / 0.11)'
                        : 'rgb(var(--tint) / 0.035)'
                    }
                  />
                  <line
                    x1={x1 + 6}
                    y1={MID_Y}
                    x2={Math.max(x1 + 6, x2 - 6)}
                    y2={MID_Y}
                    stroke={
                      activeGap
                        ? 'rgb(var(--ink-soft) / 0.48)'
                        : 'rgb(var(--ink-soft) / 0.22)'
                    }
                    strokeWidth="1.2"
                    strokeDasharray="2 7"
                  />
                </g>
              );
            })}

            {/* Discrete observed segments (never bridging unobserved gaps) */}
            {renderedSegments.map(({ idx, paths }) =>
              paths.strokePath ? (
                <g key={`seg-${idx}`}>
                  <path d={paths.areaPath} fill="url(#replay-fill-grad)" />
                  <path
                    d={paths.strokePath}
                    fill="none"
                    stroke={`url(#replay-seg-grad-${idx})`}
                    strokeWidth="2.4"
                    strokeLinecap="round"
                  />
                </g>
              ) : null,
            )}

            {/* Vertical scrub playhead */}
            <line
              x1={playheadX}
              y1="10"
              x2={playheadX}
              y2={BOTTOM_Y}
              stroke={
                isUnobserved
                  ? 'rgb(var(--ink-soft) / 0.55)'
                  : 'rgb(var(--ink-strong) / 0.55)'
              }
              strokeWidth="1.3"
              strokeDasharray={isUnobserved ? '3 4' : undefined}
            />

            {/* Recorded observation dots */}
            {timeline.points.map((pt) => {
              const surf = derive_pond_surface(
                pt.entry.valence_score,
                pt.entry.energy_offset,
                theme,
              );
              const isSelected = activeEntry?.id === pt.entry.id;
              const cx = toX(pt.normX);
              const cy = toY(pt.entry.energy_offset);
              return (
                <g key={pt.entry.id} transform={`translate(${cx}, ${cy})`}>
                  {isSelected && (
                    <circle
                      r="12.5"
                      fill="none"
                      stroke={surf.shimmer_tone}
                      strokeOpacity="0.65"
                      strokeWidth="1.4"
                    />
                  )}
                  <circle
                    r={isSelected ? 5.8 : 4.2}
                    fill={surf.shimmer_tone}
                    stroke="rgb(var(--page))"
                    strokeWidth="1.4"
                  />
                </g>
              );
            })}

            {/* Unobserved hollow mist puck on the playhead */}
            {isUnobserved && (
              <circle
                cx={playheadX}
                cy={playheadY}
                r="7.5"
                fill="rgb(var(--page) / 0.85)"
                stroke="rgb(var(--ink-soft) / 0.72)"
                strokeWidth="1.5"
                strokeDasharray="3 3"
              />
            )}
          </svg>

          <div className="flex items-center justify-between gap-2 pt-0.5">
            <p className="text-[11px] sm:text-xs text-ink-soft/75">
              {timeline.gaps.length > 0
                ? 'Drag across the tide · breaks mark unobserved time'
                : 'Drag across the tide to feel the weather shift'}
            </p>

            <div className="flex items-center gap-1.5 shrink-0">
              <button
                type="button"
                aria-label="Previous moment"
                disabled={clampedStopIndex <= 0 && !scrubSample}
                onClick={() => stepTo(-1)}
                className="min-h-[38px] min-w-[38px] rounded-full inline-flex items-center justify-center text-sm text-ink bg-tint/10 hover:bg-tint/20 border border-tint/18 transition-colors disabled:opacity-35"
              >
                ‹
              </button>
              <button
                type="button"
                disabled={stops.length < 2}
                onClick={togglePlay}
                className="min-h-[38px] px-4 py-1.5 rounded-full text-xs font-medium text-ink-strong bg-tint/18 hover:bg-tint/26 border border-tint/26 transition-colors disabled:opacity-35"
              >
                {isPlaying ? 'Pause' : 'Play'}
              </button>
              <button
                type="button"
                aria-label="Next moment"
                disabled={clampedStopIndex >= stops.length - 1 && !scrubSample}
                onClick={() => stepTo(1)}
                className="min-h-[38px] min-w-[38px] rounded-full inline-flex items-center justify-center text-sm text-ink bg-tint/10 hover:bg-tint/20 border border-tint/18 transition-colors disabled:opacity-35"
              >
                ›
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
