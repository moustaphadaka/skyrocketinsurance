package com.skyrocket.core.org;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.org.OrgViews.BrandRequest;
import com.skyrocket.core.org.OrgViews.CreateOrganizationRequest;
import com.skyrocket.core.org.OrgViews.OrganizationView;
import com.skyrocket.core.org.OrgViews.UpdateOrganizationRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Entités légales, arbre des organisations et marque du locataire (§3.3). */
@RestController
class OrganizationController {

    static final int DEFAULT_LIMIT = 500;
    static final int MAX_LIMIT = 500;

    private final OrganizationService service;

    OrganizationController(OrganizationService service) {
        this.service = service;
    }

    @GetMapping(path = OrgViews.LEGAL_ENTITIES, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<LegalEntityView>> listLegalEntities(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(page(service.legalEntities(), LegalEntityView::of, cursor, limit, request));
    }

    record LegalEntityView(String code, String name, String country, String currency, EntityRole role) {
        static LegalEntityView of(LegalEntity entity) {
            return new LegalEntityView(entity.code(), entity.name(), entity.country(), entity.currency(), entity.role());
        }
    }

    @GetMapping(path = OrgViews.ORGANIZATIONS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<OrganizationView>> listOrganizations(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        List<OrganizationTree.Node> nodes = service.tree().ordered();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(page(nodes, node -> OrganizationView.of(node.organization(), node.depth()), cursor, limit, request));
    }

    @PostMapping(
            path = OrgViews.ORGANIZATIONS,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OrganizationView> createOrganization(
            @RequestBody CreateOrganizationRequest body, HttpServletRequest request) {
        Organization created = service.create(Actor.current(), body);
        return ResponseEntity.created(URI.create(OrgViews.organization(created.code())))
                .eTag(EntityTags.of(created.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(view(created));
    }

    @GetMapping(path = OrgViews.ORGANIZATIONS + "/{code}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OrganizationView> getOrganization(@PathVariable String code, HttpServletRequest request) {
        Organization organization = service.find(code);
        return ResponseEntity.ok()
                .eTag(EntityTags.of(organization.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(view(organization));
    }

    @PutMapping(
            path = OrgViews.ORGANIZATIONS + "/{code}",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OrganizationView> updateOrganization(
            @PathVariable String code, @RequestBody UpdateOrganizationRequest body, HttpServletRequest request) {
        Organization updated = service.update(Actor.current(), code, body,
                current -> EntityTags.requireMatch(request, current, OrgViews.organization(code)));
        return ResponseEntity.ok()
                .eTag(EntityTags.of(updated.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(view(updated));
    }

    @GetMapping(path = OrgViews.BRAND, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Brand> getBrand(HttpServletRequest request) {
        Brand brand = service.brand();
        return ResponseEntity.ok()
                .eTag(EntityTags.of(brand.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(brand);
    }

    @PutMapping(path = OrgViews.BRAND, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Brand> updateBrand(@RequestBody BrandRequest body, HttpServletRequest request) {
        Brand saved = service.updateBrand(Actor.current(), body,
                current -> EntityTags.requireMatch(request, current, OrgViews.BRAND));
        return ResponseEntity.ok()
                .eTag(EntityTags.of(saved.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(saved);
    }

    private OrganizationView view(Organization organization) {
        return OrganizationView.of(organization, service.tree().depth(organization.code()));
    }

    /** Page d'une liste déjà ordonnée : la position (à partir de 1) sert de clé de reprise. */
    static <T, V> CursorPage<V> page(
            List<T> all, Function<T, V> view, String cursor, Integer limit, HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Integer after = page.afterAs(Integer::valueOf);
        int from = after == null ? 0 : Math.max(0, after);
        List<Ranked<T>> rows = new ArrayList<>();
        for (int position = from; position < all.size() && rows.size() < page.fetchSize(); position++) {
            rows.add(new Ranked<>(position + 1, all.get(position)));
        }
        CursorPage<Ranked<T>> ranked = CursorPage.of(rows, page, row -> Integer.toString(row.position()), request);
        return new CursorPage<>(
                ranked.items().stream().map(row -> view.apply(row.item())).toList(), ranked.nextCursor(), ranked._links());
    }

    private record Ranked<T>(int position, T item) {}
}
