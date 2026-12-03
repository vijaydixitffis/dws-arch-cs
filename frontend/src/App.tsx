import { Navigate, Route, Routes, Link, useNavigate, NavLink } from 'react-router-dom'
import { currentUser, logout } from './api'
import Login from './pages/Login'
import SubmissionList from './pages/SubmissionList'
import IntakeWizard from './pages/IntakeWizard'
import SubmissionView from './pages/SubmissionView'

function Shell({ children }: { children: React.ReactNode }) {
  const user = currentUser()
  const nav = useNavigate()
  if (!user) return <Navigate to="/login" replace />
  return (
    <>
      <header className="topbar">
        <Link to="/" className="brand">ARB AI Agent</Link>
        <nav>
          {user.role === 'SA' && <>
            <NavLink to="/" end>My submissions</NavLink>
            <NavLink to="/intake">New submission</NavLink>
          </>}
          {user.role !== 'SA' && <NavLink to="/" end>Review queue</NavLink>}
        </nav>
        <div className="userbox">
          <span>{user.fullName}</span>
          <span className="role">{user.role}</span>
          <button className="link" onClick={() => { logout(); nav('/login') }}>Sign out</button>
        </div>
      </header>
      <main className="content">{children}</main>
      <footer className="footer">ARB AI Agent MVP1 · AI output is advisory; Enterprise Architects make the decision.</footer>
    </>
  )
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route path="/" element={<Shell><SubmissionList /></Shell>} />
      <Route path="/intake" element={<Shell><IntakeWizard /></Shell>} />
      <Route path="/submissions/:id" element={<Shell><SubmissionView /></Shell>} />
      <Route path="/submissions/:id/resubmit" element={<Shell><IntakeWizard /></Shell>} />
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  )
}
