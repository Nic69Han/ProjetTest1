import { useState, useMemo } from 'react';
import { FileText, Filter, Download, Clock, User, Shield, Settings, Activity } from 'lucide-react';
import { useAuditStore } from '../store/auditStore';
import type { AuditEntry, AuditAction } from '../store/auditStore';
import { Card, CardHeader, CardTitle, CardContent, Button, Badge, Input, Select } from '../components/ui';
import { exportToCSV } from '../lib/export';

const categoryIcons = {
  production: Activity,
  configuration: Settings,
  security: Shield,
  system: FileText,
};

const categoryColors = {
  production: 'text-green-400',
  configuration: 'text-blue-400',
  security: 'text-amber-400',
  system: 'text-purple-400',
};

const actionLabels: Record<AuditAction, string> = {
  article_created: 'Article créé',
  article_updated: 'Article modifié',
  article_deleted: 'Article supprimé',
  zone_created: 'Zone créée',
  zone_updated: 'Zone modifiée',
  zone_deleted: 'Zone supprimée',
  config_applied: 'Configuration appliquée',
  config_discarded: 'Configuration annulée',
  batch_started: 'Lot démarré',
  batch_completed: 'Lot terminé',
  recipe_saved: 'Recette sauvegardée',
  recipe_loaded: 'Recette chargée',
  recipe_deleted: 'Recette supprimée',
  user_login: 'Connexion',
  user_logout: 'Déconnexion',
  mode_changed: 'Mode changé',
  alert_acknowledged: 'Alerte acquittée',
  objective_created: 'Objectif créé',
  objective_deleted: 'Objectif supprimé',
  production_started: 'Production démarrée',
  production_stopped: 'Production arrêtée',
};

export function Audit() {
  const { entries } = useAuditStore();
  const [categoryFilter, setCategoryFilter] = useState<string>('all');
  const [searchTerm, setSearchTerm] = useState('');
  const [dateFilter, setDateFilter] = useState('today');

  const filteredEntries = useMemo(() => {
    let filtered = [...entries];
    
    // Category filter
    if (categoryFilter !== 'all') {
      filtered = filtered.filter((e) => e.category === categoryFilter);
    }
    
    // Search filter
    if (searchTerm) {
      const term = searchTerm.toLowerCase();
      filtered = filtered.filter((e) => 
        e.details.toLowerCase().includes(term) ||
        e.userName.toLowerCase().includes(term) ||
        actionLabels[e.action].toLowerCase().includes(term)
      );
    }
    
    // Date filter
    const now = new Date();
    if (dateFilter === 'today') {
      const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
      filtered = filtered.filter((e) => new Date(e.timestamp) >= today);
    } else if (dateFilter === 'week') {
      const weekAgo = new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000);
      filtered = filtered.filter((e) => new Date(e.timestamp) >= weekAgo);
    } else if (dateFilter === 'month') {
      const monthAgo = new Date(now.getTime() - 30 * 24 * 60 * 60 * 1000);
      filtered = filtered.filter((e) => new Date(e.timestamp) >= monthAgo);
    }
    
    return filtered;
  }, [entries, categoryFilter, searchTerm, dateFilter]);

  const handleExport = () => {
    const data = filteredEntries.map((e) => ({
      date: new Date(e.timestamp).toLocaleString('fr-FR'),
      action: actionLabels[e.action],
      utilisateur: e.userName,
      role: e.userRole,
      details: e.details,
      categorie: e.category,
    }));
    exportToCSV(data, 'audit-log');
  };

  const formatTime = (date: Date) => {
    const d = new Date(date);
    const now = new Date();
    const diff = now.getTime() - d.getTime();
    
    if (diff < 60000) return 'À l\'instant';
    if (diff < 3600000) return `Il y a ${Math.floor(diff / 60000)} min`;
    if (diff < 86400000) return `Il y a ${Math.floor(diff / 3600000)}h`;
    return d.toLocaleDateString('fr-FR', { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' });
  };

  // Stats
  const stats = useMemo(() => {
    const today = new Date();
    today.setHours(0, 0, 0, 0);
    const todayEntries = entries.filter((e) => new Date(e.timestamp) >= today);
    
    return {
      total: entries.length,
      today: todayEntries.length,
      byCategory: {
        production: entries.filter((e) => e.category === 'production').length,
        configuration: entries.filter((e) => e.category === 'configuration').length,
        security: entries.filter((e) => e.category === 'security').length,
        system: entries.filter((e) => e.category === 'system').length,
      },
    };
  }, [entries]);

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Journal d'Audit</h1>
          <p className="text-slate-400 mt-1">Historique des actions et modifications</p>
        </div>
        <Button onClick={handleExport}>
          <Download className="w-4 h-4" />
          Exporter
        </Button>
      </div>

      {/* Stats */}
      <div className="grid grid-cols-5 gap-4">
        <Card>
          <CardContent className="p-4 text-center">
            <p className="text-2xl font-bold text-white">{stats.total}</p>
            <p className="text-xs text-slate-400">Total entrées</p>
          </CardContent>
        </Card>
        {Object.entries(stats.byCategory).map(([cat, count]) => {
          const Icon = categoryIcons[cat as keyof typeof categoryIcons];
          return (
            <Card key={cat}>
              <CardContent className="p-4 text-center">
                <div className={`flex items-center justify-center gap-2 ${categoryColors[cat as keyof typeof categoryColors]}`}>
                  <Icon className="w-4 h-4" />
                  <span className="text-xl font-bold">{count}</span>
                </div>
                <p className="text-xs text-slate-400 capitalize">{cat}</p>
              </CardContent>
            </Card>
          );
        })}
      </div>

      {/* Filters */}
      <Card>
        <CardContent className="p-4">
          <div className="flex gap-4">
            <div className="flex-1">
              <Input
                placeholder="Rechercher..."
                value={searchTerm}
                onChange={(e) => setSearchTerm(e.target.value)}
              />
            </div>
            <Select
              value={categoryFilter}
              onChange={(e) => setCategoryFilter(e.target.value)}
              options={[
                { value: 'all', label: 'Toutes les catégories' },
                { value: 'production', label: 'Production' },
                { value: 'configuration', label: 'Configuration' },
                { value: 'security', label: 'Sécurité' },
                { value: 'system', label: 'Système' },
              ]}
            />
            <Select
              value={dateFilter}
              onChange={(e) => setDateFilter(e.target.value)}
              options={[
                { value: 'today', label: 'Aujourd\'hui' },
                { value: 'week', label: 'Cette semaine' },
                { value: 'month', label: 'Ce mois' },
                { value: 'all', label: 'Tout' },
              ]}
            />
          </div>
        </CardContent>
      </Card>

      {/* Entries */}
      <Card>
        <CardContent className="p-0">
          <div className="divide-y divide-slate-700/50">
            {filteredEntries.length === 0 ? (
              <div className="p-8 text-center text-slate-400">
                <FileText className="w-12 h-12 mx-auto mb-2 opacity-50" />
                <p>Aucune entrée d'audit</p>
              </div>
            ) : (
              filteredEntries.slice(0, 50).map((entry) => {
                const Icon = categoryIcons[entry.category];
                return (
                  <div key={entry.id} className="p-4 hover:bg-slate-800/30 transition-colors">
                    <div className="flex items-start gap-4">
                      <div className={`p-2 rounded-lg bg-slate-700/50 ${categoryColors[entry.category]}`}>
                        <Icon className="w-4 h-4" />
                      </div>
                      <div className="flex-1 min-w-0">
                        <div className="flex items-center gap-2">
                          <Badge variant="default" size="sm">
                            {actionLabels[entry.action]}
                          </Badge>
                          <span className="text-xs text-slate-500">{formatTime(entry.timestamp)}</span>
                        </div>
                        <p className="text-sm text-white mt-1">{entry.details}</p>
                        <div className="flex items-center gap-2 mt-2 text-xs text-slate-400">
                          <User className="w-3 h-3" />
                          <span>{entry.userName}</span>
                          <span className="text-slate-600">•</span>
                          <span className="capitalize">{entry.userRole}</span>
                        </div>
                      </div>
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </CardContent>
      </Card>
    </div>
  );
}

