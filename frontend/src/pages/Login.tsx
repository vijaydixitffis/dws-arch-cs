import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { login } from '../api'

const DEMO = [
  { u: 'sa.alice', r: 'Solution Architect' },
  { u: 'sa.raj', r: 'Solution Architect' },
  { u: 'ea.emma', r: 'Enterprise Architect' },
  { u: 'ea.lead', r: 'Enterprise Architect (Lead)' },
]

export default function Login() {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const nav = useNavigate()

  async function submit(e?: React.FormEvent, u = username, p = password) {
    e?.preventDefault()
    setError('')
    try { await login(u, p); nav('/') } catch (err) { setError((err as Error).message) }
  }

  return (
    <div className="login-wrap">
      <div className="card login">
        <h1>ARB AI Agent</h1>
        <p className="muted">Architecture Review Board: intake, automated tollgate, AI review and EA approval.</p>
        <form onSubmit={submit}>
          <label>Username<input value={username} onChange={e => setUsername(e.target.value)} autoFocus /></label>
          <label>Password<input type="password" value={password} onChange={e => setPassword(e.target.value)} /></label>
          {error && <div className="alert error">{error}</div>}
          <button className="primary" type="submit">Sign in</button>
        </form>
        <div className="demo">
          <div className="muted small">Demo users (password: <code>password</code>)</div>
          {DEMO.map(d => (
            <button key={d.u} className="secondary small" onClick={() => submit(undefined, d.u, 'password')}>
              {d.u} <span className="muted">· {d.r}</span>
            </button>
          ))}
        </div>
      </div>
    </div>
  )
}
