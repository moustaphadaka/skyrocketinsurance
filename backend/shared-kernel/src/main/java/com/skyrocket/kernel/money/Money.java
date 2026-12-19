package com.skyrocket.kernel.money;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Montant dans une devise. Toujours accompagné de sa devise, jamais de flottant (§8.6, §9.6).
 *
 * <p>Le montant est normalisé (zéros décimaux superflus retirés) : deux montants égaux à des échelles
 * différentes sont égaux. Dans les APIs, il est écrit en chaîne décimale ({@link #amountAsString()}).
 */
public record Money(BigDecimal amount, CurrencyCode currency) {

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        amount = amount.stripTrailingZeros();
    }

    /** Crée un montant à partir de sa forme décimale, par exemple {@code "1685000"}. */
    public static Money of(String amount, CurrencyCode currency) {
        return new Money(new BigDecimal(amount), currency);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public Money times(BigDecimal factor) {
        return new Money(amount.multiply(factor), currency);
    }

    public Money round(RoundingRule rule) {
        return new Money(rule.apply(amount), currency);
    }

    /** Forme décimale du montant, sans exposant ni zéro superflu : {@code "1685000"}, {@code "12.5"}. */
    public String amountAsString() {
        return amount.toPlainString();
    }

    private void requireSameCurrency(Money other) {
        if (other.currency != currency) {
            throw new IllegalArgumentException(
                    "Opération impossible entre deux devises : " + currency + " et " + other.currency);
        }
    }
}
