import { useState } from 'react';
import { Plus, Edit2, Trash2, Shield, User, Settings, Crown } from 'lucide-react';
import { useUserStore, type User as UserType, type UserRole } from '../store/userStore';
import { useNotificationStore } from '../store/notificationStore';
import { Button, Card, CardHeader, CardTitle, CardContent, Badge, Modal, Input, Select } from '../components/ui';
import { generateId } from '../lib/utils';

const roleLabels: Record<UserRole, { label: string; color: 'default' | 'success' | 'danger' | 'warning' }> = {
  operator: { label: 'Opérateur', color: 'default' },
  expert: { label: 'Expert', color: 'warning' },
  admin: { label: 'Administrateur', color: 'danger' },
};

const roleIcons: Record<UserRole, React.ReactNode> = {
  operator: <User className="w-4 h-4" />,
  expert: <Settings className="w-4 h-4" />,
  admin: <Crown className="w-4 h-4" />,
};

export function Users() {
  const { currentUser, users, login, addUser, updateUser, deleteUser, hasPermission } = useUserStore();
  const { addToast } = useNotificationStore();
  const [showForm, setShowForm] = useState(false);
  const [editingUser, setEditingUser] = useState<UserType | null>(null);

  const canManage = hasPermission('canManageUsers');

  const handleSwitchUser = (user: UserType) => {
    login(user);
    addToast('info', 'Utilisateur changé', `Connecté en tant que ${user.name}`);
  };

  const handleDelete = (user: UserType) => {
    if (user.id === currentUser?.id) {
      addToast('error', 'Action impossible', 'Vous ne pouvez pas supprimer votre propre compte');
      return;
    }
    deleteUser(user.id);
    addToast('success', 'Utilisateur supprimé', `${user.name} a été supprimé`);
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Gestion des Utilisateurs</h1>
          <p className="text-slate-400 mt-1">
            Gérez les utilisateurs et leurs permissions
          </p>
        </div>
        {canManage && (
          <Button onClick={() => { setEditingUser(null); setShowForm(true); }}>
            <Plus className="w-4 h-4" />
            Nouvel Utilisateur
          </Button>
        )}
      </div>

      {/* Current User Card */}
      <Card className="bg-blue-500/10 border-blue-500/30">
        <CardContent className="p-4">
          <div className="flex items-center gap-4">
            <div className="w-12 h-12 bg-blue-500/20 rounded-full flex items-center justify-center">
              <User className="w-6 h-6 text-blue-400" />
            </div>
            <div className="flex-1">
              <p className="font-medium text-white">{currentUser?.name}</p>
              <p className="text-sm text-slate-400">{currentUser?.email}</p>
            </div>
            <Badge variant={roleLabels[currentUser?.role || 'operator'].color}>
              {roleIcons[currentUser?.role || 'operator']}
              {roleLabels[currentUser?.role || 'operator'].label}
            </Badge>
          </div>
        </CardContent>
      </Card>

      {/* Users List */}
      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <Shield className="w-5 h-5" />
            Tous les Utilisateurs
          </CardTitle>
        </CardHeader>
        <CardContent className="p-0">
          <div className="divide-y divide-slate-700/50">
            {users.map((user) => (
              <div
                key={user.id}
                className={`flex items-center gap-4 p-4 hover:bg-slate-800/50 transition-colors ${
                  user.id === currentUser?.id ? 'bg-blue-500/5' : ''
                }`}
              >
                <div className="w-10 h-10 bg-slate-700 rounded-full flex items-center justify-center">
                  {roleIcons[user.role]}
                </div>
                <div className="flex-1 min-w-0">
                  <p className="font-medium text-white">
                    {user.name}
                    {user.id === currentUser?.id && (
                      <span className="text-xs text-blue-400 ml-2">(vous)</span>
                    )}
                  </p>
                  <p className="text-sm text-slate-400 truncate">{user.email}</p>
                </div>
                <Badge variant={roleLabels[user.role].color} size="sm">
                  {roleLabels[user.role].label}
                </Badge>
                <div className="flex gap-2">
                  {user.id !== currentUser?.id && (
                    <Button variant="ghost" size="sm" onClick={() => handleSwitchUser(user)}>
                      Connexion
                    </Button>
                  )}
                  {canManage && (
                    <>
                      <button
                        onClick={() => { setEditingUser(user); setShowForm(true); }}
                        className="p-2 hover:bg-slate-700 rounded-lg transition-colors"
                      >
                        <Edit2 className="w-4 h-4 text-slate-400" />
                      </button>
                      <button
                        onClick={() => handleDelete(user)}
                        className="p-2 hover:bg-red-500/20 rounded-lg transition-colors"
                        disabled={user.id === currentUser?.id}
                      >
                        <Trash2 className="w-4 h-4 text-red-400" />
                      </button>
                    </>
                  )}
                </div>
              </div>
            ))}
          </div>
        </CardContent>
      </Card>

      {/* User Form Modal */}
      {showForm && (
        <UserFormModal
          user={editingUser}
          onClose={() => setShowForm(false)}
          onSave={(data) => {
            if (editingUser) {
              updateUser(editingUser.id, data);
              addToast('success', 'Utilisateur modifié');
            } else {
              addUser({ ...data, id: generateId() } as UserType);
              addToast('success', 'Utilisateur créé');
            }
            setShowForm(false);
          }}
        />
      )}
    </div>
  );
}

function UserFormModal({ user, onClose, onSave }: {
  user: UserType | null;
  onClose: () => void;
  onSave: (data: Partial<UserType>) => void;
}) {
  const [formData, setFormData] = useState({
    name: user?.name || '',
    email: user?.email || '',
    role: user?.role || 'operator',
  });

  return (
    <Modal isOpen={true} onClose={onClose} title={user ? 'Modifier l\'utilisateur' : 'Nouvel Utilisateur'}>
      <form onSubmit={(e) => { e.preventDefault(); onSave(formData); }} className="space-y-4">
        <Input
          label="Nom"
          value={formData.name}
          onChange={(e) => setFormData((p) => ({ ...p, name: e.target.value }))}
          required
        />
        <Input
          label="Email"
          type="email"
          value={formData.email}
          onChange={(e) => setFormData((p) => ({ ...p, email: e.target.value }))}
          required
        />
        <Select
          label="Rôle"
          value={formData.role}
          onChange={(e) => setFormData((p) => ({ ...p, role: e.target.value as UserRole }))}
          options={[
            { value: 'operator', label: 'Opérateur' },
            { value: 'expert', label: 'Expert' },
            { value: 'admin', label: 'Administrateur' },
          ]}
        />
        <div className="flex justify-end gap-3 pt-4">
          <Button type="button" variant="secondary" onClick={onClose}>Annuler</Button>
          <Button type="submit">{user ? 'Enregistrer' : 'Créer'}</Button>
        </div>
      </form>
    </Modal>
  );
}

