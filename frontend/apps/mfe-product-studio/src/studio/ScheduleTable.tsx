import type { Money, ScheduleInstalment } from '@skyrocket/api-client';
import { MoneyText } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId } from 'react';
import { formatDate } from './labels';

const COLUMNS = ['number', 'dueDate', 'netPremium', 'policyFee', 'taxes', 'rounding', 'amount'] as const;

/**
 * Échéancier d'une simulation : une ligne par échéance (rang, date d'exigibilité, part de prime nette, coût de
 * police, taxes, arrondi, montant), puis le total, qui est la prime TTC de la quittance.
 */
export function ScheduleTable({
  schedule,
  termMonths,
  total,
  locale,
}: {
  schedule: ScheduleInstalment[];
  termMonths: number;
  total: Money;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <section className="studio-schedule">
      <h4 id={id}>{t('studio.schedule.title')}</h4>
      <p>{t('studio.schedule.summary', { count: schedule.length, months: termMonths })}</p>
      <table className="studio-table" aria-labelledby={id}>
        <thead>
          <tr>
            {COLUMNS.map((column) => (
              <th key={column} scope="col">
                {t(`studio.schedule.columns.${column}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {schedule.map((instalment) => (
            <tr key={instalment.number}>
              <th scope="row">{instalment.number}</th>
              <td>{formatDate(instalment.dueDate, locale)}</td>
              <td>
                <MoneyText money={instalment.netPremium} locale={locale} />
              </td>
              <td>
                <MoneyText money={instalment.policyFee} locale={locale} />
              </td>
              <td>
                <MoneyText money={instalment.taxes} locale={locale} />
              </td>
              <td>
                <MoneyText money={instalment.rounding} locale={locale} />
              </td>
              <td>
                <MoneyText money={instalment.amount} locale={locale} />
              </td>
            </tr>
          ))}
          <tr className="studio-invoice-total">
            <th scope="row" colSpan={6}>
              {t('studio.schedule.total')}
            </th>
            <td>
              <MoneyText money={total} locale={locale} />
            </td>
          </tr>
        </tbody>
      </table>
    </section>
  );
}
