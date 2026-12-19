package com.skyrocket.core.common.web.idempotency;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.ProblemFactory;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Idempotence des {@code POST} de l'API (§9.6) : l'en-tête {@code Idempotency-Key} est obligatoire ; la
 * même requête rejouée avec la même clé reçoit la réponse de la première, sans nouveau traitement ; la
 * même clé pour une autre requête est refusée ({@code IDEMPOTENCY_KEY_REUSED}) ; pendant le traitement,
 * la même clé reçoit {@code IDEMPOTENCY_KEY_IN_USE} (à réessayer). Les réponses 5xx ne sont pas
 * conservées : la requête peut être réessayée avec la même clé.
 *
 * <p>Placé après la résolution du locataire : les clés sont propres à chaque locataire. Une requête sans
 * locataire passe sans contrôle ; l'autorisation la refuse ensuite.
 */
public class IdempotencyFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";

    private static final String POINTER = "/headers/" + HEADER;
    private static final Pattern VALID_KEY = Pattern.compile("[\\x20-\\x7E]{1,255}");

    private final IdempotencyStore store;
    private final ProblemFactory problems;

    public IdempotencyFilter(IdempotencyStore store, ProblemFactory problems) {
        this.store = store;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !"POST".equals(request.getMethod()) || !path.startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<UUID> tenant = TenantContext.current();
        if (tenant.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        String key = request.getHeader(HEADER);
        if (key == null || key.isBlank()) {
            problems.write(missingKey(), request, response);
            return;
        }
        key = key.strip();
        if (!VALID_KEY.matcher(key).matches()) {
            problems.write(invalidKey(), request, response);
            return;
        }
        byte[] body = request.getInputStream().readAllBytes();
        switch (store.reserve(tenant.get(), key, requestHash(request, body))) {
            case IdempotencyStore.Replay replay -> replay.response().writeTo(response);
            case IdempotencyStore.Mismatch mismatch -> problems.write(reused(), request, response);
            case IdempotencyStore.InProgress inProgress -> {
                response.setHeader(HttpHeaders.RETRY_AFTER, "1");
                problems.write(inUse(), request, response);
            }
            case IdempotencyStore.Reserved reserved -> process(
                    tenant.get(), key, new CachedBodyRequest(request, body), response, chain);
        }
    }

    private void process(
            UUID tenant, String key, HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var capturing = new ContentCachingResponseWrapper(response);
        boolean stored = false;
        try {
            chain.doFilter(request, capturing);
            if (capturing.getStatus() < 500) {
                store.complete(tenant, key, StoredResponse.of(capturing));
                stored = true;
            }
        } finally {
            if (!stored) {
                store.release(tenant, key);
            }
            capturing.copyBodyToResponse();
        }
    }

    /**
     * Empreinte de la requête : appelant, méthode, chemin, paramètres, version visée et corps. L'appelant
     * en fait partie : la clé d'un autre utilisateur du locataire est refusée au lieu de lui rendre une
     * réponse qu'il n'est peut-être pas autorisé à lire.
     */
    static String requestHash(HttpServletRequest request, byte[] body) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            Authentication caller = SecurityContextHolder.getContext().getAuthentication();
            for (String part : new String[] {
                caller == null ? "" : caller.getName(),
                request.getMethod(),
                request.getRequestURI(),
                String.valueOf(request.getQueryString()),
                String.valueOf(request.getHeader(EntityTags.IF_MATCH))
            }) {
                sha256.update(part.getBytes(StandardCharsets.UTF_8));
                sha256.update((byte) '\n');
            }
            return HexFormat.of().formatHex(sha256.digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    private static BusinessException missingKey() {
        return new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of(
                        "L'en-tête Idempotency-Key est obligatoire sur un POST : générez une clé unique (UUID) par"
                                + " opération et réutilisez-la pour réessayer.",
                        "The Idempotency-Key header is required on a POST: generate a unique key (UUID) per"
                                + " operation and reuse it to retry."),
                List.of(new FieldViolation(
                        POINTER, "REQUIRED", LocalizedMessage.of("En-tête obligatoire.", "Required header."))),
                List.of());
    }

    private static BusinessException invalidKey() {
        return new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of(
                        "La clé d'idempotence est invalide.", "The idempotency key is invalid."),
                List.of(new FieldViolation(
                        POINTER,
                        "INVALID_FORMAT",
                        LocalizedMessage.of(
                                "De 1 à 255 caractères ASCII imprimables.", "1 to 255 printable ASCII characters."))),
                List.of());
    }

    private static BusinessException reused() {
        return new BusinessException(
                ErrorCode.IDEMPOTENCY_KEY_REUSED,
                LocalizedMessage.of(
                        "Cette clé d'idempotence a déjà servi pour une autre requête : utilisez une nouvelle clé pour"
                                + " une nouvelle opération.",
                        "This idempotency key was already used for another request: use a new key for a new"
                                + " operation."));
    }

    private static BusinessException inUse() {
        return new BusinessException(
                ErrorCode.IDEMPOTENCY_KEY_IN_USE,
                LocalizedMessage.of(
                        "Une requête avec cette clé d'idempotence est en cours de traitement : réessayez dans un"
                                + " instant avec la même clé.",
                        "A request with this idempotency key is still being processed: retry shortly with the same"
                                + " key."));
    }

    /** Requête dont le corps, déjà lu pour l'empreinte, peut être relu par le traitement. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            var bytes = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return bytes.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return bytes.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return bytes.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("Lecture asynchrone non prise en charge");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
