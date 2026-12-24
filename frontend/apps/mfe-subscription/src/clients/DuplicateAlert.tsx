import type { PartySummary } from '@skyrocket/api-client';
import { Button, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { Link } from 'react-router';
import { day, phone } from '../format';
import { kycTone, reasonsText } from './labels';

/**
 * Alerte de doublon possible : les fiches proches de la saisie, avec la raison du rapprochement, un lien vers
 * chacune et « Créer quand même », qui renvoie la création en déclarant ces fiches vues.
 */
export function DuplicateAlert({
  candidates,
  pending,
  onCreateAnyway,
}: {
  candidates: readonly PartySummary[];
  pending: boolean;
  onCreateAnyway: () => void;
}) {
  const { t, locale } = useTranslation();
  return (
    <div role="alert" className="subscription-duplicates">
      <h2>{t('subscription.duplicates.title')}</h2>
      <p>{t('subscription.duplicates.intro')}</p>
      <ul>
        {candidates.map((candidate) => (
          <li key={candidate.id}>
            <strong>{candidate.displayName}</strong>
            {candidate.primaryPhone ? ` — ${phone(candidate.primaryPhone)}` : null}
            {candidate.birthDate ? ` — ${day(candidate.birthDate, locale)}` : null}{' '}
            <StatusBadge tone={kycTone(candidate.kycLevel)}>{t(`subscription.kyc.levels.${candidate.kycLevel}`)}</StatusBadge>
            <br />
            {t('subscription.duplicates.matchedOn', { reasons: reasonsText(t, candidate.matchedOn) })}{' '}
            <Link
              to={`/clients/${candidate.id}`}
              aria-label={t('subscription.duplicates.openOf', { name: candidate.displayName })}
            >
              {t('subscription.duplicates.open')}
            </Link>
          </li>
        ))}
      </ul>
      <Button variant="secondary" disabled={pending} onClick={onCreateAnyway}>
        {t('subscription.duplicates.createAnyway')}
      </Button>
    </div>
  );
}
