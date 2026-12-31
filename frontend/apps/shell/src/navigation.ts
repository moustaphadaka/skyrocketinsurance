/** Modules du back-office montés par le shell, et rôles qui y donnent accès (§7). */
export interface ShellModule {
  key: 'tasks' | 'subscription' | 'docaiReview' | 'productStudio' | 'admin';
  /** Clé de traduction du libellé. */
  labelKey: string;
  /** Chemin de montage ; le microfrontend gère ses routes en dessous. */
  basePath: string;
  /** Page d'entrée proposée dans la navigation. */
  entryPath: string;
  /** Page d'entrée propre à un rôle, la première qui s'applique l'emportant sur entryPath. */
  entries?: readonly { role: string; path: string }[];
  roles: readonly string[];
}

/** Rôles métier du back-office (§3.1, §3.2) : chacun a une corbeille de tâches. */
const BUSINESS_ROLES = [
  'PRODUCT_DESIGNER',
  'LEGAL_REVIEWER',
  'TENANT_ADMIN',
  'UNDERWRITER',
  'BROKER',
  'CLAIMS_HANDLER',
  'RISK_CARRIER',
  'PLATFORM_ADMIN',
] as const;

export const MODULES: readonly ShellModule[] = [
  {
    key: 'tasks',
    labelKey: 'shell.modules.tasks',
    basePath: '/taches',
    entryPath: '/taches',
    roles: BUSINESS_ROLES,
  },
  {
    key: 'subscription',
    labelKey: 'shell.modules.subscription',
    basePath: '/souscription',
    entryPath: '/souscription/clients',
    roles: ['UNDERWRITER', 'BROKER', 'TENANT_ADMIN'],
  },
  {
    key: 'docaiReview',
    labelKey: 'shell.modules.docaiReview',
    basePath: '/revue-pieces',
    entryPath: '/revue-pieces',
    roles: ['UNDERWRITER', 'TENANT_ADMIN'],
  },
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
    entries: [{ role: 'TENANT_ADMIN', path: '/administration/organisation' }],
    roles: ['PLATFORM_ADMIN', 'TENANT_ADMIN'],
  },
];

/**
 * Modules proposés à l'utilisateur selon ses rôles. Cela n'adapte que l'interface : l'API vérifie
 * elle-même chaque autorisation.
 */
export function modulesFor(roles: readonly string[]): ShellModule[] {
  return MODULES.filter((module) => module.roles.some((role) => roles.includes(role))).map((module) => {
    const entry = module.entries?.find((candidate) => roles.includes(candidate.role));
    return entry ? { ...module, entryPath: entry.path } : module;
  });
}

/** Raccourci vers une page d'un module, proposé à côté du nom de l'utilisateur. */
export interface ShellShortcut {
  key: 'validationCode';
  labelKey: string;
  path: string;
}

/** Le code personnel de validation « au nom de » (ADR-0049) : réservé à l'administrateur du locataire. */
const SHORTCUTS: readonly (ShellShortcut & { roles: readonly string[] })[] = [
  {
    key: 'validationCode',
    labelKey: 'shell.shortcuts.validationCode',
    path: '/administration/code-de-validation',
    roles: ['TENANT_ADMIN'],
  },
];

export function shortcutsFor(roles: readonly string[]): ShellShortcut[] {
  return SHORTCUTS.filter((shortcut) => shortcut.roles.some((role) => roles.includes(role))).map(
    ({ key, labelKey, path }) => ({ key, labelKey, path }),
  );
}

export function canOpen(key: ShellModule['key'], roles: readonly string[]): boolean {
  return modulesFor(roles).some((module) => module.key === key);
}
