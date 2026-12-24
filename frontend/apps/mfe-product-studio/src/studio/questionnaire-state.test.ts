import { describe, expect, it } from 'vitest';
import { PRICING, QUESTIONNAIRE } from './questionnaire-fixtures';
import { questionnaireFromVariables, questionnaireReducer } from './questionnaire-state';

describe('état du questionnaire', () => {
  it('le_questionnaire_genere_couvre_chaque_variable', () => {
    const questionnaire = questionnaireFromVariables(PRICING);

    expect(questionnaire.steps).toEqual([
      { code: 'RISQUE', title: { fr: 'Déclaration du risque', en: 'Risk declaration' }, purpose: 'RISK' },
      { code: 'VENTE', title: { fr: 'Conditions de vente', en: 'Sale terms' }, purpose: 'SALE' },
    ]);
    expect(questionnaire.questions).toEqual([
      { code: 'puissanceFiscale', step: 'RISQUE', type: 'NUMBER', label: { fr: 'Puissance fiscale', en: 'Fiscal horsepower' }, required: true, contractual: true, variable: 'puissanceFiscale' },
      {
        code: 'energie', step: 'RISQUE', type: 'LIST', label: { fr: 'Énergie', en: 'Fuel' }, required: true, contractual: true, variable: 'energie',
        options: [{ value: 'ESSENCE', label: { fr: 'ESSENCE', en: 'ESSENCE' } }, { value: 'DIESEL', label: { fr: 'DIESEL', en: 'DIESEL' } }],
      },
      { code: 'antivol', step: 'RISQUE', type: 'BOOLEAN', label: { fr: 'Antivol agréé', en: 'Approved anti-theft device' }, required: true, contractual: true, variable: 'antivol' },
      { code: 'remise', step: 'VENTE', type: 'NUMBER', label: { fr: 'Remise (%)', en: 'Discount (%)' }, required: true, contractual: false, variable: 'remise' },
      {
        code: 'duree', step: 'VENTE', type: 'LIST', label: { fr: 'Durée', en: 'Term' }, required: true, contractual: false, variable: 'duree',
        options: [{ value: '12', label: { fr: '12', en: '12' } }, { value: '6', label: { fr: '6', en: '6' } }],
      },
    ]);
    const riskOnly = questionnaireFromVariables({ variables: [PRICING.variables![2]!] });
    expect(riskOnly.steps.map((step) => step.code)).toEqual(['RISQUE']);
  });

  it('monter_et_descendre_une_question', () => {
    // Questions de VEHICULE dans l'ordre : puissanceFiscale (1), energie (2), antivol (3), antivolMarque (4).
    const up = questionnaireReducer(QUESTIONNAIRE, { type: 'moveQuestion', index: 3, delta: -1 });
    expect(up.questions.map((question) => question.code)).toEqual([
      'usage', 'puissanceFiscale', 'antivol', 'energie', 'antivolMarque', 'remise', 'duree',
    ]);
    // La première question de son étape ne monte pas au-delà : rien ne change.
    expect(questionnaireReducer(QUESTIONNAIRE, { type: 'moveQuestion', index: 1, delta: -1 })).toBe(QUESTIONNAIRE);
    const down = questionnaireReducer(QUESTIONNAIRE, { type: 'moveQuestion', index: 1, delta: 1 });
    expect(down.questions.map((question) => question.code).slice(1, 3)).toEqual(['energie', 'puissanceFiscale']);
    const renamed = questionnaireReducer(QUESTIONNAIRE, { type: 'updateStep', index: 1, changes: { code: 'AUTO' } });
    expect(renamed.questions.filter((question) => question.step === 'AUTO')).toHaveLength(4);
    const steps = questionnaireReducer(QUESTIONNAIRE, { type: 'moveStep', index: 0, delta: 1 });
    expect(steps.steps.map((step) => step.code)).toEqual(['VEHICULE', 'BESOIN', 'CONDITIONS']);
  });
});
