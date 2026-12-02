import React from 'react'
import ReactDOM from 'react-dom/client'
import App from './app/App'
import './index.css'
import './shared/theme/theme.css'
import { applyTheme, readTheme } from './shared/theme/theme'
import { ThemeProvider } from './shared/theme/ThemeProvider'

applyTheme(readTheme())

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <ThemeProvider><App /></ThemeProvider>
  </React.StrictMode>
)
