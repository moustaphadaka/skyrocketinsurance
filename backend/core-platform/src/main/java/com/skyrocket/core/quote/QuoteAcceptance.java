package com.skyrocket.core.quote;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.evidence.EvidenceDocument;
import com.skyrocket.core.evidence.EvidenceFiles;
import com.skyrocket.core.evidence.EvidenceRecord;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageFormats;
import com.skyrocket.core.messaging.OutboundMessages;
import com.skyrocket.core.messaging.TemplatedMessage;
import com.skyrocket.core.org.OnBehalfGrant;
import com.skyrocket.core.party.ContactKind;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyContact;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.TooManyRequestsException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Acceptation d'un devis émis par code à usage unique (§5.1 étape 8, §5.5) : canaux du client, limites d'envoi, envoi
 * du code, vérification du code saisi et étapes du dossier de preuve ({@code DOCUMENTS_PRESENTED}, {@code CODE_SENT},
 * {@code CONSENT_GIVEN}). Le code n'apparaît que dans le message envoyé au client.
 */
@Component
class QuoteAcceptance {

    static final String PURPOSE = "QUOTE_ACCEPTANCE";
    static final String TEMPLATE = "QUOTE_ACCEPTANCE_CODE";
    private static final Duration HOUR = Duration.ofHours(1);

    private final AcceptanceCodes codes;
    private final AcceptanceProperties properties;
    private final OutboundMessages messages;
    private final EvidenceFiles evidence;
    private final ProductOffers offers;
    private final ObjectMapper json;
    private final Clock clock = Clock.systemUTC();

    QuoteAcceptance(AcceptanceCodes codes, AcceptanceProperties properties, OutboundMessages messages,
            EvidenceFiles evidence, ProductOffers offers, ObjectMapper json) {
        this.codes = codes;
        this.properties = properties;
        this.messages = messages;
        this.evidence = evidence;
        this.offers = offers;
        this.json = json;
    }

    void requireAvailable() {
        codes.requireAvailable();
    }

    /** Canaux joignables : SMS au téléphone principal, WhatsApp au premier téléphone WhatsApp. */
    static List<MessageChannel> channels(Party party) {
        List<MessageChannel> channels = new ArrayList<>();
        for (MessageChannel channel : MessageChannel.values()) {
            if (recipientOf(party, channel) != null) {
                channels.add(channel);
            }
        }
        return channels;
    }

    private static String recipientOf(Party party, MessageChannel channel) {
        return switch (channel) {
            case SMS -> party.primaryPhone();
            case WHATSAPP -> party.contacts().stream()
                    .filter(contact -> contact.kind() == ContactKind.PHONE && contact.whatsapp())
                    .map(PartyContact::value)
                    .findFirst()
                    .orElse(null);
        };
    }

    /** Numéro du canal ; 409 {@code CONTACT_CHANNEL_UNAVAILABLE} si le client n'en a pas. */
    String recipient(Party party, MessageChannel channel) {
        String recipient = recipientOf(party, channel);
        if (recipient == null) {
            LocalizedMessage label = channel == MessageChannel.SMS
                    ? LocalizedMessage.of("téléphone", "phone")
                    : LocalizedMessage.of("téléphone WhatsApp", "WhatsApp phone");
            throw new BusinessException(ErrorCode.CONTACT_CHANNEL_UNAVAILABLE, LocalizedMessage.of(
                    party.displayName() + " n'a pas de " + label.in("fr") + " : ajoutez-le à sa fiche ou choisissez un"
                            + " autre canal.",
                    party.displayName() + " has no " + label.in("en") + ": add one to their record or choose another"
                            + " channel."));
        }
        return recipient;
    }

    /**
     * 429 {@code TOO_MANY_REQUESTS} si le dernier code date de moins de {@code resend-after}, ou si
     * {@code max-codes-per-hour} codes sont partis dans l'heure.
     */
    void checkRate(Quote quote) {
        Instant now = clock.instant();
        Optional<AcceptanceCodes.StoredCode> latest = codes.latest(quote.id());
        if (latest.isPresent()) {
            Instant next = latest.get().sentAt().plus(properties.resendAfter());
            if (next.isAfter(now)) {
                long seconds = seconds(now, next);
                throw new TooManyRequestsException(LocalizedMessage.of(
                        "Un code vient d'être envoyé pour le devis " + quote.reference() + " : attendez " + seconds
                                + " s avant d'en demander un autre.",
                        "A code was just sent for quote " + quote.reference() + ": wait " + seconds
                                + " s before requesting another."), seconds);
            }
        }
        AcceptanceCodes.Window window = codes.sentSince(quote.id(), now.minus(HOUR));
        if (window.count() >= properties.maxCodesPerHour()) {
            long seconds = seconds(now, window.oldest().plus(HOUR));
            throw new TooManyRequestsException(LocalizedMessage.of(
                    properties.maxCodesPerHour() + " codes ont été envoyés dans l'heure pour le devis "
                            + quote.reference() + " : réessayez dans " + Math.ceilDiv(seconds, 60) + " min.",
                    properties.maxCodesPerHour() + " codes were sent within the hour for quote " + quote.reference()
                            + ": try again in " + Math.ceilDiv(seconds, 60) + " min."), seconds);
        }
    }

    private static long seconds(Instant from, Instant to) {
        return Math.max(1, Math.ceilDiv(Duration.between(from, to).toMillis(), 1000));
    }

    /**
     * Remplace le code en attente, tire et conserve (condensé) un nouveau code, verse au dossier les documents
     * présentés (première demande seulement) et l'envoi du code, puis envoie le message au client.
     */
    void send(Actor actor, Quote quote, Party party, MessageChannel channel, String recipient, ClientContext context) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean first = codes.latest(quote.id()).isEmpty();
        if (first) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("partyName", party.displayName());
            evidence.record(record(quote, "DOCUMENTS_PRESENTED", actor, context, documents(quote), details));
        }
        codes.replacePending(quote.id());
        String code = codes.draw();
        Instant expiresAt = now.plus(properties.codeValidity());
        codes.insert(TenantContext.require(), quote.id(), channel, recipient, codes.hash(quote.id(), code), now,
                actor.username(), expiresAt);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", channel.name());
        details.put("recipient", recipient);
        details.put("expiresAt", expiresAt.toString());
        evidence.record(record(quote, "CODE_SENT", actor, context, List.of(), details));
        messages.send(new TemplatedMessage(TEMPLATE, party.preferredLanguage(),
                params(quote, party.preferredLanguage(), code), channel, recipient, PURPOSE, quote.id(), party.id()));
    }

    /** Code en attente et encore valable du devis, avec les essais restants. */
    Optional<QuoteService.PendingAcceptance> pending(Quote quote) {
        Instant now = clock.instant();
        return codes.pending(quote.id())
                .filter(code -> code.expiresAt().isAfter(now))
                .map(code -> new QuoteService.PendingAcceptance(code.channel(), code.recipient(), code.sentAt(),
                        code.expiresAt(), code.sentAt().plus(properties.resendAfter()),
                        Math.max(0, properties.maxAttempts() - code.attempts())));
    }

    /**
     * Vérifie le code saisi contre le code en attente : 409 {@code ACCEPTANCE_CODE_EXPIRED} sans code valable ; un code
     * faux compte un essai ({@link Verdict#attemptsLeft()}) ; le bon code est consommé.
     */
    Verdict verify(Quote quote, String code) {
        Instant now = clock.instant();
        AcceptanceCodes.StoredCode pending = codes.pending(quote.id()).orElseThrow(() -> noCode(quote));
        if (!pending.expiresAt().isAfter(now)) {
            throw new BusinessException(ErrorCode.ACCEPTANCE_CODE_EXPIRED, LocalizedMessage.of(
                    "Le code envoyé pour le devis " + quote.reference() + " a expiré : demandez un nouveau code.",
                    "The code sent for quote " + quote.reference() + " has expired: request a new code."));
        }
        if (!codes.matches(pending, code)) {
            int attempts = codes.countFailure(pending.id(), properties.maxAttempts()).orElseThrow(() -> noCode(quote));
            return new Verdict(pending, Math.max(0, properties.maxAttempts() - attempts), false);
        }
        if (!codes.use(pending.id())) {
            throw noCode(quote);
        }
        return new Verdict(pending, properties.maxAttempts() - pending.attempts(), true);
    }

    private static BusinessException noCode(Quote quote) {
        return new BusinessException(ErrorCode.ACCEPTANCE_CODE_EXPIRED, LocalizedMessage.of(
                "Aucun code valable pour le devis " + quote.reference() + " : demandez un nouveau code.",
                "No valid code for quote " + quote.reference() + ": request a new code."));
    }

    /** Verse au dossier le consentement donné par le bon code. */
    void consent(Actor actor, Quote accepted, Party party, AcceptanceCodes.StoredCode code, ClientContext context) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", code.channel().name());
        details.put("recipient", code.recipient());
        details.put("partyName", party.displayName());
        details.put("codeSentAt", code.sentAt().toString());
        evidence.record(record(accepted, "CONSENT_GIVEN", actor, context, List.of(), details));
    }

    /**
     * Remplace le code d'acceptation en attente du devis, s'il y en a un : l'administrateur accepte au nom du client.
     */
    void replacePending(UUID quoteId) {
        codes.replacePending(quoteId);
    }

    /**
     * Verse au dossier le consentement consigné par un administrateur au nom du client (ADR-0049) : aucun code saisi
     * par le client, l'administrateur et son motif ; les documents du devis s'y ajoutent si aucun code n'a été demandé
     * avant (le dossier n'existe pas encore).
     */
    void consentOnBehalf(Actor actor, Quote accepted, Party party, OnBehalfGrant grant, ClientContext context) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("method", "ADMIN_ON_BEHALF");
        details.put("admin", grant.admin());
        details.put("onBehalfReason", grant.reason());
        details.put("partyName", party.displayName());
        List<EvidenceDocument> documents = evidence.exists(QuoteService.OBJECT_TYPE, accepted.id())
                ? List.of()
                : documents(accepted);
        evidence.record(record(accepted, "CONSENT_GIVEN", actor, context, documents, details));
    }

    private static EvidenceRecord record(Quote quote, String step, Actor actor, ClientContext context,
            List<EvidenceDocument> documents, Map<String, Object> details) {
        return new EvidenceRecord(QuoteService.OBJECT_TYPE, quote.id(), quote.reference(), step, actor,
                context == null ? null : context.ip(), context == null ? null : context.userAgent(), documents,
                details);
    }

    /** Devis, déclaration du risque (s'il y en a une) et conditions de la version vendue, avec leur empreinte. */
    private List<EvidenceDocument> documents(Quote quote) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("number", quote.number());
        content.put("revision", quote.revision());
        content.put("productCode", quote.productCode());
        content.put("versionNumber", quote.versionNumber());
        content.put("plan", quote.plan());
        content.put("options", quote.options());
        content.put("effectiveDate", quote.effectiveDate().toString());
        content.put("validUntil", quote.validUntil().toString());
        content.put("price", quote.price());
        List<EvidenceDocument> documents = new ArrayList<>();
        documents.add(EvidenceDocument.of("QUOTE", "Devis " + quote.reference(), json.valueToTree(content)));
        if (quote.declaration() != null) {
            documents.add(EvidenceDocument.of("DECLARATION", "Déclaration du risque",
                    json.valueToTree(quote.declaration())));
        }
        documents.add(new EvidenceDocument("PRODUCT_TERMS",
                "Conditions générales " + quote.productCode() + " " + quote.versionNumber(),
                offers.offer(quote.productCode(), quote.versionNumber()).fingerprint()));
        return documents;
    }

    /** Paramètres du modèle du code, montant écrit dans la langue du client ; le texte dit ce que le code engage. */
    private Map<String, String> params(Quote quote, String language, String code) {
        return Map.of("code", code, "reference", quote.reference(), "total", amount(quote.total(), language),
                "currency", quote.price().currency(), "minutes", Long.toString(properties.codeValidity().toMinutes()));
    }

    /** « 165 000 » en français, « 165,000 » en anglais ; espaces simples, lisibles par tout téléphone. */
    static String amount(BigDecimal value, String language) {
        return MessageFormats.amount(value, language);
    }

    /** Issue d'une saisie : le code en attente, les essais restants, et si c'était le bon code. */
    record Verdict(AcceptanceCodes.StoredCode code, int attemptsLeft, boolean accepted) {}
}
