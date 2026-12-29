import type { Policy, PolicyInvoice } from '@skyrocket/api-client';
import { Button, MoneyText, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useState } from 'react';
import { useApi } from '../api';
import { CASHIER_ROLES } from '../cash/CashPage';
import { dateTime, day } from '../format';
import { invoiceTone } from '../quotes/labels';
import { Section } from '../sections';
import { savePdf } from './download';
import { InvoicePayment, InvoiceRefund } from './InvoiceActions';

/** Rôle qui enregistre un remboursement effectué (le serveur en décide par le gabarit de la quittance). */
const REFUND_ROLE = 'TENANT_ADMIN';

type Opened = { action: 'pay' | 'refund'; id: string };

/** Libellé de l'état d'une quittance : payée, à payer le…, en retard, annulée, à rembourser, remboursée. */
function useStatusLabel() {
  const { t, locale } = useTranslation();
  return (invoice: PolicyInvoice): string => {
    switch (invoice.status) {
      case 'PAID':
      case 'CANCELLED':
      case 'REFUNDED':
        return t(`subscription.policy.invoice.statuses.${invoice.status}`);
      default:
        if (invoice.kind === 'REFUND') return t('subscription.policy.invoice.statuses.toRefund');
        return invoice.overdue
          ? t('subscription.policy.invoice.statuses.overdue')
          : t('subscription.policy.invoice.statuses.dueOn', { date: day(invoice.dueDate, locale) });
    }
  };
}

/** Identifiant du PDF d'une quittance réglée : dernier segment de son lien `document`. */
function documentIdOf(invoice: PolicyInvoice): string | undefined {
  const href = invoice._links.document?.href;
  return href ? href.slice(href.lastIndexOf('/') + 1) : undefined;
}

/**
 * Quittances du contrat (§5.1) : échéances et remboursements avec leur état, leur règlement et leur PDF ;
 * l'encaissement d'une échéance émise (rôles de caisse) et l'enregistrement d'un remboursement (administrateur)
 * s'ouvrent sous le tableau.
 */
export function InvoicesSection({
  policy,
  roles,
  onRecorded,
}: {
  policy: Policy;
  roles: readonly string[];
  onRecorded: (notice: string) => void;
}) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const statusOf = useStatusLabel();
  const [opened, setOpened] = useState<Opened | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  const cashier = roles.some((role) => CASHIER_ROLES.includes(role));
  const admin = roles.includes(REFUND_ROLE);
  const current = opened ? policy.invoices.find((invoice) => invoice.id === opened.id) : undefined;

  async function download(invoice: PolicyInvoice, documentId: string) {
    setBusy(invoice.id);
    setFailed(false);
    try {
      const pdf = await api.policyDocument(policy.id, documentId);
      const known = policy.documents.find((document) => document.id === documentId);
      savePdf(pdf, known?.fileName ?? `${invoice.number}.pdf`);
    } catch {
      setFailed(true);
    } finally {
      setBusy(null);
    }
  }

  return (
    <Section title={t('subscription.policy.invoices')}>
      {failed ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.downloadFailed')}
        </p>
      ) : null}
      <table className="subscription-table" aria-label={t('subscription.policy.invoices')}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.policy.invoice.number')}</th>
            <th scope="col">{t('subscription.policy.invoice.instalment')}</th>
            <th scope="col">{t('subscription.policy.invoice.dueDate')}</th>
            <th scope="col">{t('subscription.policy.invoice.total')}</th>
            <th scope="col">{t('subscription.policy.invoice.status')}</th>
            <th scope="col">{t('subscription.policy.invoice.method')}</th>
            <th scope="col">{t('subscription.policy.invoice.payment')}</th>
            <th scope="col">{t('subscription.policy.invoice.paidAt')}</th>
            <th scope="col">{t('subscription.policy.invoice.actions')}</th>
          </tr>
        </thead>
        <tbody>
          {policy.invoices.map((invoice) => {
            const refund = invoice.kind === 'REFUND';
            const method = refund ? invoice.refundMethod : invoice.paymentMethod;
            const reference = refund ? invoice.refundReference : invoice.paymentReference;
            const settledAt = refund ? invoice.refundedAt : invoice.paidAt;
            const documentId = documentIdOf(invoice);
            const open = invoice.status === 'ISSUED';
            return (
              <tr key={invoice.id}>
                <th scope="row">{invoice.number}</th>
                <td>
                  {refund
                    ? t('subscription.policy.invoice.refundKind')
                    : t('subscription.policy.invoice.instalmentOf', {
                        instalment: invoice.instalment,
                        instalments: invoice.instalments,
                      })}
                </td>
                <td>{day(invoice.dueDate, locale)}</td>
                <td>
                  <MoneyText money={invoice.total} locale={locale} />
                </td>
                <td>
                  <StatusBadge tone={invoiceTone(invoice)}>{statusOf(invoice)}</StatusBadge>
                </td>
                <td>{method ? t(`subscription.quote.payment.methods.${method}`) : t('subscription.none')}</td>
                <td>{reference ?? t('subscription.none')}</td>
                <td>{settledAt ? dateTime(settledAt, locale) : t('subscription.none')}</td>
                <td>
                  {open && !refund && cashier ? (
                    <Button variant="secondary" onClick={() => setOpened({ action: 'pay', id: invoice.id })}>
                      {t('subscription.policy.invoice.collect', {
                        instalment: invoice.instalment,
                        instalments: invoice.instalments,
                      })}
                    </Button>
                  ) : null}
                  {open && refund && admin ? (
                    <Button variant="secondary" onClick={() => setOpened({ action: 'refund', id: invoice.id })}>
                      {t('subscription.policy.invoice.recordRefund')}
                    </Button>
                  ) : null}
                  {documentId ? (
                    <Button
                      variant="secondary"
                      disabled={busy !== null}
                      aria-label={t('subscription.policy.invoice.download', { number: invoice.number })}
                      onClick={() => void download(invoice, documentId)}
                    >
                      {t('subscription.policy.invoice.downloadAction')}
                    </Button>
                  ) : null}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
      {opened?.action === 'pay' && current ? (
        <InvoicePayment key={current.id} policyId={policy.id} item={current} onClose={() => setOpened(null)} />
      ) : null}
      {opened?.action === 'refund' && current ? (
        <InvoiceRefund
          key={current.id}
          policyId={policy.id}
          item={current}
          onClose={() => setOpened(null)}
          onDone={(notice) => {
            setOpened(null);
            onRecorded(notice);
          }}
        />
      ) : null}
    </Section>
  );
}
