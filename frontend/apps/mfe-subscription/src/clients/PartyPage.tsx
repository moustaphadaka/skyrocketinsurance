import type {
  ConsentChannel,
  ConsentPurpose,
  MessageStatus,
  Party,
  PartyConsent,
  PartyMessage,
  PartyWithEtag,
} from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useApi } from '../api';
import { dateTime, day, messageOf, phone, problemOf } from '../format';
import { keptRead } from '../offline/offline-cache';
import { useOffline } from '../offline/OfflineContext';
import { PartyPolicies } from '../policies/PolicyListPage';
import { PartyQuotes } from '../quotes/QuoteListPage';
import { Facts, Section } from '../sections';
import { kycTone } from './labels';

const PURPOSES: readonly ConsentPurpose[] = ['DATA_PROCESSING', 'MARKETING', 'AUTOMATED_DOCUMENT_PROCESSING'];
const CHANNELS: readonly ConsentChannel[] = ['ASSISTED', 'PAPER', 'ONLINE'];

function Identity({ party }: { party: Party }) {
  const { t, locale } = useTranslation();
  const person = party.person;
  const organization = party.organization;
  return (
    <Section title={t('subscription.party.identity')}>
      <Facts
        facts={[
          [t('subscription.party.fields.firstName'), person?.firstName],
          [t('subscription.party.fields.lastName'), person?.lastName],
          [t('subscription.party.fields.birthDate'), person?.birthDate ? day(person.birthDate, locale) : undefined],
          [t('subscription.party.fields.gender'), person?.gender ? t(`subscription.party.genders.${person.gender}`) : undefined],
          [t('subscription.party.fields.legalName'), organization?.legalName],
          [t('subscription.party.fields.legalForm'), organization?.legalForm],
          [t('subscription.party.fields.language'), t(`subscription.party.languages.${party.preferredLanguage}`)],
          [t('subscription.party.fields.channel'), t(`subscription.party.channels.${party.preferredChannel}`)],
        ]}
      />
    </Section>
  );
}

function Contacts({ party }: { party: Party }) {
  const { t } = useTranslation();
  return (
    <Section title={t('subscription.party.contacts')}>
      <ul className="subscription-list">
        {party.contacts.map((contact) => (
          <li key={`${contact.kind}-${contact.value}`}>
            {contact.kind === 'PHONE' ? phone(contact.value) : contact.value}{' '}
            {contact.primary ? <StatusBadge tone="info">{t('subscription.party.primary')}</StatusBadge> : null}{' '}
            {contact.whatsapp ? <StatusBadge>{t('subscription.party.whatsapp')}</StatusBadge> : null}
          </li>
        ))}
      </ul>
    </Section>
  );
}

function Identifiers({ party }: { party: Party }) {
  const { t, locale } = useTranslation();
  const today = new Date().toISOString().slice(0, 10);
  return (
    <Section title={t('subscription.party.identifiers')}>
      {party.identifiers.length === 0 ? (
        <p>{t('subscription.party.noIdentifier')}</p>
      ) : (
        <ul className="subscription-list">
          {party.identifiers.map((identifier) => (
            <li key={`${identifier.type}-${identifier.country}-${identifier.value}`}>
              {t(`subscription.identifierTypes.${identifier.type}`)} ({identifier.country}) : {identifier.value}
              {identifier.validUntil ? (
                <>
                  {' — '}
                  {t('subscription.party.validUntil', { date: day(identifier.validUntil, locale) })}{' '}
                  {identifier.validUntil < today ? (
                    <StatusBadge tone="danger">{t('subscription.party.expired')}</StatusBadge>
                  ) : null}
                </>
              ) : null}
            </li>
          ))}
        </ul>
      )}
    </Section>
  );
}

function Address({ party }: { party: Party }) {
  const { t } = useTranslation();
  const address = party.address;
  return (
    <Section title={t('subscription.party.address')}>
      {address ? (
        <Facts
          facts={[
            [t('subscription.party.fields.division'), address.divisionCode],
            [t('subscription.party.fields.line'), address.line],
            [
              t('subscription.party.fields.gps'),
              address.latitude !== undefined && address.longitude !== undefined
                ? `${address.latitude}, ${address.longitude}`
                : undefined,
            ],
            [t('subscription.party.fields.plusCode'), address.plusCode],
          ]}
        />
      ) : (
        <p>{t('subscription.party.noAddress')}</p>
      )}
    </Section>
  );
}

function Kyc({ party }: { party: Party }) {
  const { t } = useTranslation();
  return (
    <Section title={t('subscription.party.kyc')}>
      <p>
        <StatusBadge tone={kycTone(party.kycLevel)}>{t(`subscription.kyc.levels.${party.kycLevel}`)}</StatusBadge>{' '}
        {t(`subscription.kyc.explanations.${party.kycLevel}`)}
      </p>
    </Section>
  );
}

/** Consentements en vigueur (un par finalité, recueilli ou non), action Accorder ou Retirer, et historique. */
function Consents({ party, etag }: { party: Party; etag: string }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [channel, setChannel] = useState<ConsentChannel>('ASSISTED');
  const [notice, setNotice] = useState<{ kind: 'success' | 'error'; text: string } | null>(null);
  const record = useMutation({
    mutationFn: ({ purpose, granted }: { purpose: ConsentPurpose; granted: boolean }) =>
      api.addPartyConsent(party.id, { purpose, granted, channel }, etag),
    onSuccess: (result: PartyWithEtag) => {
      queryClient.setQueryData(['party', party.id], result);
      setNotice({ kind: 'success', text: t('subscription.consents.recorded') });
    },
    onError: (error) => {
      if (problemOf(error)?.status === 412) {
        void queryClient.invalidateQueries({ queryKey: ['party', party.id] });
        setNotice({ kind: 'error', text: t('subscription.consents.stale') });
      } else {
        setNotice({ kind: 'error', text: t('subscription.consents.failed', { message: messageOf(error) }) });
      }
    },
  });
  const current = new Map<ConsentPurpose, PartyConsent>(party.consents.current.map((consent) => [consent.purpose, consent]));

  return (
    <Section title={t('subscription.consents.title')}>
      <label className="subscription-field subscription-inline">
        {t('subscription.consents.channel')}
        <select value={channel} onChange={(event) => setChannel(event.target.value as ConsentChannel)}>
          {CHANNELS.map((value) => (
            <option key={value} value={value}>
              {t(`subscription.consents.channels.${value}`)}
            </option>
          ))}
        </select>
      </label>
      {notice ? (
        <p role={notice.kind === 'success' ? 'status' : 'alert'} className={`subscription-${notice.kind}`}>
          {notice.text}
        </p>
      ) : null}
      <table className="subscription-table" aria-label={t('subscription.consents.current')}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.consents.columns.purpose')}</th>
            <th scope="col">{t('subscription.consents.columns.state')}</th>
            <th scope="col">{t('subscription.consents.columns.recordedAt')}</th>
            <th scope="col">{t('subscription.consents.columns.action')}</th>
          </tr>
        </thead>
        <tbody>
          {PURPOSES.map((purpose) => {
            const consent = current.get(purpose);
            return (
              <tr key={purpose}>
                <th scope="row">{t(`subscription.consents.purposes.${purpose}`)}</th>
                <td>
                  {consent === undefined ? (
                    <StatusBadge tone="warning">{t('subscription.consents.missing')}</StatusBadge>
                  ) : (
                    <StatusBadge tone={consent.granted ? 'success' : 'neutral'}>
                      {t(consent.granted ? 'subscription.consents.granted' : 'subscription.consents.refused')}
                    </StatusBadge>
                  )}
                </td>
                <td>{consent ? dateTime(consent.recordedAt, locale) : t('subscription.none')}</td>
                <td>
                  <Button
                    variant="secondary"
                    disabled={record.isPending}
                    onClick={() => {
                      setNotice(null);
                      record.mutate({ purpose, granted: !consent?.granted });
                    }}
                  >
                    {t(consent?.granted ? 'subscription.consents.withdraw' : 'subscription.consents.grant')}
                  </Button>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
      <table className="subscription-table" aria-label={t('subscription.consents.history')}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.consents.columns.recordedAt')}</th>
            <th scope="col">{t('subscription.consents.columns.purpose')}</th>
            <th scope="col">{t('subscription.consents.columns.state')}</th>
            <th scope="col">{t('subscription.consents.columns.channel')}</th>
            <th scope="col">{t('subscription.consents.columns.recordedBy')}</th>
          </tr>
        </thead>
        <tbody>
          {party.consents.history.map((consent, index) => (
            <tr key={`${consent.recordedAt}-${consent.purpose}-${index}`}>
              <td>{dateTime(consent.recordedAt, locale)}</td>
              <td>{t(`subscription.consents.purposes.${consent.purpose}`)}</td>
              <td>{t(consent.granted ? 'subscription.consents.granted' : 'subscription.consents.refused')}</td>
              <td>{t(`subscription.consents.channels.${consent.channel}`)}</td>
              <td>{consent.recordedBy}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </Section>
  );
}

const MESSAGE_TONES: Record<MessageStatus, StatusTone> = {
  QUEUED: 'neutral',
  SENT: 'info',
  DELIVERED: 'success',
  READ: 'success',
  FAILED: 'danger',
  FALLBACK: 'warning',
};

/** Dernier horodatage connu d'un message : lu, remis, en échec, envoyé, sinon mis en file. */
function lastEvent(message: PartyMessage): string {
  return message.readAt ?? message.deliveredAt ?? message.failedAt ?? message.sentAt ?? message.createdAt;
}

/** SMS et WhatsApp envoyés au client, du plus récent au plus ancien (50 derniers), relus à chaque ouverture. */
function PartyMessages({ partyId }: { partyId: string }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  // Les messages partent et changent d'état sans que l'écran agisse : relus à chaque ouverture de la fiche.
  const loaded = useQuery({
    queryKey: ['party-messages', partyId],
    queryFn: () => api.listPartyMessages(partyId, { limit: 50 }),
    staleTime: 0,
  });
  const items = loaded.data?.items ?? [];
  return (
    <Section title={t('subscription.messages.title')}>
      {loaded.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {loaded.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
        </p>
      ) : null}
      {loaded.isSuccess && items.length === 0 ? <p>{t('subscription.messages.none')}</p> : null}
      {items.length > 0 ? (
        <table className="subscription-table" aria-label={t('subscription.messages.title')}>
          <thead>
            <tr>
              <th scope="col">{t('subscription.messages.columns.date')}</th>
              <th scope="col">{t('subscription.messages.columns.channel')}</th>
              <th scope="col">{t('subscription.messages.columns.subject')}</th>
              <th scope="col">{t('subscription.messages.columns.recipient')}</th>
              <th scope="col">{t('subscription.messages.columns.status')}</th>
              <th scope="col">{t('subscription.messages.columns.text')}</th>
            </tr>
          </thead>
          <tbody>
            {items.map((message) => (
              <tr key={message.id}>
                <td>{dateTime(message.createdAt, locale)}</td>
                <td>
                  {t(`subscription.party.channels.${message.channel}`)}
                  {message.fallbackOf ? <div className="subscription-hint">{t('subscription.messages.fallbackOf')}</div> : null}
                </td>
                <td>
                  {message.template
                    ? t(`subscription.messages.templates.${message.template}`, { defaultValue: message.template })
                    : t('subscription.none')}
                </td>
                <td>{message.recipient}</td>
                <td>
                  <StatusBadge tone={MESSAGE_TONES[message.status]}>{t(`subscription.messages.statuses.${message.status}`)}</StatusBadge>
                  <div className="subscription-hint">{dateTime(lastEvent(message), locale)}</div>
                </td>
                <td>
                  {message.text ?? <em>{t('subscription.messages.redacted')}</em>}
                  {message.error ? (
                    <div className="subscription-error">{t('subscription.messages.error', { error: message.error })}</div>
                  ) : null}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </Section>
  );
}

/** Fiche d'un client : identité, contacts, pièces, adresse, KYC expliqué, consentements et messages envoyés. */
export function PartyPage() {
  const { t, locale } = useTranslation();
  const api = useApi();
  const { id = '' } = useParams();
  const { vault, offline } = useOffline();
  // Gardée sur l'appareil : un devis pourra être saisi hors ligne pour ce client.
  const loaded = useQuery({
    queryKey: ['party', id],
    queryFn: () => keptRead(vault, `party:${id}`, offline, () => api.getParty(id)),
  });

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
  const { party, etag } = loaded.data;
  const audit = party.updatedAt && party.updatedBy
    ? t('subscription.party.updatedBy', { date: dateTime(party.updatedAt, locale), user: party.updatedBy })
    : t('subscription.party.createdBy', { date: dateTime(party.createdAt, locale), user: party.createdBy });
  return (
    <>
      <p>
        <Link to="/clients">{t('subscription.party.back')}</Link>
      </p>
      <PageHeader
        title={party.displayName}
        subtitle={audit}
        actions={
          <>
            <Link className="sr-button" to={`/devis/nouveau?client=${party.id}`}>
              {t('subscription.party.newQuote')}
            </Link>{' '}
            <Link className="sr-button" data-variant="secondary" to={`/clients/${party.id}/modifier`}>
              {t('subscription.party.edit')}
            </Link>
          </>
        }
      />
      <div className="subscription-grid">
        <Identity party={party} />
        <Kyc party={party} />
        <Contacts party={party} />
        <Identifiers party={party} />
        <Address party={party} />
      </div>
      <Consents party={party} etag={etag} />
      <PartyQuotes partyId={party.id} />
      <PartyPolicies partyId={party.id} />
      <PartyMessages partyId={party.id} />
    </>
  );
}
