import { PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useParams } from 'react-router';
import { dateTime, day } from '../format';
import { Facts, Section } from '../sections';
import { getDraft } from './drafts';
import { useOffline } from './OfflineContext';

/** Brouillon de devis gardé sur l'appareil : ce qui a été saisi, et quand il partira. */
export function DraftPage() {
  const { t, locale } = useTranslation();
  const { id = '' } = useParams();
  const { vault } = useOffline();
  const kept = useQuery({
    queryKey: ['offline-draft', id],
    queryFn: async () => (vault ? ((await getDraft(vault, id)) ?? null) : null),
    networkMode: 'always',
  });

  if (kept.isLoading) {
    return <p role="status">{t('subscription.loading')}</p>;
  }
  const draft = kept.data;
  if (!draft) {
    return (
      <>
        <PageHeader title={t('subscription.offline.draft.title')} />
        <p>{t('subscription.offline.draft.notFound')}</p>
      </>
    );
  }
  return (
    <>
      <PageHeader title={t('subscription.offline.draft.title')} subtitle={draft.partyName} />
      <p role="status" className="subscription-notice">
        {t(`subscription.offline.draft.statuses.${draft.status}`)}
      </p>
      <Section title={t('subscription.offline.draft.summary')}>
        <Facts
          facts={[
            [t('subscription.offline.draft.client'), draft.partyName],
            [t('subscription.offline.draft.product'), draft.productName],
            [t('subscription.offline.draft.plan'), draft.draft.plan],
            [t('subscription.offline.draft.effectiveDate'), draft.draft.effectiveDate ? day(draft.draft.effectiveDate, locale) : undefined],
            [t('subscription.offline.draft.capturedAt'), dateTime(draft.capturedAt, locale)],
          ]}
        />
      </Section>
    </>
  );
}
