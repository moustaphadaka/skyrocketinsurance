package com.skyrocket.core.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyRequests.AddressInput;
import com.skyrocket.core.party.PartyRequests.ConsentInput;
import com.skyrocket.core.party.PartyRequests.ContactInput;
import com.skyrocket.core.party.PartyRequests.CreatePartyRequest;
import com.skyrocket.core.party.PartyRequests.PersonInput;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.TooManyRequestsException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Connexion à l'espace client par code à usage unique (§8.8) : même réponse pour un numéro inconnu, code envoyé par
 * le canal préféré, essais comptés, code remplacé, limites de débit, code jamais lisible en base.
 */
class SignInServiceTest extends IntegrationTest {

    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Pattern CODE = Pattern.compile("code (\\d{6})");
    static final String IP = "197.149.1.10";

    @Autowired
    SignInService signIn;

    @Autowired
    PartyService parties;

    @Autowired
    MemoryMessageBox box;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        String code = "PORTAL-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', 'Assurances du Fleuve')"
                .formatted(tenant, code));
    }

    /** Numéro guinéen jamais vu, en E.164. */
    static String phone() {
        return "+22462" + "%07d".formatted(ThreadLocalRandom.current().nextInt(10_000_000));
    }

    Party client(String phone, boolean whatsapp, String channel) {
        return client(new PersonInput("Mariama", "Bah", LocalDate.of(1990, 4, 12), "F"), phone, whatsapp, channel);
    }

    Party client(PersonInput person, String phone, boolean whatsapp, String channel) {
        return TenantContext.callAs(tenant, () -> parties.create(AGENT, new CreatePartyRequest("PERSON", person, null,
                new AddressInput("GN-C-KAL", "Quartier Almamya", new BigDecimal("9.509167"), new BigDecimal("-13.712222"),
                        null),
                List.of(), List.of(new ContactInput("PHONE", phone, true, whatsapp)), "fr", channel,
                List.of(new ConsentInput("DATA_PROCESSING", true, "ASSISTED")), List.of())));
    }

    /** Attend que la recherche du client et l'envoi en arrière-plan aient traité le défi. */
    void resolved(SignInService.Challenge challenge) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            if (OwnerDatabase.queryForInt("select count(*) from portal.sign_in_challenge where id = '%s'"
                    .formatted(challenge.id()) + " and resolved_at is not null") == 1) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("défi " + challenge.id() + " jamais traité");
    }

    String code(String phone) {
        List<MemoryMessageBox.StoredMessage> received = box.to(phone);
        assertThat(received).isNotEmpty();
        Matcher matcher = CODE.matcher(received.getFirst().text());
        assertThat(matcher.find()).as(received.getFirst().text()).isTrue();
        return matcher.group(1);
    }

    String status(SignInService.Challenge challenge) {
        try (var owner = OwnerDatabase.connect();
                var rs = owner.createStatement().executeQuery(
                        "select status from portal.sign_in_challenge where id = '" + challenge.id() + "'")) {
            rs.next();
            return rs.getString(1);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Recule la date de création des défis de ce numéro, pour simuler le temps qui passe. */
    void age(String phone, Duration by) {
        OwnerDatabase.execute(("update portal.sign_in_challenge set created_at = created_at - interval '%d seconds',"
                + " expires_at = expires_at - interval '%d seconds' where phone = '%s'")
                .formatted(by.toSeconds(), by.toSeconds(), phone));
    }

    @Test
    void un_numero_connu_recoit_un_code_par_son_canal_prefere() throws Exception {
        String phone = phone();
        client(phone, true, "WHATSAPP");
        Instant before = Instant.now();

        SignInService.Challenge challenge = signIn.start(tenant, phone.substring(4), IP);
        resolved(challenge);

        MemoryMessageBox.StoredMessage message = box.to(phone).getFirst();
        assertThat(message.channel()).isEqualTo(MessageChannel.WHATSAPP);
        assertThat(message.text()).startsWith("Assurances du Fleuve : code ").contains("espace client");
        assertThat(challenge.expiresAt()).isBetween(before.plus(Duration.ofMinutes(9)), before.plus(Duration.ofMinutes(11)));
        assertThat(challenge.resendAt()).isBetween(before.plusSeconds(55), before.plusSeconds(65));

        String smsOnly = phone();
        client(new PersonInput("Ibrahima", "Sow", LocalDate.of(1978, 11, 3), "M"), smsOnly, false, "WHATSAPP");
        resolved(signIn.start(tenant, smsOnly, IP));
        assertThat(box.to(smsOnly).getFirst().channel()).isEqualTo(MessageChannel.SMS);
    }

    @Test
    void un_numero_inconnu_recoit_la_meme_reponse_sans_message() throws Exception {
        String unknown = phone();
        Instant before = Instant.now();

        SignInService.Challenge challenge = signIn.start(tenant, unknown, IP);
        resolved(challenge);

        assertThat(challenge.id()).isNotNull();
        assertThat(challenge.expiresAt()).isBetween(before.plus(Duration.ofMinutes(9)), before.plus(Duration.ofMinutes(11)));
        assertThat(challenge.resendAt()).isBetween(before.plusSeconds(55), before.plusSeconds(65));
        assertThat(box.to(unknown)).isEmpty();
        assertThatThrownBy(() -> signIn.verify(tenant, challenge.id(), "000000"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_SIGN_IN_CODE));
    }

    @Test
    void le_bon_code_verifie_le_numero() throws Exception {
        String phone = phone();
        Party party = client(phone, false, "SMS");
        SignInService.Challenge challenge = signIn.start(tenant, phone, IP);
        resolved(challenge);
        String code = code(phone);

        SignInService.VerifiedPhone verified = signIn.verify(tenant, challenge.id(), code);

        assertThat(verified.tenantId()).isEqualTo(tenant);
        assertThat(verified.phone()).isEqualTo(phone);
        assertThat(verified.partyIds()).containsExactly(party.id());
        assertThat(status(challenge)).isEqualTo("VERIFIED");
        assertThatThrownBy(() -> signIn.verify(tenant, challenge.id(), code))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_SIGN_IN_CODE));
        assertThatThrownBy(() -> signIn.verify(UUID.randomUUID(), challenge.id(), code))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_SIGN_IN_CODE));
    }

    @Test
    void un_code_faux_compte_un_essai_et_cinq_epuisent_le_defi() throws Exception {
        String phone = phone();
        client(phone, false, "SMS");
        SignInService.Challenge challenge = signIn.start(tenant, phone, IP);
        resolved(challenge);
        String good = code(phone);
        String wrong = good.equals("111111") ? "222222" : "111111";

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThatThrownBy(() -> signIn.verify(tenant, challenge.id(), wrong))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_SIGN_IN_CODE));
        }

        assertThat(status(challenge)).isEqualTo("LOCKED");
        assertThatThrownBy(() -> signIn.verify(tenant, challenge.id(), good))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_SIGN_IN_CODE));
    }

    @Test
    void un_code_perime_donne_409() throws Exception {
        String phone = phone();
        client(phone, false, "SMS");
        SignInService.Challenge challenge = signIn.start(tenant, phone, IP);
        resolved(challenge);
        String code = code(phone);
        age(phone, Duration.ofMinutes(11));

        assertThatThrownBy(() -> signIn.verify(tenant, challenge.id(), code))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.SIGN_IN_CODE_EXPIRED));
    }

    @Test
    void un_nouveau_code_remplace_l_ancien() throws Exception {
        String phone = phone();
        client(phone, false, "SMS");
        SignInService.Challenge first = signIn.start(tenant, phone, IP);
        resolved(first);
        String firstCode = code(phone);
        age(phone, Duration.ofSeconds(61));

        SignInService.Challenge second = signIn.start(tenant, phone, IP);
        resolved(second);
        String secondCode = code(phone);

        assertThat(status(first)).isEqualTo("REPLACED");
        assertThatThrownBy(() -> signIn.verify(tenant, first.id(), firstCode))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_SIGN_IN_CODE));
        assertThat(signIn.verify(tenant, second.id(), secondCode).phone()).isEqualTo(phone);
    }

    @Test
    void soixante_secondes_entre_deux_envois_et_cinq_par_heure() {
        String phone = phone();
        signIn.start(tenant, phone, IP);

        assertThatThrownBy(() -> signIn.start(tenant, phone, IP))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        error -> assertThat(error.retryAfterSeconds()).isBetween(55L, 60L));

        for (int sent = 2; sent <= 5; sent++) {
            age(phone, Duration.ofSeconds(61));
            signIn.start(tenant, phone, IP);
        }
        age(phone, Duration.ofSeconds(61));
        assertThatThrownBy(() -> signIn.start(tenant, phone, IP))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        error -> assertThat(error.retryAfterSeconds()).isBetween(3_000L, 3_600L));
    }

    @Test
    void vingt_demandes_par_heure_par_adresse() {
        for (int request = 0; request < 20; request++) {
            signIn.start(tenant, phone(), "197.149.2.20");
        }

        assertThatThrownBy(() -> signIn.start(tenant, phone(), "197.149.2.20"))
                .isInstanceOf(TooManyRequestsException.class);
        assertThat(signIn.start(tenant, phone(), "197.149.2.21").id()).isNotNull();
    }

    @Test
    void un_numero_illisible_est_refuse() {
        assertThatThrownBy(() -> signIn.start(tenant, "pas un numéro", IP))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void le_code_n_est_jamais_lisible_en_base() throws Exception {
        String phone = phone();
        client(phone, false, "SMS");
        SignInService.Challenge challenge = signIn.start(tenant, phone, IP);
        resolved(challenge);
        String code = code(phone);

        assertThat(OwnerDatabase.queryForInt(("select count(*) from portal.sign_in_challenge where id = '%s'"
                + " and code_hash ~ '^[0-9a-f]{64}$' and position('%s' in code_hash) = 0 and ip_hash <> '%s'")
                .formatted(challenge.id(), code, IP))).isEqualTo(1);
        assertThat(OwnerDatabase.queryForInt(("select count(*) from messaging.message where recipient = '%s'"
                + " and (text like '%%%s%%' or params::text like '%%%s%%')").formatted(phone, code, code))).isZero();
    }

    @Test
    void sans_cle_la_connexion_est_indisponible() {
        PortalCodes codes = new PortalCodes(new PortalProperties(null, null, null, null, null, null, null, null, null));

        assertThatThrownBy(codes::requireAvailable)
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.PORTAL_UNAVAILABLE));
    }
}
