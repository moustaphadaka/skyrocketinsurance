package com.skyrocket.core.org;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import java.util.Map;

/** Représentations JSON de l'organisation. */
final class OrgViews {

    private OrgViews() {}

    static final String LEGAL_ENTITIES = "/api/v1/legal-entities";
    static final String ORGANIZATIONS = "/api/v1/organizations";
    static final String BRAND = "/api/v1/brand";

    static String organization(String code) {
        return ORGANIZATIONS + "/" + code;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OrganizationView(
            String code,
            String name,
            OrganizationKind kind,
            String legalEntity,
            String parent,
            OrganizationStatus status,
            int depth,
            long version,
            Map<String, Link> _links) {

        static OrganizationView of(Organization organization, int depth) {
            return new OrganizationView(organization.code(), organization.name(), organization.kind(),
                    organization.legalEntity(), organization.parent(), organization.status(), depth,
                    organization.version(), Map.of("self", new Link(organization(organization.code()))));
        }
    }

    record CreateOrganizationRequest(String code, String name, String kind, String legalEntity, String parent) {}

    record UpdateOrganizationRequest(String name, String parent, String status) {}

    record BrandRequest(String displayName, String primaryColor) {}
}
