import { describe, expect, it } from 'vitest';
import { decimalDifference, formatRate, formatSignedRate } from './labels';

describe('decimalDifference', () => {
  it('soustrait deux montants entiers et garde le signe', () => {
    expect(decimalDifference('120000', '125000')).toBe('-5000');
    expect(decimalDifference('125000', '120000')).toBe('5000');
  });

  it('aligne les décimales sans arrondi binaire', () => {
    expect(decimalDifference('0.3', '0.1')).toBe('0.2');
    expect(decimalDifference('100.25', '100.5')).toBe('-0.25');
    expect(decimalDifference('-0.5', '1')).toBe('-1.5');
  });

  it('donne zéro pour deux montants égaux écrits différemment', () => {
    expect(decimalDifference('1.50', '1.5')).toBe('0.00');
  });
});

describe('formatRate', () => {
  /** Espaces insécables des nombres formatés remplacés par des espaces simples. */
  const plain = (value: string) => value.replace(/[\u00a0\u202f]/g, ' ');

  it('écrit un taux décimal en pourcentage français', () => {
    expect(plain(formatRate('0.1', 'fr'))).toBe('10 %');
    expect(plain(formatRate('0.10', 'fr'))).toBe('10 %');
    expect(plain(formatRate('0.025', 'fr'))).toBe('2,5 %');
  });

  it('écrit un taux décimal en pourcentage anglais', () => {
    expect(formatRate('0.1', 'en')).toBe('10%');
    expect(formatRate('0.025', 'en')).toBe('2.5%');
  });
});

describe('formatSignedRate', () => {
  it('écrit un écart relatif en pourcentage signé', () => {
    expect(formatSignedRate('0.0889', 'fr').replace(/[\u00a0\u202f]/g, ' ')).toBe('+8,89 %');
    expect(formatSignedRate('-0.025', 'en')).toBe('-2.5%');
    expect(formatSignedRate('0.0000', 'fr').replace(/[\u00a0\u202f]/g, ' ')).toBe('0 %');
  });
});
