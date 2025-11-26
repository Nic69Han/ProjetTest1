import {
  CheckCircle,
  XCircle,
  Gauge,
  Timer,
  TrendingUp,
  Activity,
} from 'lucide-react';
import { useAppStore } from '../store/appStore';
import { formatNumber, formatPercent } from '../lib/utils';
import { StatCard, CameraView, ProductionChart, DefectGallery, OEEGauge, ParetoChart } from '../components/dashboard';
import { BatchWidget, ObjectivesWidget, ShiftWidget, RecipeManager } from '../components/production';

export function Dashboard() {
  const { stats } = useAppStore();

  return (
    <div className="space-y-4 h-full">
      {/* KPIs Row */}
      <div className="grid grid-cols-2 md:grid-cols-3 lg:grid-cols-6 gap-4">
        <StatCard
          title="Total Inspecté"
          value={formatNumber(stats.totalInspected)}
          subtitle="Aujourd'hui"
          icon={<Activity className="w-5 h-5" />}
        />
        <StatCard
          title="Conformes"
          value={formatNumber(stats.passed)}
          icon={<CheckCircle className="w-5 h-5" />}
          variant="success"
          trend={{ value: 2.3, isPositive: true }}
        />
        <StatCard
          title="Défauts"
          value={formatNumber(stats.failed)}
          icon={<XCircle className="w-5 h-5" />}
          variant="danger"
          trend={{ value: 0.8, isPositive: false }}
        />
        <StatCard
          title="Taux de Rendement"
          value={formatPercent(stats.passRate)}
          icon={<TrendingUp className="w-5 h-5" />}
          variant="success"
        />
        <StatCard
          title="Cadence"
          value={`${stats.currentCadence}/min`}
          subtitle={`Moy: ${stats.averageCadence}/min`}
          icon={<Gauge className="w-5 h-5" />}
        />
        <StatCard
          title="Uptime"
          value={formatPercent(stats.uptime)}
          icon={<Timer className="w-5 h-5" />}
          variant="success"
        />
      </div>

      {/* Main Content */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4 flex-1">
        {/* Camera View - 2 columns */}
        <div className="lg:col-span-2">
          <CameraView />
        </div>

        {/* Defect Gallery */}
        <div>
          <DefectGallery />
        </div>
      </div>

      {/* Second Row - OEE, Batch, Shift, Objectives */}
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
        <OEEGauge />
        <BatchWidget />
        <ShiftWidget />
        <ObjectivesWidget />
      </div>

      {/* Charts Row */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <ProductionChart />
        <ParetoChart />
      </div>

      {/* Third Row - Recipe Manager & Zone Status */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
        <RecipeManager />

        {/* Zone Status */}
        <div className="lg:col-span-2 bg-slate-800/50 border border-slate-700/50 rounded-xl p-4">
          <h3 className="text-lg font-semibold text-white mb-4 flex items-center gap-2">
            <Activity className="w-5 h-5 text-slate-400" />
            État des Zones
          </h3>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            {[
              { name: 'Zone Bouchon', status: 'ok', detections: 127 },
              { name: 'Zone Étiquette', status: 'warning', detections: 89 },
              { name: 'Zone Niveau', status: 'ok', detections: 127 },
            ].map((zone) => (
              <div
                key={zone.name}
                className="flex items-center justify-between p-3 bg-slate-900/50 rounded-lg"
              >
                <div className="flex items-center gap-3">
                  <div
                    className={`w-3 h-3 rounded-full ${
                      zone.status === 'ok'
                        ? 'bg-green-500'
                        : zone.status === 'warning'
                        ? 'bg-amber-500 animate-pulse'
                        : 'bg-red-500'
                    }`}
                  />
                  <span className="text-sm text-white">{zone.name}</span>
                </div>
                <span className="text-sm text-slate-400">
                  {zone.detections} détections
                </span>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}

