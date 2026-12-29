package com.skyrocket.core.common.security.agent;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Agents IA connus (§9.7) : leurs jetons portent l'identifiant de leur client OAuth dans {@code azp}.
 *
 * @param clients agents par identifiant de client OAuth
 */
@ConfigurationProperties("skyrocket.agents")
public record AgentProperties(Map<String, Client> clients) {

    public AgentProperties {
        clients = clients == null ? Map.of() : Map.copyOf(clients);
    }

    /**
     * Un agent IA.
     *
     * @param enabled faux pour l'arrêt d'urgence : tous ses jetons sont refusés
     * @param maxRisk risque maximal des opérations qu'il peut appeler (au P0 : low)
     */
    public record Client(Boolean enabled, AgentRisk maxRisk) {

        public Client {
            enabled = enabled == null || enabled;
            maxRisk = maxRisk == null ? AgentRisk.LOW : maxRisk;
        }
    }
}
