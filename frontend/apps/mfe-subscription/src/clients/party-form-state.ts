import type {
  ConsentPurpose,
  IdentifierType,
  MessageChannel,
  Party,
  PartyAddress,
  PartyConsentInput,
  PartyContactInput,
  PartyIdentifier,
  PartyInput,
  PartyKind,
} from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';

/** Indicatifs proposés devant un numéro saisi sans indicatif ; la Guinée d'abord (pays de lancement). */
export const DIAL_CODES = ['+224', '+221', '+225'] as const;

export interface PhoneDraft {
  dialCode: string;
  number: string;
  whatsapp: boolean;
}

export interface IdentifierDraft {
  type: IdentifierType;
  country: string;
  value: string;
  validUntil: string;
}

/** Saisie du formulaire client : des chaînes telles que tapées, converties en PartyInput à l'envoi. */
export interface PartyDraft {
  kind: PartyKind;
  firstName: string;
  lastName: string;
  birthDate: string;
  gender: '' | 'F' | 'M';
  legalName: string;
  legalForm: string;
  phones: PhoneDraft[];
  email: string;
  identifiers: IdentifierDraft[];
  divisionCode: string;
  line: string;
  latitude: string;
  longitude: string;
  plusCode: string;
  language: 'fr' | 'en';
  channel: MessageChannel;
}

export type ConsentChoices = Record<ConsentPurpose, boolean>;

export const CONSENT_PURPOSES: readonly ConsentPurpose[] = ['DATA_PROCESSING', 'MARKETING', 'AUTOMATED_DOCUMENT_PROCESSING'];

export function emptyPhone(): PhoneDraft {
  return { dialCode: '+224', number: '', whatsapp: false };
}

/** Nouvelle pièce : carte d'identité pour une personne, RCCM pour une organisation ; Guinée par défaut. */
export function emptyIdentifier(kind: PartyKind = 'PERSON'): IdentifierDraft {
  return { type: kind === 'PERSON' ? 'NATIONAL_ID' : 'RCCM', country: 'GN', value: '', validUntil: '' };
}

export function emptyDraft(): PartyDraft {
  return {
    kind: 'PERSON',
    firstName: '',
    lastName: '',
    birthDate: '',
    gender: '',
    legalName: '',
    legalForm: '',
    phones: [emptyPhone()],
    email: '',
    identifiers: [],
    divisionCode: '',
    line: '',
    latitude: '',
    longitude: '',
    plusCode: '',
    language: 'fr',
    channel: 'WHATSAPP',
  };
}

/** Sépare l'indicatif connu d'un numéro E.164 ; un indicatif inconnu reste dans le numéro. */
function phoneDraft(value: string, whatsapp: boolean): PhoneDraft {
  const dialCode = DIAL_CODES.find((code) => value.startsWith(code));
  return dialCode
    ? { dialCode, number: value.slice(dialCode.length), whatsapp }
    : { dialCode: '+224', number: value, whatsapp };
}

/** Saisie de départ de la modification : la fiche telle qu'enregistrée, téléphone principal en tête. */
export function draftFromParty(party: Party): PartyDraft {
  const phones = party.contacts
    .filter((contact) => contact.kind === 'PHONE')
    .sort((a, b) => Number(b.primary) - Number(a.primary))
    .map((contact) => phoneDraft(contact.value, contact.whatsapp));
  const email = party.contacts.find((contact) => contact.kind === 'EMAIL' && contact.primary)
    ?? party.contacts.find((contact) => contact.kind === 'EMAIL');
  return {
    kind: party.kind,
    firstName: party.person?.firstName ?? '',
    lastName: party.person?.lastName ?? '',
    birthDate: party.person?.birthDate ?? '',
    gender: party.person?.gender ?? '',
    legalName: party.organization?.legalName ?? '',
    legalForm: party.organization?.legalForm ?? '',
    phones: phones.length > 0 ? phones : [emptyPhone()],
    email: email?.value ?? '',
    identifiers: party.identifiers.map((identifier) => ({
      type: identifier.type,
      country: identifier.country,
      value: identifier.value,
      validUntil: identifier.validUntil ?? '',
    })),
    divisionCode: party.address?.divisionCode ?? '',
    line: party.address?.line ?? '',
    latitude: party.address?.latitude === undefined ? '' : String(party.address.latitude),
    longitude: party.address?.longitude === undefined ? '' : String(party.address.longitude),
    plusCode: party.address?.plusCode ?? '',
    language: party.preferredLanguage,
    channel: party.preferredChannel,
  };
}

/**
 * Numéro envoyé à l'API : un numéro déjà international (+… ou 00…) part tel quel, sinon l'indicatif choisi le
 * précède. Le serveur normalise (E.164) et refuse un numéro invalide sous /contacts/i/value.
 */
function phoneValue(phone: PhoneDraft): string {
  const number = phone.number.trim();
  if (number === '' || number.startsWith('+') || number.startsWith('00')) {
    return number;
  }
  return `${phone.dialCode} ${number}`;
}

function decimal(value: string): number | undefined {
  const text = value.trim().replace(',', '.');
  return text === '' || !/^[-+]?\d+(\.\d+)?$/.test(text) ? undefined : Number(text);
}

function address(draft: PartyDraft): PartyAddress | undefined {
  const divisionCode = draft.divisionCode.trim();
  const line = draft.line.trim();
  const latitude = decimal(draft.latitude);
  const longitude = decimal(draft.longitude);
  const plusCode = draft.plusCode.trim();
  const result: PartyAddress = {
    ...(divisionCode ? { divisionCode } : {}),
    ...(line ? { line } : {}),
    ...(latitude !== undefined ? { latitude } : {}),
    ...(longitude !== undefined ? { longitude } : {}),
    ...(plusCode ? { plusCode } : {}),
  };
  return Object.keys(result).length > 0 ? result : undefined;
}

/**
 * Corps PartyInput de la saisie : les champs vides ne sont pas envoyés. Les téléphones gardent l'ordre des
 * lignes (le premier est le principal), l'e-mail vient après : /contacts/i désigne donc la ligne i, ou l'e-mail.
 */
export function partyInput(draft: PartyDraft): PartyInput {
  const contacts: PartyContactInput[] = draft.phones.map((phone, index) => ({
    kind: 'PHONE',
    value: phoneValue(phone),
    primary: index === 0,
    whatsapp: phone.whatsapp,
  }));
  const email = draft.email.trim();
  if (email) {
    contacts.push({ kind: 'EMAIL', value: email });
  }
  const identifiers: PartyIdentifier[] = draft.identifiers.map((identifier) => ({
    type: identifier.type,
    country: identifier.country.trim().toUpperCase(),
    value: identifier.value.trim(),
    ...(identifier.validUntil ? { validUntil: identifier.validUntil } : {}),
  }));
  const place = address(draft);
  const input: PartyInput = {
    kind: draft.kind,
    identifiers,
    contacts,
    preferredLanguage: draft.language,
    preferredChannel: draft.channel,
    ...(place ? { address: place } : {}),
  };
  if (draft.kind === 'PERSON') {
    input.person = {
      firstName: draft.firstName.trim(),
      lastName: draft.lastName.trim(),
      ...(draft.birthDate ? { birthDate: draft.birthDate } : {}),
      ...(draft.gender ? { gender: draft.gender } : {}),
    };
  } else {
    const legalForm = draft.legalForm.trim();
    input.organization = { legalName: draft.legalName.trim(), ...(legalForm ? { legalForm } : {}) };
  }
  return input;
}

/** Consentements recueillis à la création, tous par l'intermédiaire (ASSISTED). */
export function consentsInput(choices: ConsentChoices): PartyConsentInput[] {
  return CONSENT_PURPOSES.map((purpose) => ({ purpose, granted: choices[purpose], channel: 'ASSISTED' }));
}

/** Champ du formulaire visé par un pointeur d'erreur de l'API (RFC 6901 sur PartyInput). */
export function formPointer(pointer: string, draft: PartyDraft): string {
  if (pointer === '/contacts') {
    return '/phones';
  }
  const contact = /^\/contacts\/(\d+)(\/.*)?$/.exec(pointer);
  if (contact) {
    const index = Number(contact[1]);
    return index < draft.phones.length ? `/phones/${index}` : '/email';
  }
  return pointer;
}

const LOCAL_MESSAGES = {
  fr: {
    decimal: 'Nombre décimal attendu (exemple : 9.5412).',
    together: 'Latitude et longitude vont ensemble.',
    consent: 'Le consentement au traitement des données est nécessaire pour créer le client.',
  },
  en: {
    decimal: 'Decimal number expected (example: 9.5412).',
    together: 'Latitude and longitude go together.',
    consent: 'Consent to data processing is required to create the client.',
  },
} as const;

/**
 * Contrôles faits avant tout appel : ce que l'API ne peut pas recevoir (coordonnées non numériques) ou refuserait
 * sûrement (création sans consentement au traitement des données). Le reste est validé par le serveur.
 */
export function localErrors(draft: PartyDraft, consents: ConsentChoices | undefined, locale: Locale): Map<string, string> {
  const messages = LOCAL_MESSAGES[locale];
  const errors = new Map<string, string>();
  for (const field of ['latitude', 'longitude'] as const) {
    if (draft[field].trim() !== '' && decimal(draft[field]) === undefined) {
      errors.set(`/address/${field}`, messages.decimal);
    }
  }
  const latitude = draft.latitude.trim() !== '';
  const longitude = draft.longitude.trim() !== '';
  if (latitude !== longitude && errors.size === 0) {
    errors.set(latitude ? '/address/longitude' : '/address/latitude', messages.together);
  }
  if (consents && !consents.DATA_PROCESSING) {
    errors.set('/consents', messages.consent);
  }
  return errors;
}
