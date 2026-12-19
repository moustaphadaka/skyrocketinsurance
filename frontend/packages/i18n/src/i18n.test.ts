import { describe, expect, it } from 'vitest';
import { commonResources, createI18n, formatMoney, resolveLocale } from './index';

/** Intl sépare les milliers par des espaces insécables fines : on les ramène à des espaces simples. */
const normalize = (text: string) => text.replace(/[\u202f\u00a0]/g, ' ');

describe('resolveLocale', () => {
  it.each([
    ['en-US', 'en'],
    ['en', 'en'],
    ['fr-GN', 'fr'],
    ['pu', 'fr'],
    ['de-DE,en;q=0.8', 'en'],
    ['', 'fr'],
    [undefined, 'fr'],
  ])('« %s » donne %s', (input, expected) => {
    expect(resolveLocale(input)).toBe(expected);
  });
});

describe('formatMoney', () => {
  it('écrit les francs guinéens sans décimales, avec le symbole FG', () => {
    expect(normalize(formatMoney({ amount: '1685000', currency: 'GNF' }, 'fr'))).toBe('1 685 000 FG');
    expect(normalize(formatMoney({ amount: '1685000', currency: 'GNF' }, 'en'))).toBe('FG 1,685,000');
  });

  it('écrit le franc CFA et les devises à centimes', () => {
    expect(normalize(formatMoney({ amount: '1685000', currency: 'XOF' }, 'fr'))).toBe('1 685 000 F CFA');
    expect(normalize(formatMoney({ amount: '12.5', currency: 'USD' }, 'fr'))).toBe('12,50 $');
  });

  it('ne perd aucun chiffre sur les très grands montants', () => {
    expect(normalize(formatMoney({ amount: '123456789012345678901', currency: 'GNF' }, 'fr'))).toBe(
      '123 456 789 012 345 678 901 FG',
    );
  });

  it('refuse un montant qui n’est pas un nombre décimal', () => {
    expect(() => formatMoney({ amount: '12abc', currency: 'GNF' }, 'fr')).toThrow(/montant/i);
  });
});

describe('createI18n', () => {
  it('traduit dans la langue demandée', () => {
    expect(createI18n('en', commonResources).t('common.moduleUnavailable')).toBe('Module unavailable');
    expect(createI18n('fr', commonResources).t('common.moduleUnavailable')).toBe('Module indisponible');
  });

  it('se replie sur le français quand une traduction manque', () => {
    const i18n = createI18n('en', { fr: { demo: { seulementFr: 'Seulement en français' } }, en: { demo: {} } });
    expect(i18n.t('demo.seulementFr')).toBe('Seulement en français');
  });
});
