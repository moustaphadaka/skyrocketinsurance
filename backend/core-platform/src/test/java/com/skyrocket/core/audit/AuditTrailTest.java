package com.skyrocket.core.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class AuditTrailTest extends IntegrationTest {

    static final String GENESIS = "0".repeat(64);
    static final Actor DT = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER"));

    @Autowired
    AuditTrail trail;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

    UUID tenant;

    /** Chaque test a son propre locataire, donc sa propre chaîne. */
    @BeforeEach
    void freshTenant() {
        tenant = newTenant();
    }

    static UUID newTenant() {
        UUID id = UUID.randomUUID();
        String code = "AUD-" + id.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('" + id + "', '" + code + "', 'Audit')");
        return id;
    }

    static AuditRecord submitted(UUID objectId, int n) {
        return new AuditRecord(
                "product.version.submitted",
                "PRODUCT_VERSION",
                objectId,
                "AUTO-PART-GN 1." + n,
                DT,
                Map.of("from", "DRAFT", "to", "SUBMITTED", "n", n));
    }

    AuditEntry recordAs(UUID tenantId, AuditRecord record) {
        return TenantContext.callAs(tenantId, () -> transactions.execute(status -> trail.record(record)));
    }

    @Test
    void chaque_entree_porte_l_empreinte_de_la_precedente() {
        UUID version = UUID.randomUUID();

        AuditEntry first = recordAs(tenant, submitted(version, 1));
        AuditEntry second = recordAs(tenant, submitted(version, 2));
        AuditEntry third = recordAs(tenant, submitted(version, 3));

        assertThat(List.of(first.sequence(), second.sequence(), third.sequence())).containsExactly(1L, 2L, 3L);
        assertThat(first.hash()).matches("[0-9a-f]{64}").isNotEqualTo(GENESIS);
        assertThat(previousHashOf(1)).isEqualTo(GENESIS);
        assertThat(previousHashOf(2)).isEqualTo(first.hash());
        assertThat(previousHashOf(3)).isEqualTo(second.hash());
        assertThat(first.actorSubject()).isEqualTo("sub-dt");
        assertThat(first.actorName()).isEqualTo("dt");
        assertThat(first.details()).containsEntry("to", "SUBMITTED");
        assertThat(TenantContext.callAs(tenant, trail::verify)).isEqualTo(new AuditVerification(true, 3, null));
    }

    @Test
    void des_ajouts_simultanes_donnent_une_chaine_continue() throws Exception {
        UUID version = UUID.randomUUID();
        try (var executor = Executors.newFixedThreadPool(20)) {
            List<Future<AuditEntry>> futures = IntStream.rangeClosed(1, 20)
                    .mapToObj(n -> executor.submit(() -> recordAs(tenant, submitted(version, n))))
                    .toList();
            for (Future<AuditEntry> future : futures) {
                future.get();
            }
        }

        List<Long> sequences = TenantContext.callAs(tenant, () -> jdbc.sql(
                        "select sequence from audit.entry order by sequence")
                .query(Long.class)
                .list());
        assertThat(sequences).containsExactlyElementsOf(LongRange.closed(1, 20));
        assertThat(TenantContext.callAs(tenant, trail::verify)).isEqualTo(new AuditVerification(true, 20, null));
    }

    @Test
    void une_entree_alteree_est_detectee() {
        UUID version = UUID.randomUUID();
        IntStream.rangeClosed(1, 3).forEach(n -> recordAs(tenant, submitted(version, n)));

        OwnerDatabase.execute("update audit.entry set details = '{\"from\": \"DRAFT\", \"to\": \"PUBLISHED\", \"n\": 2}'"
                + " where tenant_id = '" + tenant + "' and sequence = 2");

        assertThat(TenantContext.callAs(tenant, trail::verify)).isEqualTo(new AuditVerification(false, 3, 2L));
    }

    @Test
    void une_entree_supprimee_est_detectee() {
        UUID version = UUID.randomUUID();
        IntStream.rangeClosed(1, 3).forEach(n -> recordAs(tenant, submitted(version, n)));

        OwnerDatabase.execute("delete from audit.entry where tenant_id = '" + tenant + "' and sequence = 3");

        assertThat(TenantContext.callAs(tenant, trail::verify).valid()).isFalse();
        assertThat(TenantContext.callAs(tenant, trail::verify).firstInvalidSequence()).isEqualTo(3L);
    }

    @Test
    void le_role_applicatif_ne_peut_ni_modifier_ni_supprimer_une_entree() {
        recordAs(tenant, submitted(UUID.randomUUID(), 1));

        TenantContext.callAs(tenant, () -> {
            assertThatThrownBy(() -> jdbc.sql("update audit.entry set action = 'falsifiee'").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql("delete from audit.entry").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            return null;
        });
    }

    @Test
    void chaque_locataire_a_sa_propre_chaine_et_ne_voit_que_ses_entrees() {
        UUID other = newTenant();
        UUID version = UUID.randomUUID();

        AuditEntry mine = recordAs(tenant, submitted(version, 1));
        AuditEntry theirs = recordAs(other, submitted(version, 1));

        assertThat(mine.sequence()).isEqualTo(1);
        assertThat(theirs.sequence()).isEqualTo(1);
        List<AuditEntry> seen = TenantContext.callAs(
                tenant, () -> trail.entriesFor("PRODUCT_VERSION", version, new CursorPage.Request(null, 50)));
        assertThat(seen).extracting(AuditEntry::hash).containsExactly(mine.hash());
    }

    @Test
    void les_entrees_d_un_objet_se_lisent_dans_l_ordre_page_par_page() {
        UUID version = UUID.randomUUID();
        IntStream.rangeClosed(1, 3).forEach(n -> recordAs(tenant, submitted(version, n)));
        recordAs(tenant, submitted(UUID.randomUUID(), 9));

        List<AuditEntry> firstPage = TenantContext.callAs(
                tenant, () -> trail.entriesFor("PRODUCT_VERSION", version, new CursorPage.Request(null, 2)));
        List<AuditEntry> secondPage = TenantContext.callAs(
                tenant, () -> trail.entriesFor("PRODUCT_VERSION", version, new CursorPage.Request("2", 2)));

        // Une ligne de plus que la limite : signe qu'une page suivante existe.
        assertThat(firstPage).extracting(AuditEntry::sequence).containsExactly(1L, 2L, 3L);
        assertThat(secondPage).extracting(AuditEntry::sequence).containsExactly(3L);
    }

    @Test
    void enregistrer_hors_transaction_est_refuse() {
        assertThatThrownBy(() -> TenantContext.callAs(tenant, () -> trail.record(submitted(UUID.randomUUID(), 1))))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /** Séquences attendues. */
    static final class LongRange {
        static List<Long> closed(long from, long to) {
            return java.util.stream.LongStream.rangeClosed(from, to).boxed().toList();
        }
    }

    String previousHashOf(long sequence) {
        return TenantContext.callAs(tenant, () -> jdbc.sql("select previous_hash from audit.entry where sequence = ?")
                .param(sequence)
                .query(String.class)
                .single());
    }
}
