package com.skyrocket.core.document;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.document.DocumentBlock.Fact;
import com.skyrocket.core.document.DocumentBlock.Facts;
import com.skyrocket.core.document.DocumentBlock.Heading;
import com.skyrocket.core.document.DocumentBlock.Paragraph;
import com.skyrocket.core.document.DocumentBlock.Table;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Documents générés (§5.5, module document) : rendu PDF d'un contenu structuré, stockage avec empreinte. */
class DocumentsTest extends IntegrationTest {

    static final Instant AT = Instant.parse("2026-12-24T10:00:00Z");
    static final String FILE = "POL-2026-000001-conditions-particulieres.pdf";

    @Autowired
    Documents documents;

    static DocumentContent content(String name, List<DocumentBlock> extra) {
        List<DocumentBlock> blocks = new java.util.ArrayList<>(List.of(
                new Heading("Souscripteur"),
                new Facts(List.of(new Fact("Nom", name), new Fact("Téléphone", "+224 622 12 34 56"))),
                new Paragraph("Le présent contrat est régi par le Code des assurances et les conditions générales."),
                new Table(List.of("Garantie", "Prime"), List.of(List.of("Responsabilité civile", "135 000 GNF")))));
        blocks.addAll(extra);
        return new DocumentContent("fr", "SkyRocket Guinée", "Conditions particulières", "POL-2026-000001", blocks);
    }

    private StoredDocument generate(UUID tenant, UUID subject, DocumentContent content) {
        return callAs(tenant, () -> documents.generate("POLICY", subject, "POLICY_SCHEDULE", FILE, content, AT,
                "agent"));
    }

    private byte[] bytes(UUID tenant, UUID id) {
        return callAs(tenant, () -> documents.content(id)).orElseThrow();
    }

    static String text(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document).replace('\u00A0', ' ');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static int pages(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void le_pdf_contient_le_titre_les_faits_et_le_tableau() {
        UUID tenant = PublishedProducts.newTenant();
        UUID subject = UUID.randomUUID();

        StoredDocument stored = generate(tenant, subject, content("Aïssatou Bah", List.of()));

        assertThat(stored.subjectType()).isEqualTo("POLICY");
        assertThat(stored.subjectId()).isEqualTo(subject);
        assertThat(stored.kind()).isEqualTo("POLICY_SCHEDULE");
        assertThat(stored.fileName()).isEqualTo(FILE);
        assertThat(stored.mediaType()).isEqualTo("application/pdf");
        assertThat(stored.createdAt()).isEqualTo(AT);
        assertThat(stored.createdBy()).isEqualTo("agent");
        byte[] pdf = bytes(tenant, stored.id());
        assertThat(stored.size()).isEqualTo(pdf.length);
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(text(pdf)).contains("SkyRocket Guinée", "POL-2026-000001", "Conditions particulières",
                "Souscripteur", "Nom", "Aïssatou Bah", "Téléphone", "+224 622 12 34 56",
                "régi par le Code des assurances", "Garantie", "Prime", "Responsabilité civile", "135 000 GNF",
                "Page 1 / 1");
    }

    @Test
    void l_empreinte_est_celle_des_octets_stockes() {
        UUID tenant = PublishedProducts.newTenant();
        UUID subject = UUID.randomUUID();

        StoredDocument stored = generate(tenant, subject, content("Aïssatou Bah", List.of()));

        assertThat(stored.sha256()).matches("[0-9a-f]{64}").isEqualTo(sha256(bytes(tenant, stored.id())));
        assertThat(callAs(tenant, () -> documents.list("POLICY", subject))).containsExactly(stored);
        assertThat(callAs(tenant, () -> documents.list("POLICY", UUID.randomUUID()))).isEmpty();
    }

    @Test
    void un_caractere_hors_police_ne_fait_pas_echouer_le_rendu() {
        UUID tenant = PublishedProducts.newTenant();

        StoredDocument stored = generate(tenant, UUID.randomUUID(), content("\u014Aanda \uD83D\uDE00 Bah",
                List.of(new Paragraph("Total : 1\u202F000 GNF, « payé » l’an dernier."))));

        assertThat(text(bytes(tenant, stored.id())))
                .contains("?anda ? Bah", "Total : 1 000 GNF, « payé » l’an dernier.");
    }

    @Test
    void un_document_d_un_autre_locataire_est_introuvable() {
        UUID tenant = PublishedProducts.newTenant();
        UUID other = PublishedProducts.newTenant();
        UUID subject = UUID.randomUUID();
        StoredDocument stored = generate(tenant, subject, content("Aïssatou Bah", List.of()));

        assertThat(callAs(other, () -> documents.content(stored.id()))).isEmpty();
        assertThat(callAs(other, () -> documents.list("POLICY", subject))).isEmpty();
    }

    @Test
    void le_qr_code_se_relit_et_renvoie_l_adresse() throws Exception {
        UUID tenant = PublishedProducts.newTenant();
        String url = "https://verif.test/verify/attestations/0193f6d0-0000-7000-8000-0000000000a1?s=Zm9vYmFyYmF6cXV4MTIz";

        StoredDocument stored = generate(tenant, UUID.randomUUID(), content("Aïssatou Bah",
                List.of(new DocumentBlock.QrCode(url, "Vérifier l’attestation en ligne"))));

        byte[] pdf = bytes(tenant, stored.id());
        assertThat(text(pdf)).contains("Vérifier l’attestation en ligne");
        java.awt.image.BufferedImage page;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            page = new org.apache.pdfbox.rendering.PDFRenderer(document).renderImageWithDPI(0, 150);
        }
        com.google.zxing.BinaryBitmap bitmap = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                new com.google.zxing.client.j2se.BufferedImageLuminanceSource(page)));
        com.google.zxing.Result decoded = new com.google.zxing.qrcode.QRCodeReader().decode(bitmap,
                java.util.Map.of(com.google.zxing.DecodeHintType.TRY_HARDER, Boolean.TRUE));
        assertThat(decoded.getText()).isEqualTo(url);
    }

    @Test
    void un_long_tableau_continue_sur_une_nouvelle_page() {
        UUID tenant = PublishedProducts.newTenant();
        List<List<String>> rows = IntStream.rangeClosed(1, 120)
                .mapToObj(n -> List.of("Ligne " + n, "Une description assez longue pour passer à la ligne dans sa"
                        + " cellule du tableau, numéro " + n, n + " 000 GNF"))
                .toList();

        StoredDocument stored = generate(tenant, UUID.randomUUID(), content("Aïssatou Bah",
                List.of(new Table(List.of("Ligne", "Description", "Montant"), rows))));

        byte[] pdf = bytes(tenant, stored.id());
        int pages = pages(pdf);
        assertThat(pages).isGreaterThan(2);
        assertThat(text(pdf)).containsPattern("Ligne 1\\s")
                .contains("Ligne 120", "numéro 120", "120 000 GNF", "Page 2 / " + pages, "Page " + pages + " / " + pages);
    }
}
