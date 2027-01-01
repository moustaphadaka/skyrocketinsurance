package com.skyrocket.core.referential;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Pack juridictionnel en vigueur (§11) : public, comme les règles qu'il décrit. */
@RestController
class JurisdictionPackController {

    private final JurisdictionPacks packs;
    private final Clock clock = Clock.systemUTC();

    JurisdictionPackController(JurisdictionPacks packs) {
        this.packs = packs;
    }

    @GetMapping(path = "/api/v1/jurisdiction-packs/{jurisdiction}", produces = MediaType.APPLICATION_JSON_VALUE)
    PackView getJurisdictionPack(@PathVariable String jurisdiction, @RequestParam(required = false) String date) {
        LocalDate at = date == null ? LocalDate.now(clock) : parse(date);
        JurisdictionPack pack = packs.inForce(jurisdiction, at)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        LocalizedMessage.of(
                                "Aucun pack juridictionnel " + jurisdiction + " en vigueur au " + at + ".",
                                "No " + jurisdiction + " jurisdiction pack in force on " + at + ".")));
        String self = "/api/v1/jurisdiction-packs/" + jurisdiction + (date == null ? "" : "?date=" + at);
        return PackView.of(pack, self);
    }

    static LocalDate parse(String date) {
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            LocalizedMessage message = LocalizedMessage.of(
                    "Date AAAA-MM-JJ attendue (« " + date + " »).", "YYYY-MM-DD date expected (\"" + date + "\").");
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    message,
                    List.of(new FieldViolation("/date", "INVALID_FORMAT", message)),
                    List.of());
        }
    }

    /** Montant ou taux décimal, sans zéros inutiles. */
    static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PackView(
            String jurisdiction,
            String version,
            String effectiveFrom,
            Map<String, String> label,
            Map<String, String> remark,
            String legalRegime,
            String currency,
            Rounding invoiceRounding,
            List<String> languages,
            List<CategoryView> taxCategories,
            List<TaxView> taxes,
            List<ScaleView> policyFees,
            List<MinimumView> motorLiabilityMinimums,
            JurisdictionPack.NonPayment nonPayment,
            List<CapView> commissionCaps,
            JurisdictionPack.ClaimDeclaration claimDeclaration,
            Links _links) {

        static PackView of(JurisdictionPack pack, String self) {
            return new PackView(
                    pack.jurisdiction(),
                    pack.version(),
                    pack.effectiveFrom().toString(),
                    pack.label(),
                    pack.remark(),
                    pack.legalRegime(),
                    pack.currency().name(),
                    pack.invoiceRounding() == null
                            ? null
                            : new Rounding(plain(pack.invoiceRounding().increment()), pack.invoiceRounding().mode().name()),
                    pack.languages(),
                    pack.taxCategories().stream().map(c -> new CategoryView(c.code(), c.label())).toList(),
                    pack.taxes().stream()
                            .map(t -> new TaxView(t.code(), t.label(), plain(t.rate()), t.categories(), t.includeFees()))
                            .toList(),
                    pack.policyFees().stream()
                            .map(s -> new ScaleView(s.linesOfBusiness(), s.bands().stream()
                                    .map(b -> new BandView(plain(b.upTo()), plain(b.amount())))
                                    .toList()))
                            .toList(),
                    pack.motorLiabilityMinimums().stream()
                            .map(m -> new MinimumView(m.linesOfBusiness(), TableView.of(m.table())))
                            .toList(),
                    pack.nonPayment(),
                    pack.commissionCaps().stream()
                            .map(c -> new CapView(c.categories(), plain(c.maxPercent())))
                            .toList(),
                    pack.claimDeclaration(),
                    new Links(new Link(self)));
        }
    }

    record Rounding(String increment, String mode) {}

    record CapView(List<String> categories, String maxPercent) {}

    record CategoryView(String code, Map<String, String> label) {}

    record TaxView(String code, Map<String, String> label, String rate, List<String> categories, boolean includeFees) {}

    record ScaleView(List<String> linesOfBusiness, List<BandView> bands) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BandView(String upTo, String amount) {}

    record MinimumView(List<String> linesOfBusiness, TableView table) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TableView(
            String code,
            Map<String, String> label,
            String hitPolicy,
            List<String> inputs,
            List<RowView> rows,
            @JsonProperty("default") String defaultResult) {

        static TableView of(JurisdictionPack.RateTable table) {
            return new TableView(
                    table.code(),
                    table.label(),
                    table.hitPolicy(),
                    table.inputs(),
                    table.rows().stream().map(r -> new RowView(r.when(), plain(r.result()))).toList(),
                    plain(table.defaultResult()));
        }
    }

    record RowView(List<String> when, String result) {}

    record Links(Link self) {}
}
