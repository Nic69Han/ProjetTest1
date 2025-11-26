import { useState } from 'react';
import { Settings, Sliders, Save, RotateCcw, ChevronRight } from 'lucide-react';
import { useAppStore } from '../store/appStore';
import { Button, Card, CardHeader, CardTitle, CardContent, Badge } from '../components/ui';
import type { AlgorithmType } from '../types';

interface AlgorithmConfig {
  type: AlgorithmType;
  name: string;
  description: string;
  params: ParamConfig[];
}

interface ParamConfig {
  key: string;
  name: string;
  type: 'number' | 'boolean' | 'select';
  value: number | boolean | string;
  min?: number;
  max?: number;
  step?: number;
  options?: { label: string; value: string }[];
}

const ALGORITHMS: AlgorithmConfig[] = [
  {
    type: 'presence_detection',
    name: 'Détection de Présence',
    description: 'Vérifie la présence d\'un élément dans la zone',
    params: [
      { key: 'threshold', name: 'Seuil de détection', type: 'number', value: 0.85, min: 0, max: 1, step: 0.05 },
      { key: 'minArea', name: 'Surface minimale (px²)', type: 'number', value: 100, min: 10, max: 10000 },
      { key: 'invertResult', name: 'Inverser le résultat', type: 'boolean', value: false },
    ],
  },
  {
    type: 'defect_detection',
    name: 'Détection de Défauts',
    description: 'Détecte les anomalies et défauts visuels',
    params: [
      { key: 'sensitivity', name: 'Sensibilité', type: 'number', value: 0.7, min: 0, max: 1, step: 0.1 },
      { key: 'minDefectSize', name: 'Taille min. défaut (px)', type: 'number', value: 5, min: 1, max: 100 },
      { key: 'maxDefects', name: 'Nombre max. défauts', type: 'number', value: 3, min: 1, max: 50 },
      { key: 'colorMode', name: 'Mode couleur', type: 'select', value: 'grayscale', options: [
        { label: 'Niveaux de gris', value: 'grayscale' },
        { label: 'Couleur', value: 'color' },
        { label: 'HSV', value: 'hsv' },
      ]},
    ],
  },
  {
    type: 'dimension_check',
    name: 'Contrôle Dimensionnel',
    description: 'Mesure et vérifie les dimensions',
    params: [
      { key: 'minLevel', name: 'Niveau minimum (%)', type: 'number', value: 85, min: 0, max: 100 },
      { key: 'maxLevel', name: 'Niveau maximum (%)', type: 'number', value: 95, min: 0, max: 100 },
      { key: 'tolerance', name: 'Tolérance (%)', type: 'number', value: 2, min: 0, max: 10 },
    ],
  },
  {
    type: 'ocr_reading',
    name: 'Lecture OCR',
    description: 'Reconnaissance de caractères et texte',
    params: [
      { key: 'language', name: 'Langue', type: 'select', value: 'fra', options: [
        { label: 'Français', value: 'fra' },
        { label: 'Anglais', value: 'eng' },
        { label: 'Allemand', value: 'deu' },
      ]},
      { key: 'minConfidence', name: 'Confiance minimum', type: 'number', value: 0.8, min: 0, max: 1, step: 0.05 },
      { key: 'whitelist', name: 'Caractères autorisés', type: 'select', value: 'all', options: [
        { label: 'Tous', value: 'all' },
        { label: 'Chiffres uniquement', value: 'digits' },
        { label: 'Lettres uniquement', value: 'letters' },
        { label: 'Alphanumériques', value: 'alphanumeric' },
      ]},
    ],
  },
];

export function Expert() {
  const { mode } = useAppStore();
  const [selectedAlgo, setSelectedAlgo] = useState<AlgorithmConfig | null>(ALGORITHMS[0]);
  const [params, setParams] = useState<Record<string, unknown>>({});

  const isDraft = mode === 'draft';

  const handleParamChange = (key: string, value: unknown) => {
    setParams((prev) => ({ ...prev, [key]: value }));
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Configuration Expert</h1>
          <p className="text-slate-400 mt-1">
            Paramétrage avancé des algorithmes de traitement d'image
          </p>
        </div>
        {!isDraft && (
          <Badge variant="warning">
            Passez en mode Brouillon pour modifier
          </Badge>
        )}
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
        {/* Algorithm List */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Sliders className="w-5 h-5" />
              Algorithmes
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-2">
            {ALGORITHMS.map((algo) => (
              <button
                key={algo.type}
                onClick={() => setSelectedAlgo(algo)}
                className={`w-full text-left p-3 rounded-lg transition-colors flex items-center justify-between ${
                  selectedAlgo?.type === algo.type
                    ? 'bg-blue-500/20 border border-blue-500/50'
                    : 'bg-slate-900/50 hover:bg-slate-800/50'
                }`}
              >
                <div>
                  <p className="font-medium text-white">{algo.name}</p>
                  <p className="text-xs text-slate-400 mt-0.5">{algo.description}</p>
                </div>
                <ChevronRight className="w-4 h-4 text-slate-400" />
              </button>
            ))}
          </CardContent>
        </Card>

        {/* Parameters */}
        <Card className="lg:col-span-2">
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Settings className="w-5 h-5" />
              {selectedAlgo?.name || 'Paramètres'}
            </CardTitle>
            {isDraft && selectedAlgo && (
              <div className="flex gap-2">
                <Button size="sm" variant="secondary">
                  <RotateCcw className="w-4 h-4" />
                  Réinitialiser
                </Button>
                <Button size="sm">
                  <Save className="w-4 h-4" />
                  Appliquer
                </Button>
              </div>
            )}
          </CardHeader>
          <CardContent>
            {selectedAlgo ? (
              <div className="space-y-6">
                {selectedAlgo.params.map((param) => (
                  <div key={param.key} className="space-y-2">
                    <label className="flex items-center justify-between">
                      <span className="text-sm font-medium text-white">{param.name}</span>
                      {param.type === 'number' && (
                        <span className="text-sm text-slate-400">
                          {params[param.key] ?? param.value}
                        </span>
                      )}
                    </label>

                    {param.type === 'number' && (
                      <input
                        type="range"
                        min={param.min}
                        max={param.max}
                        step={param.step || 1}
                        value={Number(params[param.key] ?? param.value)}
                        onChange={(e) => handleParamChange(param.key, parseFloat(e.target.value))}
                        disabled={!isDraft}
                        className="w-full accent-blue-500"
                      />
                    )}

                    {param.type === 'boolean' && (
                      <button
                        onClick={() => handleParamChange(param.key, !(params[param.key] ?? param.value))}
                        disabled={!isDraft}
                        className={`relative w-12 h-6 rounded-full transition-colors ${
                          (params[param.key] ?? param.value) ? 'bg-blue-500' : 'bg-slate-600'
                        } ${!isDraft ? 'opacity-50' : ''}`}
                      >
                        <span
                          className={`absolute top-1 w-4 h-4 bg-white rounded-full transition-transform ${
                            (params[param.key] ?? param.value) ? 'left-7' : 'left-1'
                          }`}
                        />
                      </button>
                    )}

                    {param.type === 'select' && (
                      <select
                        value={String(params[param.key] ?? param.value)}
                        onChange={(e) => handleParamChange(param.key, e.target.value)}
                        disabled={!isDraft}
                        className="w-full px-3 py-2 bg-slate-800 border border-slate-700 rounded-lg text-white disabled:opacity-50"
                      >
                        {param.options?.map((opt) => (
                          <option key={opt.value} value={opt.value}>
                            {opt.label}
                          </option>
                        ))}
                      </select>
                    )}
                  </div>
                ))}
              </div>
            ) : (
              <p className="text-slate-400 text-center py-8">
                Sélectionnez un algorithme pour voir ses paramètres
              </p>
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}

