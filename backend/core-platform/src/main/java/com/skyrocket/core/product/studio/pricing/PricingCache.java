package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.kernel.money.CurrencyCode;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Modèles tarifaires compilés et rapports de leurs jeux de tests, gardés par empreinte de définition et devise :
 * une définition inchangée n'est compilée et testée qu'une fois. Borné ({@value #CAPACITY} entrées, la moins
 * récemment lue sort la première). L'évaluation ne dépend que de la définition et de la devise : une entrée sert
 * quiconque présente la même empreinte.
 */
@Component
public class PricingCache {

    static final int CAPACITY = 256;

    /** Modèle compilé et rapport de ses jeux de tests. */
    public record Evaluation(CompiledPricing compiled, TestReport report) {}

    private record Key(String fingerprint, CurrencyCode currency) {}

    private final Map<Key, Evaluation> entries;

    public PricingCache() {
        this(CAPACITY);
    }

    PricingCache(int capacity) {
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Evaluation> eldest) {
                return size() > capacity;
            }
        };
    }

    /** Évaluation de {@code definition}, dont {@code fingerprint} est l'empreinte, pour un produit en {@code currency}. */
    public Evaluation evaluate(String fingerprint, CurrencyCode currency, ProductDefinition definition) {
        Key key = new Key(fingerprint, currency);
        synchronized (entries) {
            Evaluation cached = entries.get(key);
            if (cached != null) {
                return cached;
            }
        }
        // Calcul hors verrou : deux lectures simultanées d'une même définition calculent deux fois, sans gêne.
        // Contexte sans pack provisoire : la branche, la juridiction et le pack sont raccordés avec la quittance.
        CompiledPricing compiled = PricingCompiler.compile(definition, new PricingContext(currency, null, null, null, null));
        Evaluation evaluation = new Evaluation(compiled, PricingTests.run(compiled, definition, currency));
        synchronized (entries) {
            Evaluation raced = entries.putIfAbsent(key, evaluation);
            return raced == null ? evaluation : raced;
        }
    }
}
