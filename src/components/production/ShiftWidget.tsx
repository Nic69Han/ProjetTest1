import { useEffect, useState } from 'react';
import { Clock, Users, TrendingUp, Moon, Sun, Sunset } from 'lucide-react';
import { useProductionStore } from '../../store/productionStore';
import type { Shift } from '../../store/productionStore';
import { Card, CardContent, CardHeader, CardTitle, Badge } from '../ui';
import { cn } from '../../lib/utils';

const shiftIcons: Record<string, typeof Sun> = {
  'Matin': Sun,
  'Après-midi': Sunset,
  'Nuit': Moon,
};

export function ShiftWidget() {
  const { shifts, currentShift, setCurrentShift, shiftStats, oeeData } = useProductionStore();
  const [currentTime, setCurrentTime] = useState(new Date());

  // Update current shift based on time
  useEffect(() => {
    const timer = setInterval(() => {
      const now = new Date();
      setCurrentTime(now);
      const hour = now.getHours();
      
      const activeShift = shifts.find((shift) => {
        if (shift.startHour < shift.endHour) {
          return hour >= shift.startHour && hour < shift.endHour;
        } else {
          // Night shift spanning midnight
          return hour >= shift.startHour || hour < shift.endHour;
        }
      });
      
      if (activeShift && activeShift.id !== currentShift?.id) {
        setCurrentShift(activeShift);
      }
    }, 60000);

    return () => clearInterval(timer);
  }, [shifts, currentShift, setCurrentShift]);

  // Calculate shift progress
  const getShiftProgress = () => {
    if (!currentShift) return 0;
    const now = currentTime.getHours() * 60 + currentTime.getMinutes();
    const start = currentShift.startHour * 60;
    let end = currentShift.endHour * 60;
    
    if (end < start) end += 24 * 60; // Handle overnight shifts
    let current = now;
    if (current < start) current += 24 * 60;
    
    const duration = end - start;
    const elapsed = current - start;
    return Math.min(100, (elapsed / duration) * 100);
  };

  // Get today's stats for current shift
  const getTodayShiftStats = () => {
    const today = new Date().toISOString().slice(0, 10);
    return shiftStats.filter((s) => s.date === today && s.shiftId === currentShift?.id);
  };

  const ShiftIcon = currentShift ? shiftIcons[currentShift.name] || Clock : Clock;
  const progress = getShiftProgress();

  return (
    <Card>
      <CardHeader className="pb-2">
        <CardTitle className="flex items-center justify-between">
          <span className="flex items-center gap-2">
            <Users className="w-5 h-5 text-purple-400" />
            Équipe
          </span>
          <Badge 
            variant="default"
            style={{ backgroundColor: currentShift?.color + '30', color: currentShift?.color }}
          >
            {currentShift?.name || 'Non définie'}
          </Badge>
        </CardTitle>
      </CardHeader>
      <CardContent>
        <div className="space-y-4">
          {/* Current Shift */}
          <div className="flex items-center gap-4">
            <div 
              className="w-12 h-12 rounded-full flex items-center justify-center"
              style={{ backgroundColor: currentShift?.color + '20' }}
            >
              <ShiftIcon className="w-6 h-6" style={{ color: currentShift?.color }} />
            </div>
            <div className="flex-1">
              <p className="text-lg font-bold text-white">
                {currentShift?.name || 'Aucune équipe'}
              </p>
              <p className="text-sm text-slate-400">
                {currentShift 
                  ? `${currentShift.startHour}:00 - ${currentShift.endHour}:00`
                  : 'Horaires non définis'}
              </p>
            </div>
          </div>

          {/* Shift Progress */}
          <div>
            <div className="flex items-center justify-between text-xs mb-1">
              <span className="text-slate-400">Progression</span>
              <span className="text-white">{progress.toFixed(0)}%</span>
            </div>
            <div className="h-2 bg-slate-700 rounded-full overflow-hidden">
              <div
                className="h-full transition-all duration-1000"
                style={{ 
                  width: `${progress}%`,
                  backgroundColor: currentShift?.color || '#3b82f6'
                }}
              />
            </div>
          </div>

          {/* Shift Selector */}
          <div className="flex gap-2">
            {shifts.map((shift) => (
              <button
                key={shift.id}
                onClick={() => setCurrentShift(shift)}
                className={cn(
                  "flex-1 py-2 px-3 rounded-lg text-sm font-medium transition-all",
                  currentShift?.id === shift.id
                    ? "ring-2"
                    : "bg-slate-700/50 text-slate-400 hover:text-white"
                )}
                style={{
                  backgroundColor: currentShift?.id === shift.id ? shift.color + '30' : undefined,
                  color: currentShift?.id === shift.id ? shift.color : undefined,
                  borderColor: shift.color,
                }}
              >
                {shift.name}
              </button>
            ))}
          </div>

          {/* Quick Stats */}
          <div className="grid grid-cols-2 gap-2 pt-2 border-t border-slate-700">
            <div className="text-center">
              <p className="text-lg font-bold text-white">{oeeData.totalProduced}</p>
              <p className="text-xs text-slate-400">Produits (équipe)</p>
            </div>
            <div className="text-center">
              <p className="text-lg font-bold" style={{ color: currentShift?.color }}>
                {oeeData.oee.toFixed(1)}%
              </p>
              <p className="text-xs text-slate-400">OEE (équipe)</p>
            </div>
          </div>
        </div>
      </CardContent>
    </Card>
  );
}

