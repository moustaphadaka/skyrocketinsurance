package com.skyrocket.kernel.money;

/**
 * Devises prises en charge (ISO 4217) et leur nombre de décimales usuel.
 *
 * <p>Le franc guinéen et le franc CFA n'ont pas de décimale en pratique (§1.1 du plan directeur).
 */
public enum CurrencyCode {
    GNF(0),
    XOF(0),
    USD(2),
    EUR(2);

    private final int decimals;

    CurrencyCode(int decimals) {
        this.decimals = decimals;
    }

    /** Nombre de décimales d'un montant présenté dans cette devise. */
    public int decimals() {
        return decimals;
    }
}
