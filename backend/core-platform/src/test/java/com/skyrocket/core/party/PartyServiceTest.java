package com.skyrocket.core.party;

import com.skyrocket.core.messaging.MessageChannel;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.party.PartyRequests.ConsentInput;
import com.skyrocket.core.party.PartyRequests.ContactInput;
import com.skyrocket.core.party.PartyRequests.CreatePartyRequest;
import com.skyrocket.core.party.PartyRequests.IdentifierInput;
import com.skyrocket.core.party.PartyRequests.PartyInput;
import com.skyrocket.core.party.PartyRequests.PersonInput;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Service des clients (§5.1 étape 1) : création, alerte de doublon, modification, consentements, droits. */
class PartyServiceTest extends IntegrationTest {

    private static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    private static final Actor BROKER = new Actor("sub-courtier", "courtier", Set.of("BROKER"));
    private static final LocalDate BORN = LocalDate.of(1985, 3, 12);

    @Autowired
    PartyService service;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = PartyFixtures.tenant();
    }

    private static PartyInput diallo(String phone, IdentifierInput... identifiers) {
        return new PartyInput("PERSON", new PersonInput("Mamadou", "Diallo", BORN, "M"), null, null,
                List.of(identifiers), List.of(new ContactInput("PHONE", phone, true, true)), null, null);
    }

    private static CreatePartyRequest create(PartyInput input, List<UUID> acknowledged, ConsentInput... consents) {
        List<ConsentInput> all = new ArrayList<>();
        all.add(new ConsentInput("DATA_PROCESSING", true, "ASSISTED"));
        all.addAll(List.of(consents));
        return CreatePartyRequest.of(input, all, acknowledged);
    }

    private Party create(Actor actor, CreatePartyRequest request) {
        return callAs(tenant, () -> service.create(actor, request));
    }

    private static BusinessException refusal(Runnable call) {
        try {
            call.run();
        } catch (BusinessException e) {
            return e;
        }
        throw new AssertionError("refus attendu");
    }

    private String lastAuditDetails(String action) throws Exception {
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery("select details::text from audit.entry where tenant_id = '"
                        + tenant + "' and action = '" + action + "' order by sequence desc limit 1")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    @Test
    void creer_une_personne_la_journalise_et_calcule_le_kyc() throws Exception {
        Party basic = create(AGENT, create(diallo("622 12 34 56"), List.of()));
        Party identified = create(AGENT, create(new PartyInput("PERSON",
                new PersonInput(" Aissatou ", "Barry", LocalDate.of(1990, 5, 1), "F"), null, null,
                List.of(new IdentifierInput("NATIONAL_ID", "GN", "gn 1990-0501", LocalDate.of(2099, 1, 1))),
                List.of(new ContactInput("PHONE", "+224 621 00 00 01", null, null),
                        new ContactInput("EMAIL", " Aissatou.Barry@Example.org ", null, null)), "en", null), List.of()));

        assertThat(basic.primaryPhone()).isEqualTo("+224622123456");
        assertThat(basic.kycLevel(LocalDate.now())).isEqualTo(KycLevel.BASIC);
        assertThat(basic.preferredLanguage()).isEqualTo("fr");
        assertThat(basic.preferredChannel()).isEqualTo(MessageChannel.WHATSAPP);
        assertThat(basic.createdBy()).isEqualTo("agent");
        assertThat(basic.currentConsents().get(ConsentPurpose.DATA_PROCESSING).granted()).isTrue();
        assertThat(identified.person().firstName()).isEqualTo("Aissatou");
        assertThat(identified.identifiers().getFirst().value()).isEqualTo("GN19900501");
        assertThat(identified.contacts()).extracting(PartyContact::value)
                .containsExactly("+224621000001", "aissatou.barry@example.org");
        assertThat(identified.contacts()).extracting(PartyContact::primary).containsExactly(true, true);
        assertThat(identified.kycLevel(LocalDate.now())).isEqualTo(KycLevel.IDENTIFIED);
        assertThat(PartyFixtures.auditActions(tenant))
                .containsExactly("party.created:Mamadou DIALLO", "party.created:Aissatou BARRY");
        assertThat(lastAuditDetails("party.created")).doesNotContain("+224").doesNotContain("GN19900501");
    }

    @Test
    void un_doublon_non_reconnu_rend_409_sans_rien_creer() {
        create(AGENT, create(diallo("+224622123456"), List.of()));
        PartyInput other = new PartyInput("PERSON", new PersonInput("Ibrahima", "Sow", null, null), null, null,
                List.of(), List.of(new ContactInput("PHONE", "622123456", true, false)), null, null);

        BusinessException refused = refusal(() -> create(BROKER, create(other, List.of())));

        assertThat(refused.code()).isEqualTo(ErrorCode.PARTY_DUPLICATE_SUSPECTED);
        assertThat(refused.detail().in("fr")).contains("Mamadou DIALLO").contains("même téléphone");
        assertThat(refused.detail().in("en")).contains("same phone");
        assertThat(callAs(tenant, () -> service.duplicates(BROKER, other))).extracting(PartyMatch::displayName)
                .containsExactly("Mamadou DIALLO");
        assertThat(callAs(tenant, () -> service.search(AGENT, "Ibrahima Sow", null))).isEmpty();
    }

    @Test
    void un_doublon_reconnu_est_cree_et_le_journal_garde_le_candidat() throws Exception {
        Party first = create(AGENT, create(diallo("+224622123456"), List.of()));

        Party second = create(BROKER, create(diallo("+224622123456"), List.of(first.id())));

        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(lastAuditDetails("party.created")).contains(first.id().toString());
    }

    @Test
    void un_identifiant_deja_porte_rend_409_meme_reconnu() {
        Party first = create(AGENT, create(diallo("+224622123456",
                new IdentifierInput("NATIONAL_ID", "GN", "GN 123-456", null)), List.of()));

        BusinessException refused = refusal(() -> create(BROKER, create(diallo("+224622999999",
                new IdentifierInput("NATIONAL_ID", "GN", "gn123456", null)), List.of(first.id()))));

        assertThat(refused.code()).isEqualTo(ErrorCode.RESOURCE_ALREADY_EXISTS);
        assertThat(refused.detail().in("fr")).contains("NATIONAL_ID").contains("GN123456");
    }

    @Test
    void une_saisie_fautive_rend_toutes_les_erreurs_avec_leurs_pointeurs() {
        PartyInput input = new PartyInput("PERSON", new PersonInput("Mamadou", " ", LocalDate.of(2999, 1, 1), "X"),
                null, null,
                List.of(new IdentifierInput("FOO", "GUI", "1", null),
                        new IdentifierInput("PASSPORT", "GN", "R0123", null),
                        new IdentifierInput("PASSPORT", "GN", "r0123", null)),
                List.of(new ContactInput("PHONE", "abc", true, false), new ContactInput("EMAIL", "x", null, null),
                        new ContactInput("PHONE", "+224622000000", true, false)),
                "de", "FAX");
        CreatePartyRequest request = CreatePartyRequest.of(input, List.of(new ConsentInput("MARKETING", null, "FAX")),
                List.of());

        BusinessException refused = refusal(() -> create(AGENT, request));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).extracting(FieldViolation::pointer).containsExactlyInAnyOrder(
                "/person/lastName", "/person/birthDate", "/person/gender",
                "/identifiers/0/type", "/identifiers/0/country", "/identifiers/0/value", "/identifiers/2",
                "/contacts/0/value", "/contacts/1/value", "/contacts/2/primary",
                "/preferredLanguage", "/preferredChannel", "/consents/0/granted", "/consents/0/channel", "/consents");
    }

    @Test
    void modifier_sous_if_match_change_la_fiche_et_l_etag() throws Exception {
        Party created = create(AGENT, create(diallo("+224622123456"), List.of()));
        AtomicLong checked = new AtomicLong(-1);
        PartyInput changed = new PartyInput("PERSON", new PersonInput("Mamadou", "Diallo-Barry", BORN, "M"), null,
                null, List.of(), List.of(new ContactInput("PHONE", "+224622123456", true, true)), "fr", "SMS");

        Party updated = callAs(tenant, () -> service.update(BROKER, created.id(), changed, checked::set));

        assertThat(checked.get()).isZero();
        assertThat(updated.version()).isEqualTo(1);
        assertThat(updated.displayName()).isEqualTo("Mamadou DIALLO-BARRY");
        assertThat(updated.updatedBy()).isEqualTo("courtier");
        assertThat(updated.preferredChannel()).isEqualTo(MessageChannel.SMS);
        assertThat(lastAuditDetails("party.updated")).contains("person", "preferredChannel").doesNotContain("contacts");
    }

    @Test
    void modifier_avec_une_piece_d_un_autre_client_rend_409() {
        create(AGENT, create(diallo("+224622123456", new IdentifierInput("PASSPORT", "GN", "R0123456", null)),
                List.of()));
        Party other = create(AGENT, create(new PartyInput("PERSON", new PersonInput("Ibrahima", "Sow", null, null),
                null, null, List.of(), List.of(new ContactInput("PHONE", "+224622000099", true, false)), null, null),
                List.of()));
        PartyInput stolen = new PartyInput("PERSON", new PersonInput("Ibrahima", "Sow", null, null), null, null,
                List.of(new IdentifierInput("PASSPORT", "GN", "R0123456", null)),
                List.of(new ContactInput("PHONE", "+224622000099", true, false)), null, null);

        BusinessException refused = refusal(() -> callAs(tenant, () -> service.update(AGENT, other.id(), stolen, v -> {})));

        assertThat(refused.code()).isEqualTo(ErrorCode.RESOURCE_ALREADY_EXISTS);
    }

    @Test
    void retirer_un_consentement_ajoute_une_ligne() throws Exception {
        Party created = create(AGENT, create(diallo("+224622123456"), List.of(),
                new ConsentInput("MARKETING", true, "ASSISTED")));

        Party after = callAs(tenant, () -> service.addConsent(BROKER, created.id(),
                new ConsentInput("MARKETING", false, "PAPER"), v -> {}));

        assertThat(after.consents()).extracting(Consent::purpose, Consent::granted).containsExactly(
                org.assertj.core.groups.Tuple.tuple(ConsentPurpose.DATA_PROCESSING, true),
                org.assertj.core.groups.Tuple.tuple(ConsentPurpose.MARKETING, true),
                org.assertj.core.groups.Tuple.tuple(ConsentPurpose.MARKETING, false));
        assertThat(after.currentConsents().get(ConsentPurpose.MARKETING).recordedBy()).isEqualTo("courtier");
        assertThat(after.version()).isEqualTo(created.version() + 1);
        assertThat(PartyFixtures.auditActions(tenant)).contains("party.consent_recorded:Mamadou DIALLO");
        assertThat(lastAuditDetails("party.consent_recorded")).contains("MARKETING").contains("false");
    }

    @Test
    void un_role_sans_souscription_est_refuse() {
        Actor designer = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER"));
        Actor claims = new Actor("sub-sinistres", "sinistres", Set.of("CLAIMS_HANDLER"));

        assertThat(refusal(() -> callAs(tenant, () -> service.search(designer, "Diallo", null))).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(() -> create(claims, create(diallo("+224622123456"), List.of()))).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    void un_client_inconnu_rend_404() {
        assertThatThrownBy(() -> callAs(tenant, () -> service.find(AGENT, UUID.randomUUID())))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void les_resumes_des_clients_se_lisent_par_identifiant() {
        Party diallo = create(AGENT, create(diallo("622123456"), List.of()));
        UUID unknown = UUID.randomUUID();

        Map<UUID, PartyMatch> summaries =
                callAs(tenant, () -> service.summaries(BROKER, List.of(diallo.id(), unknown)));

        assertThat(summaries).containsOnlyKeys(diallo.id());
        assertThat(summaries.get(diallo.id()).displayName()).isEqualTo("Mamadou DIALLO");
        assertThat(summaries.get(diallo.id()).primaryPhone()).isEqualTo("+224622123456");
        assertThat(summaries.get(diallo.id()).kycLevel()).isEqualTo(KycLevel.BASIC);
        assertThat(callAs(tenant, () -> service.summaries(BROKER, List.of()))).isEmpty();
        assertThatThrownBy(() -> callAs(tenant, () -> service.summaries(
                new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER")), List.of(diallo.id()))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }
}
