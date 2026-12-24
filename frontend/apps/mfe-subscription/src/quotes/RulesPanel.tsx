import type { QuoteRule } from '@skyrocket/api-client';
import { StatusBadge, type StatusTone } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { Section } from '../sections';

const TONES: Record<QuoteRule['effect'], StatusTone> = { EXCLUSION: 'danger', REFERRAL: 'warning', WARNING: 'info' };

/** Règles de souscription déclenchées à la dernière tarification : effet (et niveau d'un renvoi), message. */
export function RulesPanel({ rules }: { rules: readonly QuoteRule[] }) {
  const { t } = useTranslation();
  if (rules.length === 0) {
    return null;
  }
  const title = t('subscription.quote.rules.title');
  return (
    <Section title={title}>
      <table className="subscription-table" aria-label={title}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.quote.rules.effect')}</th>
            <th scope="col">{t('subscription.quote.rules.message')}</th>
          </tr>
        </thead>
        <tbody>
          {rules.map((rule) => (
            <tr key={rule.code}>
              <td>
                <StatusBadge tone={TONES[rule.effect]}>
                  {t(`subscription.quote.rules.effects.${rule.effect}`, { level: rule.level })}
                </StatusBadge>
              </td>
              <td>{rule.message}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </Section>
  );
}
