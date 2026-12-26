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

/** Contrôle final de l'agent qui travaille seul : devis accepté prêt à émettre (§5.1, §5.2). */
class QuoteFinalCheckTest extends IntegrationTest {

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
    void l_agent_fait_le_controle_final_d_un_devis_accepte() {
        Quote accepted = accepted();
        assertThat(as(() -> service.allowedActions(AGENT, accepted))).containsExactly("finalCheck");
        Actor admin = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN"));
        assertThat(as(() -> service.allowedActions(admin, accepted))).containsExactlyInAnyOrder("finalCheck", "transfer");

        Quote ready = as(() -> service.finalCheck(AGENT, accepted.id(), ANY));

        assertThat(ready.status()).isEqualTo(QuoteStatus.READY_TO_BIND);
        assertThat(ready.version()).isGreaterThan(accepted.version());
        assertThat(ready.transfer()).isNull();
        assertThat(ready.acceptance()).isEqualTo(accepted.acceptance());
        assertThat(ready.updatedBy()).isEqualTo("agent");
        assertThat(QuoteFixtures.auditActions(tenant)).contains("quote.final_checked:" + accepted.reference());
        assertThat(as(() -> service.allowedActions(AGENT, ready))).containsExactly("bind");
        assertThat(refusal(() -> service.finalCheck(AGENT, accepted.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void le_courtier_n_a_pas_le_controle_final() {
        Quote accepted = accepted();

        assertThat(as(() -> service.allowedActions(BROKER, accepted))).containsExactly("transfer");
        assertThat(refusal(() -> service.finalCheck(BROKER, accepted.id(), ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(as(() -> service.find(AGENT, accepted.id())).status()).isEqualTo(QuoteStatus.ACCEPTED);
    }

    @Test
    void un_devis_accepte_expire_refuse_le_controle_final() {
        Quote accepted = accepted();
        expire(accepted);

        assertThat(refusal(() -> service.finalCheck(AGENT, accepted.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(QuoteFixtures.auditActions(tenant)).doesNotContain("quote.final_checked:" + accepted.reference());
    }
}
