import { useState } from 'react';
import {
  BarChart,
  Bar,
  LineChart,
  Line,
  PieChart,
  Pie,
  Cell,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  ResponsiveContainer,
  Legend,
} from 'recharts';
import { Calendar, Download, TrendingUp, TrendingDown, FileText, FileSpreadsheet } from 'lucide-react';
import { useAppStore } from '../store/appStore';
import { useNotificationStore } from '../store/notificationStore';
import { Card, CardHeader, CardTitle, CardContent, Button, Badge } from '../components/ui';
import { formatNumber, formatPercent } from '../lib/utils';
import { exportStats, exportHistory, generateReport } from '../lib/export';
import { getInspectionHistory } from '../hooks';

const hourlyData = Array.from({ length: 24 }, (_, i) => ({
  hour: `${String(i).padStart(2, '0')}:00`,
  passed: Math.floor(Math.random() * 500 + 400),
  failed: Math.floor(Math.random() * 30 + 5),
}));

const weeklyData = [
  { day: 'Lun', rate: 97.2 },
  { day: 'Mar', rate: 98.1 },
  { day: 'Mer', rate: 96.8 },
  { day: 'Jeu', rate: 97.9 },
  { day: 'Ven', rate: 98.5 },
  { day: 'Sam', rate: 97.0 },
  { day: 'Dim', rate: 98.2 },
];

const defectTypes = [
  { name: 'Étiquette', value: 45, color: '#3b82f6' },
  { name: 'Bouchon', value: 28, color: '#22c55e' },
  { name: 'Niveau', value: 18, color: '#f59e0b' },
  { name: 'Contenant', value: 9, color: '#ef4444' },
];

export function Stats() {
  const { stats } = useAppStore();
  const { addToast } = useNotificationStore();
  const [showExportMenu, setShowExportMenu] = useState(false);

  const handleExport = (type: 'json' | 'csv' | 'report') => {
    const history = getInspectionHistory();

    switch (type) {
      case 'json':
        exportStats(stats);
        addToast('success', 'Export réussi', 'Les statistiques ont été exportées en JSON');
        break;
      case 'csv':
        exportHistory(history);
        addToast('success', 'Export réussi', 'L\'historique a été exporté en CSV');
        break;
      case 'report':
        generateReport(stats, history);
        addToast('info', 'Rapport généré', 'Le rapport s\'ouvre dans un nouvel onglet');
        break;
    }
    setShowExportMenu(false);
  };

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Statistiques</h1>
          <p className="text-slate-400 mt-1">Analyse des performances de production</p>
        </div>
        <div className="flex gap-2">
          <Button variant="secondary" size="sm">
            <Calendar className="w-4 h-4" />
            Aujourd'hui
          </Button>
          <div className="relative">
            <Button
              variant="secondary"
              size="sm"
              onClick={() => setShowExportMenu(!showExportMenu)}
            >
              <Download className="w-4 h-4" />
              Exporter
            </Button>
            {showExportMenu && (
              <div className="absolute right-0 top-full mt-2 w-48 bg-slate-800 border border-slate-700 rounded-lg shadow-xl z-10">
                <button
                  onClick={() => handleExport('json')}
                  className="w-full flex items-center gap-2 px-4 py-2 text-sm text-white hover:bg-slate-700 transition-colors"
                >
                  <FileText className="w-4 h-4" />
                  Exporter JSON
                </button>
                <button
                  onClick={() => handleExport('csv')}
                  className="w-full flex items-center gap-2 px-4 py-2 text-sm text-white hover:bg-slate-700 transition-colors"
                >
                  <FileSpreadsheet className="w-4 h-4" />
                  Exporter CSV
                </button>
                <button
                  onClick={() => handleExport('report')}
                  className="w-full flex items-center gap-2 px-4 py-2 text-sm text-white hover:bg-slate-700 transition-colors border-t border-slate-700"
                >
                  <FileText className="w-4 h-4" />
                  Générer Rapport
                </button>
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Summary Cards */}
      <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
        <Card className="p-4">
          <p className="text-sm text-slate-400">Taux de rendement</p>
          <p className="text-3xl font-bold text-green-400 mt-1">{formatPercent(stats.passRate)}</p>
          <div className="flex items-center gap-1 mt-2 text-green-400 text-sm">
            <TrendingUp className="w-4 h-4" />
            +0.5% vs hier
          </div>
        </Card>
        <Card className="p-4">
          <p className="text-sm text-slate-400">Cadence moyenne</p>
          <p className="text-3xl font-bold text-white mt-1">{stats.averageCadence}/min</p>
          <div className="flex items-center gap-1 mt-2 text-slate-400 text-sm">
            Pic: {stats.peakCadence}/min
          </div>
        </Card>
        <Card className="p-4">
          <p className="text-sm text-slate-400">Total défauts</p>
          <p className="text-3xl font-bold text-red-400 mt-1">{formatNumber(stats.failed)}</p>
          <div className="flex items-center gap-1 mt-2 text-red-400 text-sm">
            <TrendingDown className="w-4 h-4" />
            -12% vs hier
          </div>
        </Card>
        <Card className="p-4">
          <p className="text-sm text-slate-400">Temps de fonctionnement</p>
          <p className="text-3xl font-bold text-blue-400 mt-1">{formatPercent(stats.uptime)}</p>
          <Badge variant="success" size="sm" className="mt-2">Excellent</Badge>
        </Card>
      </div>

      {/* Charts */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        {/* Hourly Production */}
        <Card>
          <CardHeader>
            <CardTitle>Production Horaire</CardTitle>
          </CardHeader>
          <CardContent className="h-72">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={hourlyData}>
                <CartesianGrid strokeDasharray="3 3" stroke="#334155" />
                <XAxis dataKey="hour" stroke="#64748b" fontSize={10} />
                <YAxis stroke="#64748b" fontSize={10} />
                <Tooltip
                  contentStyle={{ backgroundColor: '#1e293b', border: '1px solid #334155', borderRadius: '8px' }}
                />
                <Legend />
                <Bar dataKey="passed" name="Conformes" fill="#22c55e" radius={[4, 4, 0, 0]} />
                <Bar dataKey="failed" name="Défauts" fill="#ef4444" radius={[4, 4, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </CardContent>
        </Card>

        {/* Weekly Trend */}
        <Card>
          <CardHeader>
            <CardTitle>Tendance Hebdomadaire</CardTitle>
          </CardHeader>
          <CardContent className="h-72">
            <ResponsiveContainer width="100%" height="100%">
              <LineChart data={weeklyData}>
                <CartesianGrid strokeDasharray="3 3" stroke="#334155" />
                <XAxis dataKey="day" stroke="#64748b" />
                <YAxis domain={[95, 100]} stroke="#64748b" />
                <Tooltip
                  contentStyle={{ backgroundColor: '#1e293b', border: '1px solid #334155', borderRadius: '8px' }}
                  formatter={(value: number) => [`${value}%`, 'Taux']}
                />
                <Line
                  type="monotone"
                  dataKey="rate"
                  stroke="#3b82f6"
                  strokeWidth={3}
                  dot={{ fill: '#3b82f6', r: 6 }}
                />
              </LineChart>
            </ResponsiveContainer>
          </CardContent>
        </Card>

        {/* Defect Distribution */}
        <Card>
          <CardHeader>
            <CardTitle>Répartition des Défauts</CardTitle>
          </CardHeader>
          <CardContent className="h-72">
            <ResponsiveContainer width="100%" height="100%">
              <PieChart>
                <Pie
                  data={defectTypes}
                  cx="50%"
                  cy="50%"
                  innerRadius={60}
                  outerRadius={100}
                  paddingAngle={2}
                  dataKey="value"
                  label={({ name, percent }) => `${name} ${(percent * 100).toFixed(0)}%`}
                  labelLine={false}
                >
                  {defectTypes.map((entry, index) => (
                    <Cell key={`cell-${index}`} fill={entry.color} />
                  ))}
                </Pie>
                <Tooltip
                  contentStyle={{ backgroundColor: '#1e293b', border: '1px solid #334155', borderRadius: '8px' }}
                />
              </PieChart>
            </ResponsiveContainer>
          </CardContent>
        </Card>

        {/* Top Defects Table */}
        <Card>
          <CardHeader>
            <CardTitle>Top Défauts du Jour</CardTitle>
          </CardHeader>
          <CardContent>
            <div className="space-y-3">
              {[
                { type: 'Étiquette décalée', count: 89, zone: 'Zone Étiquette' },
                { type: 'Bouchon absent', count: 45, zone: 'Zone Bouchon' },
                { type: 'Niveau insuffisant', count: 38, zone: 'Zone Niveau' },
                { type: 'Étiquette froissée', count: 32, zone: 'Zone Étiquette' },
                { type: 'Rayure contenant', count: 18, zone: 'Zone Corps' },
              ].map((defect, i) => (
                <div key={i} className="flex items-center justify-between p-3 bg-slate-900/50 rounded-lg">
                  <div className="flex items-center gap-3">
                    <span className="text-lg font-bold text-slate-500">#{i + 1}</span>
                    <div>
                      <p className="text-sm font-medium text-white">{defect.type}</p>
                      <p className="text-xs text-slate-400">{defect.zone}</p>
                    </div>
                  </div>
                  <Badge variant="danger">{defect.count}</Badge>
                </div>
              ))}
            </div>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}

