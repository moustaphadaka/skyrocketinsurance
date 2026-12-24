import type { PricingModel } from '@skyrocket/api-client';
import { describe, expect, it } from 'vitest';
import {
  emptyProperty,
  emptyRule,
  emptyTable,
  emptyTest,
  emptyVariable,
  pricingReducer,
  propertyValues,
} from './pricing-state';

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

  it('ajoute des étapes à une garantie sans composant, puis les déplace', () => {
    let next = pricingReducer(MODEL, { type: 'addStep', coverage: 'VOL', step: 'FORMULA' });
    next = pricingReducer(next, { type: 'addStep', coverage: 'VOL', step: 'FLOOR' });

    expect(next.coverages?.[1]).toEqual({
      coverage: 'VOL',
      steps: [
        { type: 'FORMULA', expression: '', into: 'premium' },
        { type: 'FLOOR', minimum: '' },
      ],
    });

    next = pricingReducer(next, { type: 'moveStep', coverage: 'VOL', index: 1, delta: -1 });
    expect(next.coverages?.[1]?.steps.map((step) => step.type)).toEqual(['FLOOR', 'FORMULA']);
    expect(pricingReducer(next, { type: 'moveStep', coverage: 'VOL', index: 0, delta: -1 })).toBe(next);
  });

  it('modifie une étape et ses coefficients ; retirer la dernière étape retire le composant', () => {
    let next = pricingReducer(MODEL, { type: 'addStep', coverage: 'RC', step: 'COEFFICIENTS' });
    next = pricingReducer(next, { type: 'addFactor', coverage: 'RC', index: 1 });
    next = pricingReducer(next, {
      type: 'updateFactor',
      coverage: 'RC',
      index: 1,
      factorIndex: 0,
      changes: { code: 'PUISSANT', when: 'puissanceFiscale >= 10', factor: '1.1' },
    });
    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 0, changes: { into: 'base' } });

    expect(next.coverages?.[0]?.steps).toEqual([
      { type: 'TABLE', table: 'RC_BASE', into: 'base' },
      { type: 'COEFFICIENTS', factors: [{ code: 'PUISSANT', when: 'puissanceFiscale >= 10', factor: '1.1' }] },
    ]);

    next = pricingReducer(next, { type: 'removeFactor', coverage: 'RC', index: 1, factorIndex: 0 });
    expect(next.coverages?.[0]?.steps[1]).toEqual({ type: 'COEFFICIENTS', factors: [] });
    next = pricingReducer(next, { type: 'removeStep', coverage: 'RC', index: 1 });
    next = pricingReducer(next, { type: 'removeStep', coverage: 'RC', index: 0 });
    expect(next.coverages).toEqual([]);
  });

  it('une valeur de test est typée selon la variable', () => {
    const [puissance, energie] = MODEL.variables ?? [];
    const antivol = { code: 'antivol', label: { fr: 'Antivol' }, type: 'BOOLEAN' as const };
    let next = pricingReducer(MODEL, { type: 'setTestInput', index: 0, variable: puissance!, value: '7,5' });
    next = pricingReducer(next, { type: 'setTestInput', index: 0, variable: energie!, value: 'DIESEL' });
    next = pricingReducer(next, { type: 'setTestInput', index: 0, variable: antivol, value: true });
    expect(next.tests?.[0]?.inputs).toEqual({ puissanceFiscale: 7.5, energie: 'DIESEL', antivol: true });

    next = pricingReducer(next, { type: 'setTestInput', index: 0, variable: puissance!, value: '7 CV' });
    expect(next.tests?.[0]?.inputs?.puissanceFiscale).toBe('7 CV');
    next = pricingReducer(next, { type: 'setTestInput', index: 0, variable: puissance!, value: '' });
    expect(next.tests?.[0]?.inputs).not.toHaveProperty('puissanceFiscale');
  });

  it('fixe les primes attendues ; une prime de garantie vide est retirée', () => {
    let next = pricingReducer(MODEL, { type: 'setExpected', index: 0, coverage: 'VOL', amount: '25000' });
    next = pricingReducer(next, { type: 'setExpected', index: 0, coverage: 'total', amount: '125000' });
    expect(next.tests?.[0]?.expected).toEqual({ coverages: { RC: '100000', VOL: '25000' }, total: '125000' });

    next = pricingReducer(next, { type: 'setExpected', index: 0, coverage: 'VOL', amount: '' });
    expect(next.tests?.[0]?.expected.coverages).toEqual({ RC: '100000' });
  });

  it('un plancher prend soit un montant fixe, soit le tarif minimum RC du pack', () => {
    let next = pricingReducer(MODEL, { type: 'addStep', coverage: 'RC', step: 'FLOOR' });
    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 1, changes: { minimum: '50000' } });
    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 1, changes: { source: 'JURISDICTION_PACK' } });
    expect(next.coverages?.[0]?.steps[1]).toEqual({ type: 'FLOOR', source: 'JURISDICTION_PACK' });

    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 1, changes: { minimum: '' } });
    expect(next.coverages?.[0]?.steps[1]).toEqual({ type: 'FLOOR', minimum: '' });
  });

  it('fixe la prime TTC attendue ; une prime TTC vide est retirée', () => {
    let next = pricingReducer(MODEL, { type: 'setExpected', index: 0, coverage: 'invoiceTotal', amount: '174300' });
    expect(next.tests?.[0]?.expected).toEqual({ coverages: { RC: '100000' }, total: '100000', invoiceTotal: '174300' });

    next = pricingReducer(next, { type: 'setExpected', index: 0, coverage: 'invoiceTotal', amount: '' });
    expect(next.tests?.[0]?.expected).toEqual({ coverages: { RC: '100000' }, total: '100000' });
  });

  it('ajoute un test, change sa formule (ses options repartent de zéro) puis le retire', () => {
    let next = pricingReducer(MODEL, { type: 'addTest', test: emptyTest('TIERS') });
    expect(next.tests?.[1]).toEqual({ code: '', plan: 'TIERS', options: [], inputs: {}, expected: { coverages: {}, total: '' } });

    next = pricingReducer(next, { type: 'updateTest', index: 1, changes: { options: ['VOL'], tolerance: '1' } });
    next = pricingReducer(next, { type: 'updateTest', index: 1, changes: { plan: 'TOUS_RISQUES', tolerance: '' } });
    expect(next.tests?.[1]).toMatchObject({ plan: 'TOUS_RISQUES', options: [] });
    expect(next.tests?.[1]).not.toHaveProperty('tolerance');

    next = pricingReducer(next, { type: 'removeTest', index: 0 });
    expect(next.tests?.map((test) => test.plan)).toEqual(['TOUS_RISQUES']);
  });

  it('fixe puis retire la variable de durée', () => {
    let next = pricingReducer(MODEL, { type: 'setTerm', variable: 'puissanceFiscale' });
    expect(next.term).toEqual({ variable: 'puissanceFiscale' });

    next = pricingReducer(next, { type: 'setTerm', variable: '' });
    expect(next).not.toHaveProperty('term');
  });

  it('déclare le fractionnement, ajoute deux options, en modifie une, en retire une puis le retire', () => {
    let next = pricingReducer(MODEL, { type: 'setInstalmentVariable', variable: 'energie' });
    expect(next.instalments).toEqual({ variable: 'energie', options: [] });

    next = pricingReducer(next, { type: 'addInstalmentOption' });
    next = pricingReducer(next, { type: 'addInstalmentOption' });
    next = pricingReducer(next, { type: 'updateInstalmentOption', index: 1, changes: { value: 'DIESEL', months: 6, loading: '3' } });
    expect(next.instalments?.options).toEqual([
      { value: '', months: 12, loading: '0' },
      { value: 'DIESEL', months: 6, loading: '3' },
    ]);

    next = pricingReducer(next, { type: 'removeInstalmentOption', index: 0 });
    expect(next.instalments?.options).toEqual([{ value: 'DIESEL', months: 6, loading: '3' }]);

    next = pricingReducer(next, { type: 'setInstalmentVariable', variable: '' });
    expect(next).not.toHaveProperty('instalments');
  });

  it('renommer une variable renomme la durée, le fractionnement et les ajustements qui la lisent', () => {
    let next = pricingReducer(MODEL, { type: 'setTerm', variable: 'puissanceFiscale' });
    next = pricingReducer(next, { type: 'setInstalmentVariable', variable: 'energie' });
    next = pricingReducer(next, { type: 'addStep', coverage: 'RC', step: 'ADJUSTMENT' });
    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 1, changes: { variable: 'puissanceFiscale' } });

    next = pricingReducer(next, { type: 'updateVariable', index: 0, changes: { code: 'cv' } });
    next = pricingReducer(next, { type: 'updateVariable', index: 1, changes: { code: 'carburant' } });

    expect(next.term).toEqual({ variable: 'cv' });
    expect(next.instalments?.variable).toBe('carburant');
    expect(next.coverages?.[0]?.steps[1]).toEqual({ type: 'ADJUSTMENT', variable: 'cv' });
  });

  it('une durée sans table est au prorata', () => {
    let next = pricingReducer(MODEL, { type: 'addStep', coverage: 'RC', step: 'DURATION' });
    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 1, changes: { table: 'RC_BASE' } });
    expect(next.coverages?.[0]?.steps[1]).toEqual({ type: 'DURATION', table: 'RC_BASE' });

    next = pricingReducer(next, { type: 'updateStep', coverage: 'RC', index: 1, changes: { table: '' } });
    expect(next.coverages?.[0]?.steps[1]).toEqual({ type: 'DURATION' });
  });

  it('renommer une variable renomme la variable des propriétés qui la font varier', () => {
    const withProperty = pricingReducer(MODEL, { type: 'addProperty', property: emptyProperty('T1', 'puissanceFiscale') });

    const next = pricingReducer(withProperty, { type: 'updateVariable', index: 0, changes: { code: 'cv' } });

    expect(next.properties?.[0]?.variable).toBe('cv');
  });

  it('un libellé de propriété vide est retiré ; retirer la dernière propriété retire la liste', () => {
    let next = pricingReducer(MODEL, { type: 'addProperty', property: emptyProperty('T1', 'puissanceFiscale') });
    next = pricingReducer(next, { type: 'updateProperty', index: 0, changes: { label: { fr: 'Monotone' } } });
    expect(next.properties?.[0]?.label).toEqual({ fr: 'Monotone' });
    next = pricingReducer(next, { type: 'updateProperty', index: 0, changes: { label: { fr: '' } } });
    expect(next.properties?.[0]).not.toHaveProperty('label');

    next = pricingReducer(next, { type: 'removeProperty', index: 0 });

    expect(next).not.toHaveProperty('properties');
  });
});

describe('propertyValues', () => {
  it('lit des nombres séparés par « ; », virgule décimale admise, valeurs vides ignorées', () => {
    expect(propertyValues(' 5 ; 8;; 12,5 ; -1.25 ')).toEqual([5, 8, 12.5, -1.25]);
    expect(propertyValues('')).toEqual([]);
  });

  it('refuse une valeur qui n’est pas un nombre', () => {
    expect(propertyValues('5 ; huit')).toBeUndefined();
    expect(propertyValues('5,5,5')).toBeUndefined();
  });
  it('l_etat_de_l_editeur_garde_les_regles', () => {
    const rule = {
      code: 'VALEUR_ELEVEE',
      effect: 'REFERRAL' as const,
      condition: 'valeurVenale > 150000000.0',
      message: { fr: 'Valeur élevée.' },
      level: 2,
    };
    const loaded = pricingReducer(MODEL, { type: 'reset', pricing: { ...MODEL, rules: [rule] } });
    expect(loaded.rules).toEqual([rule]);

    const added = pricingReducer(loaded, { type: 'addRule', rule: emptyRule() });
    expect(added.rules?.[1]).toEqual({ code: '', effect: 'REFERRAL', condition: '', message: { fr: '' }, level: 1 });

    const warning = pricingReducer(added, { type: 'updateRule', index: 1, changes: { effect: 'WARNING' } });
    expect(warning.rules?.[1]).toEqual({ code: '', effect: 'WARNING', condition: '', message: { fr: '' } });
    const referral = pricingReducer(warning, { type: 'updateRule', index: 1, changes: { effect: 'REFERRAL' } });
    expect(referral.rules?.[1]?.level).toBe(1);
    const levelled = pricingReducer(referral, { type: 'updateRule', index: 1, changes: { level: 3 } });
    expect(levelled.rules?.[1]?.level).toBe(3);
    expect(pricingReducer(levelled, { type: 'updateRule', index: 9, changes: { code: 'X' } })).toBe(levelled);

    const removed = pricingReducer(pricingReducer(levelled, { type: 'removeRule', index: 1 }), { type: 'removeRule', index: 0 });
    expect(removed).not.toHaveProperty('rules');
    expect(removed.variables).toEqual(MODEL.variables);
  });
});
