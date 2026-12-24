package com.skyrocket.core.org;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Utilisateurs du locataire : l'annuaire (Keycloak) tient l'identité et les rôles, la plateforme le rattachement
 * à une organisation. Réservé à TENANT_ADMIN ; un administrateur ne peut ni se retirer ce rôle ni se désactiver.
 */
@Service
class UserService {

    /** Rôles qu'un administrateur du locataire peut attribuer ; PLATFORM_ADMIN relève de l'opérateur. */
    static final Set<String> ASSIGNABLE_ROLES = Set.of(
            "PRODUCT_DESIGNER", "LEGAL_REVIEWER", "TENANT_ADMIN", "UNDERWRITER", "BROKER", "CLAIMS_HANDLER", "RISK_CARRIER");
    static final Set<String> RESERVED_ROLES = Set.of("PLATFORM_ADMIN");
    static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,62}$");
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    /** Utilisateur et son organisation de rattachement (code, ou {@code null}). */
    record User(DirectoryUser identity, String organization) {}

    /** Utilisateur créé et son mot de passe temporaire, rendu une seule fois. */
    record Created(User user, String temporaryPassword) {}

    record CreateUserRequest(
            String username, String firstName, String lastName, String email, String organization, List<String> roles) {}

    record AccessRequest(String organization, List<String> roles, Boolean enabled) {}

    private final IdentityDirectory directory;
    private final OrgRepository org;
    private final AuditTrail audit;

    UserService(IdentityDirectory directory, OrgRepository org, AuditTrail audit) {
        this.directory = directory;
        this.org = org;
        this.audit = audit;
    }

    List<User> users(Actor actor) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        UUID tenant = TenantContext.require();
        Map<String, String> attachments = org.attachments();
        return directory.users(tenant).stream()
                .map(identity -> new User(identity, attachments.get(identity.username())))
                .toList();
    }

    @Transactional
    Created create(Actor actor, CreateUserRequest request) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        UUID tenant = TenantContext.require();
        Violations violations = new Violations();
        violations.matches("/username", request.username(), USERNAME, "agent.matoto");
        violations.text("/firstName", request.firstName(), 100);
        violations.text("/lastName", request.lastName(), 100);
        violations.matches("/email", request.email(), EMAIL, "agent@skyrocket.example");
        checkOrganization(violations, request.organization());
        Set<String> roles = roles(violations, request.roles());
        violations.throwIfAny();
        org.attach(request.username(), request.organization());
        String password = directory.create(tenant, new NewDirectoryUser(
                request.username(), request.firstName().strip(), request.lastName().strip(), request.email(), roles));
        DirectoryUser identity = new DirectoryUser(request.username(), request.firstName().strip(),
                request.lastName().strip(), request.email(), true, roles);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("organization", request.organization());
        details.put("roles", List.copyOf(new TreeSet<>(roles)));
        audit.record(new AuditRecord("user.created", "USER", null, request.username(), actor, details));
        return new Created(new User(identity, request.organization()), password);
    }

    @Transactional
    User updateAccess(Actor actor, String username, AccessRequest request) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        UUID tenant = TenantContext.require();
        DirectoryUser current = directory.user(tenant, username).orElseThrow(() -> Violations.notFound(
                "Aucun utilisateur " + username + " dans votre locataire.", "No user " + username + " in your tenant."));
        Violations violations = new Violations();
        checkOrganization(violations, request.organization());
        Set<String> requested = roles(violations, request.roles());
        if (request.enabled() == null) {
            violations.required("/enabled");
        }
        violations.throwIfAny();
        if (username.equals(actor.username())
                && (!requested.contains(OrganizationService.TENANT_ADMIN) || !request.enabled())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Vous ne pouvez ni vous retirer le rôle TENANT_ADMIN ni vous désactiver : demandez-le à un autre administrateur.",
                    "You can neither remove your own TENANT_ADMIN role nor deactivate yourself: ask another administrator."));
        }
        // Les rôles que l'administrateur du locataire n'attribue pas (PLATFORM_ADMIN) restent tels quels.
        Set<String> roles = new TreeSet<>(requested);
        current.roles().stream().filter(role -> !ASSIGNABLE_ROLES.contains(role)).forEach(roles::add);
        String previousOrganization = org.attachment(username).orElse(null);
        org.attach(username, request.organization());
        directory.update(tenant, username, roles, request.enabled());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("organization", request.organization());
        details.put("previousOrganization", previousOrganization);
        details.put("roles", List.copyOf(roles));
        details.put("previousRoles", List.copyOf(new TreeSet<>(current.roles())));
        details.put("enabled", request.enabled());
        audit.record(new AuditRecord("user.access_updated", "USER", null, username, actor, details));
        return new User(new DirectoryUser(username, current.firstName(), current.lastName(), current.email(),
                request.enabled(), roles), request.organization());
    }

    private void checkOrganization(Violations violations, String code) {
        if (!violations.matches("/organization", code, Violations.CODE, "AG-KALOUM")) {
            return;
        }
        org.organization(code).ifPresentOrElse(
                organization -> {
                    if (organization.status() == OrganizationStatus.CLOSED) {
                        violations.add("/organization", "CLOSED", "L'organisation " + code + " est fermée.",
                                "Organization " + code + " is closed.");
                    }
                },
                () -> violations.add("/organization", "UNKNOWN_VALUE", "Organisation inconnue : " + code + ".",
                        "Unknown organization: " + code + "."));
    }

    private static Set<String> roles(Violations violations, List<String> roles) {
        if (roles == null) {
            violations.required("/roles");
            return Set.of();
        }
        Set<String> valid = new LinkedHashSet<>();
        List<String> list = new ArrayList<>(roles);
        for (int i = 0; i < list.size(); i++) {
            String role = list.get(i);
            if (RESERVED_ROLES.contains(role)) {
                violations.add("/roles/" + i, "NOT_ASSIGNABLE",
                        "Le rôle " + role + " est réservé à l'opérateur de la plateforme.",
                        "Role " + role + " is reserved to the platform operator.");
            } else if (!ASSIGNABLE_ROLES.contains(role)) {
                violations.add("/roles/" + i, "UNKNOWN_VALUE",
                        "Rôle inconnu : " + role + " (attendu : " + String.join(", ", new TreeSet<>(ASSIGNABLE_ROLES)) + ").",
                        "Unknown role: " + role + " (expected: " + String.join(", ", new TreeSet<>(ASSIGNABLE_ROLES)) + ").");
            } else {
                valid.add(role);
            }
        }
        return valid;
    }
}
