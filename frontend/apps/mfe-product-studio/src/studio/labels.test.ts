import { describe, expect, it } from 'vitest';
import { decimalDifference } from './labels';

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
