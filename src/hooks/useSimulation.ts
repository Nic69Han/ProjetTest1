import { useEffect, useRef, useCallback } from 'react';
import { useAppStore } from '../store/appStore';
import { useNotificationStore } from '../store/notificationStore';
import { useProductionStore } from '../store/productionStore';
import { generateId } from '../lib/utils';

export interface InspectionEvent {
  id: string;
  timestamp: Date;
  articleId: string;
  articleName: string;
  passed: boolean;
  zones: {
    zoneId: string;
    zoneName: string;
    passed: boolean;
    defectType?: string;
    confidence: number;
  }[];
  imageUrl?: string;
  processingTimeMs: number;
}

// Store pour l'historique des inspections
let inspectionHistory: InspectionEvent[] = [];
let historyListeners: ((history: InspectionEvent[]) => void)[] = [];

export function getInspectionHistory() {
  return inspectionHistory;
}

export function subscribeToHistory(listener: (history: InspectionEvent[]) => void) {
  historyListeners.push(listener);
  return () => {
    historyListeners = historyListeners.filter((l) => l !== listener);
  };
}

function addToHistory(event: InspectionEvent) {
  inspectionHistory = [event, ...inspectionHistory].slice(0, 1000);
  historyListeners.forEach((listener) => listener(inspectionHistory));
}

const DEFECT_TYPES = [
  'Étiquette décalée',
  'Étiquette froissée',
  'Étiquette absente',
  'Bouchon absent',
  'Bouchon mal vissé',
  'Bouchon endommagé',
  'Niveau insuffisant',
  'Niveau excessif',
  'Corps rayé',
  'Contamination',
];

export function useSimulation() {
  const { isLive, currentArticle, productionConfig, incrementStats } = useAppStore();
  const { addAlert, alertSettings } = useNotificationStore();
  const { incrementProduction } = useProductionStore();
  const intervalRef = useRef<NodeJS.Timeout | null>(null);
  const defectCountRef = useRef(0);
  const totalCountRef = useRef(0);

  const simulateInspection = useCallback(() => {
    if (!currentArticle || !productionConfig) return;

    const zones = productionConfig.zones.filter((z) => z.enabled);
    
    // Simuler le résultat pour chaque zone
    const zoneResults = zones.map((zone) => {
      const passed = Math.random() > 0.03; // 3% de défauts par zone
      return {
        zoneId: zone.id,
        zoneName: zone.name,
        passed,
        defectType: passed ? undefined : DEFECT_TYPES[Math.floor(Math.random() * DEFECT_TYPES.length)],
        confidence: 0.85 + Math.random() * 0.15,
      };
    });

    const allPassed = zoneResults.every((z) => z.passed);
    
    // Créer l'événement d'inspection
    const event: InspectionEvent = {
      id: generateId(),
      timestamp: new Date(),
      articleId: currentArticle.id,
      articleName: currentArticle.name,
      passed: allPassed,
      zones: zoneResults,
      processingTimeMs: 15 + Math.random() * 10,
    };

    addToHistory(event);

    // Mettre à jour les stats
    totalCountRef.current++;
    if (!allPassed) {
      defectCountRef.current++;
    }

    incrementStats({
      totalInspected: (prev) => prev + 1,
      passed: (prev) => (allPassed ? prev + 1 : prev),
      failed: (prev) => (allPassed ? prev : prev + 1),
      currentCadence: () => Math.floor(50 + Math.random() * 20),
    });

    // Mettre à jour les stats de production (OEE, lots, objectifs)
    incrementProduction(allPassed);

    // Vérifier les seuils d'alerte
    const defectRate = (defectCountRef.current / totalCountRef.current) * 100;
    if (defectRate > alertSettings.defectRateThreshold && totalCountRef.current > 20) {
      addAlert({
        type: 'defect_rate',
        severity: defectRate > alertSettings.defectRateThreshold * 2 ? 'critical' : 'high',
        title: 'Taux de défauts élevé',
        message: `Le taux de défauts est de ${defectRate.toFixed(1)}% (seuil: ${alertSettings.defectRateThreshold}%)`,
        threshold: alertSettings.defectRateThreshold,
        currentValue: defectRate,
      });
      // Reset pour éviter spam
      defectCountRef.current = 0;
      totalCountRef.current = 0;
    }
  }, [currentArticle, productionConfig, incrementStats, addAlert, alertSettings, incrementProduction]);

  useEffect(() => {
    if (isLive) {
      // Simuler une inspection toutes les ~800-1200ms (cadence ~50-75/min)
      const runSimulation = () => {
        simulateInspection();
        const nextDelay = 800 + Math.random() * 400;
        intervalRef.current = setTimeout(runSimulation, nextDelay);
      };
      
      runSimulation();
    }

    return () => {
      if (intervalRef.current) {
        clearTimeout(intervalRef.current);
      }
    };
  }, [isLive, simulateInspection]);

  return {
    isRunning: isLive,
  };
}

