package com.skyrocket.core.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Corbeille : files par rôle, exclusions, prise, fin, échéances et journal (§8.2, ADR-0016). */
class TaskServiceTest extends IntegrationTest {

    static final Actor DT = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER"));
    static final Actor DJ = new Actor("sub-dj", "dj", Set.of("LEGAL_REVIEWER"));
    static final Actor DJ2 = new Actor("sub-dj2", "dj2", Set.of("LEGAL_REVIEWER"));
    static final Actor ADM = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN"));
    static final Actor ADM2 = new Actor("sub-adm2", "adm2", Set.of("TENANT_ADMIN"));

    @Autowired
    TaskService service;

    @Autowired
    Tasks tasks;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        String code = "TSK-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute(
                "insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')".formatted(tenant, code, code));
    }

    <T> T as(Supplier<T> work) {
        return TenantContext.callAs(tenant, work);
    }

    UUID legalReview(UUID version) {
        return as(() -> tasks.open(new OpenTask(
                TaskKind.PRODUCT_LEGAL_REVIEW,
                LocalizedMessage.of("Revue juridique de AUTO 1.0", "Legal review of AUTO 1.0"),
                "PRODUCT_VERSION", version, "AUTO 1.0", "/produits/atelier/AUTO/1.0",
                "LEGAL_REVIEWER", Set.of("sub-dt"), Set.of()), DT));
    }

    List<UUID> ids(List<Task> list) {
        return list.stream().map(Task::id).toList();
    }

    @Test
    void ouvrir_une_tache_fixe_l_echeance_selon_le_type_et_l_ecrit_au_journal() throws SQLException {
        UUID id = legalReview(UUID.randomUUID());

        Task task = as(() -> service.find(DJ, id));
        assertThat(task.kind()).isEqualTo(TaskKind.PRODUCT_LEGAL_REVIEW);
        assertThat(task.title().in("fr")).isEqualTo("Revue juridique de AUTO 1.0");
        assertThat(task.status()).isEqualTo(TaskStatus.OPEN);
        assertThat(task.queue()).isEqualTo("LEGAL_REVIEWER");
        assertThat(task.assignee()).isNull();
        assertThat(task.createdBy()).isEqualTo("dt");
        assertThat(Duration.between(task.createdAt(), task.dueAt())).isEqualTo(Duration.ofHours(120));
        assertThat(task.overdue(Instant.now())).isFalse();
        assertThat(auditActions()).containsExactly("task.created:Revue juridique de AUTO 1.0");
    }

    @Test
    void la_corbeille_montre_mes_taches_et_celles_de_mes_files_sauf_exclusion() {
        UUID review = legalReview(UUID.randomUUID());
        UUID mine = as(() -> service.create(ADM, new TaskService.CreateTaskRequest(
                "Relire la notice", null, null, "dt", null)).id());

        assertThat(ids(as(() -> service.inbox(DJ, TaskService.Scope.INBOX, TaskStatus.OPEN)))).containsExactly(review);
        assertThat(ids(as(() -> service.inbox(DT, TaskService.Scope.INBOX, TaskStatus.OPEN)))).containsExactly(mine);
        assertThat(ids(as(() -> service.inbox(DT, TaskService.Scope.ASSIGNED, TaskStatus.OPEN)))).containsExactly(mine);
        assertThat(ids(as(() -> service.inbox(DJ, TaskService.Scope.CLAIMABLE, TaskStatus.OPEN)))).containsExactly(review);
        assertThat(ids(as(() -> service.inbox(ADM, TaskService.Scope.ALL, TaskStatus.OPEN))))
                .containsExactlyInAnyOrder(review, mine);
        assertThatThrownBy(() -> as(() -> service.inbox(DJ, TaskService.Scope.ALL, TaskStatus.OPEN)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCESS_DENIED));
        // Un concepteur qui a aussi le rôle de juriste ne voit pas la revue de sa propre version.
        Actor both = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER", "LEGAL_REVIEWER"));
        assertThat(ids(as(() -> service.inbox(both, TaskService.Scope.INBOX, TaskStatus.OPEN)))).containsExactly(mine);
    }

    @Test
    void la_corbeille_trie_par_echeance() {
        UUID later = as(() -> service.create(ADM, new TaskService.CreateTaskRequest(
                "Plus tard", null, "LEGAL_REVIEWER", null, LocalDate.now(ZoneOffset.UTC).plusDays(30).toString())).id());
        UUID sooner = legalReview(UUID.randomUUID());

        assertThat(ids(as(() -> service.inbox(DJ, TaskService.Scope.INBOX, TaskStatus.OPEN))))
                .containsExactly(sooner, later);
    }

    @Test
    void une_tache_confiee_a_une_personne_n_a_pas_de_file() {
        UUID id = as(() -> tasks.open(new OpenTask(
                TaskKind.QUOTE_COMPLEMENT,
                LocalizedMessage.of("Complément pour DEV-2027-000001 R1", "Complement for DEV-2027-000001 R1"),
                "QUOTE", UUID.randomUUID(), "DEV-2027-000001 R1", "/souscription/devis/x",
                null, "dj2", Set.of(), Set.of()), DJ));

        Task task = as(() -> service.find(DJ2, id));
        assertThat(task.queue()).isNull();
        assertThat(task.assignee()).isEqualTo("dj2");
        assertThat(ids(as(() -> service.inbox(DJ2, TaskService.Scope.ASSIGNED, TaskStatus.OPEN)))).containsExactly(id);
        assertThat(ids(as(() -> service.inbox(DJ, TaskService.Scope.INBOX, TaskStatus.OPEN)))).doesNotContain(id);
    }

    @Test
    void prendre_une_tache_deja_prise_rend_409() {
        UUID id = legalReview(UUID.randomUUID());

        Task claimed = as(() -> service.claim(DJ, id));
        assertThat(claimed.assignee()).isEqualTo("dj");

        assertThatThrownBy(() -> as(() -> service.claim(DJ2, id)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(e.detail().in("fr")).contains("dj");
                });
        assertThat(ids(as(() -> service.inbox(DJ2, TaskService.Scope.INBOX, TaskStatus.OPEN)))).isEmpty();

        Task released = as(() -> service.release(DJ, id));
        assertThat(released.assignee()).isNull();
        assertThat(as(() -> service.claim(DJ2, id)).assignee()).isEqualTo("dj2");
    }

    @Test
    void seul_le_titulaire_ou_un_administrateur_rend_une_tache() {
        UUID id = legalReview(UUID.randomUUID());
        as(() -> service.claim(DJ, id));

        assertThatThrownBy(() -> as(() -> service.release(DJ2, id)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(as(() -> service.release(ADM, id)).assignee()).isNull();
    }

    @Test
    void un_exclu_ne_peut_pas_prendre_la_tache() {
        UUID id = legalReview(UUID.randomUUID());
        Actor both = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER", "LEGAL_REVIEWER"));

        assertThatThrownBy(() -> as(() -> service.claim(both, id)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.SEPARATION_OF_DUTIES));
        assertThatThrownBy(() -> as(() -> service.claim(DT, id)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    @Test
    void une_tache_du_circuit_ne_se_termine_pas_a_la_main() {
        UUID id = legalReview(UUID.randomUUID());
        as(() -> service.claim(DJ, id));

        assertThatThrownBy(() -> as(() -> service.complete(DJ, id, "fait")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(e.detail().in("fr")).contains("atelier", "viser");
                });
        assertThat(as(() -> service.find(DJ, id)).status()).isEqualTo(TaskStatus.OPEN);
    }

    @Test
    void une_anomalie_de_paiement_se_termine_a_la_main_apres_traitement() {
        UUID id = as(() -> tasks.open(new OpenTask(
                TaskKind.PAYMENT_ANOMALY,
                LocalizedMessage.of("Anomalie de paiement PAI-0000000001", "Payment anomaly PAI-0000000001"),
                "PAYMENT_REQUEST", UUID.randomUUID(), "PAI-0000000001", "/souscription/devis/" + UUID.randomUUID(),
                "TENANT_ADMIN", Set.of(), Set.of()), DT));
        as(() -> service.claim(ADM, id));

        Task done = as(() -> service.complete(ADM, id, "Remboursé au payeur."));

        assertThat(done.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(done.dueAt()).isEqualTo(done.createdAt().plus(java.time.Duration.ofHours(72)));
    }

    @Test
    void fermer_pour_un_sujet_ferme_les_taches_ouvertes_de_ces_types() throws SQLException {
        UUID version = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID review = legalReview(version);
        UUID otherReview = legalReview(other);

        as(() -> {
            tasks.closeFor("PRODUCT_VERSION", version, Set.of(TaskKind.PRODUCT_LEGAL_REVIEW), "APPROVED", DJ);
            return null;
        });

        Task closed = as(() -> service.find(DJ, review));
        assertThat(closed.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(closed.outcome()).isEqualTo("APPROVED");
        assertThat(closed.completedBy()).isEqualTo("dj");
        assertThat(closed.completedAt()).isNotNull();
        assertThat(as(() -> service.find(DJ, otherReview)).status()).isEqualTo(TaskStatus.OPEN);
        assertThat(ids(as(() -> service.inbox(DJ, TaskService.Scope.INBOX, TaskStatus.COMPLETED)))).containsExactly(review);
        assertThat(auditActions()).endsWith("task.completed:Revue juridique de AUTO 1.0");
    }

    @Test
    void le_resume_compte_ouvertes_en_retard_et_attribuees() {
        UUID first = legalReview(UUID.randomUUID());
        legalReview(UUID.randomUUID());
        as(() -> service.claim(DJ, first));
        OwnerDatabase.execute("update task.task set due_at = now() - interval '1 hour' where id = '" + first + "'");

        TaskService.Summary summary = as(() -> service.summary(DJ));

        assertThat(summary.open()).isEqualTo(2);
        assertThat(summary.overdue()).isEqualTo(1);
        assertThat(summary.assignedToMe()).isEqualTo(1);
        assertThat(as(() -> service.find(DJ, first)).overdue(Instant.now())).isTrue();
        assertThat(as(() -> service.summary(DT)).open()).isZero();
    }

    @Test
    void un_autre_locataire_ne_voit_pas_la_tache() {
        UUID id = legalReview(UUID.randomUUID());
        UUID otherTenant = UUID.randomUUID();
        String code = "TSK-" + otherTenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', 'Autre')"
                .formatted(otherTenant, code));

        assertThatThrownBy(() -> TenantContext.callAs(otherTenant, () -> service.find(DJ, id)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(TenantContext.callAs(otherTenant, () -> service.inbox(DJ, TaskService.Scope.INBOX, TaskStatus.OPEN)))
                .isEmpty();
    }

    @Test
    void une_tache_d_une_file_etrangere_est_introuvable() {
        UUID id = legalReview(UUID.randomUUID());
        Actor underwriter = new Actor("sub-uw", "uw", Set.of("UNDERWRITER"));

        assertThatThrownBy(() -> as(() -> service.find(underwriter, id)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(as(() -> service.find(ADM, id)).id()).isEqualTo(id);
    }

    @Test
    void une_tache_libre_se_cree_pour_une_file_ou_une_personne_et_se_termine_avec_un_commentaire() throws SQLException {
        String due = LocalDate.now(ZoneOffset.UTC).plusDays(2).toString();
        Task created = as(() -> service.create(ADM, new TaskService.CreateTaskRequest(
                "Vérifier la notice", "Comparer avec le pack.", "LEGAL_REVIEWER", null, due)));

        assertThat(created.kind()).isEqualTo(TaskKind.MANUAL);
        assertThat(created.title().in("fr")).isEqualTo("Vérifier la notice");
        assertThat(created.title().in("en")).isEqualTo("Vérifier la notice");
        assertThat(created.description()).isEqualTo("Comparer avec le pack.");
        assertThat(created.dueAt()).isEqualTo(LocalDate.parse(due).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());

        Task done = as(() -> service.complete(DJ, created.id(), "Conforme."));
        assertThat(done.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(done.outcome()).isEqualTo("DONE");
        assertThat(done.comment()).isEqualTo("Conforme.");
        assertThat(done.assignee()).isEqualTo("dj");
        assertThat(done.completedBy()).isEqualTo("dj");
        assertThat(auditActions()).containsExactly("task.created:Vérifier la notice", "task.completed:Vérifier la notice");

        assertThatThrownBy(() -> as(() -> service.complete(DJ, created.id(), null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        Task defaultDue = as(() -> service.create(ADM2, new TaskService.CreateTaskRequest(
                "Sans échéance", null, null, "dj", null)));
        assertThat(Duration.between(defaultDue.createdAt(), defaultDue.dueAt())).isEqualTo(Duration.ofHours(72));
    }

    @Test
    void une_tache_libre_mal_formee_signale_chaque_champ() {
        assertThatThrownBy(() -> as(() -> service.create(ADM, new TaskService.CreateTaskRequest(
                " ", "x".repeat(2001), "INCONNU", null, "2000-01-01"))))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(e.violations()).extracting(v -> v.pointer() + ":" + v.code()).containsExactly(
                            "/title:REQUIRED", "/description:TOO_LONG", "/queue:UNKNOWN_VALUE", "/dueDate:IN_THE_PAST");
                });
        assertThatThrownBy(() -> as(() -> service.create(ADM, new TaskService.CreateTaskRequest(
                "Sans destinataire", null, null, null, null))))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.violations())
                        .extracting(v -> v.pointer() + ":" + v.code()).containsExactly("/queue:REQUIRED"));
        assertThatThrownBy(() -> as(() -> service.create(DJ, new TaskService.CreateTaskRequest(
                "Pas admin", null, "LEGAL_REVIEWER", null, null))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    List<String> auditActions() throws SQLException {
        List<String> actions = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select action, object_label from audit.entry where tenant_id = '" + tenant + "' order by sequence")) {
            while (rs.next()) {
                actions.add(rs.getString(1) + ":" + rs.getString(2));
            }
        }
        return actions;
    }
}
