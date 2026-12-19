import { describe, expect, it } from 'vitest';
import { canOpen, modulesFor } from './navigation';

describe('modulesFor', () => {
  it('ouvre l’usine à produits aux profils produit', () => {
    for (const role of ['PRODUCT_DESIGNER', 'LEGAL_REVIEWER', 'TENANT_ADMIN', 'RISK_CARRIER', 'PLATFORM_ADMIN']) {
      expect(modulesFor([role]).map((module) => module.key)).toEqual(['productStudio']);
    }
  });

  it('ne propose rien aux autres profils pour l’instant', () => {
    expect(modulesFor(['CLAIMS_HANDLER'])).toEqual([]);
    expect(modulesFor([])).toEqual([]);
  });

  it('canOpen suit les mêmes règles', () => {
    expect(canOpen('productStudio', ['LEGAL_REVIEWER'])).toBe(true);
    expect(canOpen('productStudio', ['BROKER'])).toBe(false);
  });
});
