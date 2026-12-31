package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Règles de souscription au devis (§4.2, §5.1 étape 6, §5.2) : renvoi arbitré par un niveau de délégation, exclusion,
 * avertissement, et remise commerciale bornée par la délégation de celui qui tarife (§3.5).
 */
class QuoteRulesTest extends IntegrationTest {

    /** Agent général : remise de 10 % au plus, renvois de niveau 1. */
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    /** Souscripteur du siège : remise de 25 % au plus, renvois de tous niveaux. */
    static final Actor UNDERWRITER = new Actor("sub-souscripteur", "souscripteur", Set.of("UNDERWRITER"));
    /** Courtier sans délégation. */
    static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    static final LongConsumer ANY = version -> {};

    @Autowired
    QuoteService service;

    UUID tenant;
    UUID diallo;
    LocalDate effect;

    @BeforeEach
    void tenantWithRules() {
        tenant = QuoteFixtures.tenantWithRules();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        QuoteFixtures.delegate(tenant, "agent", 10, 1);
        QuoteFixtures.delegate(tenant, "souscripteur", 25, 3);
        effect = LocalDate.now(ZoneOffset.UTC).plusDays(10);
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private QuoteInput input(int horsePower, long marketValue, int discount) {
        return new QuoteInput(diallo, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS", List.of(),
                QuoteFixtures.risk(horsePower, marketValue, discount), effect);
    }

    private Quote priced(Actor actor, int horsePower, long marketValue, int discount) {
        Quote created = as(() -> service.create(actor, input(horsePower, marketValue, discount)));
        return as(() -> service.price(actor, created.id(), ANY));
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static List<String> codes(Quote quote) {
        return quote.rules().stream().map(SalePrice.SaleRule::code).toList();
    }

    @Test
    void une_regle_de_renvoi_met_le_devis_en_attente_et_ouvre_une_tache() {
        Quote referred = priced(AGENT, 7, 200_000_000L, 0);

        assertThat(referred.status()).isEqualTo(QuoteStatus.REFERRED);
        assertThat(referred.price()).isNotNull();
        assertThat(referred.referral().level()).isEqualTo(2);
        assertThat(referred.referral().decidedBy()).isNull();
        assertThat(codes(referred)).containsExactly("VALEUR_ELEVEE", "SANS_ANTIVOL");
        assertThat(QuoteFixtures.tasks(tenant)).containsExactly(
                "QUOTE_REFERRAL OPEN - UNDERWRITER /souscription/devis/" + referred.id());
        assertThat(QuoteFixtures.auditActions(tenant)).endsWith("quote.referred:" + referred.reference());
        assertThat(as(() -> service.allowedActions(AGENT, referred))).containsExactlyInAnyOrder(
                "update", "compare", "cancel");
        assertThat(as(() -> service.allowedActions(UNDERWRITER, referred))).containsExactlyInAnyOrder(
                "update", "compare", "cancel", "approveReferral", "rejectReferral");
    }

    @Test
    void un_arbitre_sans_le_niveau_est_refuse() {
        Quote referred = priced(AGENT, 7, 200_000_000L, 0);

        BusinessException beyond = refusal(() -> service.approveReferral(AGENT, referred.id(), null, null, ANY));
        assertThat(beyond.code()).isEqualTo(ErrorCode.DELEGATION_EXCEEDED);
        assertThat(beyond.detail().in("fr")).contains("niveau 2");

        BusinessException broker = refusal(() -> service.rejectReferral(BROKER, referred.id(), "Non", null, ANY));
        assertThat(broker.code()).isEqualTo(ErrorCode.ACCESS_DENIED);

        assertThat(as(() -> service.find(AGENT, referred.id())).status()).isEqualTo(QuoteStatus.REFERRED);
        assertThat(QuoteFixtures.tasks(tenant)).singleElement().asString().startsWith("QUOTE_REFERRAL OPEN");
    }

    @Test
    void accorder_le_renvoi_rend_le_devis_emettable() {
        Quote referred = priced(AGENT, 7, 200_000_000L, 0);

        Quote approved = as(() -> service.approveReferral(UNDERWRITER, referred.id(), " Véhicule expertisé. ", null, ANY));

        assertThat(approved.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(approved.referral().level()).isEqualTo(2);
        assertThat(approved.referral().decidedBy()).isEqualTo("souscripteur");
        assertThat(approved.referral().decidedAt()).isNotNull();
        assertThat(approved.referral().comment()).isEqualTo("Véhicule expertisé.");
        assertThat(QuoteFixtures.tasks(tenant)).containsExactly(
                "QUOTE_REFERRAL COMPLETED APPROVED UNDERWRITER /souscription/devis/" + referred.id());
        assertThat(QuoteFixtures.auditActions(tenant)).endsWith("quote.referral_approved:" + referred.reference());

        Quote repriced = as(() -> service.price(AGENT, referred.id(), ANY));
        assertThat(repriced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(repriced.referral().decidedBy()).isEqualTo("souscripteur");

        Quote issued = as(() -> service.issue(AGENT, referred.id(), ANY));
        assertThat(issued.status()).isEqualTo(QuoteStatus.ISSUED);
        assertThat(issued.referral().decidedBy()).isEqualTo("souscripteur");
        assertThat(QuoteFixtures.tasks(tenant)).hasSize(1);
    }

    @Test
    void refuser_le_renvoi_demande_un_motif_et_termine_le_devis() {
        Quote referred = priced(AGENT, 7, 200_000_000L, 0);

        BusinessException blank = refusal(() -> service.rejectReferral(UNDERWRITER, referred.id(), "  ", null, ANY));
        assertThat(blank.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(blank.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/comment", "REQUIRED"));

        Quote declined = as(() -> service.rejectReferral(UNDERWRITER, referred.id(), "Risque trop élevé.", null, ANY));

        assertThat(declined.status()).isEqualTo(QuoteStatus.DECLINED);
        assertThat(declined.referral().decidedBy()).isEqualTo("souscripteur");
        assertThat(declined.referral().comment()).isEqualTo("Risque trop élevé.");
        assertThat(QuoteFixtures.tasks(tenant)).singleElement().asString()
                .startsWith("QUOTE_REFERRAL COMPLETED REJECTED");
        assertThat(QuoteFixtures.auditActions(tenant)).endsWith("quote.referral_rejected:" + referred.reference());
        assertThat(as(() -> service.allowedActions(UNDERWRITER, declined))).isEmpty();

        BusinessException closed = refusal(() -> service.update(AGENT, referred.id(), input(7, 100_000_000L, 0), ANY));
        assertThat(closed.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(closed.detail().in("fr")).contains("refusé");
    }

    @Test
    void modifier_un_devis_renvoye_ferme_sa_tache() {
        Quote referred = priced(AGENT, 7, 200_000_000L, 0);

        Quote changed = as(() -> service.update(AGENT, referred.id(), input(7, 100_000_000L, 0), ANY));

        assertThat(changed.status()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(changed.price()).isNull();
        assertThat(changed.referral()).isNull();
        assertThat(QuoteFixtures.tasks(tenant)).singleElement().asString()
                .startsWith("QUOTE_REFERRAL COMPLETED WITHDRAWN");

        Quote priced = as(() -> service.price(AGENT, referred.id(), ANY));
        assertThat(priced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(priced.referral()).isNull();
    }

    @Test
    void une_exclusion_refuse_le_devis_mais_la_saisie_se_corrige() {
        Quote declined = priced(AGENT, 45, 200_000_000L, 0);

        assertThat(declined.status()).isEqualTo(QuoteStatus.DECLINED);
        assertThat(declined.price()).isNotNull();
        assertThat(declined.referral()).isNull();
        assertThat(codes(declined)).containsExactly("VALEUR_ELEVEE", "PUISSANCE_HORS_CIBLE", "SANS_ANTIVOL");
        assertThat(QuoteFixtures.tasks(tenant)).isEmpty();
        assertThat(QuoteFixtures.auditActions(tenant)).endsWith("quote.declined:" + declined.reference());
        assertThat(as(() -> service.allowedActions(AGENT, declined))).containsExactlyInAnyOrder("update", "compare");
        assertThat(refusal(() -> service.issue(AGENT, declined.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        Quote corrected = as(() -> service.update(AGENT, declined.id(), input(7, 20_000_000L, 0), ANY));
        assertThat(corrected.status()).isEqualTo(QuoteStatus.DRAFT);
        Quote priced = as(() -> service.price(AGENT, declined.id(), ANY));
        assertThat(priced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(priced.rules()).isEmpty();
    }

    @Test
    void une_remise_au_dela_de_la_delegation_est_refusee_sous_sa_variable() {
        Quote created = as(() -> service.create(AGENT, input(7, 5_000_000L, -12)));

        BusinessException beyond = refusal(() -> service.price(AGENT, created.id(), ANY));

        assertThat(beyond.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(beyond.violations()).singleElement().satisfies(violation -> {
            assertThat(violation.pointer()).isEqualTo("/inputs/remise");
            assertThat(violation.code()).isEqualTo("DISCOUNT_ABOVE_DELEGATION");
            assertThat(violation.message().in("fr")).contains("10");
        });
        assertThat(as(() -> service.find(AGENT, created.id())).status()).isEqualTo(QuoteStatus.DRAFT);

        Quote withinLimit = as(() -> service.update(AGENT, created.id(), input(7, 5_000_000L, -10), ANY));
        assertThat(as(() -> service.price(AGENT, withinLimit.id(), ANY)).status()).isEqualTo(QuoteStatus.PRICED);

        Quote brokers = as(() -> service.create(BROKER, input(7, 5_000_000L, -5)));
        assertThat(refusal(() -> service.price(BROKER, brokers.id(), ANY)).violations())
                .extracting(FieldViolation::pointer).containsExactly("/inputs/remise");
        Quote noDiscount = as(() -> service.update(BROKER, brokers.id(), input(7, 5_000_000L, 0), ANY));
        assertThat(as(() -> service.price(BROKER, noDiscount.id(), ANY)).status()).isEqualTo(QuoteStatus.PRICED);

        Quote seniors = as(() -> service.create(UNDERWRITER, input(7, 5_000_000L, -20)));
        assertThat(as(() -> service.price(UNDERWRITER, seniors.id(), ANY)).status()).isEqualTo(QuoteStatus.PRICED);
    }

    @Test
    void un_avertissement_ne_bloque_pas() {
        Quote priced = priced(AGENT, 7, 60_000_000L, 0);

        assertThat(priced.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(priced.rules()).extracting(SalePrice.SaleRule::code, SalePrice.SaleRule::effect)
                .containsExactly(tuple("SANS_ANTIVOL", "WARNING"));
        assertThat(QuoteFixtures.tasks(tenant)).isEmpty();
        assertThat(as(() -> service.issue(AGENT, priced.id(), ANY)).status()).isEqualTo(QuoteStatus.ISSUED);
    }

    @Test
    void un_devis_renvoye_ne_s_emet_pas() {
        Quote referred = priced(AGENT, 7, 200_000_000L, 0);

        BusinessException issue = refusal(() -> service.issue(AGENT, referred.id(), ANY));
        assertThat(issue.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issue.detail().in("fr")).contains("renvoyé pour arbitrage");
        assertThat(refusal(() -> service.price(AGENT, referred.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        Quote cancelled = as(() -> service.cancel(AGENT, referred.id(), ANY));
        assertThat(cancelled.status()).isEqualTo(QuoteStatus.CANCELLED);
        assertThat(QuoteFixtures.tasks(tenant)).singleElement().asString()
                .startsWith("QUOTE_REFERRAL COMPLETED CANCELLED");
    }
}
