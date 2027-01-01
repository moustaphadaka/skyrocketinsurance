package com.skyrocket.core.org;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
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
 * Délégations à double validation (§3.5) et conventions (§3.3) : un administrateur propose, un autre approuve ou
 * rejette. Une délégation ne se modifie jamais : la suivante la remplace à sa date d'effet. Réservé à TENANT_ADMIN.
 */
@Service
class DelegationService {

    static final Pattern AMOUNT = Pattern.compile("^\\d{1,15}(\\.\\d{1,2})?$");
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    static final int MAX_REFERRAL_LEVEL = 3;

    record PowersRequest(
            List<String> products,
            String maxSumInsured,
            String maxDiscountPercent,
            Integer referralLevel,
            Boolean canIssue,
            Boolean canCancel,
            String maxClaimPayment) {}

    /** Règle d'acquisition des commissions d'une organisation intermédiaire (ADR-0050). */
    record CommissionRequest(String acquisition) {}

    record SubmitDelegationRequest(
            String holderType, String holder, String validFrom, PowersRequest powers, CommissionRequest commission) {}

    /** Décision ; {@code onBehalf} : recours du proposant au nom d'un autre administrateur (ADR-0049). */
    record DecisionRequest(String reason, OnBehalfRequest onBehalf) {}

    /** Convention, délégation en vigueur aujourd'hui (ou {@code null}) et propositions en attente. */
    record AgreementDetails(DelegationAgreement agreement, Delegation effective, List<Delegation> pending) {}

    private final DelegationRepository delegations;
    private final OrgRepository org;
    private final AuditTrail audit;
    private final Tasks tasks;
    private final AdminValidation adminValidation;
    private final Clock clock = Clock.systemUTC();

    DelegationService(DelegationRepository delegations, OrgRepository org, AuditTrail audit, Tasks tasks,
            AdminValidation adminValidation) {
        this.delegations = delegations;
        this.org = org;
        this.audit = audit;
        this.tasks = tasks;
        this.adminValidation = adminValidation;
    }

    List<Delegation> list(Actor actor, String holderType, String holder) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        if (holderType == null && holder == null) {
            return delegations.all();
        }
        Violations violations = new Violations();
        HolderType type = violations.oneOf("/holderType", holderType, HolderType.class);
        if (holder == null || holder.isBlank()) {
            violations.required("/holder");
        }
        violations.throwIfAny();
        return delegations.history(type, holder);
    }

    Delegation find(Actor actor, UUID id) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        return delegations.find(id).orElseThrow(() -> notFound(id));
    }

    @Transactional
    Delegation submit(Actor actor, SubmitDelegationRequest request) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        Violations violations = new Violations();
        HolderType type = violations.oneOf("/holderType", request.holderType(), HolderType.class);
        checkHolder(violations, type, request.holder());
        LocalDate validFrom = validFrom(violations, request.validFrom());
        Powers powers = powers(violations, request.powers());
        CommissionTerms commission = commission(violations, type, request.holder(), request.commission());
        violations.throwIfAny();
        Delegation proposed = delegations.insert(type, request.holder(), validFrom, powers, commission, actor.username());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("validFrom", validFrom.toString());
        details.put("powers", DelegationRepository.write(powers));
        if (commission != null) {
            details.put("commission", Map.of("acquisition", commission.acquisition().name()));
        }
        audit.record(new AuditRecord("delegation.proposed", "DELEGATION", proposed.id(), proposed.label(), actor, details));
        // Double validation (§3.6 n°4) : l'approbation revient à un autre administrateur que le proposant.
        tasks.open(new OpenTask(
                TaskKind.DELEGATION_APPROVAL,
                LocalizedMessage.of("Approuver la délégation de " + proposed.holder(),
                        "Approve the delegation of " + proposed.holder()),
                "DELEGATION",
                proposed.id(),
                proposed.label(),
                link(proposed),
                OrganizationService.TENANT_ADMIN,
                Set.of(),
                Set.of(actor.username())), actor);
        return proposed;
    }

    /**
     * Approuve ou rejette une proposition en attente : un autre administrateur que le proposant, ou le proposant au
     * nom d'un autre administrateur avec son motif et son code (ADR-0049), quatre yeux levés et tracés.
     */
    @Transactional
    Delegation decide(Actor actor, UUID id, DelegationStatus decision, DecisionRequest request) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        OnBehalfRequest onBehalf = request == null ? null : request.onBehalf();
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        Delegation current = delegations.find(id).orElseThrow(() -> notFound(id));
        if (current.status() != DelegationStatus.PENDING) {
            throw alreadyDecided(current);
        }
        boolean own = current.proposedBy().equals(actor.username());
        if (grant == null && own) {
            throw new BusinessException(ErrorCode.SEPARATION_OF_DUTIES, LocalizedMessage.of(
                    "Vous avez proposé cette délégation : un autre administrateur doit l'approuver ou la rejeter.",
                    "You proposed this delegation: another administrator must approve or reject it."));
        }
        if (grant != null) {
            AdminValidation.requireNeeded(!own);
        }
        String reason = request == null ? null : request.reason();
        Violations violations = new Violations();
        if (decision == DelegationStatus.REJECTED) {
            violations.text("/reason", reason, 500);
        } else if (reason != null && reason.length() > 500) {
            violations.text("/reason", reason, 500);
        }
        violations.throwIfAny();
        String stored = reason == null || reason.isBlank() ? null : reason.strip();
        Delegation decided = delegations.decide(id, decision, actor.username(), stored,
                        grant == null ? null : grant.reason())
                .orElseThrow(() -> alreadyDecided(current));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("validFrom", decided.validFrom().toString());
        details.put("proposedBy", decided.proposedBy());
        if (stored != null) {
            details.put("reason", stored);
        }
        if (grant != null) {
            details.putAll(grant.details(OrganizationService.TENANT_ADMIN, true));
        }
        boolean approved = decision == DelegationStatus.APPROVED;
        String action = approved ? "delegation.approved" : "delegation.rejected";
        audit.record(new AuditRecord(action, "DELEGATION", decided.id(), decided.label(), actor, details));
        tasks.closeFor("DELEGATION", decided.id(), Set.of(TaskKind.DELEGATION_APPROVAL),
                decision.name() + (grant == null ? "" : "_ON_BEHALF"), actor);
        if (grant != null) {
            adminValidation.notice(actor, grant, new OnBehalfNotice(OrganizationService.TENANT_ADMIN,
                    approved ? LocalizedMessage.of("Délégation approuvée", "Delegation approved")
                            : LocalizedMessage.of("Délégation rejetée", "Delegation rejected"),
                    "DELEGATION", decided.id(), decided.label(), link(decided)));
        }
        return decided;
    }

    /** Écran des délégations du titulaire, lien des tâches et des avis. */
    static String link(Delegation delegation) {
        return "/administration/delegations?type=" + delegation.holderType() + "&holder=" + delegation.holder();
    }

    List<DelegationAgreement> agreements(Actor actor) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        return delegations.agreements();
    }

    AgreementDetails agreement(Actor actor, String code) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        DelegationAgreement agreement = delegations.agreement(code).orElseThrow(() -> Violations.notFound(
                "Aucune convention de délégation " + code + " dans votre locataire.",
                "No delegation agreement " + code + " in your tenant."));
        return new AgreementDetails(
                agreement,
                delegations.effective(HolderType.AGREEMENT, code, LocalDate.now(clock)).orElse(null),
                delegations.pending(HolderType.AGREEMENT, code));
    }

    private void checkHolder(Violations violations, HolderType type, String holder) {
        if (holder == null || holder.isBlank()) {
            violations.required("/holder");
            return;
        }
        if (type == null) {
            return;
        }
        boolean known = switch (type) {
            case USER -> UserService.USERNAME.matcher(holder).matches() && org.attachment(holder).isPresent();
            case ORGANIZATION -> Violations.CODE.matcher(holder).matches() && org.organization(holder).isPresent();
            case AGREEMENT -> Violations.CODE.matcher(holder).matches() && delegations.agreement(holder).isPresent();
        };
        if (!known) {
            String what = switch (type) {
                case USER -> "Aucun utilisateur rattaché à une organisation ne s'appelle ";
                case ORGANIZATION -> "Organisation inconnue : ";
                case AGREEMENT -> "Convention de délégation inconnue : ";
            };
            violations.add("/holder", "UNKNOWN_VALUE", what + holder + ".", "Unknown " + type + " holder: " + holder + ".");
        }
    }

    /**
     * Règle d'acquisition facultative : seule une organisation intermédiaire (agence, point de vente, agent général,
     * courtier) en porte une ; le siège et les directions vendent sans commission.
     */
    private CommissionTerms commission(Violations violations, HolderType type, String holder, CommissionRequest request) {
        if (request == null) {
            return null;
        }
        boolean intermediary = type == HolderType.ORGANIZATION && holder != null
                && org.organization(holder).map(organization -> Intermediaries.COMMISSIONED.contains(organization.kind()))
                        .orElse(false);
        if (type != null && !intermediary) {
            violations.add("/commission", "NOT_ALLOWED",
                    "Seule une organisation intermédiaire (agence, point de vente, agent général, courtier) porte une"
                            + " règle de commission.",
                    "Only an intermediary organization (branch, point of sale, general agent, broker) carries a"
                            + " commission rule.");
            return null;
        }
        CommissionAcquisition acquisition =
                violations.oneOf("/commission/acquisition", request.acquisition(), CommissionAcquisition.class);
        return acquisition == null ? null : new CommissionTerms(acquisition);
    }

    private LocalDate validFrom(Violations violations, String value) {
        if (value == null || value.isBlank()) {
            violations.required("/validFrom");
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.isBefore(LocalDate.now(clock))) {
                violations.add("/validFrom", "IN_THE_PAST",
                        "Une délégation prend effet aujourd'hui ou plus tard, jamais dans le passé.",
                        "A delegation takes effect today or later, never in the past.");
            }
            return date;
        } catch (DateTimeParseException e) {
            violations.add("/validFrom", "INVALID_FORMAT", "Date attendue au format AAAA-MM-JJ.", "Date expected as YYYY-MM-DD.");
            return null;
        }
    }

    private static Powers powers(Violations violations, PowersRequest request) {
        if (request == null) {
            violations.required("/powers");
            return null;
        }
        Set<String> products = new LinkedHashSet<>();
        if (request.products() == null) {
            violations.required("/powers/products");
        } else {
            List<String> list = new ArrayList<>(request.products());
            for (int i = 0; i < list.size(); i++) {
                if (violations.matches("/powers/products/" + i, list.get(i), Violations.CODE, "AUTO-PART-GN")) {
                    products.add(list.get(i));
                }
            }
        }
        BigDecimal sum = amount(violations, "/powers/maxSumInsured", request.maxSumInsured());
        BigDecimal discount = amount(violations, "/powers/maxDiscountPercent", request.maxDiscountPercent());
        if (discount != null && discount.compareTo(HUNDRED) > 0) {
            violations.add("/powers/maxDiscountPercent", "OUT_OF_RANGE", "Remise attendue entre 0 et 100 %.",
                    "Discount expected between 0 and 100%.");
        }
        Integer referral = request.referralLevel();
        if (referral == null) {
            violations.required("/powers/referralLevel");
        } else if (referral < 0 || referral > MAX_REFERRAL_LEVEL) {
            violations.add("/powers/referralLevel", "OUT_OF_RANGE", "Niveau de renvoi attendu entre 0 et 3.",
                    "Referral level expected between 0 and 3.");
        }
        if (request.canIssue() == null) {
            violations.required("/powers/canIssue");
        }
        if (request.canCancel() == null) {
            violations.required("/powers/canCancel");
        }
        BigDecimal claim = amount(violations, "/powers/maxClaimPayment", request.maxClaimPayment());
        if (!violations.isEmpty()) {
            return null;
        }
        return new Powers(products, sum, discount, referral, request.canIssue(), request.canCancel(), claim);
    }

    /** Montant facultatif (absent : sans limite), positif ou nul, au plus deux décimales, normalisé. */
    private static BigDecimal amount(Violations violations, String pointer, String value) {
        if (value == null) {
            return null;
        }
        if (!AMOUNT.matcher(value).matches()) {
            violations.add(pointer, "INVALID_FORMAT",
                    "Montant positif ou nul attendu, en texte, au plus deux décimales (exemple : 400000000).",
                    "Non-negative amount expected, as text, at most two decimals (example: 400000000).");
            return null;
        }
        BigDecimal amount = new BigDecimal(value).stripTrailingZeros();
        return amount.scale() < 0 ? amount.setScale(0) : amount;
    }

    private static BusinessException notFound(UUID id) {
        return Violations.notFound("Aucune délégation " + id + " dans votre locataire.", "No delegation " + id + " in your tenant.");
    }

    private static BusinessException alreadyDecided(Delegation delegation) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Cette délégation est déjà " + (delegation.status() == DelegationStatus.APPROVED ? "approuvée" : "rejetée")
                        + " : proposez-en une nouvelle pour changer les pouvoirs.",
                "This delegation is already " + delegation.status().name().toLowerCase(java.util.Locale.ROOT)
                        + ": submit a new one to change the powers."));
    }

    /** Pouvoirs triés pour l'affichage. */
    static List<String> sorted(Set<String> products) {
        return List.copyOf(new TreeSet<>(products));
    }
}
