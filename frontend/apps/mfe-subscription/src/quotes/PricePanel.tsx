import type { ProductOffer, QuotePrice } from '@skyrocket/api-client';
import { MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId, type ReactNode } from 'react';
import { day } from '../format';
import { Section } from '../sections';
import { coverageName, formatRate } from './labels';

function Row({ name, base, amount, total }: { name: string; base?: ReactNode; amount: ReactNode; total?: boolean }) {
  return (
    <tr className={total ? 'subscription-total' : undefined}>
      <th scope="row">{name}</th>
      <td>{base}</td>
      <td>{amount}</td>
    </tr>
  );
}

/**
 * Prix figé d'un devis : prime par garantie, quittance (prime nette, coût de police, taxes avec taux et
 * assiette, arrondi, prime TTC) sous la référence du pack appliqué, puis échéancier.
 */
export function PricePanel({ price, offer }: { price: QuotePrice; offer: ProductOffer | undefined }) {
  const { t, locale } = useTranslation();
  const coveragesId = useId();
  const invoiceId = useId();
  const scheduleId = useId();
  const invoice = price.invoice;
  return (
    <Section title={t('subscription.quote.price.title')}>
      <h3 id={coveragesId}>{t('subscription.quote.price.coverages')}</h3>
      <table className="subscription-table" aria-labelledby={coveragesId}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.quote.price.coverage')}</th>
            <th scope="col">{t('subscription.quote.price.premium')}</th>
          </tr>
        </thead>
        <tbody>
          {price.coverages.map((coverage) => (
            <tr key={coverage.coverage}>
              <th scope="row">{coverageName(offer, coverage.coverage)}</th>
              <td>
                <MoneyText money={coverage.premium} locale={locale} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>

      <h3 id={invoiceId}>{t('subscription.quote.price.invoice')}</h3>
      <p className="subscription-hint">
        {t('subscription.quote.price.pack', {
          jurisdiction: price.pack.jurisdiction,
          version: price.pack.version,
          date: day(price.pack.effectiveFrom, locale),
        })}{' '}
        {t('subscription.quote.price.term', { months: price.termMonths })}
      </p>
      <table className="subscription-table" aria-labelledby={invoiceId}>
        <thead>
          <tr>
            <th scope="col">{t('subscription.quote.price.item')}</th>
            <th scope="col">{t('subscription.quote.price.base')}</th>
            <th scope="col">{t('subscription.quote.price.amount')}</th>
          </tr>
        </thead>
        <tbody>
          <Row name={t('subscription.quote.price.netPremium')} amount={<MoneyText money={invoice.netPremium} locale={locale} />} />
          <Row name={t('subscription.quote.price.policyFee')} amount={<MoneyText money={invoice.policyFee} locale={locale} />} />
          {invoice.taxes.map((tax) => (
            <Row
              key={tax.code}
              name={t('subscription.quote.price.tax', {
                label: tax.label[locale] ?? tax.label.fr ?? tax.code,
                rate: formatRate(tax.rate, locale),
              })}
              base={<MoneyText money={tax.base} locale={locale} />}
              amount={<MoneyText money={tax.amount} locale={locale} />}
            />
          ))}
          <Row name={t('subscription.quote.price.rounding')} amount={<MoneyText money={invoice.rounding} locale={locale} />} />
          <Row name={t('subscription.quote.price.total')} amount={<MoneyText money={invoice.total} locale={locale} />} total />
        </tbody>
      </table>

      {price.schedule.length > 0 ? (
        <>
          <h3 id={scheduleId}>{t('subscription.quote.price.schedule')}</h3>
          <table className="subscription-table" aria-labelledby={scheduleId}>
            <thead>
              <tr>
                <th scope="col">{t('subscription.quote.price.number')}</th>
                <th scope="col">{t('subscription.quote.price.dueDate')}</th>
                <th scope="col">{t('subscription.quote.price.instalment')}</th>
              </tr>
            </thead>
            <tbody>
              {price.schedule.map((instalment) => (
                <tr key={instalment.number}>
                  <td>{instalment.number}</td>
                  <td>{day(instalment.dueDate, locale)}</td>
                  <td>
                    <MoneyText money={instalment.amount} locale={locale} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      ) : null}
    </Section>
  );
}
