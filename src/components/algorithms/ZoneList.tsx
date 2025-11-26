import { useState } from 'react';
import * as Icons from 'lucide-react';
import { useAlgorithmStore } from '../../store/algorithmStore';
import { ALGORITHM_CATALOG } from '../../types/algorithms';
import { AlgorithmSelector } from './AlgorithmSelector';
import type { AlgorithmType } from '../../types/algorithms';

export function ZoneList() {
  const [showAlgorithmSelector, setShowAlgorithmSelector] = useState(false);
  const [targetZoneId, setTargetZoneId] = useState<string | null>(null);

  const {
    zones, selectedZoneId, selectedAlgorithmId,
    selectZone, deleteZone, duplicateZone, updateZone,
    addAlgorithm, deleteAlgorithm, selectAlgorithm, updateAlgorithm,
  } = useAlgorithmStore();

  const handleAddAlgorithm = (zoneId: string) => {
    setTargetZoneId(zoneId);
    setShowAlgorithmSelector(true);
  };

  const handleSelectAlgorithm = (algorithmType: AlgorithmType) => {
    if (targetZoneId) {
      addAlgorithm(targetZoneId, algorithmType);
    }
    setShowAlgorithmSelector(false);
    setTargetZoneId(null);
  };

  const getAlgorithmInfo = (type: AlgorithmType) => {
    return ALGORITHM_CATALOG.find((a) => a.type === type);
  };

  const getIcon = (iconName: string) => {
    const IconComponent = (Icons as Record<string, React.ComponentType<{ className?: string }>>)[iconName];
    return IconComponent ? <IconComponent className="w-4 h-4" /> : <Icons.Box className="w-4 h-4" />;
  };

  return (
    <div className="flex flex-col h-full">
      <div className="p-3 border-b border-slate-700">
        <h3 className="font-semibold text-white flex items-center gap-2">
          <Icons.Layers className="w-4 h-4" />
          Zones d'inspection ({zones.length})
        </h3>
      </div>

      <div className="flex-1 overflow-y-auto p-2 space-y-2">
        {zones.length === 0 ? (
          <div className="text-center py-8 text-slate-400">
            <Icons.MousePointer2 className="w-8 h-8 mx-auto mb-2 opacity-50" />
            <p className="text-sm">Aucune zone créée</p>
            <p className="text-xs">Utilisez les outils pour créer des zones</p>
          </div>
        ) : (
          zones.map((zone) => (
            <div
              key={zone.id}
              className={`rounded-lg border transition-colors ${
                selectedZoneId === zone.id
                  ? 'border-blue-500 bg-blue-500/10'
                  : 'border-slate-700 bg-slate-800/50 hover:border-slate-600'
              }`}
            >
              {/* Zone header */}
              <div
                className="flex items-center gap-2 p-2 cursor-pointer"
                onClick={() => selectZone(zone.id)}
              >
                <div className="w-3 h-3 rounded" style={{ backgroundColor: zone.color }} />
                <input
                  type="text"
                  value={zone.name}
                  onChange={(e) => updateZone(zone.id, { name: e.target.value })}
                  onClick={(e) => e.stopPropagation()}
                  className="flex-1 bg-transparent text-white text-sm font-medium focus:outline-none focus:bg-slate-700 px-1 rounded"
                />
                <button
                  onClick={(e) => { e.stopPropagation(); updateZone(zone.id, { enabled: !zone.enabled }); }}
                  className={`p-1 rounded ${zone.enabled ? 'text-green-400' : 'text-slate-500'}`}
                  title={zone.enabled ? 'Désactiver' : 'Activer'}
                >
                  {zone.enabled ? <Icons.Eye className="w-4 h-4" /> : <Icons.EyeOff className="w-4 h-4" />}
                </button>
                <button onClick={(e) => { e.stopPropagation(); duplicateZone(zone.id); }}
                  className="p-1 text-slate-400 hover:text-white rounded" title="Dupliquer">
                  <Icons.Copy className="w-4 h-4" />
                </button>
                <button onClick={(e) => { e.stopPropagation(); deleteZone(zone.id); }}
                  className="p-1 text-slate-400 hover:text-red-400 rounded" title="Supprimer">
                  <Icons.Trash2 className="w-4 h-4" />
                </button>
              </div>

              {/* Algorithms list */}
              {selectedZoneId === zone.id && (
                <div className="border-t border-slate-700 p-2">
                  <div className="flex items-center justify-between mb-2">
                    <span className="text-xs text-slate-400">Algorithmes ({zone.algorithms.length})</span>
                    <button
                      onClick={() => handleAddAlgorithm(zone.id)}
                      className="flex items-center gap-1 text-xs text-blue-400 hover:text-blue-300"
                    >
                      <Icons.Plus className="w-3 h-3" /> Ajouter
                    </button>
                  </div>
                  
                  <div className="space-y-1">
                    {zone.algorithms.map((algo) => {
                      const info = getAlgorithmInfo(algo.algorithmType);
                      return (
                        <div
                          key={algo.id}
                          onClick={() => selectAlgorithm(algo.id)}
                          className={`flex items-center gap-2 p-2 rounded cursor-pointer ${
                            selectedAlgorithmId === algo.id ? 'bg-blue-600/30' : 'bg-slate-700/50 hover:bg-slate-700'
                          }`}
                        >
                          {info && getIcon(info.icon)}
                          <span className="flex-1 text-sm text-white truncate">{info?.name || algo.algorithmType}</span>
                          <button onClick={(e) => { e.stopPropagation(); updateAlgorithm(zone.id, algo.id, { enabled: !algo.enabled }); }}
                            className={algo.enabled ? 'text-green-400' : 'text-slate-500'}>
                            {algo.enabled ? <Icons.ToggleRight className="w-4 h-4" /> : <Icons.ToggleLeft className="w-4 h-4" />}
                          </button>
                          <button onClick={(e) => { e.stopPropagation(); deleteAlgorithm(zone.id, algo.id); }}
                            className="text-slate-400 hover:text-red-400">
                            <Icons.X className="w-4 h-4" />
                          </button>
                        </div>
                      );
                    })}
                  </div>
                </div>
              )}
            </div>
          ))
        )}
      </div>

      <AlgorithmSelector
        isOpen={showAlgorithmSelector}
        onClose={() => setShowAlgorithmSelector(false)}
        onSelect={handleSelectAlgorithm}
      />
    </div>
  );
}

