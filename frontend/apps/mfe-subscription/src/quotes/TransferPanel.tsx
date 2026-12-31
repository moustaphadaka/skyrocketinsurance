import type { Quote, QuoteTransfer, QuoteWithEtag } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { dateTime, messageOf, problemOf } from '../format';
import { OnBehalfButton, OnBehalfStep, type OnBehalfRequest, useQuoteOnBehalf } from '../onBehalf';
import { Section } from '../sections';

/** Longueur maximale d'un mot, d'un message ou d'un motif (contrat). */
const MAX_TEXT = 1000;

/** Saisie en cours : mot de transmission, demande ou réponse de complément, motif de refus (au nom de ou non). */
type Mode = 'transfer' | 'request' | 'response' | 'reject' | 'rejectOnBehalf';

/** Champ du corps de chaque saisie, tel que l'API le nomme dans ses erreurs (`/comment`, `/message`, `/reason`). */
const POINTER: Record<Mode, string> = {
  transfer: '/comment',
  request: '/message',
  response: '/message',
  reject: '/reason',
  rejectOnBehalf: '/reason',
};

type Command = { kind: 'claim' } | { kind: Exclude<Mode, 'rejectOnBehalf'>; text: string };

/** Le panneau a quelque chose à montrer : une transmission en cours ou passée, ou un devis à transmettre. */
export function showsTransfer(quote: Quote): boolean {
  return quote.transfer !== undefined || quote._links.transfer !== undefined;
}

/**
 * Transmission du courtier vers l'agent (§5.1 étape 9) : le courtier transmet le devis accepté avec un mot, l'agent
 * prend le dossier en charge, demande un complément ou le refuse avec un motif, le courtier répond au complément.
 */
export function TransferPanel({ quote, etag }: QuoteWithEtag) {
  const { t } = useTranslation();
  const transfer = quote.transfer;
  return (
    <Section title={t('subscription.quote.transfer.title')}>
      {transfer ? <TransferFacts quote={quote} transfer={transfer} /> : null}
      <TransferActions quote={quote} etag={etag} />
    </Section>
  );
}

/** Transmission, échanges dans l'ordre, puis prise en charge ou refus. */
function TransferFacts({ quote, transfer }: { quote: Quote; transfer: QuoteTransfer }) {
  const { t, locale } = useTranslation();
  return (
    <div className="subscription-transfer">
      <p>
        {t('subscription.quote.transfer.transferred', {
          date: dateTime(transfer.transferredAt, locale),
          user: transfer.transferredBy,
        })}
      </p>
      {transfer.comment ? <p>{t('subscription.quote.transfer.comment', { comment: transfer.comment })}</p> : null}
      {transfer.exchanges.length > 0 ? (
        <ol className="subscription-exchanges">
          {transfer.exchanges.map((exchange) => (
            <li key={`${exchange.kind}-${exchange.at}`}>
              {t(`subscription.quote.transfer.exchanges.${exchange.kind}`, {
                user: exchange.by,
                date: dateTime(exchange.at, locale),
                message: exchange.message,
              })}
            </li>
          ))}
        </ol>
      ) : null}
      {quote.status === 'TRANSFERRED' && transfer.complementRequested && quote._links.sendComplement === undefined ? (
        <p className="subscription-hint">{t('subscription.quote.transfer.waiting')}</p>
      ) : null}
      {transfer.claimedBy && transfer.claimedAt ? (
        <p className="subscription-accepted">
          {t('subscription.quote.transfer.claimed', {
            date: dateTime(transfer.claimedAt, locale),
            user: transfer.claimedBy,
          })}
        </p>
      ) : null}
      {transfer.rejectedBy && transfer.rejectedAt ? (
        <p className="subscription-referral">
          {t('subscription.quote.transfer.rejected', {
            date: dateTime(transfer.rejectedAt, locale),
            user: transfer.rejectedBy,
            reason: transfer.reason ?? '',
          })}
        </p>
      ) : null}
    </div>
  );
}

/** Actions permises par les liens du devis, pour l'appelant. */
function TransferActions({ quote, etag }: QuoteWithEtag) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const id = useId();
  const links = quote._links;
  const initial: Mode | null = links.transfer ? 'transfer' : links.sendComplement ? 'response' : null;
  const [chosen, setChosen] = useState<Mode | null>(null);
  const mode = chosen ?? initial;
  const [text, setText] = useState('');
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [alert, setAlert] = useState<string | null>(null);
  const [dialog, setDialog] = useState<OnBehalfRequest | null>(null);
  const saveOnBehalf = useQuoteOnBehalf(quote.id);
  const key = ['quote', quote.id];

  const action = useMutation({
    mutationFn: (command: Command): Promise<QuoteWithEtag> => {
      switch (command.kind) {
        case 'claim':
          return api.claimQuoteTransfer(quote.id, etag);
        case 'transfer':
          return api.transferQuote(quote.id, etag, command.text === '' ? undefined : command.text);
        case 'request':
          return api.requestQuoteComplement(quote.id, etag, command.text);
        case 'response':
          return api.sendQuoteComplement(quote.id, etag, command.text);
        case 'reject':
          return api.rejectQuoteTransfer(quote.id, etag, command.text);
      }
    },
    onMutate: () => {
      setAlert(null);
      setFieldError(null);
    },
    onSuccess: (saved) => {
      queryClient.setQueryData(key, saved);
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      setText('');
      setChosen(null);
    },
    onError: (error, command) => {
      const problem = problemOf(error);
      void queryClient.invalidateQueries({ queryKey: key });
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      if (problem?.status === 412) {
        setAlert(t('subscription.quote.transfer.stale'));
        return;
      }
      const pointer = command.kind === 'claim' ? undefined : POINTER[command.kind];
      const onField = (problem?.status === 400 ? (problem.errors ?? []) : []).filter((item) => item.pointer === pointer);
      if (onField.length > 0) {
        setFieldError(onField.map((item) => item.message).join(' '));
      } else if (problem && [403, 409].includes(problem.status)) {
        setAlert(messageOf(error));
      } else {
        setAlert(t('subscription.quote.failed', { message: messageOf(error) }));
      }
    },
  });
  const busy = action.isPending;
  const canHandle =
    links.claimTransfer ||
    links.requestComplement ||
    links.rejectTransfer ||
    links.claimTransferOnBehalf ||
    links.rejectTransferOnBehalf;
  const actingFor = t('subscription.onBehalf.who.UNDERWRITER');
  if (!mode && !canHandle) {
    return alert ? <p role="alert">{alert}</p> : null;
  }

  const submit = () => {
    if (!mode) {
      return;
    }
    const value = text.trim();
    if (value === '' && mode !== 'transfer') {
      setFieldError(t(`subscription.quote.transfer.required.${mode}`));
      return;
    }
    if (mode === 'rejectOnBehalf') {
      setDialog({
        title: t('subscription.quote.transfer.rejectOnBehalfTitle'),
        actingFor,
        run: async (onBehalf) => {
          await saveOnBehalf(() => api.rejectQuoteTransfer(quote.id, etag, value, onBehalf));
          setText('');
          setChosen(null);
        },
      });
      return;
    }
    action.mutate({ kind: mode, text: value });
  };
  const back = () => {
    setChosen(null);
    setText('');
    setFieldError(null);
  };
  const describedBy = [mode === 'transfer' ? `${id}-hint` : null, fieldError ? `${id}-error` : null]
    .filter(Boolean)
    .join(' ');

  return (
    <>
      {mode === 'transfer' ? <p className="subscription-hint">{t('subscription.quote.transfer.help')}</p> : null}
      {mode ? (
        <form
          className="subscription-form"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            submit();
          }}
        >
          <div className="subscription-field">
            <label>
              {t(`subscription.quote.transfer.labels.${mode}`)}
              <textarea
                rows={3}
                maxLength={MAX_TEXT}
                value={text}
                onChange={(event) => {
                  setText(event.target.value);
                  setFieldError(null);
                }}
                aria-invalid={fieldError !== null}
                aria-describedby={describedBy === '' ? undefined : describedBy}
              />
            </label>
            {mode === 'transfer' ? (
              <p id={`${id}-hint`} className="subscription-hint">
                {t('subscription.quote.transfer.commentHint')}
              </p>
            ) : null}
            {fieldError ? (
              <p id={`${id}-error`} className="subscription-field-error">
                {fieldError}
              </p>
            ) : null}
          </div>
          <div className="subscription-actions">
            <Button type="submit" disabled={busy}>
              {t(`subscription.quote.transfer.submit.${mode}`)}
            </Button>
            {chosen ? (
              <Button variant="ghost" onClick={back}>
                {t('subscription.quote.transfer.back')}
              </Button>
            ) : null}
          </div>
        </form>
      ) : (
        <div className="subscription-actions">
          {links.claimTransfer ? (
            <Button disabled={busy} onClick={() => action.mutate({ kind: 'claim' })}>
              {t('subscription.quote.transfer.claim')}
            </Button>
          ) : null}
          {links.requestComplement ? (
            <Button variant="secondary" disabled={busy} onClick={() => setChosen('request')}>
              {t('subscription.quote.transfer.askComplement')}
            </Button>
          ) : null}
          {links.rejectTransfer ? (
            <Button variant="secondary" disabled={busy} onClick={() => setChosen('reject')}>
              {t('subscription.quote.transfer.reject')}
            </Button>
          ) : null}
          {links.claimTransferOnBehalf ? (
            <OnBehalfButton
              label={t('subscription.quote.transfer.claimOnBehalf')}
              disabled={busy}
              request={{
                title: t('subscription.quote.transfer.claimOnBehalfTitle'),
                actingFor,
                run: (onBehalf) => saveOnBehalf(() => api.claimQuoteTransfer(quote.id, etag, onBehalf)),
              }}
            />
          ) : null}
          {links.rejectTransferOnBehalf ? (
            <Button variant="secondary" disabled={busy} onClick={() => setChosen('rejectOnBehalf')}>
              {t('subscription.quote.transfer.rejectOnBehalf')}
            </Button>
          ) : null}
        </div>
      )}
      <OnBehalfStep request={dialog} onClose={() => setDialog(null)} />
      {alert ? <p role="alert">{alert}</p> : null}
    </>
  );
}
