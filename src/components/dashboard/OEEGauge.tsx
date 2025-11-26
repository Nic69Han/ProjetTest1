import { useProductionStore } from '../../store/productionStore';
import { Card, CardContent } from '../ui';
import { cn } from '../../lib/utils';

interface GaugeProps {
  value: number;
  label: string;
  color: string;
  size?: 'sm' | 'md';
}

function Gauge({ value, label, color, size = 'md' }: GaugeProps) {
  const radius = size === 'sm' ? 35 : 45;
  const stroke = size === 'sm' ? 6 : 8;
  const circumference = 2 * Math.PI * radius;
  const progress = Math.min(100, Math.max(0, value));
  const offset = circumference - (progress / 100) * circumference;

  return (
    <div className="flex flex-col items-center">
      <div className="relative">
        <svg
          width={radius * 2 + stroke * 2}
          height={radius * 2 + stroke * 2}
          className="transform -rotate-90"
        >
          {/* Background circle */}
          <circle
            cx={radius + stroke}
            cy={radius + stroke}
            r={radius}
            fill="none"
            stroke="currentColor"
            strokeWidth={stroke}
            className="text-slate-700"
          />
          {/* Progress circle */}
          <circle
            cx={radius + stroke}
            cy={radius + stroke}
            r={radius}
            fill="none"
            stroke={color}
            strokeWidth={stroke}
            strokeDasharray={circumference}
            strokeDashoffset={offset}
            strokeLinecap="round"
            className="transition-all duration-500"
          />
        </svg>
        <div className="absolute inset-0 flex items-center justify-center">
          <span className={cn(
            "font-bold text-white",
            size === 'sm' ? 'text-lg' : 'text-2xl'
          )}>
            {value.toFixed(1)}%
          </span>
        </div>
      </div>
      <span className={cn(
        "mt-2 text-slate-400 font-medium",
        size === 'sm' ? 'text-xs' : 'text-sm'
      )}>
        {label}
      </span>
    </div>
  );
}

export function OEEGauge() {
  const { oeeData } = useProductionStore();

  const getOEEColor = (value: number) => {
    if (value >= 85) return '#22c55e'; // Excellent
    if (value >= 60) return '#f59e0b'; // Acceptable
    return '#ef4444'; // Critique
  };

  const getOEEStatus = (value: number) => {
    if (value >= 85) return { label: 'Excellent', color: 'text-green-400' };
    if (value >= 60) return { label: 'Acceptable', color: 'text-amber-400' };
    return { label: 'Critique', color: 'text-red-400' };
  };

  const status = getOEEStatus(oeeData.oee);

  return (
    <Card>
      <CardContent className="p-4">
        <div className="flex items-center justify-between mb-4">
          <h3 className="text-lg font-semibold text-white">OEE</h3>
          <span className={cn("text-sm font-medium", status.color)}>
            {status.label}
          </span>
        </div>

        <div className="flex items-center justify-center gap-6">
          {/* Main OEE Gauge */}
          <Gauge
            value={oeeData.oee}
            label="OEE Global"
            color={getOEEColor(oeeData.oee)}
            size="md"
          />

          {/* Sub-gauges */}
          <div className="flex flex-col gap-3">
            <Gauge
              value={oeeData.availability}
              label="Disponibilité"
              color="#3b82f6"
              size="sm"
            />
            <Gauge
              value={oeeData.performance}
              label="Performance"
              color="#8b5cf6"
              size="sm"
            />
            <Gauge
              value={oeeData.quality}
              label="Qualité"
              color="#22c55e"
              size="sm"
            />
          </div>
        </div>

        {/* Details */}
        <div className="mt-4 pt-4 border-t border-slate-700 grid grid-cols-3 gap-4 text-center">
          <div>
            <p className="text-xs text-slate-400">Temps planifié</p>
            <p className="text-sm font-medium text-white">{oeeData.plannedTime} min</p>
          </div>
          <div>
            <p className="text-xs text-slate-400">Temps d'arrêt</p>
            <p className="text-sm font-medium text-red-400">{oeeData.downtime} min</p>
          </div>
          <div>
            <p className="text-xs text-slate-400">Produits/Rebuts</p>
            <p className="text-sm font-medium text-white">
              {oeeData.goodCount}/{oeeData.rejectCount}
            </p>
          </div>
        </div>
      </CardContent>
    </Card>
  );
}

