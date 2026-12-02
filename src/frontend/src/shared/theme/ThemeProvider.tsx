import { createContext, useContext, useEffect, useState, type ReactNode } from 'react'
import { applyTheme, normalizeTheme, readTheme, THEME_STORAGE_KEY, type Theme } from './theme'
const ThemeContext = createContext<{ theme: Theme; toggle: () => void }>({ theme: 'light', toggle: () => {} })
export function ThemeProvider({ children }: { children: ReactNode }) {
  const [theme, setTheme] = useState<Theme>(readTheme)
  useEffect(() => { applyTheme(theme); try { localStorage.setItem(THEME_STORAGE_KEY, theme) } catch { /* A denied storage permission must not prevent switching themes. */ } }, [theme])
  useEffect(() => { const changed = (event: StorageEvent) => { if (event.key === THEME_STORAGE_KEY) setTheme(normalizeTheme(event.newValue)) }; window.addEventListener('storage', changed); return () => window.removeEventListener('storage', changed) }, [])
  return <ThemeContext.Provider value={{ theme, toggle: () => setTheme(t => t === 'light' ? 'dark' : 'light') }}>{children}</ThemeContext.Provider>
}
export function ThemeToggle() {
  const { theme, toggle } = useContext(ThemeContext)
  return <button type="button" className="theme-toggle" onClick={toggle} aria-label={theme === 'light' ? '切换深色主题' : '切换亮色主题'} title={theme === 'light' ? '切换深色主题' : '切换亮色主题'}><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true">{theme === 'light' ? <path d="M20.5 14.1A8.5 8.5 0 0 1 9.9 3.5a8.5 8.5 0 1 0 10.6 10.6Z" /> : <><circle cx="12" cy="12" r="4" /><path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5" /></>}</svg><span>{theme === 'light' ? '深色' : '亮色'}</span></button>
}
