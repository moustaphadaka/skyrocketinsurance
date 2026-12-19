import { useAuth } from '@skyrocket/auth';
import { PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { modulesFor } from '../navigation';

export function Home() {
  const { t } = useTranslation();
  const { status, roles } = useAuth();
  const message =
    status === 'anonymous'
      ? t('shell.home.anonymous')
      : modulesFor(roles).length > 0
        ? t('shell.home.signedIn')
        : t('shell.home.noModule');
  return <PageHeader title={t('shell.home.title')} subtitle={status === 'loading' ? t('common.loading') : message} />;
}
