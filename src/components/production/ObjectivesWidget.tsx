import { useState } from 'react';
import { Target, Plus, Trash2, TrendingUp, Award } from 'lucide-react';
import { useProductionStore } from '../../store/productionStore';
import type { ProductionObjective } from '../../store/productionStore';
import { Card, CardContent, CardHeader, CardTitle, Button, Modal, Input, Select } from '../ui';
import { cn } from '../../lib/utils';

const metricLabels: Record<string, string> = {
  quantity: 'Quantité produite',
  quality: 'Taux de qualité (%)',
  oee: 'OEE (%)',
  cadence: 'Cadence (art/min)',
};

const typeLabels: Record<string, string> = {
  daily: 'Journalier',
  weekly: 'Hebdomadaire',
  monthly: 'Mensuel',
  batch: 'Par lot',
};

export function ObjectivesWidget() {
  const { objectives, addObjective, deleteObjective } = useProductionStore();
  const [showAddModal, setShowAddModal] = useState(false);
  const [newObjective, setNewObjective] = useState({
    name: '',
    type: 'daily' as const,
    metric: 'quantity' as const,
    target: '',
    unit: '',
  });

  const handleAdd = () => {
    if (!newObjective.name || !newObjective.target) return;
    
    addObjective({
      name: newObjective.name,
      type: newObjective.type,
      metric: newObjective.metric,
      target: parseFloat(newObjective.target),
      unit: newObjective.unit || (newObjective.metric === 'quantity' ? 'unités' : '%'),
    });
    
    setShowAddModal(false);
    setNewObjective({ name: '', type: 'daily', metric: 'quantity', target: '', unit: '' });
  };

  const getProgress = (obj: ProductionObjective) => {
    return Math.min(100, (obj.current / obj.target) * 100);
  };

  const getProgressColor = (progress: number) => {
    if (progress >= 100) return 'bg-green-500';
    if (progress >= 75) return 'bg-blue-500';
    if (progress >= 50) return 'bg-amber-500';
    return 'bg-red-500';
  };

  return (
    <>
      <Card>
        <CardHeader className="pb-2">
          <CardTitle className="flex items-center justify-between">
            <span className="flex items-center gap-2">
              <Target className="w-5 h-5 text-amber-400" />
              Objectifs
            </span>
            <Button size="sm" variant="secondary" onClick={() => setShowAddModal(true)}>
              <Plus className="w-4 h-4" />
            </Button>
          </CardTitle>
        </CardHeader>
        <CardContent>
          {objectives.length === 0 ? (
            <div className="text-center py-4 text-slate-400">
              <Target className="w-10 h-10 mx-auto mb-2 opacity-50" />
              <p className="text-sm">Aucun objectif défini</p>
            </div>
          ) : (
            <div className="space-y-3">
              {objectives.map((obj) => {
                const progress = getProgress(obj);
                return (
                  <div key={obj.id} className="bg-slate-700/50 rounded-lg p-3">
                    <div className="flex items-start justify-between mb-2">
                      <div>
                        <p className="text-sm font-medium text-white flex items-center gap-2">
                          {obj.name}
                          {progress >= 100 && <Award className="w-4 h-4 text-amber-400" />}
                        </p>
                        <p className="text-xs text-slate-400">
                          {typeLabels[obj.type]} • {metricLabels[obj.metric]}
                        </p>
                      </div>
                      <button
                        onClick={() => deleteObjective(obj.id)}
                        className="text-slate-400 hover:text-red-400 transition-colors"
                      >
                        <Trash2 className="w-4 h-4" />
                      </button>
                    </div>
                    <div className="flex items-center gap-2">
                      <div className="flex-1 h-2 bg-slate-600 rounded-full overflow-hidden">
                        <div
                          className={cn("h-full transition-all", getProgressColor(progress))}
                          style={{ width: `${progress}%` }}
                        />
                      </div>
                      <span className="text-xs text-white min-w-[60px] text-right">
                        {obj.current}/{obj.target} {obj.unit}
                      </span>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </CardContent>
      </Card>

      <Modal
        isOpen={showAddModal}
        onClose={() => setShowAddModal(false)}
        title="Nouvel Objectif"
        size="sm"
      >
        <div className="space-y-4">
          <Input
            label="Nom de l'objectif"
            value={newObjective.name}
            onChange={(e) => setNewObjective({ ...newObjective, name: e.target.value })}
            placeholder="Production journalière"
          />
          <Select
            label="Type"
            value={newObjective.type}
            onChange={(e) => setNewObjective({ ...newObjective, type: e.target.value as any })}
            options={Object.entries(typeLabels).map(([value, label]) => ({ value, label }))}
          />
          <Select
            label="Métrique"
            value={newObjective.metric}
            onChange={(e) => setNewObjective({ ...newObjective, metric: e.target.value as any })}
            options={Object.entries(metricLabels).map(([value, label]) => ({ value, label }))}
          />
          <Input
            label="Objectif cible"
            type="number"
            value={newObjective.target}
            onChange={(e) => setNewObjective({ ...newObjective, target: e.target.value })}
            placeholder="1000"
          />
          <div className="flex gap-2">
            <Button variant="secondary" className="flex-1" onClick={() => setShowAddModal(false)}>
              Annuler
            </Button>
            <Button className="flex-1" onClick={handleAdd}>
              Ajouter
            </Button>
          </div>
        </div>
      </Modal>
    </>
  );
}

