package com.skyrocket.core.claims;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.claims.ClaimDeclarationInput.ThirdParty;
import com.skyrocket.core.claims.ClaimDeclarationInput.Victim;
import com.skyrocket.core.claims.ClaimDeclarationInput.Witness;
import com.skyrocket.core.claims.CoverageChecks.CheckInput;
import com.skyrocket.core.claims.CoverageChecks.DueInvoice;
import com.skyrocket.core.claims.CoverageChecks.SubscribedCoverage;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyCoverage;
import com.skyrocket.core.policy.PolicyLifecycle;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SalePrice.SaleCoverage;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPack.ClaimDeclaration;
import com.skyrocket.core.referential.JurisdictionPacks;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sinistres (§6.1 à §6.3) : déclaration sur un contrat du locataire, vérification automatique de la garantie à la date
 * du sinistre telle que connue à la déclaration, puis ouverture du dossier, sans intervention quand rien n'échoue ni ne
 * demande de vérification, sinon par un gestionnaire sinistres qui peut aussi refuser la prise en charge (motif codé et
 * explication). Le courtier ne voit que les sinistres qu'il a déclarés.
 */
@Service
public class Claims {

    public static final String OBJECT_TYPE = "CLAIM";
    static final String UNDERWRITER = "UNDERWRITER";
    static final String BROKER = "BROKER";
    static final String CLAIMS_HANDLER = "CLAIMS_HANDLER";
    static final String TENANT_ADMIN = "TENANT_ADMIN";
    /** Déclarent et lisent les sinistres ; le courtier, seulement les siens. */
    static final String[] DECLARERS = {UNDERWRITER, BROKER, CLAIMS_HANDLER, TENANT_ADMIN};
    /** Décident de l'ouverture du dossier ou du refus de la prise en charge. */
    static final String[] DECIDERS = {CLAIMS_HANDLER, TENANT_ADMIN};
    static final String BACK_OFFICE = "BACK_OFFICE";
    static final String OPENED = "OPENED";
    static final String REJECTED = "REJECTED";
    private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");
    private static final int MAX_PEOPLE = 20;

    private final ClaimRepository claims;
    private final PolicyService policies;
    private final PolicyLifecycle lifecycle;
    private final ProductOffers offers;
    private final JurisdictionPacks packs;
    private final Tasks tasks;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final ClaimsProperties properties;
    private final Clock clock = Clock.systemUTC();

    Claims(ClaimRepository claims, PolicyService policies, PolicyLifecycle lifecycle, ProductOffers offers,
            JurisdictionPacks packs, Tasks tasks, AuditTrail audit, ApplicationEventPublisher events,
            ClaimsProperties properties) {
        this.claims = claims;
        this.policies = policies;
        this.lifecycle = lifecycle;
        this.offers = offers;
        this.packs = packs;
        this.tasks = tasks;
        this.audit = audit;
        this.events = events;
        this.properties = properties;
    }

    /**
     * Déclare un sinistre sur le contrat {@code input.policyId()} (404 s'il est inconnu) et vérifie sa garantie : le
     * dossier s'ouvre sans intervention si aucune vérification n'échoue ni ne demande de vérification, sinon il attend
     * un gestionnaire sinistres, avec la tâche « Garantie à vérifier ».
     */
    @Transactional
    public Claim declare(Actor actor, ClaimDeclarationInput input) {
        actor.requireAnyRole(DECLARERS);
        Instant now = clock.instant();
        validate(input, now);
        Policy policy = policies.find(actor, input.policyId());
        List<CoverageCheck> checks = CoverageChecks.evaluate(checkInput(actor, policy, input, now));
        boolean automatic = CoverageChecks.automatic(checks);
        ClaimStatus status = automatic ? ClaimStatus.OPEN : ClaimStatus.COVERAGE_REVIEW;
        String number = claims.nextNumber(now.atZone(ZoneOffset.UTC).getYear());
        Claim declared = new Claim(null, number, policy.id(), policy.number(), policy.partyId(), policy.partyName(),
                policy.productCode(), policy.versionNumber(), input.nature(), input.occurredAt(), now,
                actor.username(), BACK_OFFICE, input.place().strip(), input.latitude(), input.longitude(),
                input.circumstances().strip(), blankToNull(input.policeReport()), input.amicableReport(),
                blankToNull(input.driverName()), input.driverLicenceValid(), input.usageAsDeclared(),
                input.thirdParties().stream().map(Claims::cleaned).toList(),
                input.victims().stream().map(v -> new Victim(v.name().strip(), v.injured())).toList(),
                input.witnesses().stream().map(w -> new Witness(w.name().strip(), blankToNull(w.phone()))).toList(),
                status, checks, null, null, null, automatic ? now : null, 0);
        UUID id = claims.insert(declared);
        claims.transition(id, new ClaimTransition(null, ClaimStatus.DECLARED, now, actor.username(), false, null));
        claims.transition(id, new ClaimTransition(ClaimStatus.DECLARED, status, now, actor.username(), automatic,
                null));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("policy", policy.number());
        details.put("nature", input.nature().name());
        details.put("occurredAt", input.occurredAt().toString());
        details.put("status", status.name());
        details.put("checks", checks.stream().collect(Collectors.toMap(c -> c.code().name(), c -> c.outcome().name(),
                (a, b) -> a, LinkedHashMap::new)));
        audit.record(new AuditRecord("claim.declared", OBJECT_TYPE, id, number, actor, details));
        if (automatic) {
            audit.record(new AuditRecord("claim.opened", OBJECT_TYPE, id, number, actor,
                    Map.of("automatic", true)));
        } else {
            openReviewTask(actor, id, number, policy, input.nature(), checks);
        }
        events.publishEvent(new ClaimDeclared(id, number, policy.id(), status, now));
        return existing(id);
    }

    /**
     * Ouvre le dossier d'un sinistre dont la garantie est à vérifier (gestionnaire sinistres ou administrateur) ; le
     * motif est obligatoire si une vérification a échoué. Ferme la tâche « Garantie à vérifier ».
     */
    @Transactional
    public Claim open(Actor actor, UUID claimId, LongConsumer ifMatch, String reason) {
        actor.requireAnyRole(DECIDERS);
        Claim claim = existing(claimId);
        ifMatch.accept(claim.version());
        requireReview(claim, "open");
        String motive = blankToNull(reason);
        List<FieldViolation> violations = new ArrayList<>();
        if (motive == null && claim.anyCheckFailed()) {
            violations.add(new FieldViolation("/reason", "REQUIRED", LocalizedMessage.of(
                    "Motif obligatoire : une vérification de la garantie a échoué.",
                    "A reason is required: a coverage check failed.")));
        }
        tooLong(violations, "/reason", motive, 1000);
        reject(violations);
        return decided(actor, claim, ClaimStatus.OPEN, null, motive, OPENED, "claim.opened");
    }

    /**
     * Refuse la prise en charge d'un sinistre dont la garantie est à vérifier (gestionnaire sinistres ou
     * administrateur), avec un motif codé et une explication. Ferme la tâche « Garantie à vérifier ».
     */
    @Transactional
    public Claim reject(Actor actor, UUID claimId, LongConsumer ifMatch, RejectionReason reason, String motive) {
        actor.requireAnyRole(DECIDERS);
        Claim claim = existing(claimId);
        ifMatch.accept(claim.version());
        requireReview(claim, "reject");
        String explanation = blankToNull(motive);
        List<FieldViolation> violations = new ArrayList<>();
        if (reason == null) {
            violations.add(new FieldViolation("/reason", "REQUIRED", LocalizedMessage.of(
                    "Motif du refus obligatoire.", "The rejection reason is required.")));
        }
        if (explanation == null) {
            violations.add(new FieldViolation("/motive", "REQUIRED", LocalizedMessage.of(
                    "Explication du refus obligatoire.", "The rejection explanation is required.")));
        }
        tooLong(violations, "/motive", explanation, 1000);
        reject(violations);
        return decided(actor, claim, ClaimStatus.REJECTED, reason, explanation, REJECTED, "claim.rejected");
    }

    /** Sinistre du locataire courant visible de l'acteur ; 404 s'il est inconnu, ou déclaré par un autre courtier. */
    @Transactional(readOnly = true)
    public Claim find(Actor actor, UUID claimId) {
        actor.requireAnyRole(DECLARERS);
        Claim claim = existing(claimId);
        if (!seesAll(actor) && !claim.declaredBy().equals(actor.username())) {
            throw notFound(claimId);
        }
        return claim;
    }

    /** Changements d'état du sinistre, dans l'ordre. */
    @Transactional(readOnly = true)
    public List<ClaimTransition> history(Actor actor, UUID claimId) {
        return claims.transitions(find(actor, claimId).id());
    }

    /** Sinistres du filtre visibles de l'acteur, les plus récents d'abord ; {@code after} : dernier identifiant lu. */
    @Transactional(readOnly = true)
    public List<Claim> list(Actor actor, ClaimFilter filter, int limit, String after) {
        actor.requireAnyRole(DECLARERS);
        TenantContext.require();
        UUID cursor = after == null || after.isBlank() ? null : UUID.fromString(after);
        ClaimFilter normalized = new ClaimFilter(filter.status(), filter.policyId(),
                filter.number() == null || filter.number().isBlank() ? null : filter.number().strip().toUpperCase());
        return claims.list(normalized, seesAll(actor) ? null : actor.username(), limit, cursor);
    }

    /** Vrai si l'acteur peut ouvrir le dossier ou refuser la prise en charge du sinistre maintenant. */
    public boolean canDecide(Actor actor, Claim claim) {
        return Arrays.stream(DECIDERS).anyMatch(actor::has) && claim.status() == ClaimStatus.COVERAGE_REVIEW;
    }

    private CheckInput checkInput(Actor actor, Policy policy, ClaimDeclarationInput input, Instant now) {
        LocalDate lossDay = input.occurredAt().atZone(ZoneOffset.UTC).toLocalDate();
        PolicyCoverage coverage = lifecycle.coverage(actor, policy.id(), lossDay, now);
        List<DueInvoice> invoices = policies.invoices(actor, policy.id()).stream()
                .filter(invoice -> invoice.kind() == InvoiceKind.PREMIUM)
                .map(Claims::due)
                .toList();
        SalePrice price = policy.price();
        Set<String> subscribed = price.coverages().stream().map(SaleCoverage::code).collect(Collectors.toSet());
        List<SubscribedCoverage> coverages = offers.coverageTerms(policy.productCode(), policy.versionNumber())
                .stream()
                .filter(term -> subscribed.contains(term.code()))
                .map(term -> new SubscribedCoverage(term.code(), term.name(), term.nature(), term.limits(),
                        term.deductibles()))
                .toList();
        Optional<ClaimDeclaration> delays = Optional.ofNullable(price.pack())
                .flatMap(pack -> packs.find(pack.jurisdiction(), pack.version()))
                .flatMap(JurisdictionPack::declarationDelays);
        return new CheckInput(input.nature(), input.occurredAt(), now, policy.startsAt(),
                coverage.status() == null ? null : coverage.status().name(), invoices, coverages, delays,
                input.driverLicenceValid(), input.usageAsDeclared(), properties.earlyClaimDays());
    }

    private static DueInvoice due(Invoice invoice) {
        boolean cancelled = invoice.status() == InvoiceStatus.CANCELLED || invoice.status() == InvoiceStatus.REFUNDED;
        return new DueInvoice(invoice.number(), invoice.dueDate(), cancelled, invoice.paidAt());
    }

    private void openReviewTask(Actor actor, UUID id, String number, Policy policy, ClaimNature nature,
            List<CoverageCheck> checks) {
        String fr = checks.stream().filter(c -> c.outcome() == CheckOutcome.FAILED
                        || c.outcome() == CheckOutcome.WARNING)
                .map(c -> c.message().fr()).collect(Collectors.joining(" "));
        String en = checks.stream().filter(c -> c.outcome() == CheckOutcome.FAILED
                        || c.outcome() == CheckOutcome.WARNING)
                .map(c -> c.message().en()).collect(Collectors.joining(" "));
        LocalizedMessage title = LocalizedMessage.of(
                "Garantie à vérifier : sinistre " + number + " (" + nature.label().fr() + ") sur le contrat "
                        + policy.number() + ". " + fr,
                "Coverage to check: claim " + number + " (" + nature.label().en() + ") on policy " + policy.number()
                        + ". " + en);
        tasks.open(new OpenTask(TaskKind.CLAIM_COVERAGE_REVIEW, title, OBJECT_TYPE, id, number, "/sinistres/" + id,
                CLAIMS_HANDLER, null, Set.of(), Set.of(), null), actor);
    }

    private Claim decided(Actor actor, Claim claim, ClaimStatus status, RejectionReason reason, String motive,
            String outcome, String action) {
        Instant now = clock.instant();
        if (!claims.decide(claim.id(), claim.version(), status, reason, motive, actor.username(), now)) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "Le sinistre " + claim.number() + " a changé entre-temps : relisez-le avant de recommencer.",
                    "Claim " + claim.number() + " changed in the meantime: read it again before retrying."));
        }
        claims.transition(claim.id(), new ClaimTransition(claim.status(), status, now, actor.username(), false,
                motive));
        tasks.closeFor(OBJECT_TYPE, claim.id(), Set.of(TaskKind.CLAIM_COVERAGE_REVIEW), outcome, actor);
        Map<String, Object> details = new LinkedHashMap<>();
        if (reason != null) {
            details.put("reason", reason.name());
        }
        if (motive != null) {
            details.put("motive", motive);
        }
        audit.record(new AuditRecord(action, OBJECT_TYPE, claim.id(), claim.number(), actor, details));
        return existing(claim.id());
    }

    private static void requireReview(Claim claim, String action) {
        if (claim.status() == ClaimStatus.COVERAGE_REVIEW) {
            return;
        }
        throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Le sinistre " + claim.number() + " n'attend pas de décision sur sa garantie"
                        + (action.equals("open") ? " : son dossier ne peut pas être ouvert." : " : il ne peut pas être refusé."),
                "Claim " + claim.number() + " is not awaiting a coverage decision"
                        + (action.equals("open") ? ": it cannot be opened." : ": it cannot be rejected.")));
    }

    private Claim existing(UUID claimId) {
        TenantContext.require();
        return claims.find(claimId).orElseThrow(() -> notFound(claimId));
    }

    private static BusinessException notFound(UUID claimId) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Sinistre " + claimId + " introuvable.", "Claim " + claimId + " not found."));
    }

    private static boolean seesAll(Actor actor) {
        return actor.has(UNDERWRITER) || actor.has(CLAIMS_HANDLER) || actor.has(TENANT_ADMIN);
    }

    private static void validate(ClaimDeclarationInput input, Instant now) {
        List<FieldViolation> violations = new ArrayList<>();
        if (input.policyId() == null) {
            violations.add(required("/policyId", "Contrat obligatoire.", "The policy is required."));
        }
        if (input.occurredAt() == null) {
            violations.add(required("/occurredAt", "Date et heure du sinistre obligatoires.",
                    "The date and time of the loss are required."));
        } else if (input.occurredAt().isAfter(now) || input.occurredAt().isBefore(EARLIEST)) {
            violations.add(new FieldViolation("/occurredAt", "OUT_OF_RANGE", LocalizedMessage.of(
                    "Le sinistre ne peut pas être dans le futur, ni avant le 01/01/2000.",
                    "The loss cannot be in the future, nor before 2000-01-01.")));
        }
        text(violations, "/place", input.place(), 200, "Lieu du sinistre obligatoire.", "The place is required.");
        range(violations, "/latitude", input.latitude(), 90);
        range(violations, "/longitude", input.longitude(), 180);
        if (input.nature() == null) {
            violations.add(required("/nature", "Nature du sinistre obligatoire.", "The nature of the loss is required."));
        }
        text(violations, "/circumstances", input.circumstances(), 4000, "Circonstances obligatoires.",
                "The circumstances are required.");
        tooLong(violations, "/policeReport", blankToNull(input.policeReport()), 100);
        tooLong(violations, "/driverName", blankToNull(input.driverName()), 200);
        people(violations, "/thirdParties", input.thirdParties().size());
        for (int i = 0; i < input.thirdParties().size(); i++) {
            ThirdParty party = input.thirdParties().get(i);
            String pointer = "/thirdParties/" + i;
            if (party == null || (blankToNull(party.name()) == null && blankToNull(party.plate()) == null
                    && blankToNull(party.insurer()) == null && blankToNull(party.brownCard()) == null)) {
                violations.add(required(pointer, "Tiers sans aucune information.", "A third party with no detail."));
                continue;
            }
            tooLong(violations, pointer + "/name", blankToNull(party.name()), 200);
            tooLong(violations, pointer + "/plate", blankToNull(party.plate()), 20);
            tooLong(violations, pointer + "/insurer", blankToNull(party.insurer()), 200);
            tooLong(violations, pointer + "/brownCard", blankToNull(party.brownCard()), 50);
        }
        people(violations, "/victims", input.victims().size());
        for (int i = 0; i < input.victims().size(); i++) {
            Victim victim = input.victims().get(i);
            text(violations, "/victims/" + i + "/name", victim == null ? null : victim.name(), 200,
                    "Nom de la victime obligatoire.", "The victim's name is required.");
        }
        people(violations, "/witnesses", input.witnesses().size());
        for (int i = 0; i < input.witnesses().size(); i++) {
            Witness witness = input.witnesses().get(i);
            text(violations, "/witnesses/" + i + "/name", witness == null ? null : witness.name(), 200,
                    "Nom du témoin obligatoire.", "The witness's name is required.");
            tooLong(violations, "/witnesses/" + i + "/phone", witness == null ? null : blankToNull(witness.phone()),
                    30);
        }
        reject(violations);
    }

    private static void reject(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "La saisie contient des erreurs.", "The input contains errors."), violations, List.of());
        }
    }

    private static FieldViolation required(String pointer, String fr, String en) {
        return new FieldViolation(pointer, "REQUIRED", LocalizedMessage.of(fr, en));
    }

    private static void text(List<FieldViolation> violations, String pointer, String value, int max, String fr,
            String en) {
        if (blankToNull(value) == null) {
            violations.add(required(pointer, fr, en));
        } else {
            tooLong(violations, pointer, value.strip(), max);
        }
    }

    private static void tooLong(List<FieldViolation> violations, String pointer, String value, int max) {
        if (value != null && value.length() > max) {
            violations.add(new FieldViolation(pointer, "TOO_LONG", LocalizedMessage.of(
                    max + " caractères au plus.", "At most " + max + " characters.")));
        }
    }

    private static void range(List<FieldViolation> violations, String pointer, BigDecimal value, int bound) {
        if (value != null && value.abs().compareTo(BigDecimal.valueOf(bound)) > 0) {
            violations.add(new FieldViolation(pointer, "OUT_OF_RANGE", LocalizedMessage.of(
                    "Entre -" + bound + " et " + bound + ".", "Between -" + bound + " and " + bound + ".")));
        }
    }

    private static void people(List<FieldViolation> violations, String pointer, int count) {
        if (count > MAX_PEOPLE) {
            violations.add(new FieldViolation(pointer, "TOO_MANY", LocalizedMessage.of(
                    MAX_PEOPLE + " au plus.", "At most " + MAX_PEOPLE + ".")));
        }
    }

    private static ThirdParty cleaned(ThirdParty party) {
        return new ThirdParty(blankToNull(party.name()), blankToNull(party.plate()), blankToNull(party.insurer()),
                blankToNull(party.brownCard()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
