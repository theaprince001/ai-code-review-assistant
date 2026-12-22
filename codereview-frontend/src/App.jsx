import { useEffect } from 'react'
import { Navigate, Outlet, Route, Routes, useLocation } from 'react-router-dom'
import { AuthProvider, useAuth } from './auth/AuthContext.jsx'
import AppShell from './components/AppShell.jsx'
import Login from './pages/Login.jsx'
import Overview from './pages/Overview.jsx'
import Repositories from './pages/Repositories.jsx'
import RepositoryDetail from './pages/RepositoryDetail.jsx'
import ReviewList from './pages/ReviewList.jsx'
import ReviewDetail from './pages/ReviewDetail.jsx'
import Settings from './pages/Settings.jsx'

function ProtectedRoute() {
  const { user } = useAuth()
  const location = useLocation()
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  return <Outlet />
}

function pageTitle(pathname) {
  if (pathname === '/login') return 'Sign in'
  if (pathname === '/register') return 'Create an account'
  if (pathname === '/claim-legacy') return 'Claim an existing account'
  if (pathname === '/repositories') return 'Repositories'
  if (pathname.startsWith('/repositories/')) return 'Repository details'
  if (pathname === '/reviews') return 'Reviews'
  if (pathname.startsWith('/reviews/')) return 'Review details'
  if (pathname === '/settings') return 'Settings'
  return 'Overview'
}

function AppRoutes() {
  const location = useLocation()

  useEffect(() => {
    document.title = `${pageTitle(location.pathname)} | Patchvane`
  }, [location.pathname])

  return (
    <Routes>
      <Route path="/login" element={<Login mode="login" />} />
      <Route path="/register" element={<Login mode="register" />} />
      <Route path="/claim-legacy" element={<Login mode="claim" />} />
      <Route element={<ProtectedRoute />}>
        <Route element={<AppShell />}>
          <Route index element={<Overview />} />
          <Route path="repositories" element={<Repositories />} />
          <Route path="repositories/:repositoryId" element={<RepositoryDetail />} />
          <Route path="reviews" element={<ReviewList />} />
          <Route path="reviews/:reviewId" element={<ReviewDetail />} />
          <Route path="settings" element={<Settings />} />
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  )
}

export default function App() {
  return <AuthProvider><AppRoutes /></AuthProvider>
}
