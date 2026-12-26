package com.skyrocket.core.docai.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.checks.CheckCode;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class DecisionPolicyReaderTest {

    static DecisionPolicy testPolicy() {
        try (InputStream in = DecisionPolicyReaderTest.class.getResourceAsStream("/docai-policies-test/auto-test.json")) {
            return DecisionPolicyReader.read(in);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void lit_la_politique_de_test() {
        DecisionPolicy policy = testPolicy();

        assertThat(policy.code()).isEqualTo("AUTO-TEST");
        assertThat(policy.version()).isEqualTo("2026.1");
        assertThat(policy.products()).containsExactly("AUTO-PART-GN");
        assertThat(policy.plateQuestion()).isEqualTo("immatriculation");
        assertThat(policy.fiscalPowerVariable()).isEqualTo("puissanceFiscale");
        assertThat(policy.documents()).extracting(DocumentRule::type).containsExactly(DocumentType.IDENTITY,
                DocumentType.DRIVING_LICENCE, DocumentType.VEHICLE_REGISTRATION);
        assertThat(policy.documents()).allMatch(DocumentRule::required);
        assertThat(policy.rule(DocumentType.IDENTITY).orElseThrow().checks()).containsEntry(CheckCode.NAME,
                Severity.BLOCKING);
        assertThat(policy.rule(DocumentType.VEHICLE_REGISTRATION).orElseThrow().checks())
                .containsEntry(CheckCode.OWNER, Severity.REVIEW);
        assertThat(policy.rule(DocumentType.DRIVING_LICENCE).orElseThrow().licenceCategory()).isEqualTo("B");
        assertThat(policy.rule(DocumentType.VEHICLE_PHOTO)).isEmpty();
    }

    @Test
    void la_politique_de_dev_couvre_auto_particulier_guinee() throws Exception {
        DecisionPolicy policy;
        try (InputStream in = getClass().getResourceAsStream("/docai-policies-dev/auto-part-gn.json")) {
            policy = DecisionPolicyReader.read(in);
        }

        assertThat(policy.code()).isEqualTo("AUTO-GN");
        assertThat(policy.version()).isEqualTo("2026.2");
        assertThat(policy.products()).containsExactly("AUTO-PART-GN");
        assertThat(policy.reviewDelay()).isEqualTo(java.time.Duration.ofHours(72));
        assertThat(policy.auditRate()).isEqualTo(1.0);
        assertThat(policy.documents()).extracting(DocumentRule::type).containsExactly(DocumentType.IDENTITY,
                DocumentType.DRIVING_LICENCE, DocumentType.VEHICLE_REGISTRATION);
        assertThat(policy.documents()).allMatch(DocumentRule::required);
        assertThat(policy.rule(DocumentType.DRIVING_LICENCE).orElseThrow().licenceCategory()).isEqualTo("B");
        assertThat(policy.rule(DocumentType.VEHICLE_REGISTRATION).orElseThrow().checks())
                .containsEntry(CheckCode.OWNER, Severity.REVIEW).containsEntry(CheckCode.PLATE, Severity.BLOCKING);
        assertThat(policy.rule(DocumentType.IDENTITY).orElseThrow().checks())
                .containsEntry(CheckCode.NOT_EXPIRED, Severity.BLOCKING);
    }

    @Test
    void lit_le_delai_de_revue_et_le_taux_d_audit() {
        DecisionPolicy explicit = read(policy("\"checks\": {}").replace("\"products\"",
                "\"reviewDelay\": \"PT48H\", \"auditRate\": 0.05, \"products\""));
        DecisionPolicy defaults = read(policy("\"checks\": {}"));

        assertThat(explicit.reviewDelay()).isEqualTo(Duration.ofHours(48));
        assertThat(explicit.auditRate()).isEqualTo(0.05);
        assertThat(defaults.reviewDelay()).isEqualTo(Duration.ofHours(72));
        assertThat(defaults.auditRate()).isZero();
        assertThat(testPolicy().reviewDelay()).isEqualTo(Duration.ofHours(48));
    }

    @Test
    void refuse_un_delai_hors_bornes() {
        for (String delay : new String[] {"PT30M", "P31D", "demain"}) {
            assertThatThrownBy(() -> read(policy("\"checks\": {}").replace("\"products\"",
                    "\"reviewDelay\": \"" + delay + "\", \"products\"")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reviewDelay");
        }
        assertThatThrownBy(() -> read(policy("\"checks\": {}").replace("\"products\"",
                "\"auditRate\": 1.5, \"products\"")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("auditRate");
    }

    @Test
    void refuse_un_controle_inconnu() {
        assertThatThrownBy(() -> read(policy("\"checks\": {\"COLOUR\": \"BLOCKING\"}")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("contrôle inconnu");
    }

    @Test
    void refuse_une_confiance_hors_bornes() {
        assertThatThrownBy(() -> read(policy("\"minConfidence\": 1.5, \"checks\": {}")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("minConfidence");
    }

    @Test
    void refuse_un_type_de_piece_inconnu() {
        assertThatThrownBy(() -> read(policy("\"checks\": {}").replace("IDENTITY", "PASSPORT_PHOTO")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PASSPORT_PHOTO");
    }

    @Test
    void la_categorie_de_permis_accompagne_son_controle() {
        assertThatThrownBy(() -> read(policy("\"checks\": {\"LICENCE_CATEGORY\": \"BLOCKING\"}")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("licenceCategory");
    }

    private static String policy(String rule) {
        return """
                {"code": "P", "version": "1", "products": ["X"], "documents": [
                  {"type": "IDENTITY", "required": true, %s}
                ]}""".formatted(rule);
    }

    private static DecisionPolicy read(String json) {
        return DecisionPolicyReader.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}
