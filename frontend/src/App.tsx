import { lazy, Suspense } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { Toaster } from 'sonner';
import { AuthProvider, useAuth } from './auth/AuthContext';
import { OrgProvider, useOrg } from './auth/OrgContext';
import { AppShell } from './components/AppShell';
import { ErrorBanner, Spinner } from './components/ui';
import { ThemeProvider, useTheme } from './theme/ThemeContext';
import { ForgotPasswordPage, LoginPage, OAuthCallbackPage, RegisterPage } from './pages/AuthPages';
import { CreateOrgPage } from './pages/CreateOrg';
import { OverviewPage } from './pages/Overview';
import { ProjectsPage } from './pages/Projects';

// Module pages are heavier (charts, long tables) and visited less often than Overview/Projects — load on demand.
const AiPage = lazy(() => import('./pages/AiInfra').then((m) => ({ default: m.AiPage })));
const ApiManagementPage = lazy(() => import('./pages/ApiManagement').then((m) => ({ default: m.ApiManagementPage })));
const AuthenticationPage = lazy(() => import('./pages/Authentication').then((m) => ({ default: m.AuthenticationPage })));
const BillingPage = lazy(() => import('./pages/Billing').then((m) => ({ default: m.BillingPage })));
const DatabasesPage = lazy(() => import('./pages/Databases').then((m) => ({ default: m.DatabasesPage })));
const DeploymentsPage = lazy(() => import('./pages/Deployments').then((m) => ({ default: m.DeploymentsPage })));
const IntegrationsPage = lazy(() => import('./pages/Integrations').then((m) => ({ default: m.IntegrationsPage })));
const MonitoringPage = lazy(() => import('./pages/Monitoring').then((m) => ({ default: m.MonitoringPage })));
const NotificationsPage = lazy(() => import('./pages/Notifications').then((m) => ({ default: m.NotificationsPage })));
const RealtimePage = lazy(() => import('./pages/Realtime').then((m) => ({ default: m.RealtimePage })));
const RouterPage = lazy(() => import('./pages/Router').then((m) => ({ default: m.RouterPage })));
const StoragePage = lazy(() => import('./pages/Storage').then((m) => ({ default: m.StoragePage })));
const WorkflowsPage = lazy(() => import('./pages/Workflows').then((m) => ({ default: m.WorkflowsPage })));
const ProjectDetailPage = lazy(() => import('./pages/ProjectDetail').then((m) => ({ default: m.ProjectDetailPage })));
const SettingsPage = lazy(() => import('./pages/Settings').then((m) => ({ default: m.SettingsPage })));
const TeamPage = lazy(() => import('./pages/Team').then((m) => ({ default: m.TeamPage })));

function RouteFallback() {
  return <div className="grid place-items-center py-24"><Spinner /></div>;
}

function Protected() {
  const { user, loading, restoreError, retrySession } = useAuth();
  if (loading) return <div className="grid min-h-screen place-items-center"><Spinner /></div>;
  if (restoreError) return <div className="mx-auto max-w-lg p-8"><ErrorBanner message={restoreError} onRetry={retrySession} /></div>;
  if (!user) return <Navigate to="/login" replace />;
  return <OrgProvider><OrgGate /></OrgProvider>;
}

function OrgGate() {
  const { current, loading, error, reload } = useOrg();
  if (loading) return <div className="grid min-h-screen place-items-center"><Spinner /></div>;
  if (error) return <div className="mx-auto max-w-md p-8"><ErrorBanner message={error} onRetry={() => void reload()} /></div>;
  if (!current) return <CreateOrgPage />;
  return (
    <Suspense fallback={<RouteFallback />}>
      <Routes>
        <Route element={<AppShell />}>
          <Route index element={<OverviewPage />} />
          <Route path="projects" element={<ProjectsPage />} />
          <Route path="projects/:projectId" element={<ProjectDetailPage />} />
          <Route path="team" element={<TeamPage key={current.id} />} />
          <Route path="settings" element={<SettingsPage />} />
          <Route path="databases" element={<DatabasesPage />} />
          <Route path="router" element={<RouterPage />} />
          <Route path="authentication" element={<AuthenticationPage />} />
          <Route path="api-management" element={<ApiManagementPage />} />
          <Route path="storage" element={<StoragePage />} />
          <Route path="realtime" element={<RealtimePage />} />
          <Route path="notifications" element={<NotificationsPage />} />
          <Route path="workflows" element={<WorkflowsPage />} />
          <Route path="deployments" element={<DeploymentsPage />} />
          <Route path="monitoring" element={<MonitoringPage />} />
          <Route path="ai" element={<AiPage />} />
          <Route path="integrations" element={<IntegrationsPage />} />
          <Route path="billing" element={<BillingPage />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Route>
      </Routes>
    </Suspense>
  );
}

function PublicOnly({ children }: { children: JSX.Element }) {
  const { user, loading } = useAuth();
  if (loading) return null;
  return user ? <Navigate to="/" replace /> : children;
}

function ThemedToaster() {
  const { theme } = useTheme();
  return (
    <Toaster theme={theme} position="top-right" toastOptions={{
      style: {
        background: 'rgb(var(--bg-surface-elevated))', border: '1px solid rgb(var(--border-primary))',
        color: 'rgb(var(--text-primary))', borderRadius: '10px', fontSize: '13.5px',
      },
    }} />
  );
}

export default function App() {
  return (
    <BrowserRouter>
      <ThemeProvider>
        <AuthProvider>
          <ThemedToaster />
          <Routes>
            <Route path="/login" element={<PublicOnly><LoginPage /></PublicOnly>} />
            <Route path="/register" element={<PublicOnly><RegisterPage /></PublicOnly>} />
            <Route path="/forgot-password" element={<ForgotPasswordPage />} />
            <Route path="/auth/callback" element={<OAuthCallbackPage />} />
            <Route path="/*" element={<Protected />} />
          </Routes>
        </AuthProvider>
      </ThemeProvider>
    </BrowserRouter>
  );
}
