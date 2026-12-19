import { resolveLocale, type Locale } from '@skyrocket/i18n';
import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { I18nProvider } from '@skyrocket/i18n/react';
import { createShellI18n } from './i18n';

const STORAGE_KEY = 'skyrocket.locale';

interface LocaleState {
  locale: Locale;
  setLocale(locale: Locale): void;
}

const LocaleContext = createContext<LocaleState | null>(null);

function initialLocale(): Locale {
  return resolveLocale(localStorage.getItem(STORAGE_KEY));
}

/** Langue de l'interface : dernier choix de l'utilisateur, sinon le français, langue de référence (décision n°14). */
export function LocaleProvider({ children }: { children: ReactNode }) {
  const [locale, setLocale] = useState<Locale>(initialLocale);
  const i18n = useMemo(() => createShellI18n(locale), [locale]);

  useEffect(() => {
    document.documentElement.lang = locale;
    localStorage.setItem(STORAGE_KEY, locale);
  }, [locale]);

  const value = useMemo(() => ({ locale, setLocale }), [locale]);
  return (
    <LocaleContext value={value}>
      <I18nProvider i18n={i18n}>{children}</I18nProvider>
    </LocaleContext>
  );
}

export function useLocale(): LocaleState {
  const state = useContext(LocaleContext);
  if (!state) {
    throw new Error('useLocale doit être appelé sous un LocaleProvider.');
  }
  return state;
}
