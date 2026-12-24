package com.skyrocket.core.org;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.OrgViews.BrandRequest;
import com.skyrocket.core.org.OrgViews.CreateOrganizationRequest;
import com.skyrocket.core.org.OrgViews.UpdateOrganizationRequest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Règles de l'organisation : écriture réservée à TENANT_ADMIN, arbre sans cycle, journal de chaque changement. */
@Service
class OrganizationService {

    static final String TENANT_ADMIN = "TENANT_ADMIN";
    static final String DEFAULT_COLOR = "#0B3D91";
    static final Pattern COLOR = Pattern.compile("^#[0-9A-F]{6}$");

    private final OrgRepository org;
    private final AuditTrail audit;

    OrganizationService(OrgRepository org, AuditTrail audit) {
        this.org = org;
        this.audit = audit;
    }

    OrganizationTree tree() {
        TenantContext.require();
        return new OrganizationTree(org.organizations());
    }

    Organization find(String code) {
        TenantContext.require();
        return org.organization(code).orElseThrow(() -> Violations.notFound(
                "Aucune organisation " + code + " dans votre locataire.", "No organization " + code + " in your tenant."));
    }

    @Transactional
    Organization create(Actor actor, CreateOrganizationRequest request) {
        actor.requireAnyRole(TENANT_ADMIN);
        TenantContext.require();
        Violations violations = new Violations();
        violations.matches("/code", request.code(), Violations.CODE, "AG-MATOTO");
        violations.text("/name", request.name(), 200);
        OrganizationKind kind = violations.oneOf("/kind", request.kind(), OrganizationKind.class);
        if (violations.matches("/legalEntity", request.legalEntity(), Violations.CODE, "SKYROCKET-GN")
                && org.legalEntity(request.legalEntity()).isEmpty()) {
            violations.add("/legalEntity", "UNKNOWN_VALUE", "Entité légale inconnue : " + request.legalEntity() + ".",
                    "Unknown legal entity: " + request.legalEntity() + ".");
        }
        if (violations.isEmpty() && request.parent() != null) {
            checkParent(violations, request.parent(), request.legalEntity());
        }
        violations.throwIfAny();
        Organization created;
        try {
            created = org.insert(new Organization(null, request.code(), request.name().strip(), kind,
                    request.legalEntity(), request.parent(), OrganizationStatus.ACTIVE, 0));
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.RESOURCE_ALREADY_EXISTS, LocalizedMessage.of(
                    "Le code " + request.code() + " est déjà pris dans votre locataire.",
                    "Code " + request.code() + " is already taken in your tenant."));
        }
        audit.record(new AuditRecord("organization.created", "ORGANIZATION", created.id(), created.code(), actor,
                details(created)));
        return created;
    }

    @Transactional
    Organization update(Actor actor, String code, UpdateOrganizationRequest request, LongConsumer precondition) {
        actor.requireAnyRole(TENANT_ADMIN);
        Organization current = find(code);
        precondition.accept(current.version());
        Violations violations = new Violations();
        violations.text("/name", request.name(), 200);
        OrganizationStatus status = violations.oneOf("/status", request.status(), OrganizationStatus.class);
        if (request.parent() != null) {
            OrganizationTree tree = new OrganizationTree(org.organizations());
            if (tree.isSelfOrDescendant(request.parent(), code)) {
                violations.add("/parent", "CYCLE",
                        request.parent() + " est " + (request.parent().equals(code) ? "l'organisation elle-même" : "un descendant de " + code)
                                + " : l'arbre deviendrait un cycle.",
                        request.parent() + " is " + (request.parent().equals(code) ? "the organization itself" : "a descendant of " + code)
                                + ": the tree would become a cycle.");
            } else if (status != OrganizationStatus.CLOSED) {
                checkParent(violations, request.parent(), current.legalEntity());
            } else {
                checkParentKnown(violations, request.parent(), current.legalEntity());
            }
        }
        violations.throwIfAny();
        if (status == OrganizationStatus.CLOSED && current.status() == OrganizationStatus.ACTIVE
                && new OrganizationTree(org.organizations()).hasOpenChildren(code)) {
            throw new BusinessException(ErrorCode.RESOURCE_IN_USE, LocalizedMessage.of(
                    "L'organisation " + code + " a encore des organisations ouvertes : fermez-les ou déplacez-les d'abord.",
                    "Organization " + code + " still has open organizations: close or move them first."));
        }
        Organization updated = org.update(new Organization(current.id(), code, request.name().strip(), current.kind(),
                current.legalEntity(), request.parent(), status, current.version()), current.version());
        Map<String, Object> details = details(updated);
        details.put("previousParent", current.parent());
        details.put("previousStatus", current.status().name());
        audit.record(new AuditRecord("organization.updated", "ORGANIZATION", updated.id(), updated.code(), actor, details));
        return updated;
    }

    /** Parent connu, de la même entité légale, et ouvert. */
    private void checkParent(Violations violations, String parent, String legalEntity) {
        Organization found = checkParentKnown(violations, parent, legalEntity);
        if (found != null && found.status() == OrganizationStatus.CLOSED) {
            violations.add("/parent", "CLOSED", "L'organisation " + parent + " est fermée.",
                    "Organization " + parent + " is closed.");
        }
    }

    private Organization checkParentKnown(Violations violations, String parent, String legalEntity) {
        Organization found = org.organization(parent).orElse(null);
        if (found == null) {
            violations.add("/parent", "UNKNOWN_VALUE", "Organisation inconnue : " + parent + ".",
                    "Unknown organization: " + parent + ".");
            return null;
        }
        if (!found.legalEntity().equals(legalEntity)) {
            violations.add("/parent", "OTHER_LEGAL_ENTITY",
                    "L'organisation " + parent + " appartient à l'entité " + found.legalEntity() + ", pas à " + legalEntity + ".",
                    "Organization " + parent + " belongs to entity " + found.legalEntity() + ", not " + legalEntity + ".");
            return null;
        }
        return found;
    }

    Brand brand() {
        TenantContext.require();
        return org.brand().orElseGet(() -> new Brand(org.tenantName(), DEFAULT_COLOR, 0));
    }

    @Transactional
    Brand updateBrand(Actor actor, BrandRequest request, LongConsumer precondition) {
        actor.requireAnyRole(TENANT_ADMIN);
        Brand current = brand();
        precondition.accept(current.version());
        Violations violations = new Violations();
        violations.text("/displayName", request.displayName(), 80);
        violations.matches("/primaryColor", request.primaryColor(), COLOR, "#0B3D91");
        violations.throwIfAny();
        Brand saved = org.saveBrand(new Brand(request.displayName().strip(), request.primaryColor(), 0), current.version());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("displayName", saved.displayName());
        details.put("primaryColor", saved.primaryColor());
        audit.record(new AuditRecord("brand.updated", "BRAND", null, saved.displayName(), actor, details));
        return saved;
    }

    List<LegalEntity> legalEntities() {
        TenantContext.require();
        return org.legalEntities();
    }

    private static Map<String, Object> details(Organization organization) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", organization.name());
        details.put("kind", organization.kind().name());
        details.put("legalEntity", organization.legalEntity());
        details.put("parent", organization.parent());
        details.put("status", organization.status().name());
        return details;
    }
}
