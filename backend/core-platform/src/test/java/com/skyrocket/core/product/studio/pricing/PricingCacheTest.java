package com.skyrocket.core.product.studio.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.TestPacks;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PricingCacheTest {

    static final ProductDefinition AUTO = DefinitionReader.read(Fixtures.autoParticulierWithPricing());

    static PricingContext context(CurrencyCode currency, JurisdictionPack pack) {
        return new PricingContext(currency, "AUTOMOBILE", "GN", LocalDate.parse("2026-12-19"), pack);
    }

    @Test
    void une_meme_empreinte_dans_une_meme_devise_n_est_evaluee_qu_une_fois() {
        PricingCache cache = new PricingCache();

        PricingCache.Evaluation first = cache.evaluate("f1", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);
        PricingCache.Evaluation second = cache.evaluate("f1", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);

        assertThat(second).isSameAs(first);
        assertThat(first.compiled().executable()).isTrue();
        assertThat(first.report().passed()).isTrue();
    }

    @Test
    void la_devise_fait_partie_de_la_cle() {
        PricingCache cache = new PricingCache();

        PricingCache.Evaluation gnf = cache.evaluate("f1", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);
        PricingCache.Evaluation usd = cache.evaluate("f1", context(CurrencyCode.USD, TestPacks.guinea()), AUTO);

        assertThat(usd).isNotSameAs(gnf);
    }

    @Test
    void au_dela_de_la_capacite_l_entree_la_moins_recemment_lue_est_ecartee() {
        PricingCache cache = new PricingCache(2);
        PricingCache.Evaluation a = cache.evaluate("a", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);
        PricingCache.Evaluation b = cache.evaluate("b", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);
        cache.evaluate("a", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);

        cache.evaluate("c", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);

        assertThat(cache.evaluate("a", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO)).isSameAs(a);
        assertThat(cache.evaluate("b", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO)).isNotSameAs(b);
        assertThat(PricingCache.CAPACITY).isEqualTo(256);
    }

    @Test
    void le_pack_en_vigueur_fait_partie_de_la_cle() {
        PricingCache cache = new PricingCache();

        PricingCache.Evaluation today = cache.evaluate("f1", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);
        PricingCache.Evaluation again = cache.evaluate("f1", context(CurrencyCode.GNF, TestPacks.guinea()), AUTO);
        PricingCache.Evaluation future =
                cache.evaluate("f1", context(CurrencyCode.GNF, TestPacks.guineaFuture()), AUTO);

        assertThat(again).isSameAs(today);
        assertThat(future).isNotSameAs(today);
    }
}
