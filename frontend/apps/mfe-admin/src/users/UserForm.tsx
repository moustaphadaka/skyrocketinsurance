import type { CreatedUser, DirectoryUser, Organization, Role } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { CheckboxField, fieldErrors, ProblemAlert, problemOf, SelectField, TextField } from '../fields';

/** Rôles qu'un administrateur du locataire attribue ; PLATFORM_ADMIN relève de l'opérateur de la plateforme. */
export const ASSIGNABLE_ROLES: readonly Role[] = [
  'UNDERWRITER',
  'BROKER',
  'CLAIMS_HANDLER',
  'PRODUCT_DESIGNER',
  'LEGAL_REVIEWER',
  'RISK_CARRIER',
  'TENANT_ADMIN',
];

const SHOWN = new Set(['/username', '/firstName', '/lastName', '/email', '/organization', '/roles', '/enabled']);

function RolesFieldset({
  selected,
  onChange,
  lockAdmin,
  error,
}: {
  selected: readonly Role[];
  onChange: (roles: Role[]) => void;
  lockAdmin: boolean;
  error: string | undefined;
}) {
  const { t } = useTranslation();
  const toggle = (role: Role, checked: boolean) =>
    onChange(checked ? [...selected, role] : selected.filter((candidate) => candidate !== role));
  return (
    <fieldset className="admin-roles">
      <legend>{t('admin.users.roles')}</legend>
      {ASSIGNABLE_ROLES.map((role) => {
        const locked = lockAdmin && role === 'TENANT_ADMIN';
        return (
          <CheckboxField
            key={role}
            label={t(`admin.roles.${role}`)}
            checked={selected.includes(role)}
            onChange={(checked) => toggle(role, checked)}
            disabled={locked}
            hint={locked ? t('admin.users.selfLock') : undefined}
          />
        );
      })}
      {error ? <p className="admin-field-error">{error}</p> : null}
    </fieldset>
  );
}

function organizationOptions(organizations: readonly Organization[], t: (key: string) => string) {
  return [
    { value: '', label: t('admin.users.chooseOrganization') },
    ...organizations
      .filter((organization) => organization.status === 'ACTIVE')
      .map((organization) => ({ value: organization.code, label: `${organization.name} (${organization.code})` })),
  ];
}

function rolesError(errors: Map<string, string>): string | undefined {
  const messages = [...errors.entries()].filter(([pointer]) => pointer.startsWith('/roles')).map(([, message]) => message);
  return messages.length > 0 ? messages.join(' ') : undefined;
}

/** Nouvel utilisateur : identité, organisation et rôles ; le mot de passe temporaire est rendu à {@code onCreated}. */
export function NewUserForm({
  organizations,
  onCreated,
  onCancel,
}: {
  organizations: readonly Organization[];
  onCreated: (created: CreatedUser) => void;
  onCancel: () => void;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [username, setUsername] = useState('');
  const [firstName, setFirstName] = useState('');
  const [lastName, setLastName] = useState('');
  const [email, setEmail] = useState('');
  const [organization, setOrganization] = useState('');
  const [roles, setRoles] = useState<Role[]>([]);
  const create = useMutation({
    mutationFn: () => api.createUser({ username, firstName, lastName, email, organization, roles }),
    onSuccess: async (created) => {
      await queryClient.invalidateQueries({ queryKey: ['users'] });
      onCreated(created);
    },
  });
  const problem = problemOf(create.error);
  const errors = fieldErrors(problem);

  function submit(event: FormEvent) {
    event.preventDefault();
    create.mutate();
  }

  return (
    <form aria-label={t('admin.users.new')} className="admin-form" onSubmit={submit}>
      <h2>{t('admin.users.new')}</h2>
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
      <TextField label={t('admin.users.username')} value={username} onChange={setUsername} required maxLength={63} error={errors.get('/username')} hint={t('admin.users.usernameHint')} />
      <TextField label={t('admin.users.firstName')} value={firstName} onChange={setFirstName} required maxLength={100} error={errors.get('/firstName')} />
      <TextField label={t('admin.users.lastName')} value={lastName} onChange={setLastName} required maxLength={100} error={errors.get('/lastName')} />
      <TextField label={t('admin.users.email')} type="email" value={email} onChange={setEmail} required error={errors.get('/email')} />
      <SelectField label={t('admin.users.organization')} value={organization} onChange={setOrganization} options={organizationOptions(organizations, t)} error={errors.get('/organization')} />
      <RolesFieldset selected={roles} onChange={setRoles} lockAdmin={false} error={rolesError(errors)} />
      <div className="admin-actions">
        <Button type="submit" disabled={create.isPending}>
          {t('admin.form.create')}
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          {t('admin.form.cancel')}
        </Button>
      </div>
    </form>
  );
}

/**
 * Remise à zéro du code de validation d'un autre administrateur (ADR-0049) : il devra en définir un nouveau avant
 * d'agir au nom d'un autre. Une confirmation est demandée avant l'envoi.
 */
function ResetValidationCode({ username }: { username: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const [confirming, setConfirming] = useState(false);
  const reset = useMutation({ mutationFn: () => api.resetValidationCode(username) });
  const problem = problemOf(reset.error);
  if (reset.isSuccess) {
    return <p role="status">{t('admin.validationCode.resetDone', { username })}</p>;
  }
  return (
    <div className="admin-field">
      <ProblemAlert problem={problem} shown={NOTHING_SHOWN} title={t('admin.form.failed')} />
      {confirming ? (
        <>
          <p className="admin-hint">{t('admin.validationCode.resetWarning', { username })}</p>
          <div className="admin-actions">
            <Button variant="secondary" disabled={reset.isPending} onClick={() => reset.mutate()}>
              {t('admin.validationCode.resetConfirm', { username })}
            </Button>
            <Button variant="ghost" onClick={() => setConfirming(false)}>
              {t('admin.form.cancel')}
            </Button>
          </div>
        </>
      ) : (
        <Button variant="secondary" onClick={() => setConfirming(true)}>
          {t('admin.validationCode.reset')}
        </Button>
      )}
    </div>
  );
}

const NOTHING_SHOWN: ReadonlySet<string> = new Set();

/** Accès d'un utilisateur : organisation, rôles et état ; pour soi-même, l'administration et l'état sont figés. */
export function AccessForm({
  user,
  organizations,
  self,
  onDone,
}: {
  user: DirectoryUser;
  organizations: readonly Organization[];
  self: boolean;
  onDone: () => void;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [organization, setOrganization] = useState(user.organization ?? '');
  const [roles, setRoles] = useState<Role[]>(user.roles.filter((role) => ASSIGNABLE_ROLES.includes(role)));
  const [enabled, setEnabled] = useState(user.enabled);
  const save = useMutation({
    mutationFn: () => api.updateUserAccess(user.username, { organization, roles, enabled }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['users'] });
      onDone();
    },
  });
  const problem = problemOf(save.error);
  const errors = fieldErrors(problem);
  const title = t('admin.users.accessOf', { username: user.username });
  const reserved = user.roles.filter((role) => !ASSIGNABLE_ROLES.includes(role));
  const reservedId = useId();

  function submit(event: FormEvent) {
    event.preventDefault();
    save.mutate();
  }

  return (
    <form aria-label={title} className="admin-form" onSubmit={submit}>
      <h2>{title}</h2>
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
      <SelectField label={t('admin.users.organization')} value={organization} onChange={setOrganization} options={organizationOptions(organizations, t)} error={errors.get('/organization')} />
      <RolesFieldset selected={roles} onChange={setRoles} lockAdmin={self} error={rolesError(errors)} />
      {reserved.length > 0 ? (
        <p id={reservedId} className="admin-hint">
          {t('admin.users.reserved', { roles: reserved.map((role) => t(`admin.roles.${role}`)).join(', ') })}
        </p>
      ) : null}
      <CheckboxField
        label={t('admin.users.enabled')}
        checked={enabled}
        onChange={setEnabled}
        disabled={self}
        hint={self ? t('admin.users.selfLock') : undefined}
        error={errors.get('/enabled')}
      />
      {!self && user.roles.includes('TENANT_ADMIN') ? <ResetValidationCode username={user.username} /> : null}
      <div className="admin-actions">
        <Button type="submit" disabled={save.isPending}>
          {t('admin.form.save')}
        </Button>
        <Button variant="ghost" onClick={onDone}>
          {t('admin.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
