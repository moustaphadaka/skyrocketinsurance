import type { HalFormsProperty, HalFormsTemplate } from './types';

/** Nouvelle clé d'idempotence, à créer une fois par intention et à réutiliser à chaque nouvel essai. */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}

/** Vrai quand chaque propriété obligatoire du gabarit a une valeur non vide. */
export function requiredFilled(template: HalFormsTemplate, values: Record<string, string>): boolean {
  return template.properties.every((property) => !property.required || (values[property.name] ?? '').trim() !== '');
}

/** Corps de la requête : les seules propriétés du gabarit, sans les valeurs vides. */
export function templateBody(template: HalFormsTemplate, values: Record<string, string>): Record<string, string> {
  const body: Record<string, string> = {};
  for (const property of template.properties) {
    const value = (values[property.name] ?? '').trim();
    if (value !== '') {
      body[property.name] = value;
    }
  }
  return body;
}

export type { HalFormsProperty, HalFormsTemplate };
