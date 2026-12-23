import type { CreatedUser, DirectoryUser } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useApi } from '../api';
import { AccessForm, NewUserForm } from './UserForm';

const ALL = { limit: 500 };

/** Mot de passe temporaire, montré une seule fois : il n'est plus lisible une fois le panneau fermé. */
function TemporaryPassword({ created, onClose }: { created: CreatedUser; onClose: () => void }) {
  const { t } = useTranslation();
  const [copied, setCopied] = useState(false);
  const title = t('admin.users.passwordOf', { username: created.user.username });
  return (
    <section aria-label={title} className="admin-note admin-password">
      <h2>{title}</h2>
      <p>{t('admin.users.passwordOnce')}</p>
      <p>
        <code className="admin-secret">{created.temporaryPassword}</code>{' '}
        <Button
          variant="secondary"
          onClick={async () => {
            await navigator.clipboard?.writeText(created.temporaryPassword);
            setCopied(true);
          }}
        >
          {t('admin.users.copy')}
        </Button>
        {copied ? <span role="status"> {t('admin.users.copied')}</span> : null}
      </p>
      <Button onClick={onClose}>{t('admin.users.passwordSent')}</Button>
    </section>
  );
}

/** Utilisateurs du locataire : identité (Keycloak), organisation, rôles et état (§3.4). */
export function UsersPage() {
  const { t } = useTranslation();
  const api = useApi();
  const users = useQuery({ queryKey: ['users'], queryFn: () => api.listUsers(ALL) });
  const organizations = useQuery({ queryKey: ['organizations'], queryFn: () => api.listOrganizations(ALL) });
  const me = useQuery({ queryKey: ['me'], queryFn: () => api.getMe() });
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState<CreatedUser | null>(null);
  const [editing, setEditing] = useState<DirectoryUser | null>(null);

  if (users.isPending || organizations.isPending) {
    return <p role="status">{t('admin.loading')}</p>;
  }
  if (users.isError || organizations.isError) {
    return <p role="alert">{users.error?.message ?? t('admin.loadFailed')}</p>;
  }
  const names = new Map(organizations.data.items.map((organization) => [organization.code, organization.name]));

  return (
    <section>
      <PageHeader
        title={t('admin.users.title')}
        subtitle={t('admin.users.subtitle')}
        actions={
          creating || editing ? null : (
            <Button
              onClick={() => {
                setCreated(null);
                setCreating(true);
              }}
            >
              {t('admin.users.new')}
            </Button>
          )
        }
      />
      {created ? <TemporaryPassword created={created} onClose={() => setCreated(null)} /> : null}
      {creating ? (
        <NewUserForm
          organizations={organizations.data.items}
          onCreated={(result) => {
            setCreating(false);
            setCreated(result);
          }}
          onCancel={() => setCreating(false)}
        />
      ) : null}
      {editing ? (
        <AccessForm
          key={editing.username}
          user={editing}
          organizations={organizations.data.items}
          self={editing.username === me.data?.username}
          onDone={() => setEditing(null)}
        />
      ) : null}
      <table className="admin-table">
        <caption className="admin-visually-hidden">{t('admin.users.title')}</caption>
        <thead>
          <tr>
            <th scope="col">{t('admin.users.username')}</th>
            <th scope="col">{t('admin.users.name')}</th>
            <th scope="col">{t('admin.users.email')}</th>
            <th scope="col">{t('admin.users.organization')}</th>
            <th scope="col">{t('admin.users.roles')}</th>
            <th scope="col">{t('admin.users.status')}</th>
            <th scope="col">
              <span className="admin-visually-hidden">{t('admin.users.actions')}</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {users.data.items.map((user) => (
            <tr key={user.username}>
              <th scope="row">
                <code>{user.username}</code>
              </th>
              <td>{[user.firstName, user.lastName].filter(Boolean).join(' ')}</td>
              <td>{user.email}</td>
              <td>{user.organization ? (names.get(user.organization) ?? user.organization) : t('admin.users.unattached')}</td>
              <td>{user.roles.map((role) => t(`admin.roles.${role}`)).join(', ')}</td>
              <td>
                <StatusBadge tone={user.enabled ? 'success' : 'neutral'}>
                  {user.enabled ? t('admin.users.active') : t('admin.users.disabled')}
                </StatusBadge>
              </td>
              <td>
                <button
                  type="button"
                  className="admin-link-button"
                  aria-label={t('admin.users.editAccess', { username: user.username })}
                  onClick={() => {
                    setCreating(false);
                    setEditing(user);
                  }}
                >
                  {t('admin.users.editAccessShort')}
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
