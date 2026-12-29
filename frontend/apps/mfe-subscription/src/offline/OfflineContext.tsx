import { openVault, useOnline, type Vault } from '@skyrocket/offline';
import { useTranslation } from '@skyrocket/i18n/react';
import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';

export interface OfflineState {
  /** Coffre chiffré de l'utilisateur sur l'appareil ; absent sans identifiant ou sans IndexedDB. */
  vault: Vault | undefined;
  /** Sans réseau : session hors ligne du shell, ou navigateur hors ligne. */
  offline: boolean;
}

const OfflineContext = createContext<OfflineState>({ vault: undefined, offline: false });

/**
 * Ouvre le coffre de l'utilisateur avant d'afficher la souscription, pour que tout ce qui est lu en ligne (catalogue,
 * offres, clients) y soit gardé dès la première page et serve sans réseau.
 */
export function OfflineProvider(props: { userId: string | undefined; sessionOffline: boolean; children: ReactNode }) {
  const { userId, sessionOffline, children } = props;
  const { t } = useTranslation();
  const online = useOnline();
  const [opened, setOpened] = useState<{ userId: string | undefined; vault: Vault | undefined }>();

  useEffect(() => {
    let active = true;
    if (!userId) {
      setOpened({ userId, vault: undefined });
      return;
    }
    openVault(userId).then(
      (vault) => active && setOpened({ userId, vault }),
      () => active && setOpened({ userId, vault: undefined }),
    );
    return () => {
      active = false;
    };
  }, [userId]);

  if (!opened || opened.userId !== userId) {
    return <p role="status">{t('subscription.loading')}</p>;
  }
  return (
    <OfflineContext value={{ vault: opened.vault, offline: sessionOffline || !online }}>{children}</OfflineContext>
  );
}

export function useOffline(): OfflineState {
  return useContext(OfflineContext);
}
