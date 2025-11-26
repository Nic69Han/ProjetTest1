import { useState } from 'react';
import { BookOpen, Save, Upload, Trash2, Clock, User } from 'lucide-react';
import { useProductionStore } from '../../store/productionStore';
import type { Recipe } from '../../store/productionStore';
import { useAppStore } from '../../store/appStore';
import { useUserStore } from '../../store/userStore';
import { useNotificationStore } from '../../store/notificationStore';
import { Card, CardContent, CardHeader, CardTitle, Button, Modal, Input, Badge } from '../ui';

export function RecipeManager() {
  const { recipes, saveRecipe, loadRecipe, deleteRecipe } = useProductionStore();
  const { currentArticle, productionConfig, applyConfig } = useAppStore();
  const { currentUser } = useUserStore();
  const { addToast } = useNotificationStore();
  
  const [showSaveModal, setShowSaveModal] = useState(false);
  const [showLoadModal, setShowLoadModal] = useState(false);
  const [recipeName, setRecipeName] = useState('');
  const [recipeDescription, setRecipeDescription] = useState('');

  const handleSave = () => {
    if (!recipeName.trim() || !currentArticle || !productionConfig) {
      addToast('error', 'Erreur', 'Veuillez remplir tous les champs');
      return;
    }

    saveRecipe({
      name: recipeName,
      description: recipeDescription,
      articleId: currentArticle.id,
      createdBy: currentUser?.name || 'Unknown',
      config: {
        zones: productionConfig.zones,
        algorithms: productionConfig.algorithms,
        thresholds: productionConfig.thresholds,
      },
    });

    addToast('success', 'Recette sauvegardée', `La recette "${recipeName}" a été enregistrée`);
    setShowSaveModal(false);
    setRecipeName('');
    setRecipeDescription('');
  };

  const handleLoad = (recipe: Recipe) => {
    applyConfig({
      zones: recipe.config.zones as any,
      algorithms: recipe.config.algorithms as any,
      thresholds: recipe.config.thresholds as any,
    });
    addToast('success', 'Recette chargée', `La recette "${recipe.name}" a été appliquée`);
    setShowLoadModal(false);
  };

  const handleDelete = (id: string, name: string) => {
    deleteRecipe(id);
    addToast('info', 'Recette supprimée', `La recette "${name}" a été supprimée`);
  };

  const formatDate = (date: Date) => {
    return new Date(date).toLocaleDateString('fr-FR', {
      day: '2-digit',
      month: 'short',
      year: 'numeric',
    });
  };

  return (
    <>
      <Card>
        <CardHeader className="pb-2">
          <CardTitle className="flex items-center justify-between">
            <span className="flex items-center gap-2">
              <BookOpen className="w-5 h-5 text-green-400" />
              Recettes
            </span>
            <div className="flex gap-2">
              <Button size="sm" variant="secondary" onClick={() => setShowLoadModal(true)}>
                <Upload className="w-4 h-4" />
                Charger
              </Button>
              <Button size="sm" onClick={() => setShowSaveModal(true)}>
                <Save className="w-4 h-4" />
                Sauver
              </Button>
            </div>
          </CardTitle>
        </CardHeader>
        <CardContent>
          <p className="text-sm text-slate-400 mb-3">
            {recipes.length} recette{recipes.length > 1 ? 's' : ''} disponible{recipes.length > 1 ? 's' : ''}
          </p>
          
          {recipes.length > 0 && (
            <div className="space-y-2 max-h-40 overflow-y-auto">
              {recipes.slice(0, 5).map((recipe) => (
                <div
                  key={recipe.id}
                  className="flex items-center justify-between bg-slate-700/50 rounded-lg p-2 text-sm"
                >
                  <div>
                    <p className="text-white font-medium">{recipe.name}</p>
                    <p className="text-xs text-slate-400">{formatDate(recipe.createdAt)}</p>
                  </div>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => handleLoad(recipe)}
                  >
                    Charger
                  </Button>
                </div>
              ))}
            </div>
          )}
        </CardContent>
      </Card>

      {/* Save Modal */}
      <Modal
        isOpen={showSaveModal}
        onClose={() => setShowSaveModal(false)}
        title="Sauvegarder la Recette"
        size="sm"
      >
        <div className="space-y-4">
          <Input
            label="Nom de la recette"
            value={recipeName}
            onChange={(e) => setRecipeName(e.target.value)}
            placeholder="Configuration standard"
          />
          <Input
            label="Description (optionnel)"
            value={recipeDescription}
            onChange={(e) => setRecipeDescription(e.target.value)}
            placeholder="Description de la configuration..."
          />
          <div className="bg-slate-700/50 rounded-lg p-3 text-sm">
            <p className="text-slate-400">Article: <span className="text-white">{currentArticle?.name}</span></p>
            <p className="text-slate-400">Zones: <span className="text-white">{productionConfig?.zones?.length || 0}</span></p>
          </div>
          <div className="flex gap-2">
            <Button variant="secondary" className="flex-1" onClick={() => setShowSaveModal(false)}>
              Annuler
            </Button>
            <Button className="flex-1" onClick={handleSave}>
              <Save className="w-4 h-4" />
              Sauvegarder
            </Button>
          </div>
        </div>
      </Modal>

      {/* Load Modal */}
      <Modal
        isOpen={showLoadModal}
        onClose={() => setShowLoadModal(false)}
        title="Charger une Recette"
      >
        <div className="space-y-3 max-h-96 overflow-y-auto">
          {recipes.length === 0 ? (
            <p className="text-center text-slate-400 py-8">Aucune recette disponible</p>
          ) : (
            recipes.map((recipe) => (
              <div
                key={recipe.id}
                className="bg-slate-700/50 rounded-lg p-4 hover:bg-slate-700 transition-colors"
              >
                <div className="flex items-start justify-between">
                  <div className="flex-1">
                    <h4 className="text-white font-medium">{recipe.name}</h4>
                    {recipe.description && (
                      <p className="text-sm text-slate-400 mt-1">{recipe.description}</p>
                    )}
                    <div className="flex items-center gap-4 mt-2 text-xs text-slate-500">
                      <span className="flex items-center gap-1">
                        <Clock className="w-3 h-3" />
                        {formatDate(recipe.createdAt)}
                      </span>
                      <span className="flex items-center gap-1">
                        <User className="w-3 h-3" />
                        {recipe.createdBy}
                      </span>
                    </div>
                  </div>
                  <div className="flex gap-2">
                    <Button size="sm" onClick={() => handleLoad(recipe)}>
                      Charger
                    </Button>
                    <Button
                      size="sm"
                      variant="danger"
                      onClick={() => handleDelete(recipe.id, recipe.name)}
                    >
                      <Trash2 className="w-4 h-4" />
                    </Button>
                  </div>
                </div>
              </div>
            ))
          )}
        </div>
      </Modal>
    </>
  );
}

