package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.evidence.EvidenceDocument;
import com.skyrocket.core.evidence.EvidenceFile;
import com.skyrocket.core.evidence.EvidenceStep;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.TooManyRequestsException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Acceptation d'un devis émis par code à usage unique (§5.1 étape 8, §5.5) et dossier de preuve (R4). */
class QuoteAcceptanceTest extends IntegrationTest {

    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final LongConsumer ANY = version -> {};
    static final ClientContext CONTEXT = new ClientContext("203.0.113.7", "Mozilla/5.0 (Linux; Android 14)");
    static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    QuoteService service;

    @Autowired
    MemoryMessageBox box;

    UUID tenant;
    UUID diallo;
    String phone;
    String whatsapp;

    @BeforeEach
    void issuedQuoteClient() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        String suffix = String.valueOf(System.nanoTime()).substring(4, 11);
        phone = "+22462" + suffix;
        whatsapp = "+22466" + suffix;
        QuoteFixtures.phone(tenant, diallo, phone, true, false);
        QuoteFixtures.phone(tenant, diallo, whatsapp, false, true);
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private Quote issued() {
        Quote created = as(() -> service.create(AGENT, new QuoteInput(diallo, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.tiersConakry(),
                LocalDate.now(ZoneOffset.UTC).plusDays(10))));
        as(() -> service.price(AGENT, created.id(), ANY));
        return as(() -> service.issue(AGENT, created.id(), ANY));
    }

    private Quote request(Quote quote, MessageChannel channel) {
        return as(() -> service.requestAcceptance(AGENT, quote.id(), channel, CONTEXT, ANY));
    }

    private Quote accept(Quote quote, String code) {
        return as(() -> service.accept(AGENT, quote.id(), code, CONTEXT, ANY));
    }

    /** Dernier code reçu par le destinataire. */
    private String lastCode(String recipient) {
        List<MemoryMessageBox.StoredMessage> received = box.to(recipient);
        assertThat(received).isNotEmpty();
        Matcher matcher = CODE.matcher(received.getFirst().text());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private EvidenceFile evidence(Quote quote) {
        return as(() -> service.evidence(AGENT, quote.id()));
    }

    private void ageLastCode(Quote quote, String interval) {
        OwnerDatabase.execute("update quote.acceptance_code set sent_at = sent_at - interval '" + interval + "',"
                + " expires_at = expires_at - interval '" + interval + "' where quote_id = '" + quote.id() + "'");
    }

    @Test
    void la_demande_envoie_un_code_au_telephone_du_client() {
        Quote quote = issued();

        Quote requested = request(quote, MessageChannel.SMS);

        assertThat(requested.version()).isGreaterThan(quote.version());
        MemoryMessageBox.StoredMessage message = box.to(phone).getFirst();
        assertThat(message.channel()).isEqualTo(MessageChannel.SMS);
        assertThat(message.text()).startsWith("SkyRocket : votre code ")
                .contains("vaut acceptation du devis " + quote.reference())
                .contains("prime TTC")
                .contains("Valable 10 min.");
        QuoteService.PendingAcceptance pending = as(() -> service.pendingAcceptance(requested)).orElseThrow();
        assertThat(pending.channel()).isEqualTo(MessageChannel.SMS);
        assertThat(pending.recipient()).isEqualTo(phone);
        assertThat(pending.attemptsLeft()).isEqualTo(5);
        assertThat(pending.expiresAt()).isAfter(pending.sentAt());
        assertThat(pending.resendAfter()).isEqualTo(pending.sentAt().plusSeconds(60));
        assertThat(as(() -> service.allowedActions(AGENT, requested))).contains("requestAcceptance", "accept");
        assertThat(evidence(requested).steps()).extracting(EvidenceStep::step)
                .containsExactly("DOCUMENTS_PRESENTED", "CODE_SENT");
    }

    @Test
    void le_bon_code_accepte_le_devis_et_complete_le_dossier() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);

        Quote accepted = accept(quote, lastCode(phone));

        assertThat(accepted.status()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(accepted.acceptance().channel()).isEqualTo("SMS");
        assertThat(accepted.acceptance().recipient()).isEqualTo(phone);
        assertThat(accepted.acceptance().acceptedBy()).isEqualTo("agent");
        assertThat(accepted.acceptance().acceptedAt()).isAfterOrEqualTo(accepted.acceptance().codeSentAt());
        assertThat(as(() -> service.allowedActions(AGENT, accepted))).containsExactly("finalCheck");
        assertThat(as(() -> service.pendingAcceptance(accepted))).isEmpty();
        EvidenceFile file = evidence(accepted);
        assertThat(file.steps()).extracting(EvidenceStep::step)
                .containsExactly("DOCUMENTS_PRESENTED", "CODE_SENT", "CONSENT_GIVEN");
        assertThat(file.integrity().verified()).isTrue();
        EvidenceStep presented = file.steps().getFirst();
        assertThat(presented.documents()).extracting(EvidenceDocument::kind)
                .containsExactly("QUOTE", "DECLARATION", "PRODUCT_TERMS");
        assertThat(presented.documents()).allSatisfy(document -> assertThat(document.sha256()).matches("[0-9a-f]{64}"));
        assertThat(presented.ip()).isEqualTo("203.0.113.7");
        assertThat(presented.userAgent()).isEqualTo("Mozilla/5.0 (Linux; Android 14)");
        EvidenceStep consent = file.steps().getLast();
        assertThat(consent.details()).containsEntry("channel", "SMS").containsEntry("recipient", phone)
                .containsEntry("partyName", "Mamadou DIALLO");
        assertThat(QuoteFixtures.auditActions(tenant)).contains(
                "quote.acceptance_requested:" + quote.reference(), "quote.accepted:" + quote.reference());
    }

    @Test
    void un_code_faux_compte_un_essai_et_le_cinquieme_verrouille() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String good = lastCode(phone);

        for (int attempt = 1; attempt <= 4; attempt++) {
            BusinessException refused = refusal(() -> accept(quote, wrong(good)));
            assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            FieldViolation violation = refused.violations().getFirst();
            assertThat(violation.pointer()).isEqualTo("/code");
            assertThat(violation.code()).isEqualTo("INVALID_CODE");
            assertThat(violation.message().in("fr")).isEqualTo("Code incorrect : encore " + (5 - attempt)
                    + (5 - attempt > 1 ? " essais." : " essai."));
        }
        assertThat(as(() -> service.pendingAcceptance(as(() -> service.find(AGENT, quote.id())))).orElseThrow()
                .attemptsLeft()).isEqualTo(1);
        BusinessException fifth = refusal(() -> accept(quote, wrong(good)));
        assertThat(fifth.violations().getFirst().message().in("fr"))
                .isEqualTo("Code incorrect : demandez un nouveau code.");

        BusinessException locked = refusal(() -> accept(quote, good));
        assertThat(locked.code()).isEqualTo(ErrorCode.ACCEPTANCE_CODE_EXPIRED);
        assertThat(QuoteFixtures.auditActions(tenant).stream().filter(a -> a.startsWith("quote.acceptance_failed")))
                .hasSize(5);
    }

    @Test
    void une_nouvelle_demande_remplace_l_ancien_code() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String first = lastCode(phone);
        ageLastCode(quote, "2 minutes");

        request(quote, MessageChannel.SMS);
        String second = lastCode(phone);

        if (!first.equals(second)) {
            assertThat(refusal(() -> accept(quote, first)).code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        assertThat(accept(quote, second).status()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(evidence(quote).steps()).extracting(EvidenceStep::step)
                .containsExactly("DOCUMENTS_PRESENTED", "CODE_SENT", "CODE_SENT", "CONSENT_GIVEN");
    }

    @Test
    void un_code_ne_sert_qu_une_fois() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String code = lastCode(phone);
        accept(quote, code);

        BusinessException replay = refusal(() -> accept(quote, code));

        assertThat(replay.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(evidence(quote).steps()).extracting(EvidenceStep::step).containsOnlyOnce("CONSENT_GIVEN");
    }

    @Test
    void un_code_expire_est_refuse() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String code = lastCode(phone);
        ageLastCode(quote, "11 minutes");

        BusinessException expired = refusal(() -> accept(quote, code));

        assertThat(expired.code()).isEqualTo(ErrorCode.ACCEPTANCE_CODE_EXPIRED);
        assertThat(expired.detail().in("fr")).contains("demandez un nouveau code");
        assertThat(as(() -> service.pendingAcceptance(as(() -> service.find(AGENT, quote.id()))))).isEmpty();
    }

    @Test
    void un_nouveau_code_attend_une_minute_et_trois_par_heure() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);

        BusinessException tooSoon = refusal(() -> request(quote, MessageChannel.SMS));
        assertThat(tooSoon.code()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
        assertThat(((TooManyRequestsException) tooSoon).retryAfterSeconds()).isBetween(1L, 60L);

        ageLastCode(quote, "2 minutes");
        request(quote, MessageChannel.SMS);
        ageLastCode(quote, "2 minutes");
        request(quote, MessageChannel.SMS);
        ageLastCode(quote, "2 minutes");

        BusinessException fourth = refusal(() -> request(quote, MessageChannel.SMS));
        assertThat(fourth.code()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
        assertThat(((TooManyRequestsException) fourth).retryAfterSeconds()).isBetween(3000L, 3600L);
        assertThat(box.to(phone)).hasSize(3);
    }

    @Test
    void whatsapp_exige_un_telephone_whatsapp() {
        Quote quote = issued();
        request(quote, MessageChannel.WHATSAPP);
        assertThat(box.to(whatsapp).getFirst().channel()).isEqualTo(MessageChannel.WHATSAPP);

        UUID barry = QuoteFixtures.party(tenant, "Aïssatou", "Barry");
        String barryPhone = "+22462" + String.valueOf(System.nanoTime()).substring(4, 11);
        QuoteFixtures.phone(tenant, barry, barryPhone, true, false);
        Quote created = as(() -> service.create(AGENT, new QuoteInput(barry, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.tiersConakry(),
                LocalDate.now(ZoneOffset.UTC).plusDays(10))));
        as(() -> service.price(AGENT, created.id(), ANY));
        Quote other = as(() -> service.issue(AGENT, created.id(), ANY));

        assertThat(as(() -> service.acceptanceChannels(AGENT, other))).containsExactly(MessageChannel.SMS);
        BusinessException refused = refusal(() -> request(other, MessageChannel.WHATSAPP));
        assertThat(refused.code()).isEqualTo(ErrorCode.CONTACT_CHANNEL_UNAVAILABLE);
    }

    @Test
    void seul_un_devis_emis_et_valable_se_fait_accepter() {
        Quote draft = as(() -> service.create(AGENT, new QuoteInput(diallo, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.tiersConakry(),
                LocalDate.now(ZoneOffset.UTC).plusDays(10))));
        assertThat(refusal(() -> request(draft, MessageChannel.SMS)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String code = lastCode(phone);
        OwnerDatabase.execute("update quote.quote set valid_until = current_date - 1 where id = '" + quote.id() + "'");

        BusinessException expired = refusal(() -> accept(quote, code));
        assertThat(expired.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(expired.detail().in("fr")).contains("expiré");
        assertThat(refusal(() -> accept(quote, "12a456")).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void un_code_mal_forme_est_refuse_sans_compter_d_essai() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);

        BusinessException malformed = refusal(() -> accept(quote, "12a456"));

        assertThat(malformed.violations().getFirst().pointer()).isEqualTo("/code");
        assertThat(malformed.violations().getFirst().code()).isEqualTo("INVALID_VALUE");
        assertThat(as(() -> service.pendingAcceptance(as(() -> service.find(AGENT, quote.id())))).orElseThrow()
                .attemptsLeft()).isEqualTo(5);
    }

    @Test
    void le_code_n_apparait_ni_dans_l_audit_ni_dans_le_dossier() {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String code = lastCode(phone);
        refusal(() -> accept(quote, wrong(code)));
        accept(quote, code);

        assertThat(ownerText("select details::text from audit.entry where tenant_id = '" + tenant + "'"))
                .noneMatch(text -> text.contains(code));
        assertThat(ownerText("select documents::text || details::text from evidence.step where tenant_id = '" + tenant
                + "'")).noneMatch(text -> text.contains(code));
        assertThat(ownerText("select code_hash from quote.acceptance_code where quote_id = '" + quote.id() + "'"))
                .allSatisfy(hash -> assertThat(hash).matches("[0-9a-f]{64}"));
    }

    @Test
    void deux_acceptations_simultanees_n_en_font_qu_une() throws Exception {
        Quote quote = issued();
        request(quote, MessageChannel.SMS);
        String code = lastCode(phone);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> attempt = () -> {
            start.await();
            try {
                accept(quote, code);
                return true;
            } catch (BusinessException refused) {
                return false;
            }
        };
        List<Boolean> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = pool.submit(attempt);
            Future<Boolean> second = pool.submit(attempt);
            start.countDown();
            outcomes.add(first.get());
            outcomes.add(second.get());
        }

        assertThat(outcomes).containsExactlyInAnyOrder(true, false);
        assertThat(evidence(quote).steps()).extracting(EvidenceStep::step).containsOnlyOnce("CONSENT_GIVEN");
    }

    private static List<String> ownerText(String sql) {
        List<String> values = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect(); ResultSet rs = owner.createStatement().executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return values;
    }
}
