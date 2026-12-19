import { formatMoney, type Locale, type Money } from '@skyrocket/i18n';
import type { ButtonHTMLAttributes, ReactNode } from 'react';

function classes(...names: (string | undefined)[]): string {
  return names.filter(Boolean).join(' ');
}

export type ButtonVariant = 'primary' | 'secondary' | 'ghost';

export type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & { variant?: ButtonVariant };

/** Bouton ; de type « button » par défaut, pour ne jamais soumettre un formulaire par mégarde. */
export function Button({ variant = 'primary', type = 'button', className, ...rest }: ButtonProps) {
  return <button {...rest} type={type} data-variant={variant} className={classes('sr-button', className)} />;
}

/** Montant formaté dans la langue de l'interface (« 1 685 000 FG »). */
export function MoneyText({ money, locale }: { money: Money; locale: Locale }) {
  return (
    <span className="sr-money" data-currency={money.currency}>
      {formatMoney(money, locale)}
    </span>
  );
}

export type StatusTone = 'neutral' | 'success' | 'warning' | 'danger' | 'info';

/** Pastille de statut (version de produit, devis, contrat…). */
export function StatusBadge({ tone = 'neutral', children }: { tone?: StatusTone; children: ReactNode }) {
  return (
    <span className="sr-badge" data-tone={tone}>
      {children}
    </span>
  );
}

/** En-tête de page : titre, sous-titre et actions principales. */
export function PageHeader({ title, subtitle, actions }: { title: string; subtitle?: string; actions?: ReactNode }) {
  return (
    <header className="sr-page-header">
      <div>
        <h1>{title}</h1>
        {subtitle ? <p>{subtitle}</p> : null}
      </div>
      {actions ? <div>{actions}</div> : null}
    </header>
  );
}
