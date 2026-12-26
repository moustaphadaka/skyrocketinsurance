package com.skyrocket.core.docai;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.docai.checks.CheckCode;
import com.skyrocket.core.docai.checks.Extraction;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteInput;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Worker de l'IA documentaire (§7.3 à §7.6) : qualité, consentement, lecture, contrôles, décision, revue. */
class DocaiWorkerTest extends IntegrationTest {

    @Autowired
    DocaiWorker worker;

    @Autowired
    DocumentPieces pieces;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @MockitoSpyBean
    DocumentUnderstandingPort port;

    private BillingFixtures fixtures;
    private Quote quote;

    @BeforeEach
    void dossier() {
        // La file est commune aux locataires : on la vide des pièces laissées par les autres classes de test.
        OwnerDatabase.execute("delete from docai.piece_queue");
        fixtures = BillingFixtures.withBank(quotes, box);
        QuoteInput input = new QuoteInput(fixtures.party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION,
                "TIERS", List.of(), QuoteFixtures.tiersConakry(), LocalDate.now(ZoneOffset.UTC).plusDays(10));
        Quote created = fixtures.as(() -> quotes.create(AGENT, input));
        fixtures.as(() -> quotes.price(AGENT, created.id(), ANY));
        quote = fixtures.as(() -> quotes.issue(AGENT, created.id(), ANY));
    }

    private void consent() {
        OwnerDatabase.execute("""
                insert into party.consent (tenant_id, party_id, purpose, granted, channel, recorded_by)
                values ('%s', '%s', 'AUTOMATED_DOCUMENT_PROCESSING', true, 'ASSISTED', 'agent')
                """.formatted(fixtures.tenant, fixtures.party));
    }

    private static String identity(String expiry) {
        return Specimens.json("IDENTITY", "documentKind", "NATIONAL_ID", "surname", "DIALLO", "givenNames", "MAMADOU",
                "birthDate", "1985-03-12", "documentNumber", "GN1234567", "expiryDate", expiry);
    }

    private Piece upload(DocumentType type, byte[] png) {
        return fixtures.as(() -> pieces.upload(AGENT, quote.id(), type, "piece.png", "image/png", png));
    }

    private Piece reload(Piece piece) {
        return fixtures.as(() -> pieces.find(AGENT, quote.id(), piece.id()));
    }

    private static int queued(UUID pieceId) {
        return OwnerDatabase.queryForInt("select count(*) from docai.piece_queue where piece_id = '" + pieceId + "'");
    }

    private List<String> reviewTasks() {
        return QuoteFixtures.tasks(fixtures.tenant).stream().filter(t -> t.startsWith("DOCUMENT_REVIEW")).toList();
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Test
    void une_piece_conforme_est_validee_avec_son_journal() {
        consent();
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));

        int processed = worker.runOnce(now());

        Piece decided = reload(piece);
        assertThat(processed).isEqualTo(1);
        assertThat(decided.status()).isEqualTo(PieceStatus.VALIDATED);
        assertThat(decided.decidedBy()).isEqualTo("docai");
        assertThat(decided.decidedAt()).isNotNull();
        assertThat(decided.policyVersion()).isEqualTo("2026.1");
        assertThat(decided.decision().model()).isEqualTo("specimen");
        assertThat(decided.decision().promptVersion()).isEqualTo("specimen-1");
        assertThat(decided.decision().instruction()).isNull();
        assertThat(decided.decision().fields().get("surname").value()).isEqualTo("DIALLO");
        assertThat(decided.decision().checks()).extracting(c -> c.code()).contains(CheckCode.IMAGE_SIZE,
                CheckCode.SHARPNESS, CheckCode.NAME, CheckCode.NOT_EXPIRED);
        assertThat(decided.decision().latencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(queued(piece.id())).isZero();
        assertThat(reviewTasks()).isEmpty();
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("document.validated:" + quote.reference());
    }

    @Test
    void une_piece_expiree_est_refusee_avec_sa_consigne() {
        consent();
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2026-03-12")));

        worker.runOnce(now());

        Piece decided = reload(piece);
        assertThat(decided.status()).isEqualTo(PieceStatus.REJECTED);
        assertThat(decided.decision().instruction().fr()).contains("a expiré le 12/03/2026");
        assertThat(reviewTasks()).isEmpty();
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("document.rejected:" + quote.reference());
    }

    @Test
    void une_image_floue_est_refusee_sans_appel_au_modele() {
        consent();
        Piece piece = upload(DocumentType.IDENTITY, Specimens.blurredPng(1200, 760, identity("2031-06-30")));

        worker.runOnce(now());

        Piece decided = reload(piece);
        assertThat(decided.status()).isEqualTo(PieceStatus.REJECTED);
        assertThat(decided.decision().instruction().fr()).startsWith("La photo est floue");
        assertThat(decided.decision().model()).isNull();
        verify(port, never()).read(any());
    }

    @Test
    void la_tache_de_revue_suit_le_delai_de_la_politique_et_mene_a_la_console() {
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));

        worker.runOnce(now());

        assertThat(reviewTasks()).singleElement().asString()
                .endsWith("/revue-pieces/devis/" + quote.id() + "/pieces/" + piece.id());
        assertThat(OwnerDatabase.queryForInt("select round(extract(epoch from due_at - created_at) / 3600)::int"
                + " from task.task where kind = 'DOCUMENT_REVIEW' and tenant_id = '" + fixtures.tenant + "'"))
                .isEqualTo(48);
    }

    @Test
    void sans_consentement_la_piece_est_a_verifier_sans_appel_au_modele() {
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));

        worker.runOnce(now());

        Piece decided = reload(piece);
        assertThat(decided.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decided.decision().checks()).extracting(c -> c.code()).contains(CheckCode.CONSENT);
        assertThat(decided.decision().instruction().fr()).contains("n'a pas consenti");
        verify(port, never()).read(any());
        assertThat(reviewTasks()).singleElement().satisfies(task -> assertThat(task)
                .startsWith("DOCUMENT_REVIEW OPEN - UNDERWRITER /revue-pieces/devis/"));
        assertThat(QuoteFixtures.auditActions(fixtures.tenant))
                .contains("document.review_required:" + quote.reference());
    }

    @Test
    void une_panne_du_modele_reprogramme_puis_met_a_verifier() {
        consent();
        doThrow(new DocumentUnderstandingException("modèle indisponible")).when(port).read(any());
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));
        Instant at = now();

        for (int attempt = 1; attempt <= 5; attempt++) {
            worker.runOnce(at);
            Instant expected = at.plus(Duration.ofSeconds(30).multipliedBy(1L << (attempt - 1)));
            assertThat(reload(piece).status()).isEqualTo(PieceStatus.PENDING);
            assertThat(OwnerDatabase.queryForInt("select attempts from docai.piece_queue where piece_id = '"
                    + piece.id() + "'")).isEqualTo(attempt);
            assertThat(OwnerDatabase.queryForInt("select count(*) from docai.piece_queue where piece_id = '"
                    + piece.id() + "' and next_attempt_at = '" + expected + "'")).isEqualTo(1);
            assertThat(worker.runOnce(expected.minusSeconds(1))).isZero();
            at = expected;
        }
        worker.runOnce(at);

        Piece decided = reload(piece);
        assertThat(decided.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decided.decision().checks()).extracting(c -> c.code()).contains(CheckCode.AUTOMATION);
        assertThat(decided.decision().instruction().fr()).isEqualTo(
                "Lecture automatique indisponible : un agent vérifiera la pièce.");
        assertThat(queued(piece.id())).isZero();
        assertThat(reviewTasks()).hasSize(1);
    }

    @Test
    void un_refus_du_modele_met_la_piece_a_verifier_et_non_refusee() {
        consent();
        doReturn(Extraction.refused("modele-de-repli", "prompt-1", "IDENTITY-2026.1", 1200, 3)).when(port).read(any());
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));

        worker.runOnce(now());

        Piece decided = reload(piece);
        assertThat(decided.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decided.decision().checks()).extracting(c -> c.code()).contains(CheckCode.AUTOMATION)
                .doesNotContain(CheckCode.READABLE);
        assertThat(decided.decision().instruction().fr()).isEqualTo(
                "Lecture automatique indisponible : un agent vérifiera la pièce.");
        assertThat(decided.decision().model()).isEqualTo("modele-de-repli");
        assertThat(reviewTasks()).hasSize(1);
        assertThat(QuoteFixtures.auditActions(fixtures.tenant))
                .contains("document.review_required:" + quote.reference());
    }

    @Test
    void une_piece_remplacee_pendant_le_traitement_n_est_pas_decidee() {
        consent();
        Piece piece = upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));
        doAnswer(invocation -> {
            upload(DocumentType.IDENTITY, Specimens.png(1200, 760, identity("2031-06-30")));
            return invocation.callRealMethod();
        }).when(port).read(any());

        worker.runOnce(now());

        Piece after = reload(piece);
        assertThat(after.status()).isEqualTo(PieceStatus.SUPERSEDED);
        assertThat(after.decidedAt()).isNull();
        assertThat(after.decision()).isNull();
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).noneMatch(a -> a.startsWith("document.validated"));
    }

    @Test
    void un_proprietaire_different_ouvre_une_tache_de_revue() {
        consent();
        Piece piece = upload(DocumentType.VEHICLE_REGISTRATION, Specimens.png(1200, 760, Specimens.json(
                "VEHICLE_REGISTRATION", "plate", "RC-4521-AB", "vin", "VF1RFB00X56789012", "fiscalPower", "7",
                "ownerName", "BAH Aïssatou")));

        worker.runOnce(now());

        Piece decided = reload(piece);
        assertThat(decided.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decided.decision().instruction().fr()).contains("BAH Aïssatou").contains("un agent vérifiera");
        assertThat(reviewTasks()).hasSize(1);
    }

    @Test
    void remplacer_une_piece_a_verifier_ferme_sa_tache_de_revue() {
        consent();
        upload(DocumentType.VEHICLE_REGISTRATION, Specimens.png(1200, 760, Specimens.json(
                "VEHICLE_REGISTRATION", "plate", "RC-4521-AB", "vin", "VF1RFB00X56789012", "fiscalPower", "7",
                "ownerName", "BAH Aïssatou")));
        worker.runOnce(now());
        assertThat(reviewTasks()).singleElement().asString().startsWith("DOCUMENT_REVIEW OPEN");

        upload(DocumentType.VEHICLE_REGISTRATION, Specimens.png(1200, 760, Specimens.json(
                "VEHICLE_REGISTRATION", "plate", "RC-4521-AB", "vin", "VF1RFB00X56789012", "fiscalPower", "7",
                "ownerName", "DIALLO Mamadou")));

        assertThat(reviewTasks()).singleElement().asString().startsWith("DOCUMENT_REVIEW COMPLETED SUPERSEDED");
    }
}
