import { useState } from 'react';
import { Plus, Search, Edit2, Trash2, Package } from 'lucide-react';
import { useAppStore } from '../store/appStore';
import { useNotificationStore } from '../store/notificationStore';
import { Button, Card, CardHeader, CardTitle, CardContent, Badge } from '../components/ui';
import { ArticleForm } from '../components/articles';
import type { Article } from '../types';

export function Articles() {
  const { articles, currentArticle, setCurrentArticle, deleteArticle } = useAppStore();
  const { addToast } = useNotificationStore();
  const [searchTerm, setSearchTerm] = useState('');
  const [showForm, setShowForm] = useState(false);
  const [editingArticle, setEditingArticle] = useState<Article | undefined>(undefined);

  const filteredArticles = articles.filter((article) =>
    article.name.toLowerCase().includes(searchTerm.toLowerCase())
  );

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Gestion des Articles</h1>
          <p className="text-slate-400 mt-1">
            Configurez les articles à inspecter avec leurs dimensions et tolérances
          </p>
        </div>
        <Button onClick={() => { setEditingArticle(undefined); setShowForm(true); }}>
          <Plus className="w-4 h-4" />
          Nouvel Article
        </Button>
      </div>

      {/* Search */}
      <div className="relative max-w-md">
        <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-400" />
        <input
          type="text"
          placeholder="Rechercher un article..."
          value={searchTerm}
          onChange={(e) => setSearchTerm(e.target.value)}
          className="w-full pl-10 pr-4 py-2 bg-slate-800 border border-slate-700 rounded-lg text-white placeholder-slate-400 focus:outline-none focus:ring-2 focus:ring-blue-500"
        />
      </div>

      {/* Articles Grid */}
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
        {filteredArticles.map((article) => (
          <ArticleCard
            key={article.id}
            article={article}
            isActive={currentArticle?.id === article.id}
            onSelect={() => setCurrentArticle(article)}
            onEdit={() => { setEditingArticle(article); setShowForm(true); }}
            onDelete={() => {
              deleteArticle(article.id);
              addToast('success', 'Article supprimé', `${article.name} a été supprimé`);
            }}
          />
        ))}

        {filteredArticles.length === 0 && (
          <div className="col-span-full text-center py-12">
            <Package className="w-12 h-12 text-slate-600 mx-auto mb-4" />
            <p className="text-slate-400">Aucun article trouvé</p>
          </div>
        )}
      </div>

      {/* Article Form Modal */}
      <ArticleForm
        isOpen={showForm}
        onClose={() => setShowForm(false)}
        article={editingArticle}
      />
    </div>
  );
}

interface ArticleCardProps {
  article: Article;
  isActive: boolean;
  onSelect: () => void;
  onEdit: () => void;
  onDelete: () => void;
}

function ArticleCard({ article, isActive, onSelect, onEdit, onDelete }: ArticleCardProps) {
  return (
    <Card
      className={`cursor-pointer transition-all hover:border-blue-500/50 ${
        isActive ? 'ring-2 ring-blue-500' : ''
      }`}
      onClick={onSelect}
    >
      <CardContent className="p-4">
        <div className="flex items-start justify-between mb-3">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 bg-blue-500/20 rounded-lg flex items-center justify-center">
              <Package className="w-5 h-5 text-blue-400" />
            </div>
            <div>
              <h3 className="font-medium text-white">{article.name}</h3>
              <p className="text-xs text-slate-400">{article.shape}</p>
            </div>
          </div>
          {isActive && <Badge variant="success" size="sm">Actif</Badge>}
        </div>

        <p className="text-sm text-slate-400 mb-3 line-clamp-2">
          {article.description}
        </p>

        <div className="flex items-center justify-between text-xs text-slate-500">
          <span>
            {article.dimensions.width}×{article.dimensions.height}
            {article.dimensions.depth && `×${article.dimensions.depth}`} mm
          </span>
          <div className="flex gap-1" onClick={(e) => e.stopPropagation()}>
            <button
              onClick={onEdit}
              className="p-1.5 hover:bg-slate-700 rounded transition-colors"
            >
              <Edit2 className="w-3.5 h-3.5" />
            </button>
            <button
              onClick={onDelete}
              className="p-1.5 hover:bg-red-500/20 text-red-400 rounded transition-colors"
            >
              <Trash2 className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
      </CardContent>
    </Card>
  );
}

