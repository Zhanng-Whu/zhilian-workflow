import { ThemeToggle } from '../../shared/theme/ThemeProvider'
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import LoginPage from '../auth/LoginPage'
import { authApi, getAuthToken, setAuthToken, workspaceApi } from '../../shared/api/client'
import { setRequestScope } from '../../shared/api/scope'
import { OrganizationCapabilitiesProvider } from '../../shared/auth/OrganizationCapabilitiesContext'
import type { Account, ProductWorkspace, WorkspaceRole } from '../../shared/types'
import { ReauthenticationProvider } from '../../shared/auth/Reauthentication'
import './spaces.css'
import { deferredFeature } from '../../shared/ui/deferredFeature'
import type { WorkspaceEntry } from './workspaceEntry'

const PersonalHome = deferredFeature(() => import('../personal/PersonalHome'))
const PublicPage = deferredFeature(() => import('../personal/PublicPage'))
const OrganizationManagement = deferredFeature(() => import('./OrganizationManagement'))
const AccountSecurity = deferredFeature(() => import('./AccountSecurity'))

const roleName: Record<WorkspaceRole, string> = { OWNER: '所有者', ADMIN: '管理员', MEMBER: '成员', READER: '只读成员' }
const errorMessage = (e: any) => e.response?.data?.error || e.message || '操作失败，请重试'

export default function WorkspaceShell({ children }: { children: (account: Account, header: ReactNode, entry?: WorkspaceEntry) => ReactNode }) {
  const publicSlug = window.location.pathname.match(/^\/p\/([a-z0-9-]{1,100})\/?$/)?.[1]
  return publicSlug ? <PublicPage slug={publicSlug} /> : <ReauthenticationProvider><SignedInShell>{children}</SignedInShell></ReauthenticationProvider>
}

function SignedInShell({ children }: { children: (account: Account, header: ReactNode, entry?: WorkspaceEntry) => ReactNode }) {
  const [account, setAccount] = useState<Account | null>(null)
  const [authLoading, setAuthLoading] = useState(true)
  const [spaces, setSpaces] = useState<ProductWorkspace[]>([])
  const [workspaceId, setWorkspaceId] = useState('')
  const [entry, setEntry] = useState<WorkspaceEntry>()
  const navigationSequence = useRef(0)
  const selectedRef = useRef('')
  const accountRef = useRef<Account | null>(null)
  accountRef.current = account
  const [spacesLoading, setSpacesLoading] = useState(false)
  const [error, setError] = useState('')
  const [dialog, setDialog] = useState<'members' | 'account' | null>(null)
  const currentWorkspace = spaces.find(space => space.id === workspaceId && space.status === 'ACTIVE')

  const endSession = useCallback(() => {
    navigationSequence.current++
    setAuthToken(null); selectedRef.current = ''; accountRef.current = null
    setAccount(null); setWorkspaceId(''); setSpaces([]); setDialog(null)
  }, [])
  useEffect(() => {
    let active = true
    const checkSession = async () => {
      setAuthLoading(true)
      try {
        if (!getAuthToken()) { if (active) endSession(); return }
        const next = await authApi.me()
        if (active) { setRequestScope(next.id); setAccount(next) }
      } catch { if (active) endSession() }
      finally { if (active) setAuthLoading(false) }
    }
    void checkSession()
    const expired = () => { endSession(); setError('登录已失效，请重新登录') }
    const storage = (event: StorageEvent) => {
      if (event.key === 'coworker_auth_token') {
        setRequestScope(); setWorkspaceId(''); selectedRef.current = ''; setAccount(null); setSpaces([])
        void checkSession()
      }
    }
    window.addEventListener('coworker-auth-expired', expired)
    window.addEventListener('storage', storage)
    return () => { active = false; window.removeEventListener('coworker-auth-expired', expired); window.removeEventListener('storage', storage) }
  }, [endSession])

  const selectWorkspace = useCallback((id: string, accountId: string, target?: WorkspaceEntry) => {
    navigationSequence.current++
    setEntry(target)
    setRequestScope(accountId, id); selectedRef.current = id; setWorkspaceId(id)
    setDialog(null); setError('')
  }, [])
  const refreshSpaces = useCallback(async () => {
    const actor = accountRef.current
    if (!actor) return []
    setSpacesLoading(true)
    try {
      const next = await workspaceApi.list()
      if (actor.id !== accountRef.current?.id) return []
      setSpaces(next)
      if (selectedRef.current && !next.some(space => space.id === selectedRef.current && space.status === 'ACTIVE')) {
        selectWorkspace('', actor.id)
        setError('组织权限或状态已变化，已返回个人首页')
      }
      return next
    } catch (exception) { if ((exception as any).code !== 'ERR_CANCELED') setError(errorMessage(exception)); return [] }
    finally { setSpacesLoading(false) }
  }, [selectWorkspace])
  useEffect(() => { if (account) void refreshSpaces() }, [account?.id, refreshSpaces])
  useEffect(() => {
    const changed = () => { void refreshSpaces() }
    const open = () => setDialog('members')
    window.addEventListener('coworker-organizations-changed', changed)
    window.addEventListener('coworker-members-changed', changed)
    window.addEventListener('coworker-realtime-connected', changed)
    window.addEventListener('coworker-manage-members', open)
    return () => {
      window.removeEventListener('coworker-organizations-changed', changed)
      window.removeEventListener('coworker-members-changed', changed)
      window.removeEventListener('coworker-realtime-connected', changed)
      window.removeEventListener('coworker-manage-members', open)
    }
  }, [refreshSpaces])
  const enter = async (id: string, target?: WorkspaceEntry) => {
    const actor = accountRef.current, sequence = ++navigationSequence.current
    if (!actor) return
    const next = await refreshSpaces()
    if (sequence !== navigationSequence.current || actor.id !== accountRef.current?.id) return
    if (next.some(space => space.id === id && space.status === 'ACTIVE')) selectWorkspace(id, actor.id,target)
    else setError('此组织当前不可访问，请刷新组织列表')
  }
  if (authLoading) return <div className="loading">检查登录状态…</div>
  if (!account) return <LoginPage onAuthenticated={next => { setRequestScope(next.id); setAccount(next); setError('') }} />
  const header = <header className="app-header">
    <div className="space-brand"><button className="space-home-link" onClick={() => selectWorkspace('', account.id)}><span className="app-title">智协</span><span>个人首页</span></button>
      <label className="space-picker"><span>组织</span><select aria-label="当前组织" value={workspaceId} disabled={spacesLoading} onChange={event => event.target.value ? void enter(event.target.value) : selectWorkspace('', account.id)}><option value="">个人首页</option>{spaces.filter(space => space.status === 'ACTIVE').map(space => <option key={space.id} value={space.id}>{space.name} · {roleName[space.role]}</option>)}</select></label></div>
    <div className="space-header-actions"><ThemeToggle />{currentWorkspace && <button onClick={() => setDialog('members')}>组织管理</button>}<button onClick={() => setDialog('account')}>{account.name} · 账户安全</button><button onClick={async () => { try { await authApi.logout() } finally { endSession() } }}>退出</button></div>
  </header>
  return <OrganizationCapabilitiesProvider capabilities={currentWorkspace?.capabilities || []}>
    {error && <div role="alert" className="space-error space-global-error">{error}<button onClick={() => setError('')}>关闭</button></div>}
    <div key={`${account.id}:${workspaceId}`} className="space-business-root">
      {currentWorkspace ? children(account, header, entry) : <div className="personal-app">{header}<PersonalHome account={account} onEnterOrganization={(id,target) => { void enter(id,target) }} onAccountChanged={next => setAccount(previous => previous ? { ...previous, ...next } : previous)} /></div>}
    </div>
    {dialog && <div className="space-backdrop" onMouseDown={event => { if (event.target === event.currentTarget) setDialog(null) }}><section className="space-dialog" role="dialog" aria-modal="true" aria-label={dialog === 'members' ? '组织管理' : '账户安全'}><button className="space-close" aria-label="关闭" onClick={() => setDialog(null)}>×</button>
      {dialog === 'members' && currentWorkspace && <OrganizationManagement workspace={currentWorkspace} onChanged={async () => { await refreshSpaces() }} onArchived={() => { selectWorkspace('', account.id); void refreshSpaces() }} />}
      {dialog === 'account' && <AccountSecurity account={account} onSignedOut={endSession} />}
    </section></div>}
  </OrganizationCapabilitiesProvider>
}
