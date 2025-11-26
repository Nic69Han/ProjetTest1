import {
  BarChart,
  Bar,
  Line,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  ResponsiveContainer,
  ComposedChart,
} from 'recharts';
import { Card, CardContent, CardHeader, CardTitle } from '../ui';
import { getInspectionHistory } from '../../hooks';
import { useMemo } from 'react';

export function ParetoChart() {
  const history = getInspectionHistory();

  const paretoData = useMemo(() => {
    // Compter les défauts par type
    const defectCounts: Record<string, number> = {};
    
    history.forEach((event) => {
      event.zones
        .filter((z) => !z.passed && z.defectType)
        .forEach((z) => {
          defectCounts[z.defectType!] = (defectCounts[z.defectType!] || 0) + 1;
        });
    });

    // Trier par fréquence décroissante
    const sorted = Object.entries(defectCounts)
      .map(([name, count]) => ({ name, count }))
      .sort((a, b) => b.count - a.count);

    // Calculer le total et les pourcentages cumulés
    const total = sorted.reduce((sum, item) => sum + item.count, 0);
    let cumulative = 0;

    return sorted.map((item) => {
      cumulative += item.count;
      return {
        name: item.name,
        count: item.count,
        percentage: total > 0 ? (item.count / total) * 100 : 0,
        cumulative: total > 0 ? (cumulative / total) * 100 : 0,
      };
    });
  }, [history]);

  const CustomTooltip = ({ active, payload }: any) => {
    if (active && payload && payload.length) {
      const data = payload[0].payload;
      return (
        <div className="bg-slate-800 border border-slate-700 rounded-lg p-3 shadow-xl">
          <p className="font-medium text-white">{data.name}</p>
          <p className="text-sm text-slate-300">
            Occurrences: <span className="text-blue-400">{data.count}</span>
          </p>
          <p className="text-sm text-slate-300">
            % du total: <span className="text-amber-400">{data.percentage.toFixed(1)}%</span>
          </p>
          <p className="text-sm text-slate-300">
            Cumulé: <span className="text-green-400">{data.cumulative.toFixed(1)}%</span>
          </p>
        </div>
      );
    }
    return null;
  };

  if (paretoData.length === 0) {
    return (
      <Card>
        <CardHeader>
          <CardTitle>Analyse Pareto des Défauts</CardTitle>
        </CardHeader>
        <CardContent>
          <div className="h-[250px] flex items-center justify-center text-slate-400">
            Aucune donnée de défaut disponible
          </div>
        </CardContent>
      </Card>
    );
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center justify-between">
          <span>Analyse Pareto des Défauts</span>
          <span className="text-xs font-normal text-slate-400">
            Règle 80/20
          </span>
        </CardTitle>
      </CardHeader>
      <CardContent>
        <ResponsiveContainer width="100%" height={250}>
          <ComposedChart data={paretoData.slice(0, 8)}>
            <CartesianGrid strokeDasharray="3 3" stroke="#334155" />
            <XAxis
              dataKey="name"
              tick={{ fill: '#94a3b8', fontSize: 10 }}
              angle={-45}
              textAnchor="end"
              height={80}
            />
            <YAxis
              yAxisId="left"
              tick={{ fill: '#94a3b8', fontSize: 12 }}
              label={{ value: 'Occurrences', angle: -90, position: 'insideLeft', fill: '#94a3b8' }}
            />
            <YAxis
              yAxisId="right"
              orientation="right"
              domain={[0, 100]}
              tick={{ fill: '#94a3b8', fontSize: 12 }}
              label={{ value: '% Cumulé', angle: 90, position: 'insideRight', fill: '#94a3b8' }}
            />
            <Tooltip content={<CustomTooltip />} />
            <Bar
              yAxisId="left"
              dataKey="count"
              fill="#3b82f6"
              radius={[4, 4, 0, 0]}
            />
            <Line
              yAxisId="right"
              type="monotone"
              dataKey="cumulative"
              stroke="#f59e0b"
              strokeWidth={2}
              dot={{ fill: '#f59e0b', r: 4 }}
            />
          </ComposedChart>
        </ResponsiveContainer>
        
        {/* 80% line indicator */}
        <div className="mt-2 flex items-center justify-center gap-4 text-xs text-slate-400">
          <div className="flex items-center gap-1">
            <div className="w-3 h-3 bg-blue-500 rounded" />
            <span>Occurrences</span>
          </div>
          <div className="flex items-center gap-1">
            <div className="w-3 h-3 bg-amber-500 rounded" />
            <span>% Cumulé</span>
          </div>
        </div>
      </CardContent>
    </Card>
  );
}

