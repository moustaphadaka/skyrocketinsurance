package com.skyrocket.core.product;

import com.skyrocket.core.common.web.Link;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** Version publiée (publiée, suspendue ou retirée) d'un produit. */
record CatalogProductVersion(
        String productCode,
        String productName,
        String lineOfBusiness,
        String jurisdiction,
        String number,
        String status,
        LocalDate commercialStart,
        Instant publishedAt,
        Map<String, Link> _links) {}
