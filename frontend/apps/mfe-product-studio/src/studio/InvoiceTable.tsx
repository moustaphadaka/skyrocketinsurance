import type { Invoice, PackReference, TaxLine } from '@skyrocket/api-client';
import { MoneyText } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId, type ReactNode } from 'react';
import { formatDate, formatRate } from './labels';

/** Pack juridictionnel appliqué : « Pack GN 2026.1, en vigueur depuis le 1 janv. 2026 ». */
export function PackLegend({ pack, locale }: { pack: PackReference; locale: Locale }) {
  const { t } = useTranslation();
  return (
    <p className="studio-pack-legend">
      {t('studio.pack.legend', {
        jurisdiction: pack.jurisdiction,
        version: pack.version,
        date: formatDate(pack.effectiveFrom, locale),
      })}
    </p>
  );
}

function taxLabel(tax: TaxLine, locale: Locale): string {
  return tax.label[locale] ?? tax.label.fr ?? tax.code;
}

function Row({ name, base, amount, total }: { name: string; base?: ReactNode; amount: ReactNode; total?: boolean }) {
  return (
    <tr className={total ? 'studio-invoice-total' : undefined}>
      <th scope="row">{name}</th>
      <td>{base}</td>
      <td>{amount}</td>
    </tr>
  );
}

/**
 * Quittance d'une simulation : prime nette, coût de police, chaque taxe avec son taux et son assiette,
 * arrondi du total et prime TTC, sous la référence du pack juridictionnel appliqué.
 */
export function InvoiceTable({ invoice, pack, locale }: { invoice: Invoice; pack: PackReference; locale: Locale }) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <section className="studio-invoice">
      <h4 id={id}>{t('studio.invoice.title')}</h4>
      <PackLegend pack={pack} locale={locale} />
      <table className="studio-table" aria-labelledby={id}>
        <thead>
          <tr>
            <th scope="col">{t('studio.invoice.columns.item')}</th>
            <th scope="col">{t('studio.invoice.columns.base')}</th>
            <th scope="col">{t('studio.invoice.columns.amount')}</th>
          </tr>
        </thead>
        <tbody>
          <Row name={t('studio.invoice.netPremium')} amount={<MoneyText money={invoice.netPremium} locale={locale} />} />
          {invoice.policyFee ? (
            <Row name={t('studio.invoice.policyFee')} amount={<MoneyText money={invoice.policyFee} locale={locale} />} />
          ) : null}
          {invoice.taxes.map((tax) => (
            <Row
              key={tax.code}
              name={t('studio.invoice.tax', { label: taxLabel(tax, locale), rate: formatRate(tax.rate, locale) })}
              base={<MoneyText money={tax.base} locale={locale} />}
              amount={<MoneyText money={tax.amount} locale={locale} />}
            />
          ))}
          <Row name={t('studio.invoice.rounding')} amount={<MoneyText money={invoice.rounding} locale={locale} />} />
          <Row name={t('studio.invoice.total')} amount={<MoneyText money={invoice.total} locale={locale} />} total />
        </tbody>
      </table>
    </section>
  );
}
