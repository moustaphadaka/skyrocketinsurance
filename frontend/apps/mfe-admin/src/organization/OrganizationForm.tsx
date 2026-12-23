import type { LegalEntity, Organization, OrganizationKind } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { fieldErrors, ProblemAlert, problemOf, SelectField, TextField } from '../fields';

export const KINDS: readonly OrganizationKind[] = [
  'HEAD_OFFICE',
  'DIRECTION',
  'GENERAL_AGENT',
  'AGENCY',
  'POINT_OF_SALE',
  'BROKER',
];

const SHOWN = new Set(['/code', '/name', '/kind', '/legalEntity', '/parent', '/status']);

/**
 * Création (sans {@code editing}) ou modification d'une organisation : le nom, le parent et le statut se
 * modifient ; le code, le type et l'entité légale sont fixés à la création.
 */
export function OrganizationForm({
  entities,
  organizations,
  editing,
  onDone,
}: {
  entities: readonly LegalEntity[];
  organizations: readonly Organization[];
  editing?: Organization;
  onDone: () => void;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [code, setCode] = useState(editing?.code ?? '');
  const [name, setName] = useState(editing?.name ?? '');
  const [kind, setKind] = useState<string>(editing?.kind ?? 'AGENCY');
  const [legalEntity, setLegalEntity] = useState(editing?.legalEntity ?? entities[0]?.code ?? '');
  const [parent, setParent] = useState(editing?.parent ?? '');
  const [status, setStatus] = useState<string>(editing?.status ?? 'ACTIVE');

  const save = useMutation({
    mutationFn: async () => {
      if (editing) {
        return api.updateOrganization(
          editing.code,
          { name, ...(parent ? { parent } : {}), status: status as Organization['status'] },
          `"${editing.version}"`,
        );
      }
      return api.createOrganization({
        code,
        name,
        kind: kind as OrganizationKind,
        legalEntity,
        ...(parent ? { parent } : {}),
      });
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['organizations'] });
      onDone();
    },
  });
  const problem = problemOf(save.error);
  const errors = fieldErrors(problem);
  const entity = editing?.legalEntity ?? legalEntity;
  const parents = organizations.filter(
    (candidate) => candidate.legalEntity === entity && candidate.code !== editing?.code && candidate.status === 'ACTIVE',
  );
  const title = editing ? t('admin.organization.editTitle', { name: editing.name }) : t('admin.organization.new');

  function submit(event: FormEvent) {
    event.preventDefault();
    save.mutate();
  }

  return (
    <form aria-label={title} className="admin-form" onSubmit={submit}>
      <h2>{title}</h2>
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
      {editing ? null : (
        <TextField label={t('admin.organization.code')} value={code} onChange={setCode} required maxLength={32} error={errors.get('/code')} hint={t('admin.organization.codeHint')} />
      )}
      <TextField label={t('admin.organization.name')} value={name} onChange={setName} required maxLength={200} error={errors.get('/name')} />
      {editing ? null : (
        <>
          <SelectField
            label={t('admin.organization.kind')}
            value={kind}
            onChange={setKind}
            options={KINDS.map((value) => ({ value, label: t(`admin.kinds.${value}`) }))}
            error={errors.get('/kind')}
          />
          <SelectField
            label={t('admin.organization.legalEntity')}
            value={legalEntity}
            onChange={(value) => {
              setLegalEntity(value);
              setParent('');
            }}
            options={entities.map((candidate) => ({ value: candidate.code, label: candidate.name }))}
            error={errors.get('/legalEntity')}
          />
        </>
      )}
      <SelectField
        label={t('admin.organization.parent')}
        value={parent}
        onChange={setParent}
        options={[
          { value: '', label: t('admin.organization.noParent') },
          ...parents.map((candidate) => ({ value: candidate.code, label: `${candidate.name} (${candidate.code})` })),
        ]}
        error={errors.get('/parent')}
      />
      {editing ? (
        <SelectField
          label={t('admin.organization.status')}
          value={status}
          onChange={setStatus}
          options={['ACTIVE', 'CLOSED'].map((value) => ({ value, label: t(`admin.organizationStatus.${value}`) }))}
          error={errors.get('/status')}
        />
      ) : null}
      <div className="admin-actions">
        <Button type="submit" disabled={save.isPending}>
          {editing ? t('admin.form.save') : t('admin.form.create')}
        </Button>
        <Button variant="ghost" onClick={onDone}>
          {t('admin.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
