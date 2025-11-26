import { useState, useEffect } from 'react';
import { Search, Filter, CheckCircle, XCircle, Clock, ChevronDown, Eye } from 'lucide-react';
import { Card, CardHeader, CardTitle, CardContent, Badge, Button, Modal } from '../components/ui';
import { getInspectionHistory, subscribeToHistory } from '../hooks';
import type { InspectionEvent } from '../hooks';

export function History() {
  const [history, setHistory] = useState<InspectionEvent[]>(getInspectionHistory());
  const [searchTerm, setSearchTerm] = useState('');
  const [filterStatus, setFilterStatus] = useState<'all' | 'passed' | 'failed'>('all');
  const [selectedEvent, setSelectedEvent] = useState<InspectionEvent | null>(null);

  useEffect(() => {
    return subscribeToHistory(setHistory);
  }, []);

  const filteredHistory = history.filter((event) => {
    const matchesSearch = event.articleName.toLowerCase().includes(searchTerm.toLowerCase()) ||
      event.zones.some((z) => z.zoneName.toLowerCase().includes(searchTerm.toLowerCase()));
    const matchesStatus = filterStatus === 'all' ||
      (filterStatus === 'passed' && event.passed) ||
      (filterStatus === 'failed' && !event.passed);
    return matchesSearch && matchesStatus;
  });

  const formatTime = (date: Date) => {
    return new Intl.DateTimeFormat('fr-FR', {
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    }).format(date);
  };

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Historique des Inspections</h1>
          <p className="text-slate-400 mt-1">
            {history.length} inspections enregistrées
          </p>
        </div>
      </div>

      {/* Filters */}
      <div className="flex gap-4">
        <div className="relative flex-1 max-w-md">
          <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-400" />
          <input
            type="text"
            placeholder="Rechercher par article ou zone..."
            value={searchTerm}
            onChange={(e) => setSearchTerm(e.target.value)}
            className="w-full pl-10 pr-4 py-2 bg-slate-800 border border-slate-700 rounded-lg text-white placeholder-slate-400 focus:outline-none focus:ring-2 focus:ring-blue-500"
          />
        </div>

        <div className="flex gap-2">
          {(['all', 'passed', 'failed'] as const).map((status) => (
            <Button
              key={status}
              variant={filterStatus === status ? 'primary' : 'secondary'}
              size="sm"
              onClick={() => setFilterStatus(status)}
            >
              {status === 'all' && 'Tous'}
              {status === 'passed' && <><CheckCircle className="w-4 h-4" /> Conformes</>}
              {status === 'failed' && <><XCircle className="w-4 h-4" /> Défauts</>}
            </Button>
          ))}
        </div>
      </div>

      {/* History List */}
      <Card>
        <CardContent className="p-0">
          {filteredHistory.length === 0 ? (
            <div className="p-8 text-center">
              <Clock className="w-12 h-12 text-slate-600 mx-auto mb-4" />
              <p className="text-slate-400">
                {history.length === 0
                  ? 'Aucune inspection enregistrée. Activez le mode Live pour commencer.'
                  : 'Aucun résultat pour ces critères.'}
              </p>
            </div>
          ) : (
            <div className="divide-y divide-slate-700/50">
              {filteredHistory.slice(0, 100).map((event) => (
                <div
                  key={event.id}
                  className="flex items-center gap-4 p-4 hover:bg-slate-800/50 transition-colors cursor-pointer"
                  onClick={() => setSelectedEvent(event)}
                >
                  {/* Status Icon */}
                  <div className={`p-2 rounded-lg ${event.passed ? 'bg-green-500/20' : 'bg-red-500/20'}`}>
                    {event.passed ? (
                      <CheckCircle className="w-5 h-5 text-green-400" />
                    ) : (
                      <XCircle className="w-5 h-5 text-red-400" />
                    )}
                  </div>

                  {/* Info */}
                  <div className="flex-1 min-w-0">
                    <p className="font-medium text-white">{event.articleName}</p>
                    <p className="text-sm text-slate-400">
                      {event.zones.length} zones inspectées
                      {!event.passed && (
                        <span className="text-red-400 ml-2">
                          • {event.zones.filter((z) => !z.passed).map((z) => z.defectType).join(', ')}
                        </span>
                      )}
                    </p>
                  </div>

                  {/* Zones badges */}
                  <div className="hidden md:flex gap-1">
                    {event.zones.slice(0, 3).map((zone) => (
                      <Badge
                        key={zone.zoneId}
                        variant={zone.passed ? 'success' : 'danger'}
                        size="sm"
                      >
                        {zone.zoneName}
                      </Badge>
                    ))}
                    {event.zones.length > 3 && (
                      <Badge variant="default" size="sm">+{event.zones.length - 3}</Badge>
                    )}
                  </div>

                  {/* Time */}
                  <div className="text-right">
                    <p className="text-sm text-white">{formatTime(event.timestamp)}</p>
                    <p className="text-xs text-slate-500">{event.processingTimeMs.toFixed(0)}ms</p>
                  </div>

                  {/* Action */}
                  <Button variant="ghost" size="sm">
                    <Eye className="w-4 h-4" />
                  </Button>
                </div>
              ))}
            </div>
          )}
        </CardContent>
      </Card>

      {/* Detail Modal */}
      {selectedEvent && (
        <InspectionDetailModal
          event={selectedEvent}
          onClose={() => setSelectedEvent(null)}
        />
      )}
    </div>
  );
}

function InspectionDetailModal({ event, onClose }: { event: InspectionEvent; onClose: () => void }) {
  return (
    <Modal isOpen={true} onClose={onClose} title="Détail de l'inspection" size="lg">
      <div className="space-y-6">
        {/* Header */}
        <div className="flex items-center gap-4">
          <div className={`p-3 rounded-xl ${event.passed ? 'bg-green-500/20' : 'bg-red-500/20'}`}>
            {event.passed ? (
              <CheckCircle className="w-8 h-8 text-green-400" />
            ) : (
              <XCircle className="w-8 h-8 text-red-400" />
            )}
          </div>
          <div>
            <h3 className="text-xl font-bold text-white">{event.articleName}</h3>
            <p className="text-slate-400">
              {new Intl.DateTimeFormat('fr-FR', {
                dateStyle: 'long',
                timeStyle: 'medium',
              }).format(event.timestamp)}
            </p>
          </div>
          <Badge variant={event.passed ? 'success' : 'danger'} className="ml-auto">
            {event.passed ? 'CONFORME' : 'DÉFAUT'}
          </Badge>
        </div>

        {/* Zones */}
        <div className="space-y-3">
          <h4 className="text-sm font-medium text-slate-400 uppercase">Résultats par zone</h4>
          {event.zones.map((zone) => (
            <div
              key={zone.zoneId}
              className={`p-4 rounded-lg border ${
                zone.passed
                  ? 'bg-green-500/10 border-green-500/30'
                  : 'bg-red-500/10 border-red-500/30'
              }`}
            >
              <div className="flex items-center justify-between">
                <div>
                  <p className="font-medium text-white">{zone.zoneName}</p>
                  {zone.defectType && (
                    <p className="text-sm text-red-400">{zone.defectType}</p>
                  )}
                </div>
                <div className="text-right">
                  <Badge variant={zone.passed ? 'success' : 'danger'}>
                    {zone.passed ? 'OK' : 'NOK'}
                  </Badge>
                  <p className="text-xs text-slate-500 mt-1">
                    Confiance: {(zone.confidence * 100).toFixed(1)}%
                  </p>
                </div>
              </div>
            </div>
          ))}
        </div>

        {/* Stats */}
        <div className="flex gap-4 text-sm text-slate-400 border-t border-slate-700 pt-4">
          <span>Temps de traitement: {event.processingTimeMs.toFixed(1)}ms</span>
          <span>ID: {event.id.slice(0, 8)}...</span>
        </div>
      </div>
    </Modal>
  );
}

