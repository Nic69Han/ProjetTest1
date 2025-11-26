import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import { generateId } from '../lib/utils';

export type AuditAction = 
  | 'article_created'
  | 'article_updated'
  | 'article_deleted'
  | 'zone_created'
  | 'zone_updated'
  | 'zone_deleted'
  | 'config_applied'
  | 'config_discarded'
  | 'batch_started'
  | 'batch_completed'
  | 'recipe_saved'
  | 'recipe_loaded'
  | 'recipe_deleted'
  | 'user_login'
  | 'user_logout'
  | 'mode_changed'
  | 'alert_acknowledged'
  | 'objective_created'
  | 'objective_deleted'
  | 'production_started'
  | 'production_stopped';

export interface AuditEntry {
  id: string;
  timestamp: Date;
  action: AuditAction;
  userId: string;
  userName: string;
  userRole: string;
  details: string;
  metadata?: Record<string, unknown>;
  category: 'production' | 'configuration' | 'security' | 'system';
}

interface AuditState {
  entries: AuditEntry[];
  addEntry: (entry: Omit<AuditEntry, 'id' | 'timestamp'>) => void;
  getEntriesByCategory: (category: AuditEntry['category']) => AuditEntry[];
  getEntriesByUser: (userId: string) => AuditEntry[];
  getEntriesByDateRange: (start: Date, end: Date) => AuditEntry[];
  clearOldEntries: (daysToKeep: number) => void;
}

const actionCategories: Record<AuditAction, AuditEntry['category']> = {
  article_created: 'configuration',
  article_updated: 'configuration',
  article_deleted: 'configuration',
  zone_created: 'configuration',
  zone_updated: 'configuration',
  zone_deleted: 'configuration',
  config_applied: 'configuration',
  config_discarded: 'configuration',
  batch_started: 'production',
  batch_completed: 'production',
  recipe_saved: 'configuration',
  recipe_loaded: 'configuration',
  recipe_deleted: 'configuration',
  user_login: 'security',
  user_logout: 'security',
  mode_changed: 'system',
  alert_acknowledged: 'system',
  objective_created: 'production',
  objective_deleted: 'production',
  production_started: 'production',
  production_stopped: 'production',
};

export const useAuditStore = create<AuditState>()(
  persist(
    (set, get) => ({
      entries: [],

      addEntry: (entry) => {
        const newEntry: AuditEntry = {
          ...entry,
          id: generateId(),
          timestamp: new Date(),
          category: actionCategories[entry.action],
        };
        set((state) => ({
          entries: [newEntry, ...state.entries].slice(0, 5000), // Keep last 5000 entries
        }));
      },

      getEntriesByCategory: (category) => {
        return get().entries.filter((e) => e.category === category);
      },

      getEntriesByUser: (userId) => {
        return get().entries.filter((e) => e.userId === userId);
      },

      getEntriesByDateRange: (start, end) => {
        return get().entries.filter((e) => {
          const ts = new Date(e.timestamp);
          return ts >= start && ts <= end;
        });
      },

      clearOldEntries: (daysToKeep) => {
        const cutoff = new Date();
        cutoff.setDate(cutoff.getDate() - daysToKeep);
        set((state) => ({
          entries: state.entries.filter((e) => new Date(e.timestamp) >= cutoff),
        }));
      },
    }),
    {
      name: 'audit-storage',
    }
  )
);

// Helper function to log audit events easily
export function logAudit(
  action: AuditAction,
  details: string,
  user: { id: string; name: string; role: string },
  metadata?: Record<string, unknown>
) {
  useAuditStore.getState().addEntry({
    action,
    details,
    userId: user.id,
    userName: user.name,
    userRole: user.role,
    metadata,
    category: actionCategories[action],
  });
}

