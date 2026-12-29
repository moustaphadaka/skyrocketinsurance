package com.skyrocket.core.attestation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.springframework.web.util.HtmlUtils;

/**
 * Page publique de vérification (§5.9) : HTML autonome, sans script ni ressource externe, en français ou en anglais.
 * Chaque valeur est échappée ; la page ne montre que l'état, le numéro, la plaque, la période et l'assureur.
 */
final class VerificationPage {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private VerificationPage() {}

    static String of(PublicAttestation attestation, String language) {
        boolean en = "en".equals(language);
        String title = switch (attestation.status()) {
            case VALID -> en ? "Valid certificate" : "Attestation valide";
            case NOT_YET_VALID -> en ? "Certificate not yet in force" : "Attestation pas encore en vigueur";
            case EXPIRED -> en ? "Expired certificate" : "Attestation expirée";
            case REVOKED -> en ? "Cancelled certificate" : "Attestation annulée";
        };
        String tone = switch (attestation.status()) {
            case VALID -> "ok";
            case NOT_YET_VALID -> "wait";
            case EXPIRED, REVOKED -> "ko";
        };
        String from = day(attestation.startsAt());
        String to = DAY.format(attestation.endsOn());
        StringBuilder facts = new StringBuilder();
        fact(facts, en ? "Certificate number" : "Numéro d’attestation", attestation.number());
        fact(facts, en ? "Vehicle registration" : "Immatriculation",
                attestation.plate() != null ? attestation.plate() : en ? "Not provided" : "Non renseignée");
        fact(facts, en ? "Period of cover" : "Période de garantie",
                en ? "from " + from + " to " + to + " inclusive" : "du " + from + " au " + to + " inclus");
        fact(facts, en ? "Insurer" : "Assureur", attestation.insurer());
        if (attestation.revokedAt() != null) {
            boolean scheduled = attestation.revokedAt().isAfter(attestation.checkedAt());
            fact(facts, scheduled ? (en ? "Cancelled from" : "Annulée à compter du") : (en ? "Cancelled on" : "Annulée le"),
                    moment(attestation.revokedAt()));
        }
        String body = "<p class=\"brand\">" + escape(attestation.insurer()) + "</p>\n"
                + "<h1 class=\"" + tone + "\">" + escape(title) + "</h1>\n"
                + "<dl>\n" + facts + "</dl>\n"
                + "<p class=\"note\">" + escape(en
                        ? "Checked on " + moment(attestation.checkedAt()) + ". This page shows only what is needed to"
                                + " check the certificate."
                        : "Vérifiée le " + moment(attestation.checkedAt()) + ". Cette page ne montre que le nécessaire"
                                + " à la vérification de l’attestation.") + "</p>\n";
        return page(en ? "en" : "fr", escape(title) + " — " + escape(attestation.number()), body);
    }

    static String notFound(String language) {
        boolean en = "en".equals(language);
        String title = en ? "Certificate not found" : "Attestation introuvable";
        String body = "<h1 class=\"ko\">" + escape(title) + "</h1>\n<p>" + escape(en
                ? "This verification link matches no certificate: it is incomplete or was not issued by the insurer."
                        + " Contact the insurer named on the certificate."
                : "Ce lien de vérification ne correspond à aucune attestation : il est incomplet ou n’a pas été délivré"
                        + " par l’assureur. Rapprochez-vous de l’assureur indiqué sur l’attestation.") + "</p>\n";
        return page(en ? "en" : "fr", escape(title), body);
    }

    private static void fact(StringBuilder facts, String label, String value) {
        facts.append("<dt>").append(escape(label)).append("</dt><dd>").append(escape(value)).append("</dd>\n");
    }

    private static String page(String language, String title, String body) {
        return "<!DOCTYPE html>\n<html lang=\"" + language + "\">\n<head>\n<meta charset=\"utf-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<meta name=\"robots\" content=\"noindex, nofollow\">\n<title>" + title + "</title>\n<style>\n"
                + "body{margin:0;font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;background:#f4f6f8;"
                + "color:#1b2733}\nmain{max-width:32rem;margin:2rem auto;padding:1.5rem;background:#fff;"
                + "border-radius:8px;box-shadow:0 1px 3px rgba(0,0,0,.12)}\n.brand{margin:0;color:#52606d;"
                + "font-weight:600}\nh1{font-size:1.5rem;margin:.5rem 0 1rem}\n.ok{color:#0f6b3a}\n.wait{color:#8a5a00}"
                + "\n.ko{color:#a3201a}\ndl{display:grid;grid-template-columns:auto 1fr;gap:.5rem 1rem;margin:0}\n"
                + "dt{color:#52606d}\ndd{margin:0;font-weight:600;overflow-wrap:anywhere}\n.note{margin-top:1.5rem;"
                + "font-size:.875rem;color:#52606d}\n</style>\n</head>\n<body>\n<main>\n" + body
                + "</main>\n</body>\n</html>\n";
    }

    private static String day(Instant instant) {
        return DAY.format(LocalDate.ofInstant(instant, ZoneOffset.UTC));
    }

    private static String moment(Instant instant) {
        return MOMENT.format(instant.atZone(ZoneOffset.UTC)) + " UTC";
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8");
    }
}
