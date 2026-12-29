package com.skyrocket.core.product;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static com.skyrocket.core.product.studio.PublishedProducts.AUTO;
import static com.skyrocket.core.product.studio.PublishedProducts.AUTO_VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Re-tarification d'un contrat en cours (§5.6) : la version figée du contrat se tarifie et s'offre encore quand elle
 * est suspendue ou retirée du catalogue, jamais si elle n'a pas été publiée.
 */
class ProductRepriceTest extends IntegrationTest {

    @Autowired
    ProductOffers offers;

    UUID tenant;

    @BeforeEach
    void publishedAuto() {
        tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant);
    }

    @Test
    void une_version_retiree_se_retarifie_au_meme_prix() {
        SaleRequest request = new SaleRequest("TIERS", List.of(), ProductOffersTest.tiersConakry(), ProductOffersTest.EFFECT);
        SalePrice sold = callAs(tenant, () -> offers.price(AUTO, AUTO_VERSION, request));

        PublishedProducts.setStatus(tenant, "RETIRED");
        SalePrice repriced = callAs(tenant, () -> offers.reprice(AUTO, AUTO_VERSION, request));
        Offer offer = callAs(tenant, () -> offers.reoffer(AUTO, AUTO_VERSION));

        assertThat(repriced).isEqualTo(sold);
        assertThat(offer.versionNumber()).isEqualTo(AUTO_VERSION);
    }

    @Test
    void une_version_suspendue_se_retarifie() {
        PublishedProducts.setStatus(tenant, "SUSPENDED");

        SalePrice repriced = callAs(tenant, () -> offers.reprice(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), ProductOffersTest.tiersConakry(), ProductOffersTest.EFFECT)));

        assertThat(repriced.invoice().total()).isEqualByComparingTo("157000");
    }

    @Test
    void une_version_en_brouillon_ne_se_retarifie_pas() {
        PublishedProducts.setStatus(tenant, "DRAFT");

        BusinessException refused = refusal(() -> offers.reprice(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), ProductOffersTest.tiersConakry(), ProductOffersTest.EFFECT)));

        assertThat(refused.code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(refusal(() -> offers.reoffer(AUTO, AUTO_VERSION)).code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
    }

    @Test
    void price_refuse_toujours_une_version_retiree() {
        PublishedProducts.setStatus(tenant, "RETIRED");

        BusinessException refused = refusal(() -> offers.price(AUTO, AUTO_VERSION,
                new SaleRequest("TIERS", List.of(), ProductOffersTest.tiersConakry(), ProductOffersTest.EFFECT)));

        assertThat(refused.code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(refusal(() -> offers.offer(AUTO, AUTO_VERSION)).code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
    }

    private BusinessException refusal(Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> callAs(tenant, action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }
}
