import { describe, expect, it } from 'vitest';
import { answerError, answersPayload, displayOrder, emptyValues, parseDecimal, visibleCodes } from './logic';
import type { AnswerValue } from './model';
import { sampleModel } from './test-support';

const values = (given: Record<string, AnswerValue>) => ({ ...emptyValues(sampleModel()), ...given });

describe('logique du questionnaire', () => {
  it('une_question_conditionnelle_apparait_quand_sa_condition_tient', () => {
    const model = sampleModel();

    expect(displayOrder(model).map((question) => question.code)).toEqual([
      'usage', 'antivol', 'puissanceFiscale', 'valeurVenale', 'antivolMarque', 'dateAchat', 'modele',
    ]);
    expect([...visibleCodes(model, values({}))]).toEqual(['usage', 'antivol', 'puissanceFiscale', 'valeurVenale']);
    expect(visibleCodes(model, values({ antivol: true })).has('antivolMarque')).toBe(true);
    expect(visibleCodes(model, values({ antivol: false })).has('antivolMarque')).toBe(false);
    expect(visibleCodes(model, values({ valeurVenale: '50 000 000' })).has('dateAchat')).toBe(true);
    expect(visibleCodes(model, values({ valeurVenale: '49 999 999' })).has('dateAchat')).toBe(false);
  });

  it('une_condition_sur_une_question_masquee_est_fausse', () => {
    const model = sampleModel();

    expect(visibleCodes(model, values({ antivol: true, antivolMarque: 'X' })).has('modele')).toBe(true);
    expect(visibleCodes(model, values({ antivol: false, antivolMarque: 'X' })).has('modele')).toBe(false);
    expect(visibleCodes(model, values({ antivol: true, antivolMarque: '' })).has('modele')).toBe(false);
  });

  it('les_reponses_masquees_ou_vides_ne_partent_pas', () => {
    const { answers, errors } = answersPayload(sampleModel(), values({
      usage: 'PRIVE', antivol: false, antivolMarque: 'Kryptos', puissanceFiscale: '7', valeurVenale: ' 5 000 000 ',
      dateAchat: '2024-03-01',
    }));

    expect(answers).toEqual({ usage: 'PRIVE', antivol: false, puissanceFiscale: 7, valeurVenale: 5000000 });
    expect(errors.size).toBe(0);
    expect(answersPayload(sampleModel(), values({ usage: 'PRIVE' })).answers).toEqual({ usage: 'PRIVE' });
  });

  it('un_nombre_illisible_ou_hors_bornes_est_signale', () => {
    const model = sampleModel();
    const question = (code: string) => model.questions.find((candidate) => candidate.code === code)!;

    expect(parseDecimal('12,5')).toBe(12.5);
    expect(parseDecimal('1 000 000')).toBe(1000000);
    expect(parseDecimal('douze')).toBeUndefined();
    expect(answerError(question('puissanceFiscale'), 'sept')).toEqual({ key: 'number', params: {} });
    expect(answerError(question('puissanceFiscale'), '60')).toEqual({
      key: 'between', params: { minimum: '1', maximum: '50' },
    });
    expect(answerError(question('valeurVenale'), '-1')).toEqual({ key: 'atLeast', params: { minimum: '0' } });
    expect(answerError(question('puissanceFiscale'), '7')).toBeUndefined();
    expect(answerError(question('puissanceFiscale'), '')).toBeUndefined();
    expect(answerError(question('antivolMarque'), 'Kryptos K2000')).toEqual({ key: 'tooLong', params: { max: 10 } });
    expect(answerError(question('dateAchat'), '2024-13-01')).toEqual({ key: 'date', params: {} });
    expect(answerError(question('dateAchat'), '2024-03-01')).toBeUndefined();
    expect(answersPayload(model, values({ puissanceFiscale: '60' })).errors.get('/answers/puissanceFiscale')?.key)
      .toBe('between');
  });
});
