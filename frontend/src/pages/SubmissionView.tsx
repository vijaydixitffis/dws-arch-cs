import { useCallback, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, currentUser, fmtDate, label } from '../api'
import Badge from '../components/Badge'

type Any = Record<string, any>
const TABS = ['AI agent review', 'Facts & artefacts', 'Exceptions', 'EA decision', 'Evidence trail'] as const

const RESULT_TYPES = ['FINDING', 'ISSUE', 'ACTION', 'ADR']
const RESULT_LABEL: Record<string, string> = { FINDING: 'Findings', ISSUE: 'Issues', ACTION: 'Actions', ADR: 'ADRs' }
const COL3: Record<string, string> = { FINDING: 'Assessment', ISSUE: 'Impact', ACTION: 'Owner / due', ADR: 'Status' }

const RECO_TEXT: Record<string, string> = {
  READY: 'All automated checks passed. Ready for EA approval.',
  READY_WITH_CONDITIONS: 'No blocking issues. Some failures, exceptions or AI concerns need conditions.',
  MORE_INFO_NEEDED: 'Mandatory information is missing. The SA must provide it before EA review.',
  NOT_READY: 'Blocking rule failures. Remediate the design or request time-bound exceptions.',
}

export default function SubmissionView() {
  const { id } = useParams()
  const user = currentUser()!
  const isEA = user.role === 'EA'
  const [d, setD] = useState<Any | null>(null)
  const [tab, setTab] = useState<(typeof TABS)[number]>('AI agent review')
  const [error, setError] = useState('')
  const [msg, setMsg] = useState('')

  const load = useCallback(() => api.get(`/api/submissions/${id}`).then(setD).catch(e => setError(e.message)), [id])
  useEffect(() => { load() }, [load])
  const running = !!d && ['SUBMITTED', 'IN_AUTOMATED_REVIEW'].includes(d.submission.state)
  useEffect(() => {
    if (!running) return
    const t = setInterval(load, 2000)
    return () => clearInterval(t)
  }, [running, load])

  async function act(fn: () => Promise<any>, ok: string) {
    setError(''); setMsg('')
    try { await fn(); setMsg(ok); await load() } catch (e) { setError((e as Error).message) }
  }

  if (!d) return <div className="card">{error || 'Loading…'}</div>
  const s = d.submission
  const run = d.run
  const canResubmit = user.role === 'SA' && ['INFO_REQUESTED', 'PENDING_EA_REVIEW', 'REVIEW_FAILED'].includes(s.state)

  return (
    <div>
      <div className="page-head">
        <div>
          <div className="muted small"><Link to="/">{isEA ? 'Review queue' : 'My submissions'}</Link> / {s.ref}</div>
          <h2>{s.title} <span className="muted small">rev {s.current_revision}</span></h2>
          <div className="meta">Submitted by {s.submitted_by} · {fmtDate(s.created_at)} · <Badge value={s.state} />
            {s.escalated && <span className="badge bad" title={s.escalation_reason}>Escalated to EA Lead</span>}</div>
        </div>
        <div className="head-actions">
          {canResubmit && <Link className="button secondary" to={`/submissions/${id}/resubmit`}>Update and resubmit</Link>}
          {isEA && !['APPROVED', 'APPROVED_WITH_CONDITIONS', 'REJECTED'].includes(s.state) && !running &&
            <button className="secondary" onClick={() => act(() => api.post(`/api/submissions/${id}/rerun`, {}), 'Review re-run started')}>Re-run AI review</button>}
          <button className="primary" disabled={!run || running}
                  onClick={() => api.download(`/api/submissions/${id}/dossier.pdf`, `${s.ref}-ARB-dossier.pdf`).catch(e => setError(e.message))}>
            Download ARB dossier (PDF)
          </button>
        </div>
      </div>

      {running && <div className="alert info">The ARB agent is reviewing this submission: extracting facts, running governance rules and reviewing against the knowledge base…</div>}
      {error && <div className="alert error">{error}</div>}
      {msg && <div className="alert ok">{msg}</div>}

      {run && !running && (
        <div className={`reco reco-${d.currentRecommendation}`}>
          <div><div className="small muted">Agent recommendation (advisory)</div>
            <div className="reco-title">{label(d.currentRecommendation)}</div>
            <div>{RECO_TEXT[d.currentRecommendation]}</div></div>
          <div className="reco-stats">
            {['PASS', 'FAIL', 'INSUFFICIENT_INFO', 'EXCEPTION', 'NOT_APPLICABLE'].map(o => (
              <div key={o}><b>{d.ruleResults.filter((r: Any) => r.effective_outcome === o).length}</b><span>{label(o)}</span></div>))}
          </div>
        </div>)}

      {d.missingInformation?.length > 0 && !running && (
        <div className="alert warn"><b>Information requested from the Solution Architect</b>
          <ul>{d.missingInformation.map((m: string) => <li key={m}>{m}</li>)}</ul>
          {user.role === 'SA' && <span>Add it in the form or in a document, then <Link to={`/submissions/${id}/resubmit`}>resubmit</Link>.</span>}
        </div>)}

      <div className="tabs">{TABS.map(t => <button key={t} className={t === tab ? 'tab active' : 'tab'} onClick={() => setTab(t)}>{t}</button>)}</div>
      <div className="card">
        {tab === 'AI agent review' && <Review d={d} isEA={isEA} isOwnerSA={user.role === 'SA'} act={act} id={id!} />}
        {tab === 'Facts & artefacts' && <Facts d={d} id={id!} />}
        {tab === 'Exceptions' && <Exceptions d={d} isEA={isEA} act={act} id={id!} />}
        {tab === 'EA decision' && <DecisionTab d={d} isEA={isEA} act={act} id={id!} />}
        {tab === 'Evidence trail' && <Evidence id={id!} />}
      </div>
    </div>
  )
}

function Review({ d, isEA, isOwnerSA, act, id }: { d: Any; isEA: boolean; isOwnerSA: boolean; act: any; id: string }) {
  const run = d.run
  const [exFor, setExFor] = useState<string | null>(null)
  const [rtype, setRtype] = useState<string>('FINDING')
  if (!run) return <p className="muted">No assessment yet.</p>
  const exByRule = Object.fromEntries((d.exceptions ?? []).map((e: Any) => [e.rule_id, e]))
  return (
    <>
      <h3>Automated tollgate (governance as code)</h3>
      <p className="muted small">Ruleset {run.ruleset_hash?.slice(0, 12)} · {d.ruleResults.length} rules · missing information gives INSUFFICIENT INFO, never a silent pass</p>
      <table className="grid">
        <thead><tr><th>Rule</th><th>Title</th><th>Severity</th><th>Outcome</th><th>Detail</th><th /></tr></thead>
        <tbody>
          {d.ruleResults.map((r: Any) => (
            <tr key={r.id}>
              <td className="nowrap">{r.rule_id}<div className="muted small">v{r.rule_version}</div></td>
              <td>{r.title}<div className="muted small">KB: {r.kb_refs.join(', ')}</div></td>
              <td><Badge value={r.severity} />{r.mandatory && <div className="muted small">mandatory</div>}</td>
              <td><Badge value={r.effective_outcome} /></td>
              <td className="small">{r.message}
                {Object.entries(r.details?.evidence ?? {}).length > 0 && <details><summary>evidence</summary>
                  {Object.entries(r.details.evidence).map(([k, v]: [string, any]) => <div key={k}><code>{k}</code> = {String(v.value)} <span className="muted">({v.source}, {v.confidence}{v.citation ? `, ${v.citation}` : ''})</span></div>)}
                </details>}
              </td>
              <td>{isOwnerSA && r.effective_outcome === 'FAIL' && r.exception_allowed && !exByRule[r.rule_id] &&
                <button className="link" onClick={() => setExFor(r.rule_id)}>Request exception</button>}
                {exByRule[r.rule_id] && <Badge value={exByRule[r.rule_id].status} />}
                {r.effective_outcome === 'FAIL' && !r.exception_allowed && <span className="muted small">no exception allowed</span>}</td>
            </tr>))}
        </tbody>
      </table>
      {exFor && <ExceptionForm ruleId={exFor} onCancel={() => setExFor(null)}
        onSubmit={(body: Any) => act(() => api.post(`/api/submissions/${id}/exceptions`, body), 'Exception requested').then(() => setExFor(null))} />}

      <h3>AI agent review against the EA knowledge base</h3>
      <p className="muted small">Provider {run.ai_provider} · model {run.ai_model} · prompt {run.prompt_version} · {run.status}. Advisory only.</p>
      {run.error && <div className="alert warn">{run.error}</div>}
      {run.ai_summary && <p className="summary">{run.ai_summary}</p>}
      {run.aiNotes && <p className="muted small">Notes: {run.aiNotes}</p>}
      <div className="filters">
        {RESULT_TYPES.map(t => (
          <button key={t} className={rtype === t ? 'chip active' : 'chip'} onClick={() => setRtype(t)}>
            {RESULT_LABEL[t]} ({(d.findings ?? []).filter((f: Any) => f.result_type === t).length})
          </button>))}
      </div>
      <table className="grid">
        <thead><tr><th>KB ref</th><th>{RESULT_LABEL[rtype].replace(/s$/, '')}</th><th>{COL3[rtype]}</th><th>Severity</th><th>Conf.</th><th>{rtype === 'ADR' ? 'EA acceptance' : 'EA verdict'}</th></tr></thead>
        <tbody>
          {(d.findings ?? []).filter((f: Any) => f.result_type === rtype).map((f: Any) => (
            <tr key={f.id}>
              <td className="nowrap">{f.kb_ref ?? '-'}</td>
              <td><b>{f.title}</b>{f.review_area && <span className="muted small"> · {f.review_area}</span>}
                {f.rationale && <div className="small">{rtype === 'ADR' ? <b>Context: </b> : null}{f.rationale}</div>}
                {f.recommendation && <div className="small reco-line">{rtype === 'ADR' ? 'Decision: ' : rtype === 'ACTION' ? 'Done when: ' : 'Recommendation: '}{f.recommendation}</div>}
                {rtype === 'ADR' && f.detail?.alternatives?.length > 0 && <div className="small">Alternatives: {f.detail.alternatives.join('; ')}</div>}
                {rtype === 'ADR' && f.detail?.consequences && <div className="small">Consequences: {f.detail.consequences}</div>}
                {(f.citations ?? []).map((c: Any, i: number) => <div key={i} className="small muted">[{c.file} {c.location}] “{c.quote}”</div>)}
              </td>
              <td className="small">{rtype === 'FINDING' ? <Badge value={f.assessment} />
                : rtype === 'ACTION' ? <>{f.detail?.owner} · {f.detail?.dueInDays} days<div><Badge value={f.detail?.priority} /></div></>
                : rtype === 'ADR' ? <Badge value={f.detail?.status} /> : f.detail?.impact}</td>
              <td><Badge value={f.severity} /></td>
              <td>{Number(f.confidence).toFixed(2)}</td>
              <td className="nowrap">{isEA ? <>
                <button className={f.ea_verdict === 'AGREE' ? 'chip active' : 'chip'} onClick={() => act(() => api.post(`/api/submissions/${id}/findings/${f.id}/verdict`, { verdict: 'AGREE' }), 'Verdict recorded')}>{rtype === 'ADR' ? 'Accept' : 'Agree'}</button>
                <button className={f.ea_verdict === 'DISAGREE' ? 'chip active' : 'chip'} onClick={() => {
                  const note = window.prompt(rtype === 'ADR' ? 'Why is this ADR rejected?' : 'Why do you disagree?') ?? ''
                  act(() => api.post(`/api/submissions/${id}/findings/${f.id}/verdict`, { verdict: 'DISAGREE', note }), 'Verdict recorded')
                }}>{rtype === 'ADR' ? 'Reject' : 'Disagree'}</button></> : <Badge value={f.ea_verdict} />}
                {f.ea_note && <div className="muted small">{f.ea_note}</div>}</td>
            </tr>))}
          {(d.findings ?? []).filter((f: Any) => f.result_type === rtype).length === 0 && <tr><td colSpan={6} className="muted">None raised.</td></tr>}
        </tbody>
      </table>
      {run.patternsIdentified?.length > 0 && <>
        <h4>Patterns identified</h4>
        <ul>{run.patternsIdentified.map((p: Any, i: number) => <li key={i}><b>{p.name}</b> <span className="muted small">{p.kbRef}</span>: {p.fit}</li>)}</ul>
      </>}
    </>
  )
}

function ExceptionForm({ ruleId, onCancel, onSubmit }: { ruleId: string; onCancel: () => void; onSubmit: (b: Any) => void }) {
  const [justification, setJ] = useState('')
  const [compensatingControl, setC] = useState('')
  const [requestedDays, setD] = useState(90)
  return (
    <div className="card inset">
      <h4>Request exception for {ruleId}</h4>
      <div className="form-grid">
        <label className="wide">Justification<textarea rows={2} value={justification} onChange={e => setJ(e.target.value)} /></label>
        <label className="wide">Compensating control<textarea rows={2} value={compensatingControl} onChange={e => setC(e.target.value)} /></label>
        <label>Duration (days)<input type="number" value={requestedDays} onChange={e => setD(Number(e.target.value))} /></label>
      </div>
      <div className="actions">
        <button className="secondary" onClick={onCancel}>Cancel</button>
        <button className="primary" onClick={() => onSubmit({ ruleId, justification, compensatingControl, requestedDays })}>Submit request</button>
      </div>
    </div>
  )
}

function Facts({ d, id }: { d: Any; id: string }) {
  return (
    <>
      <h3>Artefacts</h3>
      <table className="grid">
        <thead><tr><th>File</th><th>Type</th><th>Rev</th><th>Size</th><th>SHA-256</th></tr></thead>
        <tbody>
          {d.artifacts.map((a: Any) => (
            <tr key={a.id}>
              <td><button className="link" onClick={() => api.download(`/api/submissions/${id}/artifacts/${a.id}`, a.filename)}>{a.filename}</button></td>
              <td>{a.kind}</td><td>{a.revision_no}</td><td>{(a.size_bytes / 1024).toFixed(1)} KB</td><td><code className="small">{a.sha256}</code></td>
            </tr>))}
          {d.artifacts.length === 0 && <tr><td colSpan={5} className="muted">No artefacts: assessed from the intake form only.</td></tr>}
        </tbody>
      </table>
      <h3>Facts used by the tollgate</h3>
      <p className="muted small">Precedence: intake form, then CALM model, then AI extraction. AI facts below 0.7 confidence are not trusted by rules.</p>
      <table className="grid">
        <thead><tr><th>Fact</th><th>Value</th><th>Source</th><th>Confidence</th><th>Citation</th></tr></thead>
        <tbody>
          {d.facts.map((f: Any, i: number) => (
            <tr key={i}><td><code>{f.fact_key}</code></td><td className="small value">{f.value}</td><td><span className={`badge src-${f.source}`}>{f.source}</span></td>
              <td>{Number(f.confidence).toFixed(2)}</td><td className="small muted">{f.citation}</td></tr>))}
        </tbody>
      </table>
    </>
  )
}

function Exceptions({ d, isEA, act, id }: { d: Any; isEA: boolean; act: any; id: string }) {
  if (!d.exceptions.length) return <p className="muted">No exceptions requested. The SA can request one on a failed rule that allows exceptions.</p>
  return (
    <table className="grid">
      <thead><tr><th>Rule</th><th>Justification</th><th>Days</th><th>Status</th><th>Decision</th></tr></thead>
      <tbody>
        {d.exceptions.map((e: Any) => (
          <tr key={e.id}>
            <td>{e.rule_id}<div className="muted small">v{e.rule_version}</div></td>
            <td>{e.justification}{e.compensating_control && <div className="small muted">Control: {e.compensating_control}</div>}
              <div className="small muted">by {e.requested_by_name}</div></td>
            <td>{e.requested_days}</td>
            <td><Badge value={e.status} />{e.expires_on && <div className="small muted">expires {e.expires_on}</div>}</td>
            <td>{e.status === 'REQUESTED' && isEA ? <>
              <button className="chip" onClick={() => { const note = window.prompt('Approval note (conditions, review date)'); if (note) act(() => api.post(`/api/submissions/${id}/exceptions/${e.id}/decision`, { approve: true, note }), 'Exception approved') }}>Approve</button>
              <button className="chip" onClick={() => { const note = window.prompt('Reason for rejection') ?? ''; act(() => api.post(`/api/submissions/${id}/exceptions/${e.id}/decision`, { approve: false, note }), 'Exception rejected') }}>Reject</button>
            </> : <span className="small">{e.decision_note}{e.decided_by_name && <span className="muted"> ({e.decided_by_name})</span>}</span>}</td>
          </tr>))}
      </tbody>
    </table>
  )
}

function DecisionTab({ d, isEA, act, id }: { d: Any; isEA: boolean; act: any; id: string }) {
  const [items, setItems] = useState<{ item: string; checked: boolean; note: string }[]>([])
  const [outcome, setOutcome] = useState('APPROVED_WITH_CONDITIONS')
  const [rationale, setRationale] = useState('')
  const [conditions, setConditions] = useState('')
  useEffect(() => { api.get('/api/meta/manual-checklist').then((l: string[]) => setItems(l.map(item => ({ item, checked: false, note: '' })))) }, [])
  const pending = d.submission.state === 'PENDING_EA_REVIEW'
  return (
    <>
      {d.decisions.map((x: Any) => (
        <div key={x.id} className="decision">
          <Badge value={x.outcome} /> by {x.ea_name} · {fmtDate(x.created_at)} · revision {x.revision_no}
          <p>{x.rationale}</p>{x.conditions && <p><b>Conditions:</b> {x.conditions}</p>}
        </div>))}
      {!isEA && !d.decisions.length && <p className="muted">Awaiting the Enterprise Architect's decision.</p>}
      {isEA && !pending && !d.decisions.length && <p className="muted">The submission is not awaiting EA review (state {label(d.submission.state)}).</p>}
      {isEA && pending && <>
        <h3>Manual review checklist</h3>
        <p className="muted small">Where automation is insufficient. Recorded in the evidence trail and the dossier.</p>
        {items.map((it, i) => (
          <div key={it.item} className="check-row">
            <label className="inline"><input type="checkbox" checked={it.checked} onChange={e => setItems(items.map((x, j) => j === i ? { ...x, checked: e.target.checked } : x))} /> {it.item}</label>
            <input placeholder="note" value={it.note} onChange={e => setItems(items.map((x, j) => j === i ? { ...x, note: e.target.value } : x))} />
          </div>))}
        <h3>Decision</h3>
        <div className="form-grid">
          <label>Outcome
            <select value={outcome} onChange={e => setOutcome(e.target.value)}>
              <option value="APPROVED">Approved</option>
              <option value="APPROVED_WITH_CONDITIONS">Approved with conditions</option>
              <option value="INFO_REQUESTED">Request more information</option>
              <option value="REJECTED">Rejected</option>
            </select></label>
          <label className="wide">Rationale<textarea rows={3} value={rationale} onChange={e => setRationale(e.target.value)} /></label>
          <label className="wide">Conditions<textarea rows={2} value={conditions} onChange={e => setConditions(e.target.value)} /></label>
        </div>
        <div className="actions">
          <button className="primary" onClick={() => act(() => api.post(`/api/submissions/${id}/decision`, { outcome, rationale, conditions, checklist: items }), 'Decision recorded')}>Record decision</button>
        </div>
      </>}
    </>
  )
}

function Evidence({ id }: { id: string }) {
  const [e, setE] = useState<Any | null>(null)
  useEffect(() => { api.get(`/api/submissions/${id}/evidence`).then(setE) }, [id])
  if (!e) return <p className="muted">Loading…</p>
  return (
    <>
      <div className={e.verification.valid ? 'alert ok' : 'alert error'}>
        Hash chain {e.verification.valid ? 'verified' : 'BROKEN: ' + e.verification.problem} · {e.verification.events} events · head <code>{e.verification.headHash.slice(0, 16)}…</code>
      </div>
      <table className="grid">
        <thead><tr><th>#</th><th>Event</th><th>Actor</th><th>Time</th><th>Payload</th><th>Hash</th></tr></thead>
        <tbody>
          {e.events.map((ev: Any) => (
            <tr key={ev.id}><td>{ev.seq}</td><td>{label(ev.type)}</td><td className="small">{ev.actor}</td><td className="small nowrap">{fmtDate(ev.createdAt)}</td>
              <td><details><summary className="small">view</summary><pre>{JSON.stringify(JSON.parse(ev.payload), null, 2)}</pre></details></td>
              <td><code className="small">{ev.eventHash.slice(0, 16)}…</code></td></tr>))}
        </tbody>
      </table>
    </>
  )
}
