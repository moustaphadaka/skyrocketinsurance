package com.skyrocket.core.referential;

import com.skyrocket.core.common.web.Link;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Représentations JSON des référentiels, libellés rendus dans la langue de la requête. */
final class ReferentialViews {

    private ReferentialViews() {}

    static final String BASE = "/api/v1/referentials";

    record ReferentialView(
            String code,
            String label,
            Labels labels,
            String description,
            String parentList,
            boolean hierarchical,
            List<AttributeView> attributes,
            List<Scope> scopes,
            Map<String, Link> _links) {

        static ReferentialView of(CodeList list, String language) {
            return new ReferentialView(
                    list.code(),
                    list.label().in(language),
                    list.label(),
                    list.description() == null ? null : list.description().in(language),
                    list.parentList(),
                    list.hierarchical(),
                    list.attributes().stream().map(attribute -> AttributeView.of(attribute, language)).toList(),
                    list.scopes(),
                    Map.of("self", new Link(BASE + "/" + list.code())));
        }
    }

    record AttributeView(String code, AttributeType type, String label, Labels labels, boolean required) {

        static AttributeView of(Attribute attribute, String language) {
            return new AttributeView(
                    attribute.code(), attribute.type(), attribute.label().in(language), attribute.label(), attribute.required());
        }
    }

    record ItemView(
            String code,
            String parent,
            String label,
            Labels labels,
            Map<String, Object> attributes,
            LocalDate validFrom,
            LocalDate validTo) {

        static ItemView of(CodeListItem item, String language) {
            return new ItemView(
                    item.code(),
                    item.parentCode(),
                    item.label().in(language),
                    item.label(),
                    item.attributes(),
                    item.validFrom(),
                    item.validTo());
        }
    }
}
