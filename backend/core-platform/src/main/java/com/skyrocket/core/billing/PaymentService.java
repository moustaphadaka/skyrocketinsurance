package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.AdminValidation;
import com.skyrocket.core.org.OnBehalfGrant;
import com.skyrocket.core.org.OnBehalfNotice;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.party.PhoneNumbers;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.quote.QuoteStatus;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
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

    /**
     * Proposition de paiement d'un devis : échéance {@code instalment}/{@code instalments}, téléphone du payeur et
     * moyens offerts, chacun avec le compte crédité.
     */
    public record Proposal(
            BigDecimal amount,
            String currency,
            int instalment,
            int instalments,
            String payerPhone,
            List<MethodOffer> methods) {}

    /** Moyen offert et compte crédité : Orange Money vers le compte marchand, les autres vers le compte bancaire. */
    public record MethodOffer(String method, MerchantAccount merchant) {}

    static final String OBJECT_TYPE = "PAYMENT_REQUEST";
    static final String SUBJECT_QUOTE = "QUOTE";
    static final String SUBJECT_INVOICE = "INVOICE";
    static final String ORANGE_MONEY = "ORANGE_MONEY";
    static final String CASH = "CASH";
    static final String BANK_TRANSFER = "BANK_TRANSFER";
    static final String CHEQUE = "CHEQUE";
    static final String BANK = "BANK";
    private static final List<String> METHODS = List.of(ORANGE_MONEY, CASH, BANK_TRANSFER, CHEQUE);
    private static final String CASH_PROVIDER = "cash-desk";
    private static final String BANK_PROVIDER = "bank";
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
    private final CashDesk cashDesk;
    private final Tasks tasks;
    private final ApplicationEventPublisher events;
    private final PaymentWithdrawals withdrawals;
    private final InvoiceRepository invoices;
    private final AdminValidation adminValidation;
    private final PaymentSubjects subjects;
    private final SecureRandom random = new SecureRandom();
    private final Clock clock = Clock.systemUTC();

    PaymentService(PaymentRequestRepository requests, PaymentNotifications notifications, QuoteService quotes,
            PartyService parties, MobileMoneyGateway gateway, AuditTrail audit, PaymentProperties properties,
            CashDesk cashDesk, Tasks tasks, ApplicationEventPublisher events, PaymentWithdrawals withdrawals,
            InvoiceRepository invoices, AdminValidation adminValidation, PaymentSubjects subjects) {
        this.requests = requests;
        this.notifications = notifications;
        this.quotes = quotes;
        this.parties = parties;
        this.gateway = gateway;
        this.audit = audit;
        this.properties = properties;
        this.cashDesk = cashDesk;
        this.tasks = tasks;
        this.events = events;
        this.withdrawals = withdrawals;
        this.invoices = invoices;
        this.adminValidation = adminValidation;
        this.subjects = subjects;
    }

    /** Compte crédité par un moyen : le compte marchand Orange Money, ou le compte bancaire pour les autres. */
    static String accountFor(String method) {
        return ORANGE_MONEY.equals(method) ? ORANGE_MONEY : BANK;
    }

    /**
     * Ce que l'acteur peut demander pour le devis : vide s'il ne demande pas de paiement, si le devis n'est pas prêt à
     * émettre, s'il a une demande active ou confirmée, ou si le locataire n'a ni compte marchand ni compte bancaire.
     */
    @Transactional(readOnly = true)
    public Optional<Proposal> proposal(Actor actor, UUID quoteId) {
        actor.requireAnyRole(READERS);
        Quote quote = quotes.find(actor, quoteId);
        if (!requests(actor) || quote.effectiveStatus(today()) != QuoteStatus.READY_TO_BIND) {
            return Optional.empty();
        }
        return offer(actor, Payable.of(quote));
    }

    /**
     * Ce que l'acteur peut demander pour l'échéance {@code invoiceId} : vide s'il ne demande pas de paiement, si la
     * quittance n'est pas une prime émise (payée, annulée, remboursement), si elle a une demande active ou confirmée,
     * ou si le locataire n'a ni compte marchand ni compte bancaire. 404 si la quittance n'existe pas.
     */
    @Transactional(readOnly = true)
    public Optional<Proposal> invoiceProposal(Actor actor, UUID invoiceId) {
        actor.requireAnyRole(READERS);
        Invoice invoice = invoices.find(invoiceId).orElseThrow(Invoices::notFound);
        if (!requests(actor) || invoice.kind() != InvoiceKind.PREMIUM || invoice.status() != InvoiceStatus.ISSUED) {
            return Optional.empty();
        }
        return offer(actor, Payable.of(invoice));
    }

    /** Proposition pour un sujet payable sans demande active ni confirmée, selon les comptes du locataire. */
    private Optional<Proposal> offer(Actor actor, Payable payable) {
        Instant now = now();
        List<PaymentRequest> history = requests.listBySubject(payable.type(), payable.id());
        if (history.stream().anyMatch(request -> request.effectiveStatus(now).open()
                || request.status() == PaymentStatus.CONFIRMED)) {
            return Optional.empty();
        }
        List<MethodOffer> offers = new ArrayList<>();
        requests.merchant(ORANGE_MONEY).ifPresent(merchant -> offers.add(new MethodOffer(ORANGE_MONEY, merchant)));
        requests.merchant(BANK).ifPresent(bank -> List.of(CASH, BANK_TRANSFER, CHEQUE)
                .forEach(method -> offers.add(new MethodOffer(method, bank))));
        if (offers.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Proposal(payable.amount(), payable.currency(), payable.instalment(),
                payable.instalments(), parties.find(actor, payable.partyId()).primaryPhone(), List.copyOf(offers)));
    }

    /**
     * Demande le paiement de la première échéance du devis par le moyen saisi : Orange Money au téléphone du payeur
     * (503 {@code PAYMENT_UNAVAILABLE} si la passerelle échoue — la demande reste alors {@code FAILED}, avec son motif),
     * espèces dans la caisse ouverte de l'acteur (confirmées aussitôt avec un reçu ; 409 {@code CASH_SESSION_REQUIRED}
     * sans caisse ouverte, {@code CASH_CEILING_EXCEEDED} au-delà du plafond), virement ou chèque déclarés (en attente
     * d'un second valideur). 409 si le devis n'est pas prêt à émettre, déjà payé ou a une demande active, ou si le
     * compte du moyen manque.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public PaymentRequest request(Actor actor, UUID quoteId, PaymentInput input) {
        return request(actor, input.forQuote(quoteId));
    }

    /**
     * Demande le paiement du sujet de la saisie — la première échéance du devis {@code quoteId} prêt à émettre, ou
     * l'échéance émise {@code invoiceId} du contrat, exactement l'un des deux (400 sinon) — par le moyen saisi, comme
     * {@link #request(Actor, UUID, PaymentInput)}. 409 si la quittance est déjà payée, annulée ou est un remboursement.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public PaymentRequest request(Actor actor, PaymentInput input) {
        actor.requireAnyRole(REQUESTERS);
        Validated valid = validated(input);
        Payable payable = valid.invoiceId() == null ? quoteDue(actor, valid.quoteId()) : invoiceDue(valid.invoiceId());
        requests.lockSubject(payable.id());
        Instant now = now();
        Optional<PaymentRequest> active = requests.active(payable.type(), payable.id());
        if (active.isPresent()) {
            if (active.get().effectiveStatus(now) != PaymentStatus.EXPIRED) {
                throw activeExists(payable, active.get());
            }
            notifications.expireLocked(active.get(), now);
        }
        if (requests.listBySubject(payable.type(), payable.id()).stream()
                .anyMatch(request -> request.status() == PaymentStatus.CONFIRMED)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    payable.subject().fr() + " est déjà payé" + (SUBJECT_INVOICE.equals(payable.type()) ? "e." : "."),
                    payable.subject().en() + " is already paid."));
        }
        MerchantAccount merchant = requests.merchant(accountFor(valid.method()))
                .orElseThrow(() -> merchantMissing(valid.method()));
        return switch (valid.method()) {
            case CASH -> cash(actor, payable, valid, merchant, now);
            case BANK_TRANSFER, CHEQUE -> declare(actor, payable, valid, merchant, now);
            default -> mobile(actor, payable, valid.phone(), merchant, now);
        };
    }

    /** Première échéance du devis, s'il est prêt à émettre (409 sinon). */
    private Payable quoteDue(Actor actor, UUID quoteId) {
        Quote quote = quotes.find(actor, quoteId);
        if (quote.effectiveStatus(today()) != QuoteStatus.READY_TO_BIND) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le devis " + quote.reference() + " n'est pas prêt à émettre : le paiement se demande après le"
                            + " contrôle final ou la prise en charge du dossier.",
                    "Quote " + quote.reference() + " is not ready to bind: payment is requested after the final check"
                            + " or once the file is claimed."));
        }
        return Payable.of(quote);
    }

    /**
     * Échéance émise, verrouillée contre une résiliation concurrente : 404 si elle n'existe pas, 409 si elle est payée,
     * annulée ou est un remboursement.
     */
    private Payable invoiceDue(UUID invoiceId) {
        Invoice invoice = invoices.findForUpdate(invoiceId).orElseThrow(Invoices::notFound);
        if (invoice.kind() == InvoiceKind.REFUND) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La quittance " + invoice.number() + " est un remboursement : elle ne se paie pas, elle se"
                            + " rembourse.",
                    "Receipt " + invoice.number() + " is a refund: it is not paid, it is refunded."));
        }
        if (invoice.status() != InvoiceStatus.ISSUED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, invoice.status() == InvoiceStatus.PAID
                    ? LocalizedMessage.of("La quittance " + invoice.number() + " est déjà payée.",
                            "Receipt " + invoice.number() + " is already paid.")
                    : LocalizedMessage.of("La quittance " + invoice.number() + " est annulée : elle ne se paie plus.",
                            "Receipt " + invoice.number() + " is cancelled: it is no longer paid."));
        }
        return Payable.of(invoice);
    }

    private PaymentRequest mobile(Actor actor, Payable payable, String phone, MerchantAccount merchant,
            Instant now) {
        PaymentRequest created;
        try {
            created = requests.insert(new PaymentRequest(null, reference(), payable.type(), payable.id(),
                    payable.reference(), ORANGE_MONEY, gateway.provider(), payable.amount(), payable.currency(),
                    payable.instalment(), payable.instalments(), phone, merchant, PaymentDetails.NONE,
                    PaymentStatus.CREATED, now, actor.username(), now.plus(properties.expiry()), null, null, null,
                    null, null, null, null, null, null, null, null, 0), now.plus(properties.poller().after()));
        } catch (DuplicateKeyException concurrent) {
            throw activeExists(payable, null);
        }
        record("payment.requested", created, actor, requestDetails(created));
        try {
            gateway.request(new GatewayRequest(created.reference(), created.amount(), created.currency(), phone,
                    merchant, payable.description(), created.expiresAt()));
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

    /** Espèces dans la caisse ouverte de l'acteur, verrouillée : plafond, reçu, demande confirmée aussitôt. */
    private PaymentRequest cash(Actor actor, Payable payable, Validated valid, MerchantAccount bank, Instant now) {
        CashSession session = cashDesk.lockOpen(actor).orElseThrow(() -> new BusinessException(
                ErrorCode.CASH_SESSION_REQUIRED, LocalizedMessage.of(
                        "Ouvrez votre caisse avant d'encaisser des espèces.",
                        "Open your cash desk before taking cash.")));
        if (!session.currency().equals(payable.currency())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La caisse est tenue en " + session.currency() + " et " + payable.the().fr() + " en "
                            + payable.currency() + " : encaissez-le par un autre moyen.",
                    "The cash desk holds " + session.currency() + " and " + payable.the().en() + " is in "
                            + payable.currency() + ": use another payment method."));
        }
        BigDecimal ceiling = properties.cash().ceiling();
        if (session.cashTotal().add(payable.amount()).compareTo(ceiling) > 0) {
            throw new BusinessException(ErrorCode.CASH_CEILING_EXCEEDED, LocalizedMessage.of(
                    "Le plafond de la caisse (" + CashDesk.plain(ceiling) + " " + session.currency() + ") serait dépassé"
                            + " : clôturez-la et déposez les espèces avant d'encaisser à nouveau.",
                    "The cash desk ceiling (" + CashDesk.plain(ceiling) + " " + session.currency() + ") would be"
                            + " exceeded: close it and deposit the cash before taking more."));
        }
        String receipt = cashDesk.nextReceipt(now);
        PaymentRequest created = requests.insert(new PaymentRequest(null, reference(), payable.type(), payable.id(),
                payable.reference(), CASH, CASH_PROVIDER, payable.amount(), payable.currency(), payable.instalment(),
                payable.instalments(), null, bank,
                new PaymentDetails(valid.payerName(), null, null, receipt, session.id(), actor.username(), null),
                PaymentStatus.CONFIRMED, now, actor.username(), null, null, now, receipt, null, null, null, null, null,
                null, null, null, 0), null);
        record("payment.requested", created, actor, requestDetails(created));
        record("payment.confirmed", created, actor, Map.of("transactionId", receipt, "receiptNumber", receipt,
                "cashSession", session.id().toString(), "confirmedBy", actor.username()));
        events.publishEvent(PaymentConfirmed.of(created));
        return created;
    }

    /** Virement ou chèque déclaré : en attente, sans échéance, avec une tâche pour un second valideur. */
    private PaymentRequest declare(Actor actor, Payable payable, Validated valid, MerchantAccount bank,
            Instant now) {
        PaymentRequest created;
        try {
            created = requests.insert(new PaymentRequest(null, reference(), payable.type(), payable.id(),
                    payable.reference(), valid.method(), BANK_PROVIDER, payable.amount(), payable.currency(),
                    payable.instalment(), payable.instalments(), null, bank, new PaymentDetails(valid.payerName(),
                            valid.externalReference(), valid.bankName(), null, null, null, null), PaymentStatus.PENDING,
                    now,
                    actor.username(), null, null, null, null, null, null, null, null, null, null, null, null, 0),
                    null);
        } catch (DuplicateKeyException concurrent) {
            throw activeExists(payable, null);
        }
        Map<String, Object> details = requestDetails(created);
        details.put("externalReference", valid.externalReference());
        if (valid.bankName() != null) {
            details.put("bankName", valid.bankName());
        }
        record("payment.requested", created, actor, details);
        String amount = CashDesk.plain(created.amount()) + " " + created.currency();
        LocalizedMessage what = CHEQUE.equals(valid.method())
                ? LocalizedMessage.of("chèque n° " + valid.externalReference() + " (" + valid.bankName() + ")",
                        "cheque no. " + valid.externalReference() + " (" + valid.bankName() + ")")
                : LocalizedMessage.of("virement " + valid.externalReference(),
                        "transfer " + valid.externalReference());
        tasks.open(new OpenTask(
                TaskKind.PAYMENT_VALIDATION,
                LocalizedMessage.of(
                        "Paiement à valider : " + what.fr() + ", " + payable.label().fr() + ", " + amount,
                        "Payment to validate: " + what.en() + ", " + payable.label().en() + ", " + amount),
                OBJECT_TYPE,
                created.id(),
                created.reference(),
                payable.link(),
                TENANT_ADMIN,
                null,
                Set.of(),
                Set.of(actor.username())), actor);
        return created;
    }

    /** Demandes de paiement du devis, les plus récentes d'abord. */
    @Transactional(readOnly = true)
    public List<PaymentRequest> list(Actor actor, UUID quoteId) {
        actor.requireAnyRole(READERS);
        Quote quote = quotes.find(actor, quoteId);
        return requests.listBySubject(SUBJECT_QUOTE, quote.id());
    }

    /** Demandes de paiement de l'échéance, les plus récentes d'abord ; 404 si la quittance n'existe pas. */
    @Transactional(readOnly = true)
    public List<PaymentRequest> listForInvoice(Actor actor, UUID invoiceId) {
        actor.requireAnyRole(READERS);
        Invoice invoice = invoices.find(invoiceId).orElseThrow(Invoices::notFound);
        return requests.listBySubject(SUBJECT_INVOICE, invoice.id());
    }

    /**
     * Demande confirmée de la première échéance du devis, dans le locataire courant : la preuve de paiement exigée pour
     * émettre le contrat (§5.4). Vide tant que rien n'est confirmé (demande en attente, échouée, rejetée ou expirée).
     */
    @Transactional(readOnly = true)
    public Optional<PaymentRequest> confirmedPayment(UUID quoteId) {
        TenantContext.require();
        return requests.listBySubject(SUBJECT_QUOTE, quoteId).stream()
                .filter(request -> request.status() == PaymentStatus.CONFIRMED && request.instalment() == 1)
                .findFirst();
    }

    /**
     * Paiements confirmés du devis, les plus récents d'abord, dans le locataire courant, sans rôle : pour l'espace
     * client, une fois établi que le contrat issu de ce devis est celui du client connecté.
     */
    @Transactional(readOnly = true)
    public List<PaymentRequest> confirmedForCustomer(UUID quoteId) {
        TenantContext.require();
        return requests.listBySubject(SUBJECT_QUOTE, quoteId).stream()
                .filter(request -> request.status() == PaymentStatus.CONFIRMED)
                .toList();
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
        return withdrawals.withdraw(current, actor, now);
    }

    /** Confirmation ordinaire, sans recours. */
    @Transactional
    public PaymentRequest confirm(Actor actor, UUID id, String statementReference, LongConsumer precondition) {
        return confirm(actor, id, statementReference, null, precondition);
    }

    /**
     * Confirme la réception d'un virement ou d'un chèque déclaré (référence du relevé bancaire facultative) :
     * administrateur qui n'est pas le déclarant, ou le déclarant au nom d'un autre administrateur avec son motif et son
     * code (ADR-0049) ; termine la tâche de validation.
     */
    @Transactional
    public PaymentRequest confirm(Actor actor, UUID id, String statementReference, OnBehalfRequest onBehalf,
            LongConsumer precondition) {
        actor.requireAnyRole(TENANT_ADMIN);
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        PaymentRequest current = validating(actor, id, precondition, grant);
        String statement = CashDesk.text(statementReference);
        List<FieldViolation> violations = new ArrayList<>();
        if (statement != null && statement.length() > 100) {
            violations.add(new FieldViolation("/statementReference", "TOO_LONG",
                    LocalizedMessage.of("Au plus 100 caractères.", "At most 100 characters.")));
        }
        CashDesk.rejectIfAny(violations);
        if (requests.listBySubject(current.subjectType(), current.subjectId()).stream()
                .anyMatch(other -> !other.id().equals(id) && other.status() == PaymentStatus.CONFIRMED)) {
            LocalizedMessage subject = PaymentSubjects.subject(current);
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    subject.fr() + " est déjà réglé" + (SUBJECT_INVOICE.equals(current.subjectType()) ? "e" : "")
                            + " par une autre demande : rejetez celle-ci et restituez les fonds.",
                    subject.en() + " is already paid by another request: reject this one and return the funds."));
        }
        String transaction = statement == null ? current.details().externalReference() : statement;
        PaymentRequest changed = current.confirmedBy(now(), transaction, actor.username());
        PaymentRequest confirmed = save(grant == null ? changed : changed.onBehalf(grant.reason()), current);
        tasks.closeFor(OBJECT_TYPE, id, Set.of(TaskKind.PAYMENT_VALIDATION), outcome("CONFIRMED", grant), actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("transactionId", transaction);
        details.put("confirmedBy", actor.username());
        recordOnBehalf("payment.confirmed", confirmed, actor, details, grant,
                LocalizedMessage.of("Paiement confirmé", "Payment confirmed"));
        events.publishEvent(PaymentConfirmed.of(confirmed));
        return confirmed;
    }

    /** Rejet ordinaire, sans recours. */
    @Transactional
    public PaymentRequest reject(Actor actor, UUID id, String reason, LongConsumer precondition) {
        return reject(actor, id, reason, null, precondition);
    }

    /**
     * Rejette un virement ou un chèque déclaré (impayé, chèque sans provision…) avec son motif : administrateur qui
     * n'est pas le déclarant, ou le déclarant au nom d'un autre administrateur (ADR-0049) ; le devis peut être payé
     * autrement.
     */
    @Transactional
    public PaymentRequest reject(Actor actor, UUID id, String reason, OnBehalfRequest onBehalf,
            LongConsumer precondition) {
        actor.requireAnyRole(TENANT_ADMIN);
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        PaymentRequest current = validating(actor, id, precondition, grant);
        String motive = CashDesk.text(reason);
        List<FieldViolation> violations = new ArrayList<>();
        if (motive == null) {
            violations.add(new FieldViolation("/reason", "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else if (motive.length() > 500) {
            violations.add(new FieldViolation("/reason", "TOO_LONG",
                    LocalizedMessage.of("Au plus 500 caractères.", "At most 500 characters.")));
        }
        CashDesk.rejectIfAny(violations);
        PaymentRequest failed = current.failed(now(), motive);
        PaymentRequest rejected = save(grant == null ? failed : failed.onBehalf(grant.reason()), current);
        tasks.closeFor(OBJECT_TYPE, id, Set.of(TaskKind.PAYMENT_VALIDATION), outcome("REJECTED", grant), actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", motive);
        details.put("rejectedBy", actor.username());
        recordOnBehalf("payment.failed", rejected, actor, details, grant,
                LocalizedMessage.of("Paiement rejeté", "Payment rejected"));
        return rejected;
    }

    private static String outcome(String outcome, OnBehalfGrant grant) {
        return grant == null ? outcome : outcome + "_ON_BEHALF";
    }

    /** Journal de la validation ; avec un recours, ses traces (quatre yeux levés) et l'avis aux administrateurs. */
    private void recordOnBehalf(String action, PaymentRequest request, Actor actor, Map<String, Object> details,
            OnBehalfGrant grant, LocalizedMessage what) {
        if (grant != null) {
            details.putAll(grant.details(TENANT_ADMIN, true));
        }
        record(action, request, actor, details);
        if (grant != null) {
            adminValidation.notice(actor, grant, new OnBehalfNotice(TENANT_ADMIN, what, OBJECT_TYPE, request.id(),
                    request.reference(), subjects.link(request)));
        }
    }

    /**
     * Demande déclarée en attente, verrouillée, que l'acteur peut valider : administrateur qui n'est pas le
     * déclarant, ou le déclarant avec un recours ({@code grant}), refusé s'il n'est pas nécessaire (ADR-0049).
     */
    private PaymentRequest validating(Actor actor, UUID id, LongConsumer precondition, OnBehalfGrant grant) {
        PaymentRequest current = requests.findForUpdate(id).orElseThrow(() -> new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Demande de paiement introuvable.", "Payment request not found.")));
        if (!current.declared()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La demande " + current.reference() + " ne se valide pas à la main : seuls le virement et le chèque"
                            + " se confirment ou se rejettent.",
                    "Request " + current.reference() + " is not validated by hand: only transfers and cheques are"
                            + " confirmed or rejected."));
        }
        precondition.accept(current.version());
        Instant now = now();
        if (!current.effectiveStatus(now).open()) {
            throw notOpen(current, now);
        }
        boolean own = current.createdBy().equals(actor.username());
        if (grant == null && own) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Vous avez déclaré la demande " + current.reference() + " : un autre administrateur la valide.",
                    "You declared request " + current.reference() + ": another administrator validates it."));
        }
        if (grant != null) {
            AdminValidation.requireNeeded(!own);
        }
        return current;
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
        if (!current.mobile() || !current.status().open()) {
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

    /**
     * Actions de l'acteur sur une demande en attente : l'annuler, interroger l'opérateur (Orange Money), confirmer ou
     * rejeter un virement ou un chèque (administrateur qui n'est pas le déclarant ; le déclarant administrateur, au
     * nom d'un autre : {@code confirmOnBehalf} et {@code rejectOnBehalf}, ADR-0049).
     */
    public List<String> allowedActions(Actor actor, PaymentRequest request) {
        if (!requests(actor) || !request.effectiveStatus(now()).open()) {
            return List.of();
        }
        List<String> actions = new ArrayList<>(List.of("cancel"));
        if (request.mobile()) {
            actions.add("check");
        }
        if (request.declared() && actor.has(TENANT_ADMIN)) {
            String suffix = request.createdBy().equals(actor.username()) ? "OnBehalf" : "";
            actions.add("confirm" + suffix);
            actions.add("reject" + suffix);
        }
        return List.copyOf(actions);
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
        return new Actor(name, name, Set.of());
    }

    private static Map<String, Object> requestDetails(PaymentRequest request) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put(SUBJECT_INVOICE.equals(request.subjectType()) ? "invoice" : "quote", request.subjectLabel());
        details.put("amount", request.amount().toPlainString());
        details.put("currency", request.currency());
        details.put("method", request.method());
        details.put("instalment", request.instalment() + "/" + request.instalments());
        return details;
    }

    private record Validated(String method, String phone, String externalReference, String bankName,
            String payerName, UUID quoteId, UUID invoiceId) {}

    private static Validated validated(PaymentInput input) {
        List<FieldViolation> violations = new ArrayList<>();
        if (input.quoteId() != null && input.invoiceId() != null) {
            violations.add(new FieldViolation("/invoiceId", "NOT_ALLOWED", LocalizedMessage.of(
                    "Indiquez le devis ou la quittance à payer, pas les deux.",
                    "Give the quote or the receipt to pay, not both.")));
        } else if (input.quoteId() == null && input.invoiceId() == null) {
            violations.add(new FieldViolation("/quoteId", "REQUIRED", LocalizedMessage.of(
                    "Indiquez le devis ou la quittance à payer.", "Give the quote or the receipt to pay.")));
        }
        String method = CashDesk.text(input.method());
        if (method == null) {
            violations.add(new FieldViolation("/method", "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else if (!METHODS.contains(method)) {
            violations.add(new FieldViolation("/method", "UNSUPPORTED", LocalizedMessage.of(
                    "Moyen de paiement non proposé (ORANGE_MONEY, CASH, BANK_TRANSFER ou CHEQUE).",
                    "Payment method not offered (ORANGE_MONEY, CASH, BANK_TRANSFER or CHEQUE).")));
        }
        String phone = null;
        if (ORANGE_MONEY.equals(method)) {
            String payerPhone = input.payerPhone();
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
        }
        boolean declared = BANK_TRANSFER.equals(method) || CHEQUE.equals(method);
        String reference = declared ? CashDesk.text(input.externalReference()) : null;
        String bank = CHEQUE.equals(method) ? CashDesk.text(input.bankName()) : null;
        String payer = method != null && !ORANGE_MONEY.equals(method) ? CashDesk.text(input.payerName()) : null;
        if (declared) {
            required("/externalReference", reference, 100, violations);
        }
        if (CHEQUE.equals(method)) {
            required("/bankName", bank, 100, violations);
        }
        if (payer != null && payer.length() > 200) {
            violations.add(new FieldViolation("/payerName", "TOO_LONG",
                    LocalizedMessage.of("Au plus 200 caractères.", "At most 200 characters.")));
        }
        CashDesk.rejectIfAny(violations);
        return new Validated(method, phone, reference, bank, payer, input.quoteId(), input.invoiceId());
    }

    private static void required(String pointer, String value, int max, List<FieldViolation> violations) {
        if (value == null) {
            violations.add(new FieldViolation(pointer, "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else if (value.length() > max) {
            violations.add(new FieldViolation(pointer, "TOO_LONG",
                    LocalizedMessage.of("Au plus " + max + " caractères.", "At most " + max + " characters.")));
        }
    }

    private static BusinessException merchantMissing(String method) {
        return ORANGE_MONEY.equals(method)
                ? new BusinessException(ErrorCode.MERCHANT_ACCOUNT_MISSING, LocalizedMessage.of(
                        "Aucun compte marchand Orange Money n'est déclaré pour ce distributeur : l'administrateur doit"
                                + " le renseigner avant le premier encaissement.",
                        "No Orange Money merchant account is set up for this distributor: an administrator must add it"
                                + " before the first payment."))
                : new BusinessException(ErrorCode.MERCHANT_ACCOUNT_MISSING, LocalizedMessage.of(
                        "Aucun compte bancaire n'est déclaré pour ce distributeur : l'administrateur doit le renseigner"
                                + " avant d'encaisser des espèces, un virement ou un chèque.",
                        "No bank account is set up for this distributor: an administrator must add it before taking"
                                + " cash, a transfer or a cheque."));
    }

    private static BusinessException activeExists(Payable payable, PaymentRequest active) {
        String which = active == null ? "" : " (" + active.reference() + ")";
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                payable.subject().fr() + " a déjà une demande de paiement en attente" + which
                        + " : annulez-la ou attendez son échéance.",
                payable.subject().en() + " already has a pending payment request" + which
                        + ": cancel it or wait until it expires."));
    }

    private static BusinessException notOpen(PaymentRequest request, Instant now) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "La demande " + request.reference() + " n'est plus en attente (" + request.effectiveStatus(now)
                        + ").",
                "Request " + request.reference() + " is no longer pending (" + request.effectiveStatus(now) + ")."));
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
