package com.skyrocket.core.claims;

import com.skyrocket.core.claims.ClaimDeclarationInput.ThirdParty;
import com.skyrocket.core.claims.ClaimDeclarationInput.Victim;
import com.skyrocket.core.claims.ClaimDeclarationInput.Witness;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Déclaration des sinistres et décision sur leur garantie (§6.1 à §6.3, contrat {@code claims.yaml}, ADR-0051). Le
 * contrôleur lit le corps JSON et relève ensemble ses erreurs de format (type, valeur inconnue) ; le service relève
 * ensuite les erreurs de saisie (champ manquant, trop long, hors bornes).
 */
@RestController
class ClaimController {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final Claims claims;

    ClaimController(Claims claims) {
        this.claims = claims;
    }

    @PostMapping(
            path = ClaimViews.CLAIMS,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClaimViews.ClaimView> declareClaim(@RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = Actor.current();
        Claim declared = claims.declare(actor, declaration(body));
        return ResponseEntity.created(URI.create(ClaimViews.claim(declared.id())))
                .eTag(EntityTags.of(declared.version()))
                .body(view(actor, declared, request));
    }

    @GetMapping(path = ClaimViews.CLAIMS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<ClaimViews.ClaimView>> listClaims(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String policyId,
            @RequestParam(required = false) String number,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        ClaimStatus wanted = enumeration(violations, "/status", status, ClaimStatus::valueOf, ClaimStatus.values());
        UUID policy = uuid(violations, "/policyId", policyId);
        reject(violations);
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Actor actor = Actor.current();
        UUID after = page.afterAs(UUID::fromString);
        List<Claim> rows = claims.list(actor, new ClaimFilter(wanted, policy, number), page.fetchSize(),
                after == null ? null : after.toString());
        CursorPage<Claim> found = CursorPage.of(rows, page, claim -> claim.id().toString(), request);
        String language = Languages.resolve(request);
        return ResponseEntity.ok(new CursorPage<>(
                found.items().stream()
                        .map(claim -> ClaimViews.ClaimView.of(claim, null, claims.canDecide(actor, claim), language))
                        .toList(),
                found.nextCursor(),
                found._links()));
    }

    @GetMapping(path = ClaimViews.CLAIMS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClaimViews.ClaimView> getClaim(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(actor, claims.find(actor, id), request);
    }

    @PostMapping(path = ClaimViews.CLAIMS + "/{id}/opening", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClaimViews.ClaimView> openClaim(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        String reason = text(violations, body, "reason");
        reject(violations);
        Actor actor = Actor.current();
        return ok(actor, claims.open(actor, id,
                current -> EntityTags.requireMatch(request, current, ClaimViews.claim(id)), reason), request);
    }

    @PostMapping(path = ClaimViews.CLAIMS + "/{id}/rejection", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClaimViews.ClaimView> rejectClaim(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        RejectionReason reason = enumeration(violations, "/reason", text(violations, body, "reason"),
                RejectionReason::valueOf, RejectionReason.values());
        String motive = text(violations, body, "motive");
        reject(violations);
        Actor actor = Actor.current();
        return ok(actor, claims.reject(actor, id,
                current -> EntityTags.requireMatch(request, current, ClaimViews.claim(id)), reason, motive), request);
    }

    private ResponseEntity<ClaimViews.ClaimView> ok(Actor actor, Claim claim, HttpServletRequest request) {
        return ResponseEntity.ok().eTag(EntityTags.of(claim.version())).body(view(actor, claim, request));
    }

    private ClaimViews.ClaimView view(Actor actor, Claim claim, HttpServletRequest request) {
        return ClaimViews.ClaimView.of(claim, claims.history(actor, claim.id()), claims.canDecide(actor, claim),
                Languages.resolve(request));
    }

    /** Déclaration lue du corps JSON ; 400 avec toutes les erreurs de format, chacune sous son pointeur. */
    private static ClaimDeclarationInput declaration(JsonNode body) {
        List<FieldViolation> violations = new ArrayList<>();
        UUID policyId = uuid(violations, "/policyId", text(violations, body, "policyId"));
        Instant occurredAt = instant(violations, "/occurredAt", text(violations, body, "occurredAt"));
        String place = text(violations, body, "place");
        BigDecimal latitude = number(violations, body, "latitude");
        BigDecimal longitude = number(violations, body, "longitude");
        ClaimNature nature = enumeration(violations, "/nature", text(violations, body, "nature"),
                ClaimNature::valueOf, ClaimNature.values());
        String circumstances = text(violations, body, "circumstances");
        String policeReport = text(violations, body, "policeReport");
        Boolean amicableReport = bool(violations, body, "amicableReport", "/amicableReport");
        String driverName = text(violations, body, "driverName");
        Boolean driverLicenceValid = bool(violations, body, "driverLicenceValid", "/driverLicenceValid");
        Boolean usageAsDeclared = bool(violations, body, "usageAsDeclared", "/usageAsDeclared");
        List<ThirdParty> thirdParties = objects(violations, body, "thirdParties", (item, pointer) -> new ThirdParty(
                text(violations, item, "name", pointer), text(violations, item, "plate", pointer),
                text(violations, item, "insurer", pointer), text(violations, item, "brownCard", pointer)));
        List<Victim> victims = objects(violations, body, "victims", (item, pointer) -> new Victim(
                text(violations, item, "name", pointer),
                Boolean.TRUE.equals(bool(violations, item, "injured", pointer + "/injured"))));
        List<Witness> witnesses = objects(violations, body, "witnesses", (item, pointer) -> new Witness(
                text(violations, item, "name", pointer), text(violations, item, "phone", pointer)));
        reject(violations);
        return new ClaimDeclarationInput(policyId, occurredAt, place, latitude, longitude, nature, circumstances,
                policeReport, Boolean.TRUE.equals(amicableReport), driverName, driverLicenceValid, usageAsDeclared,
                thirdParties, victims, witnesses);
    }

    private interface ItemReader<T> {
        T read(JsonNode item, String pointer);
    }

    /** Tableau d'objets ; absent ou nul : liste vide ; autre type : 400 sous le tableau ou l'élément. */
    private static <T> List<T> objects(List<FieldViolation> violations, JsonNode body, String field,
            ItemReader<T> reader) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            violations.add(format("/" + field, "Liste attendue.", "List expected."));
            return List.of();
        }
        List<T> items = new ArrayList<>();
        for (int i = 0; i < value.size(); i++) {
            JsonNode item = value.get(i);
            String pointer = "/" + field + "/" + i;
            if (item == null || item.isNull()) {
                items.add(null);
            } else if (!item.isObject()) {
                violations.add(format(pointer, "Objet attendu.", "Object expected."));
            } else {
                items.add(reader.read(item, pointer));
            }
        }
        return items;
    }

    private static String text(List<FieldViolation> violations, JsonNode body, String field) {
        return text(violations, body, field, "");
    }

    /** Texte JSON ; absent ou nul : {@code null} ; autre type : 400 sous {@code parent/field}. */
    private static String text(List<FieldViolation> violations, JsonNode body, String field, String parent) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            violations.add(format(parent + "/" + field, "Texte attendu.", "Text expected."));
            return null;
        }
        return value.asString();
    }

    private static BigDecimal number(List<FieldViolation> violations, JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            violations.add(format("/" + field, "Nombre attendu.", "Number expected."));
            return null;
        }
        return value.decimalValue();
    }

    private static Boolean bool(List<FieldViolation> violations, JsonNode body, String field, String pointer) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isBoolean()) {
            violations.add(format(pointer, "Vrai ou faux attendu.", "True or false expected."));
            return null;
        }
        return value.booleanValue();
    }

    private static UUID uuid(List<FieldViolation> violations, String pointer, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.strip());
        } catch (IllegalArgumentException malformed) {
            violations.add(format(pointer, "Identifiant attendu (UUID).", "Identifier expected (UUID)."));
            return null;
        }
    }

    private static Instant instant(List<FieldViolation> violations, String pointer, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value.strip()).toInstant();
        } catch (DateTimeParseException malformed) {
            violations.add(format(pointer, "Date et heure attendues (ISO 8601, par exemple 2027-01-20T16:30:00Z).",
                    "Date and time expected (ISO 8601, e.g. 2027-01-20T16:30:00Z)."));
            return null;
        }
    }

    private static <E extends Enum<E>> E enumeration(List<FieldViolation> violations, String pointer, String value,
            Function<String, E> parse, E[] values) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return parse.apply(value.strip());
        } catch (IllegalArgumentException unknown) {
            String allowed = String.join(", ", Arrays.stream(values).map(Enum::name).toList());
            violations.add(new FieldViolation(pointer, "INVALID_VALUE", LocalizedMessage.of(
                    "Valeur inconnue (" + allowed + ").", "Unknown value (" + allowed + ").")));
            return null;
        }
    }

    private static FieldViolation format(String pointer, String fr, String en) {
        return new FieldViolation(pointer, "INVALID_FORMAT", LocalizedMessage.of(fr, en));
    }

    private static void reject(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                            "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations), List.of());
        }
    }
}
