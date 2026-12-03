import { useEffect, useRef, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { api } from '../api'

type Field = { key: string; label: string; type: 'text' | 'textarea' | 'number' | 'select' | 'yesno'; options?: string[]; hint?: string; required?: boolean }
type Section = { id: string; title: string; intro: string; fields: Field[] }
type Form = Record<string, any>

const SECTIONS: Section[] = [
  { id: 'solution', title: 'Solution basics', intro: 'Only the solution name is required. Everything else can come from your documents.', fields: [
    { key: 'name', label: 'Solution name', type: 'text', required: true },
    { key: 'description', label: 'Short description', type: 'textarea' },
    { key: 'businessUnit', label: 'Business unit', type: 'text' },
    { key: 'owner', label: 'Solution owner', type: 'text' },
    { key: 'lifecycle', label: 'Change type', type: 'select', options: ['NEW', 'CHANGE', 'DECOMMISSION'] },
    { key: 'appType', label: 'Application type', type: 'select', options: ['BESPOKE', 'COTS', 'SAAS', 'LEGACY'] },
    { key: 'customerFacing', label: 'Customer facing?', type: 'yesno' },
    { key: 'exposure', label: 'Exposure', type: 'select', options: ['INTERNAL', 'EXTERNAL'] },
    { key: 'architectureStyle', label: 'Architecture style', type: 'text', hint: 'e.g. Microservices, Modular monolith, Event-driven' },
    { key: 'techStack', label: 'Technology stack', type: 'text' },
  ] },
  { id: 'business', title: 'Business', intro: 'What, why and who (ARB taxonomy: Business Architecture).', fields: [
    { key: 'problemStatement', label: 'Problem statement / use case', type: 'textarea' },
    { key: 'capabilities', label: 'Business capabilities impacted', type: 'text' },
    { key: 'successMetrics', label: 'Success metrics (incl. customer KPI)', type: 'textarea' },
    { key: 'users', label: 'Users, roles and regions', type: 'text' },
    { key: 'operatingHours', label: 'Operating hours', type: 'select', options: ['24x7', 'BUSINESS_HOURS', 'BATCH_WINDOW'] },
  ] },
  { id: 'nfr', title: 'Quality of service (NFRs)', intro: 'Scalability, performance, HA and resilience.', fields: [
    { key: 'availability', label: 'Availability target (%)', type: 'number', hint: 'e.g. 99.95' },
    { key: 'rpoMinutes', label: 'RPO (minutes)', type: 'number' },
    { key: 'rtoMinutes', label: 'RTO (minutes)', type: 'number' },
    { key: 'responseTimeMs', label: 'Response time target (ms)', type: 'number' },
    { key: 'tps', label: 'Peak transactions per second', type: 'number' },
    { key: 'concurrentUsers', label: 'Concurrent users', type: 'number' },
    { key: 'spofs', label: 'Single points of failure', type: 'text', hint: 'Type "None" if there are none' },
    { key: 'spofMitigation', label: 'SPOF mitigation', type: 'text' },
  ] },
  { id: 'data', title: 'Data', intro: 'Classification, privacy and lifecycle.', fields: [
    { key: 'classification', label: 'Highest data classification', type: 'select', options: ['PUBLIC', 'INTERNAL', 'CONFIDENTIAL', 'RESTRICTED'] },
    { key: 'containsPii', label: 'Contains personal data (PII)?', type: 'yesno' },
    { key: 'residency', label: 'Data residency', type: 'text' },
    { key: 'consentMechanism', label: 'Consent / lawful basis mechanism', type: 'text' },
    { key: 'retentionPeriod', label: 'Retention period', type: 'text', hint: 'e.g. 7 years' },
    { key: 'owner', label: 'Data owner', type: 'text' },
  ] },
  { id: 'security', title: 'Security', intro: 'Identity, access and secrets.', fields: [
    { key: 'userAuth', label: 'User authentication', type: 'select', options: ['OIDC', 'SAML', 'OAUTH2', 'BASIC', 'NONE'] },
    { key: 'serviceAuth', label: 'Service-to-service authentication', type: 'select', options: ['MTLS', 'OAUTH2_CLIENT_CREDENTIALS', 'API_KEY', 'NONE'] },
    { key: 'authorization', label: 'Authorisation model', type: 'select', options: ['RBAC', 'ABAC', 'NONE'] },
    { key: 'secretsManagement', label: 'Secrets management', type: 'select', options: ['VAULT', 'KMS', 'CLOUD_SECRET_MANAGER', 'HSM', 'ENV_VARS', 'CONFIG_FILE', 'NONE'] },
    { key: 'encryptionAtRest', label: 'Encryption at rest?', type: 'yesno' },
  ] },
  { id: 'infra', title: 'Infrastructure and DevSecOps', intro: 'Hosting, automation and engineering controls.', fields: [
    { key: 'hosting', label: 'Hosting', type: 'select', options: ['PUBLIC_CLOUD', 'PRIVATE_CLOUD', 'ON_PREM', 'HYBRID', 'SAAS'] },
    { key: 'iac', label: 'Infrastructure as code?', type: 'yesno' },
    { key: 'environments', label: 'Environments', type: 'text', hint: 'e.g. dev, test, pre-prod, prod' },
  ] },
]
const DEVSECOPS: Field[] = [
  { key: 'cicd', label: 'CI/CD toolchain', type: 'text' },
  { key: 'sast', label: 'SAST in pipeline?', type: 'yesno' },
  { key: 'dast', label: 'DAST / VAPT planned?', type: 'yesno' },
  { key: 'threatModel', label: 'Threat model done?', type: 'yesno' },
  { key: 'observability', label: 'Observability (logs, metrics, traces)', type: 'text' },
  { key: 'healthChecks', label: 'Health checks?', type: 'yesno' },
]
const INTEGRATION_COLS: Field[] = [
  { key: 'name', label: 'Name', type: 'text' },
  { key: 'provider', label: 'Provider', type: 'text' },
  { key: 'consumer', label: 'Consumer', type: 'text' },
  { key: 'pattern', label: 'Pattern', type: 'select', options: ['API', 'FILE', 'MSG', 'EVENT'] },
  { key: 'style', label: 'Style', type: 'select', options: ['SYNC', 'ASYNC', 'BATCH', 'REAL_TIME'] },
  { key: 'frequency', label: 'Frequency', type: 'text' },
  { key: 'data', label: 'Data', type: 'text' },
  { key: 'classification', label: 'Classification', type: 'select', options: ['PUBLIC', 'INTERNAL', 'CONFIDENTIAL', 'RESTRICTED'] },
  { key: 'protocol', label: 'Protocol', type: 'select', options: ['HTTPS', 'MTLS', 'TLS', 'SFTP', 'KAFKA_TLS', 'AMQPS', 'HTTP', 'FTP'] },
  { key: 'viaGateway', label: 'Via gateway', type: 'yesno' },
  { key: 'crossDomain', label: 'Cross-domain', type: 'yesno' },
  { key: 'external', label: 'External', type: 'yesno' },
  { key: 'specRef', label: 'OpenAPI/AsyncAPI ref', type: 'text' },
  { key: 'versioning', label: 'Versioning', type: 'text' },
]

const STEPS = ['Solution basics', 'Artefacts', 'Business', 'Integrations', 'NFRs', 'Data', 'Security', 'Infra & DevSecOps', 'Review & submit']
const ACCEPT = '.md,.markdown,.txt,.pdf,.svg,.png,.jpg,.jpeg,.json'

function kindOf(name: string) {
  const n = name.toLowerCase()
  if (n.endsWith('.json')) return 'CALM JSON'
  if (n.endsWith('.svg')) return 'SVG diagram'
  if (n.match(/\.(png|jpe?g)$/)) return 'Image diagram'
  if (n.endsWith('.pdf')) return 'PDF'
  return 'Markdown/text'
}

function Input({ f, value, onChange }: { f: Field; value: any; onChange: (v: any) => void }) {
  if (f.type === 'textarea') return <textarea rows={3} value={value ?? ''} onChange={e => onChange(e.target.value)} />
  if (f.type === 'select') return (
    <select value={value ?? ''} onChange={e => onChange(e.target.value || null)}>
      <option value="">Not stated</option>
      {f.options!.map(o => <option key={o} value={o}>{o.replace(/_/g, ' ')}</option>)}
    </select>)
  if (f.type === 'yesno') return (
    <select value={value === true ? 'yes' : value === false ? 'no' : ''} onChange={e => onChange(e.target.value === '' ? null : e.target.value === 'yes')}>
      <option value="">Not stated</option><option value="yes">Yes</option><option value="no">No</option>
    </select>)
  if (f.type === 'number') return <input type="number" step="any" value={value ?? ''} onChange={e => onChange(e.target.value === '' ? null : Number(e.target.value))} />
  return <input value={value ?? ''} onChange={e => onChange(e.target.value)} />
}

function Fields({ fields, data, set }: { fields: Field[]; data: Form; set: (k: string, v: any) => void }) {
  return (
    <div className="form-grid">
      {fields.map(f => (
        <label key={f.key} className={f.type === 'textarea' ? 'wide' : ''}>
          {f.label}{f.required && <span className="req"> *</span>}
          <Input f={f} value={data?.[f.key]} onChange={v => set(f.key, v)} />
          {f.hint && <span className="hint">{f.hint}</span>}
        </label>
      ))}
    </div>
  )
}

export default function IntakeWizard() {
  const { id } = useParams()
  const resubmit = Boolean(id)
  const nav = useNavigate()
  const [step, setStep] = useState(0)
  const [form, setForm] = useState<Form>({ solution: {}, business: {}, nfr: {}, data: {}, security: {}, infra: {}, devsecops: {}, integrations: [] })
  const [files, setFiles] = useState<File[]>([])
  const [existing, setExisting] = useState<any[]>([])
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [drag, setDrag] = useState(false)
  const fileInput = useRef<HTMLInputElement>(null)

  useEffect(() => {
    if (!id) return
    api.get(`/api/submissions/${id}`).then(d => {
      setForm({ solution: {}, business: {}, nfr: {}, data: {}, security: {}, infra: {}, devsecops: {}, integrations: [], ...d.form })
      setExisting(d.artifacts)
    }).catch(e => setError(e.message))
  }, [id])

  const setField = (section: string) => (k: string, v: any) => setForm(f => ({ ...f, [section]: { ...f[section], [k]: v } }))
  const addFiles = (list: FileList | null) => {
    if (!list) return
    const picked = Array.from(list) // copy now: the FileList is cleared when the input is reset
    setFiles(prev => [...prev, ...picked.filter(f => !prev.some(p => p.name === f.name && p.size === f.size))])
  }
  const integrations: Form[] = form.integrations ?? []
  const setIntegration = (i: number, k: string, v: any) =>
    setForm(f => ({ ...f, integrations: f.integrations.map((r: Form, j: number) => (j === i ? { ...r, [k]: v } : r)) }))

  async function submit() {
    setError('')
    if (!form.solution?.name?.trim()) { setStep(0); setError('Solution name is required'); return }
    setBusy(true)
    const fd = new FormData()
    fd.append('form', new Blob([JSON.stringify(form)], { type: 'application/json' }))
    files.forEach(f => fd.append('files', f))
    if (resubmit) fd.append('note', note)
    try {
      const res = await api.postForm(resubmit ? `/api/submissions/${id}/resubmit` : '/api/submissions', fd)
      nav(`/submissions/${res.id}`)
    } catch (e) { setError((e as Error).message) } finally { setBusy(false) }
  }

  const filled = (o: Form) => Object.values(o ?? {}).filter(v => v !== null && v !== '' && v !== undefined).length

  return (
    <div>
      <div className="page-head"><h2>{resubmit ? 'Update and resubmit' : 'Solution intake'}</h2></div>
      <ol className="stepper">
        {STEPS.map((s, i) => (
          <li key={s} className={i === step ? 'active' : i < step ? 'done' : ''} onClick={() => setStep(i)}>{i + 1}. {s}</li>
        ))}
      </ol>
      <div className="card">
        {step === 0 && <><h3>Solution basics</h3><p className="muted">{SECTIONS[0].intro}</p><Fields fields={SECTIONS[0].fields} data={form.solution} set={setField('solution')} /></>}

        {step === 1 && <>
          <h3>Solution artefacts</h3>
          <p className="muted">Attach as many or as few documents and diagrams as you have: none is fine, the form alone can be assessed.
            Accepted: Markdown or text, PDF documents, PDF/SVG/PNG/JPG diagrams, and FINOS CALM 1.0 JSON. Max 20 MB per file.</p>
          <div className={drag ? 'dropzone over' : 'dropzone'}
               onDragOver={e => { e.preventDefault(); setDrag(true) }} onDragLeave={() => setDrag(false)}
               onDrop={e => { e.preventDefault(); setDrag(false); addFiles(e.dataTransfer.files) }}
               onClick={() => fileInput.current?.click()}>
            Drop files here or click to browse
            <input ref={fileInput} type="file" multiple accept={ACCEPT} hidden onChange={e => { addFiles(e.target.files); e.target.value = '' }} />
          </div>
          {existing.length > 0 && <>
            <h4>Already submitted ({existing.length})</h4>
            <ul className="files">{existing.map(a => <li key={a.id}>{a.filename} <span className="muted small">{a.kind} · rev {a.revision_no}</span></li>)}</ul>
          </>}
          <h4>{resubmit ? 'New files for this revision' : 'Selected files'} ({files.length})</h4>
          <ul className="files">
            {files.map((f, i) => <li key={f.name + i}>{f.name} <span className="muted small">{kindOf(f.name)} · {(f.size / 1024).toFixed(0)} KB</span>
              <button className="link" onClick={() => setFiles(files.filter((_, j) => j !== i))}>remove</button></li>)}
            {files.length === 0 && <li className="muted">No files selected.</li>}
          </ul>
        </>}

        {step === 2 && <><h3>Business</h3><p className="muted">{SECTIONS[1].intro} Optional.</p><Fields fields={SECTIONS[1].fields} data={form.business} set={setField('business')} /></>}

        {step === 3 && <>
          <h3>Integration catalogue</h3>
          <p className="muted">One row per interface (ARB taxonomy section 4). Optional if your documents or CALM model describe them.</p>
          <div className="scroll-x">
            <table className="grid compact">
              <thead><tr>{INTEGRATION_COLS.map(c => <th key={c.key}>{c.label}</th>)}<th /></tr></thead>
              <tbody>
                {integrations.map((r, i) => (
                  <tr key={i}>
                    {INTEGRATION_COLS.map(c => <td key={c.key}><Input f={c} value={r[c.key]} onChange={v => setIntegration(i, c.key, v)} /></td>)}
                    <td><button className="link" onClick={() => setForm(f => ({ ...f, integrations: f.integrations.filter((_: any, j: number) => j !== i) }))}>remove</button></td>
                  </tr>))}
              </tbody>
            </table>
          </div>
          <button className="secondary" onClick={() => setForm(f => ({ ...f, integrations: [...(f.integrations ?? []), {}] }))}>Add integration</button>
        </>}

        {step === 4 && <><h3>{SECTIONS[2].title}</h3><p className="muted">{SECTIONS[2].intro} Optional.</p><Fields fields={SECTIONS[2].fields} data={form.nfr} set={setField('nfr')} /></>}
        {step === 5 && <><h3>{SECTIONS[3].title}</h3><p className="muted">{SECTIONS[3].intro} Optional.</p><Fields fields={SECTIONS[3].fields} data={form.data} set={setField('data')} /></>}
        {step === 6 && <><h3>{SECTIONS[4].title}</h3><p className="muted">{SECTIONS[4].intro} Optional.</p><Fields fields={SECTIONS[4].fields} data={form.security} set={setField('security')} /></>}
        {step === 7 && <>
          <h3>{SECTIONS[5].title}</h3><p className="muted">{SECTIONS[5].intro} Optional.</p>
          <Fields fields={SECTIONS[5].fields} data={form.infra} set={setField('infra')} />
          <h4>DevSecOps</h4>
          <Fields fields={DEVSECOPS} data={form.devsecops} set={setField('devsecops')} />
        </>}

        {step === 8 && <>
          <h3>Review and submit</h3>
          <table className="grid summary">
            <tbody>
              <tr><th>Solution</th><td>{form.solution?.name || <span className="req">missing</span>}</td></tr>
              <tr><th>Artefacts</th><td>{files.length} new file(s){existing.length ? `, ${existing.length} already submitted` : ''}</td></tr>
              <tr><th>Integrations</th><td>{integrations.length} row(s)</td></tr>
              {['business', 'nfr', 'data', 'security', 'infra', 'devsecops'].map(s => <tr key={s}><th>{s.toUpperCase()}</th><td>{filled(form[s])} field(s) stated</td></tr>)}
            </tbody>
          </table>
          <p className="muted">After you submit, the agent runs the governance rules, extracts facts from your artefacts and reviews them
            against the EA knowledge base. Mandatory information that cannot be found is requested back from you.</p>
          {resubmit && <label className="wide">What changed in this revision?<textarea rows={2} value={note} onChange={e => setNote(e.target.value)} /></label>}
        </>}

        {error && <div className="alert error">{error}</div>}
        <div className="actions">
          {step > 0 && <button className="secondary" onClick={() => setStep(step - 1)}>Back</button>}
          {step < STEPS.length - 1 && <button className="primary" onClick={() => setStep(step + 1)}>Next</button>}
          {step < STEPS.length - 1 && step > 0 && <button className="secondary" onClick={() => setStep(STEPS.length - 1)}>Skip to review</button>}
          {step === STEPS.length - 1 && <button className="primary" disabled={busy} onClick={submit}>{busy ? 'Submitting…' : resubmit ? 'Resubmit for review' : 'Submit for review'}</button>}
        </div>
      </div>
    </div>
  )
}
