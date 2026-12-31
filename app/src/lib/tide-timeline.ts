import type { ObservationEntry } from './weather';

/**
 * Observations separated by more than 18 hours do not form a continuous tide line.
 * "An unobserved pond has unknown weather."
 */
export const UNOBSERVED_GAP_THRESHOLD_MS = 18 * 60 * 60 * 1000;

export interface TideTimelinePoint {
  entry: ObservationEntry;
  index: number;
  epochMs: number;
  /** Normalized horizontal coordinate in [0, 1]. */
  normX: number;
  segmentIndex: number;
}

export interface TideGap {
  index: number;
  startNormX: number;
  endNormX: number;
  startIso: string;
  endIso: string;
  durationMs: number;
}

export interface TideTimeline {
  points: TideTimelinePoint[];
  segments: TideTimelinePoint[][];
  gaps: TideGap[];
}

export type TimelineSample =
  | {
      kind: 'observed';
      point: TideTimelinePoint;
      scrubNormX: number;
    }
  | {
      kind: 'unobserved';
      gap: TideGap;
      scrubNormX: number;
    };

export type ReplayStop =
  | {
      kind: 'observed';
      point: TideTimelinePoint;
      normX: number;
    }
  | {
      kind: 'unobserved';
      gap: TideGap;
      normX: number;
    };

export function parseEpochMs(iso: string): number {
  const ms = new Date(iso).getTime();
  return Number.isNaN(ms) ? 0 : ms;
}

/**
 * Builds horizontal coordinates, discrete observed segments, and explicit unobserved gaps
 * from chronological observations. Never interpolates a curve across gaps > gapThresholdMs.
 */
export function buildTideTimeline(
  entries: ObservationEntry[],
  gapThresholdMs: number = UNOBSERVED_GAP_THRESHOLD_MS,
): TideTimeline {
  if (entries.length === 0) {
    return { points: [], segments: [], gaps: [] };
  }

  const times = entries.map((e) => parseEpochMs(e.timestamp));
  const minT = times[0];
  const maxT = times[times.length - 1];
  const rangeT = maxT - minT;

  const normXs = entries.map((_, idx) => {
    if (entries.length === 1) return 0.5;
    if (rangeT < 60_000) return idx / (entries.length - 1);
    const timeRatio = (times[idx] - minT) / rangeT;
    const idxRatio = idx / (entries.length - 1);
    return timeRatio * 0.72 + idxRatio * 0.28;
  });

  const points: TideTimelinePoint[] = [];
  const segments: TideTimelinePoint[][] = [];
  const gaps: TideGap[] = [];

  let currentSegment: TideTimelinePoint[] = [];

  for (let i = 0; i < entries.length; i++) {
    if (i > 0) {
      const deltaMs = times[i] - times[i - 1];
      if (deltaMs > gapThresholdMs) {
        if (currentSegment.length > 0) {
          segments.push(currentSegment);
          currentSegment = [];
        }
        gaps.push({
          index: gaps.length,
          startNormX: normXs[i - 1],
          endNormX: normXs[i],
          startIso: entries[i - 1].timestamp,
          endIso: entries[i].timestamp,
          durationMs: deltaMs,
        });
      }
    }

    const pt: TideTimelinePoint = {
      entry: entries[i],
      index: i,
      epochMs: times[i],
      normX: normXs[i],
      segmentIndex: segments.length,
    };
    points.push(pt);
    currentSegment.push(pt);
  }

  if (currentSegment.length > 0) {
    segments.push(currentSegment);
  }

  return { points, segments, gaps };
}

/**
 * Samples a timeline at normalized x in [0, 1].
 * Inside an unobserved gap's interior, explicitly returns kind='unobserved' instead of
 * fabricating an intermediate mood; near or over observed points, snaps to the nearest entry.
 */
export function sampleTimelineAt(
  timeline: TideTimeline,
  rawNormX: number,
): TimelineSample | null {
  if (timeline.points.length === 0) return null;
  const normX = Math.max(0, Math.min(1, rawNormX));

  for (const gap of timeline.gaps) {
    const width = gap.endNormX - gap.startNormX;
    if (width <= 0) continue;
    const edgeSnap = Math.min(0.032, width * 0.24);
    if (normX > gap.startNormX + edgeSnap && normX < gap.endNormX - edgeSnap) {
      return {
        kind: 'unobserved',
        gap,
        scrubNormX: normX,
      };
    }
  }

  let nearest = timeline.points[0];
  let bestDist = Math.abs(nearest.normX - normX);
  for (let i = 1; i < timeline.points.length; i++) {
    const d = Math.abs(timeline.points[i].normX - normX);
    if (d < bestDist) {
      bestDist = d;
      nearest = timeline.points[i];
    }
  }

  return {
    kind: 'observed',
    point: nearest,
    scrubNormX: normX,
  };
}

/**
 * Builds the ordered replay stop sequence: each observed moment in chronological order,
 * with explicit unobserved gap pauses inserted wherever a gap separates two segments.
 */
export function buildReplayStops(timeline: TideTimeline): ReplayStop[] {
  if (timeline.points.length === 0) return [];
  const stops: ReplayStop[] = [];
  let gapCursor = 0;

  for (let s = 0; s < timeline.segments.length; s++) {
    if (s > 0 && gapCursor < timeline.gaps.length) {
      const gap = timeline.gaps[gapCursor++];
      stops.push({
        kind: 'unobserved',
        gap,
        normX: (gap.startNormX + gap.endNormX) / 2,
      });
    }
    for (const pt of timeline.segments[s]) {
      stops.push({
        kind: 'observed',
        point: pt,
        normX: pt.normX,
      });
    }
  }

  return stops;
}

export function buildSegmentSvgPaths(
  segment: TideTimelinePoint[],
  toX: (normX: number) => number,
  toY: (energyOffset: number) => number,
  bottomY: number,
): { strokePath: string; areaPath: string } {
  if (segment.length < 2) {
    return { strokePath: '', areaPath: '' };
  }
  const firstX = toX(segment[0].normX);
  const firstY = toY(segment[0].entry.energy_offset);
  let strokePath = `M ${firstX.toFixed(1)} ${firstY.toFixed(1)}`;
  for (let i = 0; i < segment.length - 1; i++) {
    const x0 = toX(segment[i].normX);
    const y0 = toY(segment[i].entry.energy_offset);
    const x1 = toX(segment[i + 1].normX);
    const y1 = toY(segment[i + 1].entry.energy_offset);
    const cx = (x0 + x1) / 2;
    strokePath += ` C ${cx.toFixed(1)} ${y0.toFixed(1)}, ${cx.toFixed(1)} ${y1.toFixed(1)}, ${x1.toFixed(1)} ${y1.toFixed(1)}`;
  }
  const lastX = toX(segment[segment.length - 1].normX);
  const areaPath = `${strokePath} L ${lastX.toFixed(1)} ${bottomY.toFixed(1)} L ${firstX.toFixed(1)} ${bottomY.toFixed(1)} Z`;
  return { strokePath, areaPath };
}

export function formatGapRange(startIso: string, endIso: string): string {
  const start = new Date(startIso);
  const end = new Date(endIso);
  const opts: Intl.DateTimeFormatOptions = { month: 'short', day: 'numeric' };
  if (start.getFullYear() !== end.getFullYear()) {
    opts.year = 'numeric';
  }
  const a = start.toLocaleDateString(undefined, opts);
  const b = end.toLocaleDateString(undefined, opts);
  return a === b ? a : `${a} – ${b}`;
}
