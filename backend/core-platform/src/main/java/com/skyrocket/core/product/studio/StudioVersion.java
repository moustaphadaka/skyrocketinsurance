package com.skyrocket.core.product.studio;

import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Version de produit vue de l'atelier : définition, résultat des contrôles, visas, liens et actions
 * permises à l'appelant ({@code _templates}).
 */
public record StudioVersion(
        String code,
        String number,
        String status,
        String lineOfBusiness,
        String jurisdiction,
        CurrencyCode currency,
        boolean thirdPartyCarrier,
        JsonNode definition,
        String fingerprint,
        boolean checksPassed,
        Person createdBy,
        Approvals approvals,
        LocalDate commercialStart,
        Instant publishedAt,
        Instant statusChangedAt,
        Map<String, Link> _links,
        Map<String, HalFormsTemplate> _templates) {

    public record Person(String name) {}

    /** Visa donné : nom de son auteur et date. */
    public record Approval(String by, Instant at) {}

    /** Visas juridique et de l'assureur porteur ; {@code null} tant qu'ils n'ont pas été donnés. */
    public record Approvals(Approval legal, Approval carrier) {}
}
