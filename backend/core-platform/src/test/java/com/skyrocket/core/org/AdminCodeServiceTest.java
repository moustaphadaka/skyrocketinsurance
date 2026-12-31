package com.skyrocket.core.org;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Code personnel de validation de l'administrateur : seule son empreinte est conservée, cinq codes faux le bloquent
 * quinze minutes, un autre administrateur le remet à zéro.
 */
class AdminCodeServiceTest extends IntegrationTest {

    static final Actor ADMIN = new Actor("sub-awa", "awa", Set.of("TENANT_ADMIN"));
    static final Actor OTHER_ADMIN = new Actor("sub-ibra", "ibra", Set.of("TENANT_ADMIN"));
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final String CODE = "48213907";
    static final String NEW_CODE = "70519364";

    @Autowired
    AdminCodeService codes;

    @Autowired
    TransactionTemplate transactions;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(() -> as(() -> {
            action.run();
            return null;
        }));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private void verify(Actor actor, String code) {
        as(() -> {
            codes.verify(actor, code, "/onBehalf/code");
            return null;
        });
    }

    private static FieldViolation violation(BusinessException refused) {
        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        return refused.violations().getFirst();
    }

    private String column(String column) {
        return OwnerDatabase.queryForString("select " + column + "::text from org.admin_validation_code"
                + " where tenant_id = '" + tenant + "' and username = 'awa'");
    }

    @Test
    void un_administrateur_definit_son_code_et_seule_l_empreinte_est_conservee() {
        AdminCodeStatus status = as(() -> codes.define(ADMIN, CODE, null));

        assertThat(status.defined()).isTrue();
        assertThat(status.lockedUntil()).isNull();
        assertThat(as(() -> codes.status(ADMIN)).defined()).isTrue();
        String hash = column("code_hash");
        assertThat(hash).startsWith("$2").doesNotContain(CODE);
        assertThat(as(() -> codes.status(OTHER_ADMIN)).defined()).isFalse();
    }

    @Test
    void un_code_mal_forme_ou_trivial_est_refuse() {
        for (String malformed : List.of("12345", "12a456", "1234567890123")) {
            FieldViolation violation = violation(refusal(() -> codes.define(ADMIN, malformed, null)));
            assertThat(violation.pointer()).isEqualTo("/code");
            assertThat(violation.code()).isEqualTo("INVALID_FORMAT");
        }
        for (String weak : List.of("111111", "123456", "987654", "0123456789")) {
            FieldViolation violation = violation(refusal(() -> codes.define(ADMIN, weak, null)));
            assertThat(violation.pointer()).isEqualTo("/code");
            assertThat(violation.code()).isEqualTo("WEAK_CODE");
        }
        assertThat(as(() -> codes.status(ADMIN)).defined()).isFalse();
    }

    @Test
    void changer_son_code_exige_le_code_actuel() {
        as(() -> codes.define(ADMIN, CODE, null));

        FieldViolation missing = violation(refusal(() -> codes.define(ADMIN, NEW_CODE, null)));
        assertThat(missing.pointer()).isEqualTo("/currentCode");
        assertThat(missing.code()).isEqualTo("REQUIRED");

        FieldViolation wrong = violation(refusal(() -> codes.define(ADMIN, NEW_CODE, "11112222")));
        assertThat(wrong.pointer()).isEqualTo("/currentCode");
        assertThat(wrong.code()).isEqualTo("INVALID_CODE");
        assertThat(wrong.message().in("fr")).isEqualTo("Code incorrect : encore 4 essais.");

        as(() -> codes.define(ADMIN, NEW_CODE, CODE));
        assertThatCode(() -> verify(ADMIN, NEW_CODE)).doesNotThrowAnyException();
        FieldViolation old = violation(refusal(() -> codes.verify(ADMIN, CODE, "/onBehalf/code")));
        assertThat(old.pointer()).isEqualTo("/onBehalf/code");
        assertThat(old.code()).isEqualTo("INVALID_CODE");
    }

    @Test
    void cinq_codes_faux_bloquent_le_code_quinze_minutes() {
        as(() -> codes.define(ADMIN, CODE, null));

        for (int attempt = 1; attempt <= 4; attempt++) {
            FieldViolation violation = violation(refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code")));
            assertThat(violation.pointer()).isEqualTo("/onBehalf/code");
            assertThat(violation.code()).isEqualTo("INVALID_CODE");
            int left = 5 - attempt;
            assertThat(violation.message().in("fr"))
                    .isEqualTo("Code incorrect : encore " + left + (left > 1 ? " essais." : " essai."));
        }
        Instant before = Instant.now();
        BusinessException fifth = refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code"));
        assertThat(fifth.code()).isEqualTo(ErrorCode.ADMIN_CODE_LOCKED);

        Instant lockedUntil = as(() -> codes.status(ADMIN)).lockedUntil();
        assertThat(lockedUntil).isBetween(before.plus(Duration.ofMinutes(14)), before.plus(Duration.ofMinutes(16)));
        BusinessException stillLocked = refusal(() -> codes.verify(ADMIN, CODE, "/onBehalf/code"));
        assertThat(stillLocked.code()).isEqualTo(ErrorCode.ADMIN_CODE_LOCKED);
        assertThat(stillLocked.detail().in("fr")).doesNotContain(CODE);
    }

    @Test
    void des_essais_simultanes_ne_comptent_pas_plus_de_cinq_codes_evalues() throws Exception {
        as(() -> codes.define(ADMIN, CODE, null));
        int attempts = 10;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ErrorCode>> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(attempts)) {
            for (int i = 0; i < attempts; i++) {
                outcomes.add(pool.submit(() -> {
                    start.await();
                    return refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code")).code();
                }));
            }
            start.countDown();
            for (Future<ErrorCode> outcome : outcomes) {
                assertThat(outcome.get()).isIn(ErrorCode.VALIDATION_FAILED, ErrorCode.ADMIN_CODE_LOCKED);
            }
        }

        int evaluated = Integer.parseInt(OwnerDatabase.queryForString("select count(*)::text from audit.entry"
                + " where tenant_id = '" + tenant + "' and action = 'admin_code.failed'"));
        assertThat(evaluated).isLessThanOrEqualTo(5);
        assertThat(as(() -> codes.status(ADMIN)).lockedUntil()).isNotNull();
    }

    @Test
    void un_bon_code_remet_le_compteur_a_zero() {
        as(() -> codes.define(ADMIN, CODE, null));
        refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code"));
        refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code"));
        verify(ADMIN, CODE);

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code")).code())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        assertThat(column("failed_attempts")).isEqualTo("4");
    }

    @Test
    void un_echec_est_compte_meme_si_la_transaction_appelante_est_annulee() {
        as(() -> codes.define(ADMIN, CODE, null));

        Throwable thrown = catchThrowable(() -> as(() -> transactions.execute(status -> {
            status.setRollbackOnly();
            codes.verify(ADMIN, "11112222", "/onBehalf/code");
            return null;
        })));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(column("failed_attempts")).isEqualTo("1");
    }

    @Test
    void un_autre_administrateur_remet_le_code_a_zero_mais_pas_le_sien() throws SQLException {
        as(() -> codes.define(ADMIN, CODE, null));

        BusinessException self = refusal(() -> codes.reset(ADMIN, "awa"));
        assertThat(self.code()).isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
        assertThat(as(() -> codes.status(ADMIN)).defined()).isTrue();

        as(() -> {
            codes.reset(OTHER_ADMIN, "awa");
            return null;
        });

        assertThat(as(() -> codes.status(ADMIN)).defined()).isFalse();
        BusinessException notSet = refusal(() -> codes.verify(ADMIN, CODE, "/onBehalf/code"));
        assertThat(notSet.code()).isEqualTo(ErrorCode.ADMIN_CODE_NOT_SET);
        assertThat(tasks()).containsExactly(
                "INFORMATION_NOTICE TENANT_ADMIN [awa] Code de validation de awa défini",
                "INFORMATION_NOTICE TENANT_ADMIN [ibra] Code de validation de awa remis à zéro par ibra");
    }

    @Test
    void un_code_inconnu_ne_se_remet_pas_a_zero() {
        assertThat(refusal(() -> codes.reset(OTHER_ADMIN, "awa")).code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void le_code_n_apparait_dans_aucune_entree_d_audit() throws SQLException {
        as(() -> codes.define(ADMIN, CODE, null));
        refusal(() -> codes.verify(ADMIN, "11112222", "/onBehalf/code"));
        as(() -> codes.define(ADMIN, NEW_CODE, CODE));

        List<String> details = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery("select action || ' ' || details::text"
                        + " from audit.entry where tenant_id = '" + tenant + "' order by sequence")) {
            while (rs.next()) {
                details.add(rs.getString(1));
            }
        }
        assertThat(details).extracting(line -> line.substring(0, line.indexOf(' ')))
                .filteredOn(action -> action.startsWith("admin_code."))
                .containsExactly("admin_code.defined", "admin_code.failed", "admin_code.changed");
        assertThat(details).noneMatch(line -> line.contains(CODE) || line.contains(NEW_CODE)
                || line.contains("11112222"));
    }

    @Test
    void un_non_administrateur_ne_definit_pas_de_code() {
        assertThat(refusal(() -> codes.define(AGENT, CODE, null)).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(() -> codes.status(AGENT)).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    void sans_cle_la_validation_est_indisponible() {
        AdminCodes withoutKey = new AdminCodes(new AdminValidationProperties(null, null, null), null, null, null,
                Clock.systemUTC());

        Throwable thrown = catchThrowable(withoutKey::requireAvailable);

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).code()).isEqualTo(ErrorCode.ADMIN_VALIDATION_UNAVAILABLE);
    }

    /** « type file [exclus] titre », par création. */
    private List<String> tasks() throws SQLException {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select kind, queue, array_to_string(excluded_usernames, ','), title_fr from task.task"
                                + " where tenant_id = '" + tenant + "' order by created_at, id")) {
            while (rs.next()) {
                tasks.add(rs.getString(1) + " " + rs.getString(2) + " [" + rs.getString(3) + "] " + rs.getString(4));
            }
        }
        return tasks;
    }
}
