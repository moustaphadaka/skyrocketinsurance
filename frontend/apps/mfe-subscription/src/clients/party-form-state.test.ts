import { party } from '@skyrocket/api-client/testing';
import { describe, expect, it } from 'vitest';
import { consentsInput, draftFromParty, emptyDraft, formPointer, localErrors, partyInput, type PartyDraft } from './party-form-state';

function draft(overrides: Partial<PartyDraft> = {}): PartyDraft {
  return { ...emptyDraft(), firstName: 'Mamadou', lastName: 'Diallo', ...overrides };
}

describe('état du formulaire client', () => {
  it('un_numero_sans_indicatif_garde_la_saisie_et_le_pays_par_defaut', () => {
    expect(emptyDraft().phones).toEqual([{ dialCode: '+224', number: '', whatsapp: false }]);

    const input = partyInput(
      draft({
        phones: [
          { dialCode: '+224', number: ' 622 12 34 56 ', whatsapp: true },
          { dialCode: '+221', number: '77 123 45 67', whatsapp: false },
          { dialCode: '+224', number: '+33 6 12 34 56 78', whatsapp: false },
          { dialCode: '+224', number: '00225 07 00 00 00 00', whatsapp: false },
        ],
      }),
    );

    expect(input.contacts).toEqual([
      { kind: 'PHONE', value: '+224 622 12 34 56', primary: true, whatsapp: true },
      { kind: 'PHONE', value: '+221 77 123 45 67', primary: false, whatsapp: false },
      { kind: 'PHONE', value: '+33 6 12 34 56 78', primary: false, whatsapp: false },
      { kind: 'PHONE', value: '00225 07 00 00 00 00', primary: false, whatsapp: false },
    ]);
  });

  it('les_champs_vides_ne_sont_pas_envoyes', () => {
    const input = partyInput(draft({ phones: [{ dialCode: '+224', number: '622123456', whatsapp: false }] }));

    expect(input).toEqual({
      kind: 'PERSON',
      person: { firstName: 'Mamadou', lastName: 'Diallo' },
      identifiers: [],
      contacts: [{ kind: 'PHONE', value: '+224 622123456', primary: true, whatsapp: false }],
      preferredLanguage: 'fr',
      preferredChannel: 'WHATSAPP',
    });
  });

  it('une_organisation_envoie_sa_raison_sociale_l_adresse_et_l_e_mail', () => {
    const input = partyInput(
      draft({
        kind: 'ORGANIZATION',
        legalName: ' Transports Kaba ',
        legalForm: 'SARL',
        email: 'contact@kaba.gn',
        divisionCode: 'GN-C-MAT',
        line: 'Route du Niger',
        latitude: '9,55',
        longitude: '-13.65',
        phones: [{ dialCode: '+224', number: '622000011', whatsapp: false }],
      }),
    );

    expect(input.person).toBeUndefined();
    expect(input.organization).toEqual({ legalName: 'Transports Kaba', legalForm: 'SARL' });
    expect(input.address).toEqual({ divisionCode: 'GN-C-MAT', line: 'Route du Niger', latitude: 9.55, longitude: -13.65 });
    expect(input.contacts[1]).toEqual({ kind: 'EMAIL', value: 'contact@kaba.gn' });
  });

  it('les_erreurs_du_serveur_visent_le_champ_saisi', () => {
    const withEmail = draft({
      email: 'contact@kaba.gn',
      phones: [
        { dialCode: '+224', number: '622000011', whatsapp: false },
        { dialCode: '+224', number: '', whatsapp: false },
      ],
    });

    expect(formPointer('/contacts/2/value', withEmail)).toBe('/email');
    expect(formPointer('/contacts/2/whatsapp', withEmail)).toBe('/email');
    expect(formPointer('/contacts/1/value', withEmail)).toBe('/phones/1');
    expect(formPointer('/contacts', withEmail)).toBe('/phones');
    expect(formPointer('/person/lastName', withEmail)).toBe('/person/lastName');
    expect(partyInput(withEmail).contacts[1]).toEqual({ kind: 'PHONE', value: '', primary: false, whatsapp: false });
  });

  it('les_controles_locaux_exigent_le_consentement_et_des_coordonnees_numeriques', () => {
    const consents = { DATA_PROCESSING: false, MARKETING: false, AUTOMATED_DOCUMENT_PROCESSING: false };

    expect(localErrors(draft({ latitude: '9,5x', longitude: '-13.6' }), consents, 'fr')).toEqual(
      new Map([
        ['/address/latitude', 'Nombre décimal attendu (exemple : 9.5412).'],
        ['/consents', 'Le consentement au traitement des données est nécessaire pour créer le client.'],
      ]),
    );
    expect(localErrors(draft({ latitude: '9.5' }), undefined, 'en')).toEqual(
      new Map([['/address/longitude', 'Latitude and longitude go together.']]),
    );
  });

  it('la_fiche_existante_remplit_le_formulaire_de_modification', () => {
    const existing = draftFromParty(party());

    expect(existing).toMatchObject({
      kind: 'PERSON',
      firstName: 'Mamadou',
      lastName: 'Diallo',
      birthDate: '1985-03-12',
      gender: 'M',
      phones: [{ dialCode: '+224', number: '622123456', whatsapp: true }],
      identifiers: [{ type: 'NATIONAL_ID', country: 'GN', value: 'GN19850312', validUntil: '2030-03-12' }],
      divisionCode: 'GN-C-KAL',
      line: 'Quartier Almamya',
      language: 'fr',
    });
    expect(partyInput(existing).contacts[0]).toEqual({
      kind: 'PHONE',
      value: '+224 622123456',
      primary: true,
      whatsapp: true,
    });
  });

  it('les_consentements_cochent_les_finalites_accordees', () => {
    expect(consentsInput({ DATA_PROCESSING: true, MARKETING: false, AUTOMATED_DOCUMENT_PROCESSING: true })).toEqual([
      { purpose: 'DATA_PROCESSING', granted: true, channel: 'ASSISTED' },
      { purpose: 'MARKETING', granted: false, channel: 'ASSISTED' },
      { purpose: 'AUTOMATED_DOCUMENT_PROCESSING', granted: true, channel: 'ASSISTED' },
    ]);
  });
});
