import type { AcceptanceChannel, Quote, QuotePendingAcceptance, QuoteWithEtag } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { dateTime, messageOf, phone, problemOf } from '../format';
import { OnBehalfButton, useQuoteOnBehalf } from '../onBehalf';
import { Section } from '../sections';

/** Longueur du code d'acceptation (contrat : six chiffres). */
const CODE_LENGTH = 6;

/** Heure (« 10:42 ») au fuseau du navigateur. */
function hour(value: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { timeStyle: 'short' }).format(new Date(value));
}

/** Instant présent, rafraîchi quand `until` est atteint : rend actif un bouton bloqué jusque-là. */
function useNowUntil(until: number): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (until <= now) {
      return undefined;
    }
    const timer = setTimeout(() => setNow(Date.now()), until - now + 50);
    return () => clearTimeout(timer);
  }, [until, now]);
  return now;
}

/**
 * Recueil de l'acceptation du client (devis émis) : envoi d'un code par SMS ou WhatsApp, saisie du code qu'il
 * dicte, puis la trace de l'acceptation (devis accepté).
 */
export function AcceptancePanel({ quote, etag }: QuoteWithEtag) {
  const { t, locale } = useTranslation();
  const acceptance = quote.acceptance;
  const channelName = (channel: string) => t(`subscription.quote.acceptance.channels.${channel}`, { defaultValue: channel });
  return (
    <Section title={t('subscription.quote.acceptance.title')}>
      {quote.status === 'ACCEPTED' && acceptance ? (
        <p className="subscription-accepted">
          {acceptance.method === 'ADMIN_ON_BEHALF'
            ? t('subscription.quote.acceptance.acceptedOnBehalf', {
                date: dateTime(acceptance.acceptedAt, locale),
                user: acceptance.acceptedBy,
                reason: acceptance.onBehalfReason ?? '',
              })
            : t('subscription.quote.acceptance.accepted', {
                date: dateTime(acceptance.acceptedAt, locale),
                channel: channelName(acceptance.channel ?? ''),
                recipient: phone(acceptance.recipient ?? ''),
                user: acceptance.acceptedBy,
              })}
        </p>
      ) : (
        <>
          <AcceptanceForm quote={quote} etag={etag} channelName={channelName} />
          {quote.status === 'ISSUED' && quote._links.acceptOnBehalf ? <AcceptOnBehalf quote={quote} etag={etag} /> : null}
        </>
      )}
    </Section>
  );
}

/** Repli de l'administrateur (lien acceptOnBehalf) : il accepte au nom du client, motif et code personnel. */
function AcceptOnBehalf({ quote, etag }: QuoteWithEtag) {
  const { t } = useTranslation();
  const api = useApi();
  const save = useQuoteOnBehalf(quote.id);
  return (
    <>
      <p className="subscription-hint">{t('subscription.quote.acceptance.onBehalfHelp')}</p>
      <div className="subscription-actions">
        <OnBehalfButton
          label={t('subscription.quote.acceptance.onBehalf')}
          request={{
            title: t('subscription.quote.acceptance.onBehalfTitle'),
            actingFor: quote.party.displayName,
            run: (onBehalf) => save(() => api.acceptQuote(quote.id, etag, { onBehalf })),
          }}
        />
      </div>
    </>
  );
}

type Request = { kind: 'send'; channel: AcceptanceChannel } | { kind: 'accept'; code: string };

function AcceptanceForm({
  quote,
  etag,
  channelName,
}: QuoteWithEtag & { channelName: (channel: string) => string }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const id = useId();
  const channels = quote.acceptanceChannels ?? [];
  const pending: QuotePendingAcceptance | undefined = quote.pendingAcceptance;
  const [chosen, setChosen] = useState<AcceptanceChannel | undefined>(undefined);
  const channel = chosen && channels.includes(chosen) ? chosen : channels[0];
  const [code, setCode] = useState('');
  const [codeError, setCodeError] = useState<string | null>(null);
  const [alert, setAlert] = useState<string | null>(null);
  const now = useNowUntil(pending ? Date.parse(pending.resendAfter) : 0);
  const key = ['quote', quote.id];

  const action = useMutation({
    mutationFn: (request: Request): Promise<QuoteWithEtag> =>
      request.kind === 'send'
        ? api.requestQuoteAcceptance(quote.id, etag, { channel: request.channel })
        : api.acceptQuote(quote.id, etag, { code: request.code }),
    onMutate: () => {
      setAlert(null);
      setCodeError(null);
    },
    onSuccess: (saved) => {
      queryClient.setQueryData(key, saved);
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      setCode('');
    },
    onError: (error) => {
      const problem = problemOf(error);
      void queryClient.invalidateQueries({ queryKey: key });
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      if (problem?.status === 412) {
        setAlert(t('subscription.quote.acceptance.stale'));
        return;
      }
      const onCode = (problem?.status === 400 ? (problem.errors ?? []) : []).filter((item) => item.pointer === '/code');
      if (onCode.length > 0) {
        setCodeError(onCode.map((item) => item.message).join(' '));
      } else if (problem && [409, 429, 503].includes(problem.status)) {
        setAlert(messageOf(error));
      } else {
        setAlert(t('subscription.quote.failed', { message: messageOf(error) }));
      }
    },
  });
  const busy = action.isPending;

  if (quote.status !== 'ISSUED' || quote.acceptanceChannels === undefined) {
    return null;
  }
  if (channels.length === 0) {
    return <p className="subscription-hint">{t('subscription.quote.acceptance.noPhone')}</p>;
  }

  const send = (selected: AcceptanceChannel | undefined) => {
    if (selected) {
      action.mutate({ kind: 'send', channel: selected });
    }
  };
  const accept = (event: FormEvent) => {
    event.preventDefault();
    if (code.length !== CODE_LENGTH) {
      setCodeError(t('subscription.quote.acceptance.codeFormat'));
      return;
    }
    action.mutate({ kind: 'accept', code });
  };
  const describedBy = codeError ? `${id}-hint ${id}-error` : `${id}-hint`;

  return (
    <>
      {pending && quote._links.accept ? (
        <form className="subscription-form" noValidate onSubmit={accept}>
          <p>
            {t('subscription.quote.acceptance.sent', {
              channel: channelName(pending.channel),
              recipient: phone(pending.recipient),
              sentAt: hour(pending.sentAt, locale),
              expiresAt: hour(pending.expiresAt, locale),
            })}
          </p>
          <div className="subscription-field">
            <label>
              {t('subscription.quote.acceptance.codeLabel')}
              <input
                className="subscription-code"
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={CODE_LENGTH}
                value={code}
                onChange={(event) => {
                  setCode(event.target.value.replace(/\D/g, '').slice(0, CODE_LENGTH));
                  setCodeError(null);
                }}
                aria-invalid={codeError !== null}
                aria-describedby={describedBy}
                disabled={busy}
              />
            </label>
            <p id={`${id}-hint`} className="subscription-hint">
              {t('subscription.quote.acceptance.codeHint', { count: pending.attemptsLeft })}
            </p>
            {codeError ? (
              <p id={`${id}-error`} className="subscription-field-error">
                {codeError}
              </p>
            ) : null}
          </div>
          <div className="subscription-actions">
            <Button type="submit" disabled={busy}>
              {t('subscription.quote.acceptance.accept')}
            </Button>
            {quote._links.requestAcceptance ? (
              <Button
                variant="secondary"
                disabled={busy || now < Date.parse(pending.resendAfter)}
                onClick={() => send(pending.channel)}
              >
                {t('subscription.quote.acceptance.resend')}
              </Button>
            ) : null}
          </div>
        </form>
      ) : quote._links.requestAcceptance ? (
        <>
          <p className="subscription-hint">{t('subscription.quote.acceptance.help')}</p>
          <fieldset className="subscription-channels">
            <legend>{t('subscription.quote.acceptance.channel')}</legend>
            {channels.map((candidate) => (
              <label key={candidate} className="subscription-inline">
                <input
                  type="radio"
                  name={`${id}-channel`}
                  value={candidate}
                  checked={candidate === channel}
                  onChange={() => setChosen(candidate)}
                  disabled={busy}
                />
                {channelName(candidate)}
              </label>
            ))}
          </fieldset>
          <div className="subscription-actions">
            <Button disabled={busy} onClick={() => send(channel)}>
              {t('subscription.quote.acceptance.send')}
            </Button>
          </div>
        </>
      ) : null}
      {alert ? (
        <p role="alert" className="subscription-error">
          {alert}
        </p>
      ) : null}
    </>
  );
}

/** Le devis appelle-t-il le panneau d'acceptation : émis avec ses canaux connus, ou accepté. */
export function showsAcceptance(quote: Quote): boolean {
  return (
    (quote.status === 'ISSUED' && (quote.acceptanceChannels !== undefined || quote._links.acceptOnBehalf !== undefined)) ||
    quote.status === 'ACCEPTED'
  );
}
