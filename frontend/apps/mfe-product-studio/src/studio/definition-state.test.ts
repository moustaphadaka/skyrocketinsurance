import type { Coverage, ProductDefinition } from '@skyrocket/api-client';
import { describe, expect, it } from 'vitest';
import { definitionReducer, emptyCoverage, emptyPlan, freeChannels } from './definition-state';

function coverage(code: string): Coverage {
  return { code, name: { fr: code }, nature: 'LIABILITY' };
}

const BASE: ProductDefinition = {
  name: { fr: 'Auto Test Guinée' },
  coverages: [coverage('RC'), coverage('VOL')],
  plans: [
    {
      code: 'TIERS',
      name: { fr: 'Tiers' },
      coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }],
    },
    {
      code: 'TOUS_RISQUES',
      name: { fr: 'Tous risques' },
      coverages: [
        { coverageCode: 'RC', inclusion: 'INCLUDED' },
        { coverageCode: 'VOL', inclusion: 'OPTIONAL' },
      ],
    },
  ],
};

describe('definitionReducer', () => {
  it('retire une garantie et ses références dans toutes les formules', () => {
    const next = definitionReducer(BASE, { type: 'removeCoverage', index: 0 });

    expect(next.coverages.map((item) => item.code)).toEqual(['VOL']);
    expect(next.plans[0]!.coverages).toEqual([]);
    expect(next.plans[1]!.coverages).toEqual([{ coverageCode: 'VOL', inclusion: 'OPTIONAL' }]);
    expect(BASE.coverages).toHaveLength(2);
  });

  it('enlève une garantie d’une formule avec une inclusion nulle', () => {
    const next = definitionReducer(BASE, { type: 'setPlanCoverage', planIndex: 1, coverageCode: 'VOL', inclusion: null });

    expect(next.plans[1]!.coverages).toEqual([{ coverageCode: 'RC', inclusion: 'INCLUDED' }]);
  });

  it('ajoute ou change l’inclusion d’une garantie dans une formule', () => {
    const added = definitionReducer(BASE, { type: 'setPlanCoverage', planIndex: 0, coverageCode: 'VOL', inclusion: 'OPTIONAL' });
    const changed = definitionReducer(added, { type: 'setPlanCoverage', planIndex: 0, coverageCode: 'VOL', inclusion: 'INCLUDED' });

    expect(added.plans[0]!.coverages).toEqual([
      { coverageCode: 'RC', inclusion: 'INCLUDED' },
      { coverageCode: 'VOL', inclusion: 'OPTIONAL' },
    ]);
    expect(changed.plans[0]!.coverages[1]).toEqual({ coverageCode: 'VOL', inclusion: 'INCLUDED' });
  });

  it('reporte le nouveau code d’une garantie dans les formules', () => {
    const next = definitionReducer(BASE, { type: 'updateCoverage', index: 0, changes: { code: 'RC_AUTO' } });

    expect(next.coverages[0]!.code).toBe('RC_AUTO');
    expect(next.plans[1]!.coverages[0]).toEqual({ coverageCode: 'RC_AUTO', inclusion: 'INCLUDED' });
  });

  it('retire un champ facultatif vidé', () => {
    const withTax = definitionReducer(BASE, { type: 'updateCoverage', index: 1, changes: { taxCategory: 'TSCA_VOL' } });
    const cleared = definitionReducer(withTax, { type: 'updateCoverage', index: 1, changes: { taxCategory: '' } });

    expect(withTax.coverages[1]!.taxCategory).toBe('TSCA_VOL');
    expect(cleared.coverages[1]).not.toHaveProperty('taxCategory');
  });

  it('ajoute et retire plafonds et franchises', () => {
    let next = definitionReducer(BASE, { type: 'addLimit', coverageIndex: 1, limit: { basis: 'PER_CLAIM', type: 'UNLIMITED' } });
    next = definitionReducer(next, {
      type: 'addDeductible',
      coverageIndex: 1,
      deductible: { type: 'FIXED', amount: { amount: '250000', currency: 'GNF' } },
    });
    expect(next.coverages[1]!.limits).toEqual([{ basis: 'PER_CLAIM', type: 'UNLIMITED' }]);
    expect(next.coverages[1]!.deductibles).toHaveLength(1);

    next = definitionReducer(next, { type: 'removeLimit', coverageIndex: 1, limitIndex: 0 });
    next = definitionReducer(next, { type: 'removeDeductible', coverageIndex: 1, deductibleIndex: 0 });
    expect(next.coverages[1]!.limits).toEqual([]);
    expect(next.coverages[1]!.deductibles).toEqual([]);
  });

  it('gère nom, description et formules', () => {
    let next = definitionReducer(BASE, { type: 'setName', name: { fr: 'Auto', en: 'Car' } });
    next = definitionReducer(next, { type: 'setDescription', description: { fr: 'Pour les particuliers' } });
    next = definitionReducer(next, { type: 'addCoverage', coverage: emptyCoverage() });
    next = definitionReducer(next, { type: 'addPlan', plan: emptyPlan() });
    next = definitionReducer(next, { type: 'updatePlan', index: 2, changes: { code: 'ECO', name: { fr: 'Éco' } } });
    next = definitionReducer(next, { type: 'removePlan', index: 0 });

    expect(next.name).toEqual({ fr: 'Auto', en: 'Car' });
    expect(next.description).toEqual({ fr: 'Pour les particuliers' });
    expect(next.coverages).toHaveLength(3);
    expect(next.plans.map((plan) => plan.code)).toEqual(['TOUS_RISQUES', 'ECO']);

    const withoutDescription = definitionReducer(next, { type: 'setDescription', description: undefined });
    expect(withoutDescription).not.toHaveProperty('description');
  });

  it('ajoute un taux par canal', () => {
    const one = definitionReducer(BASE, { type: 'addCommission', coverageIndex: 0, rate: { channel: 'BROKER', percent: '12' } });
    const two = definitionReducer(one, { type: 'addCommission', coverageIndex: 0, rate: { channel: 'GENERAL_AGENT', percent: '' } });
    const changed = definitionReducer(two, {
      type: 'updateCommission',
      coverageIndex: 0,
      commissionIndex: 1,
      rate: { channel: 'GENERAL_AGENT', percent: '10' },
    });

    expect(changed.coverages[0]!.commissions).toEqual([
      { channel: 'BROKER', percent: '12' },
      { channel: 'GENERAL_AGENT', percent: '10' },
    ]);
    expect(changed.coverages[1]!.commissions).toBeUndefined();
    expect(BASE.coverages[0]!.commissions).toBeUndefined();
  });

  it('retire un taux, et le barème vide disparaît de la définition', () => {
    const two = [
      { type: 'addCommission', coverageIndex: 0, rate: { channel: 'BROKER', percent: '12' } },
      { type: 'addCommission', coverageIndex: 0, rate: { channel: 'AGENCY', percent: '5' } },
    ] as const;
    const filled = two.reduce(definitionReducer, BASE);
    const one = definitionReducer(filled, { type: 'removeCommission', coverageIndex: 0, commissionIndex: 0 });
    const none = definitionReducer(one, { type: 'removeCommission', coverageIndex: 0, commissionIndex: 0 });

    expect(one.coverages[0]!.commissions).toEqual([{ channel: 'AGENCY', percent: '5' }]);
    expect(none.coverages[0]).not.toHaveProperty('commissions');
  });

  it('un canal déjà pris n’est plus proposé', () => {
    const filled = definitionReducer(BASE, { type: 'addCommission', coverageIndex: 0, rate: { channel: 'BROKER', percent: '12' } });
    const rc = filled.coverages[0]!;

    expect(freeChannels(coverage('VOL'))).toEqual(['AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT', 'BROKER']);
    expect(freeChannels(rc)).toEqual(['AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT']);
    expect(freeChannels(rc, 'BROKER')).toEqual(['AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT', 'BROKER']);
  });
});
