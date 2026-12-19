package com.skyrocket.core.product;

import com.skyrocket.core.common.web.Link;
import java.time.LocalDate;
import java.util.Map;

/** Produit publié et sa version publiée la plus récente, tel que le décrit le contrat du catalogue. */
record CatalogProduct(
        String code,
        String name,
        String lineOfBusiness,
        String jurisdiction,
        CurrentVersion currentVersion,
        Map<String, Link> _links) {

    record CurrentVersion(String number, String status, LocalDate commercialStart) {}
}
