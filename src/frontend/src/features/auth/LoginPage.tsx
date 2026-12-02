import { ThemeToggle } from '../../shared/theme/ThemeProvider'
import React, { useState } from 'react'
import type { Account } from '../../shared/types'
import { authApi } from '../../shared/api/client'
import './LoginPage.css'

interface Props { onAuthenticated: (account: Account) => void }

export default function LoginPage({ onAuthenticated }: Props) {
  const [authMode, setAuthMode] = useState<'login' | 'register' | 'forgot' | 'reset' | null>(null)
  const [recoveryUsername, setRecoveryUsername] = useState('')
  const [recoveryToken, setRecoveryToken] = useState('')
  const [recoveryPassword, setRecoveryPassword] = useState('')
  const [recoveryMessage, setRecoveryMessage] = useState('')
  const [recoveryError, setRecoveryError] = useState('')
  const [recovering, setRecovering] = useState(false)
  const [loginName, setLoginName] = useState('')
  const [loginPassword, setLoginPassword] = useState('')
  const [registerName, setRegisterName] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [email, setEmail] = useState('')
  const [registerPassword, setRegisterPassword] = useState('')
  const [submitting, setSubmitting] = useState<'login' | 'register' | null>(null)
  const [loginError, setLoginError] = useState('')
  const [registerError, setRegisterError] = useState('')

  const login = async (event: React.FormEvent) => {
    event.preventDefault()
    setSubmitting('login')
    setLoginError('')
    try {
      const result = await authApi.login(loginName.trim(), loginPassword)
      onAuthenticated(result.account)
    } catch (err: any) {
      setLoginError(err.response?.data?.error || err.message || '登录失败，请检查账号和密码')
    } finally { setSubmitting(null) }
  }

  const register = async (event: React.FormEvent) => {
    event.preventDefault()
    setSubmitting('register')
    setRegisterError('')
    try {
      const result = await authApi.register({
        username: registerName.trim(),
        password: registerPassword,
        name: displayName.trim() || registerName.trim(),
        email: email.trim() || undefined,
      })
      onAuthenticated(result.account)
    } catch (err: any) {
      setRegisterError(err.response?.data?.error || err.message || '注册失败，请稍后再试')
    } finally { setSubmitting(null) }
  }

  return (
    <main className="auth-page">
      <nav className="auth-nav"><a className="auth-brand" href="/" aria-label="智协首页"><span className="brand-symbol">协</span><strong>智协</strong><small>团队工作台</small></a><div className="auth-nav-actions"><ThemeToggle /><button onClick={() => setAuthMode('login')}>登录</button><button className="auth-nav-login" onClick={() => setAuthMode('register')}>创建账户</button></div></nav>
      <section className="auth-hero"><div className="auth-hero-copy"><span className="auth-badge"><i /> 让人与 AI 一起，把工作做好</span><h1>你的团队，<br />在同一个<em>工作空间。</em></h1><p>把目标、数字员工和日常协作放在一起。<br />从一个想法开始，让每一步都有清晰的进展。</p><div className="auth-actions"><button className="primary" onClick={() => setAuthMode('login')}>进入工作台 <span>↗</span></button><button className="secondary" onClick={() => setAuthMode('register')}>创建我的团队</button></div><div className="auth-hero-footnote"><span>组织独立空间</span><span>真人参与审批</span><span>任务过程可追溯</span></div></div>
      <div className="auth-workspace-preview" aria-label="协作工作台示意图"><header><span><i /> 内容创作团队</span><small>共享面板 · 产品示意</small></header><div className="auth-preview-canvas"><div className="auth-preview-node owner"><span>林</span><div><strong>团队负责人</strong><small>明确目标 · 审阅成果</small></div></div><div className="auth-preview-connector" /><div className="auth-preview-row"><div className="auth-preview-node"><span>AI</span><div><strong>内容策划</strong><small>选题与内容方案</small></div></div><div className="auth-preview-node"><span>书</span><div><strong>小红书运营</strong><small>连接内容与受众</small></div></div></div><div className="auth-preview-note"><span>✓</span><div><strong>每一步协作，都有迹可循</strong><small>消息、任务、审批在同一个面板中流转。</small></div></div></div></div></section>
      <section className="auth-features"><article><span>01 / 组织</span><h2>一支团队，一个面板</h2><p>邀请伙伴加入组织，一起管理数字员工、资料与任务。</p></article><article><span>02 / 协作</span><h2>清晰分工，保持同步</h2><p>连接不同职责的节点，让信息与工作有序交接。</p></article><article><span>03 / 掌控</span><h2>关键决策，由你确认</h2><p>随时查看执行记录，在需要判断时参与审批。</p></article></section>
      <footer><span>智协 · 人与 AI 的协作空间</span><span>更专注的工作，从这里开始。</span></footer>

      {authMode && <div className="auth-modal-backdrop" role="presentation" onMouseDown={event => { if (event.target === event.currentTarget) setAuthMode(null) }}>
        <section className="auth-modal" role="dialog" aria-modal="true" aria-label="账号登录与注册">
          <button className="auth-modal-close" type="button" onClick={() => setAuthMode(null)} aria-label="关闭">×</button>
          <div className="auth-card">
            <h2>{{ login: '登录', register: '注册', forgot: '找回密码', reset: '重置密码' }[authMode]}</h2>
            <p>{{ login: '输入你的账号信息，进入 AI 团队工作台。', register: '创建账号和个人空间，开始搭建你的 AI 协作团队。', forgot: '提交后，请联系平台管理员核验身份并领取一次性重置凭证。', reset: '粘贴管理员交付的一次性凭证，并设置新密码。' }[authMode]}</p>
            {authMode === 'login' ? <form onSubmit={login}>
              <label><span>用户名</span><input value={loginName} onChange={e => setLoginName(e.target.value)} autoComplete="username" placeholder="请输入用户名" required autoFocus /></label>
              <label><span>密码</span><input value={loginPassword} onChange={e => setLoginPassword(e.target.value)} autoComplete="current-password" type="password" placeholder="请输入密码" minLength={6} required /></label>
              {loginError && <div className="auth-error" role="alert">{loginError}</div>}
              <div className="auth-form-actions"><button className="auth-switch" type="button" onClick={() => { setAuthMode('forgot'); setRecoveryUsername(loginName); setRecoveryMessage(''); setRecoveryError('') }}>忘记密码</button><button className="auth-switch" type="button" onClick={() => setAuthMode('register')}>注册</button><button className="auth-submit" type="submit" disabled={submitting !== null || !loginName.trim() || loginPassword.length < 6}>{submitting === 'login' ? '正在登录…' : '登录'}</button></div>
            </form> : authMode === 'register' ? <form onSubmit={register}>
              <div className="auth-field-row"><label><span>用户名</span><input value={registerName} onChange={e => setRegisterName(e.target.value)} autoComplete="username" placeholder="设置用户名" required autoFocus /></label><label><span>显示名称</span><input value={displayName} onChange={e => setDisplayName(e.target.value)} autoComplete="name" placeholder="怎么称呼你" /></label></div>
              <label><span>邮箱 <small>选填</small></span><input value={email} onChange={e => setEmail(e.target.value)} autoComplete="email" type="email" placeholder="name@company.com" /></label>
              <label><span>密码</span><input value={registerPassword} onChange={e => setRegisterPassword(e.target.value)} autoComplete="new-password" type="password" placeholder="10 至 128 位" minLength={10} maxLength={128} required /></label>
              {registerError && <div className="auth-error" role="alert">{registerError}</div>}
              <div className="auth-form-actions"><button className="auth-switch" type="button" onClick={() => setAuthMode('login')}>返回登录</button><button className="auth-submit" type="submit" disabled={submitting !== null || !registerName.trim() || registerPassword.length < 10}>{submitting === 'register' ? '正在创建…' : '注册'}</button></div>
            </form> : <form onSubmit={async event => {
              event.preventDefault(); setRecovering(true); setRecoveryError(''); setRecoveryMessage('')
              try {
                if (authMode === 'forgot') {
                  await authApi.forgotPassword(recoveryUsername.trim())
                  setRecoveryMessage('申请已提交。请联系平台管理员完成身份核验，再使用一次性凭证重置密码。')
                } else {
                  await authApi.resetPassword(recoveryToken.trim(), recoveryPassword)
                  setRecoveryPassword(''); setRecoveryToken(''); setRecoveryMessage('密码已重置，所有旧会话已撤销。请返回登录。')
                }
              } catch (exception: any) { setRecoveryError(exception.response?.data?.error || '请求失败，请重试') }
              finally { setRecovering(false) }
            }}>
              {authMode === 'forgot' ? <label><span>用户名</span><input value={recoveryUsername} onChange={event => setRecoveryUsername(event.target.value)} autoComplete="username" required /></label> : <><label><span>一次性重置凭证</span><input value={recoveryToken} onChange={event => setRecoveryToken(event.target.value)} autoComplete="off" required /></label><label><span>新密码（10 至 128 位）</span><input type="password" value={recoveryPassword} onChange={event => setRecoveryPassword(event.target.value)} autoComplete="new-password" minLength={10} maxLength={128} required /></label></>}
              {recoveryError && <div className="auth-error" role="alert">{recoveryError}</div>}
              {recoveryMessage && <p role="status">{recoveryMessage}</p>}
              <div className="auth-form-actions"><button className="auth-switch" type="button" onClick={() => setAuthMode('login')}>返回登录</button>{authMode === 'forgot' && <button className="auth-switch" type="button" onClick={() => { setAuthMode('reset'); setRecoveryError(''); setRecoveryMessage('') }}>已有重置凭证</button>}<button className="auth-submit" disabled={recovering}>{recovering ? '处理中…' : authMode === 'forgot' ? '提交申请' : '重置密码'}</button></div>
            </form>}
          </div>
        </section>
      </div>}
    </main>
  )
}

