package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Modèles tarifaires compilés et rapports de leurs jeux de tests, gardés par empreinte de définition et contexte
 * (devise, branche, juridiction, pack en vigueur — ou date quand aucun pack ne l'est, car elle figure dans les
 * constats) : une définition inchangée n'est compilée et testée qu'une fois par pack. Borné ({@value #CAPACITY}
 * entrées, la moins récemment lue sort la première). L'évaluation ne dépend que de la définition et de ce
 * contexte : une entrée sert quiconque présente la même empreinte.
 */
@Component
public class PricingCache {

    static final int CAPACITY = 256;

    /** Modèle compilé et rapport de ses jeux de tests. */
    public record Evaluation(CompiledPricing compiled, TestReport report) {}

    private record Key(
            String fingerprint,
            CurrencyCode currency,
            String lineOfBusiness,
            String jurisdiction,
            String pack,
            LocalDate dateWithoutPack) {

        static Key of(String fingerprint, PricingContext context) {
            JurisdictionPack pack = context.pack();
            return new Key(
                    fingerprint,
                    context.currency(),
                    context.lineOfBusiness(),
                    context.jurisdiction(),
                    pack == null ? null : pack.id(),
                    pack == null ? context.date() : null);
        }
    }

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

    /** Évaluation de {@code definition}, dont {@code fingerprint} est l'empreinte, dans {@code context}. */
    public Evaluation evaluate(String fingerprint, PricingContext context, ProductDefinition definition) {
        Key key = Key.of(fingerprint, context);
        synchronized (entries) {
            Evaluation cached = entries.get(key);
            if (cached != null) {
                return cached;
            }
        }
        // Calcul hors verrou : deux lectures simultanées d'une même définition calculent deux fois, sans gêne.
        CompiledPricing compiled = PricingCompiler.compile(definition, context);
        Evaluation evaluation = new Evaluation(compiled, PricingTests.run(compiled, definition, context));
        synchronized (entries) {
            Evaluation raced = entries.putIfAbsent(key, evaluation);
            return raced == null ? evaluation : raced;
        }
    }
}
