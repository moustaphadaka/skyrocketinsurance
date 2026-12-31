import type { CashSession, OnBehalf } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { formatMoney, type Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import { useApi } from '../api';
import { dateTime, messageOf, problemOf } from '../format';
import { OnBehalfStep, type OnBehalfRequest } from '../onBehalf';
import { Facts, Section } from '../sections';

const AMOUNT = /^\d+(\.\d{1,2})?$/;

/** Montant saisi (espaces et virgule décimale admis), ou null s'il n'est pas un montant positif à deux décimales. */
export function parseAmount(value: string): number | null {
  const normalized = value.replace(/[\s\u00a0\u202f]/g, '').replace(',', '.');
  return AMOUNT.test(normalized) ? Number(normalized) : null;
}

export function money(amount: number, currency: string, locale: Locale): string {
  return formatMoney({ amount: String(amount), currency }, locale);
}

/** Libellé d'une session : « Caisse de agent du 10 janv. 2027 ». */
export function useSessionLabel() {
  const { t, locale } = useTranslation();
  return (session: Pick<CashSession, 'cashier' | 'openedAt'>) =>
    t('subscription.cash.label', {
      cashier: session.cashier,
      date: new Intl.DateTimeFormat(locale, { dateStyle: 'medium' }).format(new Date(session.openedAt)),
    });
}

/** Erreur d'une action : champs désignés par l'API (400), relecture (412), refus ou conflit (403, 409). */
function useFailure(fields: readonly string[]) {
  const { t } = useTranslation();
  const [alert, setAlert] = useState<string | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  return {
    alert,
    errors,
    setErrors,
    reset: () => {
      setAlert(null);
      setErrors({});
    },
    fail: (error: unknown) => {
      const problem = problemOf(error);
      const onFields: Record<string, string> = {};
      for (const item of problem?.status === 400 ? (problem.errors ?? []) : []) {
        const field = fields.find((name) => item.pointer === `/${name}`);
        if (field) onFields[field] = [onFields[field], item.message].filter(Boolean).join(' ');
      }
      if (Object.keys(onFields).length > 0) setErrors(onFields);
      else if (problem?.status === 412) setAlert(t('subscription.cash.stale'));
      else if (problem && [403, 409].includes(problem.status)) setAlert(messageOf(error));
      else setAlert(t('subscription.quote.failed', { message: messageOf(error) }));
    },
  };
}

/** Champ de saisie avec son libellé, son aide et son erreur. */
export function Field({
  label,
  value,
  onChange,
  hint,
  error,
  numeric = false,
  multiline = false,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  hint?: string | undefined;
  error?: string | undefined;
  numeric?: boolean;
  multiline?: boolean;
}) {
  const id = useId();
  const described = [hint ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean).join(' ') || undefined;
  const common = { value, 'aria-invalid': error !== undefined, 'aria-describedby': described };
  return (
    <div className="subscription-field">
      <label>
        {label}
        {multiline ? (
          <textarea rows={3} {...common} onChange={(event) => onChange(event.target.value)} />
        ) : (
          <input
            type="text"
            autoComplete="off"
            inputMode={numeric ? 'decimal' : undefined}
            {...common}
            onChange={(event) => onChange(event.target.value)}
          />
        )}
      </label>
      {hint ? (
        <p id={`${id}-hint`} className="subscription-hint">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={`${id}-error`} className="subscription-field-error">
          {error}
        </p>
      ) : null}
    </div>
  );
}

/**
 * Session de caisse lue avec ses reçus : fonds, espèces encaissées, montant attendu, clôture (compté, écart,
 * justification, bordereau) et approbation ; formulaire de clôture pour son caissier, d'approbation pour un autre
 * administrateur (liens close et approve).
 */
export function CashSessionDetails({
  id,
  onClosed,
  heading,
}: {
  id: string;
  onClosed?: (session: CashSession) => void;
  heading?: (session: CashSession) => ReactNode;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const label = useSessionLabel();
  const read = useQuery({ queryKey: ['cash', 'session', id], queryFn: () => api.getCashSession(id) });
  if (read.isLoading) return <p role="status">{t('subscription.loading')}</p>;
  if (read.isError || !read.data) {
    return (
      <p role="alert" className="subscription-error">
        {t('subscription.quote.failed', { message: messageOf(read.error) })}
      </p>
    );
  }
  const session = read.data.session;
  const body = (
    <>
      <SessionFacts session={session} />
      <Receipts session={session} />
      {session._links.close ? <ClosureForm session={session} {...(onClosed ? { onClosed } : {})} /> : null}
      {session._links.approve || session._links.approveOnBehalf ? <ApprovalForm session={session} /> : null}
    </>
  );
  return heading ? (
    <>
      {heading(session)}
      {body}
    </>
  ) : (
    <Section title={label(session)}>{body}</Section>
  );
}

function SessionFacts({ session }: { session: CashSession }) {
  const { t, locale } = useTranslation();
  const amount = (value: number | undefined) => (value === undefined ? undefined : money(value, session.currency, locale));
  return (
    <>
      <Facts
        facts={[
          [t('subscription.cash.facts.status'), t(`subscription.cash.statuses.${session.status}`)],
          [t('subscription.cash.facts.openedAt'), dateTime(session.openedAt, locale)],
          [t('subscription.cash.facts.openingFloat'), amount(session.openingFloat)],
          [
            t('subscription.cash.facts.cashTotal'),
            t('subscription.cash.facts.cashTotalValue', {
              amount: amount(session.cashTotal),
              count: session.receiptCount,
            }),
          ],
          [t('subscription.cash.facts.expected'), amount(session.expectedAmount)],
          [t('subscription.cash.facts.closedAt'), session.closedAt ? dateTime(session.closedAt, locale) : undefined],
          [t('subscription.cash.facts.counted'), amount(session.countedAmount)],
          [t('subscription.cash.facts.discrepancy'), amount(session.discrepancy)],
          [t('subscription.cash.facts.justification'), session.justification],
          [t('subscription.cash.facts.deposit'), session.depositReference],
          [t('subscription.cash.facts.comment'), session.approvalComment],
        ]}
      />
      {session.status === 'APPROVED' && session.approvedAt ? (
        <p className="subscription-accepted">
          {session.onBehalfReason
            ? t('subscription.cash.approvedOnBehalf', {
                date: dateTime(session.approvedAt, locale),
                user: session.approvedBy ?? '',
                reason: session.onBehalfReason,
              })
            : t('subscription.cash.approved', {
                date: dateTime(session.approvedAt, locale),
                user: session.approvedBy ?? '',
              })}
        </p>
      ) : null}
    </>
  );
}

function Receipts({ session }: { session: CashSession }) {
  const { t, locale } = useTranslation();
  const receipts = session.receipts ?? [];
  if (receipts.length === 0) return <p className="subscription-hint">{t('subscription.cash.noReceipt')}</p>;
  return (
    <table className="subscription-table" aria-label={t('subscription.cash.receipts')}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.cash.columns.receipt')}</th>
          <th scope="col">{t('subscription.cash.columns.quote')}</th>
          <th scope="col">{t('subscription.cash.columns.payer')}</th>
          <th scope="col">{t('subscription.cash.columns.amount')}</th>
          <th scope="col">{t('subscription.cash.columns.at')}</th>
        </tr>
      </thead>
      <tbody>
        {receipts.map((receipt) => (
          <tr key={receipt.paymentId}>
            <td>{receipt.receiptNumber}</td>
            <td>
              {receipt.quote ? (
                <Link to={`/devis/${receipt.quote.id}`}>{receipt.quote.reference}</Link>
              ) : (
                t('subscription.cash.invoiceReceipt', { number: receipt.invoice?.number ?? '' })
              )}
            </td>
            <td>{receipt.payerName ?? ''}</td>
            <td>{money(receipt.amount, receipt.currency, locale)}</td>
            <td>{dateTime(receipt.confirmedAt, locale)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Clôture par le caissier : montant compté, écart affiché avant l'envoi, justification s'il n'est pas nul, bordereau. */
function ClosureForm({ session, onClosed }: { session: CashSession; onClosed?: (session: CashSession) => void }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const failure = useFailure(['countedAmount', 'justification', 'depositReference']);
  const [counted, setCounted] = useState('');
  const [justification, setJustification] = useState('');
  const [deposit, setDeposit] = useState('');
  const amount = parseAmount(counted);
  const gap = amount === null ? null : Math.round((amount - session.expectedAmount) * 100) / 100;

  const close = useMutation({
    mutationFn: () =>
      api.closeCashSession(id(session), `"${session.version}"`, {
        countedAmount: amount!,
        ...(justification.trim() ? { justification: justification.trim() } : {}),
        ...(deposit.trim() ? { depositReference: deposit.trim() } : {}),
      }),
    onMutate: failure.reset,
    onError: failure.fail,
    onSuccess: (result) => {
      onClosed?.(result.session);
      return queryClient.invalidateQueries({ queryKey: ['cash'] });
    },
  });
  const edit = (set: (value: string) => void) => (value: string) => {
    set(value);
    failure.reset();
  };

  return (
    <form
      className="subscription-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        const missing: Record<string, string> = {};
        if (amount === null) missing.countedAmount = t('subscription.cash.amountInvalid');
        if (gap !== null && gap !== 0 && justification.trim() === '') {
          missing.justification = t('subscription.cash.justificationRequired');
        }
        if (Object.keys(missing).length > 0) failure.setErrors(missing);
        else close.mutate();
      }}
    >
      <h3>{t('subscription.cash.closeTitle')}</h3>
      <Field
        label={t('subscription.cash.counted')}
        numeric
        value={counted}
        onChange={edit(setCounted)}
        hint={t('subscription.cash.countedHint')}
        error={failure.errors.countedAmount}
      />
      {gap !== null ? (
        <p role="status" className={gap === 0 ? 'subscription-hint' : 'subscription-referral'}>
          {t('subscription.cash.gap', { amount: money(gap, session.currency, locale) })}
        </p>
      ) : null}
      <Field
        label={t('subscription.cash.justification')}
        multiline
        value={justification}
        onChange={edit(setJustification)}
        hint={t('subscription.cash.justificationHint')}
        error={failure.errors.justification}
      />
      <Field
        label={t('subscription.cash.deposit')}
        value={deposit}
        onChange={edit(setDeposit)}
        error={failure.errors.depositReference}
      />
      <div className="subscription-actions">
        <Button type="submit" disabled={close.isPending}>
          {t('subscription.cash.close')}
        </Button>
      </div>
      {failure.alert ? <p role="alert">{failure.alert}</p> : null}
    </form>
  );
}

/**
 * Approbation par un administrateur qui n'est pas le caissier, commentaire facultatif ; le caissier administrateur
 * approuve au nom d'un autre administrateur (lien approveOnBehalf), avec un motif et son code.
 */
function ApprovalForm({ session }: { session: CashSession }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const failure = useFailure(['comment']);
  const [comment, setComment] = useState('');
  const [dialog, setDialog] = useState<OnBehalfRequest | null>(null);
  const onBehalf = !session._links.approve && session._links.approveOnBehalf !== undefined;
  const approve = useMutation({
    mutationFn: (request?: OnBehalf) =>
      api.approveCashSession(
        id(session),
        `"${session.version}"`,
        comment.trim() === '' ? undefined : comment.trim(),
        request,
      ),
    onMutate: failure.reset,
    onError: (error, request) => {
      if (!request) failure.fail(error);
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['cash'] }),
  });
  return (
    <>
      <form
        className="subscription-form"
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          if (onBehalf) {
            setDialog({
              title: t('subscription.cash.approveOnBehalfTitle'),
              actingFor: t('subscription.onBehalf.who.TENANT_ADMIN'),
              run: (request) => approve.mutateAsync(request),
            });
            return;
          }
          approve.mutate(undefined);
        }}
      >
        <h3>{t('subscription.cash.approveTitle')}</h3>
        <Field
          label={t('subscription.cash.comment')}
          multiline
          value={comment}
          onChange={(value) => {
            setComment(value);
            failure.reset();
          }}
          hint={t('subscription.cash.approveHint')}
          error={failure.errors.comment}
        />
        <div className="subscription-actions">
          <Button type="submit" disabled={approve.isPending}>
            {t(onBehalf ? 'subscription.cash.approveOnBehalf' : 'subscription.cash.approve')}
          </Button>
        </div>
        {failure.alert ? <p role="alert">{failure.alert}</p> : null}
      </form>
      <OnBehalfStep request={dialog} onClose={() => setDialog(null)} />
    </>
  );
}

const id = (session: CashSession) => session.id;
