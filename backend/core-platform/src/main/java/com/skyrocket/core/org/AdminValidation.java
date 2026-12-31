package com.skyrocket.core.org;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Validation « au nom de » (ADR-0049) : un administrateur du locataire fait une validation attendue d'une autre
 * personne, avec un motif et son code personnel. Chaque service métier appelle {@link #authorize} en premier, avant
 * tout verrou et toute écriture, puis ne lève que le contrôle que le recours remplace, trace avec
 * {@link OnBehalfGrant#details} et prévient la personne remplacée.
 */
@Service
public class AdminValidation {

    private static final int REASON_MIN = 10;
    private static final int REASON_MAX = 500;
    private static final int LABEL_MAX = 80;
    private static final int TITLE_REASON_MAX = 120;
    private static final int TITLE_MAX = 300;
    private static final Map<String, LocalizedMessage> ON_BEHALF_OF = Map.of(
            "LEGAL_REVIEWER", LocalizedMessage.of("au nom de la Direction juridique", "on behalf of the legal department"),
            "RISK_CARRIER", LocalizedMessage.of("au nom de l'assureur porteur", "on behalf of the risk carrier"),
            "UNDERWRITER", LocalizedMessage.of("au nom de la souscription", "on behalf of underwriting"),
            OrganizationService.TENANT_ADMIN,
            LocalizedMessage.of("au nom d'un autre administrateur", "on behalf of another administrator"),
            "CLIENT", LocalizedMessage.of("au nom du client", "on behalf of the client"));

    private final AdminCodeService codes;
    private final Tasks tasks;

    AdminValidation(AdminCodeService codes, Tasks tasks) {
        this.codes = codes;
        this.tasks = tasks;
    }

    /**
     * Contrôle le recours : rôle {@code TENANT_ADMIN} (403), motif de 10 à 500 caractères (400 sous
     * {@code /onBehalf/reason}), code défini (409 {@code ADMIN_CODE_NOT_SET}), non bloqué (429
     * {@code ADMIN_CODE_LOCKED}) et juste (400 {@code INVALID_CODE} sous {@code /onBehalf/code}, compté même si l'action
     * est ensuite annulée).
     */
    public OnBehalfGrant authorize(Actor actor, OnBehalfRequest request) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        Violations violations = new Violations();
        if (request == null) {
            violations.required("/onBehalf").throwIfAny();
        }
        String reason = request.reason() == null ? "" : request.reason().strip();
        if (reason.isEmpty()) {
            violations.required("/onBehalf/reason");
        } else if (reason.length() < REASON_MIN) {
            violations.add("/onBehalf/reason", "TOO_SHORT", "Au moins " + REASON_MIN + " caractères.",
                    "At least " + REASON_MIN + " characters.");
        } else if (reason.length() > REASON_MAX) {
            violations.add("/onBehalf/reason", "TOO_LONG", "Au plus " + REASON_MAX + " caractères.",
                    "At most " + REASON_MAX + " characters.");
        }
        if (request.code() == null || request.code().isEmpty()) {
            violations.required("/onBehalf/code");
        }
        violations.throwIfAny();
        codes.verify(actor, request.code(), "/onBehalf/code");
        return new OnBehalfGrant(actor.username(), reason);
    }

    /** 409 {@code ON_BEHALF_NOT_NEEDED} si l'action normale est permise à l'administrateur. */
    public static void requireNeeded(boolean normallyAllowed) {
        if (normallyAllowed) {
            throw new BusinessException(ErrorCode.ON_BEHALF_NOT_NEEDED, LocalizedMessage.of(
                    "Vous pouvez faire cette action vous-même : la validation au nom d'un autre n'est pas utile.",
                    "You can perform this action yourself: on-behalf validation is not needed."));
        }
    }

    /** Formule du rôle remplacé : « au nom de la Direction juridique », « au nom d'un autre administrateur ». */
    public static LocalizedMessage onBehalfOf(String role) {
        return ON_BEHALF_OF.getOrDefault(role, LocalizedMessage.of("au nom de " + role, "on behalf of " + role));
    }

    /**
     * Ouvre la tâche d'information de la file du rôle remplacé, sans l'administrateur qui a agi : « Visa juridique au
     * nom de la Direction juridique : AUTO-PART-GN 1.0 — par awa, motif : … ».
     */
    public void notice(Actor actor, OnBehalfGrant grant, OnBehalfNotice notice) {
        LocalizedMessage onBehalf = onBehalfOf(notice.onBehalfOf());
        String label = shorten(notice.subjectLabel() == null ? "" : notice.subjectLabel(), LABEL_MAX);
        String reason = shorten(grant.reason(), TITLE_REASON_MAX);
        LocalizedMessage title = LocalizedMessage.of(
                shorten(notice.action().in("fr") + " " + onBehalf.in("fr") + " : " + label + " — par "
                        + grant.admin() + ", motif : " + reason, TITLE_MAX),
                shorten(notice.action().in("en") + " " + onBehalf.in("en") + ": " + label + " — by "
                        + grant.admin() + ", reason: " + reason, TITLE_MAX));
        tasks.open(new OpenTask(TaskKind.INFORMATION_NOTICE, title, notice.subjectType(), notice.subjectId(),
                notice.subjectLabel(), notice.link(), notice.onBehalfOf(), null, Set.of(), Set.of(grant.admin())),
                actor);
    }

    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
