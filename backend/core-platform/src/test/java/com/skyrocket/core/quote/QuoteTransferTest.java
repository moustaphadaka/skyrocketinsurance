package com.skyrocket.core.quote;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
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

/** Transmission d'un devis accepté du courtier vers les agents souscripteurs (§5.1 étape 9, §5.2, §5.3). */
class QuoteTransferTest extends IntegrationTest {

    static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Actor AGENT2 = new Actor("sub-agent2", "agent2", Set.of("UNDERWRITER"));
    static final LongConsumer ANY = version -> {};
    static final ClientContext CONTEXT = new ClientContext("203.0.113.9", "Mozilla/5.0");
    static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    QuoteService service;

    @Autowired
    MemoryMessageBox box;

    UUID tenant;
    UUID diallo;
    String phone;

    @BeforeEach
    void client() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        phone = "+22462" + String.valueOf(System.nanoTime()).substring(4, 11);
        QuoteFixtures.phone(tenant, diallo, phone, true, false);
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    /** Devis établi, émis et accepté par code par le courtier. */
    private Quote accepted() {
        Quote created = as(() -> service.create(BROKER, new QuoteInput(diallo, PublishedProducts.AUTO,
                PublishedProducts.AUTO_VERSION, "TIERS", List.of(), QuoteFixtures.tiersConakry(),
                LocalDate.now(ZoneOffset.UTC).plusDays(10))));
        as(() -> service.price(BROKER, created.id(), ANY));
        Quote issued = as(() -> service.issue(BROKER, created.id(), ANY));
        as(() -> service.requestAcceptance(BROKER, issued.id(), MessageChannel.SMS, CONTEXT, ANY));
        Matcher matcher = CODE.matcher(box.to(phone).getFirst().text());
        assertThat(matcher.find()).isTrue();
        return as(() -> service.accept(BROKER, issued.id(), matcher.group(1), CONTEXT, ANY));
    }

    private Quote transferred() {
        Quote accepted = accepted();
        return as(() -> service.transfer(BROKER, accepted.id(), "Client pressé.", ANY));
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    /** Tâches du locataire : type, état, issue, file, personne, exclus, lien. */
    private List<String> tasks() {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect(); ResultSet rs = owner.createStatement().executeQuery(
                "select kind, status, coalesce(outcome, '-'), coalesce(queue, '-'), coalesce(assignee, '-'),"
                        + " array_to_string(excluded_usernames, ','), link from task.task where tenant_id = '" + tenant
                        + "' and kind in ('QUOTE_TRANSFER', 'QUOTE_COMPLEMENT') order by created_at, id")) {
            while (rs.next()) {
                tasks.add(String.join(" ", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), "[" + rs.getString(6) + "]", rs.getString(7)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return tasks;
    }

    private void expire(Quote quote) {
        OwnerDatabase.execute("update quote.quote set valid_until = current_date - 1 where id = '" + quote.id() + "'");
    }

    @Test
    void le_courtier_transmet_un_devis_accepte_a_la_corbeille_des_agents() {
        Quote accepted = accepted();
        assertThat(as(() -> service.allowedActions(BROKER, accepted))).containsExactly("transfer");
        assertThat(as(() -> service.allowedActions(AGENT, accepted))).containsExactly("finalCheck");

        Quote transferred = as(() -> service.transfer(BROKER, accepted.id(), "  Client pressé.  ", ANY));

        assertThat(transferred.status()).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(transferred.version()).isGreaterThan(accepted.version());
        assertThat(transferred.acceptance()).isEqualTo(accepted.acceptance());
        Quote.Transfer transfer = transferred.transfer();
        assertThat(transfer.transferredBy()).isEqualTo("courtier");
        assertThat(transfer.transferredAt()).isNotNull();
        assertThat(transfer.comment()).isEqualTo("Client pressé.");
        assertThat(transfer.exchanges()).isEmpty();
        assertThat(transfer.complementRequested()).isFalse();
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER OPEN - UNDERWRITER - [courtier] /souscription/devis/" + accepted.id());
        assertThat(QuoteFixtures.auditActions(tenant)).contains("quote.transferred:" + accepted.reference());
        assertThat(as(() -> service.allowedActions(AGENT, transferred))).containsExactlyInAnyOrder(
                "requestComplement", "claimTransfer", "rejectTransfer");
        assertThat(as(() -> service.allowedActions(BROKER, transferred))).isEmpty();
        assertThat(as(() -> service.find(AGENT, accepted.id())).transfer()).isEqualTo(transfer);
    }

    @Test
    void un_agent_ne_transmet_pas() {
        Quote accepted = accepted();

        assertThat(refusal(() -> service.transfer(AGENT, accepted.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        BusinessException tooLong = refusal(() -> service.transfer(BROKER, accepted.id(), "x".repeat(1001), ANY));
        assertThat(tooLong.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/comment", "TOO_LONG"));

        assertThat(as(() -> service.find(AGENT, accepted.id())).status()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(tasks()).isEmpty();
        assertThat(QuoteFixtures.auditActions(tenant)).noneMatch(action -> action.startsWith("quote.transferred"));

        Quote transferred = as(() -> service.transfer(BROKER, accepted.id(), null, ANY));
        assertThat(transferred.transfer().comment()).isNull();
        assertThat(refusal(() -> service.transfer(BROKER, accepted.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void l_administrateur_transmet_aussi() {
        Actor admin = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN"));
        Quote accepted = accepted();
        assertThat(as(() -> service.allowedActions(admin, accepted))).containsExactlyInAnyOrder("finalCheck", "transfer");

        Quote transferred = as(() -> service.transfer(admin, accepted.id(), null, ANY));

        assertThat(transferred.status()).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(transferred.transfer().transferredBy()).isEqualTo("adm");
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER OPEN - UNDERWRITER - [adm] /souscription/devis/" + accepted.id());

        Quote asked = as(() -> service.requestComplement(AGENT, accepted.id(), "Carte grise ?", ANY));
        // L'administrateur, qui n'est pas agent souscripteur, n'a que le refus au nom de la souscription (ADR-0049).
        assertThat(as(() -> service.allowedActions(admin, asked)))
                .containsExactlyInAnyOrder("sendComplement", "rejectTransferOnBehalf");
        Quote answered = as(() -> service.sendComplement(admin, accepted.id(), "Jointe.", ANY));
        assertThat(answered.transfer().exchanges()).extracting(Quote.Transfer.Exchange::by)
                .containsExactly("agent", "adm");
    }

    @Test
    void un_devis_expire_ne_se_transmet_pas() {
        Quote accepted = accepted();
        expire(accepted);

        BusinessException expired = refusal(() -> service.transfer(BROKER, accepted.id(), null, ANY));

        assertThat(expired.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(expired.detail().in("fr")).contains("expiré");
        assertThat(tasks()).isEmpty();
    }

    @Test
    void l_agent_demande_un_complement_que_le_courtier_fournit() {
        Quote transferred = transferred();

        BusinessException blank = refusal(() -> service.requestComplement(AGENT, transferred.id(), "  ", ANY));
        assertThat(blank.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/message", "REQUIRED"));
        assertThat(refusal(() -> service.requestComplement(BROKER, transferred.id(), "?", ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(() -> service.sendComplement(BROKER, transferred.id(), "Rien à fournir.", ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        Quote asked = as(() -> service.requestComplement(AGENT, transferred.id(), "Photo de la carte grise ?", ANY));

        assertThat(asked.status()).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(asked.version()).isGreaterThan(transferred.version());
        assertThat(asked.transfer().complementRequested()).isTrue();
        assertThat(asked.transfer().exchanges()).extracting(Quote.Transfer.Exchange::kind,
                Quote.Transfer.Exchange::by, Quote.Transfer.Exchange::message)
                .containsExactly(tuple("REQUEST", "agent", "Photo de la carte grise ?"));
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER OPEN - UNDERWRITER - [courtier] /souscription/devis/" + transferred.id(),
                "QUOTE_COMPLEMENT OPEN - - courtier [] /souscription/devis/" + transferred.id());
        assertThat(as(() -> service.allowedActions(BROKER, asked))).containsExactly("sendComplement");
        assertThat(as(() -> service.allowedActions(AGENT, asked))).containsExactly("rejectTransfer");
        assertThat(refusal(() -> service.sendComplement(AGENT, transferred.id(), "Moi ?", ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        Quote answered = as(() -> service.sendComplement(BROKER, transferred.id(), "Envoyée par courriel.", ANY));

        assertThat(answered.status()).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(answered.transfer().complementRequested()).isFalse();
        assertThat(answered.transfer().exchanges()).extracting(Quote.Transfer.Exchange::kind,
                Quote.Transfer.Exchange::by).containsExactly(tuple("REQUEST", "agent"), tuple("RESPONSE", "courtier"));
        assertThat(answered.transfer().exchanges().getLast().at()).isNotNull();
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER OPEN - UNDERWRITER - [courtier] /souscription/devis/" + transferred.id(),
                "QUOTE_COMPLEMENT COMPLETED PROVIDED - courtier [] /souscription/devis/" + transferred.id());
        assertThat(QuoteFixtures.auditActions(tenant)).contains(
                "quote.complement_requested:" + transferred.reference(),
                "quote.complement_provided:" + transferred.reference());
        assertThat(as(() -> service.allowedActions(AGENT, answered))).containsExactlyInAnyOrder(
                "requestComplement", "claimTransfer", "rejectTransfer");
    }

    @Test
    void pas_de_prise_en_charge_pendant_un_complement() {
        Quote transferred = transferred();
        as(() -> service.requestComplement(AGENT, transferred.id(), "Permis de conduire ?", ANY));

        BusinessException claim = refusal(() -> service.claimTransfer(AGENT2, transferred.id(), null, ANY));
        assertThat(claim.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(claim.detail().in("fr")).contains("complément");
        assertThat(refusal(() -> service.requestComplement(AGENT2, transferred.id(), "Et aussi ?", ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        Quote still = as(() -> service.find(AGENT, transferred.id()));
        assertThat(still.status()).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(still.transfer().exchanges()).hasSize(1);
    }

    @Test
    void l_agent_prend_en_charge_le_dossier() {
        Quote transferred = transferred();
        assertThat(refusal(() -> service.claimTransfer(BROKER, transferred.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        Quote claimed = as(() -> service.claimTransfer(AGENT, transferred.id(), null, ANY));

        assertThat(claimed.status()).isEqualTo(QuoteStatus.READY_TO_BIND);
        assertThat(claimed.transfer().claimedBy()).isEqualTo("agent");
        assertThat(claimed.transfer().claimedAt()).isNotNull();
        assertThat(claimed.transfer().transferredBy()).isEqualTo("courtier");
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER COMPLETED CLAIMED UNDERWRITER - [courtier] /souscription/devis/" + transferred.id());
        assertThat(QuoteFixtures.auditActions(tenant)).contains("quote.transfer_claimed:" + transferred.reference());
        assertThat(as(() -> service.allowedActions(AGENT, claimed))).containsExactly("bind");
        assertThat(as(() -> service.allowedActions(BROKER, claimed))).isEmpty();
        assertThat(refusal(() -> service.claimTransfer(AGENT2, transferred.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void le_refus_motive_ferme_les_taches_et_retire_les_actions() {
        Quote transferred = transferred();
        as(() -> service.requestComplement(AGENT, transferred.id(), "Attestation de l'ancien assureur ?", ANY));
        BusinessException blank = refusal(() -> service.rejectTransfer(AGENT, transferred.id(), " ", null, ANY));
        assertThat(blank.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/reason", "REQUIRED"));
        assertThat(refusal(() -> service.rejectTransfer(BROKER, transferred.id(), "Non.", null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        Quote rejected = as(() -> service.rejectTransfer(AGENT, transferred.id(), "Risque hors délégation.", null, ANY));

        assertThat(rejected.status()).isEqualTo(QuoteStatus.DECLINED);
        assertThat(rejected.transfer().rejectedBy()).isEqualTo("agent");
        assertThat(rejected.transfer().rejectedAt()).isNotNull();
        assertThat(rejected.transfer().reason()).isEqualTo("Risque hors délégation.");
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER COMPLETED REJECTED UNDERWRITER - [courtier] /souscription/devis/" + transferred.id(),
                "QUOTE_COMPLEMENT COMPLETED WITHDRAWN - courtier [] /souscription/devis/" + transferred.id());
        assertThat(QuoteFixtures.auditActions(tenant)).contains("quote.transfer_rejected:" + transferred.reference());
        assertThat(as(() -> service.allowedActions(AGENT, rejected))).isEmpty();
        assertThat(as(() -> service.allowedActions(BROKER, rejected))).isEmpty();
        assertThat(refusal(() -> service.sendComplement(BROKER, transferred.id(), "Trop tard.", ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void deux_prises_en_charge_simultanees_une_seule_reussit() throws Exception {
        Quote transferred = transferred();
        long version = transferred.version();
        LongConsumer sameEtag = current -> {
            if (current != version) {
                throw new IllegalStateException("version " + current);
            }
        };
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Boolean>> attempts = new ArrayList<>();
        for (Actor agent : List.of(AGENT, AGENT2)) {
            attempts.add(() -> {
                start.await();
                try {
                    as(() -> service.claimTransfer(agent, transferred.id(), null, sameEtag));
                    return true;
                } catch (RuntimeException refused) {
                    return false;
                }
            });
        }
        List<Boolean> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (Callable<Boolean> attempt : attempts) {
                futures.add(pool.submit(attempt));
            }
            start.countDown();
            for (Future<Boolean> future : futures) {
                outcomes.add(future.get());
            }
        }

        assertThat(outcomes).containsExactlyInAnyOrder(true, false);
        assertThat(tasks()).singleElement().asString().startsWith("QUOTE_TRANSFER COMPLETED CLAIMED");
        assertThat(QuoteFixtures.auditActions(tenant))
                .filteredOn(action -> action.startsWith("quote.transfer_claimed")).hasSize(1);
    }

    @Test
    void l_auteur_de_la_transmission_ne_la_traite_pas() {
        Actor both = new Actor("sub-double", "double", Set.of("BROKER", "UNDERWRITER"));
        Quote accepted = accepted();
        Quote transferred = as(() -> service.transfer(both, accepted.id(), null, ANY));
        assertThat(as(() -> service.allowedActions(both, transferred))).isEmpty();

        BusinessException own = refusal(() -> service.claimTransfer(both, transferred.id(), null, ANY));

        assertThat(own.code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(own.detail().in("fr")).contains("transmis");
        assertThat(refusal(() -> service.rejectTransfer(both, transferred.id(), "Non.", null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(() -> service.requestComplement(both, transferred.id(), "?", ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(tasks()).containsExactly(
                "QUOTE_TRANSFER OPEN - UNDERWRITER - [double] /souscription/devis/" + transferred.id());
    }

    @Test
    void un_devis_transmis_n_expire_pas() {
        Quote transferred = transferred();
        expire(transferred);

        Quote read = as(() -> service.find(AGENT, transferred.id()));
        assertThat(read.effectiveStatus(LocalDate.now(ZoneOffset.UTC))).isEqualTo(QuoteStatus.TRANSFERRED);
        assertThat(as(() -> service.allowedActions(AGENT, read))).contains("claimTransfer");

        Quote claimed = as(() -> service.claimTransfer(AGENT, transferred.id(), null, ANY));
        assertThat(claimed.effectiveStatus(LocalDate.now(ZoneOffset.UTC))).isEqualTo(QuoteStatus.READY_TO_BIND);
    }
}
