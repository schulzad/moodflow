export type BaseMood = 'sad' | 'fine' | 'happy';

export type PondTheme = 'twilight' | 'mist' | 'tarn';

export interface WeatherCoordinate {
  base_mood: BaseMood;
  valence_offset: number;
  valence_score: number;
  energy_offset: number;
}

export interface WeatherNaming {
  descriptor: string;
  nuance: string;
}

export interface PondSurface {
  /** Primary horizon/sky reflection tone (hex) */
  sky_tone: string;
  /** Midwater tone (hex) */
  mid_tone: string;
  /** Deep pond floor tone (hex) */
  deep_tone: string;
  /** Specular accent shimmer tone (hex) */
  shimmer_tone: string;
  /** Subtle surface glow intensity (0.0..1.0) */
  luminance: number;
  /** Wave frequency: calm/slow near 0 and negative energy, tighter/faster when stirred */
  ripple_frequency: number;
  /** Wave amplitude: glassy near 0, slow heavy swell when drained, brisk chop when stirred */
  ripple_amplitude: number;
  /** Sky glow tone (hex); matches shimmer on dark water */
  glow_tone: string;
  /** Edge vignette tone (hex) and strength */
  vignette_tone: string;
  vignette_alpha: number;
  /** Multiplies faint band and ripple opacity so strokes stay visible on light water */
  stroke_gain: number;
}

export interface ObservationEntry {
  id: string;
  schema_version: 2;
  timestamp: string;
  base_mood: BaseMood;
  valence_offset: number;
  valence_score: number;
  energy_offset: number;
  descriptor: string;
  nuance?: string;
  whisper?: string;
}

export const MOOD_LABELS: Record<BaseMood, string> = {
  sad: 'Cloudy',
  fine: 'Fine',
  happy: 'Bright',
};

const BASE_SCORES: Record<BaseMood, number> = {
  sad: 0,
  fine: 5,
  happy: 10,
};

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

/**
 * Maps a weather anchor to its internal valence center.
 */
export function calculate_base_score(base_mood: BaseMood): number {
  return BASE_SCORES[base_mood];
}

/**
 * Combines a base anchor with horizontal valence offset and vertical energy offset
 * into a clamped 2D weather coordinate while preserving anchor provenance.
 */
export function apply_weather_offset(
  base_mood: BaseMood,
  valence_offset: number,
  energy_offset: number,
): WeatherCoordinate {
  const base = calculate_base_score(base_mood);
  // Adding 0 turns -0 into 0; Firestore stores -0 as a double, which the rules reject
  const clampedV = clamp(Math.round(valence_offset), -3, 3) + 0;
  const clampedE = clamp(Math.round(energy_offset), -3, 3) + 0;
  const valence_score = clamp(base + clampedV, -3, 13);

  return {
    base_mood,
    valence_offset: clampedV,
    valence_score,
    energy_offset: clampedE,
  };
}

/**
 * Maps a 2D observation (including anchor provenance) to calm, non-judgmental
 * observational language.
 */
export function name_the_weather(
  base_mood: BaseMood,
  valence_offset: number,
  energy_offset: number,
): WeatherNaming {
  const coord = apply_weather_offset(base_mood, valence_offset, energy_offset);
  const { valence_score: v, valence_offset: vo, energy_offset: e } = coord;

  let descriptor: string;

  if (vo === 0 && e === 0) {
    descriptor = MOOD_LABELS[base_mood];
  } else if (e >= 2) {
    // High energy / stirred / restless
    if (v <= 1) {
      descriptor = e === 3 ? 'Squall' : 'On edge';
    } else if (v <= 3) {
      descriptor = 'Restless';
    } else if (v <= 6) {
      descriptor = e === 3 ? 'Stirred' : 'Alert';
    } else if (v <= 9) {
      descriptor = 'Lively';
    } else {
      descriptor = e === 3 ? 'Electric' : 'Buzzing';
    }
  } else if (e <= -2) {
    // Low energy / drained / deep still
    if (v <= 1) {
      descriptor = e === -3 ? 'Sunk' : 'Drained';
    } else if (v <= 3) {
      descriptor = 'Weary';
    } else if (v <= 6) {
      descriptor = e === -3 ? 'Deep still' : 'Quiet';
    } else if (v <= 9) {
      descriptor = 'Soft warmth';
    } else {
      descriptor = 'Peaceful';
    }
  } else {
    // Calm / glassy surface band (-1..1)
    if (v < 0) descriptor = 'Stormy';
    else if (v <= 2) descriptor = 'Cloudy';
    else if (v <= 4) descriptor = 'Hazy';
    else if (v === 5) descriptor = 'Fine';
    else if (v <= 7) descriptor = 'Clear';
    else if (v <= 9) descriptor = 'Warm';
    else if (v === 10) descriptor = 'Bright';
    else descriptor = 'Radiant';
  }

  // Provenance and surface stillness nuance — preserves distinct meaning across overlaps
  const parts: string[] = [];

  if (base_mood === 'sad' && vo > 0) {
    parts.push(vo >= 2 ? 'cloudy, lifting a little' : 'a touch lighter');
  } else if (base_mood === 'sad' && vo < 0) {
    parts.push('deep weather');
  } else if (base_mood === 'fine' && vo < 0) {
    parts.push('steady, leaning low');
  } else if (base_mood === 'fine' && vo > 0) {
    parts.push('steady, leaning bright');
  } else if (base_mood === 'happy' && vo < 0) {
    parts.push('quietly bright');
  } else if (base_mood === 'happy' && vo > 0) {
    parts.push('open sky');
  }

  if (e === 1) {
    parts.push('a light breeze');
  } else if (e === -1) {
    parts.push('unhurried');
  } else if (e >= 2 && parts.length === 0) {
    parts.push(e === 3 ? 'wind across the water' : 'surface moving');
  } else if (e <= -2 && parts.length === 0) {
    parts.push(e === -3 ? 'low tide' : 'barely a ripple');
  } else if (e === 0 && vo === 0) {
    if (base_mood === 'fine') parts.push('glassy calm');
    else if (base_mood === 'sad') parts.push('overcast water');
    else parts.push('clear light');
  }

  return {
    descriptor,
    nuance: parts.join(' · '),
  };
}

// Color interpolation utilities for the pond surface
interface Rgb {
  r: number;
  g: number;
  b: number;
}

function hexToRgb(hex: string): Rgb {
  const clean = hex.replace('#', '');
  return {
    r: parseInt(clean.slice(0, 2), 16),
    g: parseInt(clean.slice(2, 4), 16),
    b: parseInt(clean.slice(4, 6), 16),
  };
}

function rgbToHex({ r, g, b }: Rgb): string {
  const toHex = (n: number) => clamp(Math.round(n), 0, 255).toString(16).padStart(2, '0');
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

function mixColor(a: string, b: string, t: number): string {
  const k = clamp(t, 0, 1);
  const ca = hexToRgb(a);
  const cb = hexToRgb(b);
  return rgbToHex({
    r: ca.r + (cb.r - ca.r) * k,
    g: ca.g + (cb.g - ca.g) * k,
    b: ca.b + (cb.b - ca.b) * k,
  });
}

interface PaletteStop {
  v: number;
  deep: string;
  mid: string;
  sky: string;
  shimmer: string;
  lum: number;
}

interface PondPalette {
  /** Water and sky stops from heaviest (-3) through still pond (5) to brightest (13) */
  stops: PaletteStop[];
  /** Positive energy pulls shimmer toward this tone so stirred water stands out */
  stirred_shimmer: string;
  /** Overrides the shimmer tone for the sky glow, which must stay light on light water */
  glow?: string;
  vignette: string;
  vignette_alpha: number;
  stroke_gain: number;
}

const POND_PALETTES: Record<PondTheme, PondPalette> = {
  twilight: {
    stops: [
      { v: -3, deep: '#070e19', mid: '#0f1c2e', sky: '#22334a', shimmer: '#6b84a3', lum: 0.22 },
      { v: 0,  deep: '#091322', mid: '#132338', sky: '#2c445e', shimmer: '#7c9cb8', lum: 0.34 },
      { v: 5,  deep: '#0b1b2b', mid: '#143047', sky: '#2d5773', shimmer: '#9bc0d4', lum: 0.50 },
      { v: 10, deep: '#0d2336', mid: '#19435c', sky: '#4d8294', shimmer: '#e2cc9c', lum: 0.72 },
      { v: 13, deep: '#112a3d', mid: '#21546b', sky: '#7aa5a8', shimmer: '#f3dfb0', lum: 0.88 },
    ],
    stirred_shimmer: '#f6f2e8',
    vignette: '#040b14',
    vignette_alpha: 0.34,
    stroke_gain: 1,
  },
  mist: {
    stops: [
      { v: -3, deep: '#b8c8d1', mid: '#c3d1d9', sky: '#cfdbe2', shimmer: '#3b5163', lum: 0.22 },
      { v: 0,  deep: '#c6d4da', mid: '#d0dce1', sky: '#dae4e8', shimmer: '#3d5a6d', lum: 0.34 },
      { v: 5,  deep: '#d7e3e6', mid: '#dfe9eb', sky: '#e7eff0', shimmer: '#396577', lum: 0.50 },
      { v: 10, deep: '#dfe5e0', mid: '#e7eae1', sky: '#eeede1', shimmer: '#7d6438', lum: 0.72 },
      { v: 13, deep: '#e3e5dd', mid: '#ebe8db', sky: '#f2ebd9', shimmer: '#8a6224', lum: 0.88 },
    ],
    stirred_shimmer: '#1c3442',
    glow: '#fbf9f1',
    vignette: '#5f7f90',
    vignette_alpha: 0.12,
    stroke_gain: 1.7,
  },
  tarn: {
    stops: [
      { v: -3, deep: '#081310', mid: '#11211c', sky: '#1e332c', shimmer: '#78917f', lum: 0.22 },
      { v: 0,  deep: '#0a1814', mid: '#142a23', sky: '#253f36', shimmer: '#8ca792', lum: 0.34 },
      { v: 5,  deep: '#0c1d18', mid: '#1a382e', sky: '#2b4c41', shimmer: '#abc7a8', lum: 0.50 },
      { v: 10, deep: '#10251d', mid: '#234a39', sky: '#507a66', shimmer: '#dccb8c', lum: 0.72 },
      { v: 13, deep: '#132820', mid: '#2c5a45', sky: '#6e9681', shimmer: '#ecdb9c', lum: 0.88 },
    ],
    stirred_shimmer: '#f6f2e0',
    vignette: '#04100c',
    vignette_alpha: 0.34,
    stroke_gain: 1,
  },
};

/**
 * Translates internal 2D weather coordinates into visual pond parameters
 * so the canvas and tide ribbon reflect the observation directly.
 */
export function derive_pond_surface(
  valence_score: number,
  energy_offset: number,
  theme: PondTheme = 'twilight',
): PondSurface {
  const palette = POND_PALETTES[theme];
  const stops = palette.stops;
  const v = clamp(valence_score, -3, 13);
  const e = clamp(energy_offset, -3, 3);

  let lower = stops[0];
  let upper = stops[stops.length - 1];

  for (let i = 0; i < stops.length - 1; i++) {
    if (v >= stops[i].v && v <= stops[i + 1].v) {
      lower = stops[i];
      upper = stops[i + 1];
      break;
    }
  }

  const span = upper.v - lower.v || 1;
  const t = (v - lower.v) / span;

  const deep_tone = mixColor(lower.deep, upper.deep, t);
  const mid_tone = mixColor(lower.mid, upper.mid, t);
  let sky_tone = mixColor(lower.sky, upper.sky, t);
  let shimmer_tone = mixColor(lower.shimmer, upper.shimmer, t);
  let luminance = lower.lum + (upper.lum - lower.lum) * t;

  // Energy subtly tints surface brightness: drained cools/dims slightly, stirred strengthens specular glints
  if (e < 0) {
    const dim = (Math.abs(e) / 3) * 0.2;
    sky_tone = mixColor(sky_tone, deep_tone, dim);
    luminance = clamp(luminance - dim * 0.35, 0.14, 0.95);
  } else if (e > 0) {
    const lift = (e / 3) * 0.18;
    shimmer_tone = mixColor(shimmer_tone, palette.stirred_shimmer, lift);
    luminance = clamp(luminance + lift * 0.3, 0.14, 0.98);
  }

  // Frequency & amplitude physics
  // 0 => glassy calm; <0 => slow heavy swell; >0 => brisk fine chop
  const ripple_frequency =
    e === 0 ? 0.55 : e > 0 ? 0.65 + e * 0.48 : Math.max(0.22, 0.52 + e * 0.1);

  const ripple_amplitude =
    e === 0 ? 0.16 : e > 0 ? 0.24 + e * 0.24 : 0.22 + Math.abs(e) * 0.16;

  return {
    sky_tone,
    mid_tone,
    deep_tone,
    shimmer_tone,
    luminance,
    ripple_frequency,
    ripple_amplitude,
    glow_tone: palette.glow ?? shimmer_tone,
    vignette_tone: palette.vignette,
    vignette_alpha: palette.vignette_alpha,
    stroke_gain: palette.stroke_gain,
  };
}

export interface SettleResponse {
  tier: 'savor' | 'rest' | 'breathe' | 'steady' | 'plain';
  /** Plain text, not a control */
  message?: string;
  /** Label of the button that opens the whisper input */
  note_prompt?: string;
  offer_breath: boolean;
}

/**
 * Chooses what the post-save settle strip offers. Mood is checked before energy so
 * Peaceful and Buzzing are savored. `refined` is false for taps and plain Enter/Space logs,
 * where energy 0 means unknown rather than steady.
 */
export function choose_settle_response(
  valence_score: number,
  energy_offset: number,
  refined: boolean,
): SettleResponse {
  if (valence_score >= 7) {
    return {
      tier: 'savor',
      note_prompt: 'Keep one small detail from right now…',
      offer_breath: false,
    };
  }
  if (energy_offset <= -2) {
    return {
      tier: 'rest',
      message: 'Noted. Nothing else needed right now.',
      offer_breath: false,
    };
  }
  if (energy_offset >= 2) {
    return {
      tier: 'breathe',
      note_prompt: 'What has your attention right now?…',
      offer_breath: true,
    };
  }
  if (refined && valence_score >= 4 && valence_score <= 6) {
    return {
      tier: 'steady',
      note_prompt: 'Anything helping things feel steady?…',
      offer_breath: false,
    };
  }
  return { tier: 'plain', note_prompt: 'Add a short note…', offer_breath: false };
}

/** Matches the ring's axis labels, "Low energy" and "Energized" */
export function getEnergyLabel(energy_offset: number): string {
  if (energy_offset <= -2) return 'Low';
  if (energy_offset === -1) return 'Slightly low';
  if (energy_offset === 0) return 'Even';
  if (energy_offset === 1) return 'Slightly energized';
  return 'Energized';
}
