package com.skyrocket.core.billing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.org.CommissionAcquisition;
import com.skyrocket.core.org.OrganizationKind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Vues JSON des commissions (contrats {@code policy.yaml} et {@code billing.yaml}, ADR-0050). */
public final class CommissionViews {

    static final String STATEMENTS = "/api/v1/commission-statements";

    private CommissionViews() {}

    /** Montant en texte décimal sans zéros superflus (négatif pour une reprise) et sa devise. */
    public record Amount(String amount, String currency) {

        static Amount of(BigDecimal amount, String currency) {
            return new Amount(amount.stripTrailingZeros().toPlainString(), currency);
        }
    }

    public record Ref(UUID id, String number) {}

    public record IntermediaryRef(String code, String name) {}

    /** Ligne de commission d'une quittance. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LineView(
            UUID id,
            Ref policy,
            Ref invoice,
            IntermediaryRef intermediary,
            String channel,
            Amount base,
            String rate,
            Amount amount,
            CommissionStatus status,
            CommissionAcquisition acquisition,
            LocalDate acquiredOn,
            UUID reverses) {

        /** Vue de la ligne ; {@code names} donne le nom de l'intermédiaire de son code. */
        public static LineView of(CommissionLine line, Function<String, String> names) {
            String name = names.apply(line.intermediary());
            return new LineView(line.id(), new Ref(line.subjectId(), line.subjectLabel()),
                    new Ref(line.invoiceId(), line.invoiceNumber()),
                    new IntermediaryRef(line.intermediary(), name == null ? line.intermediary() : name),
                    line.channel(), Amount.of(line.base(), line.currency()),
                    line.rate().setScale(CommissionRules.RATE_SCALE, RoundingMode.HALF_UP).toPlainString(),
                    Amount.of(line.amount(), line.currency()), line.status(), line.acquisition(), line.acquiredOn(),
                    line.reverses());
        }
    }

    public record OrganizationView(String code, String name, OrganizationKind kind) {}

    /** Bordereau du mois : organisation, période, lignes et total par devise. */
    record StatementView(
            OrganizationView organization,
            String period,
            List<LineView> lines,
            List<Amount> totals,
            Map<String, Link> _links) {

        static StatementView of(CommissionStatement statement) {
            String code = statement.organization().organization();
            String name = statement.organization().name();
            Map<String, BigDecimal> totals = new LinkedHashMap<>();
            for (CommissionLine line : statement.lines()) {
                totals.merge(line.currency(), line.amount(), BigDecimal::add);
            }
            return new StatementView(new OrganizationView(code, name, statement.organization().kind()),
                    statement.period().toString(),
                    statement.lines().stream().map(line -> LineView.of(line, any -> name)).toList(),
                    totals.entrySet().stream().map(total -> Amount.of(total.getValue(), total.getKey())).toList(),
                    Map.of("self", new Link(STATEMENTS + "?period=" + statement.period() + "&organization="
                            + URLEncoder.encode(code, StandardCharsets.UTF_8))));
        }
    }
}
