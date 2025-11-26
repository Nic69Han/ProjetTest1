import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import { generateId } from '../lib/utils';

// Types pour la production
export interface Batch {
  id: string;
  number: string;
  articleId: string;
  articleName: string;
  startTime: Date;
  endTime?: Date;
  targetQuantity: number;
  producedQuantity: number;
  passedQuantity: number;
  failedQuantity: number;
  status: 'active' | 'paused' | 'completed';
}

export interface Shift {
  id: string;
  name: string;
  startHour: number;
  endHour: number;
  color: string;
}

export interface ShiftStats {
  shiftId: string;
  date: string;
  produced: number;
  passed: number;
  failed: number;
  downtime: number; // minutes
  oee: number;
}

export interface ProductionObjective {
  id: string;
  name: string;
  type: 'daily' | 'weekly' | 'monthly' | 'batch';
  metric: 'quantity' | 'quality' | 'oee' | 'cadence';
  target: number;
  current: number;
  unit: string;
}

export interface OEEData {
  availability: number; // Disponibilité (temps de fonctionnement / temps planifié)
  performance: number;  // Performance (cadence réelle / cadence théorique)
  quality: number;      // Qualité (bons / total produits)
  oee: number;          // OEE = A × P × Q
  // Détails
  plannedTime: number;      // minutes
  runTime: number;          // minutes
  downtime: number;         // minutes
  idealCycleTime: number;   // secondes
  actualCycleTime: number;  // secondes
  totalProduced: number;
  goodCount: number;
  rejectCount: number;
}

export interface Recipe {
  id: string;
  name: string;
  description: string;
  articleId: string;
  createdAt: Date;
  updatedAt: Date;
  createdBy: string;
  config: {
    zones: unknown[];
    algorithms: unknown;
    thresholds: unknown;
  };
}

interface ProductionState {
  // Lots
  batches: Batch[];
  currentBatch: Batch | null;
  
  // Équipes
  shifts: Shift[];
  currentShift: Shift | null;
  shiftStats: ShiftStats[];
  
  // OEE
  oeeData: OEEData;
  oeeHistory: { timestamp: Date; oee: number }[];
  
  // Objectifs
  objectives: ProductionObjective[];
  
  // Recettes
  recipes: Recipe[];
  
  // Temps de fonctionnement
  productionStartTime: Date | null;
  downtimeMinutes: number;
  
  // Actions Lots
  startBatch: (batch: Omit<Batch, 'id' | 'startTime' | 'status' | 'producedQuantity' | 'passedQuantity' | 'failedQuantity'>) => void;
  updateBatch: (id: string, updates: Partial<Batch>) => void;
  completeBatch: (id: string) => void;
  
  // Actions Équipes
  setCurrentShift: (shift: Shift) => void;
  addShiftStats: (stats: Omit<ShiftStats, 'date'>) => void;
  
  // Actions OEE
  updateOEE: (data: Partial<OEEData>) => void;
  recordDowntime: (minutes: number) => void;
  
  // Actions Objectifs
  addObjective: (objective: Omit<ProductionObjective, 'id' | 'current'>) => void;
  updateObjective: (id: string, updates: Partial<ProductionObjective>) => void;
  deleteObjective: (id: string) => void;
  
  // Actions Recettes
  saveRecipe: (recipe: Omit<Recipe, 'id' | 'createdAt' | 'updatedAt'>) => void;
  loadRecipe: (id: string) => Recipe | null;
  deleteRecipe: (id: string) => void;
  
  // Actions Production
  startProduction: () => void;
  stopProduction: () => void;
  incrementProduction: (passed: boolean) => void;
}

const defaultShifts: Shift[] = [
  { id: '1', name: 'Matin', startHour: 6, endHour: 14, color: '#f59e0b' },
  { id: '2', name: 'Après-midi', startHour: 14, endHour: 22, color: '#3b82f6' },
  { id: '3', name: 'Nuit', startHour: 22, endHour: 6, color: '#8b5cf6' },
];

const defaultOEE: OEEData = {
  availability: 100,
  performance: 100,
  quality: 100,
  oee: 100,
  plannedTime: 480,
  runTime: 480,
  downtime: 0,
  idealCycleTime: 1,
  actualCycleTime: 1,
  totalProduced: 0,
  goodCount: 0,
  rejectCount: 0,
};

export const useProductionStore = create<ProductionState>()(
  persist(
    (set, get) => ({
      batches: [],
      currentBatch: null,
      shifts: defaultShifts,
      currentShift: defaultShifts[0],
      shiftStats: [],
      oeeData: defaultOEE,
      oeeHistory: [],
      objectives: [],
      recipes: [],
      productionStartTime: null,
      downtimeMinutes: 0,

      startBatch: (batch) => {
        const newBatch: Batch = {
          ...batch,
          id: generateId(),
          startTime: new Date(),
          status: 'active',
          producedQuantity: 0,
          passedQuantity: 0,
          failedQuantity: 0,
        };
        set((state) => ({
          batches: [newBatch, ...state.batches],
          currentBatch: newBatch,
        }));
      },

      updateBatch: (id, updates) => {
        set((state) => ({
          batches: state.batches.map((b) => (b.id === id ? { ...b, ...updates } : b)),
          currentBatch: state.currentBatch?.id === id ? { ...state.currentBatch, ...updates } : state.currentBatch,
        }));
      },

      completeBatch: (id) => {
        set((state) => ({
          batches: state.batches.map((b) =>
            b.id === id ? { ...b, status: 'completed' as const, endTime: new Date() } : b
          ),
          currentBatch: state.currentBatch?.id === id ? null : state.currentBatch,
        }));
      },

      setCurrentShift: (shift) => set({ currentShift: shift }),

      addShiftStats: (stats) => {
        const today = new Date().toISOString().slice(0, 10);
        set((state) => ({
          shiftStats: [...state.shiftStats, { ...stats, date: today }],
        }));
      },

      updateOEE: (data) => {
        set((state) => {
          const newOEE = { ...state.oeeData, ...data };
          // Recalculer l'OEE
          newOEE.availability = newOEE.plannedTime > 0 ? (newOEE.runTime / newOEE.plannedTime) * 100 : 0;
          newOEE.performance = newOEE.totalProduced > 0 && newOEE.runTime > 0
            ? ((newOEE.totalProduced * newOEE.idealCycleTime) / (newOEE.runTime * 60)) * 100
            : 0;
          newOEE.quality = newOEE.totalProduced > 0 ? (newOEE.goodCount / newOEE.totalProduced) * 100 : 100;
          newOEE.oee = (newOEE.availability * newOEE.performance * newOEE.quality) / 10000;

          return {
            oeeData: newOEE,
            oeeHistory: [...state.oeeHistory, { timestamp: new Date(), oee: newOEE.oee }].slice(-100),
          };
        });
      },

      recordDowntime: (minutes) => {
        set((state) => {
          const newDowntime = state.downtimeMinutes + minutes;
          const runTime = state.oeeData.plannedTime - newDowntime;
          return {
            downtimeMinutes: newDowntime,
            oeeData: { ...state.oeeData, downtime: newDowntime, runTime: Math.max(0, runTime) },
          };
        });
        get().updateOEE({});
      },

      addObjective: (objective) => {
        set((state) => ({
          objectives: [...state.objectives, { ...objective, id: generateId(), current: 0 }],
        }));
      },

      updateObjective: (id, updates) => {
        set((state) => ({
          objectives: state.objectives.map((o) => (o.id === id ? { ...o, ...updates } : o)),
        }));
      },

      deleteObjective: (id) => {
        set((state) => ({
          objectives: state.objectives.filter((o) => o.id !== id),
        }));
      },

      saveRecipe: (recipe) => {
        const newRecipe: Recipe = {
          ...recipe,
          id: generateId(),
          createdAt: new Date(),
          updatedAt: new Date(),
        };
        set((state) => ({ recipes: [newRecipe, ...state.recipes] }));
      },

      loadRecipe: (id) => get().recipes.find((r) => r.id === id) || null,

      deleteRecipe: (id) => {
        set((state) => ({ recipes: state.recipes.filter((r) => r.id !== id) }));
      },

      startProduction: () => set({ productionStartTime: new Date(), downtimeMinutes: 0 }),

      stopProduction: () => set({ productionStartTime: null }),

      incrementProduction: (passed) => {
        const { currentBatch, oeeData } = get();

        // Update OEE counts
        set((state) => ({
          oeeData: {
            ...state.oeeData,
            totalProduced: state.oeeData.totalProduced + 1,
            goodCount: passed ? state.oeeData.goodCount + 1 : state.oeeData.goodCount,
            rejectCount: passed ? state.oeeData.rejectCount : state.oeeData.rejectCount + 1,
          },
        }));

        // Update current batch
        if (currentBatch) {
          get().updateBatch(currentBatch.id, {
            producedQuantity: currentBatch.producedQuantity + 1,
            passedQuantity: passed ? currentBatch.passedQuantity + 1 : currentBatch.passedQuantity,
            failedQuantity: passed ? currentBatch.failedQuantity : currentBatch.failedQuantity + 1,
          });
        }

        // Update objectives
        get().objectives.forEach((obj) => {
          if (obj.metric === 'quantity') {
            get().updateObjective(obj.id, { current: obj.current + 1 });
          }
        });

        get().updateOEE({});
      },
    }),
    {
      name: 'production-storage',
      partialize: (state) => ({
        batches: state.batches,
        shifts: state.shifts,
        objectives: state.objectives,
        recipes: state.recipes,
      }),
    }
  )
);

