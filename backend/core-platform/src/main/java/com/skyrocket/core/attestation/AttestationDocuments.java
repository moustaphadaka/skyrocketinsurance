package com.skyrocket.core.attestation;

import com.skyrocket.core.document.DocumentBlock;
import com.skyrocket.core.document.DocumentBlock.Fact;
import com.skyrocket.core.document.DocumentBlock.Facts;
import com.skyrocket.core.document.DocumentBlock.Paragraph;
import com.skyrocket.core.document.DocumentBlock.QrCode;
import com.skyrocket.core.document.DocumentContent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** PDF de l'attestation (§5.5 : format, numéro, QR code de vérification), en français ou en anglais. */
final class AttestationDocuments {

    static final String KIND = "ATTESTATION";
    static final String DUPLICATE_KIND = "ATTESTATION_DUPLICATE";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private AttestationDocuments() {
    }

    static String fileName(String number, String language) {
        return number + (english(language) ? "-insurance-certificate.pdf" : "-attestation-assurance.pdf");
    }

    /** Nom du fichier d'un duplicata de l'attestation. */
    static String duplicateFileName(String number, String language) {
        return number + (english(language) ? "-insurance-certificate-duplicate.pdf"
                : "-attestation-assurance-duplicata.pdf");
    }

    /**
     * Duplicata de l'attestation (§5.6) : même numéro, même adresse de vérification et même QR code, titre et mention
     * « Duplicata délivré le … » avec son motif.
     */
    static DocumentContent duplicate(String language, Attestation attestation, String verificationUrl,
            Instant issuedAt, String reason) {
        boolean en = english(language);
        DocumentContent original = content(language, attestation, verificationUrl);
        java.util.List<DocumentBlock> blocks = new java.util.ArrayList<>();
        blocks.add(new Facts(List.of(
                new Fact(en ? "Duplicate issued on" : "Duplicata délivré le", day(issuedAt)),
                new Fact(en ? "Reason" : "Motif", reason))));
        blocks.addAll(original.blocks());
        return new DocumentContent(original.language(), original.brand(),
                original.title() + (en ? " — Duplicate" : " — Duplicata"), original.reference(), blocks);
    }

    static DocumentContent content(String language, Attestation attestation, String verificationUrl) {
        boolean en = english(language);
        String from = day(attestation.startsAt().atZone(ZoneOffset.UTC).toLocalDate());
        String to = day(attestation.endsOn());
        List<DocumentBlock> blocks = List.of(
                new Facts(List.of(
                        new Fact(en ? "Certificate number" : "Numéro d’attestation", attestation.number()),
                        new Fact(en ? "Policy" : "Contrat", attestation.policyNumber()),
                        new Fact(en ? "Insured" : "Assuré", attestation.holder()),
                        new Fact(en ? "Vehicle registration" : "Immatriculation du véhicule",
                                attestation.plate() != null ? attestation.plate() : en ? "Not provided" : "Non renseignée"),
                        new Fact(en ? "Product" : "Produit", attestation.product()),
                        new Fact(en ? "Period of cover" : "Période de garantie",
                                en ? "from " + from + " to " + to + " inclusive" : "du " + from + " au " + to + " inclus"),
                        new Fact(en ? "Insurer" : "Assureur", attestation.insurer()),
                        new Fact(en ? "Issued on" : "Délivrée le", day(attestation.issuedAt())))),
                new Paragraph(en
                        ? "This certificate proves that the insurance is in force for the period shown, unless it has"
                                + " been cancelled. Check it online: scan the QR code or open the address below."
                        : "Cette attestation justifie de l’assurance pour la période indiquée, sauf annulation. Vérifiez"
                                + " sa validité en ligne : scannez le QR code ou ouvrez l’adresse ci-dessous."),
                new QrCode(verificationUrl, verificationUrl));
        return new DocumentContent(en ? "en" : "fr", attestation.insurer(),
                en ? "Certificate of insurance" : "Attestation d’assurance", attestation.number(), blocks);
    }

    private static String day(LocalDate date) {
        return DAY.format(date);
    }

    private static String day(Instant instant) {
        return day(instant.atZone(ZoneOffset.UTC).toLocalDate());
    }

    private static boolean english(String language) {
        return "en".equals(language);
    }
}
