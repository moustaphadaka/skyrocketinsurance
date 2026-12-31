import type { QuoteHistoryEntry } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { dateTime, messageOf } from '../format';
import { Section } from '../sections';
import { QuoteTable } from './QuoteTable';

/** Faits journalisés d'une révision du devis, dans l'ordre : action, auteur, date. */
export function QuoteHistory({ quoteId }: { quoteId: string }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const history = useQuery({ queryKey: ['quotes', 'history', quoteId], queryFn: () => api.getQuoteHistory(quoteId) });
  return (
    <Section title={t('subscription.quote.history.title')}>
      {history.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(history.error) })}
        </p>
      ) : null}
      {history.data && history.data.items.length === 0 ? <p>{t('subscription.quote.history.empty')}</p> : null}
      {history.data && history.data.items.length > 0 ? (
        <table className="subscription-table" aria-label={t('subscription.quote.history.title')}>
          <thead>
            <tr>
              <th scope="col">{t('subscription.quote.history.columns.date')}</th>
              <th scope="col">{t('subscription.quote.history.columns.action')}</th>
              <th scope="col">{t('subscription.quote.history.columns.actor')}</th>
            </tr>
          </thead>
          <tbody>
            {history.data.items.map((entry) => (
              <tr key={entry.sequence}>
                <td>{dateTime(entry.occurredAt, locale)}</td>
                <td>{t(`subscription.quote.history.actions.${entry.action}`)}</td>
                <td>
                  {entry.actorName}
                  <OnBehalfNote details={entry.details} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </Section>
  );
}

/**
 * Trace d'une action faite au nom d'une autre personne (ADR-0049) : au nom de qui, pourquoi, et si le contrôle à
 * quatre yeux a été levé.
 */
function OnBehalfNote({ details }: { details: QuoteHistoryEntry['details'] }) {
  const { t } = useTranslation();
  if (details['onBehalf'] !== true) {
    return null;
  }
  const role = typeof details['onBehalfOf'] === 'string' ? details['onBehalfOf'] : '';
  const reason = typeof details['onBehalfReason'] === 'string' ? details['onBehalfReason'] : '';
  const of = t(`subscription.onBehalf.of.${role}`, { defaultValue: role });
  const lifted = details['fourEyesLifted'] === true ? ` ${t('subscription.quote.history.fourEyesLifted')}` : '';
  return (
    <>
      {' '}
      <span className="subscription-on-behalf">
        {t('subscription.quote.history.onBehalf', { of, reason })}
        {lifted}
      </span>
    </>
  );
}

/** Toutes les révisions du numéro, la plus récente d'abord ; celle affichée est marquée. */
export function QuoteRevisions({ quoteId }: { quoteId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const revisions = useQuery({ queryKey: ['quotes', 'revisions', quoteId], queryFn: () => api.getQuoteRevisions(quoteId) });
  return (
    <Section title={t('subscription.quote.revisions.title')}>
      {revisions.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(revisions.error) })}
        </p>
      ) : null}
      {revisions.data ? (
        <QuoteTable
          items={revisions.data.items}
          label={t('subscription.quote.revisions.title')}
          showParty={false}
          current={quoteId}
        />
      ) : null}
    </Section>
  );
}
