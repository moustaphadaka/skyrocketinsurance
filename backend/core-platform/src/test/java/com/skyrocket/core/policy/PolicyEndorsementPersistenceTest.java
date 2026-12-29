package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Le contrat garde ses réponses au questionnaire et son risque courant ; un avenant garde l'avant, l'après et la
 * différence de prime (§5.6, ADR-0006).
 */
class PolicyEndorsementPersistenceTest extends IntegrationTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyRepository repository;

    @Autowired
    PolicyLedger ledger;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    TransactionTemplate transactions;

    private record Issued(BillingFixtures fixtures, Policy policy) {}

    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Avenant n°2 qui change l'immatriculation, sans différence de prime. */
    private PolicyEndorsement endorsed(Issued issued) {
        Policy policy = issued.policy();
        LocalDate effect = policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate().plusDays(30);
        return issued.fixtures().as(() -> transactions.execute(status -> {
            PolicyTransaction transaction = ledger.record(policy, new PolicyTransaction(null, policy.id(), 0,
                    PolicyTransactionType.ENDORSEMENT, effect, Instant.now(), "souscripteur",
                    EndorsementReason.VEHICLE_CHANGE.name(), "Nouveau véhicule", null, policy.currency(),
                    policy.endsOn(), null, null), ledger.currentSegments(policy.id()));
            PolicyEndorsement endorsement = new PolicyEndorsement(transaction.id(), transaction.sequence(),
                    EndorsementReason.VEHICLE_CHANGE,
                    List.of(new EndorsementChanges.Change("immatriculation", JSON.stringNode("RC-1234-A"),
                            JSON.stringNode("RC-9876-B"))),
                    policy.plan(), policy.plan(), policy.options(), policy.options(), policy.price(), policy.price(),
                    new EndorsementPremium.Lines(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                    null);
            ledger.recordEndorsement(policy, endorsement);
            return endorsement;
        }));
    }

    @Test
    void les_reponses_du_devis_sont_reprises_sur_le_contrat() {
        Issued issued = issued();

        assertThat(issued.policy().answers()).containsEntry("immatriculation", JSON.stringNode("RC-1234-A"))
                .containsEntry("usage", JSON.stringNode("PRIVE"));
    }

    @Test
    void l_avenant_garde_l_avant_et_l_apres() {
        Issued issued = issued();
        PolicyEndorsement endorsement = endorsed(issued);

        assertThat(issued.fixtures().as(() -> ledger.endorsement(endorsement.transactionId()))).contains(endorsement);
        assertThat(issued.fixtures().as(() -> ledger.endorsements(issued.policy().id()))).containsExactly(endorsement);
        assertThat(endorsement.sequence()).isEqualTo(2);
    }

    @Test
    void un_autre_locataire_ne_lit_pas_l_avenant() {
        Issued issued = issued();
        PolicyEndorsement endorsement = endorsed(issued);
        UUID other = PublishedProducts.newTenant();

        assertThat(callAs(other, () -> ledger.endorsement(endorsement.transactionId()))).isEmpty();
        assertThat(callAs(other, () -> ledger.endorsements(issued.policy().id()))).isEmpty();
    }

    @Test
    void le_risque_courant_remplace_formule_garanties_reponses_et_prix() {
        Issued issued = issued();
        Policy policy = issued.policy();
        Map<String, JsonNode> answers = new LinkedHashMap<>(policy.answers());
        answers.put("immatriculation", JSON.stringNode("RC-9876-B"));
        Map<String, JsonNode> inputs = new LinkedHashMap<>(policy.inputs());
        SalePrice price = policy.price();

        Policy replaced = issued.fixtures().as(() -> transactions.execute(status -> {
            repository.touch(policy.id(), policy.version());
            repository.replaceRisk(policy.id(), "TIERS_PLUS", List.of("VOL"), inputs, answers, price);
            return repository.find(policy.id()).orElseThrow();
        }));

        assertThat(replaced.plan()).isEqualTo("TIERS_PLUS");
        assertThat(replaced.options()).containsExactly("VOL");
        assertThat(replaced.answers()).containsEntry("immatriculation", JSON.stringNode("RC-9876-B"));
        assertThat(replaced.price()).isEqualTo(price);
        assertThat(replaced.version()).isEqualTo(policy.version() + 1);
    }
}
