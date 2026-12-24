package com.skyrocket.core.product;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

/** Catalogue des produits publiés du locataire de l'appelant (contrat {@code catalog.yaml}). */
@RestController
class CatalogController {

    static final String PRODUCTS = "/api/v1/catalog/products";
    static final String VERSION = PRODUCTS + "/{code}/versions/{version}";
    static final String OFFER = VERSION + "/offer";
    /** Rôles de vente : lecture de l'offre (§5.1). */
    static final String[] SELLERS = {"UNDERWRITER", "BROKER", "TENANT_ADMIN"};
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private final CatalogRepository catalog;
    private final ProductOffers offers;

    CatalogController(CatalogRepository catalog, ProductOffers offers) {
        this.catalog = catalog;
        this.offers = offers;
    }

    @GetMapping(path = PRODUCTS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<CatalogProduct>> listCatalogProducts(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        UUID tenant = TenantContext.require();
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        String afterCode = page.after() == null ? "" : page.after();
        List<CatalogRepository.PublishedProduct> rows = catalog.publishedProducts(tenant, afterCode, page.fetchSize());
        CursorPage<CatalogRepository.PublishedProduct> fetched =
                CursorPage.of(rows, page, CatalogRepository.PublishedProduct::code, request);

        String language = Languages.resolve(request);
        List<CatalogProduct> items = fetched.items().stream()
                .map(row -> new CatalogProduct(
                        row.code(),
                        row.name().in(language),
                        row.lineOfBusiness(),
                        row.jurisdiction(),
                        new CatalogProduct.CurrentVersion(row.versionNumber(), row.versionStatus(), row.commercialStart()),
                        Map.of("version", versionLink(row.code(), row.versionNumber()))))
                .toList();
        return localized(language, new CursorPage<>(items, fetched.nextCursor(), fetched._links()));
    }

    @GetMapping(path = VERSION, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CatalogProductVersion> getCatalogProductVersion(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        UUID tenant = TenantContext.require();
        CatalogRepository.PublishedVersion found = catalog.publishedVersion(tenant, code, version)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        LocalizedMessage.of(
                                "Aucune version publiée " + version + " du produit " + code + " dans votre catalogue.",
                                "No published version " + version + " of product " + code + " in your catalog.")));
        String language = Languages.resolve(request);
        return localized(
                language,
                new CatalogProductVersion(
                        found.code(),
                        found.name().in(language),
                        found.lineOfBusiness(),
                        found.jurisdiction(),
                        found.number(),
                        found.status(),
                        found.commercialStart(),
                        found.publishedAt(),
                        Map.of("self", versionLink(found.code(), found.number()), "catalog", new Link(PRODUCTS))));
    }

    /** Offre de vente d'une version publiée : formules, garanties, variables ; rôles de vente seulement. */
    @GetMapping(path = OFFER, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OfferView> getProductOffer(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        Actor.current().requireAnyRole(SELLERS);
        Offer offer = offers.offer(code, version);
        String language = Languages.resolve(request);
        return localized(language, OfferView.of(offer, language, Map.of(
                "self", new Link(UriComponentsBuilder.fromPath(OFFER).buildAndExpand(code, version).encode().toUriString()),
                "version", versionLink(offer.productCode(), offer.versionNumber()))));
    }

    private static Link versionLink(String code, String number) {
        return new Link(UriComponentsBuilder.fromPath(VERSION).buildAndExpand(code, number).encode().toUriString());
    }

    private static <T> ResponseEntity<T> localized(String language, T body) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_LANGUAGE, language).body(body);
    }
}
