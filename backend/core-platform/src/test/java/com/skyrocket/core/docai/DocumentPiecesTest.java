package com.skyrocket.core.docai;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteInput;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Pièces du dossier de souscription (§7.2) : exigences de la politique, dépôt, remplacement, verrou. */
class DocumentPiecesTest extends IntegrationTest {

    private static final byte[] JPEG = "jpeg-bytes".getBytes(StandardCharsets.UTF_8);

    @Autowired
    DocumentPieces pieces;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    private BillingFixtures fixtures() {
        return BillingFixtures.withBank(quotes, box);
    }

    private Quote issued(BillingFixtures fixtures) {
        QuoteInput input = new QuoteInput(fixtures.party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION,
                "TIERS", List.of(), QuoteFixtures.tiersConakry(), LocalDate.now(ZoneOffset.UTC).plusDays(10));
        Quote created = fixtures.as(() -> quotes.create(AGENT, input));
        fixtures.as(() -> quotes.price(AGENT, created.id(), ANY));
        return fixtures.as(() -> quotes.issue(AGENT, created.id(), ANY));
    }

    private static BusinessException refusal(BillingFixtures fixtures, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> fixtures.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static int queued(java.util.UUID pieceId) {
        return OwnerDatabase.queryForInt("select count(*) from docai.piece_queue where piece_id = '" + pieceId + "'");
    }

    @Test
    void le_devis_liste_les_pieces_requises_par_sa_politique() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);

        QuoteDocuments documents = fixtures.as(() -> pieces.forQuote(AGENT, quote.id()));

        assertThat(documents.policyCode()).isEqualTo("AUTO-TEST");
        assertThat(documents.policyVersion()).isEqualTo("2026.1");
        assertThat(documents.complete()).isFalse();
        assertThat(documents.requirements()).extracting(QuoteDocuments.Requirement::type).containsExactly(
                DocumentType.IDENTITY, DocumentType.DRIVING_LICENCE, DocumentType.VEHICLE_REGISTRATION);
        assertThat(documents.requirements()).allMatch(r -> r.required() && r.piece() == null);
    }

    @Test
    void le_depot_stocke_la_piece_en_attente_et_la_met_en_file() throws Exception {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);

        Piece piece = fixtures.as(() -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY, "Ma CNI.jpg",
                "image/jpeg", JPEG));

        assertThat(piece.status()).isEqualTo(PieceStatus.PENDING);
        assertThat(piece.quoteNumber()).isEqualTo(quote.number());
        assertThat(piece.type()).isEqualTo(DocumentType.IDENTITY);
        assertThat(piece.fileName()).isEqualTo("Ma CNI.jpg");
        assertThat(piece.size()).isEqualTo(JPEG.length);
        assertThat(piece.sha256()).isEqualTo(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JPEG)));
        assertThat(piece.policyCode()).isEqualTo("AUTO-TEST");
        assertThat(piece.uploadedBy()).isEqualTo("agent");
        assertThat(queued(piece.id())).isEqualTo(1);
        assertThat(fixtures.as(() -> pieces.find(AGENT, quote.id(), piece.id())).id()).isEqualTo(piece.id());
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("document.uploaded:" + quote.reference());
    }

    @Test
    void un_nouveau_depot_remplace_le_precedent() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);
        Piece first = fixtures.as(() -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY, "cni.jpg",
                "image/jpeg", JPEG));

        Piece second = fixtures.as(() -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY, "cni-2.png",
                "image/png", JPEG));

        assertThat(fixtures.as(() -> pieces.find(AGENT, quote.id(), first.id())).status())
                .isEqualTo(PieceStatus.SUPERSEDED);
        QuoteDocuments documents = fixtures.as(() -> pieces.forQuote(AGENT, quote.id()));
        assertThat(documents.requirements().getFirst().piece().id()).isEqualTo(second.id());
    }

    @Test
    void les_pieces_suivent_le_dossier_apres_revision() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);
        Piece piece = fixtures.as(() -> pieces.upload(AGENT, quote.id(), DocumentType.DRIVING_LICENCE, "permis.pdf",
                "application/pdf", JPEG));

        Quote revised = fixtures.as(() -> quotes.revise(AGENT, quote.id(), ANY));

        QuoteDocuments documents = fixtures.as(() -> pieces.forQuote(AGENT, revised.id()));
        assertThat(documents.requirements().get(1).piece().id()).isEqualTo(piece.id());
        assertThat(fixtures.as(() -> pieces.find(AGENT, revised.id(), piece.id())).id()).isEqualTo(piece.id());
    }

    @Test
    void refuse_un_format_non_pris_en_charge() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);

        BusinessException refused = refusal(fixtures, () -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY,
                "cni.heic", "image/heic", JPEG));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).singleElement().satisfies(v -> {
            assertThat(v.pointer()).isEqualTo("/file");
            assertThat(v.message().fr()).isEqualTo(
                    "Format non pris en charge : envoyez une photo JPEG ou PNG, ou un PDF.");
        });
    }

    @Test
    void refuse_un_fichier_trop_gros_ou_vide() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);
        byte[] big = new byte[10 * 1024 * 1024 + 1];

        BusinessException tooBig = refusal(fixtures, () -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY,
                "cni.jpg", "image/jpeg", big));
        BusinessException empty = refusal(fixtures, () -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY,
                "cni.jpg", "image/jpeg", new byte[0]));

        assertThat(tooBig.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(tooBig.violations()).singleElement().satisfies(v -> {
            assertThat(v.pointer()).isEqualTo("/file");
            assertThat(v.message().fr()).contains("10 Mo");
        });
        assertThat(empty.violations()).singleElement().satisfies(v -> assertThat(v.pointer()).isEqualTo("/file"));
    }

    @Test
    void refuse_un_type_hors_politique() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);

        BusinessException refused = refusal(fixtures, () -> pieces.upload(AGENT, quote.id(),
                DocumentType.VEHICLE_PHOTO, "photo.jpg", "image/jpeg", JPEG));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).singleElement().satisfies(v -> assertThat(v.pointer()).isEqualTo("/type"));
    }

    @Test
    void refuse_le_depot_sur_un_devis_converti() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);
        OwnerDatabase.execute("update quote.quote set status = 'BOUND', binding = jsonb_build_object('policyId', '"
                + java.util.UUID.randomUUID() + "', 'policyNumber', 'POL-2026-000001', 'boundAt',"
                + " '2026-12-25T10:00:00Z', 'boundBy', 'agent') where id = '" + quote.id() + "'");

        BusinessException refused = refusal(fixtures, () -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY,
                "cni.jpg", "image/jpeg", JPEG));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void un_produit_sans_politique_n_exige_rien() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);
        OwnerDatabase.execute("update quote.quote set product_code = 'AUTO-SANS-PIECES' where id = '" + quote.id()
                + "'");

        QuoteDocuments documents = fixtures.as(() -> pieces.forQuote(AGENT, quote.id()));
        Quote moved = fixtures.as(() -> quotes.find(AGENT, quote.id()));

        assertThat(documents.complete()).isTrue();
        assertThat(documents.policyCode()).isNull();
        assertThat(documents.requirements()).isEmpty();
        fixtures.as(() -> {
            pieces.requireComplete(moved);
            return null;
        });
        BusinessException refused = refusal(fixtures, () -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY,
                "cni.jpg", "image/jpeg", JPEG));
        assertThat(refused.violations()).singleElement().satisfies(v -> assertThat(v.pointer()).isEqualTo("/type"));
    }

    @Test
    void le_verrou_liste_les_pieces_manquantes_ou_non_validees() {
        BillingFixtures fixtures = fixtures();
        Quote quote = issued(fixtures);
        fixtures.as(() -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY, "cni.jpg", "image/jpeg", JPEG));

        BusinessException refused = refusal(fixtures, () -> {
            pieces.requireComplete(quote);
            return null;
        });

        assertThat(refused.code()).isEqualTo(ErrorCode.DOCUMENTS_INCOMPLETE);
        assertThat(refused.detail().fr()).isEqualTo("Pièces à valider avant l'émission du devis " + quote.reference()
                + " : Pièce d'identité, Permis de conduire, Carte grise.");
        assertThat(refused.detail().en()).isEqualTo("Documents to validate before issuing quote " + quote.reference()
                + ": Identity document, Driving licence, Vehicle registration certificate.");

        DocaiFixtures.validateAll(fixtures.tenant, quote);
        fixtures.as(() -> {
            pieces.requireComplete(quote);
            return null;
        });
    }
}
