package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Cycle de vie du devis (§5.2) : création, tarification, émission, révisions, expiration, abandon. */
class QuoteServiceTest extends IntegrationTest {

    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    static final Actor DESIGNER = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER"));
    /** Précondition qui accepte toute version (l'If-Match est vérifié par le contrôleur). */
    static final LongConsumer ANY = version -> {};

    @Autowired
    QuoteService service;

    UUID tenant;
    UUID diallo;
    LocalDate effect;

    @BeforeEach
    void tenantWithClient() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        effect = LocalDate.now(ZoneOffset.UTC).plusDays(10);
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private QuoteInput tiers() {
        return new QuoteInput(diallo, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(),
                QuoteFixtures.tiersConakry(), effect);
    }

    private Quote priced() {
        Quote created = as(() -> service.create(AGENT, tiers()));
        return as(() -> service.price(AGENT, created.id(), ANY));
    }

    private Quote issued() {
        Quote priced = priced();
        return as(() -> service.issue(AGENT, priced.id(), ANY));
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    @Test
    void sans_questionnaire_la_declaration_reprend_les_variables() {
        UUID other = QuoteFixtures.tenantWithRules();
        UUID client = QuoteFixtures.party(other, "Aïssatou", "Barry");
        Quote created = callAs(other, () -> service.create(AGENT, new QuoteInput(client, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.risk(7, 5000000, 0), effect)));
        callAs(other, () -> service.price(AGENT, created.id(), ANY));

        Quote issued = callAs(other, () -> service.issue(AGENT, created.id(), ANY));

        assertThat(issued.answers()).isEmpty();
        assertThat(issued.declaration().declaredAt()).isEqualTo(issued.issuedAt());
        assertThat(issued.declaration().answers())
                .extracting(Quote.DeclaredAnswer::code, Quote.DeclaredAnswer::purpose, Quote.DeclaredAnswer::contractual)
                .containsExactly(
                        tuple("puissanceFiscale", "RISK", true), tuple("energie", "RISK", true),
                        tuple("zone", "RISK", true), tuple("valeurVenale", "RISK", true),
                        tuple("antivol", "RISK", true), tuple("remise", "SALE", false),
                        tuple("dureeMois", "SALE", false), tuple("fractionnement", "SALE", false));
        assertThat(issued.declaration().answers().getFirst().label().fr()).isEqualTo("Puissance fiscale");
        assertThat(issued.declaration().answers().getFirst().answer().asInt()).isEqualTo(7);
    }

    @Test
    void une_version_sans_questionnaire_refuse_des_reponses() {
        BusinessException refused = refusal(() -> service.create(AGENT, new QuoteInput(diallo,
                PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.tiersConakry(),
                Map.of("usage", QuoteFixtures.NODES.stringNode("PRIVE")), effect)));

        assertThat(refused.violations()).extracting(FieldViolation::pointer).containsExactly("/answers");
    }

    @Test
    void creer_un_devis_lui_donne_un_numero_et_le_journalise() {
        Quote created = as(() -> service.create(AGENT, tiers()));

        assertThat(created.number()).matches("DEV-\\d{4}-000001");
        assertThat(created.number()).startsWith("DEV-" + LocalDate.now(ZoneOffset.UTC).getYear());
        assertThat(created.revision()).isEqualTo(1);
        assertThat(created.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(created.createdBy()).isEqualTo("agent");
        assertThat(QuoteFixtures.auditActions(tenant)).containsExactly("quote.created:" + created.reference());

        BusinessException invalid = refusal(() -> service.create(AGENT, new QuoteInput(UUID.randomUUID(),
                PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS_PLUS", List.of("DOMMAGES", "VOL"),
                Map.of(), LocalDate.now(ZoneOffset.UTC).minusDays(1))));
        assertThat(invalid.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(invalid.violations()).extracting(FieldViolation::pointer)
                .containsExactly("/partyId", "/options/0", "/effectiveDate");

        BusinessException unknownPlan = refusal(() -> service.create(AGENT, new QuoteInput(diallo,
                PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "PREMIUM", List.of(), Map.of(), effect)));
        assertThat(unknownPlan.violations()).extracting(FieldViolation::pointer).containsExactly("/plan");

        BusinessException unknownVersion = refusal(() -> service.create(AGENT, new QuoteInput(diallo,
                PublishedProducts.AUTO, "9.9", "TIERS", List.of(), Map.of(), effect)));
        assertThat(unknownVersion.violations()).extracting(FieldViolation::pointer).containsExactly("/versionNumber");
    }

    @Test
    void tarifer_fige_le_prix_et_modifier_le_risque_le_remet_en_brouillon() {
        Quote priced = priced();

        assertThat(priced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(priced.price().netPremium()).isEqualByComparingTo("135000");
        assertThat(priced.total()).isEqualByComparingTo("157000");
        assertThat(priced.price().schedule().get(0).dueDate()).isEqualTo(effect);

        Map<String, JsonNode> interieur = new java.util.HashMap<>(QuoteFixtures.tiersConakry());
        interieur.put("zone", QuoteFixtures.NODES.stringNode("INTERIEUR"));
        Quote changed = as(() -> service.update(BROKER, priced.id(), new QuoteInput(diallo, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS_PLUS", List.of("VOL"), interieur, effect.plusDays(1)), ANY));

        assertThat(changed.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(changed.price()).isNull();
        assertThat(changed.plan()).isEqualTo("TIERS_PLUS");
        assertThat(changed.options()).containsExactly("VOL");
        assertThat(changed.effectiveDate()).isEqualTo(effect.plusDays(1));
        assertThat(changed.updatedBy()).isEqualTo("courtier");

        UUID other = QuoteFixtures.party(tenant, "Fatoumata", "Camara");
        BusinessException otherClient = refusal(() -> service.update(AGENT, priced.id(), new QuoteInput(other,
                PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(), Map.of(), effect), ANY));
        assertThat(otherClient.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/partyId", "NOT_ALLOWED"));

        BusinessException stale = refusal(() -> service.price(AGENT, priced.id(), version -> {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                    com.skyrocket.kernel.error.LocalizedMessage.of("périmé", "stale"));
        }));
        assertThat(stale.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);
        assertThat(QuoteFixtures.auditActions(tenant)).extracting(action -> action.split(":")[0])
                .containsExactly("quote.created", "quote.priced", "quote.updated");
    }

    @Test
    void emettre_fige_la_validite_et_interdit_toute_modification() {
        Quote issued = issued();

        assertThat(issued.status()).isEqualTo(QuoteStatus.ISSUED);
        assertThat(issued.validUntil()).isEqualTo(LocalDate.now(ZoneOffset.UTC).plusDays(30));
        assertThat(issued.issuedBy()).isEqualTo("agent");
        assertThat(issued.issuedAt()).isNotNull();
        assertThat(issued.total()).isEqualByComparingTo("157000");

        for (Runnable change : List.<Runnable>of(
                () -> service.update(AGENT, issued.id(), tiers(), ANY),
                () -> service.price(AGENT, issued.id(), ANY),
                () -> service.issue(AGENT, issued.id(), ANY))) {
            BusinessException refused = refusal(change);
            assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
            assertThat(refused.detail().in("fr")).contains(issued.reference()).contains("émis");
        }
        Quote read = as(() -> service.find(AGENT, issued.id()));
        assertThat(read.price()).isEqualTo(issued.price());
        assertThat(read.version()).isEqualTo(issued.version());

        Quote draft = as(() -> service.create(AGENT, tiers()));
        assertThat(refusal(() -> service.issue(AGENT, draft.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void reviser_cree_la_revision_suivante_et_remplace_l_ancienne() {
        Quote issued = issued();

        Quote second = as(() -> service.revise(BROKER, issued.id(), ANY));

        assertThat(second.id()).isNotEqualTo(issued.id());
        assertThat(second.number()).isEqualTo(issued.number());
        assertThat(second.revision()).isEqualTo(2);
        assertThat(second.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(second.inputs()).isEqualTo(issued.inputs());
        assertThat(second.createdBy()).isEqualTo("courtier");
        Quote first = as(() -> service.find(AGENT, issued.id()));
        assertThat(first.status()).isEqualTo(QuoteStatus.SUPERSEDED);
        assertThat(first.supersededBy()).isEqualTo(second.id());
        assertThat(first.price()).isEqualTo(issued.price());
        assertThat(as(() -> service.revisions(AGENT, second.id()))).extracting(Quote::revision).containsExactly(2, 1);
        assertThat(refusal(() -> service.revise(AGENT, issued.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(QuoteFixtures.auditActions(tenant)).contains(
                "quote.revised:" + issued.number() + " R1", "quote.created:" + issued.number() + " R2");
    }

    @Test
    void deux_revisions_simultanees_n_en_creent_qu_une() throws Exception {
        Quote issued = issued();
        // Les deux révisions lisent le devis émis avant que l'une ou l'autre n'écrive.
        CyclicBarrier bothRead = new CyclicBarrier(2);
        LongConsumer meet = version -> {
            try {
                bothRead.await(10, TimeUnit.SECONDS);
            } catch (Exception interrupted) {
                throw new IllegalStateException(interrupted);
            }
        };
        List<Throwable> failures = new ArrayList<>();
        int created = 0;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Quote>> attempts = List.of(
                    pool.submit(() -> as(() -> service.revise(AGENT, issued.id(), meet))),
                    pool.submit(() -> as(() -> service.revise(BROKER, issued.id(), meet))));
            for (Future<Quote> attempt : attempts) {
                try {
                    attempt.get(30, TimeUnit.SECONDS);
                    created++;
                } catch (ExecutionException failed) {
                    failures.add(failed.getCause());
                }
            }
        }

        assertThat(created).isEqualTo(1);
        assertThat(failures).singleElement().isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED));
        assertThat(as(() -> service.revisions(AGENT, issued.id()))).extracting(Quote::revision).containsExactly(2, 1);
    }

    @Test
    void un_prix_change_avant_l_emission_rend_409_avec_le_nouveau_prix() {
        Quote priced = priced();
        // Le tarif change sous la même version (ici, directement en base) : la RC de base passe de 100 000 à 110 000.
        var definition = Fixtures.autoParticulierWithPricing();
        String before = Fixtures.JSON.writeValueAsString(definition);
        String after = before.replace("\"100000\"", "\"110000\"");
        assertThat(after).isNotEqualTo(before);
        OwnerDatabase.execute("update product.product_version set definition = '" + after.replace("'", "''")
                + "' where tenant_id = '" + tenant + "'");

        BusinessException changed = refusal(() -> service.issue(AGENT, priced.id(), ANY));

        assertThat(changed.code()).isEqualTo(ErrorCode.QUOTE_PRICE_CHANGED);
        Quote read = as(() -> service.find(AGENT, priced.id()));
        assertThat(read.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(read.total()).isGreaterThan(new BigDecimal("157000"));
        assertThat(read.version()).isEqualTo(priced.version() + 1);

        Quote issued = as(() -> service.issue(AGENT, priced.id(), ANY));
        assertThat(issued.status()).isEqualTo(QuoteStatus.ISSUED);
        assertThat(issued.total()).isEqualByComparingTo(read.total());
    }

    @Test
    void un_devis_expire_ne_s_emet_plus_mais_se_revise() {
        Quote issued = issued();
        OwnerDatabase.execute("update quote.quote set valid_until = current_date - 1 where id = '" + issued.id() + "'");

        Quote read = as(() -> service.find(AGENT, issued.id()));
        assertThat(read.effectiveStatus(LocalDate.now(ZoneOffset.UTC))).isEqualTo(QuoteStatus.EXPIRED);
        BusinessException refused = refusal(() -> service.cancel(AGENT, issued.id(), ANY));
        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refused.detail().in("fr")).contains("expiré");

        Quote second = as(() -> service.revise(AGENT, issued.id(), ANY));
        assertThat(second.revision()).isEqualTo(2);
        assertThat(as(() -> service.find(AGENT, issued.id())).status()).isEqualTo(QuoteStatus.SUPERSEDED);
    }

    @Test
    void un_devis_accepte_expire_a_sa_date_de_validite() {
        Quote issued = issued();
        OwnerDatabase.execute("update quote.quote set status = 'ACCEPTED', acceptance = '{\"channel\": \"SMS\","
                + " \"recipient\": \"+224621000012\", \"codeSentAt\": \"2027-01-11T09:00:00Z\","
                + " \"acceptedAt\": \"2027-01-11T09:03:00Z\", \"acceptedBy\": \"agent\"}' where id = '"
                + issued.id() + "'");
        Quote accepted = as(() -> service.find(AGENT, issued.id()));
        assertThat(accepted.effectiveStatus(LocalDate.now(ZoneOffset.UTC))).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(as(() -> service.allowedActions(AGENT, accepted))).containsExactly("finalCheck");
        assertThat(refusal(() -> service.cancel(AGENT, issued.id(), ANY)).detail().in("fr")).contains("accepté");

        OwnerDatabase.execute("update quote.quote set valid_until = current_date - 1 where id = '" + issued.id() + "'");

        Quote expired = as(() -> service.find(AGENT, issued.id()));
        assertThat(expired.effectiveStatus(LocalDate.now(ZoneOffset.UTC))).isEqualTo(QuoteStatus.EXPIRED);
        assertThat(as(() -> service.allowedActions(AGENT, expired))).containsExactly("revise");
    }

    @Test
    void une_version_retiree_ne_se_tarifie_ni_ne_s_emet() {
        Quote priced = priced();
        Quote draft = as(() -> service.create(AGENT, tiers()));
        PublishedProducts.setStatus(tenant, "RETIRED");

        assertThat(refusal(() -> service.issue(AGENT, priced.id(), ANY)).code())
                .isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(refusal(() -> service.price(AGENT, draft.id(), ANY)).code())
                .isEqualTo(ErrorCode.PRODUCT_NOT_SELLABLE);
        assertThat(as(() -> service.find(AGENT, priced.id())).status()).isEqualTo(QuoteStatus.PRICED);
    }

    @Test
    void comparer_les_formules_tarife_chacune_sans_rien_enregistrer() {
        Quote created = as(() -> service.create(AGENT, tiers()));

        List<PlanComparison> plans = as(() -> service.compare(AGENT, created.id()));

        assertThat(plans).extracting(PlanComparison::plan).containsExactly("TIERS", "TIERS_PLUS", "TOUS_RISQUES");
        assertThat(plans.get(0).name().in("fr")).isEqualTo("Tiers");
        assertThat(plans.get(0).price().netPremium()).isEqualByComparingTo("135000");
        assertThat(plans).allSatisfy(plan -> {
            assertThat(plan.error()).isNull();
            assertThat(plan.price().invoice().total()).isPositive();
        });
        assertThat(plans.get(2).price().invoice().total()).isGreaterThan(plans.get(0).price().invoice().total());
        Quote read = as(() -> service.find(AGENT, created.id()));
        assertThat(read.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(read.version()).isEqualTo(created.version());
        assertThat(QuoteFixtures.auditActions(tenant)).hasSize(1);
    }

    @Test
    void abandonner_un_devis_le_termine() {
        Quote issued = issued();

        Quote cancelled = as(() -> service.cancel(BROKER, issued.id(), ANY));

        assertThat(cancelled.status()).isEqualTo(QuoteStatus.CANCELLED);
        assertThat(cancelled.updatedBy()).isEqualTo("courtier");
        assertThat(refusal(() -> service.revise(AGENT, issued.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(as(() -> service.history(AGENT, issued.id())))
                .extracting(com.skyrocket.core.audit.AuditEntry::action)
                .containsExactly("quote.created", "quote.priced", "quote.issued", "quote.cancelled");
    }

    @Test
    void un_role_sans_souscription_est_refuse() {
        Quote created = as(() -> service.create(AGENT, tiers()));

        assertThat(refusal(() -> service.create(DESIGNER, tiers())).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(() -> service.find(DESIGNER, created.id())).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(() -> service.list(DESIGNER, QuoteFilter.ALL, 20, null)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        UUID other = QuoteFixtures.tenant();
        assertThat(catchThrowable(() -> callAs(other, () -> service.find(AGENT, created.id()))))
                .isInstanceOf(BusinessException.class)
                .extracting(thrown -> ((BusinessException) thrown).code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }
}
