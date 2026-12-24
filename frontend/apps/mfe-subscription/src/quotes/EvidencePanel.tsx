import type { EvidenceStep } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { dateTime, messageOf } from '../format';
import { Section } from '../sections';

/** Caractères de l'empreinte SHA-256 d'un document montrés à l'écran. */
const HASH_PREFIX = 12;

/**
 * Dossier de preuve de l'acceptation : intégrité recalculée par le serveur, étapes chaînées dans l'ordre (heure,
 * auteur, documents et leur empreinte, adresse IP et appareil), clé du cachet.
 */
export function EvidencePanel({ quoteId }: { quoteId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const file = useQuery({ queryKey: ['quotes', 'evidence', quoteId], queryFn: () => api.getQuoteEvidence(quoteId) });
  const data = file.data;
  return (
    <Section title={t('subscription.quote.evidence.title')}>
      {file.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {file.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(file.error) })}
        </p>
      ) : null}
      {data ? (
        <>
          {data.integrity.verified ? (
            <p className="subscription-evidence-ok">{t('subscription.quote.evidence.verified')}</p>
          ) : (
            <p className="subscription-error">
              {data.integrity.brokenAt === undefined
                ? t('subscription.quote.evidence.broken')
                : t('subscription.quote.evidence.brokenAt', { step: data.integrity.brokenAt })}
            </p>
          )}
          <ol className="subscription-evidence">
            {data.steps.map((step) => (
              <StepItem key={step.sequence} step={step} />
            ))}
          </ol>
          <p className="subscription-hint">
            {t('subscription.quote.evidence.seal', { algorithm: data.seal.algorithm, keyId: data.seal.keyId })}
          </p>
        </>
      ) : null}
    </Section>
  );
}

function StepItem({ step }: { step: EvidenceStep }) {
  const { t, locale } = useTranslation();
  return (
    <li aria-label={t('subscription.quote.evidence.step', { sequence: step.sequence })}>
      <h3>{t(`subscription.quote.evidence.steps.${step.step}`, { defaultValue: step.step })}</h3>
      <p className="subscription-hint">
        {t('subscription.quote.evidence.when', { date: dateTime(step.occurredAt, locale), user: step.actorName })}
      </p>
      {step.documents.length > 0 ? (
        <ul>
          {step.documents.map((document) => (
            <li key={document.kind}>
              {document.title} · <code>{document.sha256.slice(0, HASH_PREFIX)}</code>
            </li>
          ))}
        </ul>
      ) : null}
      {step.ip ? <p className="subscription-hint">{t('subscription.quote.evidence.ip', { ip: step.ip })}</p> : null}
      {step.userAgent ? (
        <p className="subscription-hint">{t('subscription.quote.evidence.device', { device: step.userAgent })}</p>
      ) : null}
    </li>
  );
}
