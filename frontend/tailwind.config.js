/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        // Every token below resolves through a CSS variable (see src/index.css), so switching
        // document.documentElement[data-theme] between 'dark' and 'light' re-themes the whole
        // app — every existing text-slate-*, bg-ink-*, etc. class — without touching page code.
        // Override the built-in slate scale so every existing text-slate-* class resolves
        // to the design system's text tones (plus the border/bg tones for faint labels).
        slate: {
          50: 'rgb(var(--text-primary) / <alpha-value>)',
          100: 'rgb(var(--text-primary) / <alpha-value>)',
          200: 'rgb(var(--text-secondary) / <alpha-value>)',
          300: 'rgb(var(--text-secondary) / <alpha-value>)',
          400: 'rgb(var(--text-muted) / <alpha-value>)',
          500: 'rgb(var(--text-muted) / <alpha-value>)',
          600: 'rgb(var(--text-muted) / <alpha-value>)', // faint labels
          700: 'rgb(var(--border-primary) / <alpha-value>)', // near-invisible separators
          800: 'rgb(var(--border-secondary) / <alpha-value>)', // secondary border / active surface
          900: 'rgb(var(--bg-main) / <alpha-value>)',
        },
        // Layered surfaces, not a single flat tone.
        ink: {
          950: 'rgb(var(--bg-main) / <alpha-value>)',
          900: 'rgb(var(--bg-surface) / <alpha-value>)', // cards, sidebar, input fill
          850: 'rgb(var(--bg-surface-elevated) / <alpha-value>)', // modals, popovers
          800: 'rgb(var(--bg-hover) / <alpha-value>)', // secondary background / hover background
          700: 'rgb(var(--border-primary) / <alpha-value>)',
          600: 'rgb(var(--border-control, var(--border-primary)) / <alpha-value>)',
        },
        field: 'rgb(var(--bg-input, var(--bg-surface)) / <alpha-value>)',
        ink_text: {
          primary: 'rgb(var(--text-primary) / <alpha-value>)',
          secondary: 'rgb(var(--text-secondary) / <alpha-value>)',
          muted: 'rgb(var(--text-muted) / <alpha-value>)',
          inverted: 'rgb(var(--text-inverted) / <alpha-value>)',
        },
        // Accent and selection colors for interactive elements.
        brand: {
          100: 'rgb(var(--nav-active-bg) / <alpha-value>)',
          300: 'rgb(var(--text-muted) / <alpha-value>)',
          400: 'rgb(var(--text-secondary) / <alpha-value>)',
          500: 'rgb(var(--accent-primary) / <alpha-value>)',
          600: 'rgb(var(--accent-hover) / <alpha-value>)',
          700: 'rgb(var(--accent-hover) / <alpha-value>)',
        },
        accent2: 'rgb(var(--text-secondary) / <alpha-value>)',
        blush: 'rgb(var(--text-muted) / <alpha-value>)',
        // Gradient for the logo and avatar.
        signature: { from: 'rgb(var(--signature-from) / <alpha-value>)', to: 'rgb(var(--signature-to) / <alpha-value>)' },
        // Button tokens — primary/accent share one pair; secondary is just the themed surface.
        btn: {
          bg: 'rgb(var(--btn-primary-bg) / <alpha-value>)',
          text: 'rgb(var(--btn-primary-text) / <alpha-value>)',
          hover: 'rgb(var(--btn-primary-hover) / <alpha-value>)',
        },
        good: 'rgb(var(--status-success) / <alpha-value>)',
        warn: 'rgb(var(--status-warning) / <alpha-value>)',
        bad: 'rgb(var(--status-error) / <alpha-value>)',
        'danger-button': 'rgb(var(--danger-button, var(--status-error)) / <alpha-value>)',
        info: 'rgb(var(--status-info) / <alpha-value>)',
      },
      fontFamily: {
        sans: ['var(--console-ui-font)'],
        mono: ['var(--console-code-font)'],
      },
      fontSize: {
        xs: ['12px', '16px'],
        sm: ['0.875rem', '1.25rem'],
        base: ['1rem', '1.5rem'],
      },
      boxShadow: {
        card: '0 1px 2px rgba(9,9,10,0.04), 0 1px 1px rgba(9,9,10,0.03)',
        popover: '0 4px 10px rgba(9,9,10,0.06), 0 12px 32px -12px rgba(9,9,10,0.12)',
      },
    },
  },
  plugins: [],
};
