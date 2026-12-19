package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Jeu de test (§4.3) : formule, options demandées, entrées et primes attendues par garantie et au total,
 * à {@code tolerance} près (JSON {@code expected: {coverages, total, invoiceTotal}} ; tolérance absente = 0).
 * {@code expectedInvoiceTotal}, facultative, est la prime TTC attendue de la quittance.
 */
public record PricingTest(
        String code,
        LocalizedText label,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        Map<String, BigDecimal> expectedCoverages,
        BigDecimal expectedTotal,
        BigDecimal tolerance,
        BigDecimal expectedInvoiceTotal) {

    public PricingTest {
        options = List.copyOf(options);
        inputs = Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
        expectedCoverages = Collections.unmodifiableMap(new LinkedHashMap<>(expectedCoverages));
    }
}
