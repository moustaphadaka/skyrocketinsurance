import type { Currency, Money } from '@skyrocket/api-client';
import { formatMoney, type Locale } from '@skyrocket/i18n';
import { TextField } from './fields';

/** Devises sans subdivision en usage : montants saisis en entier. */
const WHOLE_CURRENCIES = new Set<string>(['GNF', 'XOF']);

/** Saisie nettoyée : chiffres seuls pour GNF et XOF, deux décimales au plus (point ou virgule) sinon. */
export function cleanAmount(input: string, currency: string): string {
  if (WHOLE_CURRENCIES.has(currency)) {
    return input.replace(/\D/g, '');
  }
  const [whole = '', ...rest] = input.replace(/,/g, '.').replace(/[^\d.]/g, '').split('.');
  return rest.length === 0 ? whole : `${whole}.${rest.join('').slice(0, 2)}`;
}

function preview(money: Money, locale: Locale): string | undefined {
  try {
    return formatMoney(money, locale);
  } catch {
    return undefined;
  }
}

/**
 * Montant dans la devise du produit : la valeur est une chaîne décimale (jamais un nombre flottant),
 * accompagnée de son rendu dans la langue de l'interface.
 */
export function MoneyInput({
  label,
  value,
  currency,
  locale,
  error,
  onChange,
}: {
  label: string;
  value: Money | undefined;
  currency: Currency;
  locale: Locale;
  error?: string | undefined;
  onChange: (value: Money | undefined) => void;
}) {
  const amount = value?.amount ?? '';
  const formatted = amount ? preview({ amount, currency }, locale) : undefined;
  return (
    <TextField
      label={label}
      value={amount}
      error={error}
      inputMode={WHOLE_CURRENCIES.has(currency) ? 'numeric' : 'decimal'}
      onChange={(input) => {
        const cleaned = cleanAmount(input, currency);
        onChange(cleaned ? { amount: cleaned, currency } : undefined);
      }}
      extra={formatted ? <span className="studio-money-preview">{formatted}</span> : null}
    />
  );
}
