package com.skyrocket.core.billing;

import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Ce qu'une demande de paiement règle : la première échéance d'un devis prêt à émettre, ou la quittance émise d'une
 * échéance du contrat. Type et identifiant du sujet, libellé porté par la demande, montant dû et devise, échéance
 * {@code instalment}/{@code instalments}, client payeur, lien de la tâche de validation, description envoyée à Orange
 * Money, désignation dans une liste ({@code label}) et dans une phrase ({@code the}).
 */
record Payable(
        String type,
        UUID id,
        String reference,
        BigDecimal amount,
        String currency,
        int instalment,
        int instalments,
        UUID partyId,
        String link,
        String description,
        LocalizedMessage label,
        LocalizedMessage the) {

    /** Première échéance du devis : son prix comptant, ou la première échéance de son échéancier. */
    static Payable of(Quote quote) {
        SalePrice price = quote.price();
        List<SalePrice.SaleInstalment> schedule = price.schedule();
        BigDecimal amount = schedule.isEmpty() ? quote.total() : schedule.getFirst().amount();
        return new Payable(PaymentService.SUBJECT_QUOTE, quote.id(), quote.reference(), amount, price.currency(), 1,
                Math.max(1, schedule.size()), quote.partyId(), "/souscription/devis/" + quote.id(),
                "Assurance " + quote.reference(),
                LocalizedMessage.of("devis " + quote.reference(), "quote " + quote.reference()),
                LocalizedMessage.of("le devis " + quote.reference(), "quote " + quote.reference()));
    }

    /**
     * Quittance émise d'une échéance du contrat {@code invoice.subjectLabel()}, ou de la prime complémentaire d'un de
     * ses avenants, payée en une fois (1/1).
     */
    static Payable of(Invoice invoice) {
        if (invoice.endorsement() != null) {
            String endorsement = "avenant n°" + invoice.endorsement();
            return new Payable(PaymentService.SUBJECT_INVOICE, invoice.id(), invoice.number(), invoice.total(),
                    invoice.currency(), 1, 1, invoice.partyId(), PaymentSubjects.policyLink(invoice),
                    "Assurance " + invoice.subjectLabel() + ", " + endorsement,
                    LocalizedMessage.of(
                            "quittance " + invoice.number() + " (prime complémentaire de l'" + endorsement
                                    + " du contrat " + invoice.subjectLabel() + ")",
                            "receipt " + invoice.number() + " (additional premium of endorsement no. "
                                    + invoice.endorsement() + " of policy " + invoice.subjectLabel() + ")"),
                    LocalizedMessage.of("la quittance " + invoice.number(), "receipt " + invoice.number()));
        }
        String instalment = invoice.instalment() + "/" + invoice.instalments();
        return new Payable(PaymentService.SUBJECT_INVOICE, invoice.id(), invoice.number(), invoice.total(),
                invoice.currency(), invoice.instalment(), invoice.instalments(), invoice.partyId(),
                PaymentSubjects.policyLink(invoice), "Assurance " + invoice.subjectLabel() + ", échéance " + instalment,
                LocalizedMessage.of(
                        "quittance " + invoice.number() + " (échéance " + instalment + " du contrat "
                                + invoice.subjectLabel() + ")",
                        "receipt " + invoice.number() + " (instalment " + instalment + " of policy "
                                + invoice.subjectLabel() + ")"),
                LocalizedMessage.of("la quittance " + invoice.number(), "receipt " + invoice.number()));
    }

    /** La désignation en début de phrase : « Le devis … », « La quittance … ». */
    LocalizedMessage subject() {
        return LocalizedMessage.of(capitalized(the.fr()), capitalized(the.en()));
    }

    static String capitalized(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
