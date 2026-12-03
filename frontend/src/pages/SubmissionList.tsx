import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, currentUser, fmtDate } from '../api'
import Badge from '../components/Badge'

type Row = { id: number; ref: string; title: string; state: string; recommendation?: string; escalated: boolean;
  escalation_reason?: string; submitted_by: string; updated_at: string; current_revision: number }

export default function SubmissionList() {
  const user = currentUser()!
  const [rows, setRows] = useState<Row[]>([])
  const [filter, setFilter] = useState(user.role === 'SA' ? 'ALL' : 'PENDING_EA_REVIEW')
  const [error, setError] = useState('')

  useEffect(() => {
    const load = () => api.get('/api/submissions').then(setRows).catch(e => setError(e.message))
    load()
    const t = setInterval(load, 5000)
    return () => clearInterval(t)
  }, [])

  const shown = rows.filter(r => filter === 'ALL' || r.state === filter)
  return (
    <div>
      <div className="page-head">
        <h2>{user.role === 'SA' ? 'My submissions' : 'Review queue'}</h2>
        {user.role === 'SA' && <Link className="button primary" to="/intake">New submission</Link>}
      </div>
      <div className="filters">
        {['ALL', 'PENDING_EA_REVIEW', 'INFO_REQUESTED', 'IN_AUTOMATED_REVIEW', 'APPROVED', 'APPROVED_WITH_CONDITIONS', 'REJECTED'].map(f => (
          <button key={f} className={filter === f ? 'chip active' : 'chip'} onClick={() => setFilter(f)}>
            {f.replace(/_/g, ' ')} ({f === 'ALL' ? rows.length : rows.filter(r => r.state === f).length})
          </button>
        ))}
      </div>
      {error && <div className="alert error">{error}</div>}
      <table className="grid">
        <thead><tr><th>Reference</th><th>Solution</th><th>Submitted by</th><th>Status</th><th>Agent recommendation</th><th>Escalation</th><th>Updated</th></tr></thead>
        <tbody>
          {shown.map(r => (
            <tr key={r.id}>
              <td><Link to={`/submissions/${r.id}`}>{r.ref}</Link></td>
              <td>{r.title} <span className="muted small">rev {r.current_revision}</span></td>
              <td>{r.submitted_by}</td>
              <td><Badge value={r.state} /></td>
              <td><Badge value={r.recommendation} /></td>
              <td>{r.escalated ? <span className="badge bad" title={r.escalation_reason}>EA Lead</span> : <span className="muted">-</span>}</td>
              <td className="small">{fmtDate(r.updated_at)}</td>
            </tr>
          ))}
          {shown.length === 0 && <tr><td colSpan={7} className="muted">Nothing here yet.</td></tr>}
        </tbody>
      </table>
    </div>
  )
}
