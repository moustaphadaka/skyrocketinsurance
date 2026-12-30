package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.product.SalePrice;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Contrats du locataire courant (RLS) et leur numérotation par année. */
@Repository
class PolicyRepository {

    /**
     * État du contrat au jour {@code :today}, lu dans ses versions courantes (ADR-0006) : annulé à toute date s'il est
     * annulé (nul depuis son début) ; sinon, sans version ce jour-là, expiré après le dernier jour couvert, en vigueur
     * avant le premier (garantie à venir).
     */
    private static final String STATUS = "coalesce((select 'VOID' from policy.version v where v.policy_id = p.id"
            + "   and v.status = 'VOID' and upper_inf(v.recorded) limit 1),"
            + " (select v.status from policy.version v where v.policy_id = p.id"
            + "   and v.valid @> cast(:today as date) and upper_inf(v.recorded)),"
            + " case when p.ends_on < cast(:today as date) then 'EXPIRED' else 'IN_FORCE' end) as status";
    private static final String SUMMARY = "p.id, p.number, p.quote_id, p.quote_reference, p.party_id, p.party_name,"
            + " p.product_code, p.version_number, p.plan, p.starts_at, p.term_starts_on, p.term, p.ends_on, " + STATUS + ", p.total, p.currency,"
            + " p.issued_at, p.issued_by";
    private static final String COLUMNS = SUMMARY + ", p.options, p.inputs::text as inputs,"
            + " p.answers::text as answers, p.price::text as price,"
            + " p.payment_request_id, p.version";
    private static final TypeReference<Map<String, JsonNode>> INPUTS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    PolicyRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Numéro suivant du locataire pour l'année : « POL-2027-000001 ». Atomique : deux appels simultanés diffèrent. */
    String nextNumber(int year) {
        int last = jdbc.sql("insert into policy.counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = policy.counter.last + 1"
                        + " returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "POL-%d-%06d".formatted(year, last);
    }

    Policy insert(Policy policy) {
        UUID id = jdbc.sql("""
                        insert into policy.policy (tenant_id, number, quote_id, quote_reference, party_id, party_name,
                          product_code, version_number, plan, options, inputs, answers, price, total, currency,
                          starts_at, term_starts_on, term, ends_on, issued_at, issued_by, payment_request_id)
                        values (:tenant, :number, :quoteId, :quoteReference, :partyId, :partyName, :productCode,
                          :versionNumber, :plan, :options, cast(:inputs as jsonb), cast(:answers as jsonb),
                          cast(:price as jsonb), :total,
                          :currency, :startsAt, :termStartsOn, :term, :endsOn, :issuedAt, :issuedBy, :paymentRequestId)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("number", policy.number())
                .param("quoteId", policy.quoteId())
                .param("quoteReference", policy.quoteReference())
                .param("partyId", policy.partyId())
                .param("partyName", policy.partyName())
                .param("productCode", policy.productCode())
                .param("versionNumber", policy.versionNumber())
                .param("plan", policy.plan())
                .param("options", policy.options().toArray(String[]::new))
                .param("inputs", json.writeValueAsString(policy.inputs()))
                .param("answers", json.writeValueAsString(policy.answers()))
                .param("price", json.writeValueAsString(policy.price()))
                .param("total", policy.total())
                .param("currency", policy.currency())
                .param("startsAt", Timestamp.from(policy.startsAt()))
                .param("termStartsOn", policy.termStartsOn())
                .param("term", policy.term())
                .param("endsOn", policy.endsOn())
                .param("issuedAt", Timestamp.from(policy.issuedAt()))
                .param("issuedBy", policy.issuedBy())
                .param("paymentRequestId", policy.paymentRequestId())
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    Optional<Policy> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from policy.policy p where p.id = :id")
                .param("id", id)
                .param("today", today())
                .query(this::policy)
                .optional();
    }

    /** Contrats de ces clients, les plus récents d'abord, après le contrat {@code after} (curseur). */
    List<PolicySummary> listForParties(java.util.Set<UUID> parties, int limit, String after) {
        if (parties.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + SUMMARY + " from policy.policy p where p.party_id in (:parties)"
                        + "   and (cast(:after as uuid) is null or p.id < cast(:after as uuid))"
                        + " order by p.id desc limit :limit")
                .param("parties", parties)
                .param("today", today())
                .param("after", after)
                .param("limit", limit)
                .query(PolicyRepository::summary)
                .list();
    }

    /** Contrats du filtre, les plus récents d'abord, après le contrat {@code after} (curseur). */
    List<PolicySummary> list(PolicyFilter filter, int limit, String after) {
        return jdbc.sql("select " + SUMMARY + " from policy.policy p"
                        + " where (cast(:party as uuid) is null or p.party_id = :party)"
                        + "   and (cast(:quote as uuid) is null or p.quote_id = :quote)"
                        + "   and (cast(:after as uuid) is null or p.id < cast(:after as uuid))"
                        + " order by p.id desc limit :limit")
                .param("party", filter.partyId())
                .param("today", today())
                .param("quote", filter.quoteId())
                .param("after", after)
                .param("limit", limit)
                .query(PolicyRepository::summary)
                .list();
    }

    private Policy policy(ResultSet rs, int row) throws SQLException {
        return new Policy(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("quote_id", UUID.class),
                rs.getString("quote_reference"),
                rs.getObject("party_id", UUID.class),
                rs.getString("party_name"),
                rs.getString("product_code"),
                rs.getString("version_number"),
                rs.getString("plan"),
                strings(rs.getArray("options")),
                new LinkedHashMap<>(json.readValue(rs.getString("inputs"), INPUTS)),
                new LinkedHashMap<>(json.readValue(rs.getString("answers"), INPUTS)),
                json.readValue(rs.getString("price"), SalePrice.class),
                instant(rs.getTimestamp("starts_at")),
                rs.getObject("term_starts_on", LocalDate.class),
                rs.getInt("term"),
                rs.getObject("ends_on", LocalDate.class),
                PolicyStatus.valueOf(rs.getString("status")),
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"),
                rs.getObject("payment_request_id", UUID.class),
                rs.getLong("version"));
    }

    private static PolicySummary summary(ResultSet rs, int row) throws SQLException {
        return new PolicySummary(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("quote_id", UUID.class),
                rs.getString("quote_reference"),
                rs.getObject("party_id", UUID.class),
                rs.getString("party_name"),
                rs.getString("product_code"),
                rs.getString("version_number"),
                rs.getString("plan"),
                instant(rs.getTimestamp("starts_at")),
                rs.getObject("ends_on", LocalDate.class),
                PolicyStatus.valueOf(rs.getString("status")),
                rs.getBigDecimal("total"),
                rs.getString("currency"),
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"));
    }

    /** Jour courant, en UTC comme les périodes de garantie. */
    private static LocalDate today() {
        return LocalDate.now(java.time.ZoneOffset.UTC);
    }

    /** Terme du contrat reporté (remise en vigueur avec report), une fois l'en-tête verrouillé par {@link #touch}. */
    void extendTerm(UUID id, LocalDate endsOn) {
        jdbc.sql("update policy.policy set ends_on = :endsOn where id = :id")
                .param("endsOn", endsOn)
                .param("id", id)
                .update();
    }

    /**
     * Risque courant remplacé par un avenant (§5.6) : formule, garanties, variables, réponses et prix, une fois
     * l'en-tête verrouillé par {@link #touch}.
     */
    void replaceRisk(UUID id, String plan, List<String> options, Map<String, JsonNode> inputs,
            Map<String, JsonNode> answers, SalePrice price) {
        jdbc.sql("update policy.policy set plan = :plan, options = :options, inputs = cast(:inputs as jsonb),"
                        + " answers = cast(:answers as jsonb), price = cast(:price as jsonb), total = :total,"
                        + " currency = :currency where id = :id")
                .param("plan", plan)
                .param("options", options.toArray(String[]::new))
                .param("inputs", json.writeValueAsString(inputs))
                .param("answers", json.writeValueAsString(answers))
                .param("price", json.writeValueAsString(price))
                .param("total", price.invoice().total())
                .param("currency", price.currency())
                .param("id", id)
                .update();
    }

    /** Contrat du portefeuille à renouveler, avec l'identifiant de sa proposition ouverte (nul s'il n'en a pas). */
    record CandidateRow(PolicySummary policy, int term, LocalDate termStartsOn, UUID openRenewal) {}

    /**
     * Portefeuille « À renouveler » au jour {@code today} (§5.7) : contrats à proposition ouverte, et contrats non
     * annulés, en vigueur à leur dernier jour couvert, de {@code today} à {@code until}, au terme commencé et sans
     * non-renouvellement depuis le dernier renouvellement ; par dernier jour couvert, puis prime TTC décroissante, après
     * la clé {@code after}.
     */
    List<CandidateRow> renewalCandidates(LocalDate today, LocalDate until, int limit, RenewalCandidate.Key after) {
        return jdbc.sql("select " + SUMMARY + ", r.id as open_renewal from policy.policy p"
                        + " left join policy.renewal r on r.policy_id = p.id and r.state = 'PROPOSED'"
                        + " where (r.id is not null or (p.ends_on between cast(:today as date) and :until"
                        + "   and (p.term = 1 or p.term_starts_on <= cast(:today as date))"
                        + "   and (select v.status from policy.version v where v.policy_id = p.id"
                        + "        and v.valid @> p.ends_on and upper_inf(v.recorded)) = 'IN_FORCE'"
                        + "   and not exists (select 1 from policy.version v where v.policy_id = p.id"
                        + "        and v.status = 'VOID' and upper_inf(v.recorded))"
                        + "   and not exists (select 1 from policy.transaction n where n.policy_id = p.id"
                        + "        and n.type = 'NON_RENEWAL' and n.sequence > coalesce((select max(t.sequence)"
                        + "        from policy.transaction t where t.policy_id = p.id and t.type = 'RENEWAL'), 0))))"
                        + "   and (cast(:afterEnds as date) is null or p.ends_on > cast(:afterEnds as date)"
                        + "        or (p.ends_on = cast(:afterEnds as date) and (p.total < cast(:afterTotal as numeric)"
                        + "        or (p.total = cast(:afterTotal as numeric) and p.id > cast(:afterId as uuid)))))"
                        + " order by p.ends_on, p.total desc, p.id limit :limit")
                .param("today", today)
                .param("until", until)
                .param("afterEnds", after == null ? null : after.endsOn())
                .param("afterTotal", after == null ? null : after.total())
                .param("afterId", after == null ? null : after.id())
                .param("limit", limit)
                .query((rs, row) -> new CandidateRow(summary(rs, row), rs.getInt("term"),
                        rs.getObject("term_starts_on", LocalDate.class), rs.getObject("open_renewal", UUID.class)))
                .list();
    }

    /**
     * Échéance impayée lue pour le portefeuille : quittance, contrat et état du jour, pack du prix figé, procédure
     * ouverte sur l'échéance (dates de mise en demeure et de suspension) et si l'échéance attend : une plus ancienne
     * impayée du contrat, ou une procédure ouverte sur une autre échéance.
     */
    record ReceivableRow(UUID invoiceId, String invoiceNumber, Integer instalment, Integer instalments, UUID policyId,
            String policyNumber, PolicyStatus status, UUID partyId, String partyName, LocalDate dueDate,
            java.math.BigDecimal total, String currency, String jurisdiction, String packVersion, LocalDate noticeOn,
            LocalDate suspendedOn, boolean waiting) {}

    /**
     * Portefeuille « Impayés » au jour {@code today} (§5.11) : primes émises ({@code ISSUED}) des termes acquis dont la
     * date est passée, des contrats en vigueur ou suspendus ce jour, triées par date (retard décroissant), montant
     * décroissant puis quittance, après la clé {@code after}.
     */
    List<ReceivableRow> receivables(LocalDate today, int limit, Receivable.Key after) {
        return jdbc.sql("select * from (select i.id as invoice_id, i.number as invoice_number, i.instalment,"
                        + " i.instalments, i.due_date, i.total as invoice_total, i.currency as invoice_currency,"
                        + " p.id as policy_id, p.number as policy_number, p.party_id, p.party_name, " + STATUS + ","
                        + " p.price -> 'pack' ->> 'jurisdiction' as jurisdiction,"
                        + " p.price -> 'pack' ->> 'version' as pack_version, d.notice_on, d.suspended_on,"
                        + " (exists (select 1 from billing.invoice o where o.subject_type = 'POLICY'"
                        + "   and o.subject_id = p.id and o.kind = 'PREMIUM' and o.status = 'ISSUED'"
                        + "   and (o.term is null or o.term <= p.term) and o.due_date < i.due_date)"
                        + "  or exists (select 1 from policy.dunning o where o.policy_id = p.id and o.closed_on is null"
                        + "   and o.invoice_id <> i.id)) as waiting"
                        + " from billing.invoice i join policy.policy p on p.id = i.subject_id"
                        + " left join policy.dunning d on d.invoice_id = i.id and d.closed_on is null"
                        + " where i.subject_type = 'POLICY' and i.kind = 'PREMIUM' and i.status = 'ISSUED'"
                        + "   and i.due_date < cast(:today as date) and (i.term is null or i.term <= p.term)) r"
                        + " where r.status in ('IN_FORCE', 'SUSPENDED')"
                        + "   and (cast(:afterDue as date) is null or r.due_date > cast(:afterDue as date)"
                        + "        or (r.due_date = cast(:afterDue as date) and (r.invoice_total < cast(:afterTotal as numeric)"
                        + "        or (r.invoice_total = cast(:afterTotal as numeric)"
                        + "            and r.invoice_id > cast(:afterId as uuid)))))"
                        + " order by r.due_date, r.invoice_total desc, r.invoice_id limit :limit")
                .param("today", today)
                .param("afterDue", after == null ? null : after.dueDate())
                .param("afterTotal", after == null ? null : after.total())
                .param("afterId", after == null ? null : after.invoiceId())
                .param("limit", limit)
                .query((rs, row) -> new ReceivableRow(rs.getObject("invoice_id", UUID.class),
                        rs.getString("invoice_number"), (Integer) rs.getObject("instalment"),
                        (Integer) rs.getObject("instalments"), rs.getObject("policy_id", UUID.class),
                        rs.getString("policy_number"), PolicyStatus.valueOf(rs.getString("status")),
                        rs.getObject("party_id", UUID.class), rs.getString("party_name"),
                        rs.getObject("due_date", LocalDate.class), rs.getBigDecimal("invoice_total"),
                        rs.getString("invoice_currency"), rs.getString("jurisdiction"), rs.getString("pack_version"),
                        rs.getObject("notice_on", LocalDate.class), rs.getObject("suspended_on", LocalDate.class),
                        rs.getBoolean("waiting")))
                .list();
    }

    /** Contrats du locataire courant dont le dernier jour couvert tombe du {@code from} au {@code to} inclus. */
    List<UUID> endingBetween(LocalDate from, LocalDate to) {
        return jdbc.sql("select id from policy.policy where ends_on between :from and :to order by ends_on, id")
                .param("from", from)
                .param("to", to)
                .query(UUID.class)
                .list();
    }

    /**
     * Nouveau terme d'un contrat renouvelé (§5.6, §5.7) : numéro, premier et dernier jour couvert, version de
     * renouvellement, risque et prix du terme, une fois l'en-tête verrouillé par {@link #touch}.
     */
    void renew(UUID id, int term, LocalDate termStartsOn, LocalDate endsOn, String versionNumber, String plan,
            List<String> options, Map<String, JsonNode> inputs, Map<String, JsonNode> answers, SalePrice price) {
        jdbc.sql("update policy.policy set term = :term, term_starts_on = :termStartsOn, ends_on = :endsOn,"
                        + " version_number = :versionNumber, plan = :plan, options = :options,"
                        + " inputs = cast(:inputs as jsonb), answers = cast(:answers as jsonb),"
                        + " price = cast(:price as jsonb), total = :total, currency = :currency where id = :id")
                .param("term", term)
                .param("termStartsOn", termStartsOn)
                .param("endsOn", endsOn)
                .param("versionNumber", versionNumber)
                .param("plan", plan)
                .param("options", options.toArray(String[]::new))
                .param("inputs", json.writeValueAsString(inputs))
                .param("answers", json.writeValueAsString(answers))
                .param("price", json.writeValueAsString(price))
                .param("total", price.invoice().total())
                .param("currency", price.currency())
                .param("id", id)
                .update();
    }

    /**
     * Version de l'en-tête incrémentée par une transaction de gestion, ce qui verrouille le contrat jusqu'à la fin de
     * la transaction : une seconde transaction concurrente attend, puis ne trouve plus la version. Faux si elle a
     * changé entre-temps.
     */
    boolean touch(UUID id, long version) {
        return jdbc.sql("update policy.policy set version = version + 1, updated_at = now()"
                        + " where id = :id and version = :version")
                .param("id", id)
                .param("version", version)
                .update() == 1;
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
