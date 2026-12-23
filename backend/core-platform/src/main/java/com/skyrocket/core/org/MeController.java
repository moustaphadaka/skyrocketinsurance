package com.skyrocket.core.org;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.Languages;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.TreeSet;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Profil de l'utilisateur connecté : rôles du jeton, organisation de rattachement et entité légale. */
@RestController
class MeController {

    private final OrgRepository org;

    MeController(OrgRepository org) {
        this.org = org;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MeView(String username, List<String> roles, OrganizationRef organization, LegalEntityRef legalEntity) {}

    record OrganizationRef(String code, String name, OrganizationKind kind) {}

    record LegalEntityRef(String code, String name, String country, String currency, EntityRole role) {}

    @GetMapping(path = "/api/v1/me", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<MeView> getMe(HttpServletRequest request) {
        Actor actor = Actor.current();
        TenantContext.require();
        Organization organization = org.attachment(actor.username()).flatMap(org::organization).orElse(null);
        LegalEntity entity = organization == null ? null : org.legalEntity(organization.legalEntity()).orElse(null);
        MeView me = new MeView(
                actor.username(),
                List.copyOf(new TreeSet<>(actor.roles())),
                organization == null ? null : new OrganizationRef(organization.code(), organization.name(), organization.kind()),
                entity == null ? null : new LegalEntityRef(entity.code(), entity.name(), entity.country(), entity.currency(), entity.role()));
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request)).body(me);
    }
}
