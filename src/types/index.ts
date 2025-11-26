// Types pour l'application de supervision vision industrielle

export interface Article {
  id: string;
  name: string;
  description: string;
  shape: 'rectangle' | 'circle' | 'polygon' | 'custom';
  dimensions: {
    width: number;
    height: number;
    depth?: number;
    diameter?: number;
  };
  tolerances: {
    width: number;
    height: number;
    depth?: number;
    diameter?: number;
  };
  imageUrl?: string;
  createdAt: Date;
  updatedAt: Date;
}

export interface InspectionZone {
  id: string;
  name: string;
  type: 'rectangle' | 'circle' | 'polygon';
  coordinates: {
    x: number;
    y: number;
    width?: number;
    height?: number;
    radius?: number;
    points?: { x: number; y: number }[];
  };
  algorithm: AlgorithmType;
  algorithmParams: Record<string, unknown>;
  enabled: boolean;
  color: string;
}

export type AlgorithmType = 
  | 'presence_detection'
  | 'defect_detection'
  | 'color_analysis'
  | 'dimension_check'
  | 'ocr_reading'
  | 'barcode_reading'
  | 'pattern_matching';

export interface AlgorithmConfig {
  type: AlgorithmType;
  name: string;
  description: string;
  parameters: AlgorithmParameter[];
}

export interface AlgorithmParameter {
  key: string;
  name: string;
  type: 'number' | 'string' | 'boolean' | 'select' | 'range';
  defaultValue: unknown;
  min?: number;
  max?: number;
  options?: { label: string; value: unknown }[];
}

export interface InspectionResult {
  id: string;
  articleId: string;
  timestamp: Date;
  verdict: 'OK' | 'NOK' | 'UNKNOWN';
  zoneResults: ZoneResult[];
  imageUrl?: string;
  processingTimeMs: number;
}

export interface ZoneResult {
  zoneId: string;
  zoneName: string;
  verdict: 'OK' | 'NOK' | 'UNKNOWN';
  confidence: number;
  details?: Record<string, unknown>;
}

export interface ProductionStats {
  totalInspected: number;
  passed: number;
  failed: number;
  unknown: number;
  passRate: number;
  currentCadence: number; // articles per minute
  averageCadence: number;
  peakCadence: number;
  uptime: number; // percentage
  lastHourStats: HourlyStats[];
}

export interface HourlyStats {
  hour: string;
  inspected: number;
  passed: number;
  failed: number;
}

export interface ApplicationConfig {
  id: string;
  name: string;
  articleId: string;
  zones: InspectionZone[];
  isDraft: boolean;
  createdAt: Date;
  updatedAt: Date;
}

export type AppMode = 'production' | 'draft';

export interface AppState {
  mode: AppMode;
  productionConfig: ApplicationConfig | null;
  draftConfig: ApplicationConfig | null;
  currentArticle: Article | null;
  stats: ProductionStats;
  recentDefects: InspectionResult[];
  isLive: boolean;
}

