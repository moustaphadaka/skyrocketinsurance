package com.skyrocket.core.referential;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Listes de codes communes à tous les locataires (schéma {@code referential}, sans isolation par locataire). */
@Repository
class ReferentialRepository {

    private static final TypeReference<Map<String, Object>> VALUES = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ReferentialRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Toutes les listes, dans leur ordre d'affichage, avec leurs portées. */
    List<CodeList> lists() {
        Map<String, List<Scope>> scopes = scopes(null);
        return jdbc.sql("""
                        select id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes::text
                        from referential.code_list
                        order by sort_order
                        """)
                .query((rs, row) -> list(rs, scopes.getOrDefault(rs.getString("code"), List.of())))
                .list();
    }

    Optional<CodeList> list(String code) {
        Map<String, List<Scope>> scopes = scopes(code);
        return jdbc.sql("""
                        select id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes::text
                        from referential.code_list
                        where code = :code
                        """)
                .param("code", code)
                .query((rs, row) -> list(rs, scopes.getOrDefault(code, List.of())))
                .optional();
    }

    Optional<Scope> scope(String list, String jurisdiction) {
        return scopes(list).getOrDefault(list, List.of()).stream()
                .filter(scope -> scope.jurisdiction().equals(jurisdiction))
                .findFirst();
    }

    /** Éléments d'une portée qui répondent au filtre, par rang croissant. */
    List<CodeListItem> items(String list, ItemQuery query) {
        String text = query.text() == null || query.text().isBlank() ? null : searchable(query.text().strip());
        return jdbc.sql("""
                        select code, jurisdiction, parent_code, label_fr, label_en, attributes::text,
                               valid_from, valid_to, sort_order
                        from referential.code_list_item
                        where list_code = :list and jurisdiction = :jurisdiction and sort_order > :after
                          and (cast(:parent as text) is null or parent_code = :parent)
                          and (not :roots or parent_code is null)
                          and (cast(:pattern as text) is null or search_text like :pattern escape '\\')
                        order by sort_order
                        limit :limit
                        """)
                .param("list", list)
                .param("jurisdiction", query.jurisdiction())
                .param("after", query.afterRank())
                .param("parent", query.parent())
                .param("roots", query.roots())
                .param("pattern", text == null ? null : "%" + escapeLike(text) + "%")
                .param("limit", query.limit())
                .query((rs, row) -> item(rs))
                .list();
    }

    /** Codes des éléments d'une portée. */
    Set<String> codes(String list, String jurisdiction) {
        return new HashSet<>(jdbc.sql("""
                        select code from referential.code_list_item where list_code = :list and jurisdiction = :jurisdiction
                        """)
                .param("list", list)
                .param("jurisdiction", jurisdiction)
                .query(String.class)
                .list());
    }

    /** Codes de cette portée qui servent de parent aux éléments d'une autre liste (la marque d'un modèle). */
    Set<String> referencedParents(String list, String jurisdiction) {
        return new HashSet<>(jdbc.sql("""
                        select distinct parent_code from referential.code_list_item
                        where parent_list = :list and jurisdiction = :jurisdiction and list_code <> :list
                        """)
                .param("list", list)
                .param("jurisdiction", jurisdiction)
                .query(String.class)
                .list());
    }

    /**
     * Remplace les éléments d'une portée et renvoie sa nouvelle révision. {@code expectedRevision} vaut 0 pour une
     * portée qui n'existe pas encore ; une révision qui a changé entre-temps lève
     * {@link OptimisticLockingFailureException} et ne modifie rien.
     */
    @Transactional
    long replace(
            String list,
            String jurisdiction,
            List<CodeListItem> items,
            ValidationStatus status,
            String source,
            long expectedRevision) {
        String parentList = list(list).orElseThrow().parentList();
        long revision;
        if (expectedRevision == 0) {
            int created = jdbc.sql("""
                            insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr)
                            values (:list, :jurisdiction, :status, :source)
                            on conflict do nothing
                            """)
                    .param("list", list)
                    .param("jurisdiction", jurisdiction)
                    .param("status", status.name())
                    .param("source", source)
                    .update();
            if (created == 0) {
                throw conflict(list, jurisdiction);
            }
            revision = 1;
        } else {
            revision = jdbc.sql("""
                            update referential.code_list_scope
                            set status = :status, source_fr = :source, revision = revision + 1, updated_at = now()
                            where list_code = :list and jurisdiction = :jurisdiction and revision = :expected
                            returning revision
                            """)
                    .param("list", list)
                    .param("jurisdiction", jurisdiction)
                    .param("status", status.name())
                    .param("source", source)
                    .param("expected", expectedRevision)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> conflict(list, jurisdiction));
        }
        jdbc.sql("delete from referential.code_list_item where list_code = :list and jurisdiction = :jurisdiction")
                .param("list", list)
                .param("jurisdiction", jurisdiction)
                .update();
        for (CodeListItem item : items) {
            jdbc.sql("""
                            insert into referential.code_list_item (list_code, jurisdiction, code, parent_list, parent_code,
                                label_fr, label_en, attributes, valid_from, valid_to, sort_order)
                            values (:list, :jurisdiction, :code, :parentList, :parentCode, :fr, :en, cast(:attributes as jsonb),
                                :validFrom, :validTo, :rank)
                            """)
                    .param("list", list)
                    .param("jurisdiction", jurisdiction)
                    .param("code", item.code())
                    .param("parentList", item.parentCode() == null ? null : parentList)
                    .param("parentCode", item.parentCode())
                    .param("fr", item.label().fr())
                    .param("en", item.label().en())
                    .param("attributes", json.writeValueAsString(item.attributes()))
                    .param("validFrom", item.validFrom())
                    .param("validTo", item.validTo())
                    .param("rank", item.rank())
                    .update();
        }
        return revision;
    }

    /** Forme cherchable d'un texte : minuscules, sans accents (comme la colonne {@code search_text}). */
    static String searchable(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static OptimisticLockingFailureException conflict(String list, String jurisdiction) {
        return new OptimisticLockingFailureException(
                "La portée " + list + "/" + jurisdiction + " a changé depuis sa lecture.");
    }

    private Map<String, List<Scope>> scopes(String list) {
        Map<String, List<Scope>> scopes = new LinkedHashMap<>();
        jdbc.sql("""
                        select s.list_code, s.jurisdiction, s.status, s.source_fr, s.revision, count(i.code) as items
                        from referential.code_list_scope s
                        left join referential.code_list_item i
                          on i.list_code = s.list_code and i.jurisdiction = s.jurisdiction
                        where cast(:list as text) is null or s.list_code = :list
                        group by s.list_code, s.jurisdiction
                        order by s.list_code, s.jurisdiction = '*' desc, s.jurisdiction
                        """)
                .param("list", list)
                .query((rs, row) -> {
                    scopes.computeIfAbsent(rs.getString("list_code"), key -> new ArrayList<>())
                            .add(new Scope(
                                    rs.getString("jurisdiction"),
                                    ValidationStatus.valueOf(rs.getString("status")),
                                    rs.getString("source_fr"),
                                    rs.getLong("revision"),
                                    rs.getInt("items")));
                    return null;
                })
                .list();
        return scopes;
    }

    private CodeList list(ResultSet rs, List<Scope> scopes) throws SQLException {
        String descriptionFr = rs.getString("description_fr");
        List<Attribute> attributes = new ArrayList<>();
        for (JsonNode attribute : json.readTree(rs.getString("attributes"))) {
            attributes.add(new Attribute(
                    attribute.get("code").asString(),
                    AttributeType.valueOf(attribute.get("type").asString()),
                    new Labels(attribute.get("labelFr").asString(), attribute.get("labelEn").asString()),
                    attribute.path("required").asBoolean(false)));
        }
        return new CodeList(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                new Labels(rs.getString("label_fr"), rs.getString("label_en")),
                descriptionFr == null ? null : new Labels(descriptionFr, rs.getString("description_en")),
                rs.getString("parent_list"),
                attributes,
                scopes);
    }

    private CodeListItem item(ResultSet rs) throws SQLException {
        return new CodeListItem(
                rs.getString("code"),
                rs.getString("jurisdiction"),
                rs.getString("parent_code"),
                new Labels(rs.getString("label_fr"), rs.getString("label_en")),
                json.readValue(rs.getString("attributes"), VALUES),
                date(rs.getDate("valid_from")),
                date(rs.getDate("valid_to")),
                rs.getInt("sort_order"));
    }

    private static LocalDate date(Date date) {
        return date == null ? null : date.toLocalDate();
    }
}
