import type { TFunction } from 'i18next';
import type { CatalogProduct, DirectoryUser, PermissionAction, PermissionDecision } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { Button, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { fieldErrors, ProblemAlert, problemOf, SelectField, TextField } from '../fields';
import { formatAmount, formatDay } from './format';

const ACTIONS: readonly PermissionAction[] = ['QUOTE', 'ISSUE', 'GRANT_DISCOUNT', 'ARBITRATE_REFERRAL', 'CANCEL', 'SETTLE_CLAIM'];
const SHOWN = new Set(['/user', '/action', '/product', '/value', '/date']);

/** Plafond lu selon l'action : un pourcentage de remise, un niveau de renvoi ou un montant. */
function formatLimit(decision: PermissionDecision, locale: Locale, t: TFunction): string {
  if (!decision.limit) {
    return t('admin.powers.unlimited');
  }
  if (decision.action === 'GRANT_DISCOUNT') {
    return t('admin.powers.percent', { value: formatAmount(decision.limit, locale) });
  }
  if (decision.action === 'ARBITRATE_REFERRAL') {
    return decision.limit;
  }
  return formatAmount(decision.limit, locale);
}

/** « Puis-je ? » pour un utilisateur du locataire : la réponse nomme la contrainte déterminante et son plafond. */
export function PermissionChecker({
  users,
  products,
  locale,
}: {
  users: readonly DirectoryUser[];
  products: readonly CatalogProduct[];
  locale: Locale;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const [user, setUser] = useState('');
  const [action, setAction] = useState<PermissionAction>('ISSUE');
  const [product, setProduct] = useState(products[0]?.code ?? '');
  const [value, setValue] = useState('');
  const [date, setDate] = useState('');
  const check = useMutation({
    mutationFn: () =>
      api.checkPermission({
        action,
        product,
        value: value.trim().replace(/\s/g, '').replace(',', '.') || undefined,
        date: date || undefined,
        user: user || undefined,
      }),
  });
  const problem = problemOf(check.error);
  const errors = fieldErrors(problem);
  const resultId = useId();
  const title = t('admin.checker.title');

  function submit(event: FormEvent) {
    event.preventDefault();
    check.mutate();
  }

  return (
    <section className="admin-checker">
      <form aria-label={title} className="admin-form" onSubmit={submit}>
        <h2>{title}</h2>
        <p className="admin-hint">{t('admin.checker.subtitle')}</p>
        <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.checker.failed')} />
        <SelectField
          label={t('admin.checker.user')}
          value={user}
          onChange={setUser}
          options={[
            { value: '', label: t('admin.checker.myself') },
            ...users.map((candidate) => ({ value: candidate.username, label: candidate.username })),
          ]}
          error={errors.get('/user')}
        />
        <SelectField
          label={t('admin.checker.action')}
          value={action}
          onChange={(next) => setAction(next as PermissionAction)}
          options={ACTIONS.map((candidate) => ({ value: candidate, label: t(`admin.actions.${candidate}`) }))}
        />
        <SelectField
          label={t('admin.checker.product')}
          value={product}
          onChange={setProduct}
          options={products.map((candidate) => ({ value: candidate.code, label: candidate.name }))}
          error={errors.get('/product')}
        />
        <TextField label={t('admin.checker.value')} value={value} onChange={setValue} inputMode="decimal" hint={t(`admin.checker.valueHint.${action}`)} error={errors.get('/value')} />
        <TextField label={t('admin.checker.date')} type="date" value={date} onChange={setDate} hint={t('admin.checker.dateHint')} error={errors.get('/date')} />
        <div className="admin-actions">
          <Button type="submit" disabled={check.isPending || !product}>
            {t('admin.checker.submit')}
          </Button>
        </div>
      </form>
      {check.data ? (
        <section aria-labelledby={resultId} className="admin-note" data-status={check.data.allowed ? 'VALIDATED' : 'TO_VALIDATE'}>
          <h3 id={resultId}>{t('admin.checker.result')}</h3>
          <p>
            <StatusBadge tone={check.data.allowed ? 'success' : 'danger'}>
              {check.data.allowed ? t('admin.checker.allowed') : t('admin.checker.refused')}
            </StatusBadge>{' '}
            {check.data.reason}
          </p>
          <dl className="admin-powers">
            <div>
              <dt>{t('admin.checker.limit')}</dt>
              <dd>{formatLimit(check.data, locale, t)}</dd>
            </div>
            <div>
              <dt>{t('admin.checker.source')}</dt>
              <dd>{t(`admin.sources.${check.data.source}`)}</dd>
            </div>
            <div>
              <dt>{t('admin.checker.on')}</dt>
              <dd>
                {check.data.user} · {formatDay(check.data.date, locale)}
              </dd>
            </div>
          </dl>
        </section>
      ) : null}
    </section>
  );
}
