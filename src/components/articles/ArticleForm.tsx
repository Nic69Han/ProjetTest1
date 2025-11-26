import { useState } from 'react';
import { Upload, X } from 'lucide-react';
import { Button, Input, Select, Textarea, Modal } from '../ui';
import { useAppStore } from '../../store/appStore';
import { useNotificationStore } from '../../store/notificationStore';
import type { Article } from '../../types';

interface ArticleFormProps {
  isOpen: boolean;
  onClose: () => void;
  article?: Article;
}

const shapeOptions = [
  { value: 'rectangle', label: 'Rectangle / Carré' },
  { value: 'circle', label: 'Cercle / Cylindre' },
  { value: 'polygon', label: 'Polygone' },
  { value: 'custom', label: 'Forme personnalisée' },
];

export function ArticleForm({ isOpen, onClose, article }: ArticleFormProps) {
  const { addArticle, updateArticle } = useAppStore();
  const { addToast } = useNotificationStore();
  const isEditing = !!article;

  const [formData, setFormData] = useState({
    name: article?.name || '',
    description: article?.description || '',
    shape: article?.shape || 'rectangle',
    width: article?.dimensions.width?.toString() || '',
    height: article?.dimensions.height?.toString() || '',
    depth: article?.dimensions.depth?.toString() || '',
    toleranceWidth: article?.tolerances?.width?.toString() || '2',
    toleranceHeight: article?.tolerances?.height?.toString() || '2',
    toleranceDepth: article?.tolerances?.depth?.toString() || '2',
    referenceImage: article?.referenceImage || '',
  });

  const [errors, setErrors] = useState<Record<string, string>>({});

  const validate = () => {
    const newErrors: Record<string, string> = {};
    
    if (!formData.name.trim()) {
      newErrors.name = 'Le nom est requis';
    }
    if (!formData.width || parseFloat(formData.width) <= 0) {
      newErrors.width = 'Largeur invalide';
    }
    if (!formData.height || parseFloat(formData.height) <= 0) {
      newErrors.height = 'Hauteur invalide';
    }
    
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    
    if (!validate()) return;

    const articleData = {
      name: formData.name,
      description: formData.description,
      shape: formData.shape as Article['shape'],
      dimensions: {
        width: parseFloat(formData.width),
        height: parseFloat(formData.height),
        depth: formData.depth ? parseFloat(formData.depth) : undefined,
      },
      tolerances: {
        width: parseFloat(formData.toleranceWidth) || 0,
        height: parseFloat(formData.toleranceHeight) || 0,
        depth: parseFloat(formData.toleranceDepth) || 0,
      },
      referenceImage: formData.referenceImage || undefined,
    };

    if (isEditing && article) {
      updateArticle(article.id, articleData);
      addToast('success', 'Article modifié', `${formData.name} a été mis à jour`);
    } else {
      addArticle(articleData);
      addToast('success', 'Article créé', `${formData.name} a été ajouté`);
    }

    onClose();
  };

  const handleImageUpload = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file) {
      const reader = new FileReader();
      reader.onloadend = () => {
        setFormData((prev) => ({ ...prev, referenceImage: reader.result as string }));
      };
      reader.readAsDataURL(file);
    }
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={isEditing ? 'Modifier l\'article' : 'Nouvel Article'}
      size="lg"
    >
      <form onSubmit={handleSubmit} className="space-y-6">
        {/* Informations de base */}
        <div className="space-y-4">
          <h3 className="text-sm font-medium text-slate-400 uppercase tracking-wide">
            Informations générales
          </h3>
          <div className="grid grid-cols-2 gap-4">
            <Input
              label="Nom de l'article"
              value={formData.name}
              onChange={(e) => setFormData((prev) => ({ ...prev, name: e.target.value }))}
              placeholder="Ex: Bouteille PET 500ml"
              error={errors.name}
              required
            />
            <Select
              label="Forme"
              value={formData.shape}
              onChange={(e) => setFormData((prev) => ({ ...prev, shape: e.target.value }))}
              options={shapeOptions}
            />
          </div>
          <Textarea
            label="Description"
            value={formData.description}
            onChange={(e) => setFormData((prev) => ({ ...prev, description: e.target.value }))}
            placeholder="Description de l'article..."
            rows={2}
          />
        </div>

        {/* Dimensions */}
        <div className="space-y-4">
          <h3 className="text-sm font-medium text-slate-400 uppercase tracking-wide">
            Dimensions (mm)
          </h3>
          <div className="grid grid-cols-3 gap-4">
            <Input
              label="Largeur"
              type="number"
              value={formData.width}
              onChange={(e) => setFormData((prev) => ({ ...prev, width: e.target.value }))}
              placeholder="65"
              error={errors.width}
              required
            />
            <Input
              label="Hauteur"
              type="number"
              value={formData.height}
              onChange={(e) => setFormData((prev) => ({ ...prev, height: e.target.value }))}
              placeholder="200"
              error={errors.height}
              required
            />
            <Input
              label="Profondeur"
              type="number"
              value={formData.depth}
              onChange={(e) => setFormData((prev) => ({ ...prev, depth: e.target.value }))}
              placeholder="65"
              hint="Optionnel"
            />
          </div>
        </div>

        {/* Tolérances */}
        <div className="space-y-4">
          <h3 className="text-sm font-medium text-slate-400 uppercase tracking-wide">
            Tolérances (± mm)
          </h3>
          <div className="grid grid-cols-3 gap-4">
            <Input
              label="Tolérance largeur"
              type="number"
              step="0.1"
              value={formData.toleranceWidth}
              onChange={(e) => setFormData((prev) => ({ ...prev, toleranceWidth: e.target.value }))}
              placeholder="2"
            />
            <Input
              label="Tolérance hauteur"
              type="number"
              step="0.1"
              value={formData.toleranceHeight}
              onChange={(e) => setFormData((prev) => ({ ...prev, toleranceHeight: e.target.value }))}
              placeholder="2"
            />
            <Input
              label="Tolérance profondeur"
              type="number"
              step="0.1"
              value={formData.toleranceDepth}
              onChange={(e) => setFormData((prev) => ({ ...prev, toleranceDepth: e.target.value }))}
              placeholder="2"
            />
          </div>
        </div>

        {/* Image de référence */}
        <div className="space-y-4">
          <h3 className="text-sm font-medium text-slate-400 uppercase tracking-wide">
            Image de référence
          </h3>

          {formData.referenceImage ? (
            <div className="relative w-full h-48 bg-slate-900 rounded-lg overflow-hidden">
              <img
                src={formData.referenceImage}
                alt="Référence"
                className="w-full h-full object-contain"
              />
              <button
                type="button"
                onClick={() => setFormData((prev) => ({ ...prev, referenceImage: '' }))}
                className="absolute top-2 right-2 p-1.5 bg-red-500/80 hover:bg-red-500 rounded-lg transition-colors"
              >
                <X className="w-4 h-4 text-white" />
              </button>
            </div>
          ) : (
            <label className="flex flex-col items-center justify-center w-full h-32 bg-slate-900 border-2 border-dashed border-slate-700 rounded-lg cursor-pointer hover:border-blue-500 transition-colors">
              <Upload className="w-8 h-8 text-slate-500 mb-2" />
              <span className="text-sm text-slate-400">Cliquez pour uploader une image</span>
              <span className="text-xs text-slate-500 mt-1">PNG, JPG jusqu'à 5MB</span>
              <input
                type="file"
                accept="image/*"
                onChange={handleImageUpload}
                className="hidden"
              />
            </label>
          )}
        </div>

        {/* Actions */}
        <div className="flex justify-end gap-3 pt-4 border-t border-slate-700">
          <Button type="button" variant="secondary" onClick={onClose}>
            Annuler
          </Button>
          <Button type="submit">
            {isEditing ? 'Enregistrer' : 'Créer l\'article'}
          </Button>
        </div>
      </form>
    </Modal>
  );
}

