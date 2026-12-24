import type { QuotePlanComparison } from '@skyrocket/api-client';
import { Button, MoneyText, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId } from 'react';

/**
 * Formules de l'offre tarifées avec la saisie du devis : prime TTC, ou raison pour laquelle la formule ne se
 * tarifie pas. « Retenir » reporte la formule dans la saisie, si le devis se modifie encore.
 */
export function PlanComparison({
  items,
  currentPlan,
  onChoose,
}: {
  items: readonly QuotePlanComparison[];
  currentPlan: string;
  onChoose?: ((plan: string) => void) | undefined;
}) {
  const { t, locale } = useTranslation();
  const id = useId();
  return (
    <section className="subscription-section" aria-labelledby={id}>
      <h2 id={id}>{t('subscription.quote.comparison.title')}</h2>
      <table className="subscription-table" aria-labelledby={id}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.quote.comparison.plan')}</th>
            <th scope="col">{t('subscription.quote.comparison.net')}</th>
            <th scope="col">{t('subscription.quote.comparison.total')}</th>
            {onChoose ? <th scope="col">{t('subscription.quote.comparison.action')}</th> : null}
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr key={item.plan}>
              <th scope="row">
                {item.name}{' '}
                {item.plan === currentPlan ? <StatusBadge tone="info">{t('subscription.quote.comparison.current')}</StatusBadge> : null}
              </th>
              {item.price ? (
                <>
                  <td>
                    <MoneyText money={item.price.total} locale={locale} />
                  </td>
                  <td>
                    <MoneyText money={item.price.invoice.total} locale={locale} />
                  </td>
                </>
              ) : (
                <td colSpan={2} className="subscription-error">
                  {item.error}
                </td>
              )}
              {onChoose ? (
                <td>
                  {item.price && item.plan !== currentPlan ? (
                    <Button
                      variant="secondary"
                      aria-label={t('subscription.quote.comparison.chooseOf', { name: item.name })}
                      onClick={() => onChoose(item.plan)}
                    >
                      {t('subscription.quote.comparison.choose')}
                    </Button>
                  ) : null}
                </td>
              ) : null}
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
