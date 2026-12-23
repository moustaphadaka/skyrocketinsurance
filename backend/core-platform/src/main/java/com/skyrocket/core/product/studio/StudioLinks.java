package com.skyrocket.core.product.studio;

import org.springframework.web.util.UriComponentsBuilder;

/** Chemins de l'atelier (contrat {@code product-studio.yaml}). */
final class StudioLinks {

    static final String BASE = "/api/v1/product-studio";
    static final String VERSIONS = BASE + "/versions";
    static final String PRODUCTS = BASE + "/products";
    static final String PRODUCT_VERSIONS = PRODUCTS + "/{code}/versions";
    static final String VERSION = PRODUCT_VERSIONS + "/{version}";
    static final String TABLE = VERSION + "/pricing/tables/{table}";
    static final String TESTS_WORKBOOK = VERSION + "/pricing/tests/workbook";

    private StudioLinks() {}

    static String version(String code, String number) {
        return UriComponentsBuilder.fromPath(VERSION).buildAndExpand(code, number).encode().toUriString();
    }

    /** Versions d'un produit dans la liste de l'atelier. */
    static String productVersions(String code) {
        return UriComponentsBuilder.fromPath(VERSIONS).queryParam("product", code).encode().build().toUriString();
    }
}
