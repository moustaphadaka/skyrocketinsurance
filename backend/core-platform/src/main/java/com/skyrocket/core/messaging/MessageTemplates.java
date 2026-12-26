package com.skyrocket.core.messaging;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Modèles des messages au client (§8.7), lus depuis {@code messaging/templates.json} : un texte français et anglais
 * par modèle, à paramètres {@code {{nom}}}, sa version, son caractère sensible (texte expurgé après l'envoi) et le
 * modèle WhatsApp approuvé qui lui correspond (nom, paramètres du corps dans l'ordre, bouton « copier le code »).
 */
public final class MessageTemplates {

    /** Langue de repli d'un client sans langue connue. */
    public static final String DEFAULT_LANGUAGE = "fr";

    private static final String RESOURCE = "/messaging/templates.json";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    /** Modèle WhatsApp approuvé chez Meta : nom, paramètres du corps dans l'ordre, paramètre du bouton de copie. */
    public record WhatsApp(String name, List<String> parameters, String copyCode) {

        public WhatsApp {
            parameters = List.copyOf(parameters);
        }
    }

    /** Modèle : code, version, sensible, texte par langue, modèle WhatsApp, paramètres attendus. */
    public record Template(String code, int version, boolean sensitive, Map<String, String> text, WhatsApp whatsapp,
            Set<String> parameters) {}

    private record Raw(String code, int version, boolean sensitive, String fr, String en, WhatsApp whatsapp) {}

    private final Map<String, Template> templates;

    private MessageTemplates(Map<String, Template> templates) {
        this.templates = templates;
    }

    /** Lit et vérifie les modèles ; un modèle incohérent empêche le démarrage. */
    public static MessageTemplates load() {
        List<Raw> raws;
        try (InputStream in = MessageTemplates.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Modèles de messages introuvables : " + RESOURCE);
            }
            raws = JsonMapper.builder().build().readValue(in, new TypeReference<List<Raw>>() {});
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        Map<String, Template> templates = new LinkedHashMap<>();
        for (Raw raw : raws) {
            Set<String> parameters = placeholders(raw.fr());
            if (!parameters.equals(placeholders(raw.en()))) {
                throw new IllegalStateException("Modèle " + raw.code() + " : paramètres différents en français et en anglais.");
            }
            WhatsApp whatsapp = raw.whatsapp();
            if (whatsapp == null || !parameters.containsAll(whatsapp.parameters())
                    || (whatsapp.copyCode() != null && !parameters.contains(whatsapp.copyCode()))) {
                throw new IllegalStateException("Modèle " + raw.code() + " : modèle WhatsApp absent ou incohérent.");
            }
            Map<String, String> text = new LinkedHashMap<>();
            text.put("fr", raw.fr());
            text.put("en", raw.en());
            if (templates.put(raw.code(), new Template(raw.code(), raw.version(), raw.sensitive(), Map.copyOf(text),
                    whatsapp, Set.copyOf(parameters))) != null) {
                throw new IllegalStateException("Modèle " + raw.code() + " en double.");
            }
        }
        return new MessageTemplates(Map.copyOf(templates));
    }

    public Set<String> codes() {
        return templates.keySet();
    }

    /** Modèle de ce code ; {@link IllegalArgumentException} s'il n'existe pas. */
    public Template template(String code) {
        Template template = templates.get(code);
        if (template == null) {
            throw new IllegalArgumentException("Modèle de message inconnu : " + code);
        }
        return template;
    }

    /** Langue servie : celle du client si un texte existe, le français sinon. */
    public String language(String language) {
        return "en".equals(language) ? "en" : DEFAULT_LANGUAGE;
    }

    /** Texte du modèle dans la langue du client ; {@link IllegalArgumentException} si un paramètre manque. */
    public String render(String code, String language, Map<String, String> params) {
        Template template = template(code);
        Matcher matcher = PLACEHOLDER.matcher(template.text().get(language(language)));
        StringBuilder text = new StringBuilder();
        while (matcher.find()) {
            String value = params.get(matcher.group(1));
            if (value == null) {
                throw new IllegalArgumentException("Modèle " + code + " : paramètre « " + matcher.group(1) + " » manquant.");
            }
            matcher.appendReplacement(text, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(text);
        return text.toString();
    }

    private static Set<String> placeholders(String text) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }
}
