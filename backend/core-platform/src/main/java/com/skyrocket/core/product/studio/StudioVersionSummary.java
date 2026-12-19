package com.skyrocket.core.product.studio;

import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.Link;
import java.time.Instant;
import java.util.Map;

/** Élément de la liste des versions de l'atelier, avec les actions permises à l'appelant. */
public record StudioVersionSummary(
        String code,
        String number,
        String name,
        String lineOfBusiness,
        String jurisdiction,
        String status,
        Instant statusChangedAt,
        Map<String, Link> _links,
        Map<String, HalFormsTemplate> _templates) {}
