import type { Organization } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useApi } from '../api';
import { OrganizationForm } from './OrganizationForm';

const ALL = { limit: 500 };

/** Entités légales du locataire et l'arbre de leurs organisations (§3.3). */
export function OrganizationPage() {
  const { t } = useTranslation();
  const api = useApi();
  const entities = useQuery({ queryKey: ['legal-entities'], queryFn: () => api.listLegalEntities(ALL) });
  const organizations = useQuery({ queryKey: ['organizations'], queryFn: () => api.listOrganizations(ALL) });
  const [form, setForm] = useState<{ editing?: Organization } | null>(null);

  if (entities.isPending || organizations.isPending) {
    return <p role="status">{t('admin.loading')}</p>;
  }
  if (entities.isError || organizations.isError) {
    return <p role="alert">{t('admin.loadFailed')}</p>;
  }
  const tree = organizations.data.items;

  return (
    <section>
      <PageHeader
        title={t('admin.organization.title')}
        subtitle={t('admin.organization.subtitle')}
        actions={
          form ? null : (
            <Button onClick={() => setForm({})}>{t('admin.organization.new')}</Button>
          )
        }
      />
      {form ? (
        <OrganizationForm
          key={form.editing?.code ?? 'new'}
          entities={entities.data.items}
          organizations={tree}
          {...(form.editing ? { editing: form.editing } : {})}
          onDone={() => setForm(null)}
        />
      ) : null}
      {entities.data.items.map((entity) => {
        const headingId = `entity-${entity.code}`;
        const members = tree.filter((organization) => organization.legalEntity === entity.code);
        return (
          <section key={entity.code} aria-labelledby={headingId} className="admin-entity">
            <h2 id={headingId}>{entity.name}</h2>
            <p className="admin-hint">
              {[t(`admin.entityRoles.${entity.role}`), entity.country, entity.currency].join(' · ')}
            </p>
            {members.length === 0 ? (
              <p>{t('admin.organization.empty')}</p>
            ) : (
              <ul role="tree" aria-label={t('admin.organization.treeOf', { name: entity.name })} className="admin-tree">
                {members.map((organization) => (
                  <li
                    key={organization.code}
                    role="treeitem"
                    aria-level={organization.depth + 1}
                    aria-selected={false}
                    style={{ paddingInlineStart: `${organization.depth * 1.5}rem` }}
                  >
                    <span className="admin-tree-name">{organization.name}</span>{' '}
                    <code>{organization.code}</code>{' '}
                    <span className="admin-hint">{t(`admin.kinds.${organization.kind}`)}</span>{' '}
                    {organization.status === 'CLOSED' ? (
                      <StatusBadge tone="neutral">{t('admin.organizationStatus.CLOSED')}</StatusBadge>
                    ) : null}{' '}
                    <button
                      type="button"
                      className="admin-link-button"
                      aria-label={t('admin.organization.edit', { name: organization.name })}
                      onClick={() => setForm({ editing: organization })}
                    >
                      {t('admin.organization.editShort')}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </section>
        );
      })}
    </section>
  );
}
