/** @type {import('tailwindcss').Config} */
export default {
  darkMode: 'class',
  content: ['./index.html', './src/**/*.{vue,js,ts,jsx,tsx}'],
  theme: {
    extend: {
      colors: {
        hx: {
          brand: 'var(--hx-brand)',
          'brand-hover': 'var(--hx-brand-hover)',
          'brand-soft': 'var(--hx-brand-soft)',
          cyan: 'var(--hx-cyan)',
          canvas: 'var(--hx-bg-canvas)',
          surface: 'var(--hx-bg-surface)',
          subtle: 'var(--hx-bg-subtle)',
          hover: 'var(--hx-bg-hover)',
          border: 'var(--hx-border)',
          'border-strong': 'var(--hx-border-strong)',
          t1: 'var(--hx-text-1)',
          t2: 'var(--hx-text-2)',
          t3: 'var(--hx-text-3)',
          success: 'var(--hx-success)',
          warning: 'var(--hx-warning)',
          danger: 'var(--hx-danger)'
        }
      },
      fontFamily: {
        sans: [
          'Inter',
          '-apple-system',
          'BlinkMacSystemFont',
          'PingFang SC',
          'HarmonyOS Sans SC',
          'Hiragino Sans GB',
          'Microsoft YaHei',
          'sans-serif'
        ],
        mono: ['JetBrains Mono', 'Cascadia Code', 'Fira Code', 'Consolas', 'monospace']
      }
    }
  },
  plugins: []
};
