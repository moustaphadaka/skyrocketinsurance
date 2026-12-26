package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageProviderException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClientException;

/** Lecture commune des réponses des fournisseurs : corps en texte, erreur reprenable ou définitive selon le statut. */
final class ProviderHttp {

    private static final int EXCERPT = 300;

    private ProviderHttp() {}

    /** Corps d'une réponse 2xx ; lève l'échec du fournisseur sinon. */
    static String body(String provider, ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
        if (status >= 200 && status < 300) {
            return body;
        }
        boolean retryable = status >= 500 || status == 401 || status == 408 || status == 429;
        throw new MessageProviderException("Fournisseur " + provider + " : réponse " + status + " "
                + excerpt(body), !retryable);
    }

    /** Appel au fournisseur ; une panne du réseau est un échec reprenable. */
    static <T> T call(String provider, Supplier<T> call) {
        try {
            return call.get();
        } catch (MessageProviderException error) {
            throw error;
        } catch (RestClientException error) {
            throw new MessageProviderException("Fournisseur " + provider + " injoignable : " + error.getMessage(), error);
        }
    }

    private static String excerpt(String body) {
        String flat = body.replaceAll("\\s+", " ").strip();
        return flat.length() <= EXCERPT ? flat : flat.substring(0, EXCERPT) + "…";
    }
}
