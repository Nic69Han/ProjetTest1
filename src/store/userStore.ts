import { create } from 'zustand';
import { persist } from 'zustand/middleware';

export type UserRole = 'operator' | 'expert' | 'admin';

export interface User {
  id: string;
  name: string;
  email: string;
  role: UserRole;
  avatar?: string;
}

interface Permission {
  canViewDashboard: boolean;
  canViewArticles: boolean;
  canEditArticles: boolean;
  canViewOverlays: boolean;
  canEditOverlays: boolean;
  canViewExpert: boolean;
  canEditExpert: boolean;
  canViewStats: boolean;
  canExportStats: boolean;
  canManageUsers: boolean;
  canSwitchToDraft: boolean;
  canApplyDraft: boolean;
  canViewHistory: boolean;
  canAcknowledgeAlerts: boolean;
  canConfigureAlerts: boolean;
}

const rolePermissions: Record<UserRole, Permission> = {
  operator: {
    canViewDashboard: true,
    canViewArticles: true,
    canEditArticles: false,
    canViewOverlays: true,
    canEditOverlays: false,
    canViewExpert: false,
    canEditExpert: false,
    canViewStats: true,
    canExportStats: false,
    canManageUsers: false,
    canSwitchToDraft: false,
    canApplyDraft: false,
    canViewHistory: true,
    canAcknowledgeAlerts: true,
    canConfigureAlerts: false,
  },
  expert: {
    canViewDashboard: true,
    canViewArticles: true,
    canEditArticles: true,
    canViewOverlays: true,
    canEditOverlays: true,
    canViewExpert: true,
    canEditExpert: true,
    canViewStats: true,
    canExportStats: true,
    canManageUsers: false,
    canSwitchToDraft: true,
    canApplyDraft: true,
    canViewHistory: true,
    canAcknowledgeAlerts: true,
    canConfigureAlerts: true,
  },
  admin: {
    canViewDashboard: true,
    canViewArticles: true,
    canEditArticles: true,
    canViewOverlays: true,
    canEditOverlays: true,
    canViewExpert: true,
    canEditExpert: true,
    canViewStats: true,
    canExportStats: true,
    canManageUsers: true,
    canSwitchToDraft: true,
    canApplyDraft: true,
    canViewHistory: true,
    canAcknowledgeAlerts: true,
    canConfigureAlerts: true,
  },
};

interface UserState {
  currentUser: User | null;
  users: User[];
  permissions: Permission;
  
  // Actions
  login: (user: User) => void;
  logout: () => void;
  addUser: (user: User) => void;
  updateUser: (id: string, updates: Partial<User>) => void;
  deleteUser: (id: string) => void;
  hasPermission: (permission: keyof Permission) => boolean;
}

// Utilisateurs par défaut pour la démo
const defaultUsers: User[] = [
  { id: '1', name: 'Jean Dupont', email: 'jean.dupont@example.com', role: 'operator' },
  { id: '2', name: 'Marie Martin', email: 'marie.martin@example.com', role: 'expert' },
  { id: '3', name: 'Admin Système', email: 'admin@example.com', role: 'admin' },
];

export const useUserStore = create<UserState>()(
  persist(
    (set, get) => ({
      currentUser: defaultUsers[1], // Expert par défaut pour la démo
      users: defaultUsers,
      permissions: rolePermissions.expert,

      login: (user) => {
        set({
          currentUser: user,
          permissions: rolePermissions[user.role],
        });
      },

      logout: () => {
        set({
          currentUser: null,
          permissions: rolePermissions.operator, // Permissions minimales
        });
      },

      addUser: (user) => {
        set((state) => ({ users: [...state.users, user] }));
      },

      updateUser: (id, updates) => {
        set((state) => ({
          users: state.users.map((u) =>
            u.id === id ? { ...u, ...updates } : u
          ),
        }));
      },

      deleteUser: (id) => {
        set((state) => ({
          users: state.users.filter((u) => u.id !== id),
        }));
      },

      hasPermission: (permission) => {
        return get().permissions[permission];
      },
    }),
    {
      name: 'vision-inspector-user',
      partialize: (state) => ({ currentUser: state.currentUser }),
    }
  )
);

