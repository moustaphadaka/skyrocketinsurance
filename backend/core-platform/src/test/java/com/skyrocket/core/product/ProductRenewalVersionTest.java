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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Version de renouvellement (§5.7) : la version du contrat tant qu'elle est en vente, sinon la version en vente du
 * produit la plus récemment publiée.
 */
class ProductRenewalVersionTest extends IntegrationTest {

    @Autowired
    ProductOffers offers;

    UUID tenant;

    @BeforeEach
    void publishedAuto() {
        tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant);
    }

    @Test
    void une_version_en_vente_se_renouvelle_sur_elle_meme() {
        PublishedProducts.version(tenant, "0.2", "PUBLISHED", "2027-10-01 08:00:00+00");

        assertThat(callAs(tenant, () -> offers.renewalVersion(AUTO, AUTO_VERSION))).isEqualTo(AUTO_VERSION);
    }

    @Test
    void une_version_retiree_se_renouvelle_sur_la_version_en_vente() {
        PublishedProducts.version(tenant, "0.2", "PUBLISHED", "2027-10-01 08:00:00+00");
        PublishedProducts.version(tenant, "0.3", "PUBLISHED", "2027-11-01 08:00:00+00");
        PublishedProducts.version(tenant, "0.4", "SUSPENDED", "2027-12-01 08:00:00+00");
        PublishedProducts.setStatus(tenant, "RETIRED");

        assertThat(callAs(tenant, () -> offers.renewalVersion(AUTO, AUTO_VERSION))).isEqualTo("0.3");
    }

    @Test
    void sans_version_en_vente_le_renouvellement_est_refuse() {
        PublishedProducts.setStatus(tenant, "SUSPENDED");

        Throwable thrown = catchThrowable(() -> callAs(tenant, () -> offers.renewalVersion(AUTO, AUTO_VERSION)));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).code()).isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
    }

    @Test
    void un_produit_inconnu_est_introuvable() {
        Throwable thrown = catchThrowable(() -> callAs(tenant, () -> offers.renewalVersion("MRH-XX", "1.0")));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }
}
