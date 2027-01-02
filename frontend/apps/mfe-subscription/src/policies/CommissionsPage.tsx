import type { CommissionLine, CommissionStatement, Organization } from '@skyrocket/api-client';
import { Button, MoneyText, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link } from 'react-router';
import { useApi } from '../api';
import { day, messageOf } from '../format';
import { Section } from '../sections';
import { isReversal, useRate } from './CommissionsSection';

/** Rôles qui lisent un bordereau de commissions : le sien pour l'agent et le courtier, au choix pour l'administrateur. */
export const COMMISSION_ROLES: readonly string[] = ['UNDERWRITER', 'BROKER', 'TENANT_ADMIN'];

/** Natures d'organisation qui touchent des commissions (le siège et les directions n'en touchent pas). */
const INTERMEDIARY_KINDS: readonly Organization['kind'][] = ['AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT', 'BROKER'];

const ADMIN = 'TENANT_ADMIN';

/** Mois AAAA-MM décalé de `delta` mois. */
function shift(period: string, delta: number): string {
  const [year, month] = period.split('-').map(Number);
  const moved = new Date(Date.UTC(year!, month! - 1 + delta, 1));
  return `${moved.getUTCFullYear()}-${String(moved.getUTCMonth() + 1).padStart(2, '0')}`;
}

/** Mois AAAA-MM en toutes lettres : « janvier 2027 ». */
function monthOf(period: string, locale: string): string {
  const [year, month] = period.split('-').map(Number);
  return new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(
    new Date(Date.UTC(year!, month! - 1, 1)),
  );
}

/**
 * Bordereau mensuel des commissions (§5.8) : lignes acquises dans le mois d'une organisation intermédiaire, reprises
 * en négatif, et leur total par devise ; le mois courant d'abord (celui du serveur), puis le mois choisi. L'agent et le
 * courtier lisent celui de leur organisation ; l'administrateur choisit l'organisation. Le bordereau s'imprime.
 */
export function CommissionsPage({ roles = [] }: { roles?: readonly string[] }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const admin = roles.includes(ADMIN);
  const [period, setPeriod] = useState<string | undefined>(undefined);
  const [organization, setOrganization] = useState('');
  const statement = useQuery({
    queryKey: ['commission-statement', period ?? 'current', admin ? organization : 'own'],
    queryFn: () =>
      api.getCommissionStatement({
        ...(period ? { period } : {}),
        ...(admin && organization ? { organization } : {}),
      }),
    enabled: !admin || organization !== '',
  });
  const shown = statement.data;
  return (
    <>
      <PageHeader
        title={t('subscription.commissions.title')}
        subtitle={t('subscription.commissions.subtitle')}
        actions={
          shown ? (
            <Button variant="secondary" onClick={() => window.print()}>
              {t('subscription.commissions.print')}
            </Button>
          ) : undefined
        }
      />
      <div className="subscription-commission-controls">
        {admin ? <OrganizationChoice value={organization} onChange={setOrganization} /> : null}
        {shown ? (
          <MonthChoice period={shown.period} onChange={setPeriod} />
        ) : null}
      </div>
      {admin && organization === '' ? <p>{t('subscription.commissions.chooseHint')}</p> : null}
      {statement.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {statement.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(statement.error) })}
        </p>
      ) : null}
      {shown ? <StatementView statement={shown} locale={locale} /> : null}
    </>
  );
}

function OrganizationChoice({ value, onChange }: { value: string; onChange: (code: string) => void }) {
  const { t } = useTranslation();
  const api = useApi();
  const id = useId();
  const organizations = useQuery({
    queryKey: ['organizations', 'intermediaries'],
    queryFn: () => api.listOrganizations({ limit: 200 }),
  });
  const intermediaries = (organizations.data?.items ?? []).filter((item) => INTERMEDIARY_KINDS.includes(item.kind));
  return (
    <div className="subscription-field">
      <label htmlFor={id}>{t('subscription.commissions.organization')}</label>
      <select id={id} value={value} onChange={(event) => onChange(event.target.value)}>
        <option value="">{t('subscription.commissions.choose')}</option>
        {intermediaries.map((item) => (
          <option key={item.code} value={item.code}>
            {t('subscription.commissions.organizationOf', { name: item.name, code: item.code })}
          </option>
        ))}
      </select>
    </div>
  );
}

function MonthChoice({ period, onChange }: { period: string; onChange: (period: string) => void }) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <div className="subscription-field subscription-month">
      <Button variant="secondary" onClick={() => onChange(shift(period, -1))}>
        {t('subscription.commissions.previous')}
      </Button>
      <label htmlFor={id}>{t('subscription.commissions.month')}</label>
      <input
        id={id}
        type="month"
        value={period}
        onChange={(event) => {
          if (/^\d{4}-(0[1-9]|1[0-2])$/.test(event.target.value)) onChange(event.target.value);
        }}
      />
      <Button variant="secondary" onClick={() => onChange(shift(period, 1))}>
        {t('subscription.commissions.next')}
      </Button>
    </div>
  );
}

function StatementView({ statement, locale }: { statement: CommissionStatement; locale: string }) {
  const { t } = useTranslation();
  const title = t('subscription.commissions.statement', { month: monthOf(statement.period, locale) });
  return (
    <Section title={title}>
      <p className="subscription-commission-organization">
        {t('subscription.commissions.heading', {
          name: statement.organization.name,
          kind: t(`subscription.commissions.channels.${statement.organization.kind}`),
        })}
      </p>
      {statement.lines.length === 0 ? (
        <p>{t('subscription.commissions.empty')}</p>
      ) : (
        <StatementTable title={title} statement={statement} />
      )}
    </Section>
  );
}

function StatementTable({ title, statement }: { title: string; statement: CommissionStatement }) {
  const { t, locale } = useTranslation();
  const rate = useRate();
  const nature = (line: CommissionLine) =>
    isReversal(line)
      ? t('subscription.commissions.reversal')
      : t(`subscription.commissions.acquisitions.${line.acquisition}`);
  return (
    <table className="subscription-table" aria-label={title}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.commissions.columns.date')}</th>
          <th scope="col">{t('subscription.commissions.columns.policy')}</th>
          <th scope="col">{t('subscription.commissions.columns.invoice')}</th>
          <th scope="col">{t('subscription.commissions.columns.base')}</th>
          <th scope="col">{t('subscription.commissions.columns.rate')}</th>
          <th scope="col">{t('subscription.commissions.columns.amount')}</th>
          <th scope="col">{t('subscription.commissions.columns.acquisition')}</th>
        </tr>
      </thead>
      <tbody>
        {statement.lines.map((line) => (
          <tr key={line.id}>
            <td>{line.acquiredOn ? day(line.acquiredOn, locale) : null}</td>
            <th scope="row">
              <Link to={`/contrats/${line.policy.id}`}>{line.policy.number}</Link>
            </th>
            <td>{line.invoice.number}</td>
            <td>
              <MoneyText money={line.base} locale={locale} />
            </td>
            <td>{rate(line.rate)}</td>
            <td>
              <MoneyText money={line.amount} locale={locale} />
            </td>
            <td>{nature(line)}</td>
          </tr>
        ))}
      </tbody>
      <tfoot>
        {statement.totals.map((total) => (
          <tr key={total.currency}>
            <th scope="row" colSpan={5}>
              {t('subscription.commissions.total')}
            </th>
            <td>
              <MoneyText money={total} locale={locale} />
            </td>
            <td />
          </tr>
        ))}
      </tfoot>
    </table>
  );
}
