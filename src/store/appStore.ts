import { create } from 'zustand';
import type { AppMode, ApplicationConfig, Article, InspectionResult, ProductionStats, InspectionZone } from '../types';
import { generateId } from '../lib/utils';

interface AppStore {
  // État
  mode: AppMode;
  productionConfig: ApplicationConfig | null;
  draftConfig: ApplicationConfig | null;
  currentArticle: Article | null;
  articles: Article[];
  stats: ProductionStats;
  recentDefects: InspectionResult[];
  isLive: boolean;

  // Actions
  setMode: (mode: AppMode) => void;
  setCurrentArticle: (article: Article | null) => void;
  addArticle: (article: Omit<Article, 'id' | 'createdAt' | 'updatedAt'>) => void;
  updateArticle: (id: string, article: Partial<Article>) => void;
  deleteArticle: (id: string) => void;
  
  // Configuration
  updateDraftConfig: (config: Partial<ApplicationConfig>) => void;
  addZoneToDraft: (zone: Omit<InspectionZone, 'id'>) => void;
  updateZoneInDraft: (zoneId: string, zone: Partial<InspectionZone>) => void;
  deleteZoneFromDraft: (zoneId: string) => void;
  applyDraftToProduction: () => void;
  discardDraft: () => void;
  applyConfig: (config: Partial<ApplicationConfig>) => void;

  // Stats
  updateStats: (stats: Partial<ProductionStats> | ((stats: ProductionStats) => Partial<ProductionStats>)) => void;
  incrementStats: (updates: { [K in keyof ProductionStats]?: (prev: number) => number }) => void;
  addDefect: (defect: InspectionResult) => void;

  // Live
  toggleLive: () => void;
}

const initialStats: ProductionStats = {
  totalInspected: 12847,
  passed: 12589,
  failed: 234,
  unknown: 24,
  passRate: 97.99,
  currentCadence: 127,
  averageCadence: 118,
  peakCadence: 145,
  uptime: 98.5,
  lastHourStats: Array.from({ length: 12 }, (_, i) => ({
    hour: `${String(8 + Math.floor(i / 2)).padStart(2, '0')}:${i % 2 === 0 ? '00' : '30'}`,
    inspected: Math.floor(Math.random() * 200 + 100),
    passed: Math.floor(Math.random() * 180 + 90),
    failed: Math.floor(Math.random() * 20 + 5),
  })),
};

const defaultArticle: Article = {
  id: '1',
  name: 'Bouteille PET 500ml',
  description: 'Bouteille plastique transparente pour boissons',
  shape: 'rectangle',
  dimensions: { width: 65, height: 200, depth: 65 },
  tolerances: { width: 2, height: 3, depth: 2 },
  createdAt: new Date(),
  updatedAt: new Date(),
};

const defaultZones: InspectionZone[] = [
  {
    id: '1',
    name: 'Zone Bouchon',
    type: 'rectangle',
    coordinates: { x: 120, y: 20, width: 80, height: 40 },
    algorithm: 'presence_detection',
    algorithmParams: { threshold: 0.85 },
    enabled: true,
    color: '#22c55e',
  },
  {
    id: '2',
    name: 'Zone Étiquette',
    type: 'rectangle',
    coordinates: { x: 80, y: 100, width: 160, height: 120 },
    algorithm: 'defect_detection',
    algorithmParams: { sensitivity: 0.7, minDefectSize: 5 },
    enabled: true,
    color: '#3b82f6',
  },
  {
    id: '3',
    name: 'Zone Niveau',
    type: 'rectangle',
    coordinates: { x: 100, y: 240, width: 120, height: 30 },
    algorithm: 'dimension_check',
    algorithmParams: { minLevel: 85, maxLevel: 95 },
    enabled: true,
    color: '#f59e0b',
  },
];

const defaultConfig: ApplicationConfig = {
  id: '1',
  name: 'Configuration Bouteille PET',
  articleId: '1',
  zones: defaultZones,
  isDraft: false,
  createdAt: new Date(),
  updatedAt: new Date(),
};

export const useAppStore = create<AppStore>((set, get) => ({
  mode: 'production',
  productionConfig: defaultConfig,
  draftConfig: { ...defaultConfig, isDraft: true },
  currentArticle: defaultArticle,
  articles: [defaultArticle],
  stats: initialStats,
  recentDefects: [],
  isLive: true,

  setMode: (mode) => set({ mode }),
  
  setCurrentArticle: (article) => set({ currentArticle: article }),
  
  addArticle: (articleData) => {
    const article: Article = {
      ...articleData,
      id: generateId(),
      createdAt: new Date(),
      updatedAt: new Date(),
    };
    set((state) => ({ articles: [...state.articles, article] }));
  },
  
  updateArticle: (id, articleData) => {
    set((state) => ({
      articles: state.articles.map((a) =>
        a.id === id ? { ...a, ...articleData, updatedAt: new Date() } : a
      ),
    }));
  },
  
  deleteArticle: (id) => {
    set((state) => ({
      articles: state.articles.filter((a) => a.id !== id),
    }));
  },

  updateDraftConfig: (config) => {
    set((state) => ({
      draftConfig: state.draftConfig
        ? { ...state.draftConfig, ...config, updatedAt: new Date() }
        : null,
    }));
  },

  addZoneToDraft: (zoneData) => {
    const zone: InspectionZone = { ...zoneData, id: generateId() };
    set((state) => ({
      draftConfig: state.draftConfig
        ? { ...state.draftConfig, zones: [...state.draftConfig.zones, zone] }
        : null,
    }));
  },

  updateZoneInDraft: (zoneId, zoneData) => {
    set((state) => ({
      draftConfig: state.draftConfig
        ? {
            ...state.draftConfig,
            zones: state.draftConfig.zones.map((z) =>
              z.id === zoneId ? { ...z, ...zoneData } : z
            ),
          }
        : null,
    }));
  },

  deleteZoneFromDraft: (zoneId) => {
    set((state) => ({
      draftConfig: state.draftConfig
        ? {
            ...state.draftConfig,
            zones: state.draftConfig.zones.filter((z) => z.id !== zoneId),
          }
        : null,
    }));
  },

  applyDraftToProduction: () => {
    const { draftConfig } = get();
    if (draftConfig) {
      set({
        productionConfig: { ...draftConfig, isDraft: false },
        mode: 'production',
      });
    }
  },

  discardDraft: () => {
    const { productionConfig } = get();
    set({
      draftConfig: productionConfig ? { ...productionConfig, isDraft: true } : null,
      mode: 'production',
    });
  },

  applyConfig: (config) => {
    set((state) => ({
      productionConfig: state.productionConfig
        ? { ...state.productionConfig, ...config }
        : null,
      draftConfig: state.draftConfig
        ? { ...state.draftConfig, ...config }
        : null,
    }));
  },

  updateStats: (statsData) => {
    set((state) => {
      const updates = typeof statsData === 'function' ? statsData(state.stats) : statsData;
      return { stats: { ...state.stats, ...updates } };
    });
  },

  incrementStats: (updates) => {
    set((state) => {
      const newStats = { ...state.stats };
      for (const [key, fn] of Object.entries(updates)) {
        if (fn && typeof newStats[key as keyof ProductionStats] === 'number') {
          (newStats as any)[key] = fn(newStats[key as keyof ProductionStats] as number);
        }
      }
      // Recalculer le taux de rendement
      newStats.passRate = newStats.totalInspected > 0
        ? (newStats.passed / newStats.totalInspected) * 100
        : 0;
      return { stats: newStats };
    });
  },

  addDefect: (defect) => {
    set((state) => ({
      recentDefects: [defect, ...state.recentDefects].slice(0, 50),
    }));
  },

  toggleLive: () => set((state) => ({ isLive: !state.isLive })),
}));

