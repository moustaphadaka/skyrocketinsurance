package com.skyrocket.core.attestation;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** Attestation d'assurance (§5.9) : numérotée, signée, vérifiable sans jeton, révocable par l'administrateur. */
class AttestationsTest extends IntegrationTest {

    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    static final Actor ADMIN = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN"));
    static final Instant START = Instant.parse("2027-01-15T09:30:00Z");
    static final LocalDate END = LocalDate.parse("2028-01-14");

    @Autowired
    Attestations attestations;

    @Autowired
    VerificationSignature signatures;

    @Autowired
    Documents documents;

    @Autowired
    AuditTrail audit;

    @Autowired
    TransactionTemplate transactions;

    static AttestationRequest request(UUID policyId, String plate) {
        return new AttestationRequest(policyId, "POL-2027-000001", "Mamadou DIALLO", plate, "Auto Particulier Guinée",
                START, END, "SkyRocket Guinée", "fr", Instant.now());
    }

    private Attestations.Issued issue(UUID tenant, String plate) {
        return callAs(tenant, () -> transactions.execute(status ->
                attestations.issue(AGENT, request(UUID.randomUUID(), plate))));
    }

    private static <T> BusinessException refusal(UUID tenant, Supplier<T> action) {
        Throwable thrown = catchThrowable(() -> callAs(tenant, action::get));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    static String signatureOf(String url) {
        return url.substring(url.indexOf("?s=") + 3);
    }

    static int year() {
        return LocalDate.now(ZoneOffset.UTC).getYear();
    }

    static Attestation attestation(Instant revokedAt) {
        return new Attestation(UUID.randomUUID(), "ATT-2027-000001", UUID.randomUUID(), "POL-2027-000001",
                "Mamadou DIALLO", "RC-4521-AB", "Auto Particulier Guinée", START, END, "SkyRocket Guinée", START,
                "agent", revokedAt, revokedAt == null ? null : "adm", revokedAt == null ? null : "Erreur", 0);
    }

    @Test
    void l_attestation_est_numerotee_et_porte_son_document() {
        UUID tenant = PublishedProducts.newTenant();

        Attestations.Issued first = issue(tenant, "RC-4521-AB");
        Attestations.Issued second = issue(tenant, null);

        assertThat(first.attestation().number()).isEqualTo("ATT-%d-000001".formatted(year()));
        assertThat(second.attestation().number()).isEqualTo("ATT-%d-000002".formatted(year()));
        assertThat(first.attestation().plate()).isEqualTo("RC-4521-AB");
        assertThat(second.attestation().plate()).isNull();
        assertThat(first.attestation().issuedBy()).isEqualTo("agent");
        assertThat(first.attestation().version()).isZero();
        assertThat(first.document().kind()).isEqualTo("ATTESTATION");
        assertThat(first.document().subjectType()).isEqualTo("POLICY");
        assertThat(first.document().subjectId()).isEqualTo(first.attestation().policyId());
        assertThat(first.document().fileName())
                .isEqualTo("ATT-%d-000001-attestation-assurance.pdf".formatted(year()));
        List<AuditEntry> history = callAs(tenant, () -> transactions.execute(status -> audit.entriesFor("ATTESTATION",
                first.attestation().id(), CursorPage.Request.of(null, 200, 200, 200))));
        assertThat(history).extracting(AuditEntry::action).containsExactly("attestation.issued");
        assertThat(callAs(tenant, () -> attestations.forPolicy(BROKER, first.attestation().policyId())))
                .contains(first.attestation());
        assertThat(callAs(tenant, () -> attestations.forPolicy(AGENT, UUID.randomUUID()))).isEmpty();
    }

    @Test
    void l_etat_suit_la_periode() {
        Attestation attestation = attestation(null);

        assertThat(attestation.status(Instant.parse("2027-01-15T09:29:59Z"))).isEqualTo(AttestationStatus.NOT_YET_VALID);
        assertThat(attestation.status(START)).isEqualTo(AttestationStatus.VALID);
        assertThat(attestation.status(Instant.parse("2028-01-14T23:59:59Z"))).isEqualTo(AttestationStatus.VALID);
        assertThat(attestation.status(Instant.parse("2028-01-15T00:00:00Z"))).isEqualTo(AttestationStatus.EXPIRED);
        assertThat(attestation(Instant.parse("2027-03-01T10:00:00Z")).status(Instant.parse("2027-06-01T10:00:00Z")))
                .isEqualTo(AttestationStatus.REVOKED);
    }

    @Test
    void la_verification_exige_la_bonne_signature() {
        UUID tenant = PublishedProducts.newTenant();
        Attestation first = issue(tenant, "RC-4521-AB").attestation();
        Attestation second = issue(tenant, "RC-9999-ZZ").attestation();
        String signature = signatureOf(attestations.verificationUrl(first));
        String other = signatureOf(attestations.verificationUrl(second));
        char last = signature.charAt(signature.length() - 1);
        String modified = signature.substring(0, signature.length() - 1) + (last == 'A' ? 'B' : 'A');
        UUID unknown = UUID.randomUUID();

        assertThat(signature).matches("[A-Za-z0-9_-]{22}");
        assertThat(attestations.verificationUrl(first))
                .isEqualTo("http://localhost:8080/verify/attestations/" + first.id() + "?s=" + signature);
        assertThat(attestations.verify(first.id(), signature)).hasValueSatisfying(found -> {
            assertThat(found.number()).isEqualTo(first.number());
            assertThat(found.plate()).isEqualTo("RC-4521-AB");
            assertThat(found.insurer()).isEqualTo("SkyRocket Guinée");
            assertThat(found.startsAt()).isEqualTo(START);
            assertThat(found.endsOn()).isEqualTo(END);
            assertThat(found.revokedAt()).isNull();
            assertThat(found.toString()).doesNotContain("DIALLO", "POL-");
        });
        assertThat(attestations.verify(first.id(), other)).isEmpty();
        assertThat(attestations.verify(first.id(), signature.substring(0, 21))).isEmpty();
        assertThat(attestations.verify(first.id(), modified)).isEmpty();
        assertThat(attestations.verify(first.id(), null)).isEmpty();
        assertThat(attestations.verify(first.id(), "")).isEmpty();
        assertThat(attestations.verify(unknown, signatures.sign(unknown))).isEmpty();
    }

    @Test
    void la_verification_retrouve_le_locataire_sans_jeton() {
        UUID tenant = PublishedProducts.newTenant();
        Attestation attestation = issue(tenant, "RC-4521-AB").attestation();

        PublicAttestation found = attestations.verify(attestation.id(),
                signatureOf(attestations.verificationUrl(attestation))).orElseThrow();

        assertThat(found.status()).isIn(AttestationStatus.NOT_YET_VALID, AttestationStatus.VALID);
        assertThat(callAs(PublishedProducts.newTenant(), () -> attestations.forPolicy(AGENT, attestation.policyId())))
                .isEmpty();
    }

    @Test
    void seul_l_administrateur_revoque_avec_un_motif() {
        UUID tenant = PublishedProducts.newTenant();
        Attestation attestation = issue(tenant, "RC-4521-AB").attestation();
        String signature = signatureOf(attestations.verificationUrl(attestation));

        assertThat(refusal(tenant, () -> attestations.revoke(AGENT, attestation.id(), version -> { }, "Erreur"))
                .code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(tenant, () -> attestations.revoke(ADMIN, attestation.id(), version -> { }, "  "))
                .code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refusal(tenant, () -> attestations.revoke(ADMIN, UUID.randomUUID(), version -> { }, "Erreur"))
                .code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        Attestation revoked = callAs(tenant, () -> attestations.revoke(ADMIN, attestation.id(),
                version -> assertThat(version).isZero(), "Émise sur le mauvais véhicule"));

        assertThat(revoked.revokedBy()).isEqualTo("adm");
        assertThat(revoked.revocationReason()).isEqualTo("Émise sur le mauvais véhicule");
        assertThat(revoked.revokedAt()).isNotNull();
        assertThat(revoked.version()).isEqualTo(1);
        assertThat(revoked.status(Instant.now())).isEqualTo(AttestationStatus.REVOKED);
        assertThat(attestations.verify(attestation.id(), signature)).hasValueSatisfying(found -> {
            assertThat(found.status()).isEqualTo(AttestationStatus.REVOKED);
            assertThat(found.revokedAt()).isEqualTo(revoked.revokedAt());
        });
        assertThat(refusal(tenant, () -> attestations.revoke(ADMIN, attestation.id(), version -> { }, "Encore"))
                .code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        List<AuditEntry> history = callAs(tenant, () -> transactions.execute(status -> audit.entriesFor("ATTESTATION",
                attestation.id(), CursorPage.Request.of(null, 200, 200, 200))));
        assertThat(history).extracting(AuditEntry::action).containsExactly("attestation.issued", "attestation.revoked");
    }

    @Test
    void le_pdf_contient_le_qr_code_de_verification() throws Exception {
        UUID tenant = PublishedProducts.newTenant();
        Attestations.Issued issued = issue(tenant, "RC-4521-AB");
        Attestations.Issued withoutPlate = issue(tenant, null);

        byte[] pdf = callAs(tenant, () -> documents.content(issued.document().id())).orElseThrow();
        byte[] other = callAs(tenant, () -> documents.content(withoutPlate.document().id())).orElseThrow();

        assertThat(decode(pdf)).isEqualTo(attestations.verificationUrl(issued.attestation()));
        assertThat(text(pdf)).contains("Attestation d'assurance", issued.attestation().number(), "POL-2027-000001",
                "Mamadou DIALLO", "RC-4521-AB", "Auto Particulier Guinée", "15/01/2027", "14/01/2028",
                "SkyRocket Guinée");
        assertThat(text(other)).contains("Non renseignée");
    }

    static String text(byte[] pdf) throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document).replace('\u00A0', ' ').replace('\u2019', '\'');
        }
    }

    static String decode(byte[] pdf) throws Exception {
        BufferedImage page;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            page = new PDFRenderer(document).renderImageWithDPI(0, 150);
        }
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(page))),
                Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
    }
}
