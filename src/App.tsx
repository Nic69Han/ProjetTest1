import { BrowserRouter, Routes, Route } from 'react-router-dom';
import { Layout } from './components/layout';
import { Dashboard, Articles, Overlays, VisionAlgorithms, Expert, Stats, History, Users, Audit } from './pages';
import { useNotificationStore } from './store/notificationStore';
import { useSettingsStore } from './store/settingsStore';
import { useProductionStore } from './store/productionStore';
import { ToastContainer } from './components/ui';
import { useSimulation } from './hooks';
import { useEffect } from 'react';

function AppContent() {
  // Activer la simulation temps réel
  const { isRunning } = useSimulation();

  const { toasts, dismissToast } = useNotificationStore();
  const { theme } = useSettingsStore();
  const { incrementProduction } = useProductionStore();

  // Apply theme to document
  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark');
    document.documentElement.classList.toggle('light', theme === 'light');
  }, [theme]);

  return (
    <div className={theme === 'light' ? 'light-theme' : ''}>
      <Routes>
        <Route path="/" element={<Layout />}>
          <Route index element={<Dashboard />} />
          <Route path="articles" element={<Articles />} />
          <Route path="overlays" element={<Overlays />} />
          <Route path="vision" element={<VisionAlgorithms />} />
          <Route path="expert" element={<Expert />} />
          <Route path="stats" element={<Stats />} />
          <Route path="history" element={<History />} />
          <Route path="users" element={<Users />} />
          <Route path="audit" element={<Audit />} />
        </Route>
      </Routes>
      <ToastContainer toasts={toasts} onDismiss={dismissToast} />
    </div>
  );
}

function App() {
  return (
    <BrowserRouter>
      <AppContent />
    </BrowserRouter>
  );
}

export default App;
