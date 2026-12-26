package com.skyrocket.core.notification;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.docai.DocaiWorker;
import com.skyrocket.core.docai.DocumentPieces;
import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.Specimens;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteInput;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Notifications au client (§8.7) : devis émis, pièce refusée, paiement reçu, contrat émis, par WhatsApp ou SMS. */
class ClientNotificationsTest extends IntegrationTest {

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    PolicyService policies;

    @Autowired
    DocumentPieces pieces;

    @Autowired
    DocaiWorker worker;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    JdbcClient jdbc;

    private BillingFixtures fixtures;

    /** Message enregistré : modèle, canal, texte, client et objet. */
    record Sent(String template, MessageChannel channel, String text, UUID partyId, UUID subjectId) {}

    @BeforeEach
    void client() {
        fixtures = BillingFixtures.withBank(quotes, box);
    }

    private Quote issued(UUID party) {
        QuoteInput input = new QuoteInput(party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION, "TIERS",
                List.of(), QuoteFixtures.tiersConakry(), LocalDate.now(ZoneOffset.UTC).plusDays(10));
        Quote created = fixtures.as(() -> quotes.create(AGENT, input));
        fixtures.as(() -> quotes.price(AGENT, created.id(), ANY));
        return fixtures.as(() -> quotes.issue(AGENT, created.id(), ANY));
    }

    private List<Sent> sent(String template) {
        return TenantContext.callAs(fixtures.tenant, () -> jdbc.sql("""
                        select template, channel, text, party_id, subject_id from messaging.message
                        where template = :template order by created_at""")
                .param("template", template)
                .query((rs, n) -> new Sent(rs.getString("template"), MessageChannel.valueOf(rs.getString("channel")),
                        rs.getString("text"), rs.getObject("party_id", UUID.class),
                        rs.getObject("subject_id", UUID.class)))
                .list());
    }

    private void whatsapp() {
        OwnerDatabase.execute("update party.contact set whatsapp = true where party_id = '%s'".formatted(fixtures.party));
    }

    private void prefer(String column, String value) {
        OwnerDatabase.execute("update party.party set %s = '%s' where id = '%s'".formatted(column, value,
                fixtures.party));
    }

    @Test
    void l_emission_du_devis_notifie_le_client_sur_whatsapp() {
        whatsapp();
        Quote quote = issued(fixtures.party);

        assertThat(sent("QUOTE_ISSUED")).singleElement().satisfies(message -> {
            assertThat(message.channel()).isEqualTo(MessageChannel.WHATSAPP);
            assertThat(message.partyId()).isEqualTo(fixtures.party);
            assertThat(message.subjectId()).isEqualTo(quote.id());
            assertThat(message.text()).startsWith("SkyRocket : votre devis " + quote.reference())
                    .contains("prime TTC").contains(quote.price().currency());
        });
        assertThat(box.to(fixtures.phone)).singleElement()
                .satisfies(stored -> assertThat(stored.channel()).isEqualTo(MessageChannel.WHATSAPP));
    }

    @Test
    void un_client_qui_prefere_le_sms_le_recoit_par_sms() {
        whatsapp();
        prefer("preferred_channel", "SMS");

        issued(fixtures.party);

        assertThat(sent("QUOTE_ISSUED")).singleElement()
                .satisfies(message -> assertThat(message.channel()).isEqualTo(MessageChannel.SMS));
        assertThat(box.to(fixtures.phone)).singleElement()
                .satisfies(stored -> assertThat(stored.channel()).isEqualTo(MessageChannel.SMS));
    }

    @Test
    void le_message_est_dans_la_langue_du_client() {
        prefer("preferred_language", "en");

        Quote quote = issued(fixtures.party);

        assertThat(sent("QUOTE_ISSUED")).singleElement().satisfies(message -> assertThat(message.text())
                .startsWith("SkyRocket: your quote " + quote.reference()).contains("total premium"));
    }

    @Test
    void une_piece_refusee_notifie_le_motif() {
        OwnerDatabase.execute("delete from docai.piece_queue");
        Quote quote = issued(fixtures.party);
        OwnerDatabase.execute("""
                insert into party.consent (tenant_id, party_id, purpose, granted, channel, recorded_by)
                values ('%s', '%s', 'AUTOMATED_DOCUMENT_PROCESSING', true, 'ASSISTED', 'agent')
                """.formatted(fixtures.tenant, fixtures.party));
        fixtures.as(() -> pieces.upload(AGENT, quote.id(), DocumentType.IDENTITY, "cni.png", "image/png",
                Specimens.blurredPng(1200, 760, Specimens.json("IDENTITY", "surname", "DIALLO"))));

        worker.runOnce();

        assertThat(sent("DOCUMENT_REJECTED")).singleElement().satisfies(message -> {
            assertThat(message.subjectId()).isEqualTo(quote.id());
            assertThat(message.partyId()).isEqualTo(fixtures.party);
            assertThat(message.text()).contains("« " + DocumentType.IDENTITY.label().fr() + " »")
                    .contains(quote.reference()).contains("La photo est floue");
        });
    }

    @Test
    void le_paiement_confirme_est_notifie() {
        Quote accepted = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));

        fixtures.as(() -> payments.request(AGENT, accepted.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));

        assertThat(sent("PAYMENT_CONFIRMED")).singleElement().satisfies(message -> {
            assertThat(message.subjectId()).isEqualTo(accepted.id());
            assertThat(message.partyId()).isEqualTo(fixtures.party);
            assertThat(message.text()).contains("paiement de ").contains(accepted.price().currency())
                    .contains(accepted.reference());
        });
    }

    @Test
    void le_contrat_emis_porte_le_lien_de_verification() {
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));

        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        assertThat(sent("POLICY_ISSUED")).singleElement().satisfies(message -> {
            assertThat(message.subjectId()).isEqualTo(policy.id());
            assertThat(message.partyId()).isEqualTo(fixtures.party);
            assertThat(message.text()).contains(policy.number()).contains("/verify/attestations/")
                    .contains("?s=");
        });
    }

    @Test
    void un_client_sans_telephone_n_est_pas_notifie() {
        UUID silent = QuoteFixtures.party(fixtures.tenant, "Fatoumata", "Camara");

        Quote quote = issued(silent);

        assertThat(quote.status().name()).isEqualTo("ISSUED");
        assertThat(sent("QUOTE_ISSUED")).isEmpty();
    }
}
