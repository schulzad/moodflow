import { useRef, useState, useCallback, useEffect } from 'react';
import { MOOD_LABELS, type BaseMood } from '../lib/weather';

export const HOLD_THRESHOLD_MS = 200;
export const TAP_SLOP_PX = 14;
export const STEP_PX = 28;
export const CANCEL_RIM_PX = 165;

export interface LiveRefinementState {
  input: 'pointer' | 'keyboard';
  base_mood: BaseMood;
  valence_offset: number;
  energy_offset: number;
  beyond_rim: boolean;
  originX: number;
  originY: number;
  dx: number;
  dy: number;
  /** Viewport y of the top edge of the refinement ring */
  ringTop: number;
}

interface WeatherAnchorsProps {
  disabled?: boolean;
  onRefineChange: (state: LiveRefinementState | null) => void;
  onCommit: (
    base_mood: BaseMood,
    valence_offset: number,
    energy_offset: number,
    point: { x: number; y: number },
    refined: boolean,
  ) => void;
  onWakeRipple: (x: number, y: number) => void;
  onAnchorHover?: (mood: BaseMood | null) => void;
  /** Fires with true only when an anchor receives visible (keyboard) focus */
  onKeyboardFocusChange?: (focused: boolean) => void;
}

interface AnchorMeta {
  mood: BaseMood;
  label: string;
  hint: string;
}

const ANCHORS: AnchorMeta[] = [
  { mood: 'sad', label: MOOD_LABELS.sad, hint: 'Cloudy sky' },
  { mood: 'fine', label: MOOD_LABELS.fine, hint: 'Glassy calm' },
  { mood: 'happy', label: MOOD_LABELS.happy, hint: 'Bright light' },
];

const ARROW_STEPS: Record<string, { valence: number; energy: number }> = {
  ArrowLeft: { valence: -1, energy: 0 },
  ArrowRight: { valence: 1, energy: 0 },
  ArrowUp: { valence: 0, energy: 1 },
  ArrowDown: { valence: 0, energy: -1 },
};

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

// A dragged droplet starts under the thumb, so the ring centers on the anchor even when that
// clips it at a screen edge. Keyboard steps have no thumb to match, so the ring stays on screen.
function getCompassCenter(
  originX: number,
  originY: number,
  input: LiveRefinementState['input'],
): { x: number; y: number } {
  const edge = CANCEL_RIM_PX + 16;
  const onScreenX =
    window.innerWidth < edge * 2
      ? window.innerWidth / 2
      : clamp(originX, edge, window.innerWidth - edge);
  return {
    x: input === 'keyboard' ? onScreenX : originX,
    y: clamp(originY, CANCEL_RIM_PX + 100, Math.max(CANCEL_RIM_PX + 100, window.innerHeight - CANCEL_RIM_PX - 24)),
  };
}

const PUCK_RADIUS_PX = 23;
const AXIS_LABEL_HEIGHT_PX = 16;
const AXIS_LABEL_FADE_PX = 10;

interface AxisLabel {
  text: string;
  /** Center, in ring coordinates */
  x: number;
  y: number;
  width: number;
}

// Keep labels inside the viewport, and lift Lower/Brighter when a screen edge pushes them
// against the resting droplet
function getAxisLabels(compassX: number): AxisLabel[] {
  const ringLeft = compassX - CANCEL_RIM_PX;
  const clearance = PUCK_RADIUS_PX + AXIS_LABEL_FADE_PX;
  const place = (text: string, width: number, ringX: number, y: number, liftable: boolean) => {
    const half = width / 2;
    const x = clamp(ringLeft + ringX, 12 + half, window.innerWidth - 12 - half) - ringLeft;
    const crowded = liftable && Math.abs(x - CANCEL_RIM_PX) - half < clearance;
    const lift = crowded ? clearance + AXIS_LABEL_HEIGHT_PX / 2 : 0;
    return { text, width, x, y: y - lift };
  };
  const far = CANCEL_RIM_PX * 2;
  return [
    place('Energized', 62, CANCEL_RIM_PX, 20, false),
    place('Low energy', 72, CANCEL_RIM_PX, far - 20, false),
    place('Lower', 38, 14 + 19, CANCEL_RIM_PX, true),
    place('Brighter', 50, far - 14 - 25, CANCEL_RIM_PX, true),
  ];
}

// Fade a label out as the droplet reaches it so the two never collide
function getAxisLabelOpacity(label: AxisLabel, puckX: number, puckY: number): number {
  const gapX = Math.max(0, Math.abs(puckX - label.x) - label.width / 2);
  const gapY = Math.max(0, Math.abs(puckY - label.y) - AXIS_LABEL_HEIGHT_PX / 2);
  return clamp((Math.hypot(gapX, gapY) - PUCK_RADIUS_PX) / AXIS_LABEL_FADE_PX, 0, 1);
}

function WeatherGlyph({ mood }: { mood: BaseMood }) {
  if (mood === 'sad') {
    // Minimalist overcast cloud arc with three quiet raindrops
    return (
      <svg
        viewBox="0 0 36 36"
        className="w-8 h-8 text-ink-soft/85"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
      >
        <path d="M10.5 20.5h15a4.5 4.5 0 0 0 .7-8.95A6.5 6.5 0 0 0 13.7 10.6a4.5 4.5 0 0 0-3.2 9.9Z" />
        <path d="M13 24.5l-1 3" opacity="0.78" />
        <path d="M18 25l-1 3.5" opacity="0.9" />
        <path d="M23 24.5l-1 3" opacity="0.78" />
      </svg>
    );
  }

  if (mood === 'fine') {
    // Still horizon over calm nested water reflections
    return (
      <svg
        viewBox="0 0 36 36"
        className="w-8 h-8 text-ink/92"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
        aria-hidden="true"
      >
        <path d="M7 18h22" />
        <path d="M11 22.5h14" opacity="0.7" />
        <path d="M14.5 27h7" opacity="0.45" />
        <circle cx="18" cy="12" r="2.2" opacity="0.85" />
      </svg>
    );
  }

  // Soft sunlit ring rising gently over still water
  return (
    <svg
      viewBox="0 0 36 36"
      className="w-8 h-8 text-sunlight/90"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.5"
      strokeLinecap="round"
      aria-hidden="true"
    >
      <circle cx="18" cy="17" r="5.2" />
      <path d="M18 7.5v2.2" opacity="0.85" />
      <path d="M11.3 10.3l1.6 1.6" opacity="0.75" />
      <path d="M24.7 10.3l-1.6 1.6" opacity="0.75" />
      <path d="M8.5 17h2.2" opacity="0.7" />
      <path d="M25.3 17h2.2" opacity="0.7" />
      <path d="M10.5 25.5h15" opacity="0.55" />
    </svg>
  );
}

/**
 * Three resting weather anchors + the 1-beat 2D pond glide compass.
 * - Quick tap (<200ms, <14px) commits immediately at (0, 0).
 * - Hold (>=200ms) or deliberate glide (>=14px) opens the 2D pond ring.
 * - Releasing inside the ring commits; releasing past the outer rim cancels.
 * - Keyboard: Enter/Space logs at (0, 0); arrow keys open the ring and move one step,
 *   then Enter/Space commits and Escape or moving focus away cancels.
 */
export function WeatherAnchors({
  disabled = false,
  onRefineChange,
  onCommit,
  onWakeRipple,
  onAnchorHover,
  onKeyboardFocusChange,
}: WeatherAnchorsProps) {
  const [live, setLive] = useState<LiveRefinementState | null>(null);
  const [armedMood, setArmedMood] = useState<BaseMood | null>(null);

  const sessionRef = useRef<{
    pointerId: number;
    mood: BaseMood;
    originX: number;
    originY: number;
    isRefining: boolean;
    valenceOffset: number;
    energyOffset: number;
    beyondRim: boolean;
    lastWakeAt: number;
  } | null>(null);

  const holdTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const clearHoldTimer = useCallback(() => {
    if (holdTimerRef.current !== null) {
      clearTimeout(holdTimerRef.current);
      holdTimerRef.current = null;
    }
  }, []);

  useEffect(() => {
    return () => clearHoldTimer();
  }, [clearHoldTimer]);

  const enterRefining = useCallback(
    (dx = 0, dy = 0) => {
      const s = sessionRef.current;
      if (!s) return;
      s.isRefining = true;

      const next: LiveRefinementState = {
        input: 'pointer',
        base_mood: s.mood,
        valence_offset: s.valenceOffset,
        energy_offset: s.energyOffset,
        beyond_rim: s.beyondRim,
        originX: s.originX,
        originY: s.originY,
        dx,
        dy,
        ringTop: getCompassCenter(s.originX, s.originY, 'pointer').y - CANCEL_RIM_PX,
      };
      setLive(next);
      onRefineChange(next);
      onWakeRipple(s.originX, s.originY);
      if (typeof navigator !== 'undefined' && 'vibrate' in navigator) {
        try {
          navigator.vibrate(8);
        } catch {
          // ignore on unsupported devices
        }
      }
    },
    [onRefineChange, onWakeRipple],
  );

  const closeKeyboardRefining = () => {
    if (live?.input !== 'keyboard') return;
    setLive(null);
    onRefineChange(null);
  };

  const handleKeyDown = (mood: BaseMood) => (e: React.KeyboardEvent<HTMLButtonElement>) => {
    if (disabled || sessionRef.current) return;
    if (e.ctrlKey || e.metaKey || e.altKey) return;

    const rect = e.currentTarget.getBoundingClientRect();
    const originX = rect.left + rect.width / 2;
    const originY = rect.top + rect.height / 2;
    const current = live?.input === 'keyboard' ? live : null;

    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      // A held key would otherwise log again right after saving
      if (e.repeat) return;
      closeKeyboardRefining();
      onCommit(
        mood,
        current?.valence_offset ?? 0,
        current?.energy_offset ?? 0,
        { x: originX, y: originY },
        current !== null,
      );
      return;
    }

    if (e.key === 'Escape' && current) {
      e.preventDefault();
      closeKeyboardRefining();
      return;
    }

    const step = ARROW_STEPS[e.key];
    if (!step) return;
    e.preventDefault();

    const valence_offset = clamp((current?.valence_offset ?? 0) + step.valence, -3, 3);
    const energy_offset = clamp((current?.energy_offset ?? 0) + step.energy, -3, 3);
    const next: LiveRefinementState = {
      input: 'keyboard',
      base_mood: mood,
      valence_offset,
      energy_offset,
      beyond_rim: false,
      originX,
      originY,
      dx: valence_offset * STEP_PX,
      dy: -energy_offset * STEP_PX,
      ringTop: getCompassCenter(originX, originY, 'keyboard').y - CANCEL_RIM_PX,
    };
    setLive(next);
    onRefineChange(next);
    if (!current) onWakeRipple(originX, originY);
  };

  const handlePointerDown = (mood: BaseMood) => (e: React.PointerEvent<HTMLButtonElement>) => {
    if (disabled) return;
    if (e.button !== 0 && e.pointerType === 'mouse') return;

    e.preventDefault();
    closeKeyboardRefining();
    e.currentTarget.setPointerCapture(e.pointerId);

    const rect = e.currentTarget.getBoundingClientRect();
    const originX = rect.left + rect.width / 2;
    const originY = rect.top + rect.height / 2;

    clearHoldTimer();
    setArmedMood(mood);

    sessionRef.current = {
      pointerId: e.pointerId,
      mood,
      originX,
      originY,
      isRefining: false,
      valenceOffset: 0,
      energyOffset: 0,
      beyondRim: false,
      lastWakeAt: performance.now(),
    };

    holdTimerRef.current = setTimeout(() => {
      holdTimerRef.current = null;
      if (sessionRef.current && !sessionRef.current.isRefining) {
        enterRefining(0, 0);
      }
    }, HOLD_THRESHOLD_MS);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLButtonElement>) => {
    const s = sessionRef.current;
    if (!s || s.pointerId !== e.pointerId) return;

    const dx = e.clientX - s.originX;
    const dy = e.clientY - s.originY;
    const dist = Math.hypot(dx, dy);

    // Deliberate drag immediately enters 2D refinement rather than dropping the gesture
    if (!s.isRefining && dist >= TAP_SLOP_PX) {
      clearHoldTimer();
      enterRefining(dx, dy);
    }

    if (!s.isRefining) return;

    const beyondRim = dist > CANCEL_RIM_PX;
    const nextValence = clamp(Math.round(dx / STEP_PX), -3, 3);
    // Upward drag = positive energy (stirred/buzzing); downward = negative (still/drained)
    const nextEnergy = clamp(Math.round(-dy / STEP_PX), -3, 3);

    const detentChanged =
      nextValence !== s.valenceOffset ||
      nextEnergy !== s.energyOffset ||
      beyondRim !== s.beyondRim;

    s.valenceOffset = nextValence;
    s.energyOffset = nextEnergy;
    s.beyondRim = beyondRim;

    if (detentChanged && typeof navigator !== 'undefined' && 'vibrate' in navigator) {
      try {
        navigator.vibrate(beyondRim ? 12 : 5);
      } catch {
        // ignore
      }
    }

    const now = performance.now();
    if (!beyondRim && now - s.lastWakeAt > 180) {
      s.lastWakeAt = now;
      onWakeRipple(e.clientX, e.clientY);
    }

    const next: LiveRefinementState = {
      input: 'pointer',
      base_mood: s.mood,
      valence_offset: nextValence,
      energy_offset: nextEnergy,
      beyond_rim: beyondRim,
      originX: s.originX,
      originY: s.originY,
      dx,
      dy,
      ringTop: getCompassCenter(s.originX, s.originY, 'pointer').y - CANCEL_RIM_PX,
    };
    setLive(next);
    onRefineChange(next);
  };

  const finishGesture = (e: React.PointerEvent<HTMLButtonElement>, cancelled = false) => {
    const s = sessionRef.current;
    if (!s || s.pointerId !== e.pointerId) return;

    clearHoldTimer();
    sessionRef.current = null;
    setArmedMood(null);
    setLive(null);
    onRefineChange(null);

    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      try {
        e.currentTarget.releasePointerCapture(e.pointerId);
      } catch {
        // ignore
      }
    }

    if (cancelled) return;

    if (!s.isRefining) {
      // Quick tap commits immediately at (0, 0)
      onCommit(s.mood, 0, 0, { x: s.originX, y: s.originY }, false);
      return;
    }

    if (s.beyondRim) {
      // Let it pass — no entry persisted
      return;
    }

    // Release inside the pond ring commits refined 2D weather
    onCommit(
      s.mood,
      s.valenceOffset,
      s.energyOffset,
      { x: e.clientX || s.originX, y: e.clientY || s.originY },
      true,
    );
  };

  const compassCenter = live ? getCompassCenter(live.originX, live.originY, live.input) : null;

  // Puck visual offset clamped smoothly to the rim so it never flies wildly off-screen
  const puckOffset = live
    ? (() => {
        const dist = Math.hypot(live.dx, live.dy);
        const maxVisual = CANCEL_RIM_PX + 14;
        if (dist <= maxVisual) return { x: live.dx, y: live.dy };
        const scale = maxVisual / dist;
        return { x: live.dx * scale, y: live.dy * scale };
      })()
    : { x: 0, y: 0 };

  return (
    <>
      {/* Three resting weather anchors */}
      <div
        role="group"
        aria-label="Weather anchors"
        className="relative z-20 flex items-center justify-center gap-6 sm:gap-10"
      >
        {ANCHORS.map(({ mood, label }) => {
          const isThisActive = live?.base_mood === mood;
          const isOtherDimmed = live !== null && !isThisActive;
          const isFine = mood === 'fine';

          return (
            <div
              key={mood}
              className={`flex flex-col items-center gap-3 transition-opacity duration-300 ${
                isOtherDimmed ? 'opacity-0 pointer-events-none' : 'opacity-100'
              }`}
            >
              <div className="h-24 sm:h-[104px] flex items-center justify-center">
                <button
                  id={`anchor-${mood}`}
                  type="button"
                  aria-label={`${label} mood — tap or press Enter to log, or drag or use arrow keys to adjust mood and energy`}
                  onPointerDown={handlePointerDown(mood)}
                  onPointerMove={handlePointerMove}
                  onPointerUp={(e) => finishGesture(e, false)}
                  onPointerCancel={(e) => finishGesture(e, true)}
                  onMouseEnter={() => !live && onAnchorHover?.(mood)}
                  onMouseLeave={() => !live && onAnchorHover?.(null)}
                  onKeyDown={handleKeyDown(mood)}
                  onFocus={(e) =>
                    onKeyboardFocusChange?.(e.currentTarget.matches(':focus-visible'))
                  }
                  onBlur={(e) => {
                    // Switching windows keeps activeElement, so the adjustment survives it
                    if (document.activeElement === e.currentTarget) return;
                    onKeyboardFocusChange?.(false);
                    closeKeyboardRefining();
                  }}
                  className={`anchor-medallion relative flex items-center justify-center rounded-full focus:outline-none focus-visible:ring-2 focus-visible:ring-link/80 ${
                    isFine ? 'w-24 h-24 sm:w-[104px] sm:h-[104px]' : 'w-20 h-20 sm:w-[90px] sm:h-[90px]'
                  } ${
                    isThisActive
                      ? 'opacity-0 scale-90 pointer-events-auto'
                      : armedMood === mood
                        ? 'scale-95 border-tint/45'
                        : ''
                  }`}
                >
                  <WeatherGlyph mood={mood} />
                </button>
              </div>

              <span
                className={`text-xs tracking-[0.14em] uppercase transition-opacity duration-200 ${
                  isThisActive
                    ? 'opacity-0'
                    : isFine
                      ? 'text-ink font-semibold'
                      : 'text-ink/85 font-medium'
                }`}
              >
                {label}
              </span>
            </div>
          );
        })}
      </div>

      {/* 2D Pond Refinement Compass (active during hold-and-glide) */}
      {live && compassCenter && (
        <div
          aria-hidden="true"
          className="fixed inset-0 z-30 pointer-events-none"
        >
          <div
            className="absolute animate-ring-bloom"
            style={{
              left: compassCenter.x - CANCEL_RIM_PX,
              top: compassCenter.y - CANCEL_RIM_PX,
              width: CANCEL_RIM_PX * 2,
              height: CANCEL_RIM_PX * 2,
            }}
          >
            {/* Outer cancel rim */}
            <div
              className={`absolute inset-0 rounded-full transition-all duration-200 ${
                live.beyond_rim
                  ? 'border border-dashed border-faded/45 bg-scrim/30'
                  : 'border border-tint/28 bg-well/20'
              }`}
              style={{
                backdropFilter: 'blur(6px)',
                WebkitBackdropFilter: 'blur(6px)',
              }}
            />

            {/* Inner comfort ring (roughly ±3 step radius) */}
            <div
              className={`absolute rounded-full border transition-opacity duration-200 ${
                live.beyond_rim ? 'border-faded/15 opacity-35' : 'border-tint/20 opacity-100'
              }`}
              style={{
                left: CANCEL_RIM_PX - STEP_PX * 3.1,
                top: CANCEL_RIM_PX - STEP_PX * 3.1,
                width: STEP_PX * 6.2,
                height: STEP_PX * 6.2,
              }}
            />

            {/* Soft crosshair detent dots (-3..+3 on both axes) */}
            {[-3, -2, -1, 0, 1, 2, 3].map((step) => {
              const isActiveX = !live.beyond_rim && step === live.valence_offset;
              const isActiveY = !live.beyond_rim && step === live.energy_offset;

              return (
                <div key={step}>
                  {/* Horizontal valence detents */}
                  <span
                    className="absolute rounded-full transition-all duration-150"
                    style={{
                      left: CANCEL_RIM_PX + step * STEP_PX - (isActiveX ? 3.5 : 2),
                      top: CANCEL_RIM_PX - (isActiveX ? 3.5 : 2),
                      width: isActiveX ? 7 : 4,
                      height: isActiveX ? 7 : 4,
                      backgroundColor: isActiveX
                        ? 'rgb(var(--ink) / 0.95)'
                        : 'rgb(var(--tint) / 0.32)',
                    }}
                  />
                  {/* Vertical energy detents */}
                  {step !== 0 && (
                    <span
                      className="absolute rounded-full transition-all duration-150"
                      style={{
                        left: CANCEL_RIM_PX - (isActiveY ? 3.5 : 2),
                        top: CANCEL_RIM_PX - step * STEP_PX - (isActiveY ? 3.5 : 2),
                        width: isActiveY ? 7 : 4,
                        height: isActiveY ? 7 : 4,
                        backgroundColor: isActiveY
                          ? 'rgb(var(--ink) / 0.95)'
                          : 'rgb(var(--tint) / 0.32)',
                      }}
                    />
                  )}
                </div>
              );
            })}

            {/* Clear, high-contrast axis labels */}
            {getAxisLabels(compassCenter.x).map((label) => (
              <span
                key={label.text}
                className="absolute -translate-x-1/2 -translate-y-1/2 whitespace-nowrap text-xs font-medium tracking-wide text-ink/85"
                style={{
                  left: label.x,
                  top: label.y,
                  opacity: getAxisLabelOpacity(
                    label,
                    CANCEL_RIM_PX + puckOffset.x,
                    CANCEL_RIM_PX + puckOffset.y,
                  ),
                }}
              >
                {label.text}
              </span>
            ))}

            {/* Subtle tether from origin to active water drop */}
            <svg
              className="absolute inset-0 w-full h-full overflow-visible"
              viewBox={`0 0 ${CANCEL_RIM_PX * 2} ${CANCEL_RIM_PX * 2}`}
            >
              <line
                x1={CANCEL_RIM_PX}
                y1={CANCEL_RIM_PX}
                x2={CANCEL_RIM_PX + puckOffset.x}
                y2={CANCEL_RIM_PX + puckOffset.y}
                stroke={live.beyond_rim ? 'rgb(var(--faded) / 0.18)' : 'rgb(var(--tint) / 0.28)'}
                strokeWidth="1"
                strokeDasharray={live.beyond_rim ? '3 4' : undefined}
              />
            </svg>

            {/* Water droplet puck under pointer */}
            <div
              className={`absolute rounded-full flex items-center justify-center transition-colors duration-150 ${
                live.beyond_rim
                  ? 'border border-faded/35 bg-faded/15'
                  : 'border border-ink/65 bg-tint/20 shadow-[0_0_24px_rgb(var(--tint)/0.28)]'
              }`}
              style={{
                width: PUCK_RADIUS_PX * 2,
                height: PUCK_RADIUS_PX * 2,
                left: CANCEL_RIM_PX + puckOffset.x - PUCK_RADIUS_PX,
                top: CANCEL_RIM_PX + puckOffset.y - PUCK_RADIUS_PX,
                backdropFilter: 'blur(8px)',
              }}
            >
              <span
                className={`rounded-full transition-transform duration-150 ${
                  live.beyond_rim
                    ? 'w-2 h-2 bg-faded/45 scale-75'
                    : 'w-2.5 h-2.5 bg-ink/90 scale-100'
                }`}
              />
            </div>
          </div>
        </div>
      )}
    </>
  );
}
