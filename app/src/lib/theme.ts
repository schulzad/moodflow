import { useCallback, useEffect, useState } from 'react';
import type { PondTheme } from './weather';

export type ThemePreference = PondTheme | 'auto';

export const THEME_STORAGE_KEY = 'mood_theme';

/** Cycle order for the top-bar icon and display order for the Appearance picker */
export const THEME_OPTIONS: { id: ThemePreference; name: string; hint: string }[] = [
  { id: 'twilight', name: 'Twilight Pond', hint: 'Deep slate-blue water' },
  { id: 'mist', name: 'Morning Mist', hint: 'Pale daylight water' },
  { id: 'tarn', name: 'Forest Tarn', hint: 'Dark moss and cedar' },
  { id: 'auto', name: 'Auto', hint: 'Mist by day in light mode, Twilight otherwise' },
];

const DAY_START_HOUR = 7;
const DAY_END_HOUR = 19;
const DARK_SCHEME_QUERY = '(prefers-color-scheme: dark)';

/** The inline script in index.html repeats this rule for first paint; keep them in step. */
export function resolve_pond_theme(
  preference: ThemePreference,
  prefers_dark: boolean,
  local_hour: number,
): PondTheme {
  if (preference !== 'auto') return preference;
  const daytime = local_hour >= DAY_START_HOUR && local_hour < DAY_END_HOUR;
  return daytime && !prefers_dark ? 'mist' : 'twilight';
}

export function read_theme_preference(): ThemePreference {
  try {
    const stored = localStorage.getItem(THEME_STORAGE_KEY);
    return THEME_OPTIONS.find((o) => o.id === stored)?.id ?? 'twilight';
  } catch {
    return 'twilight';
  }
}

export function persist_theme_preference(preference: ThemePreference): boolean {
  try {
    localStorage.setItem(THEME_STORAGE_KEY, preference);
    return true;
  } catch {
    return false;
  }
}

function resolveNow(preference: ThemePreference): PondTheme {
  return resolve_pond_theme(
    preference,
    window.matchMedia(DARK_SCHEME_QUERY).matches,
    new Date().getHours(),
  );
}

function msUntilDaylightChange(): number {
  const now = new Date();
  const next = new Date(now);
  const hour = now.getHours();
  if (hour >= DAY_END_HOUR) next.setDate(next.getDate() + 1);
  next.setHours(hour >= DAY_START_HOUR && hour < DAY_END_HOUR ? DAY_END_HOUR : DAY_START_HOUR, 0, 0, 0);
  return next.getTime() - now.getTime() + 1000;
}

export function usePondTheme() {
  const [preference, setPreference] = useState<ThemePreference>(read_theme_preference);
  const [theme, setTheme] = useState<PondTheme>(() => resolveNow(preference));

  const selectTheme = useCallback((next: ThemePreference) => {
    persist_theme_preference(next);
    setPreference(next);
    setTheme(resolveNow(next));
  }, []);

  useEffect(() => {
    if (preference !== 'auto') return;
    const media = window.matchMedia(DARK_SCHEME_QUERY);
    let timer: ReturnType<typeof setTimeout>;
    const refresh = () => {
      clearTimeout(timer);
      setTheme(resolveNow('auto'));
      timer = setTimeout(refresh, msUntilDaylightChange());
    };
    // Timers pause while a phone sleeps, so check again on return
    const onVisible = () => {
      if (document.visibilityState === 'visible') refresh();
    };
    refresh();
    media.addEventListener('change', refresh);
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      clearTimeout(timer);
      media.removeEventListener('change', refresh);
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, [preference]);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    const background = getComputedStyle(document.documentElement).backgroundColor;
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', background);
  }, [theme]);

  return { preference, theme, selectTheme };
}
