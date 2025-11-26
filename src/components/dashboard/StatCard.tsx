import React from 'react';
import { cn } from '../../lib/utils';
import { Card } from '../ui';

interface StatCardProps {
  title: string;
  value: string | number;
  subtitle?: string;
  icon: React.ReactNode;
  trend?: {
    value: number;
    isPositive: boolean;
  };
  variant?: 'default' | 'success' | 'danger' | 'warning';
}

export function StatCard({
  title,
  value,
  subtitle,
  icon,
  trend,
  variant = 'default',
}: StatCardProps) {
  return (
    <Card className="p-4">
      <div className="flex items-start justify-between">
        <div className="space-y-1">
          <p className="text-sm text-slate-400">{title}</p>
          <p
            className={cn('text-2xl font-bold', {
              'text-white': variant === 'default',
              'text-green-400': variant === 'success',
              'text-red-400': variant === 'danger',
              'text-amber-400': variant === 'warning',
            })}
          >
            {value}
          </p>
          {subtitle && (
            <p className="text-xs text-slate-500">{subtitle}</p>
          )}
          {trend && (
            <p
              className={cn('text-xs flex items-center gap-1', {
                'text-green-400': trend.isPositive,
                'text-red-400': !trend.isPositive,
              })}
            >
              {trend.isPositive ? '↑' : '↓'} {Math.abs(trend.value)}%
              <span className="text-slate-500">vs heure préc.</span>
            </p>
          )}
        </div>
        <div
          className={cn('p-2 rounded-lg', {
            'bg-slate-700/50 text-slate-400': variant === 'default',
            'bg-green-500/20 text-green-400': variant === 'success',
            'bg-red-500/20 text-red-400': variant === 'danger',
            'bg-amber-500/20 text-amber-400': variant === 'warning',
          })}
        >
          {icon}
        </div>
      </div>
    </Card>
  );
}

