import { useState, useRef, useEffect } from 'react';
import * as Icons from 'lucide-react';
import { ZoneToolbar, ZoneList, AlgorithmParams } from '../components/algorithms';
import { useAlgorithmStore } from '../store/algorithmStore';
import { useAppStore } from '../store/appStore';
import { ALGORITHM_CATEGORIES } from '../types/algorithms';
import { Stage, Layer, Rect, Circle, Text, Group, Line } from 'react-konva';

export function VisionAlgorithms() {
  const { mode } = useAppStore();
  const { zones, selectedZoneId, editMode, createShape, showGrid, gridSize,
    selectZone, addZone, updateZoneGeometry } = useAlgorithmStore();
  const [activeTab, setActiveTab] = useState<'zones' | 'params'>('zones');
  const containerRef = useRef<HTMLDivElement>(null);
  const [dimensions, setDimensions] = useState({ width: 800, height: 600 });
  const isDraft = mode === 'draft';

  const selectedZone = zones.find((z) => z.id === selectedZoneId);
  const totalAlgorithms = zones.reduce((acc, z) => acc + z.algorithms.length, 0);
  const enabledZones = zones.filter((z) => z.enabled).length;

  useEffect(() => {
    const updateDimensions = () => {
      if (containerRef.current) {
        const w = containerRef.current.offsetWidth - 32;
        setDimensions({ width: w, height: w * 0.75 });
      }
    };
    updateDimensions();
    window.addEventListener('resize', updateDimensions);
    return () => window.removeEventListener('resize', updateDimensions);
  }, []);

  const getRandomColor = () => {
    const colors = ['#3b82f6', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#06b6d4'];
    return colors[Math.floor(Math.random() * colors.length)];
  };

  const handleStageClick = (e: any) => {
    if (e.target === e.target.getStage()) {
      selectZone(null);
    }
    if (editMode === 'create' && isDraft) {
      const stage = e.target.getStage();
      const pos = stage.getPointerPosition();
      if (pos) {
        addZone({
          name: `Zone ${zones.length + 1}`,
          shape: createShape,
          type: 'static',
          geometry: { x: pos.x - 50, y: pos.y - 50, width: 100, height: 100, radius: 50 },
          color: getRandomColor(),
          enabled: true,
        });
      }
    }
  };

  const renderGrid = () => {
    if (!showGrid) return null;
    const lines = [];
    for (let i = 0; i <= dimensions.width / gridSize; i++) {
      lines.push(<Line key={`v-${i}`} points={[i * gridSize, 0, i * gridSize, dimensions.height]} stroke="#334155" strokeWidth={0.5} />);
    }
    for (let i = 0; i <= dimensions.height / gridSize; i++) {
      lines.push(<Line key={`h-${i}`} points={[0, i * gridSize, dimensions.width, i * gridSize]} stroke="#334155" strokeWidth={0.5} />);
    }
    return <>{lines}</>;
  };

  return (
    <div className="flex flex-col h-full">
      <div className="flex items-center justify-between p-4 border-b border-slate-700">
        <div>
          <h1 className="text-xl font-bold text-white flex items-center gap-2">
            <Icons.Cpu className="w-6 h-6 text-blue-400" />
            Algorithmes de Vision
          </h1>
          <p className="text-sm text-slate-400 mt-1">Configuration des zones et algorithmes</p>
        </div>
        <div className="flex items-center gap-4">
          <div className="flex items-center gap-6 text-sm">
            <div className="flex items-center gap-2">
              <Icons.Layers className="w-4 h-4 text-blue-400" />
              <span className="text-slate-400">Zones:</span>
              <span className="text-white font-medium">{enabledZones}/{zones.length}</span>
            </div>
            <div className="flex items-center gap-2">
              <Icons.Cpu className="w-4 h-4 text-green-400" />
              <span className="text-slate-400">Algorithmes:</span>
              <span className="text-white font-medium">{totalAlgorithms}</span>
            </div>
          </div>
          {!isDraft && (
            <div className="flex items-center gap-2 px-3 py-1.5 bg-amber-500/20 border border-amber-500/50 rounded-lg">
              <Icons.Lock className="w-4 h-4 text-amber-400" />
              <span className="text-sm text-amber-400">Lecture seule</span>
            </div>
          )}
        </div>
      </div>

      {isDraft && <ZoneToolbar />}

      <div className="flex flex-1 overflow-hidden">
        <div ref={containerRef} className="flex-1 p-4 overflow-auto">
          <div className="bg-slate-800 rounded-lg overflow-hidden">
            <Stage width={dimensions.width} height={dimensions.height} onClick={handleStageClick}
              style={{ cursor: editMode === 'create' ? 'crosshair' : 'default' }}>
              <Layer>
                <Rect width={dimensions.width} height={dimensions.height} fill="#1e293b" />
                {renderGrid()}
                {zones.map((zone) => {
                  const { x = 0, y = 0, width: w = 100, height: h = 100, radius = 50 } = zone.geometry;
                  const isSelected = zone.id === selectedZoneId;
                  return (
                    <Group key={zone.id} draggable={isDraft}
                      onClick={() => selectZone(zone.id)}
                      onDragEnd={(e) => updateZoneGeometry(zone.id, { x: e.target.x(), y: e.target.y() })}>
                      {zone.shape === 'rectangle' && (
                        <Rect x={x} y={y} width={w} height={h}
                          fill={zone.color} opacity={0.3}
                          stroke={isSelected ? '#fff' : zone.color} strokeWidth={isSelected ? 3 : 2} />
                      )}
                      {zone.shape === 'circle' && (
                        <Circle x={x + radius} y={y + radius} radius={radius}
                          fill={zone.color} opacity={0.3}
                          stroke={isSelected ? '#fff' : zone.color} strokeWidth={isSelected ? 3 : 2} />
                      )}
                      <Text x={x} y={y - 18} text={zone.name} fill={zone.color} fontSize={12} />
                    </Group>
                  );
                })}
              </Layer>
            </Stage>
          </div>
          {selectedZone && (
            <div className="mt-4 p-4 bg-slate-800 rounded-lg">
              <div className="flex items-center gap-4">
                <div className="w-4 h-4 rounded" style={{ backgroundColor: selectedZone.color }} />
                <div>
                  <h3 className="font-medium text-white">{selectedZone.name}</h3>
                  <p className="text-sm text-slate-400">
                    {selectedZone.algorithms.length} algorithme(s) • Type: {selectedZone.type} • Forme: {selectedZone.shape}
                  </p>
                </div>
              </div>
            </div>
          )}
        </div>

        <div className="w-80 border-l border-slate-700 flex flex-col bg-slate-800/50">
          <div className="flex border-b border-slate-700">
            <button onClick={() => setActiveTab('zones')}
              className={`flex-1 px-4 py-3 text-sm font-medium ${activeTab === 'zones' ? 'text-blue-400 border-b-2 border-blue-400' : 'text-slate-400'}`}>
              <Icons.Layers className="w-4 h-4 inline mr-2" />Zones
            </button>
            <button onClick={() => setActiveTab('params')}
              className={`flex-1 px-4 py-3 text-sm font-medium ${activeTab === 'params' ? 'text-blue-400 border-b-2 border-blue-400' : 'text-slate-400'}`}>
              <Icons.Settings2 className="w-4 h-4 inline mr-2" />Paramètres
            </button>
          </div>
          <div className="flex-1 overflow-hidden">
            {activeTab === 'zones' ? <ZoneList /> : <AlgorithmParams />}
          </div>
        </div>
      </div>

      <div className="p-3 border-t border-slate-700 bg-slate-800/50">
        <div className="flex items-center gap-4 overflow-x-auto">
          <span className="text-xs text-slate-500">Catégories:</span>
          {Object.entries(ALGORITHM_CATEGORIES).map(([key, cat]) => (
            <div key={key} className="flex items-center gap-1 text-xs text-slate-400">
              <span className="w-2 h-2 rounded-full bg-blue-500" />
              {cat.name}
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}

