package com.skyrocket.core.product.studio;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.product.studio.StudioRepository.VersionRow;
import com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy;
import com.skyrocket.core.product.studio.lifecycle.StudioAction;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Traduit une transition du circuit de visas en tâches de la corbeille (§4.4) : la soumission ouvre la revue
 * juridique, chaque visa ferme sa tâche et ouvre la suivante, une demande de corrections ouvre la reprise. Appelé
 * dans la transaction de la transition. Les exclusions reprennent la séparation des tâches de la politique.
 */
@Component
class StudioTasks {

    private final Tasks tasks;

    StudioTasks(Tasks tasks) {
        this.tasks = tasks;
    }

    /** Tâches à fermer et à ouvrir après la transition {@code action} de la version {@code before}. */
    void after(StudioAction action, VersionRow before, Actor actor) {
        after(action, before, actor, false);
    }

    /**
     * Idem ; {@code onBehalf} : un administrateur a agi au nom du valideur attendu (ADR-0049), les tâches fermées
     * portent l'issue {@code <ISSUE>_ON_BEHALF}.
     */
    void after(StudioAction action, VersionRow before, Actor actor, boolean onBehalf) {
        String suffix = onBehalf ? "_ON_BEHALF" : "";
        switch (action) {
            case SUBMIT -> {
                close(before, TaskKind.PRODUCT_REWORK, "SUBMITTED", actor);
                open(before, TaskKind.PRODUCT_LEGAL_REVIEW, LifecyclePolicy.LEGAL_REVIEWER,
                        LocalizedMessage.of("Revue juridique de ", "Legal review of "),
                        subjects(before.createdBy(), actor.subject()), actor);
            }
            case APPROVE_LEGAL -> {
                close(before, TaskKind.PRODUCT_LEGAL_REVIEW, "APPROVED" + suffix, actor);
                if (before.thirdPartyCarrier()) {
                    open(before, TaskKind.PRODUCT_CARRIER_REVIEW, LifecyclePolicy.RISK_CARRIER,
                            LocalizedMessage.of("Visa du porteur pour ", "Carrier approval of "),
                            subjects(before.createdBy(), before.submittedBy(), actor.subject()), actor);
                } else {
                    openPublication(before, subjects(actor.subject()), actor);
                }
            }
            case REQUEST_LEGAL_CHANGES -> rework(before, TaskKind.PRODUCT_LEGAL_REVIEW, suffix, actor);
            case REQUEST_CARRIER_CHANGES -> rework(before, TaskKind.PRODUCT_CARRIER_REVIEW, suffix, actor);
            case REJECT -> close(before, TaskKind.PRODUCT_LEGAL_REVIEW, "REJECTED" + suffix, actor);
            case APPROVE_CARRIER -> {
                close(before, TaskKind.PRODUCT_CARRIER_REVIEW, "APPROVED" + suffix, actor);
                openPublication(before, subjects(before.legal().by(), actor.subject()), actor);
            }
            case PUBLISH -> close(before, TaskKind.PRODUCT_PUBLICATION, "PUBLISHED" + suffix, actor);
            case UPDATE_DEFINITION, SUSPEND, REACTIVATE, RETIRE -> {
                // Aucune tâche : ces actions ne font pas avancer le circuit de visas.
            }
        }
    }

    /** Lien de la version dans l'atelier. */
    static String link(VersionRow version) {
        return "/produits/atelier/" + version.code() + "/" + version.number();
    }

    private void rework(VersionRow before, TaskKind review, String suffix, Actor actor) {
        close(before, review, "CHANGES_REQUESTED" + suffix, actor);
        open(before, TaskKind.PRODUCT_REWORK, LifecyclePolicy.PRODUCT_DESIGNER,
                LocalizedMessage.of("Corriger ", "Fix "), Set.of(), actor);
    }

    private void openPublication(VersionRow before, Set<String> excluded, Actor actor) {
        open(before, TaskKind.PRODUCT_PUBLICATION, LifecyclePolicy.TENANT_ADMIN,
                LocalizedMessage.of("Publier ", "Publish "), excluded, actor);
    }

    private void open(VersionRow version, TaskKind kind, String queue, LocalizedMessage prefix, Set<String> excluded,
            Actor actor) {
        String label = version.label();
        tasks.open(new OpenTask(
                kind,
                LocalizedMessage.of(prefix.fr() + label, prefix.en() + label),
                StudioEvent.OBJECT_TYPE,
                version.id(),
                label,
                link(version),
                queue,
                excluded,
                Set.of()), actor);
    }

    private void close(VersionRow version, TaskKind kind, String outcome, Actor actor) {
        tasks.closeFor(StudioEvent.OBJECT_TYPE, version.id(), Set.of(kind), outcome, actor);
    }

    /** Sujets connus, sans doublon ni valeur absente. */
    private static Set<String> subjects(String... subjects) {
        Set<String> known = new LinkedHashSet<>();
        for (String subject : subjects) {
            if (subject != null) {
                known.add(subject);
            }
        }
        return known;
    }
}
