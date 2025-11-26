import { useState, useEffect } from 'react';
import { Bell, User, Clock, ChevronDown, LogOut, Settings } from 'lucide-react';
import { useAppStore } from '../../store/appStore';
import { useUserStore } from '../../store/userStore';
import { useNotificationStore } from '../../store/notificationStore';
import { Badge } from '../ui';
import { useNavigate } from 'react-router-dom';

const roleLabels = {
  operator: 'Opérateur',
  expert: 'Expert',
  admin: 'Administrateur',
};

export function Header() {
  const { mode, currentArticle, stats } = useAppStore();
  const { currentUser, users, login, logout } = useUserStore();
  const { alerts } = useNotificationStore();
  const navigate = useNavigate();
  const [currentTime, setCurrentTime] = useState(new Date());
  const [showUserMenu, setShowUserMenu] = useState(false);
  const [showAlerts, setShowAlerts] = useState(false);

  const unreadAlerts = alerts.filter((a) => !a.acknowledged).length;

  useEffect(() => {
    const timer = setInterval(() => setCurrentTime(new Date()), 1000);
    return () => clearInterval(timer);
  }, []);

  return (
    <header className="h-14 bg-slate-800/30 border-b border-slate-700/50 px-4 flex items-center justify-between">
      <div className="flex items-center gap-4">
        {/* Article actuel */}
        <div className="flex items-center gap-2">
          <span className="text-sm text-slate-400">Article :</span>
          <span className="text-sm font-medium text-white">
            {currentArticle?.name || 'Aucun article sélectionné'}
          </span>
        </div>

        {/* Mode Badge */}
        <Badge variant={mode === 'production' ? 'success' : 'warning'}>
          {mode === 'production' ? 'Production' : 'Brouillon'}
        </Badge>

        {/* Cadence */}
        <div className="flex items-center gap-2 px-3 py-1 bg-slate-700/50 rounded-lg">
          <div className="w-2 h-2 bg-green-500 rounded-full animate-pulse" />
          <span className="text-sm font-medium text-white">
            {stats.currentCadence} art/min
          </span>
        </div>
      </div>

      <div className="flex items-center gap-4">
        {/* Horloge */}
        <div className="flex items-center gap-2 text-slate-400">
          <Clock className="w-4 h-4" />
          <span className="text-sm font-mono">
            {currentTime.toLocaleTimeString('fr-FR')}
          </span>
        </div>

        {/* Notifications */}
        <div className="relative">
          <button
            onClick={() => setShowAlerts(!showAlerts)}
            className="relative p-2 text-slate-400 hover:text-white transition-colors"
          >
            <Bell className="w-5 h-5" />
            {unreadAlerts > 0 && (
              <span className="absolute top-0 right-0 min-w-[18px] h-[18px] flex items-center justify-center text-xs font-bold bg-red-500 text-white rounded-full">
                {unreadAlerts > 9 ? '9+' : unreadAlerts}
              </span>
            )}
          </button>

          {showAlerts && (
            <div className="absolute right-0 top-full mt-2 w-80 bg-slate-800 border border-slate-700 rounded-lg shadow-xl z-50">
              <div className="p-3 border-b border-slate-700">
                <h3 className="font-medium text-white">Alertes ({unreadAlerts})</h3>
              </div>
              <div className="max-h-64 overflow-y-auto">
                {alerts.length === 0 ? (
                  <p className="p-4 text-sm text-slate-400 text-center">Aucune alerte</p>
                ) : (
                  alerts.slice(0, 5).map((alert) => (
                    <div
                      key={alert.id}
                      className={`p-3 border-b border-slate-700/50 ${!alert.acknowledged ? 'bg-slate-700/30' : ''}`}
                    >
                      <p className="text-sm font-medium text-white">{alert.title}</p>
                      <p className="text-xs text-slate-400 mt-1">{alert.message}</p>
                    </div>
                  ))
                )}
              </div>
            </div>
          )}
        </div>

        {/* User */}
        <div className="relative">
          <button
            onClick={() => setShowUserMenu(!showUserMenu)}
            className="flex items-center gap-2 px-3 py-1.5 bg-slate-700/50 rounded-lg hover:bg-slate-700 transition-colors"
          >
            <div className="w-7 h-7 bg-blue-500/20 rounded-full flex items-center justify-center">
              <User className="w-4 h-4 text-blue-400" />
            </div>
            <div className="text-left hidden sm:block">
              <p className="text-sm font-medium text-white">{currentUser?.name}</p>
              <p className="text-xs text-slate-400">{roleLabels[currentUser?.role || 'operator']}</p>
            </div>
            <ChevronDown className="w-4 h-4 text-slate-400" />
          </button>

          {showUserMenu && (
            <div className="absolute right-0 top-full mt-2 w-56 bg-slate-800 border border-slate-700 rounded-lg shadow-xl z-50">
              <div className="p-3 border-b border-slate-700">
                <p className="font-medium text-white">{currentUser?.name}</p>
                <p className="text-xs text-slate-400">{currentUser?.email}</p>
              </div>
              <div className="p-1">
                <button
                  onClick={() => { navigate('/users'); setShowUserMenu(false); }}
                  className="w-full flex items-center gap-2 px-3 py-2 text-sm text-slate-300 hover:bg-slate-700 rounded-lg"
                >
                  <Settings className="w-4 h-4" />
                  Paramètres
                </button>
                <div className="border-t border-slate-700 my-1" />
                <p className="px-3 py-1 text-xs text-slate-500">Changer d'utilisateur</p>
                {users.filter((u) => u.id !== currentUser?.id).map((user) => (
                  <button
                    key={user.id}
                    onClick={() => { login(user); setShowUserMenu(false); }}
                    className="w-full flex items-center gap-2 px-3 py-2 text-sm text-slate-300 hover:bg-slate-700 rounded-lg"
                  >
                    <User className="w-4 h-4" />
                    {user.name}
                    <Badge size="sm" variant="default" className="ml-auto">
                      {roleLabels[user.role]}
                    </Badge>
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      </div>
    </header>
  );
}

