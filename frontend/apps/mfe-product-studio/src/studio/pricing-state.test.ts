import type { PricingModel } from '@skyrocket/api-client';
import { describe, expect, it } from 'vitest';
import { emptyTable, emptyVariable, pricingReducer } from './pricing-state';

const MODEL: PricingModel = {
  variables: [
    { code: 'puissanceFiscale', label: { fr: 'Puissance fiscale' }, type: 'NUMBER', minimum: '1', maximum: '50' },
    { code: 'energie', label: { fr: 'Énergie' }, type: 'TEXT', values: ['ESSENCE', 'DIESEL'] },
  ],
  tables: [
    {
      code: 'RC_BASE',
      hitPolicy: 'UNIQUE',
      inputs: ['puissanceFiscale', 'energie'],
      rows: [
        { when: ['< 8', 'ESSENCE'], result: '100000' },
        { when: ['>= 8', '-'], result: '150000' },
      ],
    },
  ],
  coverages: [{ coverage: 'RC', steps: [{ type: 'TABLE', table: 'RC_BASE', into: 'premium' }] }],
  tests: [
    {
      code: 'T1',
      plan: 'TIERS',
      inputs: { puissanceFiscale: 7, energie: 'ESSENCE' },
      expected: { coverages: { RC: '100000' }, total: '100000' },
    },
  ],
};

describe('pricingReducer', () => {
  it('ajoute une variable vide à la fin de la liste', () => {
    const next = pricingReducer(MODEL, { type: 'addVariable', variable: emptyVariable() });

    expect(next.variables).toHaveLength(3);
    expect(next.variables?.[2]).toEqual({ code: '', label: { fr: '' }, type: 'NUMBER' });
    expect(MODEL.variables).toHaveLength(2);
  });

  it('renommer une variable renomme ses usages dans les entrées des tables et des jeux de tests', () => {
    const next = pricingReducer(MODEL, { type: 'updateVariable', index: 0, changes: { code: 'cv' } });

    expect(next.variables?.[0]?.code).toBe('cv');
    expect(next.tables?.[0]?.inputs).toEqual(['cv', 'energie']);
    expect(next.tests?.[0]?.inputs).toEqual({ cv: 7, energie: 'ESSENCE' });
  });

  it('effacer puis ressaisir le code d’une variable ou d’une table garde ses usages', () => {
    let next = pricingReducer(MODEL, { type: 'updateVariable', index: 0, changes: { code: '' } });
    next = pricingReducer(next, { type: 'updateVariable', index: 0, changes: { code: 'cv' } });
    next = pricingReducer(next, { type: 'updateTable', index: 0, changes: { code: '' } });
    next = pricingReducer(next, { type: 'updateTable', index: 0, changes: { code: 'RC' } });

    expect(next.tables?.[0]?.inputs).toEqual(['cv', 'energie']);
    expect(next.coverages?.[0]?.steps[0]).toEqual({ type: 'TABLE', table: 'RC', into: 'premium' });
  });

  it('changer le type d’une variable retire ce qui ne s’applique plus', () => {
    const next = pricingReducer(MODEL, { type: 'updateVariable', index: 0, changes: { type: 'BOOLEAN' } });

    expect(next.variables?.[0]).toEqual({ code: 'puissanceFiscale', label: { fr: 'Puissance fiscale' }, type: 'BOOLEAN' });
  });

  it('une borne vide est retirée de la variable', () => {
    const next = pricingReducer(MODEL, { type: 'updateVariable', index: 0, changes: { maximum: '' } });

    expect(next.variables?.[0]).not.toHaveProperty('maximum');
  });

  it('ajouter une entrée à une table donne une cellule « - » à chaque ligne', () => {
    const withAntivol = pricingReducer(MODEL, {
      type: 'addVariable',
      variable: { code: 'antivol', label: { fr: 'Antivol' }, type: 'BOOLEAN' },
    });
    const next = pricingReducer(withAntivol, {
      type: 'setTableInputs',
      tableIndex: 0,
      inputs: ['puissanceFiscale', 'energie', 'antivol'],
    });

    expect(next.tables?.[0]?.inputs).toEqual(['puissanceFiscale', 'energie', 'antivol']);
    expect(next.tables?.[0]?.rows?.map((row) => row.when)).toEqual([
      ['< 8', 'ESSENCE', '-'],
      ['>= 8', '-', '-'],
    ]);
  });

  it('retirer une entrée d’une table retire sa colonne de cellules', () => {
    const next = pricingReducer(MODEL, { type: 'setTableInputs', tableIndex: 0, inputs: ['energie'] });

    expect(next.tables?.[0]?.rows?.map((row) => row.when)).toEqual([['ESSENCE'], ['-']]);
  });

  it('une ligne ajoutée a une cellule « - » par entrée et un résultat à saisir', () => {
    const next = pricingReducer(MODEL, { type: 'addRow', tableIndex: 0 });

    expect(next.tables?.[0]?.rows?.[2]).toEqual({ when: ['-', '-'], result: '' });
  });

  it('modifie une cellule, un résultat, puis retire une ligne', () => {
    let next = pricingReducer(MODEL, { type: 'updateCell', tableIndex: 0, rowIndex: 1, column: 1, text: 'DIESEL' });
    next = pricingReducer(next, { type: 'updateRowResult', tableIndex: 0, rowIndex: 1, result: '160000' });
    expect(next.tables?.[0]?.rows?.[1]).toEqual({ when: ['>= 8', 'DIESEL'], result: '160000' });

    next = pricingReducer(next, { type: 'removeRow', tableIndex: 0, rowIndex: 0 });
    expect(next.tables?.[0]?.rows).toEqual([{ when: ['>= 8', 'DIESEL'], result: '160000' }]);
  });

  it('renommer une table renomme les étapes qui la lisent ; une valeur par défaut vide est retirée', () => {
    let next = pricingReducer(MODEL, { type: 'updateTable', index: 0, changes: { code: 'RC_TARIF', default: '90000' } });
    expect(next.coverages?.[0]?.steps[0]).toEqual({ type: 'TABLE', table: 'RC_TARIF', into: 'premium' });
    expect(next.tables?.[0]?.default).toBe('90000');

    next = pricingReducer(next, { type: 'updateTable', index: 0, changes: { default: '' } });
    expect(next.tables?.[0]).not.toHaveProperty('default');
  });

  it('ajoute puis retire une table et une variable', () => {
    let next = pricingReducer(MODEL, { type: 'addTable', table: emptyTable() });
    expect(next.tables?.[1]).toEqual({ code: '', hitPolicy: 'UNIQUE', inputs: [], rows: [] });

    next = pricingReducer(next, { type: 'removeTable', index: 0 });
    next = pricingReducer(next, { type: 'removeVariable', index: 1 });
    expect(next.tables?.map((table) => table.code)).toEqual(['']);
    expect(next.variables?.map((variable) => variable.code)).toEqual(['puissanceFiscale']);
  });
});
