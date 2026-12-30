import { ApiProblemError, type PortalDocument, type PortalPolicyDetail } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useEffect, useId, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router';
import { formatAmount, formatDate, todayIso } from './format';
import { usePortal } from './portal';

type State = { kind: 'loading' } | { kind: 'ready'; policy: PortalPolicyDetail } | { kind: 'missing' } | { kind: 'failed' };

const FILE_NAMES: Record<string, string> = {
  POLICY_SCHEDULE: 'conditions-particulieres',
  INVOICE: 'quittance',
  ATTESTATION: 'attestation-assurance',
};

function Section({ title, children }: { title: string; children: ReactNode }) {
  const id = useId();
  return (
    <section className="portal-card portal-section" aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      {children}
    </section>
  );
}

/**
 * Contrat du client : résumé, attestation (numéro, état, lien vers la page publique de vérification), documents à
 * télécharger, quittances et paiements confirmés.
 */
export function ContractPage() {
  const { t, locale } = useTranslation();
  const { tenant, client, expireOn } = usePortal();
  const id = useParams().id ?? '';
  const [state, setState] = useState<State>({ kind: 'loading' });
  const [downloading, setDownloading] = useState<string | null>(null);
  const [downloadFailed, setDownloadFailed] = useState(false);

  useEffect(() => {
    let active = true;
    setState({ kind: 'loading' });
    client.getPolicy(id).then(
      (policy) => active && setState({ kind: 'ready', policy }),
      (error: unknown) => {
        if (!active || expireOn(error)) {
          return;
        }
        setState(error instanceof ApiProblemError && error.status === 404 ? { kind: 'missing' } : { kind: 'failed' });
      },
    );
    return () => {
      active = false;
    };
  }, [client, id]);

  const back = (
    <Link to={`/${tenant}/contrats`} className="portal-back">
      {t('contract.back')}
    </Link>
  );

  if (state.kind === 'loading') {
    return <p className="portal-status">{t('common.loading')}</p>;
  }
  if (state.kind === 'missing' || state.kind === 'failed') {
    return (
      <>
        {back}
        <p role="alert">{state.kind === 'missing' ? t('contract.notFound') : t('contracts.loadFailed')}</p>
      </>
    );
  }

  const { policy } = state;
  const none = t('contract.none');
  type Invoice = PortalPolicyDetail['invoices'][number];
  // Ce qu'une quittance règle : une échéance, celle d'un terme renouvelé ou la prime complémentaire d'un avenant (à
  // payer avant sa date tant qu'elle est due), un remboursement ou la ristourne d'un avenant.
  const invoiceSubject = (invoice: Invoice): string => {
    const endorsement = invoice.endorsement;
    if (invoice.kind === 'REFUND') {
      return endorsement !== undefined ? t('contract.invoiceEndorsementRefund', { endorsement }) : t('contract.invoiceRefund');
    }
    const date = invoice.status === 'ISSUED' && !invoice.overdue && invoice.dueDate ? formatDate(invoice.dueDate, locale) : null;
    if (endorsement !== undefined) {
      return date
        ? t('contract.invoiceEndorsementPremiumDue', { endorsement, date })
        : t('contract.invoiceEndorsementPremium', { endorsement });
    }
    const keys =
      invoice.term !== undefined && invoice.term > 1
        ? ['renewalInvoicePremium', 'renewalInvoicePremiumDue', 'renewalInstalment', 'renewalInstalmentDue']
        : ['invoicePremium', 'invoicePremiumDue', 'instalment', 'instalmentDue'];
    if ((invoice.instalments ?? 1) <= 1) {
      return date ? t(`contract.${keys[1]}`, { date }) : t(`contract.${keys[0]}`);
    }
    const counts = { instalment: invoice.instalment, instalments: invoice.instalments };
    return date ? t(`contract.${keys[3]}`, { ...counts, date }) : t(`contract.${keys[2]}`, counts);
  };
  const invoiceStatus = (invoice: Invoice): string => {
    if (invoice.status === 'ISSUED') {
      if (invoice.kind === 'REFUND') return t('contract.invoiceStatuses.TO_REFUND');
      return invoice.overdue ? t('contract.invoiceStatuses.OVERDUE') : t('contract.invoiceStatuses.ISSUED');
    }
    return t(`contract.invoiceStatuses.${invoice.status}`, { defaultValue: invoice.status });
  };
  // Échéance mise en demeure : la date à laquelle la garantie sera suspendue sans paiement, ou depuis laquelle elle
  // l'est (contrat suspendu et date atteinte : une suspension pour une autre cause ne compte pas), et comment la
  // rétablir.
  const invoiceNotice = (invoice: Invoice): string | null => {
    if (!invoice.formalNoticeOn || !invoice.suspensionOn) return null;
    const date = formatDate(invoice.suspensionOn, locale);
    return policy.status === 'SUSPENDED' && invoice.suspensionOn <= todayIso()
      ? t('contract.invoiceSuspended', { date })
      : t('contract.invoiceNotice', { date });
  };

  async function download(document: PortalDocument) {
    setDownloading(document.id);
    setDownloadFailed(false);
    try {
      const pdf = await client.downloadDocument(document.href);
      const url = URL.createObjectURL(pdf);
      const link = window.document.createElement('a');
      link.href = url;
      link.download = `${policy.number}-${FILE_NAMES[document.kind] ?? document.kind.toLowerCase()}.pdf`;
      link.click();
      URL.revokeObjectURL(url);
    } catch (error) {
      if (!expireOn(error)) {
        setDownloadFailed(true);
      }
    } finally {
      setDownloading(null);
    }
  }

  return (
    <article className="portal-contract">
      {back}
      <h1>{t('contract.title', { number: policy.number })}</h1>
      <Section title={t('contract.summary')}>
        <dl className="portal-facts">
          <dt>{t('contract.status')}</dt>
          <dd>{t(`contracts.statuses.${policy.status}`)}</dd>
          <dt>{t('contract.product')}</dt>
          <dd>{policy.product}</dd>
          <dt>{t('contract.plan')}</dt>
          <dd>{policy.plan}</dd>
          <dt>{t('contract.holder')}</dt>
          <dd>{policy.holder}</dd>
          <dt>{t('contract.plate')}</dt>
          <dd>{policy.plate ?? none}</dd>
          <dt>{t('contract.period')}</dt>
          <dd>{t('contracts.period', { start: formatDate(policy.termStartsOn, locale), end: formatDate(policy.endsOn, locale) })}</dd>
          {policy.term > 1 ? (
            <>
              <dt>{t('contract.insuredSince')}</dt>
              <dd>{t('contract.insuredSinceValue', { date: formatDate(policy.startsAt, locale) })}</dd>
            </>
          ) : null}
          <dt>{t('contract.premium')}</dt>
          <dd>{formatAmount(policy.totalPremium, policy.currency, locale)}</dd>
        </dl>
      </Section>
      <Section title={t('contract.attestation')}>
        {policy.attestation ? (
          <>
            <dl className="portal-facts">
              <dt>{t('contract.attestationNumber')}</dt>
              <dd>{policy.attestation.number}</dd>
              <dt>{t('contract.attestationStatus')}</dt>
              <dd>{t(`contract.attestationStatuses.${policy.attestation.status}`)}</dd>
            </dl>
            <p>
              <a href={policy.attestation.verificationUrl} target="_blank" rel="noopener noreferrer">
                {t('contract.verify')}
              </a>
            </p>
            <p className="portal-hint">{t('contract.verifyHint')}</p>
          </>
        ) : (
          <p>{t('contract.noAttestation')}</p>
        )}
      </Section>
      <Section title={t('contract.documents')}>
        {downloadFailed && (
          <p role="alert" className="portal-error">
            {t('contract.downloadFailed')}
          </p>
        )}
        {policy.documents.length === 0 ? (
          <p>{t('contract.noDocuments')}</p>
        ) : (
          <ul className="portal-documents">
            {policy.documents.map((document) => (
              <li key={document.id}>
                <button
                  type="button"
                  className="portal-link"
                  disabled={downloading !== null}
                  onClick={() => void download(document)}
                >
                  {downloading === document.id ? t('contract.downloading') : t('contract.download', { title: document.title })}
                </button>
              </li>
            ))}
          </ul>
        )}
      </Section>
      <Section title={t('contract.invoices')}>
        <table className="portal-table" aria-label={t('contract.invoices')}>
          <thead>
            <tr>
              <th scope="col">{t('contract.invoiceNumber')}</th>
              <th scope="col">{t('contract.invoiceSubject')}</th>
              <th scope="col">{t('contract.invoiceStatus')}</th>
              <th scope="col">{t('contract.invoiceTotal')}</th>
              <th scope="col">{t('contract.invoicePaidAt')}</th>
            </tr>
          </thead>
          <tbody>
            {policy.invoices.map((invoice) => {
              const notice = invoiceNotice(invoice);
              return (
                <tr key={invoice.number}>
                  <td>{invoice.number}</td>
                  <td>{invoiceSubject(invoice)}</td>
                  <td>
                    {invoiceStatus(invoice)}
                    {notice ? <p className="portal-hint">{notice}</p> : null}
                  </td>
                  <td>{formatAmount(invoice.total, invoice.currency, locale)}</td>
                  <td>{invoice.paidAt ? formatDate(invoice.paidAt, locale) : none}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </Section>
      <Section title={t('contract.payments')}>
        <table className="portal-table" aria-label={t('contract.payments')}>
          <thead>
            <tr>
              <th scope="col">{t('contract.paymentReference')}</th>
              <th scope="col">{t('contract.paymentMethod')}</th>
              <th scope="col">{t('contract.paymentAmount')}</th>
              <th scope="col">{t('contract.paymentDate')}</th>
            </tr>
          </thead>
          <tbody>
            {policy.payments.map((payment) => (
              <tr key={payment.reference}>
                <td>{payment.reference}</td>
                <td>{t(`contract.methods.${payment.method}`, { defaultValue: payment.method })}</td>
                <td>{formatAmount(payment.amount, payment.currency, locale)}</td>
                <td>{formatDate(payment.confirmedAt, locale)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Section>
    </article>
  );
}
