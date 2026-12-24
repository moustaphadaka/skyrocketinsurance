package com.skyrocket.core.org;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.PermissionDecision.DecisionSource;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * « Puis-je ? » (§3.5) : un utilisateur peut-il faire telle action sur tel produit, pour telle valeur, à telle date ?
 * Dans l'ordre :
 *
 * <ol>
 *   <li>le rôle requis ;
 *   <li>sa délégation propre, sinon celle de l'organisation la plus proche en remontant l'arbre ; rattaché à une
 *       organisation fermée, il n'hérite de rien (TENANT_ADMIN n'en a pas besoin) ;
 *   <li>la convention : si l'entité légale de son organisation est distributeur d'au moins une convention, l'une
 *       d'elles doit déléguer le produit à cette date, et ses plafonds bornent la valeur ; une entité distributeur
 *       d'aucune convention (l'assureur) n'est pas bornée.
 * </ol>
 *
 * En cas d'accord, la source et le plafond désignent la contrainte la plus serrée.
 */
@Service
public class PermissionService {

    /** Délégation propre de l'utilisateur et d'où elle vient (USER ou ORGANIZATION). */
    public record OwnDelegation(DecisionSource source, Delegation delegation) {}

    private record Constraint(DecisionSource source, String holder, Powers powers) {

        /** Origine de la contrainte : « organisation AG-1 », « convention CONV-PORTEUR-GN »… */
        String origin(String language) {
            boolean fr = !"en".equals(language);
            return switch (source) {
                case USER -> fr ? "délégation personnelle" : "personal delegation";
                case ORGANIZATION -> (fr ? "organisation " : "organization ") + holder;
                case AGREEMENT -> (fr ? "convention " : "agreement ") + holder;
                case ROLE, NONE -> fr ? "rôle" : "role";
            };
        }
    }

    private final OrgRepository org;
    private final DelegationRepository delegations;

    PermissionService(OrgRepository org, DelegationRepository delegations) {
        this.org = org;
        this.delegations = delegations;
    }

    public PermissionDecision check(
            UUID tenant,
            String username,
            Set<String> roles,
            PermissionAction action,
            String product,
            BigDecimal value,
            LocalDate date) {
        return TenantContext.callAs(tenant, () -> decide(username, roles, action, product, value, date));
    }

    /** Délégation propre en vigueur à la date, ou vide. */
    public Optional<OwnDelegation> ownDelegation(UUID tenant, String username, LocalDate date) {
        return TenantContext.callAs(tenant, () -> own(username, date));
    }

    private PermissionDecision decide(
            String username, Set<String> roles, PermissionAction action, String product, BigDecimal value, LocalDate date) {
        if (roles.stream().noneMatch(action.roles()::contains)) {
            String required = String.join(", ", new TreeSet<>(action.roles()));
            return deny(action, DecisionSource.ROLE, null, LocalizedMessage.of(
                    "L'action " + action + " demande l'un des rôles : " + required + ".",
                    "Action " + action + " requires one of the roles: " + required + "."));
        }
        Constraint own = null;
        if (!roles.contains(OrganizationService.TENANT_ADMIN)) {
            Optional<OwnDelegation> delegation = own(username, date);
            if (delegation.isEmpty()) {
                return deny(action, DecisionSource.NONE, null, LocalizedMessage.of(
                        "Aucune délégation en vigueur le " + date + " pour vous ni pour votre organisation.",
                        "No delegation in force on " + date + " for you or your organization."));
            }
            own = new Constraint(delegation.get().source(), delegation.get().delegation().holder(),
                    delegation.get().delegation().powers());
            PermissionDecision refused = refusal(action, own, product, value);
            if (refused != null) {
                return refused;
            }
        }
        Constraint agreement = null;
        Optional<String> entity = org.attachment(username).flatMap(org::organization).map(Organization::legalEntity);
        if (entity.isPresent()) {
            List<DelegationAgreement> agreements = delegations.agreementsOfDistributor(entity.get());
            if (!agreements.isEmpty()) {
                for (DelegationAgreement candidate : agreements) {
                    Optional<Delegation> delegated = delegations.effective(HolderType.AGREEMENT, candidate.code(), date)
                            .filter(delegation -> delegation.powers().products().contains(product));
                    if (delegated.isPresent()) {
                        agreement = new Constraint(DecisionSource.AGREEMENT, candidate.code(), delegated.get().powers());
                        break;
                    }
                }
                if (agreement == null) {
                    return deny(action, DecisionSource.AGREEMENT, null, LocalizedMessage.of(
                            "Le produit " + product + " n'est délégué par aucune convention de votre entité le " + date + ".",
                            "Product " + product + " is not delegated by any agreement of your entity on " + date + "."));
                }
                PermissionDecision refused = refusal(action, agreement, product, value);
                if (refused != null) {
                    return refused;
                }
            }
        }
        return allow(action, own, agreement, value);
    }

    private Optional<OwnDelegation> own(String username, LocalDate date) {
        Optional<Delegation> mine = delegations.effective(HolderType.USER, username, date);
        if (mine.isPresent()) {
            return Optional.of(new OwnDelegation(DecisionSource.USER, mine.get()));
        }
        Optional<String> attachment = org.attachment(username);
        // Une organisation fermée ne transmet plus de pouvoirs, ni les siens ni ceux de ses ancêtres.
        if (attachment.isEmpty() || org.organization(attachment.get())
                .map(organization -> organization.status() == OrganizationStatus.CLOSED).orElse(true)) {
            return Optional.empty();
        }
        OrganizationTree tree = new OrganizationTree(org.organizations());
        for (String code : tree.selfAndAncestors(attachment.get())) {
            Optional<Delegation> delegation = delegations.effective(HolderType.ORGANIZATION, code, date);
            if (delegation.isPresent()) {
                return Optional.of(new OwnDelegation(DecisionSource.ORGANIZATION, delegation.get()));
            }
        }
        return Optional.empty();
    }

    /** Refus si la contrainte ne couvre pas le produit, refuse le droit ou plafonne sous la valeur ; sinon null. */
    private static PermissionDecision refusal(PermissionAction action, Constraint constraint, String product, BigDecimal value) {
        if (!constraint.powers().products().contains(product)) {
            return deny(action, constraint.source(), null, LocalizedMessage.of(
                    "Le produit " + product + " n'est pas dans votre délégation (" + constraint.origin("fr") + ").",
                    "Product " + product + " is not in your delegation (" + constraint.origin("en") + ")."));
        }
        if ((action == PermissionAction.ISSUE && !constraint.powers().canIssue())
                || (action == PermissionAction.CANCEL && !constraint.powers().canCancel())) {
            String fr = action == PermissionAction.ISSUE ? "L'émission" : "La résiliation";
            String en = action == PermissionAction.ISSUE ? "Issuing" : "Cancelling";
            return deny(action, constraint.source(), null, LocalizedMessage.of(
                    fr + " n'est pas dans votre délégation (" + constraint.origin("fr") + ").",
                    en + " is not in your delegation (" + constraint.origin("en") + ")."));
        }
        BigDecimal limit = limit(action, constraint.powers());
        if (limit != null && value != null && value.compareTo(limit) > 0) {
            return deny(action, constraint.source(), limit, beyond(action, value, limit, constraint));
        }
        return null;
    }

    private static PermissionDecision allow(PermissionAction action, Constraint own, Constraint agreement, BigDecimal value) {
        BigDecimal ownLimit = own == null ? null : limit(action, own.powers());
        BigDecimal agreementLimit = agreement == null ? null : limit(action, agreement.powers());
        Constraint tightest;
        BigDecimal limit;
        if (ownLimit != null && (agreementLimit == null || ownLimit.compareTo(agreementLimit) <= 0)) {
            tightest = own;
            limit = ownLimit;
        } else if (agreementLimit != null) {
            tightest = agreement;
            limit = agreementLimit;
        } else {
            tightest = own != null ? own : agreement;
            limit = null;
        }
        if (tightest == null) {
            return new PermissionDecision(action, true, DecisionSource.ROLE, null, LocalizedMessage.of(
                    "Autorisé par votre rôle ; votre entité n'est bornée par aucune convention.",
                    "Allowed by your role; your entity is not bound by any agreement."));
        }
        String within = limit == null || value == null ? "" : " : " + amount(action, value, "fr") + " pour un plafond de "
                + amount(action, limit, "fr");
        String withinEn = limit == null || value == null ? "" : ": " + amount(action, value, "en") + " within a limit of "
                + amount(action, limit, "en");
        return new PermissionDecision(action, true, tightest.source(), limit, LocalizedMessage.of(
                "Autorisé par votre délégation (" + tightest.origin("fr") + ")" + within + ".",
                "Allowed by your delegation (" + tightest.origin("en") + ")" + withinEn + "."));
    }

    private static PermissionDecision deny(
            PermissionAction action, DecisionSource source, BigDecimal limit, LocalizedMessage reason) {
        return new PermissionDecision(action, false, source, limit, reason);
    }

    /** Plafond de la délégation pour l'action, ou null (sans plafond, ou action sans valeur). */
    static BigDecimal limit(PermissionAction action, Powers powers) {
        return switch (action) {
            case ISSUE -> powers.maxSumInsured();
            case GRANT_DISCOUNT -> powers.maxDiscountPercent();
            case ARBITRATE_REFERRAL -> BigDecimal.valueOf(powers.referralLevel());
            case SETTLE_CLAIM -> powers.maxClaimPayment();
            case QUOTE, CANCEL -> null;
        };
    }

    /** « Remise de 12 % au-delà de votre délégation (10 %, convention CONV-PORTEUR-GN). » */
    private static LocalizedMessage beyond(PermissionAction action, BigDecimal value, BigDecimal limit, Constraint where) {
        String fr = switch (action) {
            case ISSUE -> "Capital assuré de " + amount(action, value, "fr");
            case GRANT_DISCOUNT -> "Remise de " + amount(action, value, "fr");
            case ARBITRATE_REFERRAL -> "Renvoi de " + amount(action, value, "fr");
            case SETTLE_CLAIM -> "Règlement de " + amount(action, value, "fr");
            case QUOTE, CANCEL -> action.name();
        };
        String en = switch (action) {
            case ISSUE -> "Sum insured of " + amount(action, value, "en");
            case GRANT_DISCOUNT -> "Discount of " + amount(action, value, "en");
            case ARBITRATE_REFERRAL -> "Referral of " + amount(action, value, "en");
            case SETTLE_CLAIM -> "Claim payment of " + amount(action, value, "en");
            case QUOTE, CANCEL -> action.name();
        };
        return LocalizedMessage.of(
                fr + " au-delà de votre délégation (" + amount(action, limit, "fr") + ", " + where.origin("fr") + ").",
                en + " beyond your delegation (" + amount(action, limit, "en") + ", " + where.origin("en") + ").");
    }

    private static String amount(PermissionAction action, BigDecimal value, String language) {
        String plain = value.stripTrailingZeros().toPlainString();
        return switch (action) {
            case GRANT_DISCOUNT -> "fr".equals(language) ? plain + " %" : plain + "%";
            case ARBITRATE_REFERRAL -> ("fr".equals(language) ? "niveau " : "level ") + plain;
            default -> plain;
        };
    }

}
