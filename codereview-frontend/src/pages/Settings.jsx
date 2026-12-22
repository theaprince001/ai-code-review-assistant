import { useAuth } from '../auth/AuthContext.jsx'
import GitHubConnectionCard from '../components/GitHubConnectionCard.jsx'
import { formatDate } from '../utils/format.js'

export default function Settings() {
  const { user } = useAuth()
  return <div className="page-stack">
    <header className="page-heading"><div><div className="eyebrow">Account preferences</div><h1>Settings</h1><p>Manage your account and GitHub access for repository reviews.</p></div></header>
    <section className="panel profile-panel"><div className="panel-heading"><div><div className="eyebrow">Account</div><h2>Profile</h2></div><span className="quiet-tag">Read only</span></div><dl className="profile-details"><div><dt>Email</dt><dd>{user.email}</dd></div><div><dt>Account created</dt><dd>{formatDate(user.createdAt, true)}</dd></div></dl></section>
    <GitHubConnectionCard />
    <section className="session-note panel"><div><div className="eyebrow">Session</div><p>Sign in again after reloading the page or closing this tab.</p></div></section>
  </div>
}
