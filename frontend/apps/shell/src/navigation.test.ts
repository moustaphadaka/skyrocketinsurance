import { describe, expect, it } from 'vitest';
import { canOpen, MODULES, modulesFor, shortcutsFor } from './navigation';

describe('modulesFor', () => {
  it('ouvre l’usine à produits aux profils produit', () => {
    for (const role of ['PRODUCT_DESIGNER', 'LEGAL_REVIEWER', 'RISK_CARRIER']) {
      expect(modulesFor([role]).map((module) => module.key)).toEqual(['tasks', 'productStudio']);
    }
  });

  it('ouvre aussi l’administration aux administrateurs', () => {
    expect(modulesFor(['PLATFORM_ADMIN']).map((module) => module.key)).toEqual(['tasks', 'productStudio', 'admin']);
    expect(modulesFor(['TENANT_ADMIN']).map((module) => module.key)).toEqual(['tasks', 'subscription', 'docaiReview', 'productStudio', 'admin']);
    expect(MODULES.find((module) => module.key === 'admin')?.entryPath).toBe('/administration/referentiels');
  });

  it('l_administrateur_du_locataire_entre_par_l_organisation', () => {
    const entry = (roles: string[]) => modulesFor(roles).find((module) => module.key === 'admin')?.entryPath;
    expect(entry(['TENANT_ADMIN'])).toBe('/administration/organisation');
    expect(entry(['PLATFORM_ADMIN'])).toBe('/administration/referentiels');
    expect(entry(['PLATFORM_ADMIN', 'TENANT_ADMIN'])).toBe('/administration/organisation');
  });

  it('taches_est_ouvert_a_tous_les_roles_internes', () => {
    const roles = ['PRODUCT_DESIGNER', 'LEGAL_REVIEWER', 'TENANT_ADMIN', 'UNDERWRITER', 'BROKER', 'CLAIMS_HANDLER', 'RISK_CARRIER', 'PLATFORM_ADMIN'];
    for (const role of roles) {
      expect(modulesFor([role]).find((module) => module.key === 'tasks')?.entryPath).toBe('/taches');
    }
    expect(modulesFor(['CLAIMS_HANDLER']).map((module) => module.key)).toEqual(['tasks']);
  });

  it('le_menu_souscription_n_apparait_que_pour_les_roles_de_souscription', () => {
    for (const role of ['UNDERWRITER', 'BROKER', 'TENANT_ADMIN']) {
      expect(modulesFor([role]).find((module) => module.key === 'subscription')?.entryPath).toBe('/souscription/clients');
    }
    for (const role of ['PRODUCT_DESIGNER', 'LEGAL_REVIEWER', 'RISK_CARRIER', 'CLAIMS_HANDLER', 'PLATFORM_ADMIN']) {
      expect(canOpen('subscription', [role])).toBe(false);
    }
    expect(modulesFor(['BROKER']).map((module) => module.key)).toEqual(['tasks', 'subscription']);
    expect(MODULES.find((module) => module.key === 'subscription')?.basePath).toBe('/souscription');
  });

  it('la_revue_des_pieces_est_proposee_au_souscripteur_pas_au_courtier', () => {
    expect(modulesFor(['UNDERWRITER']).map((module) => module.key)).toEqual(['tasks', 'subscription', 'docaiReview']);
    expect(modulesFor(['TENANT_ADMIN']).find((module) => module.key === 'docaiReview')?.entryPath).toBe('/revue-pieces');
    for (const role of ['BROKER', 'PRODUCT_DESIGNER', 'CLAIMS_HANDLER', 'PLATFORM_ADMIN']) {
      expect(canOpen('docaiReview', [role])).toBe(false);
    }
    expect(MODULES.find((module) => module.key === 'docaiReview')?.labelKey).toBe('shell.modules.docaiReview');
  });

  it('le_code_de_validation_est_propose_a_l_administrateur_du_locataire', () => {
    expect(shortcutsFor(['TENANT_ADMIN'])).toEqual([
      { key: 'validationCode', labelKey: 'shell.shortcuts.validationCode', path: '/administration/code-de-validation' },
    ]);
    for (const role of ['PLATFORM_ADMIN', 'UNDERWRITER', 'LEGAL_REVIEWER']) {
      expect(shortcutsFor([role])).toEqual([]);
    }
  });

  it('ne propose rien sans rôle métier', () => {
    expect(modulesFor(['offline_access'])).toEqual([]);
    expect(modulesFor([])).toEqual([]);
  });

  it('canOpen suit les mêmes règles', () => {
    expect(canOpen('productStudio', ['LEGAL_REVIEWER'])).toBe(true);
    expect(canOpen('productStudio', ['BROKER'])).toBe(false);
    expect(canOpen('admin', ['TENANT_ADMIN'])).toBe(true);
    expect(canOpen('admin', ['PRODUCT_DESIGNER'])).toBe(false);
    expect(canOpen('tasks', ['UNDERWRITER'])).toBe(true);
    expect(canOpen('tasks', [])).toBe(false);
  });
});
