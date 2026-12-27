import { defineStore } from 'pinia';
import { computed, ref } from 'vue';

export type ThemeMode = 'light' | 'dark';

const THEME_KEY = 'helix_theme';

function detectInitialTheme(): ThemeMode {
  try {
    const saved = localStorage.getItem(THEME_KEY);
    if (saved === 'light' || saved === 'dark') {
      return saved;
    }
    return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  } catch {
    return 'light';
  }
}

function applyThemeToDom(mode: ThemeMode): void {
  const dark = mode === 'dark';
  document.documentElement.classList.toggle('dark', dark);
  document.documentElement.style.colorScheme = mode;
}

export const useThemeStore = defineStore('theme', () => {
  const mode = ref<ThemeMode>(detectInitialTheme());
  const isDark = computed(() => mode.value === 'dark');

  applyThemeToDom(mode.value);

  function setTheme(next: ThemeMode): void {
    mode.value = next;
    applyThemeToDom(next);
    try {
      localStorage.setItem(THEME_KEY, next);
    } catch {
      // Ignore storage failures
    }
  }

  function toggleTheme(): void {
    setTheme(mode.value === 'dark' ? 'light' : 'dark');
  }

  return {
    mode,
    isDark,
    setTheme,
    toggleTheme
  };
});
