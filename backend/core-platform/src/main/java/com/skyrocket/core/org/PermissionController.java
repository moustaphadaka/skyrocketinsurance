package com.skyrocket.core.org;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.org.PermissionDecision.DecisionSource;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * « Puis-je ? » : l'appelant (ou, pour TENANT_ADMIN, un autre utilisateur du locataire) peut-il faire telle action
 * sur tel produit, pour telle valeur, à telle date ? Sert aux écrans pour griser une action et aux agents IA pour
 * savoir avant d'agir.
 */
@RestController
class PermissionController {

    private final PermissionService permissions;
    private final IdentityDirectory directory;
    private final Clock clock = Clock.systemUTC();

    PermissionController(PermissionService permissions, IdentityDirectory directory) {
        this.permissions = permissions;
        this.directory = directory;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PermissionView(
            PermissionAction action,
            boolean allowed,
            DecisionSource source,
            String limit,
            String reason,
            String user,
            String product,
            String value,
            LocalDate date) {}

    @GetMapping(path = "/api/v1/permissions/check", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PermissionView> checkPermission(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String product,
            @RequestParam(required = false) String value,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String user,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        UUID tenant = TenantContext.require();
        Violations violations = new Violations();
        PermissionAction checked = violations.oneOf("/action", action, PermissionAction.class);
        violations.matches("/product", product, Violations.CODE, "AUTO-PART-GN");
        BigDecimal amount = null;
        if (checked != null && checked.valued() && (value == null || value.isEmpty())) {
            violations.required("/value");
        } else if (value != null && !value.isEmpty()) {
            if (DelegationService.AMOUNT.matcher(value).matches()) {
                amount = new BigDecimal(value);
            } else {
                violations.add("/value", "INVALID_FORMAT", "Valeur positive ou nulle attendue (exemple : 350000000).",
                        "Non-negative value expected (example: 350000000).");
            }
        }
        LocalDate on = LocalDate.now(clock);
        if (date != null && !date.isEmpty()) {
            try {
                on = LocalDate.parse(date);
            } catch (DateTimeParseException e) {
                violations.add("/date", "INVALID_FORMAT", "Date attendue au format AAAA-MM-JJ.", "Date expected as YYYY-MM-DD.");
            }
        }
        violations.throwIfAny();
        String username = actor.username();
        Set<String> roles = actor.roles();
        if (user != null && !user.isEmpty() && !user.equals(actor.username())) {
            if (!actor.has(OrganizationService.TENANT_ADMIN)) {
                throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                        "Seul un administrateur du locataire vérifie les pouvoirs d'un autre utilisateur.",
                        "Only a tenant administrator checks another user's powers."));
            }
            DirectoryUser other = directory.user(tenant, user).orElseThrow(() -> Violations.notFound(
                    "Aucun utilisateur " + user + " dans votre locataire.", "No user " + user + " in your tenant."));
            username = other.username();
            roles = other.roles();
        }
        PermissionDecision decision = permissions.check(tenant, username, roles, checked, product, amount, on);
        String language = Languages.resolve(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(new PermissionView(decision.action(), decision.allowed(), decision.source(),
                        decision.limit() == null ? null : decision.limit().stripTrailingZeros().toPlainString(),
                        decision.reason().in(language), username, product, value == null || value.isEmpty() ? null : value,
                        on));
    }
}
