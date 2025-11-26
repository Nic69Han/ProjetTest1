import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import { generateId } from '../lib/utils';
import type {
  InspectionZone,
  ZoneAlgorithm,
  ZoneGeometry,
  ZoneShape,
  AlgorithmType,
  AlgorithmParams,
  AlgorithmResult,
} from '../types/algorithms';

interface AlgorithmState {
  zones: InspectionZone[];
  selectedZoneId: string | null;
  selectedAlgorithmId: string | null;
  editMode: 'select' | 'create' | 'move' | 'resize' | 'polygon';
  createShape: ZoneShape;
  canvasSize: { width: number; height: number };
  zoomLevel: number;
  panOffset: { x: number; y: number };
  showGrid: boolean;
  gridSize: number;
  snapToGrid: boolean;
  showZoneLabels: boolean;
  showAlgorithmResults: boolean;
  highlightOverlaps: boolean;

  addZone: (zone: Omit<InspectionZone, 'id' | 'algorithms' | 'executionOrder'>) => string;
  updateZone: (id: string, updates: Partial<InspectionZone>) => void;
  deleteZone: (id: string) => void;
  duplicateZone: (id: string) => string;
  selectZone: (id: string | null) => void;
  reorderZones: (zoneIds: string[]) => void;
  updateZoneGeometry: (id: string, geometry: Partial<ZoneGeometry>) => void;
  addAlgorithm: (zoneId: string, algorithmType: AlgorithmType, params?: Partial<AlgorithmParams>) => string;
  updateAlgorithm: (zoneId: string, algorithmId: string, updates: Partial<ZoneAlgorithm>) => void;
  deleteAlgorithm: (zoneId: string, algorithmId: string) => void;
  selectAlgorithm: (algorithmId: string | null) => void;
  reorderAlgorithms: (zoneId: string, algorithmIds: string[]) => void;
  setAlgorithmResult: (zoneId: string, algorithmId: string, result: AlgorithmResult) => void;
  clearResults: () => void;
  setExcludedZones: (zoneId: string, excludeZoneIds: string[]) => void;
  getOverlappingZones: (zoneId: string) => string[];
  setEditMode: (mode: 'select' | 'create' | 'move' | 'resize' | 'polygon') => void;
  setCreateShape: (shape: ZoneShape) => void;
  setZoomLevel: (level: number) => void;
  setPanOffset: (offset: { x: number; y: number }) => void;
  toggleGrid: () => void;
  setGridSize: (size: number) => void;
  toggleSnapToGrid: () => void;
  exportZones: () => string;
  importZones: (json: string) => boolean;
}

export const useAlgorithmStore = create<AlgorithmState>()(
  persist(
    (set, get) => ({
      zones: [],
      selectedZoneId: null,
      selectedAlgorithmId: null,
      editMode: 'select',
      createShape: 'rectangle',
      canvasSize: { width: 1280, height: 960 },
      zoomLevel: 1,
      panOffset: { x: 0, y: 0 },
      showGrid: false,
      gridSize: 20,
      snapToGrid: false,
      showZoneLabels: true,
      showAlgorithmResults: true,
      highlightOverlaps: true,

      addZone: (zone) => {
        const id = generateId();
        const newZone: InspectionZone = { ...zone, id, algorithms: [], executionOrder: get().zones.length };
        set((state) => ({ zones: [...state.zones, newZone], selectedZoneId: id }));
        return id;
      },

      updateZone: (id, updates) => {
        set((state) => ({ zones: state.zones.map((z) => (z.id === id ? { ...z, ...updates } : z)) }));
      },

      deleteZone: (id) => {
        set((state) => ({
          zones: state.zones.filter((z) => z.id !== id),
          selectedZoneId: state.selectedZoneId === id ? null : state.selectedZoneId,
          selectedAlgorithmId: null,
        }));
      },

      duplicateZone: (id) => {
        const zone = get().zones.find((z) => z.id === id);
        if (!zone) return '';
        const newId = generateId();
        const newZone: InspectionZone = {
          ...zone, id: newId, name: `${zone.name} (copie)`,
          geometry: { ...zone.geometry, x: (zone.geometry.x ?? 0) + 20, y: (zone.geometry.y ?? 0) + 20 },
          algorithms: zone.algorithms.map((a) => ({ ...a, id: generateId() })),
          executionOrder: get().zones.length,
        };
        set((state) => ({ zones: [...state.zones, newZone], selectedZoneId: newId }));
        return newId;
      },

      selectZone: (id) => set({ selectedZoneId: id, selectedAlgorithmId: null }),

      reorderZones: (zoneIds) => {
        set((state) => ({
          zones: zoneIds.map((id, i) => {
            const z = state.zones.find((zone) => zone.id === id);
            return z ? { ...z, executionOrder: i } : null;
          }).filter(Boolean) as InspectionZone[],
        }));
      },

      updateZoneGeometry: (id, geometry) => {
        set((state) => ({
          zones: state.zones.map((z) => z.id === id ? { ...z, geometry: { ...z.geometry, ...geometry } } : z),
        }));
      },

      addAlgorithm: (zoneId, algorithmType, params) => {
        const algorithmId = generateId();
        const zone = get().zones.find((z) => z.id === zoneId);
        if (!zone) return '';
        const newAlg: ZoneAlgorithm = {
          id: algorithmId, algorithmType,
          params: { enabled: true, name: algorithmType, ...params } as AlgorithmParams,
          enabled: true, executionOrder: zone.algorithms.length,
        };
        set((state) => ({
          zones: state.zones.map((z) => z.id === zoneId ? { ...z, algorithms: [...z.algorithms, newAlg] } : z),
          selectedAlgorithmId: algorithmId,
        }));
        return algorithmId;
      },

      updateAlgorithm: (zoneId, algorithmId, updates) => {
        set((state) => ({
          zones: state.zones.map((z) => z.id === zoneId
            ? { ...z, algorithms: z.algorithms.map((a) => a.id === algorithmId ? { ...a, ...updates } : a) }
            : z
          ),
        }));
      },


      reorderAlgorithms: (zoneId, algorithmIds) => {
        set((state) => ({
          zones: state.zones.map((z) => z.id === zoneId ? {
            ...z,
            algorithms: algorithmIds.map((id, i) => {
              const a = z.algorithms.find((alg) => alg.id === id);
              return a ? { ...a, executionOrder: i } : null;
            }).filter(Boolean) as ZoneAlgorithm[],
          } : z),
        }));
      },

      setAlgorithmResult: (zoneId, algorithmId, result) => {
        set((state) => ({
          zones: state.zones.map((z) => z.id === zoneId ? {
            ...z,
            algorithms: z.algorithms.map((a) => a.id === algorithmId ? { ...a, lastResult: result } : a),
          } : z),
        }));
      },

      clearResults: () => {
        set((state) => ({
          zones: state.zones.map((z) => ({
            ...z,
            algorithms: z.algorithms.map((a) => ({ ...a, lastResult: undefined })),
          })),
        }));
      },

      setExcludedZones: (zoneId, excludeZoneIds) => {
        set((state) => ({
          zones: state.zones.map((z) => z.id === zoneId ? { ...z, excludeZoneIds } : z),
        }));
      },

      getOverlappingZones: (zoneId) => {
        const zones = get().zones;
        const zone = zones.find((z) => z.id === zoneId);
        if (!zone) return [];
        return zones
          .filter((z) => z.id !== zoneId && z.shape === 'rectangle' && zone.shape === 'rectangle')
          .filter((z) => {
            const a = zone.geometry;
            const b = z.geometry;
            if (!a.x || !a.y || !a.width || !a.height) return false;
            if (!b.x || !b.y || !b.width || !b.height) return false;
            return !(a.x + a.width < b.x || b.x + b.width < a.x || a.y + a.height < b.y || b.y + b.height < a.y);
          })
          .map((z) => z.id);
      },

      setEditMode: (mode) => set({ editMode: mode }),
      setCreateShape: (shape) => set({ createShape: shape }),
      setZoomLevel: (level) => set({ zoomLevel: Math.max(0.1, Math.min(5, level)) }),
      setPanOffset: (offset) => set({ panOffset: offset }),
      toggleGrid: () => set((state) => ({ showGrid: !state.showGrid })),
      setGridSize: (size) => set({ gridSize: size }),
      toggleSnapToGrid: () => set((state) => ({ snapToGrid: !state.snapToGrid })),

      exportZones: () => JSON.stringify(get().zones, null, 2),

      importZones: (json) => {
        try {
          const zones = JSON.parse(json) as InspectionZone[];
          set({ zones, selectedZoneId: null, selectedAlgorithmId: null });
          return true;
        } catch {
          return false;
        }
      },
    }),
    {
      name: 'algorithm-storage',
      partialize: (state) => ({
        zones: state.zones,
        showGrid: state.showGrid,
        gridSize: state.gridSize,
        snapToGrid: state.snapToGrid,
        showZoneLabels: state.showZoneLabels,
        showAlgorithmResults: state.showAlgorithmResults,
      }),
    }
  )
);

// Helper pour obtenir la définition d'un algorithme
export async function getAlgorithmDefinition(type: AlgorithmType) {
  const { ALGORITHM_CATALOG } = await import('../types/algorithms');
  return ALGORITHM_CATALOG.find((a) => a.type === type);
}
