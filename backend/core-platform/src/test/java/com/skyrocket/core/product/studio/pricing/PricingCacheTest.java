package com.skyrocket.core.product.studio.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.kernel.money.CurrencyCode;
import org.junit.jupiter.api.Test;

class PricingCacheTest {

    static final ProductDefinition AUTO = DefinitionReader.read(Fixtures.autoParticulierWithPricing());

    @Test
    void une_meme_empreinte_dans_une_meme_devise_n_est_evaluee_qu_une_fois() {
        PricingCache cache = new PricingCache();

        PricingCache.Evaluation first = cache.evaluate("f1", CurrencyCode.GNF, AUTO);
        PricingCache.Evaluation second = cache.evaluate("f1", CurrencyCode.GNF, AUTO);

        assertThat(second).isSameAs(first);
        assertThat(first.compiled().executable()).isTrue();
        assertThat(first.report().passed()).isTrue();
    }

    @Test
    void la_devise_fait_partie_de_la_cle() {
        PricingCache cache = new PricingCache();

        PricingCache.Evaluation gnf = cache.evaluate("f1", CurrencyCode.GNF, AUTO);
        PricingCache.Evaluation usd = cache.evaluate("f1", CurrencyCode.USD, AUTO);

        assertThat(usd).isNotSameAs(gnf);
    }

    @Test
    void au_dela_de_la_capacite_l_entree_la_moins_recemment_lue_est_ecartee() {
        PricingCache cache = new PricingCache(2);
        PricingCache.Evaluation a = cache.evaluate("a", CurrencyCode.GNF, AUTO);
        PricingCache.Evaluation b = cache.evaluate("b", CurrencyCode.GNF, AUTO);
        cache.evaluate("a", CurrencyCode.GNF, AUTO);

        cache.evaluate("c", CurrencyCode.GNF, AUTO);

        assertThat(cache.evaluate("a", CurrencyCode.GNF, AUTO)).isSameAs(a);
        assertThat(cache.evaluate("b", CurrencyCode.GNF, AUTO)).isNotSameAs(b);
        assertThat(PricingCache.CAPACITY).isEqualTo(256);
    }
}
