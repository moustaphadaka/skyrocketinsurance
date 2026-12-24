package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.party.PhoneNumbers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.quote.QuoteStatus;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Demandes de paiement (§5.4) d'un devis prêt à émettre : l'agent souscripteur (ou l'administrateur) demande la
 * première échéance (ou le total TTC sans échéancier) au téléphone du payeur ; le montant et la devise viennent du
 * prix figé du devis, jamais de la requête. Une seule demande active par devis ; un devis payé n'en reçoit plus.
 */
@Service
public class PaymentService {

    /** Proposition de paiement d'un devis : échéance {@code instalment}/{@code instalments}, payeur et compte crédité. */
    public record Proposal(
            BigDecimal amount,
            String currency,
            int instalment,
            int instalments,
            String payerPhone,
            List<String> methods,
            MerchantAccount merchant) {}

    static final String OBJECT_TYPE = "PAYMENT_REQUEST";
    static final String SUBJECT_QUOTE = "QUOTE";
    static final String ORANGE_MONEY = "ORANGE_MONEY";
    private static final String UNDERWRITER = "UNDERWRITER";
    private static final String TENANT_ADMIN = "TENANT_ADMIN";
    private static final String[] READERS = {UNDERWRITER, "BROKER", TENANT_ADMIN};
    private static final String[] REQUESTERS = {UNDERWRITER, TENANT_ADMIN};
    private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final Logger LOG = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRequestRepository requests;
    private final PaymentNotifications notifications;
    private final QuoteService quotes;
    private final PartyService parties;
    private final MobileMoneyGateway gateway;
    private final AuditTrail audit;
    private final PaymentProperties properties;
    private final SecureRandom random = new SecureRandom();
    private final Clock clock = Clock.systemUTC();

    PaymentService(PaymentRequestRepository requests, PaymentNotifications notifications, QuoteService quotes,
            PartyService parties, MobileMoneyGateway gateway, AuditTrail audit, PaymentProperties properties) {
        this.requests = requests;
        this.notifications = notifications;
        this.quotes = quotes;
        this.parties = parties;
        this.gateway = gateway;
        this.audit = audit;
        this.properties = properties;
    }

    /**
     * Ce que l'acteur peut demander pour le devis : vide s'il ne demande pas de paiement, si le devis n'est pas prêt à
     * émettre, s'il a une demande active ou confirmée, ou si le locataire n'a pas de compte marchand.
     */
    @Transactional(readOnly = true)
    public Optional<Proposal> proposal(Actor actor, UUID quoteId) {
        actor.requireAnyRole(READERS);
        Quote quote = quotes.find(actor, quoteId);
        if (!requests(actor) || quote.effectiveStatus(today()) != QuoteStatus.READY_TO_BIND) {
            return Optional.empty();
        }
        Instant now = now();
        List<PaymentRequest> history = requests.listBySubject(SUBJECT_QUOTE, quote.id());
        if (history.stream().anyMatch(request -> request.effectiveStatus(now).open()
                || request.status() == PaymentStatus.CONFIRMED)) {
            return Optional.empty();
        }
        return requests.merchant(ORANGE_MONEY).map(merchant -> {
            Due due = due(quote);
            return new Proposal(due.amount(), due.currency(), 1, due.instalments(),
                    parties.find(actor, quote.partyId()).primaryPhone(), List.of(ORANGE_MONEY), merchant);
        });
    }

    /**
     * Demande le paiement de la première échéance du devis au téléphone {@code payerPhone}. 409 si le devis n'est pas
     * prêt à émettre, déjà payé ou a une demande active, ou si le locataire n'a pas de compte marchand ; 503
     * {@code PAYMENT_UNAVAILABLE} si la passerelle échoue — la demande reste alors {@code FAILED}, avec son motif.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public PaymentRequest request(Actor actor, UUID quoteId, String method, String payerPhone) {
        actor.requireAnyRole(REQUESTERS);
        String phone = validated(method, payerPhone);
        Quote quote = quotes.find(actor, quoteId);
        if (quote.effectiveStatus(today()) != QuoteStatus.READY_TO_BIND) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le devis " + quote.reference() + " n'est pas prêt à émettre : le paiement se demande après le"
                            + " contrôle final ou la prise en charge du dossier.",
                    "Quote " + quote.reference() + " is not ready to bind: payment is requested after the final check"
                            + " or once the file is claimed."));
        }
        Instant now = now();
        Optional<PaymentRequest> active = requests.active(SUBJECT_QUOTE, quote.id());
        if (active.isPresent()) {
            if (active.get().effectiveStatus(now) != PaymentStatus.EXPIRED) {
                throw activeExists(quote, active.get());
            }
            notifications.expireLocked(active.get(), now);
        }
        if (requests.listBySubject(SUBJECT_QUOTE, quote.id()).stream()
                .anyMatch(request -> request.status() == PaymentStatus.CONFIRMED)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le devis " + quote.reference() + " est déjà payé.",
                    "Quote " + quote.reference() + " is already paid."));
        }
        MerchantAccount merchant = requests.merchant(ORANGE_MONEY).orElseThrow(() -> new BusinessException(
                ErrorCode.MERCHANT_ACCOUNT_MISSING, LocalizedMessage.of(
                        "Aucun compte marchand Orange Money n'est déclaré pour ce distributeur : l'administrateur doit"
                                + " le renseigner avant le premier encaissement.",
                        "No Orange Money merchant account is set up for this distributor: an administrator must add it"
                                + " before the first payment.")));
        Due due = due(quote);
        PaymentRequest created;
        try {
            created = requests.insert(new PaymentRequest(null, reference(), SUBJECT_QUOTE, quote.id(),
                    quote.reference(), ORANGE_MONEY, gateway.provider(), due.amount(), due.currency(), 1,
                    due.instalments(), phone, merchant, PaymentStatus.CREATED, now, actor.username(),
                    now.plus(properties.expiry()), null, null, null, null, null, null, null, null, null, null, null,
                    0), now.plus(properties.poller().after()));
        } catch (DuplicateKeyException concurrent) {
            throw activeExists(quote, null);
        }
        record("payment.requested", created, actor, requestDetails(created));
        try {
            gateway.request(new GatewayRequest(created.reference(), created.amount(), created.currency(), phone,
                    merchant, "Assurance " + quote.reference(), created.expiresAt()));
        } catch (PaymentGatewayException failure) {
            LOG.warn("Demande de paiement {} : passerelle {} en échec", created.reference(), gateway.provider(),
                    failure);
            String reason = "Passerelle de paiement indisponible : " + failure.getMessage();
            PaymentRequest failed = save(created.failed(now(), truncate(reason)), created);
            record("payment.failed", failed, actor, Map.of("reason", failed.failureReason()));
            throw new BusinessException(ErrorCode.PAYMENT_UNAVAILABLE, LocalizedMessage.of(
                    "La demande " + created.reference() + " n'a pas pu être envoyée à Orange Money : réessayez dans"
                            + " un instant.",
                    "Request " + created.reference() + " could not be sent to Orange Money: try again shortly."));
        }
        return save(created.pending(now()), created);
    }

    /** Demandes de paiement du devis, les plus récentes d'abord. */
    @Transactional(readOnly = true)
    public List<PaymentRequest> list(Actor actor, UUID quoteId) {
        actor.requireAnyRole(READERS);
        Quote quote = quotes.find(actor, quoteId);
        return requests.listBySubject(SUBJECT_QUOTE, quote.id());
    }

    @Transactional(readOnly = true)
    public PaymentRequest find(Actor actor, UUID id) {
        actor.requireAnyRole(READERS);
        return existing(id);
    }

    /** Annule une demande en attente ; l'opérateur la retire du téléphone du payeur s'il le peut. */
    @Transactional
    public PaymentRequest cancel(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(REQUESTERS);
        PaymentRequest current = existing(id);
        precondition.accept(current.version());
        Instant now = now();
        if (!current.effectiveStatus(now).open()) {
            throw notOpen(current, now);
        }
        try {
            gateway.cancel(current.reference());
        } catch (PaymentGatewayException failure) {
            // Annulation chez l'opérateur au mieux : une confirmation tardive deviendra une anomalie à traiter.
            LOG.warn("Demande de paiement {} : annulation chez {} impossible", current.reference(), gateway.provider(),
                    failure);
        }
        PaymentRequest cancelled = save(current.cancelled(now, actor.username()), current);
        record("payment.cancelled", cancelled, actor, Map.of());
        return cancelled;
    }

    /**
     * Interroge l'opérateur sur une demande ouverte et applique sa réponse (paiement confirmé, refus, échéance) ; une
     * demande déjà close est rendue telle quelle. 503 {@code PAYMENT_UNAVAILABLE} si l'opérateur ne répond pas.
     */
    @Transactional
    public PaymentRequest check(Actor actor, UUID id) {
        actor.requireAnyRole(REQUESTERS);
        PaymentRequest current = requests.findForUpdate(id).orElseThrow(() -> new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Demande de paiement introuvable.", "Payment request not found.")));
        if (!current.status().open()) {
            return current;
        }
        GatewayStatus status;
        try {
            status = gateway.status(current.reference());
        } catch (PaymentGatewayException failure) {
            LOG.warn("Demande de paiement {} : interrogation de {} impossible", current.reference(),
                    gateway.provider(), failure);
            throw new BusinessException(ErrorCode.PAYMENT_UNAVAILABLE, LocalizedMessage.of(
                    "Orange Money ne répond pas : la demande " + current.reference() + " reste en attente, réessayez.",
                    "Orange Money is not answering: request " + current.reference() + " stays pending, try again."));
        }
        notifications.applyStatus(current, status, now());
        return existing(id);
    }

    /** Actions de l'acteur sur la demande : annuler et interroger l'opérateur tant qu'elle est en attente. */
    public List<String> allowedActions(Actor actor, PaymentRequest request) {
        return requests(actor) && request.effectiveStatus(now()).open() ? List.of("cancel", "check") : List.of();
    }

    private boolean requests(Actor actor) {
        return actor.has(UNDERWRITER) || actor.has(TENANT_ADMIN);
    }

    PaymentRequest existing(UUID id) {
        return requests.find(id).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Demande de paiement introuvable.", "Payment request not found.")));
    }

    PaymentRequest save(PaymentRequest changed, PaymentRequest current) {
        try {
            return requests.update(changed, current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "La demande " + current.reference() + " a été modifiée entre-temps : relisez-la.",
                    "Request " + current.reference() + " changed in the meantime: read it again."));
        }
    }

    void record(String action, PaymentRequest request, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(action, OBJECT_TYPE, request.id(), request.reference(), actor, details));
    }

    /** Acteur technique des faits de l'opérateur ({@code payments:simulator}…). */
    static Actor systemActor(String provider) {
        String name = "payments:" + provider;
        return new Actor(name, name, java.util.Set.of());
    }

    private static Map<String, Object> requestDetails(PaymentRequest request) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("quote", request.subjectLabel());
        details.put("amount", request.amount().toPlainString());
        details.put("currency", request.currency());
        details.put("method", request.method());
        details.put("instalment", request.instalment() + "/" + request.instalments());
        return details;
    }

    private static String validated(String method, String payerPhone) {
        java.util.List<FieldViolation> violations = new java.util.ArrayList<>();
        if (method == null || method.isBlank()) {
            violations.add(new FieldViolation("/method", "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else if (!method.equals(ORANGE_MONEY)) {
            violations.add(new FieldViolation("/method", "UNSUPPORTED", LocalizedMessage.of(
                    "Moyen de paiement non proposé (ORANGE_MONEY seulement).",
                    "Payment method not offered (ORANGE_MONEY only).")));
        }
        String phone = null;
        if (payerPhone == null || payerPhone.isBlank()) {
            violations.add(new FieldViolation("/payerPhone", "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else {
            phone = PhoneNumbers.normalize(payerPhone, PhoneNumbers.DEFAULT_COUNTRY).orElse(null);
            if (phone == null) {
                violations.add(new FieldViolation("/payerPhone", "INVALID_FORMAT", LocalizedMessage.of(
                        "Numéro de téléphone invalide (exemple : +224 622 12 34 56).",
                        "Invalid phone number (example: +224 622 12 34 56).")));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                            "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations), List.of());
        }
        return phone;
    }

    private static BusinessException activeExists(Quote quote, PaymentRequest active) {
        String which = active == null ? "" : " (" + active.reference() + ")";
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Le devis " + quote.reference() + " a déjà une demande de paiement en attente" + which
                        + " : annulez-la ou attendez son échéance.",
                "Quote " + quote.reference() + " already has a pending payment request" + which
                        + ": cancel it or wait until it expires."));
    }

    private static BusinessException notOpen(PaymentRequest request, Instant now) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "La demande " + request.reference() + " n'est plus en attente (" + request.effectiveStatus(now)
                        + ").",
                "Request " + request.reference() + " is no longer pending (" + request.effectiveStatus(now) + ")."));
    }

    private record Due(BigDecimal amount, String currency, int instalments) {}

    private static Due due(Quote quote) {
        SalePrice price = quote.price();
        List<SalePrice.SaleInstalment> schedule = price.schedule();
        BigDecimal amount = schedule.isEmpty() ? quote.total() : schedule.getFirst().amount();
        return new Due(amount, price.currency(), Math.max(1, schedule.size()));
    }

    private String reference() {
        StringBuilder reference = new StringBuilder("PAI-");
        for (int i = 0; i < 10; i++) {
            reference.append(CROCKFORD[random.nextInt(CROCKFORD.length)]);
        }
        return reference.toString();
    }

    private static String truncate(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private LocalDate today() {
        return quotes.today();
    }
}
