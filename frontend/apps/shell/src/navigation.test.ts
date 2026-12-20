import { describe, expect, it } from 'vitest';
import { canOpen, MODULES, modulesFor } from './navigation';

describe('modulesFor', () => {
  it('ouvre l’usine à produits aux profils produit', () => {
    for (const role of ['PRODUCT_DESIGNER', 'LEGAL_REVIEWER', 'RISK_CARRIER']) {
      expect(modulesFor([role]).map((module) => module.key)).toEqual(['productStudio']);
    }
  });

  it('ouvre aussi l’administration aux administrateurs', () => {
    for (const role of ['TENANT_ADMIN', 'PLATFORM_ADMIN']) {
      expect(modulesFor([role]).map((module) => module.key)).toEqual(['productStudio', 'admin']);
    }
    expect(MODULES.find((module) => module.key === 'admin')?.entryPath).toBe('/administration/referentiels');
  });

  it('ne propose rien aux autres profils pour l’instant', () => {
    expect(modulesFor(['CLAIMS_HANDLER'])).toEqual([]);
    expect(modulesFor([])).toEqual([]);
  });

  it('canOpen suit les mêmes règles', () => {
    expect(canOpen('productStudio', ['LEGAL_REVIEWER'])).toBe(true);
    expect(canOpen('productStudio', ['BROKER'])).toBe(false);
    expect(canOpen('admin', ['TENANT_ADMIN'])).toBe(true);
    expect(canOpen('admin', ['PRODUCT_DESIGNER'])).toBe(false);
  });
});
