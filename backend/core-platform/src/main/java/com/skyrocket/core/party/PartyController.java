package com.skyrocket.core.party;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.messaging.MessageHistory;
import com.skyrocket.core.party.PartyRequests.ConsentInput;
import com.skyrocket.core.party.PartyRequests.CreatePartyRequest;
import com.skyrocket.core.party.PartyRequests.PartyInput;
import com.skyrocket.core.party.PartyRequests.SearchPartiesRequest;
import com.skyrocket.core.party.PartyViews.Items;
import com.skyrocket.core.party.PartyViews.MessageView;
import com.skyrocket.core.party.PartyViews.PartyView;
import com.skyrocket.core.party.PartyViews.SummaryView;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Clients (§5.1 étape 1, contrat {@code party.yaml}) : recherche, doublons, fiche et consentements. */
@RestController
class PartyController {

    static final int MESSAGES_LIMIT = 20;
    static final int MESSAGES_MAX = 100;

    private final PartyService service;

    PartyController(PartyService service) {
        this.service = service;
    }

    @PostMapping(
            path = PartyViews.PARTIES + "/search",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Items<SummaryView>> searchParties(@RequestBody SearchPartiesRequest body, HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(PartyViews.items(service.search(Actor.current(), body.text(), body.kind()),
                        PartyViews.PARTIES + "/search"));
    }

    @PostMapping(
            path = PartyViews.PARTIES + "/duplicate-checks",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Items<SummaryView>> checkPartyDuplicates(@RequestBody PartyInput body, HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(PartyViews.items(service.duplicates(Actor.current(), body), PartyViews.PARTIES + "/duplicate-checks"));
    }

    @PostMapping(
            path = PartyViews.PARTIES,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PartyView> createParty(@RequestBody CreatePartyRequest body, HttpServletRequest request) {
        Party created = service.create(Actor.current(), body);
        return ResponseEntity.created(URI.create(PartyViews.party(created.id())))
                .eTag(EntityTags.of(created.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(PartyView.of(created));
    }

    @GetMapping(path = PartyViews.PARTIES + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PartyView> getParty(@PathVariable UUID id, HttpServletRequest request) {
        Party party = service.find(Actor.current(), id);
        return ok(party, request);
    }

    @PutMapping(
            path = PartyViews.PARTIES + "/{id}",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PartyView> updateParty(
            @PathVariable UUID id, @RequestBody PartyInput body, HttpServletRequest request) {
        Party updated = service.update(Actor.current(), id, body,
                current -> EntityTags.requireMatch(request, current, PartyViews.party(id)));
        return ok(updated, request);
    }

    @PostMapping(
            path = PartyViews.PARTIES + "/{id}/consents",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PartyView> addPartyConsent(
            @PathVariable UUID id, @RequestBody ConsentInput body, HttpServletRequest request) {
        Party updated = service.addConsent(Actor.current(), id, body,
                current -> EntityTags.requireMatch(request, current, PartyViews.party(id)));
        return ok(updated, request);
    }

    @GetMapping(path = PartyViews.PARTIES + "/{id}/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<MessageView>> listPartyMessages(@PathVariable UUID id,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, MESSAGES_LIMIT, MESSAGES_MAX);
        List<MessageHistory.Entry> rows = service.messages(Actor.current(), id, page.afterAs(UUID::fromString),
                page.fetchSize());
        CursorPage<MessageHistory.Entry> entries = CursorPage.of(rows, page, entry -> entry.id().toString(), request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(new CursorPage<>(entries.items().stream().map(MessageView::of).toList(), entries.nextCursor(),
                        entries._links()));
    }

    private static ResponseEntity<PartyView> ok(Party party, HttpServletRequest request) {
        return ResponseEntity.ok()
                .eTag(EntityTags.of(party.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(PartyView.of(party));
    }
}
