import { useMemo } from 'react';
import * as Icons from 'lucide-react';
import { useAlgorithmStore } from '../../store/algorithmStore';
import { ALGORITHM_CATALOG, ALGORITHM_CATEGORIES } from '../../types/algorithms';
import type { AlgorithmParams as AlgorithmParamsType } from '../../types/algorithms';

export function AlgorithmParams() {
  const { zones, selectedZoneId, selectedAlgorithmId, updateAlgorithm } = useAlgorithmStore();

  const selectedZone = zones.find((z) => z.id === selectedZoneId);
  const selectedAlgo = selectedZone?.algorithms.find((a) => a.id === selectedAlgorithmId);
  const algoInfo = selectedAlgo ? ALGORITHM_CATALOG.find((a) => a.type === selectedAlgo.algorithmType) : null;

  const params = selectedAlgo?.params as AlgorithmParamsType | undefined;

  const handleParamChange = (key: string, value: unknown) => {
    if (!selectedZoneId || !selectedAlgorithmId || !params) return;
    updateAlgorithm(selectedZoneId, selectedAlgorithmId, {
      params: { ...params, [key]: value } as AlgorithmParamsType,
    });
  };

  const getIcon = (iconName: string) => {
    const IconComponent = (Icons as Record<string, React.ComponentType<{ className?: string }>>)[iconName];
    return IconComponent ? <IconComponent className="w-5 h-5" /> : <Icons.Box className="w-5 h-5" />;
  };

  const renderParamInput = (key: string, value: unknown, label: string) => {
    if (typeof value === 'boolean') {
      return (
        <label className="flex items-center justify-between">
          <span className="text-sm text-slate-300">{label}</span>
          <button
            onClick={() => handleParamChange(key, !value)}
            className={`p-1 rounded ${value ? 'text-green-400' : 'text-slate-500'}`}
          >
            {value ? <Icons.ToggleRight className="w-6 h-6" /> : <Icons.ToggleLeft className="w-6 h-6" />}
          </button>
        </label>
      );
    }
    if (typeof value === 'number') {
      return (
        <label className="flex flex-col gap-1">
          <span className="text-sm text-slate-300">{label}</span>
          <input
            type="number"
            value={value}
            onChange={(e) => handleParamChange(key, parseFloat(e.target.value) || 0)}
            className="px-3 py-1.5 bg-slate-700 border border-slate-600 rounded text-white text-sm focus:outline-none focus:ring-2 focus:ring-blue-500"
          />
        </label>
      );
    }
    if (typeof value === 'string') {
      return (
        <label className="flex flex-col gap-1">
          <span className="text-sm text-slate-300">{label}</span>
          <input
            type="text"
            value={value}
            onChange={(e) => handleParamChange(key, e.target.value)}
            className="px-3 py-1.5 bg-slate-700 border border-slate-600 rounded text-white text-sm focus:outline-none focus:ring-2 focus:ring-blue-500"
          />
        </label>
      );
    }
    return null;
  };

  const paramLabels: Record<string, string> = {
    enabled: 'Activé',
    name: 'Nom',
    threshold: 'Seuil',
    minScore: 'Score minimum',
    maxScore: 'Score maximum',
    tolerance: 'Tolérance',
    minArea: 'Surface minimum',
    maxArea: 'Surface maximum',
    minWidth: 'Largeur minimum',
    maxWidth: 'Largeur maximum',
    minHeight: 'Hauteur minimum',
    maxHeight: 'Hauteur maximum',
    minContrast: 'Contraste minimum',
    maxContrast: 'Contraste maximum',
    edgeStrength: 'Force des contours',
    smoothing: 'Lissage',
    angleStart: 'Angle début',
    angleEnd: 'Angle fin',
    rotationTolerance: 'Tolérance rotation',
    scaleTolerance: 'Tolérance échelle',
    polarity: 'Polarité',
    expectedValue: 'Valeur attendue',
    unit: 'Unité',
    calibrationFactor: 'Facteur calibration',
    language: 'Langue',
    characterSet: 'Jeu de caractères',
    minCharHeight: 'Hauteur min caractères',
    maxCharHeight: 'Hauteur max caractères',
    pearlCount: 'Nombre de perles',
    pearlArrangement: 'Disposition perles',
    barcodeTypes: 'Types de codes-barres',
    colorSpace: 'Espace colorimétrique',
    referenceColor: 'Couleur de référence',
    colorTolerance: 'Tolérance couleur',
    defectTypes: 'Types de défauts',
    sensitivity: 'Sensibilité',
    goldenSamplePath: 'Chemin échantillon doré',
    templatePath: 'Chemin template',
    matchMethod: 'Méthode de matching',
    numLevels: 'Nombre de niveaux',
    greediness: 'Avidité',
  };

  const excludedParams = ['enabled', 'name'];

  const editableParams = useMemo(() => {
    if (!params) return [];
    return Object.entries(params)
      .filter(([key]) => !excludedParams.includes(key))
      .filter(([, value]) => ['boolean', 'number', 'string'].includes(typeof value));
  }, [params]);

  if (!selectedAlgo || !algoInfo) {
    return (
      <div className="flex flex-col items-center justify-center h-full text-slate-400 p-4">
        <Icons.Settings2 className="w-12 h-12 mb-4 opacity-50" />
        <p className="text-center">Sélectionnez un algorithme pour voir ses paramètres</p>
      </div>
    );
  }

  return (
    <div className="flex flex-col h-full">
      <div className="p-3 border-b border-slate-700">
        <div className="flex items-center gap-3">
          <div className="p-2 bg-blue-600 rounded-lg">{getIcon(algoInfo.icon)}</div>
          <div>
            <h3 className="font-semibold text-white">{algoInfo.name}</h3>
            <p className="text-xs text-slate-400">{ALGORITHM_CATEGORIES[algoInfo.category].name}</p>
          </div>
        </div>
      </div>
      <div className="flex-1 overflow-y-auto p-3 space-y-3">
        <p className="text-sm text-slate-400 mb-4">{algoInfo.description}</p>
        {editableParams.map(([key, value]) => (
          <div key={key}>{renderParamInput(key, value, paramLabels[key] || key)}</div>
        ))}
        {editableParams.length === 0 && (
          <p className="text-sm text-slate-500 italic">Aucun paramètre configurable</p>
        )}
      </div>
    </div>
  );
}

