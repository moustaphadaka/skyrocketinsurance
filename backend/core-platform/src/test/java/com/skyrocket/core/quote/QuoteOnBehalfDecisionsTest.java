package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.org.AdminCodeService;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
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
 * Renvois et transmissions décidés par un administrateur au nom de la souscription (ADR-0049) : le recours lève la
 * délégation ou les quatre yeux, garde les contrôles d'état et la version, et prévient la file des souscripteurs.
 */
class QuoteOnBehalfDecisionsTest extends IntegrationTest {

    /** Agent général : renvois de niveau 1. */
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    static final Actor ADMIN = new Actor("sub-awa", "awa", Set.of("TENANT_ADMIN"));
    static final Actor ADMIN_UNDERWRITER = new Actor("sub-awa", "awa", Set.of("TENANT_ADMIN", "UNDERWRITER"));
    static final LongConsumer ANY = version -> {};
    static final ClientContext CONTEXT = new ClientContext("203.0.113.7", "Mozilla/5.0");
    static final String ADMIN_CODE = "48213907";
    static final OnBehalfRequest ON_BEHALF =
            new OnBehalfRequest("Souscripteur du siège absent, dossier urgent", ADMIN_CODE);

    @Autowired
    QuoteService service;

    @Autowired
    AdminCodeService codes;

    UUID tenant;
    UUID diallo;

    @BeforeEach
    void tenantWithRules() {
        tenant = QuoteFixtures.tenantWithRules();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        QuoteFixtures.delegate(tenant, "agent", 10, 1);
        QuoteFixtures.delegate(tenant, "awa", 25, 3);
        as(() -> codes.define(ADMIN, ADMIN_CODE, null));
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private Quote priced(int horsePower, long marketValue) {
        Quote created = as(() -> service.create(AGENT, new QuoteInput(diallo, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.risk(horsePower, marketValue, 0),
                LocalDate.now(ZoneOffset.UTC).plusDays(10))));
        return as(() -> service.price(AGENT, created.id(), ANY));
    }

    /** Devis renvoyé au niveau 2. */
    private Quote referred() {
        Quote referred = priced(7, 200_000_000L);
        assertThat(referred.status()).isEqualTo(QuoteStatus.REFERRED);
        return referred;
    }

    /** Devis émis, accepté au nom du client, puis transmis par {@code by}. */
    private Quote transferred(Actor by) {
        Quote priced = priced(7, 60_000_000L);
        Quote issued = as(() -> service.issue(AGENT, priced.id(), ANY));
        as(() -> service.acceptOnBehalf(ADMIN, issued.id(),
                new OnBehalfRequest("Client en zone sans réseau, accord au guichet", ADMIN_CODE), CONTEXT, ANY));
        return as(() -> service.transfer(by, issued.id(), "Client pressé.", ANY));
    }

    /**
     * L'administrateur est rattaché au siège d'une entité dont la convention ne délègue que les renvois de niveau 1 :
     * son rôle ne suffit plus à arbitrer un renvoi de niveau 2.
     */
    private void boundAdmin() {
        OwnerDatabase.execute(
                """
                insert into org.legal_entity (tenant_id, code, name, country, currency, role) values
                  ('%1$s', 'DIST', 'Distributeur', 'GN', 'GNF', 'DISTRIBUTOR'),
                  ('%1$s', 'CARR', 'Porteur', 'GN', 'GNF', 'CARRIER')
                """.formatted(tenant),
                """
                insert into org.delegation_agreement (tenant_id, code, reference, carrier_id, distributor_id, signed_on,
                                                      commission_percent, remittance_days, bordereau_frequency)
                select '%1$s', 'CONV-1', 'Convention CONV-1', c.id, d.id, date '2026-01-01', 15, 30, 'MONTHLY'
                from org.legal_entity c join org.legal_entity d on d.tenant_id = c.tenant_id and d.code = 'DIST'
                where c.tenant_id = '%1$s' and c.code = 'CARR'
                """.formatted(tenant),
                """
                insert into org.organization (tenant_id, legal_entity_id, code, name, kind)
                select '%1$s', id, 'SIEGE', 'Siège', 'HEAD_OFFICE' from org.legal_entity
                where tenant_id = '%1$s' and code = 'DIST'
                """.formatted(tenant),
                """
                insert into org.user_account (tenant_id, username, organization_id)
                select '%1$s', 'awa', id from org.organization where tenant_id = '%1$s' and code = 'SIEGE'
                """.formatted(tenant),
                """
                insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by,
                                            decided_by, decided_at)
                values ('%s', 'AGREEMENT', 'CONV-1', date '2026-01-01',
                        '{"products": ["AUTO-PART-GN"], "maxSumInsured": null, "maxDiscountPercent": "25",
                          "referralLevel": 1, "canIssue": true, "canCancel": false, "maxClaimPayment": "0"}',
                        'APPROVED', 'adm', 'adm2', now())
                """.formatted(tenant));
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private String audit(String action) {
        return OwnerDatabase.queryForString("select details::text from audit.entry where tenant_id = '" + tenant
                + "' and action = '" + action + "' order by sequence desc limit 1");
    }

    /** Tâches du devis, sans l'avis ouvert aux administrateurs quand le code est défini. */
    private List<String> quoteTasks() {
        return QuoteFixtures.tasks(tenant).stream().filter(task -> task.contains("/souscription/devis/")).toList();
    }

    private int failedAttempts() {
        return OwnerDatabase.queryForInt("select failed_attempts from org.admin_validation_code where tenant_id = '"
                + tenant + "' and username = 'awa'");
    }

    @Test
    void l_administrateur_accorde_un_renvoi_hors_de_sa_delegation() {
        boundAdmin();
        Quote referred = referred();
        assertThat(as(() -> service.allowedActions(ADMIN, referred)))
                .contains("approveReferralOnBehalf", "rejectReferralOnBehalf")
                .doesNotContain("approveReferral", "rejectReferral");
        assertThat(refusal(() -> service.approveReferral(ADMIN, referred.id(), null, null, ANY)).code())
                .isEqualTo(ErrorCode.DELEGATION_EXCEEDED);

        Quote approved = as(() -> service.approveReferral(ADMIN, referred.id(), "Véhicule expertisé.", ON_BEHALF,
                ANY));

        assertThat(approved.status()).isEqualTo(QuoteStatus.PRICED);
        assertThat(approved.referral().decidedBy()).isEqualTo("awa");
        assertThat(audit("quote.referral_approved"))
                .contains("\"onBehalf\": true")
                .contains("\"onBehalfOf\": \"UNDERWRITER\"")
                .contains("\"fourEyesLifted\": false")
                .contains("\"onBehalfReason\": \"Souscripteur du siège absent, dossier urgent\"")
                .doesNotContain(ADMIN_CODE);
        String link = "/souscription/devis/" + referred.id();
        assertThat(quoteTasks()).containsExactly(
                "QUOTE_REFERRAL COMPLETED APPROVED_ON_BEHALF UNDERWRITER " + link,
                "INFORMATION_NOTICE OPEN - UNDERWRITER " + link);
    }

    @Test
    void le_refus_du_renvoi_au_nom_de_ferme_la_tache_en_rejected_on_behalf() {
        boundAdmin();
        Quote referred = referred();

        Quote rejected = as(() -> service.rejectReferral(ADMIN, referred.id(), "Risque trop élevé.", ON_BEHALF, ANY));

        assertThat(rejected.status()).isEqualTo(QuoteStatus.DECLINED);
        assertThat(audit("quote.referral_rejected")).contains("\"onBehalfOf\": \"UNDERWRITER\"");
        assertThat(quoteTasks()).first().asString()
                .startsWith("QUOTE_REFERRAL COMPLETED REJECTED_ON_BEHALF");
    }

    @Test
    void un_arbitre_qui_peut_accorder_n_a_pas_de_recours() {
        Quote referred = referred();
        assertThat(as(() -> service.allowedActions(ADMIN_UNDERWRITER, referred)))
                .contains("approveReferral", "rejectReferral")
                .doesNotContain("approveReferralOnBehalf", "rejectReferralOnBehalf");

        BusinessException forced = refusal(() -> service.approveReferral(ADMIN_UNDERWRITER, referred.id(), null,
                ON_BEHALF, ANY));

        assertThat(forced.code()).isEqualTo(ErrorCode.ON_BEHALF_NOT_NEEDED);
        assertThat(as(() -> service.find(AGENT, referred.id())).status()).isEqualTo(QuoteStatus.REFERRED);
    }

    @Test
    void l_administrateur_auteur_de_la_transmission_la_prend_en_charge_quatre_yeux_leves() {
        Quote transferred = transferred(ADMIN_UNDERWRITER);
        assertThat(as(() -> service.allowedActions(ADMIN_UNDERWRITER, transferred)))
                .contains("claimTransferOnBehalf", "rejectTransferOnBehalf")
                .doesNotContain("claimTransfer", "rejectTransfer");
        assertThat(refusal(() -> service.claimTransfer(ADMIN_UNDERWRITER, transferred.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        Quote claimed = as(() -> service.claimTransfer(ADMIN_UNDERWRITER, transferred.id(), ON_BEHALF, ANY));

        assertThat(claimed.status()).isEqualTo(QuoteStatus.READY_TO_BIND);
        assertThat(audit("quote.transfer_claimed"))
                .contains("\"onBehalfOf\": \"UNDERWRITER\"")
                .contains("\"fourEyesLifted\": true")
                .contains("\"transferredBy\": \"awa\"");
        assertThat(quoteTasks()).anySatisfy(task -> assertThat(task)
                .startsWith("QUOTE_TRANSFER COMPLETED CLAIMED_ON_BEHALF UNDERWRITER"));
        assertThat(quoteTasks()).anySatisfy(task -> assertThat(task)
                .startsWith("INFORMATION_NOTICE OPEN - UNDERWRITER"));
    }

    @Test
    void l_administrateur_sans_role_de_souscripteur_refuse_la_transmission_au_nom_de() {
        Quote transferred = transferred(BROKER);
        assertThat(as(() -> service.allowedActions(ADMIN, transferred)))
                .contains("claimTransferOnBehalf", "rejectTransferOnBehalf");

        Quote rejected = as(() -> service.rejectTransfer(ADMIN, transferred.id(), "Pièces illisibles.", ON_BEHALF,
                ANY));

        assertThat(rejected.status()).isEqualTo(QuoteStatus.DECLINED);
        assertThat(rejected.transfer().rejectedBy()).isEqualTo("awa");
        assertThat(audit("quote.transfer_rejected"))
                .contains("\"reason\": \"Pièces illisibles.\"")
                .contains("\"fourEyesLifted\": false");
        assertThat(quoteTasks()).anySatisfy(task -> assertThat(task)
                .startsWith("QUOTE_TRANSFER COMPLETED REJECTED_ON_BEHALF"));
    }

    @Test
    void un_complement_attendu_empeche_toujours_la_prise_en_charge() {
        Quote transferred = transferred(BROKER);
        as(() -> service.requestComplement(AGENT, transferred.id(), "Carte grise ?", ANY));

        BusinessException pending = refusal(() -> service.claimTransfer(ADMIN, transferred.id(), ON_BEHALF, ANY));

        assertThat(pending.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(as(() -> service.find(AGENT, transferred.id())).status()).isEqualTo(QuoteStatus.TRANSFERRED);
    }

    @Test
    void une_version_perimee_refuse_l_action_sans_compter_d_echec() {
        boundAdmin();
        Quote referred = referred();
        LongConsumer stale = version -> {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of("Version périmée.",
                    "Stale version."));
        };

        BusinessException refused = refusal(() -> service.approveReferral(ADMIN, referred.id(), null, ON_BEHALF,
                stale));

        assertThat(refused.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);
        assertThat(as(() -> service.find(AGENT, referred.id())).status()).isEqualTo(QuoteStatus.REFERRED);
        assertThat(failedAttempts()).isZero();
        assertThat(quoteTasks()).containsExactly(
                "QUOTE_REFERRAL OPEN - UNDERWRITER /souscription/devis/" + referred.id());
    }

    @Test
    void un_souscripteur_ne_voit_pas_l_action_au_nom_de() {
        Quote referred = referred();
        Quote transferred = transferred(BROKER);

        assertThat(as(() -> service.allowedActions(AGENT, referred))).noneMatch(action -> action.endsWith("OnBehalf"));
        assertThat(as(() -> service.allowedActions(AGENT, transferred)))
                .noneMatch(action -> action.endsWith("OnBehalf"));
    }
}
