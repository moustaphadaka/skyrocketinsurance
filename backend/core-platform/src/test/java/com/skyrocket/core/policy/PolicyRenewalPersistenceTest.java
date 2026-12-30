package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Le contrat porte le début et le numéro de son terme courant ; une proposition de renouvellement garde la période, la
 * version, le risque, les conditions revues et le prix du terme proposé (§5.6, §5.7, ADR-0006).
 */
class PolicyRenewalPersistenceTest extends IntegrationTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyRepository repository;

    @Autowired
    RenewalRepository renewals;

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

    private static PolicyRenewal proposal(Policy policy) {
        Map<String, JsonNode> answers = new LinkedHashMap<>(policy.answers());
        answers.put("remise", JSON.numberNode(10));
        LocalDate start = policy.endsOn().plusDays(1);
        return new PolicyRenewal(null, policy.id(), 2, RenewalState.PROPOSED, RenewalMode.TACIT, start,
                start.plusYears(1).minusDays(1), policy.versionNumber(), policy.plan(), policy.options(),
                policy.inputs(), answers,
                List.of(new EndorsementChanges.Change("remise", null, JSON.numberNode(10))), policy.price(),
                "Remise fidélité", Instant.now().truncatedTo(ChronoUnit.MICROS), "agent", null, null, null);
    }

    private PolicyRenewal proposed(Issued issued) {
        return issued.fixtures().as(() -> transactions.execute(status -> renewals.insert(proposal(issued.policy()))));
    }

    @Test
    void le_debut_du_terme_est_repris_de_l_emission() {
        Policy policy = issued().policy();

        assertThat(policy.termStartsOn()).isEqualTo(policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate());
        assertThat(policy.term()).isEqualTo(1);
    }

    @Test
    void la_proposition_garde_la_periode_le_prix_et_les_conditions() {
        Issued issued = issued();
        PolicyRenewal stored = proposed(issued);

        PolicyRenewal expected = proposal(issued.policy());
        assertThat(stored.id()).isNotNull();
        assertThat(stored).usingRecursiveComparison().ignoringFields("id", "preparedAt").isEqualTo(expected);
        assertThat(issued.fixtures().as(() -> renewals.open(issued.policy().id()))).contains(stored);
        assertThat(issued.fixtures().as(() -> renewals.latest(issued.policy().id()))).contains(stored);
    }

    @Test
    void une_seule_proposition_ouverte_par_contrat() {
        Issued issued = issued();
        proposed(issued);

        Throwable second = catchThrowable(() -> proposed(issued));

        assertThat(second).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void fermer_la_proposition_la_rend_definitive() {
        Issued issued = issued();
        PolicyRenewal stored = proposed(issued);
        Instant at = Instant.now().truncatedTo(ChronoUnit.MICROS);

        boolean closed = issued.fixtures().as(() -> transactions.execute(status ->
                renewals.close(stored.id(), RenewalState.WITHDRAWN, at, "agent", null)));
        boolean twice = issued.fixtures().as(() -> transactions.execute(status ->
                renewals.close(stored.id(), RenewalState.ACCEPTED, at, "agent", null)));

        assertThat(closed).isTrue();
        assertThat(twice).isFalse();
        PolicyRenewal withdrawn = issued.fixtures().as(() -> renewals.find(stored.id())).orElseThrow();
        assertThat(withdrawn.state()).isEqualTo(RenewalState.WITHDRAWN);
        assertThat(withdrawn.decidedAt()).isEqualTo(at);
        assertThat(withdrawn.decidedBy()).isEqualTo("agent");
        assertThat(issued.fixtures().as(() -> renewals.open(issued.policy().id()))).isEmpty();
        assertThat(proposed(issued).state()).isEqualTo(RenewalState.PROPOSED);
    }

    @Test
    void les_propositions_echues_se_listent() {
        Issued issued = issued();
        PolicyRenewal stored = proposed(issued);

        assertThat(issued.fixtures().as(() -> renewals.openStartingBy(stored.startsOn().minusDays(1)))).isEmpty();
        assertThat(issued.fixtures().as(() -> renewals.openStartingBy(stored.startsOn()))).containsExactly(stored);
    }

    @Test
    void un_autre_locataire_ne_lit_pas_la_proposition() {
        Issued issued = issued();
        PolicyRenewal stored = proposed(issued);
        UUID other = PublishedProducts.newTenant();

        assertThat(callAs(other, () -> renewals.find(stored.id()))).isEmpty();
        assertThat(callAs(other, () -> renewals.open(issued.policy().id()))).isEmpty();
    }

    @Test
    void renouveler_l_en_tete_change_la_periode_le_terme_et_le_risque() {
        Issued issued = issued();
        Policy policy = issued.policy();
        PolicyRenewal proposal = proposal(policy);

        Policy renewed = issued.fixtures().as(() -> transactions.execute(status -> {
            repository.touch(policy.id(), policy.version());
            repository.renew(policy.id(), 2, proposal.startsOn(), proposal.endsOn(), "0.1", proposal.plan(),
                    proposal.options(), proposal.inputs(), proposal.answers(), proposal.price());
            return repository.find(policy.id()).orElseThrow();
        }));

        assertThat(renewed.term()).isEqualTo(2);
        assertThat(renewed.termStartsOn()).isEqualTo(proposal.startsOn());
        assertThat(renewed.endsOn()).isEqualTo(proposal.endsOn());
        assertThat(renewed.answers()).containsEntry("remise", JSON.numberNode(10));
        assertThat(renewed.startsAt()).isEqualTo(policy.startsAt());
    }
}
