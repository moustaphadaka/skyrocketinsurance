package com.skyrocket.core.common.security.agent;

import java.util.Locale;

/** Niveau de risque d'une opération pour un agent IA (x-agent-risk des contrats, §9.8), du plus faible au plus fort. */
public enum AgentRisk {
    READ,
    LOW,
    HIGH,
    CRITICAL;

    /** Lit une valeur des contrats : read, low, high ou critical. */
    public static AgentRisk of(String value) {
        return valueOf(value.strip().toUpperCase(Locale.ROOT));
    }

    /** Vrai si une opération de ce risque reste dans la limite donnée par ce niveau. */
    public boolean allows(AgentRisk risk) {
        return risk.compareTo(this) <= 0;
    }
}
