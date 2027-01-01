import type { Delegation, HolderType, OrganizationKind } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { Button, PageHeader, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useApi } from '../api';
import { SelectField } from '../fields';
import { DecisionActions, type Decision } from './DecisionActions';
import { formatDay, today } from './format';
import { PermissionChecker } from './PermissionChecker';
import { PowersForm } from './PowersForm';
import { PowersTable, powersSummary } from './PowersTable';

const HOLDER_TYPES: readonly HolderType[] = ['USER', 'ORGANIZATION', 'AGREEMENT'];
/** Natures d'organisation qui vendent à la commission et portent une règle d'acquisition (ADR-0050). */
const INTERMEDIARIES: ReadonlySet<OrganizationKind> = new Set(['AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT', 'BROKER']);
const ALL = { limit: 500 };
const PRODUCTS = { limit: 200 };

export const STATUS_TONES: Record<Delegation['status'], StatusTone> = {
  PENDING: 'warning',
  APPROVED: 'success',
  REJECTED: 'neutral',
};

/** Délégation en vigueur à la date : la dernière approuvée dont la date d'effet est passée. */
export function effectiveOf(history: readonly Delegation[], date: string): Delegation | undefined {
  return history
    .filter((delegation) => delegation.status === 'APPROVED' && delegation.validFrom <= date)
    .sort(
      (left, right) =>
        right.validFrom.localeCompare(left.validFrom) || (right.decidedAt ?? '').localeCompare(left.decidedAt ?? ''),
    )[0];
}

function isHolderType(value: string | null): value is HolderType {
  return HOLDER_TYPES.includes(value as HolderType);
}

/** Pouvoirs de souscription par titulaire (§3.4) : en vigueur, historique, propositions et double validation. */
export function DelegationsPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const [params, setParams] = useSearchParams();
  const type: HolderType = isHolderType(params.get('type')) ? (params.get('type') as HolderType) : 'USER';
  const holder = params.get('holder') ?? '';
  const me = useQuery({ queryKey: ['me'], queryFn: () => api.getMe() });
  const users = useQuery({ queryKey: ['users'], queryFn: () => api.listUsers(ALL) });
  const organizations = useQuery({ queryKey: ['organizations'], queryFn: () => api.listOrganizations(ALL) });
  const agreements = useQuery({ queryKey: ['agreements'], queryFn: () => api.listDelegationAgreements(ALL) });
  const products = useQuery({ queryKey: ['catalog-products'], queryFn: () => api.listCatalogProducts(PRODUCTS) });

  const holders: { value: string; label: string }[] =
    type === 'USER'
      ? (users.data?.items ?? []).map((user) => ({ value: user.username, label: user.username }))
      : type === 'ORGANIZATION'
        ? (organizations.data?.items ?? []).map((organization) => ({ value: organization.code, label: `${organization.name} (${organization.code})` }))
        : (agreements.data?.items ?? []).map((agreement) => ({ value: agreement.code, label: `${agreement.reference} (${agreement.code})` }));

  function choose(nextType: HolderType, nextHolder: string) {
    setParams(nextHolder ? { type: nextType, holder: nextHolder } : { type: nextType });
  }

  return (
    <section>
      <PageHeader title={t('admin.delegations.title')} subtitle={t('admin.delegations.subtitle')} />
      <div className="admin-toolbar">
        <SelectField
          label={t('admin.delegations.holderType')}
          value={type}
          onChange={(next) => choose(next as HolderType, '')}
          options={HOLDER_TYPES.map((value) => ({ value, label: t(`admin.holderTypes.${value}`) }))}
        />
        <SelectField
          label={t('admin.delegations.holder')}
          value={holder}
          onChange={(next) => choose(type, next)}
          options={[
            { value: '', label: t('admin.delegations.chooseHolder') },
            ...(holder && !holders.some((option) => option.value === holder) ? [{ value: holder, label: holder }] : []),
            ...holders,
          ]}
        />
      </div>
      {holder ? (
        <HolderDelegations
          key={`${type}:${holder}`}
          type={type}
          holder={holder}
          intermediary={
            type === 'ORGANIZATION' &&
            INTERMEDIARIES.has(organizations.data?.items.find((organization) => organization.code === holder)?.kind ?? 'HEAD_OFFICE')
          }
          me={me.data?.username}
          products={products.data?.items ?? []}
          locale={locale}
        />
      ) : (
        <p>{t('admin.delegations.pickHolder')}</p>
      )}
      {users.data && products.data ? (
        <PermissionChecker users={users.data.items} products={products.data.items} locale={locale} />
      ) : null}
    </section>
  );
}

function HolderDelegations({
  type,
  holder,
  intermediary,
  me,
  products,
  locale,
}: {
  type: HolderType;
  holder: string;
  intermediary: boolean;
  me: string | undefined;
  products: readonly { code: string; name: string }[];
  locale: Locale;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const history = useQuery({ queryKey: ['delegations', type, holder], queryFn: () => api.listDelegations(type, holder, ALL) });
  const [proposing, setProposing] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const effectiveId = useId();
  const names = new Map(products.map((product) => [product.code, product.name]));

  if (history.isPending) {
    return <p>{t('admin.loading')}</p>;
  }
  if (history.isError) {
    return <p role="alert">{t('admin.loadFailed')}</p>;
  }
  const items = history.data.items;
  const effective = effectiveOf(items, today());
  const decided = (decision: Decision, onBehalf: boolean) =>
    setMessage(t(`admin.delegations.${decision}${onBehalf ? 'OnBehalf' : ''}`));

  return (
    <>
      {type === 'AGREEMENT' ? (
        <p>
          <Link to={`/convention/${encodeURIComponent(holder)}`}>{t('admin.delegations.openAgreement')}</Link>
        </p>
      ) : null}
      <section aria-labelledby={effectiveId} className="admin-entity">
        <h2 id={effectiveId}>{t('admin.delegations.effective')}</h2>
        {effective ? (
          <>
            <p className="admin-hint">{t('admin.delegations.since', { date: formatDay(effective.validFrom, locale) })}</p>
            <PowersTable powers={effective.powers} commission={effective.commission} products={names} locale={locale} />
          </>
        ) : (
          <p>{t('admin.delegations.noneEffective')}</p>
        )}
      </section>
      {message ? <p role="status">{message}</p> : null}
      {proposing ? (
        <PowersForm
          holderType={type}
          holder={holder}
          products={products}
          intermediary={intermediary}
          onSubmitted={() => {
            setProposing(false);
            setMessage(t('admin.delegations.submitted'));
          }}
          onCancel={() => setProposing(false)}
        />
      ) : (
        <div className="admin-actions">
          <Button
            onClick={() => {
              setMessage(null);
              setProposing(true);
            }}
          >
            {t('admin.delegations.propose')}
          </Button>
        </div>
      )}
      <table className="admin-table">
        <caption className="admin-caption">{t('admin.delegations.history')}</caption>
        <thead>
          <tr>
            <th scope="col">{t('admin.delegations.validFrom')}</th>
            <th scope="col">{t('admin.delegations.powers')}</th>
            <th scope="col">{t('admin.delegations.status')}</th>
            <th scope="col">{t('admin.delegations.proposedBy')}</th>
            <th scope="col">{t('admin.delegations.decidedBy')}</th>
            <th scope="col">{t('admin.delegations.actions')}</th>
          </tr>
        </thead>
        <tbody>
          {items.length === 0 ? (
            <tr>
              <td colSpan={6}>{t('admin.delegations.noHistory')}</td>
            </tr>
          ) : (
            items.map((delegation) => (
              <tr key={delegation.id}>
                <td>{formatDay(delegation.validFrom, locale)}</td>
                <td>{powersSummary(delegation.powers, locale, t)}</td>
                <td>
                  <StatusBadge tone={STATUS_TONES[delegation.status]}>{t(`admin.delegationStatus.${delegation.status}`)}</StatusBadge>
                </td>
                <td>{delegation.proposedBy}</td>
                <td>
                  {delegation.decidedBy ?? ''}
                  {delegation.onBehalfReason ? (
                    <>
                      {' '}
                      <span className="admin-hint">
                        {t(`admin.delegations.decidedOnBehalf.${delegation.status}`, {
                          reason: delegation.onBehalfReason,
                        })}
                      </span>
                    </>
                  ) : null}
                  {delegation.reason ? <span className="admin-hint"> — {delegation.reason}</span> : null}
                </td>
                <td>
                  {delegation.status === 'PENDING' ? (
                    <DecisionActions delegation={delegation} me={me} locale={locale} onDecided={decided} />
                  ) : null}
                </td>
              </tr>
            ))
          )}
        </tbody>
      </table>
    </>
  );
}
