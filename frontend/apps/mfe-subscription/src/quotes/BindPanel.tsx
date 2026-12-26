import type { Quote } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router';
import { useApi } from '../api';
import { dateTime, day, messageOf, problemOf } from '../format';
import { Section } from '../sections';
import { missingPieces, useQuoteDocuments } from './DocumentsPanel';
import { amountOf, confirmedPayment, useQuotePayments } from './PaymentPanel';

/**
 * Émission (§5.4, ADR-0038) : sur un devis prêt à émettre dont la prime est réglée, l'agent émet le contrat après
 * confirmation ; il arrive sur la page du contrat. Sans paiement confirmé, le panneau n'apparaît pas ; tant qu'une pièce
 * obligatoire du dossier n'est pas validée (ADR-0012), le bouton reste désactivé et la liste des pièces est donnée.
 */
export function BindPanel({ quote, etag }: { quote: Quote; etag: string }) {
  const payments = useQuotePayments(quote.id);
  const paid = confirmedPayment(payments.data);
  if (!quote._links.bind || !paid) {
    return null;
  }
  return <BindContent quote={quote} etag={etag} reference={paid.reference} amount={paid} confirmedAt={paid.confirmedAt} />;
}

function BindContent({
  quote,
  etag,
  reference,
  amount,
  confirmedAt,
}: {
  quote: Quote;
  etag: string;
  reference: string;
  amount: { amount: number; currency: string };
  confirmedAt: string | undefined;
}) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const [alert, setAlert] = useState<string | null>(null);
  const missing = missingPieces(useQuoteDocuments(quote.id).data);
  const bind = useMutation({
    mutationFn: () => api.bindQuote(quote.id, etag),
    onSuccess: async (saved) => {
      queryClient.setQueryData(['policy', saved.policy.id], saved);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['quote', quote.id] }),
        queryClient.invalidateQueries({ queryKey: ['policies'] }),
      ]);
      void navigate(`/contrats/${saved.policy.id}`);
    },
    onError: (error) => {
      setConfirming(false);
      setAlert(
        problemOf(error)?.status === 412
          ? t('subscription.quote.stale')
          : t('subscription.quote.failed', { message: messageOf(error) }),
      );
    },
  });
  return (
    <Section title={t('subscription.quote.bind.title')}>
      <p>
        {t('subscription.quote.bind.paid', {
          reference,
          amount: amountOf(amount, locale),
          date: confirmedAt ? dateTime(confirmedAt, locale) : '',
        })}
      </p>
      <p className="subscription-hint">
        {t('subscription.quote.bind.effective', {
          date: day(quote.effectiveDate, locale),
          months: quote.price?.termMonths ?? 12,
        })}
      </p>
      {missing.length > 0 ? (
        <p className="subscription-hint">
          {t('subscription.quote.bind.documentsMissing', { labels: missing.join(', ') })}
        </p>
      ) : null}
      {alert ? (
        <p role="alert" className="subscription-error">
          {alert}
        </p>
      ) : null}
      {confirming && missing.length === 0 ? (
        <div className="subscription-row">
          <p>{t('subscription.quote.bind.prompt')}</p>
          <Button disabled={bind.isPending} onClick={() => bind.mutate()}>
            {t('subscription.quote.bind.confirm')}
          </Button>{' '}
          <Button variant="ghost" disabled={bind.isPending} onClick={() => setConfirming(false)}>
            {t('subscription.quote.bind.cancel')}
          </Button>
        </div>
      ) : (
        <Button
          disabled={missing.length > 0}
          onClick={() => {
            setAlert(null);
            setConfirming(true);
          }}
        >
          {t('subscription.quote.bind.action')}
        </Button>
      )}
    </Section>
  );
}
