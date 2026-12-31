import { THEME_OPTIONS, type ThemePreference } from '../lib/theme';
import type { PondTheme } from '../lib/weather';

function ThemeGlyph({ preference }: { preference: ThemePreference }) {
  return (
    <svg
      viewBox="0 0 20 20"
      className="w-[18px] h-[18px]"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.5"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {preference === 'twilight' && <path d="M15.8 12A6.6 6.6 0 0 1 8 4.2a6.6 6.6 0 1 0 7.8 7.8Z" />}
      {preference === 'mist' && (
        <>
          <path d="M6 10.5a4 4 0 0 1 8 0" />
          <path d="M10 3v1.6M4.4 5.4l1.1 1.1M15.6 5.4l-1.1 1.1" />
          <path d="M3 13.2h14M5.5 16.2h9" />
        </>
      )}
      {preference === 'tarn' && <path d="M10 3 5.5 9H8l-3.5 5h11L12 9h2.5L10 3ZM10 14v3" />}
      {preference === 'auto' && (
        <>
          <circle cx="10" cy="10" r="6.2" />
          <path d="M10 3.8a6.2 6.2 0 0 1 0 12.4Z" fill="currentColor" />
        </>
      )}
    </svg>
  );
}

interface ThemeControlProps {
  preference: ThemePreference;
  onSelect: (preference: ThemePreference) => void;
}

export function ThemeCycleButton({ preference, onSelect }: ThemeControlProps) {
  const index = THEME_OPTIONS.findIndex((o) => o.id === preference);
  const next = THEME_OPTIONS[(index + 1) % THEME_OPTIONS.length];
  const label = `Theme: ${THEME_OPTIONS[index].name} — switch to ${next.name}`;

  return (
    <button
      id="theme-cycle-btn"
      type="button"
      onClick={() => onSelect(next.id)}
      aria-label={label}
      title={label}
      className="pond-glass w-[38px] h-[38px] shrink-0 rounded-full inline-flex items-center justify-center text-ink/90 hover:text-ink-strong hover:border-tint/35 transition-colors"
    >
      <ThemeGlyph preference={preference} />
    </button>
  );
}

export function AppearancePicker({
  preference,
  theme,
  onSelect,
}: ThemeControlProps & { theme: PondTheme }) {
  return (
    <fieldset className="rounded-2xl border border-tint/15 bg-tint/[0.045] p-4">
      <legend className="sr-only">Appearance</legend>
      <h3 aria-hidden="true" className="text-sm font-semibold text-ink">
        Appearance
      </h3>
      <div className="grid grid-cols-1 min-[420px]:grid-cols-2 gap-2 mt-3">
        {THEME_OPTIONS.map((option) => (
          <label
            key={option.id}
            className="min-h-[44px] px-3 py-2 rounded-xl flex items-center gap-3 cursor-pointer text-ink border border-tint/15 hover:bg-tint/10 has-[:checked]:bg-tint/20 has-[:checked]:border-tint/45 has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-link/80 transition-colors"
          >
            <input
              type="radio"
              name="pond-theme"
              value={option.id}
              checked={preference === option.id}
              onChange={() => onSelect(option.id)}
              className="sr-only forced-colors:not-sr-only"
            />
            <span className="shrink-0">
              <ThemeGlyph preference={option.id} />
            </span>
            <span className="min-w-0">
              <span className="block text-xs font-medium">{option.name}</span>
              <span className="block text-xs text-ink-soft/80 mt-0.5">
                {option.id === 'auto' && preference === 'auto'
                  ? `${option.hint}. Now: ${THEME_OPTIONS.find((o) => o.id === theme)?.name}`
                  : option.hint}
              </span>
            </span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
