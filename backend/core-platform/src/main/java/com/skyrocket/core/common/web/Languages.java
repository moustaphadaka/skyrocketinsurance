package com.skyrocket.core.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Locale;

/** Langues de la plateforme : français (référence, par défaut) et anglais (décision n°14). */
public final class Languages {

    public static final String FRENCH = "fr";
    public static final String ENGLISH = "en";

    private Languages() {}

    /**
     * Première langue prise en charge dans l'ordre de préférence de l'en-tête {@code Accept-Language} ;
     * français à défaut. {@code en-US} donne l'anglais, une langue non prise en charge le français.
     */
    public static String resolve(HttpServletRequest request) {
        if (request.getHeader("Accept-Language") == null) {
            return FRENCH;
        }
        for (Locale locale : Collections.list(request.getLocales())) {
            String language = locale.getLanguage();
            if (FRENCH.equals(language) || ENGLISH.equals(language)) {
                return language;
            }
        }
        return FRENCH;
    }
}
