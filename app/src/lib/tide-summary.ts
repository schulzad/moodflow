import type { ObservationEntry } from './weather';

export interface TideSummary {
  headline: string;
  dominant_weather: string;
  common_words: string[];
  brighter_note?: string;
  brighter_note_entry_id?: string;
  brighter_note_label?: string;
  count: number;
}

function formatWordList(words: string[]): string {
  if (words.length === 0) return 'Varied';
  if (words.length === 1) return words[0];
  if (words.length === 2) return `${words[0]} and ${words[1]}`;
  return `${words.slice(0, -1).join(', ')}, and ${words[words.length - 1]}`;
}

function localDayKey(date: Date, dayFormat: Intl.DateTimeFormat): string {
  return dayFormat.format(date);
}

function localHour(date: Date, hourFormat: Intl.DateTimeFormat): number {
  return Number(hourFormat.format(date)) % 24;
}

function formatDayPart(
  date: Date,
  weekdayFormat: Intl.DateTimeFormat,
  hourFormat: Intl.DateTimeFormat,
): string {
  const weekday = weekdayFormat.format(date);
  const hour = localHour(date, hourFormat);
  const part =
    hour < 12 ? 'morning' : hour < 17 ? 'afternoon' : hour < 21 ? 'evening' : 'night';
  return `${weekday} ${part}`;
}

function averageValence(entries: ObservationEntry[]): number {
  return entries.reduce((sum, e) => sum + e.valence_score, 0) / entries.length;
}

/**
 * Composes an honest, observational, non-evaluative weather summary over a slice of entries.
 * - Uses final valence_score after dragging: < 5 cloudier, 5 middle (Fine), > 5 brighter.
 * - Surfaces tied common weather words cleanly without fabricating a winner.
 * - Mentions an evening shift only when backed by consistent multi-day evidence.
 * - Optionally surfaces a quiet note from a brighter moment, in the user's own words.
 * - Never estimates duration between entries or displays numeric grades/counts.
 */
export function summarize_tide(entries: ObservationEntry[], timeZone?: string): TideSummary {
  const tzOpts = timeZone ? { timeZone } : {};
  const dayFormat = new Intl.DateTimeFormat('en-CA', {
    ...tzOpts,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  });
  const hourFormat = new Intl.DateTimeFormat('en-US', {
    ...tzOpts,
    hour: '2-digit',
    hourCycle: 'h23',
  });
  const weekdayFormat = new Intl.DateTimeFormat('en-US', {
    ...tzOpts,
    weekday: 'long',
  });

  const valid = entries
    .filter((e) => Number.isFinite(Date.parse(e.timestamp)) && Number.isFinite(e.valence_score))
    .slice()
    .sort((a, b) => Date.parse(a.timestamp) - Date.parse(b.timestamp));

  if (valid.length === 0) {
    return {
      headline: 'No entries in this window yet.',
      dominant_weather: 'Unlogged',
      common_words: [],
      count: 0,
    };
  }

  const pickBrighterNote = (
    list: ObservationEntry[],
    allBrighter: boolean,
  ): Pick<TideSummary, 'brighter_note' | 'brighter_note_entry_id' | 'brighter_note_label'> => {
    let best: ObservationEntry | null = null;
    for (const e of list) {
      const note = e.whisper?.trim();
      if (!note || e.valence_score <= 5) continue;
      if (
        !best ||
        e.valence_score > best.valence_score ||
        (e.valence_score === best.valence_score &&
          Date.parse(e.timestamp) >= Date.parse(best.timestamp))
      ) {
        best = e;
      }
    }
    if (!best || !best.whisper?.trim()) return {};
    return {
      brighter_note: best.whisper.trim(),
      brighter_note_entry_id: best.id,
      brighter_note_label: allBrighter ? 'From your notes' : 'A bright moment, in your words',
    };
  };

  if (valid.length === 1) {
    const only = valid[0];
    return {
      headline: `One moment logged—${only.descriptor.toLowerCase()} on ${formatDayPart(
        new Date(only.timestamp),
        weekdayFormat,
        hourFormat,
      )}.`,
      dominant_weather: only.descriptor,
      common_words: [only.descriptor],
      ...pickBrighterNote(valid, only.valence_score > 5),
      count: 1,
    };
  }

  let lower = 0;
  let middle = 0;
  let brighter = 0;
  const descriptorCounts = new Map<string, number>();

  for (const e of valid) {
    if (e.valence_score < 5) lower++;
    else if (e.valence_score === 5) middle++;
    else brighter++;

    descriptorCounts.set(e.descriptor, (descriptorCounts.get(e.descriptor) ?? 0) + 1);
  }

  const n = valid.length;
  let maxCount = 0;
  for (const count of descriptorCounts.values()) {
    if (count > maxCount) maxCount = count;
  }

  const topWords = Array.from(descriptorCounts.entries())
    .filter(([, count]) => count === maxCount)
    .map(([name]) => name);

  const commonWords = maxCount >= 2 && topWords.length <= 3 ? topWords : [];
  const dominantWeather = commonWords.length > 0 ? formatWordList(commonWords) : 'Varied';

  let opening: string;
  if (lower > n / 2) {
    opening =
      lower === n
        ? 'Every moment in this stretch leaned toward cloudier weather.'
        : brighter > 0
          ? 'Mostly cloudier weather, with some brighter moments.'
          : 'Mostly cloudier weather.';
  } else if (brighter > n / 2) {
    opening =
      brighter === n
        ? 'Every moment in this stretch leaned toward brighter weather.'
        : lower > 0
          ? 'Mostly brighter weather, with some cloudier moments.'
          : 'Mostly brighter weather.';
  } else if (middle > n / 2) {
    opening =
      lower > 0 && brighter > 0
        ? 'Mostly in the middle, with some moments on either side.'
        : lower > 0
          ? 'Mostly in the middle, with some cloudier moments.'
          : brighter > 0
            ? 'Mostly in the middle, with some brighter moments.'
            : 'Every moment in this stretch was in the middle.';
  } else if (lower > 0 && brighter > 0) {
    opening =
      middle > 0
        ? 'A mix of cloudier and brighter moments, along with some in the middle.'
        : 'A mix of cloudier and brighter moments.';
  } else {
    opening = `A mix of ${lower > 0 ? 'cloudier' : 'brighter'} moments and moments in the middle.`;
  }

  // Conservative daytime (06:00..16:59) vs evening (17:00..23:59) rhythm check
  const daytime: Array<{ entry: ObservationEntry; day: string }> = [];
  const evening: Array<{ entry: ObservationEntry; day: string }> = [];

  for (const e of valid) {
    const d = new Date(e.timestamp);
    const h = localHour(d, hourFormat);
    if (h >= 6 && h < 17) {
      daytime.push({ entry: e, day: localDayKey(d, dayFormat) });
    } else if (h >= 17) {
      evening.push({ entry: e, day: localDayKey(d, dayFormat) });
    }
  }

  let timing = '';
  const daytimeDays = new Set(daytime.map((item) => item.day));
  const eveningDays = new Set(evening.map((item) => item.day));

  if (
    daytime.length >= 4 &&
    evening.length >= 4 &&
    daytimeDays.size >= 3 &&
    eveningDays.size >= 3
  ) {
    const diff =
      averageValence(evening.map((i) => i.entry)) - averageValence(daytime.map((i) => i.entry));
    if (Math.abs(diff) >= 2) {
      const sign = Math.sign(diff);
      let comparable = 0;
      let consistent = 0;

      for (const dayKey of daytimeDays) {
        if (!eveningDays.has(dayKey)) continue;
        const dayItems = daytime.filter((i) => i.day === dayKey).map((i) => i.entry);
        const eveItems = evening.filter((i) => i.day === dayKey).map((i) => i.entry);
        if (dayItems.length > 0 && eveItems.length > 0) {
          comparable++;
          if ((averageValence(eveItems) - averageValence(dayItems)) * sign > 0) {
            consistent++;
          }
        }
      }

      if (comparable >= 3 && consistent / comparable >= 0.7) {
        timing =
          diff < 0
            ? ' Evening moments tended to be lower than earlier ones.'
            : ' Evening moments tended to be brighter than earlier ones.';
      }
    }
  }

  return {
    headline: opening + timing,
    dominant_weather: dominantWeather,
    common_words: commonWords,
    ...pickBrighterNote(valid, brighter === n),
    count: n,
  };
}
