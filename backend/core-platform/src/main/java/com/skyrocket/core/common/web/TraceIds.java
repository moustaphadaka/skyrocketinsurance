package com.skyrocket.core.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Identifiant de trace d'une requête : celui de l'en-tête W3C {@code traceparent} de l'appelant s'il
 * est présent, sinon un identifiant aléatoire de 32 caractères hexadécimaux, conservé pour la requête.
 */
public final class TraceIds {

    private static final Pattern TRACEPARENT = Pattern.compile("^[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final String ATTRIBUTE = TraceIds.class.getName();

    private TraceIds() {}

    public static String of(HttpServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof String known) {
            return known;
        }
        String traceId = fromHeader(request.getHeader("traceparent"));
        request.setAttribute(ATTRIBUTE, traceId);
        return traceId;
    }

    private static String fromHeader(String traceparent) {
        if (traceparent != null) {
            Matcher matcher = TRACEPARENT.matcher(traceparent.trim());
            if (matcher.matches() && !matcher.group(1).chars().allMatch(c -> c == '0')) {
                return matcher.group(1);
            }
        }
        byte[] bytes = new byte[16];
        ThreadLocalRandom.current().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
