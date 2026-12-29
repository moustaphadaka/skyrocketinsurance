package com.skyrocket.core.quote;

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
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Devis du locataire courant (RLS) : numérotation, une ligne par révision, verrou optimiste. */
@Repository
class QuoteRepository {

    private static final String COLUMNS = "id, number, revision, party_id, product_code, version_number, plan, options,"
            + " inputs, effective_date, status, price, valid_until, issued_at, issued_by, superseded_by, created_at,"
            + " created_by, updated_at, updated_by, version, referral_level, decided_by, decided_at, decision_comment,"
            + " answers, declaration, acceptance, transfer, binding, captured_offline_at";
    private static final TypeReference<Map<String, JsonNode>> INPUTS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    QuoteRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Numéro suivant du locataire pour l'année : « DEV-2027-000001 ». Atomique : deux appels simultanés diffèrent. */
    String nextNumber(int year) {
        int last = jdbc.sql("insert into quote.counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = quote.counter.last + 1 returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "DEV-%d-%06d".formatted(year, last);
    }

    Quote insert(Quote quote) {
        UUID id = jdbc.sql("insert into quote.quote (tenant_id, number, revision, party_id, product_code, version_number,"
                        + " plan, options, inputs, effective_date, status, price, total, currency, valid_until, issued_at,"
                        + " issued_by, superseded_by, created_by, referral_level, decided_by, decided_at, decision_comment,"
                        + " answers, declaration, captured_offline_at)"
                        + " values (:tenant, :number, :revision, :party, :product, :versionNumber, :plan, :options,"
                        + " cast(:inputs as jsonb), :effect, :status, cast(:price as jsonb), :total, :currency, :validUntil,"
                        + " :issuedAt, :issuedBy, :supersededBy, :createdBy, :referralLevel, :decidedBy, :decidedAt,"
                        + " :decisionComment, cast(:answers as jsonb), cast(:declaration as jsonb), :capturedOfflineAt)"
                        + " returning id")
                .param("tenant", TenantContext.require())
                .param("number", quote.number())
                .param("capturedOfflineAt",
                        quote.capturedOfflineAt() == null ? null : Timestamp.from(quote.capturedOfflineAt()))
                .param("revision", quote.revision())
                .param("party", quote.partyId())
                .param("product", quote.productCode())
                .param("versionNumber", quote.versionNumber())
                .param("plan", quote.plan())
                .param("options", quote.options().toArray(String[]::new))
                .param("inputs", json.writeValueAsString(quote.inputs()))
                .param("effect", quote.effectiveDate())
                .param("status", quote.status().name())
                .param("price", quote.price() == null ? null : json.writeValueAsString(quote.price()))
                .param("total", quote.total())
                .param("currency", quote.price() == null ? null : quote.price().currency())
                .param("validUntil", quote.validUntil())
                .param("issuedAt", quote.issuedAt() == null ? null : Timestamp.from(quote.issuedAt()))
                .param("issuedBy", quote.issuedBy())
                .param("supersededBy", quote.supersededBy())
                .param("createdBy", quote.createdBy())
                .param("referralLevel", quote.referral() == null ? null : quote.referral().level())
                .param("decidedBy", quote.referral() == null ? null : quote.referral().decidedBy())
                .param("decidedAt", decidedAt(quote))
                .param("decisionComment", quote.referral() == null ? null : quote.referral().comment())
                .param("answers", json.writeValueAsString(quote.answers()))
                .param("declaration", declaration(quote))
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    /**
     * Réécrit la saisie, l'état, le prix, l'émission, le remplacement et le renvoi du devis, et incrémente sa version ;
     * {@code OptimisticLockingFailureException} si elle n'est plus {@code expectedVersion}.
     */
    Quote update(Quote quote, long expectedVersion) {
        int updated = jdbc.sql("update quote.quote set plan = :plan, options = :options, inputs = cast(:inputs as jsonb),"
                        + " effective_date = :effect, status = :status, price = cast(:price as jsonb), total = :total,"
                        + " currency = :currency, valid_until = :validUntil, issued_at = :issuedAt, issued_by = :issuedBy,"
                        + " superseded_by = :supersededBy, referral_level = :referralLevel, decided_by = :decidedBy,"
                        + " decided_at = :decidedAt, decision_comment = :decisionComment, answers = cast(:answers as jsonb),"
                        + " declaration = cast(:declaration as jsonb), acceptance = cast(:acceptance as jsonb),"
                        + " transfer = cast(:transfer as jsonb), binding = cast(:binding as jsonb),"
                        + " updated_at = now(),"
                        + " updated_by = :updatedBy, version = version + 1 where id = :id and version = :version")
                .param("plan", quote.plan())
                .param("options", quote.options().toArray(String[]::new))
                .param("inputs", json.writeValueAsString(quote.inputs()))
                .param("effect", quote.effectiveDate())
                .param("status", quote.status().name())
                .param("price", quote.price() == null ? null : json.writeValueAsString(quote.price()))
                .param("total", quote.total())
                .param("currency", quote.price() == null ? null : quote.price().currency())
                .param("validUntil", quote.validUntil())
                .param("issuedAt", quote.issuedAt() == null ? null : Timestamp.from(quote.issuedAt()))
                .param("issuedBy", quote.issuedBy())
                .param("supersededBy", quote.supersededBy())
                .param("referralLevel", quote.referral() == null ? null : quote.referral().level())
                .param("decidedBy", quote.referral() == null ? null : quote.referral().decidedBy())
                .param("decidedAt", decidedAt(quote))
                .param("decisionComment", quote.referral() == null ? null : quote.referral().comment())
                .param("answers", json.writeValueAsString(quote.answers()))
                .param("declaration", declaration(quote))
                .param("acceptance", quote.acceptance() == null ? null : json.writeValueAsString(quote.acceptance()))
                .param("transfer", quote.transfer() == null ? null : json.writeValueAsString(quote.transfer()))
                .param("binding", quote.binding() == null ? null : json.writeValueAsString(quote.binding()))
                .param("updatedBy", quote.updatedBy())
                .param("id", quote.id())
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Devis " + quote.reference() + " modifié entre-temps");
        }
        return find(quote.id()).orElseThrow();
    }

    /** Devis verrouillé jusqu'à la fin de la transaction ({@code for update}) : une seule émission à la fois. */
    Optional<Quote> lock(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from quote.quote where id = :id for update")
                .param("id", id)
                .query(this::quote)
                .optional();
    }

    Optional<Quote> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from quote.quote where id = :id")
                .param("id", id)
                .query(this::quote)
                .optional();
    }

    /** Révisions d'un numéro, la plus récente d'abord. */
    List<Quote> revisions(String number) {
        return jdbc.sql("select " + COLUMNS + " from quote.quote where number = :number order by revision desc")
                .param("number", number)
                .query(this::quote)
                .list();
    }

    /**
     * Devis du filtre, les plus récents d'abord ; {@code after} est l'identifiant du dernier devis de la page
     * précédente. Un état {@code EXPIRED}, {@code ISSUED} ou {@code ACCEPTED} du filtre se lit à la date {@code today}.
     */
    List<Quote> list(QuoteFilter filter, LocalDate today, int limit, String after) {
        Set<QuoteStatus> statuses = filter.statuses();
        String[] stored = statuses.stream()
                .filter(status -> status != QuoteStatus.ISSUED && status != QuoteStatus.ACCEPTED
                        && status != QuoteStatus.EXPIRED)
                .map(QuoteStatus::name)
                .toArray(String[]::new);
        return jdbc.sql("select " + COLUMNS + " from quote.quote"
                        + " where (cast(:party as uuid) is null or party_id = :party)"
                        + "   and (cast(:author as text) is null or created_by = :author)"
                        + "   and (cast(:after as uuid) is null or id < cast(:after as uuid))"
                        + "   and (:all or status = any(:stored)"
                        + "     or (:issued and status = 'ISSUED' and valid_until >= :today)"
                        + "     or (:accepted and status = 'ACCEPTED' and valid_until >= :today)"
                        + "     or (:expired and status in ('ISSUED', 'ACCEPTED') and valid_until < :today))"
                        + " order by id desc limit :limit")
                .param("party", filter.partyId())
                .param("author", filter.createdBy())
                .param("after", after)
                .param("all", statuses.isEmpty())
                .param("stored", stored)
                .param("issued", statuses.contains(QuoteStatus.ISSUED))
                .param("accepted", statuses.contains(QuoteStatus.ACCEPTED))
                .param("expired", statuses.contains(QuoteStatus.EXPIRED))
                .param("today", today)
                .param("limit", limit)
                .query(this::quote)
                .list();
    }

    private Quote quote(ResultSet rs, int row) throws SQLException {
        String price = rs.getString("price");
        String declaration = rs.getString("declaration");
        String acceptance = rs.getString("acceptance");
        String transfer = rs.getString("transfer");
        String binding = rs.getString("binding");
        return new Quote(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getInt("revision"),
                rs.getObject("party_id", UUID.class),
                rs.getString("product_code"),
                rs.getString("version_number"),
                rs.getString("plan"),
                strings(rs.getArray("options")),
                new LinkedHashMap<>(json.readValue(rs.getString("inputs"), INPUTS)),
                new LinkedHashMap<>(json.readValue(rs.getString("answers"), INPUTS)),
                rs.getObject("effective_date", LocalDate.class),
                QuoteStatus.valueOf(rs.getString("status")),
                price == null ? null : json.readValue(price, SalePrice.class),
                rs.getObject("valid_until", LocalDate.class),
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"),
                rs.getObject("superseded_by", UUID.class),
                instant(rs.getTimestamp("created_at")),
                rs.getString("created_by"),
                instant(rs.getTimestamp("updated_at")),
                rs.getString("updated_by"),
                rs.getLong("version"),
                referral(rs),
                declaration == null ? null : json.readValue(declaration, Quote.Declaration.class),
                acceptance == null ? null : json.readValue(acceptance, Quote.Acceptance.class),
                transfer == null ? null : json.readValue(transfer, Quote.Transfer.class),
                binding == null ? null : json.readValue(binding, Quote.Binding.class),
                instant(rs.getTimestamp("captured_offline_at")));
    }

    private String declaration(Quote quote) {
        return quote.declaration() == null ? null : json.writeValueAsString(quote.declaration());
    }

    private static Quote.Referral referral(ResultSet rs) throws SQLException {
        Integer level = rs.getObject("referral_level", Integer.class);
        return level == null
                ? null
                : new Quote.Referral(level, rs.getString("decided_by"), instant(rs.getTimestamp("decided_at")),
                        rs.getString("decision_comment"));
    }

    private static Timestamp decidedAt(Quote quote) {
        return quote.referral() == null || quote.referral().decidedAt() == null
                ? null
                : Timestamp.from(quote.referral().decidedAt());
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
