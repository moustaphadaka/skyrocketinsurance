import type { Policy, PolicyDocument } from '@skyrocket/api-client';
import { Button, MoneyText, PageHeader, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useApi } from '../api';
import { dateTime, day, messageOf } from '../format';
import { Facts, Section } from '../sections';
import { coverageName, planName, policyTone } from '../quotes/labels';
import { AttestationPanel } from './AttestationPanel';
import { annulmentOf, cancellationOf, PolicyHistory, PolicyManagement, usePolicyTransactions } from './PolicyManagement';

/**
 * Page d'un contrat (/contrats/:id) : contrat, période, attestation, gestion (suspension, remise en vigueur,
 * résiliation), historique, prime, quittances et documents à télécharger.
 */
/** Types de document que cet écran sait nommer. */
const DOCUMENT_KINDS: readonly PolicyDocument['kind'][] = [
  'POLICY_SCHEDULE',
  'INVOICE',
  'ATTESTATION',
  'ENDORSEMENT',
  'POLICY_SCHEDULE_DUPLICATE',
  'ATTESTATION_DUPLICATE',
];

export function PolicyPage() {
  const { id = '' } = useParams();
  const { t } = useTranslation();
  const api = useApi();
  const loaded = useQuery({ queryKey: ['policy', id], queryFn: () => api.getPolicy(id) });
  if (loaded.isLoading) {
    return <p role="status">{t('subscription.loading')}</p>;
  }
  if (loaded.isError || !loaded.data) {
    return (
      <p role="alert" className="subscription-error">
        {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
      </p>
    );
  }
  return <PolicyView policy={loaded.data.policy} etag={loaded.data.etag} />;
}

function PolicyView({ policy, etag }: { policy: Policy; etag: string }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const offer = useQuery({
    queryKey: ['offer', policy.product.code, policy.product.version],
    queryFn: () => api.getProductOffer(policy.product.code, policy.product.version),
  });
  const transactions = usePolicyTransactions(policy.id).data?.items;
  // Une annulation efface le contrat depuis son début : elle prime sur une résiliation enregistrée avant elle.
  const annulment = annulmentOf(transactions);
  const cancellation = annulment ? undefined : cancellationOf(transactions);
  const [notice, setNotice] = useState<string | null>(null);
  return (
    <>
      <p>
        <Link to={`/clients/${policy.party.id}`}>{t('subscription.policy.back')}</Link>
      </p>
      <PageHeader
        title={t('subscription.policy.title', { number: policy.number })}
        subtitle={`${policy.party.displayName} · ${policy.product.name} (${policy.product.version})`}
      />
      <p className="subscription-quote-status subscription-policy-status">
        <StatusBadge tone={policyTone(policy.status)}>{t(`subscription.policy.statuses.${policy.status}`)}</StatusBadge>{' '}
        {annulment ? (
          <>
            <strong>{t('subscription.policy.voidFrom', { date: day(annulment.effectiveOn, locale) })}</strong>{' '}
          </>
        ) : null}
        {cancellation ? (
          <>
            <strong>{t('subscription.policy.cancelledFrom', { date: day(cancellation.effectiveOn, locale) })}</strong>{' '}
          </>
        ) : null}
        <span className="subscription-hint">
          {t('subscription.policy.issued', { date: dateTime(policy.issuedAt, locale), user: policy.issuedBy })}
        </span>
      </p>
      <p role="status" className="subscription-hint">
        {notice}
      </p>
      <Section title={t('subscription.policy.contract')}>
        <Facts
          facts={[
            [t('subscription.policy.number'), policy.number],
            [t('subscription.policy.quote'), <Link to={`/devis/${policy.quote.id}`}>{policy.quote.reference}</Link>],
            [t('subscription.policy.client'), <Link to={`/clients/${policy.party.id}`}>{policy.party.displayName}</Link>],
            [t('subscription.policy.product'), `${policy.product.name} (${policy.product.version})`],
            [t('subscription.policy.plan'), planName(offer.data, policy.plan)],
            [
              t('subscription.policy.options'),
              policy.options.length > 0 ? policy.options.map((code) => coverageName(offer.data, code)).join(', ') : undefined,
            ],
          ]}
        />
      </Section>
      <Section title={t('subscription.policy.period')}>
        <Facts
          facts={[
            [t('subscription.policy.startsAt'), dateTime(policy.startsAt, locale)],
            [t('subscription.policy.endsOn'), day(policy.endsOn, locale)],
            [t('subscription.policy.term'), t('subscription.policy.months', { count: policy.termMonths })],
          ]}
        />
      </Section>
      <AttestationPanel policyId={policy.id} />
      <PolicyManagement policy={policy} etag={etag} onRecorded={setNotice} />
      <PolicyHistory policyId={policy.id} />
      <Section title={t('subscription.policy.premium')}>
        <Facts
          facts={[
            [t('subscription.quote.price.netPremium'), <MoneyText money={policy.premium.netPremium} locale={locale} />],
            [t('subscription.quote.price.policyFee'), <MoneyText money={policy.premium.policyFee} locale={locale} />],
            [t('subscription.policy.taxes'), <MoneyText money={policy.premium.taxes} locale={locale} />],
            [t('subscription.quote.price.rounding'), <MoneyText money={policy.premium.rounding} locale={locale} />],
            [t('subscription.quote.price.total'), <MoneyText money={policy.premium.total} locale={locale} />],
          ]}
        />
      </Section>
      <Invoices policy={policy} />
      <Documents policy={policy} />
    </>
  );
}

function Invoices({ policy }: { policy: Policy }) {
  const { t, locale } = useTranslation();
  return (
    <Section title={t('subscription.policy.invoices')}>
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
          </tr>
        </thead>
        <tbody>
          {policy.invoices.map((invoice) => (
            <tr key={invoice.id}>
              <th scope="row">{invoice.number}</th>
              <td>
                {t('subscription.policy.invoice.instalmentOf', {
                  instalment: invoice.instalment,
                  instalments: invoice.instalments,
                })}
              </td>
              <td>{day(invoice.dueDate, locale)}</td>
              <td>
                <MoneyText money={invoice.total} locale={locale} />
              </td>
              <td>
                <StatusBadge tone="success">{t(`subscription.policy.invoice.statuses.${invoice.status}`)}</StatusBadge>
              </td>
              <td>{invoice.paymentMethod ? t(`subscription.quote.payment.methods.${invoice.paymentMethod}`) : t('subscription.none')}</td>
              <td>{invoice.paymentReference ?? t('subscription.none')}</td>
              <td>{invoice.paidAt ? dateTime(invoice.paidAt, locale) : t('subscription.none')}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </Section>
  );
}

function Documents({ policy }: { policy: Policy }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const [busy, setBusy] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  // Un type de document que cet écran ne connaît pas encore s'affiche tel quel plutôt qu'en clé de traduction.
  const kind = (document: PolicyDocument) => (DOCUMENT_KINDS.includes(document.kind) ? t(`subscription.policy.kinds.${document.kind}`) : document.kind);

  async function download(document: PolicyDocument) {
    setBusy(document.id);
    setFailed(false);
    try {
      const pdf = await api.policyDocument(policy.id, document.id);
      const url = URL.createObjectURL(pdf);
      const link = window.document.createElement('a');
      link.href = url;
      link.download = document.fileName;
      link.click();
      URL.revokeObjectURL(url);
    } catch {
      setFailed(true);
    } finally {
      setBusy(null);
    }
  }

  return (
    <Section title={t('subscription.policy.documents')}>
      {failed ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.downloadFailed')}
        </p>
      ) : null}
      <ul className="subscription-list">
        {policy.documents.map((document) => (
          <li key={document.id}>
            <strong>{kind(document)}</strong> · {document.fileName} ·{' '}
            {t('subscription.policy.size', {
              size: new Intl.NumberFormat(locale, { maximumFractionDigits: 0 }).format(Math.ceil(document.size / 1024)),
            })}{' '}
            <Button
              variant="secondary"
              disabled={busy !== null}
              aria-label={t('subscription.policy.download', { name: kind(document) })}
              onClick={() => void download(document)}
            >
              {t('subscription.policy.downloadAction')}
            </Button>
          </li>
        ))}
      </ul>
    </Section>
  );
}
