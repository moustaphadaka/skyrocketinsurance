package com.skyrocket.core.referential;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.common.xlsx.WorkbookGuard;
import com.skyrocket.core.referential.ReferentialViews.ItemView;
import com.skyrocket.core.referential.ReferentialViews.ReferentialView;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

/** Référentiels communs (§11.5), publics comme le glossaire et les packs juridictionnels. */
@RestController
class ReferentialController {

    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 500;
    static final int MAX_LIST_LIMIT = 100;
    static final Pattern JURISDICTION = Pattern.compile("^([A-Z]{2}|\\*)$");

    private final ReferentialRepository referentials;
    private final ReferentialService service;

    ReferentialController(ReferentialRepository referentials, ReferentialService service) {
        this.referentials = referentials;
        this.service = service;
    }

    @GetMapping(path = ReferentialViews.BASE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<ReferentialView>> listReferentials(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIST_LIMIT);
        Integer after = page.afterAs(Integer::valueOf);
        int from = after == null ? 0 : Math.max(0, after);
        List<CodeList> all = referentials.lists();
        List<Ranked> rows = new ArrayList<>();
        for (int position = from; position < all.size() && rows.size() < page.fetchSize(); position++) {
            rows.add(new Ranked(position + 1, all.get(position)));
        }
        CursorPage<Ranked> ranked = CursorPage.of(rows, page, row -> Integer.toString(row.position()), request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(new CursorPage<>(
                        ranked.items().stream().map(row -> ReferentialView.of(row.list(), language)).toList(),
                        ranked.nextCursor(),
                        ranked._links()));
    }

    /** Liste et sa position (à partir de 1) dans l'ordre d'affichage : la position sert de clé de reprise. */
    private record Ranked(int position, CodeList list) {}

    @GetMapping(path = ReferentialViews.BASE + "/{list}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReferentialView> getReferential(@PathVariable String list, HttpServletRequest request) {
        String language = Languages.resolve(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(ReferentialView.of(find(referentials, list), language));
    }

    @GetMapping(path = ReferentialViews.BASE + "/{list}/items", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<ItemView>> listReferentialItems(
            @PathVariable String list,
            @RequestParam(required = false) String jurisdiction,
            @RequestParam(required = false) String parent,
            @RequestParam(required = false) Boolean roots,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        find(referentials, list);
        requireJurisdiction(jurisdiction, "/query/jurisdiction");
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Integer afterRank = page.afterAs(Integer::valueOf);
        List<CodeListItem> rows = referentials.items(list, new ItemQuery(
                jurisdiction, blankToNull(parent), Boolean.TRUE.equals(roots), q, afterRank == null ? 0 : afterRank,
                page.fetchSize()));
        CursorPage<CodeListItem> ranked = CursorPage.of(rows, page, item -> Integer.toString(item.rank()), request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(new CursorPage<>(
                        ranked.items().stream().map(item -> ItemView.of(item, language)).toList(),
                        ranked.nextCursor(),
                        ranked._links()));
    }

    @GetMapping(path = ReferentialViews.BASE + "/{list}/workbook", produces = WorkbookGuard.MEDIA_TYPE)
    ResponseEntity<byte[]> exportReferential(
            @PathVariable String list,
            @RequestParam(required = false) String jurisdiction,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        ReferentialService.Export export = service.export(list, jurisdiction, language);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(WorkbookGuard.MEDIA_TYPE))
                .eTag(EntityTags.of(export.revision()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(list + "-" + (Scope.ALL.equals(jurisdiction) ? "ALL" : jurisdiction) + ".xlsx")
                        .build()
                        .toString())
                .body(export.workbook());
    }

    @PutMapping(
            path = ReferentialViews.BASE + "/{list}/workbook",
            consumes = WorkbookGuard.MEDIA_TYPE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Scope> importReferential(
            @PathVariable String list,
            @RequestParam(required = false) String jurisdiction,
            @RequestBody byte[] workbook,
            HttpServletRequest request) {
        String self = UriComponentsBuilder.fromPath(ReferentialViews.BASE + "/{list}/workbook")
                .queryParam("jurisdiction", jurisdiction)
                .encode()
                .buildAndExpand(list)
                .toUriString();
        Scope scope = service.importWorkbook(
                Actor.current(), list, jurisdiction, workbook, current -> EntityTags.requireMatch(request, current, self));
        return ResponseEntity.ok()
                .eTag(EntityTags.of(scope.revision()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(scope);
    }

    static CodeList find(ReferentialRepository referentials, String code) {
        return referentials.list(code).orElseThrow(() -> new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Aucun référentiel " + code + ".", "No referential " + code + ".")));
    }

    /** 400 si la juridiction manque ou n'est ni un code pays ISO 3166-1 alpha-2 ni {@code *}. */
    static void requireJurisdiction(String jurisdiction, String pointer) {
        if (jurisdiction == null || jurisdiction.isBlank()) {
            throw invalid(pointer, "REQUIRED", LocalizedMessage.of(
                    "Paramètre obligatoire : code pays (GN, SN, CI) ou * pour toutes les juridictions.",
                    "Required parameter: country code (GN, SN, CI) or * for every jurisdiction."));
        }
        if (!JURISDICTION.matcher(jurisdiction).matches()) {
            throw invalid(pointer, "INVALID_FORMAT", LocalizedMessage.of(
                    "Code pays ISO 3166-1 en deux majuscules (GN) ou * attendu.",
                    "Two-letter ISO 3166-1 country code (GN) or * expected."));
        }
    }

    private static BusinessException invalid(String pointer, String code, LocalizedMessage message) {
        return new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of("Juridiction invalide : voir errors.", "Invalid jurisdiction: see errors."),
                List.of(new FieldViolation(pointer, code, message)),
                List.of());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
