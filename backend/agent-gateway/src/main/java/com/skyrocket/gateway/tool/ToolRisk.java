package com.skyrocket.gateway.tool;

import java.util.Locale;

/**
 * Risque d'un outil (x-agent-risk de l'opération appelée). Au P0, seuls read et low existent : un outil high ou
 * critical ne peut pas être déclaré (§9.7, phasage).
 */
public enum ToolRisk {
    READ,
    LOW;

    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
