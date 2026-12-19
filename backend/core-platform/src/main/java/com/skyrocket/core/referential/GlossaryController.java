package com.skyrocket.core.referential;

import com.skyrocket.core.common.web.CursorPage;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Glossaire métier public (§9.3, annexe A). */
@RestController
class GlossaryController {

    static final int DEFAULT_LIMIT = 200;
    static final int MAX_LIMIT = 200;

    private final GlossaryRepository glossary;

    GlossaryController(GlossaryRepository glossary) {
        this.glossary = glossary;
    }

    @GetMapping(path = "/api/v1/glossary", produces = MediaType.APPLICATION_JSON_VALUE)
    CursorPage<GlossaryTerm> listGlossaryTerms(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Integer afterRank = page.afterAs(Integer::valueOf);
        List<GlossaryRepository.RankedTerm> rows = glossary.after(afterRank == null ? 0 : afterRank, page.fetchSize());
        CursorPage<GlossaryRepository.RankedTerm> ranked =
                CursorPage.of(rows, page, row -> Integer.toString(row.rank()), request);
        return new CursorPage<>(
                ranked.items().stream().map(GlossaryRepository.RankedTerm::term).toList(),
                ranked.nextCursor(),
                ranked._links());
    }
}
