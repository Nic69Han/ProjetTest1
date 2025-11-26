import { useState, useRef, useEffect } from 'react';
import { Stage, Layer, Rect, Circle, Transformer, Text, Group } from 'react-konva';
import { Plus, Trash2, Eye, EyeOff, Square, CircleIcon, Settings } from 'lucide-react';
import { useAppStore } from '../store/appStore';
import { Button, Card, CardHeader, CardTitle, CardContent, Badge } from '../components/ui';
import type { InspectionZone } from '../types';
import type Konva from 'konva';

const ZONE_COLORS = ['#22c55e', '#3b82f6', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899'];

export function Overlays() {
  const { mode, productionConfig, draftConfig, addZoneToDraft, updateZoneInDraft, deleteZoneFromDraft } = useAppStore();
  const [selectedZoneId, setSelectedZoneId] = useState<string | null>(null);
  const [tool, setTool] = useState<'select' | 'rectangle' | 'circle'>('select');
  const stageRef = useRef<Konva.Stage>(null);
  const containerRef = useRef<HTMLDivElement>(null);
  const [dimensions, setDimensions] = useState({ width: 640, height: 480 });

  const config = mode === 'production' ? productionConfig : draftConfig;
  const zones = config?.zones || [];
  const isDraft = mode === 'draft';

  useEffect(() => {
    const updateDimensions = () => {
      if (containerRef.current) {
        const width = containerRef.current.offsetWidth - 32;
        setDimensions({ width, height: width * 0.75 });
      }
    };
    updateDimensions();
    window.addEventListener('resize', updateDimensions);
    return () => window.removeEventListener('resize', updateDimensions);
  }, []);

  const handleStageClick = (e: Konva.KonvaEventObject<MouseEvent>) => {
    if (!isDraft) return;
    const stage = e.target.getStage();
    if (!stage) return;

    const pos = stage.getPointerPosition();
    if (!pos) return;

    if (tool === 'rectangle') {
      addZoneToDraft({
        name: `Zone ${zones.length + 1}`,
        type: 'rectangle',
        coordinates: { x: pos.x - 50, y: pos.y - 25, width: 100, height: 50 },
        algorithm: 'presence_detection',
        algorithmParams: {},
        enabled: true,
        color: ZONE_COLORS[zones.length % ZONE_COLORS.length],
      });
      setTool('select');
    } else if (tool === 'circle') {
      addZoneToDraft({
        name: `Zone ${zones.length + 1}`,
        type: 'circle',
        coordinates: { x: pos.x, y: pos.y, radius: 40 },
        algorithm: 'presence_detection',
        algorithmParams: {},
        enabled: true,
        color: ZONE_COLORS[zones.length % ZONE_COLORS.length],
      });
      setTool('select');
    } else {
      setSelectedZoneId(null);
    }
  };

  const handleZoneDragEnd = (zone: InspectionZone, e: Konva.KonvaEventObject<DragEvent>) => {
    if (!isDraft) return;
    updateZoneInDraft(zone.id, {
      coordinates: { ...zone.coordinates, x: e.target.x(), y: e.target.y() },
    });
  };

  return (
    <div className="flex gap-4 h-full">
      {/* Canvas Area */}
      <div className="flex-1">
        <Card className="h-full">
          <CardHeader>
            <CardTitle>Éditeur de Zones d'Inspection</CardTitle>
            <div className="flex items-center gap-2">
              {!isDraft && (
                <Badge variant="warning" size="sm">
                  Passez en mode Brouillon pour éditer
                </Badge>
              )}
            </div>
          </CardHeader>
          <CardContent>
            {/* Toolbar */}
            {isDraft && (
              <div className="flex gap-2 mb-4">
                <Button
                  variant={tool === 'select' ? 'primary' : 'secondary'}
                  size="sm"
                  onClick={() => setTool('select')}
                >
                  Sélection
                </Button>
                <Button
                  variant={tool === 'rectangle' ? 'primary' : 'secondary'}
                  size="sm"
                  onClick={() => setTool('rectangle')}
                >
                  <Square className="w-4 h-4" />
                  Rectangle
                </Button>
                <Button
                  variant={tool === 'circle' ? 'primary' : 'secondary'}
                  size="sm"
                  onClick={() => setTool('circle')}
                >
                  <CircleIcon className="w-4 h-4" />
                  Cercle
                </Button>
              </div>
            )}

            {/* Canvas */}
            <div ref={containerRef} className="bg-slate-900 rounded-lg overflow-hidden">
              <Stage
                ref={stageRef}
                width={dimensions.width}
                height={dimensions.height}
                onClick={handleStageClick}
                style={{ cursor: tool !== 'select' ? 'crosshair' : 'default' }}
              >
                <Layer>
                  {/* Background */}
                  <Rect width={dimensions.width} height={dimensions.height} fill="#1e293b" />
                  
                  {/* Zones */}
                  {zones.map((zone) => (
                    <ZoneShape
                      key={zone.id}
                      zone={zone}
                      isSelected={selectedZoneId === zone.id}
                      isDraft={isDraft}
                      onSelect={() => setSelectedZoneId(zone.id)}
                      onDragEnd={(e) => handleZoneDragEnd(zone, e)}
                    />
                  ))}
                </Layer>
              </Stage>
            </div>
          </CardContent>
        </Card>
      </div>

      {/* Zone List Sidebar */}
      <div className="w-80">
        <Card className="h-full">
          <CardHeader>
            <CardTitle>Zones ({zones.length})</CardTitle>
            {isDraft && (
              <Button size="sm" onClick={() => setTool('rectangle')}>
                <Plus className="w-4 h-4" />
              </Button>
            )}
          </CardHeader>
          <CardContent className="space-y-2 max-h-96 overflow-y-auto">
            {zones.map((zone) => (
              <ZoneListItem
                key={zone.id}
                zone={zone}
                isSelected={selectedZoneId === zone.id}
                isDraft={isDraft}
                onSelect={() => setSelectedZoneId(zone.id)}
                onToggle={() => updateZoneInDraft(zone.id, { enabled: !zone.enabled })}
                onDelete={() => deleteZoneFromDraft(zone.id)}
              />
            ))}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}

function ZoneShape({ zone, isSelected, isDraft, onSelect, onDragEnd }: {
  zone: InspectionZone;
  isSelected: boolean;
  isDraft: boolean;
  onSelect: () => void;
  onDragEnd: (e: Konva.KonvaEventObject<DragEvent>) => void;
}) {
  return (
    <Group
      draggable={isDraft}
      onClick={onSelect}
      onDragEnd={onDragEnd}
    >
      {zone.type === 'rectangle' ? (
        <>
          <Rect
            x={zone.coordinates.x}
            y={zone.coordinates.y}
            width={zone.coordinates.width || 100}
            height={zone.coordinates.height || 50}
            stroke={isSelected ? '#fff' : zone.color}
            strokeWidth={isSelected ? 3 : 2}
            fill={`${zone.color}30`}
            opacity={zone.enabled ? 1 : 0.4}
          />
          <Text x={zone.coordinates.x} y={zone.coordinates.y - 18} text={zone.name} fill={zone.color} fontSize={12} />
        </>
      ) : (
        <>
          <Circle
            x={zone.coordinates.x}
            y={zone.coordinates.y}
            radius={zone.coordinates.radius || 40}
            stroke={isSelected ? '#fff' : zone.color}
            strokeWidth={isSelected ? 3 : 2}
            fill={`${zone.color}30`}
            opacity={zone.enabled ? 1 : 0.4}
          />
          <Text x={zone.coordinates.x - 30} y={zone.coordinates.y - (zone.coordinates.radius || 40) - 18} text={zone.name} fill={zone.color} fontSize={12} />
        </>
      )}
    </Group>
  );
}

function ZoneListItem({ zone, isSelected, isDraft, onSelect, onToggle, onDelete }: {
  zone: InspectionZone;
  isSelected: boolean;
  isDraft: boolean;
  onSelect: () => void;
  onToggle: () => void;
  onDelete: () => void;
}) {
  return (
    <div
      className={`flex items-center gap-3 p-3 rounded-lg cursor-pointer transition-colors ${
        isSelected ? 'bg-blue-500/20 border border-blue-500/50' : 'bg-slate-900/50 hover:bg-slate-800/50'
      }`}
      onClick={onSelect}
    >
      <div className="w-3 h-3 rounded-full" style={{ backgroundColor: zone.color }} />
      <div className="flex-1 min-w-0">
        <p className="text-sm font-medium text-white truncate">{zone.name}</p>
        <p className="text-xs text-slate-400">{zone.algorithm.replace('_', ' ')}</p>
      </div>
      {isDraft && (
        <div className="flex gap-1">
          <button onClick={(e) => { e.stopPropagation(); onToggle(); }} className="p-1 hover:bg-slate-700 rounded">
            {zone.enabled ? <Eye className="w-4 h-4 text-slate-400" /> : <EyeOff className="w-4 h-4 text-slate-500" />}
          </button>
          <button onClick={(e) => { e.stopPropagation(); }} className="p-1 hover:bg-slate-700 rounded">
            <Settings className="w-4 h-4 text-slate-400" />
          </button>
          <button onClick={(e) => { e.stopPropagation(); onDelete(); }} className="p-1 hover:bg-red-500/20 rounded">
            <Trash2 className="w-4 h-4 text-red-400" />
          </button>
        </div>
      )}
    </div>
  );
}

