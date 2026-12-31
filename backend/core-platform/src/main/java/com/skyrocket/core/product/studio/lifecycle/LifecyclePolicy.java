package com.skyrocket.core.product.studio.lifecycle;

import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.CARRIER_APPROVED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.CHANGES_REQUESTED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.DRAFT;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.LEGALLY_APPROVED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.PUBLISHED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.REJECTED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.RETIRED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.SUBMITTED;
import static com.skyrocket.core.product.studio.lifecycle.VersionStatus.SUSPENDED;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Qui peut faire quoi sur une version de produit, et quand (§3.4, §3.6, §4.4). Chaque action est décrite
 * par une règle ; les refus sont évalués dans cet ordre : statut, rôle, porteur tiers, séparation des
 * tâches, contrôles automatiques, empreintes des visas.
 */
public final class LifecyclePolicy {

    public static final String PRODUCT_DESIGNER = "PRODUCT_DESIGNER";
    public static final String LEGAL_REVIEWER = "LEGAL_REVIEWER";
    public static final String RISK_CARRIER = "RISK_CARRIER";
    public static final String TENANT_ADMIN = "TENANT_ADMIN";

    /**
     * Règle d'une action.
     *
     * @param from statuts de départ
     * @param fromWithoutCarrier statuts de départ supplémentaires quand le produit n'est pas porté par un tiers
     * @param roles rôles dont l'un suffit
     * @param carrierOnly action propre à l'assureur porteur tiers
     * @param excluded sujets à qui l'action est refusée (séparation des tâches)
     * @param exclusion explication du refus pour séparation des tâches
     * @param requiresChecks contrôles automatiques au vert
     * @param requiresFingerprints empreinte courante égale à celle des visas
     * @param target statut d'arrivée, ou {@code null} si l'action ne change pas le statut
     */
    private record Rule(
            Set<VersionStatus> from,
            Set<VersionStatus> fromWithoutCarrier,
            Set<String> roles,
            boolean carrierOnly,
            Function<VersionState, List<String>> excluded,
            LocalizedMessage exclusion,
            boolean requiresChecks,
            boolean requiresFingerprints,
            VersionStatus target) {

        static Rule of(Set<VersionStatus> from, Set<String> roles, VersionStatus target) {
            return new Rule(from, Set.of(), roles, false, state -> List.of(), null, false, false, target);
        }

        Rule withoutCarrierAlsoFrom(Set<VersionStatus> extra) {
            return new Rule(from, extra, roles, carrierOnly, excluded, exclusion, requiresChecks, requiresFingerprints,
                    target);
        }

        Rule forThirdPartyCarrierOnly() {
            return new Rule(from, fromWithoutCarrier, roles, true, excluded, exclusion, requiresChecks,
                    requiresFingerprints, target);
        }

        Rule excluding(Function<VersionState, List<String>> subjects, LocalizedMessage why) {
            return new Rule(from, fromWithoutCarrier, roles, carrierOnly, subjects, why, requiresChecks,
                    requiresFingerprints, target);
        }

        Rule requiringChecks() {
            return new Rule(from, fromWithoutCarrier, roles, carrierOnly, excluded, exclusion, true,
                    requiresFingerprints, target);
        }

        Rule requiringFingerprints() {
            return new Rule(from, fromWithoutCarrier, roles, carrierOnly, excluded, exclusion, requiresChecks, true,
                    target);
        }
    }

    private static final Set<String> DESIGNERS = Set.of(PRODUCT_DESIGNER, TENANT_ADMIN);
    private static final Set<String> LAWYERS = Set.of(LEGAL_REVIEWER);
    private static final Set<String> CARRIERS = Set.of(RISK_CARRIER);
    private static final Set<String> ADMINS = Set.of(TENANT_ADMIN);
    private static final Set<VersionStatus> EDITABLE = Set.of(DRAFT, CHANGES_REQUESTED);

    private static final LocalizedMessage OWN_VERSION = LocalizedMessage.of(
            "Vous avez conçu ou soumis cette version : son visa revient à une autre personne.",
            "You designed or submitted this version: someone else must approve it.");
    private static final LocalizedMessage OWN_VERSION_OR_LEGAL_VISA = LocalizedMessage.of(
            "Vous avez conçu, soumis ou visé juridiquement cette version : le visa du porteur revient à une autre"
                    + " personne.",
            "You designed, submitted or legally approved this version: someone else must give the carrier"
                    + " approval.");
    private static final LocalizedMessage OWN_VISA = LocalizedMessage.of(
            "Vous avez visé cette version : sa publication revient à une autre personne.",
            "You approved this version: someone else must publish it.");

    private static final Map<StudioAction, Rule> RULES = new EnumMap<>(Map.ofEntries(
            Map.entry(StudioAction.UPDATE_DEFINITION, Rule.of(EDITABLE, DESIGNERS, null)),
            Map.entry(StudioAction.SUBMIT, Rule.of(EDITABLE, DESIGNERS, SUBMITTED).requiringChecks()),
            Map.entry(StudioAction.REQUEST_LEGAL_CHANGES, Rule.of(Set.of(SUBMITTED), LAWYERS, CHANGES_REQUESTED)),
            Map.entry(
                    StudioAction.APPROVE_LEGAL,
                    Rule.of(Set.of(SUBMITTED), LAWYERS, LEGALLY_APPROVED)
                            .excluding(state -> subjects(state.createdBy(), state.submittedBy()), OWN_VERSION)),
            Map.entry(StudioAction.REJECT, Rule.of(Set.of(SUBMITTED), LAWYERS, REJECTED)),
            Map.entry(
                    StudioAction.APPROVE_CARRIER,
                    Rule.of(Set.of(LEGALLY_APPROVED), CARRIERS, CARRIER_APPROVED)
                            .forThirdPartyCarrierOnly()
                            .excluding(
                                    state -> subjects(state.createdBy(), state.submittedBy(), state.legalApprovedBy()),
                                    OWN_VERSION_OR_LEGAL_VISA)),
            Map.entry(
                    StudioAction.REQUEST_CARRIER_CHANGES,
                    Rule.of(Set.of(LEGALLY_APPROVED), CARRIERS, CHANGES_REQUESTED).forThirdPartyCarrierOnly()),
            Map.entry(
                    StudioAction.PUBLISH,
                    Rule.of(Set.of(CARRIER_APPROVED), ADMINS, PUBLISHED)
                            .withoutCarrierAlsoFrom(Set.of(LEGALLY_APPROVED))
                            .excluding(state -> subjects(state.legalApprovedBy(), state.carrierApprovedBy()), OWN_VISA)
                            .requiringFingerprints()),
            Map.entry(StudioAction.SUSPEND, Rule.of(Set.of(PUBLISHED), ADMINS, SUSPENDED)),
            Map.entry(StudioAction.REACTIVATE, Rule.of(Set.of(SUSPENDED), ADMINS, PUBLISHED)),
            Map.entry(StudioAction.RETIRE, Rule.of(Set.of(PUBLISHED, SUSPENDED), ADMINS, RETIRED))));

    private LifecyclePolicy() {}

    /** Actions du circuit qu'un administrateur peut faire au nom du valideur attendu (ADR-0049). */
    private static final Set<StudioAction> ON_BEHALF = Set.of(
            StudioAction.REQUEST_LEGAL_CHANGES,
            StudioAction.APPROVE_LEGAL,
            StudioAction.REJECT,
            StudioAction.APPROVE_CARRIER,
            StudioAction.REQUEST_CARRIER_CHANGES,
            StudioAction.PUBLISH);
    /** Refus que le recours lève : le rôle de la transition et la séparation des tâches. */
    private static final Set<ErrorCode> LIFTED = Set.of(ErrorCode.ACCESS_DENIED, ErrorCode.SEPARATION_OF_DUTIES);

    public static Decision decide(StudioAction action, VersionState state, Actor actor) {
        return evaluate(action, state, actor, false);
    }

    /**
     * Recours de l'administrateur au nom du valideur attendu : permis si l'acteur a {@code TENANT_ADMIN}, si
     * {@link #decide} refuse pour le rôle ou la séparation des tâches, et si la même règle passe sans eux. Le statut,
     * le porteur tiers, les contrôles et les empreintes restent exigés ; la soumission et les actions que
     * l'administrateur fait déjà lui-même n'ont pas de recours.
     */
    public static OnBehalfDecision decideOnBehalf(StudioAction action, VersionState state, Actor actor) {
        Rule rule = RULES.get(action);
        String onBehalfOf = rule.roles().stream().sorted().findFirst().orElseThrow();
        boolean fourEyesLifted = rule.excluded().apply(state).contains(actor.subject());
        Decision normal = decide(action, state, actor);
        boolean allowed = ON_BEHALF.contains(action)
                && actor.has(TENANT_ADMIN)
                && !normal.allowed()
                && LIFTED.contains(normal.reason())
                && evaluate(action, state, actor, true).allowed();
        return new OnBehalfDecision(action, allowed, onBehalfOf, allowed && fourEyesLifted);
    }

    /** Recours pour toutes les actions, dans l'ordre de {@link StudioAction}. */
    public static List<OnBehalfDecision> decideAllOnBehalf(VersionState state, Actor actor) {
        return Arrays.stream(StudioAction.values()).map(action -> decideOnBehalf(action, state, actor)).toList();
    }

    /**
     * Refus à opposer à un recours qui n'est pas permis : celui de la règle sans rôle ni séparation des tâches
     * (porteur tiers, contrôles, empreintes), sinon la décision normale.
     */
    public static Decision onBehalfRefusal(StudioAction action, VersionState state, Actor actor) {
        Decision normal = decide(action, state, actor);
        if (normal.allowed() || !LIFTED.contains(normal.reason()) || !ON_BEHALF.contains(action)) {
            return normal;
        }
        Decision lifted = evaluate(action, state, actor, true);
        return lifted.allowed() ? normal : lifted;
    }

    /** Évalue la règle ; {@code lifted} saute le rôle et la séparation des tâches. */
    private static Decision evaluate(StudioAction action, VersionState state, Actor actor, boolean lifted) {
        Rule rule = RULES.get(action);
        boolean fromAllowed = rule.from().contains(state.status())
                || (!state.thirdPartyCarrier() && rule.fromWithoutCarrier().contains(state.status()));
        if (!fromAllowed) {
            return Decision.refuse(action, ErrorCode.INVALID_STATE_TRANSITION, statusExplanation(action, rule, state));
        }
        if (!lifted && rule.roles().stream().noneMatch(actor::has)) {
            String roles = String.join(", ", rule.roles().stream().sorted().toList());
            return Decision.refuse(
                    action,
                    ErrorCode.ACCESS_DENIED,
                    LocalizedMessage.of("Rôle requis : " + roles + ".", "Required role: " + roles + "."));
        }
        if (rule.carrierOnly() && !state.thirdPartyCarrier()) {
            return Decision.refuse(
                    action,
                    ErrorCode.INVALID_STATE_TRANSITION,
                    LocalizedMessage.of(
                            "Produit sans assureur porteur tiers : il n'y a pas de visa du porteur.",
                            "Product without a third-party risk carrier: there is no carrier review."));
        }
        if (!lifted && rule.excluded().apply(state).contains(actor.subject())) {
            return Decision.refuse(action, ErrorCode.SEPARATION_OF_DUTIES, rule.exclusion());
        }
        if (rule.requiresChecks() && !state.checksPassed()) {
            return Decision.refuse(
                    action,
                    ErrorCode.PRODUCT_CHECKS_FAILED,
                    LocalizedMessage.of(
                            "Des contrôles automatiques sont en échec : corrigez la définition avant de la soumettre.",
                            "Some automatic checks fail: fix the definition before submitting it."));
        }
        if (rule.requiresFingerprints() && !fingerprintsMatch(state)) {
            return Decision.refuse(
                    action,
                    ErrorCode.APPROVAL_FINGERPRINT_MISMATCH,
                    LocalizedMessage.of(
                            "La définition a changé depuis le visa : elle doit être visée à nouveau.",
                            "The definition changed since it was approved: it must be approved again."));
        }
        return Decision.allow(action);
    }

    /** Décisions pour toutes les actions, dans l'ordre de {@link StudioAction}. */
    public static List<Decision> decideAll(VersionState state, Actor actor) {
        return Arrays.stream(StudioAction.values()).map(action -> decide(action, state, actor)).toList();
    }

    /**
     * Statut d'arrivée d'une transition.
     *
     * @throws IllegalArgumentException pour {@link StudioAction#UPDATE_DEFINITION}, qui ne change pas le statut
     */
    public static VersionStatus target(StudioAction action) {
        VersionStatus target = RULES.get(action).target();
        if (target == null) {
            throw new IllegalArgumentException(action + " ne change pas le statut de la version");
        }
        return target;
    }

    private static boolean fingerprintsMatch(VersionState state) {
        String current = state.currentFingerprint();
        return Objects.equals(current, state.legalFingerprint())
                && (!state.thirdPartyCarrier() || Objects.equals(current, state.carrierFingerprint()));
    }

    private static LocalizedMessage statusExplanation(StudioAction action, Rule rule, VersionState state) {
        if (state.thirdPartyCarrier() && rule.fromWithoutCarrier().contains(state.status())) {
            return LocalizedMessage.of(
                    "Le produit est porté par un assureur tiers : son visa est requis avant cette action.",
                    "The product is carried by a third-party risk carrier: its approval is required first.");
        }
        if (state.status() == REJECTED) {
            return LocalizedMessage.of(
                    "La version a été rejetée : créez une nouvelle version pour reprendre la conception.",
                    "The version was rejected: create a new version to resume the design.");
        }
        return LocalizedMessage.of(
                "L'action " + action.templateName() + " n'est pas possible au statut " + state.status() + ".",
                "Action " + action.templateName() + " is not possible in status " + state.status() + ".");
    }

    private static List<String> subjects(String... subjects) {
        return Arrays.stream(subjects).filter(Objects::nonNull).toList();
    }
}
