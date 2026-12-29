package com.skyrocket.core.portal;

import com.skyrocket.core.org.PublicBrand;
import com.skyrocket.core.org.TenantDirectory;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** API de l'espace client (contrat {@code portal.yaml}) ; réponses jamais mises en cache. */
@RestController
class PortalController {

    private final TenantDirectory directory;

    PortalController(TenantDirectory directory) {
        this.directory = directory;
    }

    @GetMapping("/api/v1/portal/{tenant}/brand")
    ResponseEntity<BrandView> getPortalBrand(@PathVariable String tenant) {
        PublicBrand brand = directory.brand(tenant).orElseThrow(() -> unknownTenant(tenant));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new BrandView(brand.code(), brand.name(), brand.primaryColor()));
    }

    static BusinessException unknownTenant(String code) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Aucun espace client « " + code + " ».", "No customer portal \"" + code + "\"."));
    }

    /** Marque publique : code du locataire, nom affiché et couleur principale. */
    record BrandView(String code, String name, String primaryColor) {}
}
