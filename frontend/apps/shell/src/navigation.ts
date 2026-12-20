/** Modules du back-office montés par le shell, et rôles qui y donnent accès (§7). */
export interface ShellModule {
  key: 'productStudio' | 'admin';
  /** Clé de traduction du libellé. */
  labelKey: string;
  /** Chemin de montage ; le microfrontend gère ses routes en dessous. */
  basePath: string;
  /** Page d'entrée proposée dans la navigation. */
  entryPath: string;
  roles: readonly string[];
}

export const MODULES: readonly ShellModule[] = [
  {
    key: 'productStudio',
    labelKey: 'shell.modules.productStudio',
    basePath: '/produits',
    entryPath: '/produits/catalogue',
    roles: ['PRODUCT_DESIGNER', 'LEGAL_REVIEWER', 'TENANT_ADMIN', 'RISK_CARRIER', 'PLATFORM_ADMIN'],
  },
  {
    key: 'admin',
    labelKey: 'shell.modules.admin',
    basePath: '/administration',
    entryPath: '/administration/referentiels',
    roles: ['PLATFORM_ADMIN', 'TENANT_ADMIN'],
  },
];

/**
 * Modules proposés à l'utilisateur selon ses rôles. Cela n'adapte que l'interface : l'API vérifie
 * elle-même chaque autorisation.
 */
export function modulesFor(roles: readonly string[]): ShellModule[] {
  return MODULES.filter((module) => module.roles.some((role) => roles.includes(role)));
}

export function canOpen(key: ShellModule['key'], roles: readonly string[]): boolean {
  return modulesFor(roles).some((module) => module.key === key);
}
