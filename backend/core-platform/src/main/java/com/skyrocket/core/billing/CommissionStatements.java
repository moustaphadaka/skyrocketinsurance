package com.skyrocket.core.billing;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.Intermediaries;
import com.skyrocket.core.org.Intermediary;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bordereau mensuel des commissions d'un intermédiaire (§5.8, ADR-0050) : les lignes acquises dont la date
 * d'acquisition tombe dans le mois. Un agent ou un courtier lit celui de son organisation ; l'administrateur choisit
 * l'organisation.
 */
@Service
class CommissionStatements {

    static final String TENANT_ADMIN = "TENANT_ADMIN";
    private static final Pattern PERIOD = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    private final CommissionRepository repository;
    private final Intermediaries intermediaries;
    private final Clock clock = Clock.systemUTC();

    CommissionStatements(CommissionRepository repository, Intermediaries intermediaries) {
        this.repository = repository;
        this.intermediaries = intermediaries;
    }

    /**
     * Bordereau du mois {@code period} (AAAA-MM, le mois courant UTC si absent) de l'organisation {@code organization}.
     *
     * @throws BusinessException 400 sous {@code /period} pour un mois mal formé, sous {@code /organization} si
     *     l'administrateur n'en donne pas ; 403 pour un autre intermédiaire que celui de l'agent ou un agent sans
     *     organisation intermédiaire ; 404 pour une organisation intermédiaire inconnue
     */
    @Transactional(readOnly = true)
    CommissionStatement statement(Actor actor, String period, String organization) {
        actor.requireAnyRole("UNDERWRITER", "BROKER", TENANT_ADMIN);
        TenantContext.require();
        boolean admin = actor.has(TENANT_ADMIN);
        List<FieldViolation> violations = new ArrayList<>();
        YearMonth month = YearMonth.now(clock);
        if (period != null && !period.isBlank()) {
            if (PERIOD.matcher(period.strip()).matches()) {
                month = YearMonth.parse(period.strip());
            } else {
                violations.add(new FieldViolation("/period", "INVALID_FORMAT", LocalizedMessage.of(
                        "Mois attendu au format AAAA-MM.", "Month expected as YYYY-MM.")));
            }
        }
        String wanted = organization == null || organization.isBlank() ? null : organization.strip();
        if (admin && wanted == null) {
            violations.add(new FieldViolation("/organization", "REQUIRED", LocalizedMessage.of(
                    "Choisissez l'organisation intermédiaire du bordereau.",
                    "Choose the intermediary organization of the statement.")));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                    "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations), List.of());
        }
        Intermediary intermediary = admin ? intermediaries.organization(wanted)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                        "Organisation intermédiaire " + wanted + " introuvable.",
                        "Intermediary organization " + wanted + " not found.")))
                : own(actor, wanted);
        return new CommissionStatement(intermediary, month, repository.acquiredBetween(intermediary.organization(),
                month.atDay(1), month.atEndOfMonth()));
    }

    private Intermediary own(Actor actor, String wanted) {
        Intermediary own = intermediaries.organizationOf(actor.username())
                .flatMap(intermediaries::organization)
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                        "Vous n'êtes rattaché à aucune organisation intermédiaire : pas de bordereau de commissions.",
                        "You belong to no intermediary organization: no commission statement.")));
        if (wanted != null && !wanted.equals(own.organization())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Vous ne lisez que le bordereau de votre organisation (" + own.organization() + ").",
                    "You may only read the statement of your own organization (" + own.organization() + ")."));
        }
        return own;
    }
}
