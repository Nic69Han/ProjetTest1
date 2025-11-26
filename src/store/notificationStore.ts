import { create } from 'zustand';
import type { Toast, ToastType } from '../components/ui';
import { generateId } from '../lib/utils';

interface Alert {
  id: string;
  type: 'defect_rate' | 'cadence' | 'downtime' | 'custom';
  severity: 'low' | 'medium' | 'high' | 'critical';
  title: string;
  message: string;
  timestamp: Date;
  acknowledged: boolean;
  threshold?: number;
  currentValue?: number;
}

interface NotificationState {
  toasts: Toast[];
  alerts: Alert[];
  alertSettings: {
    defectRateThreshold: number;
    minCadence: number;
    maxDowntimeMinutes: number;
    enableSound: boolean;
    enableDesktopNotifications: boolean;
  };
  
  // Toast actions
  addToast: (type: ToastType, title: string, message?: string, duration?: number) => void;
  dismissToast: (id: string) => void;
  clearToasts: () => void;
  
  // Alert actions
  addAlert: (alert: Omit<Alert, 'id' | 'timestamp' | 'acknowledged'>) => void;
  acknowledgeAlert: (id: string) => void;
  clearAlerts: () => void;
  updateAlertSettings: (settings: Partial<NotificationState['alertSettings']>) => void;
}

export const useNotificationStore = create<NotificationState>((set, get) => ({
  toasts: [],
  alerts: [],
  alertSettings: {
    defectRateThreshold: 5, // 5% de défauts max
    minCadence: 40, // 40 articles/min minimum
    maxDowntimeMinutes: 5, // 5 minutes max d'arrêt
    enableSound: true,
    enableDesktopNotifications: true,
  },

  addToast: (type, title, message, duration = 5000) => {
    const toast: Toast = {
      id: generateId(),
      type,
      title,
      message,
      duration,
    };
    set((state) => ({ toasts: [...state.toasts, toast] }));
  },

  dismissToast: (id) => {
    set((state) => ({ toasts: state.toasts.filter((t) => t.id !== id) }));
  },

  clearToasts: () => set({ toasts: [] }),

  addAlert: (alertData) => {
    const alert: Alert = {
      ...alertData,
      id: generateId(),
      timestamp: new Date(),
      acknowledged: false,
    };
    
    set((state) => ({ alerts: [alert, ...state.alerts].slice(0, 100) }));
    
    // Créer aussi un toast pour l'alerte
    const { addToast } = get();
    const toastType = alert.severity === 'critical' || alert.severity === 'high' ? 'error' : 'warning';
    addToast(toastType, alert.title, alert.message);
    
    // Jouer un son si activé
    const { alertSettings } = get();
    if (alertSettings.enableSound) {
      playAlertSound(alert.severity);
    }
  },

  acknowledgeAlert: (id) => {
    set((state) => ({
      alerts: state.alerts.map((a) =>
        a.id === id ? { ...a, acknowledged: true } : a
      ),
    }));
  },

  clearAlerts: () => set({ alerts: [] }),

  updateAlertSettings: (settings) => {
    set((state) => ({
      alertSettings: { ...state.alertSettings, ...settings },
    }));
  },
}));

function playAlertSound(severity: Alert['severity']) {
  // Créer un son simple avec l'API Web Audio
  try {
    const audioContext = new (window.AudioContext || (window as any).webkitAudioContext)();
    const oscillator = audioContext.createOscillator();
    const gainNode = audioContext.createGain();
    
    oscillator.connect(gainNode);
    gainNode.connect(audioContext.destination);
    
    // Fréquence selon la sévérité
    const frequencies = { low: 440, medium: 523, high: 659, critical: 880 };
    oscillator.frequency.value = frequencies[severity];
    oscillator.type = 'sine';
    
    gainNode.gain.setValueAtTime(0.3, audioContext.currentTime);
    gainNode.gain.exponentialRampToValueAtTime(0.01, audioContext.currentTime + 0.5);
    
    oscillator.start(audioContext.currentTime);
    oscillator.stop(audioContext.currentTime + 0.5);
  } catch (e) {
    // Ignorer si l'audio n'est pas supporté
  }
}

