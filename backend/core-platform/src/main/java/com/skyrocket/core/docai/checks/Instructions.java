package com.skyrocket.core.docai.checks;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Consignes et explications des contrôles, en français et en anglais (§7.1 n°4 : remédiation immédiate). Les textes
 * sont des gabarits déterministes : le modèle ne rédige rien.
 */
public final class Instructions {

    private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final Map<String, LocalizedMessage> FIELDS = Map.ofEntries(
            Map.entry("surname", LocalizedMessage.of("nom", "surname")),
            Map.entry("givenNames", LocalizedMessage.of("prénoms", "given names")),
            Map.entry("birthDate", LocalizedMessage.of("date de naissance", "date of birth")),
            Map.entry("documentNumber", LocalizedMessage.of("numéro de la pièce", "document number")),
            Map.entry("expiryDate", LocalizedMessage.of("date d'expiration", "expiry date")),
            Map.entry("licenceNumber", LocalizedMessage.of("numéro du permis", "licence number")),
            Map.entry("categories", LocalizedMessage.of("catégories", "categories")),
            Map.entry("plate", LocalizedMessage.of("immatriculation", "registration number")),
            Map.entry("vin", LocalizedMessage.of("numéro de châssis", "chassis number")),
            Map.entry("fiscalPower", LocalizedMessage.of("puissance fiscale", "fiscal horsepower")),
            Map.entry("ownerName", LocalizedMessage.of("propriétaire", "owner")),
            Map.entry("mrz", LocalizedMessage.of("bande de lecture automatique", "machine-readable zone")));

    private Instructions() {
    }

    /** Libellé d'un champ lu ; son nom s'il n'en a pas. */
    public static LocalizedMessage field(String name) {
        return FIELDS.getOrDefault(name, LocalizedMessage.same(name));
    }

    static LocalizedMessage imageSize(int width, int height) {
        return LocalizedMessage.of(
                "L'image est trop petite (" + width + "×" + height + " px) : reprenez la photo de plus près, la pièce"
                        + " occupant tout le cadre.",
                "The image is too small (" + width + "×" + height + " px): retake the photo closer, with the document"
                        + " filling the frame.");
    }

    static LocalizedMessage sharpness() {
        return LocalizedMessage.of(
                "La photo est floue : reprenez-la bien à plat, sans bouger, à la lumière du jour et sans reflet.",
                "The photo is blurred: retake it flat, holding still, in daylight and without glare.");
    }

    public static LocalizedMessage readable() {
        return LocalizedMessage.of("La pièce est illisible : reprenez la photo en entier, nette et sans reflet.",
                "The document cannot be read: retake the whole document, sharp and without glare.");
    }

    static LocalizedMessage documentType(DocumentType expected) {
        return LocalizedMessage.of("Ce document n'est pas : " + expected.label().fr() + ". Envoyez la bonne pièce.",
                "This document is not: " + expected.label().en() + ". Send the right document.");
    }

    static LocalizedMessage requiredFields(List<String> fields) {
        return LocalizedMessage.of(
                "Informations illisibles sur la pièce (" + labels(fields, "fr") + ") : reprenez la photo en entier,"
                        + " nette.",
                "Information cannot be read on the document (" + labels(fields, "en") + "): retake the whole"
                        + " document, sharp.");
    }

    static LocalizedMessage confidence(List<String> fields) {
        return LocalizedMessage.of("Lecture incertaine (" + labels(fields, "fr") + ") : un agent vérifiera la pièce.",
                "Uncertain reading (" + labels(fields, "en") + "): an agent will check the document.");
    }

    static LocalizedMessage expired(LocalDate expiry) {
        return LocalizedMessage.of(
                "La pièce a expiré le " + FR.format(expiry) + " : envoyez une pièce en cours de validité.",
                "The document expired on " + expiry + ": send a document that is still valid.");
    }

    static LocalizedMessage minor() {
        return LocalizedMessage.of("Le titulaire a moins de 18 ans à la date d'effet du contrat.",
                "The holder is under 18 on the policy's effective date.");
    }

    static LocalizedMessage mrz() {
        return LocalizedMessage.of(
                "La bande de lecture automatique de la pièce est incohérente : envoyez une photo nette de la pièce"
                        + " originale.",
                "The document's machine-readable zone is inconsistent: send a sharp photo of the original"
                        + " document.");
    }

    static LocalizedMessage nameMismatch(String read, String declared) {
        return LocalizedMessage.of(
                "Le nom sur la pièce (" + read + ") ne correspond pas au client (" + declared + ").",
                "The name on the document (" + read + ") does not match the client (" + declared + ").");
    }

    static LocalizedMessage nameAmbiguous(String read, String declared) {
        return LocalizedMessage.of(
                "Nom proche mais différent (" + read + " / " + declared + ") : un agent vérifiera la pièce.",
                "Similar but different name (" + read + " / " + declared + "): an agent will check the document.");
    }

    static LocalizedMessage licenceCategory(String category) {
        return LocalizedMessage.of("Le permis ne couvre pas la catégorie " + category + " exigée pour ce véhicule.",
                "The licence does not cover category " + category + ", required for this vehicle.");
    }

    static LocalizedMessage plate(String read, String declared) {
        return LocalizedMessage.of(
                "L'immatriculation lue (" + read + ") ne correspond pas à celle du devis (" + declared + ").",
                "The registration number read (" + read + ") does not match the quote's (" + declared + ").");
    }

    static LocalizedMessage vin(String vin) {
        return LocalizedMessage.of(
                "Le numéro de châssis lu (" + vin + ") n'a pas le format attendu (17 caractères).",
                "The chassis number read (" + vin + ") does not have the expected format (17 characters).");
    }

    static LocalizedMessage fiscalPower(int read, int declared) {
        return LocalizedMessage.of(
                "La puissance fiscale de la carte grise (" + read + " CV) dépasse celle déclarée (" + declared
                        + " CV) : le devis doit être révisé.",
                "The fiscal horsepower on the registration certificate (" + read + " HP) exceeds the declared one ("
                        + declared + " HP): the quote must be revised.");
    }

    static LocalizedMessage owner(String owner, String client) {
        return LocalizedMessage.of(
                "La carte grise est au nom de " + owner + ", pas du client (" + client + ") : un agent vérifiera le"
                        + " lien.",
                "The registration certificate is in the name of " + owner + ", not the client (" + client + "): an"
                        + " agent will check the relationship.");
    }

    /** Pas de consentement au traitement automatisé des pièces : revue humaine sans lecture par le modèle. */
    public static LocalizedMessage consent() {
        return LocalizedMessage.of(
                "Le client n'a pas consenti au traitement automatisé des pièces : un agent vérifiera la pièce.",
                "The client has not consented to automated document processing: an agent will check the document.");
    }

    /** Lecture automatique indisponible après tous les essais. */
    public static LocalizedMessage automation() {
        return LocalizedMessage.of("Lecture automatique indisponible : un agent vérifiera la pièce.",
                "Automatic reading unavailable: an agent will check the document.");
    }

    private static String labels(List<String> fields, String language) {
        return fields.stream().map(name -> field(name).in(language)).collect(Collectors.joining(", "));
    }
}
