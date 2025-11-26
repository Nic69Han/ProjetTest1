import { NavLink } from 'react-router-dom';
import {
  LayoutDashboard,
  Package,
  Layers,
  Cpu,
  Settings,
  BarChart3,
  Play,
  Pause,
  Check,
  X,
  History,
  Users,
  FileText,
  Sun,
  Moon,
  Globe,
} from 'lucide-react';
import { cn } from '../../lib/utils';
import { useAppStore } from '../../store/appStore';
import { useUserStore } from '../../store/userStore';
import { useNotificationStore } from '../../store/notificationStore';
import { useSettingsStore } from '../../store/settingsStore';
import { Button } from '../ui';

const navItems = [
  { to: '/', icon: LayoutDashboard, label: 'Dashboard', permission: 'canViewDashboard' as const },
  { to: '/articles', icon: Package, label: 'Articles', permission: 'canViewArticles' as const },
  { to: '/overlays', icon: Layers, label: 'Zones d\'inspection', permission: 'canViewOverlays' as const },
  { to: '/vision', icon: Cpu, label: 'Algorithmes Vision', permission: 'canViewOverlays' as const },
  { to: '/expert', icon: Settings, label: 'Expert', permission: 'canViewExpert' as const },
  { to: '/stats', icon: BarChart3, label: 'Statistiques', permission: 'canViewStats' as const },
  { to: '/history', icon: History, label: 'Historique', permission: 'canViewHistory' as const },
  { to: '/users', icon: Users, label: 'Utilisateurs', permission: 'canManageUsers' as const },
  { to: '/audit', icon: FileText, label: 'Journal d\'audit', permission: 'canManageUsers' as const },
];

export function Sidebar() {
  const { mode, setMode, isLive, toggleLive, applyDraftToProduction, discardDraft } =
    useAppStore();
  const { hasPermission } = useUserStore();
  const { addToast } = useNotificationStore();
  const { theme, toggleTheme, language, setLanguage } = useSettingsStore();

  const isDraft = mode === 'draft';
  const canSwitchToDraft = hasPermission('canSwitchToDraft');

  const handleApply = () => {
    applyDraftToProduction();
    addToast('success', 'Configuration appliquée', 'Les modifications ont été appliquées à la production');
  };

  const handleDiscard = () => {
    discardDraft();
    addToast('info', 'Modifications annulées', 'Le brouillon a été réinitialisé');
  };

  return (
    <aside className="w-64 bg-slate-800/50 border-r border-slate-700/50 flex flex-col h-screen">
      {/* Logo */}
      <div className="p-4 border-b border-slate-700/50">
        <h1 className="text-xl font-bold text-white flex items-center gap-2">
          <div className="w-8 h-8 bg-blue-600 rounded-lg flex items-center justify-center">
            <Layers className="w-5 h-5" />
          </div>
          Vision Inspector
        </h1>
      </div>

      {/* Navigation */}
      <nav className="flex-1 p-3 space-y-1 overflow-y-auto">
        {navItems
          .filter((item) => !item.permission || hasPermission(item.permission))
          .map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors',
                  isActive
                    ? 'bg-blue-600/20 text-blue-400'
                    : 'text-slate-400 hover:text-white hover:bg-slate-700/50'
                )
              }
            >
              <item.icon className="w-5 h-5" />
              {item.label}
            </NavLink>
          ))}
      </nav>

      {/* Mode Toggle */}
      <div className="p-3 border-t border-slate-700/50">
        <div className="bg-slate-900/50 rounded-lg p-3 space-y-3">
          <div className="text-xs font-medium text-slate-400 uppercase tracking-wider">
            Mode
          </div>
          
          <div className="flex gap-2">
            <button
              onClick={() => setMode('production')}
              className={cn(
                'flex-1 py-2 px-3 rounded-lg text-sm font-medium transition-colors',
                !isDraft
                  ? 'bg-green-600 text-white'
                  : 'bg-slate-700 text-slate-400 hover:text-white'
              )}
            >
              Production
            </button>
            <button
              onClick={() => canSwitchToDraft && setMode('draft')}
              disabled={!canSwitchToDraft}
              className={cn(
                'flex-1 py-2 px-3 rounded-lg text-sm font-medium transition-colors',
                isDraft
                  ? 'bg-amber-600 text-white'
                  : 'bg-slate-700 text-slate-400 hover:text-white',
                !canSwitchToDraft && 'opacity-50 cursor-not-allowed'
              )}
            >
              Brouillon
            </button>
          </div>

          {isDraft && (
            <div className="flex gap-2 pt-2">
              <Button
                size="sm"
                variant="success"
                className="flex-1"
                onClick={handleApply}
              >
                <Check className="w-4 h-4" />
                Appliquer
              </Button>
              <Button
                size="sm"
                variant="danger"
                className="flex-1"
                onClick={handleDiscard}
              >
                <X className="w-4 h-4" />
                Annuler
              </Button>
            </div>
          )}
        </div>
      </div>

      {/* Theme & Language */}
      <div className="p-3 border-t border-slate-700/50">
        <div className="flex gap-2">
          <button
            onClick={toggleTheme}
            className="flex-1 flex items-center justify-center gap-2 py-2 rounded-lg bg-slate-700/50 text-slate-400 hover:text-white transition-colors"
            title={theme === 'dark' ? 'Mode clair' : 'Mode sombre'}
          >
            {theme === 'dark' ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
          </button>
          <button
            onClick={() => setLanguage(language === 'fr' ? 'en' : 'fr')}
            className="flex-1 flex items-center justify-center gap-2 py-2 rounded-lg bg-slate-700/50 text-slate-400 hover:text-white transition-colors"
            title="Changer la langue"
          >
            <Globe className="w-4 h-4" />
            <span className="text-xs font-medium uppercase">{language}</span>
          </button>
        </div>
      </div>

      {/* Live Toggle */}
      <div className="p-3 border-t border-slate-700/50">
        <button
          onClick={toggleLive}
          className={cn(
            'w-full flex items-center justify-center gap-2 py-2.5 rounded-lg font-medium transition-colors',
            isLive
              ? 'bg-green-600/20 text-green-400 hover:bg-green-600/30'
              : 'bg-slate-700 text-slate-400 hover:text-white'
          )}
        >
          {isLive ? (
            <>
              <Pause className="w-4 h-4" />
              Pause
            </>
          ) : (
            <>
              <Play className="w-4 h-4" />
              Reprendre
            </>
          )}
        </button>
      </div>
    </aside>
  );
}

