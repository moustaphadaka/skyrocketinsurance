import type { ProductOffer, ProductOfferCoverage, ProductOfferVariable, Quote, QuoteInput } from '@skyrocket/api-client';

/** Valeur saisie d'une variable : texte tel que tapé (nombres compris), ou case cochée. */
export type InputValue = string | boolean;

/** Saisie d'un devis telle que l'écran la tient ; convertie par {@link quoteInput} au moment de l'envoi. */
export interface QuoteDraft {
  productCode: string;
  versionNumber: string;
  plan: string;
  options: string[];
  inputs: Record<string, InputValue>;
  effectiveDate: string;
}

/** Erreurs de saisie relevées avant l'envoi, par pointeur JSON du champ ; la valeur est une clé de message. */
export type LocalErrors = Map<string, string>;

/** Aujourd'hui au sens de l'API (UTC) : la date d'effet ne peut pas le précéder. */
export function todayUtc(): string {
  return new Date().toISOString().slice(0, 10);
}

export function emptyDraft(today: string): QuoteDraft {
  return { productCode: '', versionNumber: '', plan: '', options: [], inputs: {}, effectiveDate: today };
}

/** Garanties optionnelles de la formule, à demander une à une. */
export function optionalCoverages(offer: ProductOffer, plan: string): ProductOfferCoverage[] {
  return offer.plans.find((candidate) => candidate.code === plan)?.coverages.filter((coverage) => !coverage.included) ?? [];
}

function defaultValue(variable: ProductOfferVariable): InputValue {
  return variable.type === 'BOOLEAN' ? false : '';
}

/**
 * Saisie ajustée à l'offre : produit et version de l'offre, formule connue (la première sinon), options de la
 * formule seulement, une valeur par variable (celle saisie si elle a le bon type, sinon la valeur vide).
 * Sans effet sur une saisie déjà ajustée.
 */
export function draftForOffer(draft: QuoteDraft, offer: ProductOffer): QuoteDraft {
  const plan = offer.plans.some((candidate) => candidate.code === draft.plan) ? draft.plan : (offer.plans[0]?.code ?? '');
  const optional = new Set(optionalCoverages(offer, plan).map((coverage) => coverage.code));
  const inputs: Record<string, InputValue> = {};
  for (const variable of offer.variables) {
    const value = draft.inputs[variable.code];
    inputs[variable.code] =
      value !== undefined && typeof value === typeof defaultValue(variable) ? value : defaultValue(variable);
  }
  return {
    productCode: offer.productCode,
    versionNumber: offer.versionNumber,
    plan,
    options: draft.options.filter((option) => optional.has(option)),
    inputs,
    effectiveDate: draft.effectiveDate,
  };
}

/** Saisie d'un devis enregistré : nombres et textes en chaînes, cases en booléens. */
export function draftFromQuote(quote: Quote): QuoteDraft {
  const inputs: Record<string, InputValue> = {};
  for (const [code, value] of Object.entries(quote.inputs ?? {})) {
    inputs[code] = typeof value === 'boolean' ? value : value === null || value === undefined ? '' : String(value);
  }
  return {
    productCode: quote.product.code,
    versionNumber: quote.product.version,
    plan: quote.plan,
    options: [...quote.options],
    inputs,
    effectiveDate: quote.effectiveDate,
  };
}

/** Nombre tapé à la main : espaces de milliers ignorés, virgule ou point décimal ; undefined s'il est illisible. */
export function parseNumber(value: string): number | undefined {
  const compact = value.replace(/[\s\u00a0\u202f]/g, '').replace(',', '.');
  return /^-?\d+(\.\d+)?$/.test(compact) ? Number(compact) : undefined;
}

/**
 * Corps de création ou de modification : chaque variable de l'offre convertie selon son type, les valeurs vides
 * omises (la tarification dira ce qui manque), les nombres illisibles signalés sous leur champ.
 */
export function quoteInput(
  draft: QuoteDraft,
  partyId: string,
  offer: ProductOffer,
): { input: QuoteInput; errors: LocalErrors } {
  const errors: LocalErrors = new Map();
  const inputs: Record<string, unknown> = {};
  for (const variable of offer.variables) {
    const value = draft.inputs[variable.code];
    if (variable.type === 'BOOLEAN') {
      inputs[variable.code] = value === true;
      continue;
    }
    const raw = typeof value === 'string' ? value.trim() : '';
    if (raw === '') {
      continue;
    }
    if (variable.type === 'NUMBER') {
      const number = parseNumber(raw);
      if (number === undefined) {
        errors.set(`/inputs/${variable.code}`, 'subscription.quote.errors.number');
      } else {
        inputs[variable.code] = number;
      }
    } else {
      inputs[variable.code] = raw;
    }
  }
  return {
    input: {
      partyId,
      productCode: draft.productCode,
      versionNumber: draft.versionNumber,
      plan: draft.plan,
      options: [...draft.options],
      inputs,
      effectiveDate: draft.effectiveDate,
    },
    errors,
  };
}

/** Vrai si la saisie diffère de celle du devis enregistré. */
export function isDirty(draft: QuoteDraft, quote: Quote, offer: ProductOffer): boolean {
  const saved = quoteInput(draftForOffer(draftFromQuote(quote), offer), quote.party.id, offer).input;
  const current = quoteInput(draftForOffer(draft, offer), quote.party.id, offer).input;
  return JSON.stringify(current) !== JSON.stringify(saved);
}
