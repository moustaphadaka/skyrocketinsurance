package com.skyrocket.core.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Gabarit HAL-FORMS : une action que l'appelant peut entreprendre maintenant sur la ressource, avec la
 * méthode, la cible et les champs à fournir. Une action absente des gabarits n'est pas permise.
 */
public record HalFormsTemplate(String method, String target, String title, List<Property> properties) {

    public HalFormsTemplate {
        properties = List.copyOf(properties);
    }

    /** Champ du gabarit ; {@code maxLength} omis quand il est sans objet. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Property(String name, boolean required, String type, Integer maxLength) {}
}
