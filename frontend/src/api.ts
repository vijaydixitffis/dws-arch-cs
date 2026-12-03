export type User = { id: number; username: string; fullName: string; role: 'SA' | 'EA' | 'ADMIN' }

const TOKEN = 'arb.token'
const USER = 'arb.user'

export function currentUser(): User | null {
  const u = localStorage.getItem(USER)
  return u ? JSON.parse(u) : null
}

export function logout() {
  localStorage.removeItem(TOKEN)
  localStorage.removeItem(USER)
}

async function handle(res: Response) {
  if (res.status === 401) {
    logout()
    window.location.href = '/login'
    throw new Error('Session expired')
  }
  if (!res.ok) {
    let msg = res.statusText
    try { msg = (await res.json()).error ?? msg } catch { /* ignore */ }
    throw new Error(msg)
  }
  const ct = res.headers.get('content-type') ?? ''
  return ct.includes('application/json') ? res.json() : res
}

function headers(extra: Record<string, string> = {}) {
  const t = localStorage.getItem(TOKEN)
  return { ...(t ? { Authorization: `Bearer ${t}` } : {}), ...extra }
}

export async function login(username: string, password: string): Promise<User> {
  const res = await fetch('/api/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username, password }),
  })
  if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error ?? 'Login failed')
  const data = await res.json()
  localStorage.setItem(TOKEN, data.token)
  localStorage.setItem(USER, JSON.stringify(data.user))
  return data.user
}

export const api = {
  get: (url: string) => fetch(url, { headers: headers() }).then(handle),
  post: (url: string, body: unknown) =>
    fetch(url, { method: 'POST', headers: headers({ 'Content-Type': 'application/json' }), body: JSON.stringify(body ?? {}) }).then(handle),
  postForm: (url: string, form: FormData) => fetch(url, { method: 'POST', headers: headers(), body: form }).then(handle),
  async download(url: string, filename: string) {
    const res = await fetch(url, { headers: headers() })
    if (!res.ok) throw new Error('Download failed')
    const blob = await res.blob()
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = filename
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 5000)
  },
}

export const label = (s?: string | null) => (s ?? '').replace(/_/g, ' ')
export const fmtDate = (s?: string) => (s ? new Date(s).toLocaleString() : '')
