package com.skyrocket.core.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class EvidenceFilesTest extends IntegrationTest {

    static final String GENESIS = "0".repeat(64);
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));

    @Autowired
    EvidenceFiles files;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

    UUID tenant;
    UUID quote;

    @BeforeEach
    void freshTenant() {
        tenant = newTenant();
        quote = UUID.randomUUID();
    }

    static UUID newTenant() {
        UUID id = UUID.randomUUID();
        String code = "EVI-" + id.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('" + id + "', '" + code + "', 'Preuve')");
        return id;
    }

    static EvidenceRecord step(UUID subject, String step, int n) {
        return new EvidenceRecord("QUOTE", subject, "DEV-2026-000001 R1", step, AGENT, "203.0.113.7", "Mozilla/5.0",
                List.of(new EvidenceDocument("QUOTE", "Devis DEV-2026-000001 R1", "a".repeat(64))),
                Map.of("channel", "SMS", "n", n));
    }

    EvidenceStep recordAs(UUID tenantId, EvidenceRecord record) {
        return TenantContext.callAs(tenantId, () -> transactions.execute(status -> files.record(record)));
    }

    EvidenceFile fileOf(UUID tenantId, UUID subject) {
        return TenantContext.callAs(tenantId, () -> files.file("QUOTE", subject));
    }

    @Test
    void les_etapes_se_chainent_et_se_cachetent() {
        EvidenceStep first = recordAs(tenant, step(quote, "DOCUMENTS_PRESENTED", 1));
        EvidenceStep second = recordAs(tenant, step(quote, "CODE_SENT", 2));
        EvidenceStep third = recordAs(tenant, step(quote, "CONSENT_GIVEN", 3));

        assertThat(List.of(first.sequence(), second.sequence(), third.sequence())).containsExactly(1, 2, 3);
        assertThat(previousHashOf(1)).isEqualTo(GENESIS);
        assertThat(previousHashOf(2)).isEqualTo(first.hash());
        assertThat(previousHashOf(3)).isEqualTo(second.hash());
        EvidenceFile file = fileOf(tenant, quote);
        assertThat(file.steps()).extracting(EvidenceStep::step)
                .containsExactly("DOCUMENTS_PRESENTED", "CODE_SENT", "CONSENT_GIVEN");
        assertThat(file.steps().getFirst().documents()).extracting(EvidenceDocument::sha256).containsExactly("a".repeat(64));
        assertThat(file.steps().getFirst().ip()).isEqualTo("203.0.113.7");
        assertThat(file.steps().getFirst().details()).containsEntry("channel", "SMS");
        assertThat(file.integrity()).isEqualTo(new EvidenceIntegrity(true, null, null));
        assertThat(file.seal().algorithm()).isEqualTo("Ed25519");
        assertThat(file.seal().keyId()).matches("[0-9a-f]{16}");
    }

    @Test
    void le_cachet_se_verifie_avec_la_cle_publique() throws Exception {
        recordAs(tenant, step(quote, "CODE_SENT", 1));
        EvidenceFile file = fileOf(tenant, quote);
        PublicKey key = KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(file.seal().publicKey())));
        EvidenceStep stored = file.steps().getFirst();

        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(key);
        verifier.update(stored.hash().getBytes(StandardCharsets.UTF_8));

        assertThat(verifier.verify(Base64.getDecoder().decode(stored.seal()))).isTrue();
    }

    @Test
    void une_etape_modifiee_rompt_l_integrite() {
        recordAs(tenant, step(quote, "DOCUMENTS_PRESENTED", 1));
        recordAs(tenant, step(quote, "CODE_SENT", 2));
        recordAs(tenant, step(quote, "CONSENT_GIVEN", 3));

        OwnerDatabase.execute("update evidence.step set ip = '198.51.100.1' where tenant_id = '" + tenant
                + "' and subject_id = '" + quote + "' and sequence = 2");

        assertThat(fileOf(tenant, quote).integrity()).isEqualTo(new EvidenceIntegrity(false, 2, "HASH_MISMATCH"));
    }

    @Test
    void un_cachet_remplace_rompt_l_integrite() {
        recordAs(tenant, step(quote, "CODE_SENT", 1));

        OwnerDatabase.execute("update evidence.step set seal = '" + Base64.getEncoder().encodeToString(new byte[64])
                + "' where tenant_id = '" + tenant + "' and subject_id = '" + quote + "'");

        assertThat(fileOf(tenant, quote).integrity()).isEqualTo(new EvidenceIntegrity(false, 1, "SEAL_INVALID"));
    }

    @Test
    void une_etape_supprimee_rompt_l_integrite() {
        recordAs(tenant, step(quote, "DOCUMENTS_PRESENTED", 1));
        recordAs(tenant, step(quote, "CODE_SENT", 2));
        recordAs(tenant, step(quote, "CONSENT_GIVEN", 3));

        OwnerDatabase.execute("delete from evidence.step where tenant_id = '" + tenant + "' and subject_id = '" + quote
                + "' and sequence = 2");

        assertThat(fileOf(tenant, quote).integrity()).isEqualTo(new EvidenceIntegrity(false, 3, "SEQUENCE_GAP"));
    }

    @Test
    void chaque_objet_a_son_dossier() {
        UUID other = UUID.randomUUID();
        recordAs(tenant, step(quote, "DOCUMENTS_PRESENTED", 1));
        EvidenceStep otherFirst = recordAs(tenant, step(other, "DOCUMENTS_PRESENTED", 1));

        assertThat(otherFirst.sequence()).isEqualTo(1);
        assertThat(fileOf(tenant, other).steps()).hasSize(1);
        assertThat(fileOf(tenant, quote).steps()).hasSize(1);
    }

    @Test
    void un_autre_locataire_ne_voit_pas_le_dossier() {
        recordAs(tenant, step(quote, "CODE_SENT", 1));

        assertThat(fileOf(newTenant(), quote).steps()).isEmpty();
    }

    @Test
    void le_role_applicatif_ne_peut_ni_modifier_ni_supprimer() {
        recordAs(tenant, step(quote, "CODE_SENT", 1));

        TenantContext.callAs(tenant, () -> {
            assertThatThrownBy(() -> jdbc.sql("update evidence.step set step = 'FALSIFIEE'").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql("delete from evidence.step").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            return null;
        });
    }

    @Test
    void hors_transaction_l_enregistrement_est_refuse() {
        assertThatThrownBy(() -> TenantContext.callAs(tenant, () -> files.record(step(quote, "CODE_SENT", 1))))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    String previousHashOf(int sequence) {
        return TenantContext.callAs(tenant, () -> jdbc.sql(
                        "select previous_hash from evidence.step where subject_id = :subject and sequence = :sequence")
                .param("subject", quote)
                .param("sequence", sequence)
                .query(String.class)
                .single());
    }
}
