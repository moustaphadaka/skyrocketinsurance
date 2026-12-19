package com.skyrocket.core.common.web;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Page d'une liste paginée par curseur (§9.4) : {@code items}, {@code nextCursor} (null en fin de liste)
 * et les liens {@code self} et {@code next}. Le curseur est opaque pour le client (clé de tri encodée
 * en base64url).
 */
public record CursorPage<T>(List<T> items, String nextCursor, Map<String, Link> _links) {

    static final String CURSOR = "cursor";
    static final String LIMIT = "limit";

    public CursorPage {
        items = List.copyOf(items);
        _links = Map.copyOf(_links);
    }

    /**
     * Construit la page à partir des lignes lues ({@link Request#fetchSize()} au plus) : une ligne de
     * plus que la limite signale qu'une page suivante existe.
     */
    public static <T> CursorPage<T> of(
            List<T> fetched, Request page, Function<T, String> keyOf, HttpServletRequest request) {
        boolean hasNext = fetched.size() > page.limit();
        List<T> items = hasNext ? fetched.subList(0, page.limit()) : fetched;
        String nextCursor = hasNext ? encode(keyOf.apply(items.getLast())) : null;

        Map<String, Link> links = new LinkedHashMap<>();
        String query = request.getQueryString();
        links.put("self", new Link(request.getRequestURI() + (query == null ? "" : "?" + query)));
        if (nextCursor != null) {
            UriComponentsBuilder next = UriComponentsBuilder.fromPath(request.getRequestURI())
                    .queryParam(CURSOR, nextCursor)
                    .queryParam(LIMIT, page.limit());
            request.getParameterMap().forEach((name, values) -> {
                if (!CURSOR.equals(name) && !LIMIT.equals(name)) {
                    next.queryParam(name, (Object[]) values);
                }
            });
            links.put("next", new Link(next.encode().build().toUriString()));
        }
        return new CursorPage<>(items, nextCursor, links);
    }

    static String encode(String key) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(StandardCharsets.UTF_8));
    }

    /** Demande de page validée : clé après laquelle reprendre (ou null) et nombre maximal d'éléments. */
    public record Request(String after, int limit) {

        /**
         * Valide les paramètres {@code cursor} et {@code limit} d'une requête.
         *
         * @throws BusinessException {@code VALIDATION_FAILED} si la limite est hors bornes ou le curseur illisible
         */
        public static Request of(String cursor, Integer limit, int defaultLimit, int maxLimit) {
            int effective = limit == null ? defaultLimit : limit;
            if (effective < 1 || effective > maxLimit) {
                throw invalid(
                        "/" + LIMIT,
                        "OUT_OF_RANGE",
                        LocalizedMessage.of(
                                "La limite doit être comprise entre 1 et " + maxLimit + " (reçu : " + effective + ").",
                                "The limit must be between 1 and " + maxLimit + " (received: " + effective + ")."));
            }
            if (cursor == null || cursor.isEmpty()) {
                return new Request(null, effective);
            }
            try {
                return new Request(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8), effective);
            } catch (IllegalArgumentException e) {
                throw invalidCursor();
            }
        }

        /** Nombre de lignes à lire : la limite plus une, pour savoir s'il existe une page suivante. */
        public int fetchSize() {
            return limit + 1;
        }

        /** Clé de reprise convertie par {@code parser} ; un curseur qui ne se convertit pas est refusé. */
        public <K> K afterAs(Function<String, K> parser) {
            if (after == null) {
                return null;
            }
            try {
                return parser.apply(after);
            } catch (RuntimeException e) {
                throw invalidCursor();
            }
        }

        private static BusinessException invalidCursor() {
            return invalid(
                    "/" + CURSOR,
                    "INVALID_CURSOR",
                    LocalizedMessage.of(
                            "Le curseur est illisible : reprenez la valeur nextCursor d'une page précédente, ou omettez-le.",
                            "The cursor is unreadable: reuse the nextCursor value of a previous page, or omit it."));
        }

        private static BusinessException invalid(String pointer, String code, LocalizedMessage message) {
            return new BusinessException(
                    ErrorCode.VALIDATION_FAILED, message, List.of(new FieldViolation(pointer, code, message)), List.of());
        }
    }
}
