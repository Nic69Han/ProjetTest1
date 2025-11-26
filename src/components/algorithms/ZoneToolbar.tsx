import * as Icons from 'lucide-react';
import { useAlgorithmStore } from '../../store/algorithmStore';
import type { ZoneShape } from '../../types/algorithms';

const shapeTools: { shape: ZoneShape; icon: React.ReactNode; label: string }[] = [
  { shape: 'rectangle', icon: <Icons.Square className="w-4 h-4" />, label: 'Rectangle' },
  { shape: 'circle', icon: <Icons.Circle className="w-4 h-4" />, label: 'Cercle' },
  { shape: 'ellipse', icon: <Icons.Circle className="w-4 h-4 scale-x-150" />, label: 'Ellipse' },
  { shape: 'polygon', icon: <Icons.Pentagon className="w-4 h-4" />, label: 'Polygone' },
  { shape: 'ring', icon: <Icons.CircleDot className="w-4 h-4" />, label: 'Anneau' },
  { shape: 'freeform', icon: <Icons.Spline className="w-4 h-4" />, label: 'Forme libre' },
];

export function ZoneToolbar() {
  const {
    editMode, createShape, zoomLevel, showGrid, snapToGrid, showZoneLabels, highlightOverlaps,
    setEditMode, setCreateShape, setZoomLevel, toggleGrid, toggleSnapToGrid,
    exportZones, importZones,
  } = useAlgorithmStore();

  const handleExport = () => {
    const json = exportZones();
    const blob = new Blob([json], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'zones-config.json';
    a.click();
    URL.revokeObjectURL(url);
  };

  const handleImport = () => {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.json';
    input.onchange = (e) => {
      const file = (e.target as HTMLInputElement).files?.[0];
      if (file) {
        const reader = new FileReader();
        reader.onload = (ev) => {
          const json = ev.target?.result as string;
          importZones(json);
        };
        reader.readAsText(file);
      }
    };
    input.click();
  };

  return (
    <div className="flex items-center gap-2 p-2 bg-slate-800 border-b border-slate-700">
      {/* Mode tools */}
      <div className="flex items-center gap-1 border-r border-slate-700 pr-2">
        <button
          onClick={() => setEditMode('select')}
          className={`p-2 rounded ${editMode === 'select' ? 'bg-blue-600 text-white' : 'text-slate-400 hover:bg-slate-700'}`}
          title="Sélectionner (V)"
        >
          <Icons.MousePointer2 className="w-4 h-4" />
        </button>
        <button
          onClick={() => setEditMode('move')}
          className={`p-2 rounded ${editMode === 'move' ? 'bg-blue-600 text-white' : 'text-slate-400 hover:bg-slate-700'}`}
          title="Déplacer (M)"
        >
          <Icons.Move className="w-4 h-4" />
        </button>
      </div>

      {/* Shape tools */}
      <div className="flex items-center gap-1 border-r border-slate-700 pr-2">
        {shapeTools.map((tool) => (
          <button
            key={tool.shape}
            onClick={() => { setEditMode('create'); setCreateShape(tool.shape); }}
            className={`p-2 rounded ${editMode === 'create' && createShape === tool.shape ? 'bg-green-600 text-white' : 'text-slate-400 hover:bg-slate-700'}`}
            title={tool.label}
          >
            {tool.icon}
          </button>
        ))}
      </div>

      {/* View options */}
      <div className="flex items-center gap-1 border-r border-slate-700 pr-2">
        <button
          onClick={toggleGrid}
          className={`p-2 rounded ${showGrid ? 'bg-blue-600 text-white' : 'text-slate-400 hover:bg-slate-700'}`}
          title="Afficher grille"
        >
          <Icons.Grid3X3 className="w-4 h-4" />
        </button>
        <button
          onClick={toggleSnapToGrid}
          className={`p-2 rounded ${snapToGrid ? 'bg-blue-600 text-white' : 'text-slate-400 hover:bg-slate-700'}`}
          title="Aimanter à la grille"
        >
          <Icons.Magnet className="w-4 h-4" />
        </button>
      </div>

      {/* Zoom */}
      <div className="flex items-center gap-1 border-r border-slate-700 pr-2">
        <button onClick={() => setZoomLevel(zoomLevel - 0.1)} className="p-2 text-slate-400 hover:bg-slate-700 rounded" title="Zoom -">
          <Icons.ZoomOut className="w-4 h-4" />
        </button>
        <span className="text-sm text-slate-300 w-12 text-center">{Math.round(zoomLevel * 100)}%</span>
        <button onClick={() => setZoomLevel(zoomLevel + 0.1)} className="p-2 text-slate-400 hover:bg-slate-700 rounded" title="Zoom +">
          <Icons.ZoomIn className="w-4 h-4" />
        </button>
        <button onClick={() => setZoomLevel(1)} className="p-2 text-slate-400 hover:bg-slate-700 rounded" title="Reset zoom">
          <Icons.Maximize2 className="w-4 h-4" />
        </button>
      </div>

      {/* Import/Export */}
      <div className="flex items-center gap-1 ml-auto">
        <button onClick={handleImport} className="flex items-center gap-1 px-3 py-1.5 text-sm text-slate-300 hover:bg-slate-700 rounded" title="Importer">
          <Icons.Upload className="w-4 h-4" /> Importer
        </button>
        <button onClick={handleExport} className="flex items-center gap-1 px-3 py-1.5 text-sm text-slate-300 hover:bg-slate-700 rounded" title="Exporter">
          <Icons.Download className="w-4 h-4" /> Exporter
        </button>
      </div>
    </div>
  );
}

