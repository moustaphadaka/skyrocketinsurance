import type { AdminCodeStatus } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { fieldErrors, ProblemAlert, problemOf, TextField } from '../fields';

/** Code de 6 à 12 chiffres ; le serveur refuse aussi les codes faibles (WEAK_CODE). */
const CODE_FORMAT = /^[0-9]{6,12}$/;
const SHOWN = new Set(['/code', '/currentCode']);
const KEY = ['me', 'validation-code'];

function when(value: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value));
}

/**
 * Définition ou changement du code : deux saisies identiques du nouveau code, et le code actuel pour un changement.
 * Les codes ne vivent que dans les champs : rien n'est gardé après l'envoi, et le code actuel est effacé après un
 * refus.
 */
function CodeForm({ status, onSaved }: { status: AdminCodeStatus; onSaved: (status: AdminCodeStatus) => void }) {
  const { t } = useTranslation();
  const api = useApi();
  const [currentCode, setCurrentCode] = useState('');
  const [code, setCode] = useState('');
  const [confirm, setConfirm] = useState('');
  const [local, setLocal] = useState<{ code?: string; confirm?: string }>({});
  const save = useMutation({
    mutationFn: () => api.setMyValidationCode(status.defined ? { code, currentCode } : { code }),
    onSuccess: onSaved,
    onError: () => setCurrentCode(''),
  });
  const problem = problemOf(save.error);
  const errors = fieldErrors(problem);
  const label = t(status.defined ? 'admin.validationCode.change' : 'admin.validationCode.define');
  const locked = status.lockedUntil !== undefined;

  function submit(event: FormEvent) {
    event.preventDefault();
    const checks = {
      ...(CODE_FORMAT.test(code) ? {} : { code: t('admin.validationCode.format') }),
      ...(confirm === code ? {} : { confirm: t('admin.validationCode.mismatch') }),
    };
    setLocal(checks);
    if (Object.keys(checks).length === 0) {
      save.mutate();
    }
  }

  return (
    <form aria-label={label} className="admin-form" onSubmit={submit} noValidate>
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
      {status.defined ? (
        <TextField
          label={t('admin.validationCode.current')}
          type="password"
          inputMode="numeric"
          autoComplete="current-password"
          value={currentCode}
          onChange={setCurrentCode}
          required
          maxLength={12}
          error={errors.get('/currentCode')}
        />
      ) : null}
      <TextField
        label={t('admin.validationCode.new')}
        type="password"
        inputMode="numeric"
        autoComplete="new-password"
        value={code}
        onChange={setCode}
        required
        maxLength={12}
        hint={t('admin.validationCode.hint')}
        error={local.code ?? errors.get('/code')}
      />
      <TextField
        label={t('admin.validationCode.confirm')}
        type="password"
        inputMode="numeric"
        autoComplete="new-password"
        value={confirm}
        onChange={setConfirm}
        required
        maxLength={12}
        error={local.confirm}
      />
      <div className="admin-actions">
        <Button type="submit" disabled={locked || save.isPending}>
          {label}
        </Button>
      </div>
    </form>
  );
}

/** « Mon code de validation » : le code personnel qui permet à l'administrateur d'agir au nom d'un autre (ADR-0049). */
export function ValidationCodePage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const status = useQuery({ queryKey: KEY, queryFn: () => api.getMyValidationCode() });
  const [saved, setSaved] = useState(false);

  return (
    <section>
      <PageHeader title={t('admin.validationCode.title')} subtitle={t('admin.validationCode.subtitle')} />
      {status.isPending ? <p role="status">{t('admin.loading')}</p> : null}
      {status.isError ? <p role="alert">{status.error.message}</p> : null}
      {status.data ? (
        <>
          <p>
            {status.data.defined && status.data.updatedAt
              ? t('admin.validationCode.updatedAt', { date: when(status.data.updatedAt, locale) })
              : t('admin.validationCode.notDefined')}
          </p>
          {status.data.lockedUntil ? (
            <p className="admin-alert">
              {t('admin.validationCode.locked', { date: when(status.data.lockedUntil, locale) })}
            </p>
          ) : null}
          {saved ? <p role="status">{t('admin.validationCode.saved')}</p> : null}
          <CodeForm
            key={String(status.data.defined)}
            status={status.data}
            onSaved={(next) => {
              queryClient.setQueryData(KEY, next);
              setSaved(true);
            }}
          />
        </>
      ) : null}
    </section>
  );
}
