package com.skyrocket.core.party;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.party.Party.Address;
import com.skyrocket.core.party.Party.Organization;
import com.skyrocket.core.party.Party.Person;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Clients du locataire courant (RLS) : écriture, lecture, recherche et doublons. */
@Repository
class PartyRepository {

    /** Pays des numéros nationaux saisis sans indicatif. */
    static final String DEFAULT_COUNTRY = PhoneNumbers.DEFAULT_COUNTRY;

    private static final Pattern PHONE_LIKE = Pattern.compile("^[+0-9][0-9 ().\\-/]{6,}$");

    private static final String COLUMNS = "id, kind, first_name, last_name, birth_date, gender, legal_name, legal_form,"
            + " division_code, address_line, latitude, longitude, plus_code, preferred_language, preferred_channel, created_at, created_by,"
            + " updated_at, updated_by, version";

    /** Résumé d'un client trouvé : nom, téléphone principal et niveau de KYC du jour. */
    private static final String SUMMARY = "p.id, p.kind, p.first_name, p.last_name, p.legal_name, p.birth_date,"
            + " (select c.value from party.contact c where c.party_id = p.id and c.kind = 'PHONE'"
            + "   order by c.is_primary desc, c.position limit 1) as phone,"
            + " case when not exists (select 1 from party.contact c where c.party_id = p.id and c.kind = 'PHONE')"
            + "   then 'NONE'"
            + "   when exists (select 1 from party.identifier i where i.party_id = p.id"
            + "     and i.type = any(case when p.kind = 'PERSON' then array['NATIONAL_ID', 'PASSPORT', 'DRIVING_LICENCE']"
            + "       else array['RCCM', 'TAX_ID'] end)"
            + "     and (i.valid_until is null or i.valid_until >= current_date)) then 'IDENTIFIED'"
            + "   else 'BASIC' end as kyc";

    private final JdbcClient jdbc;

    PartyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Écrit un nouveau client, ses identifiants, contacts et consentements ; le rend relu. */
    Party insert(Party party) {
        UUID id = bind(jdbc.sql("insert into party.party (tenant_id, kind, first_name, last_name, birth_date, gender,"
                        + " legal_name, legal_form, division_code, address_line, latitude, longitude, plus_code,"
                        + " preferred_language, preferred_channel, search_name, phonetic, created_by) values (:tenant,"
                        + " :kind, :firstName, :lastName, :birthDate, :gender, :legalName, :legalForm, :division, :line,"
                        + " :latitude, :longitude, :plusCode, :language, :channel, party.fold(:name),"
                        + " party.phonetic_keys(:name), :createdBy) returning id"),
                        party)
                .param("tenant", TenantContext.require())
                .param("createdBy", party.createdBy())
                .query(UUID.class)
                .single();
        writeChildren(id, party);
        party.consents().forEach(consent -> insertConsent(id, consent));
        return find(id).orElseThrow();
    }

    /**
     * Remplace l'identité, l'adresse, les identifiants et les contacts du client ; les consentements ne changent pas.
     * {@code OptimisticLockingFailureException} si la version a changé.
     */
    Party update(Party party, long expectedVersion) {
        int updated = bind(jdbc.sql("update party.party set kind = :kind, first_name = :firstName, last_name = :lastName,"
                        + " birth_date = :birthDate, gender = :gender, legal_name = :legalName, legal_form = :legalForm,"
                        + " division_code = :division, address_line = :line, latitude = :latitude, longitude = :longitude,"
                        + " plus_code = :plusCode, preferred_language = :language, preferred_channel = :channel,"
                        + " search_name = party.fold(:name),"
                        + " phonetic = party.phonetic_keys(:name), updated_at = now(), updated_by = :updatedBy,"
                        + " version = version + 1 where id = :id and version = :version"), party)
                .param("updatedBy", party.updatedBy())
                .param("id", party.id())
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Client " + party.id() + " modifié entre-temps");
        }
        jdbc.sql("delete from party.identifier where party_id = :id").param("id", party.id()).update();
        jdbc.sql("delete from party.contact where party_id = :id").param("id", party.id()).update();
        writeChildren(party.id(), party);
        return find(party.id()).orElseThrow();
    }

    /** Ajoute un consentement et incrémente la version ; {@code OptimisticLockingFailureException} si elle a changé. */
    Party appendConsent(UUID partyId, Consent consent, long expectedVersion) {
        int updated = jdbc.sql("update party.party set version = version + 1, updated_at = now(), updated_by = :by"
                        + " where id = :id and version = :version")
                .param("by", consent.recordedBy())
                .param("id", partyId)
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Client " + partyId + " modifié entre-temps");
        }
        insertConsent(partyId, consent);
        return find(partyId).orElseThrow();
    }

    Optional<Party> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from party.party where id = :id")
                .param("id", id)
                .query((rs, row) -> party(rs))
                .optional()
                .map(this::withChildren);
    }

    /** Clients qui ont ce numéro parmi leurs téléphones, du plus ancien au plus récent. */
    List<UUID> withPhone(String phone) {
        return jdbc.sql("select distinct party_id from party.contact where kind = 'PHONE' and value = :phone"
                        + " order by party_id")
                .param("phone", phone)
                .query(UUID.class)
                .list();
    }

    /** Résumés des clients demandés (score nul, sans raison) ; les identifiants inconnus sont ignorés. */
    List<PartyMatch> summaries(java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + SUMMARY + " from party.party p where p.id = any(:ids)")
                .param("ids", ids.toArray(UUID[]::new))
                .query((rs, row) -> match(rs, 0, Set.of()))
                .list();
    }

    /**
     * Clients qui correspondent au texte : un téléphone ou un identifiant exact (score 1) passe avant un nom
     * approché (similarité trigramme d'au moins 0,3) ou phonétique (score 0,8 × part des clés communes).
     */
    List<PartyMatch> search(String text, PartyKind kind, int limit) {
        String phone = PHONE_LIKE.matcher(text.strip()).matches()
                ? PhoneNumbers.normalize(text, DEFAULT_COUNTRY).orElse(null)
                : null;
        String identifier = PartyIdentifier.normalize(text.strip());
        return jdbc.sql("with q as (select party.fold(:text) as folded, party.phonetic_keys(:text) as keys),"
                        + " scored as (select " + SUMMARY + ", p.search_name,"
                        + "   exists (select 1 from party.contact c where c.party_id = p.id and c.kind = 'PHONE'"
                        + "     and c.value = :phone) as by_phone,"
                        + "   exists (select 1 from party.identifier i where i.party_id = p.id and i.value = :identifier)"
                        + "     as by_identifier,"
                        + "   similarity(p.search_name, q.folded) as similarity,"
                        + "   cardinality(array(select unnest(p.phonetic) intersect select unnest(q.keys))) as common,"
                        + "   cardinality(q.keys) as total"
                        + "   from party.party p, q"
                        + "   where (cast(:kind as text) is null or p.kind = :kind)"
                        + "     and (p.search_name % q.folded or p.phonetic && q.keys"
                        + "       or exists (select 1 from party.contact c where c.party_id = p.id and c.kind = 'PHONE'"
                        + "         and c.value = :phone)"
                        + "       or exists (select 1 from party.identifier i where i.party_id = p.id"
                        + "         and i.value = :identifier)))"
                        + " select *, greatest(case when by_phone or by_identifier then 1.0 else 0 end, similarity,"
                        + "   0.8 * common / nullif(total, 0)) as score"
                        + " from scored order by score desc, search_name limit :limit")
                .param("text", text)
                .param("phone", phone)
                .param("identifier", identifier)
                .param("kind", kind == null ? null : kind.name())
                .param("limit", limit)
                .query((rs, row) -> {
                    Set<MatchReason> reasons = EnumSet.noneOf(MatchReason.class);
                    if (rs.getBoolean("by_phone")) {
                        reasons.add(MatchReason.PHONE);
                    }
                    if (rs.getBoolean("by_identifier")) {
                        reasons.add(MatchReason.IDENTIFIER);
                    }
                    if (reasons.isEmpty()) {
                        if (rs.getDouble("similarity") >= 0.3) {
                            reasons.add(MatchReason.NAME);
                        }
                        if (rs.getInt("common") > 0) {
                            reasons.add(MatchReason.PHONETIC);
                        }
                    }
                    return match(rs, rs.getDouble("score"), reasons);
                })
                .list();
    }

    /**
     * Clients qui ressemblent à {@code candidate} : même téléphone, même identifiant, ou (personne) même date de
     * naissance et nom proche (similarité d'au moins 0,6 ou mêmes clés phonétiques), ou (organisation) raison
     * sociale de similarité d'au moins 0,6.
     */
    List<PartyMatch> duplicates(Party candidate) {
        String[] phones = candidate.contacts().stream()
                .filter(contact -> contact.kind() == ContactKind.PHONE)
                .map(PartyContact::value)
                .toArray(String[]::new);
        String[] identifiers = candidate.identifiers().stream()
                .map(identifier -> identifier.type() + "|" + identifier.country() + "|" + identifier.value())
                .toArray(String[]::new);
        return jdbc.sql("with q as (select party.fold(:name) as folded, party.phonetic_keys(:name) as keys),"
                        + " scored as (select " + SUMMARY + ", p.search_name,"
                        + "   exists (select 1 from party.contact c where c.party_id = p.id and c.kind = 'PHONE'"
                        + "     and c.value = any(:phones)) as by_phone,"
                        + "   exists (select 1 from party.identifier i where i.party_id = p.id"
                        + "     and i.type || '|' || i.country || '|' || i.value = any(:identifiers)) as by_identifier,"
                        + "   similarity(p.search_name, q.folded) as similarity,"
                        + "   (cardinality(q.keys) > 0 and p.phonetic @> q.keys and p.phonetic <@ q.keys) as phonetic,"
                        + "   (p.birth_date is not null and p.birth_date = :birthDate) as by_birth"
                        + "   from party.party p, q where p.kind = :kind)"
                        + " select * from scored where by_phone or by_identifier"
                        + "   or (kind = 'PERSON' and by_birth and (similarity >= 0.6 or phonetic))"
                        + "   or (kind = 'ORGANIZATION' and similarity >= 0.6)"
                        + " order by by_phone or by_identifier desc, similarity desc, search_name limit 20")
                .param("name", candidate.displayName())
                .param("phones", phones)
                .param("identifiers", identifiers)
                .param("birthDate", candidate.person() == null ? null : candidate.person().birthDate())
                .param("kind", candidate.kind().name())
                .query((rs, row) -> {
                    Set<MatchReason> reasons = EnumSet.noneOf(MatchReason.class);
                    if (rs.getBoolean("by_phone")) {
                        reasons.add(MatchReason.PHONE);
                    }
                    if (rs.getBoolean("by_identifier")) {
                        reasons.add(MatchReason.IDENTIFIER);
                    }
                    double similarity = rs.getDouble("similarity");
                    if (similarity >= 0.6) {
                        reasons.add(MatchReason.NAME);
                    }
                    if (rs.getBoolean("phonetic")) {
                        reasons.add(MatchReason.PHONETIC);
                    }
                    if (rs.getBoolean("by_birth")) {
                        reasons.add(MatchReason.BIRTH_DATE);
                    }
                    boolean exact = reasons.contains(MatchReason.PHONE) || reasons.contains(MatchReason.IDENTIFIER);
                    return match(rs, exact ? 1.0 : similarity, reasons);
                })
                .list();
    }

    /** Client qui porte déjà cet identifiant. */
    Optional<UUID> identifierOwner(String type, String country, String value) {
        return jdbc.sql("select party_id from party.identifier where type = :type and country = :country and value = :value")
                .param("type", type)
                .param("country", country)
                .param("value", value)
                .query(UUID.class)
                .optional();
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, Party party) {
        Person person = party.person();
        Organization organization = party.organization();
        Address address = party.address();
        return statement
                .param("kind", party.kind().name())
                .param("firstName", person == null ? null : person.firstName())
                .param("lastName", person == null ? null : person.lastName())
                .param("birthDate", person == null ? null : person.birthDate())
                .param("gender", person == null ? null : person.gender())
                .param("legalName", organization == null ? null : organization.legalName())
                .param("legalForm", organization == null ? null : organization.legalForm())
                .param("division", address == null ? null : address.divisionCode())
                .param("line", address == null ? null : address.line())
                .param("latitude", address == null ? null : address.latitude())
                .param("longitude", address == null ? null : address.longitude())
                .param("plusCode", address == null ? null : address.plusCode())
                .param("language", party.preferredLanguage())
                .param("channel", party.preferredChannel().name())
                .param("name", party.displayName());
    }

    private void writeChildren(UUID id, Party party) {
        UUID tenant = TenantContext.require();
        for (int i = 0; i < party.identifiers().size(); i++) {
            PartyIdentifier identifier = party.identifiers().get(i);
            jdbc.sql("insert into party.identifier (tenant_id, party_id, position, type, country, value, valid_until)"
                            + " values (:tenant, :party, :position, :type, :country, :value, :validUntil)")
                    .param("tenant", tenant)
                    .param("party", id)
                    .param("position", i)
                    .param("type", identifier.type())
                    .param("country", identifier.country())
                    .param("value", identifier.value())
                    .param("validUntil", identifier.validUntil())
                    .update();
        }
        for (int i = 0; i < party.contacts().size(); i++) {
            PartyContact contact = party.contacts().get(i);
            jdbc.sql("insert into party.contact (tenant_id, party_id, position, kind, value, is_primary, whatsapp)"
                            + " values (:tenant, :party, :position, :kind, :value, :primary, :whatsapp)")
                    .param("tenant", tenant)
                    .param("party", id)
                    .param("position", i)
                    .param("kind", contact.kind().name())
                    .param("value", contact.value())
                    .param("primary", contact.primary())
                    .param("whatsapp", contact.whatsapp())
                    .update();
        }
    }

    private void insertConsent(UUID partyId, Consent consent) {
        jdbc.sql("insert into party.consent (tenant_id, party_id, purpose, granted, channel, recorded_by)"
                        + " values (:tenant, :party, :purpose, :granted, :channel, :by)")
                .param("tenant", TenantContext.require())
                .param("party", partyId)
                .param("purpose", consent.purpose().name())
                .param("granted", consent.granted())
                .param("channel", consent.channel())
                .param("by", consent.recordedBy())
                .update();
    }

    private Party withChildren(Party party) {
        List<PartyIdentifier> identifiers = jdbc.sql("select type, country, value, valid_until from party.identifier"
                        + " where party_id = :id order by position")
                .param("id", party.id())
                .query((rs, row) -> new PartyIdentifier(rs.getString("type"), rs.getString("country"),
                        rs.getString("value"), rs.getObject("valid_until", LocalDate.class)))
                .list();
        List<PartyContact> contacts = jdbc.sql("select kind, value, is_primary, whatsapp from party.contact"
                        + " where party_id = :id order by position")
                .param("id", party.id())
                .query((rs, row) -> new PartyContact(ContactKind.valueOf(rs.getString("kind")), rs.getString("value"),
                        rs.getBoolean("is_primary"), rs.getBoolean("whatsapp")))
                .list();
        List<Consent> consents = jdbc.sql("select purpose, granted, channel, recorded_at, recorded_by from party.consent"
                        + " where party_id = :id order by recorded_at, id")
                .param("id", party.id())
                .query((rs, row) -> new Consent(ConsentPurpose.valueOf(rs.getString("purpose")), rs.getBoolean("granted"),
                        rs.getString("channel"), instant(rs, "recorded_at"), rs.getString("recorded_by")))
                .list();
        return new Party(party.id(), party.kind(), party.person(), party.organization(), party.address(), identifiers,
                contacts, consents, party.preferredLanguage(), party.preferredChannel(), party.createdAt(), party.createdBy(), party.updatedAt(),
                party.updatedBy(), party.version());
    }

    private static Party party(ResultSet rs) throws SQLException {
        PartyKind kind = PartyKind.valueOf(rs.getString("kind"));
        Person person = kind == PartyKind.PERSON
                ? new Person(rs.getString("first_name"), rs.getString("last_name"),
                        rs.getObject("birth_date", LocalDate.class), rs.getString("gender"))
                : null;
        Organization organization = kind == PartyKind.ORGANIZATION
                ? new Organization(rs.getString("legal_name"), rs.getString("legal_form"))
                : null;
        Address address = rs.getString("division_code") == null && rs.getString("address_line") == null
                        && rs.getBigDecimal("latitude") == null && rs.getString("plus_code") == null
                ? null
                : new Address(rs.getString("division_code"), rs.getString("address_line"), rs.getBigDecimal("latitude"),
                        rs.getBigDecimal("longitude"), rs.getString("plus_code"));
        return new Party(rs.getObject("id", UUID.class), kind, person, organization, address, List.of(), List.of(),
                List.of(), rs.getString("preferred_language"),
                MessageChannel.valueOf(rs.getString("preferred_channel")), instant(rs, "created_at"), rs.getString("created_by"),
                instant(rs, "updated_at"), rs.getString("updated_by"), rs.getLong("version"));
    }

    private static PartyMatch match(ResultSet rs, double score, Set<MatchReason> reasons) throws SQLException {
        PartyKind kind = PartyKind.valueOf(rs.getString("kind"));
        String name = kind == PartyKind.PERSON
                ? rs.getString("first_name") + " " + rs.getString("last_name").toUpperCase(Locale.ROOT)
                : rs.getString("legal_name");
        return new PartyMatch(rs.getObject("id", UUID.class), name, kind, rs.getString("phone"),
                rs.getObject("birth_date", LocalDate.class), KycLevel.valueOf(rs.getString("kyc")),
                Math.min(1.0, Math.round(score * 1000) / 1000.0), reasons);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
