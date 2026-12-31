package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import tools.jackson.databind.JsonNode;

/** Devis (§5.2) : numérotation par locataire et par année, une ligne par révision, verrou optimiste, isolation. */
class QuoteRepositoryTest extends IntegrationTest {

    static final LocalDate TODAY = LocalDate.of(2027, 1, 10);

    @Autowired
    QuoteRepository quotes;

    UUID tenant;
    UUID diallo;

    @BeforeEach
    void tenantWithClient() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
    }

    private Quote insertDraft(UUID party, String by) {
        return callAs(tenant, () -> quotes.insert(QuoteFixtures.draft(quotes.nextNumber(2027), party, by)));
    }

    private Quote update(Quote quote, long expected) {
        return callAs(tenant, () -> quotes.update(quote, expected));
    }

    @Test
    void les_numeros_se_suivent_par_locataire_et_par_annee() {
        assertThat(callAs(tenant, () -> quotes.nextNumber(2027))).isEqualTo("DEV-2027-000001");
        assertThat(callAs(tenant, () -> quotes.nextNumber(2027))).isEqualTo("DEV-2027-000002");
        assertThat(callAs(tenant, () -> quotes.nextNumber(2028))).isEqualTo("DEV-2028-000001");

        UUID other = QuoteFixtures.tenant();
        assertThat(callAs(other, () -> quotes.nextNumber(2027))).isEqualTo("DEV-2027-000001");
    }

    @Test
    void deux_numeros_demandes_en_meme_temps_sont_distincts() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<String>> numbers = new java.util.ArrayList<>();
            for (int i = 0; i < 16; i++) {
                numbers.add(pool.submit(() -> callAs(tenant, () -> quotes.nextNumber(2027))));
            }
            Set<String> distinct = new HashSet<>();
            for (Future<String> number : numbers) {
                distinct.add(number.get());
            }
            assertThat(distinct).hasSize(16).contains("DEV-2027-000001", "DEV-2027-000016");
        }
    }

    @Test
    void ecrire_puis_relire_rend_le_devis_complet() {
        Quote created = insertDraft(diallo, "agent");

        Quote read = callAs(tenant, () -> quotes.find(created.id()).orElseThrow());

        assertThat(read.number()).isEqualTo("DEV-2027-000001");
        assertThat(read.revision()).isEqualTo(1);
        assertThat(read.reference()).isEqualTo("DEV-2027-000001 R1");
        assertThat(read.partyId()).isEqualTo(diallo);
        assertThat(read.productCode()).isEqualTo("AUTO-PART-GN");
        assertThat(read.versionNumber()).isEqualTo("0.1");
        assertThat(read.plan()).isEqualTo("TIERS_PLUS");
        assertThat(read.options()).containsExactly("VOL");
        assertThat(read.inputs().get("zone").asString()).isEqualTo("CONAKRY");
        assertThat(read.inputs().get("puissanceFiscale").asInt()).isEqualTo(7);
        assertThat(read.inputs().get("antivol").asBoolean()).isFalse();
        assertThat(read.effectiveDate()).isEqualTo(QuoteFixtures.EFFECT);
        assertThat(read.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(read.price()).isNull();
        assertThat(read.total()).isNull();
        assertThat(read.createdBy()).isEqualTo("agent");
        assertThat(read.createdAt()).isNotNull();
        assertThat(read.version()).isZero();

        Quote priced = update(read.priced(QuoteFixtures.price(), "courtier"), read.version());

        assertThat(priced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(priced.price()).isEqualTo(QuoteFixtures.price());
        assertThat(priced.total()).isEqualByComparingTo(new BigDecimal("165000"));
        assertThat(priced.updatedBy()).isEqualTo("courtier");
        assertThat(priced.updatedAt()).isNotNull();
        assertThat(priced.version()).isEqualTo(1);
    }

    @Test
    void les_reponses_et_la_declaration_se_relisent() {
        Map<String, JsonNode> answers = Map.of(
                "usage", QuoteFixtures.NODES.stringNode("PRIVE"), "puissanceFiscale", QuoteFixtures.NODES.numberNode(7));
        Quote created = callAs(tenant, () -> quotes.insert(Quote.draft(quotes.nextNumber(2027), 1, diallo,
                "AUTO-PART-GN", "0.1", "TIERS", List.of(), Map.of("puissanceFiscale", QuoteFixtures.NODES.numberNode(7)),
                answers, QuoteFixtures.EFFECT, "agent")));
        assertThat(created.answers()).isEqualTo(answers);
        assertThat(created.declaration()).isNull();

        Instant at = Instant.parse("2027-01-10T09:30:00Z");
        Quote.Declaration declaration = new Quote.Declaration(at, List.of(
                new Quote.DeclaredAnswer("usage", "NEED", new LocalizedText("Usage du véhicule", "Vehicle use"),
                        QuoteFixtures.NODES.stringNode("PRIVE"), new LocalizedText("Usage privé", "Private use"), false),
                new Quote.DeclaredAnswer("puissanceFiscale", "RISK", new LocalizedText("Puissance fiscale", "Horsepower"),
                        QuoteFixtures.NODES.numberNode(7), null, true)));
        Quote priced = update(created.priced(QuoteFixtures.price(), "agent"), created.version());
        update(priced.issued(LocalDate.of(2027, 2, 9), at, "agent", declaration), priced.version());

        Quote read = callAs(tenant, () -> quotes.find(created.id()).orElseThrow());
        assertThat(read.declaration()).isEqualTo(declaration);
        assertThat(read.answers()).isEqualTo(answers);
        assertThat(read.nextRevision("agent").declaration()).isNull();
        assertThat(read.nextRevision("agent").answers()).isEqualTo(answers);
    }

    @Test
    void les_regles_et_la_decision_se_relisent() {
        Quote created = insertDraft(diallo, "agent");
        SalePrice withRules = QuoteFixtures.priceWithRules();

        Quote referred = update(created.referred(withRules, 2, "agent"), created.version());

        assertThat(referred.status()).isEqualTo(QuoteStatus.REFERRED);
        assertThat(referred.referral()).isEqualTo(new Quote.Referral(2, null, null, null));
        assertThat(referred.rules()).extracting(SalePrice.SaleRule::code).containsExactly("VALEUR_ELEVEE", "SANS_ANTIVOL");
        assertThat(referred.rules().getFirst().message().fr()).startsWith("Valeur vénale");
        assertThat(referred.rules().getFirst().level()).isEqualTo(2);

        Instant at = Instant.parse("2027-01-10T09:30:00Z");
        Quote rejected = update(referred.rejected("souscripteur", at, "Risque trop élevé."), referred.version());

        Quote read = callAs(tenant, () -> quotes.find(created.id()).orElseThrow());
        assertThat(read.status()).isEqualTo(QuoteStatus.DECLINED);
        assertThat(read.referral()).isEqualTo(new Quote.Referral(2, "souscripteur", at, "Risque trop élevé."));
        assertThat(read.price()).isEqualTo(withRules);
        assertThat(read.version()).isEqualTo(rejected.version());

        assertThatThrownBy(() -> update(read.withRisk("TIERS", List.of(), Map.of(), QuoteFixtures.EFFECT, "agent")
                        .referred(null, 2, "agent"), read.version()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void modifier_avec_une_version_perimee_ne_change_rien() {
        Quote created = insertDraft(diallo, "agent");
        update(created.priced(QuoteFixtures.price(), "agent"), 0);

        assertThatThrownBy(() -> update(created.cancelled("courtier"), 0))
                .isInstanceOf(OptimisticLockingFailureException.class);

        Quote read = callAs(tenant, () -> quotes.find(created.id()).orElseThrow());
        assertThat(read.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(read.version()).isEqualTo(1);
    }

    @Test
    void lister_filtre_par_client_statut_et_auteur() {
        UUID camara = QuoteFixtures.party(tenant, "Fatoumata", "Camara");
        Quote first = insertDraft(diallo, "agent");
        Quote second = update(insertDraft(diallo, "courtier").priced(QuoteFixtures.price(), "courtier"), 0);
        Quote third = insertDraft(camara, "agent");

        assertThat(list(new QuoteFilter(diallo, Set.of(), null), 20, null))
                .extracting(Quote::id).containsExactly(second.id(), first.id());
        assertThat(list(new QuoteFilter(null, Set.of(QuoteStatus.PRICED), null), 20, null))
                .extracting(Quote::id).containsExactly(second.id());
        assertThat(list(new QuoteFilter(null, Set.of(), "agent"), 20, null))
                .extracting(Quote::id).containsExactly(third.id(), first.id());
        assertThat(list(QuoteFilter.ALL, 2, null)).extracting(Quote::id).containsExactly(third.id(), second.id());
        assertThat(list(QuoteFilter.ALL, 2, second.id().toString())).extracting(Quote::id).containsExactly(first.id());
    }

    @Test
    void un_devis_emis_se_lit_expire_apres_sa_validite() {
        Quote priced = update(insertDraft(diallo, "agent").priced(QuoteFixtures.price(), "agent"), 0);
        Quote issued = update(priced.issued(LocalDate.of(2027, 2, 14), Instant.parse("2027-01-10T10:00:00Z"), "agent",
                null), 1);

        assertThat(issued.status()).isEqualTo(QuoteStatus.ISSUED);
        assertThat(issued.validUntil()).isEqualTo(LocalDate.of(2027, 2, 14));
        assertThat(issued.issuedAt()).isEqualTo(Instant.parse("2027-01-10T10:00:00Z"));
        assertThat(issued.issuedBy()).isEqualTo("agent");
        assertThat(issued.effectiveStatus(LocalDate.of(2027, 2, 14))).isEqualTo(QuoteStatus.ISSUED);
        assertThat(issued.effectiveStatus(LocalDate.of(2027, 2, 15))).isEqualTo(QuoteStatus.EXPIRED);
        assertThat(priced.effectiveStatus(LocalDate.of(2030, 1, 1))).isEqualTo(QuoteStatus.PRICED);

        QuoteFilter expired = new QuoteFilter(null, Set.of(QuoteStatus.EXPIRED), null);
        QuoteFilter stillIssued = new QuoteFilter(null, Set.of(QuoteStatus.ISSUED), null);
        assertThat(callAs(tenant, () -> quotes.list(expired, LocalDate.of(2027, 2, 15), 20, null)))
                .extracting(Quote::id).containsExactly(issued.id());
        assertThat(callAs(tenant, () -> quotes.list(expired, LocalDate.of(2027, 2, 14), 20, null))).isEmpty();
        assertThat(callAs(tenant, () -> quotes.list(stillIssued, LocalDate.of(2027, 2, 15), 20, null))).isEmpty();
        assertThat(callAs(tenant, () -> quotes.list(stillIssued, LocalDate.of(2027, 2, 14), 20, null)))
                .extracting(Quote::id).containsExactly(issued.id());
    }

    @Test
    void l_acceptation_se_relit() {
        Quote priced = update(insertDraft(diallo, "agent").priced(QuoteFixtures.price(), "agent"), 0);
        Quote issued = update(priced.issued(LocalDate.of(2027, 2, 14), Instant.parse("2027-01-10T10:00:00Z"), "agent",
                null), 1);
        Quote.Acceptance acceptance = new Quote.Acceptance("SMS", "+224621000012",
                Instant.parse("2027-01-11T09:00:00Z"), Instant.parse("2027-01-11T09:03:00Z"), "agent", null);

        Quote accepted = update(issued.accepted(acceptance, "agent"), issued.version());

        assertThat(accepted.status()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(accepted.acceptance()).isEqualTo(acceptance);
        assertThat(accepted.effectiveStatus(LocalDate.of(2027, 2, 14))).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(accepted.effectiveStatus(LocalDate.of(2027, 2, 15))).isEqualTo(QuoteStatus.EXPIRED);
        QuoteFilter stillAccepted = new QuoteFilter(null, Set.of(QuoteStatus.ACCEPTED), null);
        QuoteFilter expired = new QuoteFilter(null, Set.of(QuoteStatus.EXPIRED), null);
        assertThat(callAs(tenant, () -> quotes.list(stillAccepted, LocalDate.of(2027, 2, 14), 20, null)))
                .extracting(Quote::id).containsExactly(accepted.id());
        assertThat(callAs(tenant, () -> quotes.list(stillAccepted, LocalDate.of(2027, 2, 15), 20, null))).isEmpty();
        assertThat(callAs(tenant, () -> quotes.list(expired, LocalDate.of(2027, 2, 15), 20, null)))
                .extracting(Quote::id).containsExactly(accepted.id());
    }

    @Test
    void la_transmission_se_relit() {
        Quote priced = update(insertDraft(diallo, "courtier").priced(QuoteFixtures.price(), "courtier"), 0);
        Quote issued = update(priced.issued(LocalDate.of(2027, 2, 14), Instant.parse("2027-01-10T10:00:00Z"),
                "courtier", null), 1);
        Quote accepted = update(issued.accepted(new Quote.Acceptance("SMS", "+224621000012",
                Instant.parse("2027-01-11T09:00:00Z"), Instant.parse("2027-01-11T09:03:00Z"), "courtier", null), "courtier"),
                issued.version());
        Quote.Transfer transfer = Quote.Transfer.start(Instant.parse("2027-01-11T09:05:00Z"), "courtier", "Client pressé.")
                .with(new Quote.Transfer.Exchange("REQUEST", Instant.parse("2027-01-11T10:00:00Z"), "agent", "Carte grise ?"));

        Quote transferred = update(accepted.transferred(transfer, "courtier"), accepted.version());

        assertThat(transferred.status()).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(transferred.transfer()).isEqualTo(transfer);
        assertThat(transferred.transfer().complementRequested()).isTrue();
        assertThat(transferred.effectiveStatus(LocalDate.of(2027, 3, 1))).isEqualTo(QuoteStatus.TRANSFERRED);
        QuoteFilter filter = new QuoteFilter(null, Set.of(QuoteStatus.TRANSFERRED), null);
        assertThat(callAs(tenant, () -> quotes.list(filter, LocalDate.of(2027, 3, 1), 20, null)))
                .extracting(Quote::id).containsExactly(transferred.id());

        Quote.Transfer claimed = transfer.with(new Quote.Transfer.Exchange("RESPONSE",
                Instant.parse("2027-01-11T11:00:00Z"), "courtier", "Envoyée.")).claimed(
                Instant.parse("2027-01-11T12:00:00Z"), "agent");
        Quote ready = update(transferred.transferClaimed(claimed, "agent"), transferred.version());
        assertThat(ready.status()).isEqualTo(QuoteStatus.READY_TO_BIND);
        assertThat(ready.transfer().claimedBy()).isEqualTo("agent");
        assertThat(ready.transfer().exchanges()).hasSize(2);
        assertThat(ready.effectiveStatus(LocalDate.of(2027, 3, 1))).isEqualTo(QuoteStatus.READY_TO_BIND);
    }

    @Test
    void une_revision_garde_le_numero_et_remplace_la_precedente() {
        Quote priced = update(insertDraft(diallo, "agent").priced(QuoteFixtures.price(), "agent"), 0);
        Quote issued = update(priced.issued(LocalDate.of(2027, 2, 14), Instant.now(), "agent", null), 1);

        Quote second = callAs(tenant, () -> quotes.insert(issued.nextRevision("courtier")));
        Quote superseded = update(issued.superseded(second.id(), "courtier"), issued.version());

        assertThat(second.number()).isEqualTo(issued.number());
        assertThat(second.revision()).isEqualTo(2);
        assertThat(second.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(second.price()).isNull();
        assertThat(second.inputs()).isEqualTo(issued.inputs());
        assertThat(second.createdBy()).isEqualTo("courtier");
        assertThat(superseded.status()).isEqualTo(QuoteStatus.SUPERSEDED);
        assertThat(superseded.supersededBy()).isEqualTo(second.id());
        assertThat(superseded.price()).isEqualTo(issued.price());
        assertThat(callAs(tenant, () -> quotes.revisions(issued.number())))
                .extracting(Quote::revision).containsExactly(2, 1);
    }

    @Test
    void un_autre_locataire_ne_voit_pas_le_devis() {
        Quote created = insertDraft(diallo, "agent");
        UUID other = QuoteFixtures.tenant();

        assertThat(callAs(other, () -> quotes.find(created.id()))).isEmpty();
        assertThat(callAs(other, () -> quotes.list(QuoteFilter.ALL, TODAY, 20, null))).isEmpty();
    }

    private List<Quote> list(QuoteFilter filter, int limit, String after) {
        return callAs(tenant, () -> quotes.list(filter, TODAY, limit, after));
    }
}
