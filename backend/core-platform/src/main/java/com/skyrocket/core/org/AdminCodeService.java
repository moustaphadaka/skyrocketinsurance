package com.skyrocket.core.org;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Code personnel de validation des administrateurs du locataire (validation « au nom de », ADR-0049) : chacun définit
 * et change le sien ; un autre administrateur le remet à zéro ; cinq codes faux de suite le bloquent quinze minutes.
 * Seule l'empreinte du code est conservée, et le code n'apparaît ni dans le journal ni dans les erreurs.
 */
@Service
public class AdminCodeService {

    static final String OBJECT_TYPE = "ADMIN_CODE";
    private static final Pattern FORMAT = Pattern.compile("^[0-9]{6,12}$");
    private static final String USERS_LINK = "/administration/utilisateurs";

    private final AdminCodes codes;
    private final AuditTrail audit;
    private final Tasks tasks;

    AdminCodeService(AdminCodes codes, AuditTrail audit, Tasks tasks) {
        this.codes = codes;
        this.audit = audit;
        this.tasks = tasks;
    }

    /** État du code de l'administrateur appelant. */
    @Transactional(readOnly = true)
    public AdminCodeStatus status(Actor actor) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        Instant now = codes.now();
        return codes.find(TenantContext.require(), actor.username())
                .map(stored -> new AdminCodeStatus(true, stored.lockedAt(now) ? stored.lockedUntil() : null,
                        stored.updatedAt()))
                .orElse(new AdminCodeStatus(false, null, null));
    }

    /**
     * Définit le code de l'administrateur appelant, ou le change : un changement exige le code actuel, et un code
     * actuel faux compte comme un code faux. Les codes à un seul chiffre répété ou à chiffres qui se suivent sont
     * refusés.
     */
    @Transactional
    public AdminCodeStatus define(Actor actor, String code, String currentCode) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        codes.requireAvailable();
        Violations violations = new Violations();
        if (code == null || code.isEmpty()) {
            violations.required("/code");
        } else if (!FORMAT.matcher(code).matches()) {
            violations.add("/code", "INVALID_FORMAT", "Le code compte de 6 à 12 chiffres.",
                    "The code has 6 to 12 digits.");
        } else if (weak(code)) {
            violations.add("/code", "WEAK_CODE",
                    "Code trop simple : évitez un chiffre répété ou des chiffres qui se suivent.",
                    "Code too simple: avoid a repeated digit or consecutive digits.");
        }
        violations.throwIfAny();
        UUID tenant = TenantContext.require();
        Instant now = codes.now();
        var existing = codes.find(tenant, actor.username());
        if (existing.isEmpty()) {
            UUID id = codes.insert(tenant, actor.username(), codes.hash(tenant, actor.username(), code), now);
            audit.record(new AuditRecord("admin_code.defined", OBJECT_TYPE, id, actor.username(), actor,
                    Map.of("username", actor.username())));
            tasks.open(new OpenTask(TaskKind.INFORMATION_NOTICE,
                    LocalizedMessage.of("Code de validation de " + actor.username() + " défini",
                            "Validation code of " + actor.username() + " set"),
                    OBJECT_TYPE, id, actor.username(), USERS_LINK, OrganizationService.TENANT_ADMIN, null, Set.of(),
                    Set.of(actor.username())), actor);
            return new AdminCodeStatus(true, null, now);
        }
        AdminCodes.StoredCode stored = existing.get();
        if (currentCode == null || currentCode.isEmpty()) {
            new Violations().required("/currentCode").throwIfAny();
        }
        check(actor, stored, currentCode, "/currentCode", now);
        codes.replace(stored.id(), codes.hash(tenant, actor.username(), code), now, actor.username());
        audit.record(new AuditRecord("admin_code.changed", OBJECT_TYPE, stored.id(), actor.username(), actor,
                Map.of("username", actor.username())));
        return new AdminCodeStatus(true, null, now);
    }

    /**
     * Remet à zéro le code d'un autre administrateur (il devra le définir à nouveau) ; les autres administrateurs en
     * sont informés.
     */
    @Transactional
    public void reset(Actor actor, String username) {
        actor.requireAnyRole(OrganizationService.TENANT_ADMIN);
        if (actor.username().equals(username)) {
            throw new BusinessException(ErrorCode.SEPARATION_OF_DUTIES, LocalizedMessage.of(
                    "Un autre administrateur doit remettre votre code à zéro ; changez-le depuis votre page.",
                    "Another administrator must reset your code; change it from your page."));
        }
        AdminCodes.StoredCode stored = codes.find(TenantContext.require(), username)
                .orElseThrow(() -> Violations.notFound("Aucun code de validation pour " + username + ".",
                        "No validation code for " + username + "."));
        codes.delete(stored.id());
        audit.record(new AuditRecord("admin_code.reset", OBJECT_TYPE, stored.id(), username, actor,
                Map.of("username", username)));
        tasks.open(new OpenTask(TaskKind.INFORMATION_NOTICE,
                LocalizedMessage.of("Code de validation de " + username + " remis à zéro par " + actor.username(),
                        "Validation code of " + username + " reset by " + actor.username()),
                OBJECT_TYPE, stored.id(), username, USERS_LINK, OrganizationService.TENANT_ADMIN, null, Set.of(),
                Set.of(actor.username())), actor);
    }

    /**
     * Vérifie le code de l'administrateur appelant : 409 {@code ADMIN_CODE_NOT_SET} sans code, 429
     * {@code ADMIN_CODE_LOCKED} pendant un blocage, 400 {@code INVALID_CODE} sous {@code pointer} avec les essais
     * restants pour un code faux, compté même si l'action appelante est annulée. À appeler avant toute écriture.
     */
    void verify(Actor actor, String code, String pointer) {
        codes.requireAvailable();
        AdminCodes.StoredCode stored = codes.find(TenantContext.require(), actor.username())
                .orElseThrow(() -> new BusinessException(ErrorCode.ADMIN_CODE_NOT_SET, LocalizedMessage.of(
                        "Définissez d'abord votre code de validation (Administration, Mon code de validation).",
                        "Set your validation code first (Administration, My validation code).")));
        if (code == null || code.isEmpty()) {
            new Violations().required(pointer).throwIfAny();
        }
        check(actor, stored, code, pointer, codes.now());
    }

    private void check(Actor actor, AdminCodes.StoredCode stored, String code, String pointer, Instant now) {
        if (stored.lockedAt(now)) {
            throw locked(stored.lockedUntil());
        }
        AdminCodes.Attempt attempt = codes.reserve(stored);
        if (!attempt.reserved()) {
            throw attempt.lockedUntil() == null ? busy() : locked(attempt.lockedUntil());
        }
        if (codes.matches(stored, TenantContext.require(), code)) {
            codes.release(stored.id());
            return;
        }
        AdminCodes.Failure failure = codes.recordFailure(actor, stored);
        if (failure.lockedUntil() != null) {
            throw locked(failure.lockedUntil());
        }
        int left = failure.attemptsLeft();
        throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of("Le code de validation saisi est incorrect.", "The validation code is wrong."),
                List.of(new FieldViolation(pointer, "INVALID_CODE", LocalizedMessage.of(
                        "Code incorrect : encore " + left + (left > 1 ? " essais." : " essai."),
                        "Wrong code: " + left + (left > 1 ? " attempts" : " attempt") + " left."))),
                List.of());
    }

    /** Les essais permis sont tous en cours de vérification : le blocage suivra s'ils sont faux. */
    private BusinessException busy() {
        return new BusinessException(ErrorCode.ADMIN_CODE_LOCKED, LocalizedMessage.of(
                "Trop d'essais du code de validation en cours : réessayez dans un instant.",
                "Too many validation code attempts in progress: try again shortly."));
    }

    private BusinessException locked(Instant until) {
        String end = until.truncatedTo(ChronoUnit.SECONDS).toString();
        return new BusinessException(ErrorCode.ADMIN_CODE_LOCKED, LocalizedMessage.of(
                "Code de validation bloqué après " + codes.maxAttempts() + " codes faux, jusqu'au " + end + ".",
                "Validation code locked after " + codes.maxAttempts() + " wrong codes, until " + end + "."));
    }

    /** Un seul chiffre répété, ou des chiffres qui montent ou descendent de un du début à la fin. */
    static boolean weak(String code) {
        boolean same = true;
        boolean up = true;
        boolean down = true;
        for (int i = 1; i < code.length(); i++) {
            int step = code.charAt(i) - code.charAt(i - 1);
            same &= step == 0;
            up &= step == 1;
            down &= step == -1;
        }
        return same || up || down;
    }
}
