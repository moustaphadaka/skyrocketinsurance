import type { Party } from '@skyrocket/api-client';
import type { Vault } from '@skyrocket/offline';
import { Button, PageHeader, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { dateTime } from '../format';
import { Section } from '../sections';
import { listDrafts, removeDraft, type OfflineDraft } from './drafts';
import { useOffline } from './OfflineContext';
import { useOfflineSync } from './OfflineSync';
import { needsCorrection, SENT_KIND, type SentQuote } from './sync';

/** Nombre de clients récents proposés pour un nouveau devis. */
const RECENT_LIMIT = 10;

type Shown = 'PENDING' | 'TO_CORRECT' | 'PARTIAL';
const TONES: Record<Shown, StatusTone> = { PENDING: 'info', TO_CORRECT: 'warning', PARTIAL: 'neutral' };

function shownStatus(draft: OfflineDraft): Shown {
  return needsCorrection(draft) ? 'TO_CORRECT' : draft.status === 'PARTIAL' ? 'PARTIAL' : 'PENDING';
}

/** Brouillons de l'appareil dans l'ordre d'envoi (saisie la plus ancienne d'abord). */
export function useDrafts() {
  const { vault } = useOffline();
  return useQuery({
    queryKey: ['offline-drafts'],
    queryFn: async () =>
      vault ? (await listDrafts(vault)).sort((a, b) => a.capturedAt.localeCompare(b.capturedAt)) : [],
  });
}

async function sentQuotes(vault: Vault): Promise<SentQuote[]> {
  return (await vault.list<SentQuote>(SENT_KIND)).map(({ value }) => value).sort((a, b) => b.sentAt.localeCompare(a.sentAt));
}

/** Clients dont la fiche est gardée sur l'appareil, les plus récemment lus d'abord. */
async function recentParties(vault: Vault): Promise<Party[]> {
  return (await vault.list<{ party: Party }>('cache'))
    .filter(({ id }) => id.startsWith('party:'))
    .reverse()
    .slice(0, RECENT_LIMIT)
    .map(({ value }) => value.party);
}

/** Brouillons gardés sur l'appareil, devis envoyés depuis 7 jours et clients récents (§8.5, hors-ligne). */
export function DraftsPage() {
  const { t } = useTranslation();
  const { vault, offline } = useOffline();
  const sync = useOfflineSync();
  const kept = useDrafts();
  const sent = useQuery({
    queryKey: ['offline-drafts', 'sent'],
    queryFn: async () => (vault ? sentQuotes(vault) : []),
  });
  const recent = useQuery({
    queryKey: ['offline-drafts', 'recent'],
    queryFn: async () => (vault ? recentParties(vault) : []),
  });

  const notice = offline
    ? t('subscription.offline.drafts.sync.offline')
    : sync.syncing
      ? t('subscription.offline.drafts.sync.running')
      : sync.last?.stopped
        ? t(`subscription.offline.drafts.sync.${sync.last.stopped}`)
        : null;

  return (
    <>
      <PageHeader
        title={t('subscription.offline.drafts.title')}
        subtitle={t('subscription.offline.drafts.subtitle')}
        actions={
          <Button disabled={offline || sync.syncing || !vault} onClick={sync.syncNow}>
            {t('subscription.offline.drafts.syncNow')}
          </Button>
        }
      />
      {notice ? (
        <p role="status" className="subscription-notice">
          {notice}
        </p>
      ) : null}
      {kept.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {kept.data && kept.data.length === 0 ? <p>{t('subscription.offline.drafts.empty')}</p> : null}
      {kept.data && kept.data.length > 0 ? (
        <ul className="subscription-drafts" aria-label={t('subscription.offline.drafts.listLabel')}>
          {kept.data.map((draft) => (
            <li key={draft.id}>
              <DraftRow draft={draft} />
            </li>
          ))}
        </ul>
      ) : null}
      {sent.data && sent.data.length > 0 ? (
        <Section title={t('subscription.offline.drafts.sent')}>
          <ul aria-label={t('subscription.offline.drafts.sent')}>
            {sent.data.map((quote) => (
              <SentRow key={quote.draftId} quote={quote} />
            ))}
          </ul>
        </Section>
      ) : null}
      {recent.data && recent.data.length > 0 ? (
        <Section title={t('subscription.offline.drafts.recent')}>
          <ul>
            {recent.data.map((party) => (
              <li key={party.id}>
                <Link to={`/devis/nouveau?client=${party.id}`}>
                  {t('subscription.offline.drafts.newQuote', { name: party.displayName })}
                </Link>
              </li>
            ))}
          </ul>
        </Section>
      ) : null}
    </>
  );
}

function SentRow({ quote }: { quote: SentQuote }) {
  const { locale } = useTranslation();
  return (
    <li>
      <Link to={`/devis/${quote.quoteId}`}>{quote.quoteNumber}</Link> — {quote.partyName}{' '}
      <span className="subscription-hint">{dateTime(quote.sentAt, locale)}</span>
    </li>
  );
}

function DraftRow({ draft }: { draft: OfflineDraft }) {
  const { t, locale } = useTranslation();
  const { vault } = useOffline();
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const status = shownStatus(draft);
  const remove = useMutation({
    mutationFn: () => removeDraft(vault!, draft.id),
    onSuccess: async () => {
      setConfirming(false);
      await queryClient.invalidateQueries({ queryKey: ['offline-drafts'] });
      await queryClient.invalidateQueries({ queryKey: ['offline-draft', draft.id] });
    },
  });
  return (
    <div className="subscription-draft">
      <p>
        <Link to={`/brouillons/${draft.id}`}>{draft.partyName}</Link>{' '}
        <StatusBadge tone={TONES[status]}>{t(`subscription.offline.drafts.statuses.${status}`)}</StatusBadge>
      </p>
      <p className="subscription-hint">
        {[
          draft.productName,
          t('subscription.offline.drafts.capturedAt', { date: dateTime(draft.capturedAt, locale) }),
          draft.pieces.length > 0 ? t('subscription.offline.drafts.pieces', { count: draft.pieces.length }) : null,
        ]
          .filter(Boolean)
          .join(' · ')}
      </p>
      {confirming ? (
        <div role="alert">
          <p>{t('subscription.offline.drafts.confirmDelete')}</p>
          <Button disabled={remove.isPending} onClick={() => remove.mutate()}>
            {t('subscription.offline.drafts.confirm')}
          </Button>{' '}
          <Button variant="secondary" onClick={() => setConfirming(false)}>
            {t('subscription.offline.drafts.cancel')}
          </Button>
        </div>
      ) : (
        <Button
          variant="secondary"
          aria-label={t('subscription.offline.drafts.delete', { name: draft.partyName })}
          disabled={!vault}
          onClick={() => setConfirming(true)}
        >
          {t('subscription.offline.drafts.deleteShort')}
        </Button>
      )}
    </div>
  );
}
