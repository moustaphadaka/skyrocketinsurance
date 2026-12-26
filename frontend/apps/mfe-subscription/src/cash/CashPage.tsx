import type { CashSession } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useApi } from '../api';
import { dateTime, messageOf, problemOf } from '../format';
import { Section } from '../sections';
import { CashSessionDetails, Field, money, parseAmount, useSessionLabel } from './CashSession';

/** Rôles qui encaissent et tiennent une caisse. */
export const CASHIER_ROLES: readonly string[] = ['UNDERWRITER', 'TENANT_ADMIN'];

/**
 * Caisse agence (§5.4, ADR-0037) : ouverture avec un fonds, reçus de la session ouverte et clôture ; caisses
 * précédentes de l'appelant ; pour l'administrateur, caisses closes à approuver.
 */
export function CashPage({ roles }: { roles: readonly string[] }) {
  const { t } = useTranslation();
  return (
    <>
      <PageHeader title={t('subscription.cash.title')} subtitle={t('subscription.cash.subtitle')} />
      <MyCash />
      <PreviousSessions />
      {roles.includes('TENANT_ADMIN') ? <ToApprove /> : null}
    </>
  );
}

/** Page d'une session (/caisse/:id), atteinte depuis la liste ou la tâche « Clôture de caisse ». */
export function CashSessionPage() {
  const { id = '' } = useParams();
  const { t } = useTranslation();
  return (
    <>
      <PageHeader title={t('subscription.cash.title')} subtitle={t('subscription.cash.subtitle')} />
      <p>
        <Link to="/caisse">{t('subscription.cash.back')}</Link>
      </p>
      <CashSessionDetails id={id} />
    </>
  );
}

function MyCash() {
  const { t, locale } = useTranslation();
  const api = useApi();
  const [closed, setClosed] = useState<CashSession | null>(null);
  const open = useQuery({
    queryKey: ['cash', 'open'],
    queryFn: () => api.listCashSessions({ status: 'OPEN', mine: true }, { limit: 1 }),
  });
  const current = open.data?.items[0];
  return (
    <Section title={t('subscription.cash.mine')}>
      {open.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {open.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.quote.failed', { message: messageOf(open.error) })}
        </p>
      ) : null}
      {closed && !current ? (
        <p role="status" className="subscription-accepted">
          {t('subscription.cash.closed', {
            date: dateTime(closed.closedAt ?? closed.openedAt, locale),
            amount: money(closed.discrepancy ?? 0, closed.currency, locale),
          })}
        </p>
      ) : null}
      {open.data && !current ? <OpenForm /> : null}
      {current ? (
        <CashSessionDetails
          id={current.id}
          onClosed={setClosed}
          heading={(session) => (
            <p className="subscription-hint">
              {t('subscription.cash.openSince', { date: dateTime(session.openedAt, locale) })}
            </p>
          )}
        />
      ) : null}
    </Section>
  );
}

/** Ouverture de la caisse avec le fonds présent dans le tiroir. */
function OpenForm() {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [value, setValue] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [alert, setAlert] = useState<string | null>(null);
  const create = useMutation({
    mutationFn: (openingFloat: number) => api.createCashSession(openingFloat),
    onMutate: () => {
      setError(null);
      setAlert(null);
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['cash'] }),
    onError: (failure) => {
      const problem = problemOf(failure);
      const onField = (problem?.status === 400 ? (problem.errors ?? []) : []).filter(
        (item) => item.pointer === '/openingFloat',
      );
      if (onField.length > 0) setError(onField.map((item) => item.message).join(' '));
      else setAlert(messageOf(failure));
    },
  });
  return (
    <form
      className="subscription-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        const amount = parseAmount(value);
        if (amount === null) setError(t('subscription.cash.amountInvalid'));
        else create.mutate(amount);
      }}
    >
      <p className="subscription-hint">{t('subscription.cash.openHelp')}</p>
      <Field
        label={t('subscription.cash.openingFloat')}
        numeric
        value={value}
        onChange={(next) => {
          setValue(next);
          setError(null);
        }}
        hint={t('subscription.cash.openingFloatHint')}
        error={error ?? undefined}
      />
      <div className="subscription-actions">
        <Button type="submit" disabled={create.isPending}>
          {t('subscription.cash.open')}
        </Button>
      </div>
      {alert ? <p role="alert">{alert}</p> : null}
    </form>
  );
}

/** Tableau des sessions : caissier, ouverture, état, attendu, compté, écart. */
function SessionTable({ label, sessions }: { label: string; sessions: CashSession[] }) {
  const { t, locale } = useTranslation();
  const name = useSessionLabel();
  const amount = (session: CashSession, value: number | undefined) =>
    value === undefined ? '' : money(value, session.currency, locale);
  return (
    <table className="subscription-table" aria-label={label}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.cash.columns.session')}</th>
          <th scope="col">{t('subscription.cash.columns.status')}</th>
          <th scope="col">{t('subscription.cash.columns.expected')}</th>
          <th scope="col">{t('subscription.cash.columns.counted')}</th>
          <th scope="col">{t('subscription.cash.columns.discrepancy')}</th>
        </tr>
      </thead>
      <tbody>
        {sessions.map((session) => (
          <tr key={session.id}>
            <td>
              <Link to={`/caisse/${session.id}`}>{name(session)}</Link>
            </td>
            <td>{t(`subscription.cash.statuses.${session.status}`)}</td>
            <td>{amount(session, session.expectedAmount)}</td>
            <td>{amount(session, session.countedAmount)}</td>
            <td>{amount(session, session.discrepancy)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function PreviousSessions() {
  const { t } = useTranslation();
  const api = useApi();
  const list = useQuery({
    queryKey: ['cash', 'mine'],
    queryFn: () => api.listCashSessions({ mine: true }, { limit: 20 }),
  });
  const sessions = (list.data?.items ?? []).filter((session) => session.status !== 'OPEN');
  if (sessions.length === 0) return null;
  return (
    <Section title={t('subscription.cash.previous')}>
      <SessionTable label={t('subscription.cash.previous')} sessions={sessions} />
    </Section>
  );
}

function ToApprove() {
  const { t } = useTranslation();
  const api = useApi();
  const list = useQuery({
    queryKey: ['cash', 'closed'],
    queryFn: () => api.listCashSessions({ status: 'CLOSED' }, { limit: 50 }),
  });
  const sessions = list.data?.items ?? [];
  return (
    <Section title={t('subscription.cash.toApprove')}>
      {list.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {list.data && sessions.length === 0 ? <p className="subscription-hint">{t('subscription.cash.nothingToApprove')}</p> : null}
      {sessions.length > 0 ? <SessionTable label={t('subscription.cash.toApprove')} sessions={sessions} /> : null}
    </Section>
  );
}
