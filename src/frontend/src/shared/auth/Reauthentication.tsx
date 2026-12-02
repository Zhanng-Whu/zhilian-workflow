import { createContext, useContext, useRef, useState, type ReactNode } from 'react'
import { api, getAuthToken } from '../api/client'

const Reauth = createContext<() => Promise<void>>(() => Promise.reject(new Error('请先打开账户安全并重新验证身份')))
export const useReauthentication = () => useContext(Reauth)
export function ReauthenticationProvider({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false), [password, setPassword] = useState(''), [error, setError] = useState(''), [busy, setBusy] = useState(false)
  const pending = useRef<{ resolve: () => void; reject: (e: Error) => void } | null>(null)
  const verified = useRef({ token: '', at: 0 })
  const request = () => {
    if (verified.current.token === getAuthToken() && Date.now() - verified.current.at < 4 * 60_000) return Promise.resolve()
    if (pending.current) return Promise.reject(new Error('请先完成当前身份验证'))
    setPassword(''); setError(''); setOpen(true)
    return new Promise<void>((resolve, reject) => { pending.current = { resolve, reject } })
  }
  const close = () => { pending.current?.reject(new Error('已取消身份验证，操作未执行')); pending.current = null; setOpen(false); setPassword('') }
  return <Reauth.Provider value={request}>{children}{open && <div className="space-backdrop" style={{ zIndex: 10000 }}><section className="space-dialog" role="dialog" aria-modal="true" aria-label="重新验证身份"><form onSubmit={async e => {
    e.preventDefault(); setBusy(true); setError(''); const token = getAuthToken()
    try {
      await api.post('/auth/reauthenticate', { password })
      if (!token || token !== getAuthToken()) throw new Error('登录会话已变化')
      verified.current = { token, at: Date.now() }; setOpen(false); setPassword(''); pending.current?.resolve(); pending.current = null
    } catch (e: any) { setError(e.response?.data?.error || e.message || '身份验证失败') }
    finally { setBusy(false) }
  }}><h2>确认当前登录身份</h2><p>发布或核对结果前，请验证账户密码。</p><label>当前密码<input type="password" autoComplete="current-password" value={password} onChange={e => setPassword(e.target.value)} required autoFocus /></label>{error && <p role="alert" className="space-error">{error}</p>}<div className="space-account-actions"><button type="button" disabled={busy} onClick={close}>取消</button><button disabled={busy || !password}>{busy ? '正在验证…' : '验证并继续'}</button></div></form></section></div>}</Reauth.Provider>
}
