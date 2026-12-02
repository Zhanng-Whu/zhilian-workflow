export type Theme = 'light' | 'dark'
export const THEME_STORAGE_KEY = 'coworker:appearance'
export function normalizeTheme(value: unknown): Theme { return value === 'dark' ? 'dark' : 'light' }
export function readTheme(): Theme {
  try { return normalizeTheme(localStorage.getItem(THEME_STORAGE_KEY)) } catch { return 'light' }
}
export function applyTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme
  document.documentElement.style.colorScheme = theme
}
