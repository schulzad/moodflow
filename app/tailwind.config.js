/** @type {import('tailwindcss').Config} */
module.exports = {
  content: ['./index.html', './src/**/*.{js,ts,jsx,tsx}'],
  theme: {
    extend: {
      colors: {
        "ink": "rgb(var(--ink) / <alpha-value>)",
        "ink-strong": "rgb(var(--ink-strong) / <alpha-value>)",
        "ink-soft": "rgb(var(--ink-soft) / <alpha-value>)",
        "link": "rgb(var(--link) / <alpha-value>)",
        "tint": "rgb(var(--tint) / <alpha-value>)",
        "well": "rgb(var(--well) / <alpha-value>)",
        "scrim": "rgb(var(--scrim) / <alpha-value>)",
        "faded": "rgb(var(--faded) / <alpha-value>)",
        "sunlight": "rgb(var(--sunlight) / <alpha-value>)",
        "synced": "rgb(var(--synced) / <alpha-value>)",
        "danger-ink": "rgb(var(--danger-ink) / <alpha-value>)",
        "danger-well": "rgb(var(--danger-well) / <alpha-value>)",
        "danger-line": "rgb(var(--danger-line) / <alpha-value>)",
      },
      borderRadius: {
        xl: "calc(var(--radius) + 4px)",
      },
    },
  },
  plugins: [],
}
