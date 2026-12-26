package com.skyrocket.core.party;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static com.skyrocket.core.party.PartyFixtures.organization;
import static com.skyrocket.core.party.PartyFixtures.person;
import static com.skyrocket.core.party.PartyFixtures.withIdentifiers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.party.Party.Person;
import com.skyrocket.core.support.IntegrationTest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;

/** Clients (§5.1 étape 1, §10.2) : écriture, recherche approximative et phonétique, doublons, isolation. */
class PartyRepositoryTest extends IntegrationTest {

    private static final LocalDate BORN = LocalDate.of(1985, 3, 12);

    @Autowired
    PartyRepository parties;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = PartyFixtures.tenant();
    }

    private Party insert(Party party) {
        return callAs(tenant, () -> parties.insert(party));
    }

    @Test
    void ecrire_puis_relire_rend_le_client_complet() {
        Party created = insert(withIdentifiers(
                person("Mamadou", "Diallo", BORN, "+224622123456"),
                new PartyIdentifier("NATIONAL_ID", "GN", "GN1985031200", LocalDate.of(2030, 1, 1))));

        Party read = callAs(tenant, () -> parties.find(created.id()).orElseThrow());

        assertThat(read.kind()).isEqualTo(PartyKind.PERSON);
        assertThat(read.person()).isEqualTo(new Person("Mamadou", "Diallo", BORN, "M"));
        assertThat(read.displayName()).isEqualTo("Mamadou DIALLO");
        assertThat(read.address().divisionCode()).isEqualTo("GN-C-KAL");
        assertThat(read.address().latitude()).isEqualByComparingTo("9.509167");
        assertThat(read.identifiers()).containsExactly(
                new PartyIdentifier("NATIONAL_ID", "GN", "GN1985031200", LocalDate.of(2030, 1, 1)));
        assertThat(read.contacts()).containsExactly(new PartyContact(ContactKind.PHONE, "+224622123456", true, true));
        assertThat(read.createdBy()).isEqualTo("agent");
        assertThat(read.createdAt()).isNotNull();
        assertThat(read.version()).isZero();
        assertThat(read.kycLevel(LocalDate.of(2027, 1, 1))).isEqualTo(KycLevel.IDENTIFIED);
        assertThat(read.kycLevel(LocalDate.of(2031, 1, 1))).isEqualTo(KycLevel.BASIC);
    }

    @Test
    void chercher_un_nom_mal_orthographie_retrouve_le_client() {
        Party diallo = insert(person("Mamadou", "DIALLO", BORN, "+224622123456"));
        Party bah = insert(person("Mamadou", "Bah", BORN, "+224622000001"));
        insert(person("Fatoumata", "Camara", BORN, "+224622000002"));

        List<PartyMatch> dialo = callAs(tenant, () -> parties.search("Mamadou Dialo", null, 20));
        List<PartyMatch> mamadu = callAs(tenant, () -> parties.search("Mamadu Bah", null, 20));

        assertThat(dialo).first().satisfies(match -> {
            assertThat(match.id()).isEqualTo(diallo.id());
            assertThat(match.displayName()).isEqualTo("Mamadou DIALLO");
            assertThat(match.primaryPhone()).isEqualTo("+224622123456");
            assertThat(match.reasons()).contains(MatchReason.NAME);
        });
        assertThat(dialo).extracting(PartyMatch::displayName).doesNotContain("Fatoumata CAMARA");
        assertThat(mamadu).first().satisfies(match -> {
            assertThat(match.id()).isEqualTo(bah.id());
            assertThat(match.reasons()).contains(MatchReason.PHONETIC);
        });
    }

    @Test
    void chercher_un_telephone_ou_un_identifiant_passe_avant_les_noms() {
        Party diallo = insert(withIdentifiers(person("Mamadou", "Diallo", BORN, "+224622123456"),
                new PartyIdentifier("PASSPORT", "GN", "R0123456", null)));
        insert(person("Mamadou", "Dialo", BORN, "+224622999999"));

        List<PartyMatch> byPhone = callAs(tenant, () -> parties.search("622 12 34 56", null, 20));
        List<PartyMatch> byIdentifier = callAs(tenant, () -> parties.search("r0123456", null, 20));

        assertThat(byPhone).extracting(PartyMatch::id).containsExactly(diallo.id());
        assertThat(byPhone.getFirst().reasons()).containsExactly(MatchReason.PHONE);
        assertThat(byPhone.getFirst().score()).isEqualTo(1.0);
        assertThat(byIdentifier).extracting(PartyMatch::id).containsExactly(diallo.id());
        assertThat(byIdentifier.getFirst().reasons()).containsExactly(MatchReason.IDENTIFIER);
    }

    @Test
    void chercher_filtre_par_nature() {
        insert(person("Kaba", "Sylla", BORN, "+224622000010"));
        Party company = insert(organization("Kaba Sylla et Fils", "+224622000011"));

        assertThat(callAs(tenant, () -> parties.search("Kaba Sylla", PartyKind.ORGANIZATION, 20)))
                .extracting(PartyMatch::id)
                .containsExactly(company.id());
    }

    @Test
    void les_doublons_viennent_du_telephone_ou_du_nom_et_de_la_naissance() {
        Party diallo = insert(person("Mamadou", "Diallo", BORN, "+224622123456"));
        Party bah = insert(person("Mamadou", "Bah", BORN, "+224622000001"));
        insert(person("Mamadou", "Diallo", LocalDate.of(1990, 1, 1), "+224622000003"));
        Party company = insert(organization("Société Guinéenne de Transport", "+224622000004"));

        List<PartyMatch> samePhone = callAs(tenant, () -> parties.duplicates(person("Aissatou", "Barry", BORN, "+224622123456")));
        List<PartyMatch> sameNameAndBirth = callAs(tenant, () -> parties.duplicates(person("Mamadu", "Ba", BORN, "+224622777777")));
        List<PartyMatch> sameCompany = callAs(tenant, () -> parties.duplicates(organization("Societe guineenne de transport", "+224622888888")));
        List<PartyMatch> nobody = callAs(tenant, () -> parties.duplicates(person("Ibrahima", "Sow", BORN, "+224622666666")));

        assertThat(samePhone).extracting(PartyMatch::id).containsExactly(diallo.id());
        assertThat(samePhone.getFirst().reasons()).contains(MatchReason.PHONE);
        assertThat(sameNameAndBirth).extracting(PartyMatch::id).containsExactly(bah.id());
        assertThat(sameNameAndBirth.getFirst().reasons()).contains(MatchReason.PHONETIC, MatchReason.BIRTH_DATE);
        assertThat(sameCompany).extracting(PartyMatch::id).containsExactly(company.id());
        assertThat(nobody).isEmpty();
    }

    @Test
    void un_identifiant_deja_porte_a_un_proprietaire() {
        Party diallo = insert(withIdentifiers(person("Mamadou", "Diallo", BORN, "+224622123456"),
                new PartyIdentifier("NATIONAL_ID", "GN", "GN123456", null)));

        assertThat(callAs(tenant, () -> parties.identifierOwner("NATIONAL_ID", "GN", "GN123456"))).hasValue(diallo.id());
        assertThat(callAs(tenant, () -> parties.identifierOwner("NATIONAL_ID", "SN", "GN123456"))).isEmpty();
        assertThat(callAs(tenant, () -> parties.identifierOwner("PASSPORT", "GN", "GN123456"))).isEmpty();
    }

    @Test
    void modifier_avec_une_version_perimee_ne_change_rien() {
        Party created = insert(person("Mamadou", "Diallo", BORN, "+224622123456"));
        Party renamed = new Party(created.id(), PartyKind.PERSON, new Person("Mamadou", "Diallo-Barry", BORN, "M"),
                null, null, List.of(), List.of(new PartyContact(ContactKind.PHONE, "+224622123457", true, false)),
                List.of(), "en", null, created.createdAt(), created.createdBy(), null, "courtier", created.version());

        Party updated = callAs(tenant, () -> parties.update(renamed, 0));

        assertThat(updated.version()).isEqualTo(1);
        assertThat(updated.displayName()).isEqualTo("Mamadou DIALLO-BARRY");
        assertThat(updated.address()).isNull();
        assertThat(updated.contacts()).extracting(PartyContact::value).containsExactly("+224622123457");
        assertThat(updated.preferredLanguage()).isEqualTo("en");
        assertThat(updated.updatedBy()).isEqualTo("courtier");
        assertThat(updated.updatedAt()).isNotNull();
        assertThat(callAs(tenant, () -> parties.search("Diallo Barry", null, 20))).extracting(PartyMatch::id)
                .containsExactly(created.id());
        assertThatThrownBy(() -> callAs(tenant, () -> parties.update(renamed, 0)))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(callAs(tenant, () -> parties.find(created.id()).orElseThrow().version())).isEqualTo(1);
    }

    @Test
    void un_consentement_s_ajoute_sans_effacer_le_precedent() {
        Party created = insert(person("Mamadou", "Diallo", BORN, "+224622123456"));

        callAs(tenant, () -> parties.appendConsent(created.id(),
                new Consent(ConsentPurpose.MARKETING, true, "ASSISTED", null, "agent"), 0));
        Party after = callAs(tenant, () -> parties.appendConsent(created.id(),
                new Consent(ConsentPurpose.MARKETING, false, "PAPER", null, "courtier"), 1));

        assertThat(after.version()).isEqualTo(2);
        assertThat(after.consents()).extracting(Consent::purpose, Consent::granted, Consent::recordedBy)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(ConsentPurpose.MARKETING, true, "agent"),
                        org.assertj.core.groups.Tuple.tuple(ConsentPurpose.MARKETING, false, "courtier"));
        assertThat(after.consents()).allSatisfy(consent -> assertThat(consent.recordedAt()).isBefore(Instant.now().plusSeconds(1)));
        assertThat(after.currentConsents()).containsOnlyKeys(ConsentPurpose.MARKETING);
        assertThat(after.currentConsents().get(ConsentPurpose.MARKETING).granted()).isFalse();
        assertThatThrownBy(() -> callAs(tenant, () -> parties.appendConsent(created.id(),
                        new Consent(ConsentPurpose.MARKETING, true, "ASSISTED", null, "agent"), 1)))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }

    @Test
    void un_autre_locataire_ne_voit_pas_le_client() {
        Party created = insert(person("Mamadou", "Diallo", BORN, "+224622123456"));
        UUID other = PartyFixtures.tenant();

        assertThat(callAs(other, () -> parties.find(created.id()))).isEmpty();
        assertThat(callAs(other, () -> parties.search("Mamadou Diallo", null, 20))).isEmpty();
        assertThat(callAs(other, () -> parties.duplicates(person("Mamadou", "Diallo", BORN, "+224622123456")))).isEmpty();
    }
}
