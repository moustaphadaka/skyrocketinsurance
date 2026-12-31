package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.org.AdminValidation;
import com.skyrocket.core.org.OnBehalfGrant;
import com.skyrocket.core.org.OnBehalfNotice;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Caisse agence (§5.4) : le caissier (souscripteur ou administrateur) ouvre une session avec un fonds de caisse,
 * encaisse des espèces (reçus numérotés, plafond par session, voir {@link PaymentService}), puis clôture avec le montant
 * compté : l'écart est calculé ici, justifié s'il n'est pas nul, et la clôture ouvre une tâche {@code CASH_CLOSING} pour
 * un administrateur qui n'est pas le caissier, seul à pouvoir l'approuver. Le caissier ne voit que ses sessions,
 * l'administrateur toutes.
 */
@Service
public class CashDesk {

    static final String OBJECT_TYPE = "CASH_SESSION";
    private static final String UNDERWRITER = "UNDERWRITER";
    private static final String TENANT_ADMIN = "TENANT_ADMIN";
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999999.99");

    private final CashSessionRepository sessions;
    private final AuditTrail audit;
    private final Tasks tasks;
    private final PaymentProperties properties;
    private final AdminValidation adminValidation;
    private final Clock clock = Clock.systemUTC();

    CashDesk(CashSessionRepository sessions, AuditTrail audit, Tasks tasks, PaymentProperties properties,
            AdminValidation adminValidation) {
        this.sessions = sessions;
        this.audit = audit;
        this.tasks = tasks;
        this.properties = properties;
        this.adminValidation = adminValidation;
    }

    /** Ouvre la caisse de l'acteur ; 409 s'il en a déjà une ouverte. */
    @Transactional
    public CashSession open(Actor actor, BigDecimal openingFloat) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        List<FieldViolation> violations = new ArrayList<>();
        amount("/openingFloat", openingFloat, violations);
        rejectIfAny(violations);
        if (sessions.open(actor.username(), false).isPresent()) {
            throw alreadyOpen();
        }
        CashSession opened;
        try {
            opened = sessions.insert(actor.username(), properties.cash().currency(), openingFloat, clock.instant());
        } catch (DuplicateKeyException concurrent) {
            throw alreadyOpen();
        }
        record("cash.opened", opened, actor, Map.of("openingFloat", openingFloat, "currency", opened.currency()));
        return opened;
    }

    /** Caisse ouverte de l'acteur. */
    @Transactional(readOnly = true)
    public Optional<CashSession> current(Actor actor) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        return sessions.open(actor.username(), false);
    }

    /** Caisse ouverte de l'acteur, verrouillée jusqu'à la fin de la transaction (encaissement en espèces). */
    Optional<CashSession> lockOpen(Actor actor) {
        return sessions.open(actor.username(), true);
    }

    /** Reçus d'une session visible de l'acteur (voir {@link #find}). */
    @Transactional(readOnly = true)
    public List<CashReceipt> receipts(Actor actor, CashSession session) {
        return sessions.receipts(find(actor, session.id()).id());
    }

    /** Prochain numéro de reçu de l'année de {@code at}. */
    String nextReceipt(Instant at) {
        return sessions.nextReceipt(at.atZone(java.time.ZoneOffset.UTC).getYear());
    }

    /** Session visible de l'acteur : la sienne, ou toute session pour un administrateur ; 404 sinon. */
    @Transactional(readOnly = true)
    public CashSession find(Actor actor, UUID id) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        return sessions.find(id).filter(session -> visible(actor, session)).orElseThrow(CashDesk::notFound);
    }

    /**
     * Sessions visibles, les plus récentes d'abord, après la session {@code after} (au plus {@code limit}) : celles de
     * l'acteur s'il n'est pas administrateur ou si {@code mine}.
     */
    @Transactional(readOnly = true)
    public List<CashSession> list(Actor actor, CashSessionStatus status, boolean mine, UUID after, int limit) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        String cashier = mine || !actor.has(TENANT_ADMIN) ? actor.username() : null;
        return sessions.list(cashier, status, after, limit);
    }

    /**
     * Clôture la caisse par son caissier : écart = compté − (fonds + espèces encaissées), justification obligatoire si
     * l'écart n'est pas nul ; ouvre la tâche d'approbation.
     */
    @Transactional
    public CashSession close(Actor actor, UUID id, BigDecimal counted, String justification, String depositReference,
            LongConsumer precondition) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        CashSession current = sessions.lock(id).filter(session -> visible(actor, session)).orElseThrow(CashDesk::notFound);
        if (!current.cashier().equals(actor.username())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Seul le caissier " + current.cashier() + " clôture sa caisse.",
                    "Only cashier " + current.cashier() + " closes their cash desk."));
        }
        if (current.status() != CashSessionStatus.OPEN) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La " + current.label() + " est déjà close.", "The cash desk is already closed."));
        }
        precondition.accept(current.version());
        String reason = text(justification);
        String deposit = text(depositReference);
        List<FieldViolation> violations = new ArrayList<>();
        amount("/countedAmount", counted, violations);
        length("/justification", reason, 1000, violations);
        length("/depositReference", deposit, 100, violations);
        BigDecimal expected = current.expectedNow();
        BigDecimal discrepancy = counted == null ? null : counted.subtract(expected);
        if (discrepancy != null && discrepancy.signum() != 0 && reason == null) {
            violations.add(new FieldViolation("/justification", "REQUIRED", LocalizedMessage.of(
                    "Justifiez l'écart de " + plain(discrepancy) + " " + current.currency()
                            + " (attendu " + plain(expected) + ").",
                    "Justify the discrepancy of " + plain(discrepancy) + " " + current.currency()
                            + " (expected " + plain(expected) + ").")));
        }
        rejectIfAny(violations);
        if (!sessions.close(current, clock.instant(), expected, counted, discrepancy, reason, deposit)) {
            throw changed(current);
        }
        CashSession closed = sessions.find(id).orElseThrow();
        tasks.open(new OpenTask(
                TaskKind.CASH_CLOSING,
                LocalizedMessage.of(
                        "Clôture de caisse : " + closed.cashier() + ", écart " + plain(discrepancy) + " "
                                + closed.currency(),
                        "Cash desk closing: " + closed.cashier() + ", discrepancy " + plain(discrepancy) + " "
                                + closed.currency()),
                OBJECT_TYPE,
                closed.id(),
                closed.label(),
                link(closed),
                TENANT_ADMIN,
                null,
                Set.of(),
                Set.of(closed.cashier())), actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("expectedAmount", expected);
        details.put("countedAmount", counted);
        details.put("discrepancy", discrepancy);
        details.put("receipts", closed.receiptCount());
        if (deposit != null) {
            details.put("depositReference", deposit);
        }
        record("cash.closed", closed, actor, details);
        return closed;
    }

    /** Approbation ordinaire, sans recours. */
    @Transactional
    public CashSession approve(Actor actor, UUID id, String comment, LongConsumer precondition) {
        return approve(actor, id, comment, null, precondition);
    }

    /**
     * Approuve une caisse close : administrateur qui n'est pas le caissier, ou le caissier administrateur au nom d'un
     * autre administrateur avec son motif et son code (ADR-0049) ; termine la tâche.
     */
    @Transactional
    public CashSession approve(Actor actor, UUID id, String comment, OnBehalfRequest onBehalf,
            LongConsumer precondition) {
        actor.requireAnyRole(TENANT_ADMIN);
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        CashSession current = sessions.lock(id).orElseThrow(CashDesk::notFound);
        if (current.status() != CashSessionStatus.CLOSED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    current.status() == CashSessionStatus.OPEN
                            ? "La " + current.label() + " n'est pas close."
                            : "La " + current.label() + " est déjà approuvée.",
                    current.status() == CashSessionStatus.OPEN
                            ? "The cash desk is not closed." : "The cash desk is already approved."));
        }
        boolean own = current.cashier().equals(actor.username());
        if (grant == null && own) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Un autre administrateur approuve votre propre caisse.",
                    "Another administrator approves your own cash desk."));
        }
        precondition.accept(current.version());
        if (grant != null) {
            AdminValidation.requireNeeded(!own);
        }
        String note = text(comment);
        List<FieldViolation> violations = new ArrayList<>();
        length("/comment", note, 1000, violations);
        rejectIfAny(violations);
        if (!sessions.approve(current, clock.instant(), actor.username(), note,
                grant == null ? null : grant.reason())) {
            throw changed(current);
        }
        CashSession approved = sessions.find(id).orElseThrow();
        tasks.closeFor(OBJECT_TYPE, id, Set.of(TaskKind.CASH_CLOSING),
                grant == null ? "APPROVED" : "APPROVED_ON_BEHALF", actor);
        Map<String, Object> details = new LinkedHashMap<>();
        if (note != null) {
            details.put("comment", note);
        }
        if (grant != null) {
            details.putAll(grant.details(TENANT_ADMIN, true));
        }
        record("cash.approved", approved, actor, details);
        if (grant != null) {
            adminValidation.notice(actor, grant, new OnBehalfNotice(TENANT_ADMIN,
                    LocalizedMessage.of("Caisse approuvée", "Cash desk approved"), OBJECT_TYPE, approved.id(),
                    approved.label(), link(approved)));
        }
        return approved;
    }

    /** Page de la caisse, lien de la tâche de clôture et des avis. */
    static String link(CashSession session) {
        return "/souscription/caisse/" + session.id();
    }

    /**
     * Actions de l'acteur sur la session : {@code close} (son caissier), {@code approve} (un autre administrateur),
     * {@code approveOnBehalf} (le caissier administrateur, au nom d'un autre, ADR-0049).
     */
    public List<String> allowedActions(Actor actor, CashSession session) {
        List<String> actions = new ArrayList<>();
        boolean cashier = session.cashier().equals(actor.username());
        if (session.status() == CashSessionStatus.OPEN && cashier) {
            actions.add("close");
        }
        if (session.status() == CashSessionStatus.CLOSED && actor.has(TENANT_ADMIN)) {
            actions.add(cashier ? "approveOnBehalf" : "approve");
        }
        return List.copyOf(actions);
    }

    private static boolean visible(Actor actor, CashSession session) {
        return actor.has(TENANT_ADMIN) || session.cashier().equals(actor.username());
    }

    private void record(String action, CashSession session, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(action, OBJECT_TYPE, session.id(), session.label(), actor, details));
    }

    private static void amount(String pointer, BigDecimal value, List<FieldViolation> violations) {
        if (value == null) {
            violations.add(new FieldViolation(pointer, "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else if (value.signum() < 0 || value.compareTo(MAX_AMOUNT) > 0 || value.stripTrailingZeros().scale() > 2) {
            violations.add(new FieldViolation(pointer, "OUT_OF_RANGE", LocalizedMessage.of(
                    "Montant positif ou nul, au plus deux décimales.", "Zero or positive amount, at most two decimals.")));
        }
    }

    private static void length(String pointer, String value, int max, List<FieldViolation> violations) {
        if (value != null && value.length() > max) {
            violations.add(new FieldViolation(pointer, "TOO_LONG", LocalizedMessage.of(
                    "Au plus " + max + " caractères.", "At most " + max + " characters.")));
        }
    }

    static String plain(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static void rejectIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                            "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations), List.of());
        }
    }

    private static BusinessException alreadyOpen() {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Votre caisse est déjà ouverte : clôturez-la avant d'en ouvrir une autre.",
                "Your cash desk is already open: close it before opening another."));
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Session de caisse introuvable.", "Cash session not found."));
    }

    private static BusinessException changed(CashSession session) {
        return new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                "La " + session.label() + " a été modifiée entre-temps : relisez-la.",
                "The cash desk changed in the meantime: read it again."));
    }
}
