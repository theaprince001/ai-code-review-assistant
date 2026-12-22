import { useEffect, useRef, useState } from 'react'
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { useAuth } from '../auth/AuthContext.jsx'
import { BrandLockup } from './Brand.jsx'

const navigation = [
  { to: '/', label: 'Overview', mark: 'OV', end: true },
  { to: '/repositories', label: 'Repositories', mark: 'RE' },
  { to: '/reviews', label: 'Reviews', mark: 'RV' },
  { to: '/settings', label: 'Settings', mark: 'ST' },
]

function pageTitle(pathname) {
  if (pathname.startsWith('/repositories/')) return 'Repository detail'
  if (pathname.startsWith('/reviews/')) return 'Review detail'
  if (pathname === '/repositories') return 'Repositories'
  if (pathname === '/reviews') return 'Review history'
  if (pathname === '/settings') return 'Settings'
  return 'Overview'
}

export default function AppShell() {
  const [menuOpen, setMenuOpen] = useState(false)
  const menuWasOpen = useRef(false)
  const menuButton = useRef(null)
  const navigationRegion = useRef(null)
  const { user, logout } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const github = useQuery({
    queryKey: queryKeys.githubConnection,
    queryFn: ({ signal }) => api.get('/api/github/connection', signal),
  })

  useEffect(() => {
    if (menuOpen) navigationRegion.current?.querySelector('nav a')?.focus()
    else if (menuWasOpen.current) menuButton.current?.focus()
    menuWasOpen.current = menuOpen
  }, [menuOpen])

  function handleNavigationKeyDown(event) {
    if (event.key === 'Escape' && menuOpen) {
      event.preventDefault()
      setMenuOpen(false)
    }
  }

  function signOut() {
    logout()
    navigate('/login', { replace: true })
  }

  return (
    <div className="app-shell">
      <aside id="primary-navigation" ref={navigationRegion} onKeyDown={handleNavigationKeyDown} className={`sidebar ${menuOpen ? 'sidebar-open' : ''}`}>
        <BrandLockup to="/" className="app-brand" onClick={() => setMenuOpen(false)} />
        <div className="workspace-label">WORKSPACE</div>
        <nav className="side-nav" aria-label="Primary navigation">
          {navigation.map((item) => <NavLink key={item.to} to={item.to} end={item.end} onClick={() => setMenuOpen(false)} className={({ isActive }) => `nav-item ${isActive ? 'nav-item-active' : ''}`}><span className="nav-mark" aria-hidden="true">{item.mark}</span><span>{item.label}</span></NavLink>)}
        </nav>
        <div className="sidebar-bottom">
          <div className="sidebar-connection"><span className={`connection-indicator ${github.data?.connected ? 'is-connected' : ''}`}><i aria-hidden="true" />{github.isPending ? 'Checking GitHub' : github.data?.connected ? 'GitHub connected' : 'GitHub not connected'}</span><Link to="/settings">Manage connection <span aria-hidden="true">↗</span></Link></div>
        </div>
      </aside>
      {menuOpen && <button className="mobile-scrim" type="button" aria-label="Close navigation" onClick={() => setMenuOpen(false)} />}
      <div className="main-column">
        <header className="topbar">
          <button ref={menuButton} className="mobile-menu-button" type="button" aria-expanded={menuOpen} aria-controls="primary-navigation" onClick={() => setMenuOpen((open) => !open)}><span /><span /><span /><span className="sr-only">Toggle navigation</span></button>
          <div className="breadcrumb"><span>Workspace</span><span aria-hidden="true">/</span><strong>{pageTitle(location.pathname)}</strong></div>
          <div className="topbar-user"><span className={`connection-indicator topbar-connection ${github.data?.connected ? 'is-connected' : ''}`}><i aria-hidden="true" />{github.data?.connected ? 'GitHub ready' : 'GitHub disconnected'}</span><Link className="user-chip" to="/settings"><span className="avatar" aria-hidden="true">{(user?.email || 'U').charAt(0).toUpperCase()}</span><span className="user-email">{user?.email}</span></Link><button className="button button-quiet topbar-logout" type="button" onClick={signOut}>Sign out</button></div>
        </header>
        <main className="page-content"><Outlet /></main>
      </div>
    </div>
  )
}
