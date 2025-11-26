import { Card, CardHeader, CardTitle, Badge } from '../ui';
import { AlertTriangle, Clock } from 'lucide-react';

interface Defect {
  id: string;
  timestamp: Date;
  type: string;
  zone: string;
}

// Données simulées pour la démo
const mockDefects: Defect[] = [
  { id: '1', timestamp: new Date(Date.now() - 120000), type: 'Étiquette décalée', zone: 'Zone Étiquette' },
  { id: '2', timestamp: new Date(Date.now() - 340000), type: 'Bouchon absent', zone: 'Zone Bouchon' },
  { id: '3', timestamp: new Date(Date.now() - 520000), type: 'Niveau bas', zone: 'Zone Niveau' },
  { id: '4', timestamp: new Date(Date.now() - 780000), type: 'Étiquette froissée', zone: 'Zone Étiquette' },
  { id: '5', timestamp: new Date(Date.now() - 1200000), type: 'Bouchon mal vissé', zone: 'Zone Bouchon' },
];

function formatTimeAgo(date: Date): string {
  const seconds = Math.floor((Date.now() - date.getTime()) / 1000);
  if (seconds < 60) return `${seconds}s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}min`;
  const hours = Math.floor(minutes / 60);
  return `${hours}h`;
}

export function DefectGallery() {
  return (
    <Card className="h-full">
      <CardHeader>
        <div className="flex items-center gap-2">
          <AlertTriangle className="w-5 h-5 text-red-400" />
          <CardTitle>Derniers Défauts</CardTitle>
        </div>
        <Badge variant="danger" size="sm">
          {mockDefects.length} récents
        </Badge>
      </CardHeader>

      <div className="p-4 space-y-2 max-h-80 overflow-y-auto">
        {mockDefects.map((defect) => (
          <div
            key={defect.id}
            className="flex items-center gap-3 p-3 bg-slate-900/50 rounded-lg hover:bg-slate-800/50 transition-colors cursor-pointer"
          >
            {/* Thumbnail placeholder */}
            <div className="w-12 h-12 bg-red-500/20 rounded-lg flex items-center justify-center flex-shrink-0">
              <AlertTriangle className="w-5 h-5 text-red-400" />
            </div>

            <div className="flex-1 min-w-0">
              <p className="text-sm font-medium text-white truncate">
                {defect.type}
              </p>
              <p className="text-xs text-slate-400">{defect.zone}</p>
            </div>

            <div className="flex items-center gap-1 text-xs text-slate-500">
              <Clock className="w-3 h-3" />
              {formatTimeAgo(defect.timestamp)}
            </div>
          </div>
        ))}
      </div>
    </Card>
  );
}

