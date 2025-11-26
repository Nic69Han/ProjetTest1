import { useState } from 'react';
import { Play, Pause, CheckCircle, Package, Target, AlertTriangle } from 'lucide-react';
import { useProductionStore } from '../../store/productionStore';
import type { Batch } from '../../store/productionStore';
import { useAppStore } from '../../store/appStore';
import { useNotificationStore } from '../../store/notificationStore';
import { Card, CardContent, CardHeader, CardTitle, Button, Badge, Modal, Input } from '../ui';
import { cn } from '../../lib/utils';

export function BatchWidget() {
  const { currentBatch, batches, startBatch, completeBatch, updateBatch } = useProductionStore();
  const { currentArticle } = useAppStore();
  const { addToast } = useNotificationStore();
  const [showNewBatch, setShowNewBatch] = useState(false);
  const [batchNumber, setBatchNumber] = useState('');
  const [targetQuantity, setTargetQuantity] = useState('1000');

  const handleStartBatch = () => {
    if (!currentArticle) {
      addToast('error', 'Erreur', 'Veuillez sélectionner un article');
      return;
    }
    if (!batchNumber.trim()) {
      addToast('error', 'Erreur', 'Veuillez saisir un numéro de lot');
      return;
    }

    startBatch({
      number: batchNumber,
      articleId: currentArticle.id,
      articleName: currentArticle.name,
      targetQuantity: parseInt(targetQuantity) || 1000,
    });
    
    addToast('success', 'Lot démarré', `Lot ${batchNumber} démarré`);
    setShowNewBatch(false);
    setBatchNumber('');
  };

  const handleCompleteBatch = () => {
    if (currentBatch) {
      completeBatch(currentBatch.id);
      addToast('success', 'Lot terminé', `Lot ${currentBatch.number} clôturé`);
    }
  };

  const progress = currentBatch 
    ? Math.min(100, (currentBatch.producedQuantity / currentBatch.targetQuantity) * 100)
    : 0;

  const qualityRate = currentBatch && currentBatch.producedQuantity > 0
    ? (currentBatch.passedQuantity / currentBatch.producedQuantity) * 100
    : 100;

  return (
    <>
      <Card>
        <CardHeader className="pb-2">
          <CardTitle className="flex items-center justify-between">
            <span className="flex items-center gap-2">
              <Package className="w-5 h-5 text-blue-400" />
              Lot en cours
            </span>
            {!currentBatch && (
              <Button size="sm" onClick={() => setShowNewBatch(true)}>
                <Play className="w-4 h-4" />
                Nouveau lot
              </Button>
            )}
          </CardTitle>
        </CardHeader>
        <CardContent>
          {currentBatch ? (
            <div className="space-y-4">
              {/* Batch Info */}
              <div className="flex items-center justify-between">
                <div>
                  <p className="text-xl font-bold text-white">{currentBatch.number}</p>
                  <p className="text-sm text-slate-400">{currentBatch.articleName}</p>
                </div>
                <Badge variant="success">En cours</Badge>
              </div>

              {/* Progress */}
              <div>
                <div className="flex items-center justify-between text-sm mb-1">
                  <span className="text-slate-400">Progression</span>
                  <span className="text-white font-medium">
                    {currentBatch.producedQuantity} / {currentBatch.targetQuantity}
                  </span>
                </div>
                <div className="h-3 bg-slate-700 rounded-full overflow-hidden">
                  <div
                    className={cn(
                      "h-full transition-all duration-300",
                      progress >= 100 ? 'bg-green-500' : 'bg-blue-500'
                    )}
                    style={{ width: `${progress}%` }}
                  />
                </div>
                <p className="text-xs text-slate-400 mt-1 text-right">{progress.toFixed(1)}%</p>
              </div>

              {/* Stats */}
              <div className="grid grid-cols-3 gap-3">
                <div className="bg-slate-700/50 rounded-lg p-2 text-center">
                  <p className="text-lg font-bold text-green-400">{currentBatch.passedQuantity}</p>
                  <p className="text-xs text-slate-400">Conformes</p>
                </div>
                <div className="bg-slate-700/50 rounded-lg p-2 text-center">
                  <p className="text-lg font-bold text-red-400">{currentBatch.failedQuantity}</p>
                  <p className="text-xs text-slate-400">Défauts</p>
                </div>
                <div className="bg-slate-700/50 rounded-lg p-2 text-center">
                  <p className={cn(
                    "text-lg font-bold",
                    qualityRate >= 95 ? 'text-green-400' : qualityRate >= 90 ? 'text-amber-400' : 'text-red-400'
                  )}>
                    {qualityRate.toFixed(1)}%
                  </p>
                  <p className="text-xs text-slate-400">Qualité</p>
                </div>
              </div>

              {/* Actions */}
              <div className="flex gap-2">
                <Button
                  variant="success"
                  className="flex-1"
                  onClick={handleCompleteBatch}
                  disabled={currentBatch.producedQuantity < currentBatch.targetQuantity}
                >
                  <CheckCircle className="w-4 h-4" />
                  Clôturer le lot
                </Button>
              </div>
              
              {progress >= 100 && (
                <div className="flex items-center gap-2 text-green-400 text-sm">
                  <CheckCircle className="w-4 h-4" />
                  Objectif atteint !
                </div>
              )}
            </div>
          ) : (
            <div className="text-center py-6 text-slate-400">
              <Package className="w-12 h-12 mx-auto mb-2 opacity-50" />
              <p>Aucun lot en cours</p>
              <p className="text-sm">Démarrez un nouveau lot pour commencer</p>
            </div>
          )}
        </CardContent>
      </Card>

      {/* New Batch Modal */}
      <Modal
        isOpen={showNewBatch}
        onClose={() => setShowNewBatch(false)}
        title="Nouveau Lot"
        size="sm"
      >
        <div className="space-y-4">
          <Input
            label="Numéro de lot"
            value={batchNumber}
            onChange={(e) => setBatchNumber(e.target.value)}
            placeholder="LOT-2024-001"
          />
          <Input
            label="Objectif de production"
            type="number"
            value={targetQuantity}
            onChange={(e) => setTargetQuantity(e.target.value)}
            placeholder="1000"
          />
          <div className="bg-slate-700/50 rounded-lg p-3">
            <p className="text-sm text-slate-400">Article sélectionné</p>
            <p className="text-white font-medium">
              {currentArticle?.name || 'Aucun article sélectionné'}
            </p>
          </div>
          <div className="flex gap-2">
            <Button variant="secondary" className="flex-1" onClick={() => setShowNewBatch(false)}>
              Annuler
            </Button>
            <Button className="flex-1" onClick={handleStartBatch}>
              Démarrer le lot
            </Button>
          </div>
        </div>
      </Modal>
    </>
  );
}

