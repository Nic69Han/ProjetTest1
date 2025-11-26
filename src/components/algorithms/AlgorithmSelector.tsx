import { useState, useMemo } from 'react';
import * as Icons from 'lucide-react';
import { ALGORITHM_CATALOG, ALGORITHM_CATEGORIES, type AlgorithmCategory, type AlgorithmType } from '../../types/algorithms';
import { Modal } from '../ui/Modal';

interface AlgorithmSelectorProps {
  isOpen: boolean;
  onClose: () => void;
  onSelect: (algorithmType: AlgorithmType) => void;
}

export function AlgorithmSelector({ isOpen, onClose, onSelect }: AlgorithmSelectorProps) {
  const [selectedCategory, setSelectedCategory] = useState<AlgorithmCategory | 'all'>('all');
  const [searchQuery, setSearchQuery] = useState('');

  const categories = Object.entries(ALGORITHM_CATEGORIES) as [AlgorithmCategory, typeof ALGORITHM_CATEGORIES[AlgorithmCategory]][];

  const filteredAlgorithms = useMemo(() => {
    return ALGORITHM_CATALOG.filter((algo) => {
      const matchesCategory = selectedCategory === 'all' || algo.category === selectedCategory;
      const matchesSearch = searchQuery === '' || 
        algo.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
        algo.description.toLowerCase().includes(searchQuery.toLowerCase());
      return matchesCategory && matchesSearch;
    });
  }, [selectedCategory, searchQuery]);

  const getIcon = (iconName: string) => {
    const IconComponent = (Icons as Record<string, React.ComponentType<{ className?: string }>>)[iconName];
    return IconComponent ? <IconComponent className="w-5 h-5" /> : <Icons.Box className="w-5 h-5" />;
  };

  const handleSelect = (type: AlgorithmType) => {
    onSelect(type);
    onClose();
    setSearchQuery('');
    setSelectedCategory('all');
  };

  return (
    <Modal isOpen={isOpen} onClose={onClose} title="Ajouter un algorithme" size="lg">
      <div className="flex flex-col h-[70vh]">
        {/* Search */}
        <div className="mb-4">
          <div className="relative">
            <Icons.Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-400" />
            <input
              type="text"
              placeholder="Rechercher un algorithme..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full pl-10 pr-4 py-2 bg-slate-700 border border-slate-600 rounded-lg text-white placeholder-slate-400 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>
        </div>

        <div className="flex flex-1 gap-4 overflow-hidden">
          {/* Categories sidebar */}
          <div className="w-48 flex-shrink-0 overflow-y-auto">
            <button
              onClick={() => setSelectedCategory('all')}
              className={`w-full flex items-center gap-2 px-3 py-2 rounded-lg text-left text-sm transition-colors ${
                selectedCategory === 'all' ? 'bg-blue-600 text-white' : 'text-slate-300 hover:bg-slate-700'
              }`}
            >
              <Icons.LayoutGrid className="w-4 h-4" />
              <span>Tous</span>
              <span className="ml-auto text-xs opacity-60">{ALGORITHM_CATALOG.length}</span>
            </button>
            
            {categories.map(([key, cat]) => {
              const count = ALGORITHM_CATALOG.filter((a) => a.category === key).length;
              return (
                <button
                  key={key}
                  onClick={() => setSelectedCategory(key)}
                  className={`w-full flex items-center gap-2 px-3 py-2 rounded-lg text-left text-sm transition-colors ${
                    selectedCategory === key ? 'bg-blue-600 text-white' : 'text-slate-300 hover:bg-slate-700'
                  }`}
                >
                  {getIcon(cat.icon)}
                  <span className="truncate">{cat.name}</span>
                  <span className="ml-auto text-xs opacity-60">{count}</span>
                </button>
              );
            })}
          </div>

          {/* Algorithms grid */}
          <div className="flex-1 overflow-y-auto">
            <div className="grid grid-cols-2 gap-2">
              {filteredAlgorithms.map((algo) => (
                <button
                  key={algo.type}
                  onClick={() => handleSelect(algo.type)}
                  className="flex items-start gap-3 p-3 bg-slate-700/50 hover:bg-slate-700 rounded-lg text-left transition-colors group"
                >
                  <div className="p-2 bg-slate-600 rounded-lg group-hover:bg-blue-600 transition-colors">
                    {getIcon(algo.icon)}
                  </div>
                  <div className="flex-1 min-w-0">
                    <div className="font-medium text-white text-sm">{algo.name}</div>
                    <div className="text-xs text-slate-400 line-clamp-2">{algo.description}</div>
                    <div className="mt-1">
                      <span className="text-xs px-1.5 py-0.5 bg-slate-600 rounded text-slate-300">
                        {ALGORITHM_CATEGORIES[algo.category].name}
                      </span>
                    </div>
                  </div>
                </button>
              ))}
            </div>
            
            {filteredAlgorithms.length === 0 && (
              <div className="flex flex-col items-center justify-center py-12 text-slate-400">
                <Icons.SearchX className="w-12 h-12 mb-4 opacity-50" />
                <p>Aucun algorithme trouvé</p>
                <p className="text-sm">Essayez un autre terme de recherche</p>
              </div>
            )}
          </div>
        </div>
      </div>
    </Modal>
  );
}

