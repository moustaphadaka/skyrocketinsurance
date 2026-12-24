import { describe, expect, it } from 'vitest';
import { ANSWERED, DRAFT, OFFER, QUESTIONNAIRE_OFFER } from './fixtures';
import { draftForOffer, draftFromQuote, emptyDraft, isDirty, optionalCoverages, quoteInput } from './quote-form-state';

describe('saisie du devis', () => {
  it('la_saisie_convertit_les_variables_selon_leur_type', () => {
    const draft = draftForOffer(
      {
        ...emptyDraft('2027-01-09'),
        plan: 'TIERS_PLUS',
        options: ['VOL', 'INCONNUE'],
        inputs: { puissanceFiscale: ' 7 ', energie: 'DIESEL', zone: '', valeurVenale: '5 000 000,50', antivol: true, ancien: 'x' },
      },
      OFFER,
    );

    const { input, errors } = quoteInput(draft, DRAFT.party.id, OFFER);

    expect(errors.size).toBe(0);
    expect(input).toEqual({
      partyId: DRAFT.party.id,
      productCode: 'AUTO-PART-GN',
      versionNumber: '0.1',
      plan: 'TIERS_PLUS',
      options: ['VOL'],
      inputs: { puissanceFiscale: 7, energie: 'DIESEL', valeurVenale: 5000000.5, antivol: true },
      effectiveDate: '2027-01-09',
    });
  });

  it('un_nombre_illisible_est_signale_sous_son_champ', () => {
    const draft = draftForOffer({ ...emptyDraft('2027-01-09'), inputs: { puissanceFiscale: 'sept' } }, OFFER);

    const { errors } = quoteInput(draft, DRAFT.party.id, OFFER);

    expect([...errors.keys()]).toEqual(['/inputs/puissanceFiscale']);
  });

  it('l_offre_fixe_le_produit_la_premiere_formule_et_les_valeurs_par_defaut', () => {
    const draft = draftForOffer(emptyDraft('2027-01-09'), OFFER);

    expect(draft.productCode).toBe('AUTO-PART-GN');
    expect(draft.versionNumber).toBe('0.1');
    expect(draft.plan).toBe('TIERS');
    expect(draft.inputs).toEqual({ puissanceFiscale: '', energie: '', zone: '', valeurVenale: '', antivol: false });
    expect(optionalCoverages(OFFER, 'TIERS')).toEqual([]);
    expect(optionalCoverages(OFFER, 'TIERS_PLUS').map((coverage) => coverage.code)).toEqual(['VOL']);
  });

  it('la_saisie_d_un_devis_se_relit_et_n_est_modifiee_qu_apres_un_changement', () => {
    const draft = draftFromQuote(DRAFT);

    expect(draft.inputs).toEqual({ puissanceFiscale: '7', energie: 'ESSENCE', zone: 'CONAKRY', valeurVenale: '5000000', antivol: false });
    expect(isDirty(draftForOffer(draft, OFFER), DRAFT, OFFER)).toBe(false);
    expect(isDirty({ ...draft, plan: 'TIERS_PLUS' }, DRAFT, OFFER)).toBe(true);
  });

  it('quote_input_envoie_les_reponses_posees', () => {
    const draft = draftForOffer(
      {
        ...emptyDraft('2027-01-09'),
        inputs: { puissanceFiscale: '9' },
        answers: {
          usage: 'PRIVE', puissanceFiscale: ' 7 ', energie: 'ESSENCE', valeurVenale: '5 000 000', antivol: false,
          antivolMarque: 'Kryptos', zone: 'CONAKRY', transportRemunere: '', inconnue: 'x',
        },
      },
      QUESTIONNAIRE_OFFER,
    );

    const { input, errors } = quoteInput(draft, DRAFT.party.id, QUESTIONNAIRE_OFFER);

    expect(errors.size).toBe(0);
    expect(input).toEqual({
      partyId: DRAFT.party.id,
      productCode: 'AUTO-PART-GN',
      versionNumber: '0.1',
      plan: 'TIERS',
      options: [],
      answers: { usage: 'PRIVE', puissanceFiscale: 7, energie: 'ESSENCE', valeurVenale: 5000000, antivol: false, zone: 'CONAKRY' },
      effectiveDate: '2027-01-09',
    });
    const wrong = { ...draft, answers: { ...draft.answers, puissanceFiscale: '60' } };
    expect(quoteInput(wrong, DRAFT.party.id, QUESTIONNAIRE_OFFER).errors.get('/answers/puissanceFiscale'))
      .toEqual({ key: 'questionnaire.errors.between', params: { minimum: '1', maximum: '50' } });
    const saved = draftFromQuote(ANSWERED);
    expect(saved.answers.puissanceFiscale).toBe('7');
    expect(saved.answers.antivol).toBe(false);
    expect(isDirty(draftForOffer(saved, QUESTIONNAIRE_OFFER), ANSWERED, QUESTIONNAIRE_OFFER)).toBe(false);
  });
});
