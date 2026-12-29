import { useTranslation } from '@skyrocket/i18n/react';

/** Contrats du client connecté. */
export function ContractsPage() {
  const { t } = useTranslation();
  return <h1>{t('contracts.title')}</h1>;
}
