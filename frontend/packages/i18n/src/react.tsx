import type { i18n as I18n, TFunction } from 'i18next';
import { createContext, useContext, useMemo, type ReactNode } from 'react';
import type { Locale } from './locale';

interface Translation {
  t: TFunction;
  locale: Locale;
  i18n: I18n;
}

const I18nContext = createContext<Translation | null>(null);

/**
 * Rend une instance de createI18n disponible aux composants. Adaptateur minimal (sans react-i18next) :
 * la langue change en fournissant une nouvelle instance, ce que fait le shell à chaque bascule.
 */
export function I18nProvider({ i18n, children }: { i18n: I18n; children: ReactNode }) {
  const value = useMemo<Translation>(
    () => ({ t: i18n.t.bind(i18n) as TFunction, locale: i18n.language === 'en' ? 'en' : 'fr', i18n }),
    [i18n],
  );
  return <I18nContext value={value}>{children}</I18nContext>;
}

export function useTranslation(): Translation {
  const translation = useContext(I18nContext);
  if (!translation) {
    throw new Error('useTranslation doit être appelé sous un I18nProvider.');
  }
  return translation;
}
