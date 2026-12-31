package com.skyrocket.core.notification.internal;

import com.skyrocket.core.billing.PaymentConfirmed;
import com.skyrocket.core.docai.DocumentRejected;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageFormats;
import com.skyrocket.core.messaging.OutboundMessages;
import com.skyrocket.core.messaging.TemplatedMessage;
import com.skyrocket.core.party.ContactKind;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyContact;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.policy.PolicyIssued;
import com.skyrocket.core.policy.FormalNoticeIssued;
import com.skyrocket.core.policy.PolicySuspendedForNonPayment;
import com.skyrocket.core.policy.PremiumReminderDue;
import com.skyrocket.core.quote.QuoteAcceptedOnBehalf;
import com.skyrocket.core.quote.QuoteIssued;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Écrit au client à chaque étape de sa souscription. Le message est mis en file dans la transaction de l'événement
 * (juste avant sa validation), sous un point de sauvegarde : un échec de notification ne fait jamais échouer
 * l'opération métier, il est seulement journalisé. Destinataire : le numéro WhatsApp du client si c'est son canal
 * préféré et qu'il en a un, sinon son téléphone principal par SMS ; un client sans téléphone n'est pas notifié.
 */
@Component
class ClientNotifications {

    static final String PURPOSE = "CLIENT_NOTIFICATION";

    private static final Logger LOG = LoggerFactory.getLogger(ClientNotifications.class);

    private final PartyService parties;
    private final QuoteService quotes;
    private final OutboundMessages messages;
    private final TransactionTemplate savepoint;

    ClientNotifications(PartyService parties, QuoteService quotes, OutboundMessages messages,
            PlatformTransactionManager transactionManager) {
        this.parties = parties;
        this.quotes = quotes;
        this.messages = messages;
        this.savepoint = new TransactionTemplate(transactionManager);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(QuoteIssued event) {
        notify("QUOTE_ISSUED", event.partyId(), event.quoteId(), language -> Map.of(
                "reference", event.reference(),
                "total", MessageFormats.amount(event.premium(), language),
                "currency", event.currency(),
                "validUntil", MessageFormats.date(event.validUntil(), language)));
    }

    /** Devis accepté au nom du client par un administrateur (ADR-0049) : le client le sait, sans le motif. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(QuoteAcceptedOnBehalf event) {
        LocalDate day = event.acceptedAt().atZone(ZoneOffset.UTC).toLocalDate();
        notify("QUOTE_ACCEPTED_ON_BEHALF", event.partyId(), event.quoteId(), language -> Map.of(
                "reference", event.reference(),
                "admin", event.admin(),
                "date", MessageFormats.date(day, language)));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(DocumentRejected event) {
        notify("DOCUMENT_REJECTED", event.partyId(), event.quoteId(), language -> Map.of(
                "document", event.label().in(language),
                "reference", event.quoteReference(),
                "reason", sentence(event.instruction(), language)));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(PaymentConfirmed event) {
        if (!event.ofQuote()) {
            return;
        }
        Optional<UUID> party = quotes.partyOf(event.subjectId());
        if (party.isEmpty()) {
            LOG.warn("Paiement {} confirmé pour un devis introuvable {} : pas de notification", event.reference(),
                    event.subjectId());
            return;
        }
        notify("PAYMENT_CONFIRMED", party.get(), event.subjectId(), language -> Map.of(
                "amount", MessageFormats.amount(event.amount(), language),
                "currency", event.currency(),
                "reference", event.subjectLabel()));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(PolicyIssued event) {
        notify("POLICY_ISSUED", event.partyId(), event.policyId(), language -> Map.of(
                "policy", event.number(),
                "start", MessageFormats.date(event.startsOn(), language),
                "end", MessageFormats.date(event.endsOn(), language),
                "verification", event.verificationUrl()));
    }

    /** Avis d'échéance (avant la date) ou relance (après) d'une échéance impayée du contrat. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(PremiumReminderDue event) {
        String instalment = (event.instalment() == null ? 1 : event.instalment()) + "/"
                + (event.instalments() == null ? 1 : event.instalments());
        notify(event.offsetDays() < 0 ? "PREMIUM_DUE_SOON" : "PREMIUM_OVERDUE", event.partyId(), event.policyId(),
                language -> Map.of(
                        "policy", event.policyNumber(),
                        "instalment", instalment,
                        "amount", MessageFormats.amount(event.total(), language),
                        "currency", event.currency(),
                        "due", MessageFormats.date(event.dueDate(), language),
                        "invoice", event.invoiceNumber()));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(FormalNoticeIssued event) {
        String instalment = (event.instalment() == null ? 1 : event.instalment()) + "/"
                + (event.instalments() == null ? 1 : event.instalments());
        notify("FORMAL_NOTICE", event.partyId(), event.policyId(), language -> Map.of(
                "policy", event.policyNumber(),
                "instalment", instalment,
                "amount", MessageFormats.amount(event.total(), language),
                "currency", event.currency(),
                "due", MessageFormats.date(event.dueDate(), language),
                "invoice", event.invoiceNumber(),
                "suspension", MessageFormats.date(event.suspensionOn(), language)));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    void on(PolicySuspendedForNonPayment event) {
        notify("POLICY_SUSPENDED_UNPAID", event.partyId(), event.policyId(), language -> Map.of(
                "policy", event.policyNumber(),
                "invoice", event.invoiceNumber(),
                "suspended", MessageFormats.date(event.suspendedOn(), language),
                "cancellation", MessageFormats.date(event.cancellationOn(), language)));
    }

    private void notify(String template, UUID partyId, UUID subjectId,
            Function<String, Map<String, String>> params) {
        try {
            Optional<Party> found = parties.recipient(partyId);
            if (found.isEmpty()) {
                LOG.warn("Client {} introuvable : {} non envoyé", partyId, template);
                return;
            }
            Party party = found.get();
            String language = "en".equals(party.preferredLanguage()) ? "en" : "fr";
            Map<String, String> values = params.apply(language);
            List<Route> routes = routes(party);
            if (routes.isEmpty()) {
                LOG.info("Client {} sans téléphone : {} non envoyé", partyId, template);
                return;
            }
            for (Route route : routes) {
                if (send(new TemplatedMessage(template, party.preferredLanguage(), values, route.channel(),
                        route.recipient(), PURPOSE, subjectId, party.id()))) {
                    return;
                }
            }
            LOG.warn("Aucun canal disponible pour {} au client {}", template, partyId);
        } catch (RuntimeException failure) {
            LOG.warn("Notification {} au client {} non envoyée : {}", template, partyId, failure.toString());
        }
    }

    /** Met le message en file sous un point de sauvegarde ; faux si le canal n'a pas de fournisseur. */
    private boolean send(TemplatedMessage message) {
        try {
            savepoint.executeWithoutResult(status -> messages.send(message));
            return true;
        } catch (BusinessException unavailable) {
            if (unavailable.code() == ErrorCode.MESSAGING_UNAVAILABLE) {
                return false;
            }
            throw unavailable;
        }
    }

    /** Canaux à essayer dans l'ordre : le canal préféré s'il est joignable, puis l'autre. */
    static List<Route> routes(Party party) {
        String whatsapp = party.contacts().stream()
                .filter(contact -> contact.kind() == ContactKind.PHONE && contact.whatsapp())
                .sorted((a, b) -> Boolean.compare(b.primary(), a.primary()))
                .map(PartyContact::value)
                .findFirst()
                .orElse(null);
        String phone = party.primaryPhone();
        Map<MessageChannel, String> reachable = new LinkedHashMap<>();
        if (party.preferredChannel() == MessageChannel.WHATSAPP && whatsapp != null) {
            reachable.put(MessageChannel.WHATSAPP, whatsapp);
        }
        if (phone != null) {
            reachable.put(MessageChannel.SMS, phone);
        }
        if (whatsapp != null) {
            reachable.putIfAbsent(MessageChannel.WHATSAPP, whatsapp);
        }
        List<Route> routes = new ArrayList<>();
        reachable.forEach((channel, recipient) -> routes.add(new Route(channel, recipient)));
        return routes;
    }

    /** Consigne terminée par un point, pour s'insérer dans la phrase du modèle. */
    static String sentence(LocalizedMessage instruction, String language) {
        String text = instruction.in(language).strip();
        return text.isEmpty() || ".!?".indexOf(text.charAt(text.length() - 1)) >= 0 ? text : text + ".";
    }

    record Route(MessageChannel channel, String recipient) {}
}
