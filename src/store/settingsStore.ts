import { create } from 'zustand';
import { persist } from 'zustand/middleware';

export type Theme = 'dark' | 'light';
export type Language = 'fr' | 'en';

interface SettingsState {
  theme: Theme;
  language: Language;
  setTheme: (theme: Theme) => void;
  toggleTheme: () => void;
  setLanguage: (language: Language) => void;
}

export const useSettingsStore = create<SettingsState>()(
  persist(
    (set) => ({
      theme: 'dark',
      language: 'fr',

      setTheme: (theme) => set({ theme }),

      toggleTheme: () => set((state) => ({ 
        theme: state.theme === 'dark' ? 'light' : 'dark' 
      })),

      setLanguage: (language) => set({ language }),
    }),
    {
      name: 'settings-storage',
    }
  )
);

// Translations
export const translations: Record<Language, Record<string, string>> = {
  fr: {
    // Navigation
    'nav.dashboard': 'Dashboard',
    'nav.articles': 'Articles',
    'nav.overlays': 'Zones d\'inspection',
    'nav.expert': 'Expert',
    'nav.stats': 'Statistiques',
    'nav.history': 'Historique',
    'nav.users': 'Utilisateurs',
    'nav.audit': 'Journal d\'audit',
    
    // Dashboard
    'dashboard.title': 'Dashboard',
    'dashboard.subtitle': 'Vue d\'ensemble de la production',
    'dashboard.totalInspected': 'Total Inspecté',
    'dashboard.passed': 'Conformes',
    'dashboard.failed': 'Défauts',
    'dashboard.passRate': 'Taux de Rendement',
    'dashboard.cadence': 'Cadence',
    'dashboard.uptime': 'Disponibilité',
    
    // Production
    'production.mode': 'Mode',
    'production.production': 'Production',
    'production.draft': 'Brouillon',
    'production.apply': 'Appliquer',
    'production.discard': 'Annuler',
    'production.live': 'En direct',
    'production.paused': 'En pause',
    
    // Batch
    'batch.current': 'Lot en cours',
    'batch.new': 'Nouveau lot',
    'batch.number': 'Numéro de lot',
    'batch.target': 'Objectif',
    'batch.produced': 'Produits',
    'batch.quality': 'Qualité',
    'batch.close': 'Clôturer',
    
    // OEE
    'oee.title': 'OEE',
    'oee.availability': 'Disponibilité',
    'oee.performance': 'Performance',
    'oee.quality': 'Qualité',
    'oee.excellent': 'Excellent',
    'oee.acceptable': 'Acceptable',
    'oee.critical': 'Critique',
    
    // Common
    'common.save': 'Enregistrer',
    'common.cancel': 'Annuler',
    'common.delete': 'Supprimer',
    'common.edit': 'Modifier',
    'common.add': 'Ajouter',
    'common.search': 'Rechercher',
    'common.filter': 'Filtrer',
    'common.export': 'Exporter',
    'common.import': 'Importer',
    'common.loading': 'Chargement...',
    'common.noData': 'Aucune donnée',
    
    // Alerts
    'alert.success': 'Succès',
    'alert.error': 'Erreur',
    'alert.warning': 'Attention',
    'alert.info': 'Information',
  },
  en: {
    // Navigation
    'nav.dashboard': 'Dashboard',
    'nav.articles': 'Articles',
    'nav.overlays': 'Inspection Zones',
    'nav.expert': 'Expert',
    'nav.stats': 'Statistics',
    'nav.history': 'History',
    'nav.users': 'Users',
    'nav.audit': 'Audit Log',
    
    // Dashboard
    'dashboard.title': 'Dashboard',
    'dashboard.subtitle': 'Production Overview',
    'dashboard.totalInspected': 'Total Inspected',
    'dashboard.passed': 'Passed',
    'dashboard.failed': 'Failed',
    'dashboard.passRate': 'Pass Rate',
    'dashboard.cadence': 'Cadence',
    'dashboard.uptime': 'Uptime',
    
    // Production
    'production.mode': 'Mode',
    'production.production': 'Production',
    'production.draft': 'Draft',
    'production.apply': 'Apply',
    'production.discard': 'Discard',
    'production.live': 'Live',
    'production.paused': 'Paused',
    
    // Batch
    'batch.current': 'Current Batch',
    'batch.new': 'New Batch',
    'batch.number': 'Batch Number',
    'batch.target': 'Target',
    'batch.produced': 'Produced',
    'batch.quality': 'Quality',
    'batch.close': 'Close',
    
    // OEE
    'oee.title': 'OEE',
    'oee.availability': 'Availability',
    'oee.performance': 'Performance',
    'oee.quality': 'Quality',
    'oee.excellent': 'Excellent',
    'oee.acceptable': 'Acceptable',
    'oee.critical': 'Critical',
    
    // Common
    'common.save': 'Save',
    'common.cancel': 'Cancel',
    'common.delete': 'Delete',
    'common.edit': 'Edit',
    'common.add': 'Add',
    'common.search': 'Search',
    'common.filter': 'Filter',
    'common.export': 'Export',
    'common.import': 'Import',
    'common.loading': 'Loading...',
    'common.noData': 'No data',
    
    // Alerts
    'alert.success': 'Success',
    'alert.error': 'Error',
    'alert.warning': 'Warning',
    'alert.info': 'Information',
  },
};

// Hook for translations
export function useTranslation() {
  const { language } = useSettingsStore();
  
  const t = (key: string): string => {
    return translations[language][key] || key;
  };
  
  return { t, language };
}

