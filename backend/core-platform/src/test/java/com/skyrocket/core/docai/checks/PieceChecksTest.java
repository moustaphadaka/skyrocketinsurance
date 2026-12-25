package com.skyrocket.core.docai.checks;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.policy.DecisionPolicy;
import com.skyrocket.core.docai.policy.DocumentRule;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PieceChecksTest {

    static final DossierContext DOSSIER = new DossierContext("Mamadou DIALLO", LocalDate.of(2026, 12, 25), "RC-4521-AB",
            9);
    static final DecisionPolicy POLICY = policy();

    private final PieceChecks checks = new PieceChecks(new NameMatcher(NameVariants.defaults()));

    static DecisionPolicy policy() {
        try (InputStream in = PieceChecksTest.class.getResourceAsStream("/docai-policies-test/auto-test.json")) {
            return com.skyrocket.core.docai.policy.DecisionPolicyReader.read(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static DocumentRule rule(DocumentType type) {
        return POLICY.rule(type).orElseThrow();
    }

    static Map<String, ExtractedField> identityFields() {
        Map<String, ExtractedField> fields = new LinkedHashMap<>();
        fields.put("documentKind", new ExtractedField("NATIONAL_ID", 0.99));
        fields.put("surname", new ExtractedField("DIALLO", 0.97));
        fields.put("givenNames", new ExtractedField("MAMADOU", 0.97));
        fields.put("birthDate", new ExtractedField("1985-03-12", 0.95));
        fields.put("documentNumber", new ExtractedField("GN1234567", 0.96));
        fields.put("expiryDate", new ExtractedField("2031-06-30", 0.95));
        return fields;
    }

    static Map<String, ExtractedField> licenceFields(String categories) {
        Map<String, ExtractedField> fields = new LinkedHashMap<>();
        fields.put("surname", new ExtractedField("DIALLO", 0.97));
        fields.put("givenNames", new ExtractedField("MAMADOU", 0.97));
        fields.put("licenceNumber", new ExtractedField("PC-778812", 0.93));
        fields.put("categories", new ExtractedField(categories, 0.92));
        fields.put("expiryDate", new ExtractedField("2032-01-31", 0.9));
        return fields;
    }

    static Map<String, ExtractedField> registrationFields(String plate, String fiscalPower, String owner) {
        Map<String, ExtractedField> fields = new LinkedHashMap<>();
        fields.put("plate", new ExtractedField(plate, 0.98));
        fields.put("vin", new ExtractedField("VF1RFB00X56789012", 0.95));
        fields.put("fiscalPower", new ExtractedField(fiscalPower, 0.94));
        fields.put("ownerName", new ExtractedField(owner, 0.93));
        return fields;
    }

    static Extraction extraction(DocumentType type, Map<String, ExtractedField> fields, List<String> mrz) {
        return new Extraction(true, type, fields, mrz, "specimen", "specimen-1", "specimen-1", 0, 0);
    }

    private List<CheckResult> run(DocumentType type, Map<String, ExtractedField> fields) {
        return checks.run(rule(type), extraction(type, fields, List.of()), DOSSIER);
    }

    private static CheckResult result(List<CheckResult> results, CheckCode code) {
        return results.stream().filter(r -> r.code() == code).findFirst()
                .orElseThrow(() -> new AssertionError("contrôle absent : " + code + " dans " + results));
    }

    @Test
    void une_piece_d_identite_conforme_passe_tous_les_controles() {
        List<CheckResult> results = run(DocumentType.IDENTITY, identityFields());

        assertThat(results).extracting(CheckResult::code).containsExactly(CheckCode.READABLE, CheckCode.DOCUMENT_TYPE,
                CheckCode.REQUIRED_FIELDS, CheckCode.CONFIDENCE, CheckCode.NOT_EXPIRED, CheckCode.ADULT, CheckCode.MRZ,
                CheckCode.NAME);
        assertThat(results).allMatch(r -> r.outcome() == CheckResult.Outcome.PASSED && r.message() == null);
    }

    @Test
    void une_piece_expiree_echoue_avec_sa_date() {
        Map<String, ExtractedField> fields = identityFields();
        fields.put("expiryDate", new ExtractedField("2026-03-12", 0.95));

        CheckResult expired = result(run(DocumentType.IDENTITY, fields), CheckCode.NOT_EXPIRED);

        assertThat(expired.outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(expired.message().fr()).contains("a expiré le 12/03/2026");
        assertThat(expired.message().en()).contains("expired on 2026-03-12");
    }

    @Test
    void un_mineur_echoue() {
        Map<String, ExtractedField> fields = identityFields();
        fields.put("birthDate", new ExtractedField("2010-01-01", 0.95));

        assertThat(result(run(DocumentType.IDENTITY, fields), CheckCode.ADULT).outcome())
                .isEqualTo(CheckResult.Outcome.FAILED);
    }

    @Test
    void une_mrz_alteree_echoue() {
        List<String> altered = List.of("P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<",
                "L898902C36UTO7408123F1204159ZE184226B<<<<<10");

        List<CheckResult> results = checks.run(rule(DocumentType.IDENTITY),
                extraction(DocumentType.IDENTITY, identityFields(), altered), DOSSIER);

        assertThat(result(results, CheckCode.MRZ).outcome()).isEqualTo(CheckResult.Outcome.FAILED);
    }

    @Test
    void un_nom_discordant_echoue_meme_lu_avec_certitude() {
        Map<String, ExtractedField> fields = identityFields();
        fields.put("surname", new ExtractedField("BARRY", 1.0));
        fields.put("givenNames", new ExtractedField("IBRAHIMA", 1.0));

        CheckResult name = result(run(DocumentType.IDENTITY, fields), CheckCode.NAME);

        assertThat(name.outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(name.message().fr()).contains("BARRY IBRAHIMA").contains("Mamadou DIALLO");
    }

    @Test
    void un_nom_proche_est_incertain() {
        Map<String, ExtractedField> fields = identityFields();
        fields.put("givenNames", new ExtractedField("MARIAM", 0.97));

        assertThat(result(run(DocumentType.IDENTITY, fields), CheckCode.NAME).outcome())
                .isEqualTo(CheckResult.Outcome.UNCERTAIN);
    }

    @Test
    void un_champ_peu_sur_rend_la_lecture_incertaine() {
        Map<String, ExtractedField> fields = identityFields();
        fields.put("documentNumber", new ExtractedField("GN1234567", 0.5));

        CheckResult confidence = result(run(DocumentType.IDENTITY, fields), CheckCode.CONFIDENCE);

        assertThat(confidence.outcome()).isEqualTo(CheckResult.Outcome.UNCERTAIN);
        assertThat(confidence.message().fr()).contains("numéro de la pièce");
    }

    @Test
    void un_champ_obligatoire_absent_echoue() {
        Map<String, ExtractedField> fields = identityFields();
        fields.put("documentNumber", new ExtractedField(null, 0.0));

        CheckResult required = result(run(DocumentType.IDENTITY, fields), CheckCode.REQUIRED_FIELDS);

        assertThat(required.outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(required.message().fr()).contains("numéro de la pièce");
    }

    @Test
    void un_permis_sans_la_categorie_b_echoue() {
        assertThat(result(run(DocumentType.DRIVING_LICENCE, licenceFields("A")), CheckCode.LICENCE_CATEGORY)
                .outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(result(run(DocumentType.DRIVING_LICENCE, licenceFields("A1, b")), CheckCode.LICENCE_CATEGORY)
                .outcome()).isEqualTo(CheckResult.Outcome.PASSED);
    }

    @Test
    void une_plaque_differente_echoue() {
        CheckResult plate = result(run(DocumentType.VEHICLE_REGISTRATION,
                registrationFields("RC-9999-ZZ", "9", "DIALLO MAMADOU")), CheckCode.PLATE);

        assertThat(plate.outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(plate.message().fr()).contains("RC-9999-ZZ").contains("RC-4521-AB");
    }

    @Test
    void une_plaque_ecrite_autrement_concorde() {
        assertThat(result(run(DocumentType.VEHICLE_REGISTRATION,
                registrationFields("rc 4521 ab", "9", "DIALLO MAMADOU")), CheckCode.PLATE).outcome())
                .isEqualTo(CheckResult.Outcome.PASSED);
    }

    @Test
    void une_donnee_absente_de_la_piece_rend_le_controle_incertain() {
        Map<String, ExtractedField> fields = licenceFields("B");
        fields.remove("expiryDate");

        CheckResult expiry = result(run(DocumentType.DRIVING_LICENCE, fields), CheckCode.NOT_EXPIRED);

        assertThat(expiry.outcome()).isEqualTo(CheckResult.Outcome.UNCERTAIN);
        assertThat(expiry.message().fr()).contains("date d'expiration");
    }

    @Test
    void sans_plaque_declaree_la_plaque_n_est_pas_comparee() {
        List<CheckResult> results = checks.run(rule(DocumentType.VEHICLE_REGISTRATION),
                extraction(DocumentType.VEHICLE_REGISTRATION, registrationFields("RC-1-A", "9", "DIALLO MAMADOU"),
                        List.of()),
                new DossierContext("Mamadou DIALLO", LocalDate.of(2026, 12, 25), null, 9));

        assertThat(results).extracting(CheckResult::code).doesNotContain(CheckCode.PLATE);
    }

    @Test
    void une_puissance_superieure_a_la_declaration_echoue() {
        CheckResult power = result(run(DocumentType.VEHICLE_REGISTRATION,
                registrationFields("RC-4521-AB", "11 CV", "DIALLO MAMADOU")), CheckCode.FISCAL_POWER);

        assertThat(power.outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(power.message().fr()).contains("11 CV").contains("9 CV");
    }

    @Test
    void un_proprietaire_different_est_signale() {
        CheckResult owner = result(run(DocumentType.VEHICLE_REGISTRATION,
                registrationFields("RC-4521-AB", "9", "BAH Aïssatou")), CheckCode.OWNER);

        assertThat(owner.outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(owner.message().fr()).contains("BAH Aïssatou").contains("un agent vérifiera le lien");
    }

    @Test
    void un_document_d_un_autre_type_echoue_et_arrete_les_controles() {
        List<CheckResult> results = checks.run(rule(DocumentType.IDENTITY),
                extraction(DocumentType.DRIVING_LICENCE, licenceFields("B"), List.of()), DOSSIER);

        assertThat(results).extracting(CheckResult::code).containsExactly(CheckCode.READABLE, CheckCode.DOCUMENT_TYPE);
        assertThat(result(results, CheckCode.DOCUMENT_TYPE).outcome()).isEqualTo(CheckResult.Outcome.FAILED);
        assertThat(result(results, CheckCode.DOCUMENT_TYPE).message().fr())
                .isEqualTo("Ce document n'est pas : Pièce d'identité. Envoyez la bonne pièce.");
        assertThat(result(results, CheckCode.DOCUMENT_TYPE).message().en())
                .isEqualTo("This document is not: Identity document. Send the right document.");
    }

    @Test
    void une_piece_illisible_echoue_sans_autre_controle() {
        List<CheckResult> results = checks.run(rule(DocumentType.IDENTITY),
                Extraction.unreadable("specimen", "specimen-1", "specimen-1", 0, 0), DOSSIER);

        assertThat(results).extracting(CheckResult::code).containsExactly(CheckCode.READABLE);
        assertThat(results.getFirst().outcome()).isEqualTo(CheckResult.Outcome.FAILED);
    }

    @Test
    void la_qualite_d_image_est_controlee() {
        List<CheckResult> results = checks.quality(rule(DocumentType.IDENTITY), 640, 400, 12.0);

        assertThat(results).extracting(CheckResult::code).containsExactly(CheckCode.IMAGE_SIZE, CheckCode.SHARPNESS);
        assertThat(results).allMatch(r -> r.outcome() == CheckResult.Outcome.FAILED);
        assertThat(results.getFirst().message().fr()).contains("640×400 px");
        assertThat(checks.quality(rule(DocumentType.IDENTITY), 1200, 760, 140.0))
                .allMatch(r -> r.outcome() == CheckResult.Outcome.PASSED);
    }
}
