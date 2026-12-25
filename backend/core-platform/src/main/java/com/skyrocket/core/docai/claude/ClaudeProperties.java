package com.skyrocket.core.docai.claude;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Lecture des pièces par Claude ({@code skyrocket.docai.claude}) : clé d'API (variable d'environnement
 * {@code ANTHROPIC_API_KEY}, jamais en clair dans la configuration), adresse du service (vide : celle du SDK), modèle,
 * effort, plafond de jetons de sortie, délai d'un appel et nombre de nouveaux essais du SDK.
 */
@ConfigurationProperties("skyrocket.docai.claude")
public record ClaudeProperties(String apiKey, String baseUrl, String model, String effort, long maxTokens,
        Duration timeout, int maxRetries) {

    public ClaudeProperties {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "skyrocket.docai.claude.api-key est requis avec skyrocket.docai.provider=claude");
        }
        baseUrl = baseUrl == null || baseUrl.isBlank() ? null : baseUrl;
        model = model == null || model.isBlank() ? "claude-opus-5-6" : model;
        effort = effort == null || effort.isBlank() ? "medium" : effort;
        maxTokens = maxTokens <= 0 ? 16000 : maxTokens;
        timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
        maxRetries = maxRetries < 0 ? 2 : maxRetries;
    }

    @Override
    public String toString() {
        return "ClaudeProperties[baseUrl=" + baseUrl + ", model=" + model + ", effort=" + effort + ", maxTokens="
                + maxTokens + ", timeout=" + timeout + ", maxRetries=" + maxRetries + "]";
    }
}
