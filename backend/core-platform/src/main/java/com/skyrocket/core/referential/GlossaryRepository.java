package com.skyrocket.core.referential;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Lecture du glossaire, référentiel commun à tous les locataires. */
@Repository
class GlossaryRepository {

    private final JdbcClient jdbc;

    GlossaryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Termes dont le rang dépasse {@code afterRank}, dans l'ordre du glossaire. */
    List<RankedTerm> after(int afterRank, int count) {
        return jdbc.sql(
                        """
                        select api_term, label_fr, label_en, remark_fr, sort_order
                        from referential.glossary_term
                        where sort_order > :after
                        order by sort_order
                        limit :count
                        """)
                .param("after", afterRank)
                .param("count", count)
                .query((rs, row) -> new RankedTerm(
                        rs.getInt("sort_order"),
                        new GlossaryTerm(
                                rs.getString("api_term"),
                                new GlossaryTerm.Labels(rs.getString("label_fr"), rs.getString("label_en")),
                                rs.getString("remark_fr"))))
                .list();
    }

    record RankedTerm(int rank, GlossaryTerm term) {}
}
